package dev.smppowers;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/**
 * Every staff tool in one list. Each tool is a button in /staff and a command: /staff <tool> [player].
 * PLAYER tools need a target, SELF tools act on you, SERVER tools act on the whole server.
 */
final class StaffTools {
    private StaffTools() {}

    enum Kind { PLAYER, SELF, SERVER }

    interface Run { String go(ServerPlayer staff, ServerPlayer target); }

    static final class Tool {
        final String id, label, desc;
        final Kind kind;
        final Item icon;
        final Run run;
        Tool(String id, String label, Kind kind, Item icon, String desc, Run run) {
            this.id = id; this.label = label; this.kind = kind; this.icon = icon; this.desc = desc; this.run = run;
        }
    }

    static final List<Tool> TOOLS = new ArrayList<>();
    private static final Map<UUID, String> prevMode = new HashMap<>();

    private static String n(ServerPlayer p) { return p.getName().getString(); }
    private static void cmd(String c) { Fx.cmd(c); }

    private static void add(String id, String label, Kind k, Item icon, String desc, Run r) {
        TOOLS.add(new Tool(id, label, k, icon, desc, r));
    }

    private static void toggleEffect(ServerPlayer s, net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> eff, String name, int amp) {
        if (s.hasEffect(eff)) cmd("effect clear " + s.getUUID() + " minecraft:" + name);
        else cmd("effect give " + s.getUUID() + " minecraft:" + name + " infinite " + amp + " true");
    }

    static {
        // ---------- player tools ----------
        add("heal", "Heal", Kind.PLAYER, Items.GOLDEN_APPLE, "Full health and food.", (s, t) -> {
            cmd("power heal " + n(t)); return "Healed " + n(t) + ".";
        });
        add("feed", "Feed", Kind.PLAYER, Items.COOKED_BEEF, "Fills their food bar.", (s, t) -> {
            cmd("effect give " + t.getUUID() + " minecraft:saturation 1 20 true"); return "Fed " + n(t) + ".";
        });
        add("clearfx", "Clear effects", Kind.PLAYER, Items.MILK_BUCKET, "Removes effects and running abilities.", (s, t) -> {
            cmd("power clearfx " + n(t)); return "Cleared " + n(t) + ".";
        });
        add("randompower", "Random power", Kind.PLAYER, Items.ENDER_PEARL, "New power from the reroll pool.", (s, t) -> {
            cmd("power random " + n(t)); return n(t) + " got a random power.";
        });
        add("fullcharge", "Full charge", Kind.PLAYER, Items.NETHER_STAR, "Ultimate charge to 100%.", (s, t) -> {
            cmd("power fullcharge " + n(t)); return n(t) + " is at 100% charge.";
        });
        add("cooldowns", "Clear cooldowns", Kind.PLAYER, Items.CLOCK, "Ability ready right now.", (s, t) -> {
            cmd("power cooldown reset " + n(t)); return "Cleared cooldowns for " + n(t) + ".";
        });
        add("freeze", "Freeze abilities", Kind.PLAYER, Items.PACKED_ICE, "Toggle: they cannot use powers.", (s, t) -> {
            cmd("power freeze " + n(t)); return "Toggled freeze for " + n(t) + ".";
        });
        add("reset", "Reset to level 1", Kind.PLAYER, Items.REDSTONE, "Level 1 and 0 charge.", (s, t) -> {
            cmd("power reset " + n(t)); return "Reset " + n(t) + ".";
        });
        add("levelup", "Level +1", Kind.PLAYER, Items.EXPERIENCE_BOTTLE, "One more level (up to max).", (s, t) -> {
            PlayerData d = PowerEngine.data(t);
            d.level = Math.min(PowerEngine.config.maxLevel, d.level + 1);
            PowerEngine.store.save();
            return n(t) + " is level " + d.level + ".";
        });
        add("leveldown", "Level -1", Kind.PLAYER, Items.GLASS_BOTTLE, "One less level (down to 1).", (s, t) -> {
            PlayerData d = PowerEngine.data(t);
            d.level = Math.max(1, d.level - 1);
            PowerEngine.store.save();
            return n(t) + " is level " + d.level + ".";
        });
        add("essence", "Give Essence", Kind.PLAYER, Items.AMETHYST_SHARD, "Gives an Imperium Essence.", (s, t) -> {
            cmd("power essence " + n(t)); return "Gave Essence to " + n(t) + ".";
        });
        add("rerolltoken", "Give Reroll Token", Kind.PLAYER, Items.RECOVERY_COMPASS, "Gives a Reroll Token.", (s, t) -> {
            cmd("power essence " + n(t) + " reroll"); return "Gave a Reroll Token to " + n(t) + ".";
        });
        add("invsee", "See inventory", Kind.PLAYER, Items.CHEST, "Look at and take their items.", (s, t) -> {
            AdminGui.open(s, StaffGui.invsee(t.getUUID(), n(t), false)); return null;
        });
        add("endersee", "See ender chest", Kind.PLAYER, Items.ENDER_CHEST, "Look at and take their ender chest.", (s, t) -> {
            AdminGui.open(s, StaffGui.invsee(t.getUUID(), n(t), true)); return null;
        });
        add("tpto", "Teleport to them", Kind.PLAYER, Items.COMPASS, "You go to them.", (s, t) -> {
            cmd("tp " + s.getUUID() + " " + t.getUUID()); return "Teleported to " + n(t) + ".";
        });
        add("bring", "Bring to me", Kind.PLAYER, Items.LEAD, "They come to you.", (s, t) -> {
            cmd("tp " + t.getUUID() + " " + s.getUUID()); return "Brought " + n(t) + ".";
        });
        add("spectate", "Spectate", Kind.PLAYER, Items.ENDER_EYE, "Watch them. /staff unspectate to stop.", (s, t) -> {
            if (!s.isSpectator()) prevMode.put(s.getUUID(), s.isCreative() ? "creative" : "survival");
            cmd("gamemode spectator " + s.getUUID());
            cmd("spectate " + n(t) + " " + s.getUUID());
            return "Spectating " + n(t) + ". Sneak to leave them, /staff unspectate to go back.";
        });
        add("kill", "Kill", Kind.PLAYER, Items.WITHER_SKELETON_SKULL, "Kills them (they drop items).", (s, t) -> {
            cmd("kill " + n(t)); return "Killed " + n(t) + ".";
        });
        add("clearinv", "Clear inventory", Kind.PLAYER, Items.LAVA_BUCKET, "Deletes everything they carry.", (s, t) -> {
            cmd("clear " + n(t)); return "Cleared " + n(t) + "'s inventory.";
        });
        add("lightning", "Lightning", Kind.PLAYER, Items.BLAZE_ROD, "Strikes them with lightning.", (s, t) -> {
            cmd("execute at " + t.getUUID() + " run summon minecraft:lightning_bolt"); return "Struck " + n(t) + ".";
        });
        add("launch", "Launch", Kind.PLAYER, Items.FIREWORK_ROCKET, "Throws them into the air, safe landing.", (s, t) -> {
            cmd("effect give " + t.getUUID() + " minecraft:levitation 2 30 true");
            cmd("effect give " + t.getUUID() + " minecraft:slow_falling 12 0 true");
            return "Launched " + n(t) + ".";
        });
        add("slow", "Slow", Kind.PLAYER, Items.COBWEB, "Slowness for 10 seconds.", (s, t) -> {
            cmd("effect give " + t.getUUID() + " minecraft:slowness 10 3 true"); return "Slowed " + n(t) + ".";
        });
        add("glow", "Glow", Kind.PLAYER, Items.GLOWSTONE_DUST, "Outline for 60 seconds.", (s, t) -> {
            cmd("effect give " + t.getUUID() + " minecraft:glowing 60 0 true"); return n(t) + " glows for 60 seconds.";
        });
        add("shield", "Shield", Kind.PLAYER, Items.SHIELD, "Resistance and absorption for a minute.", (s, t) -> {
            cmd("effect give " + t.getUUID() + " minecraft:resistance 60 4 true");
            cmd("effect give " + t.getUUID() + " minecraft:absorption 60 4 true");
            return "Shielded " + n(t) + ".";
        });
        add("kick", "Kick", Kind.PLAYER, Items.IRON_DOOR, "Removes them from the server.", (s, t) -> {
            cmd("kick " + n(t) + " Removed by staff"); return "Kicked " + n(t) + ".";
        });

        add("mute10", "Mute 10 min", Kind.PLAYER, Items.NAME_TAG, "They cannot chat for 10 minutes.", (s, t) -> StaffLog.mute(s, t, 10));
        add("unmute", "Unmute", Kind.PLAYER, Items.BELL, "They can chat again.", (s, t) -> StaffLog.unmute(s, t));
        add("warn", "Warn", Kind.PLAYER, Items.PAPER, "Sends a rules warning (counted).", (s, t) -> StaffLog.warn(s, t, "Please follow the server rules."));

        // ---------- self tools ----------
        add("vanish", "Vanish", Kind.SELF, Items.GLASS, "Toggle: invisible, no particles.", (s, t) -> {
            boolean on = !s.hasEffect(MobEffects.INVISIBILITY);
            toggleEffect(s, MobEffects.INVISIBILITY, "invisibility", 0);
            return "Vanish " + (on ? "on" : "off") + ".";
        });
        add("unspectate", "Stop spectating", Kind.SELF, Items.BARRIER, "Back to your old game mode.", (s, t) -> {
            String mode = prevMode.remove(s.getUUID());
            cmd("gamemode " + (mode == null ? "creative" : mode) + " " + s.getUUID());
            return "Back to " + (mode == null ? "creative" : mode) + ".";
        });
        add("survival", "Survival", Kind.SELF, Items.GRASS_BLOCK, "Switch to survival.", (s, t) -> {
            cmd("gamemode survival " + s.getUUID()); return "Survival.";
        });
        add("creative", "Creative", Kind.SELF, Items.DIAMOND_PICKAXE, "Switch to creative.", (s, t) -> {
            cmd("gamemode creative " + s.getUUID()); return "Creative.";
        });
        add("nightvision", "Night vision", Kind.SELF, Items.GOLDEN_CARROT, "Toggle night vision for you.", (s, t) -> {
            boolean on = !s.hasEffect(MobEffects.NIGHT_VISION);
            toggleEffect(s, MobEffects.NIGHT_VISION, "night_vision", 0);
            return "Night vision " + (on ? "on" : "off") + ".";
        });
        add("speedboost", "Speed boost", Kind.SELF, Items.SUGAR, "Toggle Speed III for you.", (s, t) -> {
            boolean on = !s.hasEffect(MobEffects.SPEED);
            toggleEffect(s, MobEffects.SPEED, "speed", 2);
            return "Speed boost " + (on ? "on" : "off") + ".";
        });
        add("god", "God mode", Kind.SELF, Items.ENCHANTED_GOLDEN_APPLE, "Toggle: heavy resistance and regeneration.", (s, t) -> {
            if (s.hasEffect(MobEffects.RESISTANCE)) {
                cmd("effect clear " + s.getUUID() + " minecraft:resistance");
                cmd("effect clear " + s.getUUID() + " minecraft:regeneration");
                return "God mode off.";
            }
            cmd("effect give " + s.getUUID() + " minecraft:resistance infinite 4 true");
            cmd("effect give " + s.getUUID() + " minecraft:regeneration infinite 4 true");
            return "God mode on.";
        });
        add("healme", "Heal me", Kind.SELF, Items.APPLE, "Full health and food for you.", (s, t) -> {
            cmd("power heal " + n(s)); return "Healed.";
        });

        // ---------- server tools ----------
        add("day", "Set day", Kind.SERVER, Items.SUNFLOWER, "Time to day.", (s, t) -> {
            cmd("time set day"); return "It is day.";
        });
        add("night", "Set night", Kind.SERVER, Items.COAL, "Time to night.", (s, t) -> {
            cmd("time set night"); return "It is night.";
        });
        add("clearweather", "Clear weather", Kind.SERVER, Items.WATER_BUCKET, "Stops rain and storms.", (s, t) -> {
            cmd("weather clear"); return "Weather cleared.";
        });
        add("gatherall", "Gather everyone", Kind.SERVER, Items.BELL, "Teleports every player to you.", (s, t) -> {
            cmd("tp @a " + s.getUUID()); return "Everyone is with you.";
        });
        add("cleardrops", "Clear dropped items", Kind.SERVER, Items.HOPPER, "Removes items lying on the ground.", (s, t) -> {
            cmd("kill @e[type=minecraft:item]"); return "Dropped items cleared.";
        });
        add("smithing", "Block smithing tables", Kind.SERVER, Items.SMITHING_TABLE, "Toggle: nobody can use smithing tables.", (s, t) -> {
            PowerEngine.config.blockSmithing = !PowerEngine.config.blockSmithing;
            PowerEngine.config.save();
            return "Smithing tables are now " + (PowerEngine.config.blockSmithing ? "BLOCKED" : "allowed") + ".";
        });
        add("saveall", "Save everything", Kind.SERVER, Items.WRITABLE_BOOK, "World, config and player data.", (s, t) -> {
            PowerEngine.store.save();
            PowerEngine.config.save();
            cmd("save-all");
            return "Saved.";
        });
    }

    static Tool byId(String id) {
        for (Tool t : TOOLS) if (t.id.equals(id)) return t;
        return null;
    }

    /** Runs a tool for a staff member and tells them what happened. */
    static void use(ServerPlayer staff, Tool tool, ServerPlayer target) {
        if (tool.kind == Kind.PLAYER && target == null) {
            PowerEngine.tell(staff, "Pick a player.", ChatFormatting.RED);
            return;
        }
        String msg = tool.run.go(staff, target);
        StaffLog.add(staff.getName().getString(), tool.label + (target == null ? "" : " on " + target.getName().getString()));
        if (msg != null) PowerEngine.tell(staff, msg, ChatFormatting.GREEN);
    }

    /** /staff <tool> [player] for every tool. */
    static void addTo(LiteralArgumentBuilder<CommandSourceStack> staff) {
        for (Tool tool : TOOLS) {
            LiteralArgumentBuilder<CommandSourceStack> node = Commands.literal(tool.id);
            if (tool.kind == Kind.PLAYER) {
                node.then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                    use(ctx.getSource().getPlayerOrException(), tool, EntityArgument.getPlayer(ctx, "player"));
                    return 1;
                }));
            } else {
                node.executes(ctx -> {
                    use(ctx.getSource().getPlayerOrException(), tool, null);
                    return 1;
                });
            }
            staff.then(node);
        }
        StaffLog.addTo(staff);
    }

    /** /sp <player> spectates, /sp alone returns. */
    static void registerRoots(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("sp").requires(Compat.admin())
                .executes(ctx -> {
                    use(ctx.getSource().getPlayerOrException(), byId("unspectate"), null);
                    return 1;
                })
                .then(Commands.argument("player", EntityArgument.player()).executes(ctx -> {
                    use(ctx.getSource().getPlayerOrException(), byId("spectate"), EntityArgument.getPlayer(ctx, "player"));
                    return 1;
                })));
    }
}
