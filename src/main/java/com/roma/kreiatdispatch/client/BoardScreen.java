package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Queue;
import com.roma.kreiatdispatch.Service;
import com.roma.kreiatdispatch.Way.Halt;
import com.roma.kreiatdispatch.Wire;
import com.roma.kreiatdispatch.Wire.Train;
import java.util.*;
import kreiat.dispatch.core.Forecast.Bar;
import kreiat.dispatch.core.Forecast.Kind;
import kreiat.dispatch.core.Journal;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

public final class BoardScreen extends Sheet {
    static final int INK = Skin.INK, SOFT = Skin.SOFT, DIM = Skin.DIM;
    static final int RUN = 0xFF6A95F2, WAIT = 0xFFCC8E28, STAND = 0xFF7A6A5E;
    private static final int NAVY = 0xFF14203F, TICKS = 1200;
    private static final int[] HUES = {RUN, 0xFFD9B98F, 0xFF7FC97A, 0xFFE59AC4, 0xFF63C7C0, 0xFFC3A6F0};
    private static final int[] SPANS = {5, 10, 20, 30, 60};
    static Wire.View view;
    private static Component answer;
    private static long until;
    private static int span = 2, mode;
    static UUID chosen;

    BoardScreen() {
        super(Component.translatable("kreiat_dispatch.board"));
    }

    static void accept(Wire.View v) {
        view = v;
        if (!v.answer().getString().isEmpty()) {
            answer = v.answer();
            until = Util.getMillis() + 6000;
        }
    }

    static void answer(GuiGraphics graphics, Font font, int width) {
        if (answer == null || Util.getMillis() > until) return;
        var lines = font.split(answer, Math.min(360, width - 40));
        int w = 0;
        for (var l : lines) w = Math.max(w, font.width(l));
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 300);
        Skin.note(graphics, font, width / 2 - w / 2 - 8, graphics.guiHeight() / 2 - 8, w + 16, lines);
        graphics.pose().popPose();
    }

    static Train train(UUID id) {
        if (view != null) {
            for (Train t : view.trains()) {
                if (t.id().equals(id)) return t;
            }
        }
        return null;
    }

    static long now() {
        return Demo.live != null ? view.time()
                : Math.max(view.time(), Minecraft.getInstance().level == null ? 0
                    : Minecraft.getInstance().level.getGameTime());
    }

    static int margin(int width) {
        return Math.max(10, (width - 780) / 2);
    }

    static boolean busy(Train train) {
        return !train.way().isEmpty();
    }

    static void sum(Sheet sheet, GuiGraphics graphics, int mx, int my) {
        if (view == null || view.trains().isEmpty()) return;
        int q = view.queue().size(), n = view.trains().size(),
                go = (int) view.trains().stream().filter(BoardScreen::busy).count();
        sheet.status(graphics, q > 0 ? t("board.sum.queue", n, go, n - go, q)
                : t("board.sum", n, go, n - go), SOFT, mx, my);
    }

    @Override
    void build() {
        int x = out;
        tabs(1);
        for (int i = 2; i >= 0; i--) {
            int to = i, w = font.width(t("board.view." + i)) + 10;
            x -= w;
            hint(addRenderableWidget(new Skin.Tab(font, x, 26, w, t("board.view." + i), i == mode, b -> {
                mode = to;
                rows.home();
                rebuildWidgets();
            })), "board.view." + i);
            x -= 2;
        }
        task();
        if (mode == 0) return;
        int w = font.width(t("board.show", 60)) + 22, end = left + wide + 2 - Math.min(130, wide / 3);
        hint(addRenderableWidget(new Pick(end - w, bottom() + 9, w, 18, () -> t("board.show", SPANS[span]),
                () -> Arrays.stream(SPANS).mapToObj(n -> (Component) t("board.show", n)).toList(), () -> span,
                i -> span = i)), "board.span");
    }

    private void trip(Train train) {
        chosen = train.id();
        Panel.enter(new TripScreen(this, train));
    }

    @Override
    public boolean mouseScrolled(double x, double y, double h, double v) {
        if (hasControlDown() && mode > 0 || mode == 2) {
            span = Math.clamp(span - (int) Math.signum(v), 0, SPANS.length - 1);
            return true;
        }
        return super.mouseScrolled(x, y, h, v);
    }

    private final Roll rows = new Roll();

    @Override
    void body(GuiGraphics graphics, int mx, int my) {
        int b = bottom();
        if (view == null || view.trains().isEmpty()) {
            Skin.hole(graphics, in, TOP, out, b);
            if (view != null) {
                graphics.drawCenteredString(font, t("empty"), (in + out) / 2, (TOP + b) / 2 - 4, SOFT);
            }
            return;
        }
        if (train(chosen) == null) chosen = view.trains().get(0).id();
        if (mode == 0) {
            cards(graphics, b, mx, my);
        } else if (mode == 1) {
            time(graphics, b, mx, my);
        } else {
            graph(graphics, b, mx, my);
        }
    }

    private void cards(GuiGraphics graphics, int b, int mx, int my) {
        Skin.hole(graphics, in, TOP, out, b);
        int y = rows.open(graphics, in, TOP, out, b), pic = Math.min(180, (out - in) * 30 / 100), x = in + pic + 26,
                key = 74, end = out - 10, deep = 94;
        if (fresh) {
            fresh = false;
            rows.show(9999, 9999);
        }
        for (Train train : view.trains()) {
            if (at(mx, my, in, y, out, y + deep)) graphics.fill(in, y, out, y + deep, 0x10F8F8EC);
            zone(in, y, out, y + deep, () -> trip(train));
            note(graphics, in + 8, y + 8, pic + 6, Component.literal(train.name()), INK, mx, my);
            Picture.draw(graphics, train.id(), in + 8, y + 21, pic, 36, false);
            fuel(graphics, in + 8, y + 68, Math.min(pic, 150), train.tank());
            note(graphics, x, y + 8, end - key - 8 - x, train.state(), train.stuck() ? Skin.WARN : INK, mx, my);
            plank(graphics, end - key, y + 5, key, 18, t("open"), mx, my, () -> trip(train));
            if (!train.way().isEmpty()) {
                way(graphics, x + 10, y + 36, end - x - 16, train.way(), mx, my);
            } else if (train.cargo()) {
                note(graphics, x, y + 22, end - key - 8 - x, t("trip.cargo"), DIM, mx, my);
            }
            if (train.tank() >= 0 && train.tank() < 15) {
                note(graphics, x, y + 76, end - x, t("board.thirsty"), Skin.WARN, mx, my);
            } else if (train.late() > 2 * TICKS) {
                note(graphics, x, y + 76, end - x, t("map.late", train.late() / TICKS), Skin.WARN, mx, my);
            }
            graphics.fill(in, y + deep, out, y + deep + 1, PLUM);
            y += deep + 1;
        }
        for (Queue.Row row : view.queue()) {
            note(graphics, in + 8, y + 12, pic + 6, t("queue"), INK, mx, my);
            note(graphics, in + 8, y + 25, pic + 6, row.why(), DIM, mx, my);
            way(graphics, x + 10, y + 7, end - x - 40, row.way(), -1, mx, my);
            plank(graphics, end - 18, y + 5, 18, 18, Component.literal("x"), mx, my,
                    () -> Panel.send(new Wire.Order(row.id(), "unqueue", List.of(), 0)));
            if (at(mx, my, end - 18, y + 5, end, y + 23)) tip = List.of(t("queue.drop"));
            graphics.fill(in, y + 50, out, y + 51, PLUM);
            y += 51;
        }
        rows.close(graphics, y);
        sum(this, graphics, mx, my);
    }

    static void queued() {
        mode = 0;
        fresh = true;
    }

    private static boolean fresh;

    private int c0, zero;

    private double at(long time) {
        return zero + (time - now()) * scale();
    }

    private double scale() {
        return (out - zero) / (SPANS[span] * (double) TICKS);
    }

    private void axis(GuiGraphics graphics, int y0, int y1) {
        int step = SPANS[span] <= 5 ? 1 : SPANS[span] <= 10 ? 2 : SPANS[span] <= 20 ? 5 : SPANS[span] <= 30 ? 10
                : 15, last = zero + font.width(t("board.now")) / 2 + 8;
        for (int m = step; m <= SPANS[span]; m += step) {
            int x = (int) Math.round(at(now() + (long) m * TICKS));
            Component text = t("halt.in", m);
            int w = font.width(text), a = x - w / 2;
            if (x < out - 1) graphics.fill(x, y0, x + 1, y1, LINE);
            if (a <= last || a + w > out + 6) continue;
            note(graphics, a, y0 - 12, text, SOFT);
            last = a + w + 6;
        }

        graphics.fill(c0, y0, zero, y1, 0x38000000);
    }

    private void line(GuiGraphics graphics, int y0, int y1) {
        Component text = t("board.now");
        int w = font.width(text) + 8, x = Math.max(c0, zero - w / 2);
        graphics.fill(zero - 1, y0 - 2, zero + 1, y1, INK);
        graphics.fill(x, y0 - 14, x + w, y0 - 2, INK);
        note(graphics, x + 4, y0 - 12, text, Skin.TITLE);
    }

    static List<Bar> bars(Train t) {
        List<Bar> r = new ArrayList<>(t.past());
        for (Bar bar : t.ahead()) {
            Bar was = r.isEmpty() ? null : r.get(r.size() - 1);
            if (was != null && was.end() >= view.time() && bar.start() <= was.end() + 200) {
                if (was.kind() == bar.kind() && was.from().equals(bar.from()) && was.to().equals(bar.to())) {
                    r.set(r.size() - 1, new Bar(bar.train(), bar.kind(), bar.from(), bar.to(), was.start(), bar.end(),
                            bar.why(), bar.other(), Math.max(was.length(), bar.length())));
                    continue;
                }
                if (bar.start() < was.end()) {
                    bar = new Bar(bar.train(), bar.kind(), bar.from(), bar.to(), was.end(),
                            Math.max(was.end(), bar.end()), bar.why(), bar.other(), bar.length());
                }
            }
            r.add(bar);
        }
        return r;
    }

    private record Bit(Bar bar, String to, long end, double length, boolean last, Halt job) {}

    private static List<Bit> bits(Train train) {
        List<Bit> r = new ArrayList<>();
        List<Bar> l = bars(train);
        List<Halt> way = train.way();
        int job = next(way);
        long now = now();
        for (int i = 0; i < l.size();) {
            Bar bar = l.get(i);
            int z = i;
            double far = bar.length();
            if (bar.kind() == Kind.RUN) {
                while (z + 1 < l.size() && l.get(z + 1).kind() == Kind.RUN) far += l.get(++z).length();
            }
            Halt halt = null;
            if (bar.kind() == Kind.STAND && bar.end() > now) {
                for (int k = job; k < way.size() && halt == null; k++) {
                    if (way.get(k).place().equals(bar.from())) {
                        halt = way.get(k);
                        job = k + 1;
                    }
                }
            }

            r.add(new Bit(bar, l.get(z).to(), l.get(z).end(), far, bar.kind() == Kind.RUN
                    && (z + 1 >= l.size() || l.get(z + 1).kind() == Kind.STAND || l.get(z + 1).kind() == Kind.FREE),
                        halt));
            i = z + 1;
        }
        return r;
    }

    static String shorter(String place) {
        return Service.brief(place).getString();
    }

    private static List<Component> about(Train train, Bit bit) {
        List<Component> r = new ArrayList<>();
        Bar b = bit.bar;
        long now = now();
        r.add(Component.literal(train.name()));
        switch(b.kind()) {
            case RUN ->
                r.add(t("board.tip.run", Service.place(b.from()), Service.place(bit.to)));
            case STAND ->
                {
                    r.add(t("board.tip.stand", Service.place(b.from())));
                    if (bit.job != null) r.add(bit.job.what());
                }
            case FREE ->
                r.add(idle(train));
            case WAIT ->
                {
                    String why = "reason." + b.why().name().toLowerCase(Locale.ROOT);
                    boolean who = b.other() != null && !b.other().isEmpty();
                    r.add(t("board.tip.wait", Service.place(b.from())));
                    if (b.why() != Journal.Why.NONE) r.add(who ? t(why + ".by", b.other()) : t(why));
                }
        }
        r.add((bit.end <= now ? t("board.was", time(now - bit.end)) : b.start() > now
                ? t("board.from", time(b.start() - now), time(bit.end - b.start()))
                : t("board.till", time(bit.end - now))).copy().withStyle(ChatFormatting.GRAY));
        return r;
    }

    static String time(long ticks) {
        long s = Math.max(0, ticks) / 20;
        return String.format("%d:%02d", s / 60, s % 60);
    }

    private void time(GuiGraphics graphics, int b, int mx, int my) {
        c0 = in + Math.min(158, (out - in) * 30 / 100);
        zero = c0 + (out - c0) / 6;
        int y0 = TOP + 14, deep = 86;
        Skin.hole(graphics, in, y0, out, b);
        axis(graphics, y0, b);
        int y = rows.open(graphics, in, y0, out, b), shown = c0 - in - 14;
        for (Train train : view.trains()) {
            boolean own = train.id().equals(chosen), over = at(mx, my, in, y, c0, y + deep);
            if (own || over) graphics.fill(in, y, c0 - 1, y + deep, own ? 0x28F8F8EC : 0x14F8F8EC);
            if (own) graphics.fill(in, y, in + 2, y + deep, INK);
            graphics.fill(in, y + deep, out, y + deep + 1, PLUM);
            note(graphics, in + 8, y + 6, shown, Component.literal(train.name()), INK, mx, my);
            Picture.draw(graphics, train.id(), in + 8, y + 18, shown, 28, false);
            fuel(graphics, in + 8, y + 54, shown, train.tank());
            zone(in, y, c0, y + deep, () -> {
                if (own) {
                    trip(train);
                } else {
                    chosen = train.id();
                }
            });
            if (over && tip == null) {
                tip = List.of(Component.literal(train.name()), train.state(),
                        t("hint.board.name").copy().withStyle(ChatFormatting.DARK_GRAY));
            }
            int busy = 0;
            List<Bit> l = bits(train);
            for (Bit bit : l) {
                int a = (int) Math.max(c0, Math.round(at(bit.bar.start()))),
                        z = (int) Math.min(out, Math.round(at(bit.end))), top = y + 30;
                if (z < c0 || a >= out) continue;
                z = Math.max(z, a + 2);
                Kind k = bit.bar.kind();
                if (k == Kind.FREE) {
                    a = Math.max(a, zero);
                    Component text = idle(train);
                    if (z - a > font.width(text) + 14) {
                        note(graphics, a + 8, top + 6, text, DIM);
                        a += font.width(text) + 14;
                    }
                    if (z > a) graphics.fill(a, top + 9, z, top + 11, PLUM);
                    if (at(mx, my, a, top - 2, z + 1, top + 22)) tip = about(train, bit);
                    continue;
                }
                Skin.bar(graphics, a + 1, k == Kind.WAIT ? top + 5 : top, z, k == Kind.WAIT ? top + 15
                        : top + 20, k == Kind.RUN ? RUN : k == Kind.WAIT ? WAIT : STAND);
                if (k == Kind.RUN && z - a > 14) {
                    arrow(graphics, (a + z) / 2, top + 10);
                } else if (k == Kind.STAND) job(graphics, bit, a, z, top);
                if (at(mx, my, a, top - 2, z + 1, top + 22)) tip = about(train, bit);
            }

            graphics.fill(c0, y + 30, zero - 1, y + 50, 0x50402A26);
            for (Bit bit : l) {
                if (bit.last && bit.end > now()) {
                    int x = (int) at(bit.end), m = (int) Math.round((bit.end - now()) / 1200.0);
                    String s = shorter(bit.to);
                    Component text = m < 1 ? t("halt.now") : t("board.span", m);
                    int w = Math.max(font.width(s), font.width(text)),
                            mid = Math.clamp(x, c0 + w / 2 + 2, Math.max(c0 + w / 2 + 2, out - w / 2 - 3));

                    if (mid - w / 2 < zero + 4) mid = zero + 4 + w / 2;
                    if (x >= out || mid - w / 2 < busy) continue;
                    busy = mid + w / 2 + 6;
                    graphics.fill(x, y + 50, x + 1, y + 55, SOFT);
                    note(graphics, mid - font.width(s) / 2, y + 57, s, INK);
                    note(graphics, mid - font.width(text) / 2, y + 68, text, SOFT);
                }
            }
            note(graphics, zero + 6, y + 10, out - zero - 14, train.state(), train.stuck() ? Skin.WARN : INK, mx, my);
            y += deep + 1;
        }
        rows.close(graphics, y);
        graphics.fill(c0 - 1, y0, c0, b, PLUM);
        line(graphics, y0, b);
        legend(graphics, b);
    }

    private static Component idle(Train train) {
        List<Halt> w = train.way();
        return w.isEmpty() || !w.get(w.size() - 1).place().isEmpty() ? t("board.free") : t("board.depot");
    }

    private static void arrow(GuiGraphics graphics, int m, int y) {
        graphics.fill(m - 6, y - 1, m + 5, y + 1, NAVY);
        for (int v = 0; v < 5; v++) {
            graphics.fill(m + v - 1, y - 5 + v, m + v + 1, y - 4 + v, NAVY);
            graphics.fill(m + v - 1, y + 4 - v, m + v + 1, y + 5 - v, NAVY);
        }
    }

    private void job(GuiGraphics graphics, Bit bit, int a, int z, int y) {
        if (bit.job == null) return;
        if (bit.job.load() != 0 && !bit.job.icon().isEmpty()) {
            if (z - a < 20) return;
            boolean sign = z - a > 30;
            int m = (a + z) / 2;
            graphics.renderItem(bit.job.icon(), sign ? m - 4 : m - 8, y + 2);
            if (sign) note(graphics, m - 13, y + 6, bit.job.load() > 0 ? "+" : "-", INK);
        } else {
            String s = bit.job.what().getString();
            if (font.width(s) + 10 < z - a) note(graphics, a + 6, y + 6, s, INK);
        }
    }

    private void legend(GuiGraphics graphics, int b) {
        int x = in + 4, end = in + foot() - font.width(t("board.show", 60)) - 34;
        for (Kind kind : new Kind[] {Kind.RUN, Kind.WAIT, Kind.STAND}) {
            String key = "board." + kind.name().toLowerCase(Locale.ROOT);
            int w = 18 + font.width(t(key));
            if (x + w > end) return;
            Skin.bar(graphics, x, b + 13, x + 14, b + 22, kind == Kind.RUN ? RUN : kind == Kind.WAIT ? WAIT : STAND);
            note(graphics, x + 18, b + 14, t(key), SOFT);
            hint(x, b + 11, x + w, b + 24, t("hint." + key));
            x += w + 12;
        }
    }

    private List<String> places() {
        Set<String> use = new LinkedHashSet<>();
        long from = now() - (long) ((zero - c0) / scale()), to = now() + (long) SPANS[span] * TICKS;
        Map<UUID, List<Bit>> all = new LinkedHashMap<>();
        for (Train t : view.trains()) {
            all.put(t.id(), bits(t).stream().filter(q -> q.end >= from && q.bar.start() <= to).toList());
        }
        for (List<Bit> l : all.values()) {
            for (Bit bit : l) {
                use.add(bit.bar.from());
                use.add(bit.to);
            }
        }
        List<String> r = new ArrayList<>();
        Map<String, Double> main = along(bars(train(chosen)));
        main.keySet().stream().filter(use::contains).forEach(r::add);

        for (boolean more = true; more;) {
            more = false;
            for (List<Bit> l : all.values()) {
                for (Bit bit : l) {
                    String a = bit.bar.from(), z = bit.to;
                    if (r.isEmpty()) r.add(a);
                    boolean ka = r.contains(a), kz = r.contains(z);
                    if (ka == kz) continue;
                    int i = r.indexOf(ka ? a : z);
                    r.add(i == 0 && r.size() > 1 ? 0 : i + 1, ka ? z : a);
                    more = true;
                }
            }
        }
        for (String s : use) {
            if (!r.contains(s)) r.add(s);
        }
        return r;
    }

    private static Map<String, Double> along(List<Bar> bars) {
        Map<String, Double> best = new LinkedHashMap<>(), r = new LinkedHashMap<>();
        double at = 0;
        for (Bar bar : bars) {
            if (bar.kind() != Kind.RUN) {
                if (bar.kind() == Kind.STAND && r.size() > 1) {
                    if (r.size() > best.size()) best = r;
                    r = new LinkedHashMap<>();
                    r.put(bar.from(), 0.0);
                    at = 0;
                } else {
                    r.putIfAbsent(bar.from(), at);
                }
                continue;
            }
            r.putIfAbsent(bar.from(), at);
            at += Math.max(1, bar.length());
            r.putIfAbsent(bar.to(), at);
        }
        return r.size() > best.size() ? r : best;
    }

    private static boolean station(String s) {
        return view.stations().contains(s);
    }

    private static int hue(int i) {
        return HUES[i % HUES.length];
    }

    private void graph(GuiGraphics graphics, int b, int mx, int my) {
        int y0 = TOP + 14;
        c0 = in + Math.min(112, (out - in) * 24 / 100);
        zero = c0 + Math.max(76, (out - c0) / 6);
        List<String> rows = places();
        Skin.hole(graphics, in, y0, out, b);
        axis(graphics, y0, b);
        graphics.fill(c0 - 1, y0, c0, b, PLUM);
        int n = rows.size(), top = y0 + 26, foot = b - 26;
        Map<String, Integer> py = new HashMap<>();
        for (int i = 0; i < n; i++) {
            py.put(rows.get(i), n < 2 ? (top + foot) / 2 : top + (foot - top) * i / (n - 1));
        }

        int last = -99, sx = c0 - 14;
        if (n > 1) graphics.fill(sx - 1, top, sx + 2, foot, Skin.SHINE);
        for (int pass = 0; pass < 2; pass++) {
            for (String s : rows) {
                if (station(s) == (pass == 0)) {
                    int y = py.get(s), q = station(s) ? 5 : 3;
                    for (int x = c0; x < out; x += 6) {
                        graphics.fill(x, y, Math.min(out, x + 3), y + 1, 0xFF8A6257);
                    }
                    graphics.fill(sx - q, y - q, sx + q + 1, y + q + 1, 0xFF1C0F10);
                    graphics.fill(sx - q + 1, y - q + 1, sx + q, y + q, station(s) ? INK : SOFT);
                    boolean free = pass == 0
                            || rows.stream().noneMatch(o -> station(o) && Math.abs(py.get(o) - y) < 10);
                    if (free) {
                        note(graphics, in + 7, y - 4, sx - q - in - 10, Component.literal(shorter(s)), station(s) ? INK
                                : DIM, mx, my);
                    }
                    if (at(mx, my, in, y - 6, c0, y + 7)) {
                        tip = new ArrayList<>(List.of(Service.place(s)));
                        tip.addAll(MapScreen.inside(s));
                    }
                    if (station(s)) {
                        zone(in, y - 6, c0, y + 7, () -> {
                            StockScreen.show(s);
                            tab(3);
                        });
                    }
                }
            }
        }
        List<Train> trains = view.trains();
        List<List<Bit>> all = trains.stream().map(BoardScreen::bits).toList();
        clip(graphics, c0, y0, out, b);
        MapScreen.Pen pen = new MapScreen.Pen(graphics);
        for (int pass = 0; pass < 2; pass++) {
            for (int k = trains.size() - 1; k >= 0; k--) {
                boolean own = trains.get(k).id().equals(chosen);
                for (Bit bit : all.get(k)) {
                    double xa = at(bit.bar.start()), xz = at(bit.end), ya = py.getOrDefault(bit.bar.from(), -99),
                            yz = py.getOrDefault(bit.to, -99);
                    if (xz < c0 || xa > out || ya < 0 || yz < 0) continue;
                    boolean idle = bit.bar.kind() == Kind.FREE;
                    pen.line(xa, ya, xz, yz, idle ? pass == 0 ? 3.5 : 1.5 : pass == 0 ? own ? 7 : 5.5 : own ? 4
                            : 3, pass == 0 ? 0xFF2A1718 : bit.bar.kind() == Kind.WAIT ? WAIT : hue(k));
                    if (pass == 1 && near(mx, my, xa, ya, xz, yz) && at(mx, my, c0, y0, out, b)) {
                        tip = about(trains.get(k), bit);
                    }
                }
            }
        }

        for (int k = 0; k < trains.size(); k++) {
            for (Bit bit : all.get(k)) {
                if (bit.bar.kind() == Kind.RUN && bit.end > now()) {
                    double xa = at(bit.bar.start()), xz = at(bit.end), ya = py.getOrDefault(bit.bar.from(), -99),
                            yz = py.getOrDefault(bit.to, -99), a = Math.max(zero + 10, xa),
                            m = (a + Math.min(xz, out)) / 2;
                    double l = Math.hypot(xz - xa, yz - ya);
                    if (xz - a < 14 || l < 20 || ya < 0 || yz < 0 || m > out - 8) continue;
                    double y = ya + (yz - ya) * (m - xa) / (xz - xa), ux = (xz - xa) / l, uy = (yz - ya) / l;
                    pen.quad(m + ux * 9, y + uy * 9, m - ux * 6 - uy * 7, y - uy * 6 + ux * 7, m - ux * 2, y - uy * 2,
                            m - ux * 6 + uy * 7, y - uy * 6 - ux * 7, 0xFF2A1718);
                    pen.quad(m + ux * 7, y + uy * 7, m - ux * 4 - uy * 5, y - uy * 4 + ux * 5, m - ux * 1, y - uy * 1,
                            m - ux * 4 + uy * 5, y - uy * 4 - ux * 5, hue(k));
                }
            }
        }
        pen.done();
        List<int[]> used = new ArrayList<>();

        for (int k = 0; k < trains.size(); k++) {
            for (Bit bit : all.get(k)) {
                if (bit.bar.kind() == Kind.STAND && bit.job != null && bit.end > now() && bit.job.load() != 0) {
                    int a = (int) Math.max(zero + 4, at(bit.bar.start())), z = (int) Math.min(out, at(bit.end)),
                            y = py.getOrDefault(bit.bar.from(), -99), iw = bit.job.icon().isEmpty() ? 0 : 17;
                    Component text = t("board." + (bit.job.load() > 0 ? "loads" : "unloads"));
                    boolean say = iw + font.width(text) <= z - a + 24, down = y - y0 < 24
                            || taken(used, a, y - 21, a + 17);
                    int w = iw + (say ? font.width(text) : 0),
                            x = Math.clamp((a + z - w) / 2, zero + 4, Math.max(zero + 4, out - w - 2));
                    if (y < 0 || z - a < 8 || taken(used, x, down ? y + 4 : y - 21, x + w)) continue;
                    used.add(new int[] {x, down ? y + 4 : y - 21, x + w, down ? y + 21 : y - 4});
                    if (iw > 0) graphics.renderItem(bit.job.icon(), x, down ? y + 4 : y - 20);
                    if (say) note(graphics, x + iw, down ? y + 9 : y - 14, text, SOFT);
                }
            }
        }

        for (int k = 0; k < trains.size(); k++) {
            for (Bit bit : all.get(k)) {
                if (bit.bar.kind() == Kind.WAIT && bit.end > now() && bit.bar.other() != null
                        && !bit.bar.other().isEmpty()) {
                    int x = (int) ((Math.max(zero, at(bit.bar.start())) + at(bit.end)) / 2),
                            y = py.getOrDefault(bit.bar.from(), -99);
                    Component text = t("board.meet");
                    if (x > out - 8 || y < 0) continue;
                    graphics.renderOutline(x - 7, y - 7, 15, 15, INK);
                    int w = font.width(text), sx1 = x + 12 + w > out ? x - 12 - w : x + 12;
                    if (!taken(used, sx1, y - 16, sx1 + w)) {
                        note(graphics, sx1, y - 13, text, INK);
                        used.add(new int[] {sx1, y - 16, sx1 + w, y - 2});
                    }
                }
            }
        }
        unclip(graphics);
        line(graphics, y0, b);
        faces(graphics, trains, all, py, y0, b, mx, my);
        note(graphics, in + 4, b + 14, foot() - font.width(t("board.show", 60)) - 34, t("board.how"), SOFT, mx, my);
    }

    private static boolean taken(List<int[]> l, int x0, int y0, int x1) {
        for (int[] q : l) {
            if (x0 < q[2] + 3 && x1 > q[0] - 3 && y0 < q[3] && y0 + 17 > q[1]) return true;
        }
        return false;
    }

    private void faces(GuiGraphics graphics, List<Train> trains, List<List<Bit>> all, Map<String, Integer> py, int y0,
            int b, int mx, int my) {
        record Face(int k, int y) {}
        List<Face> l = new ArrayList<>();
        for (int k = 0; k < trains.size(); k++) {
            int y = -99;
            for (Bit bit : all.get(k)) {
                if (bit.bar.start() <= now() && (bit.end > now() || bit == all.get(k).get(all.get(k).size() - 1))) {
                    Integer a = py.get(bit.bar.from()), z = py.get(bit.to);
                    if (a != null && z != null) {
                        y = (int) (a
                                + (z - a) * Math.clamp((now() - bit.bar.start()) / (double) Math.max(1,
                                    bit.end - bit.bar.start()), 0, 1));
                    }
                }
            }
            if (y > 0) l.add(new Face(k, y));
        }
        l.sort(Comparator.comparingInt(Face::y));
        int[] at = new int[l.size()];
        for (int i = 0; i < at.length; i++) {
            at[i] = Math.max(i == 0 ? y0 + 2 : at[i - 1] + 29, l.get(i).y - 13);
        }
        for (int i = at.length - 1, most = b - 29; i >= 0; i--, most = at[i + 1] - 29) {
            at[i] = Math.min(at[i], most);
        }
        for (int i = 0; i < at.length; i++) {
            Train train = trains.get(l.get(i).k);
            int c = hue(l.get(i).k), w = Math.min(zero - c0 - 9, 70), x = zero - w - 7, y = at[i], dot = l.get(i).y;
            boolean own = train.id().equals(chosen);
            graphics.fill(x - 1, y - 1, x + w + 1, y + 27, own ? INK : 0xFF000000);
            graphics.fill(x, y, x + w, y + 26, PLUM);
            graphics.fill(x, y + 24, x + w, y + 26, c);
            Picture.car(graphics, train.id(), x + 2, y + 1, w - 4, 13, false, 0);
            String s = cut(train.name(), w - 4);
            note(graphics, x + (w - font.width(s)) / 2, y + 15, s, INK);
            graphics.fill(zero - 4, dot - 4, zero + 4, dot + 4, 0xFF000000);
            graphics.fill(zero - 3, dot - 3, zero + 3, dot + 3, c);
            zone(x, y, x + w, y + 26, () -> {
                if (own) {
                    trip(train);
                } else {
                    chosen = train.id();
                }
            });
            if (at(mx, my, x, y, x + w, y + 26)) {
                tip = List.of(Component.literal(train.name()), train.state(),
                        t("hint.board.name").copy().withStyle(ChatFormatting.DARK_GRAY));
            }
        }
    }

    private static boolean near(double x, double y, double xa, double ya, double xb, double yb) {
        double dx = xb - xa, dy = yb - ya,
                k = Math.clamp(((x - xa) * dx + (y - ya) * dy) / Math.max(1e-6, dx * dx + dy * dy), 0, 1);
        return Math.hypot(xa + dx * k - x, ya + dy * k - y) < 5;
    }
}
