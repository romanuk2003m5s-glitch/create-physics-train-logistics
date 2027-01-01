package com.roma.kreiatdispatch;

import com.roma.kreiatdispatch.DispatchData.TrainRec;
import dev.ryanhcode.sable.Sable;
import java.util.*;
import java.util.function.DoubleUnaryOperator;
import kreiat.dispatch.core.Forecast.*;
import kreiat.dispatch.core.Supply;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * What to write on the board.
 */
final class Slate {
    static final int AMBER = 0xF7CB6C, WHITE = 0xF1EAD6, GREEN = 0x7FD48A, RED = 0xEE6A50, BLUE = 0x7DB7E8,
            DIM = 0x8D8A80, ALIEN = 0x6C6A64, OWN = 0xB08D57;
    private static final int RAIL = 0xB9B4A4, GRID = 0x5E5E60, HOLD = 0xF09A3E, EMPTY = 0x454547;
    private static final int[] HUES = {BLUE, 0xEBD3A0, GREEN, 0xE59AC4, 0x7FD6CF, 0xC3A6F0};
    private static final double REACH = 96;
    private static final String K = "kreiat_dispatch.flap.";
    private static final int MINUTE = 1200, LINE = 16;

    static List<Ink> draw(Level level, BlockPos pos, FlapEntity.Mode mode, GlobalPos link, int w, int h) {
        DispatchData d = Service.data();
        if (d == null) return List.of();
        List<Ink> r = new ArrayList<>();
        UUID desk = Post.owner(d, link);
        if (desk == null) {
            r.add(Ink.text(DIM, w / 2, Math.max(0, (h + 8) / LINE - 1) / 2 * LINE + 1, 1, w - 2,
                    K + (w < 60 ? "free.short" : "free")));
            return r;
        }
        switch(mode) {
            case TIMES ->
                times(d, desk, r, station(level, pos), w, h);
            case PLACE ->
                place(d, desk, r, station(level, pos), w, h);
            case STOCK ->
                stock(d, desk, r, station(level, pos), w, h);
            case TRAINS ->
                trains(d, desk, r, w, h);
            case SCHEME ->
                scheme(d, desk, r, level.dimension().location().toString(), w, h);
            case GRAPH ->
                graph(d, desk, r, level.dimension().location().toString(), w, h);
        }
        return List.copyOf(r);
    }

    static String station(Level level, BlockPos pos) {
        List<String> n = Service.near(real(level, pos), REACH);
        return n.isEmpty() ? null : n.get(0);
    }

    static Vec3 real(Level level, BlockPos pos) {
        Vec3 v = Vec3.atCenterOf(pos);
        var sub = Sable.HELPER.getContaining(level, pos);
        return sub == null ? v : sub.logicalPose().transformPosition(v);
    }

    private static final long NONE = Long.MIN_VALUE;

    private record Row(String train, String to, long at, boolean ours) {}

    private static List<Row> rows(DispatchData data, UUID desk, String station) {
        TrackMap map = Control.map();
        Result result = Board.last();
        String place = station == null || map == null ? null : map.place(station);
        long now = Service.time();
        List<Row> r = new ArrayList<>();
        for (TrainRec t : data.trains.values()) {
            if (t.run == null || t.run.stops.isEmpty()) continue;

            boolean ours = t.owner.equals(desk);
            String id = t.train.toString(), next = t.run.stops.get(Math.min(t.run.stop, t.run.stops.size() - 1));
            if (place == null) {
                if (!ours) {
                    r.add(new Row(t.name, t.ownerName, NONE, false));
                    continue;
                }
                long at = Board.arrival(t);
                if (t.run.arrivedAt >= 0) {
                    r.add(new Row(t.name, next, -1, true));
                } else {
                    r.add(new Row(t.name, next, at < 0 ? -1 : at, true));
                }
                continue;
            }
            boolean here = t.run.arrivedAt >= 0 && place.equals(map.place(next)), said = false;
            if (result != null) {
                for (Bar bar : result.bars()) {
                    if (bar.train().equals(id) && bar.kind() == Kind.RUN && bar.start() >= now - 20
                            && place.equals(bar.from())) {
                        String to = to(result, id, bar.start());
                        if (to == null || to.equals(place)) continue;
                        r.add(new Row(t.name, ours ? to : t.ownerName, Math.max(now, bar.start()), ours));
                        said = true;
                    }
                }
            }
            if (here && !said) {
                r.add(new Row(t.name, ours ? t.run.stops.get((t.run.stop + 1) % t.run.stops.size())
                        : t.ownerName, -1, ours));
            }
        }
        r.sort(Comparator.comparing((Row row) -> row.at == NONE).thenComparingLong(Row::at));
        return r;
    }

    private static String to(Result result, String train, long after) {
        Arrival best = null;
        for (Arrival arrival : result.arrivals()) {
            if (arrival.train().equals(train) && arrival.at() > after && (best == null || arrival.at() < best.at())) {
                best = arrival;
            }
        }
        return best == null ? null : best.place();
    }

    private static long minutes(long at) {
        return Math.max(1, Math.round((at - Service.time()) / (double) MINUTE));
    }

    private static void when(List<Ink> r, long at, int x, int y, int align, int most, boolean brief) {
        if (at < 0) {
            r.add(Ink.text(RED, x, y, align, most, K + (brief ? "stand.short" : "stand")));
        } else {
            long m = minutes(at);
            r.add(Ink.text(m <= 2 ? GREEN
                    : WHITE, x, y, align, most, K + (brief ? "min.short" : "min"), Long.toString(m)));
        }
    }

    private static void times(DispatchData data, UUID desk, List<Ink> r, String station, int w, int h) {
        boolean small = w < 120;
        int y = 1, two = w * 3 / 8;
        if (h >= 40) {
            r.add(station == null ? Ink.text(AMBER, 4, y, 0, w - 40, K + "trains")
                    : Ink.text(AMBER, 4, y, 0, small ? w - 40 : two - 6, station));
            r.add(Ink.text(WHITE, w - 4, y, 2, 40, Ink.CLOCK));
            if (w >= 180 && station != null) r.add(Ink.text(DIM, w / 2, y, 1, w / 3, K + "mode.times"));
            y += LINE;
        }
        for (Row row : rows(data, desk, station)) {
            if (y + 8 > h) break;
            if (!small) r.add(Ink.text(row.ours ? WHITE : ALIEN, 4, y, 0, two - 8, row.train));
            r.add(Ink.text(row.ours ? AMBER : ALIEN, small ? 4 : two, y, 0, small ? w - 28
                    : w - two - 42, Service.near(row.to)));
            if (row.at != NONE) when(r, row.at, w - 4, y, 2, 40, small);
            y += LINE;
        }
    }

    private static void place(DispatchData data, UUID desk, List<Ink> r, String station, int w, int h) {
        if (station == null) {
            r.add(Ink.text(DIM, w / 2, (h + 8) / LINE / 2 * LINE + 1, 1, w - 4, K + "far"));
            return;
        }
        List<Row> l = rows(data, desk, station).stream().filter(Row::ours).toList();
        Row row = l.isEmpty() ? null : l.get(0);
        if (w < 40) {
            if (row != null) {
                when(r, row.at, w / 2, h <= 24 ? 8 : (h + 8) / LINE / 2 * LINE + 1 - LINE, 1, w - 2, true);
            }
            return;
        }
        int y = ((h + 8) / LINE - 2) / 2 * LINE + 1, next = y + (h <= 24 ? LINE - 3 : LINE);
        r.add(Ink.text(AMBER, row == null || w < 70 ? w / 2 : 4, y, row == null || w < 70 ? 1 : 0, row == null || w < 70
                ? w - 4 : w - 44, station));
        if (row == null) return;
        if (w < 70) {
            when(r, row.at, w / 2, next, 1, w - 2, false);
            return;
        }
        when(r, row.at, w - 4, y, 2, 40, false);
        r.add(Ink.text(WHITE, w / 2, next, 1, w - 6, Service.near(row.to)));
    }

    private static void trains(DispatchData data, UUID desk, List<Ink> r, int w, int h) {
        List<TrainRec> l = data.trains.values().stream().filter(t -> t.owner.equals(desk)).toList();
        boolean title = h >= 80, small = w < 90;
        int y = 1, tall = 2 * LINE, fit = Math.max(1, (h + 8 - (title ? LINE : 0)) / tall),
                pages = Math.max(1, (l.size() + fit - 1) / fit), page = (int) (Service.time() / 160 % pages);
        if (title) {
            r.add(Ink.text(AMBER, 4, y, 0, w - 44, K + "mode.trains"));
            r.add(pages > 1 ? Ink.text(DIM, w - 4, y, 2, 40, page + 1 + "/" + pages)
                    : Ink.text(WHITE, w - 4, y, 2, 40, Ink.CLOCK));
            y += LINE;
        }
        if (l.isEmpty()) r.add(Ink.text(DIM, w / 2, y, 1, w - 4, K + "none"));
        for (TrainRec t : l.subList(page * fit, Math.min(l.size(), (page + 1) * fit))) {
            long at = Board.arrival(t), now = Service.time();
            boolean flip = t.run != null && Flip.active(t), here = flip
                    || t.run != null && t.run.arrivedAt >= 0, waits = t.run != null && !here && t.legs.isEmpty();
            String key = "free", place = "";
            int hue = DIM;
            if (t.run != null) {
                Way.Halt halt = Way.of(data, t).stream().filter(q -> !q.done()).findFirst().orElse(null);
                place = t.run.stops.get(Math.min(t.run.stop, t.run.stops.size() - 1));
                if (flip && halt != null) place = halt.place();
                key = !t.trouble.isEmpty() ? "stuck" : flip ? "flip" : waits ? "waits" : !here ? "runs"
                        : halt == null || halt.load() == 0 ? "stands" : halt.load() > 0 ? "loads" : "unloads";
                hue = key.equals("stuck") ? RED : waits ? HOLD : here ? GREEN : AMBER;
            }
            boolean time = t.run != null && !here && at > now;
            r.add(Ink.text(WHITE, 4, y, 0, w - (time ? 46 : 8), t.name));
            if (time) when(r, at, w - 4, y, 2, 40, small);
            r.add(Ink.text(hue, 4, y + LINE, 0, w - 8, small && !place.isEmpty() ? new String[] {place}
                    : new String[] {K + "now." + key, place}));
            if (time && !waits) {
                Bar bar = Board.past(t.train, now)
                        .stream()
                        .filter(q -> q.end() >= now && q.kind() == Kind.RUN)
                        .reduce((p, q) -> q)
                        .orElse(null);
                double part = bar == null ? 0 : (now - bar.start()) / (double) Math.max(1, at - bar.start());
                gauge(r, y + LINE + 10, w, Math.round(part * 10) / 10.0, BLUE);
            }
            y += tall;
        }
    }

    private static void gauge(List<Ink> r, int y, int w, double part, int c) {
        int x = 4 + (int) Math.round((w - 9) * Math.clamp(part, 0, 1));
        r.add(Ink.line(Ink.BOX, EMPTY, 4, y, w - 5, y + 1));
        if (x > 4) r.add(Ink.line(Ink.BOX, c, 4, y, x, y + 1));
    }

    private record Pile(String good, long have, long want) {

        double part() {
            return Math.min(1, have / (double) want);
        }
    }

    private static void stock(DispatchData data, UUID desk, List<Ink> r, String station, int w, int h) {
        Map<String, Pile> all = new LinkedHashMap<>(), here = new LinkedHashMap<>();
        for (DispatchData.ShelfRec shelfRec : data.shelves) {
            if (!shelfRec.fuel && shelfRec.shelf.role == Supply.Role.STORE && shelfRec.plans()
                    && shelfRec.shelf.target > 0 && shelfRec.shelf.owner.equals(desk.toString())) {
                for (Map<String, Pile> m : shelfRec.shelf.place.equals(station) ? List.of(all, here) : List.of(all)) {
                    m.merge(shelfRec.shelf.good,
                            new Pile(shelfRec.shelf.good, shelfRec.shelf.have, shelfRec.shelf.target),
                            (a, b) -> new Pile(a.good, a.have + b.have, a.want + b.want));
                }
            }
        }
        boolean local = !here.isEmpty();

        List<Pile> l = (local ? here : all).values().stream().sorted(Comparator.comparingDouble(Pile::part)).toList();
        int y = 1, fit = Math.max(1, (h - 9) / LINE + (h >= 40 ? 0 : 1)),
                pages = Math.max(1, (l.size() + fit - 1) / fit), page = (int) (Service.time() / 120 % pages);
        if (h >= 40) {
            r.add(Ink.text(AMBER, 4, y, 0, w - 44, local ? station : K + "mode.stock"));
            r.add(pages > 1 ? Ink.text(DIM, w - 4, y, 2, 40, page + 1 + "/" + pages)
                    : Ink.text(WHITE, w - 4, y, 2, 40, Ink.CLOCK));
            y += LINE;
        }
        if (l.isEmpty()) r.add(Ink.text(DIM, w / 2, y, 1, w - 4, K + "empty"));
        for (Pile pile : l.subList(page * fit, Math.min(l.size(), (page + 1) * fit))) {
            int unit = pile.good.startsWith("fluid:") ? 1000 : 1;
            long have = pile.have / unit, want = pile.want / unit;
            String n = w < 90 ? Long.toString(have) : have + "/" + want;
            int side = Math.min(w / 2, n.length() * 6 + 2);
            Component name = Stock.name(pile.good);
            r.add(Ink.text(WHITE, 4, y, 0, w - side - 10, name.getContents() instanceof TranslatableContents k
                    ? k.getKey() : name.getString()));
            int c = have >= want ? GREEN : have * 4 >= want ? AMBER : RED;
            r.add(Ink.text(c, w - 4, y, 2, side, n));
            if (y + 11 < h) gauge(r, y + 10, w, Math.round(pile.part() * 40) / 40.0, c);
            y += LINE;
        }
    }

    private static void scheme(DispatchData data, UUID desk, List<Ink> r, String world, int w, int h) {
        Chart.Plan plan = Chart.plan(data, world, desk);
        if (plan == null || plan.lines().isEmpty()) return;
        double[] b = {1e9, 1e9, -1e9, -1e9};
        for (int[] l : plan.lines()) {
            for (int i = 0; i + 1 < l.length; i += 2) {
                b[0] = Math.min(b[0], l[i]);
                b[1] = Math.min(b[1], l[i + 1]);
                b[2] = Math.max(b[2], l[i]);
                b[3] = Math.max(b[3], l[i + 1]);
            }
        }
        boolean title = h >= 80;
        int x0 = Math.min(30, w / 6), y0 = title ? 38 : 12, x1 = w - x0, y1 = h - 14;

        double kx = (x1 - x0) / Math.max(1, b[2] - b[0]), kz = (y1 - y0) / Math.max(1, b[3] - b[1]);
        kx = Math.min(kx, kz * 4);
        kz = Math.min(kz, kx * 4);
        double sx = kx, sz = kz, cx = (b[0] + b[2]) / 2, cz = (b[1] + b[3]) / 2, mx = (x0 + x1) / 2.0,
                my = (y0 + y1) / 2.0;
        DoubleUnaryOperator px = v -> Math.round(mx + (v - cx) * sx), py = v -> Math.round(my + (v - cz) * sz);
        Set<Ink> lines = new LinkedHashSet<>();
        for (int[] l : plan.lines()) {
            if (l.length > 1) {
                int lx = (int) px.applyAsDouble(l[0]), ly = (int) py.applyAsDouble(l[1]);
                for (int i = 2; i + 1 < l.length && lines.size() < 900; i += 2) {
                    int x = (int) px.applyAsDouble(l[i]), y = (int) py.applyAsDouble(l[i + 1]);
                    if (Math.abs(x - lx) + Math.abs(y - ly) < 5 && i + 3 < l.length || x == lx && y == ly) {
                        continue;
                    }
                    lines.add(Ink.line(Ink.LINE, RAIL, lx, ly, x, y));
                    lx = x;
                    ly = y;
                }
            }
        }
        r.addAll(lines);
        Set<String> said = new HashSet<>();
        for (Chart.Stop stop : plan.stops()) {
            if (stop.kind() != 1) {
                int x = (int) px.applyAsDouble(stop.x() * 2.0), y = (int) py.applyAsDouble(stop.z() * 2.0);
                r.add(Ink.line(Ink.BOX, WHITE, x - 3, y - 3, x + 4, y + 4));
                r.add(Ink.line(Ink.BOX, 0x2B2B2D, x - 1, y - 1, x + 2, y + 2));
                if (said.add(stop.name())) {
                    r.add(new Ink(Ink.NAME, stop.kind() == 2 ? DIM : WHITE, x, y, 0, 0, List.of(stop.name())));
                }
            }
        }
        int n = 0;
        for (Chart.Body body : Chart.bodies(data, world)) {
            if (body.kind() < 2 && body.cars().length > 3
                    && (Chart.owns(data, body, desk) || Chart.near(data, body, desk))) {
                int[] c = body.cars();
                int ax = (int) px.applyAsDouble(c[0]), ay = (int) py.applyAsDouble(c[1]),
                        ex = (int) px.applyAsDouble(c[c.length - 2]), ey = (int) py.applyAsDouble(c[c.length - 1]);
                int hue = !Chart.owns(data, body, desk) ? ALIEN : body.kind() == 0 ? HUES[n++ % HUES.length] : OWN;

                double far = Math.hypot(ex - ax, ey - ay);
                if (far > 0 && far < 12) {
                    ex = (int) Math.round(ax + (ex - ax) * 12 / far);
                    ey = (int) Math.round(ay + (ey - ay) * 12 / far);
                }
                r.add(Ink.line(Ink.THICK, dark(hue), ax, ay, ex, ey));
                r.add(Ink.line(Ink.BOX, hue, ax - 2, ay - 2, ax + 3, ay + 3));
                if (body.kind() == 0) r.add(new Ink(Ink.NAME, hue, ax, ay, 0, 0, List.of(body.name())));
            }
        }
        if (title) {
            r.add(Ink.text(AMBER, 8, 4, 0, w / 2, K + "mode.scheme"));
            r.add(Ink.text(WHITE, w - 8, 4, 2, 80, Ink.CLOCK));
        }
    }

    private static int dark(int c) {
        return (c >> 16 & 255) * 2 / 3 << 16 | (c >> 8 & 255) * 2 / 3 << 8 | (c & 255) * 2 / 3;
    }

    private static void graph(DispatchData data, UUID desk, List<Ink> r, String world, int w, int h) {
        Result result = Board.last();
        Chart.Plan plan = Chart.plan(data, world, desk);
        TrackMap map = Control.map();
        if (result == null || plan == null || map == null) return;
        long now = Service.time(), span = (w < 240 ? 5L : w < 400 ? 10 : 20) * MINUTE;

        Map<String, double[]> spots = new HashMap<>();
        for (Chart.Stop stop : plan.stops()) {
            if (stop.kind() != 1) {
                String p = map.place(stop.name());
                spots.putIfAbsent(p == null ? stop.name() : p, new double[] {stop.x(), stop.z()});
            }
        }
        Set<String> used = new HashSet<>(), ours = new HashSet<>();
        for (TrainRec t : data.trains.values()) {
            if (t.owner.equals(desk)) ours.add(t.train.toString());
        }
        for (Bar bar : result.bars()) {
            if (ours.contains(bar.train()) && bar.end() >= now && bar.start() <= now + span) {
                used.add(Service.near(bar.from()));
                if (bar.to() != null) used.add(Service.near(bar.to()));
            }
        }
        List<String> rows = new ArrayList<>(used);
        rows.retainAll(spots.keySet());
        int x0 = Math.min(74, w * 2 / 5), x1 = w - 12, y0 = 34, y1 = h - 20, most = Math.max(1, (y1 - y0) / 11 + 1);
        if (y1 - y0 < 12) return;

        if (rows.size() < most) {
            for (String s : spots.keySet().stream().sorted().toList()) {
                if (rows.size() < most && !rows.contains(s)) rows.add(s);
            }
        }
        while (rows.size() > most) rows.remove(rows.size() / 2);
        if (rows.isEmpty()) return;
        double[] lo = {1e9, 1e9}, hi = {-1e9, -1e9};
        for (String s : rows) {
            for (int i = 0; i < 2; i++) {
                lo[i] = Math.min(lo[i], spots.get(s)[i]);
                hi[i] = Math.max(hi[i], spots.get(s)[i]);
            }
        }
        int ax = hi[0] - lo[0] >= hi[1] - lo[1] ? 0 : 1;
        rows.sort(Comparator.comparingDouble((String s) -> spots.get(s)[ax]).thenComparing(s -> s));
        Map<String, Integer> at = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            int y = rows.size() == 1 ? (y0 + y1) / 2 : y0 + (y1 - y0) * i / (rows.size() - 1);
            at.put(rows.get(i), y);
            r.add(Ink.line(Ink.LINE, GRID, x0, y, x1, y));
            r.add(Ink.small(WHITE, x0 - 6, y - 3, 2, x0 - 10, rows.get(i)));
        }
        long step = span / 2;
        for (int i = 1; i <= 2; i++) {
            int x = x0 + (x1 - x0) * i / 2;
            r.add(Ink.line(Ink.LINE, GRID, x, y0, x, y1));
            if (step * i % MINUTE == 0) {
                r.add(Ink.small(DIM, i == 2 ? x1 : x, y1 + 8, i == 2 ? 2
                        : 1, 60, K + "min", Long.toString(step * i / MINUTE)));
            }
        }
        int n = 0;
        List<Ink> names = new ArrayList<>();

        for (TrainRec t : data.trains.values()
                .stream()
                .sorted(Comparator.comparing(t -> t.owner.equals(desk)))
                .toList()) {
            int hue = t.owner.equals(desk) ? HUES[n++ % HUES.length] : ALIEN;
            List<Bar> all = new ArrayList<>(Board.past(t.train, now));
            for (Bar bar : result.bars()) {
                if (bar.train().equals(t.train.toString())) all.add(bar);
            }
            all.sort(Comparator.comparingLong(Bar::start));
            long pt = 0;
            int py = Integer.MIN_VALUE;
            for (Bar bar : all) {
                Integer a = at.get(Service.near(bar.from())), z = bar.to() == null || bar.kind() != Kind.RUN ? a
                        : at.get(Service.near(bar.to()));
                for (int e = 0; e < 2; e++) {
                    Integer y = e == 0 ? a : z;
                    long q = e == 0 ? bar.start() : bar.end();
                    if (y == null || py != Integer.MIN_VALUE && q < pt) continue;

                    if (py != Integer.MIN_VALUE) {
                        clip(r, bar.kind() == Kind.WAIT && e == 1 && hue != ALIEN ? HOLD
                                : bar.kind() == Kind.FREE && e == 1 ? DIM : hue, pt, py, q, y, now, span, x0, x1);
                    }
                    pt = q;
                    py = y;
                }
                if (a == null || z == null || a.equals(z) || bar.end() <= now || bar.start() >= now + span) {
                    continue;
                }

                double k0 = Math.max(bar.start(), now), k1 = Math.min(bar.end(), now + span), m = (k0 + k1) / 2,
                        part = (m - bar.start()) / (bar.end() - bar.start()), kx = (x1 - x0) / (double) span;
                double dx = (bar.end() - bar.start()) * kx, dy = z - a, len = Math.hypot(dx, dy);
                if ((k1 - k0) * kx < 14 || len < 16) continue;
                int mx = (int) Math.round(x0 + (m - now) * kx), my = (int) Math.round(a + dy * part);
                double ux = dx / len, uy = dy / len;
                for (int s = -1; s <= 1; s += 2) {
                    r.add(Ink.line(Ink.THICK, hue, (int) Math.round(mx + 3 * ux), (int) Math.round(my + 3 * uy),
                            (int) Math.round(mx - 4 * ux - 6 * uy * s), (int) Math.round(my - 4 * uy + 6 * ux * s)));
                }
                if (names.stream().noneMatch(q -> q.words().get(0).equals(t.name))) {
                    names.add(new Ink(Ink.NAME, hue, mx, my, 0, 0, List.of(t.name)));
                }
            }
        }
        r.addAll(names);
        r.add(Ink.line(Ink.THICK, RED, x0, y0 - 4, x0, y1 + 4));
        for (String s : rows) r.add(Ink.line(Ink.BOX, WHITE, x0 - 2, at.get(s) - 2, x0 + 3, at.get(s) + 3));
        r.add(Ink.text(AMBER, 8, 4, 0, w / 2, K + "mode.graph"));
        r.add(Ink.text(WHITE, w - 8, 4, 2, 80, Ink.CLOCK));
    }

    private static void clip(List<Ink> r, int hue, long t0, int y0, long t1, int y1, long now, long span, int x0,
            int x1) {
        if (t1 <= now || t0 >= now + span || t1 == t0) return;
        double a = Math.max(0, (now - t0) / (double) (t1 - t0)),
                b = Math.min(1, (now + span - t0) / (double) (t1 - t0));
        DoubleUnaryOperator x = k -> x0 + (x1 - x0) * (t0 + (t1 - t0) * k - now) / span, y = k -> y0 + (y1 - y0) * k;
        r.add(Ink.line(Ink.THICK, hue, (int) Math.round(x.applyAsDouble(a)), (int) Math.round(y.applyAsDouble(a)),
                (int) Math.round(x.applyAsDouble(b)), (int) Math.round(y.applyAsDouble(b))));
    }

    private Slate() {}
}
