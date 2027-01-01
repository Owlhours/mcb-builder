package mcb.bot;

import java.util.Map;
import mcb.build.ItemInfo;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.Hit;
import mcb.game.Stack;
import mcb.game.Vec3;

/**
 * A small game for the tests of {@link Pour}: {@link WaterCellTest.World}'s body on flat ground (the ground's top is at y = 2), with
 * buckets as BucketItem has them in 26.2. A full one goes into the clicked block if that can hold water, else into the cell before
 * the clicked face; into a block that is waterlogged already it is emptied for nothing. A sneaking player's goes before the
 * face always. An empty one is filled at the first source on the look, which comes back at once. Water stays where it is put.
 */
class PourGame extends WaterCellTest.World {
    /** A block that can hold water, a full cube, dry and waterlogged; the same for one that is no full cube. */
    static final int CUBE = SimplePalette.GLASS, CUBE_WET = SimplePalette.PLANKS, POST = SimplePalette.SLAB_TOP, POST_WET = SimplePalette.SLAB_BOTTOM;
    static final int FULL = SimplePalette.I_TORCH, EMPTY = SimplePalette.I_LADDER, LAVA = SimplePalette.I_CHEST;
    static final int S = SimplePalette.STONE, W = SimplePalette.WATER, F = SimplePalette.WATER_FLOW;

    private static final int[] CHANGED = {CUBE, CUBE_WET, POST, POST_WET};
    private static final String[] names = new String[4];
    private static final java.util.List<String> added = new java.util.ArrayList<>();

    static void install() {
        SimplePalette.install();
        for (int k = 0; k < 4; k++) names[k] = StateInfo.name[CHANGED[k]];
        StateInfo.name[CUBE] = "leaves[waterlogged=false]"; StateInfo.name[CUBE_WET] = "leaves[waterlogged=true]";
        StateInfo.name[POST] = "fence[waterlogged=false]"; StateInfo.name[POST_WET] = "fence[waterlogged=true]";
        StateInfo.dewater[CUBE_WET] = (char) CUBE; StateInfo.dewater[POST_WET] = (char) POST;
        // (StateInfo.water stays false for them, as in the real tables: it is water itself; BlockFacts)
        for (String b : Site.LOOSE) if (StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS) == null) added.add(b);
        ItemInfo.WATER_BUCKET = FULL; ItemInfo.BUCKET = EMPTY; ItemInfo.LAVA_BUCKET = LAVA;
        Pour.forget();
    }
    static void restore() {
        for (int k = 0; k < 4; k++) StateInfo.name[CHANGED[k]] = names[k];
        StateInfo.dewater[CUBE_WET] = (char) CUBE_WET; StateInfo.dewater[POST_WET] = (char) POST_WET;
        added.forEach(StateInfo.defaults::remove); added.clear();
        ItemInfo.WATER_BUCKET = ItemInfo.BUCKET = ItemInfo.LAVA_BUCKET = -1;
        Pour.forget();
    }

    /** Full buckets emptied, and those of the next ones that go astray. */
    int emptied, astray;
    /** The sources (by their x) that give no water now, and how often one was tried. */
    java.util.function.BiPredicate<PourGame, Integer> barren = (g, x) -> false;
    int scoopedNothing;
    boolean unbreakable;
    private boolean attack;
    Target target;
    Builder b;
    final int sx, sy, sz;

    /** The player at (x, y, z); a plan of layers from the bottom up (the lowest is y = 1, the ground's own top layer), each a row of cells
     *  along x for every z, everything of it standing but the fluids. */
    PourGame(double x, double y, double z, int[][][] plan) {
        super(0, (char) 0, x, y, z);
        sy = plan.length; sz = plan[0].length; sx = plan[0][0].length;
        char[] ids = new char[sx * sy * sz];
        for (int l = 0; l < sy; l++) for (int r = 0; r < sz; r++) for (int c = 0; c < sx; c++) ids[(l * sz + r) * sx + c] = (char) plan[l][r][c];
        target = new Target(new mcb.schem.Schem(sx, sy, sz, ids));
        for (int l = 0; l < sy; l++) for (int r = 0; r < sz; r++) for (int c = 0; c < sx; c++) set.put(key(c, l + 1, r), (int) target.ids[(l * sz + r) * sx + c]);
        put(0, SimplePalette.I_MOSS, 64);
    }

    PourGame give(int slot, int item) { put(slot, item, 1); return this; }

    /** The builder, with its main work done. */
    Builder builder() { return builder(Rules.client(48)); }
    Builder builder(Rules rules) {
        int m = 6;
        Grid g = new Grid(0, 1, 0, sx, sy, sz, target.ids, m, m, m, m, S);
        for (int y = g.y0; y < g.y0 + g.ny; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) g.set(x, y, z, blockAt(x, y, z));
        Site site = new Site(target, 0, 1, 0, Map.of(SimplePalette.I_MOSS, 64));
        Site.Stock start = new Site.Stock(SimplePalette.I_AIR, 0, -4, 2, -4, 0);
        start.ax = -4; start.ay = 2; start.az = -4; start.px = -3.5; start.py = 2; start.pz = -3.5;
        site.stock.add(start);
        b = new Builder(this, g, site, new WaterCellTest.Rulebook(this), rules);
        b.verbose = System.getenv("POUR_LOG") != null;
        b.maxTicks = 200000;
        b.mainDone = true;
        b.layerNow = Integer.MAX_VALUE;
        return b;
    }

    int at(int x, int y, int z) { return blockAt(x, y, z); }
    private boolean holds(int s) { return StateInfo.name[s].contains("waterlogged="); }

    @Override public void holdAttack(boolean held) { attack = held; }
    @Override public void tick() {
        int item = slots[selected].getItem();
        if (use && (item == FULL || item == EMPTY)) {
            use = false;
            if (item == FULL) pour(); else scoop();
        }
        if (attack && !unbreakable) { Hit h = lastHit(); if (h != null) setBlock(h.x, h.y, h.z, 0); }
        super.tick();
    }
    private void pour() {
        Hit h = lastHit();
        if (h == null) return;
        int s = blockAt(h.x, h.y, h.z), x = h.x + Hit.DX[h.face], y = h.y + Hit.DY[h.face], z = h.z + Hit.DZ[h.face];
        boolean into = holds(s) && !sneak;
        if (!into && !StateInfo.replaceable[blockAt(x, y, z)]) return;
        slots[selected] = new Stack(EMPTY, 1);
        emptied++;
        if (astray > 0) astray--;
        else if (!into) setBlock(x, y, z, W);
        else if (s == CUBE || s == POST) setBlock(h.x, h.y, h.z, s == CUBE ? CUBE_WET : POST_WET);
    }
    private void scoop() {
        Vec3 e = eye();
        double k = Math.cos(Math.toRadians(pitch)), dx = -Math.sin(Math.toRadians(yaw)) * k, dy = -Math.sin(Math.toRadians(pitch)), dz = Math.cos(Math.toRadians(yaw)) * k;
        for (double t = 0; t < 4.5; t += 0.02) {
            int s = blockAt((int) Math.floor(e.x + t * dx), (int) Math.floor(e.y + t * dy), (int) Math.floor(e.z + t * dz));
            if (s == W && barren.test(this, (int) Math.floor(e.x + t * dx))) { scoopedNothing++; return; }
            if (s == W) { slots[selected] = new Stack(FULL, 1); return; }
            if (StateInfo.fullCube[s]) return;
        }
    }
}
