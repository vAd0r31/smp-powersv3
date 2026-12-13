package dev.smppowers;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** /staff: one chest menu for the staff commands (events, everyone, weapon cooldowns, duels, quick player actions). */
final class StaffGui {
    private StaffGui() {}

    private static AdminGui.Page pg(String title, String theme, Consumer<AdminGui.Menu> r) {
        return new AdminGui.Page() {
            @Override public String title() { return title; }
            @Override public boolean controls() { return false; }
            @Override public String theme() { return theme; }
            @Override public void render(AdminGui.Menu m) { r.accept(m); }
        };
    }

    static void open(ServerPlayer p) {
        AdminGui.open(p, home());
    }

    private static List<ServerPlayer> online() {
        return PowerEngine.server == null ? new ArrayList<>() : new ArrayList<>(PowerEngine.server.getPlayerList().getPlayers());
    }

    /** Runs a command as the server and tells the staff member it happened. */
    private static void run(ServerPlayer v, String cmd, String done) {
        Fx.cmd(cmd);
        PowerEngine.tell(v, done, ChatFormatting.GREEN);
    }

    static AdminGui.Page home() {
        return pg("Staff tools", "PURPLE", m -> {
            m.put(10, AdminGui.glint(AdminGui.icon(Items.CLOCK, ChatFormatting.GOLD, "Events",
                    "Double charge, no cooldowns", "or random powers for a while.")), (v, b, sh) -> m.go(events()));
            m.put(12, AdminGui.icon(Items.PLAYER_HEAD, ChatFormatting.GREEN, "Player actions",
                    "Heal, clear effects, freeze,", "full charge, random power..."), (v, b, sh) -> m.go(pickPlayer()));
            m.put(14, AdminGui.icon(Items.BEACON, ChatFormatting.AQUA, "Everyone online",
                    "Full charge, heal, clear cooldowns", "for all players at once."), (v, b, sh) -> m.go(everyone()));
            m.put(16, AdminGui.icon(Items.MACE, ChatFormatting.RED, "Mace and lunge cooldowns",
                    "Turn on or off and set seconds."), (v, b, sh) -> m.go(weapons()));
            m.put(22, AdminGui.icon(Items.DIAMOND_SWORD, ChatFormatting.YELLOW, "Duel",
                    "Pick two players for a fair 1v1."), (v, b, sh) -> m.go(duelFirst()));
            m.put(24, AdminGui.glint(AdminGui.icon(Items.NETHER_STAR, ChatFormatting.GOLD, "All staff tools (" + StaffTools.TOOLS.size() + ")",
                    "Every tool in one place.", "Each one is also a command:", "/staff <tool> [player]")), (v, b, sh) -> m.go(allTools(0)));
            m.put(32, AdminGui.glint(AdminGui.icon(Items.EXPERIENCE_BOTTLE, ChatFormatting.GREEN,
                    "New player level: " + PowerEngine.config.newPlayerLevel, "The level someone gets the", "first time they ever join.", "",
                    "Left click: +1", "Right click: -1", "Also /power startlevel <n>")), (v, b, sh) -> {
                        Config c = PowerEngine.config;
                        c.newPlayerLevel = Math.max(1, Math.min(c.maxLevel, c.newPlayerLevel + (b == 1 ? -1 : 1)));
                        c.save();
                        m.refresh();
                    });
            m.put(18, AdminGui.icon(Items.WRITABLE_BOOK, ChatFormatting.WHITE, "Staff log", "Who used which staff tool.", "Also saved in staff-log.txt."), (v, b, sh) -> m.go(logPage()));
            m.put(20, AdminGui.icon(Items.CLOCK, ChatFormatting.GOLD, "Scheduled events", "Events that start by themselves", "every day at a set time."), (v, b, sh) -> m.go(schedulePage()));
            m.put(28, AdminGui.icon(Items.TOTEM_OF_UNDYING, ChatFormatting.LIGHT_PURPLE, "Reroll everyone",
                    "Animation, pool and start level."), (v, b, sh) -> m.go(RerollAll.controlPage()));
            m.put(30, AdminGui.icon(Items.ANVIL, ChatFormatting.GOLD, "Full admin panel",
                    "Balance, settings, items."), (v, b, sh) -> AdminGui.open(v));
            m.put(37, AdminGui.icon(Items.GLASS, ChatFormatting.GRAY, "Vanish ON", "You turn invisible (no particles)."),
                    (v, b, sh) -> run(v, "effect give " + v.getUUID() + " minecraft:invisibility infinite 0 true", "Vanish on."));
            m.put(38, AdminGui.icon(Items.GLASS_BOTTLE, ChatFormatting.WHITE, "Vanish OFF"),
                    (v, b, sh) -> run(v, "effect clear " + v.getUUID() + " minecraft:invisibility", "Vanish off."));
            m.put(40, AdminGui.icon(Items.ENDER_EYE, ChatFormatting.AQUA, "Spectator"),
                    (v, b, sh) -> run(v, "gamemode spectator " + v.getUUID(), "Spectator mode."));
            m.put(41, AdminGui.icon(Items.GRASS_BLOCK, ChatFormatting.GREEN, "Survival"),
                    (v, b, sh) -> run(v, "gamemode survival " + v.getUUID(), "Survival mode."));
            m.put(42, AdminGui.icon(Items.DIAMOND_PICKAXE, ChatFormatting.YELLOW, "Creative"),
                    (v, b, sh) -> run(v, "gamemode creative " + v.getUUID(), "Creative mode."));
            m.put(34, AdminGui.icon(Items.BOOK, ChatFormatting.WHITE, "Tip",
                    "Same as the commands:", "/powerevent, /duel, /weaponcd", "and /power heal, clearfx, freeze."), null);
        });
    }

    // ---------- every tool ----------

    private static AdminGui.Page allTools(int page) {
        return pg("Staff all tools", "PURPLE", m -> {
            int per = 36;
            int from = page * per;
            for (int i = 0; i < per && from + i < StaffTools.TOOLS.size(); i++) {
                final StaffTools.Tool tool = StaffTools.TOOLS.get(from + i);
                String how = tool.kind == StaffTools.Kind.PLAYER ? "Click, then pick a player." : "Click to use.";
                ChatFormatting col = tool.kind == StaffTools.Kind.PLAYER ? ChatFormatting.GREEN
                        : tool.kind == StaffTools.Kind.SELF ? ChatFormatting.AQUA : ChatFormatting.GOLD;
                m.put(i, AdminGui.icon(tool.icon, col, tool.label, tool.desc, how, "Command: /staff " + tool.id
                        + (tool.kind == StaffTools.Kind.PLAYER ? " <player>" : "")), (v, b, sh) -> {
                            if (tool.kind == StaffTools.Kind.PLAYER) m.go(pickFor(tool, page));
                            else StaffTools.use(v, tool, null);
                        });
            }
            if (page > 0) m.put(45, AdminGui.icon(Items.ARROW, ChatFormatting.YELLOW, "Previous page"), (v, b, sh) -> m.go(allTools(page - 1)));
            if (from + per < StaffTools.TOOLS.size()) m.put(53, AdminGui.icon(Items.ARROW, ChatFormatting.YELLOW, "Next page"), (v, b, sh) -> m.go(allTools(page + 1)));
            m.put(47, AdminGui.icon(Items.BOOK, ChatFormatting.WHITE, "Colors", "Green: needs a player", "Aqua: affects you", "Gold: whole server"), null);
            AdminGui.back(m, home());
        });
    }

    private static AdminGui.Page pickFor(StaffTools.Tool tool, int back) {
        return pg("Staff " + tool.label, "LIME", m -> {
            int i = 0;
            for (ServerPlayer p : online()) {
                if (i >= 45) break;
                final UUID id = p.getUUID();
                m.put(i++, AdminGui.icon(Items.PLAYER_HEAD, ChatFormatting.GREEN, p.getName().getString(), "Click: " + tool.label), (v, b, sh) -> {
                    ServerPlayer t = byName(p.getName().getString());
                    StaffTools.use(v, tool, t);
                });
            }
            AdminGui.back(m, allTools(back));
        });
    }

    // ---------- events ----------

    private static AdminGui.Page events() {
        return pg("Staff events", "ORANGE", m -> {
            String[][] types = {
                    { "doublecharge", "Double charge", "Ultimates charge twice as fast." },
                    { "nocooldown", "No cooldowns", "Abilities are always ready." },
                    { "randompower", "Random powers", "New power every minute." },
                    { "chargerush", "Charge rush", "Charge fills 2% every second." },
                    { "speedrush", "Speed rush", "Speed II and Jump Boost II." },
                    { "lowgravity", "Low gravity", "Everyone floats and jumps high." },
                    { "glowing", "Glowing", "Everyone glows, no hiding." },
                    { "regenfest", "Regen fest", "Everyone regenerates." },
                    { "nightvision", "Night vision", "See in the dark." } };
            int[] slots = { 10, 12, 14, 16, 28, 30, 32, 34, 22 };
            for (int i = 0; i < types.length; i++) {
                final String type = types[i][0];
                final String label = types[i][1];
                m.put(slots[i], AdminGui.glint(AdminGui.icon(Items.NETHER_STAR, ChatFormatting.GOLD, label, types[i][2], "",
                        "Left click: 10 minutes", "Right click: 5 minutes", "Shift click: 30 minutes")), (v, b, sh) -> {
                            int mm = sh ? 30 : (b == 1 ? 5 : 10);
                            run(v, "powerevent start " + type + " " + mm, label + " started for " + mm + " minutes.");
                        });
            }
            m.put(40, AdminGui.icon(Items.BARRIER, ChatFormatting.RED, "Stop the event"),
                    (v, b, sh) -> run(v, "powerevent stop", "Event stopped."));
            m.put(46, AdminGui.icon(Items.CLOCK, ChatFormatting.GOLD, "Scheduled events"), (v, b, sh) -> m.go(schedulePage()));
            AdminGui.back(m, home());
        });
    }

    private static AdminGui.Page schedulePage() {
        return pg("Staff schedule", "ORANGE", m -> {
            List<String> sch = PowerEngine.config.schedule;
            for (int i = 0; i < sch.size() && i < 36; i++) {
                final int idx = i;
                m.put(i, AdminGui.icon(Items.CLOCK, ChatFormatting.YELLOW, sch.get(i), "Every day, server time.", "Click to remove."), (v, b, sh) -> {
                    if (idx < sch.size()) sch.remove(idx);
                    PowerEngine.config.save();
                    m.refresh();
                });
            }
            m.put(45, AdminGui.icon(Items.BOOK, ChatFormatting.WHITE, "Add one with a command",
                    "/powerevent schedule add 18:00", "doublecharge 30", "(time is server time, 24 hour)"), null);
            AdminGui.back(m, events());
        });
    }

    private static AdminGui.Page logPage() {
        return pg("Staff log", "GRAY", m -> {
            List<String> rows = StaffLog.recent(45);
            for (int i = 0; i < rows.size(); i++) {
                String r = rows.get(rows.size() - 1 - i);
                m.put(i, AdminGui.icon(Items.PAPER, ChatFormatting.WHITE, r.length() > 60 ? r.substring(0, 60) + "..." : r,
                        r.length() > 60 ? r.substring(60, Math.min(r.length(), 120)) : "Newest first."), null);
            }
            if (rows.isEmpty()) m.put(22, AdminGui.icon(Items.BARRIER, ChatFormatting.GRAY, "Nothing logged yet"), null);
            AdminGui.back(m, home());
        });
    }

    // ---------- everyone ----------

    private static AdminGui.Page everyone() {
        return pg("Staff everyone", "CYAN", m -> {
            m.put(10, AdminGui.icon(Items.NETHER_STAR, ChatFormatting.GOLD, "Full charge for all"), (v, b, sh) ->
                    run(v, "power fullcharge all", "Everyone online is at 100% charge."));
            m.put(12, AdminGui.icon(Items.GOLDEN_APPLE, ChatFormatting.GREEN, "Heal and feed all"), (v, b, sh) -> {
                for (ServerPlayer o : online()) {
                    Fx.cmd("power heal " + o.getName().getString());
                }
                PowerEngine.tell(v, "Healed everyone.", ChatFormatting.GREEN);
            });
            m.put(14, AdminGui.icon(Items.CLOCK, ChatFormatting.AQUA, "Clear all cooldowns"), (v, b, sh) -> {
                for (ServerPlayer o : online()) {
                    Fx.cmd("power cooldown reset " + o.getName().getString());
                }
                PowerEngine.tell(v, "Everyone's cooldowns were cleared.", ChatFormatting.GREEN);
            });
            m.put(16, AdminGui.icon(Items.MILK_BUCKET, ChatFormatting.WHITE, "Clear all effects"), (v, b, sh) -> {
                for (ServerPlayer o : online()) {
                    Fx.cmd("power clearfx " + o.getName().getString());
                }
                PowerEngine.tell(v, "Cleared effects and running abilities for everyone.", ChatFormatting.GREEN);
            });
            m.put(20, AdminGui.icon(Items.DRAGON_HEAD, ChatFormatting.RED, "Everyone max level",
                    "Max level and full charge", "for everyone online."), (v, b, sh) ->
                    run(v, "power maxall", "Everyone online is max level."));
            AdminGui.back(m, home());
        });
    }

    // ---------- weapons ----------

    private static AdminGui.Page weapons() {
        return pg("Staff weapons", "RED", m -> {
            Config c = PowerEngine.config;
            m.put(4, AdminGui.glint(AdminGui.icon(c.weaponCdEnabled ? Items.EMERALD : Items.COAL,
                    c.weaponCdEnabled ? ChatFormatting.GREEN : ChatFormatting.RED,
                    "Weapon cooldowns: " + (c.weaponCdEnabled ? "ON" : "OFF"), "Click to switch.")), (v, b, sh) -> {
                        c.weaponCdEnabled = !c.weaponCdEnabled;
                        c.save();
                        m.refresh();
                    });
            double[] secs = { 0, 3, 5, 10, 15, 30 };
            for (int r = 0; r < 2; r++) {
                final boolean mace = r == 0;
                m.put(18 + r * 18, AdminGui.glint(AdminGui.icon(mace ? Items.MACE : AdminGui.named("IRON_SPEAR", Items.TRIDENT), ChatFormatting.GOLD,
                        mace ? "Mace" : "Lunge (spear)", "Now: " + (mace ? c.maceCooldown : c.spearCooldown) + " seconds",
                        "0 means no cooldown.")), null);
                for (int k = 0; k < secs.length; k++) {
                    final double sv = secs[k];
                    m.put(20 + r * 18 + k, AdminGui.icon(Items.CLOCK, ChatFormatting.YELLOW, (sv == 0 ? "None" : (int) sv + " seconds")),
                            (v, b, sh) -> {
                                if (mace) c.maceCooldown = sv;
                                else c.spearCooldown = sv;
                                c.save();
                                m.refresh();
                            });
                }
            }
            AdminGui.back(m, home());
        });
    }

    // ---------- duel ----------

    private static AdminGui.Page duelFirst() {
        return pg("Staff duel: first player", "YELLOW", m -> {
            int i = 0;
            for (ServerPlayer p : online()) {
                if (i >= 45) break;
                final String name = p.getName().getString();
                m.put(i++, AdminGui.icon(Items.PLAYER_HEAD, ChatFormatting.GREEN, name, "Click to pick as player 1."),
                        (v, b, sh) -> m.go(duelSecond(name)));
            }
            m.put(53, AdminGui.icon(Items.BARRIER, ChatFormatting.RED, "End the current duel"),
                    (v, b, sh) -> run(v, "duel end", "Duel ended."));
            m.put(45, AdminGui.glint(AdminGui.icon(Staff.forceWatch ? Items.EMERALD : Items.COAL,
                    Staff.forceWatch ? ChatFormatting.GREEN : ChatFormatting.RED,
                    "Force others to spectate: " + (Staff.forceWatch ? "ON" : "OFF"),
                    "When ON, starting a duel puts every", "other player in spectator mode watching it.",
                    "They get their game mode back after.", "Click to switch.")), (v, b, sh) -> {
                        Staff.forceWatch = !Staff.forceWatch;
                        m.refresh();
                    });
            AdminGui.back(m, home());
        });
    }

    private static AdminGui.Page duelSecond(String first) {
        return pg("Staff duel: second player", "YELLOW", m -> {
            int i = 0;
            for (ServerPlayer p : online()) {
                if (i >= 45) break;
                final String name = p.getName().getString();
                if (name.equals(first)) continue;
                m.put(i++, AdminGui.icon(Items.PLAYER_HEAD, ChatFormatting.GREEN, name, first + " vs " + name, "Click to start."),
                        (v, b, sh) -> {
                            run(v, "duel start " + first + " " + name, "Duel started: " + first + " vs " + name + ".");
                            m.go(home());
                        });
            }
            AdminGui.back(m, duelFirst());
        });
    }

    // ---------- single player actions ----------

    private static AdminGui.Page pickPlayer() {
        return pg("Staff pick player", "LIME", m -> {
            int i = 0;
            for (ServerPlayer p : online()) {
                if (i >= 45) break;
                final String name = p.getName().getString();
                Power pw = PowerEngine.powerOf(p);
                PlayerData d = PowerEngine.data(p);
                m.put(i++, AdminGui.icon(Items.PLAYER_HEAD, ChatFormatting.GREEN, name,
                        "Power: " + (pw == null ? "none" : pw.display), "Level " + d.level + "   Charge " + d.charge + "%",
                        d.frozen ? "FROZEN" : "Click for actions"), (v, b, sh) -> m.go(actions(name)));
            }
            AdminGui.back(m, home());
        });
    }

    private static AdminGui.Page actions(String name) {
        return pg("Staff actions: " + name, "LIME", m -> {
            m.put(4, AdminGui.icon(Items.PLAYER_HEAD, ChatFormatting.GREEN, name), null);
            m.put(19, AdminGui.icon(Items.GOLDEN_APPLE, ChatFormatting.GREEN, "Heal and feed"), (v, b, sh) ->
                    run(v, "power heal " + name, "Healed " + name + "."));
            m.put(20, AdminGui.icon(Items.MILK_BUCKET, ChatFormatting.WHITE, "Clear effects", "Also stops running abilities."), (v, b, sh) ->
                    run(v, "power clearfx " + name, "Cleared " + name + "."));
            m.put(21, AdminGui.icon(Items.ENDER_PEARL, ChatFormatting.LIGHT_PURPLE, "Random power", "From the reroll pool."), (v, b, sh) ->
                    run(v, "power random " + name, name + " got a new random power."));
            m.put(22, AdminGui.icon(Items.NETHER_STAR, ChatFormatting.GOLD, "Full charge"), (v, b, sh) ->
                    run(v, "power fullcharge " + name, name + " is at 100% charge."));
            m.put(23, AdminGui.icon(Items.CLOCK, ChatFormatting.AQUA, "Clear cooldowns"), (v, b, sh) ->
                    run(v, "power cooldown reset " + name, "Cleared cooldowns for " + name + "."));
            m.put(24, AdminGui.icon(Items.PACKED_ICE, ChatFormatting.AQUA, "Freeze or unfreeze abilities"), (v, b, sh) ->
                    run(v, "power freeze " + name, "Toggled freeze for " + name + "."));
            m.put(25, AdminGui.icon(Items.REDSTONE, ChatFormatting.RED, "Reset to level 1"), (v, b, sh) ->
                    run(v, "power reset " + name, "Reset " + name + "."));
            m.put(31, AdminGui.icon(Items.SPYGLASS, ChatFormatting.YELLOW, "Inspect", "Sends their info in chat."), (v, b, sh) ->
                    run(v, "execute as " + v.getUUID() + " run power inspect " + name, "Inspecting " + name + "."));
            m.put(37, AdminGui.glint(AdminGui.icon(Items.CHEST, ChatFormatting.GOLD, "See inventory",
                    "Left click an item: take it.", "Right click: delete it.")), (v, b, sh) -> {
                        ServerPlayer t = byName(name);
                        if (t == null) PowerEngine.tell(v, name + " is offline.", ChatFormatting.RED);
                        else m.go(invsee(t.getUUID(), name, false));
                    });
            m.put(38, AdminGui.glint(AdminGui.icon(Items.ENDER_CHEST, ChatFormatting.DARK_PURPLE, "See ender chest",
                    "Left click an item: take it.", "Right click: delete it.")), (v, b, sh) -> {
                        ServerPlayer t = byName(name);
                        if (t == null) PowerEngine.tell(v, name + " is offline.", ChatFormatting.RED);
                        else m.go(invsee(t.getUUID(), name, true));
                    });
            m.put(41, AdminGui.icon(Items.ENDER_EYE, ChatFormatting.LIGHT_PURPLE, "Spectate them",
                    "You go into spectator mode and follow", "them. Sneak to stop. Use Survival or", "Creative on /staff to go back."), (v, b, sh) -> {
                        Fx.cmd("gamemode spectator " + v.getUUID());
                        Fx.cmd("spectate " + name + " " + v.getUUID());
                        v.closeContainer();
                    });
            m.put(39, AdminGui.icon(Items.ENDER_PEARL, ChatFormatting.AQUA, "Teleport to them"), (v, b, sh) ->
                    run(v, "tp " + v.getUUID() + " " + name, "Teleported to " + name + "."));
            m.put(40, AdminGui.icon(Items.LEAD, ChatFormatting.AQUA, "Bring them to me"), (v, b, sh) ->
                    run(v, "tp " + name + " " + v.getUUID(), "Brought " + name + " to you."));
            m.put(42, AdminGui.icon(Items.LAVA_BUCKET, ChatFormatting.RED, "Clear inventory", "SHIFT click to confirm."), (v, b, sh) -> {
                if (!sh) PowerEngine.tell(v, "Shift click to confirm clearing " + name + "'s inventory.", ChatFormatting.RED);
                else run(v, "clear " + name, "Cleared " + name + "'s inventory.");
            });
            m.put(43, AdminGui.icon(Items.WITHER_SKELETON_SKULL, ChatFormatting.DARK_RED, "Kill", "SHIFT click to confirm."), (v, b, sh) -> {
                if (!sh) PowerEngine.tell(v, "Shift click to confirm killing " + name + ".", ChatFormatting.RED);
                else run(v, "kill " + name, "Killed " + name + ".");
            });
            AdminGui.back(m, pickPlayer());
        });
    }

    private static ServerPlayer byName(String name) {
        return PowerEngine.server == null ? null : PowerEngine.server.getPlayerList().getPlayerByName(name);
    }

    /** Live view of a player's inventory or ender chest. Left click takes the item, right click deletes it. */
    static AdminGui.Page invsee(UUID id, String name, boolean ender) {
        return pg((ender ? "Staff ender chest: " : "Staff inventory: ") + name, ender ? "PURPLE" : "YELLOW", m -> {
            ServerPlayer t = PowerEngine.server == null ? null : PowerEngine.server.getPlayerList().getPlayer(id);
            if (t == null) {
                m.put(22, AdminGui.icon(Items.BARRIER, ChatFormatting.RED, name + " is offline"), null);
                AdminGui.back(m, actions(name));
                return;
            }
            if (ender) {
                for (int i = 0; i < 27; i++) {
                    final int slot = i;
                    ItemStack st = t.getEnderChestInventory().getItem(slot);
                    if (st.isEmpty()) continue;
                    m.put(slot, st.copy(), (v, b, sh) -> {
                        ItemStack cur = t.getEnderChestInventory().getItem(slot);
                        if (cur.isEmpty()) return;
                        if (b == 0) PowerEngine.giveOrDrop(v, cur.copy());
                        t.getEnderChestInventory().setItem(slot, ItemStack.EMPTY);
                        m.refresh();
                    });
                }
            } else {
                // main inventory rows 9-35 on the top three rows, hotbar 0-8 on the fourth
                for (int i = 0; i < 36; i++) {
                    final int slot = i;
                    final int pos = i < 9 ? 27 + i : i - 9;
                    ItemStack st = t.getInventory().getItem(slot);
                    if (st.isEmpty()) continue;
                    m.put(pos, st.copy(), (v, b, sh) -> {
                        ItemStack cur = t.getInventory().getItem(slot);
                        if (cur.isEmpty()) return;
                        if (b == 0) PowerEngine.giveOrDrop(v, cur.copy());
                        t.getInventory().setItem(slot, ItemStack.EMPTY);
                        m.refresh();
                    });
                }
                EquipmentSlot[] eq = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND };
                for (int k = 0; k < eq.length; k++) {
                    final EquipmentSlot es = eq[k];
                    ItemStack st = t.getItemBySlot(es);
                    if (st.isEmpty()) continue;
                    m.put(k < 4 ? 37 + k : 42, st.copy(), (v, b, sh) -> {
                        ItemStack cur = t.getItemBySlot(es);
                        if (cur.isEmpty()) return;
                        if (b == 0) PowerEngine.giveOrDrop(v, cur.copy());
                        t.setItemSlot(es, ItemStack.EMPTY);
                        m.refresh();
                    });
                }
            }
            m.put(53, AdminGui.icon(Items.COMPASS, ChatFormatting.YELLOW, "Refresh"), (v, b, sh) -> m.refresh());
            AdminGui.back(m, actions(name));
        });
    }
}
