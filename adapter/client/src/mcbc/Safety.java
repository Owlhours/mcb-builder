package mcbc;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** The checks made at the start of every tick of a run, before the bot gets its turn. Any hit stops the bot. */
public final class Safety {
    /** (survival3) MCB_SAFETY40: pause only for a predicted fall of 4.0+ blocks (mcb.bot.SafetyRule.DEFAULT_FALL_PAUSE). */
    static final double FALL_PAUSE = mcb.bot.SafetyRule.DEFAULT_FALL_PAUSE;

    /** -Dmcbc.berryOk=false: a sweet berry bush's 1-point prick pauses the build again. */
    static final boolean BERRY_OK = !"false".equals(System.getProperty("mcbc.berryOk"));

    /** ({@link BuildSetup#unwatched} only; a player's own /mcbc build pauses on any damage.)
     *  The player's box touches a sweet berry bush (its prick is 1 health and nothing the build should stop for; walking through one
     *  next to the start paused a gathered build "took damage" for good). */
    private static boolean inBerryBush(ClientLevel level, LocalPlayer p) {
        AABB b = p.getBoundingBox().inflate(0.05);
        for (int x = (int) Math.floor(b.minX); x <= (int) Math.floor(b.maxX); x++) for (int y = (int) Math.floor(b.minY); y <= (int) Math.floor(b.maxY); y++) for (int z = (int) Math.floor(b.minZ); z <= (int) Math.floor(b.maxZ); z++)
            if (level.getBlockState(new net.minecraft.core.BlockPos(x, y, z)).is(net.minecraft.world.level.block.Blocks.SWEET_BERRY_BUSH)) return true;
        return false;
    }

    private Safety() { }

    public static final String CHAT = "chat open";

    /** The profile in force: the config's thresholds; with MCB_SAFETY_STAGE=A in a survival
     *  launch (Config.survival), stage A of the survival profile (mcb.bot.SafetyRule.stageA: no stop on damage with
     *  FIGHT, health floor 6; no water pause with SWIM). */
    static mcb.bot.SafetyRule.Profile profile(boolean gathered, boolean weakOk, int hazardNear) {
        mcb.bot.SafetyRule.Profile p = Config.safetyProfile();
        p.fallPause = FALL_PAUSE;
        // a gathered build in a survival launch: it fights and eats itself, and the gathering run goes on after a rest
        if (Config.survivalLaunch && gathered) {
            p = mcb.bot.SafetyRule.gathered(p, FIGHT, SWIM, LAVAGUARD);
            if (weakOk) { p.minHealth = 0; p.minFood = -1; }
            p.hazardRadius = mcb.bot.SafetyRule.nearer(p.hazardRadius, hazardNear);
            return p;
        }
        if (Config.survivalLaunch && Config.fightMobs) return mcb.bot.SafetyRule.supplied(p, FIGHT);
        return mcb.bot.SafetyRule.inForce(p, Config.survivalLaunch, STAGE_A ? "A" : null, FIGHT, SWIM);
    }
    // (read when this class loads: at the first job's first tick, after McbcMod declared the survival world)
    static final boolean STAGE_A = "A".equals(mcb.bot.SafetyRule.stage());
    static final boolean LAVAGUARD = mcb.bot.Sw.env("MCB_LAVAGUARD") != null;
    static final boolean FIGHT = mcb.bot.Sw.env("MCB_FIGHT") != null, SWIM = mcb.bot.Sw.env("MCB_SWIM") != null;

    /** @return why the bot must stop now, or null */
    public static String check(Minecraft mc, Job j) {
        LocalPlayer p = mc.player;
        ClientLevel level = mc.level;
        if (p == null || level == null) return "left the world";
        float was = j.lastHealth;
        if (!p.isDeadOrDying()) j.lastHealth = p.getHealth();   // (as before: a dead player's health is not kept)
        var rule = profile(j.setup.unwatched(), j.weakOk, j.hazardNear);
        var view = new ClientView(level, p, was, j);
        // (MCB_LAVAOUT: with lava on the player the bot gets out first; all that follows here stops it meanwhile as ever. Not where the gathering run takes
        // over at the pause: it gets the player out itself, and then to water)
        String why = mcb.bot.SafetyRule.check(rule, view);
        if (j.lavaPause != null && !j.waitingAfterDeath && !(j.setup.unwatched() && Rest.on())) {
            boolean waited = j.lavaPause.waits(), burning = mcb.bot.LavaPause.putsOut() && p.isOnFire() && !(rule.burnsOn && view.onlyBurning());
            why = j.lavaPause.ask(j.builder, why, p.isInLava(), burning, j.late, () -> mcb.bot.SafetyRule.check(rule.leavingLava(), view));
            if (!waited && j.lavaPause.waits()) Driver.say((p.isInLava() ? "lava! getting out of it" : "on fire! putting it out") + " first, then the build pauses. /mcbc pause" + (Config.pauseOnOwnerInput ? " or a movement key" : "") + " gives you control at once.");
        }
        if (why != null) return why;
        // the owner
        // a sign the bot just placed opens the sign editor, as for a player: it closes it (blank, as Escape does)
        if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen sign && j.client != null && j.client.realTicks - j.lastUseTick < 40) {
            sign.onClose();
            j.signsClosed++;
        }
        if (mc.gui.screen() != null && !(mc.gui.screen() instanceof AbstractContainerScreen)) {
            if (mc.gui.screen() instanceof ChatScreen) return CHAT;
            return "screen open (" + mc.gui.screen().getClass().getSimpleName() + ")";
        }
        if (Config.pauseOnOwnerInput) {
            var o = mc.options;
            if (o.keyUp.isDown() || o.keyDown.isDown() || o.keyLeft.isDown() || o.keyRight.isDown()) return "you pressed a movement key";
            if (o.keyJump.isDown() || o.keyShift.isDown()) return "you pressed jump/sneak";
            if (o.keyAttack.isDown() || o.keyUse.isDown()) return "you clicked";
            if (o.keyInventory.isDown() || o.keyDrop.isDown() || o.keySwapOffhand.isDown()) return "you pressed an inventory key";
            for (var k : o.keyHotbarSlots) if (k.isDown()) return "you picked a hotbar slot";
        }
        if (j.recentSetbacks() > 5) return "the server set the player back " + j.recentSetbacks() + " times in a minute";
        return null;
    }

    /** Why the bot must not move, the lava and what it does to the player left out; or null. */
    static String besidesLava(Minecraft mc, Job j) {
        return mcb.bot.SafetyRule.check(profile(j.setup.unwatched(), j.weakOk, j.hazardNear).leavingLava(), new ClientView(mc.level, mc.player, mc.player.getHealth(), j));
    }

    static final boolean CATCH = mcb.bot.Sw.env("MCB_CATCH") != null;

    /** How far the player still falls before it lands on something that does not catch it (0 if it is caught). */
    static double landingDrop(ClientLevel level, LocalPlayer p) { return mcb.mc.Falls.landingDrop(level, p, false); }

    static double landingDrop(ClientLevel level, LocalPlayer p, boolean sliding) { return mcb.mc.Falls.landingDrop(level, p, sliding); }

    static double columnDrop(ClientLevel level, double feet, int x, int z) { return mcb.mc.Falls.columnDrop(level, feet, x, z, false); }

    static double columnDrop(ClientLevel level, double feet, int x, int z, boolean sliding) { return mcb.mc.Falls.columnDrop(level, feet, x, z, sliding); }

    /** What the player sees, for the pause rule (mcb.bot.SafetyRule), read as the checks before it read it. */
    record ClientView(ClientLevel level, LocalPlayer p, float lastHealth, Job j) implements mcb.bot.SafetyRule.View {
        @Override public boolean dead() { return p.isDeadOrDying(); }
        @Override public float health() { return p.getHealth(); }
        @Override public int food() { return p.getFoodData().getFoodLevel(); }
        @Override public boolean inLavaOrFire() { return p.isInLava() || p.isOnFire(); }
        @Override public boolean onlyBurning() { return p.isOnFire() && !p.isInLava() && hazardWithin(1) == null; }
        @Override public boolean harmless(float lost) { return BERRY_OK && j.setup.unwatched() && lost <= 1.01f && inBerryBush(level, p); }
        /** (MCB_SWIM: the builder swims) not while it swims a way it planned, and it gets 5 s to find one; a minute in the water is stuck. */
        @Override public boolean inWater() {
            if (!p.isInWater()) { if (p.onGround() || ++j.dryTicks > 20) j.wetTicks = j.swamAt = 0; return false; }   // (with jump held it bobs out of the water for a moment)
            // (MCB_WATERMOVE) wading with the head dry is walking, not an accident; two seconds under (a drop into it), or a
            // minute in the water without getting anywhere, is one
            if (mcb.bot.Grid.WATERMOVE) {
                j.dryTicks = 0;
                if (j.wadeFrom == null || j.wadeFrom.distanceToSqr(p.position()) > 4) { j.wadeFrom = p.position(); j.wetTicks = 0; }
                j.underTicks = p.isUnderWater() ? j.underTicks + 1 : 0;
                return ++j.wetTicks > 20 * 60 || j.underTicks > 40;
            }
            if (!mcb.bot.Grid.SWIM) return true;
            j.wetTicks++;
            j.dryTicks = 0;
            boolean swims = j.builder != null && "swim".equals(mcb.bot.ModView.activity(j.builder));
            if (j.wetTicks > 20 * 60 || !swims && j.wetTicks - j.swamAt > 20 * 5) return true;
            if (swims) j.swamAt = j.wetTicks;
            return false;
        }
        @Override public String falling(double pause) {
            if (p.onGround() || p.onClimbable() || p.getDeltaMovement().y >= 0) return null;
            // where will it land, and will that hurt? (fall damage is floor(fall - 3); a ladder, scaffolding, vines,
            // water or a bed catch the fall)
            // with sneak held in the air, a scaffolding column's top lets the player in and the climbable cell resets the
            // fall: a column under the player is a catch then (CATCH: the catch sneaks into its piece)
            double total = p.fallDistance + landingDrop(level, p, CATCH && p.isShiftKeyDown());
            // CATCH (MCB_CATCH; deaths experiment): with scaffolding on it, the bot's own catch (Body.catchBefore) places a
            // piece under itself and lands in it; stopping here would hand over a player in mid-fall. A catch that fails
            // still ends in damage, which stops the job above.
            if (total > pause && !(CATCH && p.getInventory().countItem(net.minecraft.world.item.Items.SCAFFOLDING) > 0))
                return fmt((float) total) + " blocks: it would hurt; feet at " + fmt((float) p.getY()) + ", fell " + fmt((float) p.fallDistance) + ", vy " + String.format(java.util.Locale.ROOT, "%.3f", p.getDeltaMovement().y);
            return null;
        }
        @Override public String playerWithin(double r) {
            for (Player o : level.players()) {
                if (o == p || o.isSpectator()) continue;
                double d = o.distanceTo(p);
                // (no name: the reason goes into the chat, the game's log, the mod's log and a recording)
                if (d <= r) return "another player " + Math.round(d) + " blocks away";
            }
            return null;
        }
        @Override public String hostileWithin(double r) {
            AABB box = p.getBoundingBox().inflate(r);
            for (Entity e : level.getEntities(p, box)) {
                if (e instanceof Enemy && e.isAlive() && e.distanceTo(p) <= r)
                    return "hostile " + e.getType().getDescription().getString() + " " + Math.round(e.distanceTo(p)) + " blocks away";
            }
            return null;
        }
        @Override public String hazardWithin(int r) {
            BlockPos c = p.blockPosition();
            BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
            for (int dy = -r; dy <= r; dy++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
                BlockState s = level.getBlockState(q.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz));
                if (s.getFluidState().is(FluidTags.LAVA) && !(j != null && j.ownLava(q))) return "lava at " + q.toShortString();
                // (a build that rested beside it goes on next to a fire: it hurts only who stands in it, and that stops the build as before)
                if (s.getBlock() instanceof BaseFireBlock && !(j != null && j.setup.unwatched() && j.hazardNear >= 0)) return "fire at " + q.toShortString();
            }
            return null;
        }
    }

    static String fmt(float f) { return String.format(java.util.Locale.ROOT, "%.1f", f); }
}
