package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Service;
import com.roma.kreiatdispatch.Way.Halt;
import com.roma.kreiatdispatch.Wire;
import com.roma.kreiatdispatch.Wire.Train;
import java.util.*;
import java.util.regex.Pattern;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class TripScreen extends Sheet {
    private final Screen back;
    private final UUID id;
    private String kind;
    private Object shown;
    private List<String> asked;
    private final Roll halts = new Roll();

    TripScreen(Screen back, Train train) {
        super(Component.literal(train.name()));
        this.back = back;
        id = BoardScreen.chosen = train.id();
    }

    @Override
    int watch() {
        return 4;
    }

    @Override
    Component name() {
        Train t = BoardScreen.train(id);
        return t == null ? title : Component.empty().append(t("trip", t.name())).append(": ").append(t.type());
    }

    @Override
    public void onClose() {
        Panel.enter(back);
    }

    private static Object flags(Train train) {
        return train == null ? "" : List.of(train.mine(), train.stuck(), train.way().isEmpty(), train.cut() < 3);
    }

    @Override
    void build() {
        Train t = BoardScreen.train(id);
        shown = flags(t);
        if (map == null) map = MapScreen.small(minecraft);
        asked = null;
        int bw = font.width(Component.translatable("gui.back")) + 14, y = bottom() + 9;
        hint(addRenderableWidget(new Skin.Key(font, out - bw, 25, bw, 17, Component.translatable("gui.back"),
                b -> onClose())), "back");
        if (t == null || !t.mine()) return;
        int arrow = Math.min(130, wide / 3), x = in, room = left + wide + 4 - arrow - in,
                w = Math.min(124, room / 2 - 2);

        if (t.stuck()) {
            hint(addRenderableWidget(new Skin.Key(font, x, y, w, 18, t("trip.resume"), b -> order("resume"))),
                    "trip.resume");
            x += w + 2;
        } else if (!t.way().isEmpty()) {
            hint(addRenderableWidget(new Skin.Key(font, x, y, w, 18, t("trip.go"), b -> order("go"))), "trip.go");
            x += w + 2;
        }
        if (!t.way().isEmpty()) {
            hint(addRenderableWidget(new Skin.Key(font, x, y, w, 18, t("trip.cancel"), b -> order("cancel"))),
                    "trip.cancel");
        }
        hint(addRenderableWidget(new Skin.Arrow(font, left + wide, y - 1, arrow, t("task"),
                b -> Panel.enter(new TaskScreen(this, id)))), "task");
    }

    private void order(String action) {
        Panel.send(new Wire.Order(id, action, List.of(), 0));
    }

    @Override
    void body(GuiGraphics graphics, int mx, int my) {
        Train t = BoardScreen.train(id);
        if (!flags(t).equals(shown)) rebuildWidgets();
        if (t == null) return;
        int b = bottom(), mid = in + (out - in) * 54 / 100, strip = low() ? 24
                : 40, t0 = 66, y1 = b - strip - 6, back = font.width(Component.translatable("gui.back")) + 24;
        note(graphics, in + 2, 27, out - in - back, t.mine() ? t.state()
                : t("err.not_yours", t.owner()), t.stuck() || !t.mine() ? Skin.WARN : Skin.INK, mx, my);
        fuel(graphics, in + 2, 39, 160, t.tank());
        if (at(mx, my, in, 37, in + 170, 49) && !t.fuel().getString().isEmpty()) {
            tip = List.of(t("board.fuel", t.fuel()));
        }
        Component often = t.way().isEmpty() ? null : often((int) (t.every() / 1200));
        note(graphics, in + 2, 54, mid - in - 8, often == null ? t("trip.stops")
                : t("trip.how", often), Skin.SOFT, mx, my);
        note(graphics, mid + 4, 54, t("trip.map"), Skin.SOFT);

        int ticks = 34;
        Skin.hole(graphics, in, t0, mid - 4, y1);
        List<Halt> l = t.way();
        int now = next(l), y = halts.open(graphics, in, t0, mid - 4, y1 - ticks) + 7,
                right = mid - (halts.tall() ? 18 : 10);
        if (l.isEmpty()) {
            note(graphics, in + 8, y, mid - in - 20, t("board." + (t.cargo() ? "free" : "idle")), Skin.DIM, mx, my);
        }
        for (int i = 0; i < l.size(); i++, y += 30) {
            Halt halt = l.get(i);
            if (i == now) graphics.fill(in, y - 5, mid - 4, y + 24, 0x28F8F8EC);
            if (i + 1 < l.size()) {
                graphics.fill(in + 11, y + 13, in + 14, y + 31, i < now ? GREEN : Skin.SHINE);
            }
            badge(graphics, in + 6, y + 2, "" + (i + 1), i < now ? 1 : i == now ? 2 : 0);
            Component text = when(halt);
            int end = right - font.width(text);
            note(graphics, end, y + 5, text, i == now ? Skin.WARN : Skin.SOFT);
            note(graphics, in + 26, y, end - in - 32, halt.place().isEmpty() ? halt.what()
                    : Service.place(halt.place()), Skin.INK, mx, my);
            note(graphics, in + 26, y + 11, end - in - 32, what(halt), Skin.DIM, mx, my);
        }
        halts.close(graphics, y);

        if (kind == null && !l.isEmpty()) {
            kind = "";
            halts.show(30 * now - 30, 30 * now + 60);
        }
        graphics.fill(in, y1 - ticks, mid - 4, y1 - ticks + 1, LINE);
        check(graphics, in + 6, y1 - ticks + 5, t("trip.cargo"), t.cargo(), mx, my, "trip.cargo", t.mine()
                ? () -> order("cargo") : null);
        check(graphics, in + 6, y1 - ticks + 20, t("trip.hold"), t.hold(), mx, my, "trip.hold", t.mine()
                ? () -> order("hold") : null);
        List<String> way = l.stream().filter(h -> !h.done() && !h.place().isEmpty()).map(Halt::place).toList();

        if (!way.equals(asked)) {
            asked = way;
            Panel.send(new Wire.Order(id, "path", way, 0));
        }
        List<Component> over = map.small(graphics, mid + 2, t0, out, y1, id,
                l.stream().map(Halt::place).filter(s -> !s.isEmpty()).toList(), mx, my);
        if (over != null) tip = over;
        strip(graphics, in, b - strip, out, b, WhoScreen.train(id), mx, my, u -> tip = WhoScreen.about(u));
    }

    static final int[] EVERY = {-1, 0, 5, 10, 15, 20, 30, 45, 60, 90, 120};

    static Component often(int minutes) {
        return minutes < 0 ? Component.translatable("kreiat_dispatch.trip.depot") : minutes == 0
                ? Component.translatable("kreiat_dispatch.trip.once")
                : Component.translatable("kreiat_dispatch.trip.every", minutes);
    }

    static String text(List<String> stops) {
        StringBuilder b = new StringBuilder();
        for (String s : stops) b.append(b.isEmpty() ? "" : act(s) ? ": " : " - ").append(text(s));
        return b.toString();
    }

    private static boolean station(String s) {
        return BoardScreen.view != null && BoardScreen.view.stations().contains(s);
    }

    private static String text(String stop) {
        if (station(stop)) return stop;
        if (stop.startsWith("+")) {
            return Component.translatable("kreiat_dispatch.trip.takes", stop.substring(1)).getString();
        }
        if (stop.startsWith("*#")) {
            return Component.translatable("kreiat_dispatch.trip.act."
                    + (stop.startsWith("*#in") ? "in" : "out")).getString();
        }
        if (stop.startsWith("-@")) {
            return Component.translatable("kreiat_dispatch.trip.drops",
                    stop.substring(stop.indexOf(' ') + 1)).getString();
        }
        var m = Pattern.compile("-\\s*(\\d+)\\s+(.*)").matcher(stop);
        return m.matches() ? Component.translatable("kreiat_dispatch.trip.leaves", m.group(1), m.group(2)).getString()
                : Service.place(stop).getString();
    }

    private static boolean act(String s) {
        return !station(s) && (s.startsWith("*#") || s.startsWith("-"));
    }
}
