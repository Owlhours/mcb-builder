package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.SimplePalette;
import mcb.build.Target;
import mcb.game.Client;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** (82.1) A builder with nightOff (the survival runner's, fetching dropped items) knows no night and no thunder, so no hut night. */
class NightOffTest {
    @BeforeAll static void tables() { LeftOutTest.tables(); }
    @AfterAll static void restore() { LeftOutTest.restore(); }

    static Builder at(long time, boolean thunder) {
        Client still = LeftOutBuilderTest.standing(new long[1]);
        Client c = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] {Client.class}, (p, m, a) ->
            m.getName().equals("dayTime") ? (Object) time : m.getName().equals("thunder") ? (Object) thunder : m.invoke(still, a));
        Target t = LeftOutTest.wall(new int[] {SimplePalette.STONE, SimplePalette.STONE}, new int[] {SimplePalette.AIR, SimplePalette.AIR});
        Builder like = LeftOutBuilderTest.builder(LeftOut.of(t, new char[4], it -> false, LeftOutTest.SURVIVAL), new char[4], new long[1]);
        return new Builder(c, like.g, like.site, new LeftOutBuilderTest.AnyClick(), Rules.client(48));
    }

    @Test void nightAndThunderCountAsEver() {
        assertTrue(at(13000, false).night());
        assertTrue(at(1000, true).night());
        assertFalse(at(1000, false).night());
    }

    @Test void noNightWhileItFetchesItsItems() {
        Builder night = at(13000, false), storm = at(1000, true);
        night.nightOff = storm.nightOff = true;
        assertFalse(night.night());
        assertFalse(storm.night());
    }
}
