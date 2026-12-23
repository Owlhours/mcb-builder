package mcbc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.world.level.storage.LevelStorageSource;

/** One vanilla server with a flat world for the tests that need the game's data (tags, recipes, loot tables) or a level. Not ticking: the test's thread is the server's. */
public final class TestServer {
    private TestServer() { }

    private static GameTestServer server;

    public static synchronized GameTestServer get() {
        if (server != null) return server;
        try {
            Path dir = Files.createTempDirectory("mcbc-test");
            LevelStorageSource.LevelStorageAccess access = LevelStorageSource.createDefault(dir).createAccess("t");
            PackRepository packs = ServerPacksSource.createPackRepository(access);
            packs.reload();
            GameTestServer s = GameTestServer.create(Thread.currentThread(), access, packs, Optional.empty(), false, 1);
            var init = GameTestServer.class.getDeclaredMethod("initServer");
            init.setAccessible(true);
            init.invoke(s);
            return server = s;
        } catch (Exception e) {
            throw new IllegalStateException("no test server", e);
        }
    }

    public static ServerLevel level() { return get().overworld(); }
}
