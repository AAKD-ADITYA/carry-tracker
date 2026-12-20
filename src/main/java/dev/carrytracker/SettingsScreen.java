package dev.carrytracker;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * The main screen (key ] or /carry): Clients (add, edit, pay, archive, unassigned payments),
 * History (stats and recent runs) and Settings. Rates open their own guided screen.
 */
public final class SettingsScreen extends Screen {
    private enum Tab { CLIENTS, HISTORY, SETTINGS }

    private enum Mode { LIST, ADD, DETAIL, ARCHIVE, PENDING }

    private static final String[] GRADES = {"none", "D", "C", "B", "A", "S", "S+"};
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    private Tab tab = Tab.CLIENTS;
    private Mode mode = Mode.LIST;
    private String detailId = "";
    private int page = 0;
    private int period = 1;     // 0 session, 1 today, 2 week, 3 all
    private int pendIdx = 0;
    private boolean pendOld = false;   // Payments view: false = waiting for an answer, true = payment archive
    private int confirm = 0;           // 1 = clear client archive?, 2 = clear payment archive?

    private String fName = "";
    private String fServer = "";
    private String fType = "";
    private String fCount = "1";
    private String dType = "";
    private String dPrice = "";
    private String dName = "";
    private String pServer = "";
    private String pType = "";

    private final List<Object[]> texts = new ArrayList<>();
    private final List<Button> skins = new ArrayList<>();      // buttons drawn by Theme instead of vanilla
    private final List<int[]> fieldRects = new ArrayList<>();  // text box backgrounds
    private boolean showEmpty = false;
    private long pageAt = System.currentTimeMillis();   // when the current page opened (drives the fade-in)
    private String lastView = "";
    private String flashKey = "";                        // button that was just clicked
    private long flashAt = 0;
    private boolean pickType = false;   // client detail: type picker with the rate list
    private int pagesNow = 1;

    // rate dropdown under the Type box
    private static final int DROP_ROWS = 6;
    private static final int DROP_H = 14;
    private boolean dropOn = false;
    private String dropKey = "";
    private long dropAt = 0;
    private int dropX, dropY, dropW, dropScroll = 0;
    private Supplier<String> dropServer = () -> "";
    private Supplier<String> dropFilter = () -> "";
    private Consumer<String> dropPick = v -> { };
    private List<String[]> dropCur = new ArrayList<>();
    private final List<Button> dropBtns = new ArrayList<>();
    private int px;
    private int py;
    private int pw;
    private int ph;
    private int cx;
    private int cw;
    private int cy;
    private int bottomY;

    public SettingsScreen() {
        this(null);
    }

    public SettingsScreen(String target) {
        super(Component.literal("Carry Tracker"));
        if ("payments".equalsIgnoreCase(target) && !Store.save.pending.isEmpty()) {
            mode = Mode.PENDING;
            Models.Pending first = Store.save.pending.get(0);
            for (Models.Pending p : Store.save.pending) if (!p.old) { first = p; break; }
            pendOld = first.old;
            Models.Client known = Store.find(first.player);
            if (known == null) known = Store.findArchived(first.player);
            if (known != null) pServer = known.server;
        }
    }

    // ------------------------------------------------------------------ helpers

    private void say(int x, int y, String s, int color) { texts.add(new Object[] {x, y, s, color}); }

    private String fit(String s, int maxW) {
        if (this.font.width(s) <= maxW) return s;
        while (s.length() > 1 && this.font.width(s + "...") > maxW) s = s.substring(0, s.length() - 1);
        return s + "...";
    }

    /** A button that runs `r` and then redraws the screen (so lists and numbers refresh). */
    private Button btn(int x, int y, int w, String label, Runnable r) {
        Button b = Button.builder(Component.literal(label), bb -> {
            flashKey = x + "," + y; flashAt = System.currentTimeMillis();
            r.run(); rebuild();
        }).bounds(x, y, w, 20).build();
        b.setAlpha(0f);          // invisible: Theme draws it
        addRenderableWidget(b);
        skins.add(b);
        return b;
    }

    private EditBox box(int x, int y, int w, String hint, String value, Consumer<String> onChange) {
        EditBox e = new EditBox(this.font, x + 7, y + 6, w - 14, 10, Component.literal(hint));   // 10 high: text sits centred in the 20 high field
        e.setBordered(false);
        e.setHint(Component.literal(hint));
        e.setMaxLength(60);
        e.setValue(value);
        e.setResponder(onChange);
        addRenderableWidget(e);
        fieldRects.add(new int[] {x, y, w, 20});
        return e;
    }

    private static List<String> serverNames() {
        return new ArrayList<>(Store.save.servers.keySet());
    }

    private static final java.util.regex.Pattern BULK_KEY = java.util.regex.Pattern.compile("^(.*?)\\s+bulk\\s*(\\d+)$", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Every rate of one server as {type, price, bulk prices}, filtered by what is typed. */
    static List<String[]> rateRows(String server, String filter) {
        List<String[]> out = new ArrayList<>();
        String k = Store.serverKey(server.trim().isEmpty() ? firstServer() : server.trim(), false);
        if (k == null) return out;
        Map<String, String[]> by = new LinkedHashMap<>();
        for (Map.Entry<String, Long> e : Store.save.servers.get(k).prices.entrySet()) {
            java.util.regex.Matcher m = BULK_KEY.matcher(e.getKey().trim());
            String base = m.matches() ? m.group(1).trim() : e.getKey().trim();
            String[] row = by.computeIfAbsent(base.toLowerCase(), z -> new String[] {base, "-", ""});
            if (m.matches()) row[2] += (row[2].isEmpty() ? "" : "  ") + "x" + m.group(2) + " " + Fmt.coins(e.getValue());
            else row[1] = Fmt.coins(e.getValue());
        }
        String f = filter.trim().toLowerCase();
        boolean exact = false;
        for (String[] r : by.values()) if (r[0].equalsIgnoreCase(f)) exact = true;
        for (String[] r : by.values()) if (f.isEmpty() || exact || r[0].toLowerCase().contains(f)) out.add(r);
        return out;
    }

    /** A scrollable list of the selected server's rates (with prices) under a box; click a row to fill the box. */
    private void dropdown(int x, int y, int w, Supplier<String> server, Supplier<String> filter, Consumer<String> pick) {
        dropOn = true;
        dropX = x; dropY = y; dropW = w;
        dropServer = server; dropFilter = filter; dropPick = pick;
        dropBtns.clear();
        for (int i = 0; i < DROP_ROWS; i++) {
            final int row = i;
            Button b = Button.builder(Component.literal(""), bb -> {
                int idx = dropScroll + row;
                if (idx < dropCur.size()) { dropPick.accept(dropCur.get(idx)[0]); rebuild(); }
            }).bounds(x, y + i * DROP_H, w - 24, DROP_H).build();
            b.setAlpha(0f);
            addRenderableWidget(b);
            dropBtns.add(b);
        }
        Button up = Button.builder(Component.literal("^"), bb -> dropScroll = Math.max(0, dropScroll - 1))
                .bounds(x + w - 22, y, 22, 20).build();
        Button down = Button.builder(Component.literal("v"), bb -> dropScroll++)
                .bounds(x + w - 22, y + DROP_ROWS * DROP_H - 20, 22, 20).build();
        for (Button b : List.of(up, down)) { b.setAlpha(0f); addRenderableWidget(b); skins.add(b); }
    }

    private void rebuild() {
        clearWidgets();
        init();
    }

    private static String onOff(boolean b) { return b ? "ON" : "OFF"; }

    private static String firstServer() {
        return Store.save.servers.isEmpty() ? "Default" : Store.save.servers.keySet().iterator().next();
    }

    // ------------------------------------------------------------------ layout

    @Override
    protected void init() {
        texts.clear();
        skins.clear();
        fieldRects.clear();
        dropBtns.clear();
        dropOn = false;
        showEmpty = false;
        pw = Math.min(312, this.width - 16);
        ph = Math.min(392, this.height - 16);
        pagesNow = 1;
        String view = tab + ":" + mode + ":" + detailId + ":" + pickType;
        if (!view.equals(lastView)) { lastView = view; pageAt = System.currentTimeMillis(); }
        px = (this.width - pw) / 2;
        py = (this.height - ph) / 2;
        cx = px + 12;
        cw = pw - 24;
        cy = py + 50;
        bottomY = py + ph - 28;

        int tw = (cw - 12) / 4;
        String[] names = {"Clients", "History", "Settings"};
        Tab[] tabs = {Tab.CLIENTS, Tab.HISTORY, Tab.SETTINGS};
        for (int i = 0; i < 3; i++) {
            Tab t = tabs[i];
            Button b = btn(cx + i * (tw + 4), py + 22, tw, names[i], () -> { tab = t; mode = Mode.LIST; page = 0; });
            b.active = tab != t;
        }
        btn(cx + 3 * (tw + 4), py + 22, tw, "Rates", () -> Minecraft.getInstance().gui.setScreen(new RateScreen(null, this)));
        btn(cx + (cw - 100) / 2, bottomY, 100, "Close", this::onClose);

        switch (tab) {
            case CLIENTS -> clients();
            case HISTORY -> history();
            default -> settings();
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        Theme.backdrop(g, this.width, this.height);
        Theme.window(g, px, py, pw, ph);

        // title: cube logo, white + cyan name
        Theme.cube(g, px + 22, py + 12, 7, Theme.ACCENT);
        g.text(this.font, "CARRY", px + 36, py + 8, 0xFFFFFFFF);
        g.text(this.font, "TRACKER", px + 36 + this.font.width("CARRY "), py + 8, Theme.ACCENT);
        Models.Client a = Store.active();
        if (a != null) {
            String s = "Active: " + a.name + " " + a.done + "/" + a.total;
            g.text(this.font, s, px + pw - 14 - this.font.width(s), py + 8, Theme.MUTED);
        }
        Theme.rounded(g, px + 8, py + 19, pw - 16, 26, 6, 0xAA0A1822);   // tab strip

        for (int[] f : fieldRects) Theme.field(g, f[0], f[1], f[2], f[3]);
        float fade = Theme.ease(pageAt, 220);
        int slide = Math.round((1f - fade) * 6f);
        for (Object[] t : texts) g.text(this.font, (String) t[2], (Integer) t[0], (Integer) t[1] + slide, Theme.ap((Integer) t[3], fade));

        if (showEmpty) {
            int mx = px + pw / 2, my = cy + 60;
            Theme.cube(g, mx, my, 14, Theme.ACCENT);
            String t1 = "No clients yet";
            String t2 = "Press + Add client to get started.";
            g.text(this.font, t1, mx - this.font.width(t1) / 2, my + 24, 0xFFFFFFFF);
            g.text(this.font, t2, mx - this.font.width(t2) / 2, my + 38, Theme.MUTED);
        }

        if (dropOn) drawDropdown(g, mouseX, mouseY);
        for (Button b : skins) {
            if (!b.visible) continue;
            boolean hover = mouseX >= b.getX() && mouseX < b.getX() + b.getWidth()
                    && mouseY >= b.getY() && mouseY < b.getY() + b.getHeight();
            String label = b.getMessage().getString();
            boolean isTab = label.equals("Clients") || label.equals("History") || label.equals("Settings");
            float glow = 0f;
            if (flashKey.equals(b.getX() + "," + b.getY())) glow = 1f - Theme.ease(flashAt, 180);
            Theme.button(g, this.font, b.getX(), b.getY(), b.getWidth(), b.getHeight(), label,
                    hover, isTab && !b.active, !b.active && !isTab, Math.max(fade, isTab ? 1f : 0f), glow);
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        int d = sy > 0 ? -1 : 1;
        if (dropOn && mx >= dropX && mx < dropX + dropW && my >= dropY && my < dropY + DROP_ROWS * DROP_H) {
            dropScroll = Math.max(0, dropScroll + d);
            return true;
        }
        if (pagesNow > 1) {
            page = Math.max(0, Math.min(pagesNow - 1, page + d));
            rebuild();
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    private void drawDropdown(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        long now = System.currentTimeMillis();
        String ck = dropServer.get() + "|" + dropFilter.get();
        if (!ck.equals(dropKey) || now - dropAt > 400) { dropCur = rateRows(dropServer.get(), dropFilter.get()); dropKey = ck; dropAt = now; }
        dropScroll = Math.max(0, Math.min(dropScroll, Math.max(0, dropCur.size() - DROP_ROWS)));
        int h = DROP_ROWS * DROP_H;
        Theme.dropdown(g, dropX, dropY, dropW - 24, h);
        if (dropCur.isEmpty()) {
            g.text(this.font, "No rates for this server yet.", dropX + 8, dropY + 4, Theme.MUTED);
            g.text(this.font, "Add them under Rates.", dropX + 8, dropY + 18, Theme.MUTED);
        }
        for (int i = 0; i < DROP_ROWS; i++) {
            int idx = dropScroll + i;
            Button b = dropBtns.get(i);
            b.visible = idx < dropCur.size();
            b.active = b.visible;
            if (!b.visible) continue;
            String[] r = dropCur.get(idx);
            int ry = dropY + i * DROP_H;
            boolean hover = mouseX >= dropX && mouseX < dropX + dropW - 24 && mouseY >= ry && mouseY < ry + DROP_H;
            if (hover) Theme.rounded(g, dropX + 2, ry, dropW - 28, DROP_H, 4, 0xFF143C55);
            g.text(this.font, r[0], dropX + 8, ry + 3, hover ? 0xFFFFFFFF : Theme.CREAM);
            int px2 = dropX + dropW - 24 - 8 - this.font.width(r[1]);
            g.text(this.font, r[1], px2, ry + 3, Theme.ACCENT);
            if (!r[2].isEmpty()) {
                int bx = px2 - 10 - this.font.width(r[2]);
                if (bx > dropX + 14 + this.font.width(r[0]) + 6) g.text(this.font, r[2], bx, ry + 3, Theme.MUTED);
            }
        }
        if (dropCur.size() > DROP_ROWS) {   // slim scrollbar between the arrows
            int tx = dropX + dropW - 12, ty = dropY + 24, th = h - 48;
            g.fill(tx, ty, tx + 2, ty + th, 0xFF16384F);
            int thumb = Math.max(6, th * DROP_ROWS / dropCur.size());
            int pos = ty + (th - thumb) * dropScroll / Math.max(1, dropCur.size() - DROP_ROWS);
            g.fill(tx - 1, pos, tx + 3, pos + thumb, Theme.ACCENT);
        }
    }

    // ------------------------------------------------------------------ clients tab

    private void clients() {
        Models.Client det = detailId.isEmpty() ? null : Store.byId(detailId);
        if (mode == Mode.DETAIL && det == null) mode = Mode.LIST;
        switch (mode) {
            case ADD -> addForm();
            case DETAIL -> detail(det);
            case ARCHIVE -> archive();
            case PENDING -> pending();
            default -> clientList();
        }
    }

    private void back() {
        btn(cx, bottomY, 70, "< Back", () -> { mode = Mode.LIST; page = 0; pickType = false; confirm = 0; });
    }

    private void pager(int pages) {
        if (pages <= 1) return;
        btn(px + pw - 12 - 48, cy, 22, "<", () -> page = Math.max(0, page - 1));
        btn(px + pw - 12 - 22, cy, 22, ">", () -> page = Math.min(pages - 1, page + 1));
    }

    private void clientList() {
        btn(cx, cy, 92, "+ Add client", () -> mode = Mode.ADD);
        btn(cx + 96, cy, 92, "Archive (" + Store.save.archive.size() + ")", () -> { mode = Mode.ARCHIVE; page = 0; });
        btn(cx + 192, cy, 104, "Payments (" + Store.waitingPayments() + ")", () -> { mode = Mode.PENDING; pendOld = false; pendIdx = 0; });

        int rowH = 32;
        int ry = cy + 28;
        int per = Math.max(1, (bottomY - 8 - ry) / rowH);
        List<Models.Client> all = Store.save.clients;
        int pages = Math.max(1, (all.size() + per - 1) / per);
        page = Math.min(page, pages - 1);
        pagesNow = pages;
        pager(pages);
        showEmpty = all.isEmpty();

        Models.Client active = Store.active();
        for (int i = page * per; i < Math.min(all.size(), (page + 1) * per); i++) {
            Models.Client c = all.get(i);
            int y = ry + (i - page * per) * rowH;
            boolean act = active != null && active.id.equals(c.id);
            int bx = px + pw - 14 - 44;
            int tw = bx - 30 - 8 - cx;
            say(cx, y + 2, fit((act ? "> " : "") + c.name + "  " + c.type + Store.reqLabel(c) + "  " + c.done + "/" + c.total, tw),
                    act ? Theme.GOLD : (c.remaining() == 0 && c.total > 0 ? Theme.MUTED : Theme.CREAM));
            say(cx, y + 14, fit(c.server + "   " + Store.owedLabel(c), tw), Store.owed(c) < 0 ? Theme.RED : Theme.MUTED);
            btn(bx - 30, y + 3, 26, "+1", () -> Store.runDone(c, 1, "manual"));
            btn(bx, y + 3, 44, "Open", () -> { detailId = c.id; mode = Mode.DETAIL; pickType = false; });
        }
    }

    private void addForm() {
        String[] labels = {"Name", "Server", "Runs", "Type"};
        say(cx, cy + 6, labels[0], Theme.MUTED);
        box(cx + 70, cy, cw - 70, "Minecraft name", fName, v -> fName = v);

        say(cx, cy + 32, labels[1], Theme.MUTED);
        box(cx + 70, cy + 26, cw - 70 - 64, "server name", fServer, v -> fServer = v);
        btn(cx + cw - 60, cy + 26, 60, "Next >", () -> fServer = nextServer(fServer));

        say(cx, cy + 58, labels[2], Theme.MUTED);
        box(cx + 70, cy + 52, 60, "how many", fCount, v -> fCount = v);
        btn(cx + 140, cy + 52, 70, "Add", () -> {
            String n = fName.trim();
            String ty = fType.trim();
            String sv = fServer.trim().isEmpty() ? firstServer() : fServer.trim();
            int count;
            try { count = Integer.parseInt(fCount.trim()); }
            catch (NumberFormatException e) { Fmt.err("Runs must be a number."); return; }
            if (n.isEmpty() || ty.isEmpty()) { Fmt.err("Fill in the name and the type."); return; }
            if (Commands.add(n, sv, ty, count, null) == 1) { fName = ""; fType = ""; fCount = "1"; mode = Mode.LIST; }
        });
        btn(cx + 214, cy + 52, 70, "Cancel", () -> mode = Mode.LIST);

        say(cx, cy + 84, labels[3], Theme.MUTED);
        box(cx + 70, cy + 78, cw - 70, "type, or pick below", fType, v -> fType = v);
        dropdown(cx + 70, cy + 102, cw - 70, () -> fServer, () -> fType, v -> fType = v);
    }

    /** Next saved server name after `cur` (wraps around). */
    private static String nextServer(String cur) {
        List<String> all = serverNames();
        if (all.isEmpty()) return cur;
        int i = -1;
        for (int k = 0; k < all.size(); k++) if (all.get(k).equalsIgnoreCase(cur.trim())) i = k;
        return all.get((i + 1) % all.size());
    }

    private void detail(Models.Client c) {
        long price = Store.priceFor(c);
        say(cx, cy, fit(c.name + "  -  " + c.server + "  -  " + c.type + Store.reqLabel(c), cw), Theme.GOLD);
        say(cx, cy + 11, fit("Runs " + c.done + "/" + c.total + "   rate " + (price > 0 ? Fmt.coins(price) : "none")
                + (c.priceOverride >= 0 ? " (custom)" : ""), cw), Theme.CREAM);
        say(cx, cy + 22, fit("Earned " + Fmt.coins(Store.earned(c)) + "   paid " + Fmt.coins(c.paid) + "   "
                + Store.owedLabel(c) + (c.credit > 0 ? "   credit " + Fmt.coins(c.credit) : ""), cw),
                Store.owed(c) < 0 ? Theme.RED : Theme.GREEN);

        int w3 = (cw - 8) / 3;
        int y = cy + 36;
        btn(cx, y, w3, "Make active", () -> Commands.select(c.name));
        btn(cx + w3 + 4, y, w3, "+1 run", () -> Store.runDone(c, 1, "manual"));
        btn(cx + 2 * (w3 + 4), y, w3, "-1 run", () -> Store.removeLast(c, 1));
        y += 22;
        btn(cx, y, w3, "Total +1", () -> Commands.editTotal(c.name, c.total + 1));
        btn(cx + w3 + 4, y, w3, "Total -1", () -> Commands.editTotal(c.name, Math.max(0, c.total - 1)));
        String cur = Store.requiredGrade(c);
        btn(cx + 2 * (w3 + 4), y, w3, "Score: " + (cur.isEmpty() ? "none" : cur), () -> {
            int idx = 0;
            for (int i = 0; i < GRADES.length; i++) if (GRADES[i].equals(cur.isEmpty() ? "none" : cur)) idx = i;
            Commands.editScore(c.name, GRADES[(idx + 1) % GRADES.length]);
        });
        y += 22;
        btn(cx, y, w3, "Mark paid", () -> Commands.paid(c.name, "all"));
        btn(cx + w3 + 4, y, w3, "Close ticket", () -> { Store.closeTicket(c); mode = Mode.LIST; });
        btn(cx + 2 * (w3 + 4), y, w3, "Remove", () -> { Commands.remove(c.name); mode = Mode.LIST; });

        y += 28;
        if (pickType) {
            say(cx, y + 6, "Type", Theme.MUTED);
            box(cx + 40, y, cw - 40, "type (M5 S, t4, eman4 bruiser...)", dType, v -> dType = v);
            dropdown(cx + 40, y + 24, cw - 40, () -> c.server, () -> dType, v -> dType = v);
            int by = y + 24 + DROP_ROWS * DROP_H + 6;
            btn(cx + 40, by, 70, "Switch", () -> { if (!dType.isBlank()) Commands.switchFloor(c.name, dType.trim(), -1); pickType = false; });
            btn(cx + 114, by, 70, "Fix", () -> { if (!dType.isBlank()) Commands.editType(c.name, dType.trim()); pickType = false; });
            btn(cx + 188, by, 70, "Cancel", () -> pickType = false);
            say(cx, by + 26, "Switch = same ticket, new floor (unused runs become credit). Fix = just correct the text.", Theme.MUTED);
            back();
            return;
        }
        int bw = cw - 168;
        box(cx, y, bw, "new type", dType, v -> dType = v);
        btn(cx + bw + 4, y, 50, "Rates", () -> pickType = true);
        btn(cx + bw + 58, y, 50, "Switch", () -> { if (!dType.isBlank()) Commands.switchFloor(c.name, dType.trim(), -1); });
        btn(cx + bw + 112, y, 50, "Fix", () -> { if (!dType.isBlank()) Commands.editType(c.name, dType.trim()); });
        y += 26;
        box(cx, y, cw - 88, "custom price per run, or: reset", dPrice, v -> dPrice = v);
        btn(cx + cw - 84, y, 84, "Set price", () -> { if (!dPrice.isBlank()) Commands.editPrice(c.name, dPrice.trim()); });
        y += 26;
        box(cx, y, cw - 88, "new name", dName, v -> dName = v);
        btn(cx + cw - 84, y, 84, "Rename", () -> {
            if (!dName.isBlank() && Commands.rename(c.name, dName.trim()) == 1) { detailId = c.id; dName = ""; }
        });
        back();
    }

    private void archive() {
        int rowH = 32;
        int ry = cy + 28;   // top row holds the "Clear all" button
        int per = Math.max(1, (bottomY - 10 - ry) / rowH);
        List<Models.Client> all = Store.save.archive;
        if (confirm == 1 && all.isEmpty()) confirm = 0;
        if (confirm == 1) {
            say(cx, ry + 4, "Delete all " + all.size() + " archived clients?", Theme.GOLD);
            say(cx, ry + 16, fit("Their history of runs stays. This cannot be undone.", cw), Theme.MUTED);
            btn(cx, ry + 34, 130, "Yes, delete all", () -> { Store.clearArchive(); confirm = 0; });
            btn(cx + 134, ry + 34, 80, "Cancel", () -> confirm = 0);
            back();
            return;
        }
        int pages = Math.max(1, (all.size() + per - 1) / per);
        page = Math.min(page, pages - 1);
        pagesNow = pages;
        say(cx, cy + 6, "Archive (" + all.size() + ")", Theme.GOLD);
        if (!all.isEmpty()) btn(cx + cw - 90, cy, 90, "Clear all", () -> confirm = 1);
        if (all.isEmpty()) say(cx, ry + 6, "The archive is empty. Closed tickets are kept here.", Theme.MUTED);
        for (int i = page * per; i < Math.min(all.size(), (page + 1) * per); i++) {
            Models.Client c = all.get(i);
            int y = ry + (i - page * per) * rowH;
            int bx = px + pw - 14 - 60;
            int tw = bx - 8 - cx;
            say(cx, y + 2, fit(c.name + "  " + c.type + "  " + c.done + "/" + c.total, tw), Theme.CREAM);
            say(cx, y + 14, fit("earned " + Fmt.coins(Store.earned(c)) + "   " + Store.owedLabel(c), tw),
                    Store.owed(c) < 0 ? Theme.RED : Theme.MUTED);
            btn(bx, y + 3, 60, "Restore", () -> { Commands.archiveRestore(c.name); mode = Mode.LIST; });
        }
        if (pages > 1) {
            say(px + pw - 14 - 92 - this.font.width((page + 1) + "/" + pages) / 2, bottomY + 6, (page + 1) + "/" + pages, Theme.MUTED);
            btn(px + pw - 14 - 48, bottomY, 22, "<", () -> page = Math.max(0, page - 1));
            btn(px + pw - 14 - 22, bottomY, 22, ">", () -> page = Math.min(pages - 1, page + 1));
        }
        back();
    }

    private void pending() {
        List<Models.Pending> ps = new ArrayList<>();
        for (Models.Pending p : Store.save.pending) if (p.old == pendOld) ps.add(p);
        int waitN = Store.waitingPayments();
        int oldN = Store.save.pending.size() - waitN;
        if (confirm == 2 && (!pendOld || ps.isEmpty())) confirm = 0;

        back();
        if (confirm == 2) {
            say(cx, cy + 4, "Delete all " + ps.size() + " old payments?", Theme.GOLD);
            say(cx, cy + 16, fit("They are only a note; no coins are touched. This cannot be undone.", cw), Theme.MUTED);
            btn(cx, cy + 34, 130, "Yes, delete all", () -> { Store.clearOldPayments(); confirm = 0; });
            btn(cx + 134, cy + 34, 80, "Cancel", () -> confirm = 0);
            return;
        }
        // top row: view switch, action, next
        int w1 = 88, w2 = 96, w3 = cw - w1 - w2 - 8;
        btn(cx, cy, w1, pendOld ? "Waiting (" + waitN + ")" : "Old (" + oldN + ")",
                () -> { pendOld = !pendOld; pendIdx = 0; confirm = 0; });
        if (ps.isEmpty()) {
            say(cx, cy + 36, pendOld ? "The payment archive is empty." : "No payments waiting.", Theme.CREAM);
            say(cx, cy + 50, fit(pendOld ? "Payments nobody answered end up here." : "Unknown players who pay you show up here.", cw), Theme.MUTED);
            return;
        }
        if (pendOld) btn(cx + w1 + 4, cy, w2, "Clear all", () -> confirm = 2);
        else btn(cx + w1 + 4, cy, w2, "Not a client", () -> {
            Models.Pending p = ps.get(Math.min(pendIdx, ps.size() - 1));
            Store.notClient(p.player);
            pendIdx = 0;
        });
        btn(cx + w1 + w2 + 8, cy, w3, "Next payment", () -> pendIdx = (pendIdx + 1) % ps.size());
        pendIdx = Math.min(pendIdx, ps.size() - 1);
        int first = Math.max(0, Math.min(pendIdx - 1, ps.size() - 3));   // keep the selected row inside the 3 visible
        for (int i = first; i < Math.min(first + 3, ps.size()); i++) {
            Models.Pending p = ps.get(i);
            say(cx, cy + 28 + (i - first) * 12, fit((i == pendIdx ? "> " : "  ") + p.player + " paid " + Fmt.coins(p.amount), cw),
                    i == pendIdx ? Theme.GOLD : Theme.CREAM);
        }
        if (pServer.isEmpty()) pServer = firstServer();
        say(cx, cy + 84, "Server", Theme.MUTED);
        box(cx + 70, cy + 78, cw - 70 - 64, "server name", pServer, v -> pServer = v);
        btn(cx + cw - 60, cy + 78, 60, "Next >", () -> pServer = nextServer(pServer));
        say(cx, cy + 110, "Type", Theme.MUTED);
        box(cx + 70, cy + 104, cw - 70 - 104, "what they bought", pType, v -> pType = v);
        btn(cx + cw - 100, cy + 104, 100, "Make client", () -> {
            if (pType.isBlank()) { Fmt.err("Type what they bought first."); return; }
            Models.Pending p = ps.get(pendIdx);
            Commands.assign(p.player, pServer.trim().isEmpty() ? firstServer() : pServer.trim(), pType.trim());
            pType = "";
        });
        dropdown(cx + 70, cy + 128, cw - 70, () -> pServer, () -> pType, v -> pType = v);
    }

    // ------------------------------------------------------------------ history tab

    private void history() {
        String[] names = {"Session", "Today", "Week", "All"};
        int w4 = (cw - 12) / 4;
        for (int i = 0; i < 4; i++) {
            int p = i;
            Button b = btn(cx + i * (w4 + 4), cy, w4, names[i], () -> period = p);
            b.active = period != i;
        }
        long since = switch (period) {
            case 0 -> Store.SESSION_START;
            case 2 -> Store.startOfToday() - 6L * 24 * 3600 * 1000;
            case 3 -> 0;
            default -> Store.startOfToday();
        };

        Map<String, Store.Stat> byServer = Store.statsSince(since);
        Map<String, Store.Stat> byType = new LinkedHashMap<>();
        long runs = 0;
        long coins = 0;
        for (Models.RunEntry e : Store.save.history) {
            if (e.time < since) continue;
            Store.Stat s = byType.computeIfAbsent(e.type, k -> new Store.Stat());
            s.runs++;
            s.coins += e.price;
            runs++;
            coins += e.price;
        }

        int y = cy + 28;
        say(cx, y, "By server", Theme.MUTED);
        y += 11;
        int n = 0;
        for (Map.Entry<String, Store.Stat> e : byServer.entrySet()) {
            if (n++ >= 2) break;
            say(cx + 6, y, fit(e.getKey() + ": " + e.getValue().runs + " runs, " + Fmt.coins(e.getValue().coins), cw - 6), Theme.CREAM);
            y += 11;
        }
        if (byServer.isEmpty()) { say(cx + 6, y, "no runs in this period", Theme.MUTED); y += 11; }

        say(cx, y, "By carry type", Theme.MUTED);
        y += 11;
        List<Map.Entry<String, Store.Stat>> types = new ArrayList<>(byType.entrySet());
        types.sort((a, b) -> Long.compare(b.getValue().coins, a.getValue().coins));
        for (int i = 0; i < Math.min(3, types.size()); i++) {
            Map.Entry<String, Store.Stat> e = types.get(i);
            say(cx + 6, y, fit(e.getKey() + ": " + e.getValue().runs + " runs, " + Fmt.coins(e.getValue().coins), cw - 6), Theme.CREAM);
            y += 11;
        }
        y += 2;
        String total = "Total " + runs + " runs, " + Fmt.coins(coins) + (runs > 0 ? "  (avg " + Fmt.coins(coins / runs) + "/run)" : "");
        if (period == 0 && runs > 0) {
            double hours = Math.max(0.05, (System.currentTimeMillis() - Store.SESSION_START) / 3_600_000.0);
            total += "  " + Fmt.coins((long) (coins / hours)) + "/hr";
        }
        say(cx, y, fit(total, cw), Theme.GREEN);
        y += 15;

        say(cx, y, "Latest runs", Theme.MUTED);
        y += 11;
        List<Models.RunEntry> h = Store.save.history;
        for (int i = h.size() - 1, shown = 0; i >= 0 && shown < 3; i--, shown++) {
            Models.RunEntry e = h.get(i);
            say(cx + 6, y, fit(TIME.format(Instant.ofEpochMilli(e.time)) + "  " + e.client + "  " + e.type + "  " + Fmt.coins(e.price), cw - 6), Theme.CREAM);
            y += 11;
        }

        btn(cx, bottomY, 88, "Undo last", () -> {
            Models.RunEntry e = Store.undoLast();
            Fmt.info(e == null ? "Nothing to undo." : "Undid " + e.client + " " + e.type
                    + (Store.lastUndoCount > 1 ? " (+" + (Store.lastUndoCount - 1) + " more)" : ""));
        });
        btn(cx + cw - 88, bottomY, 88, "Export CSV", Commands::export);
    }

    // ------------------------------------------------------------------ settings tab

    private void toggle(int x, int y, int w, String label, java.util.function.Function<Models.Config, Boolean> get,
                        java.util.function.BiConsumer<Models.Config, Boolean> set) {
        btn(x, y, w, label + ": " + onOff(get.apply(Store.save.config)), () -> {
            set.accept(Store.save.config, !get.apply(Store.save.config));
            Store.changed();
        });
    }

    private void settings() {
        int colW = (cw - 4) / 2;
        int xr = cx + colW + 4;
        toggle(cx, cy, colW, "Auto-detect runs", c -> c.autoDetect, (c, v) -> c.autoDetect = v);
        toggle(xr, cy, colW, "Auto payments", c -> c.autoPayments, (c, v) -> c.autoPayments = v);
        toggle(cx, cy + 22, colW, "Auto-advance", c -> c.autoAdvance, (c, v) -> c.autoAdvance = v);
        toggle(xr, cy + 22, colW, "Chat feedback", c -> c.chatFeedback, (c, v) -> c.chatFeedback = v);
        toggle(cx, cy + 44, colW, "HUD", c -> c.hud, (c, v) -> c.hud = v);
        toggle(xr, cy + 44, colW, "Party announce", c -> c.announceParty, (c, v) -> c.announceParty = v);
        toggle(cx, cy + 66, colW, "Ask if ticket closed", c -> c.autoRemoveFinished, (c, v) -> c.autoRemoveFinished = v);
        toggle(xr, cy + 66, colW, "Nearby clients only", c -> c.onlyPresent, (c, v) -> c.onlyPresent = v);

        toggle(cx, cy + 88, colW, "Animations", c -> c.animations, (c, v) -> c.animations = v);
        toggle(xr, cy + 88, colW, "Update alerts", c -> c.updateCheck, (c, v) -> c.updateCheck = v);
        say(cx, cy + 116, "Party message ({name} {done} {total} {left} {type})", Theme.MUTED);
        box(cx, cy + 127, cw, "Carry {done}/{total} done for {name}", Store.save.config.announceTemplate,
                v -> { Store.save.config.announceTemplate = v; Store.changed(); });

        int w4 = (cw - 12) / 4;
        Models.Config cf = Store.save.config;
        btn(cx, cy + 154, w4, "HUD left", () -> { cf.hudX = Math.max(0, cf.hudX - 10); Store.changed(); });
        btn(cx + (w4 + 4), cy + 154, w4, "HUD right", () -> { cf.hudX += 10; Store.changed(); });
        btn(cx + 2 * (w4 + 4), cy + 154, w4, "HUD up", () -> { cf.hudY = Math.max(0, cf.hudY - 10); Store.changed(); });
        btn(cx + 3 * (w4 + 4), cy + 154, w4, "HUD down", () -> { cf.hudY += 10; Store.changed(); });

        int w3 = (cw - 8) / 3;
        btn(cx, cy + 178, w3, "Load rates file", Commands::rateImport);
    }
}
