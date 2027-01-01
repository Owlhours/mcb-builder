package mcb.bot;

import mcb.build.ItemInfo;
import mcb.build.StateInfo;

/**
 * MCB_TOWATER (the client mod, with MCB_LAVAOUT): a player that burns is put out. Out of the lava it burned on for 15 s, one health a second: without saturation or armour that killed 67 of
 * 71, 13 s after the lava touched them. Water near by it walks into ({@link LavaOut} finds the way); else it empties a water bucket at its feet, if it carries one, and fills it again.
 */
final class ToWater {
    // (not final: the unit tests set it)
    static boolean ON = Sw.env("MCB_TOWATER") != null;
    /** What a way to water may cost ({@link LavaOut}'s fees, 10 for a block): with a bucket in the bag only a few blocks; else as far as the gathering run goes, four blocks for each health left, 24 at most. */
    private static final int NEAR = 60, FAR = 240;
    /** The server says when the fire is out: so long it is waited for. */
    private static final int OUT_TICKS = 40;
    private static final int TRIES = 3;

    private final BuildState b;
    private final Ray ray = new Ray();
    private int failed;
    private Boolean lavaAbout;
    /** Times the bucket put the fire out, and times it could not be filled again. */
    long poured, lost;

    ToWater(BuildState b) { this.b = b; Pour.tables(); }

    /** Water, or an open block with water in it (scaffolding). */
    boolean water(int x, int y, int z) { int s = b.g.get(x, y, z); return StateInfo.water[s] || StateInfo.dewater[s] != s && StateInfo.walkThrough[s]; }
    boolean fire(int x, int y, int z) { return StateInfo.hazard[b.g.get(x, y, z)]; }

    /** Something burns the player: all is tried afresh. */
    void begin() { failed = 0; }

    boolean canPour() { return failed < TRIES && ItemInfo.WATER_BUCKET >= 0 && b.count(ItemInfo.WATER_BUCKET) > 0 && b.c.waterStays(); }

    int limit() { return canPour() ? NEAR : Math.min(FAR, (int) (b.c.health() * 40)); }

    /** Lava in the build or beside it: one full bucket comes along then, if the containers hold one. */
    boolean wantsBucket() {
        if (ItemInfo.WATER_BUCKET < 0 || b.count(ItemInfo.WATER_BUCKET) + b.inDepot(ItemInfo.WATER_BUCKET) == 0 || !b.c.waterStays()) return false;
        if (lavaAbout == null) {
            boolean l = b.site.target.lavaSources > 0;
            for (int i = 0; i < b.g.cur.length && !l; i++) l = StateInfo.lava[b.g.cur[i]];
            lavaAbout = l;
        }
        return lavaAbout;
    }

    // ---- the bucket
    private int ix, iy, iz;
    private double ax, ay, az;
    private boolean sneaks;

    /** In lava, and out of it takes too long: some 25 ticks for a block of it, four health every ten. The water takes the lava's place, and turns what is beside it to stone. */
    boolean now(boolean noWay) { return canPour() && (noWay || b.c.health() <= 8); }

    /** Empties the bucket so that the water touches the body, waits until the fire is out and fills it again. False: that did not work. */
    boolean pour() {
        if (!canPour()) return false;
        int had = b.count(ItemInfo.WATER_BUCKET);
        b.c.releaseKeys();
        if (!b.hold(ItemInfo.WATER_BUCKET) || !aim(b.cx(), b.cy(), b.cz())) { failed++; return false; }
        for (int k = 0; k < 3 && b.c.sneaking() != sneaks; k++) { b.c.sneak(sneaks); b.tick(); }   // (the game knows it a tick after the key)
        look();
        b.c.clickUse();
        b.tick();
        for (int k = 0; k < OUT_TICKS && b.c.burning() && !b.c.dead() && (b.count(ItemInfo.WATER_BUCKET) < had || k < 5); k++) {
            // (into the scaffolding below, which holds the water now; or a step into the cell beside; else it stays, and sneaks: the water is not to carry it over an edge)
            boolean beside = ix != b.cx() || iz != b.cz();
            if (beside) b.c.look(Body.yawTo(ix + 0.5 - b.c.x(), iz + 0.5 - b.c.z()), 0);
            b.c.keys(beside, false, false, false, false, !beside, false);
            b.tick();
        }
        boolean out = !b.c.burning();
        if (out) poured++; else failed++;
        if (b.count(ItemInfo.WATER_BUCKET) < had) fill(had);
        b.c.releaseKeys();
        b.log("on fire: a bucket of water at " + b.rel(ix, iy, iz) + ", out " + out + ", the bucket is " + (b.count(ItemInfo.WATER_BUCKET) < had ? "empty" : "full again"));
        return out;
    }

    private void fill(int had) {
        for (int k = 0; k < 8 && b.count(ItemInfo.WATER_BUCKET) < had && !b.c.dead(); k++) {
            if (!b.hold(ItemInfo.BUCKET)) break;
            boolean under = ix == b.cx() && iz == b.cz();   // (straight down)
            ax = under ? b.c.x() : ix + 0.5; ay = iy + 0.5; az = under ? b.c.z() : iz + 0.5;
            b.c.sneak(true);
            if (!pastLava()) { b.tick(); continue; }
            look();
            b.c.clickUse();
            b.tick();
            if (b.count(ItemInfo.WATER_BUCKET) < had) b.tick();
        }
        if (b.count(ItemInfo.WATER_BUCKET) < had) lost++;
    }

    /** No lava on the line to (ax, ay, az): the bucket would take that. */
    private boolean pastLava() {
        var e = b.c.eye();
        for (double t = 0; t < 1; t += 0.02) if (StateInfo.lava[b.g.get((int) Math.floor(e.x + t * (ax - e.x)), (int) Math.floor(e.y + t * (ay - e.y)), (int) Math.floor(e.z + t * (az - e.z)))]) return false;
        return true;
    }

    private void look() {
        var e = b.c.eye();
        double dx = ax - e.x, dy = ay - e.y, dz = az - e.z, h = Math.sqrt(dx * dx + dz * dz);
        b.c.look(h < 1e-6 ? b.c.yaw() : Body.yawTo(dx, dz), (float) -Math.toDegrees(Math.atan2(dy, h)));
    }

    /** Looks for a block face to empty the bucket at: straight down, the walls beside the feet, the floor beside. The water goes to (ix, iy, iz). */
    private boolean aim(int x, int y, int z) {
        var e = b.c.eye();
        if (hits(e.x, y - 3, e.z) && ix == x && iz == z && (iy == y || iy == y + 1 || iy == y - 1 && b.g.isTower(x, iy, z))) return true;
        for (int d = 2; d < 6; d++) {
            int dx = mcb.game.Hit.DX[d], dz = mcb.game.Hit.DZ[d];
            if (hits(x + 0.5 + 0.55 * dx, y + 0.5, z + 0.5 + 0.55 * dz) && ix == x && iy == y && iz == z) return true;
        }
        for (int d = 2; d < 6; d++) {
            int nx = x + mcb.game.Hit.DX[d], nz = z + mcb.game.Hit.DZ[d];
            if (StateInfo.walkThrough[b.g.get(nx, y + 1, nz)] && hits(nx + 0.5, y - 0.05, nz + 0.5) && ix == nx && iy == y && iz == nz) return true;
        }
        return false;
    }

    /** What the bucket does when used from the eye towards that point: a block that holds water takes it, else the cell before its face. Before the face always when the player sneaks: so it does,
     *  but for scaffolding underfoot (it sinks into that, to the water; not in lava, where the water is to take the lava's place). And what a click opens or switches does not take the click then. */
    private boolean hits(double tx, double ty, double tz) {
        var e = b.c.eye();
        double dx = tx - e.x, dy = ty - e.y, dz = tz - e.z, dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!ray.cast(b.g, e.x, e.y, e.z, tx, ty, tz, Math.min(dist, b.c.reach() - 0.1))) return false;
        ax = tx; ay = ty; az = tz;
        ix = ray.hx; iy = ray.hy; iz = ray.hz;
        boolean holds = Pour.holdsWater(b.g.get(ix, iy, iz)), sinks = holds && ix == b.cx() && iz == b.cz() && b.g.isTower(ix, iy, iz) && !StateInfo.lava[b.g.get(b.cx(), b.cy(), b.cz())];
        sneaks = holds && !sinks || StateInfo.interactive[b.g.get(ix, iy, iz)] || StateInfo.lava[b.g.get(b.cx(), b.cy(), b.cz())];
        if (!sinks) { ix += mcb.game.Hit.DX[ray.face]; iy += mcb.game.Hit.DY[ray.face]; iz += mcb.game.Hit.DZ[ray.face]; }
        int s = b.g.get(ix, iy, iz);
        return Pour.holdsWater(s) || Pour.enterable(s);
    }
}
