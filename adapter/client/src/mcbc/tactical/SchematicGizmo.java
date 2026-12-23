package mcbc.tactical;

import mcbc.tactical.render.Renderer3D;
import mcbc.tactical.render.Color;
import mcbc.tactical.render.ShapeMode;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Axiom-style move gizmo for the schematic placement (Axiom is closed source: this recreates its interaction, not its
 * code). Three arrows from the middle of the placement (X red, Y green, Z blue) drag it along that axis; the three small
 * squares between two arrows drag it in that plane; the white centre node drags it in the plane facing the camera.
 * The wheel over an arrow nudges one block along it (wheel up = the way the arrow points); over the centre node or the
 * ghost it pushes the placement away from the camera (wheel up) or pulls it closer, along the world axis nearest to the
 * view direction. Everything snaps to whole blocks. The hovered part is drawn in gold. Client thread only.
 */
final class SchematicGizmo {
    enum Part {
        X(1, 0, 0), Y(0, 1, 0), Z(0, 0, 1), YZ(1, 0, 0), XZ(0, 1, 0), XY(0, 0, 1), CENTER(0, 0, 0);
        /** The axis an arrow points along, or a plane's normal. */
        final int ax, ay, az;
        Part(int ax, int ay, int az) { this.ax = ax; this.ay = ay; this.az = az; }
        boolean arrow() { return ordinal() <= 2; }
        boolean plane() { return ordinal() >= 3 && ordinal() <= 5; }
    }

    private static final double PICK_PX = 14;           // physical pixels from an arrow's line or the centre that still hit
    private static final Color X_COLOR = new Color(232, 72, 72, 255), Y_COLOR = new Color(108, 210, 74, 255),
        Z_COLOR = new Color(72, 132, 240, 255), HOT = new Color(255, 214, 64, 255), CENTER_COLOR = new Color(240, 240, 240, 255);

    private final TacticalView view;
    private Part hover;
    private Part dragging;
    private BlockPos dragStartMin;
    private Vec3 dragOrigin;
    private double dragT0;
    private Vec3 dragHit0, dragNormal;

    SchematicGizmo(TacticalView view) {
        this.view = view;
    }

    Part hover() { return hover; }
    Part dragging() { return dragging; }

    /** The middle of the placement box, where the gizmo sits. */
    private static Vec3 origin(AABB box) {
        return new Vec3((box.minX + box.maxX) / 2, (box.minY + box.maxY) / 2, (box.minZ + box.maxZ) / 2);
    }

    /** Arrow length in blocks: a constant size on screen (about a sixth of the view height), never inside a tiny build. */
    private double length(Vec3 o) {
        double d = view.cameraEye().distanceTo(o);
        return Math.max(1.5, d * 0.16);
    }

    /** Which part is under the cursor (GUI coordinates), or null. */
    Part pick(SchematicPlacement sp, double mx, double my, int guiW, int guiH, double guiScale) {
        AABB box = sp.box();
        if (box == null) return null;
        Vec3 o = origin(box);
        double len = length(o);
        double[] c = screen(o, guiW, guiH);
        if (c == null) return null;
        double tol = PICK_PX / guiScale;
        if (Math.hypot(mx - c[0], my - c[1]) <= tol * 1.1) return Part.CENTER;
        Part best = null;
        double bestD = tol;
        for (Part p : Part.values()) {
            if (!p.arrow()) continue;
            double[] tip = screen(o.add(p.ax * len, p.ay * len, p.az * len), guiW, guiH);
            if (tip == null) continue;
            double d = segmentDistance(mx, my, c[0], c[1], tip[0], tip[1]);
            if (Math.hypot(tip[0] - c[0], tip[1] - c[1]) < tol) continue;   // looking straight down this axis
            if (d < bestD) { bestD = d; best = p; }
        }
        if (best != null) return best;
        for (Part p : Part.values()) {
            if (p.plane()) {
                double[][] q = planeQuad(p, o, len);
                double[][] s = new double[4][];
                boolean ok = true;
                for (int i = 0; i < 4 && ok; i++) ok = (s[i] = screen(new Vec3(q[i][0], q[i][1], q[i][2]), guiW, guiH)) != null;
                if (ok && inside(s, mx, my)) return p;
            }
        }
        return best;
    }

    void updateHover(SchematicPlacement sp, double mx, double my, int guiW, int guiH, double guiScale) {
        if (dragging == null) hover = pick(sp, mx, my, guiW, guiH, guiScale);
    }

    void clearHover() {
        if (dragging == null) hover = null;
    }

    /** Press: starts a drag when the cursor is on a part. */
    boolean begin(SchematicPlacement sp, Vec3[] ray, double mx, double my, int guiW, int guiH, double guiScale) {
        Part p = pick(sp, mx, my, guiW, guiH, guiScale);
        if (p == null) return false;
        AABB box = sp.box();
        dragging = p;
        hover = p;
        dragStartMin = sp.min();
        dragOrigin = origin(box);
        Vec3 dir = ray[1].subtract(ray[0]).normalize();
        if (p.arrow()) {
            dragT0 = lineParameter(ray[0], dir, dragOrigin, new Vec3(p.ax, p.ay, p.az));
            if (Double.isNaN(dragT0)) { dragging = null; return false; }
        } else {
            dragNormal = p == Part.CENTER ? view.forwardVector() : new Vec3(p.ax, p.ay, p.az);
            dragHit0 = planeHit(ray[0], dir, dragOrigin, dragNormal);
            if (dragHit0 == null) { dragging = null; return false; }
        }
        return true;
    }

    void drag(SchematicPlacement sp, Vec3[] ray) {
        if (dragging == null) return;
        Vec3 dir = ray[1].subtract(ray[0]).normalize();
        if (dragging.arrow()) {
            double t = lineParameter(ray[0], dir, dragOrigin, new Vec3(dragging.ax, dragging.ay, dragging.az));
            if (Double.isNaN(t)) return;
            int d = (int) Math.round(t - dragT0);
            sp.moveTo(dragStartMin.offset(dragging.ax * d, dragging.ay * d, dragging.az * d));
            return;
        }
        Vec3 hit = planeHit(ray[0], dir, dragOrigin, dragNormal);
        if (hit == null) return;
        Vec3 delta = hit.subtract(dragHit0);
        // a plane handle keeps its normal axis fixed; the centre node moves on all three
        int dx = dragging.ax == 1 ? 0 : (int) Math.round(delta.x);
        int dy = dragging.ay == 1 ? 0 : (int) Math.round(delta.y);
        int dz = dragging.az == 1 ? 0 : (int) Math.round(delta.z);
        sp.moveTo(dragStartMin.offset(dx, dy, dz));
    }

    void end() {
        dragging = null;
    }

    /**
     * Wheel: one block per notch along the hovered arrow, or, over the centre node or the ghost, away from the camera
     * (wheel up) along the world axis nearest to the view direction. False when the wheel is not the gizmo's.
     */
    boolean scroll(SchematicPlacement sp, Vec3[] ray, double amount, double mx, double my, int guiW, int guiH, double guiScale) {
        AABB box = sp.box();
        if (box == null || amount == 0) return false;
        Part p = pick(sp, mx, my, guiW, guiH, guiScale);
        int n = amount > 0 ? 1 : -1;
        if (p != null && p.arrow()) {
            sp.nudge(p.ax * n, p.ay * n, p.az * n);
            return true;
        }
        boolean overGhost = p == Part.CENTER || box.contains(ray[0]) || box.clip(ray[0], ray[1]).isPresent();
        if (!overGhost) return false;
        int[] a = facingAxis(view.forwardVector());
        sp.nudge(a[0] * n, a[1] * n, a[2] * n);
        return true;
    }

    /** The world axis (signed unit) closest to a direction: "away from the camera" for the wheel. */
    static int[] facingAxis(Vec3 f) {
        double ax = Math.abs(f.x), ay = Math.abs(f.y), az = Math.abs(f.z);
        if (ay >= ax && ay >= az) return new int[] {0, f.y > 0 ? 1 : -1, 0};
        if (ax >= az) return new int[] {f.x > 0 ? 1 : -1, 0, 0};
        return new int[] {0, 0, f.z > 0 ? 1 : -1};
    }

    // ---- drawing ----------------------------------------------------------------------------------------------------
    void render(Renderer3D r, SchematicPlacement sp) {
        AABB box = sp.box();
        if (box == null) return;
        Vec3 o = origin(box);
        double len = length(o);
        double shaft = len * 0.022, headLen = len * 0.24, headR = len * 0.075;
        for (Part p : new Part[] {Part.X, Part.Y, Part.Z}) {
            Color c = p == hover || p == dragging ? HOT : p == Part.X ? X_COLOR : p == Part.Y ? Y_COLOR : Z_COLOR;
            double ex = o.x + p.ax * (len - headLen), ey = o.y + p.ay * (len - headLen), ez = o.z + p.az * (len - headLen);
            r.box(Math.min(o.x, ex) - shaft, Math.min(o.y, ey) - shaft, Math.min(o.z, ez) - shaft,
                Math.max(o.x, ex) + shaft, Math.max(o.y, ey) + shaft, Math.max(o.z, ez) + shaft, c, c, ShapeMode.Sides, 0);
            cone(r, new Vec3(ex, ey, ez), p, headLen, headR, c);
        }
        for (Part p : new Part[] {Part.YZ, Part.XZ, Part.XY}) {
            Color base = p == Part.YZ ? X_COLOR : p == Part.XZ ? Y_COLOR : Z_COLOR;
            Color c = p == hover || p == dragging ? new Color(255, 214, 64, 200) : new Color(base.r, base.g, base.b, 120);
            double[][] q = planeQuad(p, o, len);
            r.quad(q[0][0], q[0][1], q[0][2], q[1][0], q[1][1], q[1][2], q[2][0], q[2][1], q[2][2], q[3][0], q[3][1], q[3][2], c);
            r.quad(q[3][0], q[3][1], q[3][2], q[2][0], q[2][1], q[2][2], q[1][0], q[1][1], q[1][2], q[0][0], q[0][1], q[0][2], c);
        }
        double cr = len * 0.06;
        Color cc = hover == Part.CENTER || dragging == Part.CENTER ? HOT : CENTER_COLOR;
        r.box(o.x - cr, o.y - cr, o.z - cr, o.x + cr, o.y + cr, o.z + cr, cc, cc, ShapeMode.Sides, 0);
    }

    /** A four-sided cone (pyramid) from base centre b along the arrow's axis. */
    private static void cone(Renderer3D r, Vec3 b, Part p, double h, double rad, Color c) {
        Vec3 axis = new Vec3(p.ax, p.ay, p.az);
        Vec3 u = p == Part.Y ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 v = axis.cross(u);
        Vec3 tip = b.add(axis.scale(h));
        Vec3[] k = {b.add(u.scale(rad)).add(v.scale(rad)), b.add(u.scale(-rad)).add(v.scale(rad)),
                    b.add(u.scale(-rad)).add(v.scale(-rad)), b.add(u.scale(rad)).add(v.scale(-rad))};
        for (int i = 0; i < 4; i++) {
            Vec3 a = k[i], d = k[(i + 1) % 4];
            r.quad(a.x, a.y, a.z, d.x, d.y, d.z, tip.x, tip.y, tip.z, tip.x, tip.y, tip.z, c);
            r.quad(tip.x, tip.y, tip.z, tip.x, tip.y, tip.z, d.x, d.y, d.z, a.x, a.y, a.z, c);
        }
        r.quad(k[0].x, k[0].y, k[0].z, k[1].x, k[1].y, k[1].z, k[2].x, k[2].y, k[2].z, k[3].x, k[3].y, k[3].z, c);
        r.quad(k[3].x, k[3].y, k[3].z, k[2].x, k[2].y, k[2].z, k[1].x, k[1].y, k[1].z, k[0].x, k[0].y, k[0].z, c);
    }

    /** The small square of a plane handle, between its two arrows, a quarter of the way out. */
    private static double[][] planeQuad(Part p, Vec3 o, double len) {
        double a = len * 0.22, b = len * 0.40;
        // the two in-plane axes
        int[] u = p == Part.YZ ? new int[] {0, 1, 0} : new int[] {1, 0, 0};
        int[] v = p == Part.XY ? new int[] {0, 1, 0} : new int[] {0, 0, 1};
        double[][] q = new double[4][];
        double[][] uv = {{a, a}, {b, a}, {b, b}, {a, b}};
        for (int i = 0; i < 4; i++)
            q[i] = new double[] {o.x + u[0] * uv[i][0] + v[0] * uv[i][1], o.y + u[1] * uv[i][0] + v[1] * uv[i][1], o.z + u[2] * uv[i][0] + v[2] * uv[i][1]};
        return q;
    }

    // ---- maths -----------------------------------------------------------------------------------------------------
    private double[] screen(Vec3 p, int guiW, int guiH) {
        double[] f = view.project(p.x, p.y, p.z);
        return f == null ? null : new double[] {f[0] * guiW, f[1] * guiH};
    }

    private static double segmentDistance(double px, double py, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
        double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / l2));
        return Math.hypot(px - (ax + t * dx), py - (ay + t * dy));
    }

    private static boolean inside(double[][] q, double x, double y) {
        boolean in = false;
        for (int i = 0, j = q.length - 1; i < q.length; j = i++) {
            if ((q[i][1] > y) != (q[j][1] > y) && x < (q[j][0] - q[i][0]) * (y - q[i][1]) / (q[j][1] - q[i][1]) + q[i][0]) in = !in;
        }
        return in;
    }

    /** The parameter t of the point on line o + t*a nearest to the ray p + s*d (a, d unit), NaN when they are parallel. */
    static double lineParameter(Vec3 p, Vec3 d, Vec3 o, Vec3 a) {
        Vec3 w = o.subtract(p);
        double b = a.dot(d), dd = a.dot(w), e = d.dot(w);
        double denom = 1 - b * b;
        if (Math.abs(denom) < 1e-3) return Double.NaN;
        return (b * e - dd) / denom;
    }

    private static Vec3 planeHit(Vec3 p, Vec3 d, Vec3 o, Vec3 n) {
        double den = d.dot(n);
        if (Math.abs(den) < 1e-4) return null;
        double t = o.subtract(p).dot(n) / den;
        return t <= 0 ? null : p.add(d.scale(t));
    }
}
