package dev.smppowers;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Staff tools: events, duels, swap, give-all, reset, freeze, leaderboard, inspect, announce and the mace/spear cooldowns. */
final class Staff {
    private Staff() {}

    private static final Random R = new Random();

    private static final SuggestionProvider<CommandSourceStack> POWER_NAMES = (ctx, b) ->
            SharedSuggestionProvider.suggest(Arrays.stream(Power.values()).map(Power::id), b);
    static final String[] EVENT_TYPES = { "doublecharge", "nocooldown", "randompower", "chargerush", "speedrush", "lowgravity", "glowing", "regenfest", "nightvision" };
    private static final SuggestionProvider<CommandSourceStack> EVENT_NAMES = (ctx, b) ->
            SharedSuggestionProvider.suggest(EVENT_TYPES, b);

    private static int ok(CommandContext<CommandSourceStack> ctx, String msg) {
        StaffLog.add(ctx.getSource().getTextName(), msg.replace("\n", " | "));
        ctx.getSource().sendSuccess(() -> Component.literal(msg), true);
        return 1;
    }

    private static int fail(CommandContext<CommandSourceStack> ctx, String msg) {
        ctx.getSource().sendFailure(Component.literal(msg));
        return 0;
    }

    private static List<ServerPlayer> online() {
        return PowerEngine.server == null ? new ArrayList<>() : new ArrayList<>(PowerEngine.server.getPlayerList().getPlayers());
    }

    private static void broadcast(String text, ChatFormatting color) {
        for (ServerPlayer p : online()) PowerEngine.tell(p, text, color);
    }

    private static void title(String big, String sub, String color) {
        for (ServerPlayer p : online()) {
            Extras.bigTitle(p, big, sub, color);
            Shows.snd(p, "minecraft:entity.player.levelup", 0.8f, 1.0f);
        }
    }

    private static void zeroCooldowns(PlayerData d) {
        d.abilityReadyAt = 0;
        if (d.slotReadyAt != null) Arrays.fill(d.slotReadyAt, 0L);
    }

    private static String nameOf(UUID id, PlayerData d) {
        if (d != null && d.name != null) return d.name;
        return id.toString().substring(0, 8);
    }

    // =====================================================================
    //  frozen players
    // =====================================================================

    static boolean frozenBlock(ServerPlayer p) {
        if (!PowerEngine.data(p).frozen) return false;
        PowerEngine.tell(p, "Staff froze your powers.", ChatFormatting.RED);
        return true;
    }

    // =====================================================================
    //  events
    // =====================================================================

    private static String eventType;
    private static long eventEndMs;
    private static int nextRandom;

    static boolean eventIs(String type) {
        return eventType != null && eventType.equals(type) && System.currentTimeMillis() < eventEndMs;
    }

    private static String eventLabel(String type) {
        return switch (type) {
            case "doublecharge" -> "DOUBLE CHARGE";
            case "nocooldown" -> "NO COOLDOWNS";
            case "chargerush" -> "CHARGE RUSH";
            case "speedrush" -> "SPEED RUSH";
            case "lowgravity" -> "LOW GRAVITY";
            case "glowing" -> "GLOWING";
            case "regenfest" -> "REGEN FEST";
            case "nightvision" -> "NIGHT VISION";
            default -> "RANDOM POWERS";
        };
    }

    private static String eventText(String type) {
        return switch (type) {
            case "doublecharge" -> "Ultimate charge fills twice as fast.";
            case "nocooldown" -> "Abilities have no cooldown.";
            case "chargerush" -> "Ultimate charge fills on its own, 2% every second.";
            case "speedrush" -> "Everyone gets Speed II and Jump Boost II.";
            case "lowgravity" -> "Everyone floats and jumps very high.";
            case "glowing" -> "Everyone glows, nobody can hide.";
            case "regenfest" -> "Everyone regenerates health.";
            case "nightvision" -> "Everyone can see in the dark.";
            default -> "Everyone gets a new random power every minute.";
        };
    }

    private static void startEvent(String type, double minutes) {
        eventType = type;
        eventEndMs = System.currentTimeMillis() + (long) (minutes * 60_000);
        nextRandom = 0;
        title(eventLabel(type), "for " + (minutes == Math.floor(minutes) ? String.valueOf((long) minutes) : String.valueOf(minutes)) + " minutes", "gold");
        broadcast("EVENT: " + eventLabel(type) + ". " + eventText(type), ChatFormatting.GOLD);
    }

    private static void endEvent(boolean natural) {
        if (eventType == null) return;
        String t = eventType;
        eventType = null;
        title("EVENT OVER", eventLabel(t) + " has ended", "red");
        broadcast("The " + eventLabel(t) + " event is over.", ChatFormatting.RED);
    }

    private static String lastFired = "";

    /** Starts scheduled daily events. Times are server time. */
    private static void schedulerTick(int t) {
        if (t % 40 != 0 || PowerEngine.config.schedule.isEmpty()) return;
        String hm = java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
        for (String entry : PowerEngine.config.schedule) {
            String[] parts = entry.trim().split("\\s+");
            if (parts.length < 3 || !parts[0].equals(hm)) continue;
            String key = java.time.LocalDate.now() + " " + entry;
            if (key.equals(lastFired)) continue;
            lastFired = key;
            try {
                if (eventType == null) {
                    startEvent(parts[1], Double.parseDouble(parts[2]));
                    StaffLog.add("scheduler", "Started " + parts[1] + " for " + parts[2] + " min.");
                }
            } catch (Exception ignored) {
                // bad entry, skip it
            }
        }
    }

    static void tick(MinecraftServer s, int t) {
        lungeTick();
        schedulerTick(t);
        if (eventType == null) return;
        if (System.currentTimeMillis() >= eventEndMs) {
            endEvent(true);
            return;
        }
        if (t % 100 == 0) {
            switch (eventType) {
                case "speedrush" -> {
                    Fx.cmd("effect give @a minecraft:speed 8 1 true");
                    Fx.cmd("effect give @a minecraft:jump_boost 8 1 true");
                }
                case "lowgravity" -> {
                    Fx.cmd("effect give @a minecraft:jump_boost 8 4 true");
                    Fx.cmd("effect give @a minecraft:slow_falling 8 0 true");
                }
                case "glowing" -> Fx.cmd("effect give @a minecraft:glowing 8 0 true");
                case "regenfest" -> {
                    Fx.cmd("effect give @a minecraft:regeneration 8 1 true");
                    Fx.cmd("effect give @a minecraft:saturation 8 0 true");
                }
                case "nightvision" -> Fx.cmd("effect give @a minecraft:night_vision 15 0 true");
                default -> { }
            }
        }
        if (eventType.equals("chargerush") && t % 20 == 0) {
            for (ServerPlayer p : online()) {
                if (PowerEngine.powerOf(p) == null) continue;
                PlayerData cd = PowerEngine.data(p);
                cd.charge = Math.min(100, cd.charge + 2);
            }
        }
        if (eventType.equals("nocooldown") && t % 5 == 0) {
            for (ServerPlayer p : online()) zeroCooldowns(PowerEngine.data(p));
        } else if (eventType.equals("randompower") && t >= nextRandom) {
            nextRandom = t + 1200;
            List<Power> pool = RerollAll.pool();
            for (ServerPlayer p : online()) {
                if (PowerEngine.powerOf(p) == null) continue;
                Power cur = PowerEngine.powerOf(p);
                List<Power> opts = new ArrayList<>(pool);
                if (opts.size() > 1) opts.remove(cur);
                Power pw = opts.get(R.nextInt(opts.size()));
                PowerEngine.assignPower(p, pw, false);
                Extras.bigTitle(p, pw.display.toUpperCase(Locale.ROOT), "new random power", String.format(Locale.ROOT, "#%06X", pw.color & 0xFFFFFF));
                Shows.snd(p, "minecraft:entity.player.levelup", 0.8f, 1.2f);
            }
        }
    }

    // =====================================================================
    //  duels
    // =====================================================================

    private static final class Snap {
        PlayerData d;
        int level, charge;
        long ready;
        long[] slots;
        UUID other;
        String name;
    }

    private static final Map<UUID, Snap> duels = new HashMap<>();

    private static Snap snap(ServerPlayer p, UUID other) {
        PlayerData d = PowerEngine.data(p);
        Snap s = new Snap();
        s.d = d;
        s.level = d.level;
        s.charge = d.charge;
        s.ready = d.abilityReadyAt;
        s.slots = d.slotReadyAt == null ? new long[5] : d.slotReadyAt.clone();
        s.other = other;
        s.name = p.getName().getString();
        d.level = PowerEngine.config.maxLevel;
        d.charge = 100;
        zeroCooldowns(d);
        return s;
    }

    private static void restore(Snap s) {
        s.d.level = s.level;
        s.d.charge = s.charge;
        s.d.abilityReadyAt = s.ready;
        s.d.slotReadyAt = s.slots;
    }

    private static void endDuel(UUID any) {
        Snap a = duels.remove(any);
        if (a == null) return;
        Snap b = duels.remove(a.other);
        restore(a);
        if (b != null) restore(b);
        releaseSpectators();
        PowerEngine.store.save();
    }

    // ---- forced spectators: everyone else watches the duel ----
    /** When true, starting a duel puts every other player in spectator mode, watching the duelists. */
    static boolean forceWatch = false;
    private static final Map<UUID, String> forced = new HashMap<>(); // viewer -> game mode to give back

    private static void forceSpectators(ServerPlayer a, ServerPlayer b) {
        int n = 0;
        for (ServerPlayer o : online()) {
            if (o == a || o == b || o.isSpectator()) continue;
            forced.put(o.getUUID(), o.isCreative() ? "creative" : "survival");
            Fx.cmd("gamemode spectator " + o.getUUID());
            Fx.cmd("spectate " + (n % 2 == 0 ? a.getName().getString() : b.getName().getString()) + " " + o.getUUID());
            PowerEngine.tell(o, "You are watching the duel. Click the other player in the world or wait for it to end.", ChatFormatting.GRAY);
            n++;
        }
    }

    private static void releaseSpectators() {
        for (ServerPlayer o : online()) {
            String mode = forced.remove(o.getUUID());
            if (mode != null) {
                Fx.cmd("gamemode " + mode + " " + o.getUUID());
                PowerEngine.tell(o, "The duel is over.", ChatFormatting.GRAY);
            }
        }
    }

    /** A forced spectator who logged out during the duel gets their game mode back on join once the duel is over. */
    static void onJoin(ServerPlayer p) {
        if (!duels.isEmpty()) return;
        String mode = forced.remove(p.getUUID());
        if (mode != null) Fx.cmd("gamemode " + mode + " " + p.getUUID());
    }

    /** True when the player who died was in a duel. The duel ends, levels go back and nobody loses a level. */
    static boolean duelDeath(ServerPlayer victim) {
        Snap s = duels.get(victim.getUUID());
        if (s == null) return false;
        Snap o = duels.get(s.other);
        String winner = o == null ? "the other player" : o.name;
        endDuel(victim.getUUID());
        title(winner.toUpperCase(Locale.ROOT) + " WINS", "the duel is over", "gold");
        broadcast(winner + " won the duel against " + victim.getName().getString() + ". Levels and charge were put back.", ChatFormatting.GOLD);
        return true;
    }

    static void onLeave(ServerPlayer p) {
        if (!duels.containsKey(p.getUUID())) return;
        endDuel(p.getUUID());
        broadcast(p.getName().getString() + " left, the duel was cancelled and levels were put back.", ChatFormatting.GRAY);
    }

    // =====================================================================
    //  mace and spear cooldowns
    // =====================================================================

    private static final Map<UUID, long[]> weaponReady = new HashMap<>(); // {mace ready ms, spear ready ms, mace start tick, spear start tick}

    private static boolean isSpear(ItemStack h) {
        try {
            return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(h.getItem()).toString().endsWith("_spear");
        } catch (Throwable t) {
            return false;
        }
    }

    /** True when this hit must be cancelled because the player's mace or spear is still on cooldown. */
    static boolean weaponBlocked(ServerPlayer a, DamageSource src) {
        Config c = PowerEngine.config;
        if (!c.weaponCdEnabled || src.getDirectEntity() != a) return false;
        ItemStack h = a.getMainHandItem();
        int kind = h.is(Items.MACE) ? 0 : -1; // spears: only the lunge has a cooldown, see lungeTick
        if (kind < 0) return false;
        double secs = kind == 0 ? c.maceCooldown : c.spearCooldown;
        if (secs <= 0 || c.weaponCdExempt.contains(a.getUUID().toString())) return false;
        long nowMs = System.currentTimeMillis();
        int tick = PowerEngine.now();
        long[] w = weaponReady.computeIfAbsent(a.getUUID(), k -> new long[4]);
        if (w[kind] > nowMs) {
            if (w[2 + kind] == tick) return false; // same swing, other targets
            Extras.actionbar(a, "Mace cooldown: " + String.format(Locale.ROOT, "%.1f", (w[kind] - nowMs) / 1000.0) + "s", "red");
            return true;
        }
        w[kind] = nowMs + (long) (secs * 1000);
        w[2 + kind] = tick;
        Compat.itemCooldown(a, h, (int) Math.ceil(secs * 20));
        return false;
    }

    private static final Map<UUID, net.minecraft.world.phys.Vec3> lastVel = new HashMap<>();

    /**
     * Lunge cooldown. A lunge is the sudden forward burst a spear gives when jabbing. We spot it as a jump in horizontal speed
     * right after a swing with a spear in hand. If the cooldown is still running the burst is undone.
     */
    static void lungeTick() {
        Config c = PowerEngine.config;
        boolean on = c.weaponCdEnabled && c.spearCooldown > 0;
        for (ServerPlayer p : online()) {
            UUID id = p.getUUID();
            net.minecraft.world.phys.Vec3 v = p.getDeltaMovement();
            net.minecraft.world.phys.Vec3 prev = lastVel.put(id, v);
            if (!on || prev == null || !p.isAlive() || p.isSpectator() || !isSpear(p.getMainHandItem())) continue;
            if (c.weaponCdExempt.contains(id.toString())) continue;
            double gain = Math.hypot(v.x, v.z) - Math.hypot(prev.x, prev.z);
            if (gain < 0.35 || !Compat.isSwinging(p)) continue;
            long nowMs = System.currentTimeMillis();
            long[] w = weaponReady.computeIfAbsent(id, k -> new long[4]);
            if (w[1] > nowMs) {
                Compat.push(p, new net.minecraft.world.phys.Vec3(prev.x, v.y, prev.z));
                lastVel.put(id, new net.minecraft.world.phys.Vec3(prev.x, v.y, prev.z));
                Extras.actionbar(p, "Lunge cooldown: " + String.format(Locale.ROOT, "%.1f", (w[1] - nowMs) / 1000.0) + "s", "red");
            } else {
                w[1] = nowMs + (long) (c.spearCooldown * 1000);
                Compat.itemCooldown(p, p.getMainHandItem(), (int) Math.ceil(c.spearCooldown * 20));
            }
        }
    }

    // =====================================================================
    //  /power subcommands
    // =====================================================================

    static void addTo(LiteralArgumentBuilder<CommandSourceStack> power) {
        // Leaderboard, for everyone
        power.then(Commands.literal("top").executes(ctx -> {
            List<Object[]> rows = new ArrayList<>();
            for (Map.Entry<String, PlayerData> e : PowerEngine.store.all().entrySet()) {
                PlayerData d = e.getValue();
                if (Power.byId(d.power) == null) continue;
                String nm = d.name != null ? d.name : e.getKey().substring(0, 8);
                rows.add(new Object[] { nm, Power.byId(d.power), d.level, d.kills });
            }
            rows.sort((x, y) -> {
                int c = Integer.compare((int) y[2], (int) x[2]);
                return c != 0 ? c : Integer.compare((int) y[3], (int) x[3]);
            });
            StringBuilder sb = new StringBuilder("TOP PLAYERS");
            for (int i = 0; i < Math.min(10, rows.size()); i++) {
                Object[] r = rows.get(i);
                sb.append("\n#").append(i + 1).append(" ").append(r[0]).append("  ").append(((Power) r[1]).display)
                        .append("  level ").append(r[2]).append("  ").append(r[3]).append(" kills");
            }
            Compat.msg(ctx.getSource().getPlayerOrException(), Component.literal(sb.toString()).withStyle(ChatFormatting.GOLD));
            return 1;
        }));

        // Shade: toggle plain invisibility (armor still shows, no particles)
        power.then(Commands.literal("stealth").executes(ctx -> {
            ServerPlayer sp = ctx.getSource().getPlayerOrException();
            if (PowerEngine.powerOf(sp) != Power.SHADE) return fail(ctx, "Only Shade can use stealth.");
            PlayerData sd = PowerEngine.data(sp);
            sd.stealth = !sd.stealth;
            if (!sd.stealth) sp.removeEffect(net.minecraft.world.effect.MobEffects.INVISIBILITY);
            PowerEngine.store.save();
            PowerEngine.tell(sp, sd.stealth ? "Stealth ON. You are invisible, armor still shows." : "Stealth OFF.", ChatFormatting.GRAY);
            return 1;
        }));

        // /power startlevel [n]: the level a player gets the first time they ever join
        power.then(Commands.literal("startlevel").requires(Compat.admin())
                .executes(ctx -> ok(ctx, "New players start at level " + PowerEngine.config.newPlayerLevel + "."))
                .then(Commands.argument("level", IntegerArgumentType.integer(1, 100)).executes(ctx -> {
                    int lv = Math.max(1, Math.min(PowerEngine.config.maxLevel, IntegerArgumentType.getInteger(ctx, "level")));
                    PowerEngine.config.newPlayerLevel = lv;
                    PowerEngine.config.save();
                    return ok(ctx, "New players will now start at level " + lv + ".");
                })));

        power.then(Commands.literal("heal").requires(Compat.admin())
                .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                    ServerPlayer t = EntityArgument.getPlayer(ctx, "player");
                    Fx.cmd("effect give " + t.getUUID() + " minecraft:instant_health 1 10 true");
                    Fx.cmd("effect give " + t.getUUID() + " minecraft:saturation 1 20 true");
                    return ok(ctx, "Healed and fed " + t.getName().getString() + ".");
                })));

        power.then(Commands.literal("clearfx").requires(Compat.admin())
                .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                    ServerPlayer t = EntityArgument.getPlayer(ctx, "player");
                    PowerEngine.ultimates.remove(t.getUUID());
                    PowerEngine.enhanced.remove(t.getUUID());
                    PowerEngine.shadeFull.remove(t.getUUID());
                    t.removeAllEffects();
                    return ok(ctx, "Cleared all effects and running abilities on " + t.getName().getString() + ".");
                })));

        power.then(Commands.literal("random").requires(Compat.admin())
                .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                    ServerPlayer t = EntityArgument.getPlayer(ctx, "player");
                    List<Power> pool = RerollAll.pool();
                    if (pool.isEmpty()) return fail(ctx, "The reroll pool is empty.");
                    Power pw = pool.get(new Random().nextInt(pool.size()));
                    PowerEngine.assignPower(t, pw);
                    PowerEngine.store.save();
                    PowerEngine.tell(t, "Staff gave you a new power: " + pw.display + ".", ChatFormatting.GOLD);
                    return ok(ctx, t.getName().getString() + " is now " + pw.display + ".");
                })));

        power.then(Commands.literal("swap").requires(Compat.admin())
                .then(Commands.argument("first", EntityArgument.player()).then(Commands.argument("second", EntityArgument.player()).executes(ctx -> {
                    ServerPlayer a = EntityArgument.getPlayer(ctx, "first");
                    ServerPlayer b = EntityArgument.getPlayer(ctx, "second");
                    Power pa = PowerEngine.powerOf(a), pb = PowerEngine.powerOf(b);
                    if (a == b || pa == null || pb == null) return fail(ctx, "Pick two different players that both have a power.");
                    int la = PowerEngine.data(a).level, lb = PowerEngine.data(b).level;
                    int ca = PowerEngine.data(a).charge, cb = PowerEngine.data(b).charge;
                    PowerEngine.assignPower(a, pb);
                    PowerEngine.assignPower(b, pa);
                    PlayerData da = PowerEngine.data(a), db = PowerEngine.data(b);
                    da.level = lb;
                    da.charge = cb;
                    db.level = la;
                    db.charge = ca;
                    PowerEngine.store.save();
                    PowerEngine.tell(a, "Staff swapped your power. You are now " + pb.display + ".", ChatFormatting.GOLD);
                    PowerEngine.tell(b, "Staff swapped your power. You are now " + pa.display + ".", ChatFormatting.GOLD);
                    return ok(ctx, "Swapped " + a.getName().getString() + " and " + b.getName().getString() + ".");
                }))));

        power.then(Commands.literal("giveall").requires(Compat.admin())
                .then(Commands.argument("power", StringArgumentType.word()).suggests(POWER_NAMES).executes(ctx -> {
                    Power pw = Power.byId(StringArgumentType.getString(ctx, "power"));
                    if (pw == null) return fail(ctx, "Unknown power.");
                    int on = 0, off = 0;
                    for (Map.Entry<String, PlayerData> e : new ArrayList<>(PowerEngine.store.all().entrySet())) {
                        UUID id;
                        try {
                            id = UUID.fromString(e.getKey());
                        } catch (Exception ex) {
                            continue;
                        }
                        ServerPlayer sp = PowerEngine.server.getPlayerList().getPlayer(id);
                        if (sp != null) {
                            PowerEngine.assignPower(sp, pw);
                            on++;
                        } else {
                            PlayerData d = e.getValue();
                            d.power = pw.id();
                            d.tideUltimate = null;
                            zeroCooldowns(d);
                            off++;
                        }
                    }
                    PowerEngine.store.save();
                    title(pw.display.toUpperCase(Locale.ROOT), "everyone has this power now", String.format(Locale.ROOT, "#%06X", pw.color & 0xFFFFFF));
                    return ok(ctx, "Gave " + pw.display + " to " + on + " online and " + off + " offline players. Levels were kept.");
                })));

        power.then(Commands.literal("reset").requires(Compat.admin())
                .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                    ServerPlayer t = EntityArgument.getPlayer(ctx, "player");
                    PlayerData d = PowerEngine.data(t);
                    d.level = 1;
                    d.charge = 0;
                    zeroCooldowns(d);
                    PowerEngine.store.save();
                    PowerEngine.tell(t, "Staff reset your level, charge and cooldowns.", ChatFormatting.GOLD);
                    return ok(ctx, "Reset " + t.getName().getString() + " to level 1, 0% charge, no cooldowns.");
                })));

        power.then(Commands.literal("freeze").requires(Compat.admin())
                .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                    ServerPlayer t = EntityArgument.getPlayer(ctx, "player");
                    PlayerData d = PowerEngine.data(t);
                    d.frozen = !d.frozen;
                    PowerEngine.store.save();
                    PowerEngine.tell(t, d.frozen ? "Staff froze your powers." : "Staff unfroze your powers.", d.frozen ? ChatFormatting.RED : ChatFormatting.GREEN);
                    return ok(ctx, t.getName().getString() + (d.frozen ? " is frozen (no abilities or ultimates)." : " is unfrozen."));
                })));

        power.then(Commands.literal("cooldown").requires(Compat.admin())
                .then(Commands.literal("reset").then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                    ServerPlayer t = EntityArgument.getPlayer(ctx, "player");
                    zeroCooldowns(PowerEngine.data(t));
                    PowerEngine.store.save();
                    PowerEngine.tell(t, "Your cooldowns were cleared.", ChatFormatting.GREEN);
                    return ok(ctx, "Cleared cooldowns for " + t.getName().getString() + ".");
                }))));

        power.then(Commands.literal("inspect").requires(Compat.admin())
                .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                    ServerPlayer t = EntityArgument.getPlayer(ctx, "player");
                    PlayerData d = PowerEngine.data(t);
                    long ms = d.abilityReadyAt - System.currentTimeMillis();
                    StringBuilder sb = new StringBuilder(t.getName().getString() + "\nKills: " + d.kills + "   Frozen: " + (d.frozen ? "yes" : "no")
                            + "   Ability cooldown: " + (ms > 0 ? ((ms + 999) / 1000) + "s" : "ready"));
                    ServerPlayer viewer = ctx.getSource().getPlayerOrException();
                    Compat.msg(viewer, Component.literal(sb.toString()).withStyle(ChatFormatting.AQUA));
                    PowerCommands.info(viewer, t);
                    return 1;
                })));

        power.then(Commands.literal("list").requires(Compat.admin()).executes(ctx -> {
            StringBuilder sb = new StringBuilder("ONLINE POWERS");
            for (ServerPlayer o : online()) {
                Power pw = PowerEngine.powerOf(o);
                PlayerData od = PowerEngine.data(o);
                sb.append("\n").append(o.getName().getString()).append(": ")
                        .append(pw == null ? "none" : pw.display + " L" + od.level + " " + od.charge + "%")
                        .append(od.frozen ? " (frozen)" : "");
            }
            return ok(ctx, sb.toString());
        }));

        power.then(Commands.literal("who").requires(Compat.admin())
                .then(Commands.argument("power", StringArgumentType.word()).suggests(POWER_NAMES).executes(ctx -> {
                    Power pw = Power.byId(StringArgumentType.getString(ctx, "power"));
                    if (pw == null) return fail(ctx, "Unknown power.");
                    StringBuilder sb = new StringBuilder(pw.display + " players:");
                    int n = 0;
                    for (Map.Entry<String, PlayerData> e : PowerEngine.store.all().entrySet()) {
                        PlayerData d = e.getValue();
                        if (!pw.id().equals(d.power)) continue;
                        sb.append("\n").append(d.name != null ? d.name : e.getKey().substring(0, 8)).append(" L").append(d.level);
                        n++;
                    }
                    return ok(ctx, n == 0 ? "Nobody has " + pw.display + "." : sb.toString());
                })));

        power.then(Commands.literal("fullcharge").requires(Compat.admin())
                .then(Commands.literal("all").executes(ctx -> {
                    for (ServerPlayer o : online()) PowerEngine.data(o).charge = 100;
                    PowerEngine.store.save();
                    return ok(ctx, "Everyone online is at 100% charge.");
                }))
                .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                    ServerPlayer t = EntityArgument.getPlayer(ctx, "player");
                    PowerEngine.data(t).charge = 100;
                    PowerEngine.store.save();
                    return ok(ctx, t.getName().getString() + " is at 100% charge.");
                })));

        power.then(Commands.literal("maxall").requires(Compat.admin()).executes(ctx -> {
            for (ServerPlayer o : online()) {
                PlayerData od = PowerEngine.data(o);
                od.level = PowerEngine.config.maxLevel;
                od.charge = 100;
            }
            PowerEngine.store.save();
            return ok(ctx, "Everyone online is max level with full charge. Use /power reset or /rerollall now to undo.");
        }));

        power.then(Commands.literal("announce").requires(Compat.admin())
                .then(Commands.argument("text", StringArgumentType.greedyString()).executes(ctx -> {
                    String text = StringArgumentType.getString(ctx, "text");
                    title(text.toUpperCase(Locale.ROOT), "announcement", "gold");
                    broadcast(text, ChatFormatting.GOLD);
                    return 1;
                })));
    }

    // =====================================================================
    //  /powerevent, /duel, /weaponcd
    // =====================================================================

    static void registerRoots(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("powerevent").requires(Compat.admin())
                .then(Commands.literal("start").then(Commands.argument("type", StringArgumentType.word()).suggests(EVENT_NAMES)
                        .then(Commands.argument("minutes", DoubleArgumentType.doubleArg(0.5, 240)).executes(ctx -> {
                            String type = StringArgumentType.getString(ctx, "type").toLowerCase(Locale.ROOT);
                            if (!Arrays.asList(EVENT_TYPES).contains(type)) {
                                return fail(ctx, "Types: " + String.join(", ", EVENT_TYPES) + ".");
                            }
                            startEvent(type, DoubleArgumentType.getDouble(ctx, "minutes"));
                            StaffLog.add(ctx.getSource().getTextName(), "Started event " + type + " for " + DoubleArgumentType.getDouble(ctx, "minutes") + " min.");
                            return 1;
                        }))))
                .then(Commands.literal("schedule")
                        .then(Commands.literal("add").then(Commands.argument("time", StringArgumentType.word())
                                .then(Commands.argument("type", StringArgumentType.word()).suggests(EVENT_NAMES)
                                        .then(Commands.argument("minutes", DoubleArgumentType.doubleArg(0.5, 240)).executes(ctx -> {
                                            String tm = StringArgumentType.getString(ctx, "time");
                                            String ty = StringArgumentType.getString(ctx, "type").toLowerCase(Locale.ROOT);
                                            if (!tm.matches("([01]?\\d|2[0-3]):[0-5]\\d")) return fail(ctx, "Time looks like 18:30 (24 hour, server time).");
                                            if (!Arrays.asList(EVENT_TYPES).contains(ty)) return fail(ctx, "Types: " + String.join(", ", EVENT_TYPES) + ".");
                                            if (tm.length() == 4) tm = "0" + tm;
                                            double mn = DoubleArgumentType.getDouble(ctx, "minutes");
                                            PowerEngine.config.schedule.add(tm + " " + ty + " " + mn);
                                            PowerEngine.config.save();
                                            return ok(ctx, "Scheduled " + ty + " every day at " + tm + " (server time) for " + mn + " minutes.");
                                        })))))
                        .then(Commands.literal("list").executes(ctx -> {
                            String now = java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));
                            StringBuilder sb = new StringBuilder("Server time is " + now + ". Scheduled events:");
                            int i = 1;
                            for (String e : PowerEngine.config.schedule) sb.append("\n").append(i++).append(". ").append(e);
                            if (PowerEngine.config.schedule.isEmpty()) sb.append("\nnone");
                            return ok(ctx, sb.toString());
                        }))
                        .then(Commands.literal("remove").then(Commands.argument("number", IntegerArgumentType.integer(1, 100)).executes(ctx -> {
                            int k = IntegerArgumentType.getInteger(ctx, "number");
                            if (k > PowerEngine.config.schedule.size()) return fail(ctx, "No entry " + k + ".");
                            String gone = PowerEngine.config.schedule.remove(k - 1);
                            PowerEngine.config.save();
                            return ok(ctx, "Removed: " + gone);
                        })))
                        .then(Commands.literal("clear").executes(ctx -> {
                            PowerEngine.config.schedule.clear();
                            PowerEngine.config.save();
                            return ok(ctx, "Cleared the schedule.");
                        })))
                .then(Commands.literal("stop").executes(ctx -> {
                    if (eventType == null) return fail(ctx, "No event is running.");
                    endEvent(false);
                    return 1;
                }))
                .then(Commands.literal("status").executes(ctx -> {
                    if (eventType == null) return ok(ctx, "No event is running.");
                    long left = Math.max(0, (eventEndMs - System.currentTimeMillis()) / 1000);
                    return ok(ctx, eventLabel(eventType) + ": " + left / 60 + "m " + left % 60 + "s left.");
                })));

        d.register(Commands.literal("duel").requires(Compat.admin())
                .then(Commands.literal("start").then(Commands.argument("first", EntityArgument.player())
                        .then(Commands.argument("second", EntityArgument.player()).executes(ctx -> {
                            ServerPlayer a = EntityArgument.getPlayer(ctx, "first");
                            ServerPlayer b = EntityArgument.getPlayer(ctx, "second");
                            if (a == b) return fail(ctx, "Pick two different players.");
                            if (PowerEngine.powerOf(a) == null || PowerEngine.powerOf(b) == null) return fail(ctx, "Both players need a power.");
                            if (duels.containsKey(a.getUUID()) || duels.containsKey(b.getUUID())) return fail(ctx, "One of them is already in a duel.");
                            duels.put(a.getUUID(), snap(a, b.getUUID()));
                            duels.put(b.getUUID(), snap(b, a.getUUID()));
                            if (forceWatch) forceSpectators(a, b);
                            title("DUEL", a.getName().getString() + " vs " + b.getName().getString(), "red");
                            broadcast("DUEL: " + a.getName().getString() + " vs " + b.getName().getString()
                                    + ". Both are max level with full charge. Levels are put back when it ends.", ChatFormatting.RED);
                            return 1;
                        }))))
                .then(Commands.literal("watch").executes(ctx -> {
                    forceWatch = !forceWatch;
                    return ok(ctx, "Force everyone else to spectate duels: " + (forceWatch ? "ON" : "OFF") + ".");
                }))
                .then(Commands.literal("end").executes(ctx -> {
                    if (duels.isEmpty()) return fail(ctx, "No duel is running.");
                    UUID any = duels.keySet().iterator().next();
                    endDuel(any);
                    broadcast("The duel was ended by staff. Levels were put back.", ChatFormatting.GRAY);
                    return 1;
                })));

        d.register(Commands.literal("weaponcd").requires(Compat.admin())
                .then(Commands.literal("mace").then(Commands.argument("seconds", DoubleArgumentType.doubleArg(0, 600)).executes(ctx -> {
                    PowerEngine.config.maceCooldown = DoubleArgumentType.getDouble(ctx, "seconds");
                    PowerEngine.config.save();
                    return ok(ctx, "Mace cooldown: " + (PowerEngine.config.maceCooldown <= 0 ? "none" : PowerEngine.config.maceCooldown + "s") + ".");
                })))
                .then(Commands.literal("spear").then(Commands.argument("seconds", DoubleArgumentType.doubleArg(0, 600)).executes(ctx -> {
                    PowerEngine.config.spearCooldown = DoubleArgumentType.getDouble(ctx, "seconds");
                    PowerEngine.config.save();
                    return ok(ctx, "Lunge cooldown: " + (PowerEngine.config.spearCooldown <= 0 ? "none" : PowerEngine.config.spearCooldown + "s") + ".");
                })))
                .then(Commands.literal("lunge").then(Commands.argument("seconds", DoubleArgumentType.doubleArg(0, 600)).executes(ctx -> {
                    PowerEngine.config.spearCooldown = DoubleArgumentType.getDouble(ctx, "seconds");
                    PowerEngine.config.save();
                    return ok(ctx, "Lunge cooldown: " + (PowerEngine.config.spearCooldown <= 0 ? "none" : PowerEngine.config.spearCooldown + "s") + ".");
                })))
                .then(Commands.literal("on").executes(ctx -> {
                    PowerEngine.config.weaponCdEnabled = true;
                    PowerEngine.config.save();
                    return ok(ctx, "Mace and lunge cooldowns are ON.");
                }))
                .then(Commands.literal("off").executes(ctx -> {
                    PowerEngine.config.weaponCdEnabled = false;
                    PowerEngine.config.save();
                    return ok(ctx, "Mace and lunge cooldowns are OFF for everyone.");
                }))
                .then(Commands.literal("exempt").then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                    ServerPlayer t = EntityArgument.getPlayer(ctx, "player");
                    String id = t.getUUID().toString();
                    boolean now;
                    if (PowerEngine.config.weaponCdExempt.contains(id)) {
                        PowerEngine.config.weaponCdExempt.remove(id);
                        now = false;
                    } else {
                        PowerEngine.config.weaponCdExempt.add(id);
                        now = true;
                    }
                    PowerEngine.config.save();
                    return ok(ctx, t.getName().getString() + (now ? " is exempt: the cooldowns don't apply to them." : " is no longer exempt."));
                })))
                .then(Commands.literal("status").executes(ctx -> {
                    Config c = PowerEngine.config;
                    StringBuilder ex = new StringBuilder();
                    for (String id : c.weaponCdExempt) {
                        String nm = id.substring(0, 8);
                        try {
                            PlayerData pd = PowerEngine.store.all().get(id);
                            if (pd != null && pd.name != null) nm = pd.name;
                        } catch (Exception ignored) {
                            // keep the short id
                        }
                        ex.append(ex.length() > 0 ? ", " : "").append(nm);
                    }
                    return ok(ctx, "Weapon cooldowns " + (c.weaponCdEnabled ? "ON" : "OFF") + ". Mace: "
                            + (c.maceCooldown <= 0 ? "none" : c.maceCooldown + "s") + ". Lunge: " + (c.spearCooldown <= 0 ? "none" : c.spearCooldown + "s")
                            + ". Exempt: " + (ex.length() == 0 ? "nobody" : ex) + ".");
                })));
    }
}
