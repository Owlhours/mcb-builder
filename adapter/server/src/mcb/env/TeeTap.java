package mcb.env;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** Two taps on one {@link BotClient} (the replay trace writer and the Grim linter): every report goes to a, then b. */
public final class TeeTap implements TraceTap {
    public final TraceTap a, b;
    public TeeTap(TraceTap a, TraceTap b) { this.a = a; this.b = b; }
    @Override public void change(int x, int y, int z, int state) { a.change(x, y, z, state); b.change(x, y, z, state); }
    @Override public void beforeClick(int kind, BlockPos pos, Direction face, double hx, double hy, double hz, boolean forced) { a.beforeClick(kind, pos, face, hx, hy, hz, forced); b.beforeClick(kind, pos, face, hx, hy, hz, forced); }
    @Override public void afterClick() { a.afterClick(); b.afterClick(); }
    @Override public void swing(boolean attack) { a.swing(attack); b.swing(attack); }
    @Override public void breakAbort(BlockPos pos) { a.breakAbort(pos); b.breakAbort(pos); }
    @Override public void slot(int slot) { a.slot(slot); b.slot(slot); }
    @Override public void screen(boolean open, boolean container) { a.screen(open, container); b.screen(open, container); }
    @Override public void screenIsBox(boolean box) { a.screenIsBox(box); b.screenIsBox(box); }
    @Override public void slotClick(int slot, int button, int type) { a.slotClick(slot, button, type); b.slotClick(slot, button, type); }
    @Override public void tickEnd() { a.tickEnd(); b.tickEnd(); }

    /** t added to what is there (null: t alone). */
    public static TraceTap add(TraceTap there, TraceTap t) { return there == null ? t : new TeeTap(there, t); }
    /** t taken out of what is there (it may be inside tees). */
    public static TraceTap remove(TraceTap there, TraceTap t) {
        if (there == null || there == t) return null;
        if (there instanceof TeeTap tee) {
            TraceTap a = remove(tee.a, t), b = remove(tee.b, t);
            if (a == tee.a && b == tee.b) return there;
            return a == null ? b : b == null ? a : new TeeTap(a, b);
        }
        return there;
    }
}
