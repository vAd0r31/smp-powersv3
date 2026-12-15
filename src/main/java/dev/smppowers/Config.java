package dev.smppowers;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;

/** Everything configurable lives in config/smppowers/config.json. Run /power reload after editing. */
public class Config {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    // Levels
    public int maxLevel = 5;
    public int ultimateMinLevel = 5;            // ultimates unlock at max level, like Strength SMP
    public double cooldownReductionPerLevel = 0.08;
    public double durationBonusPerLevel = 0.10;
    public double damageBonusPerLevel = 0.10;

    // Ultimate charge (0 to 100)
    public int killCharge = 25;
    public int mobKillCharge = 2;
    public int damageTakenCharge = 1;
    public int chargeAfterDeath = 0;

    // Kills
    public int antiFarmMinutes = 30;
    public boolean deathDropsEssence = true;    // dying to anything except a player drops one of your levels as Imperium Essence
    public boolean bossesDropEssence = true;    // Ender Dragon, Wither, Warden

    // Balance
    public double maxAbilityDamage = 10.0;
    public boolean affectOtherPlayers = true;
    public boolean affectHostileMobs = true;
    public boolean disableMovementUltimatesInEnd = true;
    public boolean allowInCreative = false;
    public List<String> disabledDimensions = new ArrayList<>();   // e.g. "minecraft:the_nether"

    // Gojo and Sukuna
    public boolean secretInfiniteLunge = true;     // keeps their hunger full so spear lunges never run out
    public boolean secretInvisibleGear = true;     // other players cannot see their armor or what they hold
    public boolean domainCutscene = true;          // title card, freeze and flash when a domain expansion opens
    public int domainCutsceneTicks = 50;           // how long the cutscene lasts (20 ticks = 1 second)

    // Tide ultimate: right-click a trident to ride a riptide with no water
    public boolean tideSurgeRequiresTrident = true;

    // Display
    public boolean ultimateTitleCard = true;    // big title with the player and ultimate name for everyone nearby
    public boolean actionBarHud = true;
    public boolean effects = true;              // particles, flying rocks, sounds for abilities
    public boolean hudIcons = false;             // needs the resource pack, turn off if you don't use it

    // /rerollall: which powers can be drawn (empty = every normal power) and the crafting recipes shown in /imperium
    public boolean blockSmithing = false; // staff switch: nobody can open smithing tables (stopgap against item bugs)
    public List<String> rerollPool = new ArrayList<>();
    public List<String> schedule = new ArrayList<>(); // daily events: "HH:mm type minutes" in server time
    public Map<String, List<String>> recipes = new LinkedHashMap<>();

    // Mace and spear cooldowns (separate, in seconds, 0 = no cooldown). Set with /weaponcd.
    public boolean weaponCdEnabled = true;
    public double maceCooldown = 0;
    public double spearCooldown = 0;
    public List<String> weaponCdExempt = new ArrayList<>();

    public int newPlayerLevel = 2;     // level a player gets the first time they ever join
    public int rerollStartLevel = 1;   // level everyone gets from /rerollall
    public int sheetVersion = 0;   // 1 = every normal power was set to the numbers in the Discord power sheet

    public Map<String, Integer> powerWeights = new LinkedHashMap<>();
    public Map<String, PowerSettings> powers = new LinkedHashMap<>();

    public static Path dir() {
        return FabricLoader.getInstance().getConfigDir().resolve("smppowers");
    }

    public PowerSettings settings(Power p) {
        return powers.computeIfAbsent(p.id(), k -> PowerSettings.defaultsFor(p));
    }

    public static Config load() {
        Path file = dir().resolve("config.json");
        Config cfg = new Config();
        try {
            if (Files.exists(file)) {
                try {
                    Config read = GSON.fromJson(Files.readString(file), Config.class);
                    if (read != null) cfg = read;
                } catch (Exception parseError) {
                    // Keep a copy so a typo in the file never wipes the admin's numbers.
                    Path backup = dir().resolve("config.json.broken");
                    Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
                    PowersMod.LOGGER.error("config.json is invalid, using defaults. A copy was saved as config.json.broken", parseError);
                }
            }
        } catch (Exception e) {
            PowersMod.LOGGER.error("Could not read config.json, using defaults", e);
        }
        cfg.fillDefaults();
        cfg.save();
        return cfg;
    }

    private void fillDefaults() {
        if (powers == null) powers = new LinkedHashMap<>();
        if (powerWeights == null) powerWeights = new LinkedHashMap<>();
        if (disabledDimensions == null) disabledDimensions = new ArrayList<>();
        for (Power p : Power.values()) {
            powers.computeIfAbsent(p.id(), k -> PowerSettings.defaultsFor(p));
            powerWeights.putIfAbsent(p.id(), 1);
        }
        // One time: set every normal power to the numbers on the power sheet (the defaults in PowerSettings match it).
        if (sheetVersion < 1) {
            for (Power p : Power.values()) if (!p.hidden()) powers.put(p.id(), PowerSettings.defaultsFor(p));
            sheetVersion = 1;
        }
        // Overload used to be far too strong (40/60, then 14/24). Write the new numbers into config.json.
        PowerSettings ov = powers.get(Power.OVERLOAD.id());
        if (ov != null) {
            if (ov.abilityDamage <= 0 || ov.abilityDamage >= 14) ov.abilityDamage = 7;
            if (ov.ultimateDamage <= 0 || ov.ultimateDamage >= 24) ov.ultimateDamage = 12;
        }
        if (rerollPool == null) rerollPool = new ArrayList<>();
        if (schedule == null) schedule = new ArrayList<>();
        if (weaponCdExempt == null) weaponCdExempt = new ArrayList<>();
        if (recipes == null) recipes = new LinkedHashMap<>();
        // Recipes are only for the /imperium info screen. Slots left empty can be set by holding the item in /imperium > Recipes.
        recipes.computeIfAbsent("essence", k -> new ArrayList<>(java.util.Arrays.asList(
                "", "minecraft:netherite_scrap", "", "minecraft:netherite_scrap", "", "minecraft:netherite_scrap", "", "minecraft:netherite_scrap", "")));
        recipes.computeIfAbsent("reroll", k -> new ArrayList<>(java.util.Arrays.asList(
                "", "", "", "smppowers:essence", "minecraft:recovery_compass", "smppowers:essence", "", "", "")));
        for (List<String> r : recipes.values()) while (r.size() < 9) r.add("");
        if (maxLevel < 1) maxLevel = 1;
        rerollStartLevel = Math.max(1, Math.min(maxLevel, rerollStartLevel));
        newPlayerLevel = Math.max(1, Math.min(maxLevel, newPlayerLevel));
        if (ultimateMinLevel < 1) ultimateMinLevel = 1;
    }

    public void save() {
        try {
            Files.createDirectories(dir());
            Files.writeString(dir().resolve("config.json"), GSON.toJson(this));
        } catch (Exception e) {
            PowersMod.LOGGER.error("Could not write config.json", e);
        }
    }
}
