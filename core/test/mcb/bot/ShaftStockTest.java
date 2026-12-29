package mcb.bot;

import static mcb.build.SimplePalette.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Map;
import mcb.build.LeftOutTest;
import mcb.build.Site;
import mcb.build.Target;
import mcb.game.Client;
import mcb.game.Stack;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A shaft to a hole asks for the hole's block once: often just one is left. */
class ShaftStockTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    /** Is there enough for a hole that wants glass, under a block, with {@code glass} in the inventory? */
    static boolean enough(int above, int aboveWanted, int glass) {
        Target t = LeftOutTest.wall(new int[] {GLASS}, new int[] {STONE});
        Site site = new Site(t, 3, 0, 0, Map.of(I_MOSS, 64));
        Site.Stock here = new Site.Stock(I_AIR, 0, 0, 0, 0, 0);
        here.px = here.pz = 0.5;
        site.stock.add(here);
        Grid g = new Grid(3, 0, 0, t.sx, t.sy, t.sz, new char[] {(char) GLASS, (char) aboveWanted}, -4, -6, 16, 13, 8, GRASS, true);
        g.cur[g.idx(3, 1, 0)] = (char) above;
        Client still = LeftOutBuilderTest.standing(new long[1]);
        Client c = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] {Client.class}, (p, m, a) -> {
            switch (m.getName()) {
                case "inventorySlot": return (int) a[0] == 0 && glass > 0 ? new Stack(I_GLASS, glass) : new Stack(I_AIR, 0);
                default:
            }
            if (m.isDefault()) return InvocationHandler.invokeDefault(p, m, a);
            try { return m.invoke(still, a); } catch (InvocationTargetException e) { throw e.getCause(); }
        });
        return new Builder(c, g, site, new LeftOutBuilderTest.AnyClick(), Rules.client(48)).enoughFor(g.idx(3, 0, 0), new int[] {g.idx(3, 1, 0)});
    }

    @Test void oneForTheHoleWillDo() {
        assertEquals(true, enough(DIRT, AIR, 1), "through a block that is none of the build's");
        assertEquals(false, enough(DIRT, AIR, 0));
    }

    @Test void aSpareForTheKindsTakenOut() {
        assertEquals(false, enough(GLASS, GLASS, 2), "one to put back, one for the hole, no spare");
        assertEquals(true, enough(GLASS, GLASS, 3));
    }
}
