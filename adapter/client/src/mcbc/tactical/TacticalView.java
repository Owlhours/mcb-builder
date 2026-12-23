package mcbc.tactical;

import mcbc.Baritones;
import mcbc.TacticalWatch;
import mcbc.tactical.jobs.JobRunView;
import mcbc.tactical.area.AnchorSource;
import mcbc.tactical.area.AreaAnchor;
import mcbc.tactical.area.AreaSelection;
import mcbc.tactical.order.LocalBaritoneOrderSink;
import mcbc.tactical.order.TacticalOrder;
import mcbc.tactical.order.TacticalOrderSink;
import mcbc.tactical.render.Color;
import mcbc.tactical.render.Render3DEvent;
import mcbc.tactical.render.ShapeMode;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import java.time.Clock;
import org.joml.Vector3d;

/**
 * Tactical View: an RTS-like camera over the world, with the schematic placement, area operations and move orders.
 *
 * <p>The camera orbits a shared focus point, so top-down, profile and orbit modes all look at and pan across the same
 * place. It is the view's own detached camera (a {@code Camera} mixin holds the pose, {@link TacticalWatch}); the
 * player stays where it is. The UI emits typed orders through a {@link TacticalOrderSink}. Opened with the Tactical
 * View key (vanilla Controls), or the Meteor module when Meteor is installed. Client thread only.</p>
 */
public final class TacticalView {
    public static final TacticalView INSTANCE = new TacticalView();
    private final Minecraft mc = Minecraft.getInstance();
    private TacticalSettings settings = new TacticalSettings();
    private boolean active;
    private static final float TOP_DOWN_PITCH = 90.0f;
    private static final float PROFILE_PITCH = 0.0f;
    private static final float DEFAULT_ORBIT_PITCH = 45.0f;
    private static final float DEFAULT_ORBIT_YAW = 45.0f;
    /** Orbit pitch range: anything short of looking straight up, down to straight down. */
    private static final float MIN_ORBIT_PITCH = -89.0f;
    private static final float MAX_ORBIT_PITCH = 90.0f;
    /** Closest the camera gets to its pivot; zooming further pushes the pivot forward (dolly through). */
    private static final double MIN_DISTANCE = 3.0;
    private static final double MAX_DISTANCE = 2048.0;
    /** Blocks moved per wheel notch once the camera is dollying through its pivot. */
    private static final double DOLLY_THROUGH_STEP = 2.0;
    /** Fraction of a drag/wheel input applied per 60 Hz frame (three.js OrbitControls dampingFactor, as in mcb-viewer). */
    private static final double DAMPING = 0.15;
    private static final double PIVOT_ANIMATION_SECONDS = 0.25;
    private static final double FACE_ANIMATION_SECONDS = 0.35;
    private static final double FAST_MULTIPLIER = 4.0;

    public enum ViewMode {
        TopDown("Top-down"),
        Profile("Profile"),
        Orbit("Orbit"),
        Freecam("Freecam");

        private final String title;

        ViewMode(String title) {
            this.title = title;
        }

        @Override
        public String toString() {
            return title;
        }
    }

    /** What a plain right-click on terrain does: open the radial menu (default) or send the move order at once. */
    public enum RightClickMode {
        Radial("Radial menu"),
        MoveInstantly("Move instantly");

        private final String title;

        RightClickMode(String title) {
            this.title = title;
        }

        @Override
        public String toString() {
            return title;
        }
    }

    private record CursorPick(BlockPos anchorPosition, boolean projected) {
    }

    private record MoveMarker(BlockPos destination, boolean projected) {
    }

    private static final Color C_hoverColor = new Color(80, 190, 255, 120);
    private static final Color C_projectedColor = new Color(185, 105, 255, 180);
    private static final Color C_orderColor = new Color(255, 170, 35, 210);
    private static final Color C_selectionSideColor = new Color(70, 220, 135, 35);
    private static final Color C_selectionLineColor = new Color(80, 255, 150, 220);
    private static final Color C_projectedSelectionSideColor = new Color(185, 105, 255, 25);
    private static final Color C_projectedSelectionLineColor = new Color(210, 140, 255, 220);
    private final TacticalOrderSink orders;
    /** Mine plan staleness hint and terrain observer, shared by every tactical screen. */
    private final TerrainChangeTracker terrainTracker = new TerrainChangeTracker();
    private final MinePlanSource minePlanSource = new ClientMinePlanSource(Clock.systemUTC());

    private final Vector3d focus = new Vector3d();

    private TacticalScreen screen;
    private boolean deactivating;
    private double distance;
    private double commandPlaneY;
    private float yaw;
    private float pitch;
    private float orbitYaw = DEFAULT_ORBIT_YAW;
    private float orbitPitchValue = DEFAULT_ORBIT_PITCH;
    private ViewMode activeView;
    // Damped mouse input still to be applied (three.js OrbitControls damping, frame-rate independent).
    private double pendingYaw;
    private double pendingPitch;
    private double pendingZoom;
    private final Vector3d pendingPan = new Vector3d();
    // Middle-drag pivot re-centre: the focus glides from pivotFrom to pivotTo while the camera stays put.
    private final Vector3d pivotFrom = new Vector3d();
    private final Vector3d pivotTo = new Vector3d();
    private double pivotElapsed = -1;
    /** View-cube glide: yaw/pitch ease from -> to over {@link #FACE_ANIMATION_SECONDS}; negative when idle. */
    private double faceElapsed = -1;
    private float faceYawFrom, faceYawDelta, facePitchFrom, facePitchTo;
    private long lastFrameNanos;
    private CursorPick hovered;
    private MoveMarker lastDestination;
    private AreaSelection areaSelection;
    private AreaSelection areaSelectionPreview;
    private String queueFeedback = "Ready for local job submission.";
    private final SchematicPlacement schematic = new SchematicPlacement();
    private final SchematicGhost ghost = new SchematicGhost();
    private final SchematicGizmo gizmo = new SchematicGizmo(this);
    private String lastMoveText;
    private boolean lastMoveProjected;
    /** Free camera (key 4): held movement keys, no screen. */
    private boolean flyForward, flyBack, flyLeft, flyRight, flyUp, flyDown, flyFast;
    /** Called when the view opens or closes (the Meteor module follows it). */
    private Runnable onStateChange = () -> { };

    private TacticalView() {
        this(new LocalBaritoneOrderSink());
    }

    TacticalView(TacticalOrderSink orders) {
        this.orders = orders;
    }

    void loadSettings(java.nio.file.Path configDir) {
        settings = TacticalSettings.load(configDir);
    }

    public TacticalSettings settings() {
        return settings;
    }

    public boolean isActive() {
        return active;
    }

    /** Opens or closes the view. */
    public void toggle() {
        if (!active) {
            active = true;
            onActivate();
        }
        else {
            active = false;
            onDeactivate();
        }
        onStateChange.run();
    }

    public void open() {
        if (!active) toggle();
    }

    public void close() {
        if (active) toggle();
    }

    public void onStateChange(Runnable r) {
        onStateChange = r == null ? () -> { } : r;
    }

    void info(String format, Object... args) {
        message(String.format(format, args), net.minecraft.ChatFormatting.GRAY);
    }

    void warning(String format, Object... args) {
        message(String.format(format, args), net.minecraft.ChatFormatting.YELLOW);
    }

    void error(String format, Object... args) {
        message(String.format(format, args), net.minecraft.ChatFormatting.RED);
    }

    private void message(String text, net.minecraft.ChatFormatting colour) {
        Log.LOG.info("[tactical] {}", text);
        if (mc.player != null) mc.player.sendSystemMessage(Component.literal("[Tactical] " + text).withStyle(colour));
    }

    private void onActivate() {
        if (mc.player == null || mc.level == null) {
            error("Join a world before opening Tactical View.");
            toggle();
            return;
        }
        TacticalHooks.beforeOpen();
        focus.set(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ());
        commandPlaneY = mc.player.getY();
        distance = settings.initialDistance;
        orbitYaw = DEFAULT_ORBIT_YAW;
        orbitPitchValue = settings.orbitPitch.floatValue();
        applyViewPreset(settings.viewMode == ViewMode.Freecam ? ViewMode.TopDown : settings.viewMode);
        updateCameraPose();
        if (mc.gui.screen() == null) attachTacticalScreen();
        else {
            // Opened from another screen (the chat's .toggle, Meteor's GUI): that screen closes itself after this
            // returns, which would close the view again. Take over once it has.
            pendingAttach = true;
            mc.execute(() -> {
                if (!active || !pendingAttach) return;
                pendingAttach = false;
                attachTacticalScreen();
            });
        }
    }

    /** The screen is attached on the next client task, after the screen that opened the view has closed. */
    private boolean pendingAttach;

    private void onDeactivate() {
        pendingAttach = false;
        deactivating = true;
        watching = false;
        TacticalInputOwnership.release(this);
        TacticalScreen oldScreen = screen;
        screen = null;
        if (oldScreen != null) TacticalInputOwnership.release(oldScreen);
        if (oldScreen != null && mc.gui.screen() == oldScreen) mc.gui.setScreen(null);
        TacticalWatch.clear();
        hideVanillaHud(false);
        hovered = null;
        areaSelection = null;
        areaSelectionPreview = null;
        radialTarget = null;
        pivotIndicator = null;
        clearFly();
        settings.save();   // view mode, move speed, panel choices: kept for next time
        TacticalHooks.afterClose();
        deactivating = false;
    }

    /** Client tick. */
    void onTick() {
        if (!active) return;
        if (mc.player == null || mc.level == null) {
            close();
            return;
        }
        if (watching) {
            watchTick();
            return;
        }
        if (activeView == ViewMode.Freecam) {
            if (screen != null) detachTacticalScreen();
            return;
        }
        if (pendingAttach) return;
        if (screen == null || mc.gui.screen() != screen) {
            close();
            return;
        }

        if (areaSelection != null && !isCurrentDimension(areaSelection.dimension())) {
            areaSelection = null;
        }
        if (areaSelectionPreview != null && !isCurrentDimension(areaSelectionPreview.dimension())) {
            areaSelectionPreview = null;
        }

        updateCameraPose();

        // A build that is running (or was paused only because this screen was open) is watched screenless.
        mcbc.McbcBridge.JobView job = mcbc.McbcPort.hasJob() ? mcbc.McbcBridge.job() : null;
        if (job != null && ("RUNNING".equals(job.state()) || "NEW".equals(job.state()))) enterWatch(false);
        // An area job this client runs is watched the same way (Baritone needs the real crosshair and inputs).
        else if (AreaJobRunner.INSTANCE.active()) enterWatch(false);
        String outcome = AreaJobRunner.INSTANCE.takeOutcome();
        if (outcome != null && screen != null) screen.hud().say(outcome);
    }

    // ---- watch mode: a schematic build runs while Tactical View keeps its camera and GUI -------------------------
    private boolean watching;
    /** The watch is for an area job (AreaJobRunner), not a schematic build. */
    private boolean watchingArea;
    private int watchButton = -1;
    private double watchLastX = Double.NaN, watchLastY = Double.NaN;

    boolean watching() {
        return watching;
    }

    /**
     * Hands the player to the builder: the screen detached (the builder pauses on any screen) but kept, the mouse
     * released. The camera stays here through {@link TacticalWatch}; the GUI is drawn on the HUD layer and input is
     * forwarded to the kept screen.
     */
    void enterWatch(boolean resume) {
        if (watching || screen == null || activeView == ViewMode.Freecam) return;
        watching = true;
        watchingArea = !mcbc.McbcPort.hasJob() && AreaJobRunner.INSTANCE.current() != null;
        updateCameraPose();
        TacticalScreen kept = screen;
        if (mc.gui.screen() == kept) mc.gui.setScreen(null);
        TacticalInputOwnership.acquire(kept);
        mc.mouseHandler.releaseMouse();
        hideVanillaHud(true);
        mcbc.McbcBridge.JobView job = mcbc.McbcBridge.job();
        if (watchingArea) {
            String refused = resume ? AreaJobRunner.INSTANCE.resume() : null;
            if (refused != null) kept.hud().say(refused);
        }
        else if (resume || (job != null && "PAUSED".equals(job.state()) && job.pauseReason() != null
            && job.pauseReason().startsWith("screen open (TacticalScreen"))) mcbc.McbcBridge.command("resume");
    }

    /** Back to the normal screen. Called when the build ends, or on Esc (which pauses it first). */
    void exitWatch() {
        if (!watching) return;
        watching = false;
        watchButton = -1;
        updateCameraPose();
        if (screen != null) mc.gui.setScreen(screen);
    }

    private void watchTick() {
        if (screen == null) {
            watching = false;
            close();
            return;
        }
        if (watchingArea && mcbc.McbcPort.botDriving()) {
            // a build started some other way took over (the job paused itself): keep watching, now the build;
            // reopening the screen here would pause the builder at once
            watchingArea = false;
            screen.hud().say("A schematic build took over; the area job is paused.");
        }
        if (watchingArea) {
            if (!AreaJobRunner.INSTANCE.active()) {
                exitWatch();
                String outcome = AreaJobRunner.INSTANCE.takeOutcome();
                if (outcome != null) screen.hud().say(outcome);
                return;
            }
        }
        else if (!mcbc.McbcPort.hasJob()) {
            mcbc.McbcBridge.JobView job = mcbc.McbcBridge.job();
            exitWatch();
            if (job != null && Boolean.TRUE.equals(job.pass())) schematic.clear();
            if (job != null) screen.hud().say(job.pass() == null ? "Build ended: " + job.endText()
                : job.pass() ? "Build finished: PASS" : "Build finished: FAIL (" + job.endText() + ")");
            return;
        }
        if (mc.gui.screen() == null && mc.mouseHandler.isMouseGrabbed()) mc.mouseHandler.releaseMouse();
        if (areaSelection != null && !isCurrentDimension(areaSelection.dimension())) areaSelection = null;
    }

    /** Per frame while watching: the drag and hover a screen would get from the mouse handler. */
    private void watchFrame() {
        if (mc.gui.screen() != null) return;
        double x = mc.mouseHandler.getScaledXPos(mc.getWindow()), y = mc.mouseHandler.getScaledYPos(mc.getWindow());
        if (!Double.isNaN(watchLastX) && (x != watchLastX || y != watchLastY)) {
            if (watchButton >= 0) screen.mouseDragged(new MouseButtonEvent(x, y, new MouseButtonInfo(watchButton, 0)), x - watchLastX, y - watchLastY);
            else screen.mouseMoved(x, y);
        }
        watchLastX = x;
        watchLastY = y;
    }

    /** True while the view takes keys and mouse without a screen of its own: watching, or the free camera. */
    boolean ownsInput() {
        return active && mc.gui.screen() == null && ((watching && screen != null) || activeView == ViewMode.Freecam);
    }

    /** A mouse button while the view owns input; true = consumed. */
    boolean onMouseButton(MouseButtonInfo info, int action) {
        if (!ownsInput()) return false;
        if (activeView == ViewMode.Freecam) return true;
        double x = mc.mouseHandler.getScaledXPos(mc.getWindow()), y = mc.mouseHandler.getScaledYPos(mc.getWindow());
        MouseButtonEvent click = new MouseButtonEvent(x, y, info);
        if (action == org.lwjgl.glfw.GLFW.GLFW_PRESS) {
            if (watchButton >= 0) return true;
            watchButton = info.button();
            screen.mouseClicked(click, false);
        }
        else if (action == org.lwjgl.glfw.GLFW.GLFW_RELEASE && info.button() == watchButton) {
            watchButton = -1;
            screen.mouseReleased(click);
        }
        return true;
    }

    boolean onScroll(double value) {
        if (!ownsInput()) return false;
        if (activeView == ViewMode.Freecam) {
            adjustMoveSpeed(value);
            return true;
        }
        screen.mouseScrolled(mc.mouseHandler.getScaledXPos(mc.getWindow()), mc.mouseHandler.getScaledYPos(mc.getWindow()), 0, value);
        return true;
    }

    /** Mouse look in the free camera; true = consumed (the player does not turn). */
    boolean onLook(double dx, double dy) {
        if (!active || activeView != ViewMode.Freecam || mc.gui.screen() != null) return false;
        double f = mc.options.sensitivity().get() * 0.6 + 0.2;
        double k = f * f * f * 8.0 * 0.15;
        yaw = wrapDegrees((float) (yaw + dx * k));
        pitch = clamp((float) (pitch + dy * k * (mc.options.invertMouseY().get() ? -1 : 1)), -90, 90);
        updateCameraPose();
        return true;
    }

    /** Every key goes to the tactical screen (watching) or the free camera, none to the player. True = consumed. */
    boolean onKey(int action, KeyEvent event) {
        if (!ownsInput()) return false;
        int key = event.key();
        if (key >= InputConstants.KEY_F1 && key <= InputConstants.KEY_F12) return false;   // screenshots, debug
        if (activeView == ViewMode.Freecam) {
            flyKey(action, event);
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE) {
            if (action == org.lwjgl.glfw.GLFW.GLFW_PRESS) {
                if (watchingArea) {
                    AreaJobRunner.INSTANCE.pause("from Tactical View");
                    exitWatch();
                    screen.hud().say("Job paused; you have the controls. Resume from the bottom bar or Jobs.");
                }
                else {
                    mcbc.McbcBridge.command("pause");
                    exitWatch();
                    screen.hud().say("Build paused. Resume from the bottom bar.");
                }
            }
            return true;
        }
        if (action == org.lwjgl.glfw.GLFW.GLFW_RELEASE) screen.keyReleased(event);
        else screen.keyPressed(event);
        return true;
    }

    /** The GUI on the HUD layer while watching. */
    void onWatchHud(net.minecraft.client.gui.GuiGraphicsExtractor graphics) {
        if (active && watching && screen != null && mc.gui.screen() == null) screen.renderHud(graphics);
    }

    // ---- free camera (key 4): fly with the movement keys and the mouse; 1/2/3 back to the tactical views, Esc exits
    private void flyKey(int action, KeyEvent event) {
        boolean down = action != org.lwjgl.glfw.GLFW.GLFW_RELEASE;
        int key = event.key();
        if (action == org.lwjgl.glfw.GLFW.GLFW_PRESS) {
            if (key == InputConstants.KEY_ESCAPE) {
                close();
                return;
            }
            ViewMode mode = switch (key) {
                case InputConstants.KEY_1 -> ViewMode.TopDown;
                case InputConstants.KEY_2 -> ViewMode.Profile;
                case InputConstants.KEY_3 -> ViewMode.Orbit;
                default -> null;
            };
            if (mode != null) {
                resumeTacticalView(mode);
                return;
            }
        }
        if (mc.options.keyUp.matches(event)) flyForward = down;
        else if (mc.options.keyDown.matches(event)) flyBack = down;
        else if (mc.options.keyLeft.matches(event)) flyLeft = down;
        else if (mc.options.keyRight.matches(event)) flyRight = down;
        else if (mc.options.keyJump.matches(event)) flyUp = down;
        else if (mc.options.keyShift.matches(event)) flyDown = down;
        else if (mc.options.keySprint.matches(event)) flyFast = down;
    }

    private void clearFly() {
        flyForward = flyBack = flyLeft = flyRight = flyUp = flyDown = flyFast = false;
    }

    private void flyFrame(double dt) {
        double advance = (flyForward ? 1 : 0) - (flyBack ? 1 : 0);
        double strafe = (flyRight ? 1 : 0) - (flyLeft ? 1 : 0);
        double vertical = (flyUp ? 1 : 0) - (flyDown ? 1 : 0);
        if ((advance == 0 && strafe == 0 && vertical == 0) || dt <= 0) return;
        Vec3 f = forward();
        double yawRad = Math.toRadians(yaw);
        double rx = -Math.cos(yawRad), rz = -Math.sin(yawRad);
        double dx = f.x * advance - rx * strafe, dy = f.y * advance + vertical, dz = f.z * advance - rz * strafe;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length < 1.0e-6) return;
        double speed = 10 * settings.moveSpeed * (flyFast ? FAST_MULTIPLIER : 1) * dt / length;
        focus.add(dx * speed, dy * speed, dz * speed);
        updateCameraPose();
    }

    /**
     * Per-render-frame camera integration: held movement keys, the pivot glide, and damped drag/wheel input.
     * Runs at render framerate so motion is smooth instead of stepping at 20 TPS.
     */
    private void frame() {
        long now = System.nanoTime();
        double dt = lastFrameNanos == 0 ? 0 : Math.min(0.1, (now - lastFrameNanos) / 1.0e9);
        lastFrameNanos = now;
        if (!active) return;
        if (activeView == ViewMode.Freecam) {
            clearPendingCamera();
            flyFrame(dt);
            return;
        }
        if (screen == null) {
            clearPendingCamera();
            return;
        }
        if (watching) watchFrame();

        if (faceElapsed >= 0) {
            faceElapsed += dt;
            double k = Math.min(1, faceElapsed / FACE_ANIMATION_SECONDS);
            double e = k * k * (3 - 2 * k);
            orbitYaw = wrapDegrees((float) (faceYawFrom + faceYawDelta * e));
            orbitPitchValue = clamp((float) (facePitchFrom + (facePitchTo - facePitchFrom) * e), MIN_ORBIT_PITCH, MAX_ORBIT_PITCH);
            yaw = orbitYaw;
            pitch = orbitPitchValue;
            if (k >= 1) faceElapsed = -1;
        }

        if (pivotElapsed >= 0) {
            pivotElapsed += dt;
            double k = Math.min(1, pivotElapsed / PIVOT_ANIMATION_SECONDS);
            double e = k * k * (3 - 2 * k);
            Vector3d camera = cameraPosition();
            focus.set(pivotFrom).lerp(pivotTo, e);
            lookFrom(camera);
            if (k >= 1) pivotElapsed = -1;
        }

        moveWithKeys(dt);

        double alpha = 1 - Math.pow(1 - DAMPING, dt * 60);
        if (pendingYaw != 0 || pendingPitch != 0) {
            double dyaw = settle(pendingYaw, alpha);
            double dpitch = settle(pendingPitch, alpha);
            pendingYaw -= dyaw;
            pendingPitch -= dpitch;
            orbitYaw = wrapDegrees(orbitYaw + (float) dyaw);
            orbitPitchValue = clamp(orbitPitchValue + (float) dpitch, MIN_ORBIT_PITCH, MAX_ORBIT_PITCH);
            if (activeView == ViewMode.Orbit) {
                yaw = orbitYaw;
                pitch = orbitPitchValue;
            }
        }
        if (pendingPan.lengthSquared() > 0) {
            double f = pendingPan.lengthSquared() < 1.0e-8 ? 1 : alpha;
            focus.add(pendingPan.x * f, pendingPan.y * f, pendingPan.z * f);
            pendingPan.mul(1 - f);
        }
        if (pendingZoom != 0) {
            double notches = settle(pendingZoom, alpha);
            pendingZoom -= notches;
            applyZoom(notches);
        }

        updateCameraPose();
    }

    private static double settle(double pending, double alpha) {
        return Math.abs(pending) < 1.0e-4 ? pending : pending * alpha;
    }

    private void clearPendingCamera() {
        pendingYaw = 0;
        pendingPitch = 0;
        pendingZoom = 0;
        pendingPan.zero();
        pivotElapsed = -1;
        faceElapsed = -1;
    }

    private void moveWithKeys(double dt) {
        double advance = screen.advance();
        double strafe = screen.strafe();
        double vertical = screen.vertical();
        if ((advance == 0 && strafe == 0 && vertical == 0) || dt <= 0) return;

        // W/S follow the view's horizontal heading so top-down and orbit move across the map, not into it.
        double yawRad = Math.toRadians(yaw);
        double dx = -Math.sin(yawRad) * advance - Math.cos(yawRad) * strafe;
        double dz = Math.cos(yawRad) * advance - Math.sin(yawRad) * strafe;
        double length = Math.sqrt(dx * dx + dz * dz + vertical * vertical);
        if (length < 1.0e-6) return;

        double speed = (8 + distance * 0.4) * settings.moveSpeed * (screen.fast() ? FAST_MULTIPLIER : 1) * dt / length;
        focus.add(dx * speed, vertical * speed, dz * speed);
        commandPlaneY += vertical * speed;
        pivotElapsed = -1;
    }

    private void applyZoom(double notches) {
        double factor = Math.pow(1 - settings.zoomPercent / 100.0, notches);
        double next = distance * factor;
        if (notches > 0 && next < MIN_DISTANCE) {
            // Dolly through: past the pivot the camera keeps moving forward at a fixed rate and carries the
            // pivot with it, instead of creeping ever slower towards it.
            double through = Math.max(0, distance - MIN_DISTANCE);
            double rest = notches - (through > 0 ? Math.log(MIN_DISTANCE / distance) / Math.log(1 - settings.zoomPercent / 100.0) : 0);
            Vector3d camera = cameraPosition();
            Vec3 forward = forward();
            double push = through + Math.max(0, rest) * DOLLY_THROUGH_STEP;
            camera.add(forward.x * push, forward.y * push, forward.z * push);
            focus.set(camera.x + forward.x * MIN_DISTANCE, camera.y + forward.y * MIN_DISTANCE, camera.z + forward.z * MIN_DISTANCE);
            distance = MIN_DISTANCE;
            pivotElapsed = -1;
            return;
        }
        distance = Math.max(MIN_DISTANCE, Math.min(next, MAX_DISTANCE));
    }

    /** Look direction in double precision (Vec3.directionFromRotation uses Mth's sine table, which drifts here). */
    /** The view direction (unit), for the schematic gizmo. */
    Vec3 forwardVector() {
        return forward();
    }

    Vec3 cameraEye() {
        return mc.gameRenderer.mainCamera().position();
    }

    private Vec3 forward() {
        double yawRad = Math.toRadians(yaw);
        double pitchRad = Math.toRadians(pitch);
        double horizontal = Math.cos(pitchRad);
        return new Vec3(-Math.sin(yawRad) * horizontal, -Math.sin(pitchRad), Math.cos(yawRad) * horizontal);
    }

    private Vector3d cameraPosition() {
        Vec3 forward = forward();
        return new Vector3d(focus.x - forward.x * distance, focus.y - forward.y * distance, focus.z - forward.z * distance);
    }

    /** Re-aims the camera from {@code camera} at the current focus (keeps the camera where it is). */
    private void lookFrom(Vector3d camera) {
        double dx = focus.x - camera.x;
        double dy = focus.y - camera.y;
        double dz = focus.z - camera.z;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length < 1.0e-6) return;
        distance = length;
        orbitYaw = wrapDegrees((float) Math.toDegrees(Math.atan2(-dx, dz)));
        orbitPitchValue = clamp((float) -Math.toDegrees(Math.asin(dy / length)), MIN_ORBIT_PITCH, MAX_ORBIT_PITCH);
        yaw = orbitYaw;
        pitch = orbitPitchValue;
    }

    private void updateCameraPose() {
        Vec3 forward = forward();
        double x = focus.x - forward.x * distance;
        double y = focus.y - forward.y * distance;
        double z = focus.z - forward.z * distance;
        // Updated every render frame, so there is no tick interpolation.
        if (active) TacticalWatch.set(x, y, z, yaw, pitch);
    }

    private void applyViewPreset(ViewMode mode) {
        activeView = mode;
        clearPendingCamera();

        switch (mode) {
            case TopDown -> {
                yaw = 0;
                pitch = TOP_DOWN_PITCH;
            }
            case Profile -> {
                yaw = 0;
                pitch = PROFILE_PITCH;
            }
            case Orbit -> {
                yaw = orbitYaw;
                pitch = orbitPitchValue;
            }
            case Freecam -> {
                // the free camera keeps the current pose
            }
        }
    }

    void selectView(ViewMode mode) {
        settings.viewMode = mode;

        if (mode == ViewMode.Freecam) {
            enterFreecamMode();
            return;
        }

        if (activeView == ViewMode.Freecam) {
            resumeTacticalView(mode);
            return;
        }

        applyViewPreset(mode);
        updateCameraPose();
    }

    private void enterFreecamMode() {
        activeView = ViewMode.Freecam;
        TacticalInputOwnership.release(this);
        hovered = null;
        cancelAreaSelection();
        clearFly();
        detachTacticalScreen();
        info("Free camera: fly with the movement keys and the mouse (sprint = faster, wheel = speed). 1, 2 or 3 return to Tactical View; Esc closes it.");
    }

    private void resumeTacticalView(ViewMode mode) {
        if (mc.player == null) return;
        clearFly();
        // keep the camera where the free flight left it: the focus goes in front of it
        Vector3d camera = cameraPosition();
        applyViewPreset(mode);
        Vec3 forward = forward();
        focus.set(camera.x + forward.x * distance, camera.y + forward.y * distance, camera.z + forward.z * distance);
        commandPlaneY = mc.player.getY();
        updateCameraPose();
        attachTacticalScreen();
    }

    /** True when this view hid the vanilla HUD and owes it back. */
    private boolean hidVanillaHud;

    /** The vanilla HUD (hotbar, hearts, crosshair) would sit under the bottom bar: hidden while the GUI shows. */
    private void hideVanillaHud(boolean hide) {
        net.minecraft.client.gui.Hud hud = mc.gui.hud;
        if (hide && !hidVanillaHud && !hud.isHidden()) {
            hud.toggle();
            hidVanillaHud = true;
        }
        else if (!hide && hidVanillaHud) {
            if (hud.isHidden()) hud.toggle();
            hidVanillaHud = false;
        }
    }

    private void attachTacticalScreen() {
        hideVanillaHud(true);
        TacticalScreen nextScreen = new TacticalScreen(this);
        screen = nextScreen;
        mc.gui.setScreen(nextScreen);
    }

    private void detachTacticalScreen() {
        hideVanillaHud(false);
        TacticalScreen oldScreen = screen;
        screen = null;
        if (oldScreen != null && mc.gui.screen() == oldScreen) mc.gui.setScreen(null);
    }

    /** Top-down and profile become Orbit at their current angles, so a rotate starts where the view is. */
    private void enterOrbitInPlace() {
        if (activeView == ViewMode.Orbit) return;
        orbitYaw = yaw;
        orbitPitchValue = clamp(pitch, MIN_ORBIT_PITCH, MAX_ORBIT_PITCH);
        activeView = ViewMode.Orbit;
        settings.viewMode = ViewMode.Orbit;
    }

    /** Left drag (or middle drag on a block): a full GUI-height drag turns 360 degrees, as in OrbitControls. */
    void rotate(double deltaX, double deltaY, int guiHeight) {
        if (activeView == ViewMode.Freecam || guiHeight <= 0) return;
        enterOrbitInPlace();
        faceElapsed = -1;
        pendingYaw += 360.0 * deltaX / guiHeight;
        pendingPitch += 360.0 * deltaY / guiHeight;
    }

    /** Right drag (or middle drag on empty space): the world under the cursor follows the cursor at pivot depth. */
    void pan(double deltaX, double deltaY, int guiHeight) {
        if (activeView == ViewMode.Freecam || guiHeight <= 0) return;
        double fov = Math.toRadians(mc.gameRenderer.mainCamera().getFov());
        double perPixel = 2 * distance * Math.tan(fov / 2) / guiHeight;
        double yawRad = Math.toRadians(yaw);
        // Camera basis: right = (-cos yaw, 0, -sin yaw); up = right x forward.
        double rx = -Math.cos(yawRad), rz = -Math.sin(yawRad);
        Vec3 f = forward();
        double upX = 0 * f.z - rz * f.y;
        double upY = rz * f.x - rx * f.z;
        double upZ = rx * f.y - 0 * f.x;
        pendingPan.add(
            (-rx * deltaX + upX * deltaY) * perPixel,
            (upY * deltaY) * perPixel,
            (-rz * deltaX + upZ * deltaY) * perPixel
        );
    }

    /**
     * Middle press: on loaded terrain that block becomes the pivot (glides there in 250 ms, camera stays put) and
     * the drag rotates around it. Returns false on empty space, where the middle drag pans instead.
     */
    boolean pivotAt(double mouseX, double mouseY, int width, int height) {
        if (activeView == ViewMode.Freecam) return false;
        CursorPick pick = pick(mouseX, mouseY, width, height);
        if (pick == null || pick.projected()) return false;
        enterOrbitInPlace();
        BlockPos block = pick.anchorPosition();
        pivotFrom.set(focus);
        pivotTo.set(block.getX() + 0.5, block.getY() + 0.5, block.getZ() + 0.5);
        pivotElapsed = 0;
        pivotIndicator = block;
        pivotClicks++;
        mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
            net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0f));
        return true;
    }

    /** The block a middle drag is orbiting (outlined, with the vanilla crosshair on it); null when not orbiting. */
    private BlockPos pivotIndicator;
    /** Pivot takes since activation (each plays the click), for the test hook. */
    private int pivotClicks;
    /** The block the radial menu was opened on (outlined while the menu shows). */
    private BlockPos radialTarget;

    BlockPos pivotIndicator() { return pivotIndicator; }
    int pivotClicks() { return pivotClicks; }
    void endPivotIndicator() { pivotIndicator = null; }
    BlockPos radialTarget() { return radialTarget; }
    void setRadialTarget(BlockPos pos) { radialTarget = pos; }
    RightClickMode rightClickMode() { return settings.rightClick; }

    void setRightClickMode(RightClickMode mode) {
        settings.rightClick = mode;
        settings.save();
    }

    /** Radial "Orbit this block": the pivot glides to the block as a middle press does, without the drag. */
    void orbitBlock(BlockPos block) {
        if (activeView == ViewMode.Freecam) return;
        enterOrbitInPlace();
        pivotFrom.set(focus);
        pivotTo.set(block.getX() + 0.5, block.getY() + 0.5, block.getZ() + 0.5);
        pivotElapsed = 0;
    }

    boolean isContainer(BlockPos pos) {
        return mcbc.McbcBridge.isContainer(pos);   // what the builder accepts as a supply container
    }

    boolean isSupply(BlockPos pos) {
        return mcbc.McbcBridge.supplyAt(pos) != null;
    }

    /**
     * View cube: glide (orbiting the pivot, camera distance kept) until the camera looks at the pivot with
     * {@code targetYaw}/{@code targetPitch}. Leaves top-down/profile for Orbit, as a rotate drag does.
     */
    void lookFromAngles(float targetYaw, float targetPitch) {
        if (activeView == ViewMode.Freecam) return;
        enterOrbitInPlace();
        pendingYaw = 0;
        pendingPitch = 0;
        faceYawFrom = yaw;
        faceYawDelta = wrapDegrees(targetYaw - yaw);
        facePitchFrom = pitch;
        facePitchTo = clamp(targetPitch, MIN_ORBIT_PITCH, MAX_ORBIT_PITCH);
        faceElapsed = 0;
    }

    boolean faceAnimating() {
        return faceElapsed >= 0;
    }

    net.minecraft.world.level.block.Block cubeBlock() {
        return settings.cubeBlock;
    }

    /** Sets the cube's skin and saves the module config now, so the choice survives a crash or a killed client. */
    void setCubeBlock(net.minecraft.world.level.block.Block block) {
        settings.cubeBlock = block;
        settings.save();
    }

    void recenter() {
        if (mc.player == null) return;
        clearPendingCamera();
        focus.set(mc.player.getX(), mc.player.getEyeY(), mc.player.getZ());
        commandPlaneY = mc.player.getY();
        updateCameraPose();
    }

    void zoom(double wheelAmount) {
        if (wheelAmount == 0 || activeView == ViewMode.Freecam) return;
        pendingZoom += wheelAmount;
    }

    void adjustMoveSpeed(double wheelAmount) {
        if (wheelAmount == 0) return;

        double adjusted = settings.moveSpeed * Math.pow(1.25, wheelAmount);
        settings.moveSpeed = Math.max(0.1, Math.min(adjusted, 10));
    }

    void updateHover(double mouseX, double mouseY, int width, int height) {
        hovered = pick(mouseX, mouseY, width, height);
    }

    AreaAnchor updateHoverAndResolveAreaAnchor(double mouseX, double mouseY, int width, int height) {
        hovered = pick(mouseX, mouseY, width, height);
        return anchorFor(hovered);
    }

    void issueMove(AreaAnchor anchor) {
        if (activeView == ViewMode.Freecam) return;

        // Both loaded and projected clicks name a column. GoalXZ is resilient when terrain height
        // is unknown, stale, or changes while Baritone approaches the destination.
        BlockPos destination = anchor.projected() ? anchor.position() : anchor.position().above();
        boolean projected = anchor.projected();
        String blocked = !Baritones.present() ? "move orders need Baritone" : PlayerDrive.moveBlocker();
        if (blocked != null) {
            // one driver at a time: the player stays with the build / area job
            String msg = "Move order refused: " + blocked + ".";
            warning(msg);
            if (screen != null) screen.hud().say(msg);
            return;
        }
        if (!orders.submit(new TacticalOrder.Move(destination, true))) {
            error("Move order rejected by Baritone.");
            return;
        }

        lastDestination = new MoveMarker(destination, projected);
        lastMoveText = (projected ? "Moving to (estimated) " : "Moving to ") + destination.getX() + " " + destination.getY() + " " + destination.getZ();
        lastMoveProjected = projected;
        String kind = projected ? "Projected move order" : "Move order";
        info("%s: %d, %d, %d", kind, destination.getX(), destination.getY(), destination.getZ());
    }

    // ---- move orders go to the local player (an order sink could route them elsewhere) ----
    private final boolean selfSelected = true;
    boolean selfSelected() { return selfSelected; }
    String lastMoveText() { return lastMoveText; }
    BlockPos lastDestinationPos() { return lastDestination == null ? null : lastDestination.destination(); }
    boolean lastMoveProjected() { return lastMoveProjected; }

    boolean selfPathing() {
        try {
            return PlayerDrive.pathing();
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    // ---- schematic placement ----
    SchematicPlacement schematic() { return schematic; }
    SchematicGizmo gizmo() { return gizmo; }
    SchematicGhost ghost() { return ghost; }

    void pickSchematic(String name) {
        schematic.pick(name, BlockPos.containing(focus.x, focus.y, focus.z));
    }

    /** First press: the builder's dry run; a second press within 60 s confirms (the builder's own gate). */
    void startSchematic() {
        if (!schematic.placing() || schematic.min() == null) return;
        if (mcbc.McbcPort.hasJob()) {
            error("A build is already running; stop it first.");
            return;
        }
        String blocked = PlayerDrive.buildBlocker();
        if (blocked != null) {
            String msg = "Build not started: " + blocked + ".";
            warning(msg);
            if (screen != null) screen.hud().say(msg);
            return;
        }
        boolean confirming = mcbc.McbcBridge.dryRunPending(schematic.info(), schematic.min());
        // the builder cancels Baritone itself when it starts; say so when that ends a move order
        if (confirming && PlayerDrive.moving() && screen != null) screen.hud().say("Move order cancelled: the build takes the player.");
        mcbc.McbcBridge.command("build " + mcbc.McbcBridge.buildArgs(schematic.info(), schematic.min()));
        if (confirming && mcbc.McbcPort.hasJob()) {
            // the placement stays until the build passes: a build that stops at once (short of materials ...) can be
            // started again from the same spot
            enterWatch(false);
        }
        else if (confirming && screen != null) {
            // the builder refused to start (short of materials, unloaded site ...): say why, not only in the chat
            mcbc.McbcBridge.JobView last = mcbc.McbcBridge.job();
            if (last != null && last.endText() != null) screen.hud().say(last.endText());
        }
    }

    void exit() {
        close();
    }

    double moveSpeedValue() {
        return settings.moveSpeed;
    }

    BlockPos hoveredBlock() {
        return hovered == null ? null : hovered.anchorPosition();
    }

    boolean hoveredProjected() {
        return hovered != null && hovered.projected();
    }

    /** World point to window fractions (0..1, y down) under the current camera, or null when behind it. */
    double[] project(double x, double y, double z) {
        Camera camera = mc.gameRenderer.mainCamera();
        Vec3 cam = camera.position();
        Vec3 f = forward();
        double yawRad = Math.toRadians(yaw);
        double rx = -Math.cos(yawRad), rz = -Math.sin(yawRad);
        double ux = -rz * f.y, uy = rz * f.x - rx * f.z, uz = rx * f.y;
        double dx = x - cam.x, dy = y - cam.y, dz = z - cam.z;
        double depth = dx * f.x + dy * f.y + dz * f.z;
        if (depth < 0.1) return null;
        double t = Math.tan(Math.toRadians(camera.getFov()) / 2);
        double aspect = mc.getWindow().getWidth() / (double) Math.max(1, mc.getWindow().getHeight());
        double nx = (dx * rx + dz * rz) / (depth * t * aspect);
        double ny = (dx * ux + dy * uy + dz * uz) / (depth * t);
        return new double[] {(nx + 1) / 2, (1 - ny) / 2};
    }

    /** The cursor ray (start, end) through a GUI pixel, for grabbing the schematic ghost. */
    Vec3[] cursorRay(double mouseX, double mouseY, int width, int height) {
        Camera camera = mc.gameRenderer.mainCamera();
        float ndcX = (float) (mouseX / width * 2.0 - 1.0);
        float ndcY = (float) (1.0 - mouseY / height * 2.0);
        Vec3 direction = camera.getNearPlane(camera.getFov()).getPointOnPlane(ndcX, ndcY).normalize();
        Vec3 start = camera.position();
        return new Vec3[] {start, start.add(direction.scale(settings.rayDistance))};
    }

    /** The block (or projected ground point) under a GUI pixel. */
    BlockPos pickBlock(double mouseX, double mouseY, int width, int height) {
        CursorPick p = pick(mouseX, mouseY, width, height);
        return p == null ? null : p.anchorPosition();
    }

    AreaAnchor resolveAreaAnchor(double mouseX, double mouseY, int width, int height) {
        return anchorFor(pick(mouseX, mouseY, width, height));
    }

    private static AreaAnchor anchorFor(CursorPick pick) {
        if (pick == null) return null;

        AnchorSource source = pick.projected()
            ? AnchorSource.REFERENCE_PLANE
            : AnchorSource.LOADED_GEOMETRY;
        return new AreaAnchor(pick.anchorPosition(), source);
    }

    Identifier currentDimension() {
        return mc.level == null ? null : mc.level.dimension().identifier();
    }

    boolean isCurrentDimension(Identifier dimension) {
        return dimension != null && dimension.equals(currentDimension());
    }

    void acceptAreaSelection(AreaSelection selection) {
        if (!isCurrentDimension(selection.dimension())) return;

        areaSelection = selection;
        areaSelectionPreview = null;
        BlockPos min = selection.min();
        BlockPos max = selection.max();
        String kind = selection.hasProjectedAnchor() ? "projected/mixed" : "loaded";
        info(
            "Area selected (%s): %d, %d, %d to %d, %d, %d",
            kind,
            min.getX(), min.getY(), min.getZ(),
            max.getX(), max.getY(), max.getZ()
        );
    }

    AreaSelection areaSelection() {
        return areaSelection;
    }

    void cancelAreaSelection() {
        areaSelection = null;
        areaSelectionPreview = null;
    }

    void reportQueued(JobRunView run) {
        settings.localJobsExpanded = true;
        queueFeedback = MinePlanLines.queuedFeedback(run);
        info("Queued local run %s (%s).", run.id().value(), run.operationKey().typeId().value());
    }

    TerrainChangeTracker terrainTracker() {
        return terrainTracker;
    }

    MinePlanSource minePlanSource() {
        return minePlanSource;
    }

    // The events are pooled/short-lived: read coordinates immediately and keep no reference.
    /** A block changed in the client world (Mine plan staleness). */
    void onBlockUpdate(BlockPos pos) {
        terrainTracker.blockChanged(pos.getX(), pos.getY(), pos.getZ());
    }

    /** A chunk arrived from the server. */
    void onChunkData(int chunkX, int chunkZ) {
        terrainTracker.chunkReplaced(chunkX << 4, chunkZ << 4);
    }

    void reportCancelled(JobRunView run) {
        queueFeedback = "Cancelled " + run.operationKey().typeId().value() + ".";
        info("Cancelled job %s.", run.id().value());
    }

    void reportQueueRejected(String reason) {
        queueFeedback = reason;
        error("%s", reason);
    }

    double panelOpacity() {
        return settings.panelOpacity;
    }

    boolean localJobsExpanded() {
        return settings.localJobsExpanded;
    }

    void toggleLocalJobsExpanded() {
        settings.localJobsExpanded = !settings.localJobsExpanded;
    }

    String queueFeedback() {
        return queueFeedback;
    }

    void previewAreaSelection(AreaSelection selection) {
        areaSelectionPreview = isCurrentDimension(selection.dimension()) ? selection : null;
    }

    void clearAreaSelectionPreview() {
        areaSelectionPreview = null;
    }

    private CursorPick pick(double mouseX, double mouseY, int width, int height) {
        if (mc.level == null || width <= 0 || height <= 0) return null;

        Camera camera = mc.gameRenderer.mainCamera();
        float ndcX = (float) (mouseX / width * 2.0 - 1.0);
        float ndcY = (float) (1.0 - mouseY / height * 2.0);

        // Camera.NearPlane accounts for live FOV, aspect ratio, and rotation. Its point is relative
        // to the camera, so normalising it gives the exact ray through this cursor pixel.
        Vec3 direction = camera.getNearPlane(camera.getFov()).getPointOnPlane(ndcX, ndcY).normalize();
        Vec3 start = camera.position();
        Vec3 end = start.add(direction.scale(settings.rayDistance));

        BlockHitResult hit = mc.level.clip(new ClipContext(
            start,
            end,
            ClipContext.Block.VISUAL,
            ClipContext.Fluid.NONE,
            mc.player
        ));

        if (hit.getType() == HitResult.Type.BLOCK) {
            return new CursorPick(hit.getBlockPos(), false);
        }

        if (!settings.projectUnloaded) return null;

        // Unloaded chunks have no block collision geometry. Intersect the cursor ray with an
        // explicit horizontal reference plane instead. Only X/Z is sent to Baritone, so this Y is
        // a visual/reference estimate rather than a claim about unknown terrain height.
        double planeY = commandPlaneY + settings.planeOffset;
        if (Math.abs(direction.y) < 1.0e-6) return null;

        double t = (planeY - start.y) / direction.y;
        if (t <= 0 || t > settings.rayDistance) return null;

        Vec3 projected = start.add(direction.scale(t));
        return new CursorPick(BlockPos.containing(projected.x, planeY, projected.z), true);
    }

    // Read-only accessors for TacticalTestProbe (test hook); nothing in the release path calls them.
    TacticalScreen screen() {
        return screen;
    }

    ViewMode activeView() {
        return activeView;
    }

    AreaSelection areaSelectionPreview() {
        return areaSelectionPreview;
    }

    double[] focusAndDistance() {
        return new double[] {focus.x, focus.y, focus.z, distance};
    }

    double[] yawPitch() {
        return new double[] {yaw, pitch};
    }

    boolean pivotAnimating() {
        return pivotElapsed >= 0;
    }

    String hudTitle() {
        return "TACTICAL VIEW - %s - speed %.2fx".formatted(activeView, settings.moveSpeed);
    }

    String hoverText() {
        String selection = areaSelection == null ? "" : " | area selected";
        if (hovered == null) return "No selectable point" + selection;

        BlockPos pos = hovered.anchorPosition();
        String kind = hovered.projected() ? "Projected/unloaded" : "Loaded terrain";
        return "%s: %d, %d, %d%s".formatted(kind, pos.getX(), pos.getY(), pos.getZ(), selection);
    }

    /** Per render frame, after the level: camera motion and the world overlay. */
    void onRender(Render3DEvent event) {
        if (!active) return;
        frame();
        if (areaSelection != null && !isCurrentDimension(areaSelection.dimension())) {
            areaSelection = null;
        }
        if (areaSelectionPreview != null && !isCurrentDimension(areaSelectionPreview.dimension())) {
            areaSelectionPreview = null;
        }

        if (hovered != null) {
            Color color = hovered.projected() ? C_projectedColor : C_hoverColor;
            event.renderer.box(hovered.anchorPosition(), color, color, ShapeMode.Lines, 0);
        }

        if (pivotIndicator != null) event.renderer.box(pivotIndicator, PIVOT_SIDE, PIVOT_LINE, ShapeMode.Both, 0);
        if (radialTarget != null) event.renderer.box(radialTarget, RADIAL_SIDE, RADIAL_LINE, ShapeMode.Both, 0);

        if (lastDestination != null) {
            Color color = lastDestination.projected() ? C_projectedColor : C_orderColor;
            event.renderer.box(lastDestination.destination(), color, color, ShapeMode.Both, 0);
        }

        renderAreaSelection(event, areaSelection, true);
        renderAreaSelection(event, areaSelectionPreview, false);
        renderSchematicGhost(event);

        MinePlanOverlay overlay = screen == null ? null : screen.planOverlay();
        if (overlay != null) AreaSelectionPreviewRenderer.renderPlan(event, overlay, screen.planStale());
    }

    private static final Color PIVOT_SIDE = new Color(108, 191, 74, 64);
    private static final Color PIVOT_LINE = new Color(155, 224, 125, 255);
    private static final Color RADIAL_SIDE = new Color(246, 199, 68, 56);
    private static final Color RADIAL_LINE = new Color(246, 199, 68, 255);
    private static final Color GHOST_SIDE = new Color(79, 227, 211, 40);
    private static final Color GHOST_LINE = new Color(79, 227, 211, 230);
    private static final Color BUILD_SIDE = new Color(108, 192, 74, 30);
    private static final Color BUILD_LINE = new Color(108, 192, 74, 220);

    /**
     * The schematic: its blocks drawn translucent where they will go (and, while a build runs, the blocks still to
     * place), the box outline, the move gizmo, and the designated supply containers.
     */
    private void renderSchematicGhost(Render3DEvent event) {
        mcbc.McbcBridge.JobView job = mcbc.McbcPort.hasJob() ? mcbc.McbcBridge.job() : null;
        boolean panel = screen != null && screen.hud().tab == TacticalHud.Tab.SCHEMATIC;
        if (job != null || panel || watching) renderSupplies(event);
        if (job != null) {
            event.renderer.box(job.ox(), job.oy(), job.oz(), job.ox() + job.sx(), job.oy() + job.sy(), job.oz() + job.sz(),
                BUILD_SIDE, BUILD_LINE, ShapeMode.Lines, 0);
            mcb.schem.Schem target = mcbc.McbcBridge.jobSchem();
            if (target != null && settings.schematicBlocks) {
                ghost.showRemaining(target, "job:" + job.name(), job.ox(), job.oy(), job.oz());
                ghost.render(job.ox(), job.oy(), job.oz(), settings.ghostOpacity.floatValue());
            }
            return;
        }
        net.minecraft.world.phys.AABB gb = panel ? schematic.box() : null;
        if (gb == null) {
            if (ghost.showing()) ghost.clear();
            return;
        }
        if (settings.schematicBlocks) {
            mcb.schem.Schem s = mcbc.McbcBridge.schem(schematic.name());
            if (s != null) {
                ghost.show(s, "place:" + schematic.name());
                ghost.render(gb.minX, gb.minY, gb.minZ, settings.ghostOpacity.floatValue());
                for (BlockPos c : ghost.modelless()) {
                    double x = gb.minX + c.getX(), y = gb.minY + c.getY(), z = gb.minZ + c.getZ();
                    event.renderer.box(x + 0.0625, y, z + 0.0625, x + 0.9375, y + 0.875, z + 0.9375, GHOST_SIDE, GHOST_LINE, ShapeMode.Both, 0);
                }
            }
        }
        event.renderer.box(gb.minX, gb.minY, gb.minZ, gb.maxX, gb.maxY, gb.maxZ, GHOST_SIDE_FAINT, GHOST_LINE, ShapeMode.Both, 0);
        gizmo.render(event.renderer, schematic);
    }

    private static final Color SUPPLY_SIDE = new Color(242, 192, 55, 50);
    private static final Color SUPPLY_LINE = new Color(242, 192, 55, 255);
    private static final Color GHOST_SIDE_FAINT = new Color(79, 227, 211, 12);

    /** Designated supply containers: one gold box round each (both halves of a double chest). */
    private void renderSupplies(Render3DEvent event) {
        if (mc.level == null) return;
        for (BlockPos p : mcbc.McbcBridge.supplies()) {
            net.minecraft.world.phys.AABB b = supplyBox(p);
            event.renderer.box(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ, SUPPLY_SIDE, SUPPLY_LINE, ShapeMode.Both, 0);
        }
    }

    /** The box of a container, with the other half of a double chest. */
    net.minecraft.world.phys.AABB supplyBox(BlockPos p) {
        net.minecraft.world.phys.AABB b = new net.minecraft.world.phys.AABB(p);
        BlockPos other = mcbc.McbcBridge.otherHalf(p);
        if (other != null) b = b.minmax(new net.minecraft.world.phys.AABB(other));
        return b.inflate(0.03);
    }

    private void renderAreaSelection(Render3DEvent event, AreaSelection selection, boolean completed) {
        if (selection == null) return;

        boolean projected = selection.hasProjectedAnchor();
        Color sideColor = projected
            ? C_projectedSelectionSideColor
            : C_selectionSideColor;
        Color lineColor = projected
            ? C_projectedSelectionLineColor
            : C_selectionLineColor;
        AreaSelectionPreviewRenderer.render(event, selection, sideColor, lineColor, completed);
    }

    void screenRemoved(TacticalScreen removed) {
        if (screen != removed || watching) return;

        // Detach before toggle: deactivation must not try to close the screen that is already in
        // its removal callback.
        screen = null;
        if (!deactivating && isActive()) close();
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(value, max));
    }

    private static float wrapDegrees(float value) {
        value %= 360;
        if (value > 180) value -= 360;
        if (value <= -180) value += 360;
        return value;
    }
}
