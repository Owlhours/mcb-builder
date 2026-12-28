package mcb.headless;

import mcb.bot.SafetyRule;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The survival rows' columns {@code safetyWouldPauseClient} and {@code safetyWouldPauseSurvival}:
 * every client tick of a survival run, the client mod's pause rule ({@link SafetyRule}, the rule mcbc.Safety applies) is
 * asked with what the bot player sees, once with today's client profile (the config defaults) and once with stage A of
 * the survival profile (MCB_FIGHT / MCB_SWIM as in force), and the pause episodes are counted by kind ("hostile=3,water=1";
 * empty = that client job would never have paused). Measurement only: everything here is read-only (no chunk is loaded,
 * no entity or block state touched), so the run and every other column stay as they were.
 *
 * <p>Lava where the schematic has lava is the build's own and no hazard, as in the client mod (mcbc.Job.ownLava). Water is
 * read as a client with MCB_SWIM and MCB_WATERMOVE off reads it (its default): with either set the client mod gives a wet
 * bot some time first, so there the client column's water count is too high.
 *
 * <p>The other differences from the client mod's reading are on the side of reading less: a climbable is the block at the feet
 * (the game's onClimbable also counts an open trapdoor over a ladder, and records the position); cells in chunks the
 * server does not hold read as "no hazard, no landing" (the site is pinned, so this is only far from it); mob names are
 * entity type ids.
 */
final class SafetyColumns {
    final SafetyRule.Profile client = new SafetyRule.Profile();
    final SafetyRule.Profile stageA;
    final SafetyRule.Episodes clientEp = new SafetyRule.Episodes(), stageAEp = new SafetyRule.Episodes();
    private float lastHp = -1;
    /** CATCH as the client mod reads it (MCB_CATCH). */
    private final boolean catchOn;
    private final mcb.build.Target target;
    private final int ox, oy, oz;

    /** @param fight MCB_FIGHT in force, @param swim MCB_SWIM in force (read after the survival world was declared) */
    SafetyColumns(boolean fight, boolean swim, boolean catchOn, mcb.build.Target target, int ox, int oy, int oz) {
        stageA = SafetyRule.stageA(client, fight, swim);
        this.catchOn = catchOn;
        this.target = target; this.ox = ox; this.oy = oy; this.oz = oz;
    }

    /** (as mcbc.Job.ownLava) Lava where the schematic has lava. */
    static boolean ownLava(mcb.build.Target target, int x, int y, int z) {
        return mcb.build.Target.FLUIDS && target.wet != null && x >= 0 && y >= 0 && z >= 0 && x < target.sx && y < target.sy && z < target.sz
            && target.wet[target.index(x, y, z)] == mcb.build.Target.KIND_LAVA;
    }

    /** One client tick. */
    void tick(ServerLevel level, ServerPlayer p) {
        View v = new View(level, p, lastHp, catchOn);
        if (!p.isDeadOrDying()) lastHp = p.getHealth();
        clientEp.tick(SafetyRule.check(client, v));
        stageAEp.tick(SafetyRule.check(stageA, v));
    }

    /** The player was revived or put back (a death, a reset): health starts afresh. */
    void gap() { lastHp = -1; clientEp.gap(); stageAEp.gap(); }

    /** The rule's view of a server player, read-only; the scans are kept for the tick (both profiles ask them). */
    final class View implements SafetyRule.View {
        final ServerLevel level; final ServerPlayer p; final float was; final boolean catchOn;
        private double fallAsked = Double.NaN; private String fallAns;
        private double playerAsked = Double.NaN; private String playerAns;
        private double hostileAsked = Double.NaN; private String hostileAns;
        private int hazardAsked = -1; private String hazardAns;

        final mcb.env.ReadOnlyBlocks blocks;

        View(ServerLevel level, ServerPlayer p, float was, boolean catchOn) { this.level = level; this.p = p; this.was = was; this.catchOn = catchOn; blocks = new mcb.env.ReadOnlyBlocks(level); }

        @Override public boolean dead() { return p.isDeadOrDying(); }
        @Override public float health() { return p.getHealth(); }
        @Override public float lastHealth() { return was; }
        @Override public int food() { return p.getFoodData().getFoodLevel(); }
        @Override public boolean inLavaOrFire() { return p.isInLava() || p.isOnFire(); }
        @Override public boolean inWater() { return p.isInWater(); }

        @Override public String falling(double pause) {
            if (pause == fallAsked) return fallAns;
            fallAsked = pause;
            return fallAns = fall(pause);
        }
        private String fall(double pause) {
            if (p.onGround() || p.getDeltaMovement().y >= 0) return null;
            BlockPos feet = p.blockPosition();
            if (!mcb.env.BotClient.loaded(level, feet.getX(), feet.getZ()) || blocks.getBlockState(feet).is(BlockTags.CLIMBABLE)) return null;
            var bb = p.getBoundingBox();
            for (int x = net.minecraft.util.Mth.floor(bb.minX); x <= net.minecraft.util.Mth.floor(bb.maxX - 1e-7); x++)
                for (int z = net.minecraft.util.Mth.floor(bb.minZ); z <= net.minecraft.util.Mth.floor(bb.maxZ - 1e-7); z++)
                    if (!mcb.env.BotClient.loaded(level, x, z)) return null;
            double total = p.fallDistance + mcb.mc.Falls.landingDrop(blocks, p, catchOn && p.isShiftKeyDown());
            if (total > pause && !(catchOn && p.getInventory().countItem(net.minecraft.world.item.Items.SCAFFOLDING) > 0))
                return String.format(java.util.Locale.ROOT, "%.1f blocks: it would hurt", total);
            return null;
        }

        @Override public String playerWithin(double r) {
            if (r == playerAsked) return playerAns;
            playerAsked = r;
            playerAns = null;
            for (ServerPlayer o : level.players()) {
                if (o == p || o.isSpectator()) continue;
                double d = o.distanceTo(p);
                if (d <= r) { playerAns = "player " + o.getGameProfile().name() + " " + Math.round(d) + " blocks away"; break; }
            }
            return playerAns;
        }

        @Override public String hostileWithin(double r) {
            if (r == hostileAsked) return hostileAns;
            hostileAsked = r;
            hostileAns = null;
            for (Entity e : level.getEntities(p, p.getBoundingBox().inflate(r))) {
                if (e instanceof Enemy && e.isAlive() && e.distanceTo(p) <= r) {
                    hostileAns = "hostile " + SurvivalRun.typeName(e) + " " + Math.round(e.distanceTo(p)) + " blocks away";
                    break;
                }
            }
            return hostileAns;
        }

        @Override public String hazardWithin(int r) {
            if (r == hazardAsked) return hazardAns;
            hazardAsked = r;
            hazardAns = null;
            BlockPos c = p.blockPosition();
            BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
            for (int dy = -r; dy <= r; dy++) for (int dz = -r; dz <= r; dz++) for (int dx = -r; dx <= r; dx++) {
                int x = c.getX() + dx, y = c.getY() + dy, z = c.getZ() + dz;
                if (!mcb.env.BotClient.loaded(level, x, z) || y < level.getMinY() || y > level.getMaxY()) continue;
                BlockState s = blocks.getBlockState(q.set(x, y, z));
                if (s.getFluidState().is(FluidTags.LAVA) && !ownLava(target, x - ox, y - oy, z - oz)) return hazardAns = "lava at " + q.toShortString();
                if (s.getBlock() instanceof BaseFireBlock) return hazardAns = "fire at " + q.toShortString();
            }
            return hazardAns;
        }
    }
}
