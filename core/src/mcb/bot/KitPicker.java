package mcb.bot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The kit a bot carries, read from its own inventory: the item id of the best tool of each
 * class (pickaxe, axe, shovel, hoe, shears: {@link Body#tools}, index = {@link mcb.build.StateInfo#tool} - 1) and of
 * the best sword ({@link Builder#swordItem}), and, per class, the slot that holds it (TOOLSCAN-1, {@link Body#TOOLSCAN}).
 * The survival harness hands the bot its kit's ids (SurvivalRun.care, MCB_SURV_TOOLHINT); the client mod has no such
 * hint and picks with this class; on the harness kit both give the same ids (unit test KitPickerTest).
 *
 * <p>Pure: items are known by their registry names ({@link mcb.build.ItemInfo#name}) and enchantments by their names
 * without the namespace ({@code silk_touch}), as {@link mcb.game.Client#enchantments} gives them.
 *
 * <p>Order, best first: for a block that drops itself only with silk touch ({@code wantSilk}) a silk-touch tool first;
 * then the material (netherite, diamond, iron, copper, stone, golden, wooden: harvest level first, as the game's tool
 * tiers); then silk touch (silk touch on every tool where it applies); then efficiency (a sword:
 * sharpness); then unbreaking; then a hotbar slot (no inventory screen needed); then the lowest slot.
 */
public final class KitPicker {
    private KitPicker() { }

    public static final int NONE = 0, PICKAXE = 1, AXE = 2, SHOVEL = 3, HOE = 4, SHEARS = 5, SWORD = 6;

    /** The kit class of an item by its registry name ({@code netherite_pickaxe} -> PICKAXE), NONE if none. */
    public static int kind(String name) {
        if (name == null) return NONE;
        if (name.equals("shears")) return SHEARS;
        if (name.endsWith("_pickaxe")) return PICKAXE;
        if (name.endsWith("_axe")) return AXE;
        if (name.endsWith("_shovel")) return SHOVEL;
        if (name.endsWith("_hoe")) return HOE;
        if (name.endsWith("_sword")) return SWORD;
        return NONE;
    }

    static final String[] MATERIALS = {"wooden_", "golden_", "stone_", "copper_", "iron_", "diamond_", "netherite_"};

    /** The material's rank (harvest level, then speed): wooden 0 .. netherite 6; unknown materials and shears -1. */
    public static int tier(String name) {
        for (int k = MATERIALS.length - 1; k >= 0; k--) if (name.startsWith(MATERIALS[k])) return k;
        return -1;
    }

    /** One inventory slot that holds a kit item. */
    public record Slot(int index, int item, String name, Map<String, Integer> ench) {
        public int level(String e) { Integer v = ench == null ? null : ench.get(e); return v == null ? 0 : v; }
        public int kind() { return KitPicker.kind(name); }
    }

    /** a better than b? (see the class comment) */
    static boolean better(Slot a, Slot b, boolean wantSilk) {
        int c;
        if (wantSilk && (c = Integer.compare(Math.min(1, a.level("silk_touch")), Math.min(1, b.level("silk_touch")))) != 0) return c > 0;
        if ((c = Integer.compare(tier(a.name()), tier(b.name()))) != 0) return c > 0;
        if ((c = Integer.compare(Math.min(1, a.level("silk_touch")), Math.min(1, b.level("silk_touch")))) != 0) return c > 0;
        String speed = a.kind() == SWORD ? "sharpness" : "efficiency";
        if ((c = Integer.compare(a.level(speed), b.level(speed))) != 0) return c > 0;
        if ((c = Integer.compare(a.level("unbreaking"), b.level("unbreaking"))) != 0) return c > 0;
        boolean ha = a.index() < 9, hb = b.index() < 9;
        if (ha != hb) return ha;
        return a.index() < b.index();
    }

    /** The best slot of a class, or null when none is carried. */
    public static Slot best(List<Slot> slots, int kind, boolean wantSilk) {
        Slot best = null;
        for (Slot s : slots) if (s.kind() == kind && (best == null || better(s, best, wantSilk))) best = s;
        return best;
    }

    /** What {@link #pick} found. Absent classes: item -1, slot -1. */
    /** What a kit without a sword fights with: the axe, else the pickaxe, else the shovel; none of them: nothing. */
    public static int weapon(Kit kit) {
        for (int k : new int[] {1, 0, 2}) if (kit.tools[k] >= 0) return kit.tools[k];
        return mcb.build.ItemInfo.NONE;
    }

    public static final class Kit {
        /** Item ids, pickaxe, axe, shovel, hoe, shears (as {@link Body#tools}). */
        public final int[] tools = {-1, -1, -1, -1, -1};
        /** The slots that hold them. */
        public final int[] toolSlots = {-1, -1, -1, -1, -1};
        public int sword = -1, swordSlot = -1;
        /** Any tool at all (the client mod hands no tools to a bot that carries none: {@link Body#tools} stays null). */
        public boolean anyTool() { for (int t : tools) if (t >= 0) return true; return false; }
    }

    public static Kit pick(List<Slot> slots) {
        Kit k = new Kit();
        for (int kind = PICKAXE; kind <= SHEARS; kind++) {
            Slot s = best(slots, kind, false);
            if (s != null) { k.tools[kind - 1] = s.item(); k.toolSlots[kind - 1] = s.index(); }
        }
        Slot s = best(slots, SWORD, false);
        if (s != null) { k.sword = s.item(); k.swordSlot = s.index(); }
        return k;
    }

    /** The kit items in the 36 inventory slots of a client (0-8 hotbar, 9-35 main). */
    public static List<Slot> scan(mcb.game.Client c) {
        List<Slot> out = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            mcb.game.Stack st = c.inventorySlot(i);
            if (st.isEmpty()) continue;
            String n = mcb.build.ItemInfo.name(st.getItem());
            if (kind(n) == NONE) continue;
            out.add(new Slot(i, st.getItem(), n, c.enchantments(i)));
        }
        return out;
    }
}
