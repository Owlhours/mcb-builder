package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mcb.build.ItemInfo;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.schem.Schem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Less walking in a large build: what a load holds (LoadAhead), the order of the chests, straight ways and jumps (Strides), blocks put down on the way (LessWalking). */
class LessWalkingTest {
    @BeforeAll static void tables() {
        SimplePalette.install();
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);
    }
    @AfterEach void allOff() { Strides.STRAIGHT = Strides.RUNJUMP = Strides.WALKPLACE = false; }

    // ---- what a load holds
    static final int A = SimplePalette.I_STONE, B = SimplePalette.I_PLANKS, C = SimplePalette.I_GLASS;

    /** Columns in a row along x: each string a column from the bottom up, a letter a cell that takes n of A, B or C, '-' one of a kind that is not to be had, '#' one that is blocked. */
    static Map<Integer, Integer> load(int n, int at, int capacity, int must, String... columns) {
        Map<Integer, Integer> need = new LinkedHashMap<>();
        if (must != ItemInfo.NONE) need.put(must, 64);
        int[] next = new int[columns.length];
        for (int x = 0; x < next.length; x++) next[x] = columns[x].isEmpty() ? LoadAhead.NONE : 0;
        LoadAhead.plan(new LoadAhead.Build() {
            @Override public int next(int x, int fromY, int z) { return fromY < columns[x].length() ? fromY : LoadAhead.NONE; }
            @Override public boolean held(int x, int y, int z) { return false; }
            @Override public boolean blocked(int x, int y, int z) { return columns[x].charAt(y) == '#'; }
            @Override public int[] takes(int x, int y, int z) { return switch (columns[x].charAt(y)) { case 'A' -> new int[] {A, n, ItemInfo.NONE}; case 'B' -> new int[] {B, n, ItemInfo.NONE}; case 'C' -> new int[] {C, n, ItemInfo.NONE}; default -> null; }; }
        }, next, 0, 0, columns.length, 1, new int[] {at, 0, 0}, 10, need, must, must == ItemInfo.NONE ? 0 : 1, capacity);
        return need;
    }

    @Test void aLoadHoldsWhatComesNextFromWhereTheWorkIs() {
        assertEquals(Map.of(A, 3, B, 1), load(1, 0, 5, ItemInfo.NONE, "A", "AB", "A"));
        // one stack: the kind that is nearest; the other end's kinds wait for the next trip
        assertEquals(Map.of(A, 2), load(1, 0, 1, ItemInfo.NONE, "A", "A", "", "C", "C"));
        assertEquals(Map.of(C, 2), load(1, 4, 1, ItemInfo.NONE, "A", "A", "", "C", "C"));
    }
    @Test void whatWaitsForACellWithoutRoomIsNotLoaded() {
        // B has no room: the A above it cannot go in with this load, nor can the A in the column beside it from its height on
        assertEquals(Map.of(A, 3), load(1, 0, 1, ItemInfo.NONE, "ABAAA", "AAAAA"));
        assertEquals(Map.of(A, 8, B, 1), load(1, 0, 2, ItemInfo.NONE, "ABAAA", "AAAA"));
    }
    @Test void aCellThatCannotGoInHoldsUpWhatWaitsForIt() { assertEquals(Map.of(A, 3), load(1, 0, 9, ItemInfo.NONE, "A#A", "AAA")); }
    @Test void whatIsNotToBeHadHoldsUpNothing() { assertEquals(Map.of(A, 5), load(1, 0, 9, ItemInfo.NONE, "A-A", "AAA")); }
    @Test void theStackOfTheKindTheTripIsForIsForItsCells() {
        // (65 of A: a second stack; the first is the one counted before)
        assertEquals(Map.of(A, 64), load(16, 0, 1, A, "AAAA"));
        assertEquals(Map.of(A, 80), load(16, 0, 2, A, "AAAAA"));
        assertEquals(Map.of(A, 64), load(16, 0, 1, A, "AAAAA"));
    }
    @Test void aSecondStackNeedsRoom() {
        assertEquals(Map.of(A, 64), load(32, 0, 1, ItemInfo.NONE, "AAA"));
        assertEquals(Map.of(A, 96), load(32, 0, 2, ItemInfo.NONE, "AAA"));
    }

    // ---- MCB_LOADWAY
    /** The same columns, one cell of floor below them; what is carried: kind -> the stacks of it. A level counts 0.4. */
    static Map<Integer, Integer> way(int n, int at, int capacity, int must, Map<Integer, int[]> carried, String... columns) {
        Map<Integer, Integer> need = new LinkedHashMap<>();
        if (must != ItemInfo.NONE) need.put(must, 64);
        int[] next = new int[columns.length];
        for (int x = 0; x < next.length; x++) next[x] = columns[x].isEmpty() ? LoadAhead.NONE : 0;
        LoadWay.plan(new LoadWay.Build() {
            @Override public int next(int x, int fromY, int z) { return fromY < columns[x].length() ? fromY : LoadAhead.NONE; }
            @Override public boolean held(int x, int y, int z) { return false; }
            @Override public boolean blocked(int x, int y, int z) { return columns[x].charAt(y) == '#'; }
            @Override public int[] takes(int x, int y, int z) { return switch (columns[x].charAt(y)) { case 'A' -> new int[] {A, n, ItemInfo.NONE}; case 'B' -> new int[] {B, n, ItemInfo.NONE}; case 'C' -> new int[] {C, n, ItemInfo.NONE}; default -> null; }; }
            @Override public boolean full(int x, int y, int z) { return y < 0; }
            @Override public boolean wanted(int x, int y, int z) { return z == 0 && x >= 0 && x < columns.length && y >= 0 && y < columns[x].length(); }
            @Override public int airBelow(int x, int y, int z) { return y; }
            @Override public int slots(int item, int m) {
                int have = 0; int[] s = carried.getOrDefault(item, new int[0]);
                for (int k : s) have += k;
                return m <= have ? s.length : s.length + (m - have + 63) / 64;
            }
        }, next, 0, 0, columns.length, 1, new int[] {at, 0, 0}, new LoadWay.Cost(0.4, 60, 2, 1000, 3), need, must, capacity);
        return need;
    }
    @Test void aLoadFollowsTheWayOfTheBot() {
        // from x = 2 on: one to the side costs more than a level, so its own column first, then the next one from up there: both are full before x = 0 comes
        assertEquals(Map.of(A, 1, B, 1), way(1, 2, 2, ItemInfo.NONE, Map.of(), "C", "", "AB"));
        // each cell the nearest to the one before: along the row, not in rings round the beginning (x = 2, then 3, 4; the C at x = 0 is as near to the beginning as x = 4 is)
        assertEquals(Map.of(A, 2, B, 1), way(1, 2, 2, ItemInfo.NONE, Map.of(), "C", "", "A", "A", "B"));
    }
    @Test void whatIsLeftInTheBagKeepsItsSlot() {
        // 10 of A in the bag, 20 wanted: the new stack comes on top of them, two slots; there is none for B
        assertEquals(Map.of(A, 20), way(20, 0, 2, ItemInfo.NONE, Map.of(A, new int[] {10}), "A", "B"));
        assertEquals(Map.of(A, 20, B, 20), way(20, 0, 3, ItemInfo.NONE, Map.of(A, new int[] {10}), "A", "B"));
        // enough of it there: nothing is fetched
        assertEquals(Map.of(A, 20, B, 20), way(20, 0, 2, ItemInfo.NONE, Map.of(A, new int[] {30}), "A", "B"));
    }
    @Test void onTheWayTooACellThatCannotGoInHoldsUpWhatWaitsForIt() { assertEquals(Map.of(A, 3), way(1, 0, 9, ItemInfo.NONE, Map.of(), "A#A", "AAA")); }
    @Test void onTheWayTooTheStackOfTheKindTheTripIsForIsForItsCells() {
        assertEquals(Map.of(A, 64, B, 16), way(16, 0, 2, A, Map.of(), "AAAAB"));
        assertEquals(Map.of(A, 80), way(16, 0, 2, A, Map.of(), "AAAAA", ""));
    }

    // ---- the chests of a trip
    static List<Integer> tour(int[] at, int[] end, int[]... stops) {
        List<int[]> t = LessWalking.tour(at, Arrays.asList(stops), end);
        List<Integer> k = new ArrayList<>();
        for (int[] s : t) k.add(Arrays.asList(stops).indexOf(s));
        return k;
    }
    @Test void theChestsComeInTheOrderOfTheWay() {
        assertEquals(List.of(1, 2, 0), tour(new int[] {0, 0, 0}, new int[] {20, 0, 0}, new int[] {9, 0, 0}, new int[] {2, 0, 0}, new int[] {5, 0, 0}));
        // the nearest first would leave the one behind for last: out to it first, as the way ends on the other side
        assertEquals(List.of(0, 1, 2), tour(new int[] {0, 0, 0}, new int[] {30, 0, 0}, new int[] {-3, 0, 0}, new int[] {2, 0, 0}, new int[] {10, 0, 0}));
        assertEquals(List.of(1, 0), tour(new int[] {0, 0, 0}, new int[] {0, 0, 0}, new int[] {0, 0, 2}, new int[] {7, 0, 0}), "the other row counts four times");
        assertEquals(List.of(0), tour(new int[] {0, 0, 0}, new int[] {0, 0, 0}, new int[] {3, 0, 0}));
    }

    // ---- straight ways
    /** A flat floor of 24 by 12, feet at y = 11, on five blocks of stone that a test digs into. */
    static Grid floor() {
        Grid g = new Grid(0, 6, 0, 24, 14, 12, new char[24 * 14 * 12], 2, 2, 2, 4, SimplePalette.STONE);
        for (int y = 6; y < 11; y++) for (int z = -2; z < 14; z++) for (int x = -2; x < 26; x++) if (g.in(x, y, z)) g.set(x, y, z, SimplePalette.STONE);
        return g;
    }
    static void hole(Grid g, int x, int z, int deep) { for (int k = 1; k <= deep; k++) g.set(x, 11 - k, z, SimplePalette.AIR); }
    static boolean straight(Grid g, double px, double pz, double tx, double tz, boolean hurts) { return Strides.straightFree(g, px, pz, tx, tz, 11, 0, hurts); }

    @Test void straightAcrossAnOpenFloor() {
        Grid g = floor();
        assertTrue(straight(g, 1.5, 1.5, 20.5, 9.5, false));
        assertTrue(straight(g, 1.5, 1.5, 20.5, 9.5, true));
        // a wall beside the way: the body needs 0.32 to each side
        g.set(10, 11, 6, SimplePalette.STONE);
        assertTrue(straight(g, 1.5, 5.5, 20.5, 5.5, false));
        assertFalse(straight(g, 1.5, 5.7, 20.5, 5.7, false));
        assertFalse(straight(g, 1.5, 1.5, 20.5, 11.5, false), "through it");
        g.set(10, 11, 6, SimplePalette.AIR);
        g.set(10, 12, 6, SimplePalette.STONE);
        assertFalse(straight(g, 1.5, 6.5, 20.5, 6.5, false), "at the head");
        g.set(10, 12, 6, SimplePalette.AIR);
        g.set(10, 11, 6, SimplePalette.WATER);
        assertFalse(straight(g, 1.5, 6.5, 20.5, 6.5, false), "water");
        g.set(10, 11, 6, SimplePalette.SLAB_BOTTOM);
        assertFalse(straight(g, 1.5, 6.5, 20.5, 6.5, false), "a slab is stepped over, not walked through");
    }
    @Test void aHoleBesideTheWay() {
        Grid g = floor();
        hole(g, 10, 6, 1);
        assertFalse(straight(g, 1.5, 6.5, 20.5, 6.5, false), "no floor");
        assertTrue(straight(g, 1.5, 5.8, 20.5, 5.8, false), "the middle of the body stays on the floor");
        assertTrue(straight(g, 1.5, 5.8, 20.5, 5.8, true), "one down does no harm");
        hole(g, 10, 6, 3);
        assertTrue(straight(g, 1.5, 5.8, 20.5, 5.8, true), "nor three");
        hole(g, 10, 6, 4);
        assertTrue(straight(g, 1.5, 5.8, 20.5, 5.8, false));
        assertFalse(straight(g, 1.5, 5.8, 20.5, 5.8, true), "four down: not where falls hurt");
        assertTrue(straight(g, 1.5, 5.5, 20.5, 5.5, true), "along the middle of the next row it is well clear");
    }
    @Test void theFarthestCellOfTheRoute() {
        Grid g = floor();
        // three along x, three along z, three along x
        int[] path = {1, 11, 1, 2, 11, 1, 3, 11, 1, 4, 11, 1, 4, 11, 2, 4, 11, 3, 4, 11, 4, 5, 11, 4, 6, 11, 4};
        assertEquals(8, Strides.straightTo(g, 1.5, 11, 1.5, 1, 11, 1, path, 1, 9, false));
        assertEquals(1, Strides.straightTo(g, 1.5, 11.2, 1.5, 1, 11, 1, path, 1, 9, false), "not off the floor");
        hole(g, 3, 2, 1); hole(g, 4, 3, 1); hole(g, 5, 3, 1);
        assertEquals(3, Strides.straightTo(g, 1.5, 11, 1.5, 1, 11, 1, path, 1, 9, false), "round the hole as the route goes");
    }
    @Test void aDropThatHurts() {
        Grid g = floor();
        assertFalse(Strides.harmfulDrop(g, 5, 11, 5));
        hole(g, 5, 5, 3);
        assertFalse(Strides.harmfulDrop(g, 5, 11, 5));
        g.set(5, 8, 5, SimplePalette.LAVA);
        assertTrue(Strides.harmfulDrop(g, 5, 11, 5), "lava at the bottom");
        hole(g, 5, 5, 4);
        assertTrue(Strides.harmfulDrop(g, 5, 11, 5));
        assertTrue(Strides.edgeNear(g, 6.9, 11, 5.5, 1));
        assertFalse(Strides.edgeNear(g, 7.1, 11, 5.5, 1));
        g.set(5, 11, 5, SimplePalette.STONE); g.set(5, 12, 5, SimplePalette.STONE);
        assertFalse(Strides.harmfulDrop(g, 5, 11, 5), "a wall is no drop");
    }

    // ---- jumps on the run
    @Test void whereItMayJumpOnTheRun() {
        Grid g = floor();
        assertTrue(Strides.jumpFloor(g, 2.5, 11, 5.5, 10, 0, true));
        hole(g, 6, 7, 4);
        assertTrue(Strides.jumpFloor(g, 2.5, 11, 5.5, 10, 0, false));
        assertTrue(Strides.jumpFloor(g, 2.5, 11, 5.5, 10, 0, true), "a drop 1.5 from the way");
        hole(g, 6, 6, 4);
        assertTrue(Strides.jumpFloor(g, 2.5, 11, 5.5, 10, 0, false));
        assertFalse(Strides.jumpFloor(g, 2.5, 11, 5.5, 10, 0, true), "a drop right beside the way");
        g = floor();
        g.set(6, 13, 5, SimplePalette.STONE);
        assertFalse(Strides.jumpFloor(g, 2.5, 11, 5.5, 10, 0, false), "no head room");
        g = floor();
        g.set(7, 10, 7, SimplePalette.LAVA);
        assertFalse(Strides.jumpFloor(g, 2.5, 11, 5.5, 10, 0, false), "lava two blocks from the way");
        assertTrue(Strides.jumpFloor(g, 2.5, 11, 4.5, 10, 0, false), "three blocks");
    }
    @Test void onlyAtASprintAndStraightOn() {
        assertTrue(Strides.runsTowards(0.15, 0, 8, 0));
        assertTrue(Strides.runsTowards(0.15, 0.02, 8, 0));
        assertFalse(Strides.runsTowards(0.15, 0.05, 8, 0));
        assertFalse(Strides.runsTowards(0.09, 0, 8, 0));
        assertFalse(Strides.runsTowards(-0.15, 0, 8, 0));
    }
    @Test void downTheStepsWithoutTurningBack() {
        Grid g = floor();
        int[] on = {1, 13, 1, 2, 12, 1, 3, 11, 1}, turn = {1, 13, 1, 2, 12, 1, 2, 11, 2}, flat = {1, 13, 1, 2, 13, 1, 3, 13, 1};
        assertTrue(Strides.runsOnDown(g, 12.5, on, 1, false));
        assertTrue(Strides.runsOnDown(g, 12.5, on, 1, true));
        assertFalse(Strides.runsOnDown(g, 11.9, on, 1, false), "past it already");
        assertFalse(Strides.runsOnDown(g, 12.5, turn, 1, false));
        assertFalse(Strides.runsOnDown(g, 13.5, flat, 1, false));
        hole(g, 4, 1, 4);
        assertTrue(Strides.runsOnDown(g, 12.5, on, 1, false));
        assertFalse(Strides.runsOnDown(g, 12.5, on, 1, true), "a drop behind the last step");
    }

    @Test void notAtARunOntoALedge() {
        Grid g = floor();
        int[] down = {1, 13, 1, 2, 11, 1, 2, 11, 2}, level = {1, 11, 1, 2, 11, 1};
        assertFalse(Strides.ontoLedge(g, down, 1), "floor goes on behind the step");
        hole(g, 3, 1, 4);
        assertTrue(Strides.ontoLedge(g, down, 1));
        assertFalse(Strides.ontoLedge(g, down, 2), "level again");
        assertFalse(Strides.ontoLedge(g, level, 1), "no step down");
        assertFalse(Strides.ontoLedge(g, down, 0), "the start of the way");
        g = floor(); hole(g, 3, 1, 2);
        assertTrue(Strides.ontoLedge(g, down, 1), "two blocks behind the ledge, but four from where the step begins");
    }

    // ---- blocks put down on the way
    @Test void theKeysThatCarryTheBodyWhileItLooksElsewhere() {
        // (yaw 0 looks to +z, 90 to -x; left of +z is +x)
        assertEquals(Strides.FORWARD, Strides.keysFor(0, 0, 1));
        assertEquals(Strides.BACK, Strides.keysFor(0, 0, -1));
        assertEquals(Strides.LEFT, Strides.keysFor(0, 1, 0));
        assertEquals(Strides.RIGHT, Strides.keysFor(0, -1, 0));
        assertEquals(Strides.FORWARD | Strides.RIGHT, Strides.keysFor(0, -1, 1));
        assertEquals(Strides.FORWARD | Strides.RIGHT, Strides.keysFor(45, -1, 0));
        assertEquals(Strides.FORWARD, Strides.keysFor(90, -1, 0.3));
        assertEquals(Strides.FORWARD | Strides.RIGHT, Strides.keysFor(90, -1, -1));
        assertEquals(0, Strides.keysFor(0, 0, 0));
    }
    @Test void whatStandsInTheWay() {
        int[] path = {1, 11, 1, 2, 11, 1, 3, 11, 1, 3, 11, 2, 3, 11, 3};
        // walking from (1.5,1.5) straight to the last cell (3.5,3.5)
        assertTrue(LessWalking.onTheWay(1.5, 11, 1.5, path, 4, 3.5, 3.5, 2, 11, 2), "on the line");
        assertTrue(LessWalking.onTheWay(1.5, 11, 1.5, path, 4, 3.5, 3.5, 2, 13, 2), "at the head of a jump");
        assertTrue(LessWalking.onTheWay(1.5, 11, 1.5, path, 4, 3.5, 3.5, 2, 10, 2), "its floor");
        assertFalse(LessWalking.onTheWay(1.5, 11, 1.5, path, 4, 3.5, 3.5, 2, 9, 2));
        assertFalse(LessWalking.onTheWay(1.5, 11, 1.5, path, 4, 3.5, 3.5, 5, 11, 2));
        assertTrue(LessWalking.onTheWay(1.5, 11, 1.5, path, 4, 3.5, 3.5, 3, 14, 3), "over the end of the route: a column may go up there");
        assertTrue(LessWalking.onTheWay(1.5, 11, 1.5, path, 1, 2.5, 1.5, 3, 11, 2), "a later cell of the route");
    }

    /** A floor of stone 20 by 20 with a row of planks wanted along z = 4, the bot at (1, 2, 1) with planks in its hand. */
    static WaterCellTest.World world;
    static Builder site(boolean fallsHurt) {
        int n = 20;
        char[] tgt = new char[n * 3 * n];
        for (int x = 0; x < n; x++) tgt[4 * n + x] = SimplePalette.PLANKS;
        WaterCellTest.World w = world = new WaterCellTest.World(n, (char) SimplePalette.STONE, 1.5, 2, 1.5);
        w.put(0, SimplePalette.I_PLANKS, 64);
        Site site = new Site(new Target(new Schem(n, 3, n, tgt)), 0, 2, 0, Map.of());
        Site.Stock start = new Site.Stock(SimplePalette.I_AIR, 0, 0, 2, 0, 0);
        start.ay = 2; start.px = start.pz = 0.5;
        site.stock.add(start);
        Rules r = Rules.headless();
        r.fallDamage = fallsHurt;
        Builder b = new Builder(w, new Grid(0, 2, 0, n, 3, n, tgt, 4, 4, 4, 4, SimplePalette.STONE), site, new WaterCellTest.Rulebook(w), r);
        return b;
    }
    /** 15 along x, then 12 along z. */
    static int[] corner() {
        int[] p = new int[28 * 3];
        for (int k = 0; k < 28; k++) { p[k * 3] = 1 + Math.min(k, 15); p[k * 3 + 1] = 2; p[k * 3 + 2] = 1 + Math.max(0, k - 15); }
        return p;
    }
    static long walk(boolean straight, boolean run, boolean fallsHurt) {
        Strides.STRAIGHT = straight; Strides.RUNJUMP = run;
        Builder b = site(fallsHurt);
        assertTrue(b.follow(corner(), 1, 28), "gets there");
        assertEquals(16, b.cx()); assertEquals(13, b.cz()); assertEquals(2, b.cy());
        assertEquals(run, b.runJumps > 0);
        return b.ticks;
    }
    @Test void straightAcrossIsFasterAndWithJumpsItGetsThereToo() {
        long plain = walk(false, false, false), straight = walk(true, false, false);
        assertTrue(straight < plain * 0.8, plain + " ticks along the route, " + straight + " straight");
        // (this world knows no push from a jump at a sprint: how much faster it is, the simulator says)
        assertEquals(walk(true, true, false), walk(true, true, true), "where falls hurt the same on a floor without edges");
    }
    /** On its way it puts down the stone it passes; on the step to the middle of a cell (a placement under way: what it holds is for that) nothing. */
    @Test void onTheWayAStoneGoesInButNotOnTheStepToTheMiddle() {
        Builder b = site(true);
        world.put(0, SimplePalette.I_STONE, 64);
        b.colNext = new int[b.g.nx * b.g.nz];
        java.util.Arrays.fill(b.colNext, BuildState.NONE);
        for (int x = 0; x < 20; x++) { b.g.tgt[b.g.idx(x, 2, 4)] = SimplePalette.STONE; b.colNext[(4 - b.g.z0) * b.g.nx + x - b.g.x0] = 2; }
        b.settle();
        int[] path = {1, 2, 1, 2, 2, 1};
        Body.WalkClick k = b.walkClick(path, 1, 2.5, 1.5);
        assertNotNull(k); assertEquals(4, k.z()); assertEquals(SimplePalette.I_STONE, k.item());
        System.arraycopy(path, 3, b.one, 0, 3);
        assertNull(b.walkClick(b.one, 0, 2.5, 1.5));
    }
    /** (MCB_STUCKIN) The hop out of a cell where nobody can stand goes to the next cell, but not towards a drop that hurts. */
    @Test void theHopOutOfACellGoesNextDoor() {
        Builder b = site(true);
        b.settle();
        assertTrue(b.hopTo(2, 2, 1));
        assertEquals(2, b.cx()); assertEquals(1, b.cz()); assertEquals(2, b.cy());
        assertFalse(b.hopTo(4, 2, 1), "not next door");
        assertFalse(b.hopTo(2, 2, -10), "nor there");
    }
    @Test void aHungryBotWithNothingToEatDoesNotRun() {
        Builder b = site(true);
        assertTrue(b.fedToRun());
        WaterCellTest.World hungry = new WaterCellTest.World(4, (char) SimplePalette.STONE, 1.5, 2, 1.5) { @Override public int food() { return 14; } };
        Builder h = new Builder(hungry, b.g, b.site, b.oracle, b.rules);
        assertFalse(h.fedToRun(), "down to where it would eat, and nothing to eat");
        hungry.put(3, SimplePalette.I_MOSS, 5);
        h.foods.add(SimplePalette.I_MOSS);
        assertTrue(h.fedToRun(), "it carries food: it will eat");
    }
}
