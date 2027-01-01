package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Settings;
import com.roma.kreiatdispatch.Settings.Key;
import com.roma.kreiatdispatch.Settings.Name;
import com.roma.kreiatdispatch.Settings.Values;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import kreiat.dispatch.core.Words;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.components.tabs.Tab;
import net.minecraft.client.gui.components.tabs.TabManager;
import net.minecraft.client.gui.components.tabs.TabNavigationBar;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

final class SetupScreen extends Screen {
    private static final int FOOT = 33, WIDE = 310, HALF = 150;
    private static final int[] WAITS = {5, 10, 15, 20, 30, 45, 60, 90, 120, 180, 300, 600, 0};
    private static int page;

    private final Screen back;
    private final boolean here;
    private final int[] numbers = new int[Key.values().length];
    private final String[] names = new String[Name.values().length];
    private boolean known, may, changed;
    private TabManager tabs;

    SetupScreen(Screen back) {
        super(t("set"));
        this.back = back;
        var mc = Minecraft.getInstance();
        here = mc.getConnection() == null || mc.hasSingleplayerServer();
        if (here) {
            take(Settings.now());
        } else {
            Settings.show = this::answer;
            PacketDistributor.sendToServer(new Settings.Ask());
        }
    }

    private static Component t(String key, Object... a) {
        return Component.translatable("kreiat_dispatch." + key, a);
    }

    private static String id(Enum<?> x) {
        return x.name().toLowerCase(Locale.ROOT);
    }

    private void answer(Values v) {
        take(v);
        if (minecraft != null && minecraft.screen == this) rebuildWidgets();
    }

    private void take(Values v) {
        for (int i = 0; i < numbers.length; i++) numbers[i] = v.numbers().get(i);
        for (int i = 0; i < names.length; i++) names[i] = String.join(", ", v.names().get(i));
        known = true;
        may = here || v.may();
    }

    @Override
    public void onClose() {
        if (changed) {
            Values v = new Values(Arrays.stream(numbers).boxed().toList(),
                    Arrays.stream(names).map(Words::split).toList(), true);
            if (here) {
                Settings.save(v);
            } else {
                PacketDistributor.sendToServer(v);
            }
        }
        minecraft.setScreen(back);
    }

    private void set(Key key, int n) {
        changed |= numbers[key.ordinal()] != n;
        numbers[key.ordinal()] = n;
    }

    private void reset() {
        if (page == 0) {
            Arrays.fill(names, "");
        } else {
            for (Key key : Key.values()) numbers[key.ordinal()] = key.usual;
        }
        changed = true;
        rebuildWidgets();
    }

    @Override
    protected void init() {
        tabs = new TabManager(this::addRenderableWidget, this::removeWidget);
        Page[] pages = {new Page(0, t("set.names")), new Page(1, t("set.ways"))};
        if (known) {
            buttons(pages[0].rows);
            trains(pages[1].rows);
        }
        var bar = TabNavigationBar.builder(tabs, width).addTabs(pages).build();
        addRenderableWidget(bar);
        bar.arrangeElements();
        int top = bar.getRectangle().bottom();
        tabs.setTabArea(new ScreenRectangle(0, top, width, height - FOOT - top));
        bar.selectTab(page, false);

        var reset = Button.builder(t("set.reset"), b -> reset()).bounds(width / 2 - 155, height - 26, HALF, 20).build();
        reset.active = may;
        addRenderableWidget(reset);
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                .bounds(width / 2 + 5, height - 26, HALF, 20)
                .build());
    }

    @Override
    public void tick() {
        if (tabs.getCurrentTab() instanceof Page now) page = now.index;
    }

    private void buttons(Rows rows) {
        rows.add(new Row(t(may ? "set.comma" : "set.admin")));
        for (Name name : Name.values()) {
            int i = name.ordinal();
            var box = new EditBox(font, 0, 0, HALF + 18, 18, t("set.name." + id(name)));
            box.setMaxLength(Settings.LENGTH);
            box.setHint(t("set.usual." + id(name)).copy().withStyle(s -> s.withColor(0x707070)));
            box.setValue(names[i]);
            box.setResponder(s -> {
                changed |= !s.equals(names[i]);
                names[i] = s;
            });
            box.setEditable(may);
            box.active = may;
            rows.add(new Row(t("set.name." + id(name)), box));
        }
    }

    private void trains(Rows rows) {
        if (!may) rows.add(new Row(t("set.admin")));
        group(rows, "move", slide(Key.SPEED), slide(Key.CURVES), slide(Key.IDLE), slide(Key.RESERVE));
        group(rows, "light", check(Key.LIGHT_NIGHT), check(Key.LIGHT_RAIN), check(Key.LIGHT_TUNNEL));
        group(rows, "horn", slide(Key.HORN_FAR), slide(Key.FLEE), check(Key.HORN_START), check(Key.HORN_PLAYERS),
                check(Key.HORN_ANIMALS), check(Key.HORN_BLOCKS));
        group(rows, "more", check(Key.HELPERS), check(Key.CLEANERS), check(Key.CHAT));
    }

    private void group(Rows rows, String title, AbstractWidget... l) {
        rows.add(new Row(t("set." + title)));
        for (int i = 0; i < l.length; i += 2) {
            rows.add(new Row(null, Arrays.copyOfRange(l, i, Math.min(l.length, i + 2))));
        }
    }

    private AbstractWidget check(Key key) {
        var button = CycleButton.onOffBuilder(numbers[key.ordinal()] == 1)
                .create(0, 0, HALF, 20, t("set." + id(key)), (b, on) -> set(key, on ? 1 : 0));
        button.active = may;
        return button;
    }

    private AbstractWidget slide(Key key) {
        var slide = new Slide(key);
        slide.active = may;
        slide.setTooltip(Tooltip.create(t("hint.set." + id(key))));
        return slide;
    }

    private final class Slide extends AbstractSliderButton {
        private final Key key;
        private final int[] steps;

        Slide(Key key) {
            super(0, 0, HALF, 20, Component.empty(), 0);
            this.key = key;
            steps = key == Key.IDLE ? WAITS : IntStream.rangeClosed(key.low / 5, key.high / 5)
                    .map(n -> n * 5)
                    .toArray();
            int now = numbers[key.ordinal()], best = now == 0 ? steps.length - 1 : 0;
            for (int i = 0; i < steps.length; i++) {
                if (Math.abs(steps[i] - now) < Math.abs(steps[best] - now)) best = i;
            }
            value = best / (steps.length - 1.0);
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            int n = numbers[key.ordinal()];
            Component text = key == Key.HORN_FAR ? t("set.blocks", n) : key != Key.IDLE ? Component.literal(n + "%")
                    : n == 0 ? t("set.never") : n < 60 ? t("set.seconds", n)
                    : t("set.minutes", n % 60 == 0 ? "" + n / 60 : "" + n / 60.0);
            setMessage(CommonComponents.optionNameValue(t("set." + id(key)), text));
        }

        @Override
        protected void applyValue() {
            int i = (int) Math.round(value * (steps.length - 1));
            value = i / (steps.length - 1.0);
            set(key, steps[i]);
        }
    }

    private final class Page implements Tab {
        private final int index;
        private final Component name;
        private final Rows rows = new Rows();

        Page(int index, Component name) {
            this.index = index;
            this.name = name;
        }

        @Override
        public Component getTabTitle() {
            return name;
        }

        @Override
        public void visitChildren(Consumer<AbstractWidget> each) {
            each.accept(rows);
        }

        @Override
        public void doLayout(ScreenRectangle area) {
            rows.updateSizeAndPosition(area.width(), area.height(), area.top());
        }
    }

    private static final class Rows extends ContainerObjectSelectionList<Row> {

        Rows() {
            super(Minecraft.getInstance(), 0, 0, 0, 25);
        }

        private void add(Row row) {
            addEntry(row);
        }

        @Override
        public int getRowWidth() {
            return WIDE;
        }
    }

    private static final class Row extends ContainerObjectSelectionList.Entry<Row> {
        private final Component text;
        private final List<AbstractWidget> widgets;

        Row(Component text, AbstractWidget... widgets) {
            this.text = text;
            this.widgets = List.of(widgets);
        }

        @Override
        public void render(GuiGraphics graphics, int index, int top, int left, int wide, int high, int mx, int my,
                boolean over, float partial) {
            var font = Minecraft.getInstance().font;
            if (widgets.isEmpty()) {
                graphics.drawCenteredString(font, text, left + WIDE / 2, top + 9, 0xFFFFFF);
            } else if (text != null) {
                graphics.drawString(font, text, left, top + 6, 0xFFFFFF);
            }
            int x = text == null ? left : left + WIDE - widgets.stream().mapToInt(AbstractWidget::getWidth).sum();
            for (AbstractWidget widget : widgets) {
                widget.setPosition(x, top);
                widget.render(graphics, mx, my, partial);
                x += WIDE - HALF;
            }
        }

        @Override
        public List<AbstractWidget> children() {
            return widgets;
        }

        @Override
        public List<AbstractWidget> narratables() {
            return widgets;
        }
    }
}
