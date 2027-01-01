package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.ConnectorDetachers;
import com.lycoris.loconautics.common.sable.SubLevelBlocks;
import com.lycoris.loconautics.content.knuckle.KnuckleBlockEntity;
import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.roma.kreiatdispatch.DispatchData.*;
import com.roma.kreiatdispatch.mixin.KnuckleAccessor;
import java.util.*;
import java.util.regex.Pattern;
import kreiat.dispatch.core.Forecast;
import kreiat.dispatch.core.Journal;
import kreiat.dispatch.core.Net;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * Shunting: leave some wagons on a station track and fetch them later.
 */
final class Shunt {

    record Op(boolean take, int from, String name, Set<UUID> cars) {

        Op(boolean take, int from, String name) {
            this(take, from, name, null);
        }

        static Op parse(String s) {
            s = s.trim();
            var c = Pattern.compile("-@([0-9a-f,-]+)\\s+(\\S.*)").matcher(s);
            if (c.matches()) {
                Set<UUID> l = ids(c.group(1));
                return l.isEmpty() ? null : new Op(false, 2, c.group(2).trim(), l);
            }
            if (s.startsWith("+") && s.length() > 1) return new Op(true, 0, s.substring(1).trim());
            var m = Pattern.compile("-\\s*(\\d{1,3})\\s+(\\S.*)").matcher(s);
            return m.matches() ? new Op(false, Integer.parseInt(m.group(1)), m.group(2).trim()) : null;
        }
    }

    static Set<UUID> ids(String s) {
        Set<UUID> r = new LinkedHashSet<>();
        for (String x : s.split(",")) {
            try {
                r.add(UUID.fromString(x));
            } catch (IllegalArgumentException e) {
                return Set.of();
            }
        }
        return r;
    }

    static Run main(Run run) {
        while (run != null && run.back != null
                && (!run.fuel.isEmpty() || run.tug != null || run.pick || run.act || run.sort)) {
            run = run.back;
        }
        return run;
    }

    static List<String> words(Run run) {
        if (run.ops.isEmpty() && run.acts.isEmpty()) return List.copyOf(run.stops);
        List<String> l = new ArrayList<>();
        for (int i = 0; i < run.stops.size(); i++) {
            String o = i < run.ops.size() ? run.ops.get(i) : "";
            if (!o.startsWith("+")) l.add(run.stops.get(i));
            if (!o.isEmpty()) l.addAll(List.of(o.split("\\|")));
            if (i < run.acts.size() && !run.acts.get(i).isEmpty()) l.add(Build.DO + run.acts.get(i));
        }
        return l;
    }

    static Op op(Run run, int n) {
        if (run == null || n >= run.ops.size() || run.ops.get(n).isEmpty()) return null;
        String[] s = run.ops.get(n).split("\\|");
        return run.did < s.length ? Op.parse(s[run.did]) : null;
    }

    static boolean missing(DispatchData data, TrainRec train) {
        Op o = op(train);
        return o != null && o.take && data.wagons(o.name, train.owner) == null;
    }

    static void has(TrainRec t, String name) {
        Op o = op(t);
        if (o == null || !o.take || !o.name.equals(name)) return;
        JOBS.remove(t.train);
        t.run.did++;
    }

    private static Op op(TrainRec train) {
        return train.run == null ? null : op(train.run, train.run.stop);
    }

    private static final double BEFORE = 7;
    private static final double PUSH = 2.5;
    private static final int TRIES = 5;
    private static final double APART = 4;

    // How far to aim back; Loconautics stops 4-7 blocks short of a virtual marker.
    private static final double BACK = 14;

    private static final class Job {
        String name = "";
        int stage, tries;
        long since, next;
        double asked = Double.NaN, from = Double.NaN, lack;
        Component why;
        WagonRec left;
        boolean away;
        Set<UUID> keep, all;
        UUID key;
        Run run;
        int stop;
    }

    private static final Map<UUID, Job> JOBS = new HashMap<>();

    static void forget() {
        JOBS.clear();
        LOOKED.clear();
        LOST.clear();
        FRONT.clear();
    }

    static void drop(UUID t) {
        JOBS.remove(t);
        FRONT.remove(t);
    }

    static boolean busy(TrainRec t, Set<UUID> now) {
        Job job = JOBS.get(t.train);
        if (job != null && job.stage == 1) return true;
        WagonRec w = wagons(t);
        if (w == null || !joining(t) && !(job != null && job.stage == 3 && job.run == t.run)) return false;
        for (UUID u : now) {
            if (!t.cars.contains(u) && !w.cars.contains(u)) return false;
        }
        return now.containsAll(t.cars);
    }

    static void aboard(DispatchData data, TrainRec t) {
        data.wagons.values().removeIf(w -> {
            if (!t.cars.containsAll(w.cars)) return false;
            Op o = op(t);
            if (o != null && o.take && data.wagons(o.name, t.owner) == w) {
                JOBS.remove(t.train);
                t.run.did++;
            }
            TrainChunks.release(w.id);
            return true;
        });
        data.setDirty();
    }

    static boolean braking(TrainRec t) {
        Job job = JOBS.get(t.train);
        return job != null && job.stage == 3 && t.legs.isEmpty();
    }

    static boolean joining(TrainRec t) {
        WagonRec w = wagons(t);
        if (w == null || !(t.legs.isEmpty() ? t.at : t.legs.get(t.legs.size() - 1).to()).equals(w.at)) {
            return false;
        }

        Job job = JOBS.get(t.train);
        return !t.legs.isEmpty() || job != null && job.run == t.run && job.stage > 0 || !Sort.away(t, w);
    }

    static boolean creeps(TrainRec t) {
        Job job = JOBS.get(t.train);
        return job != null && job.run == t.run && t.legs.isEmpty()
                && (job.stage == 3 || job.stage == 2 && t.move != null);
    }

    static WagonRec wagons(TrainRec train) {
        Op o = op(train);
        DispatchData d = Service.data();
        return o == null || !o.take || d == null ? null : d.wagons(o.name, train.owner);
    }

    static boolean waits(DispatchData data, TrainRec train, Run run, int n) {
        Op o = op(run, n);
        if (o == null || !o.take || n != run.stop) return false;
        if (data.wagons(o.name, train.owner) == null) return true;
        if (other(train, data.wagons(o.name, train.owner))) return true;
        if (barred(data, train, run, n) == null) return false;
        Control.shoo(data, train, Control.map().berth(data.wagons(o.name, train.owner).at));
        return true;
    }

    static double len(WagonRec wagons) {
        List<SableTrain> l = live(wagons);
        return l == null || l.isEmpty() ? wagons.full : Math.min(wagons.full, Math.ceil(Loco.length(l.get(0)) + 2));
    }

    static TrainRec taker(DispatchData data, WagonRec w) {
        for (TrainRec train : data.trains.values()) {
            Op o = train.run == null ? null : op(train);
            if (o == null || !o.take || data.wagons(o.name, train.owner) != w) continue;
            Journal.Reason r = train.legs.isEmpty() ? Control.reason(train) : null;
            if (r == null || r.why() != Journal.Why.NO_WAY) return train;
        }
        return null;
    }

    private static final Map<UUID, Long> LOOKED = new HashMap<>();

    private static boolean other(TrainRec t, WagonRec wagons) {
        Journal j = Control.journal();
        if (j == null || wagons.around != null || !t.legs.isEmpty() || t.at.equals(wagons.at)
                || !Control.placed(t.train) || Service.now < LOOKED.getOrDefault(t.train, 0L)) {
            return false;
        }
        LOOKED.put(t.train, Service.now + 40L);
        String id = t.train.toString(), wid = wagons.id.toString();
        boolean same = reach(j, id, wid, wagons.open);

        boolean bent = bent(wagons, wagons.near), worse = bent(wagons, wagons.far);
        if (!reach(j, id, wid, 1 - wagons.open) || same
                && (!bent && worse || bent == worse
                    && !Sort.easier(t, wagons, far(j, id, wid, 1 - wagons.open) - far(j, id, wid, wagons.open)))) {
            return false;
        }
        if (!swap(wagons)) return false;
        Service.LOG.info(same && bent ? "Train {}: wagons '{}' stand on a curve, coming from the straight side" : same
                ? "Train {}: coming to wagons '{}' from the other side, fewer moves that way"
                : "Train {}: wagons '{}' cannot be reached from that side, coming from the other one", t.name, wagons.name);
        Service.data().setDirty();
        Control.rebuild();
        return true;
    }

    private static boolean swap(WagonRec wagons) {
        List<SableTrain> cars = live(wagons);
        if (cars == null || cars.isEmpty()) return false;
        List<Rescue.End> e = Rescue.ends(cars.get(0));
        if (e.size() != 2) return false;
        Rescue.End end = e.get(e.get(0).wheel().distanceTo(wagons.far) < e.get(1).wheel().distanceTo(wagons.far) ? 0
                : 1);
        if (Double.isNaN(end.tip())) return false;
        wagons.near = end.wheel();
        wagons.far = e.get(end == e.get(0) ? 1 : 0).wheel();
        wagons.gap = 2 * end.tip() + Rescue.JOINT;
        return true;
    }

    private static final Set<Run> ROUND = Collections.newSetFromMap(new WeakHashMap<>());

    private static boolean round(TrainRec t, WagonRec wagons) {
        if (ROUND.contains(t.run) || !bent(wagons, wagons.near) || wagons.around != null) return false;
        Journal j = Control.journal();
        Set<Integer> to = j.around(t.train.toString(), wagons.id.toString(), 1 - wagons.open);
        if (to.isEmpty() || j.distance(t.train.toString(), to) >= 1e15 || !swap(wagons)) return false;
        ROUND.add(t.run);
        JOBS.remove(t.train);
        Service.LOG.info("Train {}: wagons '{}' stand on a curve, coming from the other side", t.name, wagons.name);
        Service.data().setDirty();
        Control.rebuild();
        return true;
    }

    private static boolean bent(WagonRec wagons, Vec3 end) {
        TrackMap.Cluster track = Control.cluster(wagons.at);
        if (track == null) return false;
        double x = Dock.along(track, end)[0];
        return track.seg.bent(x - 9, x + 9) > 3;
    }

    static double level(TrainRec train, Net.Leg leg, double at) {
        Op o = train.run == null ? null : op(train.run, train.run.stop);
        TrackMap.Cluster track = o == null || o.take || leg.pull() ? null : Control.map().cluster(leg.to());
        if (track == null || track.marks.stream().anyMatch(m -> m.station() != null)) return at;
        int sense = leg.toEnd() == 1 ? -1 : 1;
        if (Double.isNaN(at)) {
            for (TrackMap.Mark mark : track.marks) {
                if (mark.sense() == sense) at = mark.at(train.length);
            }
            if (Double.isNaN(at)) return at;
        }
        double own = o.cars == null ? 0
                : train.length * train.cars.stream()
                    .filter(u -> !o.cars.contains(u))
                    .count() / Math.max(1, train.cars.size());
        double best = at, least = joints(track.seg, at, sense, train.length, own);
        for (double x = sense > 0 ? track.left + train.length : track.left; least > 0
                && x <= (sense > 0 ? track.right : track.right - train.length); x += 3) {
            double v = joints(track.seg, x, sense, train.length, own);
            if (v < least || v == least && Math.abs(x - at) < Math.abs(best - at)) {
                least = v;
                best = x;
            }
        }
        return best;
    }

    private static double joints(TrackMap.Seg seg, double nose, int sense, double length, double own) {
        double v = 0;
        for (double q : new double[] {0, length, own, length - own}) {
            double x = nose - sense * q;
            v += seg.bent(x - 9, x + 9);
        }
        return v;
    }

    private static double far(Journal journal, String train, String wagons, int end) {
        return journal.distance(train, journal.doors(train, wagons, end));
    }

    static boolean reach(Journal journal, String train, String wagons, int end) {
        Set<Integer> to = journal.doors(train, wagons, end);
        return !to.isEmpty() && journal.distance(train, to) < 1e15;
    }

    static TrainRec barred(DispatchData data, TrainRec train, Run run, int n) {
        Op o = op(run, n);
        WagonRec w = o == null || !o.take || n != run.stop || !train.legs.isEmpty() ? null
                : data.wagons(o.name, train.owner);
        return w == null || w.around != null || w.at.equals(train.at) ? null
                : Control.beside(train, Control.map().berth(w.at));
    }

    static Set<Integer> doors(DispatchData data, TrainRec t, Run run, int n) {
        if (n != run.stop || n >= run.ops.size() || !run.ops.get(n).startsWith("+") || Control.journal() == null) {
            return null;
        }
        Op o = op(run, n);
        String id = t.train.toString();

        if (o == null || !o.take) {
            int at = Control.journal().net.berthIdx(Control.journal().at(id));
            String place = o == null || Control.map() == null ? null : Control.map().place(run.stops.get(n));
            Set<Integer> q = place == null ? Set.of() : Control.journal().net.place(place);
            return q.isEmpty() || q.contains(at) ? Set.of(at) : q;
        }
        WagonRec w = data.wagons(o.name, t.owner);
        if (w == null) return Set.of();
        Set<Integer> q = Control.journal().doors(id, w.id.toString(), w.open);

        if (q.isEmpty() && t.at.equals(w.at)) q = Control.journal().around(id, w.id.toString(), w.open);
        return Sort.doors(t, w, q);
    }

    static boolean work(DispatchData data, TrainRec t, Run r, int n, long now, boolean takes) {
        Op o = op(r, n);
        if (o == null || o.take != takes) return true;
        if (r.tug == null && Rescue.leaves(t)) return false;

        Job job = JOBS.compute(t.train, (k, q) -> {
            if (q != null && q.run == r && q.stop == n) return q;
            Job x = new Job();
            x.run = r;
            x.stop = n;
            return x;
        });
        if (!Control.placed(t.train) || !(takes ? take(data, t, job, o, now) : leave(data, t, job, o, now))) {
            return false;
        }

        JOBS.remove(t.train);
        r.did++;
        data.setDirty();
        Control.rebuild();
        return false;
    }

    private static boolean fail(Job job, String key, Object... a) {
        job.why = Component.translatable("kreiat_dispatch.shunt." + key, a);
        return false;
    }

    private static final Map<UUID, Integer> FRONT = new HashMap<>();

    static int front(TrainRec t) {
        if (t.run == null || t.run.ops.isEmpty()) return -1;
        SableTrain x = Loco.train(t.train);
        TrackMap.Cluster track = Control.cluster(t.at);
        if (t.legs.isEmpty() && x != null && track != null
                && Control.standing(SableScheduleRuntime.consistCars(x)) == track.idx) {
            List<SableTrain> order = new ArrayList<>();
            List<Vec3> v = Dock.wheels(x, order);
            if (order.size() > 1 && v.size() == 2 * order.size()) {
                double a = Dock.along(track, v.get(0))[0], z = Dock.along(track, v.get(v.size() - 1))[0];
                Flip.Head h = Flip.head(x);
                boolean first = h != null ? h.first()
                        : Loco.numbers(x).getOrDefault(order.get(0).car().subLevelId(), 0) == 1;
                FRONT.put(t.train, (first ? a < z : z < a) ? 0 : 1);
            }
        }
        Vector3d way = Alarm.way(t.train);
        if (!t.legs.isEmpty() && x != null && way != null && Math.abs(x.speed()) > 0.05) {
            Flip.Head h = Flip.head(x);
            Vector3d one = h == null ? null : h.lead().car().carriage().center(), two = h == null ? null
                    : h.car(1).car().carriage().center();
            if (one != null && two != null) return new Vector3d(one).sub(two).dot(way) > 0 ? 2 : 3;
        }
        return FRONT.getOrDefault(t.train, -1);
    }

    static void ahead(DispatchData data, TrainRec train, Run run, int i, int slot, List<Forecast.Hook> l) {
        if (i >= run.ops.size() || run.ops.get(i).isEmpty()) return;
        Map<String, WagonRec> there = new HashMap<>();
        double full = train.length, each = train.length / Math.max(1, train.cars.size());
        for (WagonRec w : data.wagons.values()) {
            if (w.owner.equals(train.owner)) {
                there.put(w.name.toLowerCase(Locale.ROOT), w);
                full = Math.max(full, w.full);
            }
        }
        for (String s : run.ops.get(i).split("\\|")) {
            Op op = Op.parse(s);
            if (op == null) continue;
            WagonRec w = there.get(op.name.toLowerCase(Locale.ROOT));
            l.add(new Forecast.Hook(slot, op.take, w == null ? train.owner + "|" + op.name.toLowerCase(Locale.ROOT)
                    : w.id.toString(), op.take ? w == null ? full : w.full
                    : Math.min(full, each * (op.from == 0 ? 3 : op.from - 1)), w == null ? -1 : w.open));
        }
    }

    private static boolean leave(DispatchData data, TrainRec t, Job job, Op op, long now) {
        SableTrain x = Loco.train(t.train);
        if (x == null) return false;
        List<SableTrain> cars = SableScheduleRuntime.consistCars(x);
        if (job.stage == 1) {
            if (cars.size() != job.keep.size()) {
                if (now - job.since < 100) return false;
                Service.recar(t, job.all);
                job.stage = 0;
                job.next = now + 200;
                return fail(job, "knuckle");
            }
            t.length = Math.ceil(Control.length(x));
            job.left.put = !t.run.sort && !t.run.pick && !t.run.home && t.run.then != 2 && t.run.tug == null
                    && t.run.task.isEmpty() && !Sweep.works(t);
            data.wagons.put(job.left.id, job.left);
            Rescue.parked(data, job.left);
            Shunter.left(t, job.left);
            Service.LOG.info("Train {}: left {} wagons ('{}') at '{}', going on with {}", t.name,
                    job.left.cars.size(), job.name, t.run.stops.get(t.run.stop), cars.size());
            return true;
        }
        if (now < job.next || Math.abs(x.speed()) > 0.001 || !t.legs.isEmpty() || Loco.partial(x)) {
            return false;
        }
        List<SableTrain> order = new ArrayList<>();
        List<Vec3> w = Dock.wheels(x, order);
        if (w.size() != 2 * cars.size()) return false;

        if (op.from == 0 && op.cars == null && t.cars.size() == cars.size() && Sort.bare(Flip.head(x))) {
            Service.LOG.info("Train {}: nothing to leave, the wagons are gone", t.name);
            return true;
        }
        Map<UUID, Integer> no = Loco.numbers(x);
        if (op.cars != null) {
            Flip.Head h = Flip.head(x);
            Map<UUID, Integer> side = h == null ? side(order, op.cars) : null;
            if (side != null) no = side;
            int from = 99, motors = h == null ? 1 : h.together();
            for (SableTrain c : cars) {
                if (op.cars.contains(c.id())) {
                    from = Math.min(from, Math.max(motors + 1, no.getOrDefault(c.car().subLevelId(), 99)));
                }
            }
            if (from > cars.size()) return true;
            String as = op.name;
            for (int i = 2; data.wagons(as, t.owner) != null; i++) as = op.name + " " + i;
            op = new Op(false, from, as);
        }
        if (data.wagons(op.name, t.owner) != null) return fail(job, "taken", op.name);

        if (op.from == 0) {
            Flip.Head h = Flip.head(x);
            if (h == null) return fail(job, "middle", 1);
            no = new HashMap<>();
            for (int i = 0; i < order.size(); i++) {
                no.put(h.car(i).car().subLevelId(), i < h.together() ? -1 : 1);
            }
        }
        int cut = -1, cuts = 0;
        for (int i = 0; i + 1 < order.size(); i++) {
            if (out(no, order.get(i), op) != out(no, order.get(i + 1), op)) {
                cut = i;
                cuts++;
            }
        }
        if (cuts == 0) return fail(job, "count", cars.size(), op.from);
        if (cuts > 1 || op.from == 1) return fail(job, "middle", op.from);
        boolean tail = out(no, order.get(cut + 1), op);
        SableTrain hook = order.get(tail ? cut : cut + 1), first = order.get(tail ? cut + 1 : cut);
        WagonRec g = new WagonRec();
        g.id = UUID.randomUUID();
        g.name = op.name;
        g.owner = t.owner;
        g.ownerName = t.ownerName;
        g.dimension = t.dimension;
        g.at = t.at;
        g.full = t.length;
        g.gap = w.get(2 * cut + 1).distanceTo(w.get(2 * cut + 2));
        g.near = w.get(tail ? 2 * cut + 2 : 2 * cut + 1);
        g.far = w.get(tail ? w.size() - 1 : 0);
        job.keep = new LinkedHashSet<>();
        job.all = new LinkedHashSet<>(t.cars);
        List<SableTrain> gone = new ArrayList<>();
        for (SableTrain c : cars) {
            if (out(no, c, op)) {
                g.cars.add(c.id());
                gone.add(c);
            } else {
                job.keep.add(c.id());
            }
        }
        g.chunks = TrainChunks.hold(x.level(), g.id, TrainChunks.wanted(first, gone));
        if (!Control.open(g)) {
            TrainChunks.release(g.id);
            return false;
        }
        job.left = g;
        job.since = now;

        Loco.clear(x);
        if (!ConnectorDetachers.decoupleBetween(x.level(), hook.car().subLevelId(), first.car().subLevelId())) {
            TrainChunks.release(g.id);
            job.next = now + 200;
            return fail(job, "knuckle");
        }
        Service.recar(t, job.keep);
        job.name = op.name;
        job.stage = 1;
        fail(job, "leaving", op.name);
        return false;
    }

    private static Map<UUID, Integer> side(List<SableTrain> order, Set<UUID> want) {
        int lo = -1, hi = -1;
        boolean a = false, z = false;
        for (int i = 0; i < order.size(); i++) {
            if (Flip.pulls(order.get(i))) {
                if (lo < 0) lo = i;
                hi = i;
            }
        }
        if (lo <= 0 || hi == order.size() - 1) return null;
        for (int i = 0; i < order.size(); i++) {
            if (want.contains(order.get(i).id())) {
                a |= i < lo;
                z |= i > hi;
            }
        }
        if (a == z) return null;
        Map<UUID, Integer> no = new HashMap<>();
        for (int i = 0; i < order.size(); i++) {
            no.put(order.get(i).car().subLevelId(), Math.max(1, 1 + (a ? lo - i : i - hi)));
        }
        return no;
    }

    private static boolean out(Map<UUID, Integer> no, SableTrain c, Op op) {
        return no.getOrDefault(c.car().subLevelId(), 0) >= op.from;
    }

    private static void own(DispatchData data, TrainRec t, SableTrain car, List<SableTrain> cars, WagonRec w) {
        Set<UUID> all = new LinkedHashSet<>();
        for (SableTrain c : cars) all.add(c.id());
        Service.recar(t, all);
        t.length = Math.ceil(Control.length(car));
        t.aim = null;
        data.wagons.remove(w.id);
        t.chunks = TrainChunks.hold(car.level(), t.train, TrainChunks.wanted(car, cars));
        TrainChunks.release(w.id);
    }

    private static final Map<UUID, Long> CAUGHT = new HashMap<>();

    static boolean caught(DispatchData data, TrainRec t, SableTrain car, List<SableTrain> cars, long now) {
        WagonRec w = cars.size() > t.cars.size() && t.legs.isEmpty() && Math.abs(car.speed()) < 0.001 ? wagons(t)
                : null;
        Set<UUID> all = new HashSet<>();
        for (SableTrain c : cars) all.add(c.id());
        if (w == null || !all.containsAll(w.cars) || !all.containsAll(t.cars)
                || all.size() != w.cars.size() + t.cars.size() || Loco.partial(car)) {
            CAUGHT.remove(t.train);
            return false;
        }
        Long since = CAUGHT.putIfAbsent(t.train, now);
        if (since == null || now - since < 140) return false;
        CAUGHT.remove(t.train);
        Service.LOG.info("Train {}: wagons '{}' are already coupled, going on", t.name, w.name);
        own(data, t, car, cars, w);
        JOBS.remove(t.train);
        t.run.did++;
        data.setDirty();
        Control.rebuild();
        return true;
    }

    private static boolean take(DispatchData data, TrainRec t, Job job, Op op, long now) {
        WagonRec w = data.wagons(op.name, t.owner);
        SableTrain car = Loco.train(t.train);
        if (w == null) return fail(job, "none", op.name);
        List<SableTrain> there = live(w);
        if (there != null && there.stream().anyMatch(SableTrain::isDerailed)) {
            return fail(job, "off", op.name);
        }
        if (car == null) return false;
        List<SableTrain> cars = SableScheduleRuntime.consistCars(car);
        boolean still = Math.abs(car.speed()) < 0.001;
        if (cars.size() > t.cars.size() && job.stage != 3) {
            job.stage = 3;
            job.since = now;
            fail(job, "coupled", op.name);
            Service.LOG.info("Train {}: coupled wagons '{}', {} wagons now", t.name, op.name, cars.size());
        }
        if (job.stage == 3) {
            if (!still) {
                job.since = now;
                return false;
            }

            Loco.clear(car);
            if (job.key != null) Loco.clear(car, job.key);

            if (now - job.since < 40 || Loco.partial(car)) return false;
            Set<UUID> all = new LinkedHashSet<>();
            for (SableTrain c : cars) all.add(c.id());
            if (!all.containsAll(w.cars)) return fail(job, "miss", op.name);
            own(data, t, car, cars, w);
            return true;
        }
        if (!t.legs.isEmpty() || !still) {
            if (!still) job.since = now;
            return false;
        }
        TrackMap m = Control.map();
        TrackMap.Cluster c = Control.cluster(w.at);
        if (c == null || !Control.open(w)) return false;
        int sense = w.open == 0 ? 1 : -1;
        double touch = Dock.along(c, w.near)[0] - sense * w.gap;
        if (!t.at.equals(w.at)) {
            fail(job, "busy", op.name);
            if (now < job.next) return false;
            job.next = now + 20;
            Journal.Permit permit = Control.journal().join(t.train.toString(), w.id.toString(), w.open);
            if (permit == null) {
                Journal.Idle q = Control.journal().idle(t.train.toString(), w.id.toString(), w.open);
                if (q != null) {
                    Control.shoo(data, t, data.trains.get(UUID.fromString(q.train())), q.way());
                } else {
                    other(t, w);
                }
                return false;
            }
            fail(job, "joining", op.name);
            job.stage = 2;
            job.since = now;
            Control.apply(data, permit, now, touch - sense * BEFORE);
            return false;
        }

        if (!Cab.roll(t)) return false;
        SableScheduleRuntime runtime = SableScheduleRuntime.forConsist(car);
        if (now - job.since < 30
                || runtime != null && runtime.state != SableScheduleRuntime.State.POST_TRANSIT
                    && now - job.since < 600) {
            return false;
        }
        List<SableTrain> order = new ArrayList<>();
        List<Vec3> v = Dock.wheels(car, order);
        if (v.isEmpty()) return false;
        double edge = Double.NaN, tail = Double.NaN;
        int lead = 0;
        for (int i = 0; i < v.size(); i++) {
            double q = Dock.project(c.seg, touch, v.get(i), t.length + 24)[0];
            if (Double.isNaN(edge) || sense * (q - edge) > 0) {
                edge = q;
                lead = i / 2;
            }
            if (Double.isNaN(tail) || sense * (q - tail) < 0) tail = q;
        }
        if (!hooks(order.get(lead), w.near)) return fail(job, "no_hook", op.name);
        if (!job.away && job.tries == 0 && sense * (touch - edge) < APART) {
            job.away = true;
            if (creep(data, t, car, job, c, -sense, sense > 0 ? Math.max(c.left, tail - BACK)
                    : Math.min(c.right, tail + BACK), now)) {
                Service.LOG.info("Train {}: backing off from wagons '{}' so that the coupler can catch", t.name, op.name);
                fail(job, "joining", op.name);
                return false;
            }
        }

        if (job.away && job.tries == 0 && sense * (touch - edge) < APART) {
            if (now - job.since < 300) return false;
            rearm(order.get(lead), Objects.requireNonNullElse(live(w), List.of()));
        }
        if (!Double.isNaN(job.asked)) {
            job.lack = Math.clamp(job.lack + sense * (job.asked - edge) - (sense * (edge - touch) > 0 ? 0 : 0.5), 0,
                    12);
        }

        String other = between(t, w, c, edge, touch);
        if (other != null) return fail(job, "shut", op.name, other);

        if (Double.isNaN(job.from)) job.from = touch;
        if (Math.abs(touch - job.from) > 6 && !bent(w, w.near)
                && sense * ((sense > 0 ? c.right : c.left) - touch) - w.near.distanceTo(w.far) < 30) {
            return fail(job, "miss", op.name);
        }
        if (job.tries >= TRIES) {
            if (now - job.since < 600) return fail(job, "miss", op.name);
            job.tries = 0;
        }
        if (job.tries > 0) rearm(order.get(lead), Objects.requireNonNullElse(live(w), List.of()));
        job.tries++;
        job.asked = touch + sense * (PUSH + job.tries - 1);

        if (job.tries > 1 && bent(w, w.near)) {
            boolean can = false;
            double room = sense * ((sense > 0 ? c.right : c.left) - touch) - w.near.distanceTo(w.far) - 6;
            for (double on = 3; on <= room; on += 3) {
                if (c.seg.bent(touch + sense * (on - 9), touch + sense * (on + 9)) == 0) {
                    job.asked = touch + sense * (on + PUSH);
                    can = true;
                    break;
                }
            }
            if (!can && round(t, w)) return false;
        }
        if (!creep(data, t, car, job, c, sense, job.asked + sense * job.lack, now)) {
            return fail(job, "miss", op.name);
        }
        Service.LOG.info("Train {}: wagons '{}' are {} blocks away, creeping up ({})", t.name, op.name,
                Math.round(sense * (touch - edge) * 10) / 10.0, job.tries);
        return fail(job, "joining", op.name);
    }

    private static String between(TrainRec train, WagonRec wagons, TrackMap.Cluster track, double edge, double touch) {
        for (SableTrain x : SableTrainRegistry.all()) {
            if (x.isGhost() || x.car() == null || train.cars.contains(x.id()) || wagons.cars.contains(x.id())
                    || Control.standing(List.of(x)) != track.idx) {
                continue;
            }
            var v = x.car().carriage().center();
            double q = Dock.along(track, new Vec3(v.x, v.y, v.z))[0];
            if (q > Math.min(edge, touch) && q < Math.max(edge, touch)) {
                String n = Fleet.name(x.id());
                return n.isBlank() ? Tongue.cars(List.of(x.id()), "kreiat_dispatch.fleet.wagons") : n;
            }
        }
        return null;
    }

    private static boolean creep(DispatchData data, TrainRec t, SableTrain car, Job job, TrackMap.Cluster track,
            int sense, double at, long now) {
        for (TrackMap.Mark mark : track.marks) {
            if (mark.sense() == sense) {
                job.stage = 2;
                job.since = now;
                job.key = SableScheduleRuntime.consistKey(car);
                t.aim = mark.id();
                t.aimAt = Math.clamp(at, 1, track.seg.len() - 1);
                t.move = UUID.randomUUID();
                data.setDirty();
                Loco.creep(car, t.move, Control.station(t.train, mark.id()));
                return true;
            }
        }
        return false;
    }

    private static void rearm(SableTrain car, List<SableTrain> wagons) {
        Set<UUID> near = new HashSet<>();
        List<SableTrain> all = new ArrayList<>(wagons);
        all.add(car);
        for (SableTrain x : all) near.add(x.car().subLevelId());
        for (SableTrain x : all) {
            var sub = Loco.body(x);
            if (sub != null) {
                for (var e : SubLevelBlocks.blockEntities(sub)) {
                    if (e instanceof KnuckleBlockEntity k && !k.isConnected()
                            && near.contains(((KnuckleAccessor) k).kreiat$held())) {
                        ((KnuckleAccessor) k).kreiat$release();
                    }
                }
            }
        }
    }

    private static boolean hooks(SableTrain car, Vec3 to) {
        var sub = Loco.body(car);
        if (sub == null) return true;
        Vec3 a = car.car().carriage().leadingPos(), b = car.car().carriage().trailingPos();
        if (a == null || b == null) return true;
        Vec3 mid = a.add(b).scale(0.5);
        for (var e : SubLevelBlocks.blockEntities(sub)) {
            if (e instanceof KnuckleBlockEntity k && !k.isConnected()) {
                Vector3d v = sub.logicalPose().transformPosition(new Vector3d(e.getBlockPos().getX() + 0.5,
                        e.getBlockPos().getY() + 0.5, e.getBlockPos().getZ() + 0.5));
                if (to.distanceToSqr(v.x, v.y, v.z) < to.distanceToSqr(mid)) return true;
            }
        }
        return false;
    }

    static List<SableTrain> live(WagonRec wagons) {
        List<SableTrain> r = new ArrayList<>();
        for (UUID u : wagons.cars) {
            SableTrain car = Loco.train(u);
            if (car == null || car.isGhost() || Loco.body(car) == null) return null;
            r.add(car);
        }
        return r;
    }

    private static final Map<UUID, Long> LOST = new HashMap<>();

    /**
     * Keep them loaded: Loconautics tears a consist apart when only a part of it is loaded.
     */
    static void tick(MinecraftServer server, DispatchData data) {
        if (server.getTickCount() % 20 != 7) return;
        long now = Service.time();
        for (Iterator<WagonRec> it = data.wagons.values().iterator(); it.hasNext();) {
            WagonRec w = it.next();
            ServerLevel level =
                    server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(w.dimension)));
            if (level == null) continue;
            List<SableTrain> cars = live(w);
            Set<Long> want = new HashSet<>();
            if (cars == null) {
                for (long c : w.chunks) want.add(c);
            } else {
                want = TrainChunks.wanted(cars.get(0), cars);
            }
            w.chunks = TrainChunks.hold(level, w.id, want);
            if (cars == null || Control.map() == null) continue;
            boolean ours = false;
            ours |= w.around != null;
            for (TrainRec train : data.trains.values()) ours |= joining(train) && wagons(train) == w;
            if (ours || Control.standing(cars) >= 0 || Control.unmoved(w, cars)) {
                LOST.remove(w.id);
                continue;
            }

            if (now - LOST.computeIfAbsent(w.id, k -> now) < 200) continue;
            LOST.remove(w.id);
            Service.LOG.info("Wagons '{}' are no longer where they were left: forgotten", w.name);
            TrainChunks.release(w.id);
            it.remove();
            data.setDirty();
            Control.rebuild();
        }
    }

    static Component state(TrainRec t) {
        Op o = op(t);
        Job job = JOBS.get(t.train);
        if (o == null) return null;
        if (job != null && job.why != null && job.run == t.run && job.stop == t.run.stop) return job.why;
        TrainRec by = Control.map() == null ? null : barred(Service.data(), t, t.run, t.run.stop);
        if (by != null) return Component.translatable("kreiat_dispatch.shunt.barred", o.name, by.name);
        return o.take && t.legs.isEmpty() && wagons(t) == null
                ? Component.translatable("kreiat_dispatch.shunt.none", o.name) : null;
    }
}
