package dev.carrytracker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import net.minecraft.client.Minecraft;

/** Watches game chat for dungeon results, trades, secrets and other run-complete lines. */
final class ChatDetector {
    private ChatDetector() {}

    private static final Map<String, Long> LAST_FIRED = new HashMap<>();
    private static final Map<String, Pattern> CACHE = new HashMap<>();

    /** Hypixel sometimes sends literal section-sign colour codes inside the text. */
    private static final Pattern COLOR = Pattern.compile("\\u00a7.");

    // Dungeon result screen, as seen in a real chat dump:
    //   Master Mode The Catacombs - Floor I
    //   Team Score: 167 (B)
    //   (skull) Defeated Bonzo in 01m 56s
    //   > EXTRA STATS <
    private static final Pattern FLOOR =
            Pattern.compile("^(Master Mode )?The Catacombs [-\\u2013\\u2014] Floor ([IVX]+)$");
    private static final Pattern SCORE = Pattern.compile("^Team Score: (\\d+) \\(([A-Z]\\+?)\\)");
    private static final Pattern DEFEATED = Pattern.compile("^(?:\\u2620 )?Defeated (.+?) in (\\d.*)$");
    private static final Pattern EXTRA = Pattern.compile("^> EXTRA STATS <$");
    private static final long RESULT_WINDOW_MS = 30_000;

    // Skyblocker prints this after a run, e.g. "[Skyblocker] PlayerName (Archer) found 0 secrets."
    private static final Pattern SECRETS =
            Pattern.compile("^\\[Skyblocker\\] (\\w{1,16}) \\([^)]+\\) found ([\\d,]+) secrets?");

    private static final class DungeonResult {
        String floor;
        String grade;
        int score;
        boolean defeated;
        String boss = "";
        long time;
    }

    private static DungeonResult current;

    static void onMessage(String raw) {
        String line = raw.strip();
        if (line.isEmpty()) return;
        if (!Store.save.config.autoDetect) return;

        String clean = COLOR.matcher(line).replaceAll("").strip();
        if (clean.isEmpty()) return;
        long now = System.currentTimeMillis();

        if (dungeonLine(clean, now)) return;
        if (tradeLine(clean, now)) return;
        if (secretLine(clean)) return;
        if (lootShareLine(clean, now)) return;
        if (bossLine(clean, now)) return;

        for (Models.Rule rule : Store.save.rules) {
            if (!rule.enabled) continue;
            Pattern p = pattern(rule);
            if (p == null) continue;
            Matcher m = p.matcher(clean);
            if (!m.find()) continue;

            Long last = LAST_FIRED.get(rule.name);
            if (last != null && now - last < rule.cooldownMs) continue;
            LAST_FIRED.put(rule.name, now);

            if (rule.category.equalsIgnoreCase("payment")) handlePayment(m);
            else handleRun(rule);
            return;
        }
    }

    // ------------------------------------------------------------------ slayer (loot share)
    // Carrier sees: LOOT SHARE You received loot for assisting <client>!
    private static final Pattern LOOT_SHARE = Pattern.compile(
            "^LOOT SHARE!?\\s+You received loot for assisting\\s+\"?(?:\\[[^\\]]+\\]\\s*)?(\\w{1,16})");
    private static final Map<String, Long> LOOT_LAST = new HashMap<>();

    private static final Map<String, Long> KILL_AT = new HashMap<>();

    /** The tracked boss died. Counts for the client who spawned it if family and tier match what they bought. */
    static void slayerKill(SlayerWatch.Seen s) {
        Models.Client c = Store.find(s.spawner);
        if (c == null || c.remaining() <= 0 || !Store.categoryOf(c.type).equals("slayer")) return;
        Long prev = KILL_AT.get(c.name.toLowerCase());
        if (prev != null && System.currentTimeMillis() - prev < 45_000) return;
        KILL_AT.put(c.name.toLowerCase(), System.currentTimeMillis());
        String wantFamily = SlayerWatch.familyOf(c.type);
        int wantTier = SlayerWatch.tierOf(c.type);
        boolean familyOk = wantFamily == null || wantFamily.equals(s.family);
        boolean tierOk = wantTier == 0 || s.tier == 0 || s.tier == wantTier;
        if (!familyOk || !tierOk) {
            Fmt.warn(c.name + "'s boss was " + s.family + (s.tier > 0 ? " T" + s.tier : "") + ", but they bought " + c.type
                    + ". Not counted. (/carry inc counts it anyway)");
            return;
        }
        Store.runDone(c, 1, "auto");
    }

    private static boolean lootShareLine(String line, long now) {
        Matcher m = LOOT_SHARE.matcher(line);
        if (!m.find()) return false;
        String player = m.group(1);
        Long killed = KILL_AT.get(player.toLowerCase());
        if (killed != null && now - killed < 90_000) return true; // the boss death was already handled
        Long last = LOOT_LAST.get(player.toLowerCase());
        if (last != null && now - last < 15_000) return true;
        LOOT_LAST.put(player.toLowerCase(), now);
        Models.Client c = Store.find(player);
        if (c == null) return true; // not one of your clients: ignore silently
        if (c.remaining() <= 0 || !Store.categoryOf(c.type).equals("slayer")) return true;   // not a slayer carry: stay quiet
        // Check the boss and tier the client bought against the nameplate we saw for their boss.
        String wantFamily = SlayerWatch.familyOf(c.type);
        int wantTier = SlayerWatch.tierOf(c.type);
        // Bosses whose spawner is this client come first; check family and tier against what they bought.
        List<SlayerWatch.Seen> recent = SlayerWatch.tracksFor(player);
        if (!recent.isEmpty()) {
            boolean ok = false;
            for (SlayerWatch.Seen s : recent) {
                boolean familyOk = wantFamily == null || wantFamily.equals(s.family);
                boolean tierOk = wantTier == 0 || s.tier == 0 || s.tier == wantTier;
                if (familyOk && tierOk) { ok = true; break; }
            }
            if (!ok) {
                SlayerWatch.Seen s = recent.get(0);
                Fmt.warn(player + "'s boss was " + s.family + " T" + s.tier + ", but they bought " + c.type
                        + ". Not counted. (/carry inc counts it anyway)");
                return true;
            }
        } else {
            // no boss of theirs seen: a normal mob assist, not a slayer kill
            Fmt.info("Loot Share for " + player + " but no slayer boss of theirs was seen. Not counted. (/carry inc counts it anyway)");
            return true;
        }
        Store.runDone(c, 1, "auto");
        return true;
    }

    // ------------------------------------------------------------------ Crimson Isle mini bosses
    // "BLADESOUL DOWN!", "BARBARIAN DUKE X DOWN!", "MAGE OUTLAW DOWN!", "ASHFANG DOWN!", "MAGMA BOSS DOWN!"
    private static final Pattern BOSS_DOWN = Pattern.compile(
            "^(BLADESOUL|BARBARIAN DUKE X|MAGE OUTLAW|ASHFANG|MAGMA BOSS) DOWN!$");
    private static final Map<String, Long> BOSS_LAST = new HashMap<>();

    private static boolean bossLine(String line, long now) {
        Matcher m = BOSS_DOWN.matcher(line);
        if (!m.find()) return false;
        String key = m.group(1).toLowerCase();
        Long last = BOSS_LAST.get(key);
        if (last != null && now - last < 10_000) return true;
        BOSS_LAST.put(key, now);
        Store.countBoss(key);   // silent when nobody is carried for it
        return true;
    }

    // ------------------------------------------------------------------ secrets

    private static boolean secretLine(String line) {
        Matcher m = SECRETS.matcher(line);
        if (!m.find()) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return true;
        if (m.group(1).equalsIgnoreCase(mc.player.getName().getString())) {
            try {
                Store.addSecrets(Integer.parseInt(m.group(2).replace(",", "")));
            } catch (NumberFormatException ignored) {
                // not a number we understand: skip it
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ trades
    // Real format (two lines):
    //   Trade completed with [MVP++] jantifa!
    //   + 6M coins          (you received)   /   - 300k coins   (you paid)
    private static final Pattern TRADE = Pattern.compile("^Trade completed with (?:\\[[^\\]]+\\] )?(\\w{1,16})!$");
    private static final Pattern TRADE_COINS = Pattern.compile("^([+-])\\s*([\\d,.]+[kKmMbB]?)\\s+coins?$");
    private static final long TRADE_WINDOW_MS = 8_000;
    private static String tradePlayer;
    private static long tradeTime;

    private static boolean tradeLine(String line, long now) {
        Matcher m = TRADE.matcher(line);
        if (m.find()) {
            tradePlayer = m.group(1);
            tradeTime = now;
            return true;
        }
        if (tradePlayer == null) return false;
        if (now - tradeTime > TRADE_WINDOW_MS) {
            tradePlayer = null;
            return false;
        }
        m = TRADE_COINS.matcher(line);
        if (!m.find()) return false;
        boolean received = m.group(1).equals("+");
        String player = tradePlayer;
        if (received) tradePlayer = null; // a "-" line (coins you paid) keeps the trade open for a "+" line
        if (!Store.save.config.autoPayments) return true;
        try {
            long amount = Fmt.parseCoins(m.group(2));
            if (amount > 0) {
                if (received) Store.payment(player, amount);   // client paid you: add runs
                else Store.refundSent(player, amount);          // you paid them: settle a refund if one is due
            }
        } catch (NumberFormatException e) {
            Fmt.err("Saw a trade with " + player + " but could not read the amount: " + m.group(2));
        }
        return true;
    }

    // ------------------------------------------------------------------ dungeons

    private static boolean dungeonLine(String line, long now) {
        Matcher m = FLOOR.matcher(line);
        if (m.find()) {
            current = new DungeonResult();
            current.floor = (m.group(1) != null ? "M" : "F") + roman(m.group(2));
            current.time = now;
            return true;
        }
        if (current == null || now - current.time > RESULT_WINDOW_MS) {
            current = null;
            return false;
        }
        m = SCORE.matcher(line);
        if (m.find()) {
            current.score = Integer.parseInt(m.group(1));
            current.grade = m.group(2);
            return true;
        }
        m = DEFEATED.matcher(line);
        if (m.find()) {
            current.defeated = true;
            current.boss = m.group(1);
            return true;
        }
        if (EXTRA.matcher(line).find()) {
            DungeonResult r = current;
            current = null;
            finishDungeon(r);
            return true;
        }
        return false;
    }

    /** One finished run counts for EVERY client on that floor whose minimum score was reached. */
    private static void finishDungeon(DungeonResult r) {
        String got = r.floor + (r.grade != null ? " " + r.grade + " (" + r.score + ")" : "");
        if (!r.defeated) {
            if (Store.hasOpen("dungeon")) Fmt.warn("Run ended without a boss kill, not counted.");
            return;
        }
        if (Store.countDungeonRun(r.floor, r.grade, "auto") > 0) return;

        // Nobody was counted: say why.
        List<String> tooLow = new ArrayList<>();
        for (Models.Client c : Store.save.clients) {
            String f = Store.floorOf(c.type);
            if (c.remaining() <= 0 || f == null || !f.equalsIgnoreCase(r.floor)) continue;
            tooLow.add(c.name + " (" + Store.requiredGrade(c) + ")");
        }
        if (tooLow.isEmpty()) {
            if (Store.hasOpen("dungeon")) Fmt.warn("Finished " + got + ", but no client with runs left bought " + r.floor + ". Not counted.");
        } else {
            Fmt.warn("Score " + (r.grade == null ? "unknown" : r.grade + " (" + r.score + ")")
                    + " is too low for " + String.join(", ", tooLow) + ". Not counted. (/carry inc counts it anyway)");
        }
    }

    private static int roman(String s) {
        int total = 0;
        int prev = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            int v = switch (s.charAt(i)) { case 'I' -> 1; case 'V' -> 5; case 'X' -> 10; default -> 0; };
            total += v < prev ? -v : v;
            prev = Math.max(prev, v);
        }
        return total;
    }

    // ------------------------------------------------------------------ other rules

    private static void handleRun(Models.Rule rule) {
        if (rule.category.equalsIgnoreCase("kuudra")) {
            // Only count when the sidebar tells us the tier. No guessing.
            if (!Store.hasOpen("kuudra")) return;   // nobody is carried for Kuudra: stay quiet
            int tier = ScoreboardReader.kuudraTier();
            if (tier == 0) {
                String seen;
                try { seen = String.join(" | ", ScoreboardReader.lines()); } catch (RuntimeException e) { seen = "(sidebar unreadable)"; }
                if (seen.length() > 220) seen = seen.substring(0, 220) + "...";
                Fmt.warn("Kuudra finished but I could not read the tier from the sidebar, so nothing was counted. /carry select <name> then /carry inc counts it.");
                Fmt.info("Sidebar I saw: " + (seen.isEmpty() ? "(empty)" : seen));
            } else if (Store.countKuudra(tier) == 0) {
                Fmt.info("Kuudra T" + tier + " finished, but no client with runs left bought T" + tier + ". Not counted.");
            }
            return;
        }
        Models.Client c = Store.active();
        if (c == null) return;   // no active client: stay quiet
        String cat = Store.categoryOf(c.type);
        if (!rule.category.equalsIgnoreCase("any") && !rule.category.equalsIgnoreCase(cat)) return;
        Store.runDone(c, 1, "auto");
    }

    private static void handlePayment(Matcher m) {
        if (!Store.save.config.autoPayments) return;
        try {
            String player = m.group("player");
            long amount = Fmt.parseCoins(m.group("amount"));
            if (amount > 0) Store.payment(player, amount);
        } catch (IllegalArgumentException | IllegalStateException e) {
            Fmt.err("Payment rule matched but could not read player/amount. Check the rule's regex.");
        }
    }

    private static Pattern pattern(Models.Rule rule) {
        Pattern p = CACHE.get(rule.regex);
        if (p != null) return p;
        try {
            p = Pattern.compile(rule.regex);
            CACHE.put(rule.regex, p);
            return p;
        } catch (PatternSyntaxException e) {
            rule.enabled = false;
            Fmt.err("Rule '" + rule.name + "' has an invalid regex and was disabled.");
            return null;
        }
    }

    static void clearCache() { CACHE.clear(); }

    /** Writes the last ~300 chat lines so you can see the exact text Hypixel sends. */
}
