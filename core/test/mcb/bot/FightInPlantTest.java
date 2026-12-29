package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import mcb.build.LeftOut;
import mcb.build.LeftOutTest;
import mcb.build.SimplePalette;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.game.Client;
import mcb.game.MobKind;
import mcb.game.Vec3;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** (MCB_FIGHTMISS) The bot stands in tall grass with a mob before it: the game's pick stops at the plant round its eye, and every blow is dropped. */
class FightInPlantTest {
    /** (the palette has no plant: a cube stands in for the tall grass) */
    static final int PLANT = SimplePalette.PLANKS;
    static String was;
    @BeforeAll static void tables() { LeftOutTest.tables(); was = StateInfo.blockName[PLANT]; StateInfo.blockName[PLANT] = "tall_grass"; }
    @AfterAll static void restore() { StateInfo.blockName[PLANT] = was; LeftOutTest.restore(); }

    int ticks, struck, misses, cut;

    /** A fight with a zombie two blocks away that stays there until it is hit. {@code stuck}: the plant does not break. */
    Builder fight(boolean on, boolean stuck) {
        Target t = LeftOutTest.wall(new int[] {SimplePalette.STONE});
        Builder like = LeftOutBuilderTest.builder(LeftOut.of(t, new char[1], it -> false, LeftOutTest.SURVIVAL), new char[1], new long[1]);
        Grid g = like.g;
        int eye = g.idx(0, 1, 0);
        Client still = LeftOutBuilderTest.standing(new long[1]);
        float[] view = new float[2];
        boolean[] asked = new boolean[2];
        Client player = (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[] {Client.class}, (p, m, a) -> {
            switch (m.getName()) {
                case "blockAt": return (int) a[1] >= 0 && g.in((int) a[0], (int) a[1], (int) a[2]) ? (int) g.cur[g.idx((int) a[0], (int) a[1], (int) a[2])] : m.invoke(still, a);
                case "look": view[0] = (float) a[0]; view[1] = (float) a[1]; return null;
                case "yaw": return view[0];
                case "pitch": return view[1];
                case "eye": return new Vec3(0.5, 1.62, 0.5);
                case "hostiles": return struck > 0 ? new double[0] : new double[] {7, MobKind.ZOMBIE, 0.5, 0, 2.5, 0.6, 1.95, 0};
                case "attackEntity": asked[0] = true; return true;
                case "clickAttack": asked[1] = true; return null;
                case "attackMisses": return (long) misses;
                case "tick":
                    ticks++;
                    if (asked[0]) { if (g.cur[eye] == 0) struck++; else misses++; }
                    if (asked[1]) { cut++; if (!stuck) g.cur[eye] = 0; }
                    asked[0] = asked[1] = false;
                    return null;
                default: return m.invoke(still, a);
            }
        });
        Builder b = new Builder(player, g, like.site, new LeftOutBuilderTest.AnyClick(), Rules.client(48));
        b.bareHands = true;
        b.fightMiss = on;
        g.cur[eye] = (char) PLANT;
        b.fight();
        return b;
    }

    @Test void thePlantRoundTheEyeIsBrokenFirst() {
        fight(true, false);
        assertEquals(1, cut);
        assertEquals(0, misses);
        assertEquals(1, struck);
    }

    @Test void blowsThatWereDroppedDoNotCount() {
        long attacks = Builder.attacksMade;
        Builder b = fight(true, true);
        assertTrue(misses > 0, "it struck");
        assertEquals(attacks, Builder.attacksMade);
        assertTrue(ticks < 100, "given up after " + ticks + " ticks");
        // the next look at the mob reads what the give-up wrote down (MCB_HITBACK reads the health from it as well)
        assertTrue(b.ignoredMob(new double[] {7, MobKind.ZOMBIE, 0.5, 0, 2.5, 0.6, 1.95, 0}, 0), "given up, so left alone for now");
    }

    @Test void offAsBefore() {
        fight(false, false);
        assertEquals(0, cut);
        assertEquals(0, struck);
        assertTrue(ticks >= Builder.FIGHT_MAX, "" + ticks);
    }
}
