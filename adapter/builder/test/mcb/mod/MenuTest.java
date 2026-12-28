package mcb.mod;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.brigadier.CommandDispatcher;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** /mcb menu: one line to click for each schematic. */
@SuppressWarnings({"removal", "deprecation"})
class MenuTest {
    static final sun.misc.Unsafe U;
    static {
        try {
            Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            U = (sun.misc.Unsafe) f.get(null);
        } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    /** It only knows its folder. */
    static final class Server extends net.minecraft.server.dedicated.DedicatedServer {
        Path dir;
        private Server() { super(null, null, null, null, null, null, null, null, null, null); }
        @Override public Path getServerDirectory() { return dir; }
    }

    @TempDir Path dir;
    final List<Component> said = new ArrayList<>();

    private Server server() throws ReflectiveOperationException {
        Server s = (Server) U.allocateInstance(Server.class);
        s.dir = dir;
        return s;
    }

    private void command(MinecraftServer s, String line) throws Exception {
        CommandSource out = new CommandSource() {
            @Override public void sendSystemMessage(Component m) { said.add(m); }
            @Override public boolean acceptsSuccess() { return true; }
            @Override public boolean acceptsFailure() { return true; }
            @Override public boolean shouldInformAdmins() { return false; }
        };
        CommandDispatcher<CommandSourceStack> d = new CommandDispatcher<>();
        McbCommands.register(d);
        d.execute(line, new CommandSourceStack(out, Vec3.ZERO, Vec2.ZERO, null, PermissionSet.ALL_PERMISSIONS, "me", Component.literal("me"), s, null));
    }

    /** Two files that differ only in their extension: each line of the menu starts its own. */
    @Test void theMenuTellsEqualStemsApart() throws Exception {
        Files.createDirectories(dir.resolve("schematics"));
        for (String n : List.of("house.schem", "house.litematic", "my hut.schem")) Files.writeString(dir.resolve("schematics").resolve(n), "");
        command(server(), "mcb menu");
        List<String> lines = new ArrayList<>(), clicks = new ArrayList<>();
        for (Component m : said.subList(1, said.size())) {
            lines.add(m.getString().trim());
            clicks.add(((net.minecraft.network.chat.ClickEvent.RunCommand) m.getStyle().getClickEvent()).command());
        }
        assertEquals(List.of("[build] house.litematic", "[build] house.schem", "[build] my hut"), lines);
        assertEquals(List.of("/mcb human house.litematic", "/mcb human house.schem", "/mcb human \"my hut.schem\""), clicks);
    }
}
