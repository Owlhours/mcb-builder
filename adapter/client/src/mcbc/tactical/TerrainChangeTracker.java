package mcbc.tactical;

import mcbc.tactical.model.BlockRegion;

/**
 * Invalidates a displayed Mine plan: any block update inside the watched sample box, or any chunk
 * column replaced over it, bumps a generation. It is only a fast staleness hint; correctness never
 * depends on it, because confirmation re-samples and requires the identical plan digest.
 * Client thread only.
 */
final class TerrainChangeTracker {
    private boolean watching;
    private int minX;
    private int minY;
    private int minZ;
    private int maxX;
    private int maxY;
    private int maxZ;
    private long generation;

    void watch(BlockRegion box) {
        minX = box.min().x();
        minY = box.min().y();
        minZ = box.min().z();
        maxX = box.max().x();
        maxY = box.max().y();
        maxZ = box.max().z();
        watching = true;
    }

    void clear() {
        watching = false;
    }

    boolean watching() {
        return watching;
    }

    void blockChanged(int x, int y, int z) {
        if (watching && x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ) generation++;
    }

    /** A chunk column (16x16, full height) arrived or was replaced. */
    void chunkReplaced(int minBlockX, int minBlockZ) {
        if (!watching) return;
        long chunkMaxX = (long) minBlockX + 15;
        long chunkMaxZ = (long) minBlockZ + 15;
        if (minBlockX <= maxX && chunkMaxX >= minX && minBlockZ <= maxZ && chunkMaxZ >= minZ) generation++;
    }

    long generation() {
        return generation;
    }
}
