package mcbc.testhooks;

/**
 * Inverse of the tactical cursor ray: Minecraft's {@code Camera.NearPlane} maps a normalized device
 * point to {@code forward + up * ndcY - left * ndcX} (camera-relative), and {@code TacticalView.pick}
 * casts the ray through it. This solves {@code d = t * (forward + up * y - left * x)} for a world point.
 * Pure arithmetic over plain doubles so it is testable without a client.
 */
final class ScreenProjection {
    /** Where a world point lands: NDC in [-1, 1] when on screen; {@code inFront} false when behind the camera. */
    record Result(boolean inFront, double ndcX, double ndcY) {
        boolean onScreen() {
            return inFront && ndcX >= -1 && ndcX <= 1 && ndcY >= -1 && ndcY <= 1;
        }

        /** Pixel inside a {@code width x height} surface, origin top-left, matching the pick convention. */
        double pixelX(double width) {
            return (ndcX + 1) / 2 * width;
        }

        double pixelY(double height) {
            return (1 - ndcY) / 2 * height;
        }
    }

    private ScreenProjection() {
    }

    static Result project(double[] cameraPos, double[] forward, double[] left, double[] up, double[] point) {
        double[] d = {point[0] - cameraPos[0], point[1] - cameraPos[1], point[2] - cameraPos[2]};
        double[] negLeft = {-left[0], -left[1], -left[2]};
        // Columns: forward (coefficient t), -left (t * x), up (t * y).
        double det = det(forward, negLeft, up);
        if (Math.abs(det) < 1.0e-12) return new Result(false, 0, 0);
        double t = det(d, negLeft, up) / det;
        double tx = det(forward, d, up) / det;
        double ty = det(forward, negLeft, d) / det;
        if (t <= 1.0e-9) return new Result(false, 0, 0);
        return new Result(true, tx / t, ty / t);
    }

    private static double det(double[] a, double[] b, double[] c) {
        return a[0] * (b[1] * c[2] - b[2] * c[1])
            - b[0] * (a[1] * c[2] - a[2] * c[1])
            + c[0] * (a[1] * b[2] - a[2] * b[1]);
    }
}
