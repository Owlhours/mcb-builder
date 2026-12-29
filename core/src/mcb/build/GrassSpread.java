package mcb.build;

import java.util.ArrayDeque;
import java.util.BitSet;

/**
 * Where grass gets to on its own, so that dirt in a grass_block cell will do. The game's rule
 * (SpreadingSnowyBlock): a lit grass block (brightness 9 above it) turns dirt at dx, dz -1..1 and dy -3..+1 from it into
 * grass, unless that dirt is covered (the block above keeps the light off its top face, or is water). The dirt itself
 * needs no light; to spread further it does.
 * <p>"Lit" is taken as open to the sky (nothing with a body above it, slabs and stairs included; glass and leaves
 * aside): a cell that only torches or a side opening light is not counted as a source, so it is reported rather than
 * hidden.
 */
public final class GrassSpread {
    private GrassSpread() { }

    /** How far above the box the sky is looked for (more than a world's height). */
    static final int SKY = 400;

    /**
     * The target's grass_block cells that are open (not covered: those are {@link Judge#grassAsDirt}'s) and that grass can
     * reach step by step, in the finished build.
     *
     * @param now   the box's states as they are (as {@link Target#ids}): a grass block standing in a grass or dirt cell
     *              is a place to spread from
     * @param world the states round the box, in box coordinates (only asked outside the box)
     */
    public static BitSet reach(Target t, char[] now, BlockView world) { return reach(t, now, world, false); }

    /** As {@link #reach} for a box that has been built (the judge's question): a cell that holds neither dirt nor grass
     *  passes nothing on. */
    public static BitSet reachBuilt(Target t, char[] now, BlockView world) { return reach(t, now, world, true); }

    private static BitSet reach(Target t, char[] now, BlockView world, boolean built) { return new Field(t, now, world, built).grass(); }

    /** The box with where grass is and gets to. A grass block more only adds the cells it reaches itself ({@link #from}), so that trying one does not go over
     *  the whole box again ("HeighTown", 80 x 46 x 79 with much grass, held the game up for minutes). */
    private static final class Field {
        private final Target t;
        private final Sky sky;
        /** Cells that grass can be on; those it is on or gets to. */
        private final BitSet takes = new BitSet(), got = new BitSet();

        Field(Target t, char[] now, BlockView world, boolean built) {
            this.t = t;
            this.sky = new Sky(t, world);
            StateInfo.init();
            final int grass = StateInfo.block[StateInfo.defaultState("grass_block")], dirt = StateInfo.block[StateInfo.defaultState("dirt")];
            final ArrayDeque<int[]> from = new ArrayDeque<>();
            for (int y = 0; y < t.sy; y++) for (int z = 0; z < t.sz; z++) for (int x = 0; x < t.sx; x++) {
                int i = t.index(x, y, z), a = t.ids[i];
                if (a == 0 || StateInfo.block[a] != grass && StateInfo.block[a] != dirt || covered(t, world, x, y, z)) continue;
                if (built && (now[i] == 0 || StateInfo.block[now[i]] != grass && StateInfo.block[now[i]] != dirt)) continue;
                takes.set(i);
                if (now[i] != 0 && StateInfo.block[now[i]] == grass) { got.set(i); if (sky.lit(x, y, z)) from.add(new int[] {x, y, z}); }
            }
            // grass outside the box: every place a cell of the box can be reached from
            for (int i = takes.nextSetBit(0); i >= 0; i = takes.nextSetBit(i + 1)) {
                if (got.get(i)) continue;
                int x = i % t.sx, y = i / (t.sx * t.sz), z = (i / t.sx) % t.sz;
                search:
                for (int dy = -1; dy <= 3; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                    int sx = x + dx, sy = y + dy, sz = z + dz;
                    if (inBox(t, sx, sy, sz)) continue;
                    int s = world.stateAt(sx, sy, sz);
                    if (s == 0 || StateInfo.block[s] != grass || covered(t, world, sx, sy, sz) || !sky.lit(sx, sy, sz)) continue;
                    got.set(i);
                    if (sky.lit(x, y, z)) from.add(new int[] {x, y, z});
                    break search;
                }
            }
            spread(from, got, null);
        }

        /** What a grass block at cell {@code i} would add: that cell, and all that grass gets to from there and does not without it. */
        BitSet from(int i) {
            final BitSet more = new BitSet();
            final ArrayDeque<int[]> from = new ArrayDeque<>();
            int x = i % t.sx, y = i / (t.sx * t.sz), z = (i / t.sx) % t.sz;
            more.set(i);
            if (sky.lit(x, y, z)) from.add(new int[] {x, y, z});
            spread(from, more, got);
            return more;
        }

        /** Step by step from there into {@code into}, but not to what is in {@code besides}. */
        private void spread(ArrayDeque<int[]> from, BitSet into, BitSet besides) {
            while (!from.isEmpty()) {
                int[] s = from.remove();
                for (int dy = -3; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                    int x = s[0] + dx, y = s[1] + dy, z = s[2] + dz;
                    if (!inBox(t, x, y, z)) continue;
                    int i = t.index(x, y, z);
                    if (!takes.get(i) || into.get(i) || besides != null && besides.get(i)) continue;
                    into.set(i);
                    if (sky.lit(x, y, z)) from.add(new int[] {x, y, z});
                }
            }
        }

        /** The target's grass cells among those it gets to. */
        BitSet grass() {
            final int grass = StateInfo.block[StateInfo.defaultState("grass_block")];
            BitSet out = (BitSet) got.clone();
            for (int i = out.nextSetBit(0); i >= 0; i = out.nextSetBit(i + 1)) if (StateInfo.block[t.ids[i]] != grass) out.clear(i);
            return out;
        }

        /** The cell of {@code unreached} (which it loses with all it reaches) gets a grass block. */
        void put(int i, BitSet unreached) {
            BitSet more = from(i);
            got.or(more);
            unreached.andNot(more);
        }
    }

    /**
     * How a survival build gets its grass: {@code dirt} are the grass cells to build with dirt, {@code unreached} the open
     * ones among them that grass will never get to (empty = all of them turn by themselves).
     */
    public record Plan(BitSet dirt, BitSet unreached, int wanting) {
        /** For the player; null when nothing is built with dirt. {@code ox, oy, oz}: the box's corner in the world. */
        public String text(Target t, int ox, int oy, int oz) {
            if (dirt.isEmpty()) return null;
            StringBuilder s = new StringBuilder(dirt.cardinality() + " grass blocks are built with dirt (grass spreads onto it by itself)");
            if (unreached.isEmpty()) return s.toString();
            s.append("; no grass can get to ").append(unreached.cardinality()).append(" of them: ")
                .append(wanting == 1 ? "one grass block" : wanting + " grass blocks").append(" among or next to them ").append(wanting == 1 ? "is" : "are").append(" needed (first at ");
            int n = 0;
            for (int i = unreached.nextSetBit(0); i >= 0 && n < 3; i = unreached.nextSetBit(i + 1), n++)
                s.append(n == 0 ? "" : ", ").append(ox + i % t.sx).append(' ').append(oy + i / (t.sx * t.sz)).append(' ').append(oz + (i / t.sx) % t.sz);
            return s.append(')').toString();
        }
    }

    /** The most places tried for a real grass block. */
    static final int SEEDS = 64;

    /**
     * Which grass cells to build with dirt, with {@code real} grass blocks to be had: enough for every cell, none; else all
     * but {@code real} cells, the real ones put first where no grass would otherwise get to.
     */
    public static Plan plan(Target t, char[] now, BlockView world, int real) {
        StateInfo.init();
        final int grass = StateInfo.block[StateInfo.defaultState("grass_block")];
        final BitSet cells = new BitSet(), open = new BitSet();
        for (int i = 0; i < t.ids.length; i++) {
            if (t.ids[i] == 0 || StateInfo.block[t.ids[i]] != grass) continue;
            cells.set(i);
            if (!covered(t, world, i % t.sx, i / (t.sx * t.sz), (i / t.sx) % t.sz)) open.set(i);
        }
        if (cells.isEmpty() || real >= cells.cardinality()) return new Plan(new BitSet(), new BitSet(), 0);
        final Field field = new Field(t, now, world, false);
        final BitSet kept = new BitSet(), unreached = open;
        unreached.andNot(field.got);
        while (kept.cardinality() < real && !unreached.isEmpty()) {
            int best = seed(field, unreached);
            if (best >= 0) { kept.set(best); field.put(best, unreached); }
            // (none of those tried helps another cell, nor will it later: each needs its own)
            else for (int i = unreached.nextSetBit(0), n = 0; i >= 0 && n < SEEDS && kept.cardinality() < real; i = unreached.nextSetBit(i + 1), n++) { kept.set(i); field.put(i, unreached); }
        }
        // how many more real ones would finish the job
        int wanting = 0;
        for (BitSet left = (BitSet) unreached.clone(); !left.isEmpty() && wanting < SEEDS; wanting++) {
            int best = seed(field, left);
            if (best < 0) best = left.nextSetBit(0);   // (none helps another cell: each needs its own)
            field.put(best, left);
        }
        BitSet dirt = (BitSet) cells.clone();
        dirt.andNot(kept);
        // grass left over after every cell is reached goes in as grass too
        for (int i = dirt.nextSetBit(0); i >= 0 && kept.cardinality() < real; i = dirt.nextSetBit(i + 1)) { kept.set(i); dirt.clear(i); }
        unreached.and(dirt);
        return new Plan(dirt, unreached, wanting);
    }

    /** The unreached cell where a real grass block brings grass to the most other cells, or -1: none brings it to any. */
    private static int seed(Field field, BitSet unreached) {
        int best = -1, gain = 0, tried = 0;
        final Target t = field.t;
        for (int i = unreached.nextSetBit(0); i >= 0 && tried < SEEDS; i = unreached.nextSetBit(i + 1), tried++) {
            if (!field.sky.lit(i % t.sx, i / (t.sx * t.sz), (i / t.sx) % t.sz)) continue;   // (passes nothing on)
            BitSet more = field.from(i);
            more.and(unreached);
            int got = more.cardinality() - 1;   // (itself aside)
            if (got > gain) { gain = got; best = i; }
        }
        return best;
    }

    private static boolean inBox(Target t, int x, int y, int z) { return x >= 0 && y >= 0 && z >= 0 && x < t.sx && y < t.sy && z < t.sz; }

    /** The state in the finished build: the target's in the box, the world's round it. */
    private static int finished(Target t, BlockView world, int x, int y, int z) {
        return inBox(t, x, y, z) ? t.ids[t.index(x, y, z)] : world.stateAt(x, y, z);
    }

    /** Grass under this cell's upper neighbour does not stay, and dirt there does not take it. */
    private static boolean covered(Target t, BlockView world, int x, int y, int z) {
        int c = finished(t, world, x, y + 1, z);
        return c != 0 && (StateInfo.water[c] || StateInfo.lava[c] || StateInfo.killsGrass != null && StateInfo.killsGrass[c]);
    }

    /** Which cells see the sky, each column looked up once. */
    private static final class Sky {
        private final Target t;
        private final BlockView world;
        private final java.util.HashMap<Long, Integer> roofs = new java.util.HashMap<>();

        Sky(Target t, BlockView world) { this.t = t; this.world = world; }

        boolean lit(int x, int y, int z) {
            return y >= roofs.computeIfAbsent((long) x << 32 | z & 0xffffffffL, k -> roof(x, z));
        }

        /** The height of the highest block of the column that keeps the sky off what is under it. */
        private int roof(int x, int z) {
            for (int y = t.sy + SKY; y > -SKY; y--) {
                int c = finished(t, world, x, y, z);
                if (c == 0 || StateInfo.walkThrough[c] || StateInfo.leaves[c]) continue;
                if (!StateInfo.blockName[c].contains("glass") || StateInfo.blockName[c].startsWith("tinted")) return y;
            }
            return Integer.MIN_VALUE;
        }
    }
}
