package mcb.env;

import mcb.bot.GrimLint;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * MCB_LINT: the Grim linter on a {@link BotClient}, a {@link TraceTap} beside the trace writer (TeeTap). At
 * each click and window click it reads what the server knows of the player and asks {@link GrimLint}'s rules; the
 * flags go to the row's {@code lint} column. Report only, read-only: no chunk is asked for (blocks through
 * {@link ReadOnlyBlocks}), nothing is changed, no random draws, so a linted run plays exactly the course of one without.
 *
 * <p>Event mapping (BotClient's taps): USE with a block item in hand on a block that does not take the click itself
 * (containers, doors, buttons ... unless sneaking) = a placement (AirLiquidPlace, FarPlace, PositionPlace); BREAK_START /
 * BREAK_DONE = START / FINISHED_DIGGING (FastBreak, PositionBreakA); a slot click = CLICK_WINDOW (MultiActionsC); the
 * tick end = the client's movement packet (FastBreak's best damage). Time = ticks x 50 ms.
 */
public final class GrimLinter implements TraceTap {
    /** MCB_LINT's profile (null: off). */
    public static final String PROFILE = GrimLint.profile();
    /** The linter of the last BotClient made in this JVM (the runners read its counts for the row). */
    public static volatile GrimLinter last;

    final BotClient c;
    final String profile;
    final ReadOnlyBlocks blocks;
    public final GrimLint.Counts counts = new GrimLint.Counts();
    final GrimLint.FastBreak fastBreak = new GrimLint.FastBreak();
    long tick;
    private BlockPos breakTarget;
    private long serverOpenedTick = -1;
    /** START_DIGGING of a non-air, non-liquid block: where and when (AirLiquidPlace's exemption). */
    private BlockPos dugPos; private long dugTick = Long.MIN_VALUE / 2;

    public GrimLinter(BotClient c, String profile) {
        this.c = c;
        this.profile = profile;
        this.blocks = new ReadOnlyBlocks((net.minecraft.server.level.ServerLevel) c.player.level());
        last = this;
    }

    /** The row column: flags by check ("" = none); null when the linter is off. */
    public static String column() { GrimLinter l = last; return PROFILE == null ? null : l == null ? "" : l.counts.toString(); }

    void flag(String check) { if (GrimLint.runs(profile, check)) counts.flag(check); }

    double damage(BlockPos pos) {
        BlockState s = blocks.getBlockState(pos);
        return s.getDestroyProgress(c.player, blocks, pos);
    }

    static boolean airOrLiquid(BlockState s) {
        return s.isAir() || s.getFluidState().is(net.minecraft.tags.FluidTags.WATER) && s.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock
            || s.getFluidState().is(net.minecraft.tags.FluidTags.LAVA) && s.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock;
    }

    /** A block that takes a use click itself (the click is no placement unless the player sneaks). */
    static boolean takesClick(BlockState s) {
        var b = s.getBlock();
        return b instanceof net.minecraft.world.level.block.BaseEntityBlock || b instanceof net.minecraft.world.level.block.DoorBlock
            || b instanceof net.minecraft.world.level.block.TrapDoorBlock || b instanceof net.minecraft.world.level.block.FenceGateBlock
            || b instanceof net.minecraft.world.level.block.ButtonBlock || b instanceof net.minecraft.world.level.block.LeverBlock
            || b instanceof net.minecraft.world.level.block.BedBlock || b instanceof net.minecraft.world.level.block.RepeaterBlock
            || b instanceof net.minecraft.world.level.block.ComparatorBlock || b instanceof net.minecraft.world.level.block.NoteBlock
            || b instanceof net.minecraft.world.level.block.CraftingTableBlock || b instanceof net.minecraft.world.level.block.AnvilBlock;
    }

    /** The block's shape bounds (a full cube where it has none). */
    double[] box(BlockPos pos) {
        var shape = blocks.getBlockState(pos).getShape(blocks, pos);
        if (shape.isEmpty()) return new double[] {pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1};
        var b = shape.bounds();
        return new double[] {pos.getX() + b.minX, pos.getY() + b.minY, pos.getZ() + b.minZ, pos.getX() + b.maxX, pos.getY() + b.maxY, pos.getZ() + b.maxZ};
    }

    boolean hidden(Direction face, BlockPos pos) {
        double[] b = box(pos);
        var p = c.player;
        return GrimLint.hiddenFace(face.get3DDataValue(), p.getX(), p.getY(), p.getZ(), b[0], b[1], b[2], b[3], b[4], b[5]);
    }

    @Override public void beforeClick(int kind, BlockPos pos, Direction face, double hx, double hy, double hz, boolean forced) {
        var p = c.player;
        // Grim measures wall time: with the timer on several sent ticks share one 50 ms server tick
        long now = c.timer != null ? (long) c.tickStartMs() : tick * 50;
        if (kind == USE) {
            var held = p.getMainHandItem();
            if (!(held.getItem() instanceof net.minecraft.world.item.BlockItem bi)) return;
            BlockState against = blocks.getBlockState(pos);
            if (takesClick(against) && !p.isShiftKeyDown()) return;
            boolean scaffolding = bi.getBlock() instanceof net.minecraft.world.level.block.ScaffoldingBlock;
            boolean creative = p.isCreative();
            boolean dug = dugPos != null && dugPos.equals(pos) && tick - dugTick < 2;
            if (GrimLint.airLiquidPlace(creative, airOrLiquid(against), dug)) flag(GrimLint.AIR_LIQUID_PLACE);
            if (GrimLint.farPlace(p.getX(), p.getY(), p.getZ(), pos.getX(), pos.getY(), pos.getZ(), p.blockInteractionRange(), scaffolding)) flag(GrimLint.FAR_PLACE);
            if (!scaffolding && hidden(face, pos)) flag(GrimLint.POSITION_PLACE);
        } else if (kind == BREAK_START) {
            BlockState s = blocks.getBlockState(pos);
            if (!airOrLiquid(s)) { dugPos = pos.immutable(); dugTick = tick; }
            double d = damage(pos);
            if (fastBreak.start(now, Double.isFinite(d) && d > 0 ? d : 1)) flag(GrimLint.FAST_BREAK);
            breakTarget = pos.immutable();
            if (!s.is(net.minecraft.world.level.block.Blocks.REDSTONE_WIRE) && hidden(face, pos)) flag(GrimLint.POSITION_BREAK_A);
        } else if (kind == BREAK_DONE) {
            if (fastBreak.finish(now)) flag(GrimLint.FAST_BREAK);
            BlockState s = blocks.getBlockState(pos);
            if (!s.is(net.minecraft.world.level.block.Blocks.REDSTONE_WIRE) && hidden(face, pos)) flag(GrimLint.POSITION_BREAK_A);
        }
    }

    @Override public void slotClick(int slot, int button, int type) {
        var p = c.player;
        var in = p.getLastClientInput();
        boolean moving = in.forward() || in.backward() || in.left() || in.right();
        if (GrimLint.multiActionsC(serverOpenedTick == tick, p.isSprinting(), p.isSwimming(), p.onGround(), p.isShiftKeyDown(), moving))
            flag(GrimLint.MULTI_ACTIONS_C);
    }

    @Override public void screen(boolean open, boolean container) { if (open && container) serverOpenedTick = tick; }

    @Override public void tickEnd() {
        // the client's movement packet: FastBreak takes the best damage on the target seen so far
        if (breakTarget != null) { double d = damage(breakTarget); if (Double.isFinite(d) && d > 0) fastBreak.progress(d); }
        tick++;
    }

    @Override public void change(int x, int y, int z, int state) { }
    @Override public void afterClick() { }
    @Override public void swing(boolean attack) { }
    @Override public void breakAbort(BlockPos pos) { }
    @Override public void slot(int slot) { }
}
