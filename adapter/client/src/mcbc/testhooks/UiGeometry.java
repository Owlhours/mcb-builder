package mcbc.testhooks;

import mcbc.tactical.TacticalTestProbe;
import com.mojang.blaze3d.platform.Window;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

/**
 * Where things are on screen, in pixels of the game window ({@code win}) and of the X display
 * ({@code abs}, window position added), so the harness can click real controls with real OS input.
 * Tactical rectangles arrive in GUI-scaled pixels.
 */
final class UiGeometry {
    private UiGeometry() {
    }

    static Map<String, Object> window() {
        Minecraft mc = Minecraft.getInstance();
        Window window = mc.getWindow();
        int[] x = new int[1];
        int[] y = new int[1];
        GLFW.glfwGetWindowPos(window.handle(), x, y);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("x", x[0]);
        json.put("y", y[0]);
        json.put("width", window.getScreenWidth());
        json.put("height", window.getScreenHeight());
        json.put("framebufferWidth", window.getWidth());
        json.put("framebufferHeight", window.getHeight());
        json.put("guiScale", window.getGuiScale());
        json.put("guiWidth", window.getGuiScaledWidth());
        json.put("guiHeight", window.getGuiScaledHeight());
        json.put("cursor", List.of(mc.mouseHandler.xpos(), mc.mouseHandler.ypos()));
        Screen screen = mc.gui.screen();
        json.put("screenClass", screen == null ? null : screen.getClass().getName());
        json.put("screenTitle", screen == null ? null : screen.getTitle().getString());
        return json;
    }

    static Map<String, Object> describe() {
        Minecraft mc = Minecraft.getInstance();
        Map<String, Object> window = window();
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("window", window);
        Window w = mc.getWindow();
        int originX = (Integer) window.get("x");
        int originY = (Integer) window.get("y");
        Map<String, Object> tactical = TacticalTestProbe.geometry();
        if (tactical != null) {
            double scale = w.getScreenWidth() / (double) w.getGuiScaledWidth();
            json.put("tactical", convert(tactical, scale, originX, originY));
        }
        if (tactical == null && mc.gui.screen() != null) {
            double scale = w.getScreenWidth() / (double) w.getGuiScaledWidth();
            List<Object> widgets = new ArrayList<>();
            for (GuiEventListener child : mc.gui.screen().children()) {
                if (!(child instanceof AbstractWidget widget)) continue;
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("type", widget.getClass().getSimpleName());
                entry.put("text", widget.getMessage().getString());
                entry.put("active", widget.isActive());
                entry.put("visible", widget.visible);
                entry.putAll(pixels(widget.getX() * scale, widget.getY() * scale, widget.getWidth() * scale,
                    widget.getHeight() * scale, originX, originY));
                widgets.add(entry);
            }
            json.put("vanilla", widgets);
        }
        return json;
    }

    /** Window pixel of a world point under the current camera (tactical or not). */
    static Map<String, Object> project(double x, double y, double z) {
        Minecraft mc = Minecraft.getInstance();
        Camera camera = mc.gameRenderer.mainCamera();
        Camera.NearPlane plane = camera.getNearPlane(camera.getFov());
        Vec3 tl = plane.getTopLeft();
        Vec3 tr = plane.getTopRight();
        Vec3 bl = plane.getBottomLeft();
        Vec3 br = plane.getBottomRight();
        double[] forward = {(tl.x + br.x) / 2, (tl.y + br.y) / 2, (tl.z + br.z) / 2};
        double[] up = {(tl.x - bl.x) / 2, (tl.y - bl.y) / 2, (tl.z - bl.z) / 2};
        double[] left = {(tl.x - tr.x) / 2, (tl.y - tr.y) / 2, (tl.z - tr.z) / 2};
        Vec3 position = camera.position();
        ScreenProjection.Result result = ScreenProjection.project(
            new double[] {position.x, position.y, position.z}, forward, left, up, new double[] {x, y, z});
        Map<String, Object> window = window();
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("inFront", result.inFront());
        json.put("onScreen", result.onScreen());
        json.put("offscreen", !result.onScreen());
        json.put("ndc", List.of(result.ndcX(), result.ndcY()));
        if (result.inFront()) {
            Window w = mc.getWindow();
            double winX = result.pixelX(w.getScreenWidth());
            double winY = result.pixelY(w.getScreenHeight());
            json.put("gui", List.of(result.pixelX(w.getGuiScaledWidth()), result.pixelY(w.getGuiScaledHeight())));
            json.put("win", List.of(winX, winY));
            json.put("abs", List.of((Integer) window.get("x") + winX, (Integer) window.get("y") + winY));
        }
        json.put("camera", List.of(position.x, position.y, position.z, camera.yRot(), camera.xRot()));
        return json;
    }

    /** Copies a tactical geometry tree, adding window/display pixels to every {x, y, w, h} rectangle. */
    @SuppressWarnings("unchecked")
    private static Object convert(Object value, double scale, int originX, int originY) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) copy.put((String) entry.getKey(), convert(entry.getValue(), scale, originX, originY));
            if (map.get("x") instanceof Integer x && map.get("y") instanceof Integer y
                && map.get("w") instanceof Integer width && map.get("h") instanceof Integer height) {
                copy.putAll(pixels(x * scale, y * scale, width * scale, height * scale, originX, originY));
            }
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>();
            for (Object item : list) copy.add(convert(item, scale, originX, originY));
            return copy;
        }
        return value;
    }

    private static Map<String, Object> pixels(double x, double y, double width, double height, int originX, int originY) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("win", List.of(x, y, width, height));
        json.put("winCenter", List.of(x + width / 2, y + height / 2));
        json.put("absCenter", List.of(originX + x + width / 2, originY + y + height / 2));
        return json;
    }
}
