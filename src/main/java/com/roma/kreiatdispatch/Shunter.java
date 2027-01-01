package com.roma.kreiatdispatch;

import com.lycoris.loconautics.trainphysics.SableTrain;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.roma.kreiatdispatch.DispatchData.*;
import java.util.*;
import kreiat.dispatch.core.Net;
import kreiat.dispatch.core.Supply.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

/**
 * A shunting locomotive assigned to a station.
 */
final class Shunter {
    private static final int REFUSE = 6000, LONG = 7200, SICK = 600, HOME = 600, SOON = 1200;
    private static final double REACH = 900;
    private static final double STATION = 3000;
    private static final double GAP = 14;
    private static final Map<UUID, Long> REFUSED = new HashMap<>(), SINCE = new HashMap<>(), WEAK = new HashMap<>(),
            HOMING = new HashMap<>(), GONE = new HashMap<>();
    private static final Map<UUID, UUID> WORK = new HashMap<>();
    private static final Map<UUID, Run> ASKS = new LinkedHashMap<>();
    private static final Set<Run> DECIDED = Collections.newSetFromMap(new WeakHashMap<>());

    static void forget() {
        REFUSED.clear();
        SINCE.clear();
        WEAK.clear();
        HOMING.clear();
        GONE.clear();
        LATE.clear();
        WORK.clear();
        ASKS.clear();
        DECIDED.clear();
    }

    static boolean works(TrainRec train) {
        for (Run r = train.run; r != null; r = r.back) {
            if (!r.task.isEmpty()) return true;
        }
        return false;
    }

    static boolean tidying(TrainRec train) {
        if (train == null || !works(train)) return false;
        for (Run r = train.run; r != null; r = r.back) {
            if (!r.whom.isEmpty()) return false;
        }
        return true;
    }

    static void yield(DispatchData data, TrainRec t) {
        Service.LOG.info("Shunter {}: the wagons are needed for an order, leaving them", t.name);
        t.run = null;
        WORK.remove(t.train);
        data.setDirty();
        Control.rebuild();
    }

    static String base(TrainRec train) {
        TrackMap m = Control.map();
        return m == null || !train.kind.equals("shunt") || train.base.isEmpty() ? null : m.place(train.base);
    }

    static boolean zone(TrainRec train, int berth) {
        String b = base(train);
        TrackMap m = Control.map();
        if (b == null || berth < 0 || berth >= m.net.berths.size()) return false;
        String p = m.net.berths.get(berth).place();
        if (p.equals(b)) return true;
        if (!b.equals(m.place(Service.near(p)))) return false;
        Vec3 v = mid(berth);
        return m.net.place(b).stream().anyMatch(q -> mid(q).distanceTo(v) <= REACH);
    }

    private static Vec3 mid(int berth) {
        TrackMap.Cluster track = Control.map().cluster(berth);
        return track.seg.pos((track.left + track.right) / 2);
    }

    static boolean covers(TrainRec train, int berth) {
        return base(train) == null || zone(train, berth);
    }

    static boolean covers(TrainRec train, String place) {
        TrackMap m = Control.map();
        String p = m == null || base(train) == null ? null : m.place(place);
        return base(train) == null || p != null && m.net.place(p).stream().allMatch(b -> zone(train, b));
    }

    static List<Set<String>> parks(TrainRec train) {
        TrackMap m = Control.map();
        List<Set<String>> r = List.of(new LinkedHashSet<>(), new LinkedHashSet<>(), new LinkedHashSet<>(),
                new LinkedHashSet<>());
        double least = Double.POSITIVE_INFINITY;
        for (Net.Berth berth : m.net.berths) {
            if (zone(train, berth.idx()) && !station(berth.idx()) && m.net.door(berth.idx()) < 0) {
                least = Math.min(least, berth.length());
            }
        }
        for (Net.Berth berth : m.net.berths) {
            if (zone(train, berth.idx()) && !m.loop(berth.idx())) {
                r.get(station(berth.idx()) ? 3 : m.net.door(berth.idx()) >= 0 ? 0 : berth.length() < least + 60 ? 1
                        : 2).add(berth.place());
            }
        }
        return r;
    }

    private static boolean station(int berth) {
        return Control.map().cluster(berth).marks.stream().anyMatch(q -> q.station() != null);
    }

    static TrainRec of(DispatchData data, int berth, UUID owner) {
        TrainRec any = null;
        for (TrainRec t : data.trains.values()) {
            if (t.owner.equals(owner) && zone(t, berth) && well(t) && !t.hold) {
                if (!WORK.containsKey(t.train) && free(data, t)) return t;
                if (any == null) any = t;
            }
        }
        return any;
    }

    static List<String> around(DispatchData data, String place, TrainRec train) {
        List<String> r = new ArrayList<>();
        TrackMap m = Control.map();
        for (TrainRec t : data.trains.values()) {
            if (t.owner.equals(train.owner) && place.equals(base(t)) && well(t)) {
                for (int b : tracks(data, train, train.length, t, false)) {
                    r.add(m.net.berths.get(b).place());
                }
                break;
            }
        }
        return r;
    }

    private static boolean well(TrainRec t) {
        return t.trouble.isEmpty() && t.where.isEmpty() && Control.placed(t.train);
    }

    private static boolean free(DispatchData data, TrainRec l) {
        return calm(data, l) && Sort.bare(Flip.head(Loco.train(l.train)));
    }

    private static boolean calm(DispatchData data, TrainRec l) {
        if (!well(l) || l.hold || !l.legs.isEmpty() || l.toward != null || l.run != null && !l.run.home
                || data.helps.containsKey(l.train) || !Fuel.ready(l) || Flip.active(l)) {
            return false;
        }
        SableTrain car = Loco.train(l.train);
        return car != null && Math.abs(car.speed()) < 0.001 && !Loco.partial(car) && Loco.twoCabs(car)
                && Rescue.ends(car).stream().anyMatch(q -> !Double.isNaN(q.tip()));
    }

    private static List<Integer> tracks(DispatchData data, TrainRec train, double room, TrainRec l, boolean own) {
        return tracks(data, train, room, l, own, -1);
    }

    private static List<Integer> tracks(DispatchData data, TrainRec t, double room, TrainRec l, boolean own, int soon) {
        TrackMap m = Control.map();
        List<Integer> empty = new ArrayList<>(), r = new ArrayList<>();
        for (Net.Berth berth : m.net.berths) {
            if (zone(l, berth.idx()) && !m.loop(berth.idx()) && open(berth.idx(), l, t) && !headed(data, l, t, berth)) {
                empty.add(berth.idx());
            }
        }
        Map<Integer, Double> far = new HashMap<>();
        for (int b : empty) {
            if (m.net.berths.get(b).length() < room
                    || soon < 0 && empty.stream().noneMatch(q -> q != b && m.net.door(q) < 0) || !own && station(b)) {
                continue;
            }
            double way = Control.journal().distance(t.train.toString(), Set.of(b));
            if (Double.isInfinite(way)
                    || !Swap.harmless(data, m.cluster(b), Control.free(b, l.train) ? l.train : t.train)) {
                continue;
            }
            far.put(b, way + (station(b) ? STATION : 0));
            r.add(b);
        }
        r.sort(Comparator.comparingDouble(far::get));
        return r;
    }

    private static boolean headed(DispatchData data, TrainRec train, TrainRec t, Net.Berth berth) {
        if (Control.map().net.place(berth.place()).size() > 1) return false;
        for (TrainRec o : data.trains.values()) {
            if (o != train && o != t && works(o)) {
                for (Run r = o.run; r != null; r = r.back) {
                    for (int i = Math.max(0, r.stop); i < r.stops.size() && i < r.ops.size(); i++) {
                        if (r.ops.get(i).startsWith("-") && berth.place().equals(Control.map().place(r.stops.get(i)))) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean open(int b, TrainRec l, TrainRec t) {
        return Control.free(b, l.train) || Control.free(b, t.train);
    }

    static int lacks(TrainRec train) {
        int all = usable(train), through = 0;
        for (Net.Berth berth : Control.map().net.berths) {
            if (usable(train, berth)) through += Control.map().net.door(berth.idx()) < 0 ? 1 : 0;
        }

        String at = base(train);
        boolean works = Service.data().shelves.stream().anyMatch(x -> !x.fuel
                && x.shelf.owner.equals(train.owner.toString()) && at != null
                && at.equals(Control.map().place(x.shelf.place)));
        return Math.max(0, Math.max(3 - all, (works ? 2 : 1) - through));
    }

    static int usable(TrainRec train) {
        int n = 0;
        for (Net.Berth berth : Control.map().net.berths) {
            if (usable(train, berth)) n++;
        }
        return n;
    }

    private static boolean usable(TrainRec train, Net.Berth berth) {
        return zone(train, berth.idx()) && !Control.map().loop(berth.idx()) && berth.length() >= train.length + 40;
    }

    private record Row(WagonRec rec, List<UUID> cars, List<String> kinds, double each) {

        boolean pure() {
            return kinds.stream().distinct().count() == 1;
        }

        int first() {
            int k = 1;
            while (k < kinds.size() && kinds.get(k).equals(kinds.get(0))) k++;
            return k;
        }
    }

    private static List<Row> rows(DispatchData data, TrainRec train) {
        List<Row> r = new ArrayList<>();
        long now = Service.time();
        for (WagonRec w : data.wagons.values()) {
            if (!w.ready.isEmpty() || !zone(train, Control.map().berth(w.at)) || !ours(data, train, w)
                    || REFUSED.getOrDefault(w.id, 0L) > now) {
                continue;
            }
            List<SableTrain> live = Yard.order(w);
            if (live == null || live.isEmpty() || live.stream().anyMatch(SableTrain::isDerailed)) continue;
            r.add(new Row(w, live.stream().map(SableTrain::id).toList(), live.stream().map(x -> kind(data, x)).toList(),
                    Shunt.len(w) / live.size()));
        }
        return r;
    }

    private static boolean ours(DispatchData data, TrainRec train, WagonRec wagons) {
        return wagons.around == null && wagons.dimension.equals(train.dimension) && Fleet.may(data, wagons, train.owner)
                && !Rescue.wanted(data, wagons)
                && wagons.cars.stream().allMatch(u -> Rescue.may(data, u) && Fleet.shift(data, u));
    }

    private static String kind(DispatchData data, SableTrain car) {
        String load = Fleet.load(car.id());
        if (Purpose.plain(load)) {
            String good = null;
            long most = 0;
            for (var e : Fleet.cargo(car).goods().entrySet()) {
                if (e.getValue() > most) {
                    most = e.getValue();
                    good = e.getKey();
                }
            }
            load = good == null ? "" : Purpose.kind(good);
        }
        return Fleet.role(data, car) + "|" + load + "|" + Fleet.owner(data, car.id());
    }

    static void tick(MinecraftServer server, DispatchData data) {
        if (server.getTickCount() % 10 != 4 || Control.map() == null || Control.journal() == null) return;
        long now = Service.time();
        for (var e : Map.copyOf(ASKS).entrySet()) {
            TrainRec t = data.trains.get(e.getKey());
            boolean mine = t != null && t.run == e.getValue();

            if (mine && soon(data, t, now)) continue;
            if (DECIDED.add(e.getValue()) && mine) {
                SINCE.remove(t.train);
                serve(data, t, t.run);
            }
        }
        ASKS.clear();
        for (TrainRec t : data.trains.values()) {
            if (t.run != null && t.run.helper != null) {
                watch(data, t, t.run, now);
            } else if (t.run != null) again(data, t, t.run, now);
        }
        if (server.getTickCount() % 40 != 4) return;
        WORK.entrySet().removeIf(e -> {
            TrainRec l = data.trains.get(e.getKey());
            if (l != null && l.run != null && !l.run.home) return false;

            if (data.wagons.containsKey(e.getValue())) REFUSED.put(e.getValue(), now + REFUSE);
            return true;
        });
        for (UUID u : WORK.keySet()) aim(data, data.trains.get(u), now);
        for (TrainRec l : data.trains.values()) gone(data, l, now);
        for (TrainRec l : data.trains.values()) {
            if (base(l) == null || WORK.containsKey(l.train) || !calm(data, l)) continue;
            if (!free(data, l)) {
                if (drop(data, l, now)) return;
                continue;
            }

            if (Sweep.needed(data, l)) continue;
            if (tidy(data, l)) return;
            if (l.run != null || zone(l, Control.map().berth(l.at)) || HOMING.getOrDefault(l.train, 0L) > now) {
                continue;
            }
            HOMING.put(l.train, now + HOME);
            Rescue.leave(data, l);
            if (l.run != null) {
                Service.LOG.info("Train {}: a shunter, going to its station '{}'", l.name, l.base);
            }
        }
    }

    private static boolean drop(DispatchData data, TrainRec l, long now) {
        if (HOMING.getOrDefault(l.train, 0L) > now) return false;
        HOMING.put(l.train, now + HOME);
        Flip.Head a = Flip.head(Loco.train(l.train));
        List<UUID> cars = new ArrayList<>();
        for (int i = a.together(); i < a.order().size(); i++) cars.add(a.car(i).id());
        List<Integer> to = cars.stream().allMatch(u -> Fleet.shift(data, u)) ? tracks(data, l, l.length + GAP, l, true)
                : List.of();
        if (to.isEmpty()) return false;
        String base = Rescue.called(cars, "kreiat_dispatch.build.wagons"), name = base;
        for (int i = 2; Sort.named(data, l.owner, name); i++) name = base + " " + i;
        Run r = new Run();
        r.owner = l.owner;
        r.task = "sort";
        r.stops.add(Control.map().net.berths.get(to.get(0)).place());
        r.ops.add("-0 " + name);
        r.then = 2;
        l.run = r;
        WORK.put(l.train, l.train);
        data.setDirty();
        Control.rebuild();
        Service.LOG.info("Shunter {}: {} wagons behind me, leaving them at '{}'", l.name, cars.size(), r.stops.get(0));
        return true;
    }

    private static void gone(DispatchData data, TrainRec l, long now) {
        if (!works(l) || !l.legs.isEmpty() || !well(l) || !Shunt.missing(data, l)) {
            GONE.remove(l.train);
            return;
        }
        if (now - GONE.computeIfAbsent(l.train, k -> now) < SICK) return;
        GONE.remove(l.train);
        l.run = null;
        Service.LOG.info("Shunter {}: the wagons are gone, cancelling the job", l.name);
        data.setDirty();
        Control.rebuild();
    }

    private static void aim(DispatchData data, TrainRec l, long now) {
        Run r = l == null ? null : l.run;
        if (r == null || r.then != 2 || !r.ops.get(r.stop).startsWith("-0") || r.arrivedAt >= 0 || !l.legs.isEmpty()
                || !well(l)) {
            if (l != null) SINCE.remove(l.train);
            return;
        }
        if (now - SINCE.computeIfAbsent(l.train, k -> now) < SICK) return;
        SINCE.remove(l.train);
        List<Integer> to = tracks(data, l, l.length + GAP, l, true);
        if (to.isEmpty() || Control.map().net.berths.get(to.get(0)).place().equals(r.stops.get(r.stop))) {
            return;
        }
        r.stops.set(r.stop, Control.map().net.berths.get(to.get(0)).place());
        Service.LOG.info("Shunter {}: the track is taken, putting the wagons at '{}'", l.name, r.stops.get(r.stop));
        data.setDirty();
        Control.rebuild();
    }

    private static boolean tidy(DispatchData data, TrainRec l) {
        List<Row> rows = rows(data, l);

        for (Row row : rows) {
            if (Control.STRAY.stream().anyMatch(q -> row.rec.id.equals(q.group()))) {
                List<Integer> to = tracks(data, l, l.length + row.each * row.cars.size() + GAP, l, true);
                if (!to.isEmpty() && job(data, l, row.rec, row.cars, to.get(0), null, "sort", "", "") != null) {
                    return true;
                }
            }
        }
        for (Row row : rows) {
            if (!row.pure()) {
                int k = row.first();
                List<UUID> cars = row.cars.subList(0, k);
                WagonRec mates = mates(rows, l, row, k);
                List<Integer> to = mates != null ? List.of() : tracks(data, l, l.length + row.each * k + GAP, l, true);
                if (mates == null && to.isEmpty()) continue;
                if (job(data, l, row.rec, cars, mates == null ? to.get(0) : -1, mates, "sort", "", "") != null) {
                    return true;
                }
            }
        }
        long spare = Control.map().net.berths.stream().filter(b -> zone(l, b.idx()) && !Control.map().loop(b.idx())
                && Control.map().net.door(b.idx()) < 0 && Control.free(b.idx(), l.train)).count();
        if (spare > 0) return false;
        for (Row row : rows) {
            if (row.pure()) {
                WagonRec mates = mates(rows, l, row, row.cars.size());
                if (mates != null && job(data, l, row.rec, row.cars, -1, mates, "sort", "", "") != null) {
                    return true;
                }
            }
        }
        return false;
    }

    private static WagonRec mates(List<Row> rows, TrainRec l, Row row, int k) {
        WagonRec best = null;
        double near = Double.POSITIVE_INFINITY;
        for (Row h : rows) {
            if (h != row && h.pure() && h.kinds.get(0).equals(row.kinds.get(0))) {
                WagonRec wagons = h.rec;
                if (Control.map()
                        .berth(wagons.at) < 0 || Control.map()
                        .net.berths.get(Control.map().berth(wagons.at))
                        .length() < l.length + wagons.near.distanceTo(wagons.far) + GAP + row.each * k) {
                    continue;
                }
                String id = l.train.toString();
                double far = Control.journal().distance(id,
                        Control.journal().doors(id, wagons.id.toString(), wagons.open));
                if (far < near) {
                    near = far;
                    best = wagons;
                }
            }
        }
        return best;
    }

    static boolean make(DispatchData data, WagonRec wagons, List<UUID> cars) {
        TrainRec l = of(data, Control.map().berth(wagons.at), wagons.owner);
        if (l == null || WORK.containsKey(l.train) || !free(data, l) || !ours(data, l, wagons)
                || REFUSED.getOrDefault(wagons.id, 0L) > Service.time() || !wagons.ready.isEmpty()) {
            return false;
        }
        List<Integer> to = tracks(data, l, l.length + Shunt.len(wagons) / wagons.cars.size() * cars.size() + GAP, l,
                true);
        return !to.isEmpty() && job(data, l, wagons, cars, to.get(0), null, "make", "", "") != null;
    }

    private static String job(DispatchData data, TrainRec l, WagonRec w, List<UUID> cars, int to, WagonRec mates,
            String task, String who, String good) {
        TrackMap m = Control.map();
        TrackMap.Cluster track = Control.cluster(w.at);
        if (track == null) return null;
        List<UUID> extra = w.cars.stream().filter(u -> !cars.contains(u)).toList();
        String base = Rescue.called(cars, "kreiat_dispatch.build.wagons"), name = base;
        for (int i = 2; (data.wagons(name, l.owner) != w || !extra.isEmpty()) && Sort.named(data, l.owner, name); i++) {
            name = base + " " + i;
        }
        Fleet.lend(data, w, l.owner, l.ownerName);
        Run go = new Run(), last = new Run();
        for (Run r : List.of(go, last)) {
            r.owner = l.owner;
            r.task = task;
            r.whom = who;
        }
        go.pick = true;
        go.stops.add(track.place);
        go.ops.add("+" + w.name);
        if (!good.isEmpty()) {
            last.stops.add(l.base);
            last.ops.add("");
            last.acts.add("in:" + String.join(",", cars.stream().map(UUID::toString).toList()) + "@" + good);
        }
        last.stops.add(mates == null ? m.net.berths.get(to).place() : Control.cluster(mates.at).place);
        last.ops.add(mates == null ? "-0 " + name : "+" + mates.name + "|-0 " + mates.name);
        last.then = 2;
        go.back = last;
        if (!extra.isEmpty()) {
            Run sort = Sort.run(l, extra, "", w.name);
            sort.task = task;
            sort.whom = who;
            sort.back = last;
            go.back = sort;
        }
        l.run = go;
        WORK.put(l.train, w.id);
        data.setDirty();
        Control.rebuild();
        Service.LOG.info("Shunter {}: {} '{}' from '{}', {} wagons of {}, to '{}'{}", l.name, task.equals("sort")
                ? "sorting" : task.equals("fill") ? "loading " + good + " into" : who.isEmpty() ? "preparing in advance"
                : "preparing for " + who, w.name, track.place, cars.size(), w.cars.size(),
                    last.stops.get(last.stops.size() - 1), mates == null
                ? "" : " next to '" + mates.name + "'");
        return mates == null ? name : mates.name;
    }

    static void fill(DispatchData data, Collection<Shelf> open, Collection<Haul> hauls, long now) {
        for (TrainRec l : data.trains.values()) {
            if (base(l) != null && !WORK.containsKey(l.train) && free(data, l)) {
                List<ShelfRec> from = new ArrayList<>();
                for (ShelfRec x : data.shelves) {
                    if (!x.fuel && x.shelf.role == Role.SOURCE && x.shelf.seen >= 0 && open.contains(x.shelf)
                            && !x.shelf.good.equals(Cargo.ALL) && x.shelf.owner.equals(l.owner.toString())
                            && base(l).equals(Control.map().place(x.shelf.place))) {
                        from.add(x);
                    }
                }
                if (from.isEmpty()) continue;
                int most = data.trains.values()
                        .stream()
                        .filter(t -> t.cargo && t.owner.equals(l.owner) && !t.kind.equals("shunt")
                            && Loco.train(t.train) != null)
                        .mapToInt(Yard::most)
                        .max()
                        .orElse(0);
                if (most == 0) continue;
                for (ShelfRec f : from) {
                    String good = f.shelf.good;
                    long need = 0, stands = 0;
                    boolean any = false;
                    for (Shelf s : open) {
                        if (s.role == Role.STORE && s.target > 0 && s.good.equals(good) && s.owner.equals(f.shelf.owner)
                                && !s.place.equals(f.shelf.place)) {
                            any = true;
                            need += Math.max(0, Math.min(s.target - s.have, s.room) - Yard.coming(data, s, hauls));
                        }
                    }
                    for (WagonRec w : data.wagons.values()) {
                        if (w.ready.equals(good) && w.owner.equals(l.owner) && !Rescue.wanted(data, w)) {
                            stands += loaded(w, good);
                        }
                    }

                    if (!any || stands > 0 && stands >= need) continue;
                    long have = f.shelf.have - Yard.leaving(data, f.shelf);
                    for (Row row : rows(data, l)) {
                        List<SableTrain> live = Yard.order(row.rec);
                        long room = 0;
                        int k = 0;
                        while (k < Math.min(most, row.cars.size()) && room < have) {
                            long q = Yard.room(data, live.get(k), f, good);
                            if (q <= 0) break;
                            room += q;
                            k++;
                        }
                        if (k == 0 || Math.min(room, have) * 4 < room / k) continue;
                        int at = Control.map().berth(row.rec.at);

                        for (; k > 0; k--) {
                            List<UUID> cars = row.cars.subList(0, k);
                            double length = l.length + row.each * k + GAP;
                            if (Control.map()
                                    .net.place(base(l))
                                    .stream()
                                    .noneMatch(b -> Control.map().net.berths.get(b).length() >= length - GAP)) {
                                continue;
                            }

                            List<Integer> to = k == row.cars.size() && !station(at) ? List.of(at)
                                    : tracks(data, l, length, l, false);
                            if (to.isEmpty() && k == row.cars.size() && lacks(l) > 0) to = List.of(at);
                            if (!to.isEmpty()
                                    && job(data, l, row.rec, cars, to.get(0), null, "fill", "", good) != null) {
                                return;
                            }
                        }

                        for (Net.Berth b : Control.map().net.berths) {
                            if (zone(l, b.idx()) && !Control.map().loop(b.idx()) && Control.map().net.door(b.idx()) < 0
                                    && !Control.free(b.idx(), l.train)) {
                                Control.shoo(data, l, b.idx());
                            }
                        }
                    }
                }
            }
        }
    }

    private static long loaded(WagonRec wagons, String good) {
        List<SableTrain> live = Shunt.live(wagons);
        long n = 0;
        if (live != null) {
            for (SableTrain car : live) n += Fleet.cargo(car).count(good);
        }
        return n;
    }

    static void left(TrainRec train, WagonRec wagons) {
        Run r = train.run;
        if (r == null || !r.task.equals("fill") || r.acts.isEmpty()) return;
        String good = Build.good(r.acts.get(0));
        if (loaded(wagons, good) > 0) {
            wagons.ready = good;
        } else {
            REFUSED.put(wagons.id, Service.time() + REFUSE);
        }
    }

    static void swap(DispatchData data, Collection<Shelf> open, Collection<Haul> hauls, double low) {
        if (data.wagons.values().stream().allMatch(w -> w.ready.isEmpty())) return;
        List<ShelfRec> hungry = new ArrayList<>();
        for (ShelfRec x : data.shelves) {
            if (!x.fuel && x.shelf.role == Role.STORE && x.shelf.target > 0 && x.shelf.seen >= 0
                    && open.contains(x.shelf)
                    && x.shelf.have + Yard.coming(data, x.shelf, hauls) < low * x.shelf.target) {
                hungry.add(x);
            }
        }
        hungry.sort(Comparator.comparingDouble(x -> x.shelf.have / (double) x.shelf.target));
        for (ShelfRec to : hungry) {
            TrainRec who = null;
            WagonRec take = null;
            int spot = -1;
            double near = 1e9;
            for (WagonRec w : data.wagons.values()) {
                if (w.ready.equals(to.shelf.good) && w.around == null && !Rescue.wanted(data, w)) {
                    int at = Control.map().berth(w.at);
                    List<SableTrain> live = Shunt.live(w);
                    if (at < 0 || live == null || !w.cars.stream().allMatch(u -> Rescue.may(data, u))
                            || !live.stream().allMatch(x -> Dock.suits(x, to))) {
                        continue;
                    }
                    if (loaded(w, w.ready) <= 0) {
                        w.ready = "";
                        data.setDirty();
                        continue;
                    }
                    for (TrainRec t : data.trains.values()) {
                        if (t.owner.toString().equals(to.shelf.owner) && Fleet.may(data, w, t.owner)
                                && t.dimension.equals(w.dimension) && Yard.free(t)) {
                            double lone = Yard.own(t), way = 0;
                            if (way(t, lone + Shunt.len(w), at,
                                    Control.map().net.place(Control.map().place(to.shelf.place))) >= 1e9) {
                                continue;
                            }
                            try {
                                Build.fits(t, Yard.own(t) + Shunt.len(w), List.of(to.shelf.place));
                            } catch (CommandSyntaxException error) {
                                continue;
                            }
                            int b = -1;
                            if (!Yard.bare(t)) {
                                TrainRec l = of(data, at, t.owner);
                                if (l == null || !empty(data, t)) continue;
                                for (int f : tracks(data, t, t.length + GAP, l, true, at)) {
                                    if (out(f, lone, at, w.open)) {
                                        b = f;
                                        break;
                                    }
                                }

                                if (b < 0) {
                                    if (Control.map().net.berths.get(at).length() < t.length + Shunt.len(w) + GAP) {
                                        continue;
                                    }
                                    try {
                                        Build.fits(t, t.length + Shunt.len(w), List.of(to.shelf.place));
                                    } catch (CommandSyntaxException error) {
                                        continue;
                                    }
                                } else {
                                    way = way(t, t.length, Control.map().berth(t.at), Set.of(b));
                                }
                            }
                            way += way(t, lone, b < 0 ? Control.map().berth(t.at) : b, Set.of(at));
                            if (way >= near) continue;
                            near = way;
                            who = t;
                            take = w;
                            spot = b;
                        }
                    }
                }
            }
            if (who == null) continue;
            Fleet.lend(data, take, who.owner, who.ownerName);
            Run r = new Run();
            r.owner = who.owner;
            r.pick = true;
            r.wish = loaded(take, take.ready) + "|" + to.shelf.good + "|" + to.shelf.place;
            if (spot >= 0) {
                List<UUID> cars = new ArrayList<>(who.cars);
                Flip.Head h = Flip.head(Loco.train(who.train));
                for (int i = 0; h != null && i < h.together(); i++) cars.remove(h.car(i).id());
                String base = Rescue.called(cars, "kreiat_dispatch.build.wagons"), name = base;
                for (int i = 2; Sort.named(data, who.owner, name); i++) name = base + " " + i;
                r.stops.add(Control.map().net.berths.get(spot).place());
                r.ops.add("-0 " + name);
            }
            r.stops.add(Control.cluster(take.at).place);
            r.ops.add("+" + take.name);
            who.run = r;
            data.setDirty();
            Service.LOG.info("Train {}: '{}' is short of {}, taking loaded wagons '{}' from '{}'{}", who.name,
                    to.shelf.place, to.shelf.good, take.name, r.stops.get(r.stops.size() - 1),
                    spot < 0 ? "" : ", leaving my empty ones at '" + r.stops.get(0) + "'");
            Control.begin(data, who);
        }
    }

    private static boolean out(int b, double length, int at, int open) {
        for (int e = 0; e < 2; e++) {
            if ((Control.map().net.door(b) < 0 || Control.map().net.door(b) == e)
                    && Double.isInfinite(Control.journal().round(b, e, length, at, open, true))) {
                return false;
            }
        }
        return true;
    }

    private static double way(TrainRec t, double length, int from, Set<Integer> to) {
        return from < 0 || to.contains(from) ? from < 0 ? 1e9 : 0
                : Control.journal().between(t.train.toString(), length, Set.of(from), to);
    }

    private static boolean empty(DispatchData data, TrainRec t) {
        Flip.Head a = Flip.head(Loco.train(t.train));
        if (a == null) return false;
        for (int i = a.together(); i < a.order().size(); i++) {
            if (!Rescue.may(data, a.car(i).id())) return false;
        }
        for (Stock.Car c : Stock.cars(t)) {
            if (c.content().fuel() < 0 && !c.content().drained()) return false;
        }
        return true;
    }

    static boolean holds(DispatchData data, TrainRec t, Run r) {
        if (!r.pick || r.back == null || !r.back.sort || r.back.skip || r.helper != null || !r.task.isEmpty()
                || t.run != r || DECIDED.contains(r)) {
            return false;
        }
        WagonRec w = Shunt.wagons(t);
        if (w == null || of(data, Control.map().berth(w.at), t.owner) == null) return false;
        ASKS.put(t.train, r);
        return true;
    }

    private static boolean soon(DispatchData data, TrainRec t, long now) {
        WagonRec w = Shunt.wagons(t);
        TrainRec l = w == null ? null : of(data, Control.map().berth(w.at), t.owner);
        return l != null && l != t && !free(data, l) && Fuel.ready(l)
                && now - SINCE.computeIfAbsent(t.train, k -> now) < SOON;
    }

    private static void serve(DispatchData data, TrainRec t, Run run) {
        WagonRec w = Shunt.wagons(t);
        TrainRec l = w == null || !w.ready.isEmpty() ? null : of(data, Control.map().berth(w.at), t.owner);
        if (l == null || l == t || w.around != null || run.back == null) return;
        if (WORK.containsKey(l.train) || !free(data, l)) {
            Service.LOG.info("Train {}: shunter {} is busy, taking wagons '{}' myself", t.name, l.name, w.name);
            return;
        }
        List<SableTrain> live = Yard.order(w);
        if (live == null) return;
        List<UUID> cars = live.stream().map(SableTrain::id).filter(u -> !run.back.only.contains(u)).toList();
        if (cars.isEmpty() || cars.size() == w.cars.size()
                || !w.cars.stream().allMatch(u -> Rescue.may(data, u) && Fleet.shift(data, u))) {
            return;
        }

        List<Integer> to = tracks(data, l,
                Math.max(l.length, t.length) + Shunt.len(w) / w.cars.size() * cars.size() + GAP, l, true);
        if (to.isEmpty()) {
            Service.LOG.info("Train {}: shunter {} has nowhere to put the wagons, taking them myself", t.name, l.name);
            return;
        }
        String was = w.name, name = job(data, l, w, cars, to.get(0), null, "make", t.name, "");
        if (name == null) return;
        run.helper = l.train;
        run.asked = was;
        run.want.clear();
        run.want.addAll(cars);
        run.only.clear();
        run.only.addAll(run.back.only);
        run.ops.set(0, "+" + name);
        run.stops.set(0, Control.map().net.berths.get(to.get(0)).place());
        run.back = run.back.back;
        SINCE.put(t.train, Service.time());
        data.setDirty();
    }

    private static void watch(DispatchData data, TrainRec t, Run r, long now) {
        if (data.wagons(r.ops.get(0).substring(1), t.owner) != null || !t.legs.isEmpty() || r.did > 0) {
            r.helper = null;
            SINCE.remove(t.train);
            return;
        }
        TrainRec l = data.trains.get(r.helper);
        boolean busy = l != null && well(l) && l.run != null && t.name.equals(l.run.whom);

        if (busy) WEAK.remove(t.train);
        if (now - SINCE.computeIfAbsent(t.train, k -> now) < LONG
                && (busy || now - WEAK.computeIfAbsent(t.train, k -> now) < SICK)) {
            return;
        }

        if (l != null && !Collections.disjoint(l.cars, r.want)) return;

        List<WagonRec> at = now(data, t, r);
        if (at.isEmpty()) return;
        if (l != null && l.run != null && t.name.equals(l.run.whom)) {
            l.run = null;
            Control.rebuild();
        }
        Service.LOG.info("Train {}: the shunter did not bring the wagons, taking them myself", t.name);
        r.helper = null;
        r.only.clear();
        fetch(data, t, r, at);
        WEAK.remove(t.train);
        SINCE.remove(t.train);
    }

    private static void again(DispatchData data, TrainRec t, Run run, long now) {
        if (!run.pick || run.want.isEmpty() || run.helper != null || run.did > 0 || !t.legs.isEmpty()
                || !t.trouble.isEmpty() || !Control.placed(t.train) || !Shunt.missing(data, t)) {
            LATE.remove(t.train);
            return;
        }
        if (now - LATE.computeIfAbsent(t.train, k -> now) < SICK) return;
        List<WagonRec> at = now(data, t, run);
        if (at.isEmpty()) return;
        LATE.remove(t.train);
        Service.LOG.info("Train {}: the wagons were moved, going where they are now", t.name);

        if (run.back != null && Sort.pending(run.back) && !run.back.skip) run.back = run.back.back;
        fetch(data, t, run, at);
    }

    private static final Map<UUID, Long> LATE = new HashMap<>();

    private static List<WagonRec> now(DispatchData data, TrainRec train, Run run) {
        return data.wagons.values()
                .stream()
                .filter(q -> q.around == null && q.owner.equals(train.owner) && !Collections.disjoint(q.cars, run.want))
                .toList();
    }

    private static void fetch(DispatchData data, TrainRec train, Run r, List<WagonRec> at) {
        for (int i = at.size() - 1; i >= 0; i--) {
            WagonRec wagons = at.get(i);
            Run p = r;
            if (i > 0) {
                p = new Run();
                p.owner = train.owner;
                p.pick = true;
                p.stops.add("");
                p.ops.add("");
                p.want.addAll(r.want);
                p.want.retainAll(wagons.cars);
            }
            p.ops.set(0, "+" + wagons.name);
            p.stops.set(0, Control.cluster(wagons.at) == null ? r.stops.get(0) : Control.cluster(wagons.at).place);
            Set<UUID> extra = new LinkedHashSet<>(wagons.cars);
            extra.removeAll(r.want);
            if (!extra.isEmpty()) {
                Run s = Sort.run(train, extra, "", wagons.name);
                s.back = r.back;
                r.back = s;
            }
            if (i > 0) {
                p.back = r.back;
                r.back = p;
                DECIDED.add(p);
            }
        }
        r.want.retainAll(at.get(0).cars);
        DECIDED.add(r);
        data.setDirty();
        Control.rebuild();
    }

    static Component state(TrainRec train) {
        Run r = train.run;
        if (r == null) {
            return base(train) == null || !well(train) || lacks(train) == 0 ? null
                    : Component.translatable("kreiat_dispatch.shunter.few");
        }
        if (r.helper != null) {
            TrainRec l = Service.rec(r.helper);
            return l == null ? null : Component.translatable("kreiat_dispatch.shunter.wait", l.name);
        }
        return r.task.isEmpty() ? null
                : Component.translatable("kreiat_dispatch.shunter."
                    + (r.task.equals("make") && !r.whom.isEmpty() ? "for" : r.task), r.whom);
    }

    private Shunter() {}
}
