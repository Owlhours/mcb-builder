package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.build.StateInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The rules for large builds that fail (Fail), each with its switch on and off. */
class FailTest {
    @BeforeAll static void tables() { FinishTest.tables(); }
    @AfterEach void allOff() {
        Finish.KEEPWAYS = 0;
        Fail.SCARCE = null;
        Fail.HOLDSME = Fail.KEEPWALKS = Fail.LOOSEFIRST = Fail.OWNLAST = Fail.RODORDER = Fail.SIGNORDER = Fail.SANDCHAIN = Fail.WEBSINK = Fail.DRYDIG = Fail.LAVAWALL = false;
        Fail.CLEANWORTH = Fail.WHILEFULL = Fail.ENOUGH = Fail.AGAIN = Fail.BACKMAX = Fail.COLTRIES = Fail.UNSAFEMAX = Fail.BREAKWORTH = Fail.BREAKFULL = Fail.TALLGO = 0;
    }
    static Builder site() { return FinishTest.site(); }
    static void put(Builder b, int x, int y, int z, int state) { FinishTest.put(b, x, y, z, state); }
    /** The bot (with 128 loose blocks and 128 pieces of scaffolding to begin with) has n of each. */
    static void carries(int loose, int towers) {
        FinishTest.player.put(0, SimplePalette.I_MOSS, loose); FinishTest.player.put(1, SimplePalette.I_MOSS, 0);
        FinishTest.player.put(2, SimplePalette.I_SCAFFOLDING, towers); FinishTest.player.put(3, SimplePalette.I_SCAFFOLDING, 0);
    }
    static int[] prices(Builder b) { b.ticks += 2000; b.scarceLook(); return new int[] {b.nav.towerPenalty, b.nav.scaffoldPenalty, b.nav.hUp}; }

    @Test void whatIsLostMakesTheRestDearer() {
        int t = Tune.PEN_TOWER, l = Tune.PEN_LOOSE;
        Builder b = site();
        assertFalse(b.depot);
        assertArrayEquals(new int[] {t, l, 0}, prices(b), "switch off");
        Fail.SCARCE = Fail.five("10, 50,60,60,70");
        assertArrayEquals(new int[] {t, l, 0}, prices(b), "all there");
        // in use, not lost: they drop and come back
        carries(28, 128);
        for (int k = 0; k < 100; k++) put(b, 1 + k % 10, 1, k / 10 % 9, SimplePalette.MOSS);
        int stand = b.scaffold.size();
        carries(128 - stand, 128);
        assertArrayEquals(new int[] {t, l, 0}, prices(b), "in use");
        b.scaffold.clear();
        carries(64, 128);
        assertArrayEquals(new int[] {t + 60, l + 60, 70}, prices(b), "half the loose blocks are gone");
        assertEquals(Math.max(Tune.THR_LOOSE, l + 60), b.thriftyLoose());
        // a container nobody could look into
        Site.Stock s = new Site.Stock(0, 0, 9, 1, 0, 0);
        s.unread = true;
        b.stock.add(s);
        assertArrayEquals(new int[] {t, l, 0}, prices(b), "nobody knows how much there is");
        assertNull(Fail.five(null));
        assertThrows(IllegalArgumentException.class, () -> Fail.five("10,50"));
    }

    /** A column of ten with a walkway piece at its top, which leads to a block higher up. */
    @Test void aWalkwayStaysAsLongAsItsColumn() {
        Builder b = site();
        FinishTest.column(b, 4, 4, 10);
        put(b, 5, 10, 4, SimplePalette.SCAFFOLDING_HANG);
        put(b, 7, 12, 4, SimplePalette.MOSS);
        Finish.KEEPWAYS = 8;
        b.noteWays(new IntOpenHashSet());
        assertTrue(b.keepsWay(4, 5, 4));
        assertFalse(b.keepsWay(5, 10, 4), "switch off: as before");
        Fail.KEEPWALKS = true;
        assertTrue(b.keepsWay(5, 10, 4));
        assertFalse(b.keepsWay(7, 12, 4), "no scaffolding");
    }

    @Test void allScaffoldingStaysWhileALooseBlockIsLeft() {
        Builder b = site();
        FinishTest.column(b, 4, 4, 2);
        put(b, 7, 1, 4, SimplePalette.MOSS);
        b.noteLoose(new IntOpenHashSet());
        assertFalse(b.keepsWay(4, 1, 4), "switch off: as before");
        Fail.LOOSEFIRST = true;
        b.noteLoose(new IntOpenHashSet());
        assertTrue(b.keepsWay(4, 1, 4));
        b.noteLoose(new IntOpenHashSet(new int[] {b.g.idx(7, 1, 4)}));
        assertFalse(b.keepsWay(4, 1, 4), "that one has failed");
        b.noteLoose(new IntOpenHashSet());
        b.maxTicks = 40_000;
        b.noteLoose(new IntOpenHashSet());
        assertFalse(b.keepsWay(4, 1, 4), "no time");
    }

    @Test void itsOwnPiecesComeLast() {
        Builder b = site();
        put(b, 2, 1, 2, SimplePalette.MOSS);
        Fail.OWNLAST = true;
        b.cleanBegins();
        put(b, 4, 1, 4, SimplePalette.MOSS);
        put(b, 6, 1, 4, SimplePalette.SCAFFOLDING);
        assertFalse(b.ownWaits(b.g.idx(2, 1, 2)));
        assertTrue(b.ownWaits(b.g.idx(4, 1, 4)));
        assertFalse(b.ownWaits(b.g.idx(6, 1, 4)), "scaffolding");
        assertTrue(b.ownNow());
        assertFalse(b.ownWaits(b.g.idx(4, 1, 4)), "its turn");
        put(b, 4, 2, 4, SimplePalette.MOSS);
        assertTrue(b.ownWaits(b.g.idx(4, 2, 4)), "put up for the last of them");
        assertFalse(b.ownNow(), "each once");
        b.cleanOver();
        assertFalse(b.ownWaits(b.g.idx(4, 2, 4)));
    }

    /** The bot stands on a walkway piece whose column stands on the loose block it wants to break. */
    @Test void notTheBlockThatHoldsTheBot() {
        Builder b = site();
        put(b, 4, 1, 4, SimplePalette.MOSS);
        for (int y = 2; y <= 7; y++) put(b, 4, y, 4, SimplePalette.SCAFFOLDING);
        put(b, 5, 7, 4, SimplePalette.SCAFFOLDING_HANG);
        assertFalse(b.dropsWith(5, 8, 4, 4, 1, 4), "switch off: as before");
        Fail.HOLDSME = true;
        assertTrue(b.dropsWith(5, 8, 4, 4, 1, 4), "on the walkway");
        assertTrue(b.dropsWith(4, 8, 4, 4, 1, 4), "on the column");
        assertTrue(b.dropsWith(5, 8, 4, 4, 7, 4), "the piece beside it");
        assertFalse(b.dropsWith(5, 8, 4, 8, 1, 4), "another block");
        assertFalse(b.dropsWith(4, 4, 4, 4, 1, 4), "three deep");
        for (int y = 4; y <= 6; y++) b.g.set(5, y, 4, SimplePalette.STONE);
        assertFalse(b.dropsWith(5, 8, 4, 4, 1, 4), "a floor under it");
    }

    @Test void aColumnThatHoldsLavaBackStays() {
        Builder b = site();
        put(b, 4, 1, 4, SimplePalette.MOSS);
        for (int y = 2; y <= 6; y++) put(b, 4, y, 4, SimplePalette.SCAFFOLDING);
        put(b, 3, 5, 4, SimplePalette.LAVA);
        assertFalse(b.letsLavaIn(7, 3, 4, 4, 4, 4), "switch off: as before");
        assertFalse(b.lavaOver(3, 4, 4), "switch off");
        Fail.LAVAWALL = true;
        assertTrue(b.letsLavaIn(7, 3, 4, 4, 4, 4), "the piece below it takes the column along");
        assertTrue(b.letsLavaIn(7, 5, 4, 4, 5, 4), "at the level of the feet");
        assertFalse(b.letsLavaIn(7, 6, 4, 4, 5, 4), "from above it");
        assertTrue(b.letsLavaIn(4, 7, 4, 4, 5, 4), "from the top of the same column: down with it");
        assertFalse(b.letsLavaIn(7, 3, 4, 4, 6, 4), "the piece over it");
        put(b, 8, 3, 8, SimplePalette.MOSS); put(b, 8, 4, 8, SimplePalette.LAVA);
        assertTrue(b.letsLavaIn(7, 2, 4, 8, 3, 8), "a loose block with lava on it");
        assertTrue(b.lavaOver(3, 5, 4), "the feet"); assertTrue(b.lavaOver(3, 4, 4), "the head");
        assertFalse(b.lavaOver(3, 6, 4), "over it");
    }

    @Test void aCleanUpThatIsNotWorthItOnlyWalks() {
        Builder b = site();
        FinishTest.column(b, 1, 1, 4);
        b.cleanBegins();
        b.scaffoldPlaced += 500;
        assertFalse(b.cleanHeldBack(), "switch off: as before");
        b.cleanOver();
        Fail.CLEANWORTH = 400;
        b.cleanBegins();
        b.scaffoldPlaced += 399;
        assertFalse(b.cleanHeldBack());
        assertFalse(b.worthOut());
        b.scaffoldPlaced++;
        assertTrue(b.worthOut());
        assertTrue(b.cleanHeldBack());
        assertTrue(b.noScaffoldNav);
        assertFalse(b.worthOut());
        b.cleanOver();
        assertFalse(b.noScaffoldNav);
        // the next one has half of that; and what took enough away goes on
        b.cleanBegins();
        b.scaffoldPlaced += 200;
        assertTrue(b.worthOut());
        for (int i : b.scaffold.toIntArray()) b.scaffold.remove(i);
        b.cleanOver();
        Fail.CLEANWORTH = 40;
        FinishTest.column(b, 1, 1, 4);
        b.cleanBegins();
        for (int i : b.scaffold.toIntArray()) b.scaffold.remove(i);
        b.scaffoldPlaced += 40;
        assertFalse(b.cleanHeldBack(), "four fewer for forty");
        b.cleanOver();
        // MCB_ENOUGH: once was enough, and the scaffolding is gone
        Fail.ENOUGH = 1;
        b.cleanBegins();
        assertFalse(b.noScaffoldNav, "there is scaffolding");
        b.cleanOver();
        carries(64, 0);
        b.cleanBegins();
        assertTrue(b.noScaffoldNav);
        b.cleanOver();
        assertFalse(b.noScaffoldNav);
    }

    @Test void theRulesHoldOnlyOnceTheSupplyIsDown() {
        Builder b = site();
        Fail.CLEANWORTH = 16; Fail.BREAKWORTH = 4; Fail.WHILEFULL = 50;
        FinishTest.column(b, 1, 1, 4);
        b.ticks += 2000; b.scarceLook();
        for (boolean full : new boolean[] {true, false}) {
            if (!full) carries(60, 128);
            b.cleanBegins();
            b.scaffoldPlaced += 16;
            assertEquals(!full, b.worthOut(), "one kind down is enough");
            b.forceMine = true;
            b.brokeOut(b.g.idx(3, 1, 5));
            assertEquals(!full, b.cleanHeldBack());
            assertEquals(full, b.forceMine);
            assertEquals(!full, b.noScaffoldNav);
            b.cleanOver();
        }
    }

    @Test void withFullChestsBreakingThroughEndsByItsOwnNumber() {
        Builder b = site();
        Fail.BREAKWORTH = 4; Fail.WHILEFULL = 50;
        FinishTest.column(b, 1, 1, 9);
        b.ticks += 2000; b.scarceLook();
        for (int n : new int[] {0, 8}) {
            Fail.BREAKFULL = n;
            b.forceMine = true;
            b.cleanBegins();
            b.brokeOut(b.g.idx(3, 1, 5));
            assertFalse(b.cleanHeldBack(), "one hole is under eight");
            b.brokeOut(b.g.idx(4, 1, 5));
            assertEquals(n > 0, b.cleanHeldBack());
            assertEquals(n == 0, b.forceMine);
            b.cleanOver();
        }
        carries(60, 128);   // (one kind down: the usual number holds again)
        Fail.BREAKFULL = 1000;
        b.forceMine = true;
        b.cleanBegins();
        b.brokeOut(b.g.idx(5, 1, 5));
        assertTrue(b.cleanHeldBack());
        b.cleanOver();
    }

    @Test void breakingThroughEndsWhenItMakesMoreHolesThanItTakesPieces() {
        Builder b = site();
        FinishTest.column(b, 1, 1, 9);
        for (int n : new int[] {0, 32}) {
            Fail.BREAKWORTH = n;
            b.forceMine = true; b.shutIn = 3;
            b.cleanBegins();
            for (int k = 0; k < 7; k++) b.brokeOut(b.g.idx(3 + k, 1, 5));
            assertFalse(b.cleanHeldBack());
            b.brokeOut(b.g.idx(3, 2, 5));
            assertEquals(n > 0, b.cleanHeldBack());
            assertEquals(n == 0, b.forceMine);
            assertEquals(n == 0 ? 3 : 0, b.shutIn);
            b.brokeOut(b.g.idx(4, 2, 5));
            assertFalse(b.cleanHeldBack(), "once");
            b.cleanOver();
        }
        assertTrue(b.deferred.contains(b.g.idx(4, 2, 5)) && b.brokenOut.contains(b.g.idx(4, 2, 5)));
    }

    @Test void whatFailedIsTriedAgainWhenItPays() {
        Builder b = site();
        assertTrue(b.againPays(100), "switch off: as before");
        Fail.AGAIN = 4;
        b.wentAway(); b.wentAway();
        assertFalse(b.againPays(9));
        assertTrue(b.againPays(8));
        assertFalse(b.againPays(1), "counted from there on");
        int i = b.g.idx(4, 1, 4);
        b.comesBack.put(i, 50);
        assertTrue(b.backTooOften(i));
        b.forceMine = true;
        assertFalse(b.backTooOften(i), "switch off: no limit when it may break through");
        Fail.BACKMAX = 51;
        assertFalse(b.backTooOften(i));
        Fail.BACKMAX = 50;
        assertTrue(b.backTooOften(i));
    }

    @Test void theSearchForAStandGivesUp() {
        Builder b = site();
        b.dbgUnsafe = 100;
        assertFalse(b.unsafeEnough());
        Fail.UNSAFEMAX = 100;
        assertTrue(b.unsafeEnough());
        b.columnsBegin();
        assertTrue(b.unsafeEnough(), "the places before the columns count, too");
        Fail.COLSAFE = true;
        b.columnsBegin();
        assertFalse(b.unsafeEnough());
        b.dbgUnsafe = 200;
        assertTrue(b.unsafeEnough());
        Fail.COLSAFE = false;
        b.cleaning = true;
        for (int k = 0; k < 50; k++) assertFalse(b.noColumnHere(true));
        Fail.COLTRIES = 2;
        b.newPlan();
        assertFalse(b.noColumnHere(true));
        assertTrue(b.noColumnHere(true));
        assertFalse(b.noColumnHere(false), "for a block to place");
        b.forceMine = true;
        assertFalse(b.noColumnHere(true));
        assertFalse(b.tallGo(new int[30]));
        Fail.TALLGO = 24;
        assertTrue(b.tallGo(new int[24]));
        assertFalse(b.tallGo(new int[23]));
        b.noScaffoldNav = true;
        assertFalse(b.tallGo(new int[24]));
    }

    @Test void noWayThroughTheBankOfAPool() {
        char[] tgt = new char[FinishTest.SX * FinishTest.SY * FinishTest.SZ];
        java.util.Arrays.fill(tgt, 0, 4 * FinishTest.SX * FinishTest.SZ, (char) SimplePalette.STONE);
        Builder b = FinishTest.site(tgt);
        b.supplyBlocks.add(1);
        b.g.set(5, 2, 4, SimplePalette.STONE);
        b.g.set(6, 2, 4, SimplePalette.WATER);
        b.cleaning = true;
        assertTrue(b.mineTicks(5, 2, 4) > 0, "switch off: as before");
        Fail.DRYDIG = true;
        assertTrue(b.mineTicks(5, 2, 4) < 0);
        b.desperate = b.pocket = true;
        assertFalse(b.floodsIn(5, 2, 4), "shut in");
        b.desperate = b.pocket = false;
        b.cleaning = false;
        assertTrue(b.mineTicks(5, 2, 4) > 0, "during the build");
        b.cleaning = true;
        b.g.set(6, 2, 4, 0); b.g.set(5, 1, 4, SimplePalette.WATER);
        assertTrue(b.mineTicks(5, 2, 4) > 0, "under it");
    }

    /** Up a column to where the head is in water that hangs in the air. */
    @Test void notUpIntoHangingWater() {
        Builder b = site();
        FinishTest.column(b, 4, 4, 6);
        b.g.set(4, 7, 4, SimplePalette.WATER);
        for (boolean on : new boolean[] {false, true}) {
            Nav nav = new Nav(b.g, b.scaffold);
            nav.dryClimb = on;
            assertTrue(nav.search(4, 1, 4, 4, 4, 4, 1000, null));
            assertEquals(!on, nav.search(4, 1, 4, 4, 6, 4, 1000, null));
        }
        b.g.set(4, 6, 4, SimplePalette.WATER);
    }

    /** Names of the palette's blocks changed for the length of a test. */
    private static void named(int state, String name, Runnable test) {
        String was = StateInfo.name[state], block = StateInfo.blockName[state];
        StateInfo.name[state] = name; StateInfo.blockName[state] = name.replaceAll("\\[.*", "");
        try { test.run(); } finally { StateInfo.name[state] = was; StateInfo.blockName[state] = block; }
    }

    @Test void theForemostRodGoesFirst() {
        named(SimplePalette.TORCH, "end_rod[facing=east]", () -> {
            for (boolean on : new boolean[] {false, true}) {
                char[] tgt = new char[FinishTest.SX * FinishTest.SY * FinishTest.SZ];
                for (int x = 3; x <= 5; x++) tgt[4 * FinishTest.SX + x] = (char) SimplePalette.TORCH;
                Fail.RODORDER = on;
                Builder b = FinishTest.site(tgt);
                assertEquals(on, b.waitsForDoor(b.g.idx(3, 1, 4)));
                assertEquals(on, b.waitsForDoor(b.g.idx(4, 1, 4)));
                assertFalse(b.waitsForDoor(b.g.idx(5, 1, 4)));
                assertEquals(on, b.helperAnywhere(SimplePalette.TORCH));
                assertFalse(b.helperAnywhere(SimplePalette.STONE));
            }
        });
    }

    @Test void theSignGoesBeforeTheBlockBesideIt() {
        named(SimplePalette.TORCH, "oak_wall_hanging_sign[facing=north,waterlogged=false]", () -> {
            Fail.SIGNORDER = true;
            char[] tgt = new char[FinishTest.SX * FinishTest.SY * FinishTest.SZ];
            tgt[4 * FinishTest.SX + 4] = (char) SimplePalette.TORCH;
            tgt[4 * FinishTest.SX + 5] = (char) SimplePalette.GLASS;
            boolean full = StateInfo.fullCube[SimplePalette.GLASS];
            StateInfo.fullCube[SimplePalette.GLASS] = false;
            try {
                Builder b = FinishTest.site(tgt);
                assertTrue(b.waitsForDoor(b.g.idx(5, 1, 4)));
                assertFalse(b.waitsForDoor(b.g.idx(4, 1, 4)));
                assertArrayEquals(new int[] {b.g.idx(5, 1, 4)}, b.doorWaiters.get(b.g.idx(4, 1, 4)));
                tgt[4 * FinishTest.SX + 3] = (char) SimplePalette.STONE;
                b = FinishTest.site(tgt);
                assertFalse(b.waitsForDoor(b.g.idx(5, 1, 4)), "a full block holds it");
            } finally { StateInfo.fullCube[SimplePalette.GLASS] = full; }
        });
    }

    @Test void aCellUnderSand() {
        char[] tgt = new char[FinishTest.SX * FinishTest.SY * FinishTest.SZ];
        tgt[4 * FinishTest.SX + 4] = (char) SimplePalette.STONE;
        tgt[(FinishTest.SZ + 4) * FinishTest.SX + 4] = (char) SimplePalette.DIRT;
        Builder b = FinishTest.site(tgt);
        StateInfo.gravity[SimplePalette.DIRT] = true;
        try {
            assertFalse(b.carriesSand(b.g.idx(4, 1, 4)), "switch off: as before");
            Fail.SANDCHAIN = true;
            assertTrue(b.carriesSand(b.g.idx(4, 1, 4)));
            assertFalse(b.carriesSand(b.g.idx(5, 1, 4)));
            assertFalse(b.carriesSand(b.g.cur.length - 1));
        } finally { StateInfo.gravity[SimplePalette.DIRT] = false; }
    }

    @Test void hangingInACobweb() {
        boolean was = StateInfo.cobweb[SimplePalette.TORCH];
        StateInfo.cobweb[SimplePalette.TORCH] = true;
        try {
            Builder b = site();
            FinishTest.player.x = 4.5; FinishTest.player.y = 2; FinishTest.player.z = 4.5;
            b.g.set(4, 5, 4, SimplePalette.TORCH);
            assertFalse(b.underWeb(), "switch off");
            Fail.WEBSINK = true;
            assertTrue(b.underWeb(), "a jump ends in it");
            b.g.set(4, 5, 4, 0); b.g.set(4, 6, 4, SimplePalette.TORCH);
            assertFalse(b.underWeb());
        } finally { StateInfo.cobweb[SimplePalette.TORCH] = was; }
    }
}
