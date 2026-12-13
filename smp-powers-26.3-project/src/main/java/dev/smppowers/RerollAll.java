package dev.smppowers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** /rerollall: everyone gets a new random power from a chosen pool and goes to a chosen start level, 1 by default (offline players too). */
final class RerollAll {
    private RerollAll() {}

    private static final Random R = new Random();

    /** The powers that can be drawn. Empty setting = every normal power. */
    static List<Power> pool() {
        List<Power> out = new ArrayList<>();
        List<String> ids = PowerEngine.config.rerollPool;
        if (ids != null) for (String id : ids) {
            Power p = Power.byId(id);
            if (p != null && !out.contains(p)) out.add(p);
        }
        if (out.isEmpty()) for (Power p : Power.values()) if (!p.hidden()) out.add(p);
        return out;
    }

    private static boolean inPool(Power p) {
        List<String> ids = PowerEngine.config.rerollPool;
        if (ids == null || ids.isEmpty()) return !p.hidden();
        return ids.contains(p.id());
    }

    private static void setPool(List<Power> list) {
        PowerEngine.config.rerollPool = new ArrayList<>();
        for (Power p : list) PowerEngine.config.rerollPool.add(p.id());
        PowerEngine.config.save();
    }

    private static void toggle(Power p) {
        List<Power> cur = new ArrayList<>();
        for (Power x : Power.values()) if (inPool(x)) cur.add(x);
        if (cur.contains(p)) cur.remove(p);
        else cur.add(p);
        if (cur.isEmpty()) return; // never allow an empty pool
        setPool(cur);
    }

    static AdminGui.Page controlPage() {
        final boolean[] armed = { false };
        return new AdminGui.Page() {
            @Override public String title() { return "Reroll everyone"; }
            @Override public boolean controls() { return false; }
            @Override public String theme() { return armed[0] ? "RED" : "ORANGE"; }

            @Override
            public void render(AdminGui.Menu m) {
                int slot = 0;
                int count = 0;
                for (Power pw : Power.values()) {
                    if (slot >= AdminGui.GRID_SLOTS.length) break;
                    boolean on = inPool(pw);
                    if (on) count++;
                    List<String> lore = new ArrayList<>();
                    lore.add(on ? "IN THE POOL" : "NOT in the pool");
                    lore.add("Click to " + (on ? "remove" : "add") + ".");
                    if (pw.hidden()) lore.add("SECRET power");
                    ItemStack it = AdminGui.icon(on ? AdminGui.itemFor(pw) : Items.BARRIER,
                            on ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY, (on ? "+ " : "- ") + pw.display, lore.toArray(new String[0]));
                    m.put(AdminGui.GRID_SLOTS[slot++], on ? AdminGui.glint(it) : it, (v, b, sh) -> {
                        armed[0] = false;
                        toggle(pw);
                        m.refresh();
                    });
                }
                int total = PowerEngine.store.all().size();
                m.put(4, AdminGui.glint(AdminGui.icon(Items.TOTEM_OF_UNDYING, ChatFormatting.GOLD, "REROLL EVERYONE",
                        "Pick the powers that can show up.", "Then press START.", "", count + " powers in the pool.",
                        total + " players saved (online and offline).")), null);
                m.put(46, AdminGui.icon(AdminGui.named("LIME_CONCRETE", Items.EMERALD_BLOCK), ChatFormatting.GREEN, "Add all normal powers", "Click"), (v, b, sh) -> {
                    armed[0] = false;
                    List<Power> l = new ArrayList<>();
                    for (Power x : Power.values()) if (!x.hidden()) l.add(x);
                    setPool(l);
                    m.refresh();
                });
                m.put(47, AdminGui.icon(AdminGui.named("PURPLE_CONCRETE", Items.AMETHYST_BLOCK), ChatFormatting.LIGHT_PURPLE, "Add everything", "Includes secret powers.", "Click"), (v, b, sh) -> {
                    armed[0] = false;
                    setPool(new ArrayList<>(List.of(Power.values())));
                    m.refresh();
                });
                int sl = PowerEngine.config.rerollStartLevel;
                m.put(48, AdminGui.glint(AdminGui.icon(Items.EXPERIENCE_BOTTLE, ChatFormatting.GREEN, "START LEVEL: " + sl,
                        "Everyone starts at this level after the reroll.", "Click: +1 (back to 1 after " + PowerEngine.config.maxLevel + ")", "Shift-click: -1")), (v, b, sh) -> {
                            armed[0] = false;
                            int max = PowerEngine.config.maxLevel;
                            int cur = PowerEngine.config.rerollStartLevel;
                            cur = sh ? (cur <= 1 ? max : cur - 1) : (cur >= max ? 1 : cur + 1);
                            PowerEngine.config.rerollStartLevel = cur;
                            PowerEngine.config.save();
                            m.refresh();
                        });
                m.put(51, AdminGui.icon(Items.ARROW, ChatFormatting.YELLOW, "Back"), (v, b, sh) -> m.go(AdminGui.mainPage()));
                if (!armed[0]) {
                    m.put(49, AdminGui.glint(AdminGui.icon(Items.EMERALD_BLOCK, ChatFormatting.GREEN, "START",
                            "Everyone gets a new random power.", "Everyone is set to level " + PowerEngine.config.rerollStartLevel + ".", "", "Click, then click again to confirm.")), (v, b, sh) -> {
                                armed[0] = true;
                                m.refresh();
                            });
                } else {
                    m.put(49, AdminGui.glint(AdminGui.icon(Items.REDSTONE_BLOCK, ChatFormatting.RED, "CLICK AGAIN TO CONFIRM",
                            "This sets EVERY player to level " + PowerEngine.config.rerollStartLevel, "(online and offline) and cannot be undone.")), (v, b, sh) -> {
                                armed[0] = false;
                                m.navigated = true;
                                if (PowerEngine.server != null) PowerEngine.server.execute(() -> {
                                    v.closeContainer();
                                    run(v);
                                });
                            });
                }
            }
        };
    }

    private static Power pick(List<Power> pool) {
        int total = 0;
        for (Power p : pool) total += Math.max(1, PowerEngine.config.powerWeights.getOrDefault(p.id(), 1));
        int roll = R.nextInt(total);
        for (Power p : pool) {
            roll -= Math.max(1, PowerEngine.config.powerWeights.getOrDefault(p.id(), 1));
            if (roll < 0) return p;
        }
        return pool.get(0);
    }

    /** Rerolls everyone saved in players.json. Online players see the animation, offline players see it when they join. */
    static void run(ServerPlayer admin) {
        run(admin, PowerEngine.config.rerollStartLevel);
    }

    static void run(ServerPlayer admin, int startLevel) {
        if (PowerEngine.server == null) return;
        final int lvl = Math.max(1, Math.min(PowerEngine.config.maxLevel, startLevel));
        List<Power> pool = pool();
        int online = 0, offline = 0;
        List<Object[]> shows = new ArrayList<>();
        for (Map.Entry<String, PlayerData> e : new ArrayList<>(PowerEngine.store.all().entrySet())) {
            PlayerData d = e.getValue();
            UUID id;
            try {
                id = UUID.fromString(e.getKey());
            } catch (Exception ex) {
                continue;
            }
            Power pw = pick(pool);
            ServerPlayer sp = PowerEngine.server.getPlayerList().getPlayer(id);
            if (sp != null) {
                PowerEngine.assignPower(sp, pw, false);
                PowerEngine.data(sp).level = lvl;
                shows.add(new Object[] { sp, pw });
                online++;
            } else {
                d.power = pw.id();
                d.level = lvl;
                d.charge = 0;
                d.abilityReadyAt = 0;
                d.tideUltimate = null;
                if (d.slotReadyAt != null) java.util.Arrays.fill(d.slotReadyAt, 0L);
                d.reveal = true;
                offline++;
            }
        }
        PowerEngine.store.save();
        for (Object[] s : shows) {
            ServerPlayer sp = (ServerPlayer) s[0];
            Power pw = (Power) s[1];
            PowerEngine.tell(sp, "EVERYONE IS BEING REROLLED!", ChatFormatting.GOLD);
            Shows.reveal(sp, pw);
        }
        if (admin != null) {
            PowerEngine.tell(admin, "Rerolled " + online + " online and " + offline + " offline players. Everyone is level " + lvl + ".", ChatFormatting.GREEN);
        }
    }
}
