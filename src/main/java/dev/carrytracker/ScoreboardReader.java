package dev.carrytracker;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

/**
 * Reads the sidebar scoreboard (the list on the right of the screen) to learn where you are:
 *   "Kuudra's Hollow (T4)"   -> Kuudra tier
 *   "The Catacombs (M5)"     -> dungeon floor
 *   Slayer Quest / "Voidgloom Seraph IV" / "Slay the boss!"  -> your own slayer boss and tier
 */
final class ScoreboardReader {
    private ScoreboardReader() {}

    private static final Pattern KUUDRA = Pattern.compile("Kuudra'?s Hollow\\s*\\(?\\s*T(\\d)", Pattern.CASE_INSENSITIVE);
    private static final Pattern FLOOR = Pattern.compile("The Catacombs\\s*\\(([FM]\\d)\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern BOSS = Pattern.compile(
            "(Revenant Horror|Atoned Horror|Tarantula Broodfather|Sven Packmaster|Voidgloom Seraph|Inferno Demonlord|Riftstalker Bloodfiend)(?:\\s+([IVX]+))?");
    private static final Pattern NON_TEXT = Pattern.compile("[^\\x20-\\x7E]");

    private static final Pattern KUUDRA_T = Pattern.compile("\\bT\\s?([1-5])\\b");
    private static final String[] KUUDRA_NAMES = {"basic", "hot", "burning", "fiery", "infernal"};

    /** Kuudra tier named on one sidebar line ("Kuudra's Hollow (T2)", "...Fiery..."), or 0. */
    static int kuudraIn(String l) {
        Matcher k = KUUDRA.matcher(l);
        if (k.find()) return Integer.parseInt(k.group(1));
        if (!l.toLowerCase().contains("kuudra")) return 0;
        Matcher t = KUUDRA_T.matcher(l);
        if (t.find()) return Integer.parseInt(t.group(1));
        String low = l.toLowerCase();
        for (int i = 0; i < KUUDRA_NAMES.length; i++) if (low.matches(".*\\b" + KUUDRA_NAMES[i] + "\\b.*")) return i + 1;
        return 0;
    }

    private static int kuudraTier = 0;
    private static long kuudraTime = 0;
    private static String floor = null;
    private static long floorTime = 0;
    private static int ticks = 0;

    /** Visible sidebar lines, top to bottom, with symbols removed. Empty when there is no sidebar. */
    static List<String> lines() {
        List<String> out = new ArrayList<>();
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return out;
        Scoreboard sb = mc.level.getScoreboard();
        Objective obj = sb.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (obj == null) return out;
        Collection<PlayerScoreEntry> entries = sb.listPlayerScores(obj);
        List<PlayerScoreEntry> sorted = new ArrayList<>(entries);
        sorted.sort((a, b) -> Integer.compare(b.value(), a.value()));
        for (PlayerScoreEntry e : sorted) {
            PlayerTeam team = sb.getPlayersTeam(e.owner());
            Component name = PlayerTeam.formatNameForTeam(team, e.ownerName());
            String text = NON_TEXT.matcher(name.getString()).replaceAll("").strip();
            if (!text.isEmpty()) out.add(text);
        }
        return out;
    }

    /** Call every client tick; reads the sidebar about once a second. */
    static void tick() {
        if (++ticks % 20 != 0) return;
        long now = System.currentTimeMillis();
        List<String> lines;
        try {
            lines = lines();
        } catch (RuntimeException e) {
            return; // sidebar not readable right now
        }
        boolean slayerActive = false;
        for (String l : lines) {
            int kt = kuudraIn(l);
            if (kt > 0) { kuudraTier = kt; kuudraTime = now; }
            Matcher f = FLOOR.matcher(l);
            if (f.find()) { floor = f.group(1).toUpperCase(); floorTime = now; }
            if (l.toLowerCase().contains("slay the boss")) slayerActive = true;
        }
        if (slayerActive) {
            for (String l : lines) {
                Matcher b = BOSS.matcher(l);
                if (b.find()) {
                    SlayerWatch.noteBoss(b.group(1), b.group(2) == null ? 0 : SlayerWatch.roman(b.group(2)));
                    break;
                }
            }
        }
    }

    /** Kuudra tier from the sidebar, remembered for 15 minutes (it disappears once the run ends); 0 if unknown. */
    static int kuudraTier() {
        try {
            for (String l : lines()) {                       // live reading first
                int kt = kuudraIn(l);
                if (kt > 0) { kuudraTier = kt; kuudraTime = System.currentTimeMillis(); return kt; }
            }
        } catch (RuntimeException e) { /* fall back to the last reading */ }
        return System.currentTimeMillis() - kuudraTime < 30 * 60_000 ? kuudraTier : 0;
    }

    /** Dungeon floor from the sidebar, remembered for 15 minutes, or null. */
    static String dungeonFloor() {
        return System.currentTimeMillis() - floorTime < 15 * 60_000 ? floor : null;
    }
}
