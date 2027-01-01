package com.roma.kreiatdispatch.client;

import com.simibubi.create.content.trains.station.NoShadowFontWrapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

abstract class Panel extends Screen {
    private static final int LINE = 12;

    private Pick open;
    private final Map<AbstractWidget, Supplier<Component>> hints = new HashMap<>();

    private record Area(int x0, int y0, int x1, int y1, Component text) {}

    private final List<Area> areas = new ArrayList<>();
    private Object under;
    private long since;

    private static final int WAIT = 350;
    private static int tab;

    static Screen main() {
        return tab == 0 ? new MapScreen() : tab == 1 ? new BoardScreen() : tab == 2 ? new FleetScreen() : tab == 3
                ? new StockScreen() : new NeedScreen();
    }

    final void tab(int i) {
        tab = i;
        Panel.enter(main());
    }

    static void open(int i) {
        tab = i;
    }

    static void send(CustomPacketPayload p) {
        if (Demo.live != null) {
            Demo.live.got(p);
        } else {
            PacketDistributor.sendToServer(p);
        }
    }

    static void enter(Screen screen) {
        if (Demo.live != null) {
            Demo.live.open(screen);
        } else {
            Minecraft.getInstance().setScreen(screen);
        }
    }

    private final Map<String, Object> marks = new HashMap<>();

    final <T extends AbstractWidget> T mark(String id, T w) {
        marks.put(id, w);
        return w;
    }

    final void mark(String id, int x0, int y0, int x1, int y1) {
        if (Demo.live != null) marks.put(id, new int[] {x0, y0, x1, y1});
    }

    final void lay(int w, int h) {
        minecraft = Minecraft.getInstance();
        font = minecraft.font;
        width = w;
        height = h;
        rebuildWidgets();
    }

    final int[] spot(String id) {
        if (row(id) >= 0) return open == null ? null : open.spot(row(id));
        Object o = marks.get(id);
        return o instanceof AbstractWidget abstractWidget ? new int[] {abstractWidget.getX(), abstractWidget.getY(),
                abstractWidget.getX() + abstractWidget.getWidth(),
                abstractWidget.getY() + abstractWidget.getHeight()} : (int[]) o;
    }

    private int row(String id) {
        if (id.startsWith("item")) return Integer.parseInt(id.substring(4));
        if (!id.startsWith("=")) return -1;
        List<Component> l = open == null ? List.of() : open.items.get();
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).getString().contains(id.substring(1))) return i;
        }
        return 0;
    }

    final void press(String id) {
        if (row(id) >= 0) {
            Pick pick = open;
            int i = row(id);
            open = null;
            if (pick != null) pick.choose.accept(i);
        } else if (marks.get(id) instanceof Button button) button.onPress();
    }

    final <T extends AbstractWidget> T hint(T w, String key) {
        return hint(w, () -> Component.translatable("kreiat_dispatch.hint." + key));
    }

    final <T extends AbstractWidget> T hint(T w, Supplier<Component> text) {
        hints.put(w, text);
        return w;
    }

    final void hint(int x0, int y0, int x1, int y1, Component text) {
        areas.add(new Area(x0, y0, x1, y1, text));
    }

    final void clear() {
        areas.clear();
    }

    private void hints(GuiGraphics graphics, int mx, int my) {
        Object now = null;
        AbstractWidget over = null;
        List<Component> l = new ArrayList<>();
        for (var c : children()) {
            if (c instanceof AbstractWidget abstractWidget && abstractWidget.visible && mx >= abstractWidget.getX()
                    && my >= abstractWidget.getY() && mx < abstractWidget.getX() + abstractWidget.getWidth()
                    && my < abstractWidget.getY() + abstractWidget.getHeight()) {
                now = abstractWidget;
                over = abstractWidget;
                if (abstractWidget instanceof Skin.Key key && key.shorter()) l.add(key.getMessage());
                if (hints.containsKey(abstractWidget)) l.add(hints.get(abstractWidget).get());
            }
        }
        if (now == null) {
            for (Area area : areas) {
                if (mx >= area.x0 && my >= area.y0 && mx < area.x1 && my < area.y1) {
                    now = area.text.getString();
                    l.add(area.text);
                }
            }
        }
        if (now == null || !now.equals(under)) {
            under = now;
            since = Util.getMillis();
        }
        if (l.isEmpty() || Util.getMillis() - since < WAIT) return;

        if (over == null) {
            Skin.hint(graphics, font, l, mx, my);
        } else {
            Skin.hint(graphics, font, l, over.getX() + 4, over.getY() > height * 3 / 4 ? height
                    : over.getY() + over.getHeight() + 4, over.getX() + over.getWidth(), over.getY() - 4);
        }
    }

    Panel(Component title) {
        super(title);
    }

    abstract void paint(GuiGraphics graphics, int mx, int my, float partial);

    final void widgets(GuiGraphics graphics, int mx, int my, float partial) {
        super.render(graphics, mx, my, partial);
    }

    @Override
    public final void render(GuiGraphics graphics, int mx, int my, float partial) {
        boolean busy = open != null;
        paint(graphics, busy ? -9999 : mx, busy ? -9999 : my, partial);
        if (open != null) {
            open.list(graphics, mx, my);
        } else if (Demo.live == null) hints(graphics, mx, my);
    }

    @Override
    protected void rebuildWidgets() {
        open = null;
        hints.clear();
        areas.clear();
        marks.clear();
        int at = getFocused() instanceof Find f ? f.getCursorPosition() : -1;
        super.rebuildWidgets();

        if (at >= 0) {
            for (var c : children()) {
                if (c instanceof Find f) {
                    setFocused(f);
                    f.moveCursorTo(at, false);
                }
            }
        }
    }

    final Boolean finding(int key, int scan, int mods) {
        if (!(getFocused() instanceof Find)) return null;
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            setFocused(null);
            return true;
        }
        return keyPressed(key, scan, mods, true) || key != GLFW.GLFW_KEY_ESCAPE;
    }

    private boolean keyPressed(int key, int scan, int mods, boolean plain) {
        return super.keyPressed(key, scan, mods);
    }

    static boolean found(String what, Object... in) {
        String w = low(what);
        if (w.isEmpty()) return true;
        for (Object o : in) {
            if (low(o instanceof Component text ? text.getString() : String.valueOf(o)).contains(w)) {
                return true;
            }
        }
        return false;
    }

    private static String low(String s) {
        return s.toLowerCase(Locale.ROOT).replace('ё', 'е').trim();
    }

    final class Find extends EditBox {
        private final int x0, y0, x1, y1;

        Find(int x, int y, int w, String value, Consumer<String> typed) {
            super(new NoShadowFontWrapper(Panel.this.font), x + 14, y + 4, w - 18, 10,
                    Component.translatable("kreiat_dispatch.find"));
            x0 = x;
            y0 = y;
            x1 = x + w;
            y1 = y + 17;
            setBordered(false);
            setTextColor(Skin.TITLE);
            setMaxLength(24);
            setHint(Component.translatable("kreiat_dispatch.find").withStyle(s -> s.withColor(0xB5A48F)));
            setValue(value);
            setResponder(typed);
        }

        @Override
        public boolean isMouseOver(double x, double y) {
            return active && visible && x >= x0 && x < x1 && y >= y0 && y < y1;
        }

        @Override
        protected boolean clicked(double x, double y) {
            return isMouseOver(x, y);
        }

        @Override
        public void renderWidget(GuiGraphics graphics, int mx, int my, float partial) {
            graphics.fill(x0, y0, x1, y1, 0xFF000000);
            graphics.fill(x0 + 1, y0 + 1, x1 - 1, y1 - 1, isFocused() ? 0xFFFFFFFF : Pick.PAPER);
            graphics.fill(x0 + 1, y1 - 3, x1 - 1, y1 - 2, 0xFFD9C3A5);
            int c = 0xFF8C5D4B, x = x0 + 4, y = y0 + 4;
            graphics.fill(x + 1, y, x + 4, y + 1, c);
            graphics.fill(x + 1, y + 4, x + 4, y + 5, c);
            graphics.fill(x, y + 1, x + 1, y + 4, c);
            graphics.fill(x + 4, y + 1, x + 5, y + 4, c);
            graphics.fill(x + 5, y + 5, x + 6, y + 6, c);
            graphics.fill(x + 6, y + 6, x + 7, y + 7, c);
            super.renderWidget(graphics, mx, my, partial);
        }
    }

    @Override
    public boolean mouseClicked(double x, double y, int b) {
        if (open == null) return super.mouseClicked(x, y, b);
        Pick pick = open;
        open = null;
        pick.click(x, y);
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double h, double v) {
        if (v == 0) return false;
        if (open != null) {
            open.from -= (int) Math.signum(v);
            return true;
        }
        for (var c : children()) {
            if (c instanceof Slide slide && slide.active && slide.isMouseOver(x, y)) {
                slide.roll(v > 0 ? 1 : -1);
                return true;
            }
        }
        for (var c : children()) {
            if (c instanceof Pick pick && pick.active && pick.isMouseOver(x, y)) {
                int i = Math.clamp(pick.at.getAsInt() - (int) Math.signum(v), 0,
                        Math.max(0, pick.items.get().size() - 1));
                if (i < pick.items.get().size()) pick.choose.accept(i);
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (open != null && key == GLFW.GLFW_KEY_ESCAPE) {
            open = null;
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    final class Slide extends AbstractSliderButton {
        private static final int KNOB = 9;

        private final LongSupplier now, all;
        private final Supplier<Component> label;
        private final LongConsumer pick;
        private final Runnable done;
        private final int color;
        private boolean held;

        Slide(int x, int y, int w, int color, LongSupplier now, LongSupplier all, Supplier<Component> label,
                LongConsumer pick, Runnable done) {
            super(x, y, w, 21, label.get(), 0);
            this.now = now;
            this.all = all;
            this.label = label;
            this.pick = pick;
            this.done = done;
            this.color = color;
        }

        private long step() {
            if (hasShiftDown()) return 1;
            long r = 1;
            for (long n = 1; n <= all.getAsLong() / 40; n *= 10) {
                for (long k : new long[] {1, 2, 5}) {
                    if (n * k <= all.getAsLong() / 40) r = n * k;
                }
            }
            return r;
        }

        private void set(long n) {
            pick.accept(Math.clamp(n, 1, Math.max(1, all.getAsLong())));
        }

        @Override
        protected void updateMessage() {}

        @Override
        protected void applyValue() {
            held = true;
            set(value >= 1 ? all.getAsLong() : Math.round(value * all.getAsLong() / step()) * step());
        }

        @Override
        public void onRelease(double x, double y) {
            super.onRelease(x, y);
            held = false;
            done.run();
        }

        void roll(int by) {
            long s = step(), n = now.getAsLong();
            set(by > 0 ? n / s * s + s : (n + s - 1) / s * s - s);
            done.run();
        }

        @Override
        public void renderWidget(GuiGraphics graphics, int mx, int my, float partial) {
            double part = Math.clamp(now.getAsLong() / (double) Math.max(1, all.getAsLong()), 0, 1);
            if (!held) value = part;
            int x = getX(), y = getY() + 12, x1 = x + width, k = x + (int) Math.round(part * (width - KNOB));
            boolean lit = active && (isHovered() || held);
            Component text = label.get();
            if (!text.getString().equals(getMessage().getString())) setMessage(text);
            graphics.drawString(Panel.this.font, Panel.this.font.width(text) <= width ? text.getString()
                    : Panel.this.font.plainSubstrByWidth(text.getString(), width), x + 1, getY(), active ? Skin.INK
                    : Skin.DIM, false);
            Skin.hole(graphics, x, y, x1, y + 7);
            Skin.bar(graphics, x, y, k + 2, y + 7, color);
            graphics.fill(k, y - 2, k + KNOB, y + 9, lit ? Skin.INK : 0xFF000000);
            graphics.fill(k + 1, y - 1, k + KNOB - 1, y + 8, active ? 0xFFB59370 : 0xFF8C6E58);
            graphics.fill(k + 1, y - 1, k + KNOB - 1, y, 0xFFEDD8BB);
            graphics.fill(k + 1, y - 1, k + 2, y + 8, 0xFFEDD8BB);
            graphics.fill(k + 1, y + 6, k + KNOB - 1, y + 8, 0xFF8C5D4B);
            for (int i = 0; i < 2; i++) {
                graphics.fill(k + 3 + i * 2, y + 1, k + 4 + i * 2, y + 5, Skin.DARK);
            }
        }
    }

    static List<Component> names(List<?> l) {
        List<Component> r = new ArrayList<>();
        for (Object o : l) r.add(Component.literal(String.valueOf(o)));
        return r;
    }

    final class Pick extends Skin.Key {
        private static final int PAPER = 0xFFF8F8EC;

        private final Supplier<Component> label;
        private final Supplier<List<Component>> items;
        private final IntSupplier at;
        private final IntConsumer choose;
        private int from;

        Pick(int x, int y, int w, int h, Supplier<Component> label, Supplier<List<Component>> items,
                IntSupplier intSupplier, IntConsumer choose) {
            super(Panel.this.font, x, y, w, h, label.get(), b -> {});
            this.label = label;
            this.items = items;
            this.at = intSupplier;
            this.choose = choose;
        }

        @Override
        public void onPress() {
            if (!items.get().isEmpty()) {
                open = this;
                from = at.getAsInt() - 3;
            }
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mx, int my, float partial) {
            Component now = label.get();
            if (!now.getString().equals(getMessage().getString())) setMessage(now);
            int x = getX(), y = getY(), x1 = x + width, y1 = y + height;
            boolean lit = active && (isHoveredOrFocused() || open == this);
            graphics.fill(x, y, x1, y1, 0xFF000000);

            graphics.fill(x + 1, y + 1, x1 - 1, y1 - 1, !active ? 0xFFCDBCA8 : lit ? 0xFFFFFFFF : PAPER);
            graphics.fill(x + 1, y1 - 3, x1 - 1, y1 - 2, active ? 0xFFD9C3A5 : 0xFFB5A48F);
            int k = x1 - 13;
            graphics.fill(k - 1, y + 1, k, y1 - 1, 0xFF000000);
            graphics.fill(k, y + 1, x1 - 1, y1 - 1, active ? 0xFFB59370 : 0xFF8C6E58);
            if (active) {
                graphics.fill(k, y + 1, x1 - 1, y + 2, 0xFFEDD8BB);
                graphics.fill(k, y + 1, k + 1, y1 - 1, 0xFFEDD8BB);
            }
            graphics.fill(k, y1 - 3, x1 - 1, y1 - 1, active ? 0xFF8C5D4B : 0xFF714A40);
            int m = k + 6, t = y + height / 2 - 2;
            for (int i = 0; i < 4; i++) {
                graphics.fill(m - 4 + i + 1, t + i, m + 4 - i, t + i + 1, active ? Skin.DARK : 0xFF5E463C);
            }
            graphics.drawString(Panel.this.font, text(width - 21), x + 5, y + (height - 8) / 2, active ? Skin.TITLE
                    : 0xFF7D6558, false);
        }

        private int[] box(List<Component> l) {
            int w = width, under = Panel.this.height - 4 - (getY() + height), over = getY() - 4;
            for (Component text : l) w = Math.max(w, Panel.this.font.width(text) + 16);
            w = Math.min(w, Panel.this.width - 8);
            boolean down = under >= Math.min(l.size(), 8) * LINE + 4 || under >= over;
            int n = Math.max(1, Math.min(Math.min(l.size(), 12), ((down ? under : over) - 4) / LINE));
            return new int[] {Math.clamp(getX(), 4, Math.max(4, Panel.this.width - 4 - w)), down ? getY() + height
                    : getY() - n * LINE - 4, w, n};
        }

        private int[] spot(int i) {
            List<Component> l = items.get();
            int[] b = box(l);
            int k = i - Math.clamp(from, 0, Math.max(0, l.size() - b[3])),
                    y = b[1] + 2 + Math.clamp(k, 0, b[3] - 1) * LINE;
            return new int[] {b[0], y, Math.min(b[0] + b[2], b[0] + 110), y + LINE};
        }

        private void list(GuiGraphics graphics, int mx, int my) {
            List<Component> l = items.get();
            int[] b = box(l);
            int x = b[0], y = b[1], w = b[2], n = b[3], now = at.getAsInt();
            from = Math.clamp(from, 0, Math.max(0, l.size() - n));
            graphics.pose().pushPose();
            graphics.pose().translate(0, 0, 400);
            graphics.fill(x, y, x + w, y + n * LINE + 4, 0xFF000000);
            graphics.fill(x + 1, y + 1, x + w - 1, y + n * LINE + 3, PAPER);
            int end = l.size() > n ? x + w - 8 : x + w - 2;
            for (int i = 0; i < n && i + from < l.size(); i++) {
                int at = y + 2 + i * LINE;
                boolean lit = mx >= x && mx < end && my >= at && my < at + LINE;
                graphics.fill(x + 2, at, end, at + LINE, lit ? 0xFFB59370 : i + from == now ? 0xFFEDD8BB : i % 2 == 0
                        ? PAPER : 0xFFF1EADA);
                Component text = l.get(i + from);
                graphics.drawString(Panel.this.font, Panel.this.font.width(text) <= end - x - 8 ? text.getString()
                        : Panel.this.font.plainSubstrByWidth(text.getString(), end - x - 14) + "...", x + 6, at + 2, lit
                        ? Skin.DARK : Skin.TITLE, false);
            }
            Skin.scroll(graphics, x + w - 7, y + 2, y + 2 + n * LINE, from, n, l.size());
            graphics.pose().popPose();
        }

        private void click(double mx, double my) {
            List<Component> l = items.get();
            int[] b = box(l);
            int i = (int) Math.floor((my - b[1] - 2) / LINE);
            if (mx < b[0] || mx >= b[0] + b[2] || i < 0 || i >= b[3] || i + from >= l.size()) return;
            playDownSound(minecraft.getSoundManager());
            choose.accept(i + from);
        }
    }
}
