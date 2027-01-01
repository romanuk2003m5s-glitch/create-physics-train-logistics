package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Needs;
import com.roma.kreiatdispatch.Needs.Need;
import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

final class NeedScreen extends Sheet {
    private static final int PIC = 46;
    static List<Need> all;
    private static String chosen = "";

    private final Roll list = new Roll();

    NeedScreen() {
        super(Component.translatable("kreiat_dispatch.tab.needs"));
    }

    static List<Need> list(boolean idea) {
        List<Need> r = new ArrayList<>();
        if (all != null) {
            for (Need need : all) {
                if (need.idea() == idea) r.add(need);
            }
        }
        r.sort(Comparator.comparing(n -> !n.grave()));
        return r;
    }

    static int count() {
        return list(false).size();
    }

    private static String key(Need need) {
        return need.kind() + "|" + need.x() + "|" + need.z() + "|" + need.title().getString();
    }

    @Override
    int watch() {
        return 2;
    }

    @Override
    void build() {
        if (map == null) map = MapScreen.small(minecraft);
        tabs(4);
        task();
    }

    @Override
    void body(GuiGraphics graphics, int mx, int my) {
        int b = bottom(), side = in + Math.clamp((out - in) * 43 / 100, 150, 260), x1 = side - 6;
        Skin.hole(graphics, in, TOP, x1, b);
        Need now = null;
        if (all != null) {
            for (Need need : all) {
                if (key(need).equals(chosen)) now = need;
            }
        }
        if (now == null && all != null && !all.isEmpty()) {
            now = (count() > 0 ? list(false) : all).get(0);
            chosen = key(now);
        }
        int y = list.open(graphics, in, TOP, x1, b), end = list.tall() ? x1 - 8 : x1;
        for (boolean idea : new boolean[] {false, true}) {
            List<Need> l = list(idea);
            head(graphics, in, y, end,
                    t(idea ? "need.ideas" : "need.problems").copy().append(all == null ? "" : ": " + l.size()));
            y += HEAD + 1;
            if (l.isEmpty()) {
                note(graphics, in + 8, y + 5, end - in - 12,
                        t("need." + (all == null ? "wait" : idea ? "none.ideas" : "none.problems")),
                        idea || all == null ? Skin.DIM : GREEN, mx, my);
                y += 20;
            }
            for (Need need : l) {
                boolean own = need == now, over = at(mx, my, in, y, end, y + 28);
                if (own || over) graphics.fill(in, y, end, y + 28, own ? PICKED : OVER);
                if (own) graphics.fill(in, y, in + 2, y + 28, Skin.INK);
                graphics.fill(in + 5, y + 3, in + 5 + PIC, y + 25, 0x40000000);
                if (need.kind() == Needs.TRAIN || need.kind() == Needs.LITTER || need.kind() == Needs.CLOSE
                        || need.kind() == Needs.FUEL) {
                    graphics.renderItem(item(need.kind() == Needs.TRAIN ? "create:schedule" : need.kind() == Needs.FUEL
                            ? "create:fluid_tank" : need.kind() == Needs.LITTER ? "kreiat_dispatch:track_cleaner"
                            : "create:track_station"), in + 5 + PIC / 2 - 8, y + 6);
                } else {
                    picture(graphics, need, in + 7, y + 5);
                }
                int x = in + PIC + 11;
                note(graphics, x, y + 5, end - x - 4, need.title(), need.grave() ? Skin.WARN : MapScreen.NEW, mx, my);
                note(graphics, x, y + 16, end - x - 4, need.text(), Skin.SOFT, mx, my);
                zone(in, y, end, y + 28, () -> chosen = key(need));
                y += 29;
            }
            y += 4;
        }
        list.close(graphics, y);

        List<FormattedCharSequence> text = new ArrayList<>();
        if (now != null) {
            text.addAll(font.split(now.text(), out - side - 16));
            Component fix = t("need.fix." + (now.grave() ? String.valueOf(now.kind()) : "idea"));
            if (!fix.getString().isBlank()) text.addAll(font.split(fix, out - side - 16));
        }
        int deep = Math.max(3, Math.min(text.size(), low() ? 3 : 5)) * 11 + 24, m = b - deep;
        map.show(now == null || now.x() == Needs.NOWHERE ? null : now);
        List<Component> over = map.small(graphics, side, TOP, out, m - 6, new UUID(0, 0), List.of(), mx, my);
        if (over != null) tip = over;
        Skin.hole(graphics, side, m, out, b);
        if (now != null) {
            note(graphics, side + 8, m + 7, out - side - 16, now.title(), now.grave() ? Skin.WARN
                    : MapScreen.NEW, mx, my);
            for (int i = 0; i < text.size() && 20 + 11 * i + 9 < deep; i++) {
                graphics.drawString(font, text.get(i), side + 8, m + 20 + 11 * i, Skin.INK, false);
            }
        } else {
            note(graphics, side + 8, m + 7, out - side - 16, t(all == null ? "need.wait" : "need.none.problems"),
                    Skin.SOFT, mx, my);
        }
        status(graphics, t("need.how"), Skin.SOFT, mx, my);
    }

    private static void picture(GuiGraphics graphics, Need need, int x, int y) {
        double[][] old = {}, fresh = {};
        switch(need.kind()) {
            case Needs.SIDING ->
                {
                    old = new double[][] {{2, 13, 40, 13}};
                    fresh = new double[][] {{6, 13, 13, 5, 29, 5, 36, 13}};
                }
            case Needs.BYPASS ->
                {
                    old = new double[][] {{2, 13, 38, 13}, {38, 9, 38, 17}};
                    fresh = new double[][] {{5, 13, 12, 5, 25, 5, 32, 13}};
                }
            case Needs.YARD ->
                {
                    old = new double[][] {{2, 9, 40, 9}};
                    fresh = new double[][] {{5, 9, 12, 2, 30, 2, 37, 9}, {5, 9, 12, 16, 30, 16, 37, 9}};
                }
            case Needs.LINK ->
                {
                    old = new double[][] {{2, 4, 40, 4}, {2, 14, 40, 14}};
                    fresh = new double[][] {{13, 4, 28, 14}};
                }
            case Needs.RING ->
                {
                    old = new double[][] {{2, 9, 13, 9}};
                    double[] c = new double[36];
                    c[0] = c[34] = 14;
                    c[1] = c[35] = 9;
                    for (int i = 1; i < 17; i++) {
                        double a = Math.toRadians(150 - (i - 1) * 20);
                        c[2 * i] = 29 + 8 * Math.cos(a);
                        c[2 * i + 1] = 9 + 8 * Math.sin(a);
                    }
                    fresh = new double[][] {c};
                }
            case Needs.SHORT ->
                {
                    old = new double[][] {{2, 9, 26, 9}, {26, 5, 26, 13}};
                    fresh = new double[][] {{30, 9, 40, 9}};
                }
            case Needs.TIGHT ->
                {
                    old = new double[][] {{2, 11, 40, 11}};
                    fresh = new double[][] {{19, 4, 23, 4}, {19, 6, 23, 6}};
                }
            case Needs.WAGON, Needs.OFF ->
                {
                    old = new double[][] {{2, 13, 40, 13}, {26, 13, 38, 4}};
                    double t = need.kind() == Needs.OFF ? 3 : 0;
                    fresh = new double[][] {{14, 10 - t, 28, 10}, {14, 5 - t, 28, 5}, {14, 5 - t, 14, 10 - t},
                            {28, 5, 28, 10}};
                }
            case Needs.APART ->
                {
                    old = new double[][] {{2, 9, 14, 9}, {28, 9, 40, 9}};
                    fresh = new double[][] {{19, 9, 23, 9}};
                }
            default ->
                old = new double[][] {{2, 9, 40, 9}, {21, 1, 21, 17}};
        }
        MapScreen.Pen pen = new MapScreen.Pen(graphics);
        for (double[] l : old) {
            for (int i = 0; i + 3 < l.length; i += 2) {
                pen.line(x + l[i], y + l[i + 1], x + l[i + 2], y + l[i + 3], 1.5, MapScreen.RAIL);
            }
        }
        for (double[] l : fresh) {
            for (int i = 0; i + 3 < l.length; i += 2) {
                pen.line(x + l[i], y + l[i + 1], x + l[i + 2], y + l[i + 3], 1.5, need.idea() ? MapScreen.NEW
                        : BoardScreen.WAIT);
            }
        }
        pen.done();
    }
}
