package mcb.headless;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import mcb.env.Env;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * (survival env, MCB_SURV_TERRAIN) The generated terrain of a site's neighbourhood as a block snapshot, so that runs at
 * the same site start from exactly the same world. File {@code <dir>/<wseed>_<x0>_<z0>_<x1>_<z1>.mcbterr} (gzip):
 * magic "MCBTERR1", then ints x0 y0 z0 nx ny nz (world coordinates of the minimum corner, size), then nx*ny*nz ints:
 * Java block state ids of 26.2 (Block.getId; the same table as the corpus' states.tsv), order x fastest, then z, then y.
 * y covers the lowest ground in the area - 24 up to the highest ground + 40 (clamped to the world).
 * First run of a site: written. Later runs: every cell that differs is set back (no neighbour updates, no drops), and
 * every entity but players in the area is removed (worldgen animals differ between runs too).
 */
public final class TerrainCache {
    private TerrainCache() { }

    /** Returns "saved", "restored N" or "" (nothing to do). */
    public static String apply(Env env, Path dir, long wseed, int x0, int z0, int x1, int z1) {
        var level = env.level;
        try {
            Files.createDirectories(dir);
            Path f = dir.resolve(wseed + "_" + x0 + "_" + z0 + "_" + x1 + "_" + z1 + ".mcbterr");
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            if (!Files.exists(f)) {
                int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                for (int x = x0; x <= x1; x += 2) for (int z = z0; z <= z1; z += 2) {
                    int h = level.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z);
                    lo = Math.min(lo, h); hi = Math.max(hi, h);
                }
                int y0 = Math.max(level.getMinY(), lo - 24), y1 = Math.min(level.getMaxY(), hi + 40);
                int nx = x1 - x0 + 1, ny = y1 - y0 + 1, nz = z1 - z0 + 1;
                Path tmp = dir.resolve(f.getFileName() + tmpTag());
                try (DataOutputStream o = new DataOutputStream(new java.io.BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp)), 1 << 16))) {
                    o.writeBytes("MCBTERR1");
                    o.writeInt(x0); o.writeInt(y0); o.writeInt(z0); o.writeInt(nx); o.writeInt(ny); o.writeInt(nz);
                    for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) for (int x = x0; x <= x1; x++) o.writeInt(Block.getId(level.getBlockState(p.set(x, y, z))));
                }
                Files.move(tmp, f, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                clearEntities(env, x0, z0, x1, z1);
                return "saved";
            }
            long n = 0;
            try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(new GZIPInputStream(Files.newInputStream(f)), 1 << 16))) {
                byte[] m = new byte[8]; in.readFully(m);
                if (!"MCBTERR1".equals(new String(m, java.nio.charset.StandardCharsets.US_ASCII))) throw new java.io.IOException("not a terrain file");
                int ax = in.readInt(), ay = in.readInt(), az = in.readInt(), nx = in.readInt(), ny = in.readInt(), nz = in.readInt();
                for (int y = ay; y < ay + ny; y++) for (int z = az; z < az + nz; z++) for (int x = ax; x < ax + nx; x++) {
                    int id = in.readInt();
                    if (Block.getId(level.getBlockState(p.set(x, y, z))) != id) { level.setBlock(p, Block.stateById(id), 2 | 16); n++; }
                }
            }
            clearEntities(env, x0, z0, x1, z1);
            for (int i = 0; i < 20; i++) env.tickServer();
            return "restored " + n;
        } catch (java.io.IOException e) {
            return "error " + e.getMessage();
        }
    }

    /** (javaspeed) Temp-file suffix unique across JVMs and across boxes sharing the directory (pids repeat between
     *  boxes, so ".tmp<pid>" alone could make two boxes write one temp file). Only the write path changes. */
    static String tmpTag() {
        String host = "";
        try { host = Files.readString(Path.of("/proc/sys/kernel/hostname")).trim(); } catch (Exception e) { /* the time part still separates */ }
        return ".tmp" + ProcessHandle.current().pid() + "-" + host.replaceAll("[^A-Za-z0-9_.-]", "_") + "-" + Long.toHexString(System.nanoTime());
    }

    static void clearEntities(Env env, int x0, int z0, int x1, int z1) {
        for (net.minecraft.world.entity.Entity e : com.google.common.collect.Lists.newArrayList(env.level.getAllEntities()))
            if (!(e instanceof net.minecraft.server.level.ServerPlayer) && e.getX() >= x0 - 16 && e.getX() <= x1 + 16 && e.getZ() >= z0 - 16 && e.getZ() <= z1 + 16) e.discard();
    }
}
