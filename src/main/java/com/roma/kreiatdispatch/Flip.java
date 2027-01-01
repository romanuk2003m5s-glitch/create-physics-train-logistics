package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.ConnectorDetachers;
import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.roma.kreiatdispatch.DispatchData.*;
import com.simibubi.create.content.trains.station.GlobalStation;
import java.util.*;
import kreiat.dispatch.core.Journal;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * The locomotive should lead.
 */
final class Flip {
    private static final double BEFORE = 7, PUSH = 2.5, JOINT = 1, BACK = 14;
    private static final int TRIES = 5, STALL = 200, CALM = 40;
    private static final double LEAST = 500;
    private static final double LIMIT = 3000;
    private static final int PATIENCE = 1200, REFUSE = 6000;
    private static final int MOST = 2;
    private static final double FAST = 0.6;

    private static final class Job {
        int stage, tries, rounds;
        long since, next, stall, cut;
        Vec3 was;
        double asked = Double.NaN, lack;
        TrackMap.Road road;
        GlobalStation mark;
        Vec3 to;
        boolean last, both;
        UUID key;
        Component why;
    }

    private static final Map<UUID, Job> JOBS = new HashMap<>();
    private static final Map<UUID, Long> REFUSED = new HashMap<>();

    private static final class Seen {
        Journal journal;
        Run run;
        int stop, times;
        String at;
    }

    private static final Map<UUID, Seen> SEEN = new HashMap<>();

    static void forget() {
        JOBS.clear();
        REFUSED.clear();
        SEEN.clear();
    }

    static void drop(UUID t) {
        JOBS.remove(t);
        REFUSED.remove(t);
        SEEN.remove(t);
    }

    private static Job job(TrainRec t) {
        return JOBS.computeIfAbsent(t.train, k -> new Job());
    }

    record Head(boolean first, List<SableTrain> order, List<Vec3> wheels, int together) {

        SableTrain car(int i) {
            return order.get(first ? i : order.size() - 1 - i);
        }

        Vec3 wheel(int i) {
            return wheels.get(first ? i : wheels.size() - 1 - i);
        }

        SableTrain lead() {
            return order.get(first ? 0 : order.size() - 1);
        }

        SableTrain tail() {
            return order.get(first ? order.size() - 1 : 0);
        }

        int front(TrackMap.Cluster track) {
            double a = Dock.along(track, wheels.get(0))[0], z = Dock.along(track, wheels.get(wheels.size() - 1))[0];
            return (first ? a < z : z < a) ? 0 : 1;
        }
    }

    static Head head(SableTrain car) {
        if (car == null) return null;
        List<SableTrain> order = new ArrayList<>();
        List<Vec3> v = Dock.wheels(car, order);
        if (order.size() < 2 || v.size() != 2 * order.size()) return null;
        Map<UUID, Integer> no = Loco.numbers(car);
        int a = together(no, order), z = together(no, order.reversed());
        return a > 0 == z > 0 ? null : new Head(a > 0, order, v, Math.max(a, z));
    }

    static Head nose(SableTrain car) {
        if (car == null) return null;
        List<SableTrain> order = new ArrayList<>();
        List<Vec3> v = Dock.wheels(car, order);
        if (order.isEmpty() || v.size() != 2 * order.size()) return null;
        for (SableTrain c : order) {
            if (!pulls(c)) return null;
        }
        int f = facing(order, v);
        return f < 0 ? null : new Head(f == 0, order, v, order.size());
    }

    private static int facing(List<SableTrain> order, List<Vec3> v) {
        Map<UUID, Integer> no = Loco.numbers(order.get(0));
        for (int i = 0; i < order.size(); i++) {
            if (no.getOrDefault(order.get(i).car().subLevelId(), 0) == 1 || order.size() == 1) {
                Vec3 s = Loco.driver(order.get(i));
                if (s == null) return -1;
                double a = s.distanceTo(v.get(2 * i)), z = s.distanceTo(v.get(2 * i + 1));
                return Math.abs(a - z) < 2 ? -1 : a < z ? 0 : 1;
            }
        }
        return -1;
    }

    static final double INWARD = 3000;

    static Head pair(TrainRec train, SableTrain car) {
        Set<UUID> tug = Rescue.cars(train.run.tug);
        List<SableTrain> order = new ArrayList<>();
        List<Vec3> v = Dock.wheels(car, order);
        int n = order.size() - tug.size();
        if (tug.isEmpty() || n < 1 || v.size() != 2 * order.size()) return null;
        boolean first = tug.contains(order.get(order.size() - 1).id());
        for (int i = 0; i < order.size(); i++) {
            if (tug.contains(order.get(i).id()) != (first ? i >= n : i < tug.size())) return null;
        }
        return new Head(first, order, v, n);
    }

    private static int together(Map<UUID, Integer> no, List<SableTrain> order) {
        boolean met = false;
        int n = 0;
        for (SableTrain c : order) {
            boolean lead = no.getOrDefault(c.car().subLevelId(), 0) == 1;
            if (!lead && !pulls(c)) break;
            met |= lead;
            n++;
        }
        return met ? n : 0;
    }

    static boolean pulls(SableTrain car) {
        var sub = car == null ? null : Loco.body(car);
        return car != null && Rescue.helper(car.id()) || sub != null && Cab.motor(sub);
    }

    static WagonRec of(TrainRec t) {
        DispatchData d = Service.data();
        if (d != null && t != null) {
            for (WagonRec w : d.wagons.values()) {
                if (t.train.equals(w.around)) return w;
            }
        }
        return null;
    }

    static boolean active(TrainRec train) {
        return of(train) != null;
    }

    static long began(TrainRec t) {
        Job job = JOBS.get(t.train);
        return job == null || job.cut <= 0 || !active(t) ? -1 : job.cut;
    }

    static boolean busy(TrainRec train, Set<UUID> now) {
        WagonRec wagons = of(train);
        if (wagons == null || !now.containsAll(train.cars)) return false;
        for (UUID u : now) {
            if (!train.cars.contains(u) && !wagons.cars.contains(u)) return false;
        }
        return true;
    }

    static boolean braking(TrainRec t) {
        Job job = JOBS.get(t.train);
        return job != null && job.stage == 3;
    }

    static boolean joining(TrainRec t) {
        Job job = JOBS.get(t.train);
        return job != null && job.stage == 2 && job.last && active(t);
    }

    static Set<Integer> doors(DispatchData data, TrainRec t, Run run, int n) {
        Journal j = Control.journal();
        if (n != run.stop || !run.ops.isEmpty() || run.help != null || j == null) {
            return Dock.doors(data, t, run, n);
        }
        String id = t.train.toString();
        if (!run.flip.isEmpty()) {
            int b = Control.map().berth(run.flip);
            if (b >= 0) return Set.of(b);
            run.flip = "";
        }
        Set<Integer> to = !t.legs.isEmpty() || j.moving(id) || j.hasGoal(id) || run.arrivedAt >= 0 ? null
                : decide(data, t, run, n, j, id);
        return to != null ? to : Dock.doors(data, t, run, n);
    }

    static boolean here(DispatchData data, TrainRec t, Run run, int n) {
        Journal j = Control.journal();
        String id = t.train.toString();
        if (n != run.stop || !run.ops.isEmpty() || run.help != null || run.tug != null || !run.flip.isEmpty()
                || run.arrivedAt >= 0 || j == null || !t.legs.isEmpty() || !Control.placed(t.train) || !j.hasGoal(id)
                || j.moving(id)) {
            return false;
        }
        return decide(data, t, run, n, j, id) != null;
    }

    private static Set<Integer> decide(DispatchData data, TrainRec t, Run r, int n, Journal j, String id) {
        Seen seen = SEEN.computeIfAbsent(t.train, k -> new Seen());
        if (seen.journal == j && seen.run == r && seen.stop == n && t.at.equals(seen.at)) return null;
        if (seen.run != r || seen.stop != n) seen.times = 0;
        seen.journal = j;
        seen.run = r;
        seen.stop = n;
        seen.at = t.at;
        if (Rescue.helped(t) || Shunter.works(t) || seen.times >= MOST
                || Service.time() < REFUSED.getOrDefault(t.train, 0L)) {
            return null;
        }
        SableTrain car = Loco.train(t.train);
        Head head = able(t, car);
        if (head == null) return null;
        TrackMap m = Control.map();
        double len = single(head);
        String place = m.place(r.stops.get(n));
        if (place == null) return null;
        Set<Integer> to = Dock.doors(data, t, r, n);
        int b = j.swap(id, to != null ? to : m.net.place(place), i -> {
            TrackMap.Cluster track = m.cluster(i >> 1);
            return track == null ? Double.POSITIVE_INFINITY : m.around(track, i & 1, len);
        }, LEAST, facing(head.order, head.wheels) == (head.first ? 0 : 1) ? INWARD : 0);
        if (b < 0) return null;
        seen.times++;
        r.flip = m.net.berths.get(b).name();
        data.setDirty();
        Service.LOG.info("Train {}: would have to run tail first from here, moving the locomotive to the other end at '{}'", t.name,
                m.net.berths.get(b).place());
        return Set.of(b);
    }

    private static Head able(TrainRec train, SableTrain car) {
        boolean tug = train.run != null && train.run.tug != null;
        if (car == null || Rescue.helped(train) && !tug || !Loco.twoCabs(car)) return null;
        Head h = tug ? pair(train, car) : head(car);
        if (h == null || h.together == 1 && !pulls(h.lead())) return null;
        List<Rescue.End> e = Rescue.ends(car);
        return e.size() == 2 && !Double.isNaN(e.get(0).tip()) && !Double.isNaN(e.get(1).tip()) ? h : null;
    }

    static double single(Head head) {
        double r = 0;
        for (int i = 1; i < 2 * head.together; i++) r += head.wheel(i).distanceTo(head.wheel(i - 1));
        return Math.ceil(r) + 8;
    }

    static void work(DispatchData data, TrainRec t, Run run, long now) {
        Job j = job(t);
        SableTrain x = Loco.train(t.train);
        if (now < j.next || x == null || Math.abs(x.speed()) > 0.001 || !t.legs.isEmpty()) return;
        j.next = now + 20;
        if (j.since == 0) j.since = now;
        Head head = able(t, x);
        TrackMap m = Control.map();
        TrackMap.Cluster track = Control.cluster(t.at);
        List<SableTrain> cars = SableScheduleRuntime.consistCars(x);
        if (head == null || track == null || !t.at.equals(run.flip) || Control.standing(cars) != track.idx) {
            refuse(data, t, run, "no way to do it");
            return;
        }
        j.why = Component.translatable("kreiat_dispatch.flip.wait");
        if (Loco.partial(x)) return;
        int n = head.together;
        Vec3 near = head.wheel(2 * n), far = head.wheel(head.wheels.size() - 1), out = head.wheel(0);
        List<TrackMap.Spot> from = new ArrayList<>();
        for (Rescue.End end : Rescue.ends(x)) {
            if (end.wheel().distanceToSqr(out) < 1) from.add(end.spot());
        }
        List<TrackMap.Road> l = roads(m, track, from, single(head), near, far, false, t.train);
        Set<Integer> way = new LinkedHashSet<>(List.of(track.idx));
        if (l != null) m.items(way, l);
        if (l == null || !Control.assist(t, t, List.copyOf(way))) {
            if (now - j.since > PATIENCE) refuse(data, t, run, "the way around is taken");
            return;
        }
        SableTrain last = head.car(n - 1), hook = head.car(n);
        Set<UUID> go = new LinkedHashSet<>();
        for (int i = 0; i < n; i++) go.add(head.car(i).id());
        WagonRec w = new WagonRec();
        w.id = UUID.randomUUID();
        w.name = "";
        w.owner = t.owner;
        w.ownerName = t.ownerName;
        w.dimension = t.dimension;
        w.at = t.at;
        w.around = t.train;
        w.full = t.length;
        w.gap = head.wheel(2 * n - 1).distanceTo(near);
        w.near = near;
        w.far = far;
        List<SableTrain> gone = new ArrayList<>();
        for (SableTrain q : cars) {
            if (!go.contains(q.id())) {
                w.cars.add(q.id());
                gone.add(q);
            }
        }
        w.chunks = TrainChunks.hold(x.level(), w.id, TrainChunks.wanted(hook, gone));
        Loco.clear(x);
        if (!ConnectorDetachers.decoupleBetween(x.level(), last.car().subLevelId(), hook.car().subLevelId())) {
            TrainChunks.release(w.id);
            refuse(data, t, run, "the coupling did not open");
            return;
        }
        data.wagons.put(w.id, w);
        Service.recar(t, go);
        t.aim = null;
        t.move = null;
        j.stage = 1;
        j.cut = now;
        j.why = null;
        data.setDirty();
        Control.rebuild();
        double way0 = 0;
        for (TrackMap.Road road : l) way0 += road.len();
        Service.LOG.info("Train {}: uncoupled the locomotive{}, way around {} blocks, {} moves", t.name, run.tug != null
                ? " from the helper wagon" : n > 1 ? " with the helper wagon" : "", Math.round(way0), l.size());
    }

    private static void refuse(DispatchData data, TrainRec t, Run run, String why) {
        run.flip = "";
        JOBS.remove(t.train);
        REFUSED.put(t.train, Service.time() + REFUSE);
        data.setDirty();
        Control.rebuild();
        Service.LOG.info("Train {}: cannot move the locomotive to the other end ({}), going as is", t.name, why);
    }

    static double room(TrackMap map, TrackMap.Cluster track, double length, int not, UUID train) {
        double r = 0;
        for (int f = 0; f < 2; f++) {
            double lo = f == 1 ? track.left : track.left + length + 2, hi = f == 1 ? track.right - length - 2
                    : track.right, no = Double.POSITIVE_INFINITY;
            if (hi <= lo) return no;
            List<TrackMap.Road> l =
                    map.around(List.of(new TrackMap.Spot(track.seg, f == 1 ? track.right : track.left, f == 1 ? 1
                        : -1)),
                    length, TrackMap.ROOM, track.seg, lo, hi, f == 1 ? new double[] {0, no} : new double[] {no, 0},
                    q -> q == track || q.idx != not && Control.free(q.idx, train), LIMIT);
            if (l == null) return no;
            double v = 600.0 * l.size();
            for (TrackMap.Road road : l) v += road.len();
            r = Math.max(r, v);
        }
        return r;
    }

    private static List<TrackMap.Road> roads(TrackMap map, TrackMap.Cluster track, List<TrackMap.Spot> from,
            double length, Vec3 near, Vec3 far, boolean both, UUID train) {
        double a = Dock.along(track, near)[0], z = Dock.along(track, far)[0], no = both ? 300
                : Double.POSITIVE_INFINITY;
        return map.around(from, length, TrackMap.ROOM, track.seg, Math.min(a, z), Math.max(a, z), a < z
                ? new double[] {no, 0} : new double[] {0, no}, q -> q == track || Control.free(q.idx, train), LIMIT);
    }

    private static List<TrackMap.Road> plan(Job job, TrainRec t, WagonRec wagons, SableTrain car) {
        TrackMap.Cluster track = Control.cluster(wagons.at);
        if (track == null) return null;
        List<TrackMap.Spot> from = new ArrayList<>();
        for (Rescue.End end : Rescue.ends(car)) from.add(end.spot());
        return from.size() < 2 ? null
                : roads(Control.map(), track, from, Control.length(car), wagons.near, wagons.far, job.both, t.train);
    }

    static List<Integer> way(TrainRec t) {
        WagonRec wagons = of(t);
        TrackMap.Cluster track = Control.cluster(wagons.at);
        SableTrain car = Loco.train(t.train);
        if (track == null || car == null) return null;
        Set<Integer> r = new LinkedHashSet<>(List.of(track.idx));
        List<UUID> now = new ArrayList<>();
        for (SableTrain q : SableScheduleRuntime.consistCars(car)) now.add(q.id());

        if (Collections.disjoint(now, wagons.cars)) {
            List<TrackMap.Road> l = plan(job(t), t, wagons, car);
            if (l == null) return null;
            Control.map().items(r, l);
        }
        return new ArrayList<>(r);
    }

    static void tick(DispatchData data) {
        long now = Service.time();
        for (WagonRec w : List.copyOf(data.wagons.values())) {
            if (w.around != null) {
                TrainRec train = data.trains.get(w.around);
                if (train != null) {
                    step(data, train, w, now);
                    continue;
                }

                data.wagons.remove(w.id);
                JOBS.remove(w.around);
                TrainChunks.release(w.id);
                data.setDirty();
                Control.rebuild();
            }
        }
    }

    private static void step(DispatchData data, TrainRec t, WagonRec w, long now) {
        SableTrain x = Loco.train(t.train);
        if (x == null || t.trouble.equals("loading")) return;
        Job j = job(t);
        List<SableTrain> cars = SableScheduleRuntime.consistCars(x);
        Set<UUID> all = new LinkedHashSet<>();
        for (SableTrain c : cars) all.add(c.id());
        boolean apart = Collections.disjoint(all, w.cars), still = Math.abs(x.speed()) < 0.001;
        if (j.stage == 1) {
            if (apart) {
                j.stage = 2;
                j.since = j.stall = now;
                Control.rebuild();
                return;
            }
            if (now - j.cut < 100) return;
            data.wagons.remove(w.id);
            TrainChunks.release(w.id);
            Service.recar(t, all);
            if (t.run != null) {
                refuse(data, t, t.run, "the coupling did not open");
            } else {
                JOBS.remove(t.train);
                Control.rebuild();
            }
            return;
        }
        if (!apart) {
            joined(data, t, w, x, j, cars, all, still, now);
            return;
        }
        if (j.stage != 2) {
            j.stage = 2;
            j.since = j.stall = now;
        }
        if (!t.trouble.isEmpty() && !t.trouble.startsWith("held:") && !t.trouble.equals("points")) return;
        j.key = SableScheduleRuntime.consistKey(x);
        if (!Control.placed(t.train)) {
            if (now - j.since > PATIENCE) j.both = true;
            return;
        }
        boolean ready = Cab.roll(t);
        if (Service.now % 5 != 0 || !ready) return;
        SableScheduleRuntime runtime = SableScheduleRuntime.forConsist(x);
        var c = x.car().carriage().center();
        if (c != null && (j.was == null || j.was.distanceTo(new Vec3(c.x, c.y, c.z)) > 0.3)) {
            j.was = new Vec3(c.x, c.y, c.z);
            j.stall = now;
        }

        if (now - j.stall >= STALL && runtime != null && runtime.state != SableScheduleRuntime.State.POST_TRANSIT
                && !t.trouble.equals("points")) {
            Loco.clear(x);
            j.was = null;
            j.since = now;
            return;
        }
        if (!still) {
            j.since = now;
            return;
        }
        if (now - j.since < 30
                || runtime != null && runtime.state != SableScheduleRuntime.State.POST_TRANSIT && now - j.since < 600) {
            return;
        }
        if (!here(w)) {
            j.why = Component.translatable("kreiat_dispatch.flip.lost");
            j.since = now;
            return;
        }
        List<TrackMap.Road> l = plan(j, t, w, x);
        List<Rescue.End> own = Rescue.ends(x);

        if (l == null || own.size() < 2 || !Control.has(t, l)) {
            if (now - j.since > 100) {
                j.since = now;
                Control.rebuild();
            }
            return;
        }
        TrackMap.Road road = l.get(0);
        TrackMap.Piece piece = road.pieces().get(0);
        Rescue.End lead = own.get(0), rear = own.get(1);
        if (rear.spot().seg() == piece.seg() && rear.spot().sense() == piece.sense()
                && Math.abs(rear.spot().at() - piece.from()) < 0.01) {
            lead = own.get(1);
            rear = own.get(0);
        }
        j.last = l.size() == 1;
        if (!j.last) {
            drive(data, t, x, j, road, road.len(), null, now);
            return;
        }
        Rescue.End host = null;
        SableTrain first = Loco.train(w.cars.iterator().next());
        if (first != null) {
            for (Rescue.End end : Rescue.ends(first)) {
                if (host == null || far(end, road) < far(host, road)) host = end;
            }
        }
        if (host == null || Double.isNaN(host.tip()) || Double.isNaN(lead.tip())) {
            j.why = Component.translatable("kreiat_dispatch.flip.lost");
            return;
        }
        double edge = road.len(), gap = host.tip() + lead.tip() + JOINT;
        if (j.tries == 0 && edge - gap > BEFORE + 3) {
            drive(data, t, x, j, road, edge - gap - BEFORE, host.wheel(), now);
            return;
        }
        if (!Double.isNaN(j.asked)) {
            j.lack = Math.clamp(j.lack + edge - j.asked - (edge < gap ? 0 : 0.5), 0, 12);
        }
        if (j.tries >= TRIES) {
            j.tries = 0;
            j.lack = 0;
            j.asked = Double.NaN;
            if (++j.rounds > 3) j.why = Component.translatable("kreiat_dispatch.flip.lost");

            TrackMap.Spot s = rear.spot();
            double end = Math.clamp(s.at() + s.sense() * BACK, 0, s.seg().len());
            TrackMap.Road back = new TrackMap.Road(List.of(new TrackMap.Piece(s.seg(), s.sense(), s.at(), end)), null);
            j.last = false;
            drive(data, t, x, j, back, back.len(), null, now);
            return;
        }
        j.tries++;
        j.asked = gap - PUSH - j.tries + 1;
        Service.LOG.info("Train {}: {} blocks to its wagons, creeping up ({})", t.name,
                Math.round((edge - gap) * 10) / 10.0, j.tries);
        drive(data, t, x, j, road, edge - j.asked + j.lack, host.wheel(), now);
    }

    private static boolean here(WagonRec wagons) {
        List<SableTrain> cars = Shunt.live(wagons);
        if (cars == null) return false;
        int b = Control.standing(cars);
        if (b < 0) return false;
        List<Vec3> v = Dock.wheels(cars.get(0), new ArrayList<>());
        if (v.size() < 2) return false;
        Vec3 a = v.get(0), z = v.get(v.size() - 1);
        boolean same = z.subtract(a).dot(wagons.far.subtract(wagons.near)) >= 0;
        Vec3 near = same ? a : z, far = same ? z : a;
        String at = Control.map().net.berths.get(b).name();
        if (at.equals(wagons.at) && near.distanceTo(wagons.near) < 1 && far.distanceTo(wagons.far) < 1) {
            return true;
        }
        Service.LOG.info("The wagons moved by {} blocks, planning the way around again",
                Math.round(near.distanceTo(wagons.near)));
        wagons.at = at;
        wagons.near = near;
        wagons.far = far;
        Service.data().setDirty();
        Control.rebuild();
        return true;
    }

    private static double far(Rescue.End end, TrackMap.Road road) {
        TrackMap.Spot spot = road.at(road.len());
        return end.wheel().distanceToSqr(spot.seg().pos(spot.at()));
    }

    private static void drive(DispatchData data, TrainRec train, SableTrain car, Job job, TrackMap.Road q, double by,
            Vec3 to, long now) {
        double over = Math.max(0, by - q.len());
        TrackMap.Spot spot = q.at(Math.min(by, q.len()));
        double at = Math.clamp(spot.at() + spot.sense() * over, 0, spot.seg().len());
        job.road = q;
        job.to = to;
        job.mark = TrackMap.point(spot.seg(),
                new TrackMap.Mark(UUID.randomUUID(), train.name, null, at, spot.sense(), false), at);
        job.since = job.stall = now;
        job.was = null;
        train.move = UUID.randomUUID();
        data.setDirty();
        Loco.creep(car, train.move, job.mark);
    }

    private static void joined(DispatchData data, TrainRec t, WagonRec w, SableTrain car, Job job,
            List<SableTrain> cars, Set<UUID> all, boolean still, long now) {
        if (job.stage != 3) {
            job.stage = 3;
            job.since = now;
            Service.LOG.info("Train {}: locomotive is back with its wagons, {} in total", t.name, cars.size());
        }
        if (!still) {
            job.since = now;
            return;
        }
        Loco.clear(car);
        if (job.key != null) Loco.clear(car, job.key);
        if (now - job.since < CALM || Loco.partial(car) || !all.containsAll(w.cars)) return;
        Service.recar(t, all);
        t.length = Math.ceil(Control.length(car));
        t.aim = null;
        t.move = null;
        t.legs.clear();
        t.at = w.at;
        data.wagons.remove(w.id);
        t.chunks = TrainChunks.hold(car.level(), t.train, TrainChunks.wanted(car, cars));
        TrainChunks.release(w.id);
        if (t.run != null) {
            if (job.cut > 0 && t.run.tug == null) Board.flipped(now - job.cut);
            t.run.flip = "";
        }
        JOBS.remove(t.train);
        Cab.helped(t);
        data.setDirty();
        Control.rebuild();
    }

    static Set<Long> allowed(UUID car, UUID station) {
        Job job = driving(car);
        return job == null || job.mark == null || !job.mark.id.equals(station) ? null
                : Rescue.under(car, job.road.edges());
    }

    static GlobalStation station(UUID car, UUID id) {
        Job job = driving(car);
        return job == null || job.mark == null || !job.mark.id.equals(id) ? null : job.mark;
    }

    private static Job driving(UUID car) {
        if (JOBS.isEmpty()) return null;
        TrainRec t = Service.rec(car);
        Job job = t == null ? null : JOBS.get(t.train);
        return job != null && job.stage == 2 && active(t) ? job : null;
    }

    static double slow(UUID car) {
        Job job = driving(car);
        SableTrain x = job == null ? null : Loco.train(car);
        var p = x == null ? null : x.car().carriage().center();
        if (p == null) return Double.POSITIVE_INFINITY;
        return job.to == null ? FAST
                : Math.min(FAST, Math.sqrt(36 + 3 * Math.max(0, Math.hypot(p.x - job.to.x, p.z - job.to.z) - 30)) / 20);
    }

    static Component state(TrainRec t) {
        Job job = JOBS.get(t.train);
        if (job != null && job.why != null
                && (active(t) || t.run != null && !t.run.flip.isEmpty() && t.legs.isEmpty())) {
            return job.why;
        }
        return active(t) ? Component.translatable("kreiat_dispatch.flip.go") : null;
    }
}
