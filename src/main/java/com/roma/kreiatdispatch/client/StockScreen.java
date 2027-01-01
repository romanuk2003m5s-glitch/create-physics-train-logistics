package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Service;
import com.roma.kreiatdispatch.Wire;
import com.roma.kreiatdispatch.Wire.Shelf;
import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

final class StockScreen extends Sheet {
    private static String look = "", place = "", chosen = "";

    static void show(String station) {
        place = station;
        chosen = "";
        look = "";
    }

    private final Roll list = new Roll(), rows = new Roll();
    private String shown;
    private long keep;
    private Slide slide;
    private AbstractWidget drop;
    private boolean fresh = true;

    StockScreen() {
        super(Component.translatable("kreiat_dispatch.stock"));
    }

    @Override
    int watch() {
        return 2;
    }

    private static List<Shelf> shelves(String s) {
        return BoardScreen.view == null ? List.of() : BoardScreen.view.shelves()
                .stream()
                .filter(x -> x.place().equals(s))
                .sorted(Comparator.comparing((Shelf shelf) -> shelf.name().getString()))
                .toList();
    }

    private static List<Shelf> shelves(String s, int kind) {
        return shelves(s).stream().filter(x -> x.kind() == kind).toList();
    }

    private static List<String> stations() {
        if (BoardScreen.view == null) return List.of();
        return BoardScreen.view.stations()
                .stream()
                .filter(s -> found(look, s)
                    || shelves(s).stream().anyMatch(x -> found(look, x.name(), t("stock.kind." + x.kind()))))
                .sorted(Comparator.comparing((String s) ->
                    shelves(s).isEmpty()).thenComparing(Comparator.naturalOrder()))
                .toList();
    }

    private static String key(Shelf shelf) {
        return shelf.kind() + "|" + shelf.place() + "\n" + shelf.good() + "\n" + shelf.owner();
    }

    private static Shelf chosen() {
        for (Shelf shelf : shelves(place)) {
            if (key(shelf).equals(chosen)) return shelf;
        }
        return null;
    }

    private static long unit(Shelf shelf) {
        return shelf.good().startsWith("fluid:") ? 1000 : 1;
    }

    private static Component amount(Shelf shelf, long n) {
        return TaskScreen.amount(shelf.good(), n);
    }

    private static Object flags() {
        Shelf shelf = chosen();
        return place + "\n" + chosen + (shelf == null ? "" : shelf.mine() + "" + shelf.target())
                + shelves(place, 3).stream().map(Shelf::mine).toList();
    }

    private int side() {
        return in + Math.clamp((out - in) * 30 / 100, 116, 176);
    }

    @Override
    void build() {
        tabs(3);
        task();
        int side = side(), x = out;
        addRenderableWidget(new Find(in, 50, side - 6 - in, look, v -> {
            look = v;
            list.home();
        }));
        shown = flags().toString();
        slide = null;
        drop = null;
        if (place.isEmpty()) return;
        List<Shelf> depot = shelves(place, 3);
        int mw = font.width(t("stock.onmap")) + 14;
        hint(addRenderableWidget(new Skin.Key(font, x -= mw, TOP - 1, mw, 17, t("stock.onmap"), b -> {
            MapScreen.show(place);
            tab(0);
        })), "stock.onmap");
        Component text = t(depot.isEmpty() ? "stock.depot" : "depot.remove");
        int dw = font.width(text) + 14;
        var d = hint(addRenderableWidget(new Skin.Key(font, x - dw - 2, TOP - 1, dw, 17, text, b -> {
            if (depot.isEmpty()) {
                send("add", place, "", "", 3, 0);
            } else {
                send("remove", depot.get(0), 0);
            }
        })), depot.isEmpty() ? "stock.depot" : "stock.undepot");
        d.active = depot.isEmpty() || depot.get(0).mine();
        Shelf shelf = chosen();
        if (shelf == null) return;
        int rw = font.width(t("stock.remove")) + 14;
        if (shelf.kind() > 0) {
            long cap = (shelf.have() + shelf.room()) / unit(shelf);
            keep = Math.min(shelf.target() / unit(shelf), Math.max(1, cap));
            slide = hint(addRenderableWidget(new Slide(side + 30, 0, Math.min(220, out - side - 48 - rw), Skin.SOFT,
                    () -> keep, () -> cap, () -> t("stock.keep", amount(shelf, keep * unit(shelf))), n -> keep = n,
                    () -> send("target", shelf, keep))), "stock.keep");
            slide.active = shelf.mine();
        }
        drop = hint(addRenderableWidget(new Skin.Key(font, out - 12 - rw, 0, rw, 18, t("stock.remove"), b -> {
            send("remove", shelf, 0);
            chosen = "";
            rebuildWidgets();
        })), "stock.remove");
        drop.active = shelf.mine();
    }

    private static void send(String action, Shelf shelf, long target) {
        send(action, shelf.place(), shelf.good(), shelf.owner(), shelf.kind(), target);
    }

    private static void send(String action, String place, String good, String owner, int kind, long target) {
        Panel.send(new Wire.Store(action, place, good, owner, kind, target, BlockPos.ZERO));
    }

    @Override
    void body(GuiGraphics graphics, int mx, int my) {
        int b = bottom(), side = side();
        Skin.hole(graphics, in, 72, side - 6, b);
        Skin.hole(graphics, side, 72, out, b);
        if (BoardScreen.view == null) return;
        List<String> l = stations();
        if (!BoardScreen.view.stations().contains(place)) {
            place = BoardScreen.view.near().isEmpty() ? l.isEmpty() ? "" : l.get(0) : BoardScreen.view.near();
        }
        if (!chosen.isEmpty() && chosen() == null) chosen = "";
        if (!flags().toString().equals(shown)) rebuildWidgets();
        int y = list.open(graphics, in, 72, side - 6, b), end = list.tall() ? side - 14 : side - 6, from = y;
        if (l.isEmpty()) {
            note(graphics, in + 7, y + 8, end - in - 12, t(look.isEmpty() ? "stock.none" : "fleet.nothing"), Skin.SOFT,
                    mx, my);
        }
        for (String s : l) {
            boolean own = s.equals(place), over = at(mx, my, in, y, end, y + 28);
            if (own || over) graphics.fill(in, y, end, y + 28, own ? PICKED : OVER);
            if (own) graphics.fill(in, y, in + 2, y + 28, Skin.INK);
            graphics.fill(in, y + 28, end, y + 29, 0x30000000);
            List<Shelf> all = shelves(s), show = all.stream().filter(x -> x.kind() != 3).toList();
            int n = Math.min(show.size(), Math.max(1, (end - in - 74) / 17)), room = end - in - 12 - n * 17;
            StringJoiner what = new StringJoiner(", ");
            for (int k : new int[] {0, 1, 2, 3}) {
                if (all.stream().anyMatch(x -> x.kind() == k)) what.add(t("stock.does." + k).getString());
            }
            note(graphics, in + 7, y + (what.length() == 0 ? 10 : 5), room, Service.place(s), Skin.INK, mx, my);
            note(graphics, in + 7, y + 16, room, Component.literal(what.toString()), Skin.DIM, mx, my);
            for (int i = 0; i < n; i++) {
                graphics.renderItem(show.get(i).icon(), end - 4 - (n - i) * 17, y + 6);
            }
            zone(in, y, end, y + 28, () -> {
                place = s;
                chosen = "";
                rows.home();
                rebuildWidgets();
            });
            y += 29;
        }
        list.close(graphics, y);

        if (fresh && !l.isEmpty()) {
            fresh = false;
            int i = l.indexOf(place);
            list.show(29 * i, 29 * i + 58);
        }
        if (place.isEmpty()) return;
        int bw = font.width(t("stock.onmap"))
                + font.width(t(shelves(place, 3).isEmpty() ? "stock.depot" : "depot.remove")) + 40;
        note(graphics, side + 2, TOP + 3, out - side - bw, Service.place(place), Skin.INK, mx, my);
        y = rows.open(graphics, side, 72, out, b);
        end = rows.tall() ? out - 8 : out;
        for (AbstractWidget abstractWidget : new AbstractWidget[] {slide, drop}) {
            if (abstractWidget != null) abstractWidget.visible = false;
        }
        List<Shelf> depot = shelves(place, 3);
        if (!depot.isEmpty()) {
            head(graphics, side, y, end,
                    Component.empty().append(t("stock.head.3")).append(": ").append(depot.get(0).name()));
            y += HEAD + 4;
        }
        boolean any = false;
        for (int k : new int[] {1, 0, 2}) {
            List<Shelf> q = shelves(place, k);
            if (q.isEmpty()) continue;
            any = true;
            head(graphics, side, y, end, t("stock.head." + k));
            y += HEAD + 1;
            for (Shelf shelf : q) y = row(graphics, shelf, side, y, end, b, mx, my);
            y += 4;
        }
        if (!any) {
            y += 6;
            for (var s : font.split(t("stock.empty"), end - side - 16)) {
                graphics.drawString(font, s, side + 8, y, Skin.DIM, false);
                y += 11;
            }
        }
        rows.close(graphics, y);
        status(graphics, t(any ? "stock.how" : "stock.tool"), Skin.SOFT, mx, my);
    }

    private int row(GuiGraphics graphics, Shelf shelf, int x, int y, int end, int b, int mx, int my) {
        boolean own = key(shelf).equals(chosen), over = at(mx, my, x, y, end, y + 24);
        int deep = own ? shelf.kind() > 0 ? 56 : 48 : 24;
        if (own) {
            graphics.fill(x, y, end, y + deep, 0x30F8F8EC);
        } else if (over) graphics.fill(x, y, end, y + deep, OVER);
        graphics.fill(x, y + deep, end, y + deep + 1, 0x30000000);
        zone(x, y, end, y + (own ? 24 : deep), () -> {
            chosen = own ? "" : key(shelf);
            rebuildWidgets();
        });
        Skin.slot(graphics, x + 6, y + 3);
        graphics.renderItem(shelf.icon(), x + 7, y + 4);
        String word = shelf.word().getString(), n = amount(shelf, shelf.have()).getString();
        int nw = Math.min(84, font.width(Component.translatable("kreiat_dispatch.buckets", "00000"))),
                ww = Math.min(76, (end - x) / 5), name = x + 30, room = Math.min(104, (end - x) / 4),
                bar = name + room + 6, stop = end - nw - ww - 12;
        note(graphics, name, y + 8, room, shelf.name(), Skin.INK, mx, my);
        boolean bad = !word.isEmpty();
        if (stop - bar > 24) {
            double full = Math.max(1, shelf.have() + shelf.room());
            graphics.fill(bar - 1, y + 7, stop + 1, y + 16, Skin.DARK);
            Skin.bar(graphics, bar, y + 8, bar + (int) Math.round((stop - bar) * shelf.have() / full), y + 15, bad
                    ? BoardScreen.WAIT : BoardScreen.RUN);
            if (shelf.target() > 0) {
                int m = bar
                        + (int) Math.round((stop - bar) * Math.min(1,
                            (own && slide != null ? keep * unit(shelf) : shelf.target()) / full));
                graphics.fill(m, y + 5, m + 1, y + 18, Skin.INK);
            }
        }
        note(graphics, stop + 6, y + 8, nw, Component.literal(n), bad ? Skin.WARN : Skin.SOFT, mx, my);
        note(graphics, stop + nw + 10, y + 8, ww, shelf.word(), Skin.WARN, mx, my);
        if (over && tip == null) tip = about(shelf);
        if (own && slide != null) {
            slide.setY(y + 28);
            slide.visible = y + 28 >= 71 && y + 52 <= b + 1;
        }
        if (own && drop != null) {
            drop.setY(y + 26);
            drop.visible = y + 26 >= 71 && y + 46 <= b + 1;
        }
        return y + deep + 1;
    }

    private static List<Component> about(Shelf shelf) {
        List<Component> r = new ArrayList<>(List.of(shelf.name()));
        r.add(t("hint.stock.amount", shelf.have() / unit(shelf), shelf.room() / unit(shelf)));
        if (shelf.target() > 0) r.add(t("hint.stock.line", shelf.target() / unit(shelf)));
        if (shelf.trouble()) r.add(shelf.note());
        return r;
    }
}
