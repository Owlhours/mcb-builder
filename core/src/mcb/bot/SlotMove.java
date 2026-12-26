package mcb.bot;

import java.util.function.BooleanSupplier;
import mcb.build.ItemInfo;
import mcb.game.Client;
import mcb.game.SlotClick;
import mcb.game.Stack;

/**
 * Moves an exact number of an item from one slot of an open screen to another, with a person's clicks: the stack picked up,
 * put down whole or one by one with right clicks (whichever takes fewer), the rest back where it was.
 *
 * <p>The screen can change under it: a hopper passes on what was just put in, or takes something in; a dispenser is pulsed.
 * So every click looks at the slot first, and what was moved is counted on the player's side (what left the inventory went in,
 * wherever it is by now). Every loop here ends after a stack's worth of clicks.
 */
final class SlotMove {
    private final Client c;
    /** Whether the screen this was made for is still the open one: the player may have paused the bot and shut it. */
    private final BooleanSupplier open;
    private final Runnable tick;

    SlotMove(Client c, BooleanSupplier open, Runnable tick) { this.c = c; this.open = open; this.tick = tick; }

    /** The screen it works on is still there. */
    boolean open() { return open.getAsBoolean(); }

    /** The slots of the open screen that are the container's own come first, then the player's 36: main inventory, then hotbar. */
    int own() { return c.menuSize() - 36; }

    /** How many of a plain item the player has, on the cursor too. */
    int held(int item) {
        int n = !c.cursor().isEmpty() && c.cursor().getItem() == item ? c.cursor().getCount() : 0;
        for (int i = 0; i < 36; i++) { Stack s = c.inventorySlot(i); if (!s.isEmpty() && s.getItem() == item) n += s.getCount(); }
        return n;
    }

    private boolean click(int slot, int button) {
        if (!open()) return false;
        c.clickSlot(slot, button, SlotClick.PICKUP);
        tick.run();
        for (int w = 0; w < 200 && c.queuedSlotClicks() > 0; w++) tick.run();
        return open();
    }

    /** Whether what is on the cursor can be put down in the slot: a click on another item would swap the two. */
    private boolean takes(int slot) {
        Stack s = c.menuSlot(slot), h = c.cursor();
        return !h.isEmpty() && (s.isEmpty() || s.getItem() == h.getItem() && c.plain(slot) && s.getCount() < h.getMaxStackSize());
    }

    /** How many the last {@link #move} has moved, also when it did not come back. */
    private int moved;
    int moved() { return moved; }

    /**
     * Moves up to {@code k} of what is in slot {@code from} to slot {@code to}. The caller has seen that the item is a plain one.
     * @return how many left or reached the player's side (less than k when the slot fills up, holds something else or the screen shuts)
     */
    int move(int from, int to, int k) {
        moved = 0;
        Stack s = c.menuSlot(from);
        if (s.isEmpty() || k <= 0) return 0;
        int item = s.getItem(), q = s.getCount(), n = Math.min(k, q), before = held(item);
        // (into the inventory: what is on the cursor counts as the player's at once, so it is only counted at the end)
        boolean give = from >= own();
        if (click(from, 0) && !c.cursor().isEmpty()) {
            if (c.cursor().getItem() != item) putDown(from);   // (it was not what lay there a moment ago)
            else if (n == q) { if (takes(to)) click(to, 0); }
            else if (n <= q - n) for (int i = 0; i < n && takes(to); i++) { if (!click(to, 1)) break; if (give) moved = before - held(item); }
            else {
                boolean ok = true;
                for (int i = 0; i < q - n && ok && takes(from); i++) ok = click(from, 1);
                if (ok && takes(to)) click(to, 0);
            }
            putDown(from);
        }
        if (!open()) for (int w = 0; w < 5; w++) tick.run();   // (what was on the cursor comes back to the inventory)
        return moved = Math.max(0, give ? before - held(item) : held(item) - before);
    }

    /** Whatever is still on the cursor goes back: to the slot it came from, else to the player's inventory. (If nothing takes it, the game
     *  gives it back or drops it at the player's feet when the screen shuts.) */
    void putDown(int from) {
        if (open() && takes(from)) click(from, 0);
        for (int slot = own(); slot < c.menuSize() && open() && !c.cursor().isEmpty(); slot++) if (takes(slot)) click(slot, 0);
    }

    /** Takes {@code k} of the plain item in slot {@code from} of a container into the player's inventory. */
    int take(int from, int k) {
        int got = 0;
        for (int round = 0; round < 36 && got < k; round++) {
            Stack s = c.menuSlot(from);
            if (s.isEmpty()) break;
            int to = room(s.getItem());
            if (to < 0) break;
            // (no more than the slot takes: what is left over would go back, but one move is enough to fill it)
            int n = move(from, to, Math.min(k - got, s.getMaxStackSize() - c.menuSlot(to).getCount()));
            if (n <= 0) break;
            got += n;
        }
        return got;
    }

    /** One of the player's slots that takes the item: with some of it already, else an empty one; -1 for none. */
    private int room(int item) {
        int empty = -1;
        for (int slot = own(); slot < c.menuSize(); slot++) {
            Stack s = c.menuSlot(slot);
            if (s.isEmpty()) { if (empty < 0) empty = slot; }
            else if (s.getItem() == item && c.plain(slot) && s.getCount() < ItemInfo.maxStack(item)) return slot;
        }
        return empty;
    }
}
