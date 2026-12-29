package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import mcb.build.SimplePalette;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** A side catch steers with the forward key; once the bot has landed the key is let go. */
class CatchSideKeysTest {
    @BeforeAll static void tables() { SimplePalette.install(); }

    static final class Keys extends OwnToolsTest.Inv {
        boolean forward = true, sneak = true;   // as the side catch's last tick may leave them
        @Override public void keys(boolean f, boolean b, boolean l, boolean r, boolean j, boolean s, boolean sp) { forward = f; sneak = s; }
        @Override public void sneak(boolean s) { sneak = s; }
    }

    static void on(Body b, String field) throws Exception { Field f = Body.class.getDeclaredField(field); f.setAccessible(true); f.setBoolean(b, true); }

    @Test void theForwardKeyIsLetGoOnLanding() throws Exception {
        Keys c = new Keys();
        Body b = OwnToolsTest.body(c);
        on(b, "catchOn"); on(b, "catchSideOn");
        Method after = Body.class.getDeclaredMethod("catchAfter", float.class, float.class);
        after.setAccessible(true);
        after.invoke(b, 20f, 20f);   // (the bot stands on the ground)
        assertFalse(c.forward, "forward still held");
        assertFalse(c.sneak, "sneak still held");
    }
}
