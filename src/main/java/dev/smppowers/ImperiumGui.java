package dev.smppowers;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** /imperium: a read-only guide anyone can open. Every power, the crafting recipes and the rules in plain words. */
final class ImperiumGui {
    private ImperiumGui() {}

    private static final Map<Power, String> PASSIVE = new EnumMap<>(Power.class);

    static {
        PASSIVE.put(Power.TIDE, "Water breathing and dolphin's grace.");
        PASSIVE.put(Power.EMBER, "Immune to fire.");
        PASSIVE.put(Power.GALE, "Jump Boost II, Speed I and no fall damage.");
        PASSIVE.put(Power.STONE, "Resistance while standing still.");
        PASSIVE.put(Power.FROST, "Immune to freezing.");
        PASSIVE.put(Power.STORM, "Immune to lightning.");
        PASSIVE.put(Power.SHADE, "Night vision and Speed I. /power stealth toggles plain invisibility.");
        PASSIVE.put(Power.VITAL, "Regeneration.");
        PASSIVE.put(Power.VENOM, "Can't be poisoned.");
        PASSIVE.put(Power.SMASH, "Mace hits 25% harder.");
        PASSIVE.put(Power.HUNTER, "Speed I while holding a bow or crossbow.");
        PASSIVE.put(Power.DRAGON, "Slow fall while sneaking.");
        PASSIVE.put(Power.SAND, "No suffocation damage inside blocks.");
        PASSIVE.put(Power.GRAVITY, "No fall damage.");
    }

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

    private static boolean admin(ServerPlayer p) {
        try {
            return Compat.admin().test(p.createCommandSourceStack());
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------- home ----------

    static AdminGui.Page home() {
        return pg("Imperium", "PURPLE", m -> {
            ServerPlayer v = m.viewer;
            Power pw = PowerEngine.powerOf(v);
            PlayerData d = PowerEngine.data(v);
            if (pw != null) {
                String[] lore = {
                        "Level " + d.level + " / " + PowerEngine.config.maxLevel,
                        "Ultimate charge: " + d.charge + "%",
                        "Ability: " + pw.abilityName, "Ultimate: " + pw.ultimateName, "", "Click for details." };
                m.put(4, AdminGui.glint(AdminGui.icon(AdminGui.itemFor(pw), ChatFormatting.GOLD, "YOUR POWER: " + pw.display, lore)),
                        (vv, b, sh) -> m.go(detail(pw)));
            } else {
                m.put(4, AdminGui.icon(Items.BARRIER, ChatFormatting.GRAY, "You have no power yet"), null);
            }
            m.put(20, AdminGui.glint(AdminGui.icon(Items.BOOKSHELF, ChatFormatting.AQUA, "ALL POWERS",
                    "What every ability and ultimate does,", "with cooldowns and damage.", "", "Click to open.")), (vv, b, sh) -> m.go(powersPage()));
            m.put(22, AdminGui.glint(AdminGui.icon(Items.CRAFTING_TABLE, ChatFormatting.GOLD, "RECIPES",
                    "How to craft Imperium Essence", "and the Reroll Token.", "", "Click to open.")), (vv, b, sh) -> m.go(recipesPage()));
            m.put(24, AdminGui.glint(AdminGui.icon(Items.COMPARATOR, ChatFormatting.GREEN, "RULES AND NUMBERS",
                    "Levels, ultimate charge, deaths,", "kills and the other server rules.", "", "Click to open.")), (vv, b, sh) -> m.go(rulesPage()));
            m.put(31, AdminGui.icon(Items.WRITABLE_BOOK, ChatFormatting.YELLOW, "COMMANDS",
                    "/ability  uses your ability", "/ultimate  uses your ultimate (level + 100% charge)",
                    "/withdraw  turns a level into Imperium Essence", "/power info  shows your power", "/imperium  this screen"), null);
        });
    }

    // ---------- powers ----------

    static AdminGui.Page powersPage() {
        return pg("All powers", "CYAN", m -> {
            Power own = PowerEngine.powerOf(m.viewer);
            int slot = 0;
            for (Power pw : Power.values()) {
                if (pw.hidden() && pw != own) continue;
                if (slot >= AdminGui.GRID_SLOTS.length) break;
                ItemStack it = AdminGui.powerIcon(pw);
                m.put(AdminGui.GRID_SLOTS[slot++], it, (v, b, sh) -> m.go(detail(pw)));
            }
            m.put(4, AdminGui.glint(AdminGui.icon(Items.BOOKSHELF, ChatFormatting.AQUA, "ALL POWERS", "Click a power for the details.")), null);
            AdminGui.back(m, home());
        });
    }

    static AdminGui.Page detail(Power pw) {
        return pg(pw.display, AdminGui.paneFor(pw.color), m -> {
            String[] d = AdminGui.DESC.getOrDefault(pw, new String[] { pw.abilityName, pw.ultimateName });
            m.put(4, AdminGui.powerIcon(pw), null);
            if (Jujutsu.is(pw)) {
                String[] names = Jujutsu.slotNames(pw);
                List<String> l = new ArrayList<>();
                for (int k = 0; k < names.length; k++) l.add((names[k].startsWith("Domain") ? "/domain or /ability " : "/ability ") + (k + 1) + ": " + names[k]);
                m.put(20, AdminGui.glint(AdminGui.icon(AdminGui.itemFor(pw), ChatFormatting.AQUA, "Abilities", l.toArray(new String[0]))), null);
            } else {
                m.put(20, AdminGui.glint(AdminGui.icon(AdminGui.itemFor(pw), ChatFormatting.AQUA, "Ability: " + pw.abilityName,
                        AdminGui.join(AdminGui.wrap(d[0], 34), AdminGui.numbers(pw, false)))), null);
            }
            m.put(24, AdminGui.glint(AdminGui.icon(Items.NETHER_STAR, ChatFormatting.GOLD, "Ultimate: " + pw.ultimateName,
                    AdminGui.join(AdminGui.wrap(d[1], 34), AdminGui.numbers(pw, true)))), null);
            String pas = PASSIVE.get(pw);
            m.put(29, AdminGui.icon(Items.GOLDEN_APPLE, ChatFormatting.GREEN, "Passive", pas == null ? "None." : pas), null);
            m.put(33, AdminGui.icon(Items.BOOK, ChatFormatting.YELLOW, "How to use",
                    "/ability for the ability.", "/ultimate when you are level " + PowerEngine.config.ultimateMinLevel + " and 100% charged."), null);
            AdminGui.back(m, powersPage());
        });
    }

    // ---------- recipes ----------

    static AdminGui.Page recipesPage() {
        return pg("Recipes", "ORANGE", m -> {
            m.put(4, AdminGui.glint(AdminGui.icon(Items.CRAFTING_TABLE, ChatFormatting.GOLD, "RECIPES", "Click an item to see how to craft it.")), null);
            m.put(20, AdminGui.glint(EssenceItems.essence(1)), (v, b, sh) -> m.go(recipe("essence")));
            m.put(24, AdminGui.glint(EssenceItems.rerollToken()), (v, b, sh) -> m.go(recipe("reroll")));
            m.put(29, AdminGui.icon(Items.PAPER, ChatFormatting.LIGHT_PURPLE, "Imperium Essence",
                    "Right-click: +1 power level.", "/withdraw makes one from your own level.", "Dropped when you die to a mob and by bosses."), null);
            m.put(33, AdminGui.icon(Items.PAPER, ChatFormatting.AQUA, "Reroll Token",
                    "Right-click: get a new random power.", "Your level stays the same."), null);
            AdminGui.back(m, home());
        });
    }

    static ItemStack stackFor(String id) {
        if (id == null || id.isEmpty()) return null;
        if (id.equals("smppowers:essence")) return EssenceItems.essence(1);
        if (id.equals("smppowers:reroll_token")) return EssenceItems.rerollToken();
        net.minecraft.world.item.Item it = AdminGui.byName(id.startsWith("minecraft:") ? id.substring(10) : id);
        if (it == null) return AdminGui.icon(Items.BARRIER, ChatFormatting.RED, id, "Unknown item");
        return new ItemStack(it);
    }

    static AdminGui.Page recipe(String name) {
        boolean essence = name.equals("essence");
        return pg(essence ? "Imperium Essence recipe" : "Reroll Token recipe", essence ? "PURPLE" : "LIGHT_BLUE", m -> {
            boolean adm = admin(m.viewer);
            List<String> ids = PowerEngine.config.recipes.get(name);
            int[] grid = { 10, 11, 12, 19, 20, 21, 28, 29, 30 };
            for (int i = 0; i < 9; i++) {
                final int idx = i;
                ItemStack st = ids == null ? null : stackFor(ids.get(i));
                ItemStack shown = st == null ? AdminGui.icon(AdminGui.named("LIGHT_GRAY_STAINED_GLASS_PANE", Items.IRON_BARS), ChatFormatting.GRAY, "Empty") : st;
                m.put(grid[i], shown, adm ? (v, b, sh) -> setSlot(m, name, idx) : null);
            }
            m.put(23, AdminGui.icon(Items.ARROW, ChatFormatting.WHITE, "becomes"), null);
            m.put(25, AdminGui.glint(essence ? EssenceItems.essence(1) : EssenceItems.rerollToken()), null);
            m.put(4, AdminGui.icon(Items.CRAFTING_TABLE, ChatFormatting.GOLD, essence ? "IMPERIUM ESSENCE" : "REROLL TOKEN", "Shaped recipe, 3 x 3."), null);
            if (adm) {
                m.put(40, AdminGui.icon(Items.COMMAND_BLOCK, ChatFormatting.RED, "ADMIN: set the recipe",
                        "Hold an item and click a slot", "to put it there. Click with an", "empty hand to clear the slot.",
                        "This only changes this screen,", "not the real crafting recipe."), null);
            }
            AdminGui.back(m, recipesPage());
        });
    }

    private static void setSlot(AdminGui.Menu m, String name, int idx) {
        ServerPlayer v = m.viewer;
        List<String> ids = PowerEngine.config.recipes.computeIfAbsent(name, k -> new ArrayList<>());
        while (ids.size() < 9) ids.add("");
        ItemStack h = v.getMainHandItem();
        String id = "";
        if (!h.isEmpty()) {
            String kind = EssenceItems.kind(h);
            if (EssenceItems.ESSENCE.equals(kind)) id = "smppowers:essence";
            else if (EssenceItems.REROLL.equals(kind)) id = "smppowers:reroll_token";
            else id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(h.getItem()).toString();
        }
        ids.set(idx, id);
        PowerEngine.config.save();
        m.refresh();
    }

    // ---------- rules ----------

    private static String pct(double v) {
        return AdminGui.num(Math.round(v * 100)) + "%";
    }

    static AdminGui.Page rulesPage() {
        return pg("Rules and numbers", "GREEN", m -> {
            Config c = PowerEngine.config;
            m.put(4, AdminGui.glint(AdminGui.icon(Items.COMPARATOR, ChatFormatting.GREEN, "RULES AND NUMBERS", "How the server works, in plain words.")), null);
            m.put(19, AdminGui.icon(Items.EXPERIENCE_BOTTLE, ChatFormatting.GREEN, "Levels",
                    "Everyone starts at level 1.", "The highest level is " + c.maxLevel + ".",
                    "Each level: abilities recharge " + pct(c.cooldownReductionPerLevel) + " faster,",
                    "last " + pct(c.durationBonusPerLevel) + " longer and hit " + pct(c.damageBonusPerLevel) + " harder."), null);
            m.put(21, AdminGui.icon(Items.NETHER_STAR, ChatFormatting.GOLD, "Ultimates",
                    "Unlock at level " + c.ultimateMinLevel + ".", "Need 100% ultimate charge to use."), null);
            m.put(23, AdminGui.icon(Items.REDSTONE, ChatFormatting.RED, "Ultimate charge",
                    "+" + c.killCharge + "% for killing a player",
                    "+" + c.mobKillCharge + "% for killing a hostile mob",
                    "+" + c.damageTakenCharge + "% each time you take a hit",
                    "After you die you start at " + c.chargeAfterDeath + "%."), null);
            m.put(25, AdminGui.icon(Items.IRON_SWORD, ChatFormatting.RED, "Killing players",
                    "You steal one level from the player you kill.", "At max level it drops as Imperium Essence.",
                    "Level 1 players have nothing to steal.",
                    "The same kill again within " + c.antiFarmMinutes + " minutes gives nothing."), null);
            m.put(29, AdminGui.icon(Items.SKELETON_SKULL, ChatFormatting.GRAY, "Dying",
                    c.deathDropsEssence ? "Dying to a mob or the world loses a level." : "Dying to a mob or the world keeps your level.",
                    c.deathDropsEssence ? "It drops as Imperium Essence for anyone to take." : ""), null);
            m.put(31, AdminGui.icon(Items.DRAGON_HEAD, ChatFormatting.LIGHT_PURPLE, "Bosses",
                    c.bossesDropEssence ? "The Ender Dragon, Wither and Warden" : "Bosses do not drop essence.",
                    c.bossesDropEssence ? "drop an Imperium Essence." : ""), null);
            m.put(33, AdminGui.icon(Items.SHIELD, ChatFormatting.AQUA, "Damage limit",
                    "Ability damage is capped at " + AdminGui.num(c.maxAbilityDamage) + " (" + AdminGui.num(c.maxAbilityDamage / 2) + " hearts)", "before level bonuses."), null);
            m.put(39, AdminGui.icon(Items.GRASS_BLOCK, ChatFormatting.GREEN, "Where powers work",
                    c.allowInCreative ? "Also in creative mode." : "Not in creative or spectator.",
                    c.disableMovementUltimatesInEnd ? "Movement ultimates are off in the End." : "Everything works in the End.",
                    c.disabledDimensions.isEmpty() ? "Works in every dimension." : "Off in: " + String.join(", ", c.disabledDimensions)), null);
            m.put(41, AdminGui.icon(Items.ENDER_EYE, ChatFormatting.LIGHT_PURPLE, "Secret powers",
                    "Some powers are never rolled.", "Only admins can hand them out."), null);
            AdminGui.back(m, home());
        });
    }
}
