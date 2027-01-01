package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.util.Map;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.Vec3;
import mcb.schem.Schem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The rules for the end of a large build (Finish), each with its switch on and off. */
class FinishTest {
    static final int SX = 14, SY = 20, SZ = 9;

    @BeforeAll static void tables() {
        SimplePalette.install();
        for (String b : Site.LOOSE) StateInfo.defaults.putIfAbsent(b, SimplePalette.MOSS);
    }
    @AfterEach void allOff() {
        Finish.KEEPWAYS = 0; Finish.WAYSFOR = false;
        Finish.CLEANFREE = Finish.SWEEPLAVA = Finish.FOOTING = Finish.FIRSTSTEP = Finish.BACKFIRST = Finish.SANDSTRING = false;
    }

    /** A player on the ground at (x, y, z) with loose blocks and scaffolding, whom no key moves. */
    static class Still extends OwnToolsTest.Inv {
        Grid g;
        double x = 0.5, y = 1, z = 0.5;
        float pitch = Float.NaN;
        boolean stop;
        @Override public double x() { return x; }
        @Override public double y() { return y; }
        @Override public double z() { return z; }
        @Override public Vec3 eye() { return new Vec3(x, y + 1.62, z); }
        @Override public int blockAt(int x, int y, int z) { return g.get(x, y, z); }
        @Override public void look(float yaw, float p) { if (stop && Math.abs(p) == 90) { pitch = p; throw new Looked(); } }
    }
    static final class Looked extends RuntimeException { }

    /** Such a player whose clicks do something: what it hits breaks, what it clicks at gets a moss block on that face, and with nothing under it, it falls. */
    static final class Digging extends Still {
        mcb.game.Hit at;
        boolean hits;
        @Override public void forceHit(mcb.game.Hit h) { at = h; }
        @Override public void clickUse() {
            int f = at.face, x = at.x + (f == 4 ? -1 : f == 5 ? 1 : 0), y = at.y + (f == 0 ? -1 : f == 1 ? 1 : 0), z = at.z + (f == 2 ? -1 : f == 3 ? 1 : 0);
            if (StateInfo.air[g.get(x, y, z)]) g.set(x, y, z, SimplePalette.MOSS);
        }
        @Override public void holdAttack(boolean on) { hits = on; }
        @Override public void tick() {
            if (hits) g.set(at.x, at.y, at.z, 0);
            if (!onGround()) y--;
        }
        @Override public boolean onGround() { return g.get((int) x, (int) y - 1, (int) z) != 0; }
    }

    static Still player;
    /** An empty box on flat ground (its floor at y = 1), with {@code tgt} wanted in it. */
    static Builder site(char[] tgt) { return site(tgt, new Still()); }
    static Builder site(char[] tgt, Still c) {
        Grid g = new Grid(0, 1, 0, SX, SY, SZ, tgt, 4, 4, 4, 4, SimplePalette.STONE);
        player = c;
        c.g = g;
        for (int k = 0; k < 4; k++) c.put(k, k < 2 ? SimplePalette.I_MOSS : SimplePalette.I_SCAFFOLDING, 64);
        Site site = new Site(new Target(new Schem(SX, SY, SZ, tgt)), 0, 1, 0, Map.of());
        Site.Stock start = new Site.Stock(SimplePalette.I_AIR, 0, 0, 1, 0, 0);
        start.ay = 1; start.px = start.pz = 0.5;
        site.stock.add(start);
        return new Builder(c, g, site, new LeftOutBuilderTest.AnyClick(), Rules.client(48));
    }
    static Builder site() { return site(new char[SX * SY * SZ]); }
    static void put(Builder b, int x, int y, int z, int state) { b.g.set(x, y, z, state); b.addScaffold(x, y, z); }
    /** A scaffolding column n pieces high on the ground. */
    static void column(Builder b, int x, int z, int n) { for (int y = 1; y <= n; y++) put(b, x, y, z, SimplePalette.SCAFFOLDING); }

    @Test void aPieceNotGoneForAnyMoreKeepsNoWay() {
        Builder b = site();
        column(b, 4, 4, 10);
        put(b, 9, 12, 4, SimplePalette.MOSS);
        Finish.KEEPWAYS = 8;
        int far = b.g.idx(9, 12, 4);
        for (boolean on : new boolean[] {false, true}) {
            Finish.WAYSFOR = on;
            b.noteWays(new IntOpenHashSet());
            assertTrue(b.keepsWay(4, 1, 4), "it may still be had");
            b.comesBack.put(far, 3);   // (three times taken away and there again)
            b.noteWays(new IntOpenHashSet());
            assertEquals(!on, b.keepsWay(4, 1, 4));
            b.comesBack.clear();
            b.shortAt.put(far, Integer.MAX_VALUE);   // (too high for the blocks there are)
            b.noteWays(new IntOpenHashSet());
            assertEquals(!on, b.keepsWay(4, 1, 4));
            b.shortAt.clear();
        }
    }

    @Test void aLongColumnStaysWhileSomethingHigherIsLeft() {
        Builder b = site();
        column(b, 4, 4, 10);
        column(b, 7, 4, 7);
        put(b, 9, 12, 4, SimplePalette.MOSS);
        b.noteWays(new IntOpenHashSet());
        assertFalse(b.keepsWay(4, 5, 4), "switch off: as before");
        Finish.KEEPWAYS = 8;
        b.noteWays(new IntOpenHashSet());
        assertTrue(b.keepsWay(4, 1, 4), "its foot");
        assertTrue(b.keepsWay(4, 10, 4), "its top");
        assertFalse(b.keepsWay(7, 1, 4), "seven pieces: no way up");
        assertFalse(b.keepsWay(9, 12, 4), "no scaffolding");
        // the loose block could not be had, and nothing else is left: it holds the column no longer
        IntOpenHashSet hopeless = new IntOpenHashSet(new int[] {b.g.idx(9, 12, 4)});
        b.noteWays(hopeless);
        assertTrue(b.keepsWay(4, 1, 4), "that may still be had");
        b.waysReleased = true;
        b.noteWays(hopeless);
        assertFalse(b.keepsWay(4, 1, 4));
        // one that is not this clean-up's either
        b.waysReleased = false;
        b.leaveAlone = hopeless;
        b.noteWays(new IntOpenHashSet());
        assertFalse(b.keepsWay(4, 1, 4));
        b.leaveAlone = null;
        b.maxTicks = 40_000;   // (short)
        b.noteWays(new IntOpenHashSet());
        assertFalse(b.keepsWay(4, 1, 4), "no time");
    }

    /** The bot stands on a piece that hangs on a column beside it, over lava. */
    @Test void nothingGoesFromUnderTheBotOverLava() {
        Builder b = site();
        column(b, 4, 4, 5);
        put(b, 5, 5, 4, SimplePalette.SCAFFOLDING_HANG);
        b.g.set(5, 0, 4, SimplePalette.LAVA);
        player.x = 5.5; player.y = 6; player.z = 4.5;
        assertFalse(b.dropsIntoLava(4, 5, 4), "switch off: as before");
        Finish.SWEEPLAVA = true;
        assertTrue(b.dropsIntoLava(4, 5, 4));
        b.g.set(5, 0, 4, SimplePalette.STONE);
        assertFalse(b.dropsIntoLava(4, 5, 4), "over stone");
    }

    @Test void noWayThroughABlockWithLavaBesideIt() {
        char[] tgt = new char[SX * SY * SZ];
        java.util.Arrays.fill(tgt, 0, 4 * SX * SZ, (char) SimplePalette.STONE);
        for (int[] o : new int[][] {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}}) {
            Builder b = site(tgt);
            b.supplyBlocks.add(1);   // (a container with a reserve: MCB_OWNRESERVE)
            b.g.set(5, 2, 4, SimplePalette.STONE);
            b.g.set(5 + o[0], 2 + o[1], 4 + o[2], SimplePalette.LAVA);
            Finish.SWEEPLAVA = false;
            assertTrue(b.mineTicks(5, 2, 4) > 0, "switch off: as before");
            Finish.SWEEPLAVA = true;
            assertEquals(o[1] >= 0, b.mineTicks(5, 2, 4) < 0, "lava at " + o[0] + "," + o[1] + "," + o[2]);
        }
    }

    /** Sand (the palette's dirt made into it) over a torch and over water. */
    @Test void sandLiesOnWhatDoesNotLetItFall() {
        StateInfo.gravity[SimplePalette.DIRT] = true;
        try {
            for (boolean on : new boolean[] {false, true}) for (int below : new int[] {SimplePalette.TORCH, SimplePalette.WATER, 0}) {
                char[] tgt = new char[SX * SY * SZ];
                tgt[(SZ + 4) * SX + 2] = (char) SimplePalette.DIRT;
                Builder b = site(tgt);
                player.put(5, SimplePalette.I_DIRT, 64);
                b.g.set(2, 1, 4, below);
                Finish.SANDSTRING = on;
                b.doCell(b.g.idx(2, 2, 4));
                assertEquals(!on || below != SimplePalette.TORCH, "gravity block without support".equals(b.deferWhy), "switch " + on + ", over " + StateInfo.name(below) + ": " + b.deferWhy);
            }
        } finally { StateInfo.gravity[SimplePalette.DIRT] = false; }
    }

    /** A search that ends at its limit finds the way with the limit put up. */
    @Test void aSearchMayTakeMoreSteps() {
        Grid g = NavBudgetTest.site();
        Nav nav = new Nav(g, new IntOpenHashSet());
        assertFalse(NavBudgetTest.distant(nav, 4));
        nav.far = 1000;
        assertTrue(NavBudgetTest.distant(nav, 4));
        nav.far = 0;
        assertFalse(NavBudgetTest.distant(nav, 4));
    }

    /** A loose piece hangs round the head, a gap under it: the column is begun at its foot. */
    @Test void aColumnIsBegunAtItsFoot() {
        for (boolean on : new boolean[] {false, true}) {
            Builder b = site();
            player.x = 4.5; player.z = 4.5; player.stop = true;
            put(b, 4, 2, 4, SimplePalette.SCAFFOLDING_HANG);
            Finish.FIRSTSTEP = on;
            assertThrows(Looked.class, () -> b.towerImpl(4, 1, 4, 6));
            assertEquals(on ? 90 : -90, player.pitch);
        }
    }

    /** On the ground in a cell with a gate post in it: unstick is asked, whenever it was asked last, and once a tick. */
    @Test void squeezedInBesideAPost() {
        Builder b = site();
        player.x = 4.5; player.z = 4.5;
        b.lastUnstick = -7;
        b.outOfSqueeze();
        Finish.FIRSTSTEP = true;
        b.outOfSqueeze();
        assertEquals(-7, b.lastUnstick, "a cell to stand in");
        b.g.set(4, 1, 4, SimplePalette.GATE_SHUT);
        assertTrue(b.g.stand16(4, 1, 4) < 0);
        Finish.FIRSTSTEP = false;
        b.outOfSqueeze();
        assertEquals(-7, b.lastUnstick, "switch off: as before");
        Finish.FIRSTSTEP = true;
        b.outOfSqueeze();
        assertTrue(b.lastUnstick >= 0);
    }

    /** Hung up over nothing with loose blocks in the bag, and no way through the build: down on them is tried, once from there. */
    @Test void downOnLooseBlocks() {
        Builder b = site();
        put(b, 6, 11, 4, SimplePalette.MOSS);
        player.x = 6.5; player.z = 4.5;
        b.forceMine = b.noScaffoldNav = true;   // (nothing to put up, and the way through the build has failed)
        assertTrue(b.freeItself(), "on the ground");
        assertEquals(0, b.blockDownStrands);
        player.y = 12;
        assertFalse(b.freeItself(), "(this player's clicks do nothing)");
        assertEquals(1, b.blockDownStrands);
        assertFalse(b.freeItself());
        assertEquals(1, b.blockDownStrands);
    }

    /** On a floor of the build with no free side in reach: down through the block underfoot, but only with the switch on. */
    @Test void downThroughTheFloorWhereThereIsNoSide() {
        char[] tgt = new char[SX * SY * SZ];
        for (int z = 3; z <= 5; z++) for (int x = 5; x <= 7; x++) tgt[(10 * SZ + z) * SX + x] = SimplePalette.GLASS;
        Builder b = site(tgt);
        for (int z = 3; z <= 5; z++) for (int x = 5; x <= 7; x++) b.g.set(x, 11, z, SimplePalette.GLASS);
        player.x = 6.5; player.z = 4.5; player.y = 12;
        assertFalse(b.blockDownStrand(), "(no key moves this player to the edge)");
        assertEquals(0, b.blockDownStrands);
        Finish.CLEANFREE = true;
        assertFalse(b.blockDownStrand(), "(and its clicks do nothing)");
        assertEquals(1, b.blockDownStrands);
        assertEquals(SimplePalette.GLASS, b.g.get(6, 11, 4));
        assertTrue(b.deferred.isEmpty(), "nothing was broken, so nothing is to be mended");
    }

    /** On a pane in a net of panes: the one two below is no floor to the break, which is refused, and no block goes into its cell. It is broken for a loose block. */
    @Test void downThroughThePanesBelow() {
        int pane = SimplePalette.GATE_SHUT;   // (as thin as one)
        for (boolean on : new boolean[] {false, true}) {
            Finish.CLEANFREE = on;
            char[] tgt = new char[SX * SY * SZ];
            for (int y : new int[] {10, 8, 7}) tgt[((y - 1) * SZ + 4) * SX + 6] = (char) pane;
            Builder b = site(tgt, new Digging());
            for (int y : new int[] {10, 8, 7}) b.g.set(6, y, 4, pane);
            player.x = 6.5; player.z = 4.5; player.y = 11;
            assertEquals(on, b.blockDown(b.scaffoldItem, 0, 0), b.bdWhy);
            assertEquals(on ? 1 : 11, b.cy());
            assertEquals(on, b.deferred.contains(b.g.idx(6, 8, 4)) && b.deferred.contains(b.g.idx(6, 7, 4)), "mended later");
            assertEquals(on ? 0 : pane, b.g.get(6, 8, 4));
        }
    }

    /** A trip in the pass over the put-off cells that ends stranded: down on the loose blocks right then, once from there; not during the main build. */
    @Test void strandedAfterTheMainBuildItComesDown() {
        Builder b = site();
        put(b, 6, 11, 4, SimplePalette.MOSS);
        player.x = 6.5; player.z = 4.5; player.y = 12;
        b.stranded = b.lendRefused = true;
        Finish.CLEANFREE = true;
        b.restock(1);
        assertEquals(0, b.blockDownStrands, "in the main build strandHold sees to it");
        b.mainDone = true;
        Finish.CLEANFREE = false;
        b.restock(1);
        assertEquals(0, b.blockDownStrands, "switch off: as before");
        Finish.CLEANFREE = true;
        b.restock(1);
        assertEquals(1, b.blockDownStrands);
        b.restock(1);
        assertEquals(1, b.blockDownStrands, "not twice from the same cell");
    }

    /** From the clean-up on a way may not take the last four loose blocks; before it, and with the switch off, it may take them all. */
    @Test void fourLooseBlocksStayInTheBag() {
        Builder b = site();
        int have = b.count(b.scaffoldItem);
        b.nav.scaffoldMoves = have;
        assertFalse(b.shortOfScaffold());
        b.cleaning = true;
        assertFalse(b.shortOfScaffold());
        Finish.CLEANFREE = true;
        assertTrue(b.shortOfScaffold());
        b.nav.scaffoldMoves = have - 4;
        assertFalse(b.shortOfScaffold());
        b.nav.scaffoldMoves = have;
        b.cleaning = false;
        assertFalse(b.shortOfScaffold());
        b.mainDone = true;
        assertTrue(b.shortOfScaffold());
    }

    /** On a walkway 12 up that hangs on one column: the sweep takes the piece that leads nowhere, not the column the bot came up by, nor what the walkway hangs on. */
    @Test void theSweepLeavesTheWayDown() {
        Builder b = site();
        column(b, 4, 4, 11);
        put(b, 5, 11, 4, SimplePalette.SCAFFOLDING_HANG);
        put(b, 5, 11, 5, SimplePalette.MOSS);
        player.x = 5.5; player.z = 4.5; player.y = 12;
        int[] down = b.comesDownWith(4, 3, 4);
        java.util.Arrays.sort(down);
        int[] all = new int[10];
        for (int y = 3; y <= 11; y++) all[y - 3] = b.g.idx(4, y, 4);
        all[9] = b.g.idx(5, 11, 4);
        java.util.Arrays.sort(all);
        assertArrayEquals(all, down);
        assertArrayEquals(new int[] {b.g.idx(5, 11, 5)}, b.comesDownWith(5, 11, 5));
        assertTrue(b.plainWayOut(5, 12, 4));
        for (boolean on : new boolean[] {false, true}) {
            Finish.CLEANFREE = on;
            b.sweepStarts();
            assertEquals(on, b.sweepLeaves(4, 9, 4), "the column it came up by");
            assertFalse(b.sweepLeaves(5, 11, 5), "leads nowhere");
        }
        column(b, 6, 4, 11);
        b.exitValid = false;
        b.sweepStarts();
        assertFalse(b.sweepLeaves(4, 9, 4), "another way down");
    }

    /** Walled in for good: a real player waits there once, and once more when fewer pieces stand. */
    @Test void notTwiceOutOfTheSamePlace() {
        Builder b = site();
        assertFalse(b.depot);
        player.x = player.z = 4.5;
        for (int y = 1; y <= 3; y++) for (int z = 3; z <= 5; z++) for (int x = 3; x <= 5; x++) if (x != 4 || z != 4 || y == 3) b.g.set(x, y, z, SimplePalette.STONE);
        put(b, 9, 1, 4, SimplePalette.MOSS);
        b.forceMine = true;
        assertFalse(b.freeItself());
        long t = b.ticks;
        assertTrue(t >= 10);
        assertFalse(b.freeItself());
        assertEquals(t, b.ticks);
        b.scaffold.remove(b.g.idx(9, 1, 4));
        assertFalse(b.freeItself());
        assertTrue(b.ticks >= t + 10);
    }

    /** The clock ended the main part: the build goes on before the last rounds, for as long as there is time, and never after the last of them. */
    @Test void theBuildGoesOnFirst() {
        Builder b = site();
        Finish.BACKFIRST = true;
        b.maxTicks = 1_000_000;
        assertFalse(b.backFirst(), "the main part came to its end");
        b.cutShort = true;
        assertTrue(b.backFirst());
        assertFalse(b.backFirst(), "asked again: a full end game");
        b.cutShort = true;
        b.maxTicks = 150_000;
        assertFalse(b.backFirst(), "no time");
        b.maxTicks = 1_000_000;
        b.cutShort = b.endCutLast = true;
        assertFalse(b.backFirst(), "that was the rest");
        b.endCutLast = false;
        b.cutShort = true;
        Finish.BACKFIRST = false;
        assertFalse(b.backFirst(), "switch off: as before");
    }

    /** A free cell over slabs, where no column can stand: a loose block goes on one of them, not for any other trouble, and not after twelve in vain. */
    @Test void footingOnlyWhereNothingElseIsWrong() {
        Builder b = site();
        b.deferWhy = "no way to a spot";
        assertFalse(b.footing(4, 5, 4));
        assertEquals("no way to a spot", b.deferWhy);
        b.deferWhy = "no face to click from anywhere";
        assertFalse(b.footing(4, 5, 4), "a full floor: a column could stand");
        b.footingsVain = 12;
        assertFalse(b.footing(4, 5, 4));
    }
    @Test void footingOnAFloorNoColumnStandsOn() {
        for (int vain : new int[] {0, 12}) {
            WaterCellTest.World c = new WaterCellTest.World(9, (char) SimplePalette.SLAB_BOTTOM, -0.5, 2, 4.5);
            c.put(0, SimplePalette.I_MOSS, 64); c.put(1, SimplePalette.I_SCAFFOLDING, 64);
            Target t = new Target(new Schem(9, 6, 9, new char[9 * 6 * 9]));
            Grid g = new Grid(0, 2, 0, 9, 6, 9, t.ids, 4, 4, 4, 4, SimplePalette.STONE);
            for (int y = g.y0; y < g.y0 + g.ny; y++) for (int z = g.z0; z < g.z0 + g.nz; z++) for (int x = g.x0; x < g.x0 + g.nx; x++) g.set(x, y, z, c.blockAt(x, y, z));
            Site site = new Site(t, 0, 2, 0, Map.of());
            site.looseStates = java.util.Arrays.stream(site.looseStates).distinct().toArray();
            Site.Stock start = new Site.Stock(SimplePalette.I_AIR, 0, -1, 2, 4, 0);
            start.ax = -1; start.ay = 2; start.az = 4; start.px = -0.5; start.py = 2; start.pz = 4.5;
            site.stock.add(start);
            Builder b = new Builder(c, g, site, new WaterCellTest.Rulebook(c), Rules.client(48));
            for (int k = 0; k < 5; k++) b.tick();
            b.deferWhy = "no face to click from anywhere";
            b.footingsVain = vain;
            assertEquals(vain == 0, b.footing(3, 6, 4), b.deferWhy);
            assertEquals(vain == 0 ? 1 : 0, b.scaffold.size());
            if (vain == 0) assertEquals(2, g.yOf(b.scaffold.iterator().nextInt()), "on the slab");
        }
    }
}
