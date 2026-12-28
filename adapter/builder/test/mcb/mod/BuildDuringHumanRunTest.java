package mcb.mod;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.brigadier.CommandDispatcher;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** /mcb build while a player's own run is open. */
@SuppressWarnings({"removal", "deprecation"})
class BuildDuringHumanRunTest {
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

    @AfterEach void end() { HumanRun.current = null; }

    private static HumanRun human(MinecraftServer s) throws ReflectiveOperationException {
        Constructor<?> k = HumanRun.class.getDeclaredConstructors()[0];
        k.setAccessible(true);
        return (HumanRun) k.newInstance(s, null, null, "me", 0L, null);
    }

    /** The bot must not build while a player's run is open: the run would judge the bot's blocks as the player's. */
    @Test void noBuildDuringAHumanRun() throws Exception {
        Server s = server();
        HumanRun.current = human(s);
        command(s, "mcb build hut");
        assertEquals(1, said.size());
        assertTrue(said.get(0).getString().contains("/mcb done first"), said.get(0).getString());
    }

    /** A run of a world that was left does not stand in the way. */
    @Test void aRunOfAnotherWorldDoesNotCount() throws Exception {
        HumanRun.current = human(server());
        command(server(), "mcb build hut");
        assertTrue(said.get(0).getString().contains("no schematic hut"), said.get(0).getString());
    }
}
