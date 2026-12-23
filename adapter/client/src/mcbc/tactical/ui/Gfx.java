package mcbc.tactical.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/**
 * Immediate-mode drawing in the style of the MCB replay viewer (mcb-viewer, {@code web/src/ui/style.css}).
 *
 * <p>Layout is written in the viewer's CSS pixels and drawn in physical window pixels, so the vanilla bitmap font
 * (the viewer's "MCBitmap" is the same font) is always drawn at a whole number of pixels per font pixel and stays
 * crisp at any GUI scale. One CSS pixel is {@link #u} physical pixels: GUI scale / 2 (so GUI scale 2 matches the
 * viewer in a browser at 100 %), capped so the layout still fits the window. Body text uses Noto Sans through a
 * TrueType font provider rasterised at the drawn size.</p>
 */
public final class Gfx {
    // ---- palette (style.css :root) ----
    public static final int PANEL = 0xF01A1C22;
    public static final int PANEL2 = 0xFF23262D;
    public static final int PANEL3 = 0xFF2E323B;
    public static final int LINE = 0xFF07080A;
    public static final int HI = 0xFF3B3F49;
    public static final int LO = 0xFF101216;
    public static final int TEXT = 0xFFE6E8EC;
    public static final int DIM = 0xFF9AA0AD;
    public static final int IDS = 0xFF767C88;
    public static final int BAD = 0xFFFF7A70;
    public static final int OK = 0xFF8FE070;
    public static final int GRASS = 0xFF6CC04A;
    public static final int GRASS_DARK = 0xFF4A8C32;
    public static final int GOLD = 0xFFF6C744;
    public static final int RED = 0xFFE5483D;
    public static final int LAPIS = 0xFF4A78E6;
    public static final int DIAMOND = 0xFF4FE3D3;
    public static final int ORANGE = 0xFFF08A2C;
    public static final int PURPLE = 0xFFA96BDC;
    public static final int ROW_LINE = 0xFF2C2F37;
    public static final int TOOL_ON = 0xFF2D3A28;
    public static final int PANEL_OPEN = 0xFF2A3040;
    public static final int PASS_BG = 0xFF3C7A2A;

    private static final Identifier BUTTON = Identifier.withDefaultNamespace("widget/button");
    private static final Identifier BUTTON_HI = Identifier.withDefaultNamespace("widget/button_highlighted");
    private static final Identifier BUTTON_OFF = Identifier.withDefaultNamespace("widget/button_disabled");
    private static final Identifier DEEPSLATE = Identifier.withDefaultNamespace("textures/block/deepslate.png");
    /** Pixel sizes the bundled TrueType font definitions exist for (assets/mcb-client/font/{sans,mono}N.json). */
    private static final int MIN_PX = 6, MAX_PX = 40;

    public final GuiGraphicsExtractor g;
    public final Font font;
    /** Physical pixels per CSS pixel. */
    public final double u;
    public final int guiScale;
    /** Window size in CSS pixels. */
    public final double width;
    public final double height;
    /** Mouse in CSS pixels (NaN when unknown). */
    public final double mx;
    public final double my;

    public Gfx(GuiGraphicsExtractor g, Minecraft mc, double mouseGuiX, double mouseGuiY) {
        this.g = g;
        this.font = mc.font;
        this.guiScale = Math.max(1, mc.getWindow().getGuiScale());
        int physW = mc.getWindow().getWidth();
        int physH = mc.getWindow().getHeight();
        this.u = unitFor(guiScale, physW, physH);
        this.width = physW / u;
        this.height = physH / u;
        this.mx = mouseGuiX * guiScale / u;
        this.my = mouseGuiY * guiScale / u;
    }

    /**
     * At GUI scale 2 the layout has the proportions of the viewer's reference (a 900 CSS-px-tall window); each GUI
     * scale step above that grows it by half, capped so a 1150 x 640 CSS-px layout still fits the window.
     */
    public static double unitFor(int guiScale, int physW, int physH) {
        double want = physH / 900.0 * Math.max(1, guiScale) / 2.0;
        double fit = Math.min(physW / 1150.0, physH / 640.0);
        return Math.max(0.75, Math.min(want, fit));
    }


    public int p(double css) {
        return (int) Math.round(css * u);
    }

    /** Enters physical-pixel space; pair with {@link #end()}. */
    public void begin() {
        g.pose().pushMatrix();
        g.pose().scale(1.0f / guiScale, 1.0f / guiScale);
    }

    public void end() {
        g.pose().popMatrix();
    }

    public boolean hover(double x, double y, double w, double h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    // ---- rectangles ----
    public void fill(double x, double y, double w, double h, int color) {
        int x0 = p(x), y0 = p(y), x1 = p(x + w), y1 = p(y + h);
        if (x1 > x0 && y1 > y0) g.fill(x0, y0, x1, y1, color);
    }

    /** A solid triangle pointing left (0), up (1), down (2) or right (3), drawn in whole pixels. */
    public void arrow(double cx, double cy, double size, int dir, int color) {
        int half = Math.max(2, p(size) / 2), x = p(cx), y = p(cy);
        for (int i = 0; i < half; i++) {
            int a = i, b = i + 1;       // row/column i spans 2i+1 pixels
            switch (dir) {
                case 1 -> g.fill(x - a, y - half / 2 + i, x + b, y - half / 2 + i + 1, color);
                case 2 -> g.fill(x - a, y + half / 2 - i, x + b, y + half / 2 - i + 1, color);
                case 0 -> g.fill(x - half / 2 + i, y - a, x - half / 2 + i + 1, y + b, color);
                default -> g.fill(x + half / 2 - i, y - a, x + half / 2 - i + 1, y + b, color);
            }
        }
    }

    /** Fill with physical-pixel border widths (bevels are 2 CSS px but stay sharp). */
    private void fillPx(int x0, int y0, int x1, int y1, int color) {
        if (x1 > x0 && y1 > y0) g.fill(x0, y0, x1, y1, color);
    }

    /** {@code --bevel}: 2px #07080a ring outside, 2px light top-left and 2px dark bottom-right inside, then the face. */
    public void bevel(double x, double y, double w, double h, int face) {
        int x0 = p(x), y0 = p(y), x1 = p(x + w), y1 = p(y + h);
        int b = Math.max(1, p(2));
        fillPx(x0 - b, y0 - b, x1 + b, y0, LINE);
        fillPx(x0 - b, y1, x1 + b, y1 + b, LINE);
        fillPx(x0 - b, y0, x0, y1, LINE);
        fillPx(x1, y0, x1 + b, y1, LINE);
        fillPx(x0, y0, x1, y1, face);
        fillPx(x0, y0, x1, y0 + b, HI);
        fillPx(x0, y0, x0 + b, y1, HI);
        fillPx(x0, y1 - b, x1, y1, LO);
        fillPx(x1 - b, y0, x1, y1, LO);
    }

    /** {@code box-shadow: inset 0 0 0 2px --line} on a --lo face (inputs, tracks, tab strips). */
    public void inset(double x, double y, double w, double h, int face) {
        int x0 = p(x), y0 = p(y), x1 = p(x + w), y1 = p(y + h);
        int b = Math.max(1, p(2));
        fillPx(x0, y0, x1, y1, LINE);
        fillPx(x0 + b, y0 + b, x1 - b, y1 - b, face);
    }

    /** 2px ring of {@code color} around (outside) the box. */
    public void ring(double x, double y, double w, double h, double thick, int color) {
        int x0 = p(x), y0 = p(y), x1 = p(x + w), y1 = p(y + h);
        int b = Math.max(1, p(thick));
        fillPx(x0 - b, y0 - b, x1 + b, y0, color);
        fillPx(x0 - b, y1, x1 + b, y1 + b, color);
        fillPx(x0 - b, y0, x0, y1, color);
        fillPx(x1, y0, x1 + b, y1, color);
    }

    /** Inner bottom stripe: {@code inset 0 -3px 0 color}. */
    public void underline(double x, double y, double w, double h, int color) {
        int x0 = p(x), x1 = p(x + w), y1 = p(y + h);
        fillPx(x0, y1 - Math.max(1, p(3)), x1, y1, color);
    }

    /** Inner left stripe: {@code inset 3px 0 0 color}. */
    public void leftStripe(double x, double y, double w, double h, int color) {
        int x0 = p(x), y0 = p(y), y1 = p(y + h);
        fillPx(x0, y0, x0 + Math.max(1, p(3)), y1, color);
    }

    /** The "segment on" bevel: grass face with inset 2px white 35 % top-left and black 30 % bottom-right. */
    public void litFace(double x, double y, double w, double h, int face) {
        int x0 = p(x), y0 = p(y), x1 = p(x + w), y1 = p(y + h);
        int b = Math.max(1, p(2));
        fillPx(x0, y0, x1, y1, face);
        fillPx(x0, y0, x1, y0 + b, 0x59FFFFFF);
        fillPx(x0, y0 + b, x0 + b, y1, 0x59FFFFFF);
        fillPx(x0 + b, y1 - b, x1, y1, 0x4D000000);
        fillPx(x1 - b, y0 + b, x1, y1 - b, 0x4D000000);
    }

    // ---- vanilla button sprites (drawn at 2x like the viewer's border-image) ----
    public enum Look { NORMAL, PRIMARY, DANGER, GOLD_ON, TOGGLED }

    /** Returns true when hovered. */
    public boolean button(double x, double y, double w, double h, String label, boolean enabled, Look look, boolean pressed) {
        boolean hot = enabled && hover(x, y, w, h);
        int sp = Math.max(1, (int) Math.round(2 * u));
        int x0 = p(x), y0 = p(y);
        int sw = Math.max(1, (int) Math.round((p(x + w) - x0) / (double) sp));
        int sh = Math.max(1, (int) Math.round((p(y + h) - y0) / (double) sp));
        Identifier sprite = !enabled ? BUTTON_OFF : (hot || look == Look.TOGGLED) ? BUTTON_HI : BUTTON;
        g.pose().pushMatrix();
        g.pose().translate(x0, y0);
        g.pose().scale(sp, sp);
        g.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, 0, 0, sw, sh);
        g.pose().popMatrix();
        int pw = sw * sp, ph = sh * sp;
        int tint = switch (look) {
            case PRIMARY -> 0x6150AA32;
            case DANGER -> 0x73C83228;
            case GOLD_ON -> 0x8CF6C744;
            default -> 0;
        };
        if (enabled && tint != 0) fillPx(x0 + sp, y0 + sp, x0 + pw - sp, y0 + ph - sp, tint);
        if (pressed && enabled) fillPx(x0, y0, x0 + pw, y0 + ph, 0x38000000);
        if (look == Look.TOGGLED) fillPx(x0 + sp, y0 + ph - sp - Math.max(1, p(3)), x0 + pw - sp, y0 + ph - sp, GRASS);
        if (label != null && !label.isEmpty()) {
            int color = !enabled ? 0xFFA0A0A0 : hot ? 0xFFFFFFA0 : 0xFFFFFFFF;
            double tw = mcWidth(label, 13);
            double shift = pressed && enabled ? 2 : 0;
            mcText(label, x + (w - tw) / 2, y + (h - mcHeight(13)) / 2 + shift, 13, color, true);
        }
        return hot;
    }

    /** A small key cap like the mockup's "Enter"/"Esc" hints: --lo box, dim bitmap text. */
    public double keycap(String key, double x, double y, double size) {
        double w = mcWidth(key, size) + 10;
        double h = mcHeight(size) + 6;
        fill(x, y, w, h, LO);
        mcText(key, x + 5, y + 3, size, DIM, false);
        return w;
    }

    // ---- textures ----
    /** The panel header: deepslate tiled at 64 CSS px under a 55 % dark overlay. */
    public void deepslate(double x, double y, double w, double h) {
        int x0 = p(x), y0 = p(y), x1 = p(x + w), y1 = p(y + h);
        int tile = Math.max(16, p(64));
        int k = tile / 16;
        tile = k * 16;
        for (int ty = y0; ty < y1; ty += tile) {
            for (int tx = x0; tx < x1; tx += tile) {
                int tw = Math.min(tile, x1 - tx), th = Math.min(tile, y1 - ty);
                g.pose().pushMatrix();
                g.pose().translate(tx, ty);
                g.pose().scale(k, k);
                g.blit(RenderPipelines.GUI_TEXTURED, DEEPSLATE, 0, 0, 0, 0, (tw + k - 1) / k, (th + k - 1) / k, 16, 16);
                g.pose().popMatrix();
            }
        }
        fillPx(x0, y0, x1, y1, 0x8C0A0B0E);
    }

    /** An item icon {@code size} CSS px square, drawn at a whole number of pixels per texture pixel. */
    public void item(ItemStack stack, double x, double y, double size) {
        int k = Math.max(1, (int) Math.round(size * u / 16.0));
        int px = p(x) + (p(size) - 16 * k) / 2, py = p(y) + (p(size) - 16 * k) / 2;
        g.pose().pushMatrix();
        g.pose().translate(px, py);
        g.pose().scale(k, k);
        g.item(stack, 0, 0);
        g.pose().popMatrix();
    }

    // ---- text ----
    /** Whole physical pixels per bitmap-font pixel for a CSS font size (16px = 2 font px per CSS px). */
    public int mcScale(double cssSize) {
        return Math.max(1, (int) Math.round(cssSize / 8.0 * u));
    }

    public double mcWidth(String s, double cssSize) {
        return font.width(s) * mcScale(cssSize) / u;
    }

    /** Cap height + descender of the bitmap font (7 font px), in CSS px. */
    public double mcHeight(double cssSize) {
        return 8.0 * mcScale(cssSize) / u;
    }

    public void mcText(String s, double x, double y, double cssSize, int color, boolean shadow) {
        int k = mcScale(cssSize);
        g.pose().pushMatrix();
        g.pose().translate(p(x), p(y));
        g.pose().scale(k, k);
        g.text(font, s, 0, 0, color, shadow);
        g.pose().popMatrix();
    }

    public enum Face { SANS, MONO }

    /**
     * TrueType text is rasterised at its final physical pixel size (oversample 1) and drawn unscaled, so every glyph
     * pixel lands on a screen pixel. Scaling an oversampled glyph texture by a fractional factor drops columns.
     */
    private Component styled(String s, Face face, int px) {
        String name = (face == Face.MONO ? "mono" : "sans") + px;
        FontDescription desc = new FontDescription.Resource(Identifier.fromNamespaceAndPath("mcb-client", name));
        return Component.literal(s).withStyle(Style.EMPTY.withFont(desc));
    }

    private int px(double cssSize) {
        return Math.max(MIN_PX, Math.min(MAX_PX, (int) Math.round(cssSize * u)));
    }

    /** Width of sans/mono text in CSS px. */
    public double textWidth(String s, Face face, double cssSize) {
        return font.width(styled(s, face, px(cssSize))) / u;
    }

    public void text(String s, double x, double y, Face face, double cssSize, int color) {
        g.pose().pushMatrix();
        // TrueType glyphs sit higher in the line than the bitmap font: drop them by 2/14 of the size
        g.pose().translate(p(x), p(y + cssSize * 2 / 14.0));
        g.text(font, styled(s, face, px(cssSize)), 0, 0, color, false);
        g.pose().popMatrix();
    }

    public void sans(String s, double x, double y, double size, int color) {
        text(s, x, y, Face.SANS, size, color);
    }

    public void mono(String s, double x, double y, double size, int color) {
        text(s, x, y, Face.MONO, size, color);
    }

    public double sansWidth(String s, double size) {
        return textWidth(s, Face.SANS, size);
    }

    public double monoWidth(String s, double size) {
        return textWidth(s, Face.MONO, size);
    }

    /** Right-aligned sans/mono text ending at {@code right}. */
    public void textRight(String s, double right, double y, Face face, double size, int color) {
        text(s, right - textWidth(s, face, size), y, face, size, color);
    }

    /** Clips {@code s} with an ellipsis to {@code maxWidth} CSS px. */
    public String fit(String s, Face face, double size, double maxWidth) {
        if (textWidth(s, face, size) <= maxWidth) return s;
        String t = s;
        while (!t.isEmpty() && textWidth(t + "...", face, size) > maxWidth) t = t.substring(0, t.length() - 1);
        return t + "...";
    }

    public String fitMc(String s, double size, double maxWidth) {
        if (mcWidth(s, size) <= maxWidth) return s;
        String t = s;
        while (!t.isEmpty() && mcWidth(t + "..", size) > maxWidth) t = t.substring(0, t.length() - 1);
        return t + "..";
    }

    /** Word-wraps {@code s} to {@code maxWidth} CSS px in at most {@code maxLines} lines; the last one ends in "..." if cut. */
    public java.util.List<String> wrap(String s, Face face, double size, double maxWidth, int maxLines) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (s == null || s.isEmpty() || maxLines <= 0 || maxWidth <= 0) return out;
        String[] words = s.replace('\n', ' ').split(" +");
        StringBuilder line = new StringBuilder();
        int i = 0;
        while (i < words.length) {
            String w = words[i];
            String next = line.length() == 0 ? w : line + " " + w;
            if (textWidth(next, face, size) <= maxWidth) {
                line.setLength(0);
                line.append(next);
                i++;
                continue;
            }
            if (line.length() == 0) {   // one word longer than the line
                out.add(fit(w, face, size, maxWidth));
                i++;
            } else {
                out.add(line.toString());
                line.setLength(0);
            }
            if (out.size() == maxLines) break;
        }
        if (line.length() > 0 && out.size() < maxLines) out.add(line.toString());
        if (i < words.length && !out.isEmpty()) {
            String last = out.remove(out.size() - 1);
            out.add(fit(last + " " + String.join(" ", java.util.Arrays.copyOfRange(words, i, words.length)), face, size, maxWidth));
        }
        return out;
    }
}
