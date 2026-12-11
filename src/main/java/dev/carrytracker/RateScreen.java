package dev.carrytracker;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Guided rate editor: pick server, then what the rate is for (dungeon floor + score, slayer boss + tier,
 * Kuudra tier or Crimson Isle boss), an optional bulk size and the price. The mod builds the key itself.
 */
public final class RateScreen extends Screen {
    private static final int W = 240;
    private static final int H = 20;

    private static final String[] CATEGORIES = {"Dungeon", "Slayer", "Kuudra", "Crimson Isle"};
    private static final List<String> FLOORS = new ArrayList<>();
    private static final String[] SCORES = {"Completion", "D", "C", "B", "A", "S", "S+"};
    private static final String[] SLAYERS = {"rev", "tara", "sven", "eman", "blaze", "vamp"};
    private static final String[] SLAYER_NAMES = {"Revenant", "Tarantula", "Sven", "Voidgloom", "Blaze", "Vampire"};
    private static final int[] SLAYER_TIERS = {5, 5, 4, 4, 4, 5};
    private static final String[] VARIANTS = {"any", "bruiser", "sepulture"};
    private static final String[] KUUDRA = {"T1 Basic", "T2 Hot", "T3 Burning", "T4 Fiery", "T5 Infernal"};
    private static final String[] CRIMSON = {"ashfang", "magma", "bladesoul", "duke", "mage", "miniboss"};
    private static final int[] BULK = {0, 2, 3, 5, 10, 15, 20, 25};

    static {
        for (int i = 1; i <= 7; i++) FLOORS.add("F" + i);
        for (int i = 1; i <= 7; i++) FLOORS.add("M" + i);
    }

    private final Screen parent;
    private String server;
    private int cat = 0;
    private int o1 = 6;     // starts on M1
    private int o2 = 0;
    private int variant = 0;
    private int bulk = 0;

    private Button serverBtn;
    private Button catBtn;
    private Button o1Btn;
    private Button o2Btn;
    private Button varBtn;
    private Button bulkBtn;
    private Button keyBtn;
    private EditBox priceBox;

    RateScreen(String server, Screen parent) {
        super(Component.literal("Rates"));
        this.parent = parent;
        this.server = server;
    }

    private List<String> servers() { return new ArrayList<>(Store.save.servers.keySet()); }

    /** The rate key these choices make, e.g. "M5 S bulk5", "t4", "eman4 bruiser", "ashfang". */
    private String custom = "";
    private EditBox customBox;

    private String key() {
        if (!custom.isBlank()) return custom.trim().replaceAll("\\s+", " ");
        String base;
        switch (cat) {
            case 0 -> base = FLOORS.get(o1) + (o2 == 0 ? "" : " " + SCORES[o2]);
            case 1 -> {
                int tier = o2 + 1;
                base = SLAYERS[o1] + tier;
                if (SLAYERS[o1].equals("eman") && tier == 4 && variant > 0) base += " " + VARIANTS[variant];
            }
            case 2 -> base = "t" + (o1 + 1);
            default -> base = CRIMSON[o1];
        }
        return base + (BULK[bulk] > 0 ? " bulk" + BULK[bulk] : "");
    }

    private void clamp() {
        int max1 = switch (cat) {
            case 0 -> FLOORS.size();
            case 1 -> SLAYERS.length;
            case 2 -> KUUDRA.length;
            default -> CRIMSON.length;
        };
        if (o1 >= max1) o1 = 0;
        if (cat == 1 && o2 >= SLAYER_TIERS[o1]) o2 = 0;
        if (cat == 0 && o2 >= SCORES.length) o2 = 0;
        if (!(cat == 1 && SLAYERS[o1].equals("eman") && o2 + 1 == 4)) variant = 0;
    }

    private void refresh() {
        clamp();
        List<String> sv = servers();
        serverBtn.setMessage(Component.literal("Server: " + (server == null ? "(none, use /carry rate set <name>)" : server)));
        serverBtn.active = !sv.isEmpty();
        catBtn.setMessage(Component.literal("For: " + CATEGORIES[cat]));

        o2Btn.active = true;
        varBtn.active = false;
        varBtn.setMessage(Component.literal("-"));
        switch (cat) {
            case 0 -> {
                o1Btn.setMessage(Component.literal((FLOORS.get(o1).startsWith("M") ? "Master Mode " : "Floor ") + FLOORS.get(o1).charAt(1)));
                o2Btn.setMessage(Component.literal("Score: " + SCORES[o2]));
            }
            case 1 -> {
                o1Btn.setMessage(Component.literal("Boss: " + SLAYER_NAMES[o1]));
                o2Btn.setMessage(Component.literal("Tier: " + (o2 + 1)));
                if (SLAYERS[o1].equals("eman") && o2 + 1 == 4) {
                    varBtn.active = true;
                    varBtn.setMessage(Component.literal("Spawn: " + VARIANTS[variant]));
                }
            }
            case 2 -> {
                o1Btn.setMessage(Component.literal(KUUDRA[o1]));
                o2Btn.active = false;
                o2Btn.setMessage(Component.literal("-"));
            }
            default -> {
                o1Btn.setMessage(Component.literal("Boss: " + CRIMSON[o1]));
                o2Btn.active = false;
                o2Btn.setMessage(Component.literal("-"));
            }
        }
        bulkBtn.setMessage(Component.literal(BULK[bulk] == 0 ? "Bulk: none" : "Bulk: " + BULK[bulk] + "+ runs"));
        keyBtn.setMessage(Component.literal("Key: " + key()));
    }

    private final List<Button> skins = new ArrayList<>();

    private <T extends Button> T add(T b) {
        b.setAlpha(0f);          // invisible: Theme draws it
        skins.add(b);
        addRenderableWidget(b);
        return b;
    }

    private Button cycler(int x, int y, int w, Runnable r) {
        Button b = Button.builder(Component.literal(""), btn -> { r.run(); refresh(); }).bounds(x, y, w, H).build();
        add(b);
        return b;
    }

    private int wx, wy, ww, wh, listY, listRows, listScroll = 0;
    private final long openedAt = System.currentTimeMillis();

    @Override
    protected void init() {
        skins.clear();
        ww = W + 48;
        wh = Math.min(this.height - 16, 400);
        wx = this.width / 2 - ww / 2;
        wy = (this.height - wh) / 2;
        int x = this.width / 2 - W / 2;
        int half = W / 2 - 2;
        int y = wy + 36;
        List<String> sv = servers();
        if (server == null && !sv.isEmpty()) server = sv.get(0);

        serverBtn = cycler(x, y, W, () -> {
            List<String> s = servers();
            if (s.isEmpty()) return;
            int i = Math.max(0, s.indexOf(server));
            server = s.get((i + 1) % s.size());
        });
        catBtn = cycler(x, y + 26, W, () -> { cat = (cat + 1) % CATEGORIES.length; o1 = cat == 0 ? 6 : 0; o2 = 0; variant = 0; });
        o1Btn = cycler(x, y + 52, half, () -> {
            int n = switch (cat) { case 0 -> FLOORS.size(); case 1 -> SLAYERS.length; case 2 -> KUUDRA.length; default -> CRIMSON.length; };
            o1 = (o1 + 1) % n;
            o2 = 0;
            variant = 0;
        });
        o2Btn = cycler(x + half + 4, y + 52, half, () -> {
            int n = cat == 0 ? SCORES.length : cat == 1 ? SLAYER_TIERS[o1] : 1;
            o2 = (o2 + 1) % n;
            variant = 0;
        });
        varBtn = cycler(x, y + 78, half, () -> variant = (variant + 1) % VARIANTS.length);
        bulkBtn = cycler(x + half + 4, y + 78, half, () -> bulk = (bulk + 1) % BULK.length);

        priceBox = new EditBox(this.font, x + 7, y + 110, half - 14, 10, Component.literal("Price"));
        priceBox.setBordered(false);
        priceBox.setHint(Component.literal("Price (2.5m, 800k)"));
        priceBox.setMaxLength(16);
        addRenderableWidget(priceBox);
        add(Button.builder(Component.literal("Save rate"), b -> save())
                .bounds(x + half + 4, y + 104, half, H).build());

        customBox = new EditBox(this.font, x + 7, y + 136, W - 14, 10, Component.literal("Custom key"));
        customBox.setBordered(false);
        customBox.setHint(Component.literal("or type your own key (e.g. F7 S+ bulk5)"));
        customBox.setMaxLength(40);
        customBox.setValue(custom);
        customBox.setResponder(v -> { custom = v; if (keyBtn != null) refresh(); });
        addRenderableWidget(customBox);
        keyBtn = Button.builder(Component.literal(""), b -> {}).bounds(x, y + 156, W, H).build();
        keyBtn.active = false;
        add(keyBtn);

        add(Button.builder(Component.literal("Remove this rate"), b -> remove())
                .bounds(x, y + 182, half, H).build());
        add(Button.builder(Component.literal("Delete server"), b -> {
                    if (server != null) { Commands.serverRemove(server); server = null; rebuildWidgets(); }
                }).bounds(x + half + 4, y + 182, half, H).build());
        listY = y + 222;
        listRows = Math.max(3, (wy + wh - 46 - listY) / 14);
        add(Button.builder(Component.literal("Back"), b -> onClose())
                .bounds(this.width / 2 - 50, wy + wh - 32, 100, H).build());
        refresh();
    }

    private void save() {
        if (server == null) { Fmt.err("No server. Use /carry rate set <server name> first."); return; }
        long p;
        try { p = Fmt.parseCoins(priceBox.getValue()); }
        catch (NumberFormatException e) { Fmt.err("Type a price first, like 2.5m or 800k."); return; }
        String k = key();
        Models.RateProfile prof = Store.save.servers.get(server);
        prof.prices.keySet().removeIf(t -> t.equalsIgnoreCase(k));
        prof.prices.put(k, p);
        Store.changed();
        Fmt.ok(server + ": " + k + " = " + Fmt.coins(p) + "/run");
        String what = Store.describeKey(k);
        if (what != null) Fmt.info("Used for: " + what);
    }

    private void remove() {
        if (server == null) return;
        String k = key();
        boolean r = Store.save.servers.get(server).prices.keySet().removeIf(t -> t.equalsIgnoreCase(k));
        Store.changed();
        Fmt.info(r ? "Removed " + k + " from " + server + "." : "No rate saved as " + k + ".");
    }

    private void print() {
        if (server == null) return;
        StringBuilder sb = new StringBuilder(server + ": ");
        for (var r : Store.save.servers.get(server).prices.entrySet()) {
            sb.append(r.getKey()).append('=').append(Fmt.coins(r.getValue())).append("  ");
        }
        Fmt.info(sb.toString());
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        listScroll = Math.max(0, listScroll + (sy > 0 ? -1 : 1));
        return true;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        Theme.backdrop(g, this.width, this.height);
        Theme.window(g, wx, wy, ww, wh);
        Theme.cube(g, wx + 22, wy + 14, 7, Theme.ACCENT);
        g.text(this.font, "RATES", wx + 36, wy + 10, Theme.ACCENT);
        if (server != null) g.text(this.font, server, wx + ww - 14 - this.font.width(server), wy + 10, Theme.MUTED);
        int x = this.width / 2 - W / 2;
        Theme.field(g, x, wy + 36 + 104, W / 2 - 2, H);   // price box background
        Theme.field(g, x, wy + 36 + 130, W, H);           // custom key background

        // every saved rate of this server, scroll with the mouse wheel
        int lx = x, lw = W;
        g.text(this.font, "Saved rates" + (server == null ? "" : " for " + server), lx, listY - 12, Theme.MUTED);
        List<String[]> rows = server == null ? new ArrayList<>() : SettingsScreen.rateRows(server, "");
        listScroll = Math.max(0, Math.min(listScroll, Math.max(0, rows.size() - listRows)));
        Theme.dropdown(g, lx, listY, lw, listRows * 14);
        if (rows.isEmpty()) g.text(this.font, "None yet. Pick a key above and save a price.", lx + 6, listY + 5, Theme.MUTED);
        for (int i = 0; i < listRows; i++) {
            int idx = listScroll + i;
            if (idx >= rows.size()) break;
            String[] row = rows.get(idx);
            int ry = listY + i * 14;
            g.text(this.font, row[0], lx + 8, ry + 3, Theme.CREAM);
            int pxr = lx + lw - 8 - this.font.width(row[1]);
            g.text(this.font, row[1], pxr, ry + 3, Theme.ACCENT);
            if (!row[2].isEmpty()) {
                int bx = pxr - 10 - this.font.width(row[2]);
                if (bx > lx + 14 + this.font.width(row[0])) g.text(this.font, row[2], bx, ry + 3, Theme.MUTED);
            }
        }
        if (rows.size() > listRows) {   // slim scrollbar on the right edge
            int th = listRows * 14 - 8, ty = listY + 4;
            g.fill(lx + lw - 5, ty, lx + lw - 3, ty + th, 0xFF16384F);
            int thumb = Math.max(6, th * listRows / rows.size());
            int pos = ty + (th - thumb) * listScroll / Math.max(1, rows.size() - listRows);
            g.fill(lx + lw - 6, pos, lx + lw - 2, pos + thumb, Theme.ACCENT);
        }

        for (Button b : skins) {
            if (!b.visible) continue;
            boolean hover = mouseX >= b.getX() && mouseX < b.getX() + b.getWidth()
                    && mouseY >= b.getY() && mouseY < b.getY() + b.getHeight();
            Theme.button(g, this.font, b.getX(), b.getY(), b.getWidth(), b.getHeight(),
                    b.getMessage().getString(), hover, false, !b.active, Theme.ease(openedAt, 220), 0f);
        }
    }

    @Override
    public void onClose() {
        Minecraft mc = Minecraft.getInstance();
        if (parent != null) mc.gui.setScreen(parent);
        else super.onClose();
    }
}
