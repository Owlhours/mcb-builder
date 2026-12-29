package mcb.bot;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Map;
import mcb.build.LeftOutTest;
import mcb.build.Site;
import mcb.build.Target;
import mcb.game.Client;
import mcb.game.Vec3;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The box clearing breaks the block from the third stand too, not only from the first two. */
class ClearLastStandTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    @Test void breaksFromTheLastStand() {
        Target t = LeftOutTest.wall(new int[] {STONE});
        Site site = new Site(t, 3, 0, 0, Map.of(I_MOSS, 64));
        Site.Stock here = new Site.Stock(I_AIR, 0, 0, 0, 0, 0);
        here.px = here.pz = 0.5;
        site.stock.add(here);
        Grid g = new Grid(3, 0, 0, t.sx, t.sy, t.sz, new char[] {(char) STONE}, -4, -6, 16, 13, 8, GRASS, true);
        g.cur[g.idx(3, 0, 0)] = (char) DIRT;
        Builder[] b = new Builder[1];
        Client still = LeftOutBuilderTest.standing(new long[1]);
        Client c = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] {Client.class}, (p, m, a) -> {
            switch (m.getName()) {
                // (no block in reach from the eye until three stands were looked for)
                case "eye": return new Vec3(0.5, b[0] != null && b[0].plans >= 3 ? 1.62 : 30, 0.5);
                case "forceHit": return null;
                case "clickAttack": g.set(3, 0, 0, 0); return null;
                default:
            }
            if (m.isDefault()) return InvocationHandler.invokeDefault(p, m, a);
            try { return m.invoke(still, a); } catch (InvocationTargetException e) { throw e.getCause(); }
        });
        b[0] = new Builder(c, g, site, new LeftOutBuilderTest.AnyClick(), Rules.client(48));
        assertTrue(b[0].clearCell(g.idx(3, 0, 0)), "cleared");
        assertEquals(3, b[0].plans, "stands looked for");
    }
}
