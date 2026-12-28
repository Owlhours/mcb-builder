package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import mcb.game.Hit;
import mcb.game.SlotClick;
import mcb.game.Stack;
import mcb.game.Vec3;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The player's own tools in the client (no kit): Body.hold keeps them on the hotbar while it can, and breaking holds
 *  the tool the client names, asking for silk touch only when the block is worth getting back. */
class OwnToolsTest {
    @BeforeAll static void tables() {
        SimplePalette.install();
        StateInfo.silk[SimplePalette.STONE] = true;   // (as in the game: stone and grass blocks drop something else without silk touch)
        StateInfo.silk[SimplePalette.GRASS] = true;
    }
    @AfterAll static void untables() { StateInfo.silk[SimplePalette.STONE] = false; StateInfo.silk[SimplePalette.GRASS] = false; }

    /** Item ids standing in for tools (the palette has no tools; only the client tells them apart). */
    static final int PICK = SimplePalette.I_LANTERN, AXE = SimplePalette.I_LADDER, JUNK = SimplePalette.I_TORCH;

    /** An inventory and nothing else: SWAP clicks swap, everything else stands still. */
    static class Inv implements mcb.game.Client {
        final Stack[] slots = new Stack[36];
        int selected;
        boolean tools;          // ownTool: damageable items, as the real client says (false: an env that does not know)
        int toolAnswer = -1;    // toolSlot's answer
        Boolean silkAsked;      // what the last toolSlot call asked for
        Inv() { java.util.Arrays.fill(slots, new Stack(SimplePalette.I_AIR, 0)); }
        void put(int slot, int item, int n) { slots[slot] = new Stack(item, n); }
        @Override public boolean ownTool(int slot) { return tools && (slots[slot].getItem() == PICK || slots[slot].getItem() == AXE); }
        @Override public int toolSlot(int state, boolean silk) { silkAsked = silk; return toolAnswer; }
        @Override public Stack inventorySlot(int i) { return slots[i]; }
        @Override public int selectedSlot() { return selected; }
        @Override public void selectSlot(int slot) { selected = slot; }
        @Override public void clickSlot(int slot, int button, SlotClick type) {
            if (type == SlotClick.SWAP) { Stack t = slots[slot]; slots[slot] = slots[button]; slots[button] = t; }
        }
        @Override public double x() { return 0.5; }
        @Override public double y() { return 1; }
        @Override public double z() { return 0.5; }
        @Override public Vec3 velocity() { return new Vec3(0, 0, 0); }
        @Override public boolean onGround() { return true; }
        @Override public boolean horizontalCollision() { return false; }
        @Override public float yaw() { return 0; }
        @Override public float pitch() { return 0; }
        @Override public Vec3 eye() { return new Vec3(0.5, 2.62, 0.5); }
        @Override public double reach() { return 4.5; }
        @Override public boolean sneaking() { return false; }
        @Override public float health() { return 20; }
        @Override public boolean dead() { return false; }
        @Override public int blockAt(int x, int y, int z) { return 0; }
        @Override public boolean loaded(int x, int z) { return true; }
        @Override public boolean neighborSignal(int x, int y, int z) { return false; }
        @Override public int changeCount() { return 0; }
        @Override public int[] changes() { return new int[0]; }
        @Override public void clearChanges() { }
        @Override public long[] takeLoadedChunks() { return new long[0]; }
        @Override public boolean screenOpen() { return false; }
        @Override public boolean containerOpen() { return false; }
        @Override public int menuSize() { return 0; }
        @Override public Stack menuSlot(int slot) { return new Stack(SimplePalette.I_AIR, 0); }
        @Override public String menuName() { return ""; }
        @Override public Hit lastHit() { return null; }
        @Override public boolean isBreaking() { return false; }
        @Override public void look(float yaw, float pitch) { }
        @Override public void keys(boolean f, boolean b, boolean l, boolean r, boolean j, boolean s, boolean sp) { }
        @Override public void sneak(boolean s) { }
        @Override public void jump(boolean j) { }
        @Override public void clickUse() { }
        @Override public void clickAttack() { }
        @Override public void holdAttack(boolean held) { }
        @Override public void holdUse(boolean held) { }
        @Override public void openInventory() { }
        @Override public void closeScreen() { }
        @Override public int queuedSlotClicks() { return 0; }
        @Override public void tick() { }
        @Override public void forceHit(Hit h) { }
    }

    /** A 3 x 1 x 1 box whose one cell wants stone. */
    static Body body(Inv c) {
        char[] tgt = {(char) SimplePalette.STONE, 0, 0};
        return new Body(c, new Grid(0, 1, 0, 3, 1, 1, tgt, 0, 0, 0, 3, 1, 2, SimplePalette.STONE, true));
    }

    /** Hotbar: pickaxe, axe, then junk; the block to hold lies in the main inventory. */
    static Inv fullHotbar(boolean tools) {
        Inv c = new Inv();
        c.tools = tools;
        c.put(0, PICK, 1); c.put(1, AXE, 1);
        for (int h = 2; h < 9; h++) c.put(h, JUNK, 1);
        c.put(20, SimplePalette.I_STONE, 10);
        return c;
    }

    @Test void holdSwapsJunkOutBeforeThePlayersTools() {
        Inv c = fullHotbar(true);
        assertTrue(body(c).hold(SimplePalette.I_STONE));
        assertEquals(SimplePalette.I_STONE, c.slots[c.selected].getItem());
        assertEquals(PICK, c.slots[0].getItem());
        assertEquals(AXE, c.slots[1].getItem());
        assertEquals(2, c.selected);
    }

    @Test void anEnvThatDoesNotKnowToolsSwapsAsBefore() {
        Inv c = fullHotbar(false);
        assertTrue(body(c).hold(SimplePalette.I_STONE));
        assertEquals(0, c.selected);   // the least recently used slot, as before: slot 0
        assertEquals(PICK, c.slots[20].getItem());
    }

    @Test void aHotbarOfToolsOnlyStillGivesWay() {
        Inv c = fullHotbar(true);
        for (int h = 2; h < 9; h++) c.put(h, AXE, 1);
        assertTrue(body(c).hold(SimplePalette.I_STONE));
        assertEquals(SimplePalette.I_STONE, c.slots[c.selected].getItem());
    }

    @Test void breakingHoldsTheToolTheClientNamesWithSilkForBuildBlocks() {
        Inv c = fullHotbar(true);
        c.put(25, PICK, 1);   // a second pickaxe in the main inventory: say it is the silk-touch one
        c.toolAnswer = 25;
        Body b = body(c);
        b.holdOwnTool(0, 1, 0, SimplePalette.STONE);
        assertTrue(c.silkAsked);   // stone is silk-only and the build wants stone
        assertEquals(PICK, c.slots[c.selected].getItem());
        assertEquals(PICK, c.slots[0].getItem());   // (the other pickaxe stays where it was)
        assertEquals(AXE, c.slots[1].getItem());
        assertEquals(1, b.toolSwaps);
    }

    @Test void noSilkForBlocksTheBuildDoesNotUse() {
        Inv c = fullHotbar(true);
        c.toolAnswer = 0;
        c.selected = 4;
        Body b = body(c);
        b.holdOwnTool(1, 1, 0, SimplePalette.GRASS);   // grass: silk would give a grass block, the build has none
        assertFalse(c.silkAsked);
        assertEquals(0, c.selected);
    }

    @Test void nothingBetterThanTheHandChangesNothing() {
        Inv c = fullHotbar(true);
        c.selected = 5;
        Body b = body(c);
        b.holdOwnTool(0, 1, 0, SimplePalette.DIRT);
        assertEquals(5, c.selected);
        assertEquals(0, b.toolSwaps);
    }

    /** MCB_KITOWNTOOL: a kit from the player's inventory knows one item id a class; the client tells two pickaxes apart. */
    @Test void withAKitTheClientStillNamesTheTool() {
        for (boolean on : new boolean[] {true, false}) {
            Inv c = fullHotbar(true);
            c.put(25, PICK, 1);
            c.toolAnswer = 25;
            Body b = body(c);
            b.g.set(1, 1, 0, SimplePalette.STONE);
            b.tools = new int[] {PICK};
            b.kitOwnTool = on;
            b.breakBlock(1, 1, 0, 1.5, 1.5, 0.5, 1);
            assertEquals(on ? Boolean.TRUE : null, c.silkAsked);
            assertEquals(on ? 2 : 0, c.selected);   // (off: the hotbar's own pickaxe, as before)
        }
    }
}
