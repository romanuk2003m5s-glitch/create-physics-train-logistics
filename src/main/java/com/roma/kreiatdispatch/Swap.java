package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.roma.kreiatdispatch.DispatchData.*;
import java.util.*;
import kreiat.dispatch.core.Journal;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * The helper wagon has to be right behind the locomotive.
 */
final class Swap {
    static final int MID = 1, LAST = 2;

    static boolean wanted(TrainRec o) {
        HelpRec h = Rescue.fresh(o);
        Run r = o.run;
        if (h == null || r == null || r.tug != null || r.help != null || r.home || !r.ops.isEmpty()
                || !r.clean.isEmpty() || !r.fuel.isEmpty()) {
            return false;
        }
        SableTrain y = Loco.train(o.train);
        if (y == null) return false;
        Flip.Head a = Flip.head(y);
        if (a != null && Rescue.cars(h.tractor.train).contains(a.car(0).id()) && a.together() < a.order().size()) {
            return true;
        }
        if (!Loco.partial(y)) Rescue.tried(h);
        return false;
    }

    static boolean inside(SableTrain y, HelpRec help) {
        Flip.Head a = Flip.head(y);
        if (a == null || a.together() == a.order().size() || help.tractor.cars.contains(a.car(0).id())) {
            return false;
        }
        for (int i = 1; i < a.together(); i++) {
            if (help.tractor.cars.contains(a.car(i).id())) return true;
        }
        return false;
    }

    static boolean start(DispatchData data, TrainRec o, SableTrain y, HelpRec help, boolean off) {
        Rescue.tried(help);
        TrackMap m = Control.map();
        TrackMap.Cluster track = Control.cluster(o.at);
        Flip.Head a = Flip.head(y);
        if (m == null || track == null || a == null || Control.journal() == null
                || Control.standing(SableScheduleRuntime.consistCars(y)) != track.idx) {
            return false;
        }
        int n = Rescue.cars(help.tractor.train).size(), all = a.together();
        if (!off && (all - n == 1 && !Flip.pulls(a.car(n)) || !Loco.twoCabs(y))) return false;
        double whole = Math.ceil(run(a, 0, all)) + 8, own = off ? 0 : Math.ceil(run(a, n, all)) + 8;
        double mine = Dock.along(track, a.wheel(0))[0], other = Dock.along(track, a.wheel(a.wheels().size() - 1))[0];
        int end = mine > other ? 1 : 0;
        if (off && help.wagon) return drop(data, o, help, a, track, end, whole, n);
        record Way(TrackMap.Cluster c, double d) {}
        double[] ways = Control.journal().ways(track.idx, end, whole);
        List<Way> l = new ArrayList<>();
        for (TrackMap.Cluster q : m.clusters) {
            if (q != track && m.net.berths.get(q.idx).length() >= whole && Control.free(q.idx, o.train)) {
                double far = Math.min(ways[2 * q.idx], ways[2 * q.idx + 1]);
                if (far < 1e15) l.add(new Way(q, far));
            }
        }
        l.sort(Comparator.comparingDouble(Way::d));
        TrackMap.Cluster to = null;
        double best = Double.POSITIVE_INFINITY;
        for (Way way : l) {
            if (2 * way.d >= best) break;
            double v = 2 * way.d + (!off
                    ? Flip.room(m, way.c, own, track.idx, o.train)
                        + (Rescue.carrying(o) && !Rescue.exits(data, Rescue.carrier(data, o), way.c) ? 1e6 : 0)
                    : Rescue.exits(data, help, way.c) ? 0 : Double.POSITIVE_INFINITY);
            if (v < best) {
                best = v;
                to = way.c;
            }
        }
        if (to == null) {
            Service.LOG.info("Train {}: no room to {} helper {}, leaving it as is", o.name, off ? "uncouple"
                    : "put behind the locomotive", help.tractor.name);
            return false;
        }
        go(data, o, help, track, to, off, "");
        Service.LOG.info("Train {}: to {} helper {} I leave the wagons and go to '{}' ({} blocks there and back)", o.name, off
                ? "uncouple" : "put behind the locomotive", help.tractor.name, to.place, Math.round(best));
        return true;
    }

    private static void go(DispatchData data, TrainRec o, HelpRec help, TrackMap.Cluster track, TrackMap.Cluster to,
            boolean off, String mid) {
        List<UUID> own = new ArrayList<>();
        Flip.Head q = Flip.head(Loco.train(o.train));
        if (q != null) {
            for (int i = q.together(); i < q.order().size(); i++) {
                if (!q.car(i).id().equals(help.tractor.train)) own.add(q.car(i).id());
            }
        }
        String s = Rescue.called(own, "kreiat_dispatch.build.wagons"), name = s;
        for (int i = 2; data.wagons(name, o.owner) != null; i++) name = s + " " + i;
        Run r = new Run();
        r.owner = o.owner;
        r.tug = help.tractor.train;
        r.off = off;
        r.stops.addAll(List.of(track.place, to.place, track.place));
        r.ops.addAll(List.of("-0 " + name, mid, "+" + name));
        r.flip = Control.map().net.berths.get(to.idx).name();
        r.back = o.run;
        o.run = r;
        data.setDirty();
        Control.rebuild();
    }

    private static final double DEPOT = 4000;

    private static boolean drop(DispatchData data, TrainRec o, HelpRec help, Flip.Head head, TrackMap.Cluster track,
            int end, double whole, int n) {
        TrackMap m = Control.map();
        Journal j = Control.journal();
        Set<String> depots = Rescue.depots(data, o.owner);
        int all = head.together();
        double own = Math.ceil(run(head, 0, all - n)) + 8, best = 1e15;
        double[] ways = j.ways(track.idx, end, whole);
        TrackMap.Cluster to = null;
        int face = -1;
        for (TrackMap.Cluster q : m.clusters) {
            boolean depot = depots.contains(q.place);
            if (q == track || m.net.berths.get(q.idx).length() < whole || !Control.free(q.idx, o.train)
                    || !depot && q.marks.stream().anyMatch(z -> z.station() != null)) {
                continue;
            }

            for (int f = 0; f < 2; f++) {
                double v = ways[2 * q.idx + f] + (depot ? 0 : DEPOT);
                if (v >= best || (v += j.round(q.idx, f, own, track.idx, end)) >= best || !harmless(data, q)) {
                    continue;
                }
                best = v;
                to = q;
                face = f;
            }
        }
        if (to == null) {
            Service.LOG.info("Train {}: nowhere to leave helper {}, going on together", o.name, help.tractor.name);
            return false;
        }
        String name = help.tractor.name;
        for (int i = 2; data.wagons(name, o.owner) != null; i++) name = help.tractor.name + " " + i;
        go(data, o, help, track, to, true, "-" + (all - n + 1) + " " + name);
        o.run.face = face;
        Service.LOG.info("Train {}: helper '{}' is no longer needed, taking it to '{}'{}", o.name, name, to.place,
                m.net.blind(to.idx) ? ", backing in" : "");
        return true;
    }

    static boolean harmless(DispatchData data, TrackMap.Cluster track) {
        return harmless(data, track, null);
    }

    static boolean harmless(DispatchData data, TrackMap.Cluster track, java.util.UUID own) {
        TrackMap m = Control.map();
        Journal j = Control.journal(), c = j.copy();
        boolean stands = false;
        try {
            c.park("tug", "", m.net.berths.get(track.idx).name());
        } catch (IllegalStateException e) {
            if (own == null || !Control.free(track.idx, own)) return false;
            stands = true;
        }
        for (TrainRec t : data.trains.values()) {
            if (t.run != null && Control.placed(t.train)) {
                for (String s : t.run.stops) {
                    String p = m.place(s);
                    if (p != null && !t.train.equals(own)
                            && Double.isInfinite(stands ? j.past(t.train.toString(), m.net.place(p), track.idx)
                                : c.distance(t.train.toString(), m.net.place(p)))
                            && !Double.isInfinite(j.distance(t.train.toString(), m.net.place(p)))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static double run(Flip.Head head, int from, int to) {
        double r = 0;
        for (int i = 2 * from + 1; i < 2 * to; i++) r += head.wheel(i).distanceTo(head.wheel(i - 1));
        return r;
    }

    static Flip.Head front(TrainRec train, SableTrain car) {
        Run r = train.run;
        if (r != null && r.tug != null && r.off && r.face >= 0 && r.stop == MID) {
            Set<UUID> tug = Rescue.cars(r.tug);
            List<SableTrain> order = new ArrayList<>();
            List<Vec3> v = Dock.wheels(car, order);
            if (order.size() > tug.size() && v.size() == 2 * order.size()
                    && tug.contains(order.get(0).id()) != tug.contains(order.get(order.size() - 1).id())) {
                return new Flip.Head(!tug.contains(order.get(0).id()), order, v, order.size());
            }
        }
        return Flip.nose(car);
    }

    static Set<Integer> doors(TrainRec train, Run run) {
        int b = Control.map().berth(run.flip.isEmpty() ? train.at : run.flip);
        return b < 0 ? null : Set.of(b);
    }

    static boolean work(DispatchData data, TrainRec train, Run run, int n, long now) {
        if (n == MID && !run.flip.isEmpty()) {
            if (!run.off) {
                Flip.work(data, train, run, now);
            } else if (!Rescue.leaving(train, run.tug)) {
                run.flip = "";
                data.setDirty();
            }
            return false;
        }

        if (n == MID && !run.off && Rescue.carrying(train)) return false;
        if (!Shunt.work(data, train, run, n, now, true) || !Shunt.work(data, train, run, n, now, false)) {
            return false;
        }
        run.did = 0;
        data.setDirty();
        if (n < LAST) {
            run.stop = n + 1;
            return true;
        }
        Service.LOG.info("Train {}: the wagons are coupled again", train.name);
        back(train);
        return true;
    }

    static void back(TrainRec train) {
        train.run = train.run.back;
        if (train.run != null) {
            train.run.arrivedAt = -1;
            train.run.looked = "";
            train.run.dry = false;
        }
    }

    static boolean lost(DispatchData data, TrainRec train) {
        Run r = train.run;
        return r != null && r.tug != null && r.stop == LAST && r.did == 0 && Shunt.waits(data, train, r, LAST);
    }

    static Component state(TrainRec train) {
        return train.run == null || train.run.tug == null ? null
                : Component.translatable("kreiat_dispatch.why.tug" + (train.run.off ? ".off" : ""));
    }
}
