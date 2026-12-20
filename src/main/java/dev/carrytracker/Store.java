package dev.carrytracker;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;

/** All state, persistence and business logic. */
final class Store {
    private Store() {}

    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    static final long SESSION_START = System.currentTimeMillis();
    static Models.Save save = new Models.Save();
    static int version = 0;

    static final class Stat { long runs; long coins; }

    // ---------------------------------------------------------------- persistence

    static Path dir() { return FabricLoader.getInstance().getConfigDir().resolve("carrytracker"); }

    static void load() {
        try {
            Files.createDirectories(dir());
            Path f = dir().resolve("data.json");
            if (Files.exists(f)) {
                String json = Files.readString(f);
                try {
                    Models.Save s = GSON.fromJson(json, Models.Save.class);
                    if (s != null) save = s;
                } catch (Exception parse) {
                    Path bak = dir().resolve("data.json.broken-" + System.currentTimeMillis());
                    Files.copy(f, bak, StandardCopyOption.REPLACE_EXISTING);
                    CarryTrackerClient.LOG.error("data.json is corrupt, backed up to {}", bak, parse);
                }
            }
        } catch (Exception e) {
            CarryTrackerClient.LOG.error("Could not load carry data", e);
        }
        normalize();
        persist();
        if (!hookAdded) {
            hookAdded = true;
            Runtime.getRuntime().addShutdownHook(new Thread(Store::flushNow, "carrytracker-save"));
        }
    }

    private static void normalize() {
        if (save.config == null) save.config = new Models.Config();
        if (save.servers == null) save.servers = new LinkedHashMap<>();
        if (save.clients == null) save.clients = new ArrayList<>();
        if (save.history == null) save.history = new ArrayList<>();
        if (save.rules == null) save.rules = new ArrayList<>();
        if (save.pending == null) save.pending = new ArrayList<>();
        if (save.archive == null) save.archive = new ArrayList<>();
        if (save.active == null) save.active = "";
        if (save.servers.isEmpty()) save.servers.put("Default", new Models.RateProfile());
        // Old versions had a dungeon-end rule that is now replaced by the dungeon result check.
        // Same for the old guessed payment rules: real trades are now read by the trade check in ChatDetector.
        save.rules.removeIf(r -> "dungeon-end".equals(r.name) || "payment-1".equals(r.name) || "payment-2".equals(r.name)
                || "slayer-end".equals(r.name)); // replaced by the "LOOT SHARE ... assisting <client>" check
        for (Models.Client c : save.clients) if (c.minScore == null) c.minScore = "";
        if (save.rules.isEmpty()) {
            // Dungeons are handled in ChatDetector. These are best guesses.
            save.rules.add(new Models.Rule("kuudra-end", "^KUUDRA DOWN!$", "kuudra", 15000));
            // Trade payments are handled in ChatDetector (two-line "Trade completed with ..." format).
        }
    }

    private static final java.util.concurrent.ExecutorService IO = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "carrytracker-save");
        t.setDaemon(true);
        return t;
    });

    /** Writes the file on a background thread so saving never makes the game stutter. */
    static void persist() {
        final String json = GSON.toJson(save);   // snapshot on the game thread, then write elsewhere
        dirty = false;
        lastWrite = System.currentTimeMillis();
        IO.execute(() -> write(json));
    }

    private static synchronized void write(String json) {
        try {
            Files.createDirectories(dir());
            Path tmp = dir().resolve("data.json.tmp");
            Files.writeString(tmp, json);
            Files.move(tmp, dir().resolve("data.json"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            dirty = true;
            CarryTrackerClient.LOG.error("Could not save carry data", e);
        }
    }

    private static boolean dirty = false;
    private static long lastWrite = 0;
    private static boolean hookAdded = false;

    /** Marks data as changed; it is written at most about once every 1.5 s (and on exit). */
    static void changed() { version++; dirty = true; }

    /** Called every tick: writes pending changes if the last write was a moment ago. */
    static void flushIfDue() {
        long now = System.currentTimeMillis();
        if (now - lastExpire > 1000) { lastExpire = now; expirePayments(now); }
        if (dirty && now - lastWrite > 3000) persist();
    }

    // ---------------------------------------------------------------- unanswered payments

    private static final long ANSWER_MS = 90_000;   // time to answer "is this a client?" before it goes to the payment archive
    private static long lastExpire = 0;

    private static void expirePayments(long now) {
        if (save.pending.isEmpty()) return;
        int moved = 0;
        String who = "";
        for (Models.Pending p : save.pending) {
            if (!p.old && now - p.time > ANSWER_MS) { p.old = true; moved++; who = p.player; }
        }
        if (moved == 0) return;
        changed();
        Fmt.info(moved == 1 ? "No answer: the payment from " + who + " moved to the payment archive (GUI > Payments > Old)."
                : moved + " unanswered payments moved to the payment archive (GUI > Payments > Old).");
    }

    static int waitingPayments() {
        int n = 0;
        for (Models.Pending p : save.pending) if (!p.old) n++;
        return n;
    }

    /** "No, not a client": forget the waiting payments of this player. */
    static boolean notClient(String name) {
        boolean any = save.pending.removeIf(p -> !p.old && p.player.equalsIgnoreCase(name));
        if (any) changed();
        return any;
    }

    static void clearOldPayments() {
        if (save.pending.removeIf(p -> p.old)) changed();
    }

    static void clearArchive() {
        if (!save.archive.isEmpty()) { save.archive.clear(); changed(); }
    }

    static void flushNow() {
        if (!dirty) return;
        String json = GSON.toJson(save);
        dirty = false;
        write(json);   // on exit: write right now, on this thread
    }

    /** Which categories (dungeon, slayer, kuudra, miniboss) have a client with runs left, so unused watchers can sleep. */
    static boolean hasOpen(String... cats) {
        for (Models.Client c : save.clients) {
            if (c.remaining() <= 0) continue;
            String cat = categoryOf(c.type);
            for (String k : cats) if (k.equals(cat)) return true;
        }
        return false;
    }

    /**
     * With several matching clients, keeps only those whose player is in view (in the dungeon/fight with you).
     * If none are in view, or all are, nothing is filtered, so a client is never skipped by mistake.
     */
    static List<Models.Client> presentOnly(List<Models.Client> hit) {
        if (!save.config.onlyPresent || hit.size() < 2) return hit;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.level == null) return hit;
        java.util.Set<String> names = new java.util.HashSet<>();
        for (net.minecraft.world.entity.player.Player p : mc.level.players()) {
            names.add(p.getName().getString().toLowerCase(Locale.ROOT));
        }
        List<Models.Client> here = new ArrayList<>();
        List<String> away = new ArrayList<>();
        for (Models.Client c : hit) {
            if (names.contains(c.name.toLowerCase(Locale.ROOT))) here.add(c); else away.add(c.name);
        }
        if (here.isEmpty() || away.isEmpty()) return hit;
        Fmt.info("Not counted (not nearby): " + String.join(", ", away) + ". Use /carry select + inc if they were there.");
        return here;
    }

    // ---------------------------------------------------------------- lookups

    static Models.Client find(String name) {
        for (Models.Client c : save.clients) if (c.name.equalsIgnoreCase(name)) return c;
        return null;
    }

    static Models.Client byId(String id) {
        for (Models.Client c : save.clients) if (c.id.equals(id)) return c;
        return null;
    }

    static Models.Client active() { return save.active.isEmpty() ? null : find(save.active); }

    static String serverKey(String name, boolean create) {
        for (String k : save.servers.keySet()) if (k.equalsIgnoreCase(name)) return k;
        if (create) { save.servers.put(name, new Models.RateProfile()); return name; }
        return null;
    }

    static Long rateOf(String server, String type) {
        String k = serverKey(server, false);
        if (k == null) return null;
        for (Map.Entry<String, Long> e : save.servers.get(k).prices.entrySet())
            if (e.getKey().equalsIgnoreCase(type)) return e.getValue();
        return null;
    }

    // ---- rate keys look like: "F7", "F7 bulk5", "F7 S", "F7 S bulk5", "M7 S+ bulk5"
    //      floor [+ grade] [+ "bulkN" = price when the order has N or more runs]
    private static final java.util.regex.Pattern RATE_KEY =
            java.util.regex.Pattern.compile("^(.+?)(?:\\s+bulk\\s*(\\d{1,4}))?$", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern TYPE_GRADE =
            java.util.regex.Pattern.compile("^\\s*[fFmM][0-7](?!\\d)\\s+(S\\+|[SsAaBbCcDd])(?![\\w+])");

    /** Grade the client needs: explicit setting, else a grade written in the type ("M7 S+"), else none. */
    static String requiredGrade(Models.Client c) {
        if (c.minScore != null && c.minScore.equalsIgnoreCase("none")) return "";
        if (c.minScore != null && !c.minScore.isBlank()) return c.minScore.toUpperCase(Locale.ROOT);
        java.util.regex.Matcher m = TYPE_GRADE.matcher(c.type == null ? "" : c.type);
        return m.find() ? m.group(1).toUpperCase(Locale.ROOT) : "";
    }

    /** Server rate for this client if the order had `count` runs, or null if the server has none. */
    static Long rateFor(Models.Client c, int count) {
        String floor = floorOf(c.type);
        String sk = serverKey(c.server, false);
        if (sk != null) {
            String grade = requiredGrade(c);
            // dungeons: "M7 S+"; slayers, Kuudra, Crimson: the type as typed ("eman4 bruiser", "t5", "ashfang")
            int eff = Math.max(0, count - c.orderBase); // bulk counts only the current order
            for (String base : rateBases(c, floor, grade)) {
                Long best = null;
                int bestN = -1;
                for (Map.Entry<String, Long> e : save.servers.get(sk).prices.entrySet()) {
                    java.util.regex.Matcher m = RATE_KEY.matcher(e.getKey().trim());
                    if (!m.matches() || !m.group(1).trim().equalsIgnoreCase(base)) continue;
                    int n = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
                    if (eff >= n && n > bestN) { best = e.getValue(); bestN = n; }
                }
                if (best != null) return best;
            }
        }
        return rateOf(c.server, c.type); // old-style exact type match
    }

    static long priceAt(Models.Client c, int count) {
        if (c.priceOverride >= 0) return c.priceOverride;
        Long r = rateFor(c, count);
        return r == null ? 0 : r;
    }

    static long priceFor(Models.Client c) { return priceAt(c, c.total); }

    /**
     * Call after runs were added to a client's order. If that crossed a bulk threshold, the earlier runs of the
     * same order drop to the bulk price too, and the difference is a refund you owe (owed goes negative).
     */
    static void reprice(Models.Client c, int oldTotal) {
        if (c.priceOverride >= 0) return;
        long before = priceAt(c, oldTotal);
        long after = priceAt(c, c.total);
        if (before <= 0 || after <= 0 || after >= before) return;
        int seen = 0;
        int n = 0;
        long refund = 0;
        for (Models.RunEntry e : save.history) {
            if (!e.clientId.equals(c.id)) continue;
            if (seen++ < c.orderBase) continue; // runs from earlier orders keep their price
            if (e.price > after) { refund += e.price - after; e.price = after; n++; }
        }
        if (n > 0) {
            Fmt.rich(ChatFormatting.AQUA, c.name, ChatFormatting.GRAY, " bulk price " + Fmt.coins(after) + "/run, ",
                    ChatFormatting.RED, "REFUND DUE " + Fmt.coins(refund));
        }
    }

    /** Reads config/carrytracker/rates.txt: [server] sections and "key = price" lines. -1 if the file is missing. */
    static final List<String> lastUnknown = new ArrayList<>();

    static int importRates() throws IOException {
        lastUnknown.clear();
        Path f = dir().resolve("rates.txt");
        if (!Files.exists(f)) return -1;
        int n = 0;
        String server = null;
        for (String raw : Files.readAllLines(f)) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.startsWith("[") && line.endsWith("]")) {
                server = serverKey(line.substring(1, line.length() - 1).strip(), true);
                continue;
            }
            int eq = line.lastIndexOf('=');
            if (server == null || eq < 0) continue;
            String key = line.substring(0, eq).strip();
            try {
                long p = Fmt.parseCoins(line.substring(eq + 1));
                Models.RateProfile prof = save.servers.get(server);
                prof.prices.keySet().removeIf(t -> t.equalsIgnoreCase(key));
                prof.prices.put(key, p);
                n++;
                if (describeKey(key) == null) lastUnknown.add(key);
            } catch (NumberFormatException e) {
                CarryTrackerClient.LOG.warn("Bad rate line skipped: {}", line);
            }
        }
        changed();
        return n;
    }

    static final List<String> GRADES = List.of("D", "C", "B", "A", "S", "S+");
    private static final java.util.regex.Pattern FLOOR_TYPE =
            java.util.regex.Pattern.compile("^\\s*([fFmM])([0-7])(?!\\d)");

    /** "M1- >5" -> "M1", "f7" -> "F7", anything not starting with a floor -> null. */
    static String floorOf(String type) {
        java.util.regex.Matcher m = FLOOR_TYPE.matcher(type == null ? "" : type);
        return m.find() ? m.group(1).toUpperCase(Locale.ROOT) + m.group(2) : null;
    }

    /** Normalises user input to a grade, "" for none, or null if invalid. */
    static String parseGrade(String s) {
        String t = s.trim().toUpperCase(Locale.ROOT);
        if (t.equals("NONE") || t.equals("OFF") || t.isEmpty()) return "none";
        return GRADES.contains(t) ? t : null;
    }

    static boolean gradeOk(String got, String need) {
        if (need == null || need.isBlank()) return true;
        int n = GRADES.indexOf(need.toUpperCase(Locale.ROOT));
        if (n < 0) return true;
        int g = got == null ? -1 : GRADES.indexOf(got.toUpperCase(Locale.ROOT));
        return g >= n;
    }

    static String reqLabel(Models.Client c) {
        String g = requiredGrade(c);
        return g.isEmpty() ? "" : " [" + g + "+]";
    }

    /** Crimson Isle mini bosses: "bladesoul", "duke", "mage", "ashfang", "magma" -> the name shown in chat, else null. */
    static String bossKey(String type) {
        String t = type == null ? "" : type.toLowerCase(Locale.ROOT);
        if (t.startsWith("miniboss") || t.startsWith("mini boss")) return "miniboss";
        if (t.contains("blade")) return "bladesoul";
        if (t.contains("duke") || t.contains("barbarian")) return "barbarian duke x";
        if (t.contains("mage") || t.contains("outlaw")) return "mage outlaw";
        if (t.contains("ashfang") || t.matches(".*\\bash\\b.*")) return "ashfang";
        if (t.contains("magma")) return "magma boss";
        return null;
    }

    /** A mini boss died: counts +1 for every client carrying that boss who has runs left. */
    static int countBoss(String key) {
        List<Models.Client> hit = new ArrayList<>();
        for (Models.Client c : save.clients) {
            if (c.remaining() <= 0) continue;
            String own = bossKey(c.type);
            // a "miniboss" order covers Bladesoul, Barbarian Duke X and Mage Outlaw
            boolean mini = "miniboss".equals(own) && !key.equals("ashfang") && !key.equals("magma boss");
            if (key.equals(own) || mini) hit.add(c);
        }
        hit = presentOnly(hit);
        for (Models.Client c : hit) runDone(c, 1, "auto");
        return hit.size();
    }


    // ---- Kuudra tiers: t1..t5 or Basic/Hot/Burning/Fiery/Infernal
    private static final List<String> KUUDRA_NAMES = List.of("basic", "hot", "burning", "fiery", "infernal");

    /** Kuudra tier 1-5 a type means ("t4", "fiery", "kuudra 4"), or 0 if it is not a Kuudra type. */
    private static final java.util.regex.Pattern KUUDRA_NUM = java.util.regex.Pattern.compile("(?:\\bkuudra\\s*t?\\s*|\\bt\\s*)([1-5])\\b");
    private static final java.util.List<java.util.regex.Pattern> KUUDRA_WORDS = new java.util.ArrayList<>();
    static {
        for (String n : KUUDRA_NAMES) KUUDRA_WORDS.add(java.util.regex.Pattern.compile("\\b" + n + "\\b"));
    }

    static int kuudraTierOf(String type) {
        String t = type == null ? "" : type.toLowerCase(Locale.ROOT).trim();
        java.util.regex.Matcher m = KUUDRA_NUM.matcher(t);
        if (m.find()) return Integer.parseInt(m.group(1));
        for (int i = 0; i < KUUDRA_WORDS.size(); i++) if (KUUDRA_WORDS.get(i).matcher(t).find()) return i + 1;
        return 0;
    }

    /** "kuudra" alone (no tier) counts every Kuudra run. */
    static boolean anyKuudra(String type) {
        return type != null && type.toLowerCase(Locale.ROOT).trim().equals("kuudra");
    }

    /** Names a client's type can be priced under, best match first ("duke" also falls back to "miniboss"). */
    private static List<String> rateBases(Models.Client c, String floor, String grade) {
        List<String> out = new ArrayList<>();
        if (floor != null) {
            out.add(floor + (grade.isEmpty() ? "" : " " + grade));
            return out;
        }
        String typed = c.type == null ? "" : c.type.trim().replaceAll("\\s+", " ");
        out.add(typed);
        int kt = kuudraTierOf(typed);
        if (kt > 0) out.add("t" + kt);
        String boss = bossKey(typed);
        if (boss != null) {
            out.add(boss);
            if (!boss.equals("ashfang") && !boss.equals("magma boss")) out.add("miniboss"); // Maniacs sells the three as one price
            if (boss.equals("magma boss")) out.add("magma");
        }
        return out;
    }

    /** Plain-words reading of a rate key, or null when the mod would never match it to any client type. */
    static String describeKey(String key) {
        java.util.regex.Matcher m = RATE_KEY.matcher(key.trim());
        if (!m.matches()) return null;
        String base = m.group(1).trim();
        String bulk = m.group(2) == null ? "" : ", when the order has " + m.group(2) + "+ runs";
        String floor = floorOf(base);
        if (floor != null) {
            java.util.regex.Matcher g = TYPE_GRADE.matcher(base);
            String grade = g.find() ? g.group(1).toUpperCase(Locale.ROOT) : "";
            return (floor.startsWith("M") ? "Master Mode floor " : "Floor ") + floor.charAt(1)
                    + (grade.isEmpty() ? ", completion only" : ", score " + grade + " or better") + bulk;
        }
        int kt = kuudraTierOf(base);
        if (kt > 0) return "Kuudra " + KUUDRA_NAMES.get(kt - 1) + " (T" + kt + ")" + bulk;
        String boss = bossKey(base);
        if (boss != null) return "Crimson Isle: " + boss + bulk;
        String fam = SlayerWatch.familyOf(base);
        if (fam != null) {
            int t = SlayerWatch.tierOf(base);
            return fam + (t > 0 ? " tier " + t : " (any tier)") + bulk;
        }
        return null;
    }

    /** Kuudra finished at `tier` (0 = unknown): counts +1 for every Kuudra client on that tier with runs left. */
    static int countKuudra(int tier) {
        List<Models.Client> hit = new ArrayList<>();
        for (Models.Client c : save.clients) {
            int t = kuudraTierOf(c.type);
            if (c.remaining() > 0 && ((t > 0 && t == tier) || anyKuudra(c.type))) hit.add(c);
        }
        hit = presentOnly(hit);
        for (Models.Client c : hit) runDone(c, 1, "auto");
        offerSwitch(hit, "kuudra", "t" + tier);
        return hit.size();
    }

    private static final java.util.Map<String, String> CAT_CACHE = new java.util.HashMap<>();
    private static final java.util.regex.Pattern SLAYER_TYPE = java.util.regex.Pattern.compile(
            "(rev|revenant|zombie|tara|tarantula|spider|sven|wolf|eman|enderman|voidgloom|blaze|inferno|vamp|vampire|riftstalker)\\s*-?\\d*(\\s+.*)?");

    /** dungeon / miniboss / kuudra / slayer / custom. Remembered per type text, because it runs very often. */
    static String categoryOf(String type) {
        String key = type == null ? "" : type;
        String hit = CAT_CACHE.get(key);
        if (hit != null) return hit;
        String v = computeCategory(key);
        if (CAT_CACHE.size() > 500) CAT_CACHE.clear();
        CAT_CACHE.put(key, v);
        return v;
    }

    private static String computeCategory(String type) {
        String t = type.toLowerCase(Locale.ROOT).trim();
        if (floorOf(type) != null) return "dungeon";
        if (bossKey(type) != null) return "miniboss";
        if (kuudraTierOf(type) > 0 || anyKuudra(type)) return "kuudra";
        if (SLAYER_TYPE.matcher(t).matches()) return "slayer";
        return "custom";
    }

    static long earned(Models.Client c) {
        long sum = 0;
        for (Models.RunEntry e : save.history) if (e.clientId.equals(c.id)) sum += e.price;
        return sum;
    }

    static long owed(Models.Client c) { return earned(c) - c.paid; }

    /** "owed 900K", or "REFUND DUE 200K" when you were paid more than the runs are now worth. */
    static String owedLabel(Models.Client c) {
        long o = owed(c);
        return o < 0 ? "REFUND DUE " + Fmt.coins(-o) : "owed " + Fmt.coins(o);
    }

    // ---------------------------------------------------------------- runs

    static void runDone(Models.Client c, int n, String source) {
        long price = priceFor(c);
        long now = System.currentTimeMillis();
        for (int i = 0; i < n; i++) {
            Models.RunEntry e = new Models.RunEntry();
            e.time = now; e.clientId = c.id; e.client = c.name; e.server = c.server;
            e.type = c.type; e.price = price; e.source = source;
            save.history.add(e);
        }
        c.done += n;
        changed();

        if (save.config.chatFeedback) {
            Fmt.rich(ChatFormatting.AQUA, c.name, ChatFormatting.GRAY, " " + c.type + " ",
                    ChatFormatting.GREEN, c.done + "/" + c.total,
                    ChatFormatting.GOLD, price > 0 ? "  +" + Fmt.coins(price * n) : "");
        }
        if (price == 0) Fmt.warn("No rate for " + c.type + " on " + c.server
                + ". Use /carry rate set \"" + c.server + "\" " + c.type + " <price>");
        if (c.done > c.total) Fmt.warn(c.name + " is over their ordered amount (" + c.done + "/" + c.total + ").");
        if (save.config.announceParty) CarryTrackerClient.queueParty(template(c));

        if (c.done >= c.total) {
            Models.Client a = active();
            if (a != null && a.id.equals(c.id) && save.config.autoAdvance) advance(false);
            if (save.config.autoRemoveFinished) Fmt.askTicket(c);
        }
    }

    // ---- several clients on the same floor: one run counts for all of them, each with its own counter
    static final List<String> lastGroup = new ArrayList<>();
    static long lastGroupTime = 0;
    static int lastUndoCount = 0;

    /** Counts one finished run on `floor` for every client with runs left whose minimum score was reached. */
    static int countDungeonRun(String floor, String grade, String source) {
        List<Models.Client> hit = new ArrayList<>();
        for (Models.Client c : save.clients) {
            if (c.remaining() <= 0) continue;
            String f = floorOf(c.type);
            if (f == null || !f.equalsIgnoreCase(floor)) continue;
            if (!gradeOk(grade, requiredGrade(c))) continue;
            hit.add(c);
        }
        hit = presentOnly(hit);
        lastGroup.clear();
        for (Models.Client c : hit) lastGroup.add(c.id);
        lastGroupTime = System.currentTimeMillis();
        for (Models.Client c : hit) runDone(c, 1, source);
        offerSwitch(hit, "dungeon", floor);
        return hit.size();
    }

    /**
     * A client with runs left who is standing here but bought another floor/tier ("M1" while the run was M2) gets a
     * clickable "switch" offer instead of being silently skipped.
     */
    static void offerSwitch(List<Models.Client> counted, String category, String newType) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        java.util.Set<String> near = new java.util.HashSet<>();
        for (net.minecraft.world.entity.player.Player p : mc.level.players()) near.add(p.getName().getString().toLowerCase(Locale.ROOT));
        for (Models.Client c : save.clients) {
            if (c.remaining() <= 0 || counted.contains(c) || !near.contains(c.name.toLowerCase(Locale.ROOT))) continue;
            if (!categoryOf(c.type).equals(category) || c.type.equalsIgnoreCase(newType)) continue;
            if (category.equals("dungeon") && floorOf(c.type) != null && floorOf(c.type).equalsIgnoreCase(newType)) continue;
            Fmt.askSwitch(c, newType);
        }
    }

    /** Manual key press: counts for everyone on the active client's floor, or just the client if it is not a dungeon. */
    static void keyRun(Models.Client c) {
        String floor = floorOf(c.type);
        int n = floor == null ? 0 : countDungeonRun(floor, requiredGrade(c), "key");
        if (n == 0) runDone(c, 1, "key");
    }

    /**
     * Same ticket, different floor: a client who bought M1 now wants M2. Runs already done keep their M1 price.
     * Unused M1 runs turn into credit (at the M1 price) that buys M2 runs. Bulk counting for M2 starts fresh.
     */
    static void switchOrder(Models.Client c, String newType, int count) {
        String oldType = c.type;
        int unused = c.remaining();
        long credit = unused * priceFor(c);
        if (unused > 0) { c.credit += credit; c.total = c.done; }
        c.type = newType;
        c.orderBase = c.done;
        c.total = c.done + count;
        c.minScore = "";
        c.waiting = false;
        Models.Client a = active();
        if (a == null || a.remaining() == 0) save.active = c.name;
        changed();
        Fmt.rich(ChatFormatting.AQUA, c.name, ChatFormatting.GRAY, " " + oldType + " -> ",
                ChatFormatting.GOLD, newType,
                ChatFormatting.GRAY, unused > 0 ? ", " + unused + " unused " + oldType + " = " + Fmt.coins(credit) + " credit" : "");
        if (count == 0 && c.credit > 0 && priceAt(c, 1_000_000) > 0) applyPayment(c, 0); // credit buys new-floor runs
    }

    /** Moves a client out of the list; history stays and the client can be restored. */
    static void archiveClient(Models.Client c) {
        save.clients.remove(c);
        save.archive.add(c);
        if (save.active.equalsIgnoreCase(c.name)) save.active = "";
        changed();
    }

    /** Ticket closed: the order ends completely. If the client returns, it is a fresh order at normal prices. */
    static void closeTicket(Models.Client c) {
        int unused = c.remaining();
        c.orderBase = c.total;
        c.waiting = false;
        if (save.clients.contains(c)) archiveClient(c);
        else changed();
        Fmt.rich(ChatFormatting.GREEN, "Closed ", ChatFormatting.AQUA, c.name,
                ChatFormatting.GRAY, " " + owedLabel(c) + (unused > 0 ? ", " + unused + " unused run(s)" : ""));
    }

    /** Ticket still open: the client stays on the list, so more runs now count as the same order (bulk repricing). */
    static void keepTicketOpen(Models.Client c) {
        c.waiting = true;
        changed();
        Fmt.rich(ChatFormatting.AQUA, c.name, ChatFormatting.GRAY, " kept open. More runs now = bulk price. ",
                ChatFormatting.DARK_GRAY, "/carry ticket closed " + c.name);
    }

    static Models.Client findArchived(String name) {
        for (int i = save.archive.size() - 1; i >= 0; i--) { // newest first
            Models.Client c = save.archive.get(i);
            if (c.name.equalsIgnoreCase(name)) return c;
        }
        return null;
    }

    static Models.Client restore(String name) {
        Models.Client c = findArchived(name);
        if (c == null) return null;
        save.archive.remove(c);
        save.clients.add(c);
        changed();
        return c;
    }

    static int removeLast(Models.Client c, int n) {
        int removed = 0;
        for (int i = save.history.size() - 1; i >= 0 && removed < n; i--) {
            if (save.history.get(i).clientId.equals(c.id)) { save.history.remove(i); removed++; }
        }
        c.done = Math.max(0, c.done - removed);
        changed();
        return removed;
    }

    static Models.RunEntry undoLast() {
        if (save.history.isEmpty()) return null;
        Models.RunEntry e = save.history.remove(save.history.size() - 1);
        Models.Client c = byId(e.clientId);
        if (c != null) c.done = Math.max(0, c.done - 1);
        lastUndoCount = 1;
        // if that run was counted for several clients at once, undo the others from the same run too
        if (lastGroup.contains(e.clientId) && Math.abs(e.time - lastGroupTime) < 5_000) {
            for (String id : new ArrayList<>(lastGroup)) {
                if (id.equals(e.clientId)) continue;
                for (int i = save.history.size() - 1; i >= 0; i--) {
                    Models.RunEntry o = save.history.get(i);
                    if (o.clientId.equals(id) && Math.abs(o.time - e.time) < 5_000) {
                        save.history.remove(i);
                        Models.Client oc = byId(id);
                        if (oc != null) oc.done = Math.max(0, oc.done - 1);
                        lastUndoCount++;
                        break;
                    }
                }
            }
        }
        lastGroup.clear();
        changed();
        return e;
    }

    static void advance(boolean manual) {
        List<Models.Client> list = save.clients;
        if (list.isEmpty()) return;
        Models.Client cur = active();
        int start = cur == null ? -1 : list.indexOf(cur);
        for (int i = 1; i <= list.size(); i++) {
            Models.Client cand = list.get(((start + i) % list.size() + list.size()) % list.size());
            if (cand != cur && cand.remaining() > 0) {
                save.active = cand.name;
                changed();
                Fmt.info("Now carrying: " + cand.name + " (" + cand.server + ") " + cand.type
                        + " " + cand.done + "/" + cand.total);
                return;
            }
        }
        if (manual) {
            Fmt.warn("No other client has runs left.");
        } else {
            save.active = "";
            changed();
            Fmt.info("Queue is empty.");
        }
    }

    static String template(Models.Client c) {
        return save.config.announceTemplate
                .replace("{name}", c.name).replace("{done}", String.valueOf(c.done))
                .replace("{total}", String.valueOf(c.total)).replace("{left}", String.valueOf(c.remaining()))
                .replace("{type}", c.type).replace("{server}", c.server);
    }

    // ---------------------------------------------------------------- payments

    /** You traded coins TO a player. If that client is owed a refund, record it so the refund gets settled. */
    static void refundSent(String player, long amount) {
        Models.Client target = null;
        for (Models.Client c : save.clients) {
            if (c.name.equalsIgnoreCase(player) && owed(c) < 0) { target = c; break; }
        }
        if (target == null) {
            for (int i = save.archive.size() - 1; i >= 0 && target == null; i--) { // newest closed ticket first
                Models.Client c = save.archive.get(i);
                if (c.name.equalsIgnoreCase(player) && owed(c) < 0) target = c;
            }
        }
        if (target == null) {
            if (find(player) != null || findArchived(player) != null) {
                Fmt.info("You paid " + player + " " + Fmt.coins(amount)
                        + ", but they are not owed a refund, so it was not recorded.");
            }
            return;
        }
        long due = -owed(target);
        long applied = Math.min(due, amount);
        target.paid -= applied;
        changed();
        long left = due - applied;
        Fmt.rich(ChatFormatting.GREEN, "Refund ", ChatFormatting.AQUA, target.name,
                ChatFormatting.GRAY, " " + Fmt.coins(applied) + (left > 0 ? ", still due " + Fmt.coins(left) : ", settled"));
        if (amount > applied) {
            Fmt.warn("You sent " + Fmt.coins(amount - applied) + " more than the refund; that part was not recorded.");
        }
    }

    /** Called when chat shows a coin payment from a player. */
    static void payment(String player, long amount) {
        Models.Client c = find(player);
        if (c == null) c = findArchived(player);
        if (c == null) {
            addPending(player, amount);
            Fmt.prompt(player + " paid " + Fmt.coins(amount) + ". Is this a client payment?",
                    "[Yes, assign]", "/carry gui payments", "[No]", "/carry notclient " + player);
            return;
        }
        if (c.remaining() <= 0 && c.total > 0) {
            // Their last order is finished and they paid again: same floor again, or pick a new one in the GUI?
            addPending(player, amount);
            Fmt.prompt(c.name + " paid " + Fmt.coins(amount) + " again. Same order (" + c.type + ") again?",
                    "[Yes, same]", "/carry again " + c.name, "[No, change in GUI]", "/carry gui payments");
            return;
        }
        if (find(player) == null) { c = restore(player); Fmt.info(c.name + " is a returning client, restored from the archive."); }
        applyPayment(c, amount);
    }

    private static void addPending(String player, long amount) {
        Models.Pending p = new Models.Pending();
        p.player = player; p.amount = amount;
        save.pending.add(p);
        changed();
    }

    /** "Yes, same": the waiting payments of this player buy more runs of their current order. */
    static boolean again(String name) {
        List<Models.Pending> mine = new ArrayList<>();
        for (Models.Pending p : save.pending) if (p.player.equalsIgnoreCase(name)) mine.add(p);
        if (mine.isEmpty()) return false;
        Models.Client c = find(name);
        if (c == null) c = restore(name);
        if (c == null) return false;
        save.pending.removeAll(mine);
        c.waiting = false;
        for (Models.Pending p : mine) applyPayment(c, p.amount);
        return true;
    }

    /** Turns coins into ordered runs using the client's rate (leftover coins are kept as credit). */
    static void applyPayment(Models.Client c, long amount) {
        c.paid += amount;
        long cheapest = priceAt(c, 1_000_000); // lowest (bulk) price this client could get
        if (cheapest <= 0) {
            changed();
            Fmt.warn("Recorded " + Fmt.coins(amount) + " from " + c.name + " but there is no rate for "
                    + c.type + (requiredGrade(c).isEmpty() ? "" : " " + requiredGrade(c))
                    + " on " + c.server + ", so no runs were added.");
            return;
        }
        long pool = amount + c.credit;
        int runs = 0;
        long price = cheapest;
        int maxRuns = (int) Math.min(100_000L, pool / cheapest);
        for (int r = maxRuns; r >= 1; r--) {
            long u = priceAt(c, c.total + r); // bulk price applies once the order reaches the bulk size
            if (u > 0 && (long) r * u <= pool) { runs = r; price = u; break; }
        }
        c.credit = pool - (long) runs * price;
        int oldTotal = c.total;
        c.total += runs;
        reprice(c, oldTotal);
        if (runs > 0) c.waiting = false;
        Models.Client a = active();
        if (runs > 0 && (a == null || a.remaining() == 0)) save.active = c.name;
        changed();
        Fmt.rich(ChatFormatting.AQUA, c.name, ChatFormatting.GOLD, " paid " + Fmt.coins(amount),
                ChatFormatting.GRAY, " -> +" + runs + " " + c.type + " @" + Fmt.coins(price) + "  ",
                ChatFormatting.GREEN, c.done + "/" + c.total,
                ChatFormatting.GRAY, c.credit > 0 ? "  credit " + Fmt.coins(c.credit) : "");
    }

    /** Create a client from pending payments of that player. */
    static Models.Client assign(String player, String server, String type) {
        List<Models.Pending> mine = new ArrayList<>();
        for (Models.Pending p : save.pending) if (p.player.equalsIgnoreCase(player)) mine.add(p);
        if (mine.isEmpty()) return null;
        Models.Client c = find(player);
        if (c == null) c = restore(player);
        save.pending.removeAll(mine);
        if (c != null) {
            // returning client: new floor on the same ticket
            c.server = serverKey(server, true);
            switchOrder(c, type, 0);
            for (Models.Pending p : mine) applyPayment(c, p.amount);
            return c;
        }
        c = new Models.Client();
        c.name = mine.get(0).player;
        c.server = serverKey(server, true);
        c.type = type;
        save.clients.add(c);
        for (Models.Pending p : mine) applyPayment(c, p.amount);
        return c;
    }

    // ---------------------------------------------------------------- stats

    static Map<String, Stat> statsSince(long since) {
        Map<String, Stat> out = new LinkedHashMap<>();
        for (Models.RunEntry e : save.history) {
            if (e.time < since) continue;
            Stat s = out.computeIfAbsent(e.server, k -> new Stat());
            s.runs++; s.coins += e.price;
        }
        return out;
    }

    static long startOfToday() {
        return LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    private static int cacheVersion = -1;
    private static long cacheRuns, cacheCoins;

    static long[] session() {
        if (cacheVersion != version) {
            cacheRuns = 0; cacheCoins = 0;
            for (Models.RunEntry e : save.history) {
                if (e.time >= SESSION_START) { cacheRuns++; cacheCoins += e.price; }
            }
            cacheVersion = version;
        }
        return new long[] {cacheRuns, cacheCoins};
    }

    static Path exportCsv() throws IOException {
        Path out = dir().resolve("exports");
        Files.createDirectories(out);
        Path f = out.resolve("carries-" + LocalDate.now() + ".csv");
        StringBuilder sb = new StringBuilder("time,client,server,type,price,source\n");
        for (Models.RunEntry e : save.history) {
            sb.append(Instant.ofEpochMilli(e.time)).append(',').append(csv(e.client)).append(',')
              .append(csv(e.server)).append(',').append(csv(e.type)).append(',')
              .append(e.price).append(',').append(e.source).append('\n');
        }
        Files.writeString(f, sb.toString());
        return f;
    }

    private static String csv(String s) { return "\"" + s.replace("\"", "\"\"") + "\""; }
}
