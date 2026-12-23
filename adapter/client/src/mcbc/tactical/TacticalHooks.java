package mcbc.tactical;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import mcbc.tactical.jobs.AreaJobs;
import mcbc.tactical.operation.OperationCatalog;
import mcbc.tactical.render.Render3DEvent;
import mcbc.tactical.render.Renderer3D;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import org.joml.Matrix4fStack;

/**
 * Where the game reaches Tactical View: the key mapping, the client tick, the world and HUD render hooks and the raw
 * input hooks (mixins in {@code mcbc.mixin}). Integrations (the Meteor module) register an {@link Integration} to be
 * told when the view opens and closes. Client thread only.
 */
public final class TacticalHooks {
    /** Something that wants to know when Tactical View opens or closes (e.g. to turn another free camera off). */
    public interface Integration {
        default void beforeOpen() { }

        default void afterClose() { }

        default void stateChanged(boolean open) { }
    }

    private static final List<Integration> INTEGRATIONS = new ArrayList<>();
    private static final Renderer3D RENDERER = new Renderer3D();
    private static KeyMapping key;
    private static boolean initialised;

    private TacticalHooks() { }

    public static void init() {
        if (initialised) return;
        initialised = true;
        var config = FabricLoader.getInstance().getConfigDir();
        TacticalView.INSTANCE.loadSettings(config);
        AreaJobs.initialize(config);
        OperationCatalog.registerLocalExecutors(AreaJobRunner::executable);
        TacticalView.INSTANCE.onStateChange(() -> {
            boolean open = TacticalView.INSTANCE.isActive();
            for (Integration i : INTEGRATIONS) i.stateChanged(open);
        });
        key = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.mcb-client.tactical", InputConstants.KEY_Z, KeyMapping.Category.MISC));
        ClientTickEvents.END_CLIENT_TICK.register(TacticalHooks::tick);
        if (Boolean.getBoolean(mcbc.testhooks.TestHooks.PROPERTY)) mcbc.testhooks.TestHooks.start();
    }

    public static void addIntegration(Integration integration) {
        INTEGRATIONS.add(integration);
    }

    static void beforeOpen() {
        for (Integration i : INTEGRATIONS) i.beforeOpen();
    }

    static void afterClose() {
        for (Integration i : INTEGRATIONS) i.afterClose();
    }

    private static void tick(Minecraft mc) {
        try {
            while (key != null && key.consumeClick()) {
                if (mc.player != null && mc.gui.screen() == null) TacticalView.INSTANCE.toggle();
            }
            TacticalView.INSTANCE.onTick();
        } catch (RuntimeException failure) {
            Log.LOG.error("mcb-client: Tactical View tick failed; closing it", failure);
            try { TacticalView.INSTANCE.close(); } catch (RuntimeException ignored) { }
        }
        AreaJobRunner.INSTANCE.tick(mc);
    }

    // ---- called from the mixins --------------------------------------------------------------------------------------
    public static void renderWorld(GameRenderer renderer) {
        TacticalView view = TacticalView.INSTANCE;
        if (!view.isActive()) return;
        CameraRenderState camera = renderer.gameRenderState().levelRenderState.cameraRenderState;
        Matrix4fStack stack = com.mojang.blaze3d.systems.RenderSystem.getModelViewStack();
        stack.pushMatrix();
        stack.mul(camera.viewRotationMatrix);
        try {
            RENDERER.begin(camera.pos);
            view.onRender(new Render3DEvent(RENDERER));
            RENDERER.end(camera.viewRotationMatrix);
        } catch (RuntimeException failure) {
            Log.LOG.error("mcb-client: Tactical View render failed", failure);
        } finally {
            stack.popMatrix();
        }
    }

    public static void renderHud(GuiGraphicsExtractor graphics) {
        TacticalView.INSTANCE.onWatchHud(graphics);
    }

    public static boolean key(int action, KeyEvent event) {
        TacticalView view = TacticalView.INSTANCE;
        if (view.ownsInput() && action == org.lwjgl.glfw.GLFW.GLFW_PRESS && isToggleKey(event)) {
            view.close();
            return true;
        }
        return view.onKey(action, event);
    }

    /** The Tactical View key (Z unless rebound); it closes the view from inside it too. */
    static boolean isToggleKey(KeyEvent event) {
        return key != null && key.matches(event);
    }

    public static boolean mouseButton(MouseButtonInfo info, int action) {
        return TacticalView.INSTANCE.onMouseButton(info, action);
    }

    public static boolean scroll(double value) {
        return TacticalView.INSTANCE.onScroll(value);
    }

    public static boolean look(double dx, double dy) {
        return TacticalView.INSTANCE.onLook(dx, dy);
    }

    public static boolean cameraDetached() {
        return TacticalView.INSTANCE.isActive();
    }

    public static void leavingWorld() {
        try {
            TacticalView.INSTANCE.close();
        } catch (RuntimeException failure) {
            Log.LOG.error("mcb-client: closing Tactical View on leaving the world failed", failure);
        }
    }

    public static void blockChanged(BlockPos pos) {
        if (TacticalView.INSTANCE.isActive()) TacticalView.INSTANCE.onBlockUpdate(pos);
    }

    public static void chunkLoaded(int x, int z) {
        if (TacticalView.INSTANCE.isActive()) TacticalView.INSTANCE.onChunkData(x, z);
    }
}
