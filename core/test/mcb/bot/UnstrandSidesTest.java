package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.SimplePalette;
import mcb.build.Target;
import mcb.game.Client;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Out of a water source by a side step: all four sides are tried, not only north and south. */
class UnstrandSidesTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    @Test void triesEastAndWestToo() {
        Target t = LeftOutTest.wall(new int[] {SimplePalette.STONE});
        char[] now = {(char) SimplePalette.STONE};
        Builder made = LeftOutBuilderTest.builder(LeftOut.of(t, now, it -> false, LeftOutTest.SURVIVAL), now, new long[1]);
        // the bot's own cell is a source, stone to the north and south, open to the west and east
        Grid g = made.g;
        g.cur[g.idx(0, 0, 0)] = (char) SimplePalette.WATER;
        for (int z = -1; z <= 1; z += 2) for (int y = 0; y < 2; y++) g.cur[g.idx(0, y, z)] = (char) SimplePalette.STONE;
        List<Float> yaws = new ArrayList<>();
        Client still = LeftOutBuilderTest.standing(new long[1]);
        Client c = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] {Client.class}, (p, m, a) -> {
            if (m.getName().equals("look") && (float) a[1] == 30f) yaws.add((float) a[0]);
            return m.invoke(still, a);
        });
        Builder b = new Builder(c, g, made.site, new LeftOutBuilderTest.AnyClick(), Rules.client(48));
        b.unstrand();
        assertTrue(yaws.stream().anyMatch(y -> Math.abs(Math.abs(y) - 90) < 1), "a step to the west or east: " + yaws);
    }
}
