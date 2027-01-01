package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Service;
import com.roma.kreiatdispatch.Way.Halt;
import com.roma.kreiatdispatch.Wire;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;

abstract class Sheet extends Panel {
    static final int WOOD = 32, TOP = 52, HEAD = 14, GREEN = 0xFF8FD08A, LINE = 0xFF7A544B, PICKED = 0x38F8F8EC,
            OVER = 0x18F8F8EC, PLUM = 0xFF4A2D31;
    static final String K = "kreiat_dispatch.";

    int left, wide, in, out;
    List<Component> tip;
    MapScreen map;

    private record Zone(int x0, int y0, int x1, int y1, Runnable act) {}

    private final List<Zone> zones = new ArrayList<>();
    private final List<Roll> rolls = new ArrayList<>();
    private int[] clip;
    private int watch = -1;

    Sheet(Component title) {
        super(title);
    }

    abstract void build();

    abstract void body(GuiGraphics graphics, int mx, int my);

    int watch() {
        return 1;
    }

    Component name() {
        return title;
    }

    void think() {}

    final int bottom() {
        return height - 4 - Skin.STONE - WOOD - 5;
    }

    final boolean low() {
        return bottom() - TOP < 200;
    }

    @Override
    protected final void init() {
        if (watch != watch()) {
            watch = watch();
            Panel.send(new Wire.Watch(watch));
            if (Demo.live == null) Picture.fresh();
        }
        left = BoardScreen.margin(width);
        wide = width - 2 * left;
        in = left + Skin.SIDE;
        out = left + wide - Skin.SIDE;
        build();
    }

    @Override
    public void removed() {
        watch = -1;
        Panel.send(new Wire.Watch(0));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public final void renderBackground(GuiGraphics graphics, int mx, int my, float p) {
        if (Demo.live == null) renderTransparentBackground(graphics);
        Skin.window(graphics, font, left, 4, wide, height - 8, name(), WOOD);
        body(graphics, mx, my);
    }

    @Override
    final void paint(GuiGraphics graphics, int mx, int my, float partial) {
        zones.clear();
        rolls.clear();
        clear();
        tip = null;
        clip = null;
        widgets(graphics, mx, my, partial);
        over(graphics, mx, my);
        if (tip != null && Demo.live == null) Skin.hint(graphics, font, tip, mx, my);
        BoardScreen.answer(graphics, font, width);
    }

    void over(GuiGraphics graphics, int mx, int my) {}

    final void zone(int x0, int y0, int x1, int y1, Runnable act) {
        if (clip != null) {
            x0 = Math.max(x0, clip[0]);
            y0 = Math.max(y0, clip[1]);
            x1 = Math.min(x1, clip[2]);
            y1 = Math.min(y1, clip[3]);
        }
        if (x0 < x1 && y0 < y1) zones.add(new Zone(x0, y0, x1, y1, act));
    }

    final boolean at(int mx, int my, int x0, int y0, int x1, int y1) {
        return mx >= x0 && mx < x1 && my >= y0 && my < y1
                && (clip == null || mx >= clip[0] && mx < clip[2] && my >= clip[1] && my < clip[3]);
    }

    final void clip(GuiGraphics graphics, int x0, int y0, int x1, int y1) {
        clip = new int[] {x0, y0, x1, y1};
        Skin.clip(graphics, x0, y0, x1, y1);
    }

    final void unclip(GuiGraphics graphics) {
        clip = null;
        Skin.unclip(graphics);
    }

    final class Roll {
        private int at, full, x0, y0, x1, y1;

        int open(GuiGraphics graphics, int x0, int y0, int x1, int y1) {
            this.x0 = x0;
            this.y0 = y0;
            this.x1 = x1;
            this.y1 = y1;
            at = Math.clamp(at, 0, Math.max(0, full - (y1 - y0)));
            clip(graphics, x0, y0, x1, y1);
            rolls.add(this);
            return y0 - at;
        }

        void close(GuiGraphics graphics, int end) {
            unclip(graphics);
            full = end - y0 + at;
            Skin.scroll(graphics, x1 - 6, y0, y1, at, y1 - y0, full);
        }

        boolean tall() {
            return full > y1 - y0;
        }

        void home() {
            at = 0;
        }

        void show(int a, int b) {
            if (y1 > y0) at = Math.clamp(at, Math.max(0, b - (y1 - y0)), Math.max(0, a));
        }
    }

    @Override
    public boolean mouseScrolled(double x, double y, double h, double v) {
        if (super.mouseScrolled(x, y, h, v) || map != null && map.scroll(x, y, v)) return true;
        for (Roll roll : rolls) {
            if (x >= roll.x0 && x < roll.x1 && y >= roll.y0 && y < roll.y1) {
                roll.at -= (int) Math.round(Math.signum(v) * 28);
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseClicked(double x, double y, int b) {
        if (super.mouseClicked(x, y, b)) return true;
        setFocused(null);
        for (int i = zones.size() - 1; i >= 0; i--) {
            Zone zone = zones.get(i);
            if (x >= zone.x0 && x < zone.x1 && y >= zone.y0 && y < zone.y1) {
                click();
                zone.act.run();
                return true;
            }
        }
        return map != null && map.grab(x, y);
    }

    @Override
    public boolean mouseDragged(double x, double y, int b, double dx, double dy) {
        return map != null && map.pull(dx, dy) || super.mouseDragged(x, y, b, dx, dy);
    }

    @Override
    public boolean mouseReleased(double x, double y, int b) {
        if (map != null) map.drop();
        return super.mouseReleased(x, y, b);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        Boolean f = finding(key, scan, mods);
        return f != null ? f : super.keyPressed(key, scan, mods);
    }

    static void click() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1));
    }

    private static final String[] TABS = {"map", "trains", "fleet", "stations", "needs"},
            ICONS = {"minecraft:filled_map", "create:controls", "create:railway_casing", "create:track_station",
                "minecraft:bell"};

    static ItemStack item(String id) {
        return new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id)));
    }

    final class Big extends Skin.Key {
        private final ItemStack icon;
        private final boolean on, bare;
        private final IntSupplier bad;

        Big(int x, int w, Component text, ItemStack icon, boolean on, boolean bare, IntSupplier bad, Runnable act) {
            super(Sheet.this.font, x, 23, w, 22, text, b -> act.run());
            this.icon = icon;
            this.on = on;
            this.bare = bare;
            this.bad = bad;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mx, int my, float p) {
            int x = getX(), y = getY(), x1 = x + width, y1 = y + height, n = bad.getAsInt();
            graphics.fill(x, y, x1, y1, isHoveredOrFocused() && !on ? Skin.INK : 0xFF000000);
            graphics.fill(x + 1, y + 1, x1 - 1, y1 - 1, on ? Skin.INK : 0xFFB59370);
            if (!on) {
                graphics.fill(x + 1, y + 1, x1 - 1, y + 2, 0xFFEDD8BB);
                graphics.fill(x + 1, y + 1, x + 2, y1 - 1, 0xFFEDD8BB);
            }
            graphics.fill(x + 1, y1 - 3, x1 - 1, y1 - 1, on ? Skin.SOFT : 0xFF8C5D4B);
            graphics.renderItem(icon, x + 4, y + 2);
            if (!bare) {
                graphics.drawString(font, getMessage(), x + 23, y + 7, on ? Skin.TITLE : Skin.DARK, false);
            }
            if (n <= 0) return;
            String s = n > 9 ? "9+" : "" + n;
            int w = Math.max(10, font.width(s) + 4), r = bare ? x1 - 1 : x1 - 5, t = bare ? y1 - 11 : y + 6;
            graphics.pose().pushPose();
            graphics.pose().translate(0, 0, 200);
            graphics.fill(r - w - 1, t - 1, r + 1, t + 10, 0xFF000000);
            graphics.fill(r - w, t, r, t + 9, 0xFFC8452F);
            graphics.drawString(font, s, r - w / 2 - font.width(s) / 2, t + 1, 0xFFFFFFFF, false);
            graphics.pose().popPose();
        }
    }

    final int bigs(int x, List<Component> names, List<ItemStack> icons, int now, int need, int badge, IntSupplier bad,
            IntConsumer pick) {
        int sum = need, extra = 0;
        for (Component text : names) sum += font.width(text) + 33;
        if (badge >= 0) sum += extra = 14;
        boolean bare = x + sum > out;
        for (int i = 0; i < names.size(); i++) {
            int to = i;
            boolean only = bare && i != now;
            int w = only ? 24 : font.width(names.get(i)) + 31 + (i == badge ? extra : 0);
            Big big = mark("tab" + i,
                    addRenderableWidget(new Big(x, w, names.get(i), icons.get(i), i == now, only, i == badge ? bad
                        : () -> 0, () -> pick.accept(to))));
            if (only) hint(big, () -> names.get(to));
            x += w + 2;
        }
        return x;
    }

    final int tabs(int now) {
        open(now);

        int need = 4;
        for (int i = 0; i < 3; i++) need += font.width(Component.translatable(K + "board.view." + i)) + 12;
        return bigs(in, Arrays.stream(TABS).map(s -> (Component) Component.translatable(K + "tab." + s)).toList(),
                Arrays.stream(ICONS).map(Sheet::item).toList(), now, need, 4, NeedScreen::count, i -> {
            if (i != now) tab(i);
        });
    }

    final void task() {
        hint(mark("task", addRenderableWidget(new Skin.Arrow(font, left + wide, bottom() + 8, Math.min(130, wide / 3),
                Component.translatable(K + "task"), b -> Panel.enter(new TaskScreen(this, null))))), "task");
    }

    final int foot() {
        return left + wide + 4 - Math.min(130, wide / 3) - in;
    }

    final void note(GuiGraphics graphics, int x, int y, Component text, int c) {
        graphics.drawString(font, text, x, y, c, false);
    }

    final void note(GuiGraphics graphics, int x, int y, String s, int c) {
        graphics.drawString(font, s, x, y, c, false);
    }

    final void note(GuiGraphics graphics, int x, int y, int w, Component text, int c, int mx, int my) {
        if (font.width(text) <= w) {
            note(graphics, x, y, text, c);
            return;
        }
        note(graphics, x, y, cut(text.getString(), w), c);
        if (at(mx, my, x, y - 1, x + w, y + 9)) tip = List.of(text);
    }

    final String cut(String s, int w) {
        return font.width(s) <= w ? s : font.plainSubstrByWidth(s, Math.max(0, w - 6)) + "...";
    }

    final void status(GuiGraphics graphics, Component text, int c, int mx, int my) {
        note(graphics, in + 4, bottom() + 14, foot() - 8, text, c, mx, my);
    }

    static Component t(String key, Object... a) {
        return Component.translatable(K + key, a);
    }

    static void tick(GuiGraphics graphics, int x, int y, boolean on, boolean lit, boolean dead) {
        graphics.fill(x, y, x + 11, y + 11, lit ? Skin.INK : 0xFF000000);
        graphics.fill(x + 1, y + 1, x + 10, y + 10, dead ? 0xFFB5A48F : lit ? 0xFFFFFFFF : Skin.INK);
        if (on) {
            for (int[] q : new int[][] {{2, 5}, {3, 6}, {4, 7}, {5, 6}, {6, 5}, {7, 4}, {8, 3}}) {
                graphics.fill(x + q[0], y + q[1] - 1, x + q[0] + 1, y + q[1] + 1, dead ? 0xFF6B7A66 : 0xFF3E7A3A);
            }
        }
    }

    final int check(GuiGraphics graphics, int x, int y, Component text, boolean on, int mx, int my, String about,
            Runnable act) {
        int end = x + 16 + font.width(text);
        boolean lit = at(mx, my, x - 2, y - 2, end + 2, y + 13);
        tick(graphics, x, y, on, lit && act != null, act == null);
        note(graphics, x + 16, y + 2, text, act == null ? Skin.DIM : Skin.INK);
        if (act != null) zone(x - 2, y - 2, end + 2, y + 13, act);
        if (about != null) hint(x - 2, y - 2, end + 2, y + 13, t("hint." + about));
        return end;
    }

    final void plank(GuiGraphics graphics, int x, int y, int w, int h, Component text, int mx, int my, Runnable act) {
        boolean lit = act != null && at(mx, my, x, y, x + w, y + h);
        Skin.plank(graphics, x, y, x + w, y + h, act != null, lit);
        String c = cut(text.getString(), w - 6);
        note(graphics, x + (w - font.width(c) + 1) / 2, y + (h - 9) / 2, c, act != null ? Skin.DARK : 0xFF5E463C);
        if (act != null) zone(x, y, x + w, y + h, act);
    }

    final void head(GuiGraphics graphics, int x, int y, int to, Component text) {
        graphics.fill(x, y, to, y + HEAD, PLUM);
        note(graphics, x + 5, y + 3, cut(big(text), to - x - 8), Skin.SOFT);
    }

    static String big(Component text) {
        String s = text.getString();
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    final void fuel(GuiGraphics graphics, int x, int y, int w, int tank) {
        if (tank < 0) return;
        Component text = t("fuel");
        String n = tank + "%";
        int a = x + font.width(text) + 5, z = x + w - font.width("100%") - 5;
        boolean dry = tank < 15;
        if (z - a < 16) {
            a = x;
        } else {
            note(graphics, x, y, text, Skin.DIM);
        }
        graphics.fill(a - 1, y, z + 1, y + 8, Skin.DARK);
        Skin.bar(graphics, a, y + 1, a + (z - a) * tank / 100, y + 7, dry ? BoardScreen.WAIT : GREEN);
        note(graphics, z + 5, y, n, dry ? Skin.WARN : Skin.SOFT);
    }

    final void badge(GuiGraphics graphics, int x, int y, String s, int state) {
        graphics.fill(x + 1, y, x + 12, y + 13, 0xFF000000);
        graphics.fill(x, y + 1, x + 13, y + 12, 0xFF000000);
        graphics.fill(x + 1, y + 1, x + 12, y + 12, state == 1 ? GREEN : state == 2 ? Skin.WARN : Skin.INK);
        graphics.fill(x + 1, y + 10, x + 12, y + 12, state == 1 ? 0xFF5F9E5B : state == 2 ? 0xFFD9A23C : Skin.SOFT);
        if (state == 1) {
            for (int[] q : new int[][] {{3, 6}, {4, 7}, {5, 8}, {6, 7}, {7, 6}, {8, 5}, {9, 4}}) {
                graphics.fill(x + q[0], y + q[1] - 2, x + q[0] + 1, y + q[1], Skin.DARK);
            }
        } else {
            graphics.drawString(font, s, x + (13 - font.width(s) + 1) / 2, y + 3, Skin.TITLE, false);
        }
    }

    static int next(List<Halt> l) {
        int i = 0;
        while (i < l.size() && l.get(i).done()) i++;
        return i;
    }

    static Component place(Halt halt) {
        return halt.place().isEmpty() ? halt.what() : Service.brief(halt.place());
    }

    static Component what(Halt halt) {
        return halt.place().isEmpty() ? Component.empty() : halt.what();
    }

    static Long until(Halt halt) {
        return halt.at() < 0 ? null : halt.at() - BoardScreen.now();
    }

    static Component when(Halt halt) {
        if (halt.done()) return t("halt.done");
        Long n = until(halt);
        return n == null ? Component.empty() : n <= 200 ? t("halt.now")
                : t("halt.in", Math.max(1, Math.round(n / 1200.0)));
    }

    final void way(GuiGraphics graphics, int x, int y, int w, List<Halt> l, int mx, int my) {
        way(graphics, x, y, w, l, next(l), mx, my);
    }

    final void way(GuiGraphics graphics, int x, int y, int w, List<Halt> l, int now, int mx, int my) {
        if (l.isEmpty()) return;

        int n = Math.clamp(w / 86, 1, l.size()), from = Math.clamp(now - 1, 0, l.size() - n),
                cell = Math.min(w / n, 112), first = x + (n == 1 ? 0 : cell / 2 - 6);
        for (int k = 0; k + 1 < n; k++) {
            graphics.fill(first + k * cell + 6, y + 5, first + (k + 1) * cell + 6, y + 8, k + from < now ? GREEN
                    : Skin.SHINE);
        }

        if (from + n < l.size()) {
            for (int k = 0; k < 3; k++) {
                graphics.fill(first + (n - 1) * cell + 17 + 5 * k, y + 5, first + (n - 1) * cell + 20 + 5 * k, y + 8,
                        Skin.SHINE);
            }
        }
        for (int k = 0; k < n; k++) {
            int i = k + from, cx = first + k * cell;
            Halt halt = l.get(i);
            badge(graphics, cx, y, "" + (i + 1), i < now ? 1 : i == now ? 2 : 0);
            String a = cut(place(halt).getString(), cell - 6), b = cut(what(halt).getString(), cell - 6);
            note(graphics, Math.max(x, cx + 6 - font.width(a) / 2), y + 17, a, i == now ? Skin.WARN : Skin.INK);
            note(graphics, Math.max(x, cx + 6 - font.width(b) / 2), y + 28, b, Skin.DIM);
            if (at(mx, my, cx - 4, y - 2, cx + 17, y + 38)) tip = about(halt);
        }
    }

    static List<Component> about(Halt halt) {
        List<Component> r =
                new ArrayList<>(List.of(halt.place().isEmpty() ? halt.what() : Service.place(halt.place())));
        if (!halt.place().isEmpty()) r.add(halt.what());
        if (!when(halt).getString().isEmpty()) r.add(when(halt));
        return r;
    }

    final void strip(GuiGraphics graphics, int x0, int y0, int x1, int y1, List<UUID> l, int mx, int my,
            Consumer<UUID> at) {
        Skin.hole(graphics, x0, y0, x1, y1);
        int w = Math.min((int) ((y1 - y0 - 4) * 3.1), (x1 - x0 - 6) / Math.max(1, l.size()));
        for (int k = 0; k < l.size(); k++) {
            int x = x0 + 4 + k * w;
            Picture.car(graphics, l.get(k), x + 1, y0 + 3, w - 4, y1 - y0 - 6, false, 0);
            if (at != null && at(mx, my, x, y0, x + w, y1)) at.accept(l.get(k));
        }
    }

    static void frame(GuiGraphics graphics, AbstractWidget abstractWidget) {
        for (int i = 1; i <= 2; i++) {
            graphics.renderOutline(abstractWidget.getX() - i, abstractWidget.getY() - i,
                    abstractWidget.getWidth() + 2 * i, abstractWidget.getHeight() + 2 * i, Skin.WARN);
        }
    }
}
