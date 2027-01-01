package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** (MCB_TOWATER) A player on fire: into water near by, else a bucket of water at its feet, which is filled again. */
class ToWaterTest {
    private static final int S = PourGame.S, W = PourGame.W, LAVA = SimplePalette.LAVA;

    @BeforeAll static void tables() { PourGame.install(); }
    @AfterAll static void restore() { PourGame.restore(); }
    @BeforeEach void on() { LavaOut.ON = ToWater.ON = true; }
    @AfterEach void off() { LavaOut.ON = ToWater.ON = false; }

    /** The game of the buckets, with fire: 15 s of it from lava, one health a second, and none where the body touches water. */
    private static final class Game extends PourGame {
        int fire, ticks, inLava;
        float health = 20;
        boolean stays = true;
        Game(double x, int[][] floor) {
            super(x, 2, 1.5, new int[][][] {floor});
            for (int i = 0; i < sx; i++) if (floor[1][i] == W) setBlock(i, 1, 1, W);   // (poured already)
        }
        private int carried(int item) { int n = 0; for (var s : slots) if (s.getItem() == item) n += s.getCount(); return n; }
        private int at(double dy) { return blockAt((int) Math.floor(x), (int) Math.floor(y + dy), (int) Math.floor(z)); }
        @Override public void tick() {
            int full = carried(FULL);
            super.tick();
            ticks++;
            if (carried(FULL) > full) set.entrySet().removeIf(e -> e.getValue() == W);   // (scooped up)
            if (at(0.05) == LAVA) { fire = 300; if (inLava++ % 10 == 0) health -= 4; }
            if (at(0.05) == W) fire = 0;
            if (fire > 0 && --fire % 20 == 0) health--;
        }
        @Override public boolean burning() { return fire > 0; }
        @Override public boolean waterStays() { return stays; }
        @Override public float health() { return health; }
        @Override public boolean dead() { return health <= 0; }
        boolean waterAbout() { return set.values().stream().anyMatch(s -> s == W); }
        boolean bucket(int item) { return b.count(item) == 1; }
    }
    private static int[][] floor(int... row) {
        int[] side = new int[row.length];
        java.util.Arrays.fill(side, S);
        return new int[][] {side, row, side};
    }
    private static final int[][] DRY = floor(S, S, S, S, S, S, S, S, S), POOL = floor(S, S, S, S, S, W, S, S, S);

    @Test void walksIntoWaterNearByAndOutOfItAgain() {
        Game c = new Game(1.5, POOL);
        c.give(1, PourGame.FULL);
        Builder b = c.builder();
        c.fire = 300;
        b.tick();
        assertEquals(0, c.fire);
        assertEquals(0, c.emptied, "the bucket is kept for where there is no water");
        assertEquals(2, b.cy(), "out of it: " + c.x + "," + c.y + "," + c.z);
        assertTrue(c.ticks < 60 + LavaOut.REST, "" + c.ticks);
        assertTrue(c.health >= 17, "" + c.health);
        assertEquals(LavaOut.WORKS, b.lavaOut.state);
        int t = c.ticks;
        b.tick();
        assertEquals(t + 1, c.ticks, "put out: nothing to do");
    }

    @Test void aBucketAtItsFeetAndItIsFilledAgain() {
        Game c = new Game(1.5, DRY);
        c.give(1, PourGame.FULL);
        Builder b = c.builder();
        c.fire = 300;
        b.tick();
        assertEquals(0, c.fire);
        assertEquals(1, c.emptied);
        assertTrue(c.bucket(PourGame.FULL) && !c.waterAbout());
        assertEquals(1, b.lavaOut.water.poured);
        assertTrue(c.health >= 19, "" + c.health);
    }

    /** Underfoot is a block that would take the water into itself: sneaking, it goes on top. */
    @Test void onLeavesTheWaterGoesOnTop() {
        int l = PourGame.CUBE;
        Game c = new Game(1.5, new int[][] {{l, l, l}, {l, l, l}, {l, l, l}});
        c.give(1, PourGame.FULL);
        Builder b = c.builder();
        c.fire = 300;
        b.tick();
        assertEquals(0, c.fire);
        assertEquals(l, c.at(1, 1, 1));
        assertTrue(c.bucket(PourGame.FULL) && !c.waterAbout());
        assertFalse(c.sneaking());
    }

    @Test void withNeitherItGoesOnAsBefore() {
        for (int k = 0; k < 3; k++) {
            Game c = new Game(1.5, k == 1 ? POOL : DRY);
            if (k > 0) c.give(1, PourGame.FULL);
            ToWater.ON = k != 1;
            Builder b = c.builder();
            c.stays = k != 2;   // (the Nether: a bucket is no use)
            c.fire = 300;
            b.tick();
            assertEquals(1, c.ticks, "case " + k);
            assertEquals(299, c.fire);
            assertEquals(0, c.emptied);
        }
    }

    @Test void onlyInTheClientMod() { assertNull(new LavaOut(new Game(1.5, DRY).builder(Rules.headless())).water); }

    /** Nobody swims for a player that is paused there. */
    @Test void notIntoWaterItCannotStandInNorClimbOutOf() {
        Game c = new Game(1.5, DRY);
        for (int x = 4; x < 9; x++) for (int z = -1; z < 4; z++) for (int y = -1; y < 2; y++) c.setBlock(x, y, z, y == 1 && (x == 4 || x == 8 || z == -1 || z == 3) ? 0 : W);
        for (int x = 3; x < 10; x++) for (int z = -2; z < 5; z++) if (x == 3 || x == 9 || z == -2 || z == 4) for (int y = 0; y < 2; y++) c.setBlock(x, y, z, S);
        Builder b = c.builder();
        c.fire = 300;
        b.tick();
        assertTrue(c.y < 1.5 || c.ticks == 1, "to where it can climb out, or not at all: " + c.x + "," + c.y + "," + c.z);
    }

    @Test void outOfTheLavaFirstAndThenTheBucket() {
        Game c = new Game(1.5, DRY);
        c.give(1, PourGame.FULL);
        c.setBlock(1, 2, 1, LAVA);
        Builder b = c.builder();
        b.tick();
        assertEquals(LAVA, c.at(1, 2, 1), "it is not the bot's to put out");
        assertEquals(0, c.fire);
        assertTrue(c.bucket(PourGame.FULL) && !c.waterAbout());
    }

    @Test void inTheLavaWhenThereIsNoWayOutOfIt() {
        Game c = new Game(1.5, DRY);
        c.give(1, PourGame.FULL);
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) for (int y = 2; y < 5; y++) c.setBlock(x, y, z, x == 1 && z == 1 ? y == 2 ? LAVA : 0 : S);
        Builder b = c.builder();
        b.tick();
        assertEquals(0, c.fire);
        assertEquals(0, c.at(1, 2, 1));
        assertTrue(c.bucket(PourGame.FULL));
        assertTrue(c.health >= 12, "" + c.health);
    }

    /** A bucket that gives no water is not tried for ever, and one that can't be filled again is given up. */
    @Test void givesUp() {
        Game c = new Game(1.5, DRY);
        c.give(1, PourGame.FULL);
        c.astray = 9;
        Builder b = c.builder();
        c.fire = 300;
        b.tick();
        assertEquals(1, c.emptied);
        assertEquals(1, b.lavaOut.water.lost);
        assertTrue(c.ticks < LavaOut.LONGEST, "" + c.ticks);
    }

    /** One comes along where there is lava, if there is one at all. */
    @Test void aBucketOnlyForABuildWithLava() {
        for (int k = 0; k < 4; k++) {
            Game c = new Game(1.5, k == 0 ? DRY : k == 1 ? floor(S, S, S, LAVA, S) : DRY);
            if (k != 3) c.give(1, PourGame.FULL);
            if (k > 1) c.setBlock(-3, 2, 1, LAVA);   // (beside it)
            assertEquals(k == 1 || k == 2, c.builder().lavaOut.water.wantsBucket(), "case " + k);
        }
    }

    /** Lava came to a player that stood there paused: the bot goes on for that alone, from the end of its last way out or from the middle of its work. */
    @Test void aPausedPlayerIsBroughtOutOfTheLavaToo() {
        String hurt = "took damage (health 20.0 -> 16.0)", out = " (the bot got out of the lava first)", none = " (the bot found no way out of the lava)";
        for (int first : new int[] {LavaOut.STANDS, LavaOut.WORKS}) for (boolean way : new boolean[] {true, false}) {
            LavaPause p = new LavaPause();
            p.goOn(hurt + out);
            assertTrue(p.waits());
            assertNull(p.ask(first, null, true, true, false, () -> null));
            assertNull(p.ask(LavaOut.WORKS, null, true, true, false, () -> null));
            if (way) assertNull(p.ask(LavaOut.LEAVES, null, true, true, false, () -> null));
            assertEquals(hurt + (way ? out : none), p.ask(way ? LavaOut.STANDS : LavaOut.WORKS, null, !way, false, false, () -> null), "said once");
        }
    }

    @Test void whatThePauseSays() {
        LavaPause p = new LavaPause();
        String hurt = "took damage (health 20.0 -> 19.0)", out = " (the bot put the fire out first)", still = " (still on fire: no water near by and no bucket of it)";
        assertEquals(hurt, p.ask(LavaOut.WORKS, hurt, false, false, false, () -> null), "no lava, no fire");
        assertNull(p.ask(LavaOut.WORKS, hurt, false, true, false, () -> null));
        assertNull(p.ask(LavaOut.LEAVES, hurt, false, true, false, () -> null));
        assertEquals(hurt + out, p.ask(LavaOut.STANDS, null, false, false, false, () -> null));
        assertNull(p.ask(LavaOut.WORKS, hurt, false, true, false, () -> null));
        assertEquals(hurt + still, p.ask(LavaOut.WORKS, null, false, true, false, () -> null), "nothing to do about it: it did not begin");
        assertNull(p.ask(LavaOut.WORKS, hurt, false, true, false, () -> null));
        assertEquals("a zombie", p.ask(LavaOut.LEAVES, hurt, false, true, false, () -> "a zombie"));
        assertFalse(p.waits());
    }
}
