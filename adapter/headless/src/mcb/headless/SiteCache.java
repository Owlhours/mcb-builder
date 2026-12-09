package mcb.headless;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import mcb.env.Env;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;

/**
 * (javaspeed, survival env) MCBX_SITECACHE=&lt;dir&gt;: the generated chunks of a survival site, kept from the first run of
 * a (world seed, site) and loaded by later runs instead of generated again (the generation of the site is 10-13 s of
 * server-thread CPU per build, in cold code, and the JIT's work on top).
 *
 * First run of a site: right after the site's chunks exist ({@link SurvivalRun#loadAll}'s first loop) and before the
 * first settle tick, the world is saved and the region, entity and POI files of the site's regions are copied to
 * {@code <dir>/<wseed>_<x0>_<z0>_<x1>_<z1>/}, with a sidecar of what a world file does not hold: the game's entity id
 * counter and seed uniquifier, the detrand agent's counters and drop random, the level's random, and for every entity
 * its id, its place in the level's entity order and tick order, and the state of its own random.
 * Later runs: the files are copied into the fresh universe before the site is pinned (only if none of them exists
 * there yet; else this run generates as usual), the server then loads the chunks, and at the same point - before the
 * first settle tick - the pending entity loads are taken in and the sidecar is applied. From there on the unchanged
 * code runs: settle ticks, terrain restore, hut, the build.
 *
 * What is NOT guaranteed by construction and has to be shown by the identity check (rows; traces up to order inside a
 * tick): the order of same-tick scheduled ticks after a load, identity hashes of objects first hashed during
 * generation, and chunks generated later next to loaded ones. Off unless the variable is set.
 */
public final class SiteCache {
    private SiteCache() { }
    static final String DIR = System.getenv("MCBX_SITECACHE");
    public static final boolean ON = DIR != null && !DIR.isBlank();
    /** "", "saved", "loaded", or "off: reason" (the row's terrain note is not touched; this goes to stderr and the .perf side log). */
    public static String note = "";
    private static Path dir;
    private static boolean loading;
    private static final int MARGIN = 12;   // chunks round the site whose regions are kept (generation reaches 8 chunks out)

    private static Path siteDir(long wseed, int x0, int z0, int x1, int z1) { return Path.of(DIR).resolve(wseed + "_" + x0 + "_" + z0 + "_" + x1 + "_" + z1); }
    private static Path root(Env env) { return env.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize(); }

    /** Before the site is pinned: a kept site's files go into the universe. */
    public static void before(Env env, long wseed, int x0, int z0, int x1, int z1) {
        note = ""; loading = false;
        if (!ON) return;
        try {
            dir = siteDir(wseed, x0, z0, x1, z1);
            if (!Files.exists(dir.resolve("site.txt"))) return;
            Path root = root(env), files = dir.resolve("files");
            List<Path> rel = new ArrayList<>();
            try (var s = Files.walk(files)) { s.filter(Files::isRegularFile).forEach(p -> rel.add(files.relativize(p))); }
            for (Path r : rel) if (Files.exists(root.resolve(r))) { note = "off: " + r + " exists in the universe already"; System.err.println("mcbx: MCBX_SITECACHE " + note); return; }
            for (Path r : rel) { Files.createDirectories(root.resolve(r).getParent()); Files.copy(files.resolve(r), root.resolve(r)); }
            loading = true;
        } catch (IOException e) { throw new IllegalStateException("MCBX_SITECACHE: " + e, e); }
    }

    /** Right after the site's chunks exist, before the first settle tick: keep the site (first run) or apply the sidecar (later runs). */
    public static void afterChunks(Env env, int x0, int z0, int x1, int z1) {
        if (!ON || note.startsWith("off")) return;
        try {
            if (loading) { apply(env); note = "loaded"; }
            else { save(env, x0, z0, x1, z1); note = "saved"; }
            System.err.println("mcbx: MCBX_SITECACHE " + note + " " + dir.getFileName());
        } catch (IOException | ReflectiveOperationException e) { throw new IllegalStateException("MCBX_SITECACHE: " + e, e); }
    }

    // ---------------------------------------------------------------- first run
    private static void save(Env env, int x0, int z0, int x1, int z1) throws IOException, ReflectiveOperationException {
        ServerLevel level = env.level;
        StringBuilder sb = new StringBuilder();
        sb.append("entityCounter ").append(entityCounter().get()).append('\n');
        sb.append("uniquifier ").append(uniquifier().get()).append('\n');
        sb.append("levelRandom ").append(randomState(level.getRandom())).append('\n');
        Class<?> hook = hook();
        if (hook != null) {
            sb.append("hook.entitySeed ").append(longField(hook, "entitySeed").getLong(null)).append('\n');
            sb.append("hook.fixedSeed ").append(longField(hook, "fixedSeed").getLong(null)).append('\n');
            sb.append("hook.R ").append(randomState((RandomSource) field(hook, "R").get(null))).append('\n');
        }
        for (Entity e : level.getAllEntities()) sb.append("entity ").append(e.getUUID()).append(' ').append(e.getId()).append(' ').append(randomState(e.getRandom()))
            .append(' ').append(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath()).append(' ').append(e.blockPosition().getX()).append(' ').append(e.blockPosition().getY()).append(' ').append(e.blockPosition().getZ()).append('\n');
        for (Object e : tickMap(level, "active").values()) sb.append("active ").append(((Entity) e).getUUID()).append('\n');
        // the world as it is now, on disk
        level.save(null, true, false);
        Path root = root(env), tmp = dir.resolveSibling(dir.getFileName() + ".tmp" + ProcessHandle.current().pid());
        int rx0 = ((x0 >> 4) - MARGIN) >> 5, rx1 = ((x1 >> 4) + MARGIN) >> 5, rz0 = ((z0 >> 4) - MARGIN) >> 5, rz1 = ((z1 >> 4) + MARGIN) >> 5;
        List<Path> keep = new ArrayList<>();
        try (var s = Files.walk(root)) {
            s.filter(Files::isRegularFile).forEach(p -> {
                String n = p.getFileName().toString();
                if (!n.startsWith("r.") || !n.endsWith(".mca")) return;
                String[] q = n.split("\\.");
                try { int rx = Integer.parseInt(q[1]), rz = Integer.parseInt(q[2]); if (rx >= rx0 && rx <= rx1 && rz >= rz0 && rz <= rz1) keep.add(p); }
                catch (RuntimeException ex) { /* not a region file name */ }
            });
        }
        for (Path p : keep) { Path t = tmp.resolve("files").resolve(root.relativize(p)); Files.createDirectories(t.getParent()); Files.copy(p, t, StandardCopyOption.REPLACE_EXISTING); }
        Files.createDirectories(tmp);
        Files.writeString(tmp.resolve("site.txt"), sb.toString());
        if (Files.exists(dir)) { try (var s = Files.walk(tmp)) { s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); } return; }   // another run was first
        Files.createDirectories(dir.getParent());
        Files.move(tmp, dir, StandardCopyOption.ATOMIC_MOVE);
    }

    // ---------------------------------------------------------------- later runs
    private static void apply(Env env) throws IOException, ReflectiveOperationException {
        ServerLevel level = env.level;
        // entities read from disk wait in the entity manager's inbox until it ticks; generated chunks have theirs at once
        Object manager = field(ServerLevel.class, "entityManager").get(level);
        // (their region read is answered through a queue on the server thread's own task list: run that list, as the
        // server does between ticks, until the inbox has them)
        java.lang.reflect.Method runAll = null;
        for (Class<?> k = env.server.getClass(); k != null && runAll == null; k = k.getSuperclass()) {
            try { runAll = k.getDeclaredMethod("runAllTasks"); runAll.setAccessible(true); } catch (NoSuchMethodException e) { /* up */ }
        }
        for (int i = 0; i < 8; i++) {
            if (runAll != null) runAll.invoke(env.server);
            int guard = 0;
            while (level.getChunkSource().pollTask() && ++guard < 10000) { }
            manager.getClass().getMethod("tick").invoke(manager);
        }
        Map<UUID, Entity> have = new HashMap<>();
        for (Entity e : level.getAllEntities()) have.put(e.getUUID(), e);
        List<String[]> ents = new ArrayList<>();
        List<UUID> active = new ArrayList<>();
        Class<?> hook = hook();
        for (String l : Files.readAllLines(dir.resolve("site.txt"))) {
            String[] p = l.split(" ");
            switch (p[0]) {
                case "entityCounter" -> entityCounter().set(Integer.parseInt(p[1]));
                case "uniquifier" -> uniquifier().set(Long.parseLong(p[1]));
                case "levelRandom" -> setRandom(level.getRandom(), p, 1);
                case "hook.entitySeed" -> { if (hook != null) longField(hook, "entitySeed").setLong(null, Long.parseLong(p[1])); }
                case "hook.fixedSeed" -> { if (hook != null) longField(hook, "fixedSeed").setLong(null, Long.parseLong(p[1])); }
                case "hook.R" -> { if (hook != null) setRandom((RandomSource) field(hook, "R").get(null), p, 1); }
                case "entity" -> ents.add(p);
                case "active" -> active.add(UUID.fromString(p[1]));
                default -> { }
            }
        }
        if (ents.size() != have.size()) {
            StringBuilder why = new StringBuilder("MCBX_SITECACHE " + dir.getFileName() + ": " + have.size() + " entities loaded, " + ents.size() + " kept; not loaded:");
            for (String[] p : ents) if (!have.containsKey(UUID.fromString(p[1])) && p.length > 9) {
                int ex = Integer.parseInt(p[7]), ez = Integer.parseInt(p[9]);
                why.append(' ').append(p[6]).append('@').append(ex).append(',').append(p[8]).append(',').append(ez).append("(chunk ").append(ex >> 4).append(',').append(ez >> 4)
                    .append(level.hasChunk(ex >> 4, ez >> 4) ? " loaded" : " NOT loaded").append(')');
            }
            throw new IllegalStateException(why.toString());
        }
        // ids, the level's entity order (by id map) and the entities' own randoms as they were
        Object lookup = field(manager.getClass(), "visibleEntityStorage").get(manager);
        @SuppressWarnings("unchecked") it.unimi.dsi.fastutil.ints.Int2ObjectMap<Object> byId = (it.unimi.dsi.fastutil.ints.Int2ObjectMap<Object>) field(lookup.getClass(), "byId").get(lookup);
        byId.clear();
        for (String[] p : ents) {
            Entity e = have.get(UUID.fromString(p[1]));
            if (e == null) throw new IllegalStateException("MCBX_SITECACHE " + dir.getFileName() + ": entity " + p[1] + " was not loaded");
            e.setId(Integer.parseInt(p[2]));
            setRandom(e.getRandom(), p, 3);
            byId.put(e.getId(), e);
        }
        for (String name : new String[] {"active", "passive"}) {
            it.unimi.dsi.fastutil.ints.Int2ObjectMap<Object> m = tickMap(level, name);
            List<Object> now = new ArrayList<>(m.values());
            m.clear();
            if (name.equals("active")) { for (UUID u : active) { Entity e = have.get(u); if (e != null && now.remove(e)) m.put(e.getId(), e); } }
            for (Object e : now) m.put(((Entity) e).getId(), e);
        }
        // (no player yet: nobody tracks an entity, so the chunk map's tracking table is empty; checked)
        Object chunkMap = level.getChunkSource().chunkMap;
        Object tracked = field(chunkMap.getClass(), "entityMap").get(chunkMap);
        if (!((it.unimi.dsi.fastutil.ints.Int2ObjectMap<?>) tracked).isEmpty()) {
            @SuppressWarnings("unchecked") it.unimi.dsi.fastutil.ints.Int2ObjectMap<Object> tm = (it.unimi.dsi.fastutil.ints.Int2ObjectMap<Object>) tracked;
            List<Object> vals = new ArrayList<>(tm.values());
            tm.clear();
            Field ent = null;
            for (Object t : vals) {
                if (ent == null) ent = field(t.getClass(), "entity");
                tm.put(((Entity) ent.get(t)).getId(), t);
            }
        }
    }

    // ---------------------------------------------------------------- reflection
    private static Field field(Class<?> c, String name) throws NoSuchFieldException {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try { Field f = k.getDeclaredField(name); f.setAccessible(true); return f; } catch (NoSuchFieldException e) { /* up */ }
        }
        throw new NoSuchFieldException(c.getName() + "." + name);
    }
    private static Field longField(Class<?> c, String name) throws NoSuchFieldException { return field(c, name); }
    private static Class<?> hook() { try { return Class.forName("DetRandHook"); } catch (ClassNotFoundException e) { return null; } }
    private static AtomicInteger entityCounter() throws ReflectiveOperationException { return (AtomicInteger) field(ServerLevel.class, "ENTITY_COUNTER").get(null); }
    private static AtomicLong uniquifier() throws ReflectiveOperationException { return (AtomicLong) field(Class.forName("net.minecraft.world.level.levelgen.RandomSupport"), "SEED_UNIQUIFIER").get(null); }
    @SuppressWarnings("unchecked")
    private static it.unimi.dsi.fastutil.ints.Int2ObjectMap<Object> tickMap(ServerLevel level, String name) throws ReflectiveOperationException {
        Object list = field(ServerLevel.class, "entityTickList").get(level);
        return (it.unimi.dsi.fastutil.ints.Int2ObjectMap<Object>) field(list.getClass(), name).get(list);
    }
    /** "<seed> <have gaussian 0|1> <gaussian bits>" of a LegacyRandomSource ("- 0 0" for any other kind). */
    private static String randomState(RandomSource r) throws ReflectiveOperationException {
        if (!(r instanceof net.minecraft.world.level.levelgen.LegacyRandomSource)) return "- 0 0";
        AtomicLong seed = (AtomicLong) field(r.getClass(), "seed").get(r);
        Object g = field(r.getClass(), "gaussianSource").get(r);
        return seed.get() + " " + (field(g.getClass(), "haveNextNextGaussian").getBoolean(g) ? 1 : 0) + " " + Double.doubleToRawLongBits(field(g.getClass(), "nextNextGaussian").getDouble(g));
    }
    private static void setRandom(RandomSource r, String[] p, int i) throws ReflectiveOperationException {
        if (p[i].equals("-") || !(r instanceof net.minecraft.world.level.levelgen.LegacyRandomSource)) return;
        ((AtomicLong) field(r.getClass(), "seed").get(r)).set(Long.parseLong(p[i]));
        Object g = field(r.getClass(), "gaussianSource").get(r);
        field(g.getClass(), "haveNextNextGaussian").setBoolean(g, p[i + 1].equals("1"));
        field(g.getClass(), "nextNextGaussian").setDouble(g, Double.longBitsToDouble(Long.parseLong(p[i + 2])));
    }
}
