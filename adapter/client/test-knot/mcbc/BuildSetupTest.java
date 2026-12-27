package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import mcb.bot.Builder;
import mcb.schem.Schem;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.entity.TransientEntitySectionManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What a build is started with ({@link BuildSetup}) reaches each place that goes by it, also after a death. */
class BuildSetupTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8), BOX = AT.offset(2, 0, 2);
    private Minecraft mc;
    private final List<String> events = new ArrayList<>();

    @BeforeEach void world() {
        clear();
        mc = TestWorld.fresh(AT);
        TestClient.set(mc.level, "entityStorage", new TransientEntitySectionManager<>(Entity.class, null));   // (nothing lies about)
        mcb.mc.BlockFacts.install();
        mcb.build.StateInfo.init();
        Hooks.EVENTS.add(events::add);
    }

    @AfterEach void clear() { Hooks.EVENTS.clear(); Driver.job = null; Driver.last = null; Driver.supplies.clear(); }

    private static Schem glass(int n) {
        char[] ids = new char[n * n * n];
        Arrays.fill(ids, (char) Block.getId(Blocks.GLASS.defaultBlockState()));
        return new Schem(n, n, n, ids);
    }

    private static BuildSetup asks(int temp, boolean scaffolding, int passes, boolean strict, Consumer<Builder> b) { return new BuildSetup(temp, false, scaffolding, false, passes, strict, false, false, false, false, false, () -> false, b); }

    private Job job(Schem s, BuildSetup setup) {
        Job j = new Job(mc, "t", s, BOX.getX(), BOX.getY(), BOX.getZ(), List.of(), setup);
        assertNull(j.layoutProblem);
        return j;
    }

    /** Ends the run at that place. */
    private static final class Seen extends Error { }

    /** Runs the bot's side of the build to its end (here: the test server's blocks are read on its own thread only), with a
     *  client that gives it ticks in which nothing moves. What it threw, or null. */
    private Throwable run(Job j) throws Exception {
        LocalClient c = new LocalClient(mc);
        TestClient.set(j, "client", c);
        var over = new java.util.concurrent.atomic.AtomicBoolean();
        Thread game = new Thread(() -> {
            try {
                for (int t = 0; !over.get(); t++) { if (t == 4000) c.stopAsked = true; c.giveTurn(); while (!c.awaitTurn(100) && !over.get()) { } }
            } catch (InterruptedException e) { /* the end */ }
        });
        game.setDaemon(true);
        game.start();
        try {
            c.awaitFirstTurn();
            TestWorld.call(j, "run");
            return null;
        } catch (Throwable t) {
            Throwable e = t;
            while (e.getCause() != null) e = e.getCause();
            return e;
        } finally {
            over.set(true);
            c.finish();
            game.join(5000);
        }
    }

    private void carry(ItemStack... s) { for (int i = 0; i < s.length; i++) mc.player.getInventory().setItem(i, s[i]); }

    // ---- before the start

    @Test void temporaryBlocksAndScaffoldingAsAsked() throws Exception {
        carry(new ItemStack(Items.GLASS, 8), new ItemStack(Items.DIRT, 5));
        Job j = job(glass(2), BuildSetup.PLAYER);
        assertNull(run(j));
        assertTrue(j.endText.contains("27 Dirt") && j.endText.contains("16 scaffolding"), j.endText);
        j = job(glass(2), asks(6, false, 1, false, b -> { }));
        assertNull(run(j));
        assertTrue(j.endText.contains("1 Dirt") && !j.endText.contains("scaffolding"), j.endText);
        assertTrue(run(job(glass(2), asks(5, false, 1, false, b -> { throw new Seen(); }))) instanceof Seen);
    }

    /** Only a server player with the right to run commands is asked for; without a chest there is a line to tell. */
    @Test void autoFillAsAsked() throws Exception {
        Object list = TestClient.get(mc.getSingleplayerServer(), "playerList");
        @SuppressWarnings("unchecked") var byId = (java.util.Map<java.util.UUID, ServerPlayer>) TestClient.get(list, "playersByUUID");
        byId.put(mc.player.getUUID(), TestClient.blank(Op.class));
        try {
            assertNotNull(AutoFill.fill(job(glass(1), BuildSetup.PLAYER)));
            assertNull(AutoFill.fill(job(glass(1), asks(32, true, 1, false, b -> { }))));
            int glass = net.minecraft.world.item.Item.getId(Items.GLASS);
            TestWorld.put(AT.offset(-2, 0, 0), Blocks.CHEST.defaultBlockState());   // (empty: the glass is there only if it is filled)
            for (BuildSetup setup : new BuildSetup[] {BuildSetup.PLAYER, asks(32, true, 1, false, b -> { })}) {
                Job j = new Job(mc, "t", glass(1), BOX.getX(), BOX.getY(), BOX.getZ(), List.of(AT.offset(-2, 0, 0)), setup);
                assertEquals(setup.autoFill(), TestWorld.call(j, "supplied", glass));
            }
        } finally { byId.clear(); }
    }

    private static final class Op extends ServerPlayer {
        private Op() { super(null, null, null, null); }
        @Override public PermissionSet permissions() { return PermissionSet.ALL_PERMISSIONS; }
    }

    // ---- the builder

    @Test void theBuilderIsSetUpBeforeAnythingIsTouched() throws Exception {
        carry(new ItemStack(Items.GLASS, 8));
        TestWorld.put(BOX, Blocks.DIRT.defaultBlockState());   // (would be cleared)
        Builder[] seen = new Builder[1];
        Job j = job(glass(2), asks(0, false, 1, false, b -> { seen[0] = b; throw new Seen(); }));
        assertTrue(run(j) instanceof Seen);
        assertNotNull(seen[0]);
        assertSame(j.builder, seen[0]);
        assertEquals(0, j.client.attacks);
    }

    private static BuildSetup soil(boolean tools, boolean dirt, Consumer<Builder> b) { return new BuildSetup(0, false, false, false, 1, false, tools, dirt, false, false, false, () -> false, b); }

    /** Whether a dirt path is made with a shovel now. */
    private static boolean worked() { return mcb.build.StateInfo.workTool[Block.getId(Blocks.DIRT_PATH.defaultBlockState())] != 0; }

    /** For the build's own time: a layout made beside a running build of the other sort does not change it. */
    @Test void toolsForSoilAsAsked() {
        try {
            job(glass(1), soil(true, false, b -> { }));
            assertTrue(worked());
            job(glass(1), BuildSetup.PLAYER);
            assertFalse(worked());
            Driver.job = job(glass(1), soil(true, false, b -> { }));
            job(glass(1), BuildSetup.PLAYER);
            assertTrue(worked());
        } finally { mcb.build.StateInfo.toolWork(false); }
    }

    /** Grass that is not to be had: dirt will do, or it has to be grass. */
    @Test void dirtForCoveredGrassAsAsked() throws Exception {
        char[] ids = {(char) Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()), (char) Block.getId(Blocks.GLASS.defaultBlockState()), (char) Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()), (char) Block.getId(Blocks.STONE.defaultBlockState())};
        Schem s = new Schem(1, 4, 1, ids);
        int dirt = mcb.mc.BlockFacts.itemId(Items.DIRT);
        for (boolean asked : new boolean[] {false, true}) {
            Boolean[] here = new Boolean[1];
            Job j = job(s, soil(false, asked, b -> { here[0] = b.grassDirtHere; throw new Seen(); }));
            carry(new ItemStack(Items.GLASS, 8), new ItemStack(Items.STONE, 8));
            assertEquals(asked, j.plan().need.containsKey(dirt));
            carry(new ItemStack(Items.GRASS_BLOCK, 8), new ItemStack(Items.GLASS, 8), new ItemStack(Items.STONE, 8), new ItemStack(Items.DIRT, 8));
            assertTrue(run(j) instanceof Seen, j.endText);
            assertEquals(asked, here[0]);
        }
    }

    /** A block nothing can reach stays; each pass that takes nothing off is the last. */
    @Test void theBoxIsGoneOverAsOftenAsAsked() throws Exception {
        String line = "clearing pass 2: 1 left by the one before, 1 still left";
        assertTrue(clear(3).stream().anyMatch(e -> e.startsWith(line)), events.toString());
        assertTrue(events.stream().noneMatch(e -> e.startsWith("clearing pass 3")), events.toString());
        assertTrue(clear(1).stream().noneMatch(e -> e.startsWith("clearing pass")), events.toString());
    }

    private List<String> clear(int passes) throws Exception {
        events.clear();
        carry(new ItemStack(Items.GLASS, 64));
        char[] ids = new char[7];   // (a pole of glass, 7 high, with dirt where its top goes)
        Arrays.fill(ids, (char) Block.getId(Blocks.GLASS.defaultBlockState()));
        TestWorld.put(BOX.above(6), Blocks.DIRT.defaultBlockState());
        Job j = job(new Schem(1, 7, 1, ids), asks(0, false, passes, false, b -> { }));
        Hooks.EVENTS.add(e -> { if (e.contains("could not be cleared")) throw new Seen(); });
        try { assertTrue(run(j) instanceof Seen, events + " " + j.endText); } finally { Hooks.EVENTS.remove(1); }
        return events;
    }

    /** A hut of 64 with one cell missing: under 3 % of its section, and not what was asked for. */
    @Test void everyCellRightWhenAsked() throws Exception {
        for (boolean strict : new boolean[] {false, true}) {
            for (int i = 0; i < 64; i++) TestWorld.put(BOX.offset(i & 3, i >> 4, i >> 2 & 3), (i == 63 ? Blocks.AIR : Blocks.GLASS).defaultBlockState());
            carry(new ItemStack(Items.GLASS, 64));
            Job j = job(glass(4), asks(0, false, 1, strict, b -> b.maxTicks = 0));
            assertNull(run(j));
            assertNotNull(j.result, j.endText);
            assertEquals(1, j.result.missing, j.endText);
            assertEquals(!strict, j.result.pass, j.endText);
        }
    }

    // ---- after a death

    @Test void aRestartAfterADeathAsksTheSame() {
        carry(new ItemStack(Items.GLASS, 8));
        BuildSetup setup = asks(0, false, 4, true, b -> { });
        Job j = job(glass(2), setup);
        TestClient.set(j, "client", new LocalClient(mc));
        TestClient.set(j, "meteorSwitchedOff", List.of());
        TestClient.set(j, "waitingAfterDeath", true);
        j.resumeAsked = true;
        Driver.job = j;
        TestWorld.call(j, "afterDeath");
        Job next = Driver.job;
        assertNotSame(j, next);
        assertEquals("ended by a death; started again", j.endText);
        assertSame(setup, next.setup);
        next.stop("test");
    }

    @Test void aPlayersBuildAsksForWhatItAlwaysDid() {
        assertSame(BuildSetup.PLAYER, new Job(mc, "t", glass(1), BOX.getX(), BOX.getY(), BOX.getZ(), List.of()).setup);
        BuildSetup p = BuildSetup.PLAYER;
        assertEquals("32 true true 1 false false false false false", p.tempLeast() + " " + p.scaffolding() + " " + p.autoFill() + " " + p.clearPasses() + " " + p.strict() + " " + p.toolWork() + " " + p.grassDirt() + " " + p.unwatched() + " " + p.ringPlants());
    }
}
