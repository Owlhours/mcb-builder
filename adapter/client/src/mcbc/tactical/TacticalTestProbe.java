package mcbc.tactical;

import mcbc.tactical.jobs.JobRunView;
import mcbc.tactical.area.AreaAnchor;
import mcbc.tactical.area.AreaSelection;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/**
 * Read-only bridge from the test-only control hook ({@code mcbc.testhooks}) into Tactical View.
 * It exposes the text the tactical UI renders and its hit-test geometry without duplicating either:
 * every string comes from the same helpers the render path uses. Client thread only; nothing in the
 * release path references this class.
 */
public final class TacticalTestProbe {
    private TacticalTestProbe() {
    }

    /** The Job Details lines {@link JobDetailLines} renders for {@code run}. */
    public static List<String> jobDetailLines(JobRunView run, boolean compact, Instant now) {
        return JobDetailLines.of(run, compact, now);
    }

    public static Map<String, Object> snapshot() {
        Map<String, Object> json = new LinkedHashMap<>();
        TacticalView view = TacticalView.INSTANCE;
        json.put("moduleActive", view != null && view.isActive());
        if (view == null) return json;
        TacticalScreen screen = view.screen();
        boolean open = screen != null && Minecraft.getInstance().gui.screen() == screen;
        json.put("open", open);
        json.put("watching", view.watching());
        json.put("cameraMode", view.activeView() == null ? null : view.activeView().name());
        json.put("localJobsExpanded", view.localJobsExpanded());
        json.put("queueFeedback", view.queueFeedback());
        if (view.isActive()) {
            json.put("hudTitle", view.hudTitle());
            json.put("hoverText", view.hoverText());
            double[] camera = view.focusAndDistance();
            json.put("focus", List.of(camera[0], camera[1], camera[2]));
            json.put("distance", camera[3]);
            double[] angles = view.yawPitch();
            json.put("yaw", angles[0]);
            json.put("pitch", angles[1]);
            json.put("pivotAnimating", view.pivotAnimating());
        }
        json.put("selection", selection(view.areaSelection()));
        json.put("selectionPreview", selection(view.areaSelectionPreview()));
        if (open || (screen != null && view.watching())) json.put("screen", screen.testSnapshot());
        return json;
    }

    /** Tactical hit-test rectangles in GUI-scaled pixels, or null when Tactical View's screen is not shown. */
    public static Map<String, Object> geometry() {
        TacticalView view = TacticalView.INSTANCE;
        if (view == null) return null;
        TacticalScreen screen = view.screen();
        if (screen == null || (Minecraft.getInstance().gui.screen() != screen && !view.watching())) return null;
        return screen.testGeometry();
    }

    private static Map<String, Object> selection(AreaSelection selection) {
        if (selection == null) return null;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("dimension", selection.dimension().toString());
        json.put("mode", selection.mode().name());
        json.put("first", anchor(selection.firstAnchor()));
        json.put("second", anchor(selection.secondAnchor()));
        json.put("min", pos(selection.min()));
        json.put("max", pos(selection.max()));
        json.put("projected", selection.hasProjectedAnchor());
        return json;
    }

    private static Map<String, Object> anchor(AreaAnchor anchor) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("pos", pos(anchor.position()));
        json.put("source", anchor.source().name());
        return json;
    }

    private static List<Integer> pos(BlockPos pos) {
        return List.of(pos.getX(), pos.getY(), pos.getZ());
    }
}
