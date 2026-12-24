package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Where the builder calls {@link Hooks}, each with something hung in there; and that empty hooks change nothing. */
class HooksTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);
    private Minecraft mc;
    private final List<String> asked = new ArrayList<>();

    @BeforeEach void world() { clear(); mc = TestWorld.fresh(AT); mcb.mc.BlockFacts.install(); }

    @AfterEach void clear() {
        for (List<?> l : List.of(Hooks.TICK, Hooks.EVENTS, Hooks.CONFIG_LOADED, Hooks.MOUSE, Hooks.HOLDERS, Hooks.OTHERS)) l.clear();
        Driver.job = null; Driver.last = null; Driver.preview = null; McbcMod.pauseKey = null;
        TestClient.set(Dev.class, null, "held", null);
    }

    /** Holds the player when told to; writes down what it is asked. */
    private final class Held implements Hooks.Holder {
        String busy; boolean running, paused;
        @Override public String busy() { return busy; }
        @Override public boolean pause(Minecraft m, String why) { asked.add("pause " + why); boolean was = running; if (was) { running = false; paused = true; } return was; }
        @Override public boolean resume(Minecraft m) { asked.add("resume"); boolean was = paused; if (was) { paused = false; running = true; } return was; }
        @Override public boolean stop(Minecraft m, String why) { asked.add("stop " + why); boolean was = running || paused; running = paused = false; return was; }
    }

    private Job blankJob() {
        Job j = TestClient.blank(Job.class);
        TestClient.set(j, "mc", mc);
        TestClient.set(j, "setup", BuildSetup.PLAYER);
        j.state = Job.State.RUNNING;
        return j;
    }

    // ---- TICK

    /** After Dev.tick (which lets go of a key it held down) and before the job's turn (it pauses: the view was turned). */
    @Test void theTickHookComesAfterTheTestKeysAndBeforeTheJob() {
        KeyMapping key = new KeyMapping("test.held", InputConstants.UNKNOWN.getValue(), KeyMapping.Category.MISC);
        key.setDown(true);
        TestClient.set(Dev.class, null, "held", key);
        TestClient.set(Dev.class, null, "keyTicks", 1);
        Job j = blankJob();
        TestClient.set(j, "appliedYaw", mc.player.getYRot() + 90);
        Driver.job = j;
        long before = GameTime.ms();
        Hooks.TICK.add(m -> asked.add((m == mc) + " key " + key.isDown() + " job " + j.state));
        Hooks.TICK.add(m -> asked.add("second"));
        Driver.preTick(mc);
        assertEquals(List.of("true key false job RUNNING", "second"), asked);
        assertEquals(Job.State.PAUSED, j.state);
        assertTrue(GameTime.ms() >= before);
    }

    @Test void theTickHookComesWithoutAJobToo() {
        Hooks.TICK.add(m -> asked.add("tick"));
        Driver.preTick(mc);
        assertEquals(List.of("tick"), asked);
    }

    // ---- EVENTS

    @Test void everyLineOfTheLogIsToldFromAnyThread() throws Exception {
        Hooks.EVENTS.add(asked::add);
        McbcMod.event("one");
        Thread t = new Thread(() -> McbcMod.event("two"));
        t.start();
        t.join();
        Driver.say("three");
        assertEquals(List.of("one", "two", "three"), asked);
    }

    // ---- MOUSE

    @Test void aMovedMouseIsTold() {
        Hooks.MOUSE.add(() -> asked.add("mouse"));
        Hooks.mouseMoved();
        assertEquals(List.of("mouse"), asked);
    }

    // ---- HOLDERS

    private void press() { TestClient.set(McbcMod.pauseKey, "clickCount", 1); McbcMod.pollKey(); }

    @Test void thePauseKeyAsksTheHolderBeforeTheBuild() {
        McbcMod.pauseKey = new KeyMapping("test.pause", InputConstants.UNKNOWN.getValue(), KeyMapping.Category.MISC);
        Held h = new Held();
        h.running = true;
        Hooks.HOLDERS.add(h);
        Job j = blankJob();
        Driver.job = j;
        press();
        assertTrue(h.paused);
        press();
        assertTrue(h.running);
        assertEquals(List.of("pause pause key", "pause pause key", "resume"), asked);
        assertEquals(Job.State.RUNNING, j.state);
        h.running = false;
        press();   // (nothing held: the build's)
        assertEquals(Job.State.PAUSED, j.state);
    }

    @Test void pauseResumeAndStopAskTheHolderFirst() {
        Held h = new Held();
        h.running = true;
        Hooks.HOLDERS.add(h);
        TestCommands c = TestCommands.builder(mc);
        assertEquals(1, c.run("mcbc pause"));
        assertTrue(h.paused);
        assertEquals(1, c.run("mcbc resume"));
        assertTrue(h.running);
        assertEquals(1, c.run("mcbc stop"));
        assertFalse(h.running);
        assertEquals(List.of("pause /mcbc pause", "resume", "stop /mcbc stop"), asked);
        assertEquals(List.of(), c.refused);
        // nothing held: the answers of a builder without holders
        assertEquals(0, c.run("mcbc pause"));
        assertEquals(0, c.run("mcbc resume"));
        assertEquals(0, c.run("mcbc stop"));
        assertEquals(List.of("[MCB] no build is running", "[MCB] nothing is paused", "[MCB] no build is running"), c.refused);
    }

    /** /mcbc stop ends the holder and the build it stands beside. */
    @Test void stopEndsBoth() {
        Held a = new Held(), b = new Held();
        a.running = b.paused = true;
        Hooks.HOLDERS.add(a);
        Hooks.HOLDERS.add(b);
        Job j = blankJob();
        TestClient.set(j, "meteorSwitchedOff", List.of());
        TestClient.set(j, "setbackTimes", new mcb.game.GameTimers.Setbacks(GameTime.CLOCK));
        Driver.job = j;
        TestClient.set(j, "name", "t");
        try { TestCommands.builder(mc).run("mcbc stop"); } catch (RuntimeException e) { /* (the end of a build that never began) */ }
        assertFalse(a.running || b.paused);
        assertEquals(Job.State.DONE, j.state);
    }

    @Test void noBuildStartsWhileAHolderIsBusy() throws Exception {
        Held h = new Held();
        h.busy = "a dance is running";
        Hooks.HOLDERS.add(new Held());
        Hooks.HOLDERS.add(h);
        TestCommands c = TestCommands.builder(mc);
        assertEquals(0, start(c, false));
        assertEquals(0, start(c, true));
        assertEquals(List.of("[MCB] a dance is running; /mcbc stop first", "[MCB] a dance is running; /mcbc stop first"), c.refused);
        h.busy = null;
        assertEquals(1, start(c, true), c.refused.toString());
    }

    private int start(TestCommands c, boolean preview) throws Exception {
        java.nio.file.Path dir = McbcMod.schematicDir();
        java.nio.file.Files.createDirectories(dir);
        java.nio.file.Files.write(dir.resolve("hooks-test.nbt"), oneBlock());
        return c.run("mcbc " + (preview ? "preview" : "build") + " hooks-test 9 80 9");
    }

    /** A structure file with one block of glass. */
    private static byte[] oneBlock() throws java.io.IOException {
        var root = new net.minecraft.nbt.CompoundTag();
        var size = new net.minecraft.nbt.ListTag();
        var pos = new net.minecraft.nbt.ListTag();
        for (int i = 0; i < 3; i++) { size.add(net.minecraft.nbt.IntTag.valueOf(1)); pos.add(net.minecraft.nbt.IntTag.valueOf(0)); }
        root.put("size", size);
        var state = new net.minecraft.nbt.CompoundTag();
        state.putString("Name", "minecraft:glass");
        var palette = new net.minecraft.nbt.ListTag();
        palette.add(state);
        root.put("palette", palette);
        var block = new net.minecraft.nbt.CompoundTag();
        block.put("pos", pos);
        block.putInt("state", 0);
        var blocks = new net.minecraft.nbt.ListTag();
        blocks.add(block);
        root.put("blocks", blocks);
        root.put("entities", new net.minecraft.nbt.ListTag());
        root.putInt("DataVersion", net.minecraft.SharedConstants.getCurrentVersion().dataVersion().version());
        var out = new java.io.ByteArrayOutputStream();
        net.minecraft.nbt.NbtIo.writeCompressed(root, out);
        return out.toByteArray();
    }

    // ---- OTHERS, and nothing at all

    @Test void theFirstReasonOfTheOthersCounts() {
        assertNull(Hooks.other());
        Hooks.OTHERS.add(() -> null);
        Hooks.OTHERS.add(() -> "one");
        Hooks.OTHERS.add(() -> "two");
        assertEquals("one", Hooks.other());
    }

    @Test void emptyHooksHoldNothing() {
        assertNull(Hooks.busy());
        assertFalse(Hooks.pause(mc, "x") || Hooks.resume(mc) || Hooks.stop(mc, "x"));
        Driver.preTick(mc);
        McbcMod.event("nobody listens");
    }
}
