package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import mcb.build.ItemInfo;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.Client;
import mcb.game.Hit;
import mcb.game.Oracle;
import mcb.game.Stack;
import org.junit.jupiter.api.Test;

/** MCB_MULTIFACE (vines and glow lichen with several faces in one cell) and MCB_MUSHROOM: whole builds by {@link Builder#run}, each in a JVM of its own,
 *  in a world that keeps the game's rules for these plants ({@link Rules262}, after the 26.2 source: VineBlock, MultifaceBlock, MushroomBlock,
 *  BlockPlaceContext, Direction.orderedByNearest). */
class PlantFacesTest {
    @Test void aVineInACornerGetsBothFaces() throws Exception {
        String r = build("corner", "MCB_MULTIFACE");
        assertTrue(r.contains("plants=nw "), r);
        assertTrue(r.contains("used=2 "), r);
        assertTrue(r.contains("wrong=0 "), r);
    }

    /** Without MCB_ANYFACE: the crosshair must rest on what is clicked, block or vine. */
    @Test void withClicksOnFacesInSightOnly() throws Exception {
        for (String s : new String[] {"corner", "ceiling", "hanging", "lichen"}) {
            String r = build(s, "MCB_MULTIFACE", "MCB_ANYFACE=off");
            assertTrue(r.contains("wrong=0 "), s + ": " + r);
            assertTrue(r.contains("misplaced=0 failed=0 "), s + ": " + r);
        }
    }

    /** Off: as before, no click for it. */
    @Test void withoutTheSwitchItIsLeftOut() throws Exception {
        String r = build("corner", null, "MCB_MULTIFACE=off");
        assertTrue(r.contains("plants=- "), r);
        assertTrue(r.contains("cannot be placed by hand: "), r);
    }

    /** The block over the vine holds its third face, and comes after it in the same column: the cell must not hold the column up. */
    @Test void theCeilingComesLater() throws Exception {
        String r = build("ceiling", "MCB_MULTIFACE");
        assertTrue(r.contains("plants=unw "), r);
        assertTrue(r.contains("wrong=0 "), r);
        assertTrue(r.contains("used=3 "), r);
        assertEquals(1, Integer.parseInt(r.replaceAll(".* waits=(\\d+) .*", "$1")), r);
    }

    /** The lower vine's east face hangs from the upper vine's: no block to click there, only the vine itself, looking east. */
    @Test void aFaceHangsFromTheVineAbove() throws Exception {
        String r = build("hanging", "MCB_MULTIFACE");
        assertTrue(r.contains("plants=ne,ne "), r);
        assertTrue(r.contains("used=4 "), r);
        assertTrue(r.contains("wrong=0 "), r);
    }

    @Test void glowLichenOnTheFloorAndTwoWalls() throws Exception {
        String r = build("lichen", "MCB_MULTIFACE");
        assertTrue(r.contains("plants=dnw "), r);
        assertTrue(r.contains("used=3 "), r);
        assertTrue(r.contains("wrong=0 "), r);
    }

    /** A face with nothing beside it and no vine above: the others go on, and the cell is given up, not tried for ever. */
    @Test void aFaceNothingHoldsIsGivenUp() throws Exception {
        String r = build("loose", "MCB_MULTIFACE");
        assertTrue(r.contains("plants=n "), r);
        assertTrue(r.contains("used=1 "), r);
        assertTrue(r.contains("{nothing holds one of its faces=1}"), r);
    }

    /** A face the plan does not have (vines grow) is not topped up: the cell counts as taken, as a one-faced vine's does. */
    @Test void aFaceTooManyIsAnotherBlock() throws Exception {
        String r = build("grown", "MCB_MULTIFACE");
        assertTrue(r.contains("plants=ns "), r);
        assertTrue(r.contains("{occupied by another block=1}"), r);
    }

    /** A temporary block holds no face (it goes again and takes the face along); a face that hangs from the vine above does not mind one. */
    @Test void aTemporaryBlockHoldsNoFace() throws Exception {
        assertEquals("open=n lent=n hung=nw", build("lent", "MCB_MULTIFACE"));
    }

    @Test void aMushroomWaitsForTheRoof() throws Exception {
        String r = build("shade", "MCB_MUSHROOM");
        assertTrue(r.contains("plants=m "), r);
        assertTrue(r.contains("wrong=0 "), r);
        assertTrue(r.contains("used=1 "), r);
    }

    @Test void onMyceliumItStandsInDaylight() throws Exception {
        String r = build("mycelium", "MCB_MUSHROOM");
        assertTrue(r.contains("plants=m "), r);
        assertTrue(r.contains("waits=0 "), r);
    }

    /** Under the open sky on stone no mushroom stands: the rest is built, and no time goes into looking for a stand for it. */
    @Test void inDaylightItIsLeft() throws Exception {
        String r = build("daylight", "MCB_MUSHROOM");
        assertTrue(r.contains("plants=- "), r);
        assertTrue(r.contains("wrong=1 "), r);
        assertTrue(r.contains("planFails=0 "), r);
    }

    // ------------------------------------------------------------------ the case in its own JVM

    static String build(String scene, String on, String... more) throws Exception {
        StringBuilder cp = new StringBuilder();
        for (Class<?> c : new Class<?>[] {Builder.class, PlantFacesTest.class, it.unimi.dsi.fastutil.ints.IntOpenHashSet.class})
            cp.append(cp.isEmpty() ? "" : File.pathSeparator).append(Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()));
        ProcessBuilder pb = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx256m", "-XX:+UseSerialGC",
            "-cp", cp.toString(), "mcb.bot.PlantFacesTest", scene);
        pb.environment().keySet().removeIf(k -> k.startsWith("MCB"));
        if (on != null) pb.environment().put(on, "1");
        for (String m : more) pb.environment().put(m.substring(0, m.indexOf('=')), m.substring(m.indexOf('=') + 1));
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, p.waitFor(), out);
        return List.of(out.strip().split("\n")).getLast();
    }

    // ---- states and items behind SimplePalette's: vines by their faces (bit d = the side in direction d), lichen the same, a mushroom, mycelium
    static final int VINE = 32, LICHEN = 64 + 32, MUSHROOM = 160, MYCELIUM = 161, STATES = 162;
    static final int I_VINE = 13, I_LICHEN = 14, I_MUSHROOM = 15, I_MYCELIUM = 16, ITEMS = 17;
    static final int D = 1, U = 2, N = 4, S = 8, W = 16, E = 32;
    static int vine(int faces) { return VINE + faces; }
    static int lichen(int faces) { return LICHEN + faces; }

    static void longer(Class<?> c, int from, int to) {
        try {
            for (Field f : c.getFields()) {
                if (!Modifier.isStatic(f.getModifiers()) || Modifier.isFinal(f.getModifiers()) || !f.getType().isArray() || f.get(null) == null || Array.getLength(f.get(null)) != from) continue;
                Object a = Array.newInstance(f.getType().getComponentType(), to);
                System.arraycopy(f.get(null), 0, a, 0, from);
                f.set(null, a);
            }
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    static void fill() {
        SimplePalette.fill();
        longer(ItemInfo.class, ItemInfo.name.length, ITEMS);
        for (int k = I_VINE; k < ITEMS; k++) { ItemInfo.name[k] = List.of("vine", "glow_lichen", "red_mushroom", "mycelium").get(k - I_VINE); ItemInfo.maxStack[k] = 64; }
        longer(StateInfo.class, StateInfo.N, STATES);
        for (int i = StateInfo.N; i < STATES; i++) {
            boolean vine = i >= VINE && i < LICHEN, face = i >= VINE && i < MUSHROOM;
            int f = !face ? 0 : vine ? i - VINE : i - LICHEN, first = vine ? VINE : face ? LICHEN : i;
            StateInfo.blockName[i] = vine ? "vine" : face ? "glow_lichen" : i == MUSHROOM ? "red_mushroom" : i == MYCELIUM ? "mycelium" : "none";
            StateInfo.name[i] = StateInfo.blockName[i] + "[" + sides(f) + "]"; StateInfo.descriptionId[i] = "block.minecraft." + StateInfo.blockName[i];
            StateInfo.block[i] = first;
            StateInfo.item[i] = vine ? I_VINE : face ? I_LICHEN : i == MUSHROOM ? I_MUSHROOM : i == MYCELIUM ? I_MYCELIUM : SimplePalette.I_AIR;
            StateInfo.itemCount[i] = 1; StateInfo.contentItem[i] = ItemInfo.NONE; StateInfo.destroyTime[i] = 1; StateInfo.axis[i] = 1;
            StateInfo.dewater[i] = StateInfo.canon[i] = StateInfo.loose[i] = StateInfo.firstState[i] = (char) i;
            if (i == MYCELIUM) {
                StateInfo.fullCube[i] = StateInfo.sturdyTop[i] = true; StateInfo.colTop[i] = StateInfo.anyTop[i] = 16; StateInfo.outline[i] = new float[] {0, 0, 0, 1, 1, 1};
                continue;
            }
            StateInfo.noCollision[i] = StateInfo.walkThrough[i] = StateInfo.decorWide[i] = true;
            StateInfo.replaceable[i] = face;
            StateInfo.climbable[i] = vine;
            StateInfo.faces[i] = (byte) f; StateInfo.facesHang[i] = vine;
            float[] o = new float[Integer.bitCount(f) * 6];
            for (int d = 0, k = 0; d < 6; d++) if ((f >> d & 1) != 0) {
                int axis = d < 2 ? 1 : d < 4 ? 2 : 0; boolean high = d == 1 || d == 3 || d == 5;
                for (int a = 0; a < 3; a++) { o[k + a] = a == axis && high ? 0.9375f : 0; o[k + 3 + a] = a == axis && !high ? 0.0625f : 1; }
                k += 6;
            }
            StateInfo.outline[i] = i == MUSHROOM ? new float[] {0.3125f, 0, 0.3125f, 0.6875f, 0.375f, 0.6875f} : o;
        }
        StateInfo.N = STATES;
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);
        StateInfo.multiFace(Sw.env("MCB_MULTIFACE") != null);   // (as BlockFacts.fill)
    }
    static String sides(int f) { StringBuilder s = new StringBuilder(); for (int d = 0; d < 6; d++) if ((f >> d & 1) != 0) s.append("dunswe".charAt(d)); return s.toString(); }

    /** Arg: the scene. The box's bottom layer lies on flat ground (y = 2), north is z - 1. */
    public static void main(String[] a) {
        StateInfo.filler = PlantFacesTest::fill;
        StateInfo.init();
        int n = 5, h = 4, X = 2, Z = 2, wall = SimplePalette.STONE;
        char[] ids = new char[n * h * n];
        java.util.function.IntBinaryOperator at = (y, zx) -> (y * n + zx / 10) * n + zx % 10;   // (y, 10 z + x)
        java.util.Map<Integer, Integer> cells = new java.util.TreeMap<>();   // the plants
        Garden c = new Garden();
        switch (a[0]) {
            case "corner", "lent" -> { ids[at.applyAsInt(0, 12)] = ids[at.applyAsInt(0, 21)] = (char) wall; cells.put(at.applyAsInt(0, 22), vine(N | W)); }
            case "ceiling" -> { ids[at.applyAsInt(0, 12)] = ids[at.applyAsInt(0, 21)] = ids[at.applyAsInt(1, 12)] = ids[at.applyAsInt(1, 22)] = (char) wall; cells.put(at.applyAsInt(0, 22), vine(N | W | U)); }
            case "hanging" -> {
                ids[at.applyAsInt(0, 12)] = ids[at.applyAsInt(1, 12)] = ids[at.applyAsInt(1, 23)] = (char) wall;
                cells.put(at.applyAsInt(0, 22), vine(N | E)); cells.put(at.applyAsInt(1, 22), vine(N | E));
            }
            case "lichen" -> { ids[at.applyAsInt(0, 12)] = ids[at.applyAsInt(0, 21)] = (char) wall; cells.put(at.applyAsInt(0, 22), lichen(D | N | W)); }
            case "loose" -> { ids[at.applyAsInt(0, 12)] = (char) wall; cells.put(at.applyAsInt(0, 22), vine(N | W)); }
            case "grown" -> { ids[at.applyAsInt(0, 12)] = ids[at.applyAsInt(0, 21)] = (char) wall; cells.put(at.applyAsInt(0, 22), vine(N | W)); c.set.put(Garden.key(X, 2, Z), vine(N | S)); c.set.put(Garden.key(X, 2, Z - 1), wall); c.set.put(Garden.key(X, 2, Z + 1), wall); }
            case "shade" -> {
                for (int y = 0; y < 3; y++) for (int k : new int[] {0, 4, 40, 44}) ids[at.applyAsInt(y, k)] = (char) wall;
                for (int z = 0; z < n; z++) for (int x = 0; x < n; x++) ids[at.applyAsInt(3, 10 * z + x)] = (char) wall;
                cells.put(at.applyAsInt(0, 22), MUSHROOM);
            }
            case "mycelium" -> { ids[at.applyAsInt(0, 22)] = MYCELIUM; cells.put(at.applyAsInt(1, 22), MUSHROOM); }
            case "daylight" -> { ids[at.applyAsInt(0, 0)] = (char) wall; cells.put(at.applyAsInt(0, 22), MUSHROOM); }
            default -> throw new IllegalArgumentException(a[0]);
        }
        cells.forEach((i, s) -> ids[i] = (char) (int) s);
        Target target = new Target(new mcb.schem.Schem(n, h, n, ids));
        int plant = StateInfo.item[cells.values().iterator().next()];
        c.put(0, SimplePalette.I_STONE, 64); c.put(1, plant, 64); c.put(2, SimplePalette.I_MOSS, 64); c.put(3, SimplePalette.I_SCAFFOLDING, 64); c.put(4, I_MYCELIUM, 1);
        Grid g = new Grid(0, 2, 0, n, h, n, target.ids, 4, 4, 4, 4, SimplePalette.STONE);
        c.g = g;
        for (int y = g.y0; y < g.y0 + g.ny; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) g.set(x, y, z, c.blockAt(x, y, z));
        Site site = new Site(target, 0, 2, 0, Map.of());
        Site.Stock start = new Site.Stock(SimplePalette.I_AIR, 0, -2, 2, 1, 0);   // (inventory only, as WaterCellTest)
        start.ax = -2; start.ay = 2; start.az = 1; start.px = -1.5; start.py = 2; start.pz = 1.5;
        site.stock.add(start);
        Builder b = new Builder(c, g, site, new Rules262(c), Rules.client(48));
        b.verbose = System.getenv("PLANT_LOG") != null;
        b.maxTicks = 100000;
        if (a[0].equals("lent")) {   // (the wall in the west is a temporary block; then a vine over it all, with a west face)
            c.blockSet(X, 2, Z - 1, wall); c.blockSet(X - 1, 2, Z, SimplePalette.MOSS); c.blockSet(X, 2, Z, vine(0));
            for (int x = X - 1; x <= X; x++) for (int z = Z - 1; z <= Z; z++) g.set(x, 2, z, c.blockAt(x, 2, z));
            int t = vine(N | W);
            BuildState.Spec sp = b.spec(t);
            int free = b.openFaces(X, 2, Z, t, sp);
            b.scaffold.add(g.idx(X - 1, 2, Z));
            int lent = b.openFaces(X, 2, Z, t, sp);
            c.set.put(Garden.key(X, 3, Z), vine(W)); g.set(X, 3, Z, vine(W));
            System.out.println("open=" + sides(free & N) + (free == (N | W) ? "" : "?") + " lent=" + sides(lent) + " hung=" + sides(b.openFaces(X, 2, Z, t, sp)));
            return;
        }
        b.run();
        int wrong = 0;
        StringBuilder plants = new StringBuilder();
        for (int i = 0; i < ids.length; i++) if (ids[i] != 0) {
            int s = c.blockAt(i % n, 2 + i / (n * n), i / n % n);
            if (s != ids[i]) wrong++;
            if (cells.containsKey(i)) plants.append(plants.isEmpty() ? "" : ",").append(s == 0 ? "-" : s == MUSHROOM ? "m" : sides(StateInfo.faces[s]));
        }
        int waits = 0;
        for (var e : b.deferReasons.entrySet()) if (e.getKey().startsWith("a face waits") || e.getKey().startsWith("too light")) waits += e.getValue();
        System.out.println("plants=" + plants + " wrong=" + wrong + " used=" + (64 - b.count(plant)) + " waits=" + waits + " skips=" + b.skipReasons + " planFails=" + b.planFails + " misplaced=" + b.misplaced + " failed=" + b.failedClicks
            + " left=" + b.scaffold.size() + " ticks=" + b.ticks + " " + b.status);
    }

    /** WaterCellTest's flat world with these plants in it: what a click places and what a changed neighbour does to them, by {@link Rules262}. */
    static final class Garden extends WaterCellTest.World {
        final Rules262 rules = new Rules262(this);
        boolean attack;
        Grid g;   // (the bot's picture: it follows the world here)
        final Ray ray = new Ray();
        Garden() { super(0, (char) 0, -1.5, 2, 1.5); }
        /** Level.setBlock: the six neighbours look at themselves again. */
        void blockSet(int x, int y, int z, int s) {
            setBlock(x, y, z, s);
            for (int d = 0; d < 6; d++) {
                int nx = x + Hit.DX[d], ny = y + Hit.DY[d], nz = z + Hit.DZ[d], was = blockAt(nx, ny, nz), now = rules.updateShape(was, nx, ny, nz, d ^ 1);
                if (now != was) blockSet(nx, ny, nz, now);
            }
        }
        /** What the crosshair rests on, by the outlines (a vine too). */
        Hit sight(float yaw, float pitch) {
            var e = eye();
            double k = Math.cos(Math.toRadians(pitch)), dx = -Math.sin(Math.toRadians(yaw)) * k, dy = -Math.sin(Math.toRadians(pitch)), dz = Math.cos(Math.toRadians(yaw)) * k;
            return ray.cast(g, e.x, e.y, e.z, e.x + dx, e.y + dy, e.z + dz, reach()) ? new Hit(ray.px, ray.py, ray.pz, ray.face, ray.hx, ray.hy, ray.hz, false) : null;
        }
        @Override public Hit lastHit() { return forced != null ? forced : sight(yaw, pitch); }
        @Override public void holdAttack(boolean h) { attack = h; }
        @Override public void tick() {
            Hit h = use || attack ? lastHit() : null;
            if (use && h != null) {
                int item = slots[selected].getItem(), s = slots[selected].getCount() == 0 ? 0 : rules.predict(item, h, yaw, pitch, sneak);
                int px = rules.placedX, py = rules.placedY, pz = rules.placedZ;
                boolean body = StateInfo.fullCube[s] && px + 1 > x - 0.3 && px < x + 0.3 && pz + 1 > z - 0.3 && pz < z + 0.3 && py + 1 > y && py < y + 1.8;
                if (s != 0 && !body) { slots[selected] = new Stack(item, slots[selected].getCount() - 1); blockSet(px, py, pz, s); }
            } else if (attack && h != null) blockSet(h.x, h.y, h.z, 0);
            use = false;
            super.tick();
        }
    }

    /** What the game does with these items and blocks (26.2). */
    static final class Rules262 extends Oracle {
        final Garden w;
        Rules262(Garden w) { this.w = w; }
        interface View { int at(int x, int y, int z); }

        static boolean is(int s, int plant) { return s != 0 && StateInfo.block[s] == plant; }
        /** MultifaceBlock.canAttachTo: the face of the neighbour in direction d that looks back is full. */
        static boolean attach(View v, int x, int y, int z, int d) {
            int s = v.at(x + Hit.DX[d], y + Hit.DY[d], z + Hit.DZ[d]);
            return StateInfo.fullCube[s];
        }
        /** VineBlock.canSupportAtFace */
        static boolean vineHeld(View v, int x, int y, int z, int d) {
            if (d == 0) return false;
            if (attach(v, x, y, z, d)) return true;
            return d > 1 && is(v.at(x, y + 1, z), VINE) && (StateInfo.faces[v.at(x, y + 1, z)] >> d & 1) != 0;
        }
        /** VineBlock.getUpdatedState: the faces that hold. */
        static int vineKept(View v, int s, int x, int y, int z) {
            int f = StateInfo.faces[s];
            for (int d = 1; d < 6; d++) if ((f >> d & 1) != 0 && !vineHeld(v, x, y, z, d)) f &= ~(1 << d);
            return f;
        }
        /** The sky's light only: 15 under the open sky, dim under a roof. */
        static int light(View v, int x, int y, int z) { for (int k = y + 1; k < 60; k++) if (StateInfo.fullCube[v.at(x, k, z)]) return 10; return 15; }
        static boolean canSurvive(View v, int s, int x, int y, int z) {
            if (is(s, VINE)) return vineKept(v, s, x, y, z) != 0;
            if (is(s, LICHEN)) { for (int d = 0; d < 6; d++) if ((StateInfo.faces[s] >> d & 1) != 0 && !attach(v, x, y, z, d)) return false; return StateInfo.faces[s] != 0; }
            if (s == MUSHROOM) { int b = v.at(x, y - 1, z); return b == MYCELIUM || light(v, x, y, z) < 13 && StateInfo.fullCube[b]; }
            return true;
        }
        /** updateShape for a change in direction d. */
        int updateShape(int s, int x, int y, int z, int d) {
            if (is(s, VINE)) { if (d == 0) return s; int f = vineKept(w::blockAt, s, x, y, z); return f == 0 ? 0 : vine(f); }
            if (is(s, LICHEN)) { int f = StateInfo.faces[s]; if ((f >> d & 1) != 0 && !attach(w::blockAt, x, y, z, d)) f &= ~(1 << d); return f == 0 ? 0 : lichen(f); }
            return canSurvive(w::blockAt, s, x, y, z) ? s : 0;
        }
        /** canBeReplaced(context) */
        static boolean replaced(int s, int item) {
            if (is(s, VINE) && item == I_VINE) return Integer.bitCount(StateInfo.faces[s]) < 5;
            if (is(s, LICHEN)) return item != I_LICHEN || Integer.bitCount(StateInfo.faces[s]) < 6;
            return StateInfo.replaceable[s];
        }
        /** Direction.orderedByNearest */
        static int[] nearest(float yaw, float pitch) {
            double p = Math.toRadians(pitch), y = -Math.toRadians(yaw), ps = Math.sin(p), pc = Math.cos(p), ys = Math.sin(y), yc = Math.cos(y);
            int ax = ys > 0 ? 5 : 4, ay = ps < 0 ? 1 : 0, az = yc > 0 ? 3 : 2;
            double xw = Math.abs(ys), ym = Math.abs(ps), zw = Math.abs(yc), xm = xw * pc, zm = zw * pc;
            int[] o;
            if (xw > zw) o = ym > xm ? new int[] {ay, ax, az} : zm > ym ? new int[] {ax, az, ay} : new int[] {ax, ay, az};
            else o = ym > zm ? new int[] {ay, az, ax} : xm > ym ? new int[] {az, ax, ay} : new int[] {az, ay, ax};
            return new int[] {o[0], o[1], o[2], o[2] ^ 1, o[1] ^ 1, o[0] ^ 1};
        }
        /** BlockItem.place up to the block that goes in; 0: nothing. */
        int place(View v, int item, Hit h, float yaw, float pitch) {
            boolean onIt = replaced(v.at(h.x, h.y, h.z), item);   // (BlockPlaceContext.replaceClicked)
            int x = onIt ? h.x : h.x + Hit.DX[h.face], y = onIt ? h.y : h.y + Hit.DY[h.face], z = onIt ? h.z : h.z + Hit.DZ[h.face], now = v.at(x, y, z);
            placedX = x; placedY = y; placedZ = z;
            if (!onIt && !replaced(now, item)) return 0;
            int s = 0;
            if (item == I_VINE || item == I_LICHEN) {
                int plant = item == I_VINE ? VINE : LICHEN, had = is(now, plant) ? StateInfo.faces[now] : 0;
                java.util.ArrayList<Integer> dirs = new java.util.ArrayList<>();
                for (int d : nearest(yaw, pitch)) dirs.add(d);
                if (!onIt) { dirs.remove(Integer.valueOf(h.face ^ 1)); dirs.add(0, h.face ^ 1); }
                for (int d : dirs) if ((had >> d & 1) == 0 && (plant == VINE ? vineHeld(v, x, y, z, d) : attach(v, x, y, z, d))) { s = plant + (had | 1 << d); break; }
                if (s == 0 && plant == VINE && is(now, VINE)) s = now;
            } else s = item == I_MUSHROOM ? MUSHROOM : item == I_MYCELIUM ? MYCELIUM : WaterCellTest.Rulebook.state(item);
            return s != 0 && canSurvive(v, s, x, y, z) ? s : 0;
        }
        @Override public int predict(int item, Hit h, float yaw, float pitch, boolean sneak) { return place(w::blockAt, item, h, yaw, pitch); }
        @Override public Hit pick(Client c, float yaw, float pitch) { return w.sight(yaw, pitch); }
        @Override public boolean survivesWithout(int x, int y, int z, int gx, int gy, int gz) {
            return canSurvive((qx, qy, qz) -> qx == gx && qy == gy && qz == gz ? 0 : w.blockAt(qx, qy, qz), w.blockAt(x, y, z), x, y, z);
        }
        @Override public boolean floats(int s) { return canSurvive((x, y, z) -> 0, s, 0, 0, 0); }
        /** ServerOracle.table: against a lone block; mycelium too with MCB_MUSHROOM (BlockFacts.tableBases). */
        @Override public char[] table(int item) {
            char[] t = new char[TABLE_SIZE];
            for (int base : Sw.env("MCB_MUSHROOM") != null ? new int[] {SimplePalette.STONE, MYCELIUM} : new int[] {SimplePalette.STONE}) {
                boolean any = false;
                for (int f = 0; f < 6; f++) for (int q = 0; q < 4; q++) for (int yc = 0; yc < NYAW; yc++) for (int pc = 0; pc < NPITCH; pc++) for (int sn = 0; sn < 2; sn++) {
                    int s = place((x, y, z) -> x == 0 && y == 0 && z == 0 ? base : 0, item, new Hit(0.5, 0.5, 0.5, f, 0, 0, 0, false), yawCentre(yc), pitchCentre(pc));
                    t[index(f, q, yc, pc, sn == 1)] = (char) s;
                    any |= s != 0;
                }
                if (any) break;
            }
            return t;
        }
    }
}
