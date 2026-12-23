package mcbc.tactical;

import mcbc.tactical.area.AreaSelection;
import mcbc.tactical.render.Render3DEvent;
import mcbc.tactical.render.ShapeMode;
import mcbc.tactical.render.Color;
import net.minecraft.core.BlockPos;

/** Draws area-selection state without coupling rendering concerns to the selection model. */
final class AreaSelectionPreviewRenderer {
    // Mine plan overlay colours by MinePlanOverlay category: TARGET, PROTECTED, SKIPPED, UNKNOWN.
    private static final Color[] PLAN_SIDE = {
        new Color(0x7C, 0xFF, 0x9B, 0x00), new Color(0x4D, 0xA6, 0xFF, 0x60),
        new Color(0xFF, 0xB3, 0x47, 0x60), new Color(0xFF, 0x55, 0x55, 0x00)
    };
    private static final Color[] PLAN_LINE = {
        new Color(0x7C, 0xFF, 0x9B, 0xFF), new Color(0x4D, 0xA6, 0xFF, 0xFF),
        new Color(0xFF, 0xB3, 0x47, 0xFF), new Color(0xFF, 0x55, 0x55, 0xFF)
    };
    private static final Color[] PLAN_LINE_DIMMED = {
        new Color(0x7C, 0xFF, 0x9B, 0x50), new Color(0x4D, 0xA6, 0xFF, 0x50),
        new Color(0xFF, 0xB3, 0x47, 0x50), new Color(0xFF, 0x55, 0x55, 0x50)
    };
    private static final ShapeMode[] PLAN_MODE = {ShapeMode.Lines, ShapeMode.Both, ShapeMode.Both, ShapeMode.Lines};

    private AreaSelectionPreviewRenderer() {
    }

    /**
     * Draw one constant-cost box. A completed selection includes translucent sides while an active
     * drag remains an outline, so replacing the selection is visually distinct from confirming it.
     */
    static void render(
        Render3DEvent event,
        AreaSelection selection,
        Color sideColor,
        Color lineColor,
        boolean completed
    ) {
        BlockPos first = selection.firstAnchor().position();
        BlockPos second = selection.secondAnchor().position();

        double minX = Math.min(first.getX(), second.getX());
        double minY = Math.min(first.getY(), second.getY());
        double minZ = Math.min(first.getZ(), second.getZ());

        // AreaSelection bounds are inclusive block coordinates. Convert to an exclusive upper
        // corner in double precision so negative coordinates and Integer.MAX_VALUE do not wrap.
        double maxX = (double) Math.max(first.getX(), second.getX()) + 1.0;
        double maxY = (double) Math.max(first.getY(), second.getY()) + 1.0;
        double maxZ = (double) Math.max(first.getZ(), second.getZ()) + 1.0;

        event.renderer.box(
            minX, minY, minZ,
            maxX, maxY, maxZ,
            sideColor,
            lineColor,
            completed ? ShapeMode.Both : ShapeMode.Lines,
            0
        );
    }

    /**
     * Draw the bounded Mine plan overlay (at most the policy draw cap). Reads prefilled primitive
     * arrays and static colours; allocates nothing. A stale plan is drawn as dim outlines only.
     */
    static void renderPlan(Render3DEvent event, MinePlanOverlay overlay, boolean dimmed) {
        for (int i = 0; i < overlay.count(); i++) {
            int category = overlay.category(i);
            double x = overlay.x(i);
            double y = overlay.y(i);
            double z = overlay.z(i);
            event.renderer.box(
                x, y, z, x + 1.0, y + 1.0, z + 1.0,
                PLAN_SIDE[category],
                dimmed ? PLAN_LINE_DIMMED[category] : PLAN_LINE[category],
                dimmed ? ShapeMode.Lines : PLAN_MODE[category],
                0
            );
        }
    }
}
