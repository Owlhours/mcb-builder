package mcb.headless;

import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicLong;
import mcb.env.BotClient;
import mcb.env.Env;

/**
 * (simsurv DET, MCB_DETPROBE=&lt;dir&gt;) A per-tick line of the world's hidden state, written to
 * {@code <dir>/<build>.probe}, so that two runs of the same build can be compared line by line and the first tick at
 * which (and the quantity in which) they part found: game time, the level's random (seed), the random-tick LCG
 * (randValue), the player's random, loaded chunk holders, entities, scheduled block / fluid ticks, the player's position.
 * Diagnostics only; reads, never draws.
 */
public final class DetProbe {
    private DetProbe() { }
    static final String DIR = System.getenv("MCB_DETPROBE");
    static PrintWriter out;
    static Field seedF, randValueF;

    static void open(String build) {
        if (DIR == null) return;
        init();
        try {
            java.nio.file.Files.createDirectories(java.nio.file.Paths.get(DIR));
            out = new PrintWriter(new java.io.BufferedWriter(new java.io.FileWriter(DIR + "/" + build + ".probe")));
            out.println("# tick gametime levelrand randvalue playerrand chunks entities blockticks fluidticks px py pz");
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    static void init() {
        try {
            seedF = net.minecraft.world.level.levelgen.LegacyRandomSource.class.getDeclaredField("seed"); seedF.setAccessible(true);
            randValueF = net.minecraft.world.level.Level.class.getDeclaredField("randValue"); randValueF.setAccessible(true);
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    static long seed(Object r) {
        try { return r instanceof net.minecraft.world.level.levelgen.LegacyRandomSource ? ((AtomicLong) seedF.get(r)).get() : -1; }
        catch (IllegalAccessException e) { return -2; }
    }

    static void line(String tag, long tick, Env env, BotClient c) {
        if (out == null) return;
        var lv = env.level;
        int ents = 0;
        for (var e : lv.getAllEntities()) ents++;
        try {
            out.println(tag + " " + tick + " " + lv.getGameTime() + " " + seed(lv.getRandom()) + " " + randValueF.getInt(lv) + " " + (c == null ? 0 : seed(c.player.getRandom()))
                + " " + lv.getChunkSource().getLoadedChunksCount() + " " + ents + " " + lv.getBlockTicks().count() + " " + lv.getFluidTicks().count()
                + (c == null ? "" : String.format(" %.6f %.6f %.6f", c.player.getX(), c.player.getY(), c.player.getZ())));
        } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    /** One line per chunk over the area: its block content hash (all sections), right after generation. */
    static String build;
    static void gen(Env env, String tag, int x0, int z0, int x1, int z1) {
        if (DIR == null) return;
        init();
        try {
            java.nio.file.Files.createDirectories(java.nio.file.Paths.get(DIR));
            try (PrintWriter w = new PrintWriter(new java.io.BufferedWriter(new java.io.FileWriter(DIR + "/" + build + "." + tag)))) {
                var lv = env.level;
                int ents = 0;
                for (var e : lv.getAllEntities()) ents++;
                w.println("# entities " + ents + " blockticks " + lv.getBlockTicks().count() + " fluidticks " + lv.getFluidTicks().count() + " chunks " + lv.getChunkSource().getLoadedChunksCount()
                    + " levelrand " + seed(lv.getRandom()) + " idhash " + System.identityHashCode(new Object()));
                for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                    var ch = lv.getChunk(cx, cz);
                    long h = 0;
                    for (var sec : ch.getSections())
                        for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
                            h = h * 31 + net.minecraft.world.level.block.Block.getId(sec.getBlockState(x, y, z));
                    w.println(cx + " " + cz + " " + Long.toHexString(h));
                }
            }
            if (System.getenv("MCB_DETPROBE_DUMP") != null)
                try (java.io.DataOutputStream o = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new java.util.zip.GZIPOutputStream(new java.io.FileOutputStream(DIR + "/" + build + "." + tag + ".bin.gz")), 1 << 16))) {
                    var lv = env.level;
                    o.writeInt(x0 >> 4); o.writeInt(z0 >> 4); o.writeInt(x1 >> 4); o.writeInt(z1 >> 4); o.writeInt(lv.getMinY()); o.writeInt(lv.getMaxY());
                    for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                        var ch = lv.getChunk(cx, cz);
                        for (var sec : ch.getSections())
                            for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
                                o.writeShort(net.minecraft.world.level.block.Block.getId(sec.getBlockState(x, y, z)));
                    }
                }
        } catch (java.io.IOException e) { throw new IllegalStateException(e); }
    }

    /** (loadAll's settle ticks) one line per tick to <build>.settle: level random, randValue, entity state hash. */
    static PrintWriter settle;
    static void settleLine(Env env, int i) {
        if (DIR == null) return;
        try {
            if (settle == null) settle = new PrintWriter(new java.io.BufferedWriter(new java.io.FileWriter(DIR + "/" + build + ".settle")));
            var lv = env.level;
            long h = 0; int n = 0;
            StringBuilder types = new StringBuilder();
            for (var e : lv.getAllEntities()) {
                n++;
                h = h * 31 + Double.hashCode(e.getX()) * 7 + Double.hashCode(e.getY()) * 13 + Double.hashCode(e.getZ()) + seed(e.getRandom());
                if (i == 0) types.append(' ').append(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath());
            }
            java.lang.reflect.Field uq = Class.forName("net.minecraft.world.level.levelgen.RandomSupport").getDeclaredField("SEED_UNIQUIFIER"); uq.setAccessible(true);
            settle.println(i + " " + seed(lv.getRandom()) + " " + randValueF.getInt(lv) + " " + n + " " + Long.toHexString(h) + " idhash " + System.identityHashCode(new Object()) + " uniq " + ((AtomicLong) uq.get(null)).get() + types);
            if (i <= 12) for (var e : lv.getAllEntities())
                settle.println("  e " + i + " " + e.getId() + " " + net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath()
                    + String.format(" %.5f %.5f %.5f ", e.getX(), e.getY(), e.getZ()) + seed(e.getRandom()) + " " + e.getUUID());
            settle.flush();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    static void close() { if (out != null) { out.close(); out = null; } }
}
