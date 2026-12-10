package dev.carrytracker;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Small overlay: every client still being carried, the active one's money, and session totals. */
final class Hud {
    private Hud() {}

    private static final int WHITE = 0xFFFFFFFF;
    private static final int GRAY = 0xFFAAAAAA;
    private static final int GOLD = 0xFFFFAA00;
    private static final int GREEN = 0xFF55FF55;
    private static final int AQUA = 0xFF55FFFF;
    private static final int RED = 0xFFFF5555;
    private static final int YELLOW = 0xFFFFFF55;

    private static List<String> cLines;
    private static List<Integer> cColors;
    private static long cAt = 0;

    private static void build(List<String> lines, List<Integer> colors) {
        Models.Client active = Store.active();
        // every client that still has runs, active one marked with ">"
        int shown = 0;
        int hidden = 0;
        for (Models.Client c : Store.save.clients) {
            if (c.remaining() <= 0) continue;
            if (shown >= 6) { hidden++; continue; }
            boolean isActive = active != null && active.id.equals(c.id);
            lines.add((isActive ? "> " : "  ") + c.name + "  " + c.type + Store.reqLabel(c)
                    + "  " + c.done + "/" + c.total);
            colors.add(isActive ? GOLD : WHITE);
            shown++;
        }
        if (hidden > 0) { lines.add("  +" + hidden + " more"); colors.add(GRAY); }
        if (shown == 0) { lines.add("Carry: no clients"); colors.add(GRAY); }

        if (active != null) {
            long price = Store.priceFor(active);
            lines.add("  " + (price > 0 ? Fmt.coins(price) + "/run" : "NO RATE") + "  " + Store.owedLabel(active));
            colors.add(price > 0 ? GRAY : RED);
        }

        StringBuilder open = new StringBuilder();
        int openCount = 0;
        for (Models.Client o : Store.save.clients) {
            if (o.remaining() != 0 || o.total <= 0) continue;
            if (openCount++ < 3) open.append(open.length() == 0 ? "" : ", ").append(o.name);
        }
        if (openCount > 0) {
            lines.add("Ticket closed? " + open + (openCount > 3 ? " +" + (openCount - 3) : ""));
            colors.add(GREEN);
        }
        if (!Store.save.pending.isEmpty()) {
            lines.add(Store.save.pending.size() + " unassigned payment(s)");
            colors.add(YELLOW);
        }

        long[] s = Store.session();
        if (s[0] > 0 || Store.sessionSecrets > 0) {
            double hours = Math.max(0.05, (System.currentTimeMillis() - Store.SESSION_START) / 3_600_000.0);
            lines.add("Session " + s[0] + " runs  " + Fmt.coins(s[1]) + "  (" + Fmt.coins((long) (s[1] / hours)) + "/hr)"
                    + (Store.sessionSecrets > 0 ? "  " + Store.sessionSecrets + " secrets" : ""));
            colors.add(AQUA);
        }

    }

    static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        Models.Config cfg = Store.save.config;
        if (!cfg.hud) return;
        Minecraft mc = Minecraft.getInstance();

        long now = System.currentTimeMillis();
        if (cLines == null || now - cAt > 500) {
            cLines = new ArrayList<>();
            cColors = new ArrayList<>();
            build(cLines, cColors);
            cAt = now;
        }
        List<String> lines = cLines;
        List<Integer> colors = cColors;

        int w = 0;
        for (String l : lines) w = Math.max(w, mc.font.width(l));
        int x = cfg.hudX;
        int y = cfg.hudY;
        g.fill(x - 3, y - 3, x + w + 3, y + lines.size() * 10 + 1, 0xA00A141C);
        for (int i = 0; i < lines.size(); i++) {
            g.text(mc.font, lines.get(i), x, y + i * 10, colors.get(i));
        }
    }
}
