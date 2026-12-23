package mcbc.tactical;

import mcbc.tactical.ui.Gfx;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3x2f;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The view cube (AutoCAD's ViewCube, drawn as a Minecraft block): an orthographic block in the top right that turns
 * with the tactical camera. Each visible face is one affine-transformed sprite blit, so it needs no 3D pass in the
 * GUI. This class holds the geometry, the face drawing and the block picker's state; {@link TacticalHud} lays it out
 * and owns the click zones.
 */
final class TacticalViewCube {
    /** A cube face: its outward normal, texture axes (u right, v down as seen from outside) and the model side. */
    enum Face {
        TOP("TOP", Direction.UP, 0, 1, 0, 1, 0, 0, 0, 0, 1),
        BOTTOM("BOTTOM", Direction.DOWN, 0, -1, 0, 1, 0, 0, 0, 0, -1),
        FRONT("FRONT", Direction.NORTH, 0, 0, -1, -1, 0, 0, 0, -1, 0),
        REAR("REAR", Direction.SOUTH, 0, 0, 1, 1, 0, 0, 0, -1, 0),
        RIGHT("RIGHT", Direction.WEST, -1, 0, 0, 0, 0, 1, 0, -1, 0),
        LEFT("LEFT", Direction.EAST, 1, 0, 0, 0, 0, -1, 0, -1, 0);

        final String label;
        final Direction side;
        final double nx, ny, nz, ux, uy, uz, vx, vy, vz;

        Face(String label, Direction side, double nx, double ny, double nz, double ux, double uy, double uz, double vx, double vy, double vz) {
            this.label = label;
            this.side = side;
            this.nx = nx; this.ny = ny; this.nz = nz;
            this.ux = ux; this.uy = uy; this.uz = uz;
            this.vx = vx; this.vy = vy; this.vz = vz;
        }

        /** Compass name of the side, for the hover hint. */
        String compass() {
            return switch (this) {
                case TOP -> "from above";
                case BOTTOM -> "from below";
                case FRONT -> "north side";
                case REAR -> "south side";
                case RIGHT -> "west side";
                case LEFT -> "east side";
            };
        }

        /**
         * Camera yaw/pitch that looks at this face from outside. Front is the side profile view (key 2) shows;
         * top and bottom keep the current heading snapped to the nearest quarter turn.
         */
        float[] target(float currentYaw) {
            float snapped = Math.round(currentYaw / 90f) * 90f;
            return switch (this) {
                case TOP -> new float[] {snapped, 90f};
                case BOTTOM -> new float[] {snapped, -89f};
                case FRONT -> new float[] {0f, 0f};
                case REAR -> new float[] {180f, 0f};
                case RIGHT -> new float[] {-90f, 0f};
                case LEFT -> new float[] {90f, 0f};
            };
        }
    }

    /** One projected visible face in physical pixels: origin corner, u and v edge vectors. */
    record Projected(Face face, double ox, double oy, double uxp, double uyp, double vxp, double vyp, double facing) {
        boolean contains(double px, double py) {
            double det = uxp * vyp - uyp * vxp;
            if (Math.abs(det) < 1e-6) return false;
            double dx = px - ox, dy = py - oy;
            double s = (dx * vyp - dy * vxp) / det;
            double t = (uxp * dy - uyp * dx) / det;
            return s >= 0 && s <= 1 && t >= 0 && t <= 1;
        }

        double centerX() { return ox + (uxp + vxp) / 2; }
        double centerY() { return oy + (uyp + vyp) / 2; }
    }

    // ---- picker state ----
    boolean pickerOpen;
    String search = "";
    double pickerScroll;
    private List<Block> allBlocks;

    /** Blocks the cube can wear: a full collision cube drawn from a block model, with an item for the picker icon. */
    static boolean skinnable(Block block) {
        if (block.asItem() == Items.AIR) return false;
        BlockState state = block.defaultBlockState();
        if (state.getRenderShape() != RenderShape.MODEL) return false;
        try {
            return Block.isShapeFullBlock(state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
        }
        catch (RuntimeException e) {
            return false;
        }
    }

    /** Every skinnable block whose model has quads on all six sides, in registry order. */
    List<Block> blocks() {
        if (allBlocks == null) {
            List<Block> out = new ArrayList<>();
            for (Block b : BuiltInRegistries.BLOCK) {
                if (!skinnable(b)) continue;
                boolean all = true;
                for (Face face : Face.values()) {
                    if (layers(b.defaultBlockState(), face).isEmpty()) {
                        all = false;
                        break;
                    }
                }
                if (all) out.add(b);
            }
            allBlocks = out;
        }
        return allBlocks;
    }

    List<Block> filtered() {
        String q = search.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return blocks();
        List<Block> out = new ArrayList<>();
        for (Block b : blocks()) {
            String id = BuiltInRegistries.BLOCK.getKey(b).getPath();
            if (id.contains(q.replace(' ', '_')) || b.getName().getString().toLowerCase(Locale.ROOT).contains(q)) out.add(b);
        }
        return out;
    }

    void openPicker() {
        pickerOpen = true;
        search = "";
        pickerScroll = 0;
    }

    void closePicker() {
        pickerOpen = false;
    }

    // ---- geometry ----

    /**
     * Projects the visible faces of a cube of edge {@code edge} physical px centred on ({@code cx}, {@code cy}) as
     * seen by a camera with Minecraft {@code yaw}/{@code pitch} (orthographic).
     */
    static List<Projected> project(double cx, double cy, double edge, double yaw, double pitch) {
        double yr = Math.toRadians(yaw), pr = Math.toRadians(pitch);
        double fx = -Math.sin(yr) * Math.cos(pr), fy = -Math.sin(pr), fz = Math.cos(yr) * Math.cos(pr);
        double rx = -Math.cos(yr), ry = 0, rz = -Math.sin(yr);
        // up = right x forward
        double upx = ry * fz - rz * fy, upy = rz * fx - rx * fz, upz = rx * fy - ry * fx;
        List<Projected> out = new ArrayList<>(3);
        for (Face face : Face.values()) {
            double facing = -(face.nx * fx + face.ny * fy + face.nz * fz);
            if (facing <= 0.02) continue;
            double ox = face.nx * 0.5 - face.ux * 0.5 - face.vx * 0.5;
            double oy = face.ny * 0.5 - face.uy * 0.5 - face.vy * 0.5;
            double oz = face.nz * 0.5 - face.uz * 0.5 - face.vz * 0.5;
            out.add(new Projected(face,
                cx + edge * dot(ox, oy, oz, rx, ry, rz), cy - edge * dot(ox, oy, oz, upx, upy, upz),
                edge * dot(face.ux, face.uy, face.uz, rx, ry, rz), -edge * dot(face.ux, face.uy, face.uz, upx, upy, upz),
                edge * dot(face.vx, face.vy, face.vz, rx, ry, rz), -edge * dot(face.vx, face.vy, face.vz, upx, upy, upz),
                facing));
        }
        return out;
    }

    /** Screen direction (x right, y down) of a face's outward normal, and how much the face looks at the camera. */
    static double[] screenNormal(Face face, double yaw, double pitch) {
        double yr = Math.toRadians(yaw), pr = Math.toRadians(pitch);
        double fx = -Math.sin(yr) * Math.cos(pr), fy = -Math.sin(pr), fz = Math.cos(yr) * Math.cos(pr);
        double rx = -Math.cos(yr), rz = -Math.sin(yr);
        double upx = -rz * fy, upy = rz * fx - rx * fz, upz = rx * fy;
        return new double[] {
            face.nx * rx + face.nz * rz,
            -(face.nx * upx + face.ny * upy + face.nz * upz),
            -(face.nx * fx + face.ny * fy + face.nz * fz)};
    }

    /**
     * Faces turned (nearly) edge-on: from a straight top view the four sides cannot be clicked as faces, so they are
     * offered as arrows just outside the cube's outline, as AutoCAD's ViewCube does.
     */
    static List<Face> edgeOn(double yaw, double pitch) {
        List<Face> out = new ArrayList<>();
        for (Face face : Face.values()) {
            double[] n = screenNormal(face, yaw, pitch);
            if (n[2] <= 0.3 && n[2] > -0.3 && Math.hypot(n[0], n[1]) > 0.5) out.add(face);
        }
        return out;
    }

    /** The edge-on face whose arrow direction best matches a point offset (dx, dy) from the cube centre. */
    static Face edgeOnAt(double dx, double dy, double yaw, double pitch) {
        Face best = null;
        double bestScore = 0.7;
        double len = Math.hypot(dx, dy);
        if (len < 1e-6) return null;
        for (Face face : edgeOn(yaw, pitch)) {
            double[] n = screenNormal(face, yaw, pitch);
            double score = (n[0] * dx + n[1] * dy) / (len * Math.hypot(n[0], n[1]));
            if (score > bestScore) {
                bestScore = score;
                best = face;
            }
        }
        return best;
    }

    /** A small filled triangle pointing along (dx, dy) with its tip at (tx, ty), physical px. */
    static void triangle(Gfx f, double tx, double ty, double dx, double dy, double size, int color) {
        double len = Math.hypot(dx, dy);
        if (len < 1e-6) return;
        dx /= len;
        dy /= len;
        f.g.pose().pushMatrix();
        f.g.pose().mul(new Matrix3x2f((float) dx, (float) dy, (float) -dy, (float) dx, (float) tx, (float) ty));
        int n = (int) Math.max(3, size);
        for (int i = 0; i < n; i++) {
            float half = (float) (i * 0.8);
            f.g.pose().pushMatrix();
            f.g.pose().translate(-i - 1, -half);
            f.g.pose().scale(1, Math.max(1, 2 * half));
            f.g.fill(0, 0, 1, 1, color);
            f.g.pose().popMatrix();
        }
        f.g.pose().popMatrix();
    }

    private static double dot(double ax, double ay, double az, double bx, double by, double bz) {
        return ax * bx + ay * by + az * bz;
    }

    // ---- drawing ----

    /** One sprite layer of a face: base texture, then overlays such as the grass side's tinted fringe. */
    private record Layer(TextureAtlasSprite sprite, int tint, boolean shade) { }

    private static List<Layer> layers(BlockState state, Face face) {
        Minecraft mc = Minecraft.getInstance();
        BlockStateModel model = mc.getModelManager().getBlockStateModelSet().get(state);
        List<BlockStateModelPart> parts = new ArrayList<>();
        model.collectParts(RandomSource.create(42L), parts);
        List<Layer> out = new ArrayList<>();
        for (BlockStateModelPart part : parts) {
            collect(state, part.getQuads(face.side), face, out, mc);
            collect(state, part.getQuads(null), face, out, mc);
        }
        return out;
    }

    private static void collect(BlockState state, List<BakedQuad> quads, Face face, List<Layer> out, Minecraft mc) {
        for (BakedQuad q : quads) {
            if (q.direction() != face.side) continue;
            int tint = 0xFFFFFFFF;
            if (q.materialInfo().isTinted()) {
                BlockTintSource source = mc.getBlockColors().getTintSource(state, q.materialInfo().tintIndex());
                if (source != null) tint = source.color(state) | 0xFF000000;
            }
            out.add(new Layer(q.materialInfo().sprite(), tint, q.materialInfo().shade()));
        }
    }

    private static int shaded(int argb, double k) {
        int r = (int) (((argb >> 16) & 0xFF) * k), g = (int) (((argb >> 8) & 0xFF) * k), b = (int) ((argb & 0xFF) * k);
        return (argb & 0xFF000000) | r << 16 | g << 8 | b;
    }

    /** Draws the faces (physical pixels; the caller has entered Gfx's physical space). */
    static void drawFaces(Gfx f, Block block, List<Projected> faces, Face hovered) {
        BlockState state = block.defaultBlockState();
        for (Projected p : faces) {
            double light = switch (p.face) {
                case TOP -> 1.0;
                case BOTTOM -> 0.5;
                case FRONT, REAR -> 0.8;
                default -> 0.6;
            };
            Matrix3x2f m = new Matrix3x2f(
                (float) (p.uxp / 16), (float) (p.uyp / 16),
                (float) (p.vxp / 16), (float) (p.vyp / 16),
                (float) p.ox, (float) p.oy);
            f.g.pose().pushMatrix();
            f.g.pose().mul(m);
            List<Layer> layers;
            try {
                layers = layers(state, p.face);
            }
            catch (RuntimeException e) {
                layers = List.of();
            }
            if (layers.isEmpty()) f.g.fill(0, 0, 16, 16, shaded(0xFF7F7F7F, light));
            for (Layer layer : layers) {
                f.g.blitSprite(RenderPipelines.GUI_TEXTURED, layer.sprite, 0, 0, 16, 16, shaded(layer.tint, layer.shade ? light : 1.0));
            }
            boolean hot = p.face == hovered;
            if (hot) f.g.fill(0, 0, 16, 16, 0x5AFFFFFF);
            // AutoCAD-style label across the face, dropped when the face is too oblique to read
            if (p.facing > 0.3 || hot) {
                // turn the label a quarter at a time so it reads left-to-right on screen (top/bottom faces spin)
                int quarter = 0;
                double best = -2;
                for (int q = 0; q < 4; q++) {
                    double dx = q == 0 ? 1 : q == 2 ? -1 : 0, dy = q == 1 ? 1 : q == 3 ? -1 : 0;
                    double sx = dx * p.uxp + dy * p.vxp, sy = dx * p.uyp + dy * p.vyp;
                    double score = sx / Math.max(1e-6, Math.sqrt(sx * sx + sy * sy));
                    if (score > best + 1e-3) {
                        best = score;
                        quarter = q;
                    }
                }
                f.g.pose().translate(8, 8);
                f.g.pose().rotate((float) (quarter * Math.PI / 2));
                f.g.pose().translate(-8, -8);
                int tw = f.font.width(p.face.label);
                float k = Math.min(12f / tw, 0.55f);
                float bandH = 9 * k + 1.5f;
                f.g.fill(0, Math.round(8 - bandH / 2), 16, Math.round(8 + bandH / 2), hot ? 0x9010161E : 0x70000000);
                f.g.pose().pushMatrix();
                f.g.pose().translate(8 - tw * k / 2, 8 - 3.5f * k);
                f.g.pose().scale(k, k);
                f.g.text(f.font, p.face.label, 0, 0, hot ? 0xFFFFFFA0 : 0xFFFFFFFF, false);
                f.g.pose().popMatrix();
            }
            f.g.pose().popMatrix();
        }
        // edges: a dark outline per face so the cube reads against bright terrain
        for (Projected p : faces) {
            outline(f, p.ox, p.oy, p.ox + p.uxp, p.oy + p.uyp);
            outline(f, p.ox, p.oy, p.ox + p.vxp, p.oy + p.vyp);
            outline(f, p.ox + p.uxp, p.oy + p.uyp, p.ox + p.uxp + p.vxp, p.oy + p.uyp + p.vyp);
            outline(f, p.ox + p.vxp, p.oy + p.vyp, p.ox + p.uxp + p.vxp, p.oy + p.uyp + p.vyp);
        }
    }

    /** A dark cube edge. */
    private static void outline(Gfx f, double x0, double y0, double x1, double y1) {
        segment(f, x0, y0, x1, y1, Math.max(1.0, f.u * 1.5), 0xC007080A);
    }

    /** A straight line {@code w} physical px wide between two physical-pixel points, as a thin rotated rectangle. */
    static void segment(Gfx f, double x0, double y0, double x1, double y1, double width, int color) {
        double dx = x1 - x0, dy = y1 - y0, len = Math.sqrt(dx * dx + dy * dy);
        if (len < 0.5) return;
        float w = (float) width;
        Matrix3x2f m = new Matrix3x2f((float) (dx / len), (float) (dy / len), (float) (-dy / len), (float) (dx / len), (float) x0, (float) y0);
        f.g.pose().pushMatrix();
        f.g.pose().mul(m);
        f.g.pose().translate(0, -w / 2);
        f.g.pose().scale((float) len, w);
        f.g.fill(0, 0, 1, 1, color);
        f.g.pose().popMatrix();
    }
}
