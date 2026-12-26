package mcbc.tactical;

import mcbc.Baritones;
import mcbc.tactical.jobs.JobRunStatus;
import mcbc.tactical.jobs.JobRunView;
import mcbc.tactical.model.BlockRegion;
import mcbc.tactical.jobs.AreaJobs;
import mcbc.tactical.operation.OperationCatalog;
import mcbc.tactical.operation.OperationKey;
import mcbc.tactical.operation.OperationType;
import mcbc.McbcBridge;
import mcbc.McbcPort;
import mcbc.tactical.area.AreaSelection;
import mcbc.tactical.ui.Gfx;
import mcbc.tactical.ui.Gfx.Face;
import mcbc.tactical.ui.Gfx.Look;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Tactical View's GUI, laid out as mockup 1 ("rail") and drawn in the MCB replay viewer's style: a tool rail on the
 * left (Camera, Area, Jobs, Schematic, Help), one panel beside it, a contextual bottom bar and a status chip at
 * the top centre. Immediate mode: every frame draws the GUI and records its clickable zones; input is hit-tested
 * against the zones of the last frame. Each action lives in exactly one place.
 */
final class TacticalHud {
    enum Tab {
        CAMERA("Camera", "V", Items.SPYGLASS),
        AREA("Area", "T", Items.IRON_PICKAXE),
        JOBS("Jobs", "J", Items.CLOCK),
        SCHEMATIC("Schematic", "K", Items.BRICKS),
        HELP("Help", "H", Items.BOOK);

        final String title;
        final String key;
        final Item icon;

        Tab(String title, String key, Item icon) {
            this.title = title;
            this.key = key;
            this.icon = icon;
        }
    }

    private record Zone(double x, double y, double w, double h, Runnable action, int id) {
        boolean contains(double px, double py) {
            return px >= x && px < x + w && py >= y && py < y + h;
        }
    }

    static final double M = 12;
    static final double RAIL_W = 110;
    static final double PANEL_X = 134;
    static final double PANEL_W = 350;
    static final double BAR_H = 96;

    private final TacticalView view;
    private final TacticalScreen screen;
    private final List<Zone> zones = new ArrayList<>();
    private final List<double[]> blockers = new ArrayList<>();
    private List<Zone> lastZones = List.of();
    private List<double[]> lastBlockers = List.of();
    private int nextId;
    private int pressedId = -1;
    Tab tab;
    boolean jobsHistory;
    double jobsScroll;
    private double jobsListTop, jobsListBottom;
    /** The schematic list: first name shown (the wheel over the list scrolls it) and where it was drawn last frame. */
    private int schemScroll;
    private double schemListTop, schemListBottom;
    private String flash;
    private long flashUntil;
    /** Last frame's unit, so input (in GUI pixels) maps to the same CSS pixels the frame was drawn in. */
    private double lastU = 1;
    private int lastGuiScale = 2;

    TacticalHud(TacticalView view, TacticalScreen screen) {
        this.view = view;
        this.screen = screen;
    }

    // ---- input ------------------------------------------------------------------------------------------------
    double cssX(double guiX) { return guiX * lastGuiScale / lastU; }
    double cssY(double guiY) { return guiY * lastGuiScale / lastU; }

    boolean overUi(double guiX, double guiY) {
        double x = cssX(guiX), y = cssY(guiY);
        for (double[] b : lastBlockers) if (x >= b[0] && x < b[0] + b[2] && y >= b[1] && y < b[1] + b[3]) return true;
        return false;
    }

    /** Press on the GUI: remembers the zone; the action runs on release over the same zone (like a button). */
    boolean press(double guiX, double guiY) {
        double x = cssX(guiX), y = cssY(guiY);
        pressedId = -1;
        cubeDragged = false;
        cubePressed = !cube.pickerOpen && cubeBox(x, y);
        if (radial != null && !radialHit(x, y)) {
            // a click away from the radial menu only closes it
            closeRadial();
            return true;
        }
        if (cube.pickerOpen && !pickerBox(x, y) && !cubeBox(x, y)) {
            // a click outside the open block picker only closes it
            cube.closePicker();
            return true;
        }
        for (int i = lastZones.size() - 1; i >= 0; i--) {
            Zone z = lastZones.get(i);
            if (z.contains(x, y)) {
                pressedId = z.id;
                return true;
            }
        }
        return overUi(guiX, guiY);
    }

    void release(double guiX, double guiY) {
        double x = cssX(guiX), y = cssY(guiY);
        int id = pressedId;
        pressedId = -1;
        releaseX = x;
        releaseY = y;
        if (cubePressed && cubeDragged) {
            cubePressed = false;
            return;
        }
        cubePressed = false;
        for (int i = lastZones.size() - 1; i >= 0; i--) {
            Zone z = lastZones.get(i);
            if (z.contains(x, y)) {
                if (z.id == id) z.action.run();
                return;
            }
        }
    }

    boolean scroll(double guiX, double guiY, double amount) {
        double x = cssX(guiX), y = cssY(guiY);
        if (cube.pickerOpen && pickerBox(x, y)) {
            cube.pickerScroll = Math.max(0, cube.pickerScroll - amount);
            return true;
        }
        if (tab == Tab.SCHEMATIC && x >= PANEL_X && x < PANEL_X + PANEL_W && y >= schemListTop && y < schemListBottom) {
            schemScroll = Math.max(0, schemScroll - (int) Math.signum(amount));
            return true;
        }
        if (tab == Tab.JOBS && x >= PANEL_X && x < PANEL_X + PANEL_W && y >= jobsListTop && y < jobsListBottom) {
            jobsScroll = Math.max(0, jobsScroll - amount * 30);
            return true;
        }
        return overUi(guiX, guiY);
    }

    void toggle(Tab t) {
        tab = tab == t ? null : t;
    }

    void say(String text) {
        flash = text;
        flashUntil = System.currentTimeMillis() + 10_000;
    }

    private void zone(double x, double y, double w, double h, Runnable action) {
        zones.add(new Zone(x, y, w, h, action, nextId++));
        if (pendingName != null) {
            named.put(pendingName, new double[] {x, y, w, h});
            pendingName = null;
        }
    }

    private String pendingName;
    private final Map<String, double[]> named = new java.util.LinkedHashMap<>();
    private Map<String, double[]> lastNamed = Map.of();

    /** Names the next clickable zone for the test hook's geometry. */
    private void name(String n) {
        pendingName = n;
    }

    /** Last frame's named zones: GUI-pixel rect and window-pixel centre. */
    Map<String, Object> namedRects() {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, double[]> e : lastNamed.entrySet()) {
            double[] r = e.getValue();
            double k = lastU / lastGuiScale;
            out.put(e.getKey(), Map.of(
                "x", r[0] * k, "y", r[1] * k, "w", r[2] * k, "h", r[3] * k,
                "winCenter", List.of((r[0] + r[2] / 2) * lastU, (r[1] + r[3] / 2) * lastU)));
        }
        return out;
    }

    private boolean pressedHere(Gfx f, double x, double y, double w, double h) {
        if (pressedId < 0 || !f.hover(x, y, w, h)) return false;
        for (Zone z : lastZones) if (z.id == pressedId) return z.contains(f.mx, f.my);
        return false;
    }

    private void block(double x, double y, double w, double h) {
        blockers.add(new double[] {x - 2, y - 2, w + 4, h + 4});
    }

    /** A vanilla-sprite button that runs {@code action} when clicked. */
    private void button(Gfx f, double x, double y, double w, double h, String label, boolean enabled, Look look, Runnable action) {
        int id = nextId;
        f.button(x, y, w, h, label, enabled, look, enabled && pressedId == id && f.hover(x, y, w, h));
        if (enabled) zone(x, y, w, h, action);
        else {
            nextId++;
            pendingName = null;
        }
    }

    /** Button label + key cap ("Confirm [Enter]"), drawn as one button. */
    private void keyButton(Gfx f, double x, double y, double w, double h, String label, String key, boolean enabled, Look look, Runnable action) {
        button(f, x, y, w, h, "", enabled, look, action);
        double lw = f.mcWidth(label, 13), kw = key == null ? 0 : f.mcWidth(key, 10) + 10;
        double total = lw + (key == null ? 0 : 8 + kw);
        double tx = x + (w - total) / 2;
        boolean hot = enabled && f.hover(x, y, w, h);
        f.mcText(label, tx, y + (h - f.mcHeight(13)) / 2, 13, !enabled ? 0xFFA0A0A0 : hot ? 0xFFFFFFA0 : 0xFFFFFFFF, true);
        if (key != null) {
            double ky = y + (h - (f.mcHeight(10) + 6)) / 2;
            f.keycap(key, tx + lw + 8, ky, 10);
        }
    }

    // ---- frame ------------------------------------------------------------------------------------------------
    void render(Gfx f) {
        lastU = f.u;
        lastGuiScale = f.guiScale;
        zones.clear();
        blockers.clear();
        named.clear();
        nextId = 0;
        f.begin();
        try {
            drawWorldLabels(f);
            drawPivotCrosshair(f);
            drawRail(f);
            drawStatusChip(f);
            drawViewCube(f);
            double barTop = f.height - M - BAR_H;
            if (tab != null) drawPanel(f, barTop - M);
            drawBottomBar(f, barTop);
            drawRadial(f);
        }
        finally {
            f.end();
        }
        lastZones = List.copyOf(zones);
        lastNamed = new java.util.LinkedHashMap<>(named);
        lastBlockers = List.copyOf(blockers);
    }

    // ---- rail ---------------------------------------------------------------------------------------------------
    private void drawRail(Gfx f) {
        double top = M, bottom = f.height - M - BAR_H - M;
        f.bevel(M, top, RAIL_W, bottom - top, Gfx.PANEL);
        block(M, top, RAIL_W, bottom - top);
        double x = M + 7, w = RAIL_W - 14, h = 64, y = top + 7;
        y = railButton(f, Tab.CAMERA, x, y, w, h);
        y = railSep(f, x, y, w);
        y = railButton(f, Tab.AREA, x, y, w, h);
        y = railButton(f, Tab.JOBS, x, y, w, h);
        y = railSep(f, x, y, w);
        railButton(f, Tab.SCHEMATIC, x, y, w, h);
        double hy = bottom - 7 - h;
        railSep(f, x, hy - 10, w);
        railButton(f, Tab.HELP, x, hy, w, h);
    }

    private double railSep(Gfx f, double x, double y, double w) {
        f.fill(x + 4, y + 3, w - 8, 2, Gfx.LINE);
        f.fill(x + 4, y + 5, w - 8, 2, Gfx.HI);
        return y + 10;
    }

    private double railButton(Gfx f, Tab t, double x, double y, double w, double h) {
        boolean open = tab == t;
        boolean hot = f.hover(x, y, w, h);
        if (open) f.fill(x, y, w, h, Gfx.PANEL_OPEN);
        else if (hot) f.fill(x, y, w, h, Gfx.PANEL2);
        if (open) f.underline(x, y, w, h, Gfx.LAPIS);
        f.item(new ItemStack(t.icon), x + (w - 26) / 2, y + 8, 26);
        double lw = f.mcWidth(t.title, 14);
        f.mcText(t.title, x + (w - lw) / 2, y + 40, 14, hot ? 0xFFFFFFA0 : 0xFFFFFFFF, true);
        f.mcText(t.key, x + w - f.mcWidth(t.key, 10) - 3, y + 3, 10, Gfx.IDS, false);
        int badge = badge(t);
        if (badge > 0) {
            String s = Integer.toString(badge);
            double bw = f.mcWidth(s, 10) + 8;
            f.fill(x + 3, y + 3, bw, 15, Gfx.GOLD);
            f.mcText(s, x + 7, y + 6, 10, 0xFF2A2000, false);
        }
        name("tab:" + t.name());
        zone(x, y, w, h, () -> toggle(t));
        return y + h + 5;
    }

    private int badge(Tab t) {
        return switch (t) {
            case JOBS -> (int) jobs().stream().filter(r -> !r.status().terminal()).count();
            default -> 0;
        };
    }

    // ---- status chip --------------------------------------------------------------------------------------------
    private void drawStatusChip(Gfx f) {
        double w = 430, h = 36, x = Math.max(PANEL_X + PANEL_W + M, (f.width - w) / 2), y = M;
        if (tab == null) x = (f.width - w) / 2;
        chipRight = x + w;
        f.bevel(x, y, w, h, Gfx.PANEL);
        block(x, y, w, h);
        f.mcText("MCB", x + 14, y + 11, 16, Gfx.GRASS, false);
        f.mcText(view.activeView() == null ? "" : view.activeView().toString(), x + 62, y + 12, 13, 0xFFFFFFFF, true);
        BlockPos hov = view.hoveredBlock();
        String block = hov == null ? "block -" : "block " + hov.getX() + " " + hov.getY() + " " + hov.getZ() + (view.hoveredProjected() ? " (est.)" : "");
        f.mono(block, x + 160, y + 10, 12, view.hoveredProjected() ? Gfx.PURPLE : Gfx.DIM);
        String tag = modeTag();
        double tw = f.mcWidth(tag, 12) + 14;
        double tx = x + w - tw - 8;
        f.litFace(tx, y + 7, tw, 22, tag.equals("PAUSED") ? Gfx.GOLD : Gfx.PASS_BG);
        f.mcText(tag, tx + 7, y + 11, 12, tag.equals("PAUSED") ? 0xFF2A2000 : 0xFFD8F5CC, false);
    }

    private String modeTag() {
        String state = McbcPort.jobState();
        if (state.equals("RUNNING")) return "BUILDING";
        if (state.equals("PAUSED")) return "PAUSED";
        if (AreaJobRunner.INSTANCE.paused()) return "PAUSED";
        if (AreaJobRunner.INSTANCE.active()) return "WORKING";
        if (view.schematic().placing() && tab == Tab.SCHEMATIC) return "PLACE";
        if (hasSelection()) return "AREA";
        if (view.selfPathing()) return "MOVE";
        return "LOOK";
    }

    // ---- panel ----------------------------------------------------------------------------------------------------
    private void drawPanel(Gfx f, double maxBottom) {
        double x = PANEL_X, y = M, w = PANEL_W;
        double height = switch (tab) {
            case CAMERA -> 530;
            case AREA -> areaPanelHeight();
            case JOBS -> jobsPanelHeight();
            case SCHEMATIC -> schemContentEnd > 0 ? schemContentEnd + 16 - y : maxBottom - y;
            case HELP -> 579;
        };
        height = Math.min(height, maxBottom - y);
        f.bevel(x, y, w, height, Gfx.PANEL);
        block(x, y, w, height);
        // header: deepslate under 55 % black, 2px line under it, 24px title with a 24px icon
        f.deepslate(x, y, w, 46);
        f.fill(x, y + 46, w, 2, Gfx.LINE);
        f.item(new ItemStack(tab.icon), x + 16, y + 11, 24);
        f.mcText(tab.title, x + 50, y + 12, 24, 0xFFFFFFFF, true);
        double cx = x + w - 46;
        boolean xh = f.hover(cx, y + 1, 44, 44);
        if (xh) f.fill(cx, y + 1, 44, 44, Gfx.RED);
        f.mcText("x", cx + (44 - f.mcWidth("x", 20)) / 2, y + 12, 20, xh ? 0xFFFFFFFF : Gfx.DIM, false);
        name("close");
        zone(cx, y + 1, 44, 44, () -> tab = null);
        double cy = y + 48 + 12;
        double cw = w - 32, cxl = x + 16;
        switch (tab) {
            case CAMERA -> cameraPanel(f, cxl, cy, cw);
            case AREA -> areaPanel(f, cxl, cy, cw);
            case JOBS -> jobsPanel(f, cxl, cy, cw, y + height - 16);
            // the list's room comes from the window, not from the panel height (which follows the content)
            case SCHEMATIC -> schematicPanel(f, cxl, cy, cw, maxBottom - 16);
            case HELP -> helpPanel(f, cxl, cy, cw);
        }
    }

    /** Where the schematic panel's content ended last frame (CSS px), so the panel hugs it as the viewer's does. */
    private double schemContentEnd;

    private double jobsPanelHeight() {
        List<JobRunView> all = jobs();
        long done = all.stream().filter(r -> r.status().terminal()).count();
        long n = jobsHistory ? done : all.size() - done;
        return 60 + 52 + Math.max(1, n) * 82 + (screen.selectedRunView() == null ? 0 : 200) + 10;
    }

    private double heading(Gfx f, String text, double x, double y) {
        f.mcText(text, x, y, 13, Gfx.GOLD, true);
        return y + 22;
    }

    /** A label/value row like the viewer's Info panel. */
    private double kv(Gfx f, String key, String value, double x, double y, double w, int valueColor, Face face) {
        f.sans(key, x, y, 14, Gfx.DIM);
        f.textRight(value, x + w, y, face, face == Face.MONO ? 12.5 : 14, valueColor);
        return y + 25;
    }

    // ---- Camera --------------------------------------------------------------------------------------------------
    private void cameraPanel(Gfx f, double x, double y, double w) {
        y = heading(f, "VIEW", x, y);
        double[] fd = view.focusAndDistance();
        double[] yp = view.yawPitch();
        y = kv(f, "Mode", String.valueOf(view.activeView()), x, y, w, Gfx.TEXT, Face.SANS);
        y = kv(f, "Yaw / pitch", String.format(Locale.ROOT, "%.0f / %.0f", yp[0], yp[1]), x, y, w, Gfx.TEXT, Face.MONO);
        y = kv(f, "Distance", String.format(Locale.ROOT, "%.0f blocks", fd[3]), x, y, w, Gfx.TEXT, Face.SANS);
        y = kv(f, "Pivot", String.format(Locale.ROOT, "%.0f, %.0f, %.0f", fd[0], fd[1], fd[2]), x, y, w, Gfx.TEXT, Face.MONO);
        y += 6;
        y = heading(f, "MOVEMENT", x, y);
        f.sans("Move speed", x, y + 10, 14, Gfx.DIM);
        String speed = String.format(Locale.ROOT, "x%.2f", view.moveSpeedValue());
        button(f, x + w - 130, y, 40, 36, "-", true, Look.NORMAL, () -> view.adjustMoveSpeed(-1));
        f.mcText(speed, x + w - 84 + (38 - f.mcWidth(speed, 13)) / 2, y + 12, 13, Gfx.GOLD, true);
        button(f, x + w - 40, y, 40, 36, "+", true, Look.NORMAL, () -> view.adjustMoveSpeed(1));
        y += 46;
        f.sans("Ctrl+wheel also changes it. Shift = 4x.", x, y, 13, Gfx.IDS);
        y += 30;
        y = heading(f, "PRESETS", x, y);
        String[] names = {"Top", "Side", "Orbit", "Freecam"};
        TacticalView.ViewMode[] modes = TacticalView.ViewMode.values();
        double bw = (w - 8) / 2;
        for (int i = 0; i < 4; i++) {
            boolean on = view.activeView() == modes[i];
            double bx = x + (i % 2) * (bw + 8), by = y + (i / 2) * 44;
            TacticalView.ViewMode mode = modes[i];
            name("view:" + (i + 1));
            button(f, bx, by, bw, 36, "", !hasSelection(), on ? Look.GOLD_ON : Look.NORMAL, () -> view.selectView(mode));
            f.keycap(Integer.toString(i + 1), bx + 10, by + 10, 10);
            f.mcText(names[i], bx + 36, by + 12, 13, on ? 0xFFFFFFA0 : 0xFFFFFFFF, true);
        }
        y += 88;
        f.sans("Or click a face of the cube (top right).", x, y, 13, Gfx.IDS);
        y += 30;
        y = heading(f, "RIGHT CLICK", x, y);
        TacticalView.RightClickMode[] rmodes = TacticalView.RightClickMode.values();
        for (int i = 0; i < rmodes.length; i++) {
            TacticalView.RightClickMode m = rmodes[i];
            boolean on = view.rightClickMode() == m;
            name("rightClick:" + m.name());
            button(f, x + i * (bw + 8), y, bw, 36, m.toString(), true, on ? Look.TOGGLED : Look.NORMAL, () -> view.setRightClickMode(m));
        }
    }

    private String selfDoing() {
        if (McbcPort.botDriving()) return "building";
        if (McbcPort.hasJob()) return "paused";
        if (view.selfPathing()) return "walking";
        return "idle";
    }

    // ---- Area ----------------------------------------------------------------------------------------------------
    private boolean hasSelection() {
        AreaSelection s = view.areaSelection();
        return s != null && view.isCurrentDimension(s.dimension());
    }

    private double areaPanelHeight() {
        int ops = OperationCatalog.standard().entries().size();
        return 60 + 22 + ops * 50 + (hasSelection() ? 22 + 4 * 25 + (screen.workflow().mineSelected() ? 90 : 0) : 80) + 60;
    }

    private void areaPanel(Gfx f, double x, double y, double w) {
        y = heading(f, "1. OPERATION", x, y);
        boolean sel = hasSelection();
        OperationKey chosen = screen.workflow().selectedOperation();
        for (OperationType type : OperationCatalog.standard().entries()) {
            boolean on = type.key().equals(chosen);
            boolean available = AreaJobRunner.available(type.key());
            double h = 44;
            boolean hot = available && f.hover(x, y, w, h);
            f.fill(x, y, w, h, on ? 0xFF2A2B22 : hot ? Gfx.PANEL2 : 0xFF1F2227);
            f.ring(x, y, w, h, 2, on ? Gfx.GOLD : Gfx.LINE);
            String slot = Integer.toString(type.presentation().hotbarSlot());
            f.inset(x + 8, y + 12, 20, 20, Gfx.LO);
            f.mcText(slot, x + 8 + (20 - f.mcWidth(slot, 11)) / 2, y + 17, 11, available ? Gfx.TEXT : Gfx.IDS, false);
            f.fill(x + 36, y + 18, 8, 8, available ? opColor(type.key()) : Gfx.IDS);
            f.mcText(type.presentation().name(), x + 54, y + 6, 14, available ? 0xFFFFFFFF : Gfx.DIM, true);
            String sub = available ? type.presentation().description() : mcbc.tactical.ops.AreaTasks.NOT_AVAILABLE;
            f.sans(f.fit(sub, Face.SANS, 12, w - 64), x + 54, y + 25, 12, available ? Gfx.DIM : Gfx.IDS);
            name("op:" + type.presentation().hotbarSlot());
            if (available) zone(x, y, w, h, () -> screen.chooseOperation(type.key()));
            else zone(x, y, w, h, () -> say(type.presentation().name() + " is " + mcbc.tactical.ops.AreaTasks.NOT_AVAILABLE + "."));
            y += h + 6;
        }
        y += 6;
        if (!sel) {
            y = heading(f, "2. AREA", x, y);
            if (chosen == null) {
                f.sans("Pick an operation above (or press 1-7),", x, y, 13, Gfx.DIM);
                f.sans("then drag its area on the ground.", x, y + 18, 13, Gfx.DIM);
            }
            else {
                f.sans("Left-drag on the ground to set the area", x, y, 13, Gfx.GOLD);
                f.sans("(Ctrl+right-drag works too). Esc: change operation.", x, y + 18, 13, Gfx.DIM);
            }
            return;
        }
        y = heading(f, "2. AREA", x, y);
        AreaSelection s = view.areaSelection();
        BlockPos min = s.min(), max = s.max();
        int sx = max.getX() - min.getX() + 1, sy = max.getY() - min.getY() + 1, sz = max.getZ() - min.getZ() + 1;
        y = kv(f, "Size", sx + " x " + sy + " x " + sz, x, y, w, Gfx.TEXT, Face.MONO);
        y = kv(f, "Blocks", String.format(Locale.ROOT, "%,d", (long) sx * sy * sz), x, y, w, Gfx.TEXT, Face.MONO);
        y = kv(f, "From", min.getX() + ", " + min.getY() + ", " + min.getZ(), x, y, w, Gfx.TEXT, Face.MONO);
        y = kv(f, "To", max.getX() + ", " + max.getY() + ", " + max.getZ() + (s.hasProjectedAnchor() ? " (est.)" : ""), x, y, w,
            s.hasProjectedAnchor() ? Gfx.PURPLE : Gfx.TEXT, Face.MONO);
        TacticalJobWorkflow.MinePreview mine = screen.workflow().minePreview();
        if (mine != null) {
            y += 4;
            y = heading(f, "MINE PLAN", x, y);
            List<String> lines = MinePlanLines.strip(mine, screen.workflow().overlay().count(), screen.workflow().overlay().total());
            int color = mine.state() == TacticalJobWorkflow.MineState.BLOCKED ? Gfx.BAD : Gfx.TEXT;
            f.sans(f.fit(lines.get(0), Face.SANS, 13, w), x, y, 13, color);
            f.sans(f.fit(lines.get(1), Face.SANS, 12, w), x, y + 20, 12, Gfx.DIM);
            f.sans("F switches the filter.", x, y + 40, 12, Gfx.IDS);
        }
    }

    private static int opColor(OperationKey key) {
        return switch (key.typeId().value()) {
            case "mcbc:mine" -> Gfx.ORANGE;
            case "mcbc:clear" -> Gfx.RED;
            case "mcbc:flatten" -> Gfx.GOLD;
            case "mcbc:chop_trees" -> Gfx.GRASS;
            case "mcbc:dig_path" -> 0xFFB08050;
            case "mcbc:create_farm" -> Gfx.DIAMOND;
            case "mcbc:build" -> Gfx.LAPIS;
            default -> Gfx.DIM;
        };
    }

    // ---- Jobs ----------------------------------------------------------------------------------------------------
    private List<JobRunView> jobsCache = List.of();
    private long jobsCacheFrame = -1;
    private long frameCounter;

    private List<JobRunView> jobs() {
        if (jobsCacheFrame != frameCounter) {
            try {
                jobsCache = AreaJobs.projection();
            } catch (RuntimeException unavailable) {
                jobsCache = List.of();
            }
            jobsCacheFrame = frameCounter;
        }
        return jobsCache;
    }

    void nextFrame() {
        frameCounter++;
    }

    private void jobsPanel(Gfx f, double x, double y, double w, double bottom) {
        List<JobRunView> all = jobs();
        List<JobRunView> queue = new ArrayList<>(), history = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0; i--) (all.get(i).status().terminal() ? history : queue).add(all.get(i));
        // tab strip (.seg)
        f.inset(x, y, w, 40, Gfx.LO);
        double tw = (w - 9) / 2;
        name("jobs:queue");
        segment(f, x + 3, y + 3, tw, 34, "Queue (" + queue.size() + ")", !jobsHistory, () -> { jobsHistory = false; jobsScroll = 0; });
        name("jobs:history");
        segment(f, x + 6 + tw, y + 3, tw, 34, "History (" + history.size() + ")", jobsHistory, () -> { jobsHistory = true; jobsScroll = 0; });
        y += 52;
        List<JobRunView> rows = jobsHistory ? history : queue;
        JobRunView detail = screen.selectedRunView();
        double detailH = detail == null ? 0 : 200;
        jobsListTop = y;
        jobsListBottom = bottom - detailH;
        double rowH = 74;
        double maxScroll = Math.max(0, rows.size() * (rowH + 8) - (jobsListBottom - jobsListTop));
        jobsScroll = Math.min(jobsScroll, maxScroll);
        if (rows.isEmpty()) f.sans(jobsHistory ? "No finished jobs yet." : "Nothing queued. Select an area to queue one.", x, y + 4, 13, Gfx.IDS);
        double ry = y - jobsScroll;
        for (JobRunView run : rows) {
            if (ry + rowH > jobsListBottom + 0.5) break;
            if (ry >= y - 0.5) jobRow(f, run, x, ry, w, rowH);
            ry += rowH + 8;
        }
        if (detail != null) {
            double dy = bottom - detailH + 6;
            f.fill(x, dy - 6, w, 2, Gfx.ROW_LINE);
            dy = heading(f, "JOB DETAILS", x, dy + 2);
            List<String> lines = JobDetailLines.of(detail, false, Instant.now());
            for (String line : lines) {
                if (dy > bottom - 16) break;
                f.sans(f.fit(line, Face.SANS, 12, w), x, dy, 12, line.startsWith("state:") ? Gfx.GOLD : Gfx.TEXT);
                dy += 17;
            }
        }
    }

    private void segment(Gfx f, double x, double y, double w, double h, String label, boolean on, Runnable action) {
        boolean hot = f.hover(x, y, w, h);
        if (on) f.litFace(x, y, w, h, Gfx.GRASS);
        else if (hot) f.fill(x, y, w, h, Gfx.PANEL2);
        double lw = f.mcWidth(label, 13);
        f.mcText(label, x + (w - lw) / 2, y + (h - f.mcHeight(13)) / 2, 13, on ? 0xFF10200A : Gfx.DIM, false);
        zone(x, y, w, h, action);
    }

    private void jobRow(Gfx f, JobRunView run, double x, double y, double w, double h) {
        boolean selected = run.id().equals(screen.selectedRunId());
        boolean hot = f.hover(x, y, w, h);
        f.fill(x, y, w, h, selected ? Gfx.PANEL_OPEN : hot ? Gfx.PANEL2 : 0xFF1F2227);
        f.ring(x, y, w, h, 2, Gfx.LINE);
        if (selected) f.leftStripe(x, y, w, h, Gfx.LAPIS);
        name("job:" + run.id().value());
        zone(x, y, w, h, () -> screen.selectRun(run.id()));
        OperationType op = OperationCatalog.standard().require(run.operationKey());
        String size = run.region().map(TacticalHud::regionSize).orElse("");
        f.mcText(op.presentation().name() + (size.isEmpty() ? "" : " " + size), x + 12, y + 10, 14, 0xFFFFFFFF, true);
        String when = run.status().terminal() ? "ended " + ago(run.updatedAt()) : "queued " + ago(run.createdAt());
        f.sans(when + (run.fromEarlierSession() ? " - earlier session" : ""), x + 12, y + 30, 12, Gfx.DIM);
        String st = run.status().name();
        double tw = f.mcWidth(st, 10) + 12;
        int bg = switch (run.status()) {
            case RUNNING -> Gfx.PASS_BG;
            case QUEUED, BLOCKED -> 0xFF6B5A1E;
            case SUCCEEDED -> 0xFF2F5A24;
            case FAILED -> 0xFF8A2A24;
            case CANCELLED -> 0xFF3A3D45;
        };
        f.litFace(x + w - tw - 10, y + 10, tw, 18, bg);
        f.mcText(st, x + w - tw - 4, y + 14, 10, 0xFFE8F0E0, false);
        // progress, live from the runner for the job this client is working on, and the job's buttons
        AreaJobRunner runner = AreaJobRunner.INSTANCE;
        boolean mine = run.id().equals(runner.current());
        boolean startable = run.status() == JobRunStatus.QUEUED && !runner.owns(run.id()) && AreaJobRunner.executable(run.operationKey());
        double buttons = (cancellable(run) ? 96 : 0) + (mine || startable ? 96 : 0);
        double by = y + 50;
        double barW = w - 24 - buttons;
        double frac = mine && runner.progress() >= 0 ? runner.progress()
            : run.progress().map(p -> p.total() == 0 ? 0.0 : p.completed() / (double) p.total()).orElse(-1.0);
        String line = mine ? (runner.paused() ? "paused: " + runner.pauseReason() : runner.status())
            : run.status() == JobRunStatus.QUEUED && runner.owns(run.id()) ? "waiting for the current job"
            : run.status() == JobRunStatus.QUEUED && !startable && run.executionUnavailable().isPresent() ? mcbc.tactical.ops.AreaTasks.NOT_AVAILABLE
            : run.status() == JobRunStatus.QUEUED && startable ? "not started (press Start)"
            : run.reason();
        if (frac >= 0 && !run.status().terminal() || run.status() == JobRunStatus.SUCCEEDED) {
            double fr = Math.max(0, frac);
            progressBar(f, x + 12, by - 6, barW - 56, 10, fr);
            f.mono(Math.round(fr * 100) + "%", x + 12 + barW - 48, by - 9, 12, Gfx.TEXT);
            f.sans(f.fit(line == null ? "" : line, Face.SANS, 11, barW), x + 12, by + 6, 11, mine && runner.paused() ? Gfx.GOLD : Gfx.DIM);
        } else {
            f.sans(f.fit(line == null || line.isBlank() ? "no progress reported" : line, Face.SANS, 12, barW),
                x + 12, by - 2, 12, run.status() == JobRunStatus.FAILED ? Gfx.BAD : Gfx.IDS);
        }
        double bx = x + w - 96;
        if (cancellable(run)) {
            name("cancel:" + run.id().value());
            button(f, bx, y + 40, 84, 28, "Cancel", true, Look.DANGER, () -> screen.cancelRun(run));
            bx -= 96;
        }
        if (mine) {
            name("pause:" + run.id().value());
            boolean paused = runner.paused();
            button(f, bx, y + 40, 84, 28, paused ? "Resume" : "Pause", true, Look.NORMAL, () -> togglePause());
        }
        else if (startable) {
            name("start:" + run.id().value());
            button(f, bx, y + 40, 84, 28, "Start", true, Look.NORMAL, () -> {
                String blocked = PlayerDrive.areaJobBlocker();
                if (blocked != null) say("Not started: " + blocked + ".");
                else {
                    runner.enqueue(run.id());
                    say("Starting " + op.presentation().name() + (runner.current() != null ? " after the current job." : "."));
                }
            });
        }
    }

    /** Pause/Resume of the area job this client runs. Resuming from the screen hands the player back to the job. */
    void togglePause() {
        AreaJobRunner runner = AreaJobRunner.INSTANCE;
        if (runner.paused()) {
            String refused = runner.resume();
            say(refused != null ? refused : "Resumed. Esc pauses and gives you the controls.");
        }
        else {
            runner.pause("from Tactical View");
            if (view.watching()) view.exitWatch();
        }
    }

    static boolean cancellable(JobRunView run) {
        return !run.status().terminal();
    }

    private static String regionSize(BlockRegion r) {
        return (Math.abs(r.max().x() - r.min().x()) + 1) + "x" + (Math.abs(r.max().y() - r.min().y()) + 1) + "x" + (Math.abs(r.max().z() - r.min().z()) + 1);
    }

    private static String ago(Instant t) {
        long s = Math.max(0, Duration.between(t, Instant.now()).getSeconds());
        if (s < 60) return s + " s ago";
        if (s < 3600) return s / 60 + " min ago";
        return s / 3600 + " h ago";
    }

    /** The viewer's timeline bar: #07080a outer, #101216 track inset 2px, grass with a darker 3px bottom. */
    private void progressBar(Gfx f, double x, double y, double w, double h, double frac) {
        f.fill(x, y, w, h, Gfx.LINE);
        f.fill(x + 2, y + 2, w - 4, h - 4, Gfx.LO);
        double pw = (w - 4) * Math.max(0, Math.min(1, frac));
        if (pw > 0) {
            f.fill(x + 2, y + 2, pw, h - 4, Gfx.GRASS);
            f.fill(x + 2, y + h - 2 - Math.min(3, h - 4), pw, Math.min(3, h - 4), Gfx.GRASS_DARK);
        }
    }

    // ---- Schematic -------------------------------------------------------------------------------------------------
    private void schematicPanel(Gfx f, double x, double y, double w, double bottom) {
        SchematicPlacement sp = view.schematic();
        if (!McbcBridge.usable()) {
            f.sans("The embedded builder is not active", x, y, 13, Gfx.BAD);
            f.sans("(a standalone mcb-client jar replaces it).", x, y + 18, 13, Gfx.DIM);
            return;
        }
        y = heading(f, "SCHEMATICS", x, y);
        String[] names = McbcPort.schematicNames();
        McbcBridge.JobView job = McbcBridge.job();
        boolean busy = McbcPort.hasJob();
        if (names.length == 0) {
            f.sans("No schematics in .minecraft/schematics.", x, y, 13, Gfx.DIM);
            y += 26;
        }
        // what must still fit under the materials: the last build's result (up to 3 lines) and the supply row
        McbcBridge.JobView lastJob = McbcBridge.job();
        double reserve = 38 + 52 + 20 + 38;   // materials footer, supply row, the "+N more kinds" line, the gather button
        if (lastJob != null && lastJob.finished()) {
            String v = lastJob.pass() == null ? lastJob.endText() : lastJob.pass() ? "PASS" : "FAIL - " + lastJob.endText();
            reserve += 30 + 18 * f.wrap(stripExt(lastJob.name()) + ": " + v, Face.SANS, 13, w, 3).size() + 8;
        }
        boolean hasInfo = sp.info() != null && sp.info().error() == null;
        int shown = 0;
        schemScroll = Math.max(0, Math.min(schemScroll, names.length - 1));
        schemListTop = y;
        if (schemScroll > 0) {
            f.sans("^ " + schemScroll + " more above (wheel)", x, y, 12, Gfx.IDS);
            y += 20;
        }
        for (String name : java.util.Arrays.asList(names).subList(Math.min(schemScroll, names.length), names.length)) {
            // leave room for the materials heading and a row (when one is picked), the last build and the supply row
            if (shown >= 5 || y + 54 > bottom - reserve - (hasInfo ? 22 + 32 : 0) - 20) break;
            shown++;
            McbcBridge.Info info = McbcBridge.info(name);
            boolean on = name.equals(sp.name());
            double h = 48;
            boolean hot = !busy && f.hover(x, y, w, h);
            f.fill(x, y, w, h, on ? 0xFF2A2B22 : hot ? Gfx.PANEL2 : 0xFF1F2227);
            f.ring(x, y, w, h, 2, on ? Gfx.GOLD : Gfx.LINE);
            f.inset(x + 10, y + 14, 20, 20, Gfx.LO);
            if (on) f.litFace(x + 12, y + 16, 16, 16, Gfx.GRASS);
            f.mcText(f.fitMc(stripExt(name), 14, w - 60 - (job != null && !job.finished() && name.equals(job.name()) ? 90 : 0)), x + 42, y + 8, 14, 0xFFFFFFFF, true);
            String sub = info.error() != null ? info.error() : String.format(Locale.ROOT, "%,d blocks - %d x %d x %d", info.blocks(), info.sx(), info.sy(), info.sz());
            f.sans(f.fit(sub, Face.SANS, 12, w - 60), x + 42, y + 27, 12, info.error() != null ? Gfx.BAD : Gfx.DIM);
            if (job != null && !job.finished() && name.equals(job.name())) {
                String tag = job.state().equals("PAUSED") ? "PAUSED" : "BUILDING";
                double tw = f.mcWidth(tag, 10) + 12;
                f.litFace(x + w - tw - 10, y + 15, tw, 18, tag.equals("PAUSED") ? 0xFF6B5A1E : Gfx.PASS_BG);
                f.mcText(tag, x + w - tw - 4, y + 19, 10, 0xFFE8F0E0, false);
            }
            if (!busy && info.error() == null) {
                name("schem:" + name);
                zone(x, y, w, h, () -> view.pickSchematic(on ? null : name));
            }
            y += h + 6;
        }
        if (names.length > shown + schemScroll) {
            f.sans("+" + (names.length - shown - schemScroll) + " more (wheel to scroll)", x, y, 12, Gfx.IDS);
            y += 20;
        }
        schemListBottom = y;
        y += 6;
        McbcBridge.Info info = sp.info();
        if (info != null && info.error() == null) {
            y = heading(f, "MATERIALS - have / need", x, y);
            var plan = sp.min() == null ? null : McbcBridge.dryRunPlan(info, sp.min());
            List<Map.Entry<Item, Integer>> need = new ArrayList<>(info.need().entrySet());
            need.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
            mcbc.SupplyStock.Stock stock = mcbc.SupplyStock.stock();
            int rows = 0;
            boolean anyShort = false;
            for (Map.Entry<Item, Integer> e : need) {
                if (y > bottom - reserve - 32) {
                    f.sans("+" + (need.size() - rows) + " more kinds", x, y, 12, Gfx.IDS);
                    y += 20;
                    break;
                }
                rows++;
                int needN = e.getValue();
                if (plan != null) needN = plan.need.getOrDefault(McbcBridge.itemId(e.getKey()), 0);
                int have = McbcBridge.carried(e.getKey()) + stock.count(e.getKey());
                boolean shortOf = have < needN;
                anyShort |= shortOf;
                // short, but a supply container nobody has looked into yet may hold the rest
                boolean maybe = shortOf && stock.unknown() > 0;
                f.item(new ItemStack(e.getKey()), x, y - 2, 18);
                String nm = new ItemStack(e.getKey()).getHoverName().getString();
                f.sans(f.fit(nm, Face.SANS, 13, w - 150), x + 24, y, 13, Gfx.TEXT);
                String val = have + (maybe ? "+?" : "") + "/" + needN + (shortOf ? "  short " + (needN - have) + (maybe ? "?" : "") : "");
                f.textRight(val, x + w, y, Face.MONO, 12, maybe ? Gfx.GOLD : shortOf ? Gfx.BAD : Gfx.TEXT);
                double frac = needN == 0 ? 1 : Math.min(1, have / (double) needN);
                f.fill(x, y + 19, w, 5, Gfx.LO);
                f.fill(x, y + 19, w * frac, 5, maybe ? Gfx.GOLD : shortOf ? Gfx.RED : Gfx.GRASS);
                y += 32;
            }
            String[] foot = supplyFooter(stock);
            f.sans(foot[0], x, y, 12, stock.unknown() > 0 ? Gfx.GOLD : Gfx.IDS);
            f.sans(foot[1], x, y + 16, 12, stock.unknown() > 0 ? Gfx.GOLD : Gfx.IDS);
            y += 38;
            // (gather) short of something: the bot can go and get it (Baritone does the walking and digging)
            GatherOffer.Source gather = GatherOffer.now;
            if (gather != null && anyShort && sp.min() != null) {
                boolean bari = Baritones.present();
                boolean gathering = gather.gathering();
                String args = McbcBridge.buildArgs(info, sp.min());
                boolean confirm = gather.pending(args);
                name("schemGather");
                button(f, x, y, w, 30, !bari ? "Gather: needs Baritone" : gather.surveying() ? "Looking in your chests..." : gathering ? "Gathering..." : confirm ? "Confirm: gather, then build" : "Gather what's missing, then build",
                    bari && !busy && !gathering, confirm ? Look.PRIMARY : Look.NORMAL, () -> {
                        McbcBridge.command("gather " + args);
                        if (confirm) view.exit();
                        else say(gather.looksInChestsFirst() ? "It looks in your supply chests first; the plan comes in the chat. Then press again within 60 s to start." : "Gathering plan in the chat; press again within 60 s to start.");
                    });
                y += 38;
            }
        }
        McbcBridge.JobView last = McbcBridge.job();
        if (last != null && last.finished()) {
            y = heading(f, "LAST BUILD", x, y);
            String verdict = last.pass() == null ? last.endText() : last.pass() ? "PASS" : "FAIL - " + last.endText();
            for (String line : f.wrap(stripExt(last.name()) + ": " + verdict, Face.SANS, 13, w, 3)) {
                f.sans(line, x, y, 13, Boolean.TRUE.equals(last.pass()) ? Gfx.OK : Gfx.BAD);
                y += 18;
            }
            y += 8;
        }
        y = heading(f, "SUPPLY CONTAINERS", x, y);
        f.sans(McbcBridge.supplyCount() + " linked", x, y + 8, 14, Gfx.TEXT);
        name("supplyHere");
        button(f, x + w - 172, y, 104, 30, "Add nearby", !busy, Look.NORMAL, () -> { McbcBridge.command("supply here"); say("Linked the containers around you."); });
        button(f, x + w - 62, y, 62, 30, "Clear", !busy && McbcBridge.supplyCount() > 0, Look.NORMAL, () -> McbcBridge.command("supply clear"));
        schemContentEnd = y + 30;
    }

    /** Two short lines under the materials: what "have" counts, and which supply containers it could not count. */
    private static String[] supplyFooter(mcbc.SupplyStock.Stock stock) {
        if (stock.containers() == 0) return new String[] {"Have = carried. No supply containers yet:", "click a chest to add one."};
        int known = stock.containers() - stock.unknown();
        if (stock.unknown() == 0) {
            return new String[] {"Have = carried + " + stock.containers() + " supply container" + (stock.containers() == 1 ? "" : "s"),
                stock.live() ? "(read live from this world)." : "(as last seen open, " + ago(stock.oldestMs()) + ")."};
        }
        return new String[] {stock.unknown() + " of " + stock.containers() + " supply containers not looked into yet:",
            "open " + (stock.unknown() == 1 ? "it" : "them") + " once to count " + (stock.unknown() == 1 ? "its" : "their") + " contents"
                + (known > 0 ? " (" + known + " counted)." : ".")};
    }

    private static String ago(long ms) {
        long s = Math.max(0, (System.currentTimeMillis() - ms) / 1000);
        return s < 60 ? s + " s ago" : s < 3600 ? (s / 60) + " min ago" : (s / 3600) + " h ago";
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    // ---- Help ----------------------------------------------------------------------------------------------------
    private void helpPanel(Gfx f, double x, double y, double w) {
        y = heading(f, "CAMERA", x, y);
        y = help(f, "Left drag", "rotate around the pivot", x, y, w);
        y = help(f, "Right drag", "pan", x, y, w);
        y = help(f, "Middle drag", "on a block: orbit it; else pan", x, y, w);
        y = help(f, "Wheel", "zoom (dolly through the pivot)", x, y, w);
        y = help(f, "WASD  E/Q", "move, up/down; Shift 4x", x, y, w);
        y = help(f, "1 2 3 4  R", "Top, Side, Orbit, Freecam; recenter", x, y, w);
        y = help(f, "View cube", "click a face; drag turns; right-click: block", x, y, w);
        y = help(f, "Right click", view.rightClickMode() == TacticalView.RightClickMode.Radial
            ? "menu for that block (Camera panel)" : "move there at once (Camera panel)", x, y, w);
        y += 6;
        y = heading(f, "ORDERS", x, y);
        y = help(f, "Ctrl+right click", "move the selected bots there", x, y, w);
        y = help(f, "T  then 1-7", "pick an operation first", x, y, w);
        y = help(f, "Left drag", "then draw its area; Enter confirms", x, y, w);
        y = help(f, "Ctrl+right drag", "also draws an area", x, y, w);
        y = help(f, "Esc (working)", "pause the job, take control", x, y, w);
        y = help(f, "Drag arrows", "move a schematic; wheel on one: 1 block", x, y, w);
        y = help(f, "Click chest", "supply container on/off (Schematic)", x, y, w);
        y += 6;
        y = heading(f, "PANELS", x, y);
        y = help(f, "V T J K H", "Camera Area Jobs Schematic Help", x, y, w);
        help(f, "Esc", "back, then close Tactical View", x, y, w);
    }

    private double help(Gfx f, String keys, String what, double x, double y, double w) {
        f.mcText(keys, x, y + 2, 12, Gfx.TEXT, true);
        f.sans(f.fit(what, Face.SANS, 13, w - 130), x + 130, y, 13, Gfx.DIM);
        return y + 24;
    }

    // ---- bottom bar ------------------------------------------------------------------------------------------------
    private void drawBottomBar(Gfx f, double top) {
        double x = M, w = f.width - 2 * M, h = BAR_H;
        f.bevel(x, top, w, h, Gfx.PANEL);
        block(x, top, w, h);
        double cx = x + 20, cy = top + 22;
        String state = McbcPort.jobState();
        McbcBridge.JobView job = McbcBridge.job();
        if ((state.equals("RUNNING") || state.equals("PAUSED")) && job != null) buildingBar(f, cx, cy, x + w - 20, job, state);
        else if (view.schematic().placing() && tab == Tab.SCHEMATIC) placingBar(f, cx, cy, x + w - 20);
        else if (hasSelection() || screen.areaArmed()) areaBar(f, cx, cy, x + w - 20);
        else if (AreaJobRunner.INSTANCE.current() != null) jobBar(f, cx, cy, x + w - 20);
        else idleBar(f, cx, cy, x + w - 20);
    }

    private double label(Gfx f, String text, double x, double y) {
        f.mcText(text, x, y, 11, Gfx.GOLD, false);
        return y + 18;
    }

    private void divider(Gfx f, double x, double y) {
        f.fill(x, y - 10, 2, 66, Gfx.LINE);
        f.fill(x + 2, y - 10, 2, 66, Gfx.HI);
    }

    private void idleBar(Gfx f, double x, double y, double right) {
        double by = label(f, "VIEW", x, y);
        name("recenter");
        keyButton(f, x, by, 120, 36, "Recenter", "R", true, Look.NORMAL, view::recenter);
        // right side: flash or hint, then Exit
        double ex = right - 100;
        name("exit");
        keyButton(f, ex, by, 100, 36, "Exit", "Esc", true, Look.NORMAL, view::exit);
        String a = "left-drag rotate - right-drag pan - wheel zoom";
        String b = "WASD move - E/Q up/down - H all controls";
        double room = ex - 18 - (x + 120 + 24);
        if (flashText() != null) {
            // a message (a build's end, a refusal) can be long: wrapped to two lines in the room left, never off screen
            List<String> lines = f.wrap(flashText(), Face.SANS, 13, room, 2);
            a = lines.isEmpty() ? "" : lines.get(0);
            b = lines.size() > 1 ? lines.get(1) : "";
        }
        f.textRight(f.fit(a, Face.SANS, 13, room), ex - 18, by - 2, Face.SANS, 13, flashText() != null ? Gfx.GOLD : Gfx.DIM);
        f.textRight(f.fit(b, Face.SANS, 13, room), ex - 18, by + 18, Face.SANS, 13, flashText() != null ? Gfx.GOLD : Gfx.DIM);
    }

    String flashText() {
        return flash != null && System.currentTimeMillis() < flashUntil ? flash : null;
    }

    private void areaBar(Gfx f, double x, double y, double right) {
        AreaSelection s = hasSelection() ? view.areaSelection() : null;
        OperationKey op = screen.workflow().selectedOperation();
        String opName = op == null ? null : OperationCatalog.standard().require(op).presentation().name();
        double by = label(f, "OPERATION", x, y);
        f.mcText(opName == null ? "choose 1-7" : opName, x, by + 6, 16, opName == null ? Gfx.DIM : 0xFFFFFFFF, true);
        double cx = x + 180;
        divider(f, cx, y);
        cx += 22;
        label(f, "AREA", cx, y);
        if (s != null) {
            BlockPos min = s.min(), max = s.max();
            int sx = max.getX() - min.getX() + 1, sy = max.getY() - min.getY() + 1, sz = max.getZ() - min.getZ() + 1;
            f.mcText(sx + " x " + sy + " x " + sz, cx, by, 14, Gfx.GOLD, true);
            f.mono(String.format(Locale.ROOT, "%,d blocks", (long) sx * sy * sz), cx, by + 20, 12, Gfx.TEXT);
        }
        else f.mcText("drag it", cx, by + 6, 14, Gfx.DIM, true);
        cx += 200;
        divider(f, cx, y);
        TacticalJobWorkflow.MinePreview mine = screen.workflow().minePreview();
        String status = s == null ? "Left-drag on the ground to set the " + opName + " area. Esc changes the operation."
            : mine != null ? MinePlanLines.hudLine(mine) : opName == null ? "Pick an operation in the Area panel (T) or press 1-7."
            : AreaJobRunner.INSTANCE.current() != null ? "Ready: Confirm queues it after the current job." : "Ready: Confirm starts it on you.";
        f.sans(f.fit(status, Face.SANS, 13, right - cx - 470), cx + 22, by + 4, 13, mine != null && mine.state() == TacticalJobWorkflow.MineState.BLOCKED ? Gfx.BAD : Gfx.DIM);
        name("clearSelection");
        button(f, right - 440, by, 170, 36, s == null ? "Cancel" : "Redraw area", true, Look.NORMAL, () -> {
            if (s == null) screen.workflow().clearOperation();
            view.cancelAreaSelection();
        });
        boolean ready = screen.workflow().ready();
        name("confirm");
        keyButton(f, right - 256, by, 256, 36, opName == null ? "Confirm" : "Confirm " + opName, "Enter", ready, Look.PRIMARY, screen::tryConfirm);
    }

    /** The area job this client runs: Pause/Resume, Cancel and its progress, like the build bar. */
    private void jobBar(Gfx f, double x, double y, double right) {
        AreaJobRunner runner = AreaJobRunner.INSTANCE;
        boolean paused = runner.paused();
        String name = runner.currentKind() == null ? "Job" : runner.currentKind().displayName();
        double by = label(f, paused ? "PAUSED" : "WORKING", x, y);
        f.mcText(name, x, by + 6, 14, 0xFFFFFFFF, true);
        double cx = x + 140;
        name("jobPause");
        button(f, cx, by, 110, 36, paused ? "Resume" : "Pause", true, Look.NORMAL, this::togglePause);
        name("jobCancel");
        button(f, cx + 120, by, 90, 36, "Cancel", true, Look.DANGER, () -> {
            JobRunView run = AreaJobs.find(runner.current()).orElse(null);
            if (run != null) screen.cancelRun(run);
        });
        cx += 230;
        divider(f, cx, y);
        cx += 22;
        label(f, "PROGRESS", cx, y);
        double barW = Math.max(120, right - cx - 330);
        float frac = runner.progress();
        progressBar(f, cx, by + 8, barW, 16, Math.max(0, frac));
        f.mono(frac < 0 ? "-" : Math.round(frac * 100) + "%", cx + barW + 12, by + 6, 13, Gfx.GOLD);
        String sub = paused ? "paused: " + runner.pauseReason() : runner.status();
        f.sans(f.fit(sub == null ? "" : sub, Face.SANS, 12, barW), cx, by + 28, 12, paused ? Gfx.GOLD : Gfx.DIM);
        double rx = right - 190;
        divider(f, rx - 22, y);
        label(f, "QUEUED", rx, y);
        f.mcText(Integer.toString(runner.waiting()), rx, by + 6, 14, 0xFFFFFFFF, true);
        keyButton(f, rx + 70, by, 120, 36, "Jobs", "J", true, Look.NORMAL, () -> tab = Tab.JOBS);
    }

    private void placingBar(Gfx f, double x, double y, double right) {
        SchematicPlacement sp = view.schematic();
        McbcBridge.Info info = sp.info();
        BlockPos min = sp.min();
        double by = label(f, "GHOST", x, y);
        f.mcText(f.fitMc(stripExt(info.name()), 14, 136), x, by + 2, 14, 0xFFFFFFFF, true);
        if (min != null) f.mono(min.getX() + " " + min.getY() + " " + min.getZ(), x, by + 22, 12, Gfx.DIM);
        double cx = x + 150;
        divider(f, cx, y);
        cx += 22;
        label(f, "NUDGE", cx, y);
        int[][] dir = {{-1, 0}, {0, 1}, {0, -1}, {1, 0}};
        int[] glyph = {0, 1, 2, 3};
        for (int i = 0; i < 4; i++) {
            int[] d = dir[i];
            name("nudge:" + i);
            button(f, cx, by, 36, 36, "", min != null, Look.NORMAL, () -> sp.nudgeScreen(d[0], d[1], view.yawPitch()[0]));
            f.arrow(cx + 18, by + 17, 14, glyph[i], min != null ? 0xFFFFFFFF : 0xFFA0A0A0);
            cx += 44;
        }
        cx += 10;
        label(f, "HEIGHT", cx, y);
        button(f, cx, by, 36, 36, "-", min != null, Look.NORMAL, () -> sp.raise(-1));
        String hs = sp.heightText();
        f.mcText(hs, cx + 44 + (40 - f.mcWidth(hs, 14)) / 2, by + 11, 14, 0xFFFFFFFF, true);
        button(f, cx + 88, by, 36, 36, "+", min != null, Look.NORMAL, () -> sp.raise(1));
        cx += 140;
        name("drop");
        keyButton(f, cx, by, 180, 36, "Drop to ground", "G", min != null, Look.NORMAL, sp::dropToGround);
        cx += 196;
        divider(f, cx, y);
        boolean pending = min != null && McbcBridge.dryRunPending(info, min);
        String msg1 = min == null ? "Point at the ground to place the ghost." : pending ? "Dry run done: materials are in the panel. Confirm within 60 s." : "Drag the arrows, or the wheel over an arrow. Click a chest: supply.";
        String msg2 = min == null ? "" : sp.floatingText();
        int c1 = Gfx.DIM, c2 = Gfx.GOLD;
        double room = right - cx - 270;
        if (flashText() != null) {
            List<String> lines = f.wrap(flashText(), Face.SANS, 13, room, 2);
            msg1 = lines.isEmpty() ? "" : lines.get(0);
            msg2 = lines.size() > 1 ? lines.get(1) : "";
            c1 = c2 = Gfx.GOLD;
        }
        f.sans(f.fit(msg1, Face.SANS, 13, room), cx + 22, by - 2, 13, c1);
        f.sans(f.fit(msg2, Face.SANS, 13, room), cx + 22, by + 18, 13, c2);
        name("schemStart");
        keyButton(f, right - 230, by, 230, 36, pending ? "Confirm start" : "Start building", pending ? "Enter" : null,
            min != null, Look.PRIMARY, view::startSchematic);
    }

    private void buildingBar(Gfx f, double x, double y, double right, McbcBridge.JobView job, String state) {
        boolean paused = state.equals("PAUSED");
        double by = label(f, paused ? "PAUSED" : "BUILDING", x, y);
        f.mcText(f.fitMc(stripExt(job.name()), 14, 126), x, by + 6, 14, 0xFFFFFFFF, true);
        double cx = x + 140;
        name("buildPause");
        button(f, cx, by, 110, 36, paused ? "Resume" : "Pause", true, Look.NORMAL, () -> {
            if (!paused) McbcBridge.command("pause");
            else if (view.watching()) McbcBridge.command("resume");
            else view.enterWatch(true);   // the builder only resumes with no screen open
        });
        name("buildStop");
        button(f, cx + 120, by, 90, 36, "Stop", true, Look.DANGER, () -> McbcBridge.command("stop"));
        cx += 230;
        divider(f, cx, y);
        cx += 22;
        label(f, "PROGRESS", cx, y);
        double barW = Math.max(120, right - cx - 330);
        double frac = job.total() == 0 ? 0 : job.placed() / (double) job.total();
        progressBar(f, cx, by + 8, barW, 16, frac);
        f.mono(String.format(Locale.ROOT, "%,d / %,d", job.placed(), job.total()), cx + barW + 12, by + 6, 13, Gfx.GOLD);
        String sub = paused ? "paused: " + job.pauseReason() : job.phase();
        f.sans(f.fit(sub == null ? "" : sub, Face.SANS, 12, barW), cx, by + 28, 12, paused ? Gfx.GOLD : Gfx.DIM);
        double rx = right - 190;
        divider(f, rx - 22, y);
        label(f, "CHESTS", rx, y);
        f.mcText(Integer.toString(McbcBridge.supplyCount()), rx, by + 6, 14, 0xFFFFFFFF, true);
        keyButton(f, rx + 70, by, 120, 36, "Details", null, true, Look.NORMAL, () -> tab = Tab.SCHEMATIC);
    }

    // ---- world labels ----------------------------------------------------------------------------------------------
    private void drawWorldLabels(Gfx f) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        worldTag(f, mc.player.getX(), mc.player.getY() + 2.3, mc.player.getZ(), mc.player.getName().getString() + " - " + selfDoing(),
            view.selfSelected() ? Gfx.GRASS : Gfx.LINE);
        // the running build, the ghost, the area and the last move order, labelled as the viewer labels its boxes
        McbcBridge.JobView job = McbcPort.hasJob() ? McbcBridge.job() : null;
        if (job != null) {
            worldTag(f, job.ox() + job.sx() / 2.0, job.oy() + job.sy() + 0.5, job.oz() + job.sz() / 2.0,
                stripExt(job.name()) + " - " + job.placed() + "/" + job.total(), Gfx.GRASS);
        }
        else if (tab == Tab.SCHEMATIC && view.schematic().placing() && view.schematic().min() != null) {
            SchematicPlacement sp = view.schematic();
            BlockPos m = sp.min();
            McbcBridge.Info in = sp.info();
            worldTag(f, m.getX() + in.sx() / 2.0, m.getY() + in.sy() + 0.5, m.getZ() + in.sz() / 2.0,
                stripExt(in.name()) + " - " + in.sx() + " x " + in.sy() + " x " + in.sz(), Gfx.DIAMOND);
        }
        JobRunView working = AreaJobRunner.INSTANCE.current() == null ? null : AreaJobs.find(AreaJobRunner.INSTANCE.current()).orElse(null);
        if (working != null && working.region().isPresent()) {
            BlockRegion r = working.region().get();
            float p = AreaJobRunner.INSTANCE.progress();
            worldTag(f, (r.min().x() + r.max().x() + 1) / 2.0, r.max().y() + 1.5, (r.min().z() + r.max().z() + 1) / 2.0,
                AreaJobRunner.INSTANCE.currentKind().displayName() + (p >= 0 ? " " + Math.round(p * 100) + "%" : "")
                    + (AreaJobRunner.INSTANCE.paused() ? " (paused)" : ""), AreaJobRunner.INSTANCE.paused() ? Gfx.GOLD : Gfx.GRASS);
        }
        AreaSelection sel = view.areaSelection();
        if (sel != null && view.isCurrentDimension(sel.dimension())) {
            BlockPos a = sel.min(), b = sel.max();
            String op = screen.workflow().selectedOperation() == null ? "Area"
                : OperationCatalog.standard().require(screen.workflow().selectedOperation()).presentation().name();
            worldTag(f, (a.getX() + b.getX() + 1) / 2.0, b.getY() + 1.5, (a.getZ() + b.getZ() + 1) / 2.0,
                op + " " + (b.getX() - a.getX() + 1) + "x" + (b.getY() - a.getY() + 1) + "x" + (b.getZ() - a.getZ() + 1), Gfx.ORANGE);
        }
        BlockPos dest = view.lastDestinationPos();
        if (dest != null && view.selfPathing()) {
            worldTag(f, dest.getX() + 0.5, dest.getY() + 1.6, dest.getZ() + 0.5, dest.getX() + " " + dest.getY() + " " + dest.getZ(), Gfx.GOLD);
        }
    }

    private void worldTag(Gfx f, double wx, double wy, double wz, String text, int ring) {
        double[] p = view.project(wx, wy, wz);
        if (p == null) return;
        double sx = p[0] * f.width, sy = p[1] * f.height;
        double tw = f.mcWidth(text, 11) + 16, th = 22;
        double x = sx - tw / 2, y = sy - th;
        if (x < 0 || y < 0 || x + tw > f.width || y + th > f.height) return;
        f.fill(x, y, tw, th, 0xE6141619);
        f.ring(x, y, tw, th, 2, ring);
        f.mcText(text, x + 8, y + 6, 11, 0xFFFFFFFF, true);
    }

    // ---- view cube ------------------------------------------------------------------------------------------------
    static final double CUBE_BOX = 128;
    static final double PICKER_W = 330;
    final TacticalViewCube cube = new TacticalViewCube();
    private double chipRight;
    private double releaseX = Double.NaN, releaseY = Double.NaN;
    private boolean cubePressed, cubeDragged;
    private double pressCssX, pressCssY;
    /** Last frame's cube box and picker box (CSS px); zero size when hidden. */
    private double[] cubeRect = {0, 0, 0, 0}, pickerRect = {0, 0, 0, 0};
    private List<TacticalViewCube.Projected> cubeFaces = List.of();
    private double cubeUnit = 1;
    TacticalViewCube.Face cubeHover;

    private static boolean in(double[] r, double x, double y) {
        return r[2] > 0 && x >= r[0] && x < r[0] + r[2] && y >= r[1] && y < r[1] + r[3];
    }

    private boolean cubeBox(double x, double y) {
        return in(cubeRect, x, y);
    }

    private boolean pickerBox(double x, double y) {
        return cube.pickerOpen && in(pickerRect, x, y);
    }

    /** Face of last frame's cube under a CSS point, or null. */
    TacticalViewCube.Face faceAt(double x, double y) {
        for (TacticalViewCube.Projected p : cubeFaces) if (p.contains(x * cubeUnit, y * cubeUnit)) return p.face();
        if (!cubeBox(x, y)) return null;
        double[] yp = view.yawPitch();
        return TacticalViewCube.edgeOnAt(x - cubeRect[0] - CUBE_BOX / 2, y - cubeRect[1] - CUBE_BOX / 2, yp[0], yp[1]);
    }

    /** A left drag that started on the cube turns the camera like a drag on the world. Returns true when it did. */
    boolean cubeDrag(double guiX, double guiY) {
        if (!cubePressed) return false;
        double dx = cssX(guiX) - pressCssX, dy = cssY(guiY) - pressCssY;
        if (!cubeDragged && dx * dx + dy * dy > 16) cubeDragged = true;
        return cubeDragged;
    }

    void notePress(double guiX, double guiY) {
        pressCssX = cssX(guiX);
        pressCssY = cssY(guiY);
    }

    /** Right-click release on the GUI: on the cube it opens (or closes) the block picker. */
    void releaseRight(double guiX, double guiY) {
        double x = cssX(guiX), y = cssY(guiY);
        if (cubeBox(x, y)) {
            if (cube.pickerOpen) cube.closePicker();
            else cube.openPicker();
        }
    }

    private void clickCube() {
        TacticalViewCube.Face face = faceAt(releaseX, releaseY);
        if (face == null) return;
        float[] t = face.target((float) view.yawPitch()[0]);
        view.lookFromAngles(t[0], t[1]);
    }

    private void drawViewCube(Gfx f) {
        double x = f.width - M - CUBE_BOX, y = M;
        // at high GUI scales the status chip reaches the right edge: the cube then sits under it
        if (x < chipRight + M) y = M + 36 + M;
        cubeRect = new double[] {x, y, CUBE_BOX, CUBE_BOX};
        cubeUnit = f.u;
        double[] yp = view.yawPitch();
        List<TacticalViewCube.Projected> faces = TacticalViewCube.project(
            f.p(x + CUBE_BOX / 2), f.p(y + CUBE_BOX / 2), CUBE_BOX * 0.56 * f.u, yp[0], yp[1]);
        cubeFaces = faces;
        cubeHover = cube.pickerOpen || pressedId >= 0 && !cubePressed ? null : faceAt(f.mx, f.my);
        // compass letters on the ground ring, so the heading reads even from straight above
        double yr = Math.toRadians(yp[0]), pr = Math.toRadians(yp[1]);
        double rx = -Math.cos(yr), rz = -Math.sin(yr);
        double fx = -Math.sin(yr) * Math.cos(pr), fy = -Math.sin(pr), fz = Math.cos(yr) * Math.cos(pr);
        double upx = -rz * fy, upy = rz * fx - rx * fz, upz = rx * fy;
        String[] letters = {"N", "E", "S", "W"};
        double[][] dirs = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        double ring = CUBE_BOX * 0.52;
        for (int i = 0; i < 4; i++) {
            double wx = dirs[i][0], wz = dirs[i][1], wy = -0.35;
            double sx = x + CUBE_BOX / 2 + ring * (wx * rx + wz * rz);
            double sy = y + CUBE_BOX / 2 - ring * (wx * upx + wy * upy + wz * upz);
            double lw = f.mcWidth(letters[i], 11);
            f.mcText(letters[i], sx - lw / 2, sy - f.mcHeight(11) / 2, 11, i == 0 ? 0xFFFF7A70 : 0xFFE6E8EC, true);
        }
        TacticalViewCube.drawFaces(f, view.cubeBlock(), faces, cubeHover);
        for (TacticalViewCube.Face side : TacticalViewCube.edgeOn(yp[0], yp[1])) {
            double[] n = TacticalViewCube.screenNormal(side, yp[0], yp[1]);
            double len = Math.hypot(n[0], n[1]);
            double reach = CUBE_BOX * 0.56 * 0.5 * (Math.abs(n[0] / len) + Math.abs(n[1] / len)) * 1.0 + 16;
            double tx = x + CUBE_BOX / 2 + n[0] / len * reach, ty = y + CUBE_BOX / 2 + n[1] / len * reach;
            TacticalViewCube.triangle(f, f.p(tx), f.p(ty), n[0], n[1], 9 * f.u, side == cubeHover ? Gfx.GOLD : 0xD0E6E8EC);
            named.put("cube:" + side.name(), new double[] {tx - n[0] / len * 6 - 1, ty - n[1] / len * 6 - 1, 2, 2});
        }
        block(x, y, CUBE_BOX, CUBE_BOX);
        name("cube");
        zone(x, y, CUBE_BOX, CUBE_BOX, this::clickCube);
        for (TacticalViewCube.Projected p : faces) {
            named.put("cube:" + p.face().name(), new double[] {p.centerX() / f.u - 1, p.centerY() / f.u - 1, 2, 2});
        }
        // hint under the cube
        double hy = y + CUBE_BOX + 10;
        String hint = cubeHover != null ? cubeHover.label + " - " + cubeHover.compass()
            : f.hover(x, y, CUBE_BOX, CUBE_BOX) ? "right-click: block" : null;
        if (hint != null) {
            double hw = f.mcWidth(hint, 11) + 12;
            double hx = Math.min(x + CUBE_BOX - hw, x + (CUBE_BOX - hw) / 2);
            f.fill(hx, hy, hw, 18, 0xC81A1C22);
            f.mcText(hint, hx + 6, hy + 4, 11, cubeHover != null ? 0xFFFFFFA0 : Gfx.DIM, true);
        }
        if (cube.pickerOpen) drawPicker(f, hy + 24);
        else pickerRect = new double[] {0, 0, 0, 0};
    }

    private void drawPicker(Gfx f, double top) {
        double w = PICKER_W, x = f.width - M - w, y = top;
        double maxBottom = f.height - M - BAR_H - M;
        double cell = 38;
        int cols = (int) ((w - 24) / cell);
        double gridTop = y + 48 + 44;
        int rows = Math.max(1, (int) ((Math.min(maxBottom, y + 420) - gridTop - 34) / cell));
        double h = gridTop - y + rows * cell + 34;
        pickerRect = new double[] {x, y, w, h};
        f.bevel(x, y, w, h, Gfx.PANEL);
        block(x, y, w, h);
        f.deepslate(x, y, w, 40);
        f.fill(x, y + 40, w, 2, Gfx.LINE);
        f.item(new ItemStack(view.cubeBlock().asItem()), x + 12, y + 8, 24);
        f.mcText("Cube block", x + 46, y + 12, 16, 0xFFFFFFFF, true);
        double sx = x + 12, sy = y + 50, sw = w - 24;
        f.inset(sx, sy, sw, 32, Gfx.LO);
        boolean caret = System.currentTimeMillis() / 500 % 2 == 0;
        if (cube.search.isEmpty()) f.sans("type to search" + (caret ? "_" : ""), sx + 10, sy + 7, 14, Gfx.IDS);
        else f.sans(cube.search + (caret ? "_" : ""), sx + 10, sy + 7, 14, Gfx.TEXT);
        name("pickerSearch");
        zone(sx, sy, sw, 32, () -> { });
        List<net.minecraft.world.level.block.Block> list = cube.filtered();
        int totalRows = (list.size() + cols - 1) / cols;
        cube.pickerScroll = Math.max(0, Math.min(cube.pickerScroll, Math.max(0, totalRows - rows)));
        int first = (int) cube.pickerScroll * cols;
        net.minecraft.world.level.block.Block hot = null;
        for (int i = first; i < Math.min(list.size(), first + rows * cols); i++) {
            int k = i - first;
            double cx = x + 12 + (k % cols) * cell, cy = gridTop + (k / cols) * cell;
            net.minecraft.world.level.block.Block b = list.get(i);
            boolean cur = b == view.cubeBlock();
            boolean hv = f.hover(cx, cy, cell - 2, cell - 2);
            f.fill(cx, cy, cell - 2, cell - 2, hv ? Gfx.PANEL3 : Gfx.PANEL2);
            if (cur) f.ring(cx, cy, cell - 2, cell - 2, 2, Gfx.GOLD);
            f.item(new ItemStack(b.asItem()), cx + 3, cy + 3, cell - 8);
            if (hv) hot = b;
            name("pick:" + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath());
            zone(cx, cy, cell - 2, cell - 2, () -> pickCubeBlock(b));
        }
        String foot = hot != null ? hot.getName().getString()
            : list.size() + " blocks" + (totalRows > rows ? " - wheel scrolls" : "") + " - Enter picks first";
        f.sans(f.fit(foot, Face.SANS, 13, w - 24), x + 12, y + h - 26, 13, hot != null ? Gfx.TEXT : Gfx.DIM);
    }

    private void pickCubeBlock(net.minecraft.world.level.block.Block b) {
        view.setCubeBlock(b);
        cube.closePicker();
        say("View cube: " + b.getName().getString());
    }

    /** Keys while the picker is open: typing filters, Backspace deletes, Enter takes the first match, Esc closes. */
    boolean pickerKey(int key) {
        if (!cube.pickerOpen) return false;
        switch (key) {
            case com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE -> cube.closePicker();
            case com.mojang.blaze3d.platform.InputConstants.KEY_BACKSPACE -> {
                if (!cube.search.isEmpty()) cube.search = cube.search.substring(0, cube.search.length() - 1);
                cube.pickerScroll = 0;
            }
            case com.mojang.blaze3d.platform.InputConstants.KEY_RETURN, com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER -> {
                List<net.minecraft.world.level.block.Block> list = cube.filtered();
                if (!list.isEmpty()) pickCubeBlock(list.get(0));
            }
            default -> { }
        }
        return true;
    }

    boolean pickerChar(String text) {
        if (!cube.pickerOpen) return false;
        if (cube.search.length() < 32 && !text.isBlank() || !cube.search.isEmpty() && text.equals(" ")) {
            cube.search += text.toLowerCase(Locale.ROOT);
            cube.pickerScroll = 0;
        }
        return true;
    }

    Map<String, Object> cubeSnapshot() {
        Map<String, Object> json = new java.util.LinkedHashMap<>();
        json.put("block", net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(view.cubeBlock()).toString());
        json.put("pickerOpen", cube.pickerOpen);
        json.put("search", cube.search);
        json.put("matches", cube.pickerOpen ? cube.filtered().size() : -1);
        json.put("hover", cubeHover == null ? null : cubeHover.name());
        json.put("faces", cubeFaces.stream().map(p -> p.face().name()).toList());
        json.put("rect", List.of(cubeRect[0], cubeRect[1], cubeRect[2], cubeRect[3]));
        json.put("animating", view.faceAnimating());
        return json;
    }

    // ---- middle-drag pivot crosshair ------------------------------------------------------------------------------
    private static final net.minecraft.resources.Identifier CROSSHAIR = net.minecraft.resources.Identifier.withDefaultNamespace("hud/crosshair");

    /** Vanilla's own crosshair sprite (resource packs apply) on the block a middle drag orbits, at the HUD's size. */
    private void drawPivotCrosshair(Gfx f) {
        BlockPos pivot = view.pivotIndicator();
        if (pivot == null) return;
        double[] p = view.project(pivot.getX() + 0.5, pivot.getY() + 0.5, pivot.getZ() + 0.5);
        if (p == null) return;
        int size = 15 * f.guiScale;
        int px = (int) Math.round(p[0] * f.width * f.u) - size / 2, py = (int) Math.round(p[1] * f.height * f.u) - size / 2;
        f.g.pose().pushMatrix();
        f.g.pose().translate(px, py);
        f.g.pose().scale(f.guiScale, f.guiScale);
        f.g.blitSprite(net.minecraft.client.renderer.RenderPipelines.CROSSHAIR, CROSSHAIR, 0, 0, 15, 15);
        f.g.pose().popMatrix();
    }

    // ---- radial menu (right-click on a block) ---------------------------------------------------------------------
    private record RadialEntry(String id, String label, Item icon, Runnable action) { }

    private record Radial(double cx, double cy, BlockPos pos, mcbc.tactical.area.AreaAnchor anchor, List<RadialEntry> entries) { }

    private Radial radial;
    private final List<double[]> radialTiles = new ArrayList<>();
    static final double RADIAL_R = 104;

    boolean radialOpen() {
        return radial != null;
    }

    /** Opens the menu at the cursor with what can really be done with this block. */
    void openRadial(double guiX, double guiY, mcbc.tactical.area.AreaAnchor anchor) {
        BlockPos pos = anchor.position();
        List<RadialEntry> entries = new ArrayList<>();
        entries.add(new RadialEntry("move", "Move here", Items.LEATHER_BOOTS, () -> radialMove(anchor)));
        entries.add(new RadialEntry("orbit", "Orbit this block", Items.ENDER_EYE, () -> radialOrbit(pos)));
        entries.add(new RadialEntry("schematic", "Place schematic here", Items.BRICKS, () -> radialPlaceSchematic(pos)));
        entries.add(new RadialEntry("area", "Start an area here", Items.IRON_PICKAXE, () -> radialStartArea(anchor)));
        if (view.isContainer(pos)) {
            boolean on = view.isSupply(pos);
            entries.add(new RadialEntry("supply", on ? "Unset as supply" : "Set as supply", Items.CHEST, () -> radialToggleSupply(pos)));
        }
        radial = new Radial(cssX(guiX), cssY(guiY), pos, anchor, entries);
        radialAngle = 0;
        radialLastNanos = 0;
        view.setRadialTarget(pos);
    }

    void closeRadial() {
        radial = null;
        view.setRadialTarget(null);
    }

    boolean radialKey(int key) {
        if (radial == null) return false;
        if (key == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) closeRadial();
        return key == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE;
    }

    private boolean radialHit(double x, double y) {
        for (double[] r : radialTiles) if (in(r, x, y)) return true;
        return false;
    }

    // Each entry's action is one method, so the merge can swap in the other branches' versions.

    private void radialMove(mcbc.tactical.area.AreaAnchor anchor) {
        view.issueMove(anchor);
    }

    private void radialOrbit(BlockPos pos) {
        view.orbitBlock(pos);
    }

    /** With a schematic picked it moves there; without one the pivot goes there and the panel opens to pick one. */
    private void radialPlaceSchematic(BlockPos pos) {
        SchematicPlacement sp = view.schematic();
        tab = Tab.SCHEMATIC;
        if (sp.name() != null) sp.pick(sp.name(), pos.above());
        else {
            view.orbitBlock(pos);
            say("Pick a schematic: it is placed at the pivot.");
        }
    }

    /**
     * Radial "Start an area here": this block is the area's first corner; the next left click on the ground is the
     * opposite one (the box follows the cursor until then). Works before or after the operation is picked.
     */
    private void radialStartArea(mcbc.tactical.area.AreaAnchor anchor) {
        screen.startAreaAt(anchor);
    }

    /** Radial "Set/unset as supply": the same {@code /mcbc supply add|remove} as clicking the container. */
    private void radialToggleSupply(BlockPos pos) {
        if (McbcPort.hasJob()) {
            say("Supply containers can't change while a build runs.");
            return;
        }
        boolean was = view.isSupply(pos);
        if (McbcBridge.toggleSupply(pos)) say(was ? "Supply container removed." : "Supply container added.");
    }

    /** Ring rotation (radians); it turns once per {@link #RADIAL_TURN_SECONDS} and holds while an icon is hovered. */
    private double radialAngle;
    private long radialLastNanos;
    static final double RADIAL_TURN_SECONDS = 90, ICON = 40;

    private void drawRadial(Gfx f) {
        radialTiles.clear();
        if (radial == null) return;
        int n = radial.entries.size();
        double r = RADIAL_R * 1.05;
        // keep the ring on screen (labels flip sides on their own)
        double cx = Math.max(M + r + ICON, Math.min(f.width - M - r - ICON, radial.cx));
        double cy = Math.max(M + r + ICON, Math.min(f.height - M - r - ICON, radial.cy));
        long now = System.nanoTime();
        double dt = radialLastNanos == 0 ? 0 : Math.min(0.1, (now - radialLastNanos) / 1e9);
        radialLastNanos = now;
        int hot = -1;
        for (int i = 0; i < n; i++) {
            double a = radialAngle - Math.PI / 2 + 2 * Math.PI * i / n;
            if (f.hover(cx + Math.cos(a) * r - ICON / 2, cy + Math.sin(a) * r - ICON / 2, ICON, ICON)) hot = i;
        }
        if (hot < 0) radialAngle = (radialAngle + dt * 2 * Math.PI / RADIAL_TURN_SECONDS) % (2 * Math.PI);
        // hub: the target's name and position
        f.fill(cx - 5, cy - 5, 10, 10, Gfx.LINE);
        f.fill(cx - 3, cy - 3, 6, 6, Gfx.GOLD);
        String coords = radial.pos.getX() + " " + radial.pos.getY() + " " + radial.pos.getZ();
        String blockName = mc().level == null ? "" : mc().level.getBlockState(radial.pos).getBlock().getName().getString();
        double tw = Math.max(f.mcWidth(coords, 11), f.mcWidth(blockName, 11)) + 16;
        f.fill(cx - tw / 2, cy + 12, tw, 38, 0xE6141619);
        f.ring(cx - tw / 2, cy + 12, tw, 38, 2, Gfx.GOLD);
        f.mcText(blockName, cx - f.mcWidth(blockName, 11) / 2, cy + 17, 11, 0xFFFFFFFF, true);
        f.mcText(coords, cx - f.mcWidth(coords, 11) / 2, cy + 33, 11, Gfx.DIM, false);
        for (int i = 0; i < n; i++) {
            RadialEntry e = radial.entries.get(i);
            double a = radialAngle - Math.PI / 2 + 2 * Math.PI * i / n;
            double ix = cx + Math.cos(a) * r, iy = cy + Math.sin(a) * r;
            double tx = ix - ICON / 2, ty = iy - ICON / 2;
            boolean on = i == hot;
            f.bevel(tx, ty, ICON, ICON, on ? Gfx.PANEL_OPEN : Gfx.PANEL);
            if (on) f.underline(tx, ty, ICON, ICON, Gfx.LAPIS);
            f.item(new ItemStack(e.icon), tx + 7, ty + 7, 26);
            radialTiles.add(new double[] {tx - 2, ty - 2, ICON + 4, ICON + 4});
            block(tx, ty, ICON, ICON);
            name("radial:" + e.id);
            zone(tx, ty, ICON, ICON, () -> {
                closeRadial();
                e.action.run();
            });
        }
        if (hot >= 0) radialPointer(f, radial.entries.get(hot).label, cx, cy, r, radialAngle - Math.PI / 2 + 2 * Math.PI * hot / n);
    }

    /** The hovered icon's callout: a line out from the icon, then a short shelf to an upright label kept on screen. */
    private void radialPointer(Gfx f, String label, double cx, double cy, double r, double a) {
        double lw = f.sansWidth(label, 14) + 20, lh = 28;
        double sx = cx + Math.cos(a) * (r + ICON / 2 + 2), sy = cy + Math.sin(a) * (r + ICON / 2 + 2);
        double ex = cx + Math.cos(a) * (r + ICON / 2 + 30), ey = cy + Math.sin(a) * (r + ICON / 2 + 30);
        boolean right = Math.cos(a) >= 0;
        if (right && ex + 18 + lw > f.width - M) right = false;
        else if (!right && ex - 18 - lw < M) right = true;
        double shelf = right ? ex + 18 : ex - 18;
        ey = Math.max(M + lh / 2, Math.min(f.height - M - lh / 2, ey));
        int lineW = Math.max(1, f.p(2));
        TacticalViewCube.segment(f, f.p(sx), f.p(sy), f.p(ex), f.p(ey), lineW + 2, Gfx.LINE);
        TacticalViewCube.segment(f, f.p(ex), f.p(ey), f.p(shelf), f.p(ey), lineW + 2, Gfx.LINE);
        TacticalViewCube.segment(f, f.p(sx), f.p(sy), f.p(ex), f.p(ey), lineW, Gfx.GOLD);
        TacticalViewCube.segment(f, f.p(ex), f.p(ey), f.p(shelf), f.p(ey), lineW, Gfx.GOLD);
        double bx = right ? shelf : shelf - lw;
        f.fill(bx, ey - lh / 2, lw, lh, 0xE6141619);
        f.ring(bx, ey - lh / 2, lw, lh, 2, Gfx.GOLD);
        f.sans(label, bx + 10, ey - lh / 2 + 5, 14, 0xFFFFFFA0);
    }

    private static Minecraft mc() {
        return Minecraft.getInstance();
    }

    Map<String, Object> radialSnapshot() {
        Map<String, Object> json = new java.util.LinkedHashMap<>();
        json.put("open", radial != null);
        if (radial != null) {
            json.put("target", List.of(radial.pos.getX(), radial.pos.getY(), radial.pos.getZ()));
            json.put("entries", radial.entries.stream().map(RadialEntry::id).toList());
            json.put("angleDeg", Math.toDegrees(radialAngle));
        }
        json.put("rightClick", view.rightClickMode().name());
        BlockPos p = view.pivotIndicator();
        json.put("pivotIndicator", p == null ? null : List.of(p.getX(), p.getY(), p.getZ()));
        json.put("pivotClicks", view.pivotClicks());
        json.put("supplies", McbcBridge.supplyCount());
        return json;
    }
}
