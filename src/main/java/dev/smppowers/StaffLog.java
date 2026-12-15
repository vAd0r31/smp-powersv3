package dev.smppowers;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Staff action log (config/smppowers/staff-log.txt) plus mute and warn. */
final class StaffLog {
    private StaffLog() {}

    private static final List<String> RECENT = new ArrayList<>();
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss");

    static synchronized void add(String who, String what) {
        String line = LocalDateTime.now().format(FMT) + "  " + who + ": " + what;
        RECENT.add(line);
        while (RECENT.size() > 300) RECENT.remove(0);
        try {
            Path dir = Config.dir();
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("staff-log.txt"), line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {
            // the in-memory log still works
        }
    }

    static synchronized List<String> recent(int n) {
        int from = Math.max(0, RECENT.size() - n);
        return new ArrayList<>(RECENT.subList(from, RECENT.size()));
    }

    // ---------- mute ----------

    /** True (and tells the player) when the player is muted. */
    static boolean muted(ServerPlayer p) {
        PlayerData d = PowerEngine.data(p);
        if (d.mutedUntil <= 0) return false;
        long left = d.mutedUntil - System.currentTimeMillis();
        if (left <= 0) {
            d.mutedUntil = 0;
            return false;
        }
        long mins = (left + 59_999) / 60_000;
        PowerEngine.tell(p, "You are muted for about " + (d.mutedUntil == Long.MAX_VALUE ? "a very long time" : mins + " more minute(s)") + ".", ChatFormatting.RED);
        return true;
    }

    static String mute(ServerPlayer by, ServerPlayer t, double minutes) {
        PlayerData d = PowerEngine.data(t);
        d.mutedUntil = minutes <= 0 ? Long.MAX_VALUE : System.currentTimeMillis() + (long) (minutes * 60_000);
        PowerEngine.store.save();
        PowerEngine.tell(t, "Staff muted you" + (minutes <= 0 ? "." : " for " + (minutes == Math.floor(minutes) ? String.valueOf((long) minutes) : String.valueOf(minutes)) + " minutes."), ChatFormatting.RED);
        String msg = "Muted " + t.getName().getString() + (minutes <= 0 ? " (no end)." : " for " + minutes + " min.");
        add(by == null ? "console" : by.getName().getString(), msg);
        return msg;
    }

    static String unmute(ServerPlayer by, ServerPlayer t) {
        PowerEngine.data(t).mutedUntil = 0;
        PowerEngine.store.save();
        PowerEngine.tell(t, "You can chat again.", ChatFormatting.GREEN);
        String msg = "Unmuted " + t.getName().getString() + ".";
        add(by == null ? "console" : by.getName().getString(), msg);
        return msg;
    }

    static String warn(ServerPlayer by, ServerPlayer t, String reason) {
        PlayerData d = PowerEngine.data(t);
        d.warns++;
        PowerEngine.store.save();
        Extras.bigTitle(t, "WARNING", reason, "#FF5555");
        PowerEngine.tell(t, "Staff warning " + d.warns + ": " + reason, ChatFormatting.RED);
        String msg = "Warned " + t.getName().getString() + " (" + d.warns + " total): " + reason;
        add(by == null ? "console" : by.getName().getString(), msg);
        return msg;
    }

    // ---------- commands: /staff log, /staff mute, /staff warnmsg, /staff warns ----------

    static void addTo(LiteralArgumentBuilder<CommandSourceStack> staff) {
        staff.then(Commands.literal("log").executes(ctx -> {
            send(ctx.getSource(), 10);
            return 1;
        }).then(Commands.argument("lines", IntegerArgumentType.integer(1, 40)).executes(ctx -> {
            send(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "lines"));
            return 1;
        })));
        staff.then(Commands.literal("mute").then(Commands.argument("player", EntityArgument.player())
                .executes(ctx -> {
                    reply(ctx.getSource(), mute(ctx.getSource().getPlayer(), EntityArgument.getPlayer(ctx, "player"), 10));
                    return 1;
                })
                .then(Commands.argument("minutes", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0, 100000)).executes(ctx -> {
                    reply(ctx.getSource(), mute(ctx.getSource().getPlayer(), EntityArgument.getPlayer(ctx, "player"),
                            com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(ctx, "minutes")));
                    return 1;
                }))));
        staff.then(Commands.literal("warnmsg").then(Commands.argument("player", EntityArgument.player())
                .then(Commands.argument("reason", StringArgumentType.greedyString()).executes(ctx -> {
                    reply(ctx.getSource(), warn(ctx.getSource().getPlayer(), EntityArgument.getPlayer(ctx, "player"),
                            StringArgumentType.getString(ctx, "reason")));
                    return 1;
                }))));
        staff.then(Commands.literal("warns").then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
            ServerPlayer t = EntityArgument.getPlayer(ctx, "player");
            PlayerData d = PowerEngine.data(t);
            boolean m = d.mutedUntil > System.currentTimeMillis();
            reply(ctx.getSource(), t.getName().getString() + ": " + d.warns + " warning(s), " + (m ? "muted." : "not muted."));
            return 1;
        })));
    }

    private static void reply(CommandSourceStack src, String msg) {
        src.sendSuccess(() -> Component.literal(msg).withStyle(ChatFormatting.GREEN), false);
    }

    private static void send(CommandSourceStack src, int n) {
        List<String> rows = recent(n);
        if (rows.isEmpty()) {
            reply(src, "The staff log is empty.");
            return;
        }
        for (String r : rows) src.sendSuccess(() -> Component.literal(r).withStyle(ChatFormatting.GRAY), false);
    }
}
