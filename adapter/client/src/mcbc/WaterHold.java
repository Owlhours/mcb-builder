package mcbc;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * A pause or stop that finds the player in running water does not let go of the keys and leave: it drifted (an iron farm's
 * strip: paused "in water", seven seconds later down the drop into the lava). The player is walked back to the last dry
 * footing where that is right beside him, else kept where the run let go of him, until he is dry or the player takes over
 * with a movement key. On (MCB_WATERHOLD=off).
 * While a gathering run lives (building, paused, walking) the player is the run's: its own recovery resumes a build that
 * paused in water, and a hold under it left that build waiting. Stopping the run ends that: held then.
 */
public final class WaterHold {
    private WaterHold() {}

    static final boolean ON = mcb.bot.Sw.env("MCB_WATERHOLD") != null;

    /** Blocks from the place to hold at which it is given up; the last dry footing is at most 3 away when the hold begins. */
    private static final double FAR = 6;

    private static boolean drove;
    private static Vec3 dry, target;
    private static BotInput input;
    /** Whose hold this is: a new player (a portal, a respawn, another world) has no footing and no run of the old one's. */
    private static LocalPlayer who;

    static void tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p != who) { who = p; drove = false; dry = null; target = null; }
        if (!ON || p == null || mc.level == null || p.isDeadOrDying()) { drove = false; dry = null; letGo(mc); return; }
        boolean drives = McbcPort.botDriving() || Hooks.moving();
        if (drives) {
            letGo(mc);
            // (the cell itself too: just after a move by the server the ground flag and the water flag are a tick old)
            if (p.onGround() && !p.isInWater() && !p.isInLava() && mc.level.getFluidState(p.blockPosition()).isEmpty()) dry = p.position();
            drove = true;
            return;
        }
        if (drove) {
            drove = false;
            if (p.isInWater() && pushed(mc, p)) {
                Vec3 here = p.position();
                boolean near = dry != null && Math.abs(dry.y - here.y) <= 1.2 && Math.hypot(dry.x - here.x, dry.z - here.z) <= 3;
                target = near ? dry : here;
                if (input == null) input = new BotInput();
                p.input = input;
                McbcMod.event("in running water with the run stopped: " + (near ? "going back to dry ground" : "holding position"));
                Driver.say("in running water: holding on. Press a movement key to take over.");
            }
        }
        if (target == null) return;
        var o = mc.options;
        if (mc.gui.screen() == null && (o.keyUp.isDown() || o.keyDown.isDown() || o.keyLeft.isDown() || o.keyRight.isDown() || o.keyJump.isDown() || o.keyShift.isDown())) {
            letGo(mc);
            return;
        }
        if (p.input != input) {
            // the plain keyboard again with no run driving: a run was resumed and paused inside one tick (still in the water) and put
            // the keyboard back - hold on. Anything else is another driver's: leave it.
            if (p.input == null || p.input.getClass() != KeyboardInput.class) { target = null; return; }
            p.input = input;
        }
        double dx = target.x - p.getX(), dz = target.z - p.getZ(), hd = Math.hypot(dx, dz);
        // the place to hold is beside the player. Far from it he was moved (/tp, a server's teleport: the same player
        // object) or carried off: it is no place to go to. The bot walked off towards one 250 blocks away, also after /mcbc stop.
        // In running water again he is kept where he is now, else the hold is over.
        if (hd > FAR || Math.abs(target.y - p.getY()) > FAR) {
            if (!p.isInWater() || !pushed(mc, p)) { letGo(mc); return; }
            target = p.position(); dx = dz = hd = 0;
        }
        if (!p.isInWater() && p.onGround() && hd < 0.3) { letGo(mc); return; }
        input.release();
        if (hd > 0.15) {
            p.setYRot((float) Math.toDegrees(Math.atan2(-dx, dz)));
            input.forward = true;
        }
        // (up a step on the way out, and the head kept above deep water)
        input.jump = p.isUnderWater() || p.horizontalCollision && target.y >= p.getY() - 0.1;
        // (out of the water the edge of a drop holds a sneaking player)
        input.sneak = p.onGround() && !p.isInWater();
    }

    /** Does water run in any cell the body reaches into? Not only the one under its middle: a tenth of a block of the body in the
     *  stream is enough to be carried along (an iron farm's rim: middle over the dry cell, no hold, into the lava). */
    private static boolean pushed(Minecraft mc, LocalPlayer p) {
        var b = p.getBoundingBox().deflate(0.001);
        for (var at : net.minecraft.core.BlockPos.betweenClosed(net.minecraft.core.BlockPos.containing(b.minX, b.minY, b.minZ),
                net.minecraft.core.BlockPos.containing(b.maxX, b.maxY, b.maxZ))) {
            var f = mc.level.getFluidState(at);
            if (f.is(net.minecraft.tags.FluidTags.WATER) && at.getY() + f.getHeight(mc.level, at) > b.minY && f.getFlow(mc.level, at).lengthSqr() > 0) return true;
        }
        return false;
    }

    private static void letGo(Minecraft mc) {
        if (target == null) return;
        target = null;
        if (mc.player != null && mc.player.input == input) mc.player.input = new KeyboardInput(mc.options);
    }
}
