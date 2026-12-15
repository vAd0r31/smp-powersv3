package dev.smppowers;

import java.util.function.Predicate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Every Minecraft call that tends to get renamed between versions lives here.
 * If the build fails after a Minecraft update, the fix is almost always in this one file.
 */
final class Compat {
    private Compat() {}

    static ServerLevel level(Entity e) {
        return (ServerLevel) e.level();
    }

    /** Knocks a raised shield down for 5 seconds (vanilla axe time). */
    static void disableShield(LivingEntity e) {
        disableShield(e, 100);
    }

    /** Puts an item on the hotbar cooldown (the grey sweep). Best effort across versions. */
    static void itemCooldown(net.minecraft.server.level.ServerPlayer p, net.minecraft.world.item.ItemStack stack, int ticks) {
        if (ticks <= 0 || stack.isEmpty()) return;
        try {
            Object cd = p.getClass().getMethod("getCooldowns").invoke(p);
            for (java.lang.reflect.Method m : cd.getClass().getMethods()) {
                if (!m.getName().equals("addCooldown") || m.getParameterCount() != 2 || m.getParameterTypes()[1] != int.class) continue;
                Class<?> t0 = m.getParameterTypes()[0];
                if (t0.isAssignableFrom(net.minecraft.world.item.ItemStack.class)) {
                    m.invoke(cd, stack, ticks);
                    return;
                }
                if (t0 == net.minecraft.world.item.Item.class) {
                    m.invoke(cd, stack.getItem(), ticks);
                    return;
                }
            }
        } catch (Throwable ignored) {
            // the grey sweep is only a nicety
        }
    }

    /** Lowers a raised shield. With ticks > 0 the shield also stays on cooldown that long. Best effort across versions. */
    static void disableShield(LivingEntity e, int ticks) {
        net.minecraft.world.item.ItemStack shield = e.getUseItem();
        if (shield.isEmpty()) shield = e.getOffhandItem();
        try {
            e.stopUsingItem();
        } catch (Throwable ignored) {
            // ignore
        }
        if (ticks <= 0) return;
        try {
            Object cd = e.getClass().getMethod("getCooldowns").invoke(e);
            for (java.lang.reflect.Method m : cd.getClass().getMethods()) {
                if (!m.getName().equals("addCooldown") || m.getParameterCount() != 2 || m.getParameterTypes()[1] != int.class) continue;
                Class<?> t0 = m.getParameterTypes()[0];
                if (t0.isAssignableFrom(net.minecraft.world.item.ItemStack.class)) {
                    m.invoke(cd, shield, ticks);
                    return;
                }
                if (t0 == net.minecraft.world.item.Item.class) {
                    m.invoke(cd, shield.getItem(), ticks);
                    return;
                }
            }
        } catch (Throwable ignored) {
            // fall through to the vanilla way
        }
        try {
            for (java.lang.reflect.Method m : e.getClass().getMethods()) {
                if (!m.getName().equals("disableShield")) continue;
                if (m.getParameterCount() == 0) {
                    m.invoke(e);
                    return;
                }
                if (m.getParameterCount() == 1 && m.getParameterTypes()[0] == net.minecraft.world.item.ItemStack.class) {
                    m.invoke(e, shield);
                    return;
                }
            }
        } catch (Throwable ignored) {
            // nothing else to try
        }
    }

    /** Damage that counts as a player hit (so kills credit the player). */
    static void hurt(LivingEntity target, ServerPlayer source, float amount) {
        ServerLevel l = level(target);
        // Ability damage must land in full: clear the "just got hurt" timer (otherwise a hit that
        // comes right after another one is mostly ignored) and use magic damage credited to the
        // player, which armor does not shrink. Falls back to a normal player hit if it can't be found.
        clearIFrames(target);
        net.minecraft.world.damagesource.DamageSource ds = null;
        try {
            if (!triedMagic) {
                triedMagic = true;
                for (java.lang.reflect.Method m : l.damageSources().getClass().getMethods()) {
                    if (m.getName().equals("indirectMagic") && m.getParameterCount() == 2) {
                        indirectMagic = m;
                        break;
                    }
                }
            }
            if (indirectMagic != null) ds = (net.minecraft.world.damagesource.DamageSource) indirectMagic.invoke(l.damageSources(), source, source);
        } catch (Throwable ignored) {
            // use the fallback below
        }
        if (ds == null) ds = l.damageSources().playerAttack(source);
        target.hurtServer(l, ds, amount);
    }

    private static boolean triedMagic = false;
    private static java.lang.reflect.Method indirectMagic = null;

    /** Applies a potion effect looked up by field name, trying each name in order (survives renames). */
    @SuppressWarnings("unchecked")
    static void effectNamed(LivingEntity e, int ticks, int amplifier, String... names) {
        for (String n : names) {
            try {
                Object o = net.minecraft.world.effect.MobEffects.class.getField(n).get(null);
                effect(e, (Holder<MobEffect>) o, ticks, amplifier);
                return;
            } catch (Exception ignored) {
                // try the next name
            }
        }
    }

    static void hurtMagic(LivingEntity target, float amount) {
        ServerLevel l = level(target);
        target.hurtServer(l, l.damageSources().magic(), amount);
    }

    static void effect(LivingEntity e, Holder<MobEffect> effect, int ticks, int amplifier) {
        e.addEffect(new MobEffectInstance(effect, ticks, amplifier, true, false, true));
    }

    // ---- reflection helpers (these fields are private / renamed in 26.x) ----
    private static java.lang.reflect.Field findField(Class<?> c, String name) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try { java.lang.reflect.Field f = k.getDeclaredField(name); f.setAccessible(true); return f; } catch (Throwable ignored) {}
        }
        return null;
    }
    private static java.lang.reflect.Field fInvul, fHurtMarked, fSwinging;
    private static boolean fInvulTried, fHurtTried, fSwingTried;

    static void clearIFrames(Entity e) {
        try {
            if (!fInvulTried) { fInvulTried = true; fInvul = findField(Entity.class, "invulnerableTime"); }
            if (fInvul != null) fInvul.setInt(e, 0);
        } catch (Throwable ignored) {}
    }

    static boolean isSwinging(LivingEntity e) {
        try {
            if (!fSwingTried) { fSwingTried = true; fSwinging = findField(LivingEntity.class, "swinging"); }
            if (fSwinging != null) return fSwinging.getBoolean(e);
        } catch (Throwable ignored) {}
        return true; // unknown: rely on the speed jump alone
    }

    static void syncMotion(Entity e) {
        try {
            if (!fHurtTried) { fHurtTried = true; fHurtMarked = findField(Entity.class, "hurtMarked"); }
            if (fHurtMarked != null) { fHurtMarked.setBoolean(e, true); return; }
        } catch (Throwable ignored) {}
        if (e instanceof ServerPlayer sp) {
            try {
                Object pk = Class.forName("net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket")
                        .getConstructor(Entity.class).newInstance(e);
                sp.connection.send((net.minecraft.network.protocol.Packet<?>) pk);
            } catch (Throwable ignored) {}
        }
    }

    static void push(Entity e, Vec3 velocity) {
        e.setDeltaMovement(velocity);
        syncMotion(e); // tells the client about the new velocity
    }

    static void ignite(Entity e, int seconds) {
        e.igniteForSeconds(seconds);
    }

    static void freeze(LivingEntity e, int ticks) {
        e.setTicksFrozen(ticks);
    }

    static void actionBar(ServerPlayer p, Component c) {
        p.connection.send(new net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket(c));
    }

    static void msg(ServerPlayer p, Component c) {
        p.sendSystemMessage(c);
    }

    static void particles(ServerLevel l, ParticleOptions type, Vec3 pos, int count, double spread) {
        l.sendParticles(type, pos.x, pos.y, pos.z, count, spread, spread / 2.0, spread, 0.02);
    }

    /** Finds the lightning bolt entity type by name so a rename can't break the build. */
    @SuppressWarnings("rawtypes")
    static net.minecraft.world.entity.EntityType lightningType() {
        try {
            for (java.lang.reflect.Field f : net.minecraft.world.entity.EntityType.class.getFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) && f.getName().contains("LIGHTNING")) {
                    return (net.minecraft.world.entity.EntityType) f.get(null);
                }
            }
        } catch (Exception ignored) {
            // fall through
        }
        return null;
    }

    /** Points an item at a custom model from the resource pack (assets/smppowers/items/<name>.json). */
    static void itemModel(net.minecraft.world.item.ItemStack stack, String name) {
        stack.set(net.minecraft.core.component.DataComponents.ITEM_MODEL,
                net.minecraft.resources.Identifier.fromNamespaceAndPath("smppowers", name));
    }

    static boolean isEnd(Level l) {
        return l.dimension() == Level.END;
    }

    static String dimensionId(Level l) {
        return l.dimension().identifier().toString();
    }

    static Predicate<CommandSourceStack> admin() {
        return Commands.hasPermission(Commands.LEVEL_GAMEMASTERS);
    }

    static boolean damageIs(DamageSource s, net.minecraft.tags.TagKey<net.minecraft.world.damagesource.DamageType> tag) {
        return s.is(tag);
    }
}
