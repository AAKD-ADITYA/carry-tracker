package dev.carrytracker;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;

/**
 * Our own slayer boss detection (Hypixel no longer prints "Spawned by").
 *  - boss:    the floating name tag ("Voidgloom Seraph III ...") next to a mob of the matching type
 *  - tier:    the numeral in the name; if it is missing, the boss's highest health seen, matched to a tier table
 *  - spawner: the player closest to the boss when it first appeared (a "X's SLAYER BOSS" tag overrides this)
 * Used to check that a Loot Share kill matches the family and tier the client bought.
 */
final class SlayerWatch {
    private SlayerWatch() {}

    static final class Seen {
        String family;
        int tier;          // 0 = unknown
        long time;         // last time it was in view
        String spawner = "";
        double maxHp;      // highest health seen
        double lastHp;     // health on the name tag the last time it was seen
        boolean done;      // kill already reported
        boolean confirmed; // the owner came from an "X's SLAYER BOSS" tag, not from a guess
        long first;        // when it first appeared
        double lastDist;   // your distance to it when last seen
        double px, pz;     // where you stood when last seen
    }

    private static final Pattern OWNER = Pattern.compile("(?:(\\w{1,16})'s SLAYER BOSS|Spawned by:\\s*(?:\\[[^\\]]+\\]\\s*)?(\\w{1,16}))");
    private static final Pattern BOSS = Pattern.compile(
            "(Revenant Horror|Atoned Horror|Tarantula Broodfather|Sven Packmaster|Voidgloom Seraph|Inferno Demonlord|Riftstalker Bloodfiend)(?:\\s+([IVX]+))?");
    private static final Pattern HP = Pattern.compile("([\\d][\\d.,]*\\s?[kKmMbB]?)\\s*\\u2764");

    private static final String[] FAMILIES = {
            "Revenant Horror", "Tarantula Broodfather", "Sven Packmaster",
            "Voidgloom Seraph", "Inferno Demonlord", "Riftstalker Bloodfiend"};
    /** Maximum health per tier, from the wiki and the Slayer menu. */
    private static final double[][] MAX_HP = {
            {500, 20_000, 400_000, 1_500_000, 10_000_000},
            {750, 30_000, 900_000, 2_400_000, 10_000_000},
            {2_000, 40_000, 750_000, 2_000_000},
            {300_000, 12_000_000, 50_000_000, 210_000_000},
            {2_500_000, 10_000_000, 45_000_000, 150_000_000},
            {625, 1_100, 1_800, 2_400, 3_000}};

    private static final Map<Integer, Seen> TRACKS = new HashMap<>();
    private static int ticks = 0;

    private static String canonical(String family) {
        return "Atoned Horror".equals(family) ? "Revenant Horror" : family;
    }

    /** Registry name of the mob a boss family uses ("zombie", "enderman", ...), or null. */
    private static String mobTypeOf(String family) {
        return switch (family) {
            case "Revenant Horror" -> "zombie";
            case "Tarantula Broodfather" -> "spider";
            case "Sven Packmaster" -> "wolf";
            case "Voidgloom Seraph" -> "enderman";
            case "Inferno Demonlord" -> "blaze";
            default -> null; // Riftstalker is a player-shaped mob: found by its name tag only
        };
    }

    /** True if the entity's type is that mob ("entity.minecraft.zombie" ends with ".zombie"). */
    private static boolean isMob(Entity e, String name) {
        return e.getType().toString().endsWith("." + name);
    }

    /** Tier whose maximum health the highest health seen is closest to (within 15% below to 2% above), else 0. */
    static int tierByHp(String family, double hp) {
        for (int f = 0; f < FAMILIES.length; f++) {
            if (!FAMILIES[f].equals(family)) continue;
            int best = 0;
            double bestDiff = Double.MAX_VALUE;
            for (int t = 0; t < MAX_HP[f].length; t++) {
                double max = MAX_HP[f][t];
                if (hp > max * 1.02 || hp < max * 0.85) continue;
                double diff = Math.abs(hp - max) / max;
                if (diff < bestDiff) { bestDiff = diff; best = t + 1; }
            }
            return best;
        }
        return 0;
    }

    private static double parseHp(String text) {
        Matcher m = HP.matcher(text);
        if (!m.find()) return 0;
        try {
            return Fmt.parseCoins(m.group(1).replace(" ", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static final String[] QUICK = {"Revenant", "Atoned", "Tarantula", "Sven", "Voidgloom", "Inferno", "Riftstalker", "SLAYER BOSS", "Spawned"};

    /** Cheap pre-check so the regexes only run on name tags that can be a slayer boss. */
    private static boolean quick(String text) {
        if (text.length() > 120) return false;
        for (String k : QUICK) if (text.contains(k)) return true;
        return false;
    }

    /** Call every client tick; scans about four times a second. */
    static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) return;
        // idle: look once a second; once a boss is being followed: four times a second
        if (++ticks < (TRACKS.isEmpty() ? 20 : 5)) return;
        ticks = 0;
        long now = System.currentTimeMillis();

        List<Object[]> plates = new ArrayList<>();   // {family, numeral(int, 0 none), hp(double), entity}
        List<Object[]> owners = new ArrayList<>();   // {name, entity}
        List<Entity> mobs = new ArrayList<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e.distanceToSqr(mc.player) > 48 * 48) continue;
            Component c = e.getCustomName();
            if (c != null && e instanceof ArmorStand) {
                String text = c.getString();
                if (!quick(text)) continue;
                Matcher mo = OWNER.matcher(text);
                if (mo.find()) { owners.add(new Object[] {mo.group(1) != null ? mo.group(1) : mo.group(2), e}); continue; }
                Matcher mb = BOSS.matcher(text);
                if (mb.find()) {
                    plates.add(new Object[] {canonical(mb.group(1)), mb.group(2) == null ? 0 : roman(mb.group(2)), parseHp(text), e});
                }
            }
        }

        for (Object[] p : plates) {
            String family = (String) p[0];
            int numeral = (Integer) p[1];
            double hp = (Double) p[2];
            Entity plate = (Entity) p[3];

            // the boss itself: nearest mob of the right type within 4 blocks of its name tag
            String want = mobTypeOf(family);
            Entity mob = null;
            double bestD = 16;
            if (want != null) {
                for (Entity m : mobs) {
                    if (!isMob(m, want)) continue;
                    double d = plate.distanceToSqr(m);
                    if (d < bestD) { bestD = d; mob = m; }
                }
            }
            Entity anchor = plate;   // the name tag is one per boss; minions (hatchlings etc.) can never become a track
            int key = anchor.getId();

            Seen s = TRACKS.get(key);
            if (s == null) {
                s = new Seen();
                s.family = family;
                s.spawner = nearestPlayer(mc, anchor);
                s.first = now;
                TRACKS.put(key, s);
            }
            for (Object[] o : owners) {            // an "X's SLAYER BOSS" tag, if present, names the owner exactly
                if (plate.distanceToSqr((Entity) o[1]) < 16) { s.spawner = (String) o[0]; s.confirmed = true; }
            }
            if (numeral > 0) s.tier = numeral;
            s.maxHp = Math.max(s.maxHp, hp);
            if (hp > 0) s.lastHp = hp;
            if (mob instanceof LivingEntity le) s.maxHp = Math.max(s.maxHp, tierSnap(family, le.getMaxHealth()));
            if (numeral == 0) {
                int t = tierByHp(family, s.maxHp);
                if (t > 0) s.tier = t;
            }
            s.time = now;
            s.lastDist = Math.sqrt(plate.distanceToSqr(mc.player));
            s.px = mc.player.getX();
            s.pz = mc.player.getZ();
        }

        // Kill detection: the boss mob is dying, or it vanished while nearly dead. Loot Share is only the backup.
        for (Map.Entry<Integer, Seen> en : new ArrayList<>(TRACKS.entrySet())) {
            Seen s = en.getValue();
            if (s.done || en.getKey() < 0 || s.spawner.isEmpty()) continue;
            Entity e = mc.level.getEntity(en.getKey());
            boolean gone = e == null || e.isRemoved();
            double moved = Math.hypot(mc.player.getX() - s.px, mc.player.getZ() - s.pz);
            // The boss name tag vanished while you were standing next to it for a few seconds: it died.
            // (Walking or teleporting away makes it vanish too, so those are excluded.)
            boolean dead = gone && now - s.time > 1_000 && now - s.first > 4_000 && s.lastDist < 40 && moved < 12;
            if (dead) {
                s.done = true;
                // A guessed owner (nearest player) is not enough: someone else's boss next to your client would count.
                // Those kills wait for the client's own Loot Share line instead.
                if (s.confirmed) ChatDetector.slayerKill(s);
            }
        }

        for (Iterator<Seen> it = TRACKS.values().iterator(); it.hasNext();) {
            if (now - it.next().time > 120_000) it.remove();
        }
    }

    /** Only trust an entity's own max health when it equals a real tier value. */
    private static double tierSnap(String family, double maxHealth) {
        return tierByHp(family, maxHealth) > 0 ? maxHealth : 0;
    }

    private static String nearestPlayer(Minecraft mc, Entity at) {
        String best = "";
        double bestD = Double.MAX_VALUE;
        for (Player p : mc.level.players()) {
            double d = at.distanceToSqr(p);
            if (d < bestD) { bestD = d; best = p.getName().getString(); }
        }
        return best;
    }

    /** Records your own quest boss from the sidebar so it can be checked too. */
    static void noteBoss(String family, int tier) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        Seen s = new Seen();
        s.family = canonical(family);
        s.tier = tier;
        s.spawner = mc.player.getName().getString();
        s.time = System.currentTimeMillis();
        TRACKS.put(-1, s);
    }

    /**
     * Bosses in view during the last 25 seconds (a boss disappears when it dies). Bosses whose spawner is `player`
     * come first and, if there are any, are the only ones returned.
     */
    static List<Seen> tracksFor(String player) {
        long now = System.currentTimeMillis();
        List<Seen> mine = new ArrayList<>();
        List<Seen> all = new ArrayList<>();
        for (Seen s : TRACKS.values()) {
            if (now - s.time > 25_000) continue;
            all.add(s);
            if (s.spawner.equalsIgnoreCase(player)) mine.add(s);
        }
        List<Seen> out = mine.isEmpty() ? all : mine;
        out.sort((a, b) -> Long.compare(b.time, a.time));
        return out;
    }

    /** Boss family a client type refers to ("eman4" -> Voidgloom Seraph), or null. */
    static String familyOf(String type) {
        String t = type == null ? "" : type.toLowerCase(Locale.ROOT);
        if (t.matches("(rev|zombie|revenant).*")) return "Revenant Horror";
        if (t.matches("(tara|tarantula|spider).*")) return "Tarantula Broodfather";
        if (t.matches("(sven|wolf).*")) return "Sven Packmaster";
        if (t.matches("(eman|enderman|voidgloom).*")) return "Voidgloom Seraph";
        if (t.matches("(blaze|inferno|demonlord).*")) return "Inferno Demonlord";
        if (t.matches("(vamp|vampire|riftstalker).*")) return "Riftstalker Bloodfiend";
        return null;
    }

    /** Tier a client type asks for ("eman4", "eman 4 bruiser", "voidgloom iv" -> 4), or 0 when none is written. */
    static int tierOf(String type) {
        Matcher m = Pattern.compile("(\\d)|\\b(iv|v|i{1,3})\\b", Pattern.CASE_INSENSITIVE)
                .matcher(type == null ? "" : type.trim());
        if (!m.find()) return 0;
        return m.group(1) != null ? Integer.parseInt(m.group(1)) : roman(m.group(2).toUpperCase(Locale.ROOT));
    }

    static int roman(String s) {
        int total = 0;
        int prev = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            int v = switch (s.charAt(i)) { case 'I' -> 1; case 'V' -> 5; case 'X' -> 10; default -> 0; };
            total += v < prev ? -v : v;
            prev = Math.max(prev, v);
        }
        return total;
    }
}
