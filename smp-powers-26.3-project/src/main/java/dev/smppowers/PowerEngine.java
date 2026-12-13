package dev.smppowers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** All the live state and the per-tick logic. Everything is static because there is one server. */
final class PowerEngine {
    private PowerEngine() {}

    static Config config = new Config();
    static final DataStore store = new DataStore();
    static MinecraftServer server;
    static final Random RANDOM = new Random();

    /** Running ultimate for a player. */
    static final class Active {
        final Power power;
        final int endTick;
        Active(Power power, int endTick) { this.power = power; this.endTick = endTick; }
    }

    static final Map<UUID, Active> ultimates = new HashMap<>();
    static final List<Zone> zones = new ArrayList<>();
    static final Map<UUID, Integer> venomArmed = new HashMap<>();   // until tick
    static final Map<UUID, Integer> siphon = new HashMap<>();       // until tick
    static final Map<UUID, Integer> noFall = new HashMap<>();       // until tick
    static final Map<UUID, int[]> slams = new HashMap<>();          // {startTick, isMeteor(0/1)}
    static final Map<UUID, Integer> tridentCooldown = new HashMap<>();
    static final Map<String, Long> killPairs = new HashMap<>();
    static final Map<UUID, Mark> reaperMarks = new HashMap<>();     // marked target -> who marked it
    static final Map<UUID, UUID> riftLinks = new HashMap<>();       // Rift owner -> linked target

    /** Reaper's mark on one target. */
    static final class Mark {
        final UUID owner;
        final int end;
        Mark(UUID owner, int end) {
            this.owner = owner;
            this.end = end;
        }
    }
    static final Map<UUID, Vec3> lastPos = new HashMap<>();
    static final Set<UUID> stillPlayers = new HashSet<>();
    private static boolean bonusHit = false;

    // ---------- setup ----------

    static void start(MinecraftServer s) {
        server = s;
        reload();
    }

    static void reload() {
        config = Config.load();
        store.load();
    }

    static void stop() {
        Fx.cleanup();
        store.save();
        ultimates.clear();
        zones.clear();
        venomArmed.clear();
        reaperMarks.clear();
        riftLinks.clear();
        Jujutsu.reset();
        siphon.clear();
        noFall.clear();
        slams.clear();
        lastPos.clear();
        stillPlayers.clear();
        server = null;
    }

    // ---------- helpers ----------

    static int now() {
        return server == null ? 0 : server.getTickCount();
    }

    static Power powerOf(ServerPlayer p) {
        PlayerData d = store.peek(p.getUUID());
        return d == null ? null : Power.byId(d.power);
    }

    static PlayerData data(ServerPlayer p) {
        return store.get(p.getUUID());
    }

    static boolean enabledFor(ServerPlayer p) {
        if (p.isSpectator()) return false;
        if (!config.allowInCreative && p.isCreative()) return false;
        return !config.disabledDimensions.contains(Compat.dimensionId(p.level()));
    }

    static Power randomPower(Power exclude) {
        int total = 0;
        for (Power p : Power.values()) {
            if (p == exclude || p.hidden()) continue;
            total += Math.max(0, config.powerWeights.getOrDefault(p.id(), 1));
        }
        if (total <= 0) {
            Power[] all = Power.values();
            Power pick;
            do {
                pick = all[RANDOM.nextInt(all.length)];
            } while (pick.hidden());
            return pick;
        }
        int roll = RANDOM.nextInt(total);
        for (Power p : Power.values()) {
            if (p == exclude || p.hidden()) continue;
            roll -= Math.max(0, config.powerWeights.getOrDefault(p.id(), 1));
            if (roll < 0) return p;
        }
        return Power.TIDE;
    }

    static void assignPower(ServerPlayer p, Power power) {
        assignPower(p, power, true);
    }

    static void assignPower(ServerPlayer p, Power power, boolean tidePopup) {
        PlayerData d = data(p);
        d.power = power.id();
        d.charge = 0;
        d.abilityReadyAt = 0;
        d.tideUltimate = null;
        enhanced.remove(p.getUUID());
        Extras.clear(p.getUUID());
        removeEnhSpeed(p);
        if (d.slotReadyAt != null) java.util.Arrays.fill(d.slotReadyAt, 0L);
        ultimates.remove(p.getUUID());
        Jujutsu.clearAndRestore(p);
        removeTridentBoost(p);
        store.save();
        if (power == Power.TIDE && tidePopup) Fx.later(40, () -> {
            if (p.isRemoved() || powerOf(p) != Power.TIDE || data(p).tideUltimate != null) return;
            AdminGui.openTideChoice(p);
        });
    }

    // ---------- Tide trident mode ----------
    /** Enhancer: player id -> tick when "Enhance" ends. */
    static final java.util.Map<UUID, Integer> enhanced = new java.util.HashMap<>();
    /** Shade ability: tick the full invisibility (armor and hands hidden too) ends. */
    static final java.util.Map<UUID, Integer> shadeFull = new java.util.HashMap<>();
    /** Armorer: last tick a bonus hit was dealt, so spam clicking cannot stack bonus damage. */
    static final java.util.Map<UUID, Integer> armorerBonusAt = new java.util.HashMap<>();

    static boolean isWeapon(ItemStack st) {
        return weaponKind(st) != 0;
    }

    /** Enhancer: any melee or ranged weapon. */
    static boolean isAnyWeapon(ItemStack st) {
        if (st == null || st.isEmpty()) return false;
        String k = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).toString();
        return k.endsWith("_sword") || k.endsWith("_axe") || k.endsWith("_spear") || k.endsWith("mace")
                || k.endsWith("trident") || k.endsWith("bow") || k.endsWith("crossbow");
    }

    /** 1 = sword, 2 = axe, 3 = bow or crossbow, 0 = anything else. */
    static int weaponKind(ItemStack st) {
        if (st == null || st.isEmpty()) return 0;
        String k = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).toString();
        if (k.endsWith("_sword")) return 1;
        if (k.endsWith("_axe")) return 2;
        if (k.endsWith(":bow") || k.endsWith(":crossbow")) return 3;
        return 0;
    }

    /** 0 = no Enhancer boost, 1 = Enhance (ability) running, 2 = Overforge (ultimate) running. */
    static int enhMode(ServerPlayer p) {
        if (powerOf(p) != Power.ARMORER) return 0;
        Active a = ultimates.get(p.getUUID());
        if (a != null && a.power == Power.ARMORER) return 2;
        Integer e = enhanced.get(p.getUUID());
        return e != null && e > now() ? 1 : 0;
    }

    /** Overforge gives swords and axes a faster swing (sword speed). id -> weapon kind currently boosted. */
    static final java.util.Map<UUID, Integer> enhSpeed = new java.util.HashMap<>();
    private static final String ENH_ATTR = " minecraft:attack_speed modifier ";

    private static void enhSpeedTick(ServerPlayer p) {
        UUID id = p.getUUID();
        int want = enhMode(p) == 2 ? weaponKind(p.getMainHandItem()) : 0;
        if (want != 1 && want != 2) want = 0;
        int have = enhSpeed.getOrDefault(id, 0);
        if (want == have) return;
        if (have != 0) {
            Fx.cmd("attribute " + id + ENH_ATTR + "remove smppowers:enhancer_speed");
            enhSpeed.remove(id);
        }
        if (want != 0) {
            Fx.cmd("attribute " + id + ENH_ATTR + "add smppowers:enhancer_speed " + (want == 1 ? "0.6" : "0.7") + " add_value");
            enhSpeed.put(id, want);
        }
    }

    static void removeEnhSpeed(ServerPlayer p) {
        if (enhSpeed.remove(p.getUUID()) != null) {
            Fx.cmd("attribute " + p.getUUID() + ENH_ATTR + "remove smppowers:enhancer_speed");
        }
    }

    static final java.util.Set<UUID> tridentBoosted = new java.util.HashSet<>();

    static boolean tridentMode(ServerPlayer p) {
        return "trident".equals(data(p).tideUltimate);
    }

    static void removeTridentBoost(ServerPlayer p) {
        if (tridentBoosted.remove(p.getUUID())) {
            Fx.cmd("attribute " + p.getUUID() + " minecraft:attack_speed modifier remove smppowers:tide_trident");
        }
    }

    private static void tridentBoostTick(ServerPlayer p, boolean wantBoost) {
        UUID id = p.getUUID();
        boolean has = tridentBoosted.contains(id);
        if (wantBoost && !has) {
            Fx.cmd("attribute " + id + " minecraft:attack_speed modifier add smppowers:tide_trident 0.5 add_value");
            tridentBoosted.add(id);
        } else if (!wantBoost && has) {
            removeTridentBoost(p);
        }
    }

    static double cooldownSeconds(Power p, int level) {
        double base = config.settings(p).abilityCooldown;
        double f = Math.max(0.3, 1.0 - config.cooldownReductionPerLevel * (level - 1));
        return base * f;
    }

    static double durationScale(int level) {
        return 1.0 + config.durationBonusPerLevel * (level - 1);
    }

    static float damageFor(double base, int level) {
        double v = base * (1.0 + config.damageBonusPerLevel * (level - 1));
        return (float) Math.min(v, config.maxAbilityDamage);
    }

    static void tell(ServerPlayer p, String text, ChatFormatting color) {
        Compat.msg(p, Component.literal(text).withStyle(color));
    }

    static void giveOrDrop(ServerPlayer p, ItemStack stack) {
        if (!p.getInventory().add(stack) && !stack.isEmpty()) {
            dropAt(Compat.level(p), p.position(), stack);
        }
    }

    static void dropAt(ServerLevel level, Vec3 pos, ItemStack stack) {
        level.addFreshEntity(new ItemEntity(level, pos.x, pos.y + 0.5, pos.z, stack));
    }

    // ---------- join / leave ----------

    static void onJoin(ServerPlayer p) {
        Staff.onJoin(p);
        // leftovers from a server stop in the middle of a boost
        Fx.cmd("attribute " + p.getUUID() + ENH_ATTR + "remove smppowers:enhancer_speed");
        Fx.cmd("attribute " + p.getUUID() + ENH_ATTR + "remove smppowers:tide_trident");
        PlayerData d = data(p);
        d.name = p.getName().getString();
        if (Power.byId(d.power) == null) {
            Power chosen = randomPower(null);
            assignPower(p, chosen);
            d.level = Math.max(1, Math.min(config.maxLevel, config.newPlayerLevel)); // first time ever: start level is a setting
            d.charge = 0;
            store.save();
            tell(p, "You got the " + chosen.display + " power at level " + d.level + "! Use /ability. /power info shows everything.", ChatFormatting.GOLD);
        }
        d.level = Math.max(1, Math.min(config.maxLevel, d.level));
        if (d.reveal) {
            d.reveal = false;
            store.save();
            final Power got = Power.byId(d.power);
            if (got != null) Fx.later(60, () -> {
                if (p.isRemoved()) return;
                tell(p, "A global reroll happened while you were away. You are level " + d.level + " with a new power!", ChatFormatting.GOLD);
                Shows.reveal(p, got);
            });
        }
    }

    static void onLeave(ServerPlayer p) {
        UUID id = p.getUUID();
        Staff.onLeave(p);
        ultimates.remove(id);
        enhanced.remove(id);
        shadeFull.remove(id);
        armorerBonusAt.remove(id);
        Extras.clear(id);
        removeEnhSpeed(p);
        removeTridentBoost(p);
        venomArmed.remove(id);
        riftLinks.remove(id);
        Jujutsu.clear(id);
        siphon.remove(id);
        noFall.remove(id);
        slams.remove(id);
        lastPos.remove(id);
        stillPlayers.remove(id);
        zones.removeIf(z -> z.owner.equals(id));
        store.save();
    }

    // ---------- tick ----------

    static void tick(MinecraftServer s) {
        int t = s.getTickCount();
        Extras.tick(s, t);
        Staff.tick(s, t);
        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            if (!p.isAlive()) continue;
            Power power = powerOf(p);
            if (power == null || !enabledFor(p)) continue;
            UUID id = p.getUUID();

            // Stillness tracking (Stone)
            Vec3 prev = lastPos.put(id, p.position());
            if (prev != null && prev.distanceToSqr(p.position()) < 0.0004) stillPlayers.add(id);
            else stillPlayers.remove(id);

            if (power == Power.SHADE) {
                Integer fe = shadeFull.get(id);
                if (fe != null) {
                    if (t < fe) {
                        if (t % 2 == 0) Jujutsu.hideGear(server, p);
                    } else {
                        shadeFull.remove(id);
                        Jujutsu.restoreGear(server, p);
                    }
                }
            } else if (shadeFull.remove(id) != null) {
                Jujutsu.restoreGear(server, p);
            }
            if (t % 10 == 0) passives(p, power);

            Active act = ultimates.get(id);
            if (act != null) {
                if (t >= act.endTick) {
                    ultimates.remove(id);
                    riftLinks.remove(id);
                    tell(p, power.ultimateName + " ended.", ChatFormatting.GRAY);
                } else {
                    ultimateTick(p, act, t);
                }
            }

            {
                Active ta = ultimates.get(id);
                boolean want = ta != null && ta.power == Power.TIDE && tridentMode(p) && p.getMainHandItem().is(Items.TRIDENT);
                if (t % 5 == 0 || want != tridentBoosted.contains(id)) tridentBoostTick(p, want);
            }

            enhSpeedTick(p);

            int[] slam = slams.get(id);
            if (slam != null) Abilities.slamTick(p, power, slam, t);

            if (config.actionBarHud && t % 10 == 0) hud(p, power, t);
        }

        Jujutsu.tick(s, t);
        if (t % 10 == 0) zonePulse(t);
        Fx.tick(s, t);
        if (t == 100) Fx.cleanup();
        if (config.effects && t % 2 == 0) {
            for (Zone z : zones) {
                ServerPlayer o = s.getPlayerList().getPlayer(z.owner);
                if (o == null) continue;
                if (z.follow) {
                    z.pos = o.position();
                    z.level = Compat.level(o);
                }
                Fx.zoneAmbient(z, t);
            }
        }

        // forget expired timers
        venomArmed.values().removeIf(v -> v < t);
        siphon.values().removeIf(v -> v < t);
        noFall.values().removeIf(v -> v < t);
        reaperMarks.values().removeIf(m -> m.end < t);
        if (t % 600 == 0) {
            long cutoff = System.currentTimeMillis() - config.antiFarmMinutes * 60_000L;
            killPairs.values().removeIf(v -> v < cutoff);
        }
        if (t % 6000 == 0) store.save();
    }

    private static void passives(ServerPlayer p, Power power) {
        int d = 60; // refreshed every 10 ticks so it never flickers
        switch (power) {
            case TIDE -> {
                Compat.effect(p, MobEffects.WATER_BREATHING, d, 0);
                Compat.effect(p, MobEffects.DOLPHINS_GRACE, d, 0);
            }
            case EMBER -> Compat.effect(p, MobEffects.FIRE_RESISTANCE, d, 0);
            case GALE -> {
                Compat.effect(p, MobEffects.JUMP_BOOST, d, 1);
                Compat.effect(p, MobEffects.SPEED, d, 0);
            }
            case STONE -> {
                if (stillPlayers.contains(p.getUUID())) Compat.effect(p, MobEffects.RESISTANCE, d, 0);
            }
            case FROST -> Compat.freeze(p, 0);
            case SHADE -> {
                Compat.effect(p, MobEffects.NIGHT_VISION, 400, 0);
                Compat.effect(p, MobEffects.SPEED, d, 0);
                if (data(p).stealth) Compat.effect(p, MobEffects.INVISIBILITY, d, 0);
            }
            case VITAL -> Compat.effect(p, MobEffects.REGENERATION, d, 0);
            case VENOM -> p.removeEffect(MobEffects.POISON);
            case HUNTER -> {
                if (p.getMainHandItem().is(Items.BOW) || p.getMainHandItem().is(Items.CROSSBOW)) {
                    Compat.effect(p, MobEffects.SPEED, d, 0);
                }
            }
            case DRAGON -> {
                if (p.isShiftKeyDown()) Compat.effect(p, MobEffects.SLOW_FALLING, d, 0);
            }
            case GOJO, SUKUNA -> Jujutsu.passives(p, power);
            default -> { }
        }
    }

    private static void ultimateTick(ServerPlayer p, Active act, int t) {
        PowerSettings s = config.settings(act.power);
        int level = data(p).level;
        if (t % 2 == 0) Fx.aura(p, act.power, t);
        switch (act.power) {
            case GALE -> {
                Compat.effect(p, MobEffects.SLOW_FALLING, 40, 0);
                Compat.effect(p, MobEffects.JUMP_BOOST, 40, 3);
                if (p.isSprinting() && !p.onGround()) {
                    Vec3 look = p.getLookAngle();
                    Compat.push(p, look.scale(Math.min(1.8, s.ultimateStrength)));
                }
            }
            case ENHANCER -> {
                Compat.effect(p, MobEffects.STRENGTH, 40, 1);
                Compat.effect(p, MobEffects.HASTE, 40, 1);
                Compat.effect(p, MobEffects.RESISTANCE, 40, 0);
            }
            case METEOR -> Extras.meteorShowerTick(p, s, t, level);
            case STONE -> Compat.effect(p, MobEffects.RESISTANCE, 40, 2);
            case SHADE -> {
                Compat.effect(p, MobEffects.INVISIBILITY, 40, 0);
                Compat.effect(p, MobEffects.SPEED, 40, 1);
            }
            case VITAL -> {
                Compat.effect(p, MobEffects.REGENERATION, 40, 2);
                Compat.effect(p, MobEffects.ABSORPTION, 40, 1);
            }
            case DRAGON -> {
                Compat.effect(p, MobEffects.SLOW_FALLING, 40, 0);
                if (p.isSprinting() && !p.onGround()) {
                    Vec3 look = p.getLookAngle();
                    Compat.push(p, look.scale(Math.min(1.6, s.ultimateStrength + 0.4)));
                    Compat.particles(Compat.level(p), ParticleTypes.PORTAL, p.position(), 6, 0.4);
                }
            }
            case STORM -> {
                if (t % 20 == 0) Abilities.stormPulse(p, s, level);
            }
            case REAPER -> {
                if (t % 10 == 0) Abilities.reaperSweep(p, s);
            }
            case ECHO -> {
                if (t % 20 == 0) Abilities.echoPulse(p, s, level);
            }
            case RIFT -> {
                if (t % 60 == 0) Abilities.riftSwap(p);
            }
            default -> { }
        }
    }

    private static void hud(ServerPlayer p, Power power, int t) {
        PlayerData d = data(p);
        long ms = d.abilityReadyAt - System.currentTimeMillis();
        String ability = ms <= 0 ? "READY" : ((ms + 999) / 1000) + "s";
        Active act = ultimates.get(p.getUUID());
        String ult;
        if (act != null) ult = "ACTIVE " + Math.max(0, (act.endTick - t) / 20) + "s";
        else if (d.level < config.ultimateMinLevel) ult = "needs Lv" + config.ultimateMinLevel;
        else if (d.charge >= 100) ult = "READY";
        else ult = d.charge + "%";
        String icon = config.hudIcons ? power.icon() + " " : "";
        if (Jujutsu.is(power)) {
            Compat.actionBar(p, Component.literal(icon + power.display + " Lv" + d.level + "  |  "
                    + Jujutsu.hud(p, power, d, ult)).withStyle(ChatFormatting.WHITE));
            return;
        }
        Compat.actionBar(p, Component.literal(icon + power.display + " Lv" + d.level
                + "  |  Ability: " + ability + "  |  Ultimate: " + ult).withStyle(ChatFormatting.WHITE));
    }

    // ---------- zones ----------

    private static void zonePulse(int t) {
        Iterator<Zone> it = zones.iterator();
        while (it.hasNext()) {
            Zone z = it.next();
            if (t >= z.endTick) {
                it.remove();
                continue;
            }
            ServerPlayer owner = server.getPlayerList().getPlayer(z.owner);
            if (owner == null) {
                it.remove();
                continue;
            }
            if (z.follow) {
                z.pos = owner.position();
                z.level = Compat.level(owner);
            }
            var particle = switch (z.kind) {
                case FIRE -> ParticleTypes.FLAME;
                case TOXIC -> ParticleTypes.WITCH;
                case FROST -> ParticleTypes.SNOWFLAKE;
                case DRAGON -> ParticleTypes.PORTAL;
                case GRAVITY -> ParticleTypes.PORTAL;
            };
            Compat.particles(z.level, particle, z.pos.add(0, 0.5, 0), 25, z.radius * 0.5);

            for (LivingEntity e : Abilities.targetsAround(owner, z.level, z.pos, z.radius)) {
                switch (z.kind) {
                    case FIRE -> {
                        Compat.ignite(e, 3);
                        if (z.damage > 0) Compat.hurt(e, owner, (float) Math.min(z.damage, config.maxAbilityDamage));
                    }
                    case TOXIC -> {
                        Compat.effect(e, MobEffects.POISON, 60, 1);
                        Compat.effect(e, MobEffects.WEAKNESS, 60, 0);
                    }
                    case FROST -> {
                        Compat.effect(e, MobEffects.SLOWNESS, 40, 2);
                        Compat.freeze(e, 140);
                        if (z.damage > 0) Compat.hurt(e, owner, (float) Math.min(z.damage, config.maxAbilityDamage));
                    }
                    case DRAGON -> {
                        if (z.damage > 0) Compat.hurt(e, owner, (float) Math.min(z.damage, config.maxAbilityDamage));
                    }
                    case GRAVITY -> {
                        Vec3 to = z.pos.add(0, 1, 0).subtract(e.position());
                        if (to.lengthSqr() > 0.25) {
                            Vec3 dir = to.normalize();
                            double k = config.settings(Power.GRAVITY).ultimateStrength;
                            Compat.push(e, new Vec3(dir.x * k, Math.max(-0.1, dir.y * k * 0.5), dir.z * k));
                        }
                        Compat.effect(e, MobEffects.SLOWNESS, 20, 1);
                        if (z.damage > 0) Compat.hurt(e, owner, (float) Math.min(z.damage, config.maxAbilityDamage));
                    }
                }
            }
        }
    }

    // ---------- damage ----------

    /** Returns false to cancel the damage (immunities). */
    static boolean allowDamage(LivingEntity entity, DamageSource source, float amount) {
        if (source.getEntity() instanceof ServerPlayer wa && Staff.weaponBlocked(wa, source)) return false;
        // Enhancer ultimate: shields are knocked down before they can block
        if (source.getEntity() instanceof ServerPlayer ee && ee != entity && entity.isBlocking()) {
            Active ea0 = ultimates.get(ee.getUUID());
            if (ea0 != null && ea0.power == Power.ENHANCER) Compat.disableShield(entity);
        }
        // Armorer: axes lock shields for 10s, Overforge swords for 3s, arrows pierce shields
        if (source.getEntity() instanceof ServerPlayer en && en != entity && entity.isBlocking()) {
            int mode = enhMode(en);
            if (mode > 0 && enabledFor(en)) {
                PowerSettings es = config.settings(Power.ARMORER);
                if (source.getDirectEntity() == en) {
                    int kind = weaponKind(en.getMainHandItem());
                    if (kind == 2) {
                        Compat.disableShield(entity, (int) ((es.abilityStrength > 0 ? es.abilityStrength : 10) * 20));
                        Fx.shieldBreakFx(entity);
                    }
                    else if (kind == 1 && mode == 2) {
                        Compat.disableShield(entity, (int) ((es.ultimateRadius > 0 ? es.ultimateRadius : 3) * 20));
                        Fx.shieldBreakFx(entity);
                    }
                } else if (source.is(DamageTypeTags.IS_PROJECTILE)) {
                    Compat.disableShield(entity, 0); // lowers the shield for this hit so the arrow goes through
                    Fx.shieldBreakFx(entity);
                }
            }
        }
        // Tide trident mode: shields are knocked down before they can block
        if (source.getEntity() instanceof ServerPlayer att && att != entity && entity.isBlocking()
                && powerOf(att) == Power.TIDE && tridentMode(att) && ultimates.containsKey(att.getUUID())
                && att.getMainHandItem().is(Items.TRIDENT)) {
            Compat.disableShield(entity);
        }
        if (!(entity instanceof ServerPlayer p)) return true;
        Power power = powerOf(p);
        if (power == null || !enabledFor(p)) return true;

        if (noFall.containsKey(p.getUUID()) && source.is(DamageTypeTags.IS_FALL)) return false;
        if (Jujutsu.shields(p, source)) return false;
        switch (power) {
            case EMBER -> {
                if (source.is(DamageTypeTags.IS_FIRE)) return false;
            }
            case GALE -> {
                if (source.is(DamageTypeTags.IS_FALL)) return false;
            }
            case FROST -> {
                if (source.is(DamageTypes.FREEZE)) return false;
            }
            case STORM -> {
                if (source.is(DamageTypeTags.IS_LIGHTNING)) return false;
            }
            case GRAVITY -> {
                if (source.is(DamageTypeTags.IS_FALL)) return false;
            }
            case SAND -> {
                if (source.is(DamageTypes.IN_WALL)) return false;
            }
            case GOJO -> {
                if (source.is(DamageTypeTags.IS_FALL)) return false;
            }
            default -> { }
        }
        return true;
    }

    static void afterDamage(LivingEntity entity, DamageSource source, float baseDamage, float taken, boolean blocked) {
        // Tide trident mode: shields stop working and the hit lands like Sharpness V
        if (source.getEntity() instanceof ServerPlayer ta && !bonusHit && entity != ta && powerOf(ta) == Power.TIDE
                && enabledFor(ta) && tridentMode(ta) && ultimates.containsKey(ta.getUUID())
                && ta.getMainHandItem().is(Items.TRIDENT) && !source.is(DamageTypes.MAGIC)) {
            if (blocked || entity.isBlocking()) Compat.disableShield(entity);
            bonusHit = true;
            try {
                Compat.hurt(entity, ta, 3.0f);
            } finally {
                bonusHit = false;
            }
        }
        if (taken <= 0) return;
        if (entity instanceof ServerPlayer overloadVictim) Extras.onDamaged(overloadVictim, taken);

        // Taking damage charges the ultimate
        if (entity instanceof ServerPlayer victim && powerOf(victim) != null) {
            addCharge(victim, config.damageTakenCharge);
        }

        if (!(source.getEntity() instanceof ServerPlayer attacker)) return;
        Power power = powerOf(attacker);
        if (power == null || !enabledFor(attacker) || attacker == entity) return;
        UUID id = attacker.getUUID();
        int t = now();
        int level = data(attacker).level;

        if (power == Power.VITAL && siphon.containsKey(id)) {
            float heal = (float) (taken * config.settings(Power.VITAL).abilityStrength);
            attacker.heal(Math.max(1f, heal));
            Fx.siphonBeam(attacker, entity);
        }
        if (power == Power.VENOM && venomArmed.containsKey(id)) {
            venomArmed.remove(id);
            Fx.venomHit(entity);
            int secs = (int) Math.round(config.settings(Power.VENOM).abilityDuration * durationScale(level));
            Compat.effect(entity, MobEffects.POISON, secs * 20, 1);
            Compat.effect(entity, MobEffects.WEAKNESS, secs * 20, 0);
        }
        // Smash: maces hit 25% harder. Guarded so the bonus hit doesn't trigger another bonus.
        if (power == Power.SMASH && !bonusHit && attacker.getMainHandItem().is(Items.MACE)) {
            bonusHit = true;
            try {
                float extra = Math.min(taken * 0.25f, (float) config.maxAbilityDamage);
                Compat.hurt(entity, attacker, extra);
            } finally {
                bonusHit = false;
            }
        }
        // Enhancer: Enhance boosts weapon hits, Overforge boosts every hit and splashes
        if (power == Power.ENHANCER && !bonusHit) {
            Active ea = ultimates.get(id);
            boolean ult = ea != null && ea.power == Power.ENHANCER;
            Integer en = enhanced.get(id);
            boolean ab = en != null && en > t && isAnyWeapon(attacker.getMainHandItem());
            if (ult || ab) {
                PowerSettings es = config.settings(Power.ENHANCER);
                double f = ult ? es.ultimateStrength : es.abilityStrength;
                float extra = Math.min(taken * (float) f, (float) config.maxAbilityDamage);
                bonusHit = true;
                try {
                    if (extra > 0) Compat.hurt(entity, attacker, extra);
                    if (ult) {
                        for (LivingEntity o : Abilities.targetsAround(attacker, Compat.level(entity), entity.position(), es.ultimateRadius)) {
                            if (o != entity) Compat.hurt(o, attacker, Math.max(1f, extra * 0.5f));
                        }
                    }
                } finally {
                    bonusHit = false;
                }
                Fx.enhancedHit(entity, ult);
            }
        }
        // Armorer: Sharpen = swords hit a bit harder. Overforge = swords too, plus arrows do more damage.
        if (power == Power.ARMORER && !bonusHit) {
            int mode = enhMode(attacker);
            if (mode > 0) {
                PowerSettings es = config.settings(Power.ARMORER);
                boolean melee = source.getDirectEntity() == attacker;
                float extra = 0f;
                if (melee && weaponKind(attacker.getMainHandItem()) == 1) {
                    double v = mode == 2 ? es.ultimateDamage : es.abilityDamage;
                    extra = (float) (v > 0 ? v : 2);
                } else if (mode == 2 && !melee && source.is(DamageTypeTags.IS_PROJECTILE)) {
                    extra = taken * (float) (es.ultimateStrength > 0 ? es.ultimateStrength : 0.3);
                }
                extra = Math.min(extra, (float) config.maxAbilityDamage);
                Integer lastB = armorerBonusAt.get(id);
                if (lastB != null && t - lastB < 12) extra = 0f; // bonus hit at most every 0.6s, spam clicking adds nothing
                if (extra > 0) {
                    armorerBonusAt.put(id, t);
                    bonusHit = true;
                    try {
                        Compat.hurt(entity, attacker, extra);
                    } finally {
                        bonusHit = false;
                    }
                    Fx.armorerHit(entity, mode == 2);
                }
            }
        }
        // Reaper: hits on the marked target do extra damage, double once it is under half health.
        Mark mk = reaperMarks.get(entity.getUUID());
        if (power == Power.REAPER && mk != null && mk.owner.equals(id) && mk.end >= t && !bonusHit) {
            float frac = (float) config.settings(Power.REAPER).abilityStrength;
            if (entity.getHealth() < entity.getMaxHealth() * 0.5f) frac *= 2f;
            bonusHit = true;
            try {
                float extra = Math.min(taken * frac, (float) config.maxAbilityDamage);
                if (extra > 0) Compat.hurt(entity, attacker, extra);
            } finally {
                bonusHit = false;
            }
        }
    }

    // ---------- kills ----------

    static void addCharge(ServerPlayer p, int amount) {
        PlayerData d = data(p);
        if (amount > 0 && Staff.eventIs("doublecharge")) amount *= 2;
        d.charge = Math.max(0, Math.min(100, d.charge + amount));
    }

    static void afterDeath(LivingEntity dead, DamageSource source) {
        if (dead instanceof ServerPlayer victim) {
            ultimates.remove(victim.getUUID());
            Jujutsu.clear(victim.getUUID());
            slams.remove(victim.getUUID());
            if (Staff.duelDeath(victim)) {
                store.save();
                return;
            }
            PlayerData vd = data(victim);
            vd.charge = Math.max(0, config.chargeAfterDeath);
            if (source.getEntity() instanceof ServerPlayer killer && killer != victim) {
                playerKill(killer, victim);
            } else if (config.deathDropsEssence && powerOf(victim) != null && vd.level > 1) {
                // died to a mob, fall, lava, suicide...: the lost level drops as Imperium Essence for anyone to pick up
                vd.level--;
                dropAt(Compat.level(victim), victim.position(), EssenceItems.essence(1));
                tell(victim, "You died and lost a level. It dropped as Imperium Essence. You are now level " + vd.level + ".",
                        ChatFormatting.RED);
            }
            store.save();
            return;
        }

        if (!(source.getEntity() instanceof ServerPlayer killer) || powerOf(killer) == null) return;

        boolean boss = dead instanceof EnderDragon || dead instanceof WitherBoss || dead instanceof Warden;
        if (boss && config.bossesDropEssence) {
            dropAt(Compat.level(dead), dead.position(), EssenceItems.essence(1));
            tell(killer, "The boss dropped an Imperium Essence!", ChatFormatting.LIGHT_PURPLE);
        } else if (dead instanceof Enemy) {
            addCharge(killer, config.mobKillCharge);
        }
    }

    private static void playerKill(ServerPlayer killer, ServerPlayer victim) {
        if (powerOf(killer) == null) return;
        PlayerData kd = data(killer);
        PlayerData vd = data(victim);

        // Anti-farm: same killer and victim only counts once per window
        String key = killer.getUUID() + ">" + victim.getUUID();
        long nowMs = System.currentTimeMillis();
        Long last = killPairs.get(key);
        if (last != null && nowMs - last < config.antiFarmMinutes * 60_000L) {
            tell(killer, "No level for that kill (same player again too soon).", ChatFormatting.GRAY);
            return;
        }
        killPairs.put(key, nowMs);
        kd.kills++;

        addCharge(killer, config.killCharge);

        // Level 1 victims have nothing to lose, so nothing to steal
        if (vd.level <= 1) {
            tell(killer, victim.getName().getString() + " was level 1, no level gained.", ChatFormatting.GRAY);
            return;
        }
        vd.level--;
        tell(victim, "You lost a level. You are now level " + vd.level + ".", ChatFormatting.RED);

        if (kd.level < config.maxLevel) {
            kd.level++;
            tell(killer, "You stole a level! Level " + kd.level + ".", ChatFormatting.GREEN);
        } else {
            dropAt(Compat.level(victim), victim.position(), EssenceItems.essence(1));
            tell(killer, "You are max level, so it dropped as Imperium Essence.", ChatFormatting.LIGHT_PURPLE);
        }
    }
}
