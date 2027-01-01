package com.roma.kreiatdispatch.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Vector3f;

final class Skin {
    private static final ResourceLocation SHEET = ResourceLocation.fromNamespaceAndPath("create",
            "textures/gui/stock_keeper.png");
    static final int TITLE = 0xFF714A40, INK = 0xFFF8F8EC, SOFT = 0xFFEDD8BB, DIM = 0xFFCDBCA8, DARK = 0xFF4A2D31,
            EDGE = 0xFF603D39, SHINE = 0xFFB59370, HOLE = 0xFF5A3833, WARN = 0xFFFFC857;
    private static final int BLACK = 0xFF000000, WOOD = 0xFF70522E;
    static final int HEAD = 20, SIDE = 15, STONE = 16;

    static void window(GuiGraphics graphics, Font font, int x, int y, int w, int h, Component title, int wood) {
        int stone = y + h - STONE, in = x + 13, out = x + w - 13;
        for (int a = y + 15; a < stone; a += 20) {
            int n = Math.min(20, stone - a);
            graphics.blit(SHEET, x, a, 24, 48, 13, n);
            tile(graphics, in, a, out, 37, 48, 182, n);
            graphics.blit(SHEET, out, a, 219, 48, 13, n);
        }
        graphics.fill(x + 9, y + 16, x + w - 9, y + 17, EDGE);
        int lid = stone - wood;
        graphics.fill(x + 9, lid, x + w - 9, stone, WOOD);
        graphics.fill(x + 9, lid, x + w - 9, lid + 1, BLACK);
        graphics.fill(x + 9, lid + 1, x + w - 9, lid + 2, 0xFF886539);
        graphics.fill(x + 9, stone - 1, x + w - 9, stone, 0xFF553A1F);
        graphics.blit(SHEET, x, stone, 24, 144, 13, STONE);
        tile(graphics, in, stone, out, 37, 144, 182, STONE);
        graphics.blit(SHEET, out, stone, 219, 144, 13, STONE);
        graphics.blit(SHEET, x - 8, y, 64, 228, 8, 16);
        graphics.blit(SHEET, x, y, w, 16, 73, 228, 1, 16, 256, 256);
        graphics.blit(SHEET, x + w, y, 75, 228, 8, 16);
        graphics.drawString(font, title, x + (w - font.width(title)) / 2, y + 4, TITLE, false);
    }

    private static void tile(GuiGraphics graphics, int x, int y, int to, int u, int v, int w, int h) {
        for (; x < to; x += w) graphics.blit(SHEET, x, y, u, v, Math.min(w, to - x), h);
    }

    static void hole(GuiGraphics graphics, int x0, int y0, int x1, int y1) {
        graphics.fill(x0 - 1, y0 - 1, x1 + 1, y1 + 1, EDGE);
        graphics.fill(x0, y0, x1, y1, HOLE);
        graphics.fill(x0 - 1, y0 - 1, x1 + 1, y0, DARK);
        graphics.fill(x0 - 1, y1, x1 + 1, y1 + 1, SHINE);
    }

    static void clip(GuiGraphics graphics, int x0, int y0, int x1, int y1) {
        if (Demo.live == null) {
            graphics.enableScissor(x0, y0, x1, y1);
            return;
        }
        graphics.flush();
        var m = graphics.pose().last().pose();
        var a = m.transformPosition(x0, y0, 0, new Vector3f());
        var b = m.transformPosition(x1, y1, 0, new Vector3f());
        var w = Minecraft.getInstance().getWindow();
        double k = w.getGuiScale();
        int x = (int) Math.round(a.x * k), y = (int) Math.round(b.y * k);
        RenderSystem.enableScissor(x, w.getHeight() - y, Math.max(0, (int) Math.round(b.x * k) - x),
                Math.max(0, y - (int) Math.round(a.y * k)));
    }

    static void unclip(GuiGraphics graphics) {
        if (Demo.live == null) {
            graphics.disableScissor();
            return;
        }
        graphics.flush();
        RenderSystem.disableScissor();
    }

    static void slot(GuiGraphics graphics, int x, int y) {
        graphics.blit(SHEET, x, y, 32, 200, 18, 18);
    }

    static void bar(GuiGraphics graphics, int x0, int y0, int x1, int y1, int color) {
        graphics.fill(x0, y0, x1, y1, color);
        if (y1 - y0 < 5) return;
        graphics.fill(x0, y0, x1, y0 + 1, mix(color, 0xFFFFFF, 0.35));
        graphics.fill(x0, y1 - 2, x1, y1, mix(color, 0, 0.28));
    }

    private static int mix(int a, int b, double k) {
        int r = 0xFF;
        for (int s = 16; s >= 0; s -= 8) {
            r = r << 8 | (int) Math.round((a >> s & 255) * (1 - k) + (b >> s & 255) * k);
        }
        return r;
    }

    static void scroll(GuiGraphics graphics, int x, int y0, int y1, int from, int fit, int all) {
        if (all <= fit) return;
        int h = Math.max(18, (y1 - y0) * fit / all), y = y0 + (y1 - y0 - h) * from / Math.max(1, all - fit);
        graphics.blit(SHEET, x, y, 219, 192, 5, 4);
        graphics.blit(SHEET, x, y + 4, 5, h - 9, 219, 196, 5, 1, 256, 256);
        graphics.blit(SHEET, x, y + h / 2 - 4, 219, 197, 5, 9);
        graphics.blit(SHEET, x, y + h - 5, 219, 207, 5, 5);
    }

    static void note(GuiGraphics graphics, Font font, int x, int y, int w, List<FormattedCharSequence> lines) {
        int h = 10 * lines.size() + 8;
        graphics.fill(x - 1, y - 1, x + w + 1, y + h + 1, BLACK);
        graphics.fill(x, y, x + w, y + h, 0xFFF8F8EC);
        graphics.fill(x, y + h - 2, x + w, y + h, 0xFFCDBCA8);
        for (int i = 0; i < lines.size(); i++) {
            graphics.drawString(font, lines.get(i), x + (w - font.width(lines.get(i))) / 2, y + 4 + 10 * i, 0xFF8A2A1E,
                    false);
        }
    }

    static void hint(GuiGraphics graphics, Font font, List<Component> text, int mx, int my) {
        hint(graphics, font, text, mx + 10, my + 10, mx - 6, my - 6);
    }

    static void hint(GuiGraphics graphics, Font font, List<Component> text, int x, int y, int x1, int y1) {
        List<FormattedCharSequence> l = new ArrayList<>();
        int first = 0, w = 0;
        for (Component c : text) {
            if (!c.getString().isBlank()) {
                l.addAll(font.split(c, 220));
                if (first == 0) first = l.size();
            }
        }
        if (l.isEmpty()) return;
        for (var q : l) w = Math.max(w, font.width(q));
        boolean gap = l.size() > first;
        int h = l.size() * 10 + 6 + (gap ? 2 : 0);
        if (x + w + 10 > graphics.guiWidth() - 2) x = Math.max(2, x1 - w - 10);
        if (y + h > graphics.guiHeight() - 2) y = Math.max(2, y1 - h);
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 600);
        graphics.fill(x + 1, y + 1, x + w + 11, y + h + 1, 0x50000000);
        graphics.fill(x, y, x + w + 10, y + h, 0xE0FFFFFF);
        graphics.renderOutline(x, y, w + 10, h, 0xA0000000);
        for (int i = 0; i < l.size(); i++) {
            graphics.drawString(font, dark(l.get(i)), x + 5, y + 4 + 10 * i + (i >= first ? 2 : 0), i < first ? BLACK
                    : 0xFF33302E, false);
        }
        graphics.pose().popPose();
    }

    private static FormattedCharSequence dark(FormattedCharSequence s) {
        return out -> s.accept((i, style, c) -> {
            var k = style.getColor();
            if (k == null) return out.accept(i, style, c);
            int v = k.getValue(), r = v >> 16 & 255, gr = v >> 8 & 255, b = v & 255;
            double lum = (0.3 * r + 0.6 * gr + 0.1 * b) / 255, m = lum > 0.33 ? 0.33 / lum : 1;
            return out.accept(i, style.withColor((int) (r * m) << 16 | (int) (gr * m) << 8 | (int) (b * m)), c);
        });
    }

    static final class Tab extends Key {
        private final Font font;
        private final boolean on;

        Tab(Font font, int x, int y, int w, Component text, boolean on, OnPress press) {
            super(font, x, y, w, 17, text, press);
            this.font = font;
            this.on = on;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mx, int my, float partial) {
            if (!on) {
                super.renderWidget(graphics, mx, my, partial);
                return;
            }
            int x = getX(), y = getY(), x1 = x + width, y1 = y + height;
            graphics.fill(x, y, x1, y1, BLACK);
            graphics.fill(x + 1, y + 1, x1 - 1, y1 - 1, INK);
            graphics.fill(x + 1, y1 - 3, x1 - 1, y1 - 1, SOFT);
            graphics.drawString(font, getMessage(), x + (width - font.width(getMessage()) + 1) / 2, y + 4, TITLE,
                    false);
        }
    }

    static void plank(GuiGraphics graphics, int x, int y, int x1, int y1, boolean active, boolean lit) {
        graphics.fill(x, y, x1, y1, lit ? INK : BLACK);
        graphics.fill(x + 1, y + 1, x1 - 1, y1 - 1, active ? 0xFFB59370 : 0xFF8C6E58);
        if (active) {
            graphics.fill(x + 1, y + 1, x1 - 1, y + 2, 0xFFEDD8BB);
            graphics.fill(x + 1, y + 1, x + 2, y1 - 1, 0xFFEDD8BB);
        }
        graphics.fill(x + 1, y1 - 3, x1 - 1, y1 - 1, active ? 0xFF8C5D4B : 0xFF714A40);
    }

    static class Key extends Button {
        private final Font font;
        private Component cut, full;

        Key(Font font, int x, int y, int w, int h, Component text, OnPress press) {
            super(x, y, w, h, text, press, DEFAULT_NARRATION);
            this.font = font;
        }

        boolean shorter() {
            return cut != null && cut != full;
        }

        Component text(int room) {
            if (full != getMessage()) {
                full = getMessage();
                boolean fits = font.width(full) <= room;
                cut = fits ? full
                        : Component.literal(font.plainSubstrByWidth(full.getString(), Math.max(6, room - 6)) + "...");
            }
            return cut;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mx, int my, float partial) {
            int x = getX(), y = getY(), x1 = x + width, y1 = y + height;
            plank(graphics, x, y, x1, y1, active, active && isHoveredOrFocused());
            Component c = text(width - 6);
            graphics.drawString(font, c, x + (width - font.width(c) + 1) / 2,
                    y + (height - 9) / 2 + (height < 17 ? 0 : 0), active ? DARK : 0xFF5E463C, false);
        }
    }

    static final class Arrow extends Key {

        Arrow(Font font, int right, int y, int w, Component text, OnPress press) {
            super(font, right + 8 - w, y, w, 20, text, press);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mx, int my, float partial) {
            part(graphics, 160, 119);
            if (active && isHoveredOrFocused()) part(graphics, 55, 200);
            Component c = Skin.Arrow.this.text(width - 20);
            graphics.drawString(Minecraft.getInstance().font, c,
                    getX() + (width - 8 - Minecraft.getInstance().font.width(c)) / 2, getY() + 6,
                    active ? 0xFF252525 : 0xFF7C7C7C, false);
        }

        private void part(GuiGraphics graphics, int u, int v) {
            int x = getX(), y = getY(), to = x + width - 20;
            graphics.blit(SHEET, x, y, u, v, 10, 20);
            tile(graphics, x + 10, y, to, u + 10, v, 48, 20);
            graphics.blit(SHEET, to, y, u + 60, v, 20, 20);
        }
    }
}
