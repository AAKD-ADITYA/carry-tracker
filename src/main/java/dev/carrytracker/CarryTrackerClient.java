package dev.carrytracker;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;
import java.util.ArrayDeque;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

public final class CarryTrackerClient implements ClientModInitializer {
    public static final Logger LOG = LogUtils.getLogger();
    public static final String MOD_ID = "carrytracker";

    private static KeyMapping kInc;
    private static KeyMapping kDec;
    private static KeyMapping kNext;
    private static KeyMapping kSay;
    private static KeyMapping kGui;

    private static final ArrayDeque<String> OUTBOX = new ArrayDeque<>();
    private static int sendCooldown = 0;
    private static boolean openGui = false;

    @Override
    public void onInitializeClient() {
        Store.load();

        KeyMapping.Category cat = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
        kInc = key("inc", GLFW.GLFW_KEY_PAGE_UP, cat);
        kDec = key("dec", GLFW.GLFW_KEY_PAGE_DOWN, cat);
        kNext = key("next", GLFW.GLFW_KEY_END, cat);
        kSay = key("say", GLFW.GLFW_KEY_HOME, cat);
        kGui = key("gui", GLFW.GLFW_KEY_RIGHT_BRACKET, cat);

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay) return;
            try {
                ChatDetector.onMessage(message.getString());
            } catch (RuntimeException e) {
                LOG.error("Chat detection failed", e);
            }
        });
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> Commands.register(dispatcher));
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(MOD_ID, "hud"), Hud::render);
        ClientTickEvents.END_CLIENT_TICK.register(CarryTrackerClient::tick);
        UpdateCheck.start();
    }

    private static KeyMapping key(String id, int code, KeyMapping.Category cat) {
        return KeyMappingHelper.registerKeyMapping(
                new KeyMapping("key." + MOD_ID + "." + id, InputConstants.Type.KEYSYM, code, cat));
    }

    private static String guiTarget = null;

    static void openSettingsNextTick() { openGui = true; guiTarget = null; }

    /** target: "payments" opens the Payments list, null the normal screen. */
    static void openSettingsNextTick(String target) { openGui = true; guiTarget = target; }

    private static boolean openRates = false;
    private static String rateServer = null;

    /** Opens the guided rate screen on the next tick (null = first server). */
    static void openRatesNextTick(String server) { rateServer = server; openRates = true; }

    /** Queues a /pc message; they are sent at most one every 1.5 seconds. */
    static void queueParty(String text) {
        if (OUTBOX.size() < 5) OUTBOX.add("pc " + text);
    }

    private static int watcherFailures = 0;

    /** Boss and sidebar readers only run while a matching client exists, and switch off if they ever throw. */
    private static long lastWatcherFailure = 0;
    private static int openCheck = 20;
    private static boolean slayerOpen = false;

    private static void watchers(Minecraft mc) {
        if (watcherFailures >= 3) {
            if (System.currentTimeMillis() - lastWatcherFailure < 60_000) return;
            watcherFailures = 0; // try again a minute later
        }
        try {
            if (++openCheck >= 20) { openCheck = 0; slayerOpen = Store.hasOpen("slayer"); }   // once a second, not every tick
            if (slayerOpen) SlayerWatch.tick(mc);
            if (!Store.save.clients.isEmpty()) ScoreboardReader.tick();   // cheap, once a second; keeps the Kuudra tier fresh
        } catch (RuntimeException e) {
            watcherFailures++;
            lastWatcherFailure = System.currentTimeMillis();
            LOG.error("Boss/sidebar reader failed ({}/3)", watcherFailures, e);
        }
    }

    private static void tick(Minecraft mc) {
        Store.flushIfDue();
        watchers(mc);
        UpdateCheck.tell(mc);
        if (!Store.save.config.welcomed && mc.player != null) {
            Store.save.config.welcomed = true;
            Store.changed();
            Fmt.rich(net.minecraft.ChatFormatting.GOLD, "Carry Tracker ", net.minecraft.ChatFormatting.GRAY,
                    "is on. Press ] for settings, or /carry help. Add a rate first: /carry rate set <server>");
        }
        while (kInc.consumeClick()) {
            Models.Client c = Store.active();
            if (c == null) Fmt.err("No active client. /carry select <name>");
            else Store.keyRun(c);
        }
        while (kDec.consumeClick()) {
            Models.Client c = Store.active();
            if (c != null) {
                Store.removeLast(c, 1);
                Fmt.info(c.name + " " + c.done + "/" + c.total);
            }
        }
        while (kNext.consumeClick()) Store.advance(true);
        while (kSay.consumeClick()) {
            Models.Client c = Store.active();
            if (c != null) queueParty(Store.template(c));
        }
        while (kGui.consumeClick()) openGui = true;

        if (openRates && mc.player != null) {
            openRates = false;
            mc.gui.setScreen(new RateScreen(rateServer, null));
        }
        if (openGui && mc.player != null) {
            openGui = false;
            mc.gui.setScreen(new SettingsScreen(guiTarget));
        }

        if (sendCooldown > 0) {
            sendCooldown--;
        } else if (!OUTBOX.isEmpty() && mc.player != null) {
            mc.player.connection.sendCommand(OUTBOX.poll());
            sendCooldown = 30;
        }
    }
}
