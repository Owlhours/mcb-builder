package mcb.mod;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.server.MinecraftServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Singleplayer: a world is left with a build or a human run in it, and another (or the same) is opened, with a server of its own. */
@SuppressWarnings({"removal", "deprecation"})
class OtherWorldTest {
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

    /** A server that is not running: it only knows its folder and its clock. */
    static final class Server extends net.minecraft.server.dedicated.DedicatedServer {
        Path dir;
        int tick;
        private Server() { super(null, null, null, null, null, null, null, null, null, null); }
        @Override public Path getServerDirectory() { return dir; }
        @Override public int getTickCount() { return tick; }
    }

    static void set(Object o, String f, Object v) throws ReflectiveOperationException {
        Field k = o.getClass().getDeclaredField(f);
        U.putObject(o, U.objectFieldOffset(k), v);
    }

    @TempDir Path dir;

    private Server server() throws ReflectiveOperationException {
        Server s = (Server) U.allocateInstance(Server.class);
        s.dir = dir;
        return s;
    }

    /** A build of this server's world, without a level: judging it would fail here (in the game it waits for ever). */
    private static Job job(MinecraftServer s) throws ReflectiveOperationException {
        Job j = (Job) U.allocateInstance(Job.class);
        set(j, "server", s);
        set(j, "name", "hut.schem");
        set(j, "target", U.allocateInstance(mcb.build.Target.class));
        return j;
    }

    private static HumanRun human(MinecraftServer s) throws ReflectiveOperationException {
        Constructor<?> k = HumanRun.class.getDeclaredConstructors()[0];
        k.setAccessible(true);
        return (HumanRun) k.newInstance(s, null, job(s), "me", 0L, null);
    }

    @AfterEach void end() { Job.current = Job.queued = Job.last = null; HumanRun.current = null; }

    @Test void theNewWorldKnowsNoneOfThem() throws Exception {
        Server old = server();
        old.tick = 2400;
        Job.current = Job.queued = Job.last = job(old);
        HumanRun.current = human(old);
        HumanRun.leaveOtherWorlds(server());
        assertNull(Job.current);
        assertNull(Job.queued);
        assertNull(Job.last);
        assertNull(HumanRun.current);
        List<String> rows = Files.readAllLines(dir.resolve("mcb-human-results.tsv"));
        assertEquals(2, rows.size());
        String[] c = rows.get(1).split("\t", -1);
        assertEquals(rows.get(0).split("\t").length, c.length);
        assertEquals(List.of("hut.schem", "me", "GAVEUP", "2400", "2.0"), List.of(c).subList(1, 6));
        assertEquals(List.of("", "", "", ""), List.of(c).subList(7, 11));
    }

    @Test void theSameWorldKeepsThem() throws Exception {
        Server s = server();
        Job j = job(s);
        HumanRun h = human(s);
        Job.current = Job.queued = Job.last = j;
        HumanRun.current = h;
        HumanRun.leaveOtherWorlds(s);
        assertSame(j, Job.current);
        assertSame(j, Job.queued);
        assertSame(j, Job.last);
        assertSame(h, HumanRun.current);
        assertFalse(Files.exists(dir.resolve("mcb-human-results.tsv")));
    }
}
