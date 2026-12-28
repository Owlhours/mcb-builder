package mcb.bot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import mcb.build.Site;
import mcb.build.StateInfo;

/**
 * The builder's body for {@link Filler}. The build is finished, so its ways are more careful than while building: it walks
 * where it can, puts up temporary blocks only where it can't, takes them down again before it goes on, and never breaks
 * through anything.
 */
final class FillHands implements Filler.Hands {
    private final Builder b;
    /** How many stands are tried for a block, walking and with temporary blocks, and how far each search goes. */
    private static final int WALKS = 6, CLIMBS = 4, FAR = 60_000;

    FillHands(Builder b) { this.b = b; }

    private String was;
    /** (as while it reads the supplies: any other time the body shuts a screen that opens, {@link BuildState#tick}) */
    @Override public void start() { was = b.enter("fill"); b.restocking = true; }

    @Override public void tick() { b.tick(); }
    @Override public boolean holdSlot(int slot) { return b.holdSlot(slot, true); }
    @Override public List<Site.Stock> stock() { return b.stock; }
    @Override public void survey() { b.survey(); }
    @Override public boolean supplied() { return !b.site.containerBlocks.isEmpty(); }
    @Override public boolean mine(int item) { return b.keep.contains(item); }

    @Override public boolean reach(int x, int y, int z) {
        if (near(b.cx(), b.cy(), b.cz(), x, y, z) && b.c.onGround()) { b.settle(); return true; }
        if (up >= 0) { down(up); up = -1; }
        int standing = b.scaffold.size();   // (counted once the last way is down: its pieces did not stand before this one)
        List<int[]> stands = stands(x, y, z);
        if (go(stands, WALKS, true)) return true;
        boolean ok = b.looseCarried() > 0 && go(stands, CLIMBS, false);
        if (!ok) down(standing);
        else up = standing;
        return ok;
    }

    /** The temporary blocks that stood before the way to the last block went up, or -1. */
    private int up = -1;

    private boolean go(List<int[]> stands, int tries, boolean walk) {
        boolean was = b.noScaffoldNav;
        b.noScaffoldNav = walk;
        try {
            for (int[] s : stands.subList(0, Math.min(tries, stands.size()))) {
                if (b.search(s[0], s[1], s[2], FAR) && b.travel() && b.cx() == s[0] && b.cy() == s[1] && b.cz() == s[2]) { b.settle(); return true; }
            }
            return false;
        } finally { b.noScaffoldNav = was; }
    }

    /** Takes down what was put up beyond the {@code standing} pieces there were. */
    void down(int standing) {
        if (!b.rope.isEmpty()) b.undoRope();
        if (b.scaffold.size() > standing) b.cleanup();
    }

    @Override public void finish() {
        if (up >= 0) { down(up); up = -1; }
        b.restocking = false;
        b.activity = was;
    }

    /** Cells to stand in with the block in reach, the nearest first. Not on a rail (carts), a pressure plate or a tripwire. */
    private List<int[]> stands(int x, int y, int z) {
        List<int[]> l = new ArrayList<>();
        Grid g = b.g;
        for (int dy = -3; dy <= 3; dy++) for (int dz = -4; dz <= 4; dz++) for (int dx = -4; dx <= 4; dx++) {
            int sx = x + dx, sy = y + dy, sz = z + dz;
            if (!g.in(sx, sy, sz) || g.stand16(sx, sy, sz) < 0 || !near(sx, sy, sz, x, y, z)) continue;
            int f = g.get(sx, sy, sz), h = g.get(sx, sy + 1, sz), fl = g.get(sx, sy - 1, sz);
            if (StateInfo.hazard[f] || StateInfo.hazard[h] || StateInfo.hazard[fl]) continue;
            String on = mcb.build.Fill.block(f);
            if (mcb.build.Fill.rail(on) || on.endsWith("pressure_plate") || on.equals("tripwire")) continue;
            l.add(new int[] {sx, sy, sz, Math.abs(sx - b.cx()) + Math.abs(sz - b.cz()) + 2 * Math.abs(sy - b.cy())});
        }
        l.sort(Comparator.comparingInt(s -> s[3]));
        return l;
    }

    /** From the middle of a cell the eye is within 4.2 of the block, as for the supply containers, and the body is not in its cell. */
    private boolean near(int sx, int sy, int sz, int x, int y, int z) {
        if (sx == x && sz == z && (sy == y || sy == y - 1)) return false;
        double up = Math.max(0, b.g.stand16(sx, sy, sz)) / 16.0, ex = sx + 0.5, ey = sy + up + 1.62, ez = sz + 0.5;
        double px = Math.max(x, Math.min(x + 1, ex)), py = Math.max(y, Math.min(y + 1, ey)), pz = Math.max(z, Math.min(z + 1, ez));
        return (px - ex) * (px - ex) + (py - ey) * (py - ey) + (pz - ez) * (pz - ez) <= 4.2 * 4.2;
    }
}
