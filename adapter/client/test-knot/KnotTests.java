import java.io.PrintWriter;
import java.nio.file.Path;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/**
 * Runs JUnit tests on the client's classes as the game loads them: through Fabric Loader's class loader, with every
 * mixin applied (this mod's, Baritone's, Fabric API's), but without a window, a world or a server. Started by
 * tools/test-client.sh: {@code java ... KnotTests <game dir> <test class>...}
 */
public final class KnotTests {
    private KnotTests() { }

    public static void main(String[] a) throws Exception {
        ClassLoader game = new Knot(EnvType.CLIENT).init(new String[]{"--gameDir", Path.of(a[0]).toAbsolutePath().toString(), "--accessToken", "0", "--version", "test"});
        Thread.currentThread().setContextClassLoader(game);
        Class.forName("net.minecraft.SharedConstants", true, game).getMethod("tryDetectVersion").invoke(null);
        Class.forName("net.minecraft.server.Bootstrap", true, game).getMethod("bootStrap").invoke(null);
        // (Fabric API puts the freeze off until the mods have registered their things: the game's main does it then)
        var freeze = Class.forName("net.minecraft.core.registries.BuiltInRegistries", true, game).getDeclaredMethod("freeze");
        freeze.setAccessible(true);
        freeze.invoke(null);
        // (the client's own switch defaults, as the mod declares them at its start; not for the tests that start the mod)
        if (!a[1].endsWith("EntrypointTest")) Class.forName("mcb.bot.Sw", true, game).getMethod("clientWorld").invoke(null);
        var req = LauncherDiscoveryRequestBuilder.request();
        for (int i = 1; i < a.length; i++) req.selectors(selectClass(Class.forName(a[i], false, game)));
        var sum = new SummaryGeneratingListener();
        LauncherFactory.create().execute(req.build(), sum);
        var s = sum.getSummary();
        PrintWriter w = new PrintWriter(System.out);
        s.printFailuresTo(w, 12);
        w.println("client tests: " + s.getTestsSucceededCount() + " passed, " + s.getTestsFailedCount() + " failed");
        w.flush();
        System.exit(s.getTestsFailedCount() == 0 && s.getTotalFailureCount() == 0 && s.getTestsSucceededCount() > 0 ? 0 : 1);
    }
}
