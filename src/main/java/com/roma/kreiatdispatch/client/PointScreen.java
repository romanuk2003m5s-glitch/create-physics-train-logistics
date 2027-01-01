package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Pointer;
import com.roma.kreiatdispatch.Wire;
import com.simibubi.create.content.logistics.filter.FilterItem;
import com.simibubi.create.foundation.gui.AllGuiTextures;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.network.PacketDistributor;

final class PointScreen extends Panel {
    static final int W = 236, BAG = 176, BAG_H = 108;
    private static final int ROW = 24;

    private final Wire.Menu m;
    private final boolean items;

    private static final class Line {
        final ItemStack item;
        long target;

        Line(ItemStack item, long target) {
            this.item = item;
            this.target = target;
        }
    }

    private final List<Line> list = new ArrayList<>();
    private int place, x, y, h, chosen = -1;
    private long target;
    private String good;
    private ItemStack icon = ItemStack.EMPTY, carried = ItemStack.EMPTY;
    private int from = -1;

    PointScreen(Wire.Menu menu) {
        super(Component.translatable("kreiat_dispatch.pointer.kind." + menu.kind()));
        this.m = menu;
        items = menu.good().startsWith("item:");
        for (Wire.Row row : menu.list()) list.add(new Line(row.item(), row.target()));
        if (!list.isEmpty()) chosen = 0;
        target = Math.min(menu.target(), Math.max(unit(), menu.all()));
        good = menu.good();
        if (!items) set(good);
    }

    private void set(String g) {
        good = g;
        icon = new ItemStack(BuiltInRegistries.FLUID.get(ResourceLocation.parse(g.substring(6))).getBucket());
    }

    private Component name() {
        return BuiltInRegistries.FLUID.get(ResourceLocation.parse(good.substring(6))).getFluidType().getDescription();
    }

    private static String fluid(Object o) {
        FluidStack f = o instanceof FluidStack q ? q : o instanceof ItemStack stack
                ? FluidUtil.getFluidContained(stack).orElse(FluidStack.EMPTY) : FluidStack.EMPTY;
        return f.isEmpty() || f.getFluid() == Fluids.EMPTY ? null
                : "fluid:" + BuiltInRegistries.FLUID.getKey(f.getFluid());
    }

    boolean fits(Object o) {
        return items ? o instanceof ItemStack stack && !stack.isEmpty() : fluid(o) != null;
    }

    void put(Object o, int i) {
        if (!fits(o)) return;
        if (!items) {
            set(fluid(o));
            return;
        }
        ItemStack stack = ((ItemStack) o).copyWithCount(1);
        boolean filter = stack.getItem() instanceof FilterItem;
        for (int k = 0; k < list.size(); k++) {
            if (k != i && !filter && list.get(k).item.is(stack.getItem())) {
                chosen = k;
                return;
            }
        }
        if (i < 0 || i >= list.size()) {
            if (list.size() >= Wire.ROWS) return;
            list.add(new Line(stack, start(stack)));
            chosen = list.size() - 1;
        } else {
            list.set(i, new Line(stack, Math.min(list.get(i).target, all(stack))));
            chosen = i;
        }
    }

    private long all(ItemStack stack) {
        return Math.max(1, (long) m.slots() * stack.getMaxStackSize());
    }

    private long start(ItemStack stack) {
        return Math.min(all(stack), 4L * stack.getMaxStackSize());
    }

    private boolean counts() {
        return m.kind() != Pointer.LOAD;
    }

    private Line line() {
        return chosen >= 0 && chosen < list.size() ? list.get(chosen) : null;
    }

    private void take() {
        for (ItemStack stack : m.inside()) put(stack, -1);
        if (!list.isEmpty()) chosen = 0;
    }

    int left() {
        return x;
    }

    int top() {
        return y;
    }

    int bottom() {
        return y + h + 4 + BAG_H;
    }

    int slots() {
        return items ? Wire.ROWS : 1;
    }

    Rect2i slot(int i) {
        return new Rect2i(x + Skin.SIDE + i * 19, row(1) + (items ? 11 : 0), 18, 18);
    }

    private List<FormattedCharSequence> lines() {
        return m.note().getString().isEmpty() ? List.of() : font.split(m.note(), W - 2 * Skin.SIDE - 2);
    }

    private long unit() {
        return items ? 1 : 1000;
    }

    private int row(int i) {
        return y + 22 + i * ROW;
    }

    private int under() {
        return row(2) + (items ? 10 : 0);
    }

    private int bagX() {
        return x + (W - BAG) / 2;
    }

    private int bagY() {
        return y + h + 4;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        x = (width - W) / 2;
        h = 26 + ROW * 2 + (items ? 10 : 0) + (counts() ? ROW : items ? 11 : 0) + 10 * lines().size() + 24 + Skin.STONE;
        y = Math.max(2, (height - h - 4 - BAG_H) / 2);
        int l = x + Skin.SIDE, r = x + W - Skin.SIDE;
        var where = hint(addRenderableWidget(new Pick(l, row(0), r - l, 18,
                () -> Component.translatable("kreiat_dispatch.stock.near", m.places().get(place)),
                () -> names(m.places()), () -> place, i -> place = i)), "point.place");
        where.active = m.places().size() > 1;
        if (counts()) {
            hint(addRenderableWidget(new Slide(l, under(), W - 2 * Skin.SIDE, Skin.SOFT, () -> line() == null
                    ? target / unit() : line().target, () -> line() == null ? m.all() / unit()
                    : all(line().item), this::keeps, n -> {
                if (line() == null) {
                    target = n * unit();
                } else {
                    line().target = n;
                }
            }, () -> {})), "point.keep").active = m.all() > 0;
        }
        if (items) {
            var take =
                    addRenderableWidget(new Skin.Key(font, r - 27, row(1) + 11, 27, 18, Component.empty(),
                        b -> take()));
            take.active = !m.inside().isEmpty();
            hint(take, () -> Component.translatable("kreiat_dispatch.pointer.take"));
        }
        hint(addRenderableWidget(new Skin.Arrow(font, x + W, y + h - Skin.STONE - 22, 96,
                Component.translatable("kreiat_dispatch.pointer.save"), b -> send("set"))), "point.save");
    }

    private Component keeps() {
        Line l = line();
        if (l == null) {
            return Component.translatable(items ? "kreiat_dispatch.pointer.keep.all"
                    : "kreiat_dispatch.pointer.keep", target / unit(), m.all() / unit());
        }
        return Component.translatable("kreiat_dispatch.pointer.keep.one", l.item.getHoverName(), l.target);
    }

    private void send(String action) {
        List<Wire.Row> rows = new ArrayList<>();
        for (Line line : list) rows.add(new Wire.Row(line.item, line.target, 0));
        PacketDistributor.sendToServer(new Wire.Point(action, m.at(), m.kind(), m.places().get(place), good, target,
                rows));
        onClose();
    }

    private int cell(double mx, double my) {
        double cx = mx - bagX() - 8, cy = my - bagY() - 18;
        if (cx < 0 || cx >= 162) return -1;
        int c = (int) (cx / 18);
        return cy >= 0 && cy < 54 ? 9 + (int) (cy / 18) * 9 + c : cy >= 58 && cy < 76 ? c : -1;
    }

    private int over(double mx, double my) {
        for (int i = 0; i < slots(); i++) {
            if (slot(i).contains((int) mx, (int) my)) return i;
        }
        return -1;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int b) {
        if (super.mouseClicked(mx, my, b)) return true;
        int c = cell(mx, my), s = over(mx, my);
        if (s >= 0) {
            if (!carried.isEmpty()) {
                put(carried, s);
                carried = ItemStack.EMPTY;
            } else if (items && s < list.size()) {
                if (counts() && s != chosen) {
                    chosen = s;
                } else {
                    list.remove(s);
                    chosen = Math.min(chosen, list.size() - 1);
                }
            }
            return true;
        }
        carried = c < 0 ? ItemStack.EMPTY : minecraft.player.getInventory().getItem(c).copyWithCount(1);
        from = c;
        if (hasShiftDown() && !carried.isEmpty()) {
            put(carried, -1);
            carried = ItemStack.EMPTY;
        }
        return c >= 0;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int b) {
        if (!carried.isEmpty() && cell(mx, my) != from) {
            if (over(mx, my) >= 0) put(carried, over(mx, my));
            carried = ItemStack.EMPTY;
        }
        return super.mouseReleased(mx, my, b);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        int s = over(mx, my);

        if (items && counts() && s >= 0 && s < list.size()) {
            chosen = s;
            for (var w : children()) {
                if (w instanceof Slide slide) slide.roll(sy > 0 ? 1 : -1);
            }
            return true;
        }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mx, int my, float p) {
        renderTransparentBackground(graphics);
        Skin.window(graphics, font, x, y, W, h, title, 24);
        AllGuiTextures.PLAYER_INVENTORY.render(graphics, bagX(), bagY());
        graphics.drawString(font, minecraft.player.getInventory().getDisplayName(), bagX() + 8, bagY() + 6, 0x404040,
                false);
    }

    @Override
    void paint(GuiGraphics graphics, int mx, int my, float partial) {
        widgets(graphics, mx, my, partial);
        int l = x + Skin.SIDE, r = x + W - Skin.SIDE, hot = over(mx, my);
        if (items) {
            text(graphics, Component.translatable("kreiat_dispatch.pointer.list." + m.kind()), l, row(1), r - l,
                    Skin.DIM);
            graphics.renderItem(new ItemStack(Items.CHEST), r - 22, row(1) + 12);
        }
        for (int i = 0; i < slots(); i++) {
            Rect2i rect2i = slot(i);
            ItemStack stack = items ? i < list.size() ? list.get(i).item : ItemStack.EMPTY : icon;
            Skin.hole(graphics, rect2i.getX(), rect2i.getY(), rect2i.getX() + 18, rect2i.getY() + 18);

            if (stack.isEmpty() && i == list.size()) {
                graphics.fill(rect2i.getX() + 5, rect2i.getY() + 8, rect2i.getX() + 13, rect2i.getY() + 10, Skin.SHINE);
                graphics.fill(rect2i.getX() + 8, rect2i.getY() + 5, rect2i.getX() + 10, rect2i.getY() + 13, Skin.SHINE);
            }
            if (items && counts() && i == chosen) {
                graphics.renderOutline(rect2i.getX() - 1, rect2i.getY() - 1, 20, 20, Skin.WARN);
            }
            graphics.renderItem(stack, rect2i.getX() + 1, rect2i.getY() + 1);
            if (items && counts() && i < list.size()) {
                small(graphics, list.get(i).target, rect2i.getX() + 18, rect2i.getY() + 18);
            }
        }
        if (!items) {
            text(graphics, name(), l + 24, row(1), r - l - 24, Skin.INK);
            text(graphics, Component.translatable("kreiat_dispatch.pointer.slot.tank"), l + 24, row(1) + 10, r - l - 24,
                    Skin.DIM);
        }
        int at = under() + (counts() ? ROW - 1 : 0);
        if (items && !counts()) {
            text(graphics,
                    Component.translatable(list.isEmpty() ? "kreiat_dispatch.pointer.list.empty"
                        : "kreiat_dispatch.pointer.list.only"),
                    l, at, r - l, Skin.DIM);
            at += 11;
        }
        for (var q : lines()) {
            graphics.drawString(font, q, l + 2, at, Skin.DIM, false);
            at += 10;
        }

        for (int i = 0; i < 36; i++) {
            ItemStack stack = minecraft.player.getInventory().getItem(i);
            int cx = bagX() + 8 + i % 9 * 18, cy = bagY() + (i < 9 ? 76 : 18 + (i / 9 - 1) * 18);
            graphics.renderItem(stack, cx, cy);
            graphics.renderItemDecorations(font, stack, cx, cy);
        }
        int c = cell(mx, my);
        if (c >= 0) {
            AbstractContainerScreen.renderSlotHighlight(graphics, bagX() + 8 + c % 9 * 18,
                    bagY() + (c < 9 ? 76 : 18 + (c / 9 - 1) * 18), 0);
        }
        if (hot >= 0) {
            AbstractContainerScreen.renderSlotHighlight(graphics, slot(hot).getX() + 1, slot(hot).getY() + 1, 0);
        }
        if (!carried.isEmpty()) {
            graphics.pose().pushPose();
            graphics.pose().translate(0, 0, 250);
            graphics.renderItem(carried, mx - 8, my - 8);
            graphics.pose().popPose();
        } else if (hot >= 0) {
            List<Component> tip = new ArrayList<>();
            if (!items) {
                tip.add(name());
                tip.add(Component.translatable("kreiat_dispatch.pointer.slot.tank").withStyle(ChatFormatting.GRAY));
            } else if (hot >= list.size()) {
                tip.add(Component.translatable("kreiat_dispatch.pointer.slot.tip").withStyle(ChatFormatting.GRAY));
            } else {
                tip.addAll(getTooltipFromItem(minecraft, list.get(hot).item));
                if (counts()) {
                    tip.add(Component.translatable("kreiat_dispatch.pointer.slot.wheel").withStyle(ChatFormatting.GRAY));
                }
                tip.add(Component.translatable(counts() && hot != chosen ? "kreiat_dispatch.pointer.slot.choose"
                        : "kreiat_dispatch.pointer.slot.clear").withStyle(ChatFormatting.DARK_GRAY));
            }
            Skin.hint(graphics, font, tip, mx, my);
        } else if (c >= 0 && !minecraft.player.getInventory().getItem(c).isEmpty()) {
            graphics.renderTooltip(font, minecraft.player.getInventory().getItem(c), mx, my);
        }
    }

    private void small(GuiGraphics graphics, long n, int right, int bottom) {
        String s = n < 1000 ? String.valueOf(n) : n % 1000 < 100 || n >= 10000 ? n / 1000 + "k"
                : n / 1000 + "." + n % 1000 / 100 + "k";
        graphics.pose().pushPose();

        double gui = minecraft.getWindow().getGuiScale();
        float k = font.width(s) > 12 ? (float) (Math.round(gui * 0.75) / gui) : 1;
        graphics.pose().translate(right, bottom, 200);
        graphics.pose().scale(k, k, 1);
        graphics.drawString(font, s, -font.width(s) + (k < 1 ? 0 : 1), -8, 0xFFFFFF, true);
        graphics.pose().popPose();
    }

    private void text(GuiGraphics graphics, Component c, int tx, int ty, int w, int color) {
        String s = c.getString();
        graphics.drawString(font, font.width(s) <= w ? s
                : font.plainSubstrByWidth(s, w - 6) + "...", tx, ty, color, false);
    }
}
