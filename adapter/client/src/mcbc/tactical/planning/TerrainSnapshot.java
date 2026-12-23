package mcbc.tactical.planning;

import mcbc.tactical.model.BlockRegion;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/**
 * Immutable observation of one sample box (region plus margin). Each cell holds classification flags
 * and a palette index for its block id. A cell that was never set has no {@link #KNOWN} bit, so an
 * unobserved cell is UNKNOWN by default and planning fails closed. Cells outside build height are
 * known air.
 *
 * <p>Index order is canonical top-down: y descending, then z ascending, then x ascending.</p>
 */
public final class TerrainSnapshot {
    public static final int KNOWN = 1;
    public static final int AIR = 2;
    /** Fluid (source, flowing or waterlogged) or non-persistent leaves. */
    public static final int CLEARANCE = 4;
    public static final int BLOCK_ENTITY = 8;
    public static final int UNBREAKABLE = 16;
    public static final int FALLABLE = 32;
    public static final int FULL_CUBE = 64;
    public static final int TOOL_REQUIRED = 128;
    /** A falling block above this cell would fall into it (vanilla {@code FallingBlock.isFree}): air, fire, liquid, replaceable. */
    public static final int FALL_THROUGH = 256;
    public static final String AIR_ID = "minecraft:air";

    private final String dimensionKey;
    private final BlockRegion box;
    private final int buildMinY;
    private final int buildMaxY;
    private final Instant observedAt;
    private final boolean localBreakInProgress;
    private final int attachedEntities;
    private final int sizeX;
    private final int sizeZ;
    private final short[] flags;
    private final short[] ids;
    private final List<String> palette;

    private TerrainSnapshot(Builder builder) {
        this.dimensionKey = builder.dimensionKey;
        this.box = builder.box;
        this.buildMinY = builder.buildMinY;
        this.buildMaxY = builder.buildMaxY;
        this.observedAt = builder.observedAt;
        this.localBreakInProgress = builder.localBreakInProgress;
        this.attachedEntities = builder.attachedEntities;
        this.sizeX = builder.sizeX;
        this.sizeZ = builder.sizeZ;
        this.flags = builder.flags.clone();
        this.ids = builder.ids.clone();
        this.palette = List.copyOf(builder.palette);
    }

    public static Builder builder(String dimensionKey, BlockRegion box, int buildMinY, int buildMaxY, Instant observedAt) {
        return new Builder(dimensionKey, box, buildMinY, buildMaxY, observedAt);
    }

    public String dimensionKey() { return dimensionKey; }
    public BlockRegion box() { return box; }
    public int buildMinY() { return buildMinY; }
    public int buildMaxY() { return buildMaxY; }
    public Instant observedAt() { return observedAt; }
    public boolean localBreakInProgress() { return localBreakInProgress; }
    public int attachedEntities() { return attachedEntities; }
    public int cellCount() { return flags.length; }
    public int sizeX() { return sizeX; }
    public int sizeZ() { return sizeZ; }
    public List<String> palette() { return palette; }

    public int index(int x, int y, int z) {
        return canonicalIndex(box, sizeX, sizeZ, x, y, z);
    }

    public int flags(int index) {
        return flags[index] & 0xFFFF;
    }

    public int paletteIndex(int index) {
        return ids[index];
    }

    public String id(int index) {
        return palette.get(ids[index]);
    }

    static int canonicalIndex(BlockRegion box, int sizeX, int sizeZ, int x, int y, int z) {
        if (x < box.min().x() || x > box.max().x() || y < box.min().y() || y > box.max().y()
            || z < box.min().z() || z > box.max().z()) {
            throw new IllegalArgumentException("cell outside snapshot box");
        }
        return ((box.max().y() - y) * sizeZ + (z - box.min().z())) * sizeX + (x - box.min().x());
    }

    /** Single-use, single-thread builder; {@link #build()} copies its arrays. */
    public static final class Builder {
        private final String dimensionKey;
        private final BlockRegion box;
        private final int buildMinY;
        private final int buildMaxY;
        private final Instant observedAt;
        private final int sizeX;
        private final int sizeZ;
        private final short[] flags;
        private final short[] ids;
        private final ArrayList<String> palette = new ArrayList<>();
        private final HashMap<String, Integer> paletteIndex = new HashMap<>();
        private boolean localBreakInProgress;
        private int attachedEntities;

        private Builder(String dimensionKey, BlockRegion box, int buildMinY, int buildMaxY, Instant observedAt) {
            this.dimensionKey = Objects.requireNonNull(dimensionKey, "dimensionKey");
            this.box = Objects.requireNonNull(box, "box");
            this.observedAt = Objects.requireNonNull(observedAt, "observedAt");
            if (buildMinY > buildMaxY) throw new IllegalArgumentException("build height must be normalized");
            long cells = box.volumeSaturated();
            if (cells > MinePlanPolicy.MAX_SAMPLE_CELLS) throw new IllegalArgumentException("snapshot box exceeds sample cap");
            this.buildMinY = buildMinY;
            this.buildMaxY = buildMaxY;
            this.sizeX = box.max().x() - box.min().x() + 1;
            this.sizeZ = box.max().z() - box.min().z() + 1;
            this.flags = new short[(int) cells];
            this.ids = new short[(int) cells];
            intern(AIR_ID);
        }

        /** Stable palette index for a block id, for callers that cache it per block state. */
        public int intern(String id) {
            Objects.requireNonNull(id, "id");
            Integer existing = paletteIndex.get(id);
            if (existing != null) return existing;
            if (palette.size() >= Short.MAX_VALUE) throw new IllegalStateException("snapshot palette is full");
            palette.add(id);
            paletteIndex.put(id, palette.size() - 1);
            return palette.size() - 1;
        }

        public Builder set(int x, int y, int z, int cellFlags, String id) {
            return setInterned(x, y, z, cellFlags, intern(id));
        }

        /** Record one observed cell; {@link #KNOWN} is implied. */
        public Builder setInterned(int x, int y, int z, int cellFlags, int paletteId) {
            if (y < buildMinY || y > buildMaxY) throw new IllegalArgumentException("cell outside build height");
            if (paletteId < 0 || paletteId >= palette.size()) throw new IllegalArgumentException("unknown palette index");
            int index = canonicalIndex(box, sizeX, sizeZ, x, y, z);
            if ((cellFlags & ~0xFFFF) != 0) throw new IllegalArgumentException("unknown cell flag bits");
            flags[index] = (short) (cellFlags | KNOWN);
            ids[index] = (short) paletteId;
            return this;
        }

        public Builder localBreakInProgress(boolean value) {
            localBreakInProgress = value;
            return this;
        }

        public Builder attachedEntities(int count) {
            if (count < 0) throw new IllegalArgumentException("attached entity count must not be negative");
            attachedEntities = count;
            return this;
        }

        public TerrainSnapshot build() {
            // Outside build height nothing can exist: known air, never unknown.
            int layers = flags.length / (sizeZ * sizeX);
            for (int layer = 0; layer < layers; layer++) {
                long y = (long) box.max().y() - layer;
                if (y >= buildMinY && y <= buildMaxY) continue;
                int start = layer * sizeZ * sizeX;
                for (int i = 0; i < sizeZ * sizeX; i++) {
                    flags[start + i] = (short) (KNOWN | AIR | FALL_THROUGH);
                    ids[start + i] = 0;
                }
            }
            return new TerrainSnapshot(this);
        }
    }
}
