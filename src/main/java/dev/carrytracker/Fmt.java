package dev.carrytracker;

import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/** Coin formatting/parsing and chat output helpers. */
final class Fmt {
    private Fmt() {}

    static String coins(long v) {
        double a = Math.abs((double) v);
        if (a >= 1_000_000_000d) return trim(v / 1e9) + "B";
        if (a >= 1_000_000d) return trim(v / 1e6) + "M";
        if (a >= 1_000d) return trim(v / 1e3) + "K";
        return Long.toString(v);
    }

    private static String trim(double d) {
        String s = String.format(Locale.ROOT, "%.2f", d);
        if (s.contains(".")) {
            s = s.replaceAll("0+$", "");
            if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    /** Accepts 2500000, 2,500,000, 2.5m, 500k, 1b. */
    static long parseCoins(String in) {
        String s = in.trim().toLowerCase(Locale.ROOT).replace(",", "").replace("_", "");
        double mult = 1;
        if (s.endsWith("k")) { mult = 1e3; s = s.substring(0, s.length() - 1); }
        else if (s.endsWith("m")) { mult = 1e6; s = s.substring(0, s.length() - 1); }
        else if (s.endsWith("b")) { mult = 1e9; s = s.substring(0, s.length() - 1); }
        return Math.round(Double.parseDouble(s) * mult);
    }

    static void msg(ChatFormatting color, String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        mc.player.sendSystemMessage(Component.literal("[Carry] ").withStyle(ChatFormatting.DARK_GRAY)
                .append(Component.literal(text).withStyle(color)));
    }

    static void plain(ChatFormatting color, String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        mc.player.sendSystemMessage(Component.literal(text).withStyle(color));
    }

    /** One short coloured line: pass pairs of (colour, text), e.g. rich(AQUA, "Steve", GRAY, " 2/5"). */
    static void rich(Object... parts) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        MutableComponent line = Component.literal("[Carry] ").withStyle(ChatFormatting.DARK_GRAY);
        for (int i = 0; i + 1 < parts.length; i += 2) {
            line.append(Component.literal(String.valueOf(parts[i + 1])).withStyle((ChatFormatting) parts[i]));
        }
        mc.player.sendSystemMessage(line);
    }

    private static MutableComponent button(String label, ChatFormatting color, String command) {
        return Component.literal(label).withStyle(s -> s.withColor(color).withBold(true)
                .withClickEvent(new ClickEvent.RunCommand(command)));
    }

    /** "text  [label1] [label2]" with clickable commands. */
    static void prompt(String text, String label1, String cmd1, String label2, String cmd2) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        MutableComponent line = Component.literal("[Carry] ").withStyle(ChatFormatting.DARK_GRAY)
                .append(Component.literal(text + "  ").withStyle(ChatFormatting.YELLOW))
                .append(button(label1, ChatFormatting.GREEN, cmd1));
        if (label2 != null) line.append(Component.literal(" ")).append(button(label2, ChatFormatting.RED, cmd2));
        mc.player.sendSystemMessage(line);
    }

    /** Asks in chat whether the client's ticket is closed, with two clickable buttons. */
    static void askTicket(Models.Client c) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        MutableComponent line = Component.literal("[Carry] ").withStyle(ChatFormatting.DARK_GRAY)
                .append(Component.literal(c.name).withStyle(ChatFormatting.AQUA))
                .append(Component.literal(" finished " + c.done + "/" + c.total + " (" + Store.owedLabel(c) + "). Ticket closed?  ")
                        .withStyle(ChatFormatting.YELLOW))
                .append(button("[Yes, closed]", ChatFormatting.GREEN, "/carry ticket closed " + c.name))
                .append(Component.literal(" "))
                .append(button("[No, still open]", ChatFormatting.RED, "/carry ticket open " + c.name));
        mc.player.sendSystemMessage(line);
    }

    /** "Steve has 3 M1 runs left but this was M2. [Switch to M2]" */
    static void askSwitch(Models.Client c, String newType) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        MutableComponent line = Component.literal("[Carry] ").withStyle(ChatFormatting.DARK_GRAY)
                .append(Component.literal(c.name).withStyle(ChatFormatting.AQUA))
                .append(Component.literal(" bought " + c.type + " (" + c.remaining() + " left) but this run was " + newType + ".  ")
                        .withStyle(ChatFormatting.YELLOW))
                .append(button("[Switch to " + newType + "]", ChatFormatting.GREEN,
                        "/carry switch " + (c.name.contains(" ") ? "\"" + c.name + "\"" : c.name) + " " + newType));
        mc.player.sendSystemMessage(line);
    }

    static void ok(String t) { msg(ChatFormatting.GREEN, t); }
    static void info(String t) { msg(ChatFormatting.GRAY, t); }
    static void warn(String t) { msg(ChatFormatting.YELLOW, t); }
    static void err(String t) { msg(ChatFormatting.RED, t); }
}
