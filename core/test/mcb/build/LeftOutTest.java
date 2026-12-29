package mcb.build;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import mcb.schem.Schem;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** What a client build leaves out: the cells no player has the item for, and what can't stay without them.
 *  Here bedrock has an item, as in the game (the palette's has none), and glass stands in for a command block. */
public class LeftOutTest {
    /** The items of bedrock and of the "command block" in these tests. */
    public static final int I_BEDROCK = I_CHEST, I_COMMAND = I_GLASS;
    /** A torch and a lantern need a full block under them; everything else can stay anywhere. */
    public static final Survival SURVIVAL = (s, x, y, z, w) -> (s != TORCH && s != LANTERN) || StateInfo.fullCube[w.stateAt(x, y - 1, z)];
    static final IntPredicate NOTHING = it -> false;
    private static final String[][] LOOSE = {Site.LOOSE, Site.DEPOT_LOOSE};
    private static final java.util.List<String> ADDED = new java.util.ArrayList<>();

    @BeforeAll public static void tables() {
        SimplePalette.install();
        StateInfo.item[BEDROCK] = I_BEDROCK; StateInfo.itemCount[BEDROCK] = 1; StateInfo.gameMaster[GLASS] = true;
        for (String[] l : LOOSE) for (String b : l) if (StateInfo.defaults.putIfAbsent(b, MOSS) == null) ADDED.add(b);   // (Site looks these up; the palette has moss and dirt)
    }
    @AfterAll public static void restore() {
        ADDED.forEach(StateInfo.defaults::remove); ADDED.clear();
        StateInfo.item[BEDROCK] = I_AIR; StateInfo.itemCount[BEDROCK] = 0; StateInfo.gameMaster[GLASS] = false;
    }

    /** A one-deep wall, given as its layers from the bottom up. */
    public static Target wall(int[]... layers) {
        int sx = layers[0].length;
        char[] ids = new char[sx * layers.length];
        for (int y = 0; y < layers.length; y++) for (int x = 0; x < sx; x++) ids[y * sx + x] = (char) layers[y][x];
        return new Target(new Schem(sx, layers.length, 1, ids));
    }

    /** What the client still needs for the target in a world that holds {@code now} in the box. */
    static Map<Integer, Integer> bill(Target t, char[] now) {
        return new Site(t, 0, 0, 0, Map.of()).stillNeeded((x, y, z) -> now[t.index(x, y, z)]);
    }

    /** (MCB_COUNTDECOR) a plant that needs water beside what it stands on (moss stands in for sugar cane) and is not built
     *  is missing when the schematic has that water; off, it counts as "cannot stay" and the judge says nothing. */
    @Test void aPlantByTheSchematicsWaterIsNotExempt() {
        boolean was = StateInfo.COUNT_DECOR;
        String name = StateInfo.blockName[MOSS];
        StateInfo.COUNT_DECOR = false;
        StateInfo.blockName[MOSS] = "sugar_cane";
        Survival cane = (st, x, y, z, w) -> st != MOSS || w.stateAt(x + 1, y - 1, z) == WATER;
        int[][] rows = {{PLANKS, WATER}, {MOSS, 0}};
        char[] built = {PLANKS, WATER, 0, 0};
        try {
            assertTrue(Judge.judge(wall(rows), built, cane).pass);
            StateInfo.COUNT_DECOR = true;
            Judge.Result r = Judge.judge(wall(rows), built, cane);
            assertFalse(r.pass);
            assertEquals(1, r.missing);
        } finally { StateInfo.COUNT_DECOR = was; StateInfo.blockName[MOSS] = name; }
    }

    /** (MCB_CANEFLOW) so is cane by a stream the schematic feeds, or by a waterlogged block; by a stream from outside it is exempt. */
    @Test void aPlantByAStreamOrAWetBlockIsNotExempt() {
        boolean decor = StateInfo.COUNT_DECOR, was = Target.CANE_FLOW;
        String name = StateInfo.blockName[MOSS];
        StateInfo.blockName[MOSS] = "sugar_cane";
        StateInfo.dewater[GLASS] = (char) STONE;   // (glass stands in for a waterlogged stone)
        Survival cane = (st, x, y, z, w) -> st != MOSS || w.stateAt(x + 1, y - 1, z) == WATER_FLOW || w.stateAt(x + 1, y - 1, z) == GLASS;
        int[][] stream = {{PLANKS, WATER_FLOW, WATER}, {MOSS, 0, 0}}, outside = {{PLANKS, WATER_FLOW, 0}, {MOSS, 0, 0}}, wet = {{PLANKS, GLASS, 0}, {MOSS, 0, 0}};
        try {
            StateInfo.COUNT_DECOR = true;
            for (boolean on : new boolean[] {false, true}) {
                Target.CANE_FLOW = on;
                assertEquals(on ? 1 : 0, Judge.judge(wall(stream), new char[] {PLANKS, WATER_FLOW, WATER, 0, 0, 0}, cane).missing);
                assertEquals(on ? 1 : 0, Judge.judge(wall(wet), new char[] {PLANKS, GLASS, 0, 0, 0, 0}, cane).missing);
                assertEquals(0, Judge.judge(wall(outside), new char[] {PLANKS, WATER_FLOW, 0, 0, 0, 0}, cane).missing);
            }
        } finally { StateInfo.COUNT_DECOR = decor; Target.CANE_FLOW = was; StateInfo.blockName[MOSS] = name; StateInfo.dewater[GLASS] = (char) GLASS; }
    }

    @Test void blocksNoPlayerCanGetAreNotOnTheBill() {
        Target t = wall(new int[] {PLANKS, BEDROCK, GLASS, BEDROCK});
        LeftOut o = LeftOut.of(t, new char[4], NOTHING, SURVIVAL);
        assertEquals(Map.of(I_PLANKS, 1), bill(o.target, new char[4]));
        assertEquals(3, o.cells);
        assertEquals(Map.of(I_BEDROCK, 2, I_COMMAND, 1), o.items);
        assertTrue(o.leaning.isEmpty());
    }

    /** As the judge treats them: a lantern or torch on a left-out cell can't stay, so it goes too; planks above one only
     *  need a face to be placed against, so they stay; a lantern over plain air is not this rule's business. */
    @Test void whatCannotStayWithoutThemIsLeftOutToo() {
        Target t = wall(new int[] {BEDROCK, BEDROCK, PLANKS, BEDROCK, AIR}, new int[] {LANTERN, TORCH, TORCH, PLANKS, LANTERN});
        LeftOut o = LeftOut.of(t, new char[10], NOTHING, SURVIVAL);
        assertEquals(Map.of(I_PLANKS, 2, I_TORCH, 1, I_LANTERN, 1), bill(o.target, new char[10]));
        assertEquals(Map.of(I_LANTERN, 1, I_TORCH, 1), o.leaning);
        assertEquals(5, o.cells);
        assertEquals("3 item12 (no player gets these in survival, and you have none); can't stay without them: 1 item10, 1 item9", o.text(it -> "item" + it));
        // the judge asks for none of it: the target as left stands exactly right, cell by cell
        Judge.Result r = Judge.judge(t, o.target.ids.clone(), SURVIVAL);
        assertTrue(r.passStrict, r.firstBad);
        assertEquals(t.blocks - o.cells, o.target.blocks);
    }

    /** Carried or in the supplies: today's bill, that kind's cells and what leans on them included. */
    @Test void aKindThePlayerHasStays() {
        Target t = wall(new int[] {BEDROCK, GLASS}, new int[] {LANTERN, LANTERN});
        LeftOut all = LeftOut.of(t, new char[4], it -> true, SURVIVAL);
        assertEquals(0, all.cells);
        assertTrue(all.target == t);
        LeftOut o = LeftOut.of(t, new char[4], it -> it == I_BEDROCK, SURVIVAL);
        assertEquals(Map.of(I_BEDROCK, 1, I_LANTERN, 1), bill(o.target, new char[4]));
        assertEquals(Map.of(I_COMMAND, 1), o.items);
        assertEquals(Map.of(I_LANTERN, 1), o.leaning);
    }

    /** What stands right already stays in the target: a cell taken out of it would be cleared as not wanted. */
    @Test void whatAlreadyStandsStays() {
        Target t = wall(new int[] {BEDROCK, BEDROCK}, new int[] {LANTERN, LANTERN});
        char[] now = {(char) BEDROCK, 0, 0, 0};
        LeftOut o = LeftOut.of(t, now, NOTHING, SURVIVAL);
        assertEquals(BEDROCK, o.target.get(0, 0, 0));
        assertEquals(Map.of(I_LANTERN, 1), bill(o.target, now));
        assertEquals(2, o.cells);
    }

    /** A player's own block in a left-out cell with a lantern hung on it: the judge takes any block there, so it stays, and
     *  the lantern with it. A block there that holds nothing up is cleared like any other. */
    @Test void aStandInThatHoldsSomethingUpStays() {
        Target t = wall(new int[] {BEDROCK, BEDROCK, BEDROCK}, new int[] {LANTERN, LANTERN, PLANKS});
        char[] now = {(char) STONE, (char) STONE, (char) STONE, (char) LANTERN, 0, (char) PLANKS};
        LeftOut o = LeftOut.of(t, now, NOTHING, SURVIVAL);
        assertEquals(LANTERN, o.target.get(0, 1, 0));
        assertEquals(List.of(STONE, 0, 0, LANTERN, 0, PLANKS), ints(o.gridIds()));
        assertEquals(Map.of(), bill(o.target, now));
        assertEquals(4, o.cells);
    }

    /** Stand-ins one on the other (the lantern's own cell is left out too): the lower one, which holds the upper one that
     *  holds the torch, stays as well. */
    @Test void aStandInUnderAStandInStays() {
        Survival s = (a, x, y, z, w) -> (a != TORCH && a != GRASS) || StateInfo.fullCube[w.stateAt(x, y - 1, z)];
        Target t = wall(new int[] {BEDROCK, STONE}, new int[] {GLASS, STONE}, new int[] {TORCH, STONE});
        char[] now = {(char) STONE, 0, (char) GRASS, 0, (char) TORCH, 0};
        assertEquals(List.of(STONE, STONE, GRASS, STONE, TORCH, STONE), ints(LeftOut.of(t, now, NOTHING, s).gridIds()));
    }

    /** After a death the player still has what lies where it died: its cells stay on the bill, so the bot climbs for it. */
    @Test void whatLiesWhereThePlayerDiedIsHad() {
        int[] at = {10, 70, 10}, lying = {12, 75, 10, I_BEDROCK, 1, 60, 70, 10, I_COMMAND, 1};
        IntPredicate had = LeftOut.had(Map.of(I_PLANKS, 3), lying, at, 18);
        assertTrue(had.test(I_PLANKS));
        assertTrue(had.test(I_BEDROCK), "lies 5 above the spot");
        assertFalse(had.test(I_COMMAND), "lies 50 blocks away");
        assertFalse(had.test(I_TORCH));
        assertFalse(LeftOut.had(Map.of(), lying, null, 18).test(I_BEDROCK), "no death");
        Target t = wall(new int[] {BEDROCK}, new int[] {LANTERN});
        assertEquals(Map.of(I_BEDROCK, 1, I_LANTERN, 1), bill(LeftOut.of(t, new char[2], had, SURVIVAL).target, new char[2]));
    }

    /** A two-part block (a door) on a left-out cell goes whole and is named once. */
    @Test void aDoorCountsOnce() {
        Survival s = (a, x, y, z, w) -> a == SLAB_BOTTOM ? StateInfo.fullCube[w.stateAt(x, y - 1, z)] : a != SLAB_TOP || w.stateAt(x, y - 1, z) == SLAB_BOTTOM;
        StateInfo.secondary[SLAB_TOP] = true;
        try {
            LeftOut o = LeftOut.of(wall(new int[] {BEDROCK}, new int[] {SLAB_BOTTOM}, new int[] {SLAB_TOP}), new char[3], NOTHING, s);
            assertEquals(3, o.cells);
            assertEquals(Map.of(I_SLAB, 1), o.leaning);
        } finally { StateInfo.secondary[SLAB_TOP] = false; }
    }

    /** A block that is there but set otherwise (a repeater's delay, an open door) needs no item: it stays wanted. */
    @Test void onlySetOtherwiseStays() {
        Survival s = (a, x, y, z, w) -> a != SLAB_BOTTOM && a != SLAB_TOP || StateInfo.fullCube[w.stateAt(x, y - 1, z)];
        StateInfo.loose[SLAB_TOP] = (char) SLAB_BOTTOM;
        try {
            LeftOut o = LeftOut.of(wall(new int[] {BEDROCK}, new int[] {SLAB_BOTTOM}), new char[] {(char) STONE, (char) SLAB_TOP}, NOTHING, s);
            assertEquals(SLAB_BOTTOM, o.target.get(0, 1, 0));
            assertEquals(1, o.cells);
        } finally { StateInfo.loose[SLAB_TOP] = (char) SLAB_TOP; }
    }

    /** A left-out block that could not even stay itself (a chorus plant on stone) still takes what leans on it along. */
    @Test void whatLeansOnOneThatCannotStayItself() {
        Survival s = (a, x, y, z, w) -> a != BEDROCK && SURVIVAL.canSurvive(a, x, y, z, w);
        LeftOut o = LeftOut.of(wall(new int[] {BEDROCK}, new int[] {LANTERN}), new char[2], NOTHING, s);
        assertEquals(Map.of(I_LANTERN, 1), o.leaning);
    }

    /** (MCB_FLUIDS) No water is poured into a left-out cell whose block was waterlogged; other water stays. */
    @Test void aLeftOutCellIsNotWaterlogged() throws Exception {
        Target t = wall(new int[] {BEDROCK, SLAB_BOTTOM, AIR});
        var f = Target.class.getDeclaredField("fluid");   // (filled only with the switch on, which is read once a process)
        f.setAccessible(true);
        f.set(t, new char[] {(char) BEDROCK, (char) SLAB_BOTTOM, (char) WATER});
        t.waterlogged = 2; t.waterSources = 1;
        Target o = LeftOut.of(t, new char[3], NOTHING, SURVIVAL).target;
        assertEquals(List.of(0, SLAB_BOTTOM, WATER), ints(o.fluid));
        assertEquals(1, o.waterlogged);
        assertEquals(1, o.waterSources);
        assertEquals(BEDROCK, t.fluid[0]);
    }

    /** The judge's own list keeps decoration and operator blocks out (it exempts them before it looks here). */
    @Test void impossibleCellsNamesNoDecoration() {
        Target t = wall(new int[] {BEDROCK, BEDROCK, GLASS}, new int[] {LANTERN, TORCH, PLANKS});
        boolean was = StateInfo.COUNT_DECOR;
        StateInfo.COUNT_DECOR = false;   // (the old reading: with it on, a torch that cannot stay is named too)
        try {
            assertEquals(java.util.Arrays.asList("no item in survival", "no item in survival", null, "cannot stay", null, null),
                java.util.Arrays.asList(Judge.impossibleCells(t, SURVIVAL)));
        } finally { StateInfo.COUNT_DECOR = was; }
    }

    static List<Integer> ints(char[] a) { return new String(a).chars().boxed().toList(); }

    /** Blocks the judge does require are never left out, and the depot's and the survival runner's bill (requirements)
     *  still holds everything. */
    @Test void nothingTheJudgeRequires() {
        for (String b : new String[] {"player_head", "player_wall_head", "farmland", "dirt_path", "stripped_oak_log", "stripped_oak_wood"})
            assertFalse(Judge.notInSurvival(b), b);
        Target t = wall(new int[] {STONE, BEDROCK, CHEST, GRASS, SLAB_DOUBLE});
        LeftOut o = LeftOut.of(t, new char[5], NOTHING, SURVIVAL);
        for (int x : new int[] {0, 2, 3, 4}) assertEquals(t.get(x, 0, 0), o.target.get(x, 0, 0));
        assertEquals(1, o.cells);
        assertEquals(1 + 1, new Site(t, 0, 0, 0).requirements().get(I_BEDROCK));   // (bedrock and the chest share an item id here)
    }

    /** (MCB_MULTIPOUR) the bill's buckets can be had alone, for the bot whose chests hold them. */
    @Test void fluidBucketsAlone() {
        int was = ItemInfo.WATER_BUCKET;
        try {
            ItemInfo.WATER_BUCKET = 77;
            Site site = new Site(wall(new int[] {STONE, WATER, WATER, STONE}), 0, 0, 0);
            Map<Integer, Integer> need = new java.util.HashMap<>();
            site.addFluidBuckets(need);
            assertEquals(Map.of(77, 2), need);
            assertEquals(2, site.requirements().get(77));   // (once in the whole bill)
        } finally { ItemInfo.WATER_BUCKET = was; }
    }

    /** (MCB_DEEPOUT, ) Water deeper than one layer is no part of the build, its shallow rim neither; other water is. */
    @Test void deepWaterIsLeftOut() {
        boolean was = Target.DEEP_OUT;
        try {
            int[][] pool = {{STONE, WATER, WATER, STONE, WATER}, {STONE, WATER, STONE, STONE, STONE}};
            Target.DEEP_OUT = true;
            Target t = wall(pool);
            assertEquals(3, t.deepWater);
            assertEquals(1, t.waterSources);
            assertEquals(List.of(0, 0, 0, 0, WATER, 0, 0, 0, 0, 0), ints(t.fluid));
            assertEquals(1, Site.waterBuckets(t, i -> true));
            assertEquals(3, t.without(new java.util.BitSet()).deepWater);
            assertEquals(6, t.blocks);   // (every block is still built)
            assertEquals(0, wall(new int[] {WATER, WATER}, new int[] {STONE, STONE}, new int[] {WATER, WATER}).deepWater);
            // a stream that runs into it goes with its source; one that does not stays
            int f = SimplePalette.WATER_FLOW;
            Target in = wall(new int[] {STONE, WATER, STONE, STONE, STONE, STONE}, new int[] {STONE, WATER, f, WATER, STONE, WATER});
            assertEquals(List.of(3, 1L), List.of(in.deepWater, in.waterSources));
            assertEquals(1, wall(new int[] {STONE, WATER, STONE, STONE, STONE, STONE}, new int[] {STONE, WATER, STONE, f, WATER, STONE}).waterSources);
            Target.DEEP_OUT = false;
            assertEquals(4, wall(pool).waterSources);
            assertEquals(0, wall(pool).deepWater);
        } finally { Target.DEEP_OUT = was; }
    }

    /** One bucket for each source; 27 where there is very much of it. */
    @Test void bucketsPerSource() {
        assertEquals(3, Site.waterBuckets(wall(new int[] {WATER, STONE, WATER, WATER}), i -> true));
        assertEquals(1, Site.waterBuckets(wall(new int[] {WATER, STONE, WATER, WATER}), i -> i == 3));
        int[] row = new int[60], more = new int[Site.MANY_SOURCES + 1], stone = new int[60];
        java.util.Arrays.fill(row, WATER); java.util.Arrays.fill(more, WATER); java.util.Arrays.fill(stone, STONE);
        assertEquals(60, Site.waterBuckets(wall(row), i -> true));                       // one layer
        assertEquals(120, Site.waterBuckets(wall(row, stone, row), i -> true));          // two pools of one layer
        assertEquals(5, Site.waterBuckets(wall(row), i -> i < 5));                       // nearly done
        assertEquals(27, Site.waterBuckets(wall(more), i -> true));
        assertEquals(27, Site.waterBuckets(wall(more), i -> i >= 40));                   // (still so when part of it stands)
    }

    // ---- what can't be had, left out as asked

    /** The highest go, so what stands under them stands; what leans on them goes too, and is off the bill. */
    @Test void soManyOfAnItemFromTheTopDown() {
        Target t = wall(new int[] {PLANKS, PLANKS, PLANKS}, new int[] {PLANKS, PLANKS, PLANKS}, new int[] {AIR, AIR, LANTERN});
        LeftOut o = LeftOut.of(t, new char[9], NOTHING, Map.of(I_PLANKS, 2), SURVIVAL);
        assertEquals(Map.of(I_PLANKS, 4), bill(o.target, new char[9]));
        assertEquals(Map.of(I_PLANKS, 2), o.gaps);
        assertEquals(Map.of(I_LANTERN, 1), o.leaning);
        assertTrue(o.items.isEmpty());
        assertEquals("2 item" + I_PLANKS + " (needs mobs); can't stay without them: 1 item" + I_LANTERN, o.text(it -> "item" + it, it -> "needs mobs"));
    }

    /** What stands already is not asked for again: after a death the same cells are left out, not two more. */
    @Test void cellsThatStandDoNotCount() {
        Target t = wall(new int[] {PLANKS, PLANKS, PLANKS, PLANKS});
        char[] now = {(char) PLANKS, (char) PLANKS, 0, 0};
        LeftOut o = LeftOut.of(t, now, NOTHING, Map.of(I_PLANKS, 2), SURVIVAL);
        assertEquals(Map.of(), bill(o.target, now));
        assertEquals(2, o.cells);
        LeftOut first = LeftOut.of(t, new char[4], NOTHING, Map.of(I_PLANKS, 2), SURVIVAL);
        assertEquals(new String(first.target.ids), new String(o.target.ids));
    }

    /** Beside blocks no player gets: one list, each with its reason. */
    @Test void oneListForAllReasons() {
        Target t = wall(new int[] {PLANKS, BEDROCK, PLANKS, TORCH});
        LeftOut o = LeftOut.of(t, new char[4], NOTHING, Map.of(I_TORCH, 1), SURVIVAL);
        assertEquals(Map.of(I_PLANKS, 2), bill(o.target, new char[4]));
        assertEquals("1 item" + I_TORCH + " (can't be had here); 1 item" + I_BEDROCK + " (no player gets these in survival, and you have none)", o.text(it -> "item" + it));
    }

    @Test void theJudgeStillMissesThem() {
        Target t = wall(new int[] {PLANKS, PLANKS});
        LeftOut o = LeftOut.of(t, new char[2], NOTHING, Map.of(I_PLANKS, 1), SURVIVAL);
        assertEquals(1, Judge.judge(t, o.target.ids.clone(), SURVIVAL).missing);
    }

    /** What else is not built stands in the same list, also when no cell is left out. */
    @Test void whatOthersLeaveOutIsInTheSameList() {
        Target t = wall(new int[] {PLANKS, PLANKS});
        GapList more = new GapList().add("unknown block", "mod:thing", 4);
        assertEquals("4 mod:thing (unknown block)", LeftOut.of(t, new char[2], NOTHING, SURVIVAL).text(it -> "item" + it, it -> null, more));
        assertEquals("4 mod:thing (unknown block); 1 item" + I_PLANKS + " (needs mobs)", LeftOut.of(t, new char[2], NOTHING, Map.of(I_PLANKS, 1), SURVIVAL).text(it -> "item" + it, it -> "needs mobs", more));
    }
}
