package mcbc;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Why the bot can't stand next to a supply container: what is wrong on each side, as the chat message and as an
 * overlay in the world. The overlay looks again every tick, so a side turns green as soon as the player fixes it.
 */
final class Blocked {
    record Spot(Direction side, BlockPos stand, BlockPos mark, boolean floor, String why) { }

    static List<Spot> look(Level level, BlockPos pos, BlockPos other) {
        List<Spot> out = new ArrayList<>();
        for (Direction d : new Direction[] {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST})
            for (BlockPos b : other == null ? new BlockPos[] {pos} : new BlockPos[] {pos, other}) {
                BlockPos s = b.relative(d);
                if (s.equals(pos) || s.equals(other)) continue;
                BlockState feet = level.getBlockState(s), head = level.getBlockState(s.above());
                if (!feet.getFluidState().isEmpty()) out.add(new Spot(d, s, s, false, name(feet) + " there"));
                else if (!feet.getCollisionShape(level, s).isEmpty()) out.add(new Spot(d, s, s, false, name(feet) + " in the way"));
                else if (!head.getCollisionShape(level, s.above()).isEmpty()) out.add(new Spot(d, s, s.above(), false, name(head) + " at head height"));
                else if (!level.getBlockState(s.below()).isFaceSturdy(level, s.below(), Direction.UP)) out.add(new Spot(d, s, s.below(), true, "no floor"));
                else out.add(new Spot(d, s, s, false, null));
            }
        return out;
    }

    static String message(Level level, BlockPos pos, BlockPos other) {
        StringBuilder sb = new StringBuilder("I can't get to the " + name(level.getBlockState(pos)) + " at " + pos.getX() + " " + pos.getY() + " " + pos.getZ()
            + ". I need to stand near it (beside it, or up to 3 blocks lower), with a floor and 2 blocks of air:");
        java.util.Set<String> lines = new java.util.LinkedHashSet<>();   // (a double chest: one line per side, not per half)
        for (Spot s : look(level, pos, other)) if (s.why != null) lines.add(s.side.getName() + ": " + s.why);
        for (String l : lines) sb.append("\n  ").append(l);
        return sb.append("\nFix any one of those sides (they're marked in red), or move the chest, then try again.").toString();
    }

    private static String name(BlockState s) { return s.getBlock().getName().getString().toLowerCase(Locale.ROOT); }

    // ------------------------------------------------------------------ the overlay (game thread)
    private static BlockPos pos, other;
    private static Level in;
    private static long untilMs;

    static void show(Minecraft mc, BlockPos p, BlockPos o) { pos = p; other = o; in = mc.level; untilMs = System.currentTimeMillis() + 60_000; }
    static void hide() { pos = null; in = null; }

    static void tick(Minecraft mc) {
        if (pos == null) return;
        if (mc.level != in || System.currentTimeMillis() > untilMs) { hide(); return; }
        try (var g = mc.collectPerTickGizmos()) {
            GizmoStyle chest = GizmoStyle.stroke(0xFF3388FF, 3f);
            Gizmos.cuboid(new AABB(pos).inflate(0.01), chest).setAlwaysOnTop();
            if (other != null) Gizmos.cuboid(new AABB(other).inflate(0.01), chest).setAlwaysOnTop();
            for (Spot s : look(in, pos, other)) {
                BlockPos m = s.mark;
                if (s.why == null) {
                    Gizmos.cuboid(new AABB(m.getX(), m.getY(), m.getZ(), m.getX() + 1, m.getY() + 2, m.getZ() + 1), GizmoStyle.strokeAndFill(0xFF33FF55, 3f, 0x3033FF55)).setAlwaysOnTop();
                    label(s.side.getName() + ": ok", m, 1.2, 0xFF66FF88);
                } else {
                    AABB box = s.floor ? new AABB(m.getX(), m.getY() + 0.9, m.getZ(), m.getX() + 1, m.getY() + 1, m.getZ() + 1) : new AABB(m).inflate(0.01);
                    Gizmos.cuboid(box, GizmoStyle.strokeAndFill(0xFFFF3333, 3f, 0x40FF3333)).setAlwaysOnTop();
                    label(s.why, m, s.floor ? 1.3 : 0.5, 0xFFFFFFFF);
                }
            }
        }
    }

    private static void label(String text, BlockPos at, double up, int color) {
        Gizmos.billboardText(text, new Vec3(at.getX() + 0.5, at.getY() + up, at.getZ() + 0.5), TextGizmo.Style.forColorAndCentered(color).withScale(0.4f)).setAlwaysOnTop();
    }
}
