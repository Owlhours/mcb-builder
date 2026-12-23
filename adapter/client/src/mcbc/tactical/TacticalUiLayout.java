package mcbc.tactical;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Responsive geometry shared by rendering, hit testing, pointer capture, and pure tests. */
final class TacticalUiLayout {
    static final int MIN_SUPPORTED_WIDTH = 320;
    static final int MIN_SUPPORTED_HEIGHT = 180;
    static final int MIN_CONTROL_HEIGHT = 20;
    static final int MIN_QUEUE_ROW_HEIGHT = 14;
    static final int MIN_SLOT_WIDTH = 28;
    static final int MIN_CONFIRM_WIDTH = 48;
    static final int MIN_CANCEL_WIDTH = 20;
    static final int MAX_QUEUE_ROWS = 4;
    static final int QUEUE_HEADER_HEIGHT = 30;
    private static final int MARGIN = 5;
    private static final Rect HIDDEN = new Rect(0, 0, 0, 0);

    enum Density {
        UNSUPPORTED,
        COMPACT,
        FULL
    }

    record Rect(int x, int y, int width, int height) {
        boolean contains(double px, double py) {
            return width > 0 && height > 0 && px >= x && px < x + width && py >= y && py < y + height;
        }

        boolean overlaps(Rect other) {
            return width > 0 && height > 0 && other.width > 0 && other.height > 0
                && x < other.x + other.width && x + width > other.x
                && y < other.y + other.height && y + height > other.y;
        }
    }

    private final Density density;
    private final Rect hotbar;
    private final List<Rect> slots;
    private final Rect confirm;
    private final Rect palette;
    private final List<Rect> paletteOperations;
    private final Rect clearSelection;
    private final Rect queue;
    private final Rect queueHeader;
    private final List<Rect> queueRows;
    private final List<Rect> queueCancels;
    private final Rect planStrip;

    private TacticalUiLayout(
        Density density,
        Rect hotbar,
        List<Rect> slots,
        Rect confirm,
        Rect palette,
        List<Rect> paletteOperations,
        Rect clearSelection,
        Rect queue,
        Rect queueHeader,
        List<Rect> queueRows,
        List<Rect> queueCancels,
        Rect planStrip
    ) {
        this.density = density;
        this.hotbar = hotbar;
        this.slots = List.copyOf(slots);
        this.confirm = confirm;
        this.palette = palette;
        this.paletteOperations = List.copyOf(paletteOperations);
        this.clearSelection = clearSelection;
        this.queue = queue;
        this.queueHeader = queueHeader;
        this.queueRows = List.copyOf(queueRows);
        this.queueCancels = List.copyOf(queueCancels);
        this.planStrip = planStrip;
    }

    static TacticalUiLayout place(int screenWidth, int screenHeight) {
        if (screenWidth < MIN_SUPPORTED_WIDTH || screenHeight < MIN_SUPPORTED_HEIGHT) {
            return hidden();
        }

        int width = screenWidth;
        int height = screenHeight;
        Density density = width < 640 || height < 300 ? Density.COMPACT : Density.FULL;
        int hotbarHeight = density == Density.COMPACT ? 38 : 48;
        int hotbarWidth = Math.min(470, width - MARGIN * 2);
        int hotbarX = (width - hotbarWidth) / 2;
        int hotbarY = height - MARGIN - hotbarHeight;
        Rect hotbar = new Rect(hotbarX, hotbarY, hotbarWidth, hotbarHeight);

        int innerX = hotbarX + 3;
        int innerY = hotbarY + 14;
        int innerHeight = hotbarHeight - 17;
        int confirmWidth = density == Density.COMPACT ? 64 : 72;
        int slotAreaWidth = hotbarWidth - confirmWidth - 9;
        ArrayList<Rect> slots = new ArrayList<>(7);
        int used = 0;
        for (int i = 0; i < 7; i++) {
            int next = slotAreaWidth * (i + 1) / 7;
            slots.add(new Rect(innerX + used, innerY, next - used - 1, innerHeight));
            used = next;
        }
        Rect confirm = new Rect(
            hotbarX + hotbarWidth - confirmWidth - 3,
            innerY,
            confirmWidth,
            innerHeight
        );

        int panelTop = density == Density.COMPACT ? 42 : 70;
        int panelHeight = Math.min(150, hotbarY - MARGIN - panelTop);
        int queueWidth = density == Density.COMPACT
            ? Math.min(246, width - MARGIN * 2)
            : Math.min(246, (width - MARGIN * 3) / 2);
        Rect queue = new Rect(MARGIN, panelTop, queueWidth, panelHeight);
        Rect queueHeader = new Rect(queue.x, queue.y, queue.width, Math.min(QUEUE_HEADER_HEIGHT, queue.height));
        Rect palette = density == Density.FULL
            ? new Rect(width - MARGIN - queueWidth, panelTop, queueWidth, panelHeight)
            : HIDDEN;

        ArrayList<Rect> queueRows = new ArrayList<>(MAX_QUEUE_ROWS);
        ArrayList<Rect> queueCancels = new ArrayList<>(MAX_QUEUE_ROWS);
        int queueTop = queue.y + QUEUE_HEADER_HEIGHT + 2;
        int rowHeight = Math.min(22, (queue.height - QUEUE_HEADER_HEIGHT - 3) / MAX_QUEUE_ROWS);
        int cancelWidth = Math.min(48, queue.width / 4);
        for (int i = 0; i < MAX_QUEUE_ROWS; i++) {
            Rect row = new Rect(
                queue.x + 2,
                queueTop + i * rowHeight,
                queue.width - 4,
                rowHeight
            );
            queueRows.add(row);
            queueCancels.add(new Rect(
                row.x + row.width - cancelWidth,
                row.y,
                cancelWidth,
                row.height
            ));
        }

        List<Rect> paletteOperations;
        Rect clearSelection;
        if (density == Density.FULL) {
            ArrayList<Rect> cells = new ArrayList<>(7);
            int paletteTop = palette.y + 25;
            int cellHeight = (palette.height - 29) / 4;
            int cellWidth = (palette.width - 3) / 2;
            for (int i = 0; i < 7; i++) {
                int column = i % 2;
                int row = i / 2;
                cells.add(new Rect(
                    palette.x + 1 + column * (cellWidth + 1),
                    paletteTop + row * cellHeight,
                    cellWidth,
                    cellHeight
                ));
            }
            paletteOperations = cells;
            clearSelection = new Rect(
                palette.x + 2 + cellWidth,
                paletteTop + 3 * cellHeight,
                cellWidth,
                cellHeight
            );
        }
        else {
            paletteOperations = Collections.nCopies(7, HIDDEN);
            clearSelection = HIDDEN;
        }

        return new TacticalUiLayout(
            density,
            hotbar,
            slots,
            confirm,
            palette,
            paletteOperations,
            clearSelection,
            queue,
            queueHeader,
            queueRows,
            queueCancels,
            // Mine plan counts sit directly above the hotbar, below the queue/palette panels.
            density == Density.FULL ? new Rect(hotbarX, hotbarY - 24, hotbarWidth, 22) : HIDDEN
        );
    }

    private static TacticalUiLayout hidden() {
        return new TacticalUiLayout(
            Density.UNSUPPORTED,
            HIDDEN,
            Collections.nCopies(7, HIDDEN),
            HIDDEN,
            HIDDEN,
            Collections.nCopies(7, HIDDEN),
            HIDDEN,
            HIDDEN,
            HIDDEN,
            Collections.nCopies(MAX_QUEUE_ROWS, HIDDEN),
            Collections.nCopies(MAX_QUEUE_ROWS, HIDDEN),
            HIDDEN
        );
    }

    Density density() { return density; }
    boolean supported() { return density != Density.UNSUPPORTED; }
    boolean compact() { return density == Density.COMPACT; }
    boolean detailedPaletteVisible() { return density == Density.FULL; }
    Rect hotbar() { return hotbar; }
    List<Rect> slots() { return slots; }
    Rect confirm() { return confirm; }
    Rect palette() { return palette; }
    List<Rect> paletteOperations() { return paletteOperations; }
    Rect clearSelection() { return clearSelection; }
    Rect queue() { return queue; }
    Rect queueHeader() { return queueHeader; }
    List<Rect> queueRows() { return queueRows; }
    List<Rect> queueCancels() { return queueCancels; }
    Rect planStrip() { return planStrip; }
}
