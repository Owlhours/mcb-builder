package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.Client;
import mcb.game.Hit;
import mcb.game.Oracle;
import mcb.game.Stack;
import mcb.game.Vec3;
import org.junit.jupiter.api.Test;

/** Target cells that hold natural water: in the client mod's world the Builder places into them, from dry stands
 *  only (the mod's Safety pauses the job whenever the player is in water); MCB_FLOODSEAL=off and a world that is no
 *  client's skip them as before. The switches are read once per process and the client world is declared before that (as
 *  McbcMod does), so each case runs the whole {@link Builder#run} in a JVM of its own ({@link #main}). */
class WaterCellTest {
    @Test void theClientPlacesIntoWater() throws Exception {
        String r = build("pond3", true, null);
        assertTrue(r.contains("missing=0 "), r);
        assertTrue(r.contains("skips={} "), r);
    }

    /** Wider than the bot reaches: the far cells are placed from the ones that already stand. */
    @Test void aWidePondIsFilledFromDryStands() throws Exception {
        String r = build("pond9", true, null);
        assertTrue(r.contains("missing=0 "), r);
        assertTrue(r.contains("wetTicks=0 "), r);
    }

    /** One cell wanted in the middle of a wide pond, to be reached by wading only: left out as before, not waded to
     *  (the mod would pause there for the player). The same cell in the dry hollow is walked to and placed. */
    @Test void theClientDoesNotWadeForACell() throws Exception {
        String r = build("wetpost9", true, null);
        assertTrue(r.contains("wetTicks=0 "), r);
        assertTrue(r.contains("outside=0 "), r);
        assertTrue(build("drypost9", true, null).contains("missing=0 "), r);
    }

    /** The rest of what MCB_FLOODSEAL does stays off in the client: no loose blocks put into the water around the build. */
    @Test void nothingElseIsTurnedOnInTheClient() throws Exception {
        String r = build("pond3", true, null);
        assertTrue(r.contains("floodSeal=false "), r);
        assertTrue(r.contains("outside=0 "), r);
    }

    @Test void offSkipsThemAsBefore() throws Exception {
        String r = build("pond3", true, "off");
        assertTrue(r.contains("missing=9 "), r);
        assertTrue(r.contains("skips={occupied by another block="), r);
    }

    @Test void otherWorldsAreUnchanged() throws Exception {
        String r = build("pond3", false, null);
        assertTrue(r.contains("missing=9 "), r);
        assertTrue(r.contains("skips={occupied by another block="), r);
    }

    /** A site without water builds the same, tick for tick, with the switch's client default and with it off. */
    @Test void aDrySiteIsBuiltTheSame() throws Exception {
        String on = build("dry9", true, null), off = build("dry9", true, "off");
        assertTrue(on.contains("missing=0 "), on);
        assertEquals(off, on);
    }

    /** Kelp is water to the planner, but no click goes into it: skipped at once, not tried from stand after stand. */
    @Test void aCellFullOfKelpIsSkippedAsBefore() throws Exception {
        String r = build("kelp3", true, null);
        assertEquals(build("kelp3", true, "off"), r);
        assertTrue(r.contains("skips={occupied by another block="), r);
    }

    /** A click the server did not take leaves the water there: not a block put down wrong. */
    @Test void aClickThatFailsInWaterIsMadeAgain() throws Exception {
        String r = build("late3", true, null);
        assertTrue(r.contains("missing=0 "), r);
        assertTrue(r.contains(" placed=9 "), r);
        assertTrue(r.contains("misplaced=0 "), r);
    }

    /** Once a water cell has been put off, a place it could not reach dry may be waded to again (a trip to the containers,
     *  the clean-up): neither the rule nor what the searches under it found out stays behind. */
    @Test void afterTheCellTheBotMayWadeAgain() throws Exception {
        assertEquals("missing=1 result=" + Builder.DEFER + " way=true", run("after9", true, "MCB_WATERMOVE", "off"));
        // (with the water handler, the default, it wades to the cell and fills it)
        assertEquals("missing=0 result=" + Builder.PLACED + " way=true", run("after9", true, null, null));
    }

    /** Dry stands are for the cells in water only: the block wanted on the island is waded to as before; the cell in the
     *  water beside the island, put off first, is then placed from there. */
    @Test void otherCellsAreWadedToAsBefore() throws Exception {
        String r = build("island9", true, null), off = build("island9", true, "off");
        assertTrue(off.contains("missing=1 "), off);
        assertFalse(off.contains("wetTicks=0 "), off);
        assertTrue(r.contains("missing=0 "), r);
        assertFalse(r.contains("wetTicks=0 "), r);
        assertTrue(r.contains("outside=0 "), r);
    }

    /** What the player stands in when it stands on a waterlogged slab is water (the game's isInWater, Safety's pause). */
    @Test void aWaterloggedSlabIsNoDryStand() {
        SimplePalette.install();
        char was = StateInfo.dewater[SimplePalette.SLAB_BOTTOM];
        try {
            Grid g = new Grid(0, 1, 0, 9, 3, 9, new char[243], 2, 2, 2, 2, SimplePalette.STONE);
            // a floor at y = 1 with a channel of slabs across it
            for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) g.set(x, 1, z, x >= 3 && x <= 7 ? SimplePalette.SLAB_BOTTOM : SimplePalette.STONE);
            g.dryOnly = true;
            assertTrue(crosses(g), "dry slabs");
            StateInfo.dewater[SimplePalette.SLAB_BOTTOM] = (char) SimplePalette.SLAB_TOP;   // (any other state: these are waterlogged now)
            assertFalse(crosses(g), "over waterlogged slabs");
            assertEquals(-1, g.stand16(5, 1, 4));
            assertEquals(-1, g.stand16At(true, g.idx(5, 1, 4), 5, 1, 4));
            assertEquals(0, g.stand16(2, 2, 4));
            g.dryOnly = false;
            assertTrue(crosses(g), "over waterlogged slabs, wading allowed");
        } finally { StateInfo.dewater[SimplePalette.SLAB_BOTTOM] = was; }
    }
    static boolean crosses(Grid g) {
        Nav nav = new Nav(g, new it.unimi.dsi.fastutil.ints.IntOpenHashSet());
        nav.towersOn = false; nav.startH = 0;
        return nav.search(1, 2, 1, 9, 2, 1, 100000, null);
    }

    /** The searches' memories (switches, off by default): "no dry way" is no answer once wading is allowed again. */
    @Test void aRememberedSearchDoesNotAnswerForWading() throws Exception {
        assertEquals("missing=0 dry=false wading=true", run("memory", true, "MCBX_PFDRY", "1", "MCB_WATERMOVE", "off"));
        assertEquals("missing=0 dry=false wading=true", run("memory", true, "MCBX_PFREPLAY", "1", "MCB_WATERMOVE", "off"));
    }

    /** Read before the client world is declared, the switch would keep the off value: refused, as for the other switches. */
    @Test void readTooEarlyIsRefused() throws Exception {
        assertEquals("missing=0 refused=true", run("early", false, null, null));
    }

    // ------------------------------------------------------------------ the case in its own JVM

    static String build(String site, boolean client, String floodseal) throws Exception { return run(site, client, "MCB_FLOODSEAL", floodseal); }
    static String run(String site, boolean client, String... env) throws Exception {   // (env: names and values in turn; no value: not set)
        StringBuilder cp = new StringBuilder();
        for (Class<?> c : new Class<?>[] {Builder.class, WaterCellTest.class, it.unimi.dsi.fastutil.ints.IntOpenHashSet.class})
            cp.append(cp.isEmpty() ? "" : File.pathSeparator).append(Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()));
        ProcessBuilder pb = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx256m", "-XX:+UseSerialGC",
            "-cp", cp.toString(), "mcb.bot.WaterCellTest", site, String.valueOf(client));
        pb.environment().keySet().removeIf(k -> k.startsWith("MCB"));
        for (int k = 0; k + 1 < env.length; k += 2) if (env[k + 1] != null) pb.environment().put(env[k], env[k + 1]);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, p.waitFor(), out);
        String last = List.of(out.strip().split("\n")).getLast();
        assertTrue(last.startsWith("missing="), out);
        assertFalse(last.isEmpty());
        return last;
    }

    /** Args: the site (pond3 / pond9: a pond that wide, one deep, in flat ground, its cells wanted stone; dry9: the same
     *  hollow without the water; wetpost9 / drypost9: only its middle cell wanted; kelp3: kelp in every cell; late3: the first click into the pond does
     *  nothing; island9: two blocks of ground stand in the middle, a block is wanted on one and a cell in the water beside
     *  them; after9: that cell tried
     *  once, with no temporary blocks to bridge to it; memory, early: no build, see their tests), and whether this process is a client world. */
    public static void main(String[] a) {
        if (a[0].equals("early")) {
            Sw.env("MCB_FLOODSEAL");
            boolean refused = false;
            try { Sw.clientWorld(); } catch (IllegalStateException e) { refused = true; }
            System.out.println("missing=0 refused=" + refused);
            return;
        }
        if (Boolean.parseBoolean(a[1])) Sw.clientWorld();   // (first, as McbcMod.onInitializeClient)
        SimplePalette.install();
        StateInfo.water[SimplePalette.WATER] = true;   // (the palette marks it a fluid only)
        if (a[0].equals("memory")) { memory(); return; }
        int n = a[0].charAt(a[0].length() - 1) - '0', m = 4;
        char fill = (char) (!a[0].startsWith("dry") ? SimplePalette.WATER : SimplePalette.AIR);
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);   // (the palette has two of them)
        boolean island = a[0].startsWith("island") || a[0].startsWith("after");
        int sy = island ? 2 : 1;
        char[] ids = new char[n * sy * n];
        if (island) { ids[4 * n + 3] = (char) SimplePalette.STONE; ids[(n + 4) * n + 5] = (char) SimplePalette.STONE; }
        else if (a[0].endsWith("post9")) ids[n * n / 2] = (char) SimplePalette.STONE;
        else java.util.Arrays.fill(ids, (char) SimplePalette.STONE);
        Target target = new Target(new mcb.schem.Schem(n, sy, n, ids));
        // the ground's top is at y = 2: the hollow is the layer y = 1 of the box
        World c = new World(n, fill, -1.5, 2, 1.5);
        if (island) for (int x = 4; x <= 5; x++) c.set.put(World.key(x, 1, 4), SimplePalette.STONE);
        if (a[0].startsWith("kelp")) {
            int k = SimplePalette.TORCH;   // (a state of the palette made into it: in water, seen by the crosshair, not replaceable)
            StateInfo.water[k] = StateInfo.fluid[k] = true;
            for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) c.set.put(World.key(x, 1, z), k);
        }
        if (a[0].startsWith("late")) c.deaf = 1;
        var natural = new java.util.HashMap<>(c.set);
        c.put(0, SimplePalette.I_STONE, 64); c.put(1, SimplePalette.I_STONE, 64);
        if (!a[0].startsWith("after")) { c.put(2, SimplePalette.I_MOSS, 64); c.put(3, SimplePalette.I_SCAFFOLDING, 64); }
        Grid g = new Grid(0, 1, 0, n, sy, n, target.ids, m, m, m, m, SimplePalette.STONE);
        for (int y = g.y0; y < g.y0 + g.ny; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) g.set(x, y, z, c.blockAt(x, y, z));
        Site site = new Site(target, 0, 1, 0, Map.of(SimplePalette.I_STONE, 128, SimplePalette.I_MOSS, 64));
        Site.Stock start = new Site.Stock(SimplePalette.I_AIR, 0, -2, 2, 1, 0);   // (inventory only: the start cell stands in, as Job.addPlaceholders)
        start.ax = -2; start.ay = 2; start.az = 1; start.px = -1.5; start.py = 2; start.pz = 1.5;
        site.stock.add(start);
        Builder b = new Builder(c, g, site, new Rulebook(c), Rules.client(48));
        b.verbose = System.getenv("WATERCELL_LOG") != null;
        b.maxTicks = 1000000;
        if (a[0].startsWith("after")) {   // (the cell in the water, then the way to the island from the same spot)
            int cell = g.idx(3, 1, 4), res = b.doCell(cell);
            System.out.println("missing=" + (g.cur[cell] == SimplePalette.STONE ? 0 : 1) + " result=" + res + " way=" + b.route(4, 2, 4, 20000));
            return;
        }
        b.run();
        if (Boolean.parseBoolean(a[1])) Sw.clientWorld();   // (ClientRun declares it for every build of a process)
        int missing = 0, outside = 0;
        for (int y = 0; y < 8; y++) for (int z = -m; z < n + m; z++) for (int x = -m; x < n + m; x++) {
            boolean in = y >= 1 && y <= sy && x >= 0 && z >= 0 && x < n && z < n;
            if (in && ids[((y - 1) * n + z) * n + x] != 0 && c.blockAt(x, y, z) != SimplePalette.STONE) missing++;
            if (!in && c.blockAt(x, y, z) != natural.getOrDefault(World.key(x, y, z), World.ground(n, fill, x, y, z))) outside++;
        }
        System.out.println("missing=" + missing + " skips=" + b.skipReasons + " wetTicks=" + c.wetTicks + " floodSeal=" + Body.FLOOD_SEAL + " outside=" + outside + " placed=" + b.placed + " misplaced=" + b.misplaced + " ticks=" + b.ticks + " " + b.status);
    }

    /** The same Nav asked for a way over a channel, first from dry stands only, then wading. */
    static void memory() {
        Grid g = new Grid(0, 1, 0, 9, 3, 9, new char[243], 2, 2, 2, 2, SimplePalette.STONE);
        for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) g.set(x, 1, z, x >= 3 && x <= 7 ? SimplePalette.WATER : SimplePalette.STONE);
        Nav nav = new Nav(g, new it.unimi.dsi.fastutil.ints.IntOpenHashSet());
        nav.towersOn = false; nav.startH = 0; nav.dryAsk = Nav.DRY;
        g.dryOnly = true;
        boolean dry = nav.search(1, 2, 1, 9, 2, 1, 100000, null);
        g.dryOnly = false;
        System.out.println("missing=0 dry=" + dry + " wading=" + nav.search(1, 2, 1, 9, 2, 1, 100000, null));
    }

    /** A flat world with a hollow in it, and a body that walks, jumps, falls and places in it (roughly the game's numbers;
     *  water is still, holds nothing up and slows nothing down). */
    static class World extends OwnToolsTest.Inv {
        final int n; final char fill;
        final java.util.HashMap<Long, Integer> set = new java.util.HashMap<>();
        double x, y, z, vx, vy, vz;
        float yaw, pitch;
        boolean f, b, l, r, jump, sneak, sprint, ground = true, use, bumped;
        long wetTicks; int deaf;   // (clicks still to be ignored)
        int[] changes = new int[4096]; int changed;
        World(int n, char fill, double x, double y, double z) { this.n = n; this.fill = fill; this.x = x; this.y = y; this.z = z; }

        static int ground(int n, char fill, int x, int y, int z) {
            if (y <= 0) return SimplePalette.STONE;
            if (y == 1) return x >= 0 && z >= 0 && x < n && z < n ? fill : SimplePalette.STONE;
            return 0;
        }
        static long key(int x, int y, int z) { return ((long) x & 0xfffff) << 40 | ((long) z & 0xfffff) << 20 | (y & 0xfffff); }
        @Override public int blockAt(int x, int y, int z) { Integer s = set.get(key(x, y, z)); return s != null ? s : ground(n, fill, x, y, z); }
        void setBlock(int x, int y, int z, int s) {
            set.put(key(x, y, z), s);
            changes[changed * 4] = x; changes[changed * 4 + 1] = y; changes[changed * 4 + 2] = z; changes[changed * 4 + 3] = s; changed++;
        }
        boolean free(double px, double py, double pz) {
            for (int by = (int) Math.floor(py + 1e-7); by <= (int) Math.floor(py + 1.8 - 1e-7); by++)
                for (int bz = (int) Math.floor(pz - 0.3 + 1e-7); bz <= (int) Math.floor(pz + 0.3 - 1e-7); bz++)
                    for (int bx = (int) Math.floor(px - 0.3 + 1e-7); bx <= (int) Math.floor(px + 0.3 - 1e-7); bx++)
                        if (StateInfo.fullCube[blockAt(bx, by, bz)]) return false;
            return true;
        }
        @Override public void tick() {
            Hit h = use ? lastHit() : null;
            use = false;
            int st = h == null ? 0 : Rulebook.state(slots[selected].getItem());
            if (h != null && st != 0) {
                int px = h.x + Hit.DX[h.face], py = h.y + Hit.DY[h.face], pz = h.z + Hit.DZ[h.face];
                boolean body = px + 1 > x - 0.3 && px < x + 0.3 && pz + 1 > z - 0.3 && pz < z + 0.3 && py + 1 > y && py < y + 1.8;
                if (StateInfo.replaceable[blockAt(px, py, pz)] && !body && deaf-- <= 0) {
                    setBlock(px, py, pz, st);
                    slots[selected] = new Stack(slots[selected].getItem(), slots[selected].getCount() - 1);
                }
            }
            double fw = (f ? 1 : 0) - (b ? 1 : 0), side = (l ? 1 : 0) - (r ? 1 : 0), len = Math.max(1, Math.hypot(fw, side));
            double a = (ground ? sneak ? 0.03 : sprint ? 0.13 : 0.1 : 0.02) / len, s = Math.sin(Math.toRadians(yaw)), k = Math.cos(Math.toRadians(yaw));
            vx += a * (side * k - fw * s); vz += a * (fw * k + side * s);
            if (jump && ground) vy = 0.42;
            if (sneak && ground && vy <= 0) {   // (held back at an edge)
                while (Math.abs(vx) > 1e-9 && free(x + vx, y - 0.6, z)) vx = Math.abs(vx) < 0.05 ? 0 : vx - Math.signum(vx) * 0.05;
                while (Math.abs(vz) > 1e-9 && free(x + vx, y - 0.6, z + vz)) vz = Math.abs(vz) < 0.05 ? 0 : vz - Math.signum(vz) * 0.05;
            }
            boolean was = ground;
            double dy = vy;
            if (free(x, y + dy, z)) { y += dy; ground = false; }
            else { if (dy < 0) { y = Math.floor(y + 1e-6); ground = true; } else y += 0; vy = 0; }
            bumped = false;
            if (free(x + vx, y, z)) x += vx; else { vx = 0; bumped = true; }
            if (free(x, y, z + vz)) z += vz; else { vz = 0; bumped = true; }
            double drag = was ? 0.546 : 0.91;
            vx *= drag; vz *= drag;
            if (Math.abs(vx) < 0.003) vx = 0;
            if (Math.abs(vz) < 0.003) vz = 0;
            vy = (vy - 0.08) * 0.98;
            if (blockAt((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)) == SimplePalette.WATER) wetTicks++;
        }
        @Override public double x() { return x; }
        @Override public double y() { return y; }
        @Override public double z() { return z; }
        @Override public Vec3 velocity() { return new Vec3(vx, vy, vz); }
        @Override public boolean onGround() { return ground; }
        @Override public boolean horizontalCollision() { return bumped; }
        @Override public float yaw() { return yaw; }
        @Override public float pitch() { return pitch; }
        @Override public Vec3 eye() { return new Vec3(x, y + (sneak ? 1.27 : 1.62), z); }
        @Override public boolean sneaking() { return sneak; }
        @Override public int changeCount() { return changed; }
        @Override public int[] changes() { return changes; }
        @Override public void clearChanges() { changed = 0; }
        @Override public Hit lastHit() { return forced != null ? forced : Rulebook.ray(this, yaw, pitch); }
        Hit forced;
        @Override public void forceHit(Hit h) { forced = h; }
        @Override public void look(float yw, float p) { yaw = yw; pitch = p; forced = null; }
        @Override public void keys(boolean f, boolean b, boolean l, boolean r, boolean j, boolean s, boolean sp) { this.f = f; this.b = b; this.l = l; this.r = r; jump = j; sneak = s; sprint = sp; }
        @Override public void sneak(boolean s) { sneak = s; }
        @Override public void jump(boolean j) { jump = j; }
        @Override public void clickUse() { use = true; }
    }

    /** Full cubes only: a click puts the item's block beside the face it hits, into air or water. */
    static final class Rulebook extends Oracle {
        final World w;
        Rulebook(World w) { this.w = w; }
        static int state(int item) { return item == SimplePalette.I_STONE ? SimplePalette.STONE : item == SimplePalette.I_MOSS ? SimplePalette.MOSS
            : item == SimplePalette.I_LANTERN && BuildState.isCane(SimplePalette.LANTERN) ? SimplePalette.LANTERN : 0; }   // (CaneWaitTest)
        /** Where the ray from e enters the box b (within the cell), or null. */
        private static Hit box(Vec3 e, double dx, double dy, double dz, int x, int y, int z, float[] b) {
            double[] o = {e.x - x, e.y - y, e.z - z}, d = {dx, dy, dz};
            double in = 0, out = 1e9; int face = -1;
            int[] low = {Hit.WEST, Hit.DOWN, Hit.NORTH}, high = {Hit.EAST, Hit.UP, Hit.SOUTH};
            for (int a = 0; a < 3; a++) {
                if (Math.abs(d[a]) < 1e-9) { if (o[a] < b[a] || o[a] > b[a + 3]) return null; continue; }
                double t0 = (b[a] - o[a]) / d[a], t1 = (b[a + 3] - o[a]) / d[a];
                if (Math.min(t0, t1) > in) { in = Math.min(t0, t1); face = d[a] > 0 ? low[a] : high[a]; }
                out = Math.min(out, Math.max(t0, t1));
            }
            return face < 0 || in > out ? null : new Hit(e.x + in * dx, e.y + in * dy, e.z + in * dz, face, x, y, z, false);
        }
        /** The view ray against the full cubes and trapdoors, as the crosshair: water does not stop it. */
        static Hit ray(World w, float yaw, float pitch) {
            Vec3 e = w.eye();
            double c = Math.cos(Math.toRadians(pitch)), dx = -Math.sin(Math.toRadians(yaw)) * c, dy = -Math.sin(Math.toRadians(pitch)), dz = Math.cos(Math.toRadians(yaw)) * c;
            int x = (int) Math.floor(e.x), y = (int) Math.floor(e.y), z = (int) Math.floor(e.z);
            double tx = dx == 0 ? 1e9 : ((dx > 0 ? x + 1 : x) - e.x) / dx, ty = dy == 0 ? 1e9 : ((dy > 0 ? y + 1 : y) - e.y) / dy, tz = dz == 0 ? 1e9 : ((dz > 0 ? z + 1 : z) - e.z) / dz;
            while (true) {
                double t; int face;
                if (tx <= ty && tx <= tz) { t = tx; tx += Math.abs(1 / dx); x += dx > 0 ? 1 : -1; face = dx > 0 ? Hit.WEST : Hit.EAST; }
                else if (ty <= tz) { t = ty; ty += Math.abs(1 / dy); y += dy > 0 ? 1 : -1; face = dy > 0 ? Hit.DOWN : Hit.UP; }
                else { t = tz; tz += Math.abs(1 / dz); z += dz > 0 ? 1 : -1; face = dz > 0 ? Hit.NORTH : Hit.SOUTH; }
                if (t > w.reach()) return null;
                if (StateInfo.handTrapdoor[w.blockAt(x, y, z)]) { Hit h = box(e, dx, dy, dz, x, y, z, StateInfo.outline[w.blockAt(x, y, z)]); if (h != null) return h; }
                if (StateInfo.fullCube[w.blockAt(x, y, z)]) return new Hit(e.x + t * dx, e.y + t * dy, e.z + t * dz, face, x, y, z, false);
            }
        }
        @Override public Hit pick(Client c, float yaw, float pitch) { return ray(w, yaw, pitch); }
        @Override public int predict(int item, Hit h, float yaw, float pitch, boolean sneak) {
            placedX = h.x + Hit.DX[h.face]; placedY = h.y + Hit.DY[h.face]; placedZ = h.z + Hit.DZ[h.face];
            return StateInfo.replaceable[w.blockAt(placedX, placedY, placedZ)] ? state(item) : 0;
        }
        @Override public boolean survivesWithout(int x, int y, int z, int gx, int gy, int gz) { return true; }
        @Override public boolean floats(int stateId) { return true; }
        @Override public char[] table(int item) { char[] t = new char[TABLE_SIZE]; java.util.Arrays.fill(t, (char) state(item)); return t; }
    }
}
