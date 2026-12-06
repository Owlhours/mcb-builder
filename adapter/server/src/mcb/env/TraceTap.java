package mcb.env;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * MCB_REPLAY (web viewer, phase 0): what {@link BotClient} reports to a replay trace writer - the block changes the
 * client is told of, the clicks it sends (bracketed, so the writer can see what each click changed), arm swings,
 * hotbar and screen actions, and the end of each tick. Installed in {@link BotClient#tap}; null (the default) =
 * nothing is reported. An implementation must only read (no world query that loads a chunk or changes anything,
 * no random draws), so a traced run plays exactly the course of an untraced one.
 */
public interface TraceTap {
    int USE = 1, BREAK_START = 2, BREAK_DONE = 3;

    /** The server told the client that (x,y,z) is now game state id {@code state}. */
    void change(int x, int y, int z, int state);
    /** A click packet is about to go to the server: USE (use-item-on at pos/face, hit point hx,hy,hz; forced = an
     *  ANYFACE forced hit), BREAK_START or BREAK_DONE (pos, face). */
    void beforeClick(int kind, BlockPos pos, Direction face, double hx, double hy, double hz, boolean forced);
    /** The server has handled the click announced by the last {@link #beforeClick}. */
    void afterClick();
    /** An arm swing was sent (attack = left button). */
    void swing(boolean attack);
    /** The break in progress was aborted (pos). */
    void breakAbort(BlockPos pos);
    /** Hotbar slot change sent. */
    void slot(int slot);
    /** A screen opened (container = a server container, else the own inventory) or closed. */
    void screen(boolean open, boolean container);
    /** (logistics) the container screen about to open is a shulker box (the server sends the screen before it sets its menu) */
    default void screenIsBox(boolean box) { }
    /** A click on a slot of the open screen was sent. */
    void slotClick(int slot, int button, int type);
    /** The client tick (client part + server tick) is over. */
    void tickEnd();
}
