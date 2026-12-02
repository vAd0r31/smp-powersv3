package dev.smppowers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * Animated chest screens: the power reveal (reroll), the Joker slot machine and the Joker card flip.
 * They are normal chest menus drawn by the server, so nobody needs a mod. Each frame just redraws the page.
 */
final class Shows {
    private Shows() {}

    private static final Random R = new Random();
    private static final String[] RAINBOW = { "RED", "ORANGE", "YELLOW", "LIME", "CYAN", "LIGHT_BLUE", "PURPLE", "MAGENTA" };

    static void snd(ServerPlayer p, String id, float vol, float pitch) {
        Fx.cmd("playsound " + id + " master " + p.getUUID() + " " + Fx.f(p.getX()) + " " + Fx.f(p.getY()) + " " + Fx.f(p.getZ()) + " " + vol + " " + pitch);
    }

    private static String hex(Power pw) {
        return String.format(Locale.ROOT, "#%06X", pw.color & 0xFFFFFF);
    }

    /** One animated screen. Draws itself from its own state; every frame changes the state and redraws. */
    abstract static class Show implements AdminGui.Page {
        final ServerPlayer viewer;
        final String title;
        String theme = "PURPLE";
        AdminGui.Menu menu;

        Show(ServerPlayer v, String title) {
            this.viewer = v;
            this.title = title;
        }

        @Override public String title() { return title; }
        @Override public boolean controls() { return false; }
        @Override public String theme() { return theme; }

        @Override
        public void render(AdminGui.Menu m) {
            menu = m;
            draw(m);
        }

        abstract void draw(AdminGui.Menu m);

        boolean live() {
            return menu != null && viewer != null && !viewer.isRemoved() && viewer.containerMenu == menu;
        }

        void redraw() {
            if (live()) menu.refresh();
        }

        void start() {
            AdminGui.open(viewer, this);
        }

        void closeLater(int ticks) {
            Fx.later(ticks, () -> {
                if (live()) viewer.closeContainer();
            });
        }
    }

    // =====================================================================
    //  REROLL REVEAL: a spinning strip of powers that slows down and lands on the new power
    // =====================================================================

    static void reveal(ServerPlayer p, Power result) {
        List<Power> src = new ArrayList<>(RerollAll.pool());
        if (!src.contains(result)) src.add(result);
        for (Power x : new Power[] { Power.TIDE, Power.EMBER, Power.GALE, Power.STONE }) if (src.size() < 6 && !src.contains(x)) src.add(x);
        final int L = 36;
        final List<Power> strip = new ArrayList<>();
        while (strip.size() < L) {
            List<Power> c = new ArrayList<>(src);
            Collections.shuffle(c, R);
            strip.addAll(c);
        }
        while (strip.size() > L) strip.remove(strip.size() - 1);
        strip.set(L - 5, result);

        final int[] st = { 0, 0 }; // {offset, phase}
        Show sh = new Show(p, "Rerolling your power") {
            @Override
            void draw(AdminGui.Menu m) {
                if (st[1] == 0) {
                    m.put(4, AdminGui.glint(AdminGui.icon(Items.NETHER_STAR, ChatFormatting.GOLD, "REROLLING...", "Your level is set by the reroll.", "Good luck!")), null);
                    for (int c = 0; c < 9; c++) {
                        Power pw = strip.get(st[0] + c);
                        boolean mid = c == 4;
                        ItemStack it = AdminGui.icon(AdminGui.itemFor(pw), mid ? ChatFormatting.GOLD : ChatFormatting.GRAY, pw.display);
                        m.put(27 + c, mid ? AdminGui.glint(it) : it, null);
                    }
                    m.put(22, AdminGui.icon(Items.HOPPER, ChatFormatting.YELLOW, "v"), null);
                    m.put(40, AdminGui.icon(Items.END_ROD, ChatFormatting.YELLOW, "^"), null);
                } else {
                    Power pw = result;
                    String[] d = AdminGui.DESC.getOrDefault(pw, new String[] { pw.abilityName, pw.ultimateName });
                    m.put(13, AdminGui.glint(AdminGui.icon(Items.NETHER_STAR, ChatFormatting.GOLD, "YOUR NEW POWER", "Level " + PowerEngine.data(viewer).level + ". Collect Imperium Essence to level up.")), null);
                    m.put(22, AdminGui.powerIcon(pw), null);
                    m.put(29, AdminGui.icon(AdminGui.itemFor(pw), ChatFormatting.AQUA, "Ability: " + pw.abilityName, AdminGui.wrap(d[0], 32)), null);
                    m.put(33, AdminGui.icon(Items.NETHER_STAR, ChatFormatting.GOLD, "Ultimate: " + pw.ultimateName, AdminGui.wrap(d[1], 32)), null);
                    m.put(40, AdminGui.icon(Items.BOOK, ChatFormatting.YELLOW, "Use /ability and /ultimate", "/imperium shows everything."), null);
                }
            }
        };
        sh.theme = "PURPLE";
        sh.start();

        int t = 0;
        for (int k = 1; k <= 27; k++) {
            t += k < 12 ? 1 : (k < 20 ? 2 : (k < 25 ? 3 : (k == 25 ? 5 : (k == 26 ? 6 : 8))));
            final int kk = k;
            Fx.later(t, () -> {
                if (!sh.live()) return;
                st[0] = kk;
                sh.theme = RAINBOW[kk % RAINBOW.length];
                snd(p, "minecraft:block.note_block.hat", 0.7f, 1.0f + kk * 0.03f);
                if (kk >= 24) snd(p, "minecraft:block.note_block.chime", 0.8f, 0.8f + (kk - 24) * 0.2f);
                sh.redraw();
            });
        }
        final int end = t + 8;
        Fx.later(end, () -> {
            if (!sh.live()) return;
            st[1] = 1;
            sh.theme = AdminGui.paneFor(result.color);
            sh.redraw();
            snd(p, "minecraft:entity.player.levelup", 1.0f, 1.0f);
            snd(p, "minecraft:item.totem.use", 0.5f, 1.2f);
            snd(p, "minecraft:entity.firework_rocket.blast", 1.0f, 1.0f);
            ServerLevel l = Compat.level(p);
            Vec3 pos = p.position();
            Fx.p(l, "TOTEM_OF_UNDYING", pos.add(0, 1, 0), 60, 0.6, 0.9, 0.6, 0.4);
            Fx.spiral(l, "END_ROD", pos, 1.2, 3.0, 2.0, 24, 0);
        });
        Fx.later(end + 2, () -> Extras.bigTitle(p, result.display.toUpperCase(Locale.ROOT), "your new power", hex(result)));
        Fx.later(end + 100, () -> {
            if (sh.live()) p.closeContainer();
        });
        Fx.later(end + 104, () -> {
            if (p.isRemoved() || PowerEngine.powerOf(p) != Power.TIDE) return;
            if (PowerEngine.data(p).tideUltimate == null) AdminGui.openTideChoice(p);
        });
    }

    // =====================================================================
    //  JOKER SLOT MACHINE
    // =====================================================================

    private static final String[] SYM = { "7", "$", "*", "#", "X", "@" };
    private static final ChatFormatting[] SYM_COLOR = { ChatFormatting.RED, ChatFormatting.GREEN, ChatFormatting.YELLOW, ChatFormatting.AQUA,
            ChatFormatting.DARK_RED, ChatFormatting.LIGHT_PURPLE };

    private static Item symItem(int i) {
        return switch (i) {
            case 0 -> Items.TOTEM_OF_UNDYING;
            case 1 -> Items.EMERALD;
            case 2 -> Items.NETHER_STAR;
            case 3 -> Items.DIAMOND;
            case 4 -> Items.TNT;
            default -> Items.ENDER_PEARL;
        };
    }

    private static ItemStack sym(int i, boolean hot) {
        ItemStack s = AdminGui.icon(symItem(i), SYM_COLOR[i], SYM[i] + "  " + SYM[i] + "  " + SYM[i]);
        return hot ? AdminGui.glint(s) : s;
    }

    static final class SlotMachine extends Show {
        final int[] fin;
        final int kind;
        final int[] above = new int[3];
        final int[] below = new int[3];
        final int[] stops;
        int frame = 0;

        SlotMachine(ServerPlayer p, int[] fin, int kind, int[] stops) {
            super(p, "JOKER SLOT MACHINE");
            this.fin = fin;
            this.kind = kind;
            this.stops = stops;
            for (int i = 0; i < 3; i++) {
                above[i] = R.nextInt(SYM.length);
                below[i] = R.nextInt(SYM.length);
            }
            theme = "ORANGE";
        }

        private int spinSym(int reel, int row) {
            int base = frame / 2 + reel * 2;
            return ((base - row) % SYM.length + SYM.length) % SYM.length;
        }

        @Override
        void draw(AdminGui.Menu m) {
            boolean done = frame >= stops[2] + 4;
            m.put(4, AdminGui.glint(AdminGui.icon(Items.TOTEM_OF_UNDYING, ChatFormatting.GOLD, "JOKER'S JACKPOT", "Three 7s win everything.")), null);
            int[] cols = { 2, 4, 6 };
            for (int i = 0; i < 3; i++) {
                boolean stopped = frame >= stops[i];
                for (int r = 0; r < 3; r++) {
                    int symIdx = stopped ? (r == 0 ? above[i] : (r == 1 ? fin[i] : below[i])) : spinSym(i, r);
                    m.put((1 + r) * 9 + cols[i], sym(symIdx, stopped && r == 1), null);
                }
            }
            for (int r = 1; r <= 3; r++) {
                for (int c : new int[] { 3, 5 }) m.put(r * 9 + c, AdminGui.filler("ORANGE"), null);
            }
            m.put(19, AdminGui.glint(AdminGui.icon(Items.REDSTONE_TORCH, ChatFormatting.RED, "> payline")), null);
            m.put(25, AdminGui.glint(AdminGui.icon(Items.REDSTONE_TORCH, ChatFormatting.RED, "payline <")), null);
            m.put(8, AdminGui.icon(Items.LEVER, ChatFormatting.YELLOW, done ? "Pulled" : "Spinning..."), null);
            if (!done) {
                m.put(31, AdminGui.icon(Items.CLOCK, ChatFormatting.YELLOW, "SPINNING...", "Good luck."), null);
            } else if (kind == 2) {
                m.put(31, AdminGui.glint(AdminGui.icon(Items.NETHER_STAR, ChatFormatting.GOLD, "JACKPOT!!!", "7 | 7 | 7", "Huge buffs and a blast.")), null);
                for (int c = 1; c <= 7; c++) m.put(45 + c, AdminGui.glint(AdminGui.icon(Items.GOLD_INGOT, ChatFormatting.GOLD, "$$$")), null);
            } else if (kind == 1) {
                m.put(31, AdminGui.icon(Items.EMERALD, ChatFormatting.GREEN, "TWO OF A KIND", "A solid win.", "Buffs and a blast."), null);
                for (int c = 1; c <= 7; c++) m.put(45 + c, AdminGui.icon(Items.EMERALD, ChatFormatting.GREEN, "$"), null);
            } else {
                m.put(31, AdminGui.icon(Items.SKELETON_SKULL, ChatFormatting.RED, "THE HOUSE WINS", "A bust. You get weakened."), null);
                for (int c = 1; c <= 7; c++) m.put(45 + c, AdminGui.icon(Items.COAL, ChatFormatting.DARK_GRAY, "..."), null);
            }
        }

        void frame(int f) {
            frame = f;
            boolean stop = f == stops[0] || f == stops[1] || f == stops[2];
            if (f >= stops[2] + 4) {
                theme = kind == 2 ? (f % 4 == 0 ? "YELLOW" : "ORANGE") : (kind == 1 ? "LIME" : "RED");
            } else {
                theme = (f / 2) % 2 == 0 ? "ORANGE" : "YELLOW";
                if (stop) theme = "WHITE";
            }
            if (stop) snd(viewer, "minecraft:block.note_block.pling", 1.0f, 1.0f + f * 0.012f);
            else if (f < stops[2] + 4 && f % 2 == 0) snd(viewer, "minecraft:block.note_block.hat", 0.5f, 1.6f);
            if (f == stops[2] + 4) {
                snd(viewer, kind == 2 ? "minecraft:ui.toast.challenge_complete" : (kind == 1 ? "minecraft:entity.player.levelup" : "minecraft:entity.wither.hurt"),
                        1.0f, kind == 0 ? 0.7f : 1.0f);
                if (kind == 2) snd(viewer, "minecraft:item.totem.use", 0.6f, 1.2f);
                closeLater(56);
            }
            redraw();
        }
    }

    static SlotMachine slotMachine(ServerPlayer p, int[] fin, int kind, int[] stops) {
        SlotMachine sm = new SlotMachine(p, fin, kind, stops);
        sm.start();
        return sm;
    }

    // =====================================================================
    //  JOKER WILD CARD: five face-down cards, a spotlight bounces, the middle one flips
    // =====================================================================

    private static final Item[] CARD_ITEM = { Items.SUGAR, Items.GOLDEN_APPLE, Items.BLAZE_POWDER, Items.SHIELD, Items.IRON_BLOCK, Items.ENDER_EYE, Items.PAPER, Items.TNT };
    private static final String[] CARD_TEXT = { "Speed and Jump Boost.", "Regeneration and Absorption.", "Strength II.", "Resistance II.",
            "A blast hits everyone around you.", "Enemies near you are blinded and slowed.", "Nothing happens.", "You take damage and get Weakness." };

    static void card(ServerPlayer p, int pick, String name, boolean good) {
        final int[] st = { 0, 0 }; // {spotlight index, flipped (0 none, 1 middle, 2 all)}
        final int[] others = new int[5];
        for (int i = 0; i < 5; i++) others[i] = R.nextInt(CARD_ITEM.length);
        Show sh = new Show(p, "JOKER WILD CARD") {
            @Override
            void draw(AdminGui.Menu m) {
                m.put(4, AdminGui.glint(AdminGui.icon(Items.TOTEM_OF_UNDYING, ChatFormatting.LIGHT_PURPLE, "WILD CARD", "Pick a card, any card.")), null);
                for (int i = 0; i < 5; i++) {
                    int slot = 20 + i;
                    boolean spot = st[0] == i && st[1] == 0;
                    if (i == 2 && st[1] >= 1) {
                        ItemStack c = AdminGui.icon(CARD_ITEM[pick], good ? ChatFormatting.GREEN : ChatFormatting.RED, name, AdminGui.wrap(CARD_TEXT[pick], 30));
                        m.put(slot, AdminGui.glint(c), null);
                    } else if (st[1] >= 2) {
                        m.put(slot, AdminGui.icon(CARD_ITEM[others[i]], ChatFormatting.DARK_GRAY, "(not drawn)"), null);
                    } else {
                        ItemStack c = AdminGui.icon(Items.ENCHANTED_BOOK, spot ? ChatFormatting.YELLOW : ChatFormatting.DARK_PURPLE, spot ? "?  ?  ?" : "?");
                        m.put(slot, spot ? AdminGui.glint(c) : c, null);
                    }
                }
                if (st[1] >= 1) {
                    m.put(31, good
                            ? AdminGui.glint(AdminGui.icon(Items.EMERALD, ChatFormatting.GREEN, "GOOD CARD", AdminGui.wrap(CARD_TEXT[pick], 30)))
                            : AdminGui.icon(Items.REDSTONE, ChatFormatting.RED, pick == 6 ? "BLANK CARD" : "BAD CARD", AdminGui.wrap(CARD_TEXT[pick], 30)), null);
                } else {
                    m.put(31, AdminGui.icon(Items.CLOCK, ChatFormatting.YELLOW, "Shuffling..."), null);
                }
            }
        };
        sh.theme = "PURPLE";
        sh.start();
        int[] path = { 0, 1, 2, 3, 4, 3, 2, 1, 0, 1, 2, 3, 4, 3, 2 };
        for (int k = 0; k < path.length; k++) {
            final int kk = k;
            Fx.later(2 + k * 2, () -> {
                if (!sh.live()) return;
                st[0] = path[kk];
                sh.theme = RAINBOW[(kk + 4) % RAINBOW.length];
                snd(p, "minecraft:block.note_block.hat", 0.6f, 1.0f + kk * 0.05f);
                sh.redraw();
            });
        }
        final int flip = 2 + path.length * 2 + 2;
        Fx.later(flip, () -> {
            if (!sh.live()) return;
            st[0] = 2;
            st[1] = 1;
            sh.theme = good ? "LIME" : (pick == 6 ? "GRAY" : "RED");
            snd(p, good ? "minecraft:entity.player.levelup" : (pick == 6 ? "minecraft:block.note_block.bass" : "minecraft:entity.wither.hurt"), 1.0f, good ? 1.2f : 0.8f);
            if (good) snd(p, "minecraft:block.amethyst_block.chime", 1.0f, 1.4f);
            sh.redraw();
        });
        Fx.later(flip + 8, () -> {
            if (!sh.live()) return;
            st[1] = 2;
            sh.redraw();
        });
        sh.closeLater(flip + 40);
    }
}
