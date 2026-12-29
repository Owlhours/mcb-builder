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
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.Client;
import mcb.game.Hit;
import mcb.game.Oracle;
import mcb.game.Stack;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** MCB_TILL: soil whose top is above the eye is tilled from a stand found for the hoe, as MCB_TOOLWORK does it. */
class TillStandTest {
    static final int SOIL = PLANKS, HOE = I_TORCH;   // (stand for farmland and a hoe, which the palette lacks)
    private static boolean[] tillT, tillW;

    @BeforeAll static void tables() {
        LeftOutTest.tables();
        tillT = Builder.tillT; tillW = Builder.tillW;
        Builder.tillT = new boolean[StateInfo.N]; Builder.tillW = new boolean[StateInfo.N];
        Builder.tillT[SOIL] = true; Builder.tillW[DIRT] = true;
    }
    @AfterAll static void restore() { Builder.tillT = tillT; Builder.tillW = tillW; LeftOutTest.restore(); }

    @Test void soilOneLevelUpIsTilledFromTheGround() {
        Target t = LeftOutTest.wall(new int[] {STONE}, new int[] {SOIL});
        Site site = new Site(t, 3, 0, 0, Map.of(I_MOSS, 64));
        Site.Stock here = new Site.Stock(I_AIR, 0, 0, 0, 0, 0);
        here.px = here.pz = 0.5;
        site.stock.add(here);
        Grid g = new Grid(3, 0, 0, t.sx, t.sy, t.sz, new char[] {(char) STONE, (char) SOIL}, -4, -6, 16, 13, 8, GRASS, true);
        g.cur[g.idx(3, 0, 0)] = (char) STONE; g.cur[g.idx(3, 1, 0)] = (char) DIRT;
        Client still = LeftOutBuilderTest.standing(new long[1]);
        Hit[] clicked = new Hit[1];
        Client c = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] {Client.class}, (p, m, a) -> {
            switch (m.getName()) {
                case "inventorySlot": if ((int) a[0] == 2) return new Stack(HOE, 1); break;
                case "forceHit": clicked[0] = (Hit) a[0]; return null;
                case "clickUse": if (clicked[0] != null) g.set(clicked[0].x, clicked[0].y, clicked[0].z, SOIL); return null;
                default:
            }
            if (m.isDefault()) return InvocationHandler.invokeDefault(p, m, a);
            try { return m.invoke(still, a); } catch (InvocationTargetException e) { throw e.getCause(); }
        });
        Oracle hoe = new Oracle() {
            public Hit pick(Client k, float yaw, float pitch) { return null; }
            public int predict(int item, Hit hit, float yaw, float pitch, boolean sneak) { return 0; }
            public boolean survivesWithout(int x, int y, int z, int gx, int gy, int gz) { return true; }
            public boolean floats(int s) { return true; }
            public char[] table(int item) { return new char[TABLE_SIZE]; }
            @Override public int predictUse(int item, Hit hit) { return item == HOE && hit.face != Hit.DOWN && g.get(hit.x, hit.y, hit.z) == DIRT ? SOIL : 0; }
        };
        Builder b = new Builder(c, g, site, hoe, Rules.client(48));
        b.tools = new int[] {I_AIR, I_AIR, I_AIR, HOE, I_AIR};
        assertTrue(b.till(3, 1, 0), "tilled");
        assertEquals(SOIL, g.get(3, 1, 0));
    }
}
