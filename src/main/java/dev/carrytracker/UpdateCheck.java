package dev.carrytracker;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Asks GitHub once per game start whether a newer release exists and tells the player in chat. */
final class UpdateCheck {
    private static final String API = "https://api.github.com/repos/AAKD-ADITYA/carry-tracker/releases?per_page=5";

    private static volatile String newTag = null;
    private static volatile String newUrl = null;
    private static boolean told = false;

    private UpdateCheck() { }

    /** Starts the background check (one small request, never blocks the game). */
    static void start() {
        if (!Store.save.config.updateCheck) return;
        Thread t = new Thread(UpdateCheck::run, "carrytracker-update");
        t.setDaemon(true);
        t.start();
    }

    private static void run() {
        try {
            String current = FabricLoader.getInstance().getModContainer(CarryTrackerClient.MOD_ID)
                    .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("");
            if (current.isEmpty()) return;
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6))
                    .followRedirects(HttpClient.Redirect.NORMAL).build();   // follows GitHub's redirect after a repo rename
            HttpRequest req = HttpRequest.newBuilder(URI.create(API)).timeout(Duration.ofSeconds(8))
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "CarryTracker-update-check").GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) return;   // private repo, rate limit, offline: stay quiet
            JsonArray all = JsonParser.parseString(res.body()).getAsJsonArray();
            for (JsonElement e : all) {
                JsonObject o = e.getAsJsonObject();
                if (o.has("draft") && o.get("draft").getAsBoolean()) continue;
                String tag = o.get("tag_name").getAsString();
                if (newer(tag, current)) {
                    newUrl = o.get("html_url").getAsString();
                    newTag = tag;
                }
                return;   // the list is newest first: only the first real release matters
            }
        } catch (Exception e) {
            CarryTrackerClient.LOG.debug("Update check failed", e);
        }
    }

    /** Called from the client tick; shows the message once, as soon as the player is in a world. */
    static void tell(Minecraft mc) {
        if (told || newTag == null || mc.player == null) return;
        told = true;
        MutableComponent line = Component.literal("[Carry] ").withStyle(ChatFormatting.DARK_GRAY)
                .append(Component.literal("New version " + newTag + " is out!  ").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal("[Download]").withStyle(s -> s.withColor(ChatFormatting.GREEN).withBold(true)
                        .withClickEvent(new ClickEvent.OpenUrl(URI.create(newUrl)))));
        mc.player.sendSystemMessage(line);
    }

    /** True if `latest` (like v1.0.0 or 0.9.1-beta) is a higher version than `current`. */
    static boolean newer(String latest, String current) {
        int[] a = parse(latest);
        int[] b = parse(current);
        for (int i = 0; i < 3; i++) if (a[i] != b[i]) return a[i] > b[i];
        return a[3] > b[3];   // same numbers: a final release beats a beta
    }

    /** {major, minor, patch, isFinal} */
    private static int[] parse(String v) {
        String s = v.trim().toLowerCase();
        if (s.startsWith("v")) s = s.substring(1);
        boolean fin = true;
        int dash = s.indexOf('-');
        if (dash >= 0) { fin = false; s = s.substring(0, dash); }
        int plus = s.indexOf('+');
        if (plus >= 0) s = s.substring(0, plus);
        int[] out = new int[4];
        String[] parts = s.split("\\.");
        for (int i = 0; i < 3 && i < parts.length; i++) {
            try { out[i] = Integer.parseInt(parts[i].replaceAll("[^0-9]", "")); } catch (NumberFormatException e) { out[i] = 0; }
        }
        out[3] = fin ? 1 : 0;
        return out;
    }
}
