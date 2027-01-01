package mcb.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The client mod's pause rule without the game: order, messages, stage A, episode counts. */
class SafetyRuleTest {
    /** A settable view; counts the scans it was asked for. */
    static class V implements SafetyRule.View {
        boolean dead, lava, water;
        float hp = 20, was = 20;
        int food = 20;
        String fall, player, hostile, hazard;
        int scans;
        double askedPause = Double.NaN, askedPlayer = Double.NaN, askedHostile = Double.NaN; int askedHazard = -1;
        @Override public boolean dead() { return dead; }
        @Override public float health() { return hp; }
        @Override public float lastHealth() { return was; }
        @Override public int food() { return food; }
        @Override public boolean inLavaOrFire() { return lava; }
        boolean burning; @Override public boolean onlyBurning() { return burning; }
        @Override public boolean inWater() { return water; }
        @Override public String falling(double pause) { askedPause = pause; return fall; }
        @Override public String playerWithin(double r) { scans++; askedPlayer = r; return player; }
        @Override public String hostileWithin(double r) { scans++; askedHostile = r; return hostile; }
        @Override public String hazardWithin(int r) { scans++; askedHazard = r; return hazard; }
    }

    static final SafetyRule.Profile CLIENT = new SafetyRule.Profile();

    @Test void clientDefaultsAreTheConfigDefaults() {
        // mcbc.Config's defaults (the client mod's config file): the harness's "client" column uses these
        assertEquals(16, CLIENT.hostileRadius);
        assertEquals(64, CLIENT.playerRadius);
        assertEquals(4, CLIENT.hazardRadius);
        assertEquals(14f, CLIENT.minHealth);
        assertEquals(6, CLIENT.minFood);
        assertTrue(CLIENT.stopOnDamage);
        assertTrue(CLIENT.pauseInWater);
        assertEquals(3.9, CLIENT.fallPause);   // (MCB_SAFETY40 not set in the tests)
    }

    @Test void nothingSeenNoPause() {
        V v = new V();
        assertNull(SafetyRule.check(CLIENT, v));
        assertEquals(3, v.scans);
        assertEquals(64, v.askedPlayer); assertEquals(16, v.askedHostile); assertEquals(4, v.askedHazard); assertEquals(3.9, v.askedPause);
    }

    /** A supplied build that fights: a mob near or a blow does not stop it; weakness, hunger, water, lava, falls and players do. */
    @Test void suppliedFightsOnAndStopsForTheRest() {
        SafetyRule.Profile p = SafetyRule.supplied(CLIENT, true);
        V v = new V();
        v.hostile = "hostile Zombie 3 blocks away"; v.was = 20; v.hp = 15;
        assertNull(SafetyRule.check(p, v));
        v.hp = v.was = 5.5f; assertEquals("health", SafetyRule.kind(SafetyRule.check(p, v))); v.hp = v.was = 20;
        v.food = 6; assertEquals("hungry", SafetyRule.kind(SafetyRule.check(p, v))); v.food = 20;
        v.water = true; assertEquals("water", SafetyRule.kind(SafetyRule.check(p, v))); v.water = false;
        v.lava = true; assertNotNull(SafetyRule.check(p, v)); v.lava = false;
        v.lava = v.burning = true; assertNull(SafetyRule.check(p, v)); assertNotNull(SafetyRule.check(CLIENT, v)); v.lava = v.burning = false;
        v.hazard = "lava 2 blocks away"; assertNotNull(SafetyRule.check(p, v)); v.hazard = null;
        v.player = "player X 20 blocks away"; assertEquals("player X 20 blocks away", SafetyRule.check(p, v)); v.player = null;
        // without the fight (MCB_FIGHT=off) all is as the settings say
        SafetyRule.Profile off = SafetyRule.supplied(CLIENT, false);
        assertEquals("hostile Zombie 3 blocks away", SafetyRule.check(off, v));
        assertTrue(off.stopOnDamage); assertEquals(14f, off.minHealth);
    }

    /** A gathered build in a survival launch: a mob near or a hit does not stop it, weakness and lava do. */
    @Test void gatheredFightsOnButRestsWhenWeak() {
        SafetyRule.Profile p = SafetyRule.gathered(CLIENT, true, true);
        V v = new V();
        v.hostile = "hostile Zombie 3 blocks away"; v.was = 20; v.hp = 15; v.water = true;
        assertNull(SafetyRule.check(p, v));
        v.hp = v.was = 5.5f;
        assertEquals("health low (5.5)", SafetyRule.check(p, v));
        v.hp = v.was = 20; v.food = 6;
        assertEquals("hungry (food 6): eat, then /mcbc resume", SafetyRule.check(p, v));
        v.food = 20; v.lava = true;
        assertEquals("in lava or on fire", SafetyRule.check(p, v));
        assertEquals(16, CLIENT.hostileRadius, "the config's profile is not touched");
        // without FIGHT nothing of it holds
        v.lava = false;
        assertEquals("hostile Zombie 3 blocks away", SafetyRule.check(SafetyRule.gathered(CLIENT, false, true), v));
    }

    /** Lava near the building spot: a builder that keeps off lava itself goes on; standing in it still stops it. */
    @Test void lavaNearDoesNotStopABuilderThatKeepsOffIt() {
        V v = new V();
        assertNull(SafetyRule.check(SafetyRule.gathered(CLIENT, true, true, true), v));
        assertEquals(0, v.askedHazard, "only its own cell is asked about");
        assertNull(SafetyRule.check(SafetyRule.gathered(CLIENT, true, true, false), v));
        assertEquals(4, v.askedHazard, "without the guard as before");
        v.lava = true;
        assertEquals("in lava or on fire", SafetyRule.check(SafetyRule.gathered(CLIENT, true, true, true), v));
    }

    /** Rested beside lava: the smaller radius counts from then on, never a larger one than the settings'. */
    @Test void restedBesideLavaItStopsOnlyNextToIt() {
        assertEquals(4, SafetyRule.nearer(4, -1));
        assertEquals(1, SafetyRule.nearer(4, 1));
        assertEquals(0, SafetyRule.nearer(0, 1));
    }

    /** Rested, nothing heals it any more, and it goes on: only death, lava, a fall or a player stop it then (mcbc.Safety, weakOk). */
    @Test void goingOnWeakIsNotStoppedByWeakness() {
        SafetyRule.Profile p = SafetyRule.gathered(CLIENT, true, true);
        p.minHealth = 0; p.minFood = -1;
        V v = new V();
        v.hp = v.was = 0.5f; v.food = 0;
        assertNull(SafetyRule.check(p, v));
        v.lava = true;
        assertEquals("in lava or on fire", SafetyRule.check(p, v));
    }

    /** The berry bush's prick (the client's view says so): no stop, but the low-health rule still counts. */
    @Test void harmlessDamageDoesNotStop() {
        V v = new V() { @Override public boolean harmless(float lost) { return lost <= 1.01f; } };
        v.was = 20; v.hp = 19;
        assertNull(SafetyRule.check(CLIENT, v));
        v.hp = 18;
        assertEquals("took damage (health 20.0 -> 18.0)", SafetyRule.check(CLIENT, v));
        v.was = 15; v.hp = 14;
        assertEquals("health low (14.0)", SafetyRule.check(CLIENT, v));
    }

    @Test void orderAndMessagesAsTheClientMod() {
        V v = new V();
        v.dead = true; v.hp = 0; v.lava = true; v.hostile = "hostile Zombie 3 blocks away";
        assertEquals("died", SafetyRule.check(CLIENT, v));
        v = new V(); v.was = 20; v.hp = 18.5f; v.food = 2; v.water = true;
        assertEquals("took damage (health 20.0 -> 18.5)", SafetyRule.check(CLIENT, v));
        v.was = 18.5f; v.hp = 12;   // (a rise or no change is no damage; 12 <= 14)
        v.was = 12;
        assertEquals("health low (12.0)", SafetyRule.check(CLIENT, v));
        v.hp = 20; v.was = 20;
        assertEquals("hungry (food 2): eat, then /mcbc resume", SafetyRule.check(CLIENT, v));
        v.food = 20; v.lava = true;
        assertEquals("in lava or on fire", SafetyRule.check(CLIENT, v));
        v.lava = false;
        assertEquals("in water", SafetyRule.check(CLIENT, v));
        v.water = false; v.fall = "5.0 blocks: it would hurt";
        assertEquals("falling (5.0 blocks: it would hurt)", SafetyRule.check(CLIENT, v));
        v.fall = null; v.player = "player Steve 20 blocks away"; v.hostile = "hostile Zombie 3 blocks away"; v.hazard = "lava at 1, 2, 3";
        assertEquals("player Steve 20 blocks away", SafetyRule.check(CLIENT, v));
        v.player = null;
        assertEquals("hostile Zombie 3 blocks away", SafetyRule.check(CLIENT, v));
        v.hostile = null;
        assertEquals("lava at 1, 2, 3", SafetyRule.check(CLIENT, v));
    }

    @Test void firstHitAsksNoScans() {
        V v = new V(); v.water = true;
        assertEquals("in water", SafetyRule.check(CLIENT, v));
        assertEquals(0, v.scans);
    }

    @Test void noHealthBeforeTheFirstCheckIsNoDamage() {
        V v = new V(); v.was = -1; v.hp = 15;
        assertNull(SafetyRule.check(CLIENT, v));
    }

    @Test void playerRadiusZeroIsOff() {
        SafetyRule.Profile p = CLIENT.copy(); p.playerRadius = 0;
        V v = new V(); v.player = "player Steve 1 blocks away";
        assertNull(SafetyRule.check(p, v));
        assertTrue(Double.isNaN(v.askedPlayer));
    }

    @Test void stageA() {
        SafetyRule.Profile a = SafetyRule.stageA(CLIENT, true, true);
        assertFalse(a.stopOnDamage);
        assertFalse(a.pauseInWater);
        assertEquals(6f, a.minHealth);
        // unchanged: hostile, hazard, player, hunger, falls (stage B is not in scope)
        assertEquals(CLIENT.hostileRadius, a.hostileRadius); assertEquals(CLIENT.hazardRadius, a.hazardRadius);
        assertEquals(CLIENT.playerRadius, a.playerRadius); assertEquals(CLIENT.minFood, a.minFood); assertEquals(CLIENT.fallPause, a.fallPause);
        // the base is not touched
        assertTrue(CLIENT.stopOnDamage); assertTrue(CLIENT.pauseInWater); assertEquals(14f, CLIENT.minHealth);

        V v = new V(); v.was = 20; v.hp = 13; v.water = true;
        assertEquals("took damage (health 20.0 -> 13.0)", SafetyRule.check(CLIENT, v));
        assertNull(SafetyRule.check(a, v));   // hurt, in water, health 13: goes on
        v.hp = 6;
        assertEquals("health low (6.0)", SafetyRule.check(a, v));
        v.hp = 6.5f; v.hostile = "hostile Zombie 2 blocks away";
        assertEquals("hostile Zombie 2 blocks away", SafetyRule.check(a, v));   // hostiles still stop it (stage B)
    }

    @Test void stageAFollowsFightAndSwim() {
        SafetyRule.Profile noFight = SafetyRule.stageA(CLIENT, false, true);
        assertTrue(noFight.stopOnDamage); assertEquals(14f, noFight.minHealth); assertFalse(noFight.pauseInWater);
        SafetyRule.Profile noSwim = SafetyRule.stageA(CLIENT, true, false);
        assertFalse(noSwim.stopOnDamage); assertTrue(noSwim.pauseInWater);
        SafetyRule.Profile neither = SafetyRule.stageA(CLIENT, false, false);
        assertTrue(neither.stopOnDamage); assertTrue(neither.pauseInWater); assertEquals(14f, neither.minHealth);
        // a stricter floor set by the player is kept
        SafetyRule.Profile low = CLIENT.copy(); low.minHealth = 4;
        assertEquals(4f, SafetyRule.stageA(low, true, true).minHealth);
    }

    @Test void stageSwitchOffByDefault() {
        // MCB_SAFETY_STAGE is not set in the tests: today's profile
        assertNull(SafetyRule.stage());
        assertFalse(Sw.DEFAULTS.containsKey("MCB_SAFETY_STAGE"));
        assertFalse(Sw.DEFAULTS.containsKey("MCB_TOOLSCAN"));
    }

    @Test void stageSwitchValues() {
        assertNull(SafetyRule.stage((String) null));
        assertEquals("A", SafetyRule.stage("A"));
        assertEquals("A", SafetyRule.stage(" a "));
        assertNull(SafetyRule.stage("B"));     // stage B is not in scope: today's profile
        assertNull(SafetyRule.stage("1"));
        assertNull(SafetyRule.stage("off"));
    }

    @Test void profileInForce() {
        // today's profile unless a survival launch with stage A (the client mod: mcbc.Safety.profile)
        assertTrue(SafetyRule.inForce(CLIENT, false, "A", true, true) == CLIENT);
        assertTrue(SafetyRule.inForce(CLIENT, true, null, true, true) == CLIENT);
        SafetyRule.Profile a = SafetyRule.inForce(CLIENT, true, "A", true, true);
        assertFalse(a.stopOnDamage); assertFalse(a.pauseInWater); assertEquals(6f, a.minHealth);
        // the config's own thresholds carry over
        SafetyRule.Profile cfg = CLIENT.copy(); cfg.hostileRadius = 8; cfg.playerRadius = 0; cfg.fallPause = 4.0;
        SafetyRule.Profile b = SafetyRule.inForce(cfg, true, "A", true, false);
        assertEquals(8, b.hostileRadius); assertEquals(0, b.playerRadius); assertEquals(4.0, b.fallPause); assertTrue(b.pauseInWater);
    }

    /** Stage A only ever drops pauses: on any view it pauses, today's profile pauses too, and both agree on everything
     *  but damage, health between 6 and 14 and water. */
    @Test void stageANeverAddsAPause() {
        java.util.SplittableRandom r = new java.util.SplittableRandom(12345);
        SafetyRule.Profile a = SafetyRule.stageA(CLIENT, true, true);
        int both = 0, onlyClient = 0;
        for (int i = 0; i < 20000; i++) {
            V v = new V();
            v.dead = r.nextInt(50) == 0;
            v.was = r.nextInt(10) == 0 ? -1 : r.nextInt(21);
            v.hp = r.nextInt(21);
            v.food = r.nextInt(21);
            v.lava = r.nextInt(30) == 0; v.water = r.nextInt(5) == 0;
            v.fall = r.nextInt(10) == 0 ? "5.0 blocks: it would hurt" : null;
            v.player = r.nextInt(20) == 0 ? "player P 9 blocks away" : null;
            v.hostile = r.nextInt(4) == 0 ? "hostile zombie 5 blocks away" : null;
            v.hazard = r.nextInt(20) == 0 ? "fire at 0, 0, 0" : null;
            String rc = SafetyRule.check(CLIENT, v), ra = SafetyRule.check(a, v);
            if (ra != null) {
                assertNotNull(rc, "stage A paused where the client would not: " + ra);
                both++;
                // the same reason unless the client stopped earlier for something stage A drops
                String k = SafetyRule.kind(rc);
                if (!k.equals("damage") && !k.equals("health") && !k.equals("water")) assertEquals(rc, ra);
            } else if (rc != null) {
                onlyClient++;
                String k = SafetyRule.kind(rc);
                assertTrue(k.equals("damage") || k.equals("health") || k.equals("water"), rc);
            }
        }
        assertTrue(both > 0 && onlyClient > 0);
    }

    @Test void kinds() {
        assertEquals("damage", SafetyRule.kind("took damage (health 20.0 -> 18.5)"));
        assertEquals("health", SafetyRule.kind("health low (6.0)"));
        assertEquals("hungry", SafetyRule.kind("hungry (food 2): eat, then /mcbc resume"));
        assertEquals("lava_fire", SafetyRule.kind("in lava or on fire"));
        assertEquals("water", SafetyRule.kind("in water"));
        assertEquals("falling", SafetyRule.kind("falling (5.0 blocks: it would hurt)"));
        assertEquals("player", SafetyRule.kind("player Steve 20 blocks away"));
        assertEquals("hostile", SafetyRule.kind("hostile zombie 3 blocks away"));
        assertEquals("lava", SafetyRule.kind("lava at 1, 2, 3"));
        assertEquals("fire", SafetyRule.kind("fire at 1, 2, 3"));
        assertEquals("died", SafetyRule.kind("died"));
        assertNull(SafetyRule.kind(null));
    }

    @Test void episodes() {
        SafetyRule.Episodes e = new SafetyRule.Episodes();
        assertEquals("", e.toString());
        for (String r : new String[] {null, "hostile zombie 3 blocks away", "hostile zombie 2 blocks away", "in water", null, "in water", null, null})
            e.tick(r);
        // a pause that goes on is one episode (the kind it started with); a new one starts after a tick without
        assertEquals("hostile=1,water=1", e.toString());
        assertEquals(2, e.episodes());
        assertEquals(4, e.ticks);
        e.tick("died");
        e.gap();
        e.tick("died");
        assertEquals("died=2,hostile=1,water=1", e.toString());
        assertNotNull(e.toString());
    }
}
