package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import mcb.build.LeftOutTest;
import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** MCB_LENDBLOCK: which build block the bot borrows from its bag to get back to its containers. */
class LendBlockTest {
    /** The palette has no cobblestone and no netherrack: stone and planks stand in, stone needing a pickaxe. */
    @BeforeAll static void tables() {
        LeftOutTest.tables();
        StateInfo.defaults.put("cobblestone", SimplePalette.STONE);
        StateInfo.defaults.put("netherrack", SimplePalette.PLANKS);
        StateInfo.needsTool[SimplePalette.STONE] = true;
    }
    @AfterAll static void restore() {
        StateInfo.needsTool[SimplePalette.STONE] = false;
        StateInfo.defaults.put("cobblestone", SimplePalette.MOSS);
        StateInfo.defaults.put("netherrack", SimplePalette.MOSS);
        LeftOutTest.restore();
    }

    static int state(String b) { return StateInfo.defaultState(b); }
    static int item(String b) { return StateInfo.item[state(b)]; }

    /** The build uses dirt and cobblestone, so moss alone is a loose kind; a route of `moves` with this bag. */
    static int lend(Map<String, Integer> bag, boolean pickaxe, int moves) {
        Map<Integer, Integer> have = new java.util.HashMap<>();
        bag.forEach((b, n) -> have.put(item(b), n));
        return BuildState.lendState(new int[] {state("moss_block")}, item("moss_block"), it -> have.getOrDefault(it, 0), pickaxe, moves);
    }

    @Test void oneKindWithTheLooseOnesCoversTheWay() {
        assertEquals(state("dirt"), lend(Map.of("moss_block", 8, "dirt", 6), false, 14));
        assertEquals(state("dirt"), lend(Map.of("dirt", 14), false, 14));
    }

    @Test void oneShortSpendsNothing() {
        assertEquals(0, lend(Map.of("moss_block", 8, "dirt", 5), false, 14));
        assertEquals(0, lend(Map.of("dirt", 8, "cobblestone", 8), true, 14), "two kinds are not added up");
    }

    @Test void nothingWhileTheLooseBlocksDo() {
        assertEquals(0, lend(Map.of("moss_block", 14, "dirt", 64), true, 14));
    }

    @Test void onlyWhatTheToolsBringBack() {
        assertEquals(0, lend(Map.of("cobblestone", 64), false, 14));
        assertEquals(state("cobblestone"), lend(Map.of("cobblestone", 64), true, 14));
    }

    static String why(Map<String, Integer> bag, int moves) {
        Map<Integer, Integer> have = new java.util.HashMap<>();
        bag.forEach((b, n) -> have.put(item(b), n));
        return BuildState.lendWhy(new int[] {state("moss_block")}, item("moss_block"), it -> have.getOrDefault(it, 0), false, moves);
    }

    @Test void theReasonNamedIsTheOneThatSaidNo() {
        assertEquals("", why(Map.of("moss_block", 8, "dirt", 6), 14));
        assertEquals("no single plain kind is enough", why(Map.of("moss_block", 8, "dirt", 5), 14));
        assertEquals("the loose blocks cover the bridges", why(Map.of("moss_block", 14), 14));
        assertEquals("no plain kind in the bag", why(Map.of("cobblestone", 64), 14), "no pickaxe");
    }

    /** MCB_LENDDOWN asks for two more than are carried: one plain kind with two at least. */
    @Test void theWayDownWantsTwoOfOneKind() {
        assertEquals(state("dirt"), lend(Map.of("dirt", 2), false, 2));
        assertEquals(state("dirt"), lend(Map.of("moss_block", 1, "dirt", 2), false, 3));
        assertEquals(0, lend(Map.of("dirt", 1), false, 2));
        assertEquals(0, lend(Map.of("moss_block", 1, "dirt", 1), false, 3));
    }

    @Test void aSpareLooseKindComesFirst() {
        Map<Integer, Integer> have = Map.of(item("netherrack"), 1, item("dirt"), 64);
        assertEquals(0, BuildState.lendState(new int[] {state("moss_block"), state("netherrack")}, item("moss_block"), it -> have.getOrDefault(it, 0), true, 14));
    }
}
