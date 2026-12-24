package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

/** The mod started as Fabric Loader starts it: every client entrypoint of its fabric.mod.json, in order. In a JVM of its own
 *  (*EntrypointTest): the start declares what no other test may have read yet. */
class EntrypointTest {
    static final List<String> BUILDER = List.of("list", "build", "preview", "pause", "resume", "stop", "status", "judge", "reload", "supply");
    private static TestCommands commands;
    /** The mod's client entrypoints, and how many of them need more than there is here. */
    static int entrypoints, left;

    /** Starts the mod, once; its commands, for the client of {@link TestWorld}. */
    static synchronized TestCommands start() {
        if (commands != null) return commands;
        var mod = FabricLoader.getInstance().getEntrypointContainers("client", ClientModInitializer.class).stream().filter(e -> e.getProvider().getMetadata().getId().equals("mcb-client")).toList();
        Minecraft mc = TestWorld.fresh(new BlockPos(8, 80, 8));   // (its key mappings ask for the options)
        TestClient.set(mc, "options", null);   // (not read yet when the game starts the mods)
        for (var e : mod) {
            try { e.getEntrypoint().onInitializeClient(); }
            catch (NoClassDefFoundError x) {   // (drawing buffers made at the start: only with the game's LWJGL on the class path)
                if (!String.valueOf(x.getMessage()).startsWith("org/lwjgl/")) throw x;
                left++;
            }
        }
        entrypoints = mod.size();
        TestWorld.fresh(new BlockPos(8, 80, 8));
        commands = new TestCommands(mc);
        ClientCommandRegistrationCallback.EVENT.invoker().register(commands.dispatcher, null);
        return commands;
    }

    static List<String> names() { return start().dispatcher.getRoot().getChild("mcbc").getChildren().stream().map(n -> n.getName()).toList(); }

    static Properties settings() throws java.io.IOException {
        Properties p = new Properties();
        try (var r = Files.newBufferedReader(FabricLoader.getInstance().getConfigDir().resolve("mcb-client.properties"))) { p.load(r); }
        return p;
    }

    @Test void theBuilderIsThere() throws Exception {
        assertTrue(names().containsAll(BUILDER), names().toString());
        assertTrue(settings().containsKey("autoFill"));
        assertTrue(Files.exists(Path.of("logs/mcb-client.log")) || Files.exists(FabricLoader.getInstance().getGameDir().resolve("logs/mcb-client.log")));
        Driver.preTick(Minecraft.getInstance());
        assertEquals(0, commands.run("mcbc stop"));
        assertEquals("[MCB] no build is running", commands.refused.removeLast());
    }

    /** Built without anything else (its only entrypoint is its own): nothing in the hooks, no other command, no other setting. */
    @Test void aloneItHasNothingInItsHooks() throws Exception {
        start();
        if (entrypoints > 1) return;
        assertEquals(List.of(), List.of(Hooks.TICK, Hooks.EVENTS, Hooks.CONFIG_LOADED, Hooks.MOUSE, Hooks.HOLDERS, Hooks.OTHERS).stream().flatMap(List::stream).toList());
        assertEquals(BUILDER.size(), names().size(), names().toString());
        assertEquals(14, settings().size(), settings().toString());
    }
}
