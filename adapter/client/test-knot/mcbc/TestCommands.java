package mcbc;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** The client's command line for the tests: what the mod's commands answer goes to {@link #said} and {@link #refused}. */
public final class TestCommands {
    public final CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
    public final List<String> said = new ArrayList<>(), refused = new ArrayList<>();
    private final FabricClientCommandSource source;

    public TestCommands(Minecraft mc) {
        source = (FabricClientCommandSource) Proxy.newProxyInstance(TestCommands.class.getClassLoader(), new Class<?>[] {FabricClientCommandSource.class}, (o, m, a) -> switch (m.getName()) {
            case "getClient" -> mc;
            case "getPlayer" -> mc.player;
            case "getLevel" -> mc.level;
            case "sendFeedback" -> { said.add(((Component) a[0]).getString()); yield null; }
            case "sendError" -> { refused.add(((Component) a[0]).getString()); yield null; }
            case "toString" -> "test";
            default -> throw new UnsupportedOperationException(m.toString());
        });
    }

    /** With the builder's own commands. */
    public static TestCommands builder(Minecraft mc) {
        TestCommands t = new TestCommands(mc);
        try {
            var m = McbcMod.class.getDeclaredMethod("register", CommandDispatcher.class);
            m.setAccessible(true);
            m.invoke(null, t.dispatcher);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        return t;
    }

    /** Runs a line (without the slash); its result, 0 = refused. */
    public int run(String line) {
        try { return dispatcher.execute(line, source); } catch (CommandSyntaxException e) { throw new IllegalArgumentException(line, e); }
    }
}
