package mcb.bot;

import static mcb.bot.PourGame.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import mcb.game.Hit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** MCB_FLUIDS_HATCH: a waterlogged trapdoor is opened, filled against the block beside or under it, and closed again. A click on it swings it,
 *  whatever is in the hand (TrapDoorBlock.useWithoutItem); a bucket emptied at a face towards its cell fills it. */
class PourHatchTest {
    static final int SHUT = SimplePalette.HATCH_SHUT, OPEN = SimplePalette.HATCH_OPEN, SHUT_WET = SimplePalette.GATE_SHUT, OPEN_WET = SimplePalette.GATE_OPEN;
    private static final int[] ALL = {SHUT, OPEN, SHUT_WET, OPEN_WET};
    private static final Object[][] was = new Object[4][];

    @BeforeAll static void tables() {
        PourGame.install();
        Pour.HATCH = true;
        for (int k = 0; k < 4; k++) {
            int s = ALL[k];
            was[k] = new Object[] {StateInfo.name[s], StateInfo.blockName[s], StateInfo.outline[s], StateInfo.dewater[s], StateInfo.water[s], StateInfo.interactive[s], StateInfo.handTrapdoor[s],
                StateInfo.handDoor[s], StateInfo.fenceGate[s], StateInfo.closedGate[s], StateInfo.rung[s], StateInfo.colTop[s], StateInfo.colBottom[s], StateInfo.noCollision[s], StateInfo.walkThrough[s], StateInfo.canon[s]};
        }
        for (int k = 0; k < 4; k++) {
            int s = ALL[k], dry = k % 2 == 0 ? SHUT : OPEN;
            StateInfo.name[s] = "trapdoor[half=top,open=" + (k % 2 == 1) + ",waterlogged=" + (k > 1) + "]";
            StateInfo.blockName[s] = "trapdoor"; StateInfo.outline[s] = StateInfo.outline[dry]; StateInfo.dewater[s] = (char) dry; StateInfo.water[s] = k > 1;
            StateInfo.interactive[s] = true; StateInfo.handTrapdoor[s] = true; StateInfo.handDoor[s] = false; StateInfo.fenceGate[s] = false; StateInfo.closedGate[s] = false;
            StateInfo.rung[s] = StateInfo.rung[dry]; StateInfo.colTop[s] = StateInfo.colTop[dry]; StateInfo.colBottom[s] = StateInfo.colBottom[dry];
            StateInfo.noCollision[s] = StateInfo.noCollision[dry]; StateInfo.walkThrough[s] = StateInfo.walkThrough[dry];
        }
        Pour.forget(); Ray.forget();
    }
    @AfterAll static void untables() {
        for (int k = 0; k < 4; k++) {
            int s = ALL[k]; Object[] w = was[k];
            StateInfo.name[s] = (String) w[0]; StateInfo.blockName[s] = (String) w[1]; StateInfo.outline[s] = (float[]) w[2]; StateInfo.dewater[s] = (char) w[3]; StateInfo.water[s] = (boolean) w[4];
            StateInfo.interactive[s] = (boolean) w[5]; StateInfo.handTrapdoor[s] = (boolean) w[6]; StateInfo.handDoor[s] = (boolean) w[7]; StateInfo.fenceGate[s] = (boolean) w[8]; StateInfo.closedGate[s] = (boolean) w[9];
            StateInfo.rung[s] = (byte) w[10]; StateInfo.colTop[s] = (byte) w[11]; StateInfo.colBottom[s] = (byte) w[12]; StateInfo.noCollision[s] = (boolean) w[13]; StateInfo.walkThrough[s] = (boolean) w[14]; StateInfo.canon[s] = (char) w[15];
        }
        Pour.HATCH = Sw.env("MCB_FLUIDS_HATCH") != null;
        PourGame.restore();
        Ray.forget();
    }

    /** The game with trapdoors in it. */
    static class Game extends PourGame {
        int swung, late, due = -1, dx, dy, dz;
        Game(int[][][] plan) { super(-1.5, 2, 2.5, plan); }
        private static int k(int s) { for (int k = 0; k < 4; k++) if (ALL[k] == s) return k; return -1; }
        @Override public void clickUse() {
            Hit h = lastHit();
            int k = h == null ? -1 : k(blockAt(h.x, h.y, h.z));
            if (k >= 0 && !sneak) { setBlock(h.x, h.y, h.z, ALL[k ^ 1]); swung++; return; }
            super.clickUse();
            if (h == null || slots[selected].getItem() != FULL) return;
            int x = h.x + Hit.DX[h.face], y = h.y + Hit.DY[h.face], z = h.z + Hit.DZ[h.face], n = k(blockAt(x, y, z));
            if (n < 0 || n > 1) return;
            use = false;
            slots[selected] = new mcb.game.Stack(EMPTY, 1);
            if (astray > 0) { astray--; return; }
            emptied++;
            if (late > 0) { due = late; dx = x; dy = y; dz = z; return; }
            setBlock(x, y, z, ALL[n + 2]);
        }
        /** The server's answer. */
        @Override public void tick() {
            if (due >= 0 && due-- == 0) setBlock(dx, dy, dz, ALL[k(blockAt(dx, dy, dz)) | 2]);
            super.tick();
        }
    }

    /** 5 x 5 of stone two high, the middle of the upper layer a trapdoor. */
    private static Game bed(int hatch, int above) {
        int[][][] plan = new int[3][5][5];
        for (int l = 0; l < 2; l++) for (int[] r : plan[l]) java.util.Arrays.fill(r, S);
        plan[1][2][2] = hatch;
        plan[2][2][2] = above;
        Game c = new Game(plan);
        c.give(1, FULL);
        return c;
    }

    private static Pour pour(PourGame c) { Pour p = new Pour(c.builder()); p.run(); return p; }

    @Test void aShutTrapdoorIsFilledAndShutAgain() {
        Game c = bed(SHUT_WET, 0);
        pour(c);
        assertEquals(StateInfo.name[SHUT_WET], StateInfo.name[c.at(2, 2, 2)]);
        assertEquals(2, c.swung); assertEquals(1, c.emptied);
    }

    @Test void anOpenOneIsFilledAsItStands() {
        Game c = bed(OPEN_WET, 0);
        pour(c);
        assertEquals(StateInfo.name[OPEN_WET], StateInfo.name[c.at(2, 2, 2)]);
        assertEquals(0, c.swung);
    }

    /** The client shows the water only when the server has answered: no second bucket into the same trapdoor. */
    @Test void theServersAnswerIsWaitedFor() {
        Game c = bed(SHUT_WET, 0);
        c.give(2, FULL);
        c.late = 4;
        pour(c);
        assertEquals(StateInfo.name[SHUT_WET], StateInfo.name[c.at(2, 2, 2)]);
        assertEquals(1, c.emptied); assertEquals(2, c.swung);
    }

    /** The water did not go in: shut again all the same. */
    @Test void aFailedPourLeavesItShut() {
        Game c = bed(SHUT_WET, 0);
        c.astray = 1;
        pour(c);
        assertEquals(StateInfo.name[SHUT], StateInfo.name[c.at(2, 2, 2)]);
        assertTrue(c.swung > 0 && c.swung % 2 == 0, "" + c.swung);
    }

    /** A torch stands on it: not opened. */
    @Test void notUnderWhatWouldFall() {
        Game c = bed(SHUT_WET, SimplePalette.TORCH);
        pour(c);
        assertEquals(0, c.swung);
        assertEquals(SimplePalette.TORCH, c.at(2, 3, 2));
    }

    @Test void withoutTheSwitchItStaysDry() {
        Pour.HATCH = false;
        try {
            Game c = bed(SHUT_WET, 0);
            pour(c);
            assertEquals(0, c.swung);
            assertEquals(StateInfo.name[SHUT], StateInfo.name[c.at(2, 2, 2)]);
        } finally { Pour.HATCH = true; }
    }
}
