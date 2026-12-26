package mcbc;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.RegistryLayer;
import net.minecraft.world.level.Level;

/**
 * A client in name only for the tests: a Minecraft object made without its constructor (no window), in a singleplayer
 * world whose server is {@link TestServer}'s. Only the fields set here (and by the tests) hold anything.
 */
public final class TestClient {
    private TestClient() { }

    private static final sun.misc.Unsafe U;
    static {
        try {
            Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            U = (sun.misc.Unsafe) f.get(null);
        } catch (ReflectiveOperationException e) { throw new ExceptionInInitializerError(e); }
    }

    /** The client, connected to its own server ({@code singleplayer}) or to somebody else's. Also Minecraft.getInstance(). */
    public static Minecraft install(boolean singleplayer) {
        Minecraft mc = blank(Minecraft.class);
        set(mc, "gameDirectory", new java.io.File("."));   // (Baritone reads its settings file there)
        set(mc, "pendingRunnables", new java.util.concurrent.ConcurrentLinkedQueue<Runnable>());   // (and says in the chat that there is none)
        MinecraftServer server = TestServer.get();
        ClientPacketListener net = blank(ClientPacketListener.class);
        set(net, "enabledFeatures", server.getWorldData().enabledFeatures());
        ClientLevel level = blank(ClientLevel.class);
        set(level, "connection", net);
        set(level, "dimension", Level.OVERWORLD);
        set(level, "clientLevelData", blank(ClientLevel.ClientLevelData.class));   // (the game time: 0)
        // (a client is not told the loot tables: its registries are the server's without the reloadable layer)
        set(level, "registryAccess", server.registries().getAccessForLoading(RegistryLayer.RELOADABLE));
        set(mc, "level", level);
        set(mc, "gameDirectory", new java.io.File("."));   // (Baritone reads its settings there)
        set(mc, "pendingRunnables", new java.util.concurrent.ConcurrentLinkedQueue<Runnable>());   // (and has something to say)
        if (singleplayer) {
            IntegratedServer own = blank(IntegratedServer.class);
            copy(MinecraftServer.class, server, own);
            set(mc, "singleplayerServer", own);
        }
        set(Minecraft.class, null, "instance", mc);
        return mc;
    }

    /** An object of the class with nothing in it (its constructor is not run). */
    @SuppressWarnings("unchecked")
    public static <T> T blank(Class<T> c) {
        try { return (T) U.allocateInstance(c); } catch (InstantiationException e) { throw new IllegalStateException(e); }
    }

    public static void set(Object o, String field, Object v) {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass())
            for (Field f : c.getDeclaredFields()) if (f.getName().equals(field)) { set(c, o, field, v); return; }
        throw new IllegalArgumentException("no field " + field + " in " + o.getClass());
    }

    /** What an object's field holds, private too. */
    public static Object get(Object o, String field) {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass())
            for (Field f : c.getDeclaredFields()) if (f.getName().equals(field)) {
                f.setAccessible(true);
                try { return f.get(o); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
            }
        throw new IllegalArgumentException("no field " + field + " in " + o.getClass());
    }

    /** Sets a field, private, final or static ({@code o} null) too. */
    public static void set(Class<?> c, Object o, String field, Object v) {
        try { set(c, o, c.getDeclaredField(field), v); } catch (NoSuchFieldException e) { throw new IllegalArgumentException(e); }
    }

    /** The same for a field found by its type (Baritone's fields share their names). */
    public static void set(Class<?> c, Object o, Field f, Object v) {
        boolean st = Modifier.isStatic(f.getModifiers());
        Object base = st ? U.staticFieldBase(f) : o;
        long at = st ? U.staticFieldOffset(f) : U.objectFieldOffset(f);
        Class<?> t = f.getType();
        if (t == int.class) U.putInt(base, at, (Integer) v);
        else if (t == boolean.class) U.putBoolean(base, at, (Boolean) v);
        else if (t == double.class) U.putDouble(base, at, (Double) v);
        else if (t == float.class) U.putFloat(base, at, (Float) v);
        else if (t == long.class) U.putLong(base, at, (Long) v);
        else U.putObject(base, at, v);
    }

    /** Every field of {@code c} and what it extends (a server's task queue is its superclass's). */
    static void copy(Class<?> c, Object from, Object to) {
        if (c.getSuperclass() != null) copy(c.getSuperclass(), from, to);
        for (Field f : c.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            try { set(c, to, f, f.get(from)); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
        }
    }
}
