package mcbc.tactical;

import mcbc.McbcBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The schematic ghost box Tactical View places before a build: which schematic, and where its minimum corner goes.
 * It is only a preview of the {@code /mcbc build <name> x y z} arguments; the builder itself plans, dry-runs and
 * confirms. Client thread only.
 */
final class SchematicPlacement {
    private String name;
    private McbcBridge.Info info;
    private BlockPos min;
    /** Ground height under the footprint when the ghost was last dropped or moved, for the "floating" hint. */
    private int groundY = Integer.MIN_VALUE;
    // ghost drag: the offset from the grabbed ground point to the box corner
    private boolean dragging;
    private int grabDx, grabDz;

    String name() { return name; }
    McbcBridge.Info info() { return info; }
    BlockPos min() { return min; }

    boolean placing() {
        return info != null && info.error() == null;
    }

    void pick(String nextName, BlockPos near) {
        name = nextName;
        info = nextName == null ? null : McbcBridge.info(nextName);
        min = null;
        if (placing() && near != null) {
            min = new BlockPos(near.getX() - info.sx() / 2, near.getY(), near.getZ() - info.sz() / 2);
            dropToGround();
        }
    }

    void clear() {
        name = null;
        info = null;
        min = null;
        dragging = false;
    }

    /** Arrow buttons: move one block relative to the camera's heading (up = away from the camera). */
    void nudgeScreen(int right, int away, double yawDegrees) {
        if (min == null) return;
        double yaw = Math.toRadians(Math.round(yawDegrees / 90.0) * 90.0);
        int fx = (int) Math.round(-Math.sin(yaw)), fz = (int) Math.round(Math.cos(yaw));
        int rx = -fz, rz = fx;
        min = min.offset(fx * away + rx * right, 0, fz * away + rz * right);
        groundY = ground(min);
    }

    /** Puts the minimum corner at {@code next} (the gizmo's drags). */
    void moveTo(BlockPos next) {
        if (min == null || next == null) return;
        min = next;
        groundY = ground(min);
    }

    /** Moves by whole blocks along the world axes (the gizmo's wheel). */
    void nudge(int dx, int dy, int dz) {
        if (min != null) moveTo(min.offset(dx, dy, dz));
    }

    void raise(int dy) {
        if (min != null) min = min.offset(0, dy, 0);
    }

    void dropToGround() {
        if (min == null) return;
        int g = ground(min);
        if (g != Integer.MIN_VALUE) min = new BlockPos(min.getX(), g, min.getZ());
        groundY = g;
    }

    /** The top of the highest motion-blocking block under the footprint (+1), or MIN_VALUE when unknown. */
    private int ground(BlockPos corner) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || info == null) return Integer.MIN_VALUE;
        int best = Integer.MIN_VALUE;
        int stepX = Math.max(1, info.sx() / 8), stepZ = Math.max(1, info.sz() / 8);
        for (int x = 0; x < info.sx(); x += stepX) {
            for (int z = 0; z < info.sz(); z += stepZ) {
                best = Math.max(best, mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, corner.getX() + x, corner.getZ() + z));
            }
        }
        best = Math.max(best, mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, corner.getX() + info.sx() - 1, corner.getZ() + info.sz() - 1));
        return best <= mc.level.getMinY() ? Integer.MIN_VALUE : best;
    }

    String heightText() {
        if (min == null || groundY == Integer.MIN_VALUE) return "-";
        int d = min.getY() - groundY;
        return d > 0 ? "+" + d : Integer.toString(d);
    }

    String floatingText() {
        if (min == null || groundY == Integer.MIN_VALUE) return "";
        int d = min.getY() - groundY;
        if (d == 0) return "Sitting on the ground.";
        return d > 0 ? "Floating " + d + " blocks above the ground." : "Sunk " + (-d) + " blocks into the ground.";
    }

    AABB box() {
        if (min == null || info == null) return null;
        return new AABB(min.getX(), min.getY(), min.getZ(), min.getX() + info.sx(), min.getY() + info.sy(), min.getZ() + info.sz());
    }

    /** Press: grabs the ghost when the cursor ray hits its box. */
    boolean beginDrag(Vec3 rayStart, Vec3 rayEnd, BlockPos groundPick) {
        AABB box = box();
        if (box == null || groundPick == null || box.clip(rayStart, rayEnd).isEmpty() && !box.contains(rayStart)) return false;
        dragging = true;
        grabDx = min.getX() - groundPick.getX();
        grabDz = min.getZ() - groundPick.getZ();
        return true;
    }

    void dragTo(BlockPos groundPick) {
        if (!dragging || groundPick == null || min == null) return;
        int dy = min.getY() - groundY;
        BlockPos moved = new BlockPos(groundPick.getX() + grabDx, min.getY(), groundPick.getZ() + grabDz);
        int g = ground(moved);
        // keep the height above ground the user chose while it slides over terrain
        min = g == Integer.MIN_VALUE || groundY == Integer.MIN_VALUE ? moved : new BlockPos(moved.getX(), g + dy, moved.getZ());
        groundY = g;
    }

    boolean dragging() { return dragging; }

    void endDrag() { dragging = false; }
}
