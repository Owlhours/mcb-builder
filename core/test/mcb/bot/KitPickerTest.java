package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mcb.build.ItemInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The kit picker: the client mod's and the survival harness's tools and sword from an
 *  inventory, the same ids as the harness's hint on the harness kit, silk touch first where a block needs it, slots. */
class KitPickerTest {
    static final String[] NAMES = {"air", "netherite_pickaxe", "netherite_axe", "netherite_shovel", "netherite_hoe", "shears",
        "netherite_sword", "golden_carrot", "cooked_beef", "diamond_pickaxe", "iron_pickaxe", "stone_pickaxe", "wooden_pickaxe",
        "golden_pickaxe", "copper_pickaxe", "diamond_sword", "iron_axe", "stick", "experience_bottle", "torch", "scaffolding"};

    @BeforeAll static void items() {
        ItemInfo.allocate(NAMES.length);
        for (int i = 0; i < NAMES.length; i++) { ItemInfo.name[i] = NAMES[i]; ItemInfo.maxStack[i] = 64; }
        ItemInfo.AIR = 0;
    }

    static int id(String n) { return ItemInfo.byName(n); }

    static KitPicker.Slot slot(int i, String name, Object... ench) {
        java.util.TreeMap<String, Integer> m = new java.util.TreeMap<>();
        for (int k = 0; k + 1 < ench.length; k += 2) m.put((String) ench[k], (Integer) ench[k + 1]);
        return new KitPicker.Slot(i, id(name), name, m);
    }

    /** SurvivalRun.giveKit's inventory: tools from slot 35 down, then food (SurvivalRun.tools' enchantments). */
    static List<KitPicker.Slot> harnessKit(boolean fortune) {
        List<KitPicker.Slot> s = new ArrayList<>();
        s.add(slot(35, "netherite_pickaxe", "efficiency", 5, "unbreaking", 3, "mending", 1, fortune ? "fortune" : "silk_touch", fortune ? 3 : 1));
        s.add(slot(34, "netherite_axe", "efficiency", 5, "unbreaking", 3, "mending", 1, "silk_touch", 1));
        s.add(slot(33, "netherite_shovel", "efficiency", 5, "unbreaking", 3, "mending", 1, "silk_touch", 1));
        s.add(slot(32, "netherite_hoe", "efficiency", 5, "unbreaking", 3, "mending", 1, "silk_touch", 1));
        s.add(slot(31, "shears", "efficiency", 5, "unbreaking", 3, "mending", 1));
        s.add(slot(30, "netherite_sword", "sharpness", 5, "unbreaking", 3, "mending", 1, "sweeping_edge", 3, "looting", 3));
        return s;
    }

    @Test void harnessKitGivesTheHintsIds() {
        // SurvivalRun.care: tools = {netherite pickaxe, axe, shovel, hoe, shears}, sword = netherite sword
        int[] hint = {id("netherite_pickaxe"), id("netherite_axe"), id("netherite_shovel"), id("netherite_hoe"), id("shears")};
        for (boolean fortune : new boolean[] {false, true}) {
            KitPicker.Kit k = KitPicker.pick(harnessKit(fortune));
            assertArrayEquals(hint, k.tools);
            assertEquals(id("netherite_sword"), k.sword);
            assertArrayEquals(new int[] {35, 34, 33, 32, 31}, k.toolSlots);
            assertEquals(30, k.swordSlot);
            assertTrue(k.anyTool());
        }
    }

    @Test void kinds() {
        assertEquals(KitPicker.PICKAXE, KitPicker.kind("netherite_pickaxe"));   // not an axe
        assertEquals(KitPicker.AXE, KitPicker.kind("iron_axe"));
        assertEquals(KitPicker.SHOVEL, KitPicker.kind("wooden_shovel"));
        assertEquals(KitPicker.HOE, KitPicker.kind("golden_hoe"));
        assertEquals(KitPicker.SHEARS, KitPicker.kind("shears"));
        assertEquals(KitPicker.SWORD, KitPicker.kind("diamond_sword"));
        for (String n : new String[] {"stick", "pickaxe", "axe", "golden_carrot", "scaffolding", "", null}) assertEquals(KitPicker.NONE, KitPicker.kind(n), n);
    }

    @Test void materialOrder() {
        String[] worstFirst = {"wooden_pickaxe", "golden_pickaxe", "stone_pickaxe", "copper_pickaxe", "iron_pickaxe", "diamond_pickaxe", "netherite_pickaxe"};
        for (int a = 0; a < worstFirst.length; a++) for (int b = 0; b < worstFirst.length; b++) {
            if (a == b) continue;
            List<KitPicker.Slot> s = List.of(slot(10, worstFirst[a]), slot(11, worstFirst[b]));
            assertEquals(worstFirst[Math.max(a, b)], KitPicker.best(s, KitPicker.PICKAXE, false).name());
        }
        assertEquals(-1, KitPicker.tier("shears"));
    }

    @Test void silkTouchFirstOnlyWhereTheBlockNeedsIt() {
        List<KitPicker.Slot> s = List.of(slot(3, "netherite_pickaxe", "efficiency", 5, "fortune", 3), slot(20, "diamond_pickaxe", "silk_touch", 1));
        assertEquals(3, KitPicker.best(s, KitPicker.PICKAXE, false).index());   // material first
        assertEquals(20, KitPicker.best(s, KitPicker.PICKAXE, true).index());   // glass, grass: the silk-touch one
        // equal material: silk touch before efficiency (silk touch where it applies), also for tools[]
        List<KitPicker.Slot> t = List.of(slot(0, "netherite_pickaxe", "efficiency", 5, "fortune", 3), slot(20, "netherite_pickaxe", "silk_touch", 1));
        KitPicker.Kit k = KitPicker.pick(t);
        assertEquals(20, k.toolSlots[0]);
        assertEquals(id("netherite_pickaxe"), k.tools[0]);
    }

    @Test void enchantmentsThenHotbarThenLowestSlot() {
        assertEquals(12, KitPicker.best(List.of(slot(2, "iron_pickaxe", "efficiency", 2), slot(12, "iron_pickaxe", "efficiency", 4)), KitPicker.PICKAXE, false).index());
        assertEquals(12, KitPicker.best(List.of(slot(2, "iron_pickaxe", "efficiency", 4), slot(12, "iron_pickaxe", "efficiency", 4, "unbreaking", 1)), KitPicker.PICKAXE, false).index());
        assertEquals(7, KitPicker.best(List.of(slot(20, "iron_pickaxe"), slot(7, "iron_pickaxe")), KitPicker.PICKAXE, false).index());   // hotbar
        assertEquals(3, KitPicker.best(List.of(slot(8, "iron_pickaxe"), slot(3, "iron_pickaxe")), KitPicker.PICKAXE, false).index());
        assertEquals(12, KitPicker.best(List.of(slot(30, "iron_pickaxe"), slot(12, "iron_pickaxe")), KitPicker.PICKAXE, false).index());
        // swords: sharpness
        assertEquals(25, KitPicker.best(List.of(slot(1, "netherite_sword"), slot(25, "netherite_sword", "sharpness", 5), slot(2, "diamond_sword", "sharpness", 5)), KitPicker.SWORD, false).index());
    }

    @Test void missingClassesStayEmpty() {
        KitPicker.Kit k = KitPicker.pick(List.of(slot(4, "iron_axe")));
        assertArrayEquals(new int[] {-1, id("iron_axe"), -1, -1, -1}, k.tools);
        assertArrayEquals(new int[] {-1, 4, -1, -1, -1}, k.toolSlots);
        assertEquals(-1, k.sword);
        KitPicker.Kit none = KitPicker.pick(List.of());
        assertFalse(none.anyTool());
        assertNull(KitPicker.best(List.of(), KitPicker.SHEARS, true));
    }

    @Test void scanReadsTheInventoryAndEnchantments() {
        mcb.game.Stack[] inv = new mcb.game.Stack[36];
        for (int i = 0; i < 36; i++) inv[i] = new mcb.game.Stack(ItemInfo.AIR, 0);
        inv[0] = new mcb.game.Stack(id("stick"), 5);
        inv[1] = new mcb.game.Stack(id("iron_pickaxe"), 1);
        inv[30] = new mcb.game.Stack(id("diamond_pickaxe"), 1);
        inv[31] = new mcb.game.Stack(id("golden_carrot"), 64);
        mcb.game.Client c = fakeClient(inv, Map.of(30, Map.of("silk_touch", 1)));
        List<KitPicker.Slot> s = KitPicker.scan(c);
        assertEquals(2, s.size());   // the stick and the carrots are no kit items
        assertEquals(1, s.get(0).index());
        assertEquals(1, s.get(1).level("silk_touch"));
        assertEquals(30, KitPicker.pick(s).toolSlots[0]);
    }

    /** A client with only an inventory (every other call fails). */
    static mcb.game.Client fakeClient(mcb.game.Stack[] inv, Map<Integer, Map<String, Integer>> ench) {
        return (mcb.game.Client) java.lang.reflect.Proxy.newProxyInstance(KitPickerTest.class.getClassLoader(), new Class<?>[] {mcb.game.Client.class}, (p, m, a) -> {
            switch (m.getName()) {
                case "inventorySlot": return inv[(Integer) a[0]];
                case "enchantments": return ench.getOrDefault((Integer) a[0], Map.of());
                default: throw new UnsupportedOperationException(m.getName());
            }
        });
    }
}
