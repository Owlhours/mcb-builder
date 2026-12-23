package mcbc.tactical;

import mcbc.Keys;
import mcbc.tactical.jobs.AreaJobs;
import mcbc.tactical.operation.OperationCatalog;
import mcbc.tactical.jobs.JobRunId;
import mcbc.tactical.jobs.JobRunView;
import mcbc.tactical.operation.OperationKey;
import mcbc.McbcBridge;
import mcbc.tactical.area.AreaAnchor;
import mcbc.tactical.area.AreaSelection;
import mcbc.tactical.area.AreaSelectionMode;
import mcbc.tactical.ui.Gfx;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.NonNull;

/**
 * Transparent non-pausing tactical input layer. The GUI itself is {@link TacticalHud}; this class routes input: GUI
 * first, then the world gestures (camera, move orders, area selection, the schematic ghost).
 */
final class TacticalScreen extends Screen {
    private static final double DRAG_THRESHOLD_PIXELS = 5.0;

    /** SELECTION = Ctrl+right gesture (click = move, drag = area); RIGHT = plain right (click = move, drag = pan). */
    private enum PointerOwner { NONE, SELECTION, RIGHT, ROTATE, PAN, GHOST, GIZMO, UI }

    private final TacticalView owner;
    private final TacticalJobWorkflow workflow;
    private final TacticalHud hud;
    private int screenTick;
    private final TacticalConfirmation.ActivationLatch activation = new TacticalConfirmation.ActivationLatch();
    private boolean forward;
    private boolean backward;
    private boolean left;
    private boolean right;
    private boolean up;
    private boolean down;
    private boolean fast;
    private boolean control;
    private PointerOwner pointerOwner = PointerOwner.NONE;
    private int pointerButton = -1;
    private double pressX;
    private double pressY;
    private int pressGuiScale;
    private Identifier pressDimension;
    private boolean dragQualified;
    private boolean gestureCancelled;
    private AreaAnchor firstAnchor;
    private JobRunId selectedRun;
    /** A left press on a container with the Schematic panel open: a click (no drag) toggles it as a supply container. */
    private net.minecraft.core.BlockPos supplyCandidate;
    /** Radial "Start an area here": the area's first corner, waiting for a left click on the opposite one. */
    private AreaAnchor areaCorner;

    TacticalScreen(TacticalView owner) {
        super(Component.literal("Tactical View"));
        this.owner = owner;
        this.workflow = new TacticalJobWorkflow(OperationCatalog.standard(), owner.minePlanSource(), owner.terrainTracker());
        this.hud = new TacticalHud(owner, this);
    }

    TacticalHud hud() { return hud; }
    TacticalJobWorkflow workflow() { return workflow; }
    JobRunId selectedRunId() { return selectedRun; }

    JobRunView selectedRunView() {
        if (selectedRun == null) return null;
        JobRunView run = AreaJobs.find(selectedRun).orElse(null);
        if (run == null) selectedRun = null;
        return run;
    }

    void selectRun(JobRunId id) {
        selectedRun = id.equals(selectedRun) ? null : id;
    }

    @Override
    protected void init() {
        workflow.synchronize(owner.areaSelection());
        TacticalInputOwnership.acquire(this);
    }

    // ---- mouse -------------------------------------------------------------------------------------------------
    @Override
    public boolean mouseClicked(@NonNull MouseButtonEvent click, boolean doubled) {
        if (pointerOwner != PointerOwner.NONE) return true;
        workflow.synchronize(owner.areaSelection());
        hud.notePress(click.x(), click.y());
        if (hud.press(click.x(), click.y())) {
            pointerOwner = PointerOwner.UI;
            pointerButton = click.button();
            return true;
        }
        pointerButton = click.button();
        pressX = click.x();
        pressY = click.y();
        pressGuiScale = Math.max(1, minecraft.getWindow().getGuiScale());
        dragQualified = false;
        if (click.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            pointerOwner = controlHeld() ? PointerOwner.SELECTION : PointerOwner.RIGHT;
            pressDimension = owner.currentDimension();
            firstAnchor = owner.resolveAreaAnchor(click.x(), click.y(), width, height);
            gestureCancelled = pressDimension == null || firstAnchor == null;
            return true;
        }
        if (click.button() == InputConstants.MOUSE_BUTTON_MIDDLE) {
            pointerOwner = owner.pivotAt(click.x(), click.y(), width, height) ? PointerOwner.ROTATE : PointerOwner.PAN;
            return true;
        }
        if (click.button() == InputConstants.MOUSE_BUTTON_LEFT && areaCorner != null) {
            // the radial's first corner is set: this click (or drag) gives the opposite one
            pointerOwner = PointerOwner.SELECTION;
            pressDimension = owner.currentDimension();
            firstAnchor = areaCorner;
            areaCorner = null;
            dragQualified = true;
            gestureCancelled = pressDimension == null;
            return true;
        }
        if (click.button() == InputConstants.MOUSE_BUTTON_LEFT && areaArmed()) {
            // An operation is chosen and waits for its area: left-drag draws it (right-drag still pans).
            pointerOwner = PointerOwner.SELECTION;
            pressDimension = owner.currentDimension();
            firstAnchor = owner.resolveAreaAnchor(click.x(), click.y(), width, height);
            gestureCancelled = pressDimension == null || firstAnchor == null;
            return true;
        }
        if (click.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            supplyCandidate = null;
            if (hud.tab == TacticalHud.Tab.SCHEMATIC && owner.schematic().placing()) {
                Vec3[] ray = owner.cursorRay(click.x(), click.y(), width, height);
                if (owner.gizmo().begin(owner.schematic(), ray, click.x(), click.y(), width, height, minecraft.getWindow().getGuiScale())) {
                    pointerOwner = PointerOwner.GIZMO;
                    return true;
                }
                if (owner.schematic().beginDrag(ray[0], ray[1], owner.pickBlock(click.x(), click.y(), width, height))) {
                    pointerOwner = PointerOwner.GHOST;
                    return true;
                }
            }
            if (hud.tab == TacticalHud.Tab.SCHEMATIC && !mcbc.McbcPort.hasJob()) {
                net.minecraft.core.BlockPos hit = owner.pickBlock(click.x(), click.y(), width, height);
                if (hit != null && McbcBridge.isContainer(hit)) supplyCandidate = hit;
            }
            pointerOwner = PointerOwner.ROTATE;
            return true;
        }
        pointerOwner = PointerOwner.NONE;
        pointerButton = -1;
        return true;
    }

    @Override
    public boolean mouseDragged(@NonNull MouseButtonEvent click, double deltaX, double deltaY) {
        if (click.button() != pointerButton) return true;
        switch (pointerOwner) {
            case SELECTION -> {
                cancelIfDimensionChanged();
                AreaAnchor currentAnchor = owner.updateHoverAndResolveAreaAnchor(click.x(), click.y(), width, height);
                if (!gestureCancelled && !dragQualified && crossedDragThreshold(click.x(), click.y())) dragQualified = true;
                if (dragQualified && !gestureCancelled) {
                    if (currentAnchor == null) {
                        gestureCancelled = true;
                        owner.clearAreaSelectionPreview();
                    }
                    else owner.previewAreaSelection(new AreaSelection(pressDimension, AreaSelectionMode.BOX, firstAnchor, currentAnchor));
                }
            }
            case RIGHT -> {
                if (!dragQualified && crossedDragThreshold(click.x(), click.y())) {
                    dragQualified = true;
                    // Catch up the movement made below the click/drag threshold.
                    owner.pan(click.x() - pressX, click.y() - pressY, height);
                }
                else if (dragQualified) owner.pan(deltaX, deltaY, height);
            }
            case ROTATE -> {
                if (!dragQualified && crossedDragThreshold(click.x(), click.y())) dragQualified = true;
                owner.rotate(deltaX, deltaY, height);
            }
            case PAN -> owner.pan(deltaX, deltaY, height);
            case GHOST -> owner.schematic().dragTo(owner.pickBlock(click.x(), click.y(), width, height));
            case GIZMO -> owner.gizmo().drag(owner.schematic(), owner.cursorRay(click.x(), click.y(), width, height));
            case UI -> {
                if (pointerButton == InputConstants.MOUSE_BUTTON_LEFT && hud.cubeDrag(click.x(), click.y())) owner.rotate(deltaX, deltaY, height);
            }
            default -> { }
        }
        return true;
    }

    @Override
    public boolean mouseReleased(@NonNull MouseButtonEvent click) {
        if (pointerOwner == PointerOwner.NONE || click.button() != pointerButton) return true;
        try {
            switch (pointerOwner) {
                case UI -> {
                    if (pointerButton == InputConstants.MOUSE_BUTTON_LEFT) hud.release(click.x(), click.y());
                    else if (pointerButton == InputConstants.MOUSE_BUTTON_RIGHT) hud.releaseRight(click.x(), click.y());
                }
                case SELECTION -> {
                    cancelIfDimensionChanged();
                    if (!gestureCancelled && !dragQualified && crossedDragThreshold(click.x(), click.y())) dragQualified = true;
                    if (gestureCancelled) return true;
                    if (dragQualified) {
                        AreaAnchor second = owner.resolveAreaAnchor(click.x(), click.y(), width, height);
                        if (second != null && owner.isCurrentDimension(pressDimension)) {
                            owner.acceptAreaSelection(new AreaSelection(pressDimension, AreaSelectionMode.BOX, firstAnchor, second));
                            workflow.synchronize(owner.areaSelection());
                            hud.tab = TacticalHud.Tab.AREA;
                        }
                    }
                    else if (pointerButton == InputConstants.MOUSE_BUTTON_RIGHT) owner.issueMove(firstAnchor);
                }
                case RIGHT -> {
                    if (!dragQualified && !crossedDragThreshold(click.x(), click.y())
                        && !gestureCancelled && owner.isCurrentDimension(pressDimension)) {
                        if (owner.rightClickMode() == TacticalView.RightClickMode.Radial && !firstAnchor.projected()) {
                            hud.openRadial(click.x(), click.y(), firstAnchor);
                        }
                        else owner.issueMove(firstAnchor);
                    }
                }
                case GHOST -> owner.schematic().endDrag();
                case GIZMO -> owner.gizmo().end();
                case ROTATE -> {
                    if (supplyCandidate != null && !dragQualified && !crossedDragThreshold(click.x(), click.y())) {
                        boolean was = McbcBridge.supplyAt(supplyCandidate) != null;
                        if (McbcBridge.toggleSupply(supplyCandidate))
                            hud.say(was ? "Supply container removed." : "Supply container added.");
                    }
                }
                default -> { }
            }
            return true;
        }
        finally {
            resetPointerGesture();
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        workflow.synchronize(owner.areaSelection());
        if (hud.scroll(mouseX, mouseY, verticalAmount)) return true;
        if (!controlHeld() && hud.tab == TacticalHud.Tab.SCHEMATIC && owner.schematic().placing()
            && owner.gizmo().scroll(owner.schematic(), owner.cursorRay(mouseX, mouseY, width, height), verticalAmount,
                mouseX, mouseY, width, height, minecraft.getWindow().getGuiScale())) return true;
        if (controlHeld()) owner.adjustMoveSpeed(verticalAmount);
        else owner.zoom(verticalAmount);
        return true;
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        if (hud.overUi(mouseX, mouseY)) return;
        if (areaCorner != null && pointerOwner == PointerOwner.NONE) {
            AreaAnchor at = owner.updateHoverAndResolveAreaAnchor(mouseX, mouseY, width, height);
            Identifier dim = owner.currentDimension();
            if (at != null && dim != null) owner.previewAreaSelection(new AreaSelection(dim, AreaSelectionMode.BOX, areaCorner, at));
        }
        else owner.updateHover(mouseX, mouseY, width, height);
    }

    /** Radial "Start an area here": the first corner is this block; a left click on the ground sets the other. */
    void startAreaAt(AreaAnchor anchor) {
        Identifier dim = owner.currentDimension();
        if (dim == null || anchor == null) return;
        areaCorner = anchor;
        owner.previewAreaSelection(new AreaSelection(dim, AreaSelectionMode.BOX, anchor, anchor));
        hud.tab = TacticalHud.Tab.AREA;
        OperationKey op = workflow.selectedOperation();
        hud.say(op == null ? "Area starts here: left-click its opposite corner, then pick an operation (1-7)."
            : OperationCatalog.standard().require(op).presentation().name() + " area starts here: left-click its opposite corner.");
    }

    boolean areaCornerPending() {
        return areaCorner != null;
    }

    // ---- keys ----------------------------------------------------------------------------------------------------
    @Override
    public boolean keyPressed(@NonNull KeyEvent input) {
        workflow.synchronize(owner.areaSelection());
        int key = input.key();
        if (hud.pickerKey(key) || hud.radialKey(key)) return true;
        if (TacticalHooks.isToggleKey(input)) {
            owner.close();
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE && areaCorner != null && !hud.radialOpen()) {
            areaCorner = null;
            resetPointerGesture();
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE) {
            resetPointerGesture();
            if (selectedRun != null) {
                selectedRun = null;
                return true;
            }
            if (hasSelection() || workflow.selectedOperation() != null) {
                switch (workflow.back(hasSelection())) {
                    case CLEARED_OPERATION -> { }
                    case CLEAR_SELECTION -> owner.cancelAreaSelection();
                    case CLOSE -> { }
                }
                return true;
            }
            if (hud.tab != null) {
                hud.tab = null;
                return true;
            }
            return super.keyPressed(input);
        }
        if (key == InputConstants.KEY_LCONTROL || key == InputConstants.KEY_RCONTROL) {
            control = true;
            return true;
        }
        if (TacticalConfirmation.isActivationKey(key)) {
            if (activation.press(key)) {
                if (hasSelection()) tryConfirm();
                else if (hud.tab == TacticalHud.Tab.SCHEMATIC && owner.schematic().placing()) owner.startSchematic();
            }
            return true;
        }
        // F switches the Mine filter. The screen consumes every key, so vanilla swap-offhand and the
        // other key binds never see it while tactical input is owned.
        if (key == InputConstants.KEY_F) {
            if (hasSelection() && workflow.mineSelected()) workflow.togglePredicate();
            return true;
        }
        if (setMovement(key, true)) return true;
        int digit = digit(key);
        if ((hasSelection() || hud.tab == TacticalHud.Tab.AREA) && digit >= 1 && digit <= OperationCatalog.standard().entries().size()) {
            chooseOperation(OperationCatalog.standard().atHotbarSlot(digit).key());
            return true;
        }
        if (!hasSelection() && digit >= 1 && digit <= 4) {
            owner.selectView(switch (digit) {
                case 1 -> TacticalView.ViewMode.TopDown;
                case 2 -> TacticalView.ViewMode.Profile;
                case 3 -> TacticalView.ViewMode.Orbit;
                default -> TacticalView.ViewMode.Freecam;
            });
            return true;
        }
        TacticalHud.Tab tab = switch (key) {
            case InputConstants.KEY_V -> TacticalHud.Tab.CAMERA;
            case InputConstants.KEY_T -> TacticalHud.Tab.AREA;
            case InputConstants.KEY_J -> TacticalHud.Tab.JOBS;
            case InputConstants.KEY_K -> TacticalHud.Tab.SCHEMATIC;
            case InputConstants.KEY_H -> TacticalHud.Tab.HELP;
            default -> null;
        };
        if (tab != null) {
            hud.toggle(tab);
            return true;
        }
        if (key == InputConstants.KEY_R) {
            owner.recenter();
            return true;
        }
        if (hud.tab == TacticalHud.Tab.SCHEMATIC && owner.schematic().placing()) {
            SchematicPlacement sp = owner.schematic();
            switch (key) {
                case InputConstants.KEY_G -> sp.dropToGround();
                case InputConstants.KEY_PAGEUP -> sp.raise(1);
                case InputConstants.KEY_PAGEDOWN -> sp.raise(-1);
                case InputConstants.KEY_DELETE, InputConstants.KEY_BACKSPACE -> sp.clear();
                default -> { }
            }
        }
        return true;
    }

    @Override
    public boolean charTyped(net.minecraft.client.input.@NonNull CharacterEvent event) {
        if (hud.pickerChar(event.codepointAsString())) return true;
        return super.charTyped(event);
    }

    @Override
    public boolean keyReleased(@NonNull KeyEvent input) {
        if (input.key() == InputConstants.KEY_LCONTROL || input.key() == InputConstants.KEY_RCONTROL) control = false;
        activation.release(input.key());
        setMovement(input.key(), false);
        return true;
    }

    @Override
    public void tick() {
        super.tick();
        cancelIfDimensionChanged();
        workflow.synchronize(owner.areaSelection());
        screenTick++;
        if (hasSelection()) workflow.tick(screenTick, () -> TacticalWorldResolver.resolve(minecraft));
    }

    /** The current Mine plan overlay, or null when no Mine plan is being previewed. */
    MinePlanOverlay planOverlay() {
        return workflow.mineSelected() && hasSelection() ? workflow.overlay() : null;
    }

    boolean planStale() {
        return workflow.mineState() == TacticalJobWorkflow.MineState.STALE;
    }

    @Override
    public void extractRenderState(@NonNull GuiGraphicsExtractor graphics, int mouseX, int mouseY, float deltaTicks) {
        renderHud(graphics);
        super.extractRenderState(graphics, mouseX, mouseY, deltaTicks);
    }

    /** Draws the GUI; also used for the screenless build-watch overlay. */
    void renderHud(GuiGraphicsExtractor graphics) {
        workflow.synchronize(owner.areaSelection());
        double mx = minecraft.mouseHandler.getScaledXPos(minecraft.getWindow());
        double my = minecraft.mouseHandler.getScaledYPos(minecraft.getWindow());
        if (!hud.overUi(mx, my) && pointerOwner == PointerOwner.NONE) owner.updateHover(mx, my, width, height);
        if (hud.tab == TacticalHud.Tab.SCHEMATIC && owner.schematic().placing() && !hud.overUi(mx, my))
            owner.gizmo().updateHover(owner.schematic(), mx, my, width, height, minecraft.getWindow().getGuiScale());
        else owner.gizmo().clearHover();
        hud.nextFrame();
        hud.render(new Gfx(graphics, minecraft, mx, my));
    }

    // ---- actions the HUD calls --------------------------------------------------------------------------------
    void cancelRun(JobRunView run) {
        try {
            JobRunView result = AreaJobRunner.INSTANCE.owns(run.id()) ? AreaJobRunner.INSTANCE.cancel(run.id())
                : AreaJobs.cancel(run.id(), "cancelled by the player");
            selectedRun = result.id();
            owner.reportCancelled(result);
        }
        catch (RuntimeException refused) {
            // e.g. the job file could not be written: show it; never escape the input handler.
            owner.reportQueueRejected("Cancel not recorded: " + refused.getMessage());
        }
    }

    void tryConfirm() {
        try {
            AreaJobs.requireAvailable();
        }
        catch (IllegalStateException unavailable) {
            owner.reportQueueRejected("Job not queued: job store unavailable: " + unavailable.getMessage());
            hud.say("Job not queued: operations unavailable.");
            return;
        }
        String blocked = PlayerDrive.areaJobBlocker();
        if (blocked != null) {
            // one driver at a time: refuse before anything is queued
            String msg = "Job not queued: " + blocked + ".";
            owner.reportQueueRejected(msg);
            hud.say(msg);
            return;
        }
        TacticalConfirmation.Outcome outcome = TacticalConfirmation.trySubmit(
            true, workflow, owner.areaSelection(), () -> TacticalWorldResolver.resolve(minecraft)
        );
        if (!outcome.acted()) return;
        if (outcome.result() == null) {
            owner.reportQueueRejected(outcome.rejection());
            hud.say(outcome.rejection());
        }
        else {
            JobRunView run = outcome.result();
            owner.reportQueued(run);
            String name = OperationCatalog.standard().require(run.operationKey()).presentation().name();
            if (AreaJobRunner.executable(run.operationKey())) {
                boolean busy = AreaJobRunner.INSTANCE.current() != null;
                AreaJobRunner.INSTANCE.enqueue(run.id());
                hud.say(busy ? name + " queued: it starts when the current job ends."
                    : name + " starting." + (PlayerDrive.moving() ? " The move order in progress is cancelled." : ""));
            }
            else hud.say(name + " queued, but it is " + mcbc.tactical.ops.AreaTasks.NOT_AVAILABLE + ".");
            selectedRun = run.id();
            owner.cancelAreaSelection();
            hud.tab = TacticalHud.Tab.JOBS;
            hud.jobsHistory = false;
        }
    }

    /** Pick an operation (the first step); operations without an executor in this build cannot be picked. */
    void chooseOperation(OperationKey key) {
        if (!AreaJobRunner.available(key)) {
            hud.say(OperationCatalog.standard().require(key).presentation().name() + " is " + mcbc.tactical.ops.AreaTasks.NOT_AVAILABLE + ".");
            return;
        }
        workflow.choose(key);
        hud.tab = TacticalHud.Tab.AREA;
    }

    /** An operation is chosen and no area is drawn yet: left-drag draws the area. */
    boolean areaArmed() {
        return workflow.selectedOperation() != null && !hasSelection();
    }

    // ---- helpers -------------------------------------------------------------------------------------------------
    private boolean hasSelection() {
        AreaSelection selection = owner.areaSelection();
        return selection != null && owner.isCurrentDimension(selection.dimension());
    }

    private static int digit(int key) {
        return switch (key) {
            case InputConstants.KEY_1 -> 1;
            case InputConstants.KEY_2 -> 2;
            case InputConstants.KEY_3 -> 3;
            case InputConstants.KEY_4 -> 4;
            case InputConstants.KEY_5 -> 5;
            case InputConstants.KEY_6 -> 6;
            case InputConstants.KEY_7 -> 7;
            case InputConstants.KEY_8 -> 8;
            case InputConstants.KEY_9 -> 9;
            default -> -1;
        };
    }

    private boolean crossedDragThreshold(double mouseX, double mouseY) {
        double physicalX = (mouseX - pressX) * pressGuiScale;
        double physicalY = (mouseY - pressY) * pressGuiScale;
        return physicalX * physicalX + physicalY * physicalY >= DRAG_THRESHOLD_PIXELS * DRAG_THRESHOLD_PIXELS;
    }

    private void cancelIfDimensionChanged() {
        if ((pointerOwner == PointerOwner.SELECTION || pointerOwner == PointerOwner.RIGHT) && !owner.isCurrentDimension(pressDimension)) {
            gestureCancelled = true;
            firstAnchor = null;
            owner.clearAreaSelectionPreview();
        }
    }

    private void resetPointerGesture() {
        owner.clearAreaSelectionPreview();
        owner.endPivotIndicator();
        if (pointerOwner == PointerOwner.GHOST) owner.schematic().endDrag();
        if (pointerOwner == PointerOwner.GIZMO) owner.gizmo().end();
        supplyCandidate = null;
        pointerOwner = PointerOwner.NONE;
        pointerButton = -1;
        pressDimension = null;
        dragQualified = false;
        gestureCancelled = false;
        firstAnchor = null;
    }

    private boolean controlHeld() {
        return control || Keys.isKeyPressed(InputConstants.KEY_LCONTROL) || Keys.isKeyPressed(InputConstants.KEY_RCONTROL);
    }

    private boolean setMovement(int key, boolean pressed) {
        if (key == InputConstants.KEY_W) forward = pressed;
        else if (key == InputConstants.KEY_S) backward = pressed;
        else if (key == InputConstants.KEY_A) left = pressed;
        else if (key == InputConstants.KEY_D) right = pressed;
        else if (key == InputConstants.KEY_E) up = pressed;
        else if (key == InputConstants.KEY_Q) down = pressed;
        else if (key == InputConstants.KEY_LSHIFT || key == InputConstants.KEY_RSHIFT) fast = pressed;
        else if (hud.tab == TacticalHud.Tab.SCHEMATIC && owner.schematic().placing()
            && (key == InputConstants.KEY_UP || key == InputConstants.KEY_DOWN || key == InputConstants.KEY_LEFT || key == InputConstants.KEY_RIGHT)) {
            if (pressed) {
                double yaw = owner.yawPitch()[0];
                SchematicPlacement sp = owner.schematic();
                switch (key) {
                    case InputConstants.KEY_UP -> sp.nudgeScreen(0, 1, yaw);
                    case InputConstants.KEY_DOWN -> sp.nudgeScreen(0, -1, yaw);
                    case InputConstants.KEY_LEFT -> sp.nudgeScreen(-1, 0, yaw);
                    default -> sp.nudgeScreen(1, 0, yaw);
                }
            }
        }
        else if (key == InputConstants.KEY_UP) forward = pressed;
        else if (key == InputConstants.KEY_DOWN) backward = pressed;
        else if (key == InputConstants.KEY_LEFT) left = pressed;
        else if (key == InputConstants.KEY_RIGHT) right = pressed;
        else return false;
        return true;
    }

    double strafe() { return (right ? 1 : 0) - (left ? 1 : 0); }
    double advance() { return (forward ? 1 : 0) - (backward ? 1 : 0); }
    double vertical() { return (up ? 1 : 0) - (down ? 1 : 0); }
    boolean fast() { return fast; }

    @Override
    public void extractBackground(@NonNull GuiGraphicsExtractor graphics, int mouseX, int mouseY, float deltaTicks) {
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean isInGameUi() { return true; }

    @Override
    public void onClose() {
        resetPointerGesture();
        TacticalInputOwnership.release(this);
        super.onClose();
    }

    @Override
    public void removed() {
        resetPointerGesture();
        TacticalInputOwnership.release(this);
        super.removed();
        owner.screenRemoved(this);
    }

    // ---- test hook (read-only; reached only through TacticalTestProbe when mcbc.testhooks=true) ----

    /** What this screen shows right now, from the same state the HUD draws. */
    Map<String, Object> testSnapshot() {
        workflow.synchronize(owner.areaSelection());
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("guiWidth", width);
        json.put("guiHeight", height);
        json.put("fps", minecraft.getFps());
        json.put("ghostVertices", owner.ghost().vertexCount());
        json.put("panel", hud.tab == null ? null : hud.tab.name());
        json.put("hasSelection", hasSelection());
        json.put("pointerOwner", pointerOwner.name());
        OperationKey selected = workflow.selectedOperation();
        json.put("selectedOperation", selected == null ? null : selected.typeId().value());
        json.put("selectedHotbarSlot", selected == null ? null : OperationCatalog.standard().require(selected).presentation().hotbarSlot());
        json.put("confirmEnabled", workflow.ready());
        TacticalJobWorkflow.MinePreview mine = hasSelection() ? workflow.minePreview() : null;
        if (mine != null) {
            Map<String, Object> plan = new LinkedHashMap<>();
            plan.put("state", mine.state().name());
            plan.put("filter", MinePlanLines.filter(mine));
            plan.put("blocker", mine.blocker() == null ? null : mine.blocker().name());
            plan.put("blockerDetail", mine.detail());
            if (mine.plan() != null) {
                mine.plan().estimate().ifPresent(e -> {
                    plan.put("targets", e.targets());
                    plan.put("protected", e.protectedTotal());
                    plan.put("skipped", e.skippedTotal());
                    plan.put("unknown", e.unknown());
                    plan.put("digest", e.digest());
                });
                plan.put("unknownTotal", mine.plan().unknownTotal());
            }
            plan.put("overlayCount", workflow.overlay().count());
            plan.put("overlayTotal", workflow.overlay().total());
            plan.put("stripLines", MinePlanLines.strip(mine, workflow.overlay().count(), workflow.overlay().total()));
            json.put("minePlan", plan);
        }
        json.put("queueFeedback", owner.queueFeedback());
        List<Object> rows = new ArrayList<>();
        for (JobRunView run : AreaJobs.projection()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("runId", run.id().value());
            row.put("status", run.status().name());
            row.put("operation", run.operationKey().typeId().value());
            row.put("cancellable", TacticalHud.cancellable(run));
            rows.add(row);
        }
        json.put("jobs", rows);
        json.put("selectedRun", selectedRun == null ? null : selectedRun.value());
        JobRunView detail = selectedRunView();
        if (detail != null) json.put("jobDetailsAllLines", JobDetailLines.of(detail, false, java.time.Instant.now()));
        SchematicPlacement sp = owner.schematic();
        if (sp.name() != null) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("name", sp.name());
            s.put("min", sp.min() == null ? null : List.of(sp.min().getX(), sp.min().getY(), sp.min().getZ()));
            s.put("height", sp.heightText());
            s.put("gizmoHover", owner.gizmo().hover() == null ? null : owner.gizmo().hover().name());
            s.put("ghostMeshed", owner.ghost().showing());
            s.put("dryRunPending", sp.min() != null && sp.placing() && McbcBridge.dryRunPending(sp.info(), sp.min()));
            json.put("schematic", s);
        }
        McbcBridge.JobView job = McbcBridge.usable() ? McbcBridge.job() : null;
        if (job != null) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("name", job.name());
            b.put("state", job.state());
            b.put("placed", job.placed());
            b.put("total", job.total());
            b.put("pauseReason", job.pauseReason());
            b.put("pass", job.pass());
            json.put("build", b);
        }
        List<Object> supplies = new ArrayList<>();
        for (net.minecraft.core.BlockPos p : McbcBridge.supplies()) supplies.add(List.of(p.getX(), p.getY(), p.getZ()));
        json.put("supplies", supplies);
        json.put("cube", hud.cubeSnapshot());
        json.put("radial", hud.radialSnapshot());
        json.put("flash", hud.flashText());
        json.put("areaCornerPending", areaCorner != null);
        json.put("moving", PlayerDrive.moving());
        return json;
    }

    /** Clickable GUI rectangles of the last frame in GUI pixels, by name. */
    Map<String, Object> testGeometry() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("guiWidth", width);
        json.put("guiHeight", height);
        json.put("supported", true);
        json.put("controls", hud.namedRects());
        return json;
    }
}
