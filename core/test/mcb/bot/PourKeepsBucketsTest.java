package mcb.bot;

import static mcb.bot.PourGame.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import mcb.build.SimplePalette;
import mcb.build.Site;
import mcb.game.Hit;
import mcb.game.SlotClick;
import mcb.game.Stack;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A trip for buckets brings only buckets; the climb to the cell needs temporary blocks, and the trip for those must not put the buckets back. */
class PourKeepsBucketsTest {
    @BeforeAll static void tables() { PourGame.install(); }
    @AfterAll static void untables() { PourGame.restore(); }

    /** The game with one chest at (-4, 2, 0). */
    static class Game extends PourGame {
        final Stack[] chest = new Stack[27];
        boolean open;
        int opened;
        Game(int[][][] plan) {
            super(-1.5, 2, 1.5, plan);
            java.util.Arrays.fill(chest, new Stack(SimplePalette.I_AIR, 0));
            java.util.Arrays.fill(slots, new Stack(SimplePalette.I_AIR, 0));
            set.put(key(-4, 2, 0), SimplePalette.CHEST);
        }
        @Override Builder builder() {
            Builder b = super.builder();
            b.stock.clear();
            for (int k = 0; k < 27; k++) if (chest[k].getCount() > 0) {
                Site.Stock s = new Site.Stock(chest[k].getItem(), chest[k].getCount(), -4, 2, 0, k);
                s.ax = -3; s.ay = 2; s.az = 0; s.px = -2.5; s.py = 2; s.pz = 0.5;
                b.stock.add(s);
            }
            return b;
        }
        @Override public void clickUse() {
            Hit h = lastHit();
            if (h != null && blockAt(h.x, h.y, h.z) == SimplePalette.CHEST) { open = true; opened++; return; }
            super.clickUse();
        }
        @Override public boolean containerOpen() { return open; }
        @Override public boolean screenOpen() { return open; }
        @Override public void closeScreen() { open = false; }
        @Override public int menuSize() { return open ? 63 : 0; }
        private int own(int slot) { int k = slot - 27; return k >= 27 ? k - 27 : k + 9; }
        @Override public Stack menuSlot(int slot) { return slot < 27 ? chest[slot] : slots[own(slot)]; }
        @Override public void clickSlot(int slot, int button, SlotClick type) {
            if (!open || type != SlotClick.QUICK_MOVE) { super.clickSlot(slot, button, type); return; }
            Stack[] from = slot < 27 ? chest : slots, to = slot < 27 ? slots : chest;
            int k = slot < 27 ? slot : own(slot);
            if (from[k].getCount() == 0) return;
            for (int j = 0; j < to.length; j++) if (to[j].getCount() == 0) { to[j] = from[k]; from[k] = new Stack(SimplePalette.I_AIR, 0); return; }
        }
    }

    /** A block of stone five high with a block to be waterlogged in the middle of its top: only a pillar leads there. */
    @Test void theTripForTemporaryBlocksLeavesTheBucketsInTheBag() {
        int[][][] plan = new int[6][5][7];
        for (int[] r : plan[0]) java.util.Arrays.fill(r, S);
        for (int l = 1; l < 6; l++) for (int z = 1; z <= 3; z++) for (int x = 3; x <= 5; x++) plan[l][z][x] = S;
        plan[5][2][4] = CUBE_WET;
        Game c = new Game(plan);
        c.chest[0] = new Stack(FULL, 1);
        c.chest[1] = new Stack(SimplePalette.I_MOSS, 64);
        Pour p = new Pour(c.builder());
        p.run();
        assertEquals(CUBE_WET, c.at(4, 6, 2));
        assertEquals(1, p.fetches);
        assertEquals(2, c.opened);
    }
}
