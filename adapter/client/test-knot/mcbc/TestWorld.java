package mcbc;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.InputConstants;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.multiplayer.chat.ChatAbilities;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * {@link TestClient}'s client with a player in a world: the level shows the test server's blocks (put them with
 * {@link #put}), the player is a real LocalPlayer (real inventory, health, position) that nothing moves, no key is
 * bound, no screen is open. Baritone runs on it, but is never ticked: it takes orders and goes nowhere. One for all
 * tests, since Baritone keeps the client it was first made for; {@link #fresh} puts everything back.
 */
public final class TestWorld {
    private TestWorld() { }

    /** The player: what it is told goes to {@link #told}; a menu closes without a packet. */
    public static final class Player extends LocalPlayer {
        public final List<String> told = new ArrayList<>();
        public boolean underWater;
        public int air = 300;

        Player(Minecraft mc, ClientLevel level, ClientPacketListener net) { super(mc, level, net, null, null, Input.EMPTY, false, ChatAbilities.NO_RESTRICTIONS); }

        @Override public void sendSystemMessage(Component c) { told.add(c.getString()); }

        @Override public void closeContainer() { containerMenu = inventoryMenu; }

        @Override public boolean isUnderWater() { return underWater; }

        @Override public int getAirSupply() { return air; }

        @Override public GameType gameMode() { return GameType.SURVIVAL; }
    }

    private static final class ServerChunks extends ClientChunkCache {
        private ServerChunks() { super(null, 0); }

        @Override public LevelChunk getChunk(int x, int z, ChunkStatus s, boolean load) {
            LevelChunk there = TestServer.level().getChunkSource().getChunkNow(x, z);
            return there != null || !load ? there : TestServer.level().getChunk(x, z);
        }
    }

    private static Minecraft mc;

    /** The client, its player standing at {@code feet} with nothing, on a 9 x 9 floor of stone; air round it. */
    public static Minecraft fresh(BlockPos feet) {
        if (mc == null) {
            mc = TestClient.install(true);
            TestClient.set(mc, "pendingRunnables", new java.util.concurrent.ConcurrentLinkedQueue<Runnable>());   // (never run)
            try { TestClient.set(mc, "gameDirectory", Files.createTempDirectory("mcbc-client").toFile()); } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        }
        TestClient.set(Minecraft.class, null, "instance", mc);
        ClientLevel level = level();
        TestClient.set(mc, "level", level);
        ClientPacketListener net = (ClientPacketListener) get(level, "connection");
        TestClient.set(mc, "gui", TestClient.blank(Gui.class));
        Options o = TestClient.blank(Options.class);
        for (String k : new String[] {"keyUp", "keyDown", "keyLeft", "keyRight", "keyJump", "keyShift", "keyAttack", "keyUse", "keyInventory"})
            TestClient.set(o, k, new KeyMapping("test." + k, InputConstants.UNKNOWN.getValue(), KeyMapping.Category.MISC));
        TestClient.set(mc, "options", o);
        MultiPlayerGameMode gm = new MultiPlayerGameMode(mc, net);
        TestClient.set(gm, "localPlayerMode", GameType.SURVIVAL);
        TestClient.set(mc, "gameMode", gm);
        Player p = new Player(mc, level, net);
        TestClient.set(mc, "player", p);
        p.setPos(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
        p.setOnGround(true);
        for (BlockPos q : BlockPos.betweenClosed(feet.offset(-12, -6, -12), feet.offset(12, 8, 12))) put(q, Blocks.AIR.defaultBlockState());
        for (BlockPos q : BlockPos.betweenClosed(feet.offset(-4, -1, -4), feet.offset(4, -1, 4))) put(q, Blocks.STONE.defaultBlockState());
        return mc;
    }

    public static Player player() { return (Player) mc.player; }

    /** A client level of its own (another world, as far as the client can tell) that shows the test server's blocks. */
    public static ClientLevel level() {
        ClientLevel level = TestClient.blank(ClientLevel.class);
        TestClient.copy(Level.class, TestServer.level(), level);
        TestClient.set(level, "isClientSide", true);
        ClientPacketListener net = TestClient.blank(ClientPacketListener.class);
        TestClient.set(net, "enabledFeatures", TestServer.get().getWorldData().enabledFeatures());
        TestClient.set(net, "localGameProfile", new GameProfile(new UUID(1, 2), "tester"));
        TestClient.set(net, "playerInfoMap", new HashMap<>());
        TestClient.set(net, "fuelValues", TestServer.get().fuelValues());
        TestClient.set(level, "connection", net);
        TestClient.set(level, "clientLevelData", TestClient.blank(ClientLevel.ClientLevelData.class));   // (the game time: 0)
        TestClient.set(level, "minecraft", mc);
        TestClient.set(level, "chunkSource", TestClient.blank(ServerChunks.class));
        return level;
    }

    public static void put(BlockPos p, BlockState s) { TestServer.level().setBlock(p, s, 2 | 16); }

    // ---- private things of the code under test

    public static Object get(Object o, String field) {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass())
            for (Field f : c.getDeclaredFields()) if (f.getName().equals(field)) {
                f.setAccessible(true);
                try { return f.get(o); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
            }
        throw new IllegalArgumentException("no field " + field + " in " + o.getClass());
    }

    /** A new {@code className} by its only constructor with this many arguments. */
    public static Object make(String className, Object... args) {
        try {
            for (Constructor<?> c : Class.forName(className).getDeclaredConstructors()) {
                if (c.getParameterCount() != args.length || c.isSynthetic()) continue;
                c.setAccessible(true);
                return c.newInstance(args);
            }
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        throw new IllegalArgumentException("no such constructor in " + className);
    }

    /** Calls a private method (the only one of that name with this many arguments). */
    public static Object call(Object o, String method, Object... args) {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass())
            for (var m : c.getDeclaredMethods()) if (m.getName().equals(method) && m.getParameterCount() == args.length) {
                m.setAccessible(true);
                try { return m.invoke(o, args); } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            }
        throw new IllegalArgumentException("no method " + method + " in " + o.getClass());
    }
}
