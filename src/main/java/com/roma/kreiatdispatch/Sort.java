package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.train.TrainStatusChat;
import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.roma.kreiatdispatch.DispatchData.*;
import java.util.*;
import kreiat.dispatch.core.Journal;
import kreiat.dispatch.core.Net;
import net.minecraft.network.chat.Component;

/**
 * Sorting: exactly the wagons the player picked stay in the consist, even if the extra ones were in the middle.
 */
final class Sort {

    static Run run(TrainRec train, Collection<UUID> drop, String at, String name) {
        Run r = new Run();
        r.owner = train.owner;
        r.sort = true;
        r.only.addAll(drop);
        r.rest = at;
        r.wagons = name;
        TrackMap.Cluster track = Control.cluster(train.at);
        r.stops.add(track == null ? "" : track.place);
        return r;
    }

    static boolean pending(Run run) {
        return run != null && run.sort && run.ops.isEmpty();
    }

    static void done(Run run) {
        run.ops.clear();
        run.spot = "";
        run.face = -1;
        run.did = 0;
        run.arrivedAt = -1;
        run.dry = false;
        run.looked = "";
    }

    private static boolean ready(TrainRec t, SableTrain car) {
        return car != null && t.legs.isEmpty() && t.trouble.isEmpty() && Control.placed(t.train)
                && Math.abs(car.speed()) < 0.001 && !Loco.partial(car) && !Rescue.due(t) && !Rescue.fetching(t)
                && Control.journal() != null;
    }

    private static List<UUID> row(Flip.Head head) {
        List<UUID> l = new ArrayList<>();
        for (int i = head.together(); i < head.order().size(); i++) l.add(head.car(i).id());
        return l;
    }

    static boolean step(DispatchData data, TrainRec t) {
        Run r = t.run;
        if (r != null && !r.sort) return trapped(data, t, r) || leaves(data, t, r);
        if (!pending(r)) return false;
        SableTrain car = Loco.train(t.train);
        if (!ready(t, car)) return false;
        Flip.Head a = Flip.head(car);
        TrackMap.Cluster here = Control.cluster(t.at);
        if (here == null || Control.standing(SableScheduleRuntime.consistCars(car)) != here.idx) {
            return false;
        }
        if (r.rest.isEmpty()) r.rest = t.at;
        if (r.keep.isEmpty() || r.keep.equals(r.wagons)) {
            String name = Rescue.called(a == null ? r.only : row(a).stream().filter(u -> !r.only.contains(u)).toList(),
                    "kreiat_dispatch.build.wagons");
            r.keep = name;
            for (int i = 2; r.keep.equals(r.wagons) || named(data, t.owner, r.keep); i++) {
                r.keep = name + " " + i;
            }
        }
        WagonRec kept = data.wagons(r.keep, t.owner), left = data.wagons(r.wagons, t.owner);
        List<UUID> l = a == null ? List.of() : row(a);
        if (a == null && SableScheduleRuntime.consistCars(car).stream().anyMatch(c -> r.only.contains(c.id()))) {
            return fail(data, t, r, kept, "the locomotive is not at the end");
        }
        if (l.stream().noneMatch(r.only::contains)) {
            if (kept != null) return go(data, t, r, kept.at, "+" + r.keep, -1);

            Service.LOG.info("Train {}: wagons picked, {} in the consist", t.name, t.cars.size());
            t.run = r.back;
            if (r.skip && t.run != null) {
                Control.passed(data, t, t.run, t.run.stop);
            } else if (t.run != null) {
                t.run.arrivedAt = -1;
                t.run.looked = "";
                t.run.dry = false;
            }
            data.setDirty();
            return true;
        }
        boolean drop = r.only.contains(l.get(l.size() - 1));
        int k = l.size();
        while (k > 0 && r.only.contains(l.get(k - 1)) == drop) k--;
        List<UUID> part = l.subList(k, l.size());
        String ids = String.join(",", part.stream().map(UUID::toString).toList());
        int end = a.front(here);
        double whole = t.length, own = Math.ceil(length(a, a.together() + k)) + 8;
        if (drop) {
            if (left == null && kept == null && together(data, t, r, here, l)) return true;

            if (left != null) {
                return go(data, t, r, left.at, "+" + r.wagons + "|-@" + ids + " " + r.wagons, -1);
            }
            int to = Control.map().berth(r.rest);
            if (to < 0) return fail(data, t, r, kept, "no track for the extra wagons");

            boolean both = to == here.idx && Control.laid(data, to);
            if (to == here.idx && !r.skip && kept == null
                    && (both || Control.map().loop(to) || on(Control.journal(), data, t, r, to, end, own) >= FAR)) {
                double best = FAR;
                int q = -1, nose = -1;
                for (TrackMap.Cluster track : Control.map().clusters) {
                    if (track.idx == to || Control.map().loop(track.idx)
                            || Control.map().net.berths.get(track.idx).length() < whole
                            || !Control.free(track.idx, t.train) || !Swap.harmless(data, track)) {
                        continue;
                    }
                    for (int f = 0; f < 2; f++) {
                        int z = f;
                        double v = Control.journal().distance(t.train.toString(), Set.of(track.idx), b -> z);

                        if (v < best && (v += (track.marks.stream().anyMatch(m -> m.station() != null) ? 5000 : 0)
                                + on(Control.journal(), data, t, r, track.idx, f, own)) < best) {
                            best = v;
                            q = track.idx;
                            nose = f;
                        }
                    }
                }
                if (q >= 0) {
                    r.rest = Control.map().net.berths.get(q).name();
                    return go(data, t, r, r.rest, "-@" + ids + " " + r.wagons, nose);
                }
            }
            if (both) return fail(data, t, r, kept, "other wagons are already on that track");
            int face = to == here.idx ? -1 : side(here.idx, end, whole, to, own, kept);
            return go(data, t, r, r.rest, "-@" + ids + " " + r.wagons, face);
        }
        if (kept != null) return go(data, t, r, kept.at, "+" + r.keep + "|-@" + ids + " " + r.keep, -1);
        int rest = Control.map().berth(left != null ? left.at : r.rest);
        if (rest < 0) return fail(data, t, r, null, "no track for the extra wagons");

        TrackMap m = Control.map();
        Journal j = Control.journal();

        double[] ways = j.ways(here.idx, end, whole, true, false);

        Journal after = j.copy();
        if (left == null) after.stand("rest", t.owner.toString(), m.net.berths.get(rest).name(), 0);
        Set<String> depots = Rescue.depots(data, t.owner);
        double best = 1e15;
        TrackMap.Cluster to = null;
        int face = -1;
        for (TrackMap.Cluster track : m.clusters) {
            if (track.idx == rest || m.net.berths.get(track.idx).length() < whole
                    || !Control.free(track.idx, t.train)) {
                continue;
            }

            boolean busy = !depots.contains(track.place)
                    && !track.place.equals(m.clusters.stream()
                        .filter(c -> c.idx == rest)
                        .findFirst()
                        .map(c -> c.place)
                        .orElse(""))
                    && track.marks.stream().anyMatch(z -> z.station() != null);
            for (int f = 0; f < 2; f++) {
                double v = track.idx == here.idx ? f == end ? 0 : 1e16 : ways[2 * track.idx + f];
                if (busy) v += needed(data, t, track.place) ? 5000 : 800;
                if (m.loop(track.idx)) v += 5000;
                if (v >= best) continue;
                double back = Double.POSITIVE_INFINITY;
                for (int e = 0; e < 2; e++) {
                    if (left == null || left.open == e) {
                        back = Math.min(back, j.round(track.idx, f, own, rest, e, true));
                    }
                }

                if ((v += 2 * back) >= best || track.idx != here.idx && !Swap.harmless(data, track)) {
                    continue;
                }
                if (Math.min(on(after, data, t, r, track.idx, 0, whole),
                        on(after, data, t, r, track.idx, 1, whole)) >= FAR && (v += SHUT) >= best) {
                    continue;
                }
                best = v;
                to = track;
                face = f;
            }
        }
        if (to == null) return fail(data, t, r, null, "no free track nearby");
        return go(data, t, r, m.net.berths.get(to.idx).name(), "-@" + ids + " " + r.keep, to.idx == here.idx ? -1
                : face);
    }

    private static boolean needed(DispatchData data, TrainRec train, String place) {
        for (TrainRec o : data.trains.values()) {
            if (o != train) {
                for (Run r = o.run; r != null; r = r.back) {
                    for (int i = Math.max(0, r.stop); i < r.stops.size(); i++) {
                        if (place.equals(Control.map().place(r.stops.get(i)))) return true;
                    }
                }
            }
        }
        return false;
    }

    private static final Set<Run> SIDED = Collections.newSetFromMap(new WeakHashMap<>());
    private static final double STEP = 2500;

    static boolean easier(TrainRec train, WagonRec wagons, double farther) {
        Run r = train.run, s = r == null ? null : r.back;
        if (r == null || !r.pick || s == null || !s.sort || !s.ops.isEmpty()
                || Collections.disjoint(s.only, wagons.cars) || !SIDED.add(r)) {
            return false;
        }
        List<SableTrain> l = Yard.order(wagons);
        if (l == null || l.size() < 2) return false;

        if (!s.only.containsAll(wagons.cars)) {
            long mine = wagons.cars.stream().filter(s.only::contains).count();
            double whole = Yard.own(train) + Shunt.len(wagons) / wagons.cars.size() * mine;
            DispatchData d = Service.data();
            int at = Control.map().berth(wagons.at);
            if (at < 0 || !(on(Control.journal(), d, train, s, at, 1 - wagons.open, whole) < FAR)) {
                return false;
            }
            if (!(on(Control.journal(), d, train, s, at, wagons.open, whole) < FAR)) return true;
        }
        List<Boolean> a = new ArrayList<>(l.stream().map(x -> s.only.contains(x.id())).toList()),
                b = new ArrayList<>(a);
        Collections.reverse(b);
        return STEP * (legs(a) - legs(b)) > farther;
    }

    static int legs(List<Boolean> l) {
        int n = l.size(), runs = 0;
        while (n > 0 && l.get(n - 1)) n--;
        for (int i = 0; i < n; i++) {
            if (i == 0 || l.get(i) != l.get(i - 1)) runs++;
        }
        return runs < 2 ? 0 : runs / 2 * 2 + 1;
    }

    private static final double FAR = 1e15;
    private static final double SHUT = 100000;

    private static double on(Journal journal, DispatchData data, TrainRec train, Run run, int from, int end,
            double own) {
        Run n = run.back;
        Shunt.Op o = n == null || n.sort ? null : Shunt.op(n, n.stop);
        WagonRec w = o == null || !o.take() ? null : data.wagons(o.name(), train.owner);
        if (w != null && Control.map().berth(w.at) >= 0) {
            return Control.map().berth(w.at) == from ? 0
                    : journal.round(from, end, own, Control.map().berth(w.at), w.open, true);
        }
        String place = n == null || n.sort ? null : Control.map().place(n.stops.get(n.stop));
        double best = on(journal, place, from, end, own);
        if (best < FAR || place == null) return best;

        Journal c = journal.copy();
        for (int b : Control.map().net.place(place)) {
            if (b != from && Control.laid(data, b)) c.unpark(Control.map().net.berths.get(b).name());
        }
        return on(c, place, from, end, own);
    }

    private static double on(Journal journal, String place, int from, int end, double own) {
        double[] ways = journal.ways(from, end, own, true);
        double best = Double.POSITIVE_INFINITY;
        for (int b = 0; b < ways.length / 2; b++) {
            if (place == null ? b != from : Control.map().net.place(place).contains(b)) {
                best = b == from ? 0 : Math.min(best, Math.min(ways[2 * b], ways[2 * b + 1]));
            }
        }
        return best;
    }

    private static int side(int from, int end, double whole, int to, double own, WagonRec kept) {
        Journal j = Control.journal();
        int door = j.net.door(to), w = kept == null ? -1 : Control.map().berth(kept.at);
        if (door >= 0 || w < 0) return door;
        double[] ways = j.ways(from, end, whole, true);
        double best = 1e15;
        int r = -1;
        for (int f = 0; f < 2; f++) {
            double v = ways[2 * to + f] + j.round(to, f, own, w, kept.open, true);
            if (v < best) {
                best = v;
                r = f;
            }
        }
        return r;
    }

    private static double length(Flip.Head head, int cars) {
        double r = 0;
        for (int i = 1; i < 2 * cars; i++) r += head.wheel(i).distanceTo(head.wheel(i - 1));
        return r;
    }

    private static boolean go(DispatchData data, TrainRec train, Run run, String at, String op, int face) {
        TrackMap.Cluster track = Control.cluster(at);
        if (track == null) return false;
        done(run);
        run.stop = 0;
        run.stops.set(0, track.place);
        run.ops.add(op);
        run.spot = at;
        run.face = face;
        data.setDirty();
        Service.LOG.info("Train {}: sorting wagons, '{}': {}", train.name, track.place, op.replaceAll("@\\S+", ""));
        return true;
    }

    private static boolean fail(DispatchData data, TrainRec t, Run r, WagonRec kept, String why) {
        if (kept != null) return false;
        Service.LOG.info("Train {}: cannot pick the wagons: {}", t.name, why);
        SableTrain car = Loco.train(t.train);
        if (car != null) {
            TrainStatusChat.cannotContinue(car, Component.translatable("kreiat_dispatch.build.no_sort", t.name));
        }
        t.run = r.skip ? r.back : null;

        if (r.skip && t.run != null) t.run.whole = true;
        data.setDirty();
        return true;
    }

    static String free(DispatchData data, TrainRec train, String s) {
        String r = s;
        for (int i = 2; named(data, train.owner, r); i++) r = s + " " + i;
        return r;
    }

    static boolean named(DispatchData data, UUID owner, String s) {
        if (data.wagons(s, owner) != null) return true;
        for (TrainRec train : data.trains.values()) {
            if (train.owner.equals(owner)) {
                for (Run r = train.run; r != null; r = r.back) {
                    for (String o : r.ops) {
                        for (String q : o.split("\\|")) {
                            Shunt.Op op = Shunt.Op.parse(q);
                            if (op != null && op.name().equalsIgnoreCase(s)) return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static final Set<Run> FREED = Collections.newSetFromMap(new WeakHashMap<>());

    private static boolean trapped(DispatchData data, TrainRec t, Run r) {
        if (r.arrivedAt >= 0 || r.act || Service.now % 40 != 0 || FREED.contains(r) || !ready(t, Loco.train(t.train))) {
            return false;
        }
        var why = Control.reason(t);
        TrackMap.Cluster here = Control.cluster(t.at);
        if (why == null || why.why() != Journal.Why.NO_WAY || here == null) return false;

        Shunt.Op o = Shunt.op(r, r.stop);
        WagonRec next = o == null || !o.take() ? null : data.wagons(o.name(), t.owner);
        if (next != null && next.around == null
                && Shunt.reach(Control.journal(), t.train.toString(), next.id.toString(), 1 - next.open)) {
            return false;
        }
        WagonRec side = squeezed(data, t, here);

        boolean last = !r.home && Sweep.stuck(t);
        for (WagonRec w : data.wagons.values()) {
            if (!w.put || last || w == side) {
                if (w == side || w.around == null && w.owner.equals(t.owner)
                        && Control.journal().doors(t.train.toString(), w.id.toString(), w.open).contains(here.idx)
                        && Control.journal().behind(t.train.toString(), w.id.toString(), w.open)
                        && (Control.map().berth(w.at) == here.idx || opens(t, r, w))) {
                    if (Shunt.taker(data, w) != null) continue;
                    FREED.add(r);

                    for (Run q = r; q.back != null; q = q.back) {
                        if (q.back.pick && q.back.ops.get(0).equals("+" + w.name) && q.back.back != null
                                && q.back.back.sort && q.back.back.back != null) {
                            q.back = q.back.back.back;
                            break;
                        }
                    }
                    Run pick = new Run();
                    pick.owner = t.owner;
                    pick.pick = true;
                    pick.stops.add(Control.cluster(w.at).place);
                    pick.ops.add("+" + w.name);
                    pick.back = run(t, w.cars, "", w.name);
                    pick.back.back = r;
                    t.run = pick;
                    data.setDirty();
                    Service.LOG.info("Train {}: wagons '{}' block the way out, moving them", t.name, w.name);
                    Control.begin(data, t);
                    return true;
                }
            }
        }
        return false;
    }

    private static WagonRec squeezed(DispatchData data, TrainRec t, TrackMap.Cluster here) {
        List<WagonRec> l = data.wagons.values()
                .stream()
                .filter(w -> w.around == null && w.owner.equals(t.owner) && Control.map().berth(w.at) == here.idx)
                .toList();
        if (l.size() != 2 || Control.end(l.get(0), here.idx) == Control.end(l.get(1), here.idx)) {
            return null;
        }
        Set<Integer> out = new HashSet<>();
        for (TrackMap.Cluster track : Control.map().clusters) {
            if (track.idx != here.idx) out.add(track.idx);
        }
        WagonRec best = null;
        double least = 1e15;
        for (WagonRec w : l) {
            WagonRec o = l.get(w == l.get(0) ? 1 : 0);
            Journal c = Control.journal().copy();
            String id = t.train.toString(), at = Control.map().net.berths.get(here.idx).name();
            c.unpark(at);
            try {
                c.stand(o.id.toString(), o.owner.toString(), at, Control.end(o, here.idx));
            } catch (IllegalStateException e) {
                continue;
            }
            c.resize(id, t.length + Shunt.len(w));
            double v = c.distance(id, out) + (w.put ? 1e6 : 0);
            if (v < least) {
                least = v;
                best = w;
            }
        }
        return best;
    }

    private static boolean together(DispatchData data, TrainRec train, Run r, TrackMap.Cluster here, List<UUID> l) {
        Run n = r.back;
        if (n == null || n.sort || n.stop >= n.stops.size() || Control.map().berth(r.rest) != here.idx
                || !here.place.equals(Control.map().place(n.stops.get(n.stop)))) {
            return false;
        }
        Shunt.Op o = Shunt.op(n, n.stop);
        if (o == null || o.take() || o.cars() == null || n.ops.get(n.stop).contains("|")) return false;
        for (UUID u : l) {
            if (!r.only.contains(u) && !o.cars().contains(u)) return false;
        }
        n.ops.set(n.stop, "-@" + String.join(",", l.stream().map(UUID::toString).toList()) + " " + o.name());
        n.arrivedAt = -1;
        n.looked = "";
        n.dry = false;
        train.run = n;
        data.setDirty();
        Service.LOG.info("Train {}: there are wagons at '{}' already, leaving mine with them", train.name, here.place);
        return true;
    }

    private static boolean opens(TrainRec t, Run run, WagonRec wagons) {
        TrackMap m = Control.map();
        String place = run.stop < run.stops.size() ? m.place(run.stops.get(run.stop)) : null;
        TrackMap.Cluster track = Control.cluster(wagons.at);
        if (place == null || track == null) return false;
        Journal c = Control.journal().copy();
        c.unpark(m.net.berths.get(track.idx).name());
        return !Double.isInfinite(c.distance(t.train.toString(), m.net.place(place)));
    }

    private static boolean leaves(DispatchData data, TrainRec t, Run r) {
        if (r.arrivedAt >= 0 || r.whole || r.pick || r.act || Stock.pending(t, r, r.stop)) return false;
        Shunt.Op o = Shunt.op(r, r.stop);
        SableTrain car = Loco.train(t.train);
        if (o == null || o.cars() == null || !ready(t, car)) return false;
        Flip.Head a = Flip.head(car);
        if (a == null) return false;
        List<UUID> l = row(a);
        int n = 0;
        for (UUID u : l) {
            if (o.cars().contains(u)) n++;
        }
        if (n == 0 || l.subList(l.size() - n, l.size()).stream().allMatch(o.cars()::contains)) return false;
        String place = Control.map().place(r.stops.get(r.stop));
        if (place == null) return false;

        String at = null;
        double least = Double.POSITIVE_INFINITY;
        for (int b : Control.map().net.place(place)) {
            Net.Berth berth = Control.map().net.berths.get(b);
            double far = berth.name().equals(t.at) ? 0 : Control.journal().distance(t.train.toString(), Set.of(b));
            if (berth.length() >= t.length && Control.free(b, t.train) && far < least) {
                least = far;
                at = berth.name();
            }
        }
        if (at == null) return false;
        Run s = run(t, o.cars(), at, free(data, t, o.name()));
        s.skip = true;
        s.back = r;
        t.run = s;
        data.setDirty();
        return true;
    }

    static Set<Integer> doors(Run run) {
        if (!run.sort || run.spot.isEmpty() || run.ops.isEmpty() || run.ops.get(0).startsWith("+")) {
            return null;
        }
        int b = Control.map().berth(run.spot);
        return b < 0 ? null : Set.of(b);
    }

    static int facing(DispatchData data, TrainRec t, Shunt.Op op, int b) {
        WagonRec w = data.wagons(op.name(), t.owner);
        SableTrain car = Loco.train(t.train);
        Flip.Head a = w == null ? null : Flip.head(car);
        int to = w == null ? -1 : Control.map().berth(w.at);
        if (to < 0 || to == b || bare(a) && (t.run != null && t.run.sort || Flip.nose(car) == null)) {
            return -1;
        }
        return near(t, w, to, b).face;
    }

    private record Near(int face, double cost) {}

    private static Near near(TrainRec t, WagonRec wagons, int to, int b) {
        String id = t.train.toString();
        int r = -1;
        double best = Double.POSITIVE_INFINITY;
        for (Net.Leg leg : Control.map().net.legs) {
            if (leg.from() == b && leg.to() == to && leg.toEnd() == wagons.open
                    && (!leg.pull() || t.length <= leg.room())) {
                int f = leg.pull() ? leg.fromEnd() : 1 - leg.fromEnd();
                double v = Control.journal().distance(id, Set.of(b), z -> f) + Control.journal().hop(id, leg);
                if (v < best || r < 0) {
                    best = v;
                    r = f;
                }
            }
        }
        return new Near(r, best);
    }

    private static final double OTHER = 4000;

    private record Doors(Object journal, WagonRec w, String at, int open, long until, Set<Integer> r) {}

    private static final Map<UUID, Doors> DOORS = new HashMap<>();

    static Set<Integer> doors(TrainRec t, WagonRec wagons, Set<Integer> all) {
        int to = Control.map().berth(wagons.at);
        if (to < 0 || all.isEmpty() || bare(Flip.head(Loco.train(t.train)))) return all;
        String id = t.train.toString(), wid = wagons.id.toString();

        boolean nose = all.contains(to) && !Control.journal().behind(id, wid, wagons.open);
        if (all.contains(to) && !nose || !nose && all.size() < 2) return all;
        Set<Integer> own = all;
        if (nose && (all = Control.journal().around(id, wid, wagons.open)).isEmpty()) return own;
        Doors was = DOORS.get(t.train);
        if (was != null && was.journal == Control.journal() && was.w == wagons && was.open == wagons.open
                && was.at.equals(t.at) && Service.now < was.until && (nose || all.containsAll(was.r))) {
            return was.r;
        }
        Map<Integer, Double> cost = new TreeMap<>();
        for (int b : all) cost.put(b, near(t, wagons, to, b).cost);
        double best = Collections.min(cost.values());
        Set<Integer> r = new TreeSet<>(all);
        if (best < Double.POSITIVE_INFINITY) {
            r.removeIf(b -> cost.get(b) > best + OTHER);
        } else if (nose) r = own;
        DOORS.put(t.train, new Doors(Control.journal(), wagons, t.at, wagons.open, Service.now + 40, r));
        return r;
    }

    static boolean away(TrainRec t, WagonRec wagons) {
        if (Control.journal() == null || Control.map() == null || !Control.placed(t.train)) return false;
        int to = Control.map().berth(wagons.at);
        Set<Integer> own = Control.journal().doors(t.train.toString(), wagons.id.toString(), wagons.open);

        return !own.contains(to) || !doors(t, wagons, own).contains(to);
    }

    static boolean bare(Flip.Head head) {
        return head == null || head.together() >= head.order().size();
    }

    static double stop(TrainRec train, Net.Leg leg) {
        if (train.run == null || !train.run.sort || train.run.ops.isEmpty()) return Double.NaN;
        TrackMap.Cluster track = null;
        for (TrackMap.Cluster q : Control.map().clusters) {
            if (q.idx == leg.to()) track = q;
        }
        if (track == null) return Double.NaN;

        Shunt.Op o = Shunt.op(train.run, train.run.stop);
        if (o != null && !o.take() && train.run.spot.equals(Control.map().net.berths.get(track.idx).name())
                && train.run.spot.equals(train.run.rest)) {
            return Double.NaN;
        }

        int sense = leg.toEnd() == 1 ? -1 : 1;
        return track.inside(sense > 0 ? track.left : track.right, sense, train.length + 12);
    }

    static Component state(TrainRec train) {
        if (train.run == null || !train.run.sort) return null;

        if (train.legs.isEmpty() && train.run.arrivedAt < 0) {
            var why = Control.reason(train);
            if (why != null) {
                switch(why.why()) {
                    case TRACK_BUSY, ONCOMING, WOULD_JAM, OTHERS_TURN, EMERGENCY, NO_WAY, NO_TRACK ->
                        {
                            return null;
                        }
                    default ->
                        {}
                }
            }
        }
        return Component.translatable("kreiat_dispatch.why.sort");
    }

    private Sort() {}
}
