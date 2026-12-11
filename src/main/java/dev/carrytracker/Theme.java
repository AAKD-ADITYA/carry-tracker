package dev.carrytracker;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Neon cyan on deep navy-black, shared by the screens. Everything is drawn with plain rectangles:
 * rounded corners, a glowing border, a diagonal gradient with soft cyan waves, and flat rounded buttons.
 */
final class Theme {
    private Theme() {}

    static final int ACCENT = 0xFF3FD0FF;   // neon cyan
    static final int BRONZE = ACCENT;       // (old name kept so other code still compiles)
    static final int GOLD = 0xFF9BEBFF;     // highlight
    static final int CREAM = 0xFFDDEFF8;    // body text
    static final int MUTED = 0xFF6F8CA0;
    static final int GREEN = 0xFF7CE3A5;
    static final int RED = 0xFFFF7B8A;
    static final int LINE = 0xFF16384F;

    static int lerp(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255, aa = (a >>> 24) & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255, ba = (b >>> 24) & 255;
        return ((int) (aa + (ba - aa) * t) << 24) | ((int) (ar + (br - ar) * t) << 16)
                | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    // ------------------------------------------------------------------ shapes

    /** Solid rounded rectangle. */
    static void rounded(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int c) {
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        for (int i = 0; i < r; i++) {
            double d = r - i - 0.5;
            int inset = r - (int) Math.round(Math.sqrt((double) r * r - d * d));
            g.fill(x + inset, y + i, x + w - inset, y + i + 1, c);
            g.fill(x + inset, y + h - 1 - i, x + w - inset, y + h - i, c);
        }
        g.fill(x, y + r, x + w, y + h - r, c);
    }

    /** Rounded rectangle with a top-to-bottom colour fade. */
    static void roundedV(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int top, int bottom) {
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        for (int row = 0; row < h; row++) {
            int inset = 0;
            int edge = Math.min(row, h - 1 - row);
            if (edge < r) {
                double d = r - edge - 0.5;
                inset = r - (int) Math.round(Math.sqrt((double) r * r - d * d));
            }
            g.fill(x + inset, y + row, x + w - inset, y + row + 1, lerp(top, bottom, row / (float) Math.max(1, h - 1)));
        }
    }

    static void line(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2, int c) {
        int n = Math.max(Math.abs(x2 - x1), Math.abs(y2 - y1));
        if (n == 0) { g.fill(x1, y1, x1 + 1, y1 + 1, c); return; }
        for (int i = 0; i <= n; i++) {
            int x = x1 + Math.round((x2 - x1) * i / (float) n);
            int y = y1 + Math.round((y2 - y1) * i / (float) n);
            g.fill(x, y, x + 1, y + 1, c);
        }
    }

    /** A small outlined cube (the logo). s is the half height. */
    static void cube(GuiGraphicsExtractor g, int cx, int cy, int s, int c) {
        int dx = Math.round(s * 0.87f), hs = s / 2;
        line(g, cx, cy - s, cx + dx, cy - hs, c);
        line(g, cx + dx, cy - hs, cx + dx, cy + hs, c);
        line(g, cx + dx, cy + hs, cx, cy + s, c);
        line(g, cx, cy + s, cx - dx, cy + hs, c);
        line(g, cx - dx, cy + hs, cx - dx, cy - hs, c);
        line(g, cx - dx, cy - hs, cx, cy - s, c);
        line(g, cx - dx, cy - hs, cx, cy, c);
        line(g, cx + dx, cy - hs, cx, cy, c);
        line(g, cx, cy, cx, cy + s, c);
    }

    // ------------------------------------------------------------------ window

    private static int bg(float u, float v) {
        return lerp(0xFF0C2436, 0xFF03080D, (u + v) / 2f);
    }

    private static void cells(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2, int ox, int oy, int w, int h) {
        final int cell = 12;
        for (int y = y1; y < y2; y += cell) {
            for (int x = x1; x < x2; x += cell) {
                g.fill(x, y, Math.min(x + cell, x2), Math.min(y + cell, y2), bg((x - ox) / (float) w, (y - oy) / (float) h));
            }
        }
    }

    /** A soft cyan wave: y = base + amp * sin(t * freq + phase), faded toward the far end. */
    private static void wave(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean fromLeft,
                             float base, float amp, float freq, float phase, int alpha) {
        int step = 6;
        for (int i = 0; i < w; i += step) {
            float t = i / (float) w;
            float fade = fromLeft ? 1f - t : t;
            int a = (int) (alpha * fade * fade);
            if (a <= 2) continue;
            int yy = y + Math.round(h * (base + amp * (float) Math.sin(t * freq + phase)));
            g.fill(x + i, yy, x + i + step, yy + 2, (a << 24) | 0x3FD0FF);
        }
    }

    /** Main window: glow, border, gradient body, slowly drifting waves. */
    static void window(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        boolean anim = Store.save.config.animations;
        double secs = anim ? (System.currentTimeMillis() % 20000L) / 1000.0 : 0.0;
        float drift = (float) (secs * 0.55);                              // wave movement
        int pulse = 0x1A + (int) (10 * Math.sin(secs * 1.8));             // breathing glow
        rounded(g, x - 4, y - 4, w + 8, h + 8, 14, (pulse << 24) | 0x3FD0FF);
        rounded(g, x - 2, y - 2, w + 4, h + 4, 12, 0x443FD0FF);
        rounded(g, x - 1, y - 1, w + 2, h + 2, 11, 0xFF3FD0FF);
        int r = 10;
        rounded(g, x, y, w, h, r, 0xFF07121B);
        cells(g, x + r, y, x + w - r, y + h, x, y, w, h);
        cells(g, x, y + r, x + r, y + h - r, x, y, w, h);
        cells(g, x + w - r, y + r, x + w, y + h - r, x, y, w, h);
        if (!anim) { g.fill(x + r, y + 1, x + w - r, y + 2, 0x553FD0FF); return; }   // light mode: no waves
        // bottom-left and top-right waves, kept faint so text stays readable
        int ww = w * 2 / 3, hh = h / 3;
        wave(g, x + 2, y + h - hh - 2, ww, hh, true, 0.55f, 0.20f, 5.0f, 0.4f + drift, 0x70);
        wave(g, x + 2, y + h - hh - 2, ww, hh, true, 0.72f, 0.14f, 4.4f, 1.0f - drift * 0.8f, 0x45);
        wave(g, x + 2, y + h - hh - 2, ww, hh, true, 0.88f, 0.08f, 3.8f, 2.0f + drift * 0.6f, 0x30);
        wave(g, x + w - ww - 2, y + 2, ww, hh, false, 0.20f, 0.18f, 5.0f, 2.4f - drift, 0x60);
        wave(g, x + w - ww - 2, y + 2, ww, hh, false, 0.40f, 0.12f, 4.4f, 3.1f + drift * 0.7f, 0x38);
        g.fill(x + r, y + 1, x + w - r, y + 2, 0x553FD0FF);   // top highlight
        // a short bright streak sliding along the top edge
        int span = w - 2 * r;
        int sx = x + r + (int) ((secs % 4.0) / 4.0 * span);
        g.fill(sx, y + 1, Math.min(sx + 40, x + w - r), y + 2, 0xCC9BEBFF);
    }

    static void backdrop(GuiGraphicsExtractor g, int width, int height) {
        g.fill(0, 0, width, height, 0x99000000);
    }

    // ------------------------------------------------------------------ controls

    /** Same colour with its opacity multiplied by a (0..1). */
    static int ap(int c, float a) {
        if (a >= 0.999f) return c;
        return ((int) (((c >>> 24) & 255) * Math.max(0f, a)) << 24) | (c & 0xFFFFFF);
    }

    /** Rounded flat button. selected = the active tab, off = disabled. alpha fades it in, glow (0..1) is a click flash. */
    static void button(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, String label,
                       boolean hover, boolean selected, boolean off, float alpha, float glow) {
        if (selected) {
            rounded(g, x - 1, y - 1, w + 2, h + 2, 6, ap(0xFF8FE9FF, alpha));
            rounded(g, x, y, w, h, 5, ap(0xFF2CB6EA, alpha));
            g.fill(x + 2, y + h / 2, x + w - 2, y + h - 2, ap(0xFF1F9AD6, alpha));
        } else {
            rounded(g, x, y, w, h, 5, ap(hover && !off ? ACCENT : 0xFF1C4A66, alpha));
            rounded(g, x + 1, y + 1, w - 2, h - 2, 4, ap(hover && !off ? 0xFF112D40 : 0xFF0B1A26, alpha));
        }
        if (glow > 0f) rounded(g, x, y, w, h, 5, ap(0xFFFFFFFF, glow * 0.38f * alpha));
        int color = off ? 0xFF4B6376 : selected ? 0xFFFFFFFF : hover ? 0xFFFFFFFF : 0xFFD6EEF9;
        String s = label;
        while (s.length() > 1 && font.width(s) > w - 6) s = s.substring(0, s.length() - 1);
        g.text(font, s, x + (w - font.width(s)) / 2, y + (h - 8) / 2, ap(color, alpha));
    }

    /** 0..1 smooth ramp over `ms` milliseconds since `since`. */
    static float ease(long since, int ms) {
        float t = Math.max(0f, Math.min(1f, (System.currentTimeMillis() - since) / (float) ms));
        return t * t * (3f - 2f * t);
    }

    /** Background of a text box (the box itself is drawn without its own border). */
    static void field(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        rounded(g, x, y, w, h, 5, 0xFF1C4A66);
        rounded(g, x + 1, y + 1, w - 2, h - 2, 4, 0xFF061019);
    }

    /** Dropdown panel (the rows are drawn by the caller on top). */
    static void dropdown(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        rounded(g, x - 1, y - 1, w + 2, h + 2, 6, 0xFF2A7FA6);
        rounded(g, x, y, w, h, 5, 0xFF08131D);
    }
}
