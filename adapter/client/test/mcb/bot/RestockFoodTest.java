package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.build.Site;
import mcb.build.Target;
import mcb.game.Hit;
import mcb.game.SlotClick;
import mcb.game.Stack;
import mcb.game.Vec3;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;

/** A restock trip puts back what the load does not need, but not the food the bot eats (it never fetched it again, and the run stopped hungry). */
class RestockFoodTest {
    static final int BREAD, STONE, JUNK, AIR;
    static {
        // (the block and item tables from the game, and each item's default components, as a server's data load makes them)
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(net.minecraft.data.registries.VanillaRegistries.createLookup()).forEach(x -> x.apply());
        mcb.mc.BlockFacts.install();
        BREAD = Item.getId(Items.BREAD); STONE = Item.getId(Items.STONE); JUNK = Item.getId(Items.FEATHER);
        mcb.build.StateInfo.init();
        AIR = mcb.build.ItemInfo.AIR;
    }

    /** The bot stands beside an open-able chest: 36 slots and the chest's 27; a click opens it, shift-clicks move whole stacks. */
    static class Fake implements mcb.game.Client {
        final Stack[] inv = new Stack[36], box = new Stack[27];
        boolean open;
        Stack hand = new Stack(AIR, 0);
        @Override public Stack cursor() { return hand; }
        Fake() { java.util.Arrays.fill(inv, new Stack(AIR, 0)); java.util.Arrays.fill(box, new Stack(AIR, 0)); }
        int at(int slot) { return slot < 27 ? -1 : slot < 54 ? slot - 27 + 9 : slot - 54; }
        static boolean into(Stack[] to, Stack s) {
            for (int i = 0; i < to.length; i++) if (to[i].isEmpty()) { to[i] = s; return true; }
            return false;
        }
        @Override public void clickSlot(int slot, int button, SlotClick type) {
            if (!open) return;
            Stack none = new Stack(AIR, 0);
            if (type == SlotClick.PICKUP) {   // (whole stacks change places with the cursor's)
                Stack h = hand;
                if (slot < 27) { hand = box[slot]; box[slot] = h; } else { hand = inv[at(slot)]; inv[at(slot)] = h; }
            }
            if (type != SlotClick.QUICK_MOVE) return;
            if (slot < 27) { if (!box[slot].isEmpty() && into(inv, box[slot])) box[slot] = none; }
            else { int i = at(slot); if (!inv[i].isEmpty() && into(box, inv[i])) inv[i] = none; }
        }
        @Override public Stack inventorySlot(int i) { return inv[i]; }
        @Override public Stack menuSlot(int s) { return s < 27 ? box[s] : inv[at(s)]; }
        @Override public int menuSize() { return 63; }
        @Override public void clickUse() { open = true; }
        @Override public void closeScreen() { open = false; }
        @Override public boolean screenOpen() { return open; }
        @Override public boolean containerOpen() { return open; }
        @Override public void forceHit(Hit h) { }
        @Override public int selectedSlot() { return 0; }
        @Override public void selectSlot(int slot) { }
        @Override public double x() { return 0.5; }
        @Override public double y() { return 64; }
        @Override public double z() { return 0.5; }
        @Override public Vec3 velocity() { return new Vec3(0, 0, 0); }
        @Override public boolean onGround() { return true; }
        @Override public boolean horizontalCollision() { return false; }
        @Override public float yaw() { return 0; }
        @Override public float pitch() { return 0; }
        @Override public Vec3 eye() { return new Vec3(0.5, 65.62, 0.5); }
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
        @Override public String menuName() { return ""; }
        @Override public Hit lastHit() { return null; }
        @Override public boolean isBreaking() { return false; }
        @Override public void look(float yaw, float pitch) { }
        @Override public void keys(boolean f, boolean b, boolean l, boolean r, boolean j, boolean s, boolean sp) { }
        @Override public void sneak(boolean s) { }
        @Override public void jump(boolean j) { }
        @Override public void clickAttack() { }
        @Override public void holdAttack(boolean held) { }
        @Override public void holdUse(boolean held) { }
        @Override public void openInventory() { }
        @Override public int queuedSlotClicks() { return 0; }
        @Override public void tick() { }
    }

    static Fake restock(Fake c) { builder(c).restock(64); return c; }

    static Builder builder(Fake c) {
        char stone = (char) Block.getId(Blocks.STONE.defaultBlockState());
        Target t = new Target(new mcb.schem.Schem(1, 1, 1, new char[] {stone}));
        Site site = new Site(t, 4, 64, 0, new java.util.HashMap<>());
        Grid g = new Grid(4, 64, 0, 1, 1, 1, t.ids, -4, -4, 14, 10, 8, Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()), true);
        g.cur[g.idx(1, 64, 0)] = (char) Block.getId(Blocks.CHEST.defaultBlockState());
        Site.Stock s = new Site.Stock(STONE, 64, 1, 64, 0, 0);
        s.ax = 0; s.ay = 64; s.az = 0; s.px = 1; s.py = 64.5; s.pz = 0.5;
        site.stock.add(s);
        c.box[0] = new Stack(STONE, 64);
        Builder b = new Builder(c, g, site, null, Rules.client(48));
        b.foods.add(BREAD);
        b.mustFetch = STONE;
        return b;
    }

    static int count(Stack[] in, int item) { int n = 0; for (Stack s : in) if (!s.isEmpty() && s.getItem() == item) n += s.getCount(); return n; }

    @Test void theFoodStaysCarried() {
        Fake c = new Fake();
        c.inv[3] = new Stack(BREAD, 20);
        c.inv[12] = new Stack(JUNK, 7);
        restock(c);
        assertEquals(64, count(c.inv, STONE), "fetched");
        assertEquals(7, count(c.box, JUNK), "what the load does not need is put back, as before");
        assertEquals(20, count(c.inv, BREAD));
    }

    /** No free slot: something else makes room for what is urgent. */
    @Test void norDoesItMakeRoom() {
        Fake c = new Fake();
        for (int i = 0; i < 35; i++) c.inv[i] = new Stack(BREAD, 64);
        c.inv[35] = new Stack(JUNK, 1);
        restock(c);
        assertTrue(count(c.inv, STONE) == 64 && count(c.inv, BREAD) == 35 * 64, count(c.inv, STONE) + " stone, " + count(c.inv, BREAD) + " bread");
    }

    /** Bag and chest both full: a temporary block changes places with something else, not with the food. */
    @Test void norIsItSwappedAway() {
        Fake c = new Fake();
        for (int i = 0; i < 27; i++) c.box[i] = new Stack(STONE, 64);
        for (int i = 0; i < 35; i++) c.inv[i] = new Stack(BREAD, 64);
        c.inv[35] = new Stack(JUNK, 1);
        Builder b = builder(c);
        b.restocking = true;   // (else its tick closes the screen)
        c.open = true;
        b.mustFetch = mcb.build.ItemInfo.NONE;
        c.box[0] = new Stack(b.scaffoldItem, 64);
        Site.Stock s = b.stock.get(0);
        s.item = b.scaffoldItem;
        assertTrue(b.swapIn(s, new java.util.HashMap<>()));
        assertEquals(35 * 64, count(c.inv, BREAD));
        assertEquals(64, count(c.inv, b.scaffoldItem));
    }

    /** ... nor with the player's tools and what the run keeps: a stack the load needs goes instead. */
    @Test void norAreToolsAndKeptItems() {
        int pick = Item.getId(Items.DIAMOND_PICKAXE), torch = Item.getId(Items.TORCH);
        Fake c = new Fake() {
            @Override public boolean ownTool(int slot) { return inv[slot].getItem() == pick; }
        };
        for (int i = 0; i < 36; i++) c.inv[i] = new Stack(JUNK, 64);
        c.inv[0] = new Stack(pick, 1);
        c.inv[1] = new Stack(torch, 64);
        Builder b = builder(c);
        b.keep.add(torch);
        b.restocking = true;
        c.open = true;
        b.mustFetch = mcb.build.ItemInfo.NONE;
        c.box[0] = new Stack(b.scaffoldItem, 64);
        Site.Stock s = b.stock.get(0);
        s.item = b.scaffoldItem;
        var need = new java.util.HashMap<Integer, Integer>();
        need.put(JUNK, 34 * 64);
        assertTrue(b.swapIn(s, need));
        assertEquals(1, count(c.inv, pick));
        assertEquals(64, count(c.inv, torch));
        assertEquals(33 * 64, count(c.inv, JUNK));
        assertEquals(64, count(c.inv, b.scaffoldItem));
    }
}
