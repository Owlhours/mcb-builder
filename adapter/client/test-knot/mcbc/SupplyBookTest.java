package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The supply list belongs to a world and a dimension, and is there again the next time. */
class SupplyBookTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8), A = AT.offset(2, 0, 0), B = AT.offset(-2, 0, 0), OWN = AT.offset(0, 0, 2);

    @AfterEach void end() throws Exception { Driver.supplies.clear(); Files.deleteIfExists(SupplyBook.file()); }

    private static void ticks(Minecraft mc, int n) { for (int i = 0; i < n; i++) SupplyBook.tick(mc); }

    /** The same save, another dimension (as after a portal): a new client level. */
    private static void go(Minecraft mc, net.minecraft.resources.ResourceKey<Level> dim) {
        var l = TestWorld.level();
        TestClient.set(l, "dimension", dim);
        TestClient.set(mc, "level", l);
        TestClient.set(mc, "isLocalServer", true);   // (a singleplayer world: else nobody can say which one it is)
    }

    @Test
    void eachDimensionHasItsOwnList() throws Exception {
        Minecraft mc = TestWorld.fresh(AT);
        for (BlockPos p : List.of(A, B, OWN)) TestWorld.put(p, Blocks.CHEST.defaultBlockState());
        go(mc, Level.OVERWORLD);
        ticks(mc, 1);
        Driver.supplies.clear();
        Driver.supplies.add(A);
        SupplyBook.addOwn(OWN);
        ticks(mc, 1);
        assertEquals(2, Files.readAllLines(SupplyBook.file()).size(), "both, the bot's own one marked");
        assertEquals(1, Files.readAllLines(SupplyBook.file()).stream().filter(l -> l.endsWith(" own")).count());
        go(mc, Level.NETHER);
        ticks(mc, 1);
        assertEquals(List.of(), Driver.supplies, "the overworld's chests in the nether");
        Driver.supplies.add(B);
        ticks(mc, 1);
        go(mc, Level.OVERWORLD);
        ticks(mc, 1);
        assertEquals(List.of(A, OWN), Driver.supplies, "the bot's own chest is back for the rest of the session");
        go(mc, Level.NETHER);
        ticks(mc, 1);
        assertEquals(List.of(B), Driver.supplies);
    }

    /** A chest that was broken drops off the list; one that stands stays. */
    @Test
    void aChestThatIsGoneDropsOff() {
        Minecraft mc = TestWorld.fresh(AT);
        TestWorld.put(A, Blocks.CHEST.defaultBlockState());
        go(mc, Level.END);
        ticks(mc, 1);
        Driver.supplies.clear();
        Driver.supplies.addAll(List.of(A, B));
        ticks(mc, 99);
        assertTrue(Driver.supplies.contains(B), "not at the first look");
        ticks(mc, 201);
        assertEquals(List.of(A), Driver.supplies);
    }

    /** After a restart of the game the bot's own chest is still on the list, and still its own: a build elsewhere leaves it out. */
    @Test
    void theOwnChestIsRememberedOverARestart() throws Exception {
        Minecraft mc = TestWorld.fresh(AT);
        for (BlockPos p : List.of(A, OWN)) TestWorld.put(p, Blocks.CHEST.defaultBlockState());
        go(mc, Level.OVERWORLD);
        ticks(mc, 1);
        Driver.supplies.clear();
        Driver.supplies.add(A);
        SupplyBook.addOwn(OWN);
        ticks(mc, 1);
        restart();
        go(mc, Level.OVERWORLD);
        ticks(mc, 1);
        assertEquals(List.of(A, OWN), Driver.supplies);
        assertTrue(SupplyBook.isOwn(OWN) && !SupplyBook.isOwn(A));
        assertEquals(List.of(A, OWN), SupplyBook.at(Driver.supplies, AT, 4, 4, 4), "its own site");
        assertEquals(List.of(A), SupplyBook.at(Driver.supplies, AT.offset(256, 0, 0), 4, 4, 4), "256 blocks on: the player's stays, the bot's own does not count");
    }

    /** As the game started anew: the list and what is known of it are gone, the file stays. */
    private static void restart() throws Exception {
        for (String n : new String[] {"level", "place"}) { var f = SupplyBook.class.getDeclaredField(n); f.setAccessible(true); f.set(null, null); }
        for (String n : new String[] {"OWN", "OWNED"}) {
            var f = SupplyBook.class.getDeclaredField(n);
            f.setAccessible(true);
            if (f.get(null) instanceof java.util.Set<?> set) set.clear(); else ((java.util.Map<?, ?>) f.get(null)).clear();
        }
        Driver.supplies.clear();
    }
}
