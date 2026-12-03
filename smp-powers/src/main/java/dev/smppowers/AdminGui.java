package dev.smppowers;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

/**
 * Admin control panel: a normal chest menu that is built on the server, so nobody needs any mod.
 * Open it with /power gui (or /powergui). Every click presses a button; the two buttons in the bottom right
 * switch between + and - and between step x1 and x10.
 * Everything saves to config.json / players.json as you click.
 */
final class AdminGui {
    private AdminGui() {}

    interface Act { void run(ServerPlayer viewer, int button, boolean shift); }

    interface Page {
        String title();
        void render(Menu m);
        default boolean controls() { return true; }
        default String theme() { return themeFor(title()); }
    }

    /** A second color that goes well next to a page color. */
    static String accentFor(String t) {
        return switch (t) {
            case "PURPLE" -> "MAGENTA";
            case "MAGENTA" -> "PURPLE";
            case "LIGHT_BLUE" -> "CYAN";
            case "CYAN" -> "LIGHT_BLUE";
            case "BLUE" -> "LIGHT_BLUE";
            case "LIME" -> "GREEN";
            case "GREEN" -> "LIME";
            case "ORANGE" -> "YELLOW";
            case "YELLOW" -> "ORANGE";
            case "RED" -> "ORANGE";
            case "PINK" -> "MAGENTA";
            case "WHITE" -> "LIGHT_GRAY";
            default -> "WHITE";
        };
    }

    /** Border color of a page, picked from its title. */
    static String themeFor(String title) {
        String t = title.toLowerCase(Locale.ROOT);
        if (t.contains("secret") || t.contains("give")) return "MAGENTA";
        if (t.contains("tide")) return "LIGHT_BLUE";
        if (t.contains("player")) return "LIME";
        if (t.contains("balance") || t.contains("settings")) return "ORANGE";
        if (t.contains("guide") || t.contains("ability")) return "CYAN";
        if (t.contains("item") || t.contains("quick")) return "YELLOW";
        return "PURPLE";
    }

    private static final String[][] PANES = {
            { "RED", "B02E26" }, { "ORANGE", "F9801D" }, { "YELLOW", "FED83D" }, { "LIME", "80C71F" }, { "GREEN", "5E7C16" },
            { "CYAN", "169C9C" }, { "LIGHT_BLUE", "3AB3DA" }, { "BLUE", "3C44AA" }, { "PURPLE", "8932B8" }, { "MAGENTA", "C74EBD" },
            { "PINK", "F38BAA" }, { "WHITE", "F9FFFE" }, { "LIGHT_GRAY", "9D9D97" }, { "GRAY", "474F52" } };

    /** The glass pane color closest to a power's color. */
    static String paneFor(int rgb) {
        int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
        String best = "PURPLE";
        long bestD = Long.MAX_VALUE;
        for (String[] p : PANES) {
            int c = Integer.parseInt(p[1], 16);
            long dr = r - ((c >> 16) & 255), dg = g - ((c >> 8) & 255), db = b - (c & 255);
            long d = dr * dr + dg * dg + db * db;
            if (d < bestD) {
                bestD = d;
                best = p[0];
            }
        }
        return best;
    }

    private static final java.util.Map<String, Item> ITEMS = new java.util.HashMap<>();

    /** An item looked up by its field name in Items (so a missing one falls back instead of breaking the build). */
    private static java.util.Map<String, Item> byPath;

    /** Looks an item up by its registry name (the real list of items in the game), so it never depends on field names. */
    static Item byName(String path) {
        if (byPath == null) {
            byPath = new java.util.HashMap<>();
            try {
                for (Item it : net.minecraft.core.registries.BuiltInRegistries.ITEM) {
                    String k = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(it).toString();
                    byPath.put(k.startsWith("minecraft:") ? k.substring(10) : k, it);
                }
            } catch (Throwable t) {
                PowersMod.LOGGER.warn("item list lookup failed", t);
            }
        }
        return byPath.get(path.toLowerCase(Locale.ROOT));
    }

    static Item named(String field, Item fallback) {
        Item cached = ITEMS.get(field);
        if (cached != null) return cached;
        Item found = byName(field);
        if (found == null) {
            try {
                Object o = Items.class.getField(field).get(null);
                if (o instanceof Item it) found = it;
            } catch (Throwable ignored) {
                // use the fallback
            }
        }
        if (found == null) found = fallback;
        ITEMS.put(field, found);
        return found;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    static ItemStack glint(ItemStack s) {
        try {
            Object type = DataComponents.class.getField("ENCHANTMENT_GLINT_OVERRIDE").get(null);
            s.set((net.minecraft.core.component.DataComponentType) type, Boolean.TRUE);
        } catch (Throwable ignored) {
            // no glow, still works
        }
        return s;
    }

    static ItemStack filler(String color) {
        ItemStack s = new ItemStack(named(color + "_STAINED_GLASS_PANE", named("GLASS_PANE", Items.IRON_BARS)));
        s.set(DataComponents.CUSTOM_NAME, Component.literal(" "));
        return s;
    }

    static Page pagePw(String title, Power pw, Consumer<Menu> r) {
        final String th = paneFor(pw.color);
        return new Page() {
            @Override public String title() { return title; }
            @Override public String theme() { return th; }
            @Override public void render(Menu m) { r.accept(m); }
        };
    }

    /** Splits a sentence into short lore lines. */
    static String[] wrap(String text, int width) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String w : text.split(" ")) {
            if (cur.length() + w.length() + 1 > width && cur.length() > 0) {
                out.add(cur.toString());
                cur.setLength(0);
            }
            if (cur.length() > 0) cur.append(' ');
            cur.append(w);
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out.toArray(new String[0]);
    }

    static Page page(String title, Consumer<Menu> r) {
        return new Page() {
            @Override public String title() { return title; }
            @Override public void render(Menu m) { r.accept(m); }
        };
    }

    static void open(ServerPlayer p) {
        open(p, mainPage());
    }

    static void open(ServerPlayer p, Page pg) {
        p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new Menu(id, inv, pg), Component.literal(pg.title()).withStyle(ChatFormatting.DARK_PURPLE, ChatFormatting.BOLD)));
    }

    // ================= the menu itself =================

    static final class Menu extends AbstractContainerMenu {
        final SimpleContainer box = new SimpleContainer(54);
        final Act[] acts = new Act[54];
        final ServerPlayer viewer;
        final Page page;
        boolean navigated = false;
        boolean subtract = false;   // click mode: false = add, true = subtract
        boolean big = false;        // click step: false = x1, true = x10
        int lastTick = -1;
        int lastSlot = -1;

        Menu(int id, Inventory inv, Page page) {
            super(MenuType.GENERIC_9x6, id);
            this.page = page;
            this.viewer = (ServerPlayer) inv.player;
            for (int i = 0; i < 54; i++) addSlot(new Locked(this, box, i, 8 + (i % 9) * 18, 18 + (i / 9) * 18, i));
            for (int r = 0; r < 3; r++) {
                for (int c = 0; c < 9; c++) addSlot(new Locked(this, inv, 9 + r * 9 + c, 8 + c * 18, 140 + r * 18, -1));
            }
            for (int c = 0; c < 9; c++) addSlot(new Locked(this, inv, c, 8 + c * 18, 198, -1));
            page.render(this);
            if (page.controls()) controls();
            decorate();
        }

        /** Colored glass frame and a dark background behind every page. */
        void decorate() {
            ItemStack edge = filler(page.theme());
            ItemStack edge2 = filler(accentFor(page.theme()));
            ItemStack back = filler("BLACK");
            ItemStack dim = filler("GRAY");
            for (int i = 0; i < 54; i++) {
                if (!box.getItem(i).isEmpty()) continue;
                boolean border = i < 9 || i >= 45 || i % 9 == 0 || i % 9 == 8;
                int row = i / 9, col = i % 9;
                boolean corner = (row == 0 || row == 5) && (col == 0 || col == 8);
                ItemStack pick;
                if (corner) pick = edge2;
                else if (border) pick = ((row + col) % 2 == 0) ? edge : edge2;
                else pick = (row + col) % 2 == 0 ? back : dim;
                box.setItem(i, pick.copy());
            }
        }

        /** Two buttons on every page that switch what a click does (so no right-click or shift is needed). */
        void controls() {
            box.setItem(52, icon(subtract ? Items.REDSTONE : Items.EMERALD, subtract ? ChatFormatting.RED : ChatFormatting.GREEN,
                    "Click mode: " + (subtract ? "SUBTRACT (-)" : "ADD (+)"), "Click here to switch."));
            acts[52] = (v, b, sh) -> {
                subtract = !subtract;
                refresh();
            };
            box.setItem(53, icon(Items.CLOCK, ChatFormatting.YELLOW, "Step: " + (big ? "x10 (big)" : "x1 (normal)"), "Click here to switch."));
            acts[53] = (v, b, sh) -> {
                big = !big;
                refresh();
            };
        }

        void put(int slot, ItemStack s, Act a) {
            if (slot < 0 || slot >= 54) return;
            box.setItem(slot, s);
            acts[slot] = a;
        }

        /** Rebuilds the page after a value changed, without closing the window. */
        void refresh() {
            for (int i = 0; i < 54; i++) {
                box.setItem(i, ItemStack.EMPTY);
                acts[i] = null;
            }
            page.render(this);
            if (page.controls()) controls();
            decorate();
            resync();
        }

        /** Opens another page on the next tick (never while a click is still being processed). */
        void go(Page next) {
            navigated = true;
            ServerPlayer v = viewer;
            if (PowerEngine.server != null) PowerEngine.server.execute(() -> open(v, next));
        }

        void press(int slot) {
            Act a = acts[slot];
            if (a == null) return;
            int now = PowerEngine.now();
            if (now == lastTick && slot == lastSlot) return; // one click can be checked twice
            lastTick = now;
            lastSlot = slot;
            try {
                a.run(viewer, subtract ? 1 : 0, big);
            } catch (Exception e) {
                PowersMod.LOGGER.warn("admin gui click failed", e);
                PowerEngine.tell(viewer, "That click failed, see the server log.", ChatFormatting.RED);
            }
        }

        void resync() {
            for (String n : new String[] { "broadcastFullState", "sendAllDataToRemote" }) {
                try {
                    Method m = AbstractContainerMenu.class.getMethod(n);
                    m.invoke(this);
                    return;
                } catch (Throwable ignored) {
                    // try the next name
                }
            }
            broadcastChanges();
        }

        @Override
        public ItemStack quickMoveStack(Player player, int index) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }
    }

    /** A slot nobody can take from or put into. Trying to pick it up counts as pressing the button. */
    static final class Locked extends Slot {
        private final Menu menu;
        private final int idx;

        Locked(Menu menu, Container c, int i, int x, int y, int idx) {
            super(c, i, x, y);
            this.menu = menu;
            this.idx = idx;
        }

        @Override
        public boolean mayPlace(ItemStack s) {
            return false;
        }

        @Override
        public boolean mayPickup(Player p) {
            if (idx >= 0) menu.press(idx);
            return false;
        }
    }

    // ================= item helpers =================

    static ItemStack icon(Item item, ChatFormatting color, String name, String... lore) {
        ItemStack s = new ItemStack(item);
        s.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(color).withStyle(st -> st.withItalic(false).withBold(true)));
        List<Component> l = new ArrayList<>();
        for (String x : lore) l.add(Component.literal(x).withStyle(loreColor(x)).withStyle(st -> st.withItalic(false)));
        s.set(DataComponents.LORE, new ItemLore(l));
        return s;
    }

    static ChatFormatting loreColor(String x) {
        if (x.startsWith("Click") || x.startsWith("Use ")) return ChatFormatting.YELLOW;
        if (x.startsWith("SECRET") || x.startsWith("PERMANENT")) return ChatFormatting.LIGHT_PURPLE;
        if (x.startsWith("Ability:")) return ChatFormatting.AQUA;
        if (x.startsWith("Ultimate:")) return ChatFormatting.GOLD;
        if (x.startsWith("/ability") || x.startsWith("/domain") || x.startsWith("/ultimate")) return ChatFormatting.GREEN;
        if (x.startsWith("Power:") || x.startsWith("Now:") || x.startsWith("Level")) return ChatFormatting.WHITE;
        return ChatFormatting.GRAY;
    }

    static Item itemFor(Power pw) {
        return switch (pw) {
            case TIDE -> Items.WATER_BUCKET;
            case EMBER -> Items.BLAZE_POWDER;
            case GALE -> Items.FEATHER;
            case STONE -> Items.STONE;
            case FROST -> Items.SNOWBALL;
            case STORM -> Items.COPPER_INGOT;
            case SHADE -> Items.INK_SAC;
            case VITAL -> Items.GOLDEN_APPLE;
            case VENOM -> Items.SPIDER_EYE;
            case SMASH -> Items.MACE;
            case HUNTER -> Items.BOW;
            case DRAGON -> Items.DRAGON_BREATH;
            case SAND -> Items.SAND;
            case REAPER -> Items.NETHERITE_HOE;
            case ECHO -> Items.ECHO_SHARD;
            case MIMIC -> Items.AMETHYST_SHARD;
            case GRAVITY -> Items.OBSIDIAN;
            case RIFT -> Items.ENDER_PEARL;
            case ILLUSION -> Items.PHANTOM_MEMBRANE;
            case ENHANCER -> Items.ANVIL;
            case ARMORER -> Items.IRON_SWORD;
            case METEOR -> Items.FIRE_CHARGE;
            case JOKER -> Items.TOTEM_OF_UNDYING;
            case GAMBIT -> Items.TRIPWIRE_HOOK;
            case OVERLOAD -> Items.GLOWSTONE_DUST;
            case GOJO -> Items.DIAMOND;
            case SUKUNA -> Items.NETHERITE_SWORD;
        };
    }

    static ChatFormatting colorFor(Power pw) {
        return pw.hidden() ? ChatFormatting.LIGHT_PURPLE : ChatFormatting.AQUA;
    }

    static String num(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        String s = String.format(Locale.ROOT, "%.3f", v);
        s = s.replaceAll("0+$", "");
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }

    static String label(String camel) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < camel.length(); i++) {
            char ch = camel.charAt(i);
            if (i == 0) {
                sb.append(Character.toUpperCase(ch));
                continue;
            }
            char prev = camel.charAt(i - 1);
            if (Character.isUpperCase(ch) || (Character.isDigit(ch) && !Character.isDigit(prev))) sb.append(' ');
            sb.append(ch);
        }
        return sb.toString();
    }

    static void back(Menu m, Page to) {
        m.put(49, icon(Items.ARROW, ChatFormatting.YELLOW, "Back"), (v, b, sh) -> m.go(to));
    }

    private static ServerPlayer find(UUID id) {
        return PowerEngine.server == null ? null : PowerEngine.server.getPlayerList().getPlayer(id);
    }

    private static void saveAll() {
        PowerEngine.config.save();
        PowerEngine.store.save();
    }

    // ================= pages =================

    /** Popup shown to a Tide player to pick the ultimate. Permanent until the power is rerolled. */
    static void openTideChoice(ServerPlayer p) {
        open(p, new Page() {
            @Override public String title() { return "Choose your Tide ultimate"; }
            @Override public boolean controls() { return false; }
            @Override public void render(Menu m) {
                m.put(11, icon(Items.TRIDENT, ChatFormatting.AQUA, "Riptide Surge",
                        "Right-click a trident to fly forward", "like a riptide, anywhere, no water needed.",
                        "", "PERMANENT until you reroll."), (v, b, sh) -> pickTide(m, v, "riptide"));
                m.put(15, icon(Items.DIAMOND_SWORD, ChatFormatting.RED, "Trident Mode",
                        "Your trident attacks as fast as a sword,", "disables shields and hits like Sharpness V.",
                        "", "PERMANENT until you reroll."), (v, b, sh) -> pickTide(m, v, "trident"));
                m.put(31, icon(Items.BOOK, ChatFormatting.YELLOW, "Pick one",
                        "You can only change this by", "rerolling your power."), null);
            }
        });
    }

    private static void pickTide(Menu m, ServerPlayer v, String mode) {
        PlayerData d = PowerEngine.data(v);
        if (d.tideUltimate != null) return;
        d.tideUltimate = mode;
        PowerEngine.store.save();
        PowerEngine.tell(v, "Tide ultimate set: " + ("trident".equals(mode) ? "Trident Mode" : "Riptide Surge")
                + ". Use /ultimate when charged.", ChatFormatting.AQUA);
        m.navigated = true;
        if (PowerEngine.server != null) PowerEngine.server.execute(v::closeContainer);
    }

    static Page mainPage() {
        return page("Powers admin", m -> {
            m.put(10, icon(Items.PLAYER_HEAD, ChatFormatting.GREEN, "Players",
                    "Change a player's power, level,", "charge and cooldowns."), (v, b, sh) -> m.go(playersPage()));
            m.put(12, icon(Items.ANVIL, ChatFormatting.GOLD, "Power balance",
                    "Edit cooldowns, damage, radius and more", "for every power (also Gojo and Sukuna)."), (v, b, sh) -> m.go(powerList()));
            m.put(14, icon(Items.COMPARATOR, ChatFormatting.AQUA, "Server settings",
                    "Levels, charge, HUD, effects, rules."), (v, b, sh) -> m.go(settingsPage()));
            m.put(16, icon(Items.NETHER_STAR, ChatFormatting.LIGHT_PURPLE, "Items and quick powers",
                    "Essence, Reroll Tokens, give yourself a power."), (v, b, sh) -> m.go(itemsPage()));
            m.put(22, icon(Items.ENDER_EYE, ChatFormatting.LIGHT_PURPLE, "Secret powers",
                    "Gojo, Sukuna, Enhancer and more.", "Give them to a player here."), (v, b, sh) -> m.go(secretPage()));
            m.put(20, glint(icon(Items.BOOKSHELF, ChatFormatting.AQUA, "Ability guide",
                    "Every power: what the ability and", "ultimate do, plus the numbers.")), (v, b, sh) -> m.go(guidePage()));
            m.put(24, glint(icon(Items.TOTEM_OF_UNDYING, ChatFormatting.GOLD, "Reroll everyone",
                    "Pick which powers can show up,", "then reroll every player with an animation.", "Resets everyone to level 1.")),
                    (v, b, sh) -> m.go(RerollAll.controlPage()));
            m.put(32, glint(icon(Items.BELL, ChatFormatting.LIGHT_PURPLE, "Staff tools",
                    "Events, duels, weapon cooldowns,", "quick player actions. Also /staff.")), (v, b, sh) -> m.go(StaffGui.home()));
            m.put(28, icon(Items.WRITABLE_BOOK, ChatFormatting.YELLOW, "Save now", "Writes config.json and players.json."),
                    (v, b, sh) -> {
                        saveAll();
                        PowerEngine.tell(v, "Saved.", ChatFormatting.GREEN);
                    });
            m.put(30, icon(Items.REPEATER, ChatFormatting.YELLOW, "Reload from files",
                    "Use after editing config.json by hand."), (v, b, sh) -> {
                        PowerEngine.reload();
                        PowerEngine.tell(v, "Reloaded.", ChatFormatting.GREEN);
                    });
            m.put(34, icon(Items.BOOK, ChatFormatting.WHITE, "How to use",
                    "Bottom right: switch + / - and the step size.", "Changes save as you click."), null);
        });
    }

    static Page playersPage() {
        return page("Players", m -> {
            int i = 0;
            if (PowerEngine.server != null) {
                for (ServerPlayer p : PowerEngine.server.getPlayerList().getPlayers()) {
                    if (i >= 45) break;
                    Power pw = PowerEngine.powerOf(p);
                    PlayerData d = PowerEngine.data(p);
                    UUID id = p.getUUID();
                    m.put(i++, icon(Items.PLAYER_HEAD, ChatFormatting.GREEN, p.getName().getString(),
                            "Power: " + (pw == null ? "none" : pw.display),
                            "Level " + d.level + "   Charge " + d.charge + "%", "Click to edit"),
                            (v, b, sh) -> m.go(playerPage(id)));
                }
            }
            back(m, mainPage());
        });
    }

    static Page playerPage(UUID id) {
        return page("Player", m -> {
            ServerPlayer t = find(id);
            if (t == null) {
                m.put(22, icon(Items.BARRIER, ChatFormatting.RED, "Player is offline"), null);
                back(m, playersPage());
                return;
            }
            PlayerData d = PowerEngine.data(t);
            Power pw = PowerEngine.powerOf(t);
            m.put(4, icon(Items.PLAYER_HEAD, ChatFormatting.GREEN, t.getName().getString(),
                    "Power: " + (pw == null ? "none" : pw.display), "Level " + d.level + "   Charge " + d.charge + "%"), null);

            m.put(10, icon(pw == null ? Items.BARRIER : itemFor(pw), ChatFormatting.AQUA, "Power: " + (pw == null ? "none" : pw.display),
                    "Click to pick a different power."), (v, b, sh) -> m.go(pickPower(id)));

            ItemStack lvl = icon(Items.EXPERIENCE_BOTTLE, ChatFormatting.GREEN, "Level: " + d.level,
                    "Uses the click mode (bottom right)", "Range 1 to " + PowerEngine.config.maxLevel);
            lvl.setCount(Math.max(1, Math.min(64, d.level)));
            m.put(12, lvl, (v, b, sh) -> {
                ServerPlayer tt = find(id);
                if (tt == null) return;
                PlayerData dd = PowerEngine.data(tt);
                dd.level = Math.max(1, Math.min(PowerEngine.config.maxLevel, dd.level + (b == 1 ? -1 : 1)));
                saveAll();
                m.refresh();
            });
            m.put(14, icon(Items.REDSTONE, ChatFormatting.RED, "Ultimate charge: " + d.charge + "%",
                    "Uses the click mode and step", "(bottom right buttons)"), (v, b, sh) -> {
                ServerPlayer tt = find(id);
                if (tt == null) return;
                PlayerData dd = PowerEngine.data(tt);
                int step = (sh ? 10 : 1) * (b == 1 ? -1 : 1);
                dd.charge = Math.max(0, Math.min(100, dd.charge + step));
                m.refresh();
            });
            m.put(16, icon(Items.GLOWSTONE_DUST, ChatFormatting.YELLOW, "Fill charge to 100%"), (v, b, sh) -> {
                ServerPlayer tt = find(id);
                if (tt == null) return;
                PowerEngine.data(tt).charge = 100;
                m.refresh();
            });
            m.put(28, icon(Items.CLOCK, ChatFormatting.AQUA, "Reset all cooldowns"), (v, b, sh) -> {
                ServerPlayer tt = find(id);
                if (tt == null) return;
                PlayerData dd = PowerEngine.data(tt);
                dd.abilityReadyAt = 0;
                if (dd.slotReadyAt != null) java.util.Arrays.fill(dd.slotReadyAt, 0L);
                PowerEngine.tell(v, "Cooldowns reset.", ChatFormatting.GREEN);
            });
            m.put(30, icon(Items.BARRIER, ChatFormatting.RED, "Clear power", "They will have no power until you set one."),
                    (v, b, sh) -> {
                        ServerPlayer tt = find(id);
                        if (tt == null) return;
                        PlayerData dd = PowerEngine.data(tt);
                        dd.power = null;
                        dd.charge = 0;
                        PowerEngine.ultimates.remove(id);
                        Jujutsu.clearAndRestore(tt);
                        saveAll();
                        m.refresh();
                    });
            m.put(32, icon(Items.ENDER_EYE, ChatFormatting.LIGHT_PURPLE, "Reroll to a random power"), (v, b, sh) -> {
                ServerPlayer tt = find(id);
                if (tt == null) return;
                PowerEngine.assignPower(tt, PowerEngine.randomPower(PowerEngine.powerOf(tt)));
                m.refresh();
            });
            m.put(34, icon(Items.TNT, ChatFormatting.RED, "Stop their ultimate"), (v, b, sh) -> {
                PowerEngine.ultimates.remove(id);
                Jujutsu.clear(id);
                PowerEngine.tell(v, "Stopped.", ChatFormatting.GREEN);
            });
            m.put(37, icon(Items.ECHO_SHARD, ChatFormatting.LIGHT_PURPLE, "Give Imperium Essence", "Shift: 16"), (v, b, sh) -> {
                ServerPlayer tt = find(id);
                if (tt != null) PowerEngine.giveOrDrop(tt, EssenceItems.essence(sh ? 16 : 1));
            });
            m.put(39, icon(Items.NAUTILUS_SHELL, ChatFormatting.AQUA, "Give Reroll Token", "Shift: 16"), (v, b, sh) -> {
                ServerPlayer tt = find(id);
                if (tt == null) return;
                for (int i = 0; i < (sh ? 16 : 1); i++) PowerEngine.giveOrDrop(tt, EssenceItems.rerollToken());
            });
            back(m, playersPage());
        });
    }

    static final int[] GRID_SLOTS = { 10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34, 37, 38, 39, 40, 41, 42, 43 };

    /** includeHidden = false shows only powers that can be rolled; secret ones live on the Secret powers page. */
    static void powerGrid(Menu m, boolean includeHidden, java.util.function.Function<Power, Act> onClick) {
        int slot = 0;
        for (Power pw : Power.values()) {
            if (pw.hidden() && !includeHidden) continue;
            if (slot >= GRID_SLOTS.length) break;
            m.put(GRID_SLOTS[slot++], powerIcon(pw), onClick.apply(pw));
        }
    }

    static ItemStack powerIcon(Power pw) {
        List<String> lore = new ArrayList<>();
        if (Jujutsu.is(pw)) {
            String[] names = Jujutsu.slotNames(pw);
            for (int k = 0; k < names.length; k++) lore.add("/ability " + (k + 1) + ": " + names[k]);
            lore.add("Ultimate: " + pw.ultimateName);
        } else {
            lore.add("Ability: " + pw.abilityName);
            lore.add("Ultimate: " + pw.ultimateName);
        }
        if (pw.hidden()) lore.add("SECRET: never rolled or rerolled");
        return glint(icon(itemFor(pw), colorFor(pw), pw.icon() + " " + pw.display, lore.toArray(new String[0])));
    }

    /** Secret powers: pick one, then pick who gets it. */
    static Page secretPage() {
        return page("Secret powers", m -> {
            int slot = 0;
            for (Power pw : Power.values()) {
                if (!pw.hidden()) continue;
                final Power chosen = pw;
                int[] pos = { 11, 13, 15, 29, 31, 33 };
                if (slot >= pos.length) break;
                ItemStack ic = powerIcon(pw);
                m.put(pos[slot++], ic, (v, b, sh) -> m.go(secretGive(chosen)));
            }
            m.put(4, icon(Items.ENDER_EYE, ChatFormatting.LIGHT_PURPLE, "Secret powers",
                    "These are never rolled or rerolled.", "Click one, then pick the player."), null);
            back(m, mainPage());
        });
    }

    static Page secretGive(Power pw) {
        return page("Give " + pw.display, m -> {
            int i = 0;
            if (PowerEngine.server != null) {
                for (ServerPlayer p : PowerEngine.server.getPlayerList().getPlayers()) {
                    if (i >= 45) break;
                    UUID id = p.getUUID();
                    Power cur = PowerEngine.powerOf(p);
                    m.put(i++, icon(Items.PLAYER_HEAD, ChatFormatting.GREEN, p.getName().getString(),
                            "Now: " + (cur == null ? "none" : cur.display), "Click to give " + pw.display),
                            (v, b, sh) -> {
                                ServerPlayer t = find(id);
                                if (t == null) return;
                                PowerEngine.assignPower(t, pw);
                                PowerEngine.tell(v, t.getName().getString() + " is now " + pw.display + ".", ChatFormatting.GREEN);
                                PowerEngine.tell(t, "Your power is now " + pw.display + "!", ChatFormatting.GOLD);
                            });
                }
            }
            back(m, secretPage());
        });
    }

    static Page pickPower(UUID id) {
        return page("Pick a power", m -> {
            powerGrid(m, false, pw -> (v, b, sh) -> {
                ServerPlayer t = find(id);
                if (t == null) return;
                PowerEngine.assignPower(t, pw);
                PowerEngine.tell(v, t.getName().getString() + " is now " + pw.display + ".", ChatFormatting.GREEN);
                PowerEngine.tell(t, "Your power is now " + pw.display + "!", ChatFormatting.GOLD);
                m.go(playerPage(id));
            });
            back(m, playerPage(id));
        });
    }

    // ================= ability guide: every ability and ultimate =================

    static final java.util.Map<Power, String[]> DESC = new java.util.EnumMap<>(Power.class);

    static {
        DESC.put(Power.TIDE, new String[] { "Dash forward on a burst of water.",
                "You pick one when you get Tide: Riptide Surge (right-click a trident to fly) or Trident Mode (sword-speed trident, breaks shields, +3 damage)." });
        DESC.put(Power.EMBER, new String[] { "A fire burst around you that damages and ignites nearby enemies.", "Fire Storm: a roaming zone of flames that burns everyone inside." });
        DESC.put(Power.GALE, new String[] { "Gust Dash: blasts enemies away, then launches you forward with Speed.", "Skybound: slow fall, a huge jump and a sprint boost in the air." });
        DESC.put(Power.STONE, new String[] { "Shockwave: damages and knocks back nearby enemies.", "Stone Skin: heavy Resistance for the duration." });
        DESC.put(Power.FROST, new String[] { "Freeze: slows and freezes nearby enemies.", "Blizzard: a snowstorm zone that freezes and hurts everyone in it." });
        DESC.put(Power.STORM, new String[] { "Strike: lightning on the enemy you look at.", "Thunderstorm: lightning keeps striking enemies around you." });
        DESC.put(Power.SHADE, new String[] { "Vanish: full invisible, armor and hands hidden too.", "Shadow Cloak: invisibility plus Speed for the duration." });
        DESC.put(Power.VITAL, new String[] { "Life Siphon: your next hits heal you.", "Surge: Regeneration and Absorption." });
        DESC.put(Power.VENOM, new String[] { "Venom Strike: your next hit poisons the target.", "Toxic Cloud: a poison cloud zone that follows you." });
        DESC.put(Power.SMASH, new String[] { "Ground Slam: leap up and slam down on a circle of enemies.", "Meteor: a giant slam from above with huge damage." });
        DESC.put(Power.HUNTER, new String[] { "Mark: mark a target, they glow and take extra damage.", "Hunter's Eye: reveals and glows every enemy nearby." });
        DESC.put(Power.DRAGON, new String[] { "Dragon Breath: a cone of purple fire.", "Wings: fly on dragon wings for the duration." });
        DESC.put(Power.SAND, new String[] { "Sandstorm: blinds and slows enemies around you.", "Burial: pins the enemy you aim at (or the nearest) for 5s, blind and weak, and crushes them every second." });
        DESC.put(Power.REAPER, new String[] { "Reap Mark: mark an enemy so hits on them do bonus damage.", "Execution: finish off a weakened enemy." });
        DESC.put(Power.ECHO, new String[] { "Sonic Wave: a sound pulse that damages and pushes.", "Resonance: pulses keep hitting everyone nearby." });
        DESC.put(Power.MIMIC, new String[] { "Copycat: copies the last ability used nearby.", "Mirror: copies the last ultimate used nearby." });
        DESC.put(Power.GRAVITY, new String[] { "Pull: yanks enemies toward you.", "Singularity: a black hole that drags in and crushes." });
        DESC.put(Power.RIFT, new String[] { "Blink: teleport where you look.", "Linked Rift: link to a target and swap places with them at will." });
        DESC.put(Power.ILLUSION, new String[] { "Mirage: leaves decoys behind and hides you.", "Mass Illusion: nausea and slowness for everyone near." });
        DESC.put(Power.GOJO, new String[] { "Secret. /ability 1 Lapse Blue, 2 Reversal Red, 3 Infinity (toggle), /domain or 4 Unlimited Void.", "Hollow Purple: charge up and fire a huge purple blast." });
        DESC.put(Power.SUKUNA, new String[] { "Secret. /ability 1 Dismantle, 2 Cleave, /domain or 4 Malevolent Shrine.", "Divine Flame: a giant flaming arrow." });
        DESC.put(Power.ENHANCER, new String[] { "Enhance: your held weapon hits 50% harder for 12s.", "Overforge: every weapon and arrow hits 100% harder, splashes and breaks shields." });
        DESC.put(Power.ARMORER, new String[] { "Sharpen: swords +2 damage, axes lock shields for 10s, bows and crossbows pierce shields.", "War Forge: swords and axes swing faster, shields break, arrows pierce and do +30%." });
        DESC.put(Power.METEOR, new String[] { "Meteor Strike: a meteor lands where you look after 1.5 seconds.", "Meteor Shower: meteors rain around you and on nearby enemies for 10s." });
        DESC.put(Power.JOKER, new String[] { "Wild Card: draws a random card: speed, regen, strength, shield, smash, trick... or a backfire.", "Jackpot: a slot machine. 7-7-7 is a huge buff and blast, pairs are decent, a bust hurts you." });
        DESC.put(Power.GAMBIT, new String[] { "Set Trap: a hidden trap that springs on the first enemy who steps on it.", "Minefield: scatters 14 hidden traps around you." });
        DESC.put(Power.OVERLOAD, new String[] { "Absorb: for 8s every hit you take is stored (and partly healed), then released as a blast (max 7).", "Discharge: stores 1.5x damage for 12s and releases one blast (max 12)." });
    }

    static String[] numbers(Power pw, boolean ult) {
        PowerSettings s = PowerEngine.config.settings(pw);
        List<String> out = new ArrayList<>();
        if (!ult) {
            out.add("Cooldown: " + num(s.abilityCooldown) + "s");
            if (s.abilityDuration > 0) out.add("Time: " + num(s.abilityDuration) + "s");
            if (s.abilityRadius > 0) out.add("Radius: " + num(s.abilityRadius));
            if (s.abilityDamage > 0) out.add("Damage: " + num(s.abilityDamage));
            if (s.abilityStrength > 0) out.add("Strength: " + num(s.abilityStrength));
        } else {
            if (s.ultimateDuration > 0) out.add("Time: " + num(s.ultimateDuration) + "s");
            if (s.ultimateRadius > 0) out.add("Radius: " + num(s.ultimateRadius));
            if (s.ultimateDamage > 0) out.add("Damage: " + num(s.ultimateDamage));
            if (s.ultimateStrength > 0) out.add("Strength: " + num(s.ultimateStrength));
        }
        return out.toArray(new String[0]);
    }

    static String[] join(String[] a, String... b) {
        List<String> l = new ArrayList<>(List.of(a));
        l.add("");
        l.addAll(List.of(b));
        return l.toArray(new String[0]);
    }

    static Page guidePage() {
        return page("Ability guide", m -> {
            powerGrid(m, true, pw -> (v, b, sh) -> m.go(abilityDetail(pw)));
            m.put(4, icon(Items.BOOKSHELF, ChatFormatting.AQUA, "Ability guide",
                    "Every power with what its ability", "and ultimate do.", "Click a power to see the numbers."), null);
            back(m, mainPage());
        });
    }

    static Page abilityDetail(Power pw) {
        return pagePw(pw.display + " abilities", pw, m -> {
            String[] d = DESC.getOrDefault(pw, new String[] { pw.abilityName, pw.ultimateName });
            m.put(4, powerIcon(pw), null);
            if (Jujutsu.is(pw)) {
                String[] names = Jujutsu.slotNames(pw);
                for (int k = 0; k < names.length && k < 4; k++) {
                    String cmd = k == 3 ? "/domain or /ability 4" : "/ability " + (k + 1);
                    m.put(19 + k * 2, glint(icon(itemFor(pw), colorFor(pw), names[k], cmd, "", "Click to edit the numbers.")),
                            (v, b, sh) -> m.go(powerEditor(pw)));
                }
                m.put(25, glint(icon(Items.NETHER_STAR, ChatFormatting.GOLD, "Ultimate: " + pw.ultimateName,
                        join(wrap(d[1], 34), numbers(pw, true)))), null);
            } else {
                m.put(20, glint(icon(itemFor(pw), colorFor(pw), "Ability: " + pw.abilityName,
                        join(wrap(d[0], 34), numbers(pw, false)))), null);
                m.put(24, glint(icon(Items.NETHER_STAR, ChatFormatting.GOLD, "Ultimate: " + pw.ultimateName,
                        join(wrap(d[1], 34), numbers(pw, true)))), null);
            }
            m.put(38, icon(Items.COMPARATOR, ChatFormatting.YELLOW, "Edit numbers", "Click to change cooldown, damage and more."),
                    (v, b, sh) -> m.go(powerEditor(pw)));
            m.put(42, icon(Items.ENDER_PEARL, ChatFormatting.GREEN, "Make me " + pw.display,
                    "Click to become this power", "(for testing)."), (v, b, sh) -> {
                        PowerEngine.assignPower(v, pw);
                        PowerEngine.tell(v, "You are now " + pw.display + ".", ChatFormatting.GREEN);
                    });
            back(m, guidePage());
        });
    }

    static Page powerList() {
        return page("Power balance", m -> {
            powerGrid(m, true, pw -> (v, b, sh) -> m.go(powerEditor(pw)));
            back(m, mainPage());
        });
    }

    private static final String[] BASE_FIELDS = { "abilityCooldown", "abilityDuration", "abilityRadius", "abilityDamage",
            "abilityStrength", "ultimateDuration", "ultimateRadius", "ultimateDamage", "ultimateStrength" };

    private static List<String> fieldsFor(Power pw) {
        List<String> out = new ArrayList<>(List.of(BASE_FIELDS));
        if (pw.secret()) {
            out.add("abilityExtra");
            out.add("ultimateWindup");
            int slots = Jujutsu.slotNames(pw).length;
            for (int s = 2; s <= slots; s++) {
                for (String k : new String[] { "Cooldown", "Duration", "Radius", "Damage", "Strength", "Extra" }) out.add("slot" + s + k);
            }
        }
        return out;
    }

    private static double stepFor(String name, double v) {
        if (name.endsWith("Strength")) return 0.1;
        if (name.endsWith("Windup")) return 0.5;
        return 1;
    }

    private static Item itemForField(String name) {
        if (name.endsWith("Cooldown")) return Items.CLOCK;
        if (name.endsWith("Duration")) return Items.REPEATER;
        if (name.endsWith("Radius")) return Items.COMPASS;
        if (name.endsWith("Damage")) return Items.IRON_SWORD;
        if (name.endsWith("Strength")) return Items.FEATHER;
        return Items.PAPER;
    }

    static Page powerEditor(Power pw) {
        return pagePw(pw.display + " settings", pw, m -> {
            PowerSettings s = PowerEngine.config.settings(pw);
            PowerSettings def = PowerSettings.defaultsFor(pw);
            List<String> names = fieldsFor(pw);
            for (int i = 0; i < names.size() && i < 45; i++) {
                String n = names.get(i);
                try {
                    Field f = PowerSettings.class.getField(n);
                    double val = f.getDouble(s);
                    double dv = f.getDouble(def);
                    List<String> lore = new ArrayList<>();
                    lore.add("Value: " + num(val) + "   (default " + num(dv) + ")");
                    lore.add(describe(pw, n));
                    lore.add("Step " + num(stepFor(n, val)) + " (x10 with the Step button)");
                    m.put(i, icon(itemForField(n), ChatFormatting.YELLOW, label(n) + ": " + num(val), lore.toArray(new String[0])),
                            (v, b, sh) -> {
                                try {
                                    double cur = f.getDouble(s);
                                    double step = stepFor(n, cur) * (sh ? 10 : 1) * (b == 1 ? -1 : 1);
                                    double nv = Math.max(0, Math.round((cur + step) * 1000.0) / 1000.0);
                                    f.setDouble(s, nv);
                                    PowerEngine.config.save();
                                    m.refresh();
                                } catch (IllegalAccessException e) {
                                    PowersMod.LOGGER.warn("could not set {}", n, e);
                                }
                            });
                } catch (ReflectiveOperationException e) {
                    PowersMod.LOGGER.warn("missing setting {}", n);
                }
            }
            int w = PowerEngine.config.powerWeights.getOrDefault(pw.id(), 1);
            m.put(47, icon(Items.EMERALD, ChatFormatting.GREEN, "Roll weight: " + w,
                    pw.hidden() ? "Secret powers are never rolled." : "Higher = rolled more often. 0 = never.",
                    "Uses the click mode (bottom right)"), (v, b, sh) -> {
                        int cur = PowerEngine.config.powerWeights.getOrDefault(pw.id(), 1);
                        PowerEngine.config.powerWeights.put(pw.id(), Math.max(0, cur + (b == 1 ? -1 : 1)));
                        PowerEngine.config.save();
                        m.refresh();
                    });
            m.put(51, icon(Items.TNT, ChatFormatting.RED, "Reset to defaults", "Puts every number of this power back."),
                    (v, b, sh) -> {
                        PowerEngine.config.powers.put(pw.id(), PowerSettings.defaultsFor(pw));
                        PowerEngine.config.save();
                        m.refresh();
                    });
            back(m, powerList());
        });
    }

    /** What a number does, for the powers whose slots mean different things. */
    private static String describe(Power pw, String field) {
        if (pw.secret()) {
            String[] names = Jujutsu.slotNames(pw);
            if (field.startsWith("ability")) return "Slot 1: " + names[0];
            if (field.startsWith("slot")) {
                int s = field.charAt(4) - '0';
                if (s >= 1 && s <= names.length) return "Slot " + s + ": " + names[s - 1];
            }
            if (field.startsWith("ultimate")) return "Ultimate: " + pw.ultimateName;
        } else {
            if (field.startsWith("ability")) return "Ability: " + pw.abilityName;
            if (field.startsWith("ultimate")) return "Ultimate: " + pw.ultimateName;
        }
        return "";
    }

    static Page settingsPage() {
        return page("Server settings", m -> {
            Config c = PowerEngine.config;
            int i = 0;
            for (Field f : Config.class.getFields()) {
                if (Modifier.isStatic(f.getModifiers()) || i >= 45) continue;
                Class<?> type = f.getType();
                if (type != boolean.class && type != int.class && type != double.class) continue;
                try {
                    String n = f.getName();
                    if (type == boolean.class) {
                        boolean on = f.getBoolean(c);
                        m.put(i++, icon(on ? Items.EMERALD : Items.REDSTONE, on ? ChatFormatting.GREEN : ChatFormatting.RED,
                                label(n) + ": " + (on ? "ON" : "OFF"), "Click to switch."), (v, b, sh) -> {
                                    try {
                                        f.setBoolean(c, !f.getBoolean(c));
                                        c.save();
                                        m.refresh();
                                    } catch (IllegalAccessException e) {
                                        PowersMod.LOGGER.warn("could not set {}", n, e);
                                    }
                                });
                    } else {
                        double cur = type == int.class ? f.getInt(c) : f.getDouble(c);
                        double step = type == int.class ? 1 : (Math.abs(cur) < 1.5 ? 0.01 : 0.5);
                        m.put(i++, icon(Items.COMPARATOR, ChatFormatting.YELLOW, label(n) + ": " + num(cur),
                                "Step " + num(step) + " (x10 with the Step button)"), (v, b, sh) -> {
                                    try {
                                        double now = type == int.class ? f.getInt(c) : f.getDouble(c);
                                        double nv = Math.max(0, now + step * (sh ? 10 : 1) * (b == 1 ? -1 : 1));
                                        if (type == int.class) f.setInt(c, (int) Math.round(nv));
                                        else f.setDouble(c, Math.round(nv * 1000.0) / 1000.0);
                                        c.save();
                                        m.refresh();
                                    } catch (IllegalAccessException e) {
                                        PowersMod.LOGGER.warn("could not set {}", n, e);
                                    }
                                });
                    }
                } catch (IllegalAccessException e) {
                    PowersMod.LOGGER.warn("could not read {}", f.getName(), e);
                }
            }
            back(m, mainPage());
        });
    }

    static Page itemsPage() {
        return page("Items and quick powers", m -> {
            m.put(10, icon(Items.ECHO_SHARD, ChatFormatting.LIGHT_PURPLE, "Imperium Essence", "Click: 1   Shift: 16"),
                    (v, b, sh) -> PowerEngine.giveOrDrop(v, EssenceItems.essence(sh ? 16 : 1)));
            m.put(12, icon(Items.NAUTILUS_SHELL, ChatFormatting.AQUA, "Reroll Token", "Click: 1   Shift: 16"), (v, b, sh) -> {
                for (int i = 0; i < (sh ? 16 : 1); i++) PowerEngine.giveOrDrop(v, EssenceItems.rerollToken());
            });
            m.put(14, icon(Items.DIAMOND, ChatFormatting.LIGHT_PURPLE, "Become Gojo",
                    "Secret power for you."), (v, b, sh) -> {
                        PowerEngine.assignPower(v, Power.GOJO);
                        PowerEngine.tell(v, "You are Gojo. /ability 1-4 and /ultimate.", ChatFormatting.AQUA);
                    });
            m.put(16, icon(Items.NETHERITE_SWORD, ChatFormatting.RED, "Become Sukuna",
                    "Secret power for you."), (v, b, sh) -> {
                        PowerEngine.assignPower(v, Power.SUKUNA);
                        PowerEngine.tell(v, "You are Sukuna. /ability 1-3 and /ultimate.", ChatFormatting.RED);
                    });
            m.put(28, icon(Items.ENDER_EYE, ChatFormatting.YELLOW, "Re-roll my own power"), (v, b, sh) ->
                    PowerEngine.assignPower(v, PowerEngine.randomPower(PowerEngine.powerOf(v))));
            m.put(30, icon(Items.REDSTONE, ChatFormatting.RED, "Fill my charge to 100%"), (v, b, sh) -> PowerEngine.data(v).charge = 100);
            m.put(32, icon(Items.CLOCK, ChatFormatting.AQUA, "Reset my cooldowns"), (v, b, sh) -> {
                PlayerData d = PowerEngine.data(v);
                d.abilityReadyAt = 0;
                if (d.slotReadyAt != null) java.util.Arrays.fill(d.slotReadyAt, 0L);
            });
            back(m, mainPage());
        });
    }
}
