package dev.smppowers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * The four newer powers: Meteor, Joker, Gambit and Overload.
 * All their numbers live in config.json (PowerSettings), this class is only the behavior.
 */
final class Extras {
    private Extras() {}

    private static final Random R = new Random();

    // ---------- shared helpers ----------

    private static int ticks(double seconds) {
        return Math.max(1, (int) Math.round(seconds * 20));
    }

    private static boolean ok(ServerPlayer p) {
        return p != null && !p.isRemoved() && p.isAlive();
    }

    private static String hex(Power pw) {
        return String.format(Locale.ROOT, "#%06X", pw.color & 0xFFFFFF);
    }

    static void actionbar(ServerPlayer p, String text, String color) {
        String safe = text.replace("\\", "").replace("\"", "");
        Fx.cmd("title " + p.getUUID() + " actionbar {\"text\":\"" + safe + "\",\"color\":\"" + color + "\",\"bold\":true}");
    }

    static void bigTitle(ServerPlayer p, String text, String sub, String color) {
        String u = p.getUUID().toString();
        String t = text.replace("\\", "").replace("\"", "");
        String s = sub.replace("\\", "").replace("\"", "");
        Fx.cmd("title " + u + " times 2 30 10");
        Fx.cmd("title " + u + " subtitle {\"text\":\"" + s + "\",\"color\":\"white\"}");
        Fx.cmd("title " + u + " title {\"text\":\"" + t + "\",\"color\":\"" + color + "\",\"bold\":true}");
    }

    /** Where the player is pointing: the entity or block in front, up to range blocks away. */
    static Vec3 aimPoint(ServerPlayer p, double range) {
        ServerLevel l = Compat.level(p);
        LivingEntity t = Abilities.lookTarget(p, range);
        if (t != null) return new Vec3(t.getX(), Fx.groundY(l, t.position()), t.getZ());
        Vec3 eye = p.getEyePosition();
        Vec3 look = p.getLookAngle();
        Vec3 last = eye;
        for (double d = 1; d <= range; d += 0.5) {
            Vec3 v = eye.add(look.scale(d));
            if (!l.getBlockState(BlockPos.containing(v.x, v.y, v.z)).isAir()) {
                return new Vec3(last.x, Fx.groundY(l, last), last.z);
            }
            last = v;
        }
        return new Vec3(last.x, Fx.groundY(l, last), last.z);
    }

    // =====================================================================
    //  METEOR
    // =====================================================================

    /** A meteor that lands on spot after delay ticks and hurts everyone within radius. */
    static void dropMeteor(ServerPlayer owner, Vec3 spot, int delay, double radius, float damage, int burnSeconds, double size) {
        ServerLevel l = Compat.level(owner);
        Fx.meteorWarn(l, spot, radius, delay);
        Fx.meteorFall(l, spot, delay, size);
        Fx.later(delay, () -> {
            if (!ok(owner)) return;
            Fx.meteorImpact(l, spot, radius);
            for (LivingEntity e : Abilities.targetsAround(owner, l, spot, radius)) {
                Compat.hurt(e, owner, damage);
                if (burnSeconds > 0) Compat.ignite(e, burnSeconds);
                Vec3 away = e.position().subtract(spot).multiply(1, 0, 1);
                away = away.lengthSqr() < 0.01 ? new Vec3(0, 0, 1) : away.normalize();
                Compat.push(e, new Vec3(away.x * 1.3, 0.8, away.z * 1.3));
            }
        });
    }

    static boolean meteorAbility(ServerPlayer p, PowerSettings s, int lvl) {
        Vec3 spot = aimPoint(p, 45);
        double radius = s.abilityRadius > 0 ? s.abilityRadius : 5;
        int delay = Math.max(12, ticks(s.abilityDuration > 0 ? s.abilityDuration : 1.5));
        float dmg = PowerEngine.damageFor(s.abilityDamage > 0 ? s.abilityDamage : 8, lvl);
        dropMeteor(p, spot, delay, radius, dmg, 4, 2.6);
        PowerEngine.tell(p, "Meteor incoming!", ChatFormatting.GOLD);
        return true;
    }

    /** Called every tick while Meteor Shower runs. */
    static void meteorShowerTick(ServerPlayer p, PowerSettings s, int t, int lvl) {
        double perSecond = s.ultimateStrength > 0 ? s.ultimateStrength : 2.5;
        int every = Math.max(2, (int) Math.round(20 / perSecond));
        if (t % every != 0) return;
        ServerLevel l = Compat.level(p);
        double range = s.ultimateRadius > 0 ? s.ultimateRadius : 14;
        List<LivingEntity> targets = Abilities.targetsAround(p, l, p.position(), range);
        Vec3 spot;
        if (!targets.isEmpty() && R.nextInt(3) != 0) {
            LivingEntity e = targets.get(R.nextInt(targets.size()));
            spot = new Vec3(e.getX() + (R.nextDouble() - 0.5) * 5, e.getY(), e.getZ() + (R.nextDouble() - 0.5) * 5);
        } else {
            double a = R.nextDouble() * Math.PI * 2, d = range * (0.25 + 0.75 * R.nextDouble());
            spot = new Vec3(p.getX() + Math.cos(a) * d, p.getY(), p.getZ() + Math.sin(a) * d);
        }
        spot = new Vec3(spot.x, Fx.groundY(l, spot), spot.z);
        float dmg = PowerEngine.damageFor(s.ultimateDamage > 0 ? s.ultimateDamage : 6, lvl);
        dropMeteor(p, spot, 22, 3.5, dmg, 3, 1.7);
    }

    // =====================================================================
    //  JOKER
    // =====================================================================

    private static final String[] JOKER_NAMES = { "ACE OF SPEED", "ACE OF HEARTS", "KING OF STRENGTH", "QUEEN'S GUARD",
            "CLUBS SMASH", "JOKER'S TRICK", "BLANK CARD", "BACKFIRE" };
    private static final int[] JOKER_WEIGHT = { 16, 16, 16, 11, 14, 13, 4, 10 };

    static boolean jokerAbility(ServerPlayer p, PowerSettings s, int lvl) {
        ServerLevel l = Compat.level(p);
        int total = 0;
        for (int w : JOKER_WEIGHT) total += w;
        int roll = R.nextInt(total), pick = 0;
        for (int i = 0; i < JOKER_WEIGHT.length; i++) {
            roll -= JOKER_WEIGHT[i];
            if (roll < 0) {
                pick = i;
                break;
            }
        }
        int dur = ticks(s.abilityDuration > 0 ? s.abilityDuration : 8);
        double rad = s.abilityRadius > 0 ? s.abilityRadius : 7;
        float dmg = PowerEngine.damageFor(s.abilityDamage > 0 ? s.abilityDamage : 6, lvl);
        boolean good = pick != 6 && pick != 7;
        switch (pick) {
            case 0 -> {
                Compat.effect(p, MobEffects.SPEED, dur, 2);
                Compat.effect(p, MobEffects.JUMP_BOOST, dur, 1);
            }
            case 1 -> {
                Compat.effect(p, MobEffects.REGENERATION, dur, 2);
                Compat.effect(p, MobEffects.ABSORPTION, dur, 1);
            }
            case 2 -> Compat.effect(p, MobEffects.STRENGTH, dur, 1);
            case 3 -> Compat.effect(p, MobEffects.RESISTANCE, dur, 1);
            case 4 -> {
                for (LivingEntity e : Abilities.targetsAround(p, l, p.position(), rad)) {
                    Compat.hurt(e, p, dmg);
                    Vec3 away = e.position().subtract(p.position()).multiply(1, 0, 1);
                    away = away.lengthSqr() < 0.01 ? new Vec3(0, 0, 1) : away.normalize();
                    Compat.push(e, new Vec3(away.x * 1.5, 0.7, away.z * 1.5));
                }
            }
            case 5 -> {
                for (LivingEntity e : Abilities.targetsAround(p, l, p.position(), rad + 1)) {
                    Compat.effect(e, MobEffects.SLOWNESS, 60, 1);
                    Compat.effectNamed(e, 60, 0, "BLINDNESS");
                    Compat.effectNamed(e, 40, 0, "NAUSEA", "CONFUSION");
                }
            }
            case 6 -> { /* blank card, nothing happens */ }
            default -> {
                Compat.hurtMagic(p, 3f);
                Compat.effect(p, MobEffects.WEAKNESS, 80, 0);
            }
        }
        actionbar(p, "JOKER: " + JOKER_NAMES[pick] + (good ? "" : (pick == 6 ? "  (nothing)" : "  (ouch)")), good ? "gold" : "red");
        Fx.jokerCard(l, p.position(), pick, good);
        return true;
    }

    private static final String[] REELS = { "7", "$", "*", "#", "X", "@" };

    /** The slot machine. Rolls the result first, then plays the spin and applies it when the reels stop. */
    static boolean jokerUltimate(ServerPlayer p, PowerSettings s, int lvl) {
        ServerLevel l = Compat.level(p);
        int dur = ticks(s.ultimateDuration > 0 ? s.ultimateDuration : 10);
        double rad = s.ultimateRadius > 0 ? s.ultimateRadius : 12;
        float dmg = PowerEngine.damageFor(s.ultimateDamage > 0 ? s.ultimateDamage : 14, lvl);

        int roll = R.nextInt(100);
        final int kind = roll < 27 ? 2 : (roll < 67 ? 1 : 0); // 2 = jackpot, 1 = pair, 0 = bust
        final int[] fin = new int[3];
        if (kind == 2) {
            fin[0] = fin[1] = fin[2] = 0; // 7 7 7
        } else if (kind == 1) {
            int a = 1 + R.nextInt(REELS.length - 1), b;
            do {
                b = R.nextInt(REELS.length);
            } while (b == a);
            fin[0] = a;
            fin[1] = a;
            fin[2] = b;
        } else {
            List<Integer> all = new ArrayList<>();
            for (int i = 1; i < REELS.length; i++) all.add(i);
            java.util.Collections.shuffle(all, R);
            fin[0] = all.get(0);
            fin[1] = all.get(1);
            fin[2] = all.get(2);
        }
        final int[] stops = { 24, 36, 48 };
        final String gold = "gold";
        for (int f = 0; f <= 50; f += 2) {
            final int frame = f;
            Fx.later(f, () -> {
                if (!ok(p)) return;
                String[] shown = new String[3];
                for (int i = 0; i < 3; i++) shown[i] = frame >= stops[i] ? REELS[fin[i]] : REELS[R.nextInt(REELS.length)];
                actionbar(p, "[ " + shown[0] + " | " + shown[1] + " | " + shown[2] + " ]", frame >= 48 ? (kind == 2 ? gold : (kind == 1 ? "green" : "red")) : "yellow");
                boolean stop = frame == stops[0] || frame == stops[1] || frame == stops[2];
                Fx.sound(l, p.position(), stop ? "minecraft:block.note_block.pling" : "minecraft:block.note_block.hat", stop ? 1.4f : 0.8f, stop ? 1.0f + frame * 0.012f : 1.6f);
                Fx.slotSpin(l, p.position(), frame, stop);
            });
        }
        Fx.later(52, () -> {
            if (!ok(p)) return;
            Vec3 pos = p.position();
            if (kind == 2) {
                bigTitle(p, "JACKPOT!!!", "7 | 7 | 7", gold);
                Compat.effect(p, MobEffects.RESISTANCE, dur, 3);
                Compat.effect(p, MobEffects.STRENGTH, dur, 2);
                Compat.effect(p, MobEffects.REGENERATION, dur, 2);
                Compat.effect(p, MobEffects.SPEED, dur, 1);
                Compat.effect(p, MobEffects.ABSORPTION, dur, 3);
                blast(p, l, pos, rad, dmg, 1.8, true);
            } else if (kind == 1) {
                bigTitle(p, "TWO OF A KIND", REELS[fin[0]] + " | " + REELS[fin[1]] + " | " + REELS[fin[2]], "green");
                Compat.effect(p, MobEffects.STRENGTH, dur, 1);
                Compat.effect(p, MobEffects.SPEED, dur, 1);
                Compat.effect(p, MobEffects.REGENERATION, dur, 0);
                blast(p, l, pos, rad * 0.7, dmg * 0.55f, 1.2, true);
            } else {
                bigTitle(p, "THE HOUSE WINS", REELS[fin[0]] + " | " + REELS[fin[1]] + " | " + REELS[fin[2]], "red");
                Compat.effect(p, MobEffects.WEAKNESS, 80, 0);
                Compat.effect(p, MobEffects.SLOWNESS, 60, 0);
                blast(p, l, pos, rad * 0.5, dmg * 0.35f, 0.9, false);
            }
            Fx.jackpotFx(l, pos, kind);
        });
        PowerEngine.tell(p, "Spinning...", ChatFormatting.GOLD);
        return true;
    }

    private static void blast(ServerPlayer p, ServerLevel l, Vec3 pos, double radius, float dmg, double knock, boolean glow) {
        for (LivingEntity e : Abilities.targetsAround(p, l, pos, radius)) {
            Compat.hurt(e, p, dmg);
            if (glow) Compat.effect(e, MobEffects.GLOWING, 100, 0);
            Vec3 away = e.position().subtract(pos).multiply(1, 0, 1);
            away = away.lengthSqr() < 0.01 ? new Vec3(0, 0, 1) : away.normalize();
            Compat.push(e, new Vec3(away.x * knock, 0.6, away.z * knock));
        }
    }

    // =====================================================================
    //  GAMBIT (invisible traps)
    // =====================================================================

    private static final class Trap {
        final UUID owner;
        final ServerLevel level;
        final Vec3 pos;
        final int expire;
        final double radius;
        final float damage;
        final boolean big;

        Trap(UUID owner, ServerLevel level, Vec3 pos, int expire, double radius, float damage, boolean big) {
            this.owner = owner;
            this.level = level;
            this.pos = pos;
            this.expire = expire;
            this.radius = radius;
            this.damage = damage;
            this.big = big;
        }
    }

    private static final List<Trap> traps = new ArrayList<>();

    private static void limitTraps(UUID owner, int max) {
        int count = 0;
        for (Trap t : traps) if (t.owner.equals(owner)) count++;
        Iterator<Trap> it = traps.iterator();
        while (count > max && it.hasNext()) {
            Trap t = it.next();
            if (t.owner.equals(owner)) {
                it.remove();
                count--;
            }
        }
    }

    static boolean gambitAbility(ServerPlayer p, PowerSettings s, int lvl) {
        ServerLevel l = Compat.level(p);
        int now = PowerEngine.now();
        Vec3 spot = new Vec3(p.getX(), Fx.groundY(l, p.position()), p.getZ());
        int life = ticks(s.abilityDuration > 0 ? s.abilityDuration : 60);
        double rad = s.abilityRadius > 0 ? s.abilityRadius : 2;
        float dmg = PowerEngine.damageFor(s.abilityDamage > 0 ? s.abilityDamage : 5, lvl);
        int max = (int) Math.max(1, s.abilityStrength > 0 ? s.abilityStrength : 3);
        traps.add(new Trap(p.getUUID(), l, spot, now + life, rad, dmg, false));
        limitTraps(p.getUUID(), max);
        Fx.trapSet(l, spot);
        PowerEngine.tell(p, "Trap set. It stays hidden until someone steps on it.", ChatFormatting.GREEN);
        return true;
    }

    static boolean gambitUltimate(ServerPlayer p, PowerSettings s, int lvl) {
        ServerLevel l = Compat.level(p);
        int now = PowerEngine.now();
        int life = ticks(s.ultimateDuration > 0 ? s.ultimateDuration : 20);
        double area = s.ultimateRadius > 0 ? s.ultimateRadius : 12;
        float dmg = PowerEngine.damageFor(s.ultimateDamage > 0 ? s.ultimateDamage : 8, lvl);
        int count = (int) Math.max(4, s.ultimateStrength > 0 ? s.ultimateStrength : 14);
        for (int i = 0; i < count; i++) {
            double a = R.nextDouble() * Math.PI * 2, d = 2 + (area - 2) * Math.sqrt(R.nextDouble());
            Vec3 v = new Vec3(p.getX() + Math.cos(a) * d, p.getY(), p.getZ() + Math.sin(a) * d);
            v = new Vec3(v.x, Fx.groundY(l, v), v.z);
            traps.add(new Trap(p.getUUID(), l, v, now + life, 2.2, dmg, true));
            final Vec3 at = v;
            Fx.later(i, () -> Fx.trapSet(l, at));
        }
        PowerEngine.tell(p, "The whole area is trapped.", ChatFormatting.GREEN);
        return true;
    }

    private static void springTrap(ServerPlayer owner, Trap t, LivingEntity victim) {
        int type = R.nextInt(4);
        Fx.trapTrigger(t.level, victim.position(), type, t.big);
        Compat.hurt(victim, owner, t.damage);
        switch (type) {
            case 0 -> { // snare
                Compat.effect(victim, MobEffects.SLOWNESS, t.big ? 80 : 60, 9);
                Compat.effect(victim, MobEffects.MINING_FATIGUE, 60, 2);
            }
            case 1 -> Compat.push(victim, new Vec3(0, t.big ? 1.6 : 1.3, 0)); // launch
            case 2 -> { // blast
                Vec3 away = victim.position().subtract(t.pos).multiply(1, 0, 1);
                away = away.lengthSqr() < 0.01 ? new Vec3(0, 0, 1) : away.normalize();
                Compat.push(victim, new Vec3(away.x * 1.8, 0.7, away.z * 1.8));
                Compat.hurt(victim, owner, t.damage * 0.5f);
            }
            default -> { // blind
                Compat.effectNamed(victim, 80, 0, "BLINDNESS");
                Compat.effectNamed(victim, 80, 0, "NAUSEA", "CONFUSION");
                Compat.effect(victim, MobEffects.SLOWNESS, 60, 1);
            }
        }
    }

    // =====================================================================
    //  OVERLOAD
    // =====================================================================

    /** per player: {endTick, stored, multiplier, ult (0 or 1)} */
    private static final Map<UUID, double[]> stance = new HashMap<>();

    static boolean overloadAbility(ServerPlayer p, PowerSettings s, int lvl) {
        int now = PowerEngine.now();
        double[] cur = stance.get(p.getUUID());
        double stored = cur == null ? 0 : cur[1];
        stance.put(p.getUUID(), new double[] { now + ticks(s.abilityDuration > 0 ? s.abilityDuration : 8), stored, 1.5, 0 });
        PowerEngine.tell(p, "Absorbing. Hits you take are stored, then released.", ChatFormatting.YELLOW);
        Fx.overloadOn(Compat.level(p), p.position());
        return true;
    }

    static boolean overloadUltimate(ServerPlayer p, PowerSettings s, int lvl) {
        int now = PowerEngine.now();
        double[] cur = stance.get(p.getUUID());
        double stored = cur == null ? 0 : cur[1];
        stance.put(p.getUUID(), new double[] { now + ticks(s.ultimateDuration > 0 ? s.ultimateDuration : 12), stored, 3.0, 1 });
        PowerEngine.tell(p, "DISCHARGE: every hit you take is stored and tripled.", ChatFormatting.YELLOW);
        Fx.overloadOn(Compat.level(p), p.position());
        return true;
    }

    /** Called from PowerEngine.afterDamage for every hit a player takes. */
    static void onDamaged(ServerPlayer victim, float taken) {
        double[] st = stance.get(victim.getUUID());
        if (st == null || taken <= 0) return;
        if (PowerEngine.powerOf(victim) != Power.OVERLOAD) return;
        PowerSettings s = PowerEngine.config.settings(Power.OVERLOAD);
        double cap = (st[3] > 0 ? (s.ultimateDamage > 0 ? s.ultimateDamage : 60) : (s.abilityDamage > 0 ? s.abilityDamage : 40)) / st[2];
        st[1] = Math.min(cap, st[1] + taken);
        victim.heal((float) (taken * (st[3] > 0 ? 0.5 : 0.35)));
        Fx.overloadAbsorb(Compat.level(victim), victim.position(), st[1] / Math.max(1, cap));
    }

    private static void release(ServerPlayer p, double[] st) {
        PowerSettings s = PowerEngine.config.settings(Power.OVERLOAD);
        ServerLevel l = Compat.level(p);
        boolean ult = st[3] > 0;
        double cap = ult ? (s.ultimateDamage > 0 ? s.ultimateDamage : 60) : (s.abilityDamage > 0 ? s.abilityDamage : 40);
        double radius = ult ? (s.ultimateRadius > 0 ? s.ultimateRadius : 10) : (s.abilityRadius > 0 ? s.abilityRadius : 7);
        float dmg = (float) Math.min(cap, st[1] * st[2]);
        if (dmg < 2f) {
            PowerEngine.tell(p, "Nothing stored. The charge fizzles out.", ChatFormatting.GRAY);
            Fx.overloadRelease(l, p.position(), radius * 0.4, new ArrayList<>(), 0.2);
            return;
        }
        List<LivingEntity> targets = Abilities.targetsAround(p, l, p.position(), radius);
        Fx.overloadRelease(l, p.position(), radius, targets, Math.min(1.0, dmg / cap));
        for (LivingEntity e : targets) {
            Compat.hurt(e, p, dmg);
            Vec3 away = e.position().subtract(p.position()).multiply(1, 0, 1);
            away = away.lengthSqr() < 0.01 ? new Vec3(0, 0, 1) : away.normalize();
            Compat.push(e, new Vec3(away.x * (1.2 + dmg / 40), 0.7, away.z * (1.2 + dmg / 40)));
        }
        PowerEngine.tell(p, "RELEASE: " + Math.round(dmg) + " damage!", ChatFormatting.GOLD);
    }

    // =====================================================================
    //  per-tick work and cleanup
    // =====================================================================

    static void tick(MinecraftServer srv, int t) {
        if (!traps.isEmpty() && t % 4 == 0) {
            Iterator<Trap> it = traps.iterator();
            while (it.hasNext()) {
                Trap tr = it.next();
                ServerPlayer owner = srv.getPlayerList().getPlayer(tr.owner);
                if (t >= tr.expire || owner == null || PowerEngine.powerOf(owner) != Power.GAMBIT) {
                    it.remove();
                    continue;
                }
                if (t % 40 == 0) Fx.p(tr.level, "ENCHANT", tr.pos.add(0, 0.15, 0), 1, 0.3, 0.02, 0.3, 0);
                List<LivingEntity> hit = Abilities.targetsAround(owner, tr.level, tr.pos, tr.radius);
                LivingEntity victim = null;
                for (LivingEntity e : hit) {
                    if (e.position().distanceTo(tr.pos) <= tr.radius && Math.abs(e.getY() - tr.pos.y) < 2.5) {
                        victim = e;
                        break;
                    }
                }
                if (victim != null) {
                    it.remove();
                    springTrap(owner, tr, victim);
                }
            }
        }
        if (!stance.isEmpty()) {
            Iterator<Map.Entry<UUID, double[]>> it = stance.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<UUID, double[]> en = it.next();
                ServerPlayer p = srv.getPlayerList().getPlayer(en.getKey());
                double[] st = en.getValue();
                if (p == null || PowerEngine.powerOf(p) != Power.OVERLOAD || !p.isAlive()) {
                    it.remove();
                    continue;
                }
                if (t >= st[0]) {
                    it.remove();
                    release(p, st);
                    continue;
                }
                if (t % 4 == 0) {
                    PowerSettings s = PowerEngine.config.settings(Power.OVERLOAD);
                    double cap = (st[3] > 0 ? (s.ultimateDamage > 0 ? s.ultimateDamage : 60) : (s.abilityDamage > 0 ? s.abilityDamage : 40)) / st[2];
                    Fx.overloadCharge(Compat.level(p), p.position(), st[1] / Math.max(1, cap), t);
                }
                if (t % 10 == 0) {
                    int secs = (int) Math.ceil((st[0] - t) / 20.0);
                    actionbar(p, "STORED " + Math.round(st[1] * st[2]) + "   release in " + secs + "s", "yellow");
                }
            }
        }
    }

    static void clear(UUID id) {
        traps.removeIf(tr -> tr.owner.equals(id));
        stance.remove(id);
    }

    static void clearAll() {
        traps.clear();
        stance.clear();
    }
}
