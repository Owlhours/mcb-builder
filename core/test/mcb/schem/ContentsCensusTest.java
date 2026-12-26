package mcb.schem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The census over a small corpus: its tables, bad files, and going on after a stop. */
class ContentsCensusTest {
    @TempDir Path dir;

    static final PrintStream QUIET = new PrintStream(new ByteArrayOutputStream());

    Path corpus() throws IOException {
        Files.write(dir.resolve("a.litematic"), SchemContentsTest.litematic());
        Files.write(dir.resolve("b.schem"), SchemContentsTest.sponge(2));
        Files.write(dir.resolve("c.schematic"), SchemContentsTest.legacy());
        Files.write(dir.resolve("d.nbt"), "no schematic".getBytes());
        Files.write(dir.resolve("e.nbt"), SchemContentsTest.structure());
        return Files.write(dir.resolve("unique.tsv"), List.of(row("A", "a.litematic"), row("B", "b.schem"), row("C", "c.schematic"), row("D", "d.nbt"), row("E", "e.nbt"), row("F", "gone.schem")));
    }
    String row(String id, String file) { return id + "\t3\t1\t2\t5\t0\tsponge\t1\t" + dir.resolve(file); }
    static List<String> lines(Path f) throws IOException { return Files.readAllLines(f); }

    @Test
    void tables() throws Exception {
        Path out = dir.resolve("out");
        assertTrue(ContentsCensus.run(corpus(), out, 3, QUIET));
        List<String> kinds = lines(out.resolve("kinds.tsv"));
        assertEquals("kind\tdecision\tbuilds\tshare\toriginal\toriginal_share\tconverted\tconverted_share\tmap_cut\tmap_cut_share\tcells\tspecial\twhy", kinds.get(0));
        assertTrue(kinds.get(1).startsWith("dispenser\tNEEDED\t4\t100.00%\t4\t100.00%\t0\t-\t0\t-\t4\t0\t"), kinds.toString());
        assertTrue(kinds.get(4).startsWith("villager\tLEFT_OUT\t4\t100.00%\t"), kinds.toString());
        assertEquals(List.of("kind\titem\tbuilds\toriginal\tcells\tcount", "dispenser\tminecraft:water_bucket\t4\t4\t4\t4", "hopper_read\tminecraft:water_bucket\t4\t4\t4\t4", "minecart\tminecraft:minecart\t4\t4\t4\t4"),
            lines(out.resolve("items.tsv")));
        assertEquals(1 + 4 * 4, lines(out.resolve("builds.tsv")).size());
        assertTrue(lines(out.resolve("builds.tsv")).contains("B\toriginal\tminecart\t1"));
        assertEquals(List.of("reason\tfiles\toriginal\texample", "ZipException: Not in GZIP format\t1\t1\tD", "missing file\t1\t1\tF"), lines(out.resolve("errors.tsv")));
        assertEquals("6 builds listed, 4 read, 2 not (errors.tsv)", lines(out.resolve("summary.txt")).get(0));
    }

    /** Map cuts and conversions have lost their contents: they are counted apart, and so are the files that show it. */
    @Test
    void sources() throws Exception {
        // the same machine without its block entities and entities, from a map and from a converter in every format's way
        Nbt.CompoundTag bare = Nbt.readCompressed(new java.io.ByteArrayInputStream(SchemContentsTest.sponge(2)));
        bare.put("BlockEntities", new Nbt.ListTag()).put("Entities", new Nbt.ListTag());
        List<String> list = new ArrayList<>();
        for (Object[] f : new Object[][] {{"maps/x/builds/m1.schem", NbtWriter.gzip(bare)}, {"maps/x/builds/m2.schem", NbtWriter.gzip(bare)}, {"converted3/schem/c.schem", NbtWriter.gzip(bare)}, {"codex/o1.schem", SchemContentsTest.sponge(2)},
                {"codex/o2.schem", NbtWriter.gzip(bare)}, {"raw/o3.litematic", SchemContentsTest.litematic()}}) {
            Path p = dir.resolve("schematics/" + f[0]);
            Files.createDirectories(p.getParent());
            list.add(Files.write(p, (byte[]) f[1]).toString());
        }
        Path out = dir.resolve("out");
        ContentsCensus.run(Files.write(dir.resolve("files.txt"), list), out, 1, QUIET);
        assertTrue(lines(out.resolve("kinds.tsv")).get(1).startsWith("dispenser\tNEEDED\t2\t33.33%\t2\t66.67%\t0\t0.00%\t0\t0.00%\t2\t0\t"), lines(out.resolve("kinds.tsv")).toString());
        assertEquals(List.of("converted\tall\t1\t0\t0\t1\t1\t100.00%", "converted\tsponge\t1\t0\t0\t1\t1\t100.00%", "map_cut\tall\t2\t0\t0\t2\t2\t100.00%", "map_cut\tsponge\t2\t0\t0\t2\t2\t100.00%",
            "original\tall\t3\t2\t2\t3\t1\t33.33%", "original\tlitematic\t1\t1\t1\t1\t0\t0.00%", "original\tsponge\t2\t1\t1\t2\t1\t50.00%"), lines(out.resolve("sources.tsv")).stream().skip(1).toList());
        // the originals were read first
        List<String> order = lines(out.resolve("journal.tsv")).stream().filter(l -> l.startsWith("F")).map(l -> l.split("\t")[1]).toList();
        assertEquals(List.of("o1", "o2", "o3", "c", "m1", "m2"), order);
        assertEquals("[ORIGINAL, MAP_CUT, CONVERTED, ORIGINAL]", java.util.stream.Stream.of("/schematics/raw/a.schem", "/schematics/maps/b/a.schem", "/schematics/converted2/schem/a.schem", "/schematics/codex/mapsite/a.schem").map(ContentsCensus.Source::of).toList().toString());
    }

    /** What the positions are measured from, by groups: a wrong origin has to show. */
    @Test
    void originsShow() throws Exception {
        List<String> list = new ArrayList<>();
        for (int k = 0; k < 12; k++) {
            list.add(Files.write(dir.resolve("p" + k + ".schem"), SchemContentsTest.sponge(2)).toString());
            list.add(Files.write(dir.resolve("n" + k + ".litematic"), SchemContentsTest.litematic()).toString());
            // a writer of version 2 that measures from the corner, against what is taken in doubt
            Nbt.CompoundTag odd = Nbt.readCompressed(new java.io.ByteArrayInputStream(SchemContentsTest.sponge(2)));
            odd.put("Metadata", NbtWriter.c("WEOffsetX", 1)).put("Entities", NbtWriter.list(NbtWriter.c("Id", "minecraft:minecart", "Pos", NbtWriter.list(1.5, 1.0625, 2.5)),
                NbtWriter.c("Id", "minecraft:item_frame", "Pos", NbtWriter.list(1.5, 1.5, 2.97), "TileX", 1, "TileY", 1, "TileZ", 2)));
            list.add(Files.write(dir.resolve("o" + k + ".schem"), NbtWriter.gzip(odd)).toString());
        }
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        Path out = dir.resolve("out"), f = Files.write(dir.resolve("files.txt"), list);
        ContentsCensus.run(f, out, 1, new PrintStream(said));
        List<String> t = lines(out.resolve("origins.tsv"));
        assertTrue(t.contains("original\tsponge v2\t12\t24\t12\t12\t0\t0\t24\t0\tworld, by Offset\t12\t12\t24\t12\t"), t.toString());
        assertTrue(t.contains("original\tsponge v2\t12\t24\t12\t12\t0\t0\t24\t0\tbox corner\t0\t0\t0\t0\t"), t.toString());
        assertTrue(t.stream().anyMatch(l -> l.startsWith("original\tlitematic, negative size\t12\t24\t12\t12\t0\t0\t24\t0\tPosition\t12\t12\t24\t12\t")), t.toString());
        assertTrue(t.stream().anyMatch(l -> l.startsWith("original\tsponge v2, WorldEdit\t12\t24\t12\t12\t12\t0\t24\t0\tbox corner\t0\t12\t24\t12\t\"box corner\" puts more carts on rails")), t.toString());
        assertTrue(said.toString().contains("LOOK: \"box corner\""), said.toString());
        // the same after a restart, from the journal
        byte[] j = Files.readAllBytes(out.resolve("journal.tsv"));
        Files.write(out.resolve("journal.tsv"), java.util.Arrays.copyOf(j, j.length / 2));
        ContentsCensus.run(f, out, 2, QUIET);
        assertEquals(new java.util.TreeSet<>(t), new java.util.TreeSet<>(lines(out.resolve("origins.tsv"))));
    }

    /** A trial of the first files, then the rest. */
    @Test
    void aTrialFirst() throws Exception {
        Path list = corpus(), out = dir.resolve("out");
        System.setProperty("census.limit", "2");
        try { ContentsCensus.run(list, out, 1, QUIET); } finally { System.clearProperty("census.limit"); }
        assertEquals("6 builds listed, 2 read, 0 not (errors.tsv), 4 still to read", lines(out.resolve("summary.txt")).get(0));
        ContentsCensus.run(list, out, 1, QUIET);
        assertEquals("6 builds listed, 4 read, 2 not (errors.tsv)", lines(out.resolve("summary.txt")).get(0));
    }

    /** With a part of the corpus not mounted it must not look as if it had counted. */
    @Test
    void stopsWhenManyFilesAreMissing() throws Exception {
        List<String> list = new ArrayList<>();
        for (int k = 0; k < 7; k++) list.add(Files.write(dir.resolve("a" + k + ".schem"), SchemContentsTest.sponge(2)).toString());
        for (int k = 0; k < 3; k++) list.add("/nowhere/maps/x/b" + k + ".schem");
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        assertFalse(ContentsCensus.run(Files.write(dir.resolve("files.txt"), list), dir.resolve("out"), 1, new PrintStream(said)));
        assertTrue(said.toString().contains("/nowhere/maps: 3 of 3 missing") && said.toString().contains("STOPPED"), said.toString());
        assertFalse(Files.exists(dir.resolve("out/journal.tsv")));
        for (int k = 7; k < 13; k++) list.add(Files.write(dir.resolve("a" + k + ".schem"), SchemContentsTest.sponge(2)).toString());
        assertTrue(ContentsCensus.run(Files.write(dir.resolve("files.txt"), list), dir.resolve("out"), 1, QUIET));   // (3 of 16)
    }

    @Test
    void goesOnWhereItWasStopped() throws Exception {
        Path list = corpus(), whole = dir.resolve("whole"), cut = dir.resolve("cut");
        ContentsCensus.run(list, whole, 1, QUIET);
        byte[] journal = Files.readAllBytes(whole.resolve("journal.tsv"));
        Files.createDirectories(cut);
        for (int n = 0; n <= journal.length; n += 7) {   // killed at any byte
            Files.write(cut.resolve("journal.tsv"), java.util.Arrays.copyOf(journal, n));
            ContentsCensus.run(list, cut, 1, QUIET);
            for (String t : List.of("kinds.tsv", "items.tsv", "errors.tsv", "summary.txt")) assertEquals(lines(whole.resolve(t)), lines(cut.resolve(t)), t + " cut at " + n);
        }
        // the missing file turns up; what was read is not read again
        for (String f : List.of("a.litematic", "b.schem", "c.schematic", "e.nbt")) Files.delete(dir.resolve(f));
        Files.write(dir.resolve("gone.schem"), SchemContentsTest.sponge(3));
        ContentsCensus.run(list, whole, 2, QUIET);
        assertEquals("6 builds listed, 5 read, 1 not (errors.tsv)", lines(whole.resolve("summary.txt")).get(0));
    }

    /** Two runs in one directory would each read all files and double every number (found by the independent check). */
    @Test
    void oneRunAtATime() throws Exception {
        Path list = corpus(), out = dir.resolve("out");
        Files.createDirectories(out);
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        try (var f = java.nio.channels.FileChannel.open(out.resolve("journal.lock"), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE); var lock = f.lock()) {
            assertFalse(ContentsCensus.run(list, out, 1, new PrintStream(said)));
        }
        assertTrue(said.toString().contains("another census is at work"), said.toString());
        assertFalse(Files.exists(out.resolve("journal.tsv")));
        assertTrue(ContentsCensus.run(list, out, 1, QUIET));
    }

    /** A file that could not be opened is read by the next run. */
    @Test
    void whatCouldNotBeOpenedIsTriedAgain() throws Exception {
        Path a = Files.write(dir.resolve("a.litematic"), SchemContentsTest.litematic()), list = Files.write(dir.resolve("files.txt"), List.of(a.toString())), out = dir.resolve("out");
        Files.createDirectories(out);
        Files.writeString(out.resolve("journal.tsv"), "F\ta\t" + ContentsCensus.reason(new java.nio.file.AccessDeniedException(a.toString())) + "\t\t0\t0\t0\t0\t0\t0\t0\n");
        ContentsCensus.run(list, out, 1, QUIET);
        assertEquals("1 builds listed, 1 read, 0 not (errors.tsv)", lines(out.resolve("summary.txt")).get(0));
        // and one the disk failed on; but not a damaged one
        assertTrue(ContentsCensus.reason(new IOException("Input/output error")).startsWith("could not be read now"));
        assertFalse(ContentsCensus.reason(new java.io.EOFException()).startsWith("could not be read now"));
    }

    @Test
    void nothingIsCountedWhenNoFileIsThere() throws Exception {
        Path list = Files.write(dir.resolve("files.txt"), List.of("/nowhere/x.schem", "/nowhere/y.schem"));
        assertFalse(ContentsCensus.run(list, dir.resolve("none"), 1, QUIET));
        assertFalse(Files.exists(dir.resolve("none/kinds.tsv")));
    }

    @Test
    void theListsOfTheCorpus() throws Exception {
        Path f = dir.resolve("list");
        Files.write(f, List.of("/raw/ab12.litematic", "", "# note", "/raw/x y.schem", "/raw/ab12.litematic", "noend"));
        assertEquals("[Job[id=ab12, path=/raw/ab12.litematic], Job[id=x y, path=/raw/x y.schem], Job[id=noend, path=noend]]", ContentsCensus.jobs(f).toString());
        Files.write(f, List.of("/raw/a.schem\tok\tid1\t1\t1\t1\t1\t0\tsponge\t3120\t", "/raw/b.schem\terr\tno blocks", "/raw/c.schem\tok\tid1\t1\t1\t1\t1\t0\tsponge\t3120\t"));
        assertEquals("[Job[id=id1, path=/raw/a.schem]]", ContentsCensus.jobs(f).toString());
        Files.write(f, List.of("id\tsx\tpath", "id1\t1\t1\t1\t1\t0\tsponge\t1\t/raw/a.schem"));
        assertEquals("[Job[id=id1, path=/raw/a.schem]]", ContentsCensus.jobs(f).toString());
    }

    @Test
    void reasonsAreCountedTogether() {
        List<String> r = new ArrayList<>();
        for (Throwable e : List.of(new IOException("volume too large: 9x9x90"), new IllegalStateException(), new ArrayIndexOutOfBoundsException("Index -4 out of bounds for length 7\t!"))) r.add(ContentsCensus.reason(e));
        assertEquals(List.of("volume too large: #x#x#", "IllegalStateException", "ArrayIndexOutOfBoundsException: Index # out of bounds for length # !"), r);
    }
}
