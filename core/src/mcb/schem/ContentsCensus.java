package mcb.schem;

import java.io.BufferedReader;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Counts over a corpus of schematic files what {@link Contents} says is in them: for each kind how many builds have it,
 * how many cells or entities, and which items. {@code tools/contents-census.sh} runs it.
 *
 * <pre>
 * java mcb.schem.ContentsCensus &lt;unique.tsv | index.tsv | files.txt&gt; &lt;out dir&gt; [threads]
 * </pre>
 *
 * <p>The list is one of the corpus's own ({@code unique.tsv}: id first, path last; {@code index.tsv}: path, "ok", id, of
 * which one file per id is read) or plain paths, one a line, with the file's name as the id (or its path, if the name was there before). A line is taken for what
 * it looks like.
 *
 * <p><b>Output.</b> {@code journal.tsv} grows as files are done, and everything else is made from it at the end:
 * <ul>
 *   <li>{@code kinds.tsv}: kind, decision, builds and their share of all that were read, the same for each {@link Source}, cells (or
 *       entities), how many of them hold an item with data of its own, why. <b>The shares to go by are the originals'.</b></li>
 *   <li>{@code items.tsv}: kind, item, builds, originals among them, cells, count</li>
 *   <li>{@code builds.tsv}: id, source, kind, count: which builds have a kind</li>
 *   <li>{@code sources.tsv}: for each source and format how many files have block entities, entities, containers, and containers but not
 *       one block entity (those have lost them)</li>
 *   <li>{@code origins.tsv}: what speaks for the way entity positions are read, see {@link Evidence}. Also printed every 200 files.</li>
 *   <li>{@code errors.tsv}: reason, files, one id of them</li>
 *   <li>{@code summary.txt}: the totals</li>
 * </ul>
 * A line of the journal starts with K (id, kind, cells, special), I (id, kind, item, cells, count), P (id and what {@link Evidence} needs) or F (id, status, format,
 * data version, block entities, entities, block entities outside the build, entities outside it, cells with a container, lines before this one). F ends a file.
 *
 * <p><b>Starting again</b> with the same output directory goes on where it stopped (killed or not): a file is done when its F line
 * is there and all its lines before it; anything else in the journal is passed over. A file that was missing, could not be opened or
 * was too much for the heap is tried again. A second run on a directory that is in use refuses to start, and a file that is in the
 * journal twice all the same counts once.
 *
 * <p><b>A trial first:</b> {@code -Dcensus.limit=400} (LIMIT=400 for the script) stops after so many files; the next run goes on.
 *
 * <p><b>Memory.</b> One file's tags are in memory at a time for each thread. How large a file unpacks to is in its last four
 * bytes, and a thread waits until there is room for that; a file that still does not fit is read again alone at the end.
 */
public final class ContentsCensus {
    private static final String OK = "ok", MISSING = "missing file", MEMORY = "too much for the heap", UNOPENED = "could not be read now";
    /** Memory a file takes, by the size it unpacks to: arrays are held twice while they grow, small tags as objects. */
    private static final int BLOWUP = 4;

    record Job(String id, String path) {
        Source source() { return Source.of(path); }
    }

    /** Where a file comes from, by its folder: only an original can be trusted to hold what its maker had in the chests. */
    enum Source {
        /** A file as somebody published it. */
        ORIGINAL,
        /** Made from another format or version by a converter (folders {@code converted...}); may have lost its contents. */
        CONVERTED,
        /** Cut out of a map (folder {@code maps}); may have been cut without contents. */
        MAP_CUT;

        static Source of(String path) {
            for (String dir : path.split("/")) {
                if (dir.equals("maps")) return MAP_CUT;
                if (dir.startsWith("converted")) return CONVERTED;
            }
            return ORIGINAL;
        }
        String label() { return name().toLowerCase(java.util.Locale.ROOT); }
    }

    private final Path journal;
    private final int threads, roomMb;
    private final PrintStream log;
    private final Semaphore room;
    private OutputStream out;
    private final Map<String, Source> sources = new HashMap<>();
    private final Evidence evidence = new Evidence();
    private volatile IOException failed;

    private ContentsCensus(Path dir, int threads, PrintStream log) {
        this.journal = dir.resolve("journal.tsv"); this.threads = threads; this.log = log;
        roomMb = (int) Math.max(1, Math.min(1 << 20, Runtime.getRuntime().maxMemory() * 3 / 4 >> 20));
        room = new Semaphore(roomMb, true);   // (fair: a large file gets its turn)
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3) {
            System.err.println("usage: ContentsCensus <unique.tsv | index.tsv | files.txt> <out dir> [threads]");
            System.exit(2);
        }
        int threads = args.length > 2 ? Integer.parseInt(args[2]) : 1;
        System.exit(run(Path.of(args[0]), Path.of(args[1]), Math.max(1, threads), System.err) ? 0 : 1);
    }

    /** @return false when nothing was counted: no file could be found at all (a wrong mount), or another run is at work in the directory */
    static boolean run(Path list, Path dir, int threads, PrintStream log) throws IOException, InterruptedException {
        Files.createDirectories(dir);
        // (a file of its own: the journal is cut and written under other handles. The lock goes with the process, however it ends.)
        try (FileChannel f = FileChannel.open(dir.resolve("journal.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE); FileLock lock = lock(f)) {
            if (lock == null) { log.println("another census is at work in " + dir + ": nothing done"); return false; }
            return locked(list, dir, threads, log);
        }
    }
    private static FileLock lock(FileChannel f) throws IOException {
        try { return f.tryLock(); } catch (OverlappingFileLockException e) { return null; }   // (this very process)
    }

    private static boolean locked(Path list, Path dir, int threads, PrintStream log) throws IOException, InterruptedException {
        List<Job> jobs = jobs(list);
        ContentsCensus c = new ContentsCensus(dir, threads, log);
        for (Job j : jobs) c.sources.put(j.id, j.source());
        Set<String> done = c.resume();
        List<Job> todo = new ArrayList<>();
        for (Job j : jobs) if (!done.contains(j.id)) todo.add(j);
        log.println(jobs.size() + " builds listed, " + (jobs.size() - todo.size()) + " done before, " + todo.size() + " to read, " + threads + " thread(s), heap " + (Runtime.getRuntime().maxMemory() >> 20) + " MB");
        if (!there(jobs.size(), todo, log)) return false;
        // The originals first: they are what counts, and show early if something is wrong. By id, which has nothing to do with the folder, so
        // that the first few hundred are of all sites and formats.
        todo.sort(java.util.Comparator.comparing(Job::source).thenComparing(Job::id));
        int limit = Integer.getInteger("census.limit", Integer.MAX_VALUE);
        if (todo.size() > limit) { log.println("a trial: " + limit + " of these files only"); todo = todo.subList(0, limit); }
        c.out = new FileOutputStream(c.journal.toFile(), true);
        try { c.all(todo); } finally { c.out.close(); }
        log.print(c.evidence.text());
        Tables.put(dir, "origins.tsv", c.evidence.table());
        new Tables(jobs).write(c.journal, dir, log);
        return true;
    }

    /** Whether enough of the files are there to start: a count without the maps, say, looks like a whole one afterwards. Says which folders lack how many. */
    private static boolean there(int listed, List<Job> todo, PrintStream log) {
        Map<String, int[]> folders = new TreeMap<>();   // the first two of a path -> files, missing
        int missing = 0;
        for (Job j : todo) {
            String[] d = j.path.split("/");
            int[] n = folders.computeIfAbsent(d.length > 3 ? "/" + d[1] + "/" + d[2] : j.path.substring(0, j.path.lastIndexOf('/') + 1), k -> new int[2]);
            n[0]++;
            if (!Files.exists(Path.of(j.path))) { n[1]++; missing++; }
        }
        if (missing == 0) return true;
        log.println(missing + " of the " + listed + " files listed are not there:");
        for (var e : folders.entrySet()) if (e.getValue()[1] > 0) log.println("  " + e.getKey() + ": " + e.getValue()[1] + " of " + e.getValue()[0] + " missing");
        if (missing * 5L <= listed) return true;
        log.println("STOPPED, nothing read: more than one in five is missing. Mount every folder above (for the corpus: all of /schematics) and start again.");
        return false;
    }

    // ---------------------------------------------------------------- the list

    static List<Job> jobs(Path list) throws IOException {
        List<Job> jobs = new ArrayList<>();
        Map<String, String> seen = new HashMap<>();   // id -> path
        try (BufferedReader in = Files.newBufferedReader(list, StandardCharsets.UTF_8)) {
            for (String l; (l = in.readLine()) != null; ) {
                if (l.isBlank() || l.startsWith("#")) continue;
                String[] f = l.split("\t", -1);
                Job j;
                if (f.length == 1) {
                    String n = l.substring(l.lastIndexOf('/') + 1);
                    j = new Job(n.lastIndexOf('.') > 0 ? n.substring(0, n.lastIndexOf('.')) : n, l);
                }
                else if (f[0].indexOf('/') >= 0) { if (!f[1].equals("ok") || f.length < 3) continue; j = new Job(f[2], f[0]); }   // index.tsv
                else if (f[f.length - 1].indexOf('/') >= 0) j = new Job(f[0], f[f.length - 1]);   // unique.tsv
                else continue;   // (a header)
                // (two files of one name in different places are two: the second goes by its path)
                if (f.length == 1 && seen.containsKey(j.id) && !seen.get(j.id).equals(l)) j = new Job(l, l);
                if (seen.putIfAbsent(j.id, j.path) == null) jobs.add(j);
            }
        }
        return jobs;
    }

    // ---------------------------------------------------------------- the journal

    /** Which files are done. Cuts a half-written end off the journal. */
    private Set<String> resume() throws IOException {
        Set<String> done = new HashSet<>();
        if (!Files.exists(journal)) return done;
        long good = eachFile(journal, lines -> {
            String[] f = lines.getLast();
            if (isFinal(f[2]) && done.add(f[1])) evidence.add(lines, sources.get(f[1]));
        });
        try (RandomAccessFile f = new RandomAccessFile(journal.toFile(), "rw")) { if (f.length() > good) f.setLength(good); }
        return done;
    }
    /** Whether a file with this status need not be read again. */
    private static boolean isFinal(String status) { return !status.equals(MISSING) && !status.equals(MEMORY) && !status.startsWith(UNOPENED); }

    /** How many fields the lines of a journal have, by their letter. */
    private static final Map<String, Integer> FIELDS = Map.of("K", 5, "I", 6, "P", 11, "F", 11);

    /**
     * Gives the lines of each file whose lines are all there, split, the F line last. Lines that a stopped write left behind, joined
     * with the next file's or not, make their file (and the next) incomplete, and such a file is not given.
     * @return where the last F line ends
     */
    private static long eachFile(Path journal, Consumer<List<String[]>> use) throws IOException {
        long at = 0, good = 0;
        List<String[]> lines = new ArrayList<>();
        try (var in = new java.io.BufferedInputStream(Files.newInputStream(journal), 1 << 16)) {
            java.io.ByteArrayOutputStream line = new java.io.ByteArrayOutputStream();
            for (int b; (b = in.read()) >= 0; ) {
                at++;
                if (b != '\n') { line.write(b); continue; }
                String[] f = line.toString(StandardCharsets.UTF_8).split("\t", -1);
                line.reset();
                if (f.length != FIELDS.getOrDefault(f[0], -1)) continue;
                lines.add(f);
                if (!f[0].equals("F")) continue;
                good = at;
                lines.removeIf(l -> !l[1].equals(f[1]));
                if (f[10].equals(Integer.toString(lines.size() - 1))) use.accept(lines);
                lines = new ArrayList<>();
            }
        }
        return good;
    }

    /** A file's lines go out in one piece: if memory runs out, it does before anything is written. After a failed write (a full disk) none follows. */
    private void write(String lines) throws IOException {
        byte[] b = lines.getBytes(StandardCharsets.UTF_8);
        synchronized (this) {
            if (failed != null) throw failed;
            try { out.write(b); } catch (IOException e) { failed = e; throw e; }
        }
    }

    // ---------------------------------------------------------------- reading

    private void all(List<Job> todo) throws IOException, InterruptedException {
        Queue<Job> queue = new ArrayDeque<>(todo), later = new ConcurrentLinkedQueue<>();
        AtomicInteger read = new AtomicInteger(), bad = new AtomicInteger();
        Runnable work = () -> {
            for (Job j; ; ) {
                synchronized (queue) { j = failed == null ? queue.poll() : null; }
                if (j == null) return;
                try {
                    int mb = roomFor(j);
                    room.acquire(mb);
                    String lines;
                    try { lines = lines(j); } finally { room.release(mb); }
                    if (lines == null) { later.add(j); continue; }
                    if (!lines.contains("F\t" + j.id + "\t" + OK)) bad.incrementAndGet();
                    write(lines);
                    seen(j, lines, read.incrementAndGet());
                } catch (IOException e) { return; }   // (the disk is full: no use going on)
                catch (InterruptedException e) { return; }
                catch (OutOfMemoryError e) { later.add(j); }   // (another thread's large file can take the last bit from this one)
            }
        };
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < threads; i++) ts.add(Thread.ofPlatform().name("census-" + i).start(work));
        long t0 = System.nanoTime();
        for (Thread t : ts) while (!t.join(java.time.Duration.ofSeconds(10))) progress(read.get(), bad.get(), later.size(), todo.size(), t0);
        if (failed != null) throw failed;
        for (Job j : later) {   // one at a time, with the whole heap
            String lines = lines(j);
            write(lines != null ? lines : end(j, MEMORY, "", 0, 0, 0, 0, 0, 0, 0));
            if (lines == null || !lines.contains("F\t" + j.id + "\t" + OK)) bad.incrementAndGet();
            if (lines != null) seen(j, lines, 0);
            read.incrementAndGet();
        }
        progress(read.get(), bad.get(), 0, todo.size(), t0);
    }

    /** Adds a file to the evidence and prints that every 200 files, as long as it changes. */
    private void seen(Job j, String lines, int n) {
        List<String[]> l = new ArrayList<>();
        for (String s : lines.split("\n")) if (s.startsWith("P\t")) l.add(s.split("\t", -1));
        synchronized (evidence) {
            evidence.add(l, j.source());
            if (n > 0 && n % 200 == 0 && evidence.changed) { log.print(evidence.text()); evidence.changed = false; }
        }
    }

    private void progress(int n, int bad, int later, int of, long t0) {
        double s = (System.nanoTime() - t0) / 1e9;
        try { log.printf("%d of %d (%.1f %%), %d bad, %d put off, %.0f files/s, about %.0f min left%n", n, of, 100.0 * n / Math.max(1, of), bad, later, n / Math.max(1e-3, s), n == 0 ? 0 : s / n * (of - n) / 60); }
        catch (OutOfMemoryError e) { }   // (a large file is being read: the next line will do)
    }

    /** Megabytes to wait for before a file is read. */
    private int roomFor(Job j) {
        try (RandomAccessFile f = new RandomAccessFile(j.path, "r")) {
            long len = f.length();
            if (len < 18) return 1;
            f.seek(len - 4);
            long unpacked = Integer.reverseBytes(f.readInt()) & 0xffffffffL;   // (of the last 4 GB, and of what the file claims)
            return (int) Math.max(1, Math.min(roomMb, Math.max(unpacked, len) * BLOWUP >> 20));
        } catch (IOException e) { return 1; }
    }

    /** What the journal gets for a file; null when the heap did not suffice. */
    private String lines(Job j) {
        try { return lines(j.id, SchemContents.read(Path.of(j.path))); }
        catch (OutOfMemoryError e) { return null; }
        catch (NoSuchFileException e) { return end(j, MISSING, "", 0, 0, 0, 0, 0, 0, 0); }
        // (whatever a damaged file does to the reader is that file's trouble, a StackOverflowError too)
        catch (IOException | RuntimeException | StackOverflowError e) { return end(j, reason(e), "", 0, 0, 0, 0, 0, 0, 0); }
    }

    /** An error as something to count by: without the numbers that make each message its own. */
    static String reason(Throwable e) {
        // the disk's or the system's trouble, not the file's: rights, too many open files, a mount that went away
        if (e instanceof FileSystemException) return UNOPENED + ": " + e.getClass().getSimpleName();
        if (e.getClass() == IOException.class && e.getMessage() != null && e.getMessage().matches("Input/output error|Stale file handle|Transport endpoint is not connected|No such device.*")) return UNOPENED + ": " + e.getMessage();
        String m = e.getMessage() == null ? "" : e.getMessage().replaceAll("-?[0-9]+", "#").replaceAll("[\\p{Cntrl}\\s]+", " ");
        String s = e.getClass() == IOException.class && !m.isEmpty() ? m : e.getClass().getSimpleName() + (m.isEmpty() ? "" : ": " + m);
        return s.length() > 100 ? s.substring(0, 100) : s;
    }

    private static String end(Job j, String status, String format, int version, int blocks, int entities, int outside, int unplaced, long containers, int lines) {
        return "F\t" + j.id + "\t" + status + "\t" + format + "\t" + version + "\t" + blocks + "\t" + entities + "\t" + outside + "\t" + unplaced + "\t" + containers + "\t" + lines + "\n";
    }

    private static final class Sum {
        int cells, special;
        final Map<String, int[]> items = new TreeMap<>();   // item -> cells, count
    }

    private static String lines(String id, SchemContents s) {
        Map<Contents.Kind, Sum> sums = new EnumMap<>(Contents.Kind.class);
        for (var b : s.blocks) add(sums, s.verdict(b));
        int unplaced = 0;
        for (var e : s.entities) { add(sums, s.verdict(e)); if (!e.placed()) unplaced++; }
        StringBuilder sb = new StringBuilder();
        for (var k : sums.entrySet()) {
            String kind = k.getKey().label();
            Sum v = k.getValue();
            sb.append("K\t").append(id).append('\t').append(kind).append('\t').append(v.cells).append('\t').append(v.special).append('\n');
            for (var i : v.items.entrySet()) sb.append("I\t").append(id).append('\t').append(kind).append('\t').append(i.getKey()).append('\t').append(i.getValue()[0]).append('\t').append(i.getValue()[1]).append('\n');
        }
        sb.append(Evidence.line(id, s));
        int lines = (int) sb.chars().filter(c -> c == '\n').count();
        return sb.append(end(new Job(id, ""), s.cut ? OK + ", cut short" : OK, s.format, s.dataVersion, s.blocks.size(), s.entities.size(), s.outside, unplaced, s.containers(), lines)).toString();
    }

    private static void add(Map<Contents.Kind, Sum> sums, Contents.Verdict v) {
        Sum s = sums.computeIfAbsent(v.kind(), k -> new Sum());
        s.cells++;
        if (v.special()) s.special++;
        for (var i : v.items().entrySet()) {
            int[] n = s.items.computeIfAbsent(i.getKey(), k -> new int[2]);
            n[0]++; n[1] += i.getValue();
        }
    }

    // ---------------------------------------------------------------- are the positions right?

    /**
     * What speaks for or against the way entity positions are read ({@link SchemContents.Positions}), for each source, format, Sponge
     * version, WorldEdit's files or not, and Litematica's negative sizes or not. For every possible origin: in how many files it was taken,
     * how many entities it puts into their region, and how many carts on rails. Under the right one nearly all carts are on rails. In
     * the groups with "origins agree" all origins say the same, so nothing can go wrong there.
     *
     * <p>A second witness is the block a frame or painting names itself, in the world's coordinates: if its position is that block's, the
     * file's positions are the world's. And a block entity whose id is not one of its block's was read at the wrong cell.
     */
    static final class Evidence {
        private static final class Row {
            long files, entities, carts, inWorld, apart, fit, misfit;
            final Map<String, long[]> origins = new java.util.LinkedHashMap<>();   // name -> files it was the likeliest in, taken in, entities inside, carts on rails
            long takenOnRails;
        }
        private final Map<String, Row> rows = new TreeMap<>();
        boolean changed;

        /** A file's line for the journal, or "" if it has nothing to say. */
        static String line(String id, SchemContents s) {
            var p = s.positions;
            if (p.entities() == 0 && s.blocks.isEmpty()) return "";
            StringBuilder group = new StringBuilder(s.format);
            if (s.format.equals("sponge")) group.append(" v").append(s.spongeVersion);
            if (s.worldEdit) group.append(", WorldEdit");
            if (s.negativeSize) group.append(", negative size");
            if (p.origins().size() == 1) group.append(", origins agree"); else if (p.entities() == 0) group.append(", no entities");
            StringBuilder o = new StringBuilder();
            for (int k = 0; k < p.origins().size(); k++) o.append(k == 0 ? "" : "|").append(p.origins().get(k)).append('=').append(p.inside()[k]).append('=').append(p.onRails()[k]);
            long fit = 0, misfit = 0;
            for (var b : s.blocks) { int f = Contents.fits(b.state(), b.id()); if (f > 0) fit++; else if (f == 0) misfit++; }
            return "P\t" + id + "\t" + group + "\t" + p.chosen() + "\t" + p.entities() + "\t" + p.carts() + "\t" + o + "\t" + p.framesInWorld() + "\t" + p.framesApart() + "\t" + fit + "\t" + misfit + "\n";
        }

        void add(List<String[]> lines, Source source) {
            if (source == null) return;   // (not in this list)
            for (String[] l : lines) if (l[0].equals("P")) {
                changed = true;
                Row r = rows.computeIfAbsent((source == Source.ORIGINAL ? "1 " : "2 ") + source.label() + "\t" + l[2], k -> new Row());
                r.files++; r.entities += Long.parseLong(l[4]); r.carts += Long.parseLong(l[5]);
                r.inWorld += Long.parseLong(l[7]); r.apart += Long.parseLong(l[8]); r.fit += Long.parseLong(l[9]); r.misfit += Long.parseLong(l[10]);
                String[] os = l[6].isEmpty() ? new String[0] : l[6].split("\\|");
                for (int k = 0; k < os.length; k++) {
                    String[] o = os[k].split("=");
                    long[] v = r.origins.computeIfAbsent(o[0], x -> new long[4]);
                    if (k == 0) v[0]++;
                    if (k == Integer.parseInt(l[3])) { v[1]++; r.takenOnRails += Long.parseLong(o[2]); }
                    v[2] += Long.parseLong(o[1]); v[3] += Long.parseLong(o[2]);
                }
            }
        }

        /** What in a row looks as if positions were read wrong, or "". Too few carts say nothing. */
        private static String look(Row r) {
            StringBuilder s = new StringBuilder();
            long most = 0;
            String best = "", likeliest = "";
            for (var o : r.origins.entrySet()) {
                if (o.getValue()[3] > most) { most = o.getValue()[3]; best = o.getKey(); }
                if (likeliest.isEmpty() || o.getValue()[0] > r.origins.get(likeliest)[0]) likeliest = o.getKey();
            }
            if (r.carts >= 10 && !best.isEmpty() && !best.equals(likeliest) && most > r.origins.get(likeliest)[3]) s.append("\"").append(best).append("\" puts more carts on rails than \"").append(likeliest).append("\", which is taken in doubt; ");
            if (r.carts >= 10 && 2 * r.takenOnRails < r.carts) s.append("fewer than half the carts are on rails; ");
            if (r.fit + r.misfit >= 50 && 20 * r.misfit > r.fit + r.misfit) s.append("block entities that are not their block's; ");
            return s.toString();
        }

        String text() {
            StringBuilder s = new StringBuilder("---- are positions read right? (carts should be on rails under the origin that is taken)\n");
            for (var e : rows.entrySet()) {
                Row r = e.getValue();
                s.append(String.format("%s: %d files, %d entities, %d carts, %d on rails as taken; frames and paintings %d at the block they name, %d apart; block entities %d fit their block, %d not%n",
                    e.getKey().substring(2).replace('\t', ' '), r.files, r.entities, r.carts, r.takenOnRails, r.inWorld, r.apart, r.fit, r.misfit));
                if (r.origins.size() > 1) for (var o : r.origins.entrySet()) {
                    long[] v = o.getValue();
                    s.append(String.format("    from %-28s taken in %d files, would put %d entities inside, %d carts on rails%n", o.getKey() + ":", v[1], v[2], v[3]));
                }
                if (!look(r).isEmpty()) s.append("    LOOK: ").append(look(r)).append("stop and check before you trust the carts and frames\n");
            }
            return s.toString();
        }

        String table() {
            StringBuilder s = new StringBuilder("source\tgroup\tfiles\tentities\tcarts\tcarts_on_rails_as_taken\tframes_at_their_block\tframes_apart\tblock_entities_fit\tblock_entities_misfit\torigin\tlikeliest_in\ttaken_in\tinside\tcarts_on_rails\tlook\n");
            for (var e : rows.entrySet()) {
                Row r = e.getValue();
                String head = e.getKey().substring(2) + "\t" + r.files + "\t" + r.entities + "\t" + r.carts + "\t" + r.takenOnRails + "\t" + r.inWorld + "\t" + r.apart + "\t" + r.fit + "\t" + r.misfit;
                if (r.origins.isEmpty()) s.append(head).append("\t-\t0\t0\t0\t0\t").append(look(r)).append('\n');
                for (var o : r.origins.entrySet()) {
                    s.append(head).append('\t').append(o.getKey());
                    for (long v : o.getValue()) s.append('\t').append(v);
                    s.append('\t').append(look(r)).append('\n');
                }
            }
            return s.toString();
        }
    }

    // ---------------------------------------------------------------- the tables

    /** The totals of a journal, over the builds of the list. */
    private static final class Tables {
        private static final int SOURCES = Source.values().length;
        private final Map<String, Source> listed = new HashMap<>();
        /** Builds of each source, then cells and special (kinds) or cells and count (items). */
        private final Map<String, long[]> kinds = new TreeMap<>();
        private final Map<String, Map<String, long[]>> items = new TreeMap<>();   // kind -> item
        private final Map<String, String> last = new HashMap<>();   // id -> its status, if not ok
        /** Source, or source and format -> files read, with block entities, with entities, with containers, with containers and no block entity. */
        private final Map<String, long[]> sources = new TreeMap<>();
        private final long[] files = new long[SOURCES];
        private long blocks, entities, outside, unplaced;
        private final long[] needed = new long[SOURCES], leftOut = new long[SOURCES];

        Tables(List<Job> jobs) { for (Job j : jobs) listed.put(j.id, j.source()); }

        void write(Path journal, Path dir, PrintStream log) throws IOException {
            Path builds = dir.resolve("builds.tsv.tmp");
            Set<String> counted = new HashSet<>();
            try (PrintStream b = new PrintStream(new java.io.BufferedOutputStream(Files.newOutputStream(builds), 1 << 16), false, StandardCharsets.UTF_8)) {
                b.print("id\tsource\tkind\tcount\n");
                eachFile(journal, lines -> {
                    String[] f = lines.getLast();
                    if (!listed.containsKey(f[1]) || counted.contains(f[1])) return;   // (each file once)
                    if (!f[2].startsWith(OK)) { last.put(f[1], f[2]); return; }
                    counted.add(f[1]);
                    last.remove(f[1]);
                    file(lines, listed.get(f[1]), b);
                });
                if (b.checkError()) throw new IOException("could not write " + builds);
            }
            Files.move(builds, dir.resolve("builds.tsv"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);

            long all = java.util.Arrays.stream(files).sum();
            StringBuilder k = new StringBuilder("kind\tdecision\tbuilds\tshare");
            for (Source s : Source.values()) k.append('\t').append(s.label()).append('\t').append(s.label()).append("_share");
            k.append("\tcells\tspecial\twhy\n");
            for (Contents.Decision d : Contents.Decision.values()) for (var e : sorted(kinds)) if (decision(e.getKey()) == d) {
                long[] v = e.getValue();
                k.append(e.getKey()).append('\t').append(d).append('\t').append(builds(v)).append('\t').append(share(builds(v), all));
                for (int s = 0; s < SOURCES; s++) k.append('\t').append(v[s]).append('\t').append(share(v[s], files[s]));
                k.append('\t').append(v[SOURCES]).append('\t').append(v[SOURCES + 1]).append('\t').append(kind(e.getKey()).why).append('\n');
            }
            put(dir, "kinds.tsv", k);

            StringBuilder i = new StringBuilder("kind\titem\tbuilds\toriginal\tcells\tcount\n");
            for (var e : items.entrySet()) for (var n : sorted(e.getValue())) {
                long[] v = n.getValue();
                i.append(e.getKey()).append('\t').append(n.getKey()).append('\t').append(builds(v)).append('\t').append(v[Source.ORIGINAL.ordinal()]).append('\t').append(v[SOURCES]).append('\t').append(v[SOURCES + 1]).append('\n');
            }
            put(dir, "items.tsv", i);

            StringBuilder o = new StringBuilder("source\tformat\tread\twith_block_entities\twith_entities\twith_containers\tcontainers_but_no_block_entity\tshare_of_those_with_containers\n");
            for (var e : sources.entrySet()) {
                o.append(e.getKey());
                for (long n : e.getValue()) o.append('\t').append(n);
                o.append('\t').append(share(e.getValue()[4], e.getValue()[3])).append('\n');
            }
            put(dir, "sources.tsv", o);

            Map<String, long[]> reasons = new TreeMap<>();
            Map<String, String> example = new HashMap<>();
            for (var e : last.entrySet()) { sum(reasons, e.getValue(), listed.get(e.getKey()), 0, 0); example.merge(e.getValue(), e.getKey(), (a, c) -> a.compareTo(c) < 0 ? a : c); }
            StringBuilder r = new StringBuilder("reason\tfiles\toriginal\texample\n");
            for (var e : sorted(reasons)) r.append(e.getKey()).append('\t').append(builds(e.getValue())).append('\t').append(e.getValue()[Source.ORIGINAL.ordinal()]).append('\t').append(example.get(e.getKey())).append('\n');
            put(dir, "errors.tsv", r);

            StringBuilder s = new StringBuilder();
            s.append(listed.size()).append(" builds listed, ").append(all).append(" read, ").append(last.size()).append(" not (errors.tsv)");
            if (all + last.size() < listed.size()) s.append(", ").append(listed.size() - all - last.size()).append(" still to read");
            s.append('\n');
            s.append(blocks).append(" block entities, ").append(outside).append(" more outside their build; ").append(entities).append(" entities, ").append(unplaced).append(" of them outside their build\n");
            for (Source x : Source.values()) {
                long[] v = sources.getOrDefault(x.label() + "\tall", new long[5]);
                int n = x.ordinal();
                s.append(x.label()).append(": ").append(v[0]).append(" read, ").append(v[1]).append(" with block entities, ").append(v[2]).append(" with entities; of ").append(v[3]).append(" with containers ")
                    .append(v[4]).append(" (").append(share(v[4], v[3])).append(") have no block entity at all; something NEEDED in ").append(needed[n]).append(" (").append(share(needed[n], files[n]))
                    .append("), LEFT_OUT in ").append(leftOut[n]).append(" (").append(share(leftOut[n], files[n])).append(")\n");
            }
            s.append("Go by the originals' shares (kinds.tsv): the other two may have lost their contents on the way (sources.tsv).\n");
            put(dir, "summary.txt", s);
            log.print(s);
        }

        private void file(List<String[]> lines, Source source, PrintStream builds) {
            boolean need = false, left = false;
            for (String[] l : lines) switch (l[0]) {
                case "K" -> {
                    sum(kinds, l[2], source, Long.parseLong(l[3]), Long.parseLong(l[4]));
                    builds.print(l[1] + "\t" + source.label() + "\t" + l[2] + "\t" + l[3] + "\n");
                    Contents.Decision d = decision(l[2]);
                    need |= d == Contents.Decision.NEEDED; left |= d == Contents.Decision.LEFT_OUT;
                }
                case "I" -> sum(items.computeIfAbsent(l[2], k -> new HashMap<>()), l[3], source, Long.parseLong(l[4]), Long.parseLong(l[5]));
                case "F" -> {
                    long nb = Long.parseLong(l[5]), ne = Long.parseLong(l[6]), containers = Long.parseLong(l[9]);
                    blocks += nb; entities += ne; outside += Long.parseLong(l[7]); unplaced += Long.parseLong(l[8]);
                    files[source.ordinal()]++;
                    if (need) needed[source.ordinal()]++;
                    if (left) leftOut[source.ordinal()]++;
                    for (String key : new String[] {source.label() + "\tall", source.label() + "\t" + l[3]}) {
                        long[] v = sources.computeIfAbsent(key, x -> new long[5]);
                        v[0]++;
                        if (nb > 0) v[1]++;
                        if (ne > 0) v[2]++;
                        if (containers > 0) v[3]++;
                        if (containers > 0 && nb == 0) v[4]++;
                    }
                }
                default -> { }
            }
        }

        private static void sum(Map<String, long[]> m, String key, Source source, long cells, long n) {
            long[] a = m.computeIfAbsent(key, x -> new long[SOURCES + 2]);
            a[source.ordinal()]++; a[SOURCES] += cells; a[SOURCES + 1] += n;
        }
        private static long builds(long[] a) {
            long n = 0;
            for (int s = 0; s < SOURCES; s++) n += a[s];
            return n;
        }
        private static String share(long n, long of) { return of == 0 ? "-" : String.format(java.util.Locale.ROOT, "%.2f%%", 100.0 * n / of); }
        /** Most builds first, then by name. */
        private static List<Map.Entry<String, long[]>> sorted(Map<String, long[]> m) {
            List<Map.Entry<String, long[]>> l = new ArrayList<>(m.entrySet());
            l.sort((a, b) -> builds(a.getValue()) != builds(b.getValue()) ? Long.compare(builds(b.getValue()), builds(a.getValue())) : a.getKey().compareTo(b.getKey()));
            return l;
        }
        private static void put(Path dir, String name, CharSequence text) throws IOException {
            Path tmp = dir.resolve(name + ".tmp");
            Files.writeString(tmp, text);
            Files.move(tmp, dir.resolve(name), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        private static Contents.Kind kind(String label) { return Contents.Kind.valueOf(label.toUpperCase(java.util.Locale.ROOT)); }
        private static Contents.Decision decision(String label) { return kind(label).decision; }
    }
}
