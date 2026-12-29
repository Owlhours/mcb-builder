package mcb.bot;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Map;
import mcb.build.LeftOutTest;
import mcb.build.Site;
import mcb.build.Target;
import mcb.game.Client;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A creeper the bot went out to and that never came (in a cave under the site) does not send it out again after the next block. */
class NoShowCreeperTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    static final double[] CREEPER = {77, mcb.game.MobKind.CREEPER, -9.5, -4, 0.5, 0.6, 1.7, 0};

    /** The bot stands where it would go to meet the creeper, west of the box. */
    static Builder builder() {
        Target t = LeftOutTest.wall(new int[] {STONE});
        Site site = new Site(t, 3, 0, 0, Map.of(I_MOSS, 64));
        Site.Stock here = new Site.Stock(I_AIR, 0, 0, 0, 0, 0);
        here.px = here.pz = 0.5;
        site.stock.add(here);
        Grid g = new Grid(3, 0, 0, t.sx, t.sy, t.sz, new char[] {(char) STONE}, -4, -6, 16, 13, 8, GRASS, true);
        Client still = LeftOutBuilderTest.standing(new long[1]);
        Client c = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] {Client.class}, (p, m, a) -> {
            switch (m.getName()) {
                case "x": return -1.5;
                case "eye": return new mcb.game.Vec3(-1.5, 1.62, 0.5);
                case "hostiles": return CREEPER.clone();
                default:
            }
            if (m.isDefault()) return InvocationHandler.invokeDefault(p, m, a);
            try { return m.invoke(still, a); } catch (InvocationTargetException e) { throw e.getCause(); }
        });
        Builder b = new Builder(c, g, site, new LeftOutBuilderTest.AnyClick(), Rules.client(48));
        b.meetCreepers = true;
        return b;
    }

    @Test void leftAloneLongerEachTime() {
        Builder b = builder();
        assertFalse(b.waitedInVain(CREEPER, 0));
        assertEquals(1200, b.leaveAlone(77));
        assertTrue(b.waitedInVain(CREEPER, 0));
        b.ticks += 1200;
        assertFalse(b.waitedInVain(CREEPER, 0), "its time is over");
        assertEquals(2400, b.leaveAlone(77));
    }

    /** (needs MCB_FIGHT=1 in the environment: the switch is read once, at the start) */
    @Test void notOutAgainAfterTheWait() {
        assumeTrue(Builder.FIGHT);
        Builder b = builder();
        assertTrue(b.comeAway());
        b.meetCreeper();
        assertTrue(b.ticks >= 200, "it waited");
        assertFalse(b.comeAway(), "and goes on building");
        b.ticks += 1200;
        assertTrue(b.comeAway(), "later it looks again");
    }
}
