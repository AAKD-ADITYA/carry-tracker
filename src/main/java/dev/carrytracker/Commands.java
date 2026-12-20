package dev.carrytracker;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.SharedSuggestionProvider;

/** The /carry command tree. */
final class Commands {
    private Commands() {}

    private static List<String> quoted(Iterable<String> in) {
        List<String> out = new ArrayList<>();
        for (String s : in) out.add(s.contains(" ") ? "\"" + s + "\"" : s);
        return out;
    }

    private static final SuggestionProvider<FabricClientCommandSource> CLIENTS = (ctx, b) -> {
        List<String> names = new ArrayList<>();
        for (Models.Client c : Store.save.clients) names.add(c.name);
        return SharedSuggestionProvider.suggest(quoted(names), b);
    };

    private static final SuggestionProvider<FabricClientCommandSource> SERVERS =
            (ctx, b) -> SharedSuggestionProvider.suggest(quoted(Store.save.servers.keySet()), b);

    private static final SuggestionProvider<FabricClientCommandSource> TYPES = (ctx, b) -> {
        // only the server you already typed: its saved rate keys (without "bulkN") and its clients' types
        Set<String> all = new LinkedHashSet<>();
        String sv = null;
        try { sv = Store.serverKey(StringArgumentType.getString(ctx, "server"), false); } catch (IllegalArgumentException e) { }
        if (sv != null) {
            for (String k : Store.save.servers.get(sv).prices.keySet()) all.add(k.replaceAll("(?i)\\s+bulk\\s*\\d+$", "").trim());
            for (Models.Client cl : Store.save.clients) if (cl.server.equalsIgnoreCase(sv) && !cl.type.isBlank()) all.add(cl.type);
        }
        return SharedSuggestionProvider.suggest(quoted(all), b);
    };

    private static LiteralArgumentBuilder<FabricClientCommandSource> lit(String s) {
        return ClientCommands.literal(s);
    }

    private static RequiredArgumentBuilder<FabricClientCommandSource, String> word(String name) {
        return ClientCommands.argument(name, StringArgumentType.word());
    }

    private static RequiredArgumentBuilder<FabricClientCommandSource, String> str(String name) {
        return ClientCommands.argument(name, StringArgumentType.string());
    }

    private static String s(CommandContext<FabricClientCommandSource> c, String n) {
        return StringArgumentType.getString(c, n);
    }

    static void register(CommandDispatcher<FabricClientCommandSource> d) {
        d.register(lit("carry")
            .executes(c -> { CarryTrackerClient.openSettingsNextTick(); return 1; })   // plain /carry opens the screen
            .then(lit("help").executes(c -> help()))
            .then(lit("gui").executes(c -> { CarryTrackerClient.openSettingsNextTick(null); return 1; })
                .then(word("where").executes(c -> { CarryTrackerClient.openSettingsNextTick(StringArgumentType.getString(c, "where")); return 1; })))
            .then(lit("notclient").then(word("name").executes(c -> {
                if (Store.notClient(StringArgumentType.getString(c, "name"))) Fmt.info("Ignored that payment.");
                return 1;
            })))
            .then(lit("again").then(word("name").executes(c -> {
                if (!Store.again(StringArgumentType.getString(c, "name"))) Fmt.err("No waiting payment from that player.");
                return 1;
            })))

            // ---- everyday
            .then(lit("add").then(word("name").then(str("server").suggests(SERVERS)
                .then(str("type").suggests(TYPES)
                    .then(ClientCommands.argument("count", IntegerArgumentType.integer(0))
                        .executes(c -> add(s(c, "name"), s(c, "server"), s(c, "type"),
                                IntegerArgumentType.getInteger(c, "count"), null)))))))
            .then(lit("select").then(str("name").suggests(CLIENTS).executes(c -> select(s(c, "name")))))
            .then(lit("next").executes(c -> { Store.advance(true); return 1; }))
            .then(lit("switch").then(str("name").suggests(CLIENTS).then(str("type")
                .executes(c -> switchFloor(s(c, "name"), s(c, "type"), -1))
                .then(ClientCommands.argument("count", IntegerArgumentType.integer(0))
                    .executes(c -> switchFloor(s(c, "name"), s(c, "type"), IntegerArgumentType.getInteger(c, "count")))))))
            .then(lit("inc").executes(c -> inc(1)))
            .then(lit("dec").executes(c -> dec(1)))
            .then(lit("undo").executes(c -> undo()))
            .then(lit("ticket")
                .then(lit("closed").then(str("name").suggests(CLIENTS).executes(c -> ticket(s(c, "name"), true))))
                .then(lit("open").then(str("name").suggests(CLIENTS).executes(c -> ticket(s(c, "name"), false)))))

            // ---- rates
            .then(lit("rate").executes(c -> rateScreen(null))
                .then(lit("set").then(str("server").suggests(SERVERS).executes(c -> rateScreen(s(c, "server"))).then(str("type").suggests(TYPES)
                    .then(str("price").executes(c -> rateSet(s(c, "server"), s(c, "type"), s(c, "price")))))))
                .then(lit("import").executes(c -> rateImport())))

            );
    }

    // ------------------------------------------------------------------ handlers

    private static int help() {
        ChatFormatting g = ChatFormatting.GRAY;
        Fmt.plain(ChatFormatting.GOLD, "--- Carry Tracker ---");
        Fmt.plain(g, "/carry (or the ] key) opens the screen: clients, history, settings and rates.");
        Fmt.plain(g, "/carry add <name> <server> <type> <count>   e.g. /carry add Steve myserver \"M1 S\" 5");
        Fmt.plain(g, "/carry select <name> | next | inc | dec | undo");
        Fmt.plain(g, "/carry switch <name> <new type> [runs]   same ticket, new floor (M1 -> M2)");
        Fmt.plain(g, "/carry ticket closed|open <name>   (or click the chat buttons)");
        Fmt.plain(g, "/carry rate set <server> | rate import");
        return 1;
    }

    private static Models.Client need(String name) {
        Models.Client c = Store.find(name);
        if (c == null) Fmt.err("No client named '" + name + "'.");
        return c;
    }

    static int add(String name, String server, String type, int count, String priceStr) {
        long override = -1;
        if (priceStr != null) {
            try { override = Fmt.parseCoins(priceStr); } catch (NumberFormatException e) {
                Fmt.err("Bad price: " + priceStr); return 0; }
        }
        Models.Client ex = Store.find(name);
        if (ex == null) {
            // A finished client was auto-archived. If they come back for the same carry, continue their order.
            Models.Client old = Store.findArchived(name);
            if (old != null && old.server.equalsIgnoreCase(server)) {
                ex = Store.restore(name);
            }
        }
        if (ex != null) {
            if (ex.type.equalsIgnoreCase(type) && ex.server.equalsIgnoreCase(server)) {
                int before = ex.total;
                ex.total += count;
                Store.reprice(ex, before);
                ex.waiting = false;
                Models.Client act = Store.active();
                if (act == null || act.remaining() == 0) Store.save.active = ex.name;
                Store.changed();
                Fmt.ok(ex.name + " topped up: " + ex.done + "/" + ex.total);
                return 1;
            }
            if (ex.server.equalsIgnoreCase(server)) {
                // Same client, same server, different floor/type: continue the same ticket on the new floor.
                Store.switchOrder(ex, type, count);
                return 1;
            }
            Fmt.err(name + " already exists on " + ex.server + ". Use another label, e.g. " + name + "-2.");
            return 0;
        }
        Models.Client c = new Models.Client();
        c.name = name;
        c.server = Store.serverKey(server, true);
        c.type = type;
        c.total = count;
        c.priceOverride = override;
        Store.save.clients.add(c);
        Models.Client a = Store.active();
        if (a == null || a.remaining() == 0) Store.save.active = c.name;
        Store.changed();
        long price = Store.priceFor(c);
        Fmt.ok("Added " + name + ": " + count + " x " + type + " (" + c.server + ") at "
                + (price > 0 ? Fmt.coins(price) + "/run" : "NO RATE"));
        if (price == 0) Fmt.warn("Set one: /carry rate set \"" + c.server + "\" " + type + " <price>");
        return 1;
    }



    static int select(String name) {
        Models.Client c = need(name);
        if (c == null) return 0;
        Store.save.active = c.name;
        Store.changed();
        Fmt.ok("Active client: " + c.name + " " + c.done + "/" + c.total);
        return 1;
    }

    static int inc(int n) {
        Models.Client c = Store.active();
        if (c == null) { Fmt.err("No active client. /carry select <name>"); return 0; }
        Store.runDone(c, n, "manual");
        return 1;
    }

    static int dec(int n) {
        Models.Client c = Store.active();
        if (c == null) { Fmt.err("No active client."); return 0; }
        int r = Store.removeLast(c, n);
        Fmt.info("Removed " + r + " run(s). " + c.name + " " + c.done + "/" + c.total);
        return 1;
    }

    static int undo() {
        Models.RunEntry e = Store.undoLast();
        if (e == null) { Fmt.info("Nothing to undo."); return 0; }
        Fmt.info("Undid last run: " + e.client + " " + e.type + " (-" + Fmt.coins(e.price) + ")"
                + (Store.lastUndoCount > 1 ? " and " + (Store.lastUndoCount - 1) + " other client(s) from the same run" : ""));
        return 1;
    }

    static int remove(String name) {
        Models.Client c = need(name);
        if (c == null) return 0;
        Store.save.clients.remove(c);
        if (Store.save.active.equalsIgnoreCase(c.name)) Store.save.active = "";
        Store.changed();
        Fmt.ok("Removed " + c.name + " (run history is kept for stats).");
        return 1;
    }

    static int editTotal(String name, int v) {
        Models.Client c = need(name);
        if (c == null) return 0;
        c.total = v; Store.changed();
        Fmt.ok(c.name + " now " + c.done + "/" + c.total);
        return 1;
    }

    /** Same ticket, new floor/tier (M1 -> M2). Unused runs become credit at the old price. count -1 = same number of runs. */
    static int switchFloor(String name, String type, int count) {
        Models.Client c = need(name);
        if (c == null) return 0;
        if (c.type.equalsIgnoreCase(type)) { Fmt.info(c.name + " is already on " + type + "."); return 0; }
        int n = count >= 0 ? count : Math.max(1, c.remaining());
        Store.switchOrder(c, type, n);
        long p = Store.priceFor(c);
        if (p == 0) Fmt.warn("No rate for " + type + " on " + c.server + ". Add one in the Rates screen.");
        return 1;
    }

    static int editType(String name, String v) {
        Models.Client c = need(name);
        if (c == null) return 0;
        c.type = v; Store.changed();
        Fmt.ok(c.name + " type is now " + v + " (rate " + Fmt.coins(Store.priceFor(c)) + ")");
        return 1;
    }

    static int editServer(String name, String v) {
        Models.Client c = need(name);
        if (c == null) return 0;
        c.server = Store.serverKey(v, true); Store.changed();
        Fmt.ok(c.name + " now uses " + c.server + " rates (" + Fmt.coins(Store.priceFor(c)) + "/run). Past runs keep their old price.");
        return 1;
    }

    static int editPrice(String name, String v) {
        Models.Client c = need(name);
        if (c == null) return 0;
        if (v.equalsIgnoreCase("reset")) {
            c.priceOverride = -1; Store.changed();
            Fmt.ok(c.name + " back on server rate."); return 1;
        }
        long p;
        try { p = Fmt.parseCoins(v); } catch (NumberFormatException e) { Fmt.err("Bad price: " + v); return 0; }
        c.priceOverride = p;
        for (Models.RunEntry e : Store.save.history) if (e.clientId.equals(c.id)) e.price = p;
        Store.changed();
        Fmt.ok(c.name + " price set to " + Fmt.coins(p) + "/run (past runs repriced).");
        return 1;
    }

    static int editScore(String name, String v) {
        Models.Client c = need(name);
        if (c == null) return 0;
        String g = Store.parseGrade(v);
        if (g == null) { Fmt.err("Use none, D, C, B, A, S or S+."); return 0; }
        c.minScore = g;
        Store.changed();
        Fmt.ok(c.name + (g.equals("none") ? ": any completed run counts." : ": only " + g + " or better counts."));
        return 1;
    }

    static int rename(String name, String v) {
        Models.Client c = need(name);
        if (c == null) return 0;
        if (Store.find(v) != null) { Fmt.err("Name taken."); return 0; }
        boolean wasActive = Store.save.active.equalsIgnoreCase(c.name);
        c.name = v;
        if (wasActive) Store.save.active = v;
        Store.changed();
        Fmt.ok("Renamed to " + v);
        return 1;
    }


    static int paid(String name, String amount) {
        Models.Client c = need(name);
        if (c == null) return 0;
        long a;
        if (amount.equalsIgnoreCase("all")) a = Math.max(0, Store.owed(c));
        else {
            try { a = Fmt.parseCoins(amount); } catch (NumberFormatException e) { Fmt.err("Bad amount: " + amount); return 0; }
        }
        c.paid += a; Store.changed();
        Fmt.ok("Recorded " + Fmt.coins(a) + " from " + c.name + ". Owed now " + Fmt.coins(Store.owed(c)));
        return 1;
    }

    static int assign(String player, String server, String type) {
        Models.Client c = Store.assign(player, server, type);
        if (c == null) { Fmt.err("No waiting payment from '" + player + "'. Open /carry, then Payments"); return 0; }
        return 1;
    }



    static int ticket(String name, boolean closed) {
        Models.Client c = Store.find(name);
        if (c == null) {
            Models.Client old = Store.findArchived(name);
            if (old != null && closed) { Fmt.info(old.name + "'s ticket is already closed."); return 1; }
            Fmt.err("No client named '" + name + "' on the list.");
            return 0;
        }
        if (closed) Store.closeTicket(c);
        else Store.keepTicketOpen(c);
        return 1;
    }


    static int archiveRestore(String name) {
        Models.Client c = Store.restore(name);
        if (c == null) { Fmt.err("No archived client '" + name + "'."); return 0; }
        Fmt.ok("Restored " + c.name + " " + c.done + "/" + c.total);
        return 1;
    }



    static int export() {
        try {
            Path f = Store.exportCsv();
            Fmt.ok("Exported to " + f);
            return 1;
        } catch (IOException e) {
            Fmt.err("Export failed: " + e.getMessage());
            return 0;
        }
    }

    static int serverRemove(String name) {
        String k = Store.serverKey(name, false);
        if (k == null) { Fmt.err("No such server."); return 0; }
        Store.save.servers.remove(k); Store.changed();
        Fmt.ok("Removed " + k + ". Clients on it will have no rate until reassigned.");
        return 1;
    }

    private static int rateSet(String server, String type, String price) {
        long p;
        try { p = Fmt.parseCoins(price); } catch (NumberFormatException e) { Fmt.err("Bad price: " + price); return 0; }
        String k = Store.serverKey(server, true);
        Models.RateProfile prof = Store.save.servers.get(k);
        prof.prices.keySet().removeIf(t -> t.equalsIgnoreCase(type));
        prof.prices.put(type, p);
        Store.changed();
        Fmt.ok(k + ": " + type + " = " + Fmt.coins(p) + "/run");
        String what = Store.describeKey(type);
        if (what != null) Fmt.info("Used for: " + what);
        else Fmt.warn("The mod does not recognise '" + type + "', so no client will use it. Examples: M5 S, F7 S bulk5, t4, eman4 bruiser, blaze3, ashfang, miniboss.");
        return 1;
    }

    /** /carry rate set <server>: creates the server if new and opens the guided rate screen. */
    private static int rateScreen(String server) {
        String k = server == null ? null : Store.serverKey(server, true);
        if (k != null) Store.changed();
        CarryTrackerClient.openRatesNextTick(k);
        return 1;
    }




    static int rateImport() {
        try {
            int n = Store.importRates();
            if (n < 0) { Fmt.err("Put rates.txt in " + Store.dir() + " first."); return 0; }
            Fmt.ok("Imported " + n + " rates. Check them with /carry rate list.");
            if (!Store.lastUnknown.isEmpty()) Fmt.warn("Not recognised, no client will use: " + String.join(", ", Store.lastUnknown));
            return 1;
        } catch (IOException e) {
            Fmt.err("Import failed: " + e.getMessage());
            return 0;
        }
    }





}
