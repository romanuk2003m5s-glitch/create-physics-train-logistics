package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.ConnectorDetachers;
import com.lycoris.loconautics.common.sable.SubLevelBlocks;
import com.lycoris.loconautics.common.train.TrainStatusChat;
import com.lycoris.loconautics.content.knuckle.KnuckleBlockEntity;
import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.roma.kreiatdispatch.DispatchData.*;
import com.simibubi.create.content.trains.station.GlobalStation;
import java.util.*;
import java.util.function.IntToDoubleFunction;
import kreiat.dispatch.core.Journal;
import kreiat.dispatch.core.Net;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * The consist is too heavy: call a free helper, drive it to where the consist stopped, couple it, and release it to
 * the depot after the trip.
 */
final class Rescue {
    private static final int MOST = 2;
    private static final double BEFORE = 7, PUSH = 2.5;
    private static final double BACK = 14;
    private static final int TRIES = 5, ROUNDS = 3;
    static final double JOINT = 1;
    private static final double LIMIT = 6000;
    private static final double SPARE = 200;
    private static final int REFUSE = 6000;
    private static final int CALM = 40;
    private static final int STALL = 200;

    record End(SableTrain car, Vec3 wheel, TrackMap.Spot spot, double tip) {}

    private static final class Job {
        TrackMap map;
        TrackMap.Road road;
        End host, own;
        double edge, tail;
        GlobalStation mark;
        UUID key, hostKey;
        int tries, rounds, far;
        long since, next, lost, cut, stall;
        Vec3 was;
        double asked = Double.NaN, lack;
        String stuck, triedAt = "";
        int swaps;
        boolean calm = true, force, kept, tried;
        Run home;
        Set<Integer> doors = Set.of();
        long looked = -100;
    }

    private static final Map<UUID, Job> JOBS = new HashMap<>();
    private static final Map<String, Long> REFUSED = new HashMap<>();
    private static final Set<UUID> SAID = new HashSet<>();
    private static final Set<UUID> CUT = new HashSet<>();
    private static final Map<UUID, Long> ASKED = new HashMap<>();
    private static final int PATIENCE = 400;

    static void forget() {
        JOBS.clear();
        REFUSED.clear();
        SAID.clear();
        CUT.clear();
        TIGHT.clear();
        ASKED.clear();
        IDLE.clear();
        BARE.clear();
    }

    private static Job job(TrainRec t) {
        return JOBS.computeIfAbsent(t.train, k -> new Job());
    }

    private static HelpRec help(TrainRec t) {
        DispatchData d = Service.data();
        return d == null || t == null ? null : d.helps.get(t.train);
    }

    static boolean near(TrainRec train) {
        HelpRec h = help(train);
        return h != null && h.stage == HelpRec.NEAR && train.run != null && h.host.equals(train.run.help);
    }

    static boolean pair(TrainRec t, TrainRec o) {
        return near(t) && t.run.help.equals(o.train);
    }

    private static List<HelpRec> of(TrainRec o) {
        DispatchData d = Service.data();
        if (d == null || d.helps.isEmpty()) return List.of();
        List<HelpRec> r = new ArrayList<>();
        for (HelpRec help : d.helps.values()) {
            if (help.host.equals(o.train)) r.add(help);
        }
        return r;
    }

    static boolean helper(UUID car) {
        DispatchData d = Service.data();
        if (d == null || d.helps.isEmpty()) return false;
        for (HelpRec help : d.helps.values()) {
            if (help.stage == HelpRec.JOINED && help.tractor.cars.contains(car)) return true;
        }
        return false;
    }

    static Set<UUID> cars(UUID tractor) {
        DispatchData d = Service.data();
        HelpRec help = d == null || tractor == null ? null : d.helps.get(tractor);
        if (help == null) return Set.of();
        Set<UUID> r = new LinkedHashSet<>(help.tractor.cars);
        for (HelpRec q : d.helps.values()) {
            if (q.carrier && q.stage == HelpRec.JOINED && q.host.equals(help.host)) {
                r.addAll(q.tractor.cars);
            }
        }
        return r;
    }

    static HelpRec carrier(DispatchData data, TrainRec train) {
        for (HelpRec help : of(train)) {
            if (help.carrier) return help;
        }
        return null;
    }

    static boolean carrying(TrainRec train) {
        for (HelpRec help : of(train)) {
            if (help.carrier && help.stage == HelpRec.JOINED) return true;
        }
        return false;
    }

    static HelpRec fresh(TrainRec o) {
        for (HelpRec help : of(o)) {
            if (help.carrier && help.stage == HelpRec.JOINED && !job(help.tractor).tried) return null;
        }
        for (HelpRec help : of(o)) {
            if (help.stage == HelpRec.JOINED && !help.carrier) {
                Job j = JOBS.get(help.tractor.train);
                if (j == null || j.calm && j.cut == 0 && !j.tried && !o.at.equals(j.triedAt)) return help;
            }
        }
        return null;
    }

    static void tried(HelpRec help) {
        Job j = job(help.tractor);
        TrainRec train = Service.data().trains.get(help.host);
        j.triedAt = train == null ? "" : train.at;
        if (train == null || ++j.swaps >= SWAPS) j.tried = true;
    }

    private static final int SWAPS = 3;

    static boolean leaving(TrainRec train, UUID tractor) {
        HelpRec help = Service.data().helps.get(tractor);
        return help != null && !help.wagon && !train.at.equals(job(help.tractor).stuck);
    }

    static boolean exits(DispatchData data, HelpRec help, TrackMap.Cluster track) {
        return home(data, help.tractor, help.origin, track, 0) != null
                && home(data, help.tractor, help.origin, track, 1) != null;
    }

    static boolean helped(TrainRec train) {
        return !of(train).isEmpty();
    }

    static boolean due(TrainRec train) {
        if (train.run != null && (train.run.tug != null || train.run.then == 2)) return false;
        if (Swap.wanted(train) || carrying(train)) return true;
        for (HelpRec help : of(train)) {
            if (help.stage == HelpRec.JOINED
                    && (train.run == null ? Service.time() >= job(help.tractor).next
                        : train.done != help.done || moved(help, train))) {
                return true;
            }
        }
        return false;
    }

    private static boolean moved(HelpRec help, TrainRec train) {
        Job j = job(help.tractor);
        return j.stuck != null && !j.stuck.equals(train.at);
    }

    static void again(TrainRec train) {
        for (HelpRec help : of(train)) {
            if (help.stage == HelpRec.JOINED) help.done = train.done;
        }
    }

    static boolean leaves(TrainRec train) {
        boolean r = false;
        for (HelpRec help : of(train)) {
            if (help.stage == HelpRec.JOINED && !job(help.tractor).kept) r = job(help.tractor).force = true;
        }
        return r;
    }

    static boolean holds(TrainRec o) {
        for (HelpRec help : of(o)) {
            Job job = JOBS.get(help.tractor.train);
            if (help.stage == HelpRec.NEAR
                    || help.stage == HelpRec.JOINED && job != null && (!job.calm || job.cut > 0)) {
                return true;
            }
        }
        return false;
    }

    static boolean busy(TrainRec t, Set<UUID> now) {
        DispatchData d = Service.data();
        if (d == null) return false;
        for (HelpRec help : d.helps.values()) {
            TrainRec o = d.trains.get(help.host);
            if (o == null || o != t && help.tractor != t) continue;
            Job job = JOBS.get(help.tractor.train);
            if (help.stage == HelpRec.JOINED && job != null && job.cut > 0) return true;
            if (help.stage == HelpRec.NEAR && now.containsAll(o.cars) && now.containsAll(help.tractor.cars)
                    && now.size() == o.cars.size() + help.tractor.cars.size()) {
                return true;
            }
        }
        return false;
    }

    static List<End> ends(SableTrain t) {
        List<SableTrain> order = new ArrayList<>();
        List<Vec3> v = Dock.wheels(t, order);
        List<End> r = new ArrayList<>();
        TrackMap m = Control.map();
        if (m == null || v.size() < 2) return r;
        for (boolean last : new boolean[] {false, true}) {
            SableTrain car = order.get(last ? order.size() - 1 : 0);
            Vec3 out = v.get(last ? v.size() - 1 : 0), in = v.get(last ? v.size() - 2 : 1);
            var c = car.car().carriage();
            var p = out.distanceToSqr(c.leadingPos()) <= out.distanceToSqr(c.trailingPos()) ? c.leading()
                    : c.trailing();
            TrackMap.Spot s = p == null || p.node1 == null || p.node2 == null ? null
                    : m.spot(p.node1, p.node2, p.position);
            if (s == null) continue;
            Vec3 way = s.seg().pos(Math.min(s.seg().len(), s.at() + 1)).subtract(s.seg().pos(Math.max(0, s.at() - 1)));
            r.add(new End(car, out, new TrackMap.Spot(s.seg(), s.at(), way.dot(out.subtract(in)) >= 0 ? 1 : -1),
                    tip(car, out, in)));
        }
        return r;
    }

    private static double tip(SableTrain car, Vec3 out, Vec3 in) {
        var sub = Loco.body(car);
        double best = Double.NaN;
        if (sub == null) return best;
        Vec3 way = out.subtract(in).multiply(1, 0, 1).normalize();
        double half = out.distanceTo(in) / 2;
        for (var e : SubLevelBlocks.blockEntities(sub)) {
            if (e instanceof KnuckleBlockEntity k && !k.isConnected()) {
                Vector3d p = sub.logicalPose().transformPosition(new Vector3d(e.getBlockPos().getX() + 0.5,
                        e.getBlockPos().getY() + 0.5, e.getBlockPos().getZ() + 0.5));
                double x = new Vec3(p.x, p.y, p.z).subtract(out).multiply(1, 0, 1).dot(way);
                if (x > -half && (Double.isNaN(best) || x > best)) best = x;
            }
        }
        return best;
    }

    private static List<End> hosts(SableTrain y) {
        List<End> r = new ArrayList<>(ends(y));
        Flip.Head h = Flip.head(y);
        r.removeIf(e -> Double.isNaN(e.tip) || h != null && !e.car.id().equals(h.lead().id()));
        return r;
    }

    private static Set<Integer> doors(TrainRec o, SableTrain car, TrainRec t) {
        return doors(o, car, t.length,
                b -> Control.journal().distance(t.train.toString(), Set.of(b), o.train.toString()));
    }

    private static Set<Integer> doors(TrainRec train, SableTrain car, double length, IntToDoubleFunction way) {
        Map<Integer, Double> far = new HashMap<>();
        Set<Integer> r = new TreeSet<>(), his = Control.berths(train);
        for (End end : hosts(car)) {
            for (TrackMap.Road road : Control.map().roads(end.spot, his, length, LIMIT)) {
                far.merge(road.door().idx, road.len(), Math::min);
            }
        }
        double first = Double.NaN;
        for (var e : far.entrySet().stream().sorted(Map.Entry.comparingByValue()).toList()) {
            if (e.getValue() > first + SPARE) break;
            if (!(way.applyAsDouble(e.getKey()) < 1e15)) continue;
            r.add(e.getKey());
            if (Double.isNaN(first)) first = e.getValue();
        }
        return r;
    }

    private static boolean locate(Job job, TrainRec train, TrainRec o, SableTrain car, SableTrain y) {
        TrackMap m = Control.map();
        job.road = null;
        job.map = m;
        List<End> own = ends(car);
        if (m == null || own.size() < 2) return false;
        Set<Integer> his = Control.berths(o);
        for (End end : hosts(y)) {
            for (TrackMap.Road r : m.roads(end.spot, his, train.length, LIMIT)) {
                double[] a = r.find(own.get(0).wheel), b = r.find(own.get(1).wheel);
                if (a[1] > 2.5 || b[1] > 2.5 || job.road != null && Math.max(a[0], b[0]) >= job.tail) {
                    continue;
                }
                job.road = r;
                job.host = end;
                job.own = own.get(a[0] <= b[0] ? 0 : 1);
                job.edge = Math.min(a[0], b[0]);
                job.tail = Math.max(a[0], b[0]);
            }
        }
        return job.road != null;
    }

    static List<Integer> way(TrainRec t) {
        DispatchData d = Service.data();
        TrainRec o = d.trains.get(t.run.help);
        SableTrain car = Loco.train(t.train), y = o == null ? null : Loco.train(o.train);
        if (car == null || y == null || !Control.placed(o.train) || !locate(job(t), t, o, car, y)) {
            return null;
        }
        return Control.map().items(job(t).road);
    }

    static Set<Long> allowed(UUID car, UUID station) {
        Job job = driving(car);
        return job == null || job.mark == null || !job.mark.id.equals(station) || job.road == null ? null
                : under(car, job.road.edges());
    }

    static Set<Long> under(UUID car, Set<Long> r) {
        SableTrain x = Loco.train(car);
        TrackMap m = Control.map();
        if (x == null || m == null) return r;
        for (SableTrain c : SableScheduleRuntime.consistCars(x)) {
            m.under(r, c.car().carriage());
            for (var a : c.car().chain()) m.under(r, a.rail());
        }
        return r;
    }

    static GlobalStation station(UUID car, UUID id) {
        Job job = driving(car);
        return job == null || job.mark == null || !job.mark.id.equals(id) ? null : job.mark;
    }

    private static Job driving(UUID car) {
        DispatchData d = Service.data();
        if (d == null || d.helps.isEmpty()) return null;
        TrainRec t = Service.rec(car);
        return t != null && near(t) ? JOBS.get(t.train) : null;
    }

    static double slow(UUID car) {
        Job job = driving(car);
        SableTrain x = job == null || job.host == null ? null : Loco.train(car);
        var p = x == null ? null : x.car().carriage().center();
        if (p == null) return Double.POSITIVE_INFINITY;
        double far = Math.max(0, Math.hypot(p.x - job.host.wheel.x, p.z - job.host.wheel.z) - 30);
        return Math.sqrt(36 + 3 * far) / 20;
    }

    private static boolean free(DispatchData data, TrainRec t, TrainRec o) {
        if (t == o || t.hold || !t.owner.equals(o.owner) || !t.dimension.equals(o.dimension)
                || data.helps.containsKey(t.train) || t.toward != null && !t.toward.equals(o.train)
                || t.run != null && !t.run.home) {
            return false;
        }
        if (!t.trouble.isEmpty() || !t.where.isEmpty() || !Control.placed(t.train) || !Cab.tractor(t)
                || !Fuel.ready(t)) {
            return false;
        }
        if (REFUSED.getOrDefault(key(t, o), 0L) > Service.time()
                || !Shunter.covers(t, o.at.isEmpty() || Control.map() == null ? -1 : Control.map().berth(o.at))) {
            return false;
        }
        SableTrain car = Loco.train(t.train);
        if (car == null || !Loco.twoCabs(car)) return false;
        List<End> e = ends(car);
        return e.size() == 2 && !Double.isNaN(e.get(0).tip) && !Double.isNaN(e.get(1).tip);
    }

    private static String key(TrainRec t, TrainRec o) {
        return t.train + "|" + o.train;
    }

    private static final Map<UUID, String> TIGHT = new HashMap<>();

    private static List<String> ahead(TrainRec train) {
        List<String> l = new ArrayList<>(train.run.stops.subList(train.run.stop, train.run.stops.size()));
        for (Run r = train.run; r.act && r.back != null; r = r.back) {
            l.addAll(r.back.stops.subList(r.back.stop, r.back.stops.size()));
        }
        return l;
    }

    private static String tight(TrainRec train, double length) {
        TrackMap m = Control.map();
        for (String s : ahead(train)) {
            String p = m.place(s);
            if (p == null
                    || m.net.place(p)
                        .stream()
                        .noneMatch(b -> m.net.berths.get(b).length() >= train.length + length + 2)) {
                return s;
            }
        }
        return "?";
    }

    private static boolean fits(TrainRec train, double length) {
        TrackMap m = Control.map();
        for (String s : ahead(train)) {
            String p = m.place(s);
            if (p == null
                    || m.net.place(p)
                        .stream()
                        .noneMatch(b -> m.net.berths.get(b).length() >= train.length + length + 2)) {
                return false;
            }
        }
        return true;
    }

    private static boolean call(DispatchData data, TrainRec o) {
        List<HelpRec> l = of(o);
        for (HelpRec h : l) {
            if (h.stage != HelpRec.JOINED) return true;
        }
        SableTrain car = Loco.train(o.train);
        if (l.size() >= MOST || o.run == null || car == null || Control.map() == null || Control.journal() == null
                || !Control.placed(o.train) || Shunt.joining(o) || Flip.active(o)
                || o.run != null && !o.run.flip.isEmpty() && o.legs.isEmpty() || Math.abs(car.speed()) > 0.001) {
            return false;
        }
        TrainRec best = null;
        Set<Integer> to = null;
        double near = Double.POSITIVE_INFINITY;
        CUT.remove(o.train);
        Control.body(data, o);

        for (boolean tows : new boolean[] {true, false}) {
            if (best != null) break;
            if (!tows && fetch(data, o, car)) return true;
            for (TrainRec t : data.trains.values()) {
                if (t.tows.isEmpty() != tows && free(data, t, o)) {
                    CUT.add(o.train);
                    if (!fits(o, t.length)) continue;
                    Set<Integer> doors = doors(o, car, t);
                    double far = doors.isEmpty() ? Double.POSITIVE_INFINITY
                            : Control.journal().distance(t.train.toString(), doors, o.train.toString());
                    if (far < near) {
                        near = far;
                        best = t;
                        to = doors;
                    }
                }
            }
        }
        if (best == null) return false;
        HelpRec h = help(data, best, o);
        boolean idle = best.run == null;
        Stock.worked(best);
        summon(h, best, o, to);
        data.setDirty();
        Service.LOG.info("Train {}: too heavy, calling helper {} ({} blocks away)", o.name, best.name, Math.round(near));
        if (idle) {
            Control.begin(data, best);
        } else {
            Control.rebuild();
        }
        return true;
    }

    private static HelpRec help(DispatchData data, TrainRec t, TrainRec o) {
        TrackMap.Cluster track = Control.cluster(t.at);
        HelpRec h = new HelpRec();
        h.tractor = t;
        h.host = o.train;
        h.origin = t.run != null ? t.run.stops.get(0) : track == null ? "" : track.place;
        data.helps.put(t.train, h);
        return h;
    }

    private static void summon(HelpRec h, TrainRec t, TrainRec o, Set<Integer> doors) {
        Run r = new Run();
        r.owner = t.owner;
        r.help = o.train;
        r.stops.add(Control.map().net.berths.get(doors.iterator().next()).place());
        h.stage = HelpRec.CALLED;
        t.run = r;
        t.toward = o.train;
        Control.journal().guest(t.train.toString(), o.train.toString());
        JOBS.put(t.train, new Job());
    }

    private static final Map<UUID, Long> IDLE = new HashMap<>();
    private static final Map<UUID, Map.Entry<Long, Boolean>> BARE = new HashMap<>();

    private static boolean bare(SableTrain car) {
        long now = Service.time();
        var was = BARE.get(car.id());
        if (was != null && now - was.getKey() < 600 && now >= was.getKey()) return was.getValue();
        var sub = Loco.body(car);
        if (sub == null) return false;
        boolean r = Cab.motor(sub) && Loco.unfit(sub) != null;
        BARE.put(car.id(), Map.entry(now, r));
        return r;
    }

    static boolean may(DispatchData data, UUID car) {
        CarRec c = data.cars.get(car);
        return c == null || c.use && c.shift >= 0;
    }

    private static boolean fuelled(SableTrain car) {
        var x = Cargo.scan(Loco.body(car));
        return x.fuel() < 0 || x.fuel() * 20 >= x.fuelRoom();
    }

    static boolean wanted(DispatchData data, WagonRec wagons) {
        return taker(data, wagons) != null;
    }

    static TrainRec taker(DispatchData data, WagonRec w) {
        for (TrainRec train : data.trains.values()) {
            if (train.owner.equals(w.owner)) {
                for (Run r = train.run; r != null; r = r.back) {
                    if (r.sort && (w.name.equals(r.keep) || w.name.equals(r.wagons))) return train;
                    for (String s : r.ops) {
                        if (s.equalsIgnoreCase("+" + w.name)) return train;
                    }
                }
            }
        }
        return null;
    }

    private static void spares(DispatchData data, long now) {
        if (Control.map() == null || Control.journal() == null) return;
        Set<UUID> seen = new HashSet<>();
        Map<UUID, String> owners = new HashMap<>();
        for (TrainRec train : data.trains.values()) {
            seen.addAll(train.cars);
            owners.put(train.owner, train.ownerName);
        }
        for (HelpRec help : data.helps.values()) seen.addAll(help.tractor.cars);
        for (WagonRec w : data.wagons.values()) {
            seen.addAll(w.cars);
            boolean idle = w.around == null && !wanted(data, w);
            if (idle) Fleet.home(data, w);
            List<SableTrain> l = idle ? Shunt.live(w) : null;
            if (l != null && l.stream().allMatch(Rescue::bare)) Cab.quench(w.id, w.name, l, Service.now);
        }
        for (SableTrain x : List.copyOf(SableTrainRegistry.all())) {
            if (x.isGhost() || x.car() == null || !seen.add(x.id())) continue;
            List<SableTrain> l = SableScheduleRuntime.consistCars(x);
            for (SableTrain c : l) seen.add(c.id());
            UUID owner = Fleet.owner(data, x.id());
            if (owner == null || !owners.containsKey(owner) || Math.abs(x.speed()) > 0.001 || l.stream()
                    .anyMatch(c -> c.isGhost() || !may(data, c.id()) || !owner.equals(Fleet.owner(data, c.id()))
                        || !bare(c))) {
                IDLE.remove(x.id());
                continue;
            }

            if (now - IDLE.computeIfAbsent(x.id(), k -> now) < 400) continue;
            WagonRec w = enlist(data, l, owner, owners.get(owner), "kreiat_dispatch.fleet.role.1");
            if (w == null) continue;
            Service.LOG.info("Helper wagon '{}' is parked at '{}': registered", w.name, Service.place(w.at));
        }
    }

    static WagonRec enlist(DispatchData data, List<SableTrain> l, UUID owner, String ownerName, String key) {
        SableTrain car = l.get(0);
        int b = Control.standing(l);
        List<End> e = ends(car);
        if (b < 0 || !Control.free(b, null) && Control.laid(data, b) || e.size() < 2) return null;
        WagonRec w = new WagonRec();
        w.id = UUID.randomUUID();
        w.owner = owner;
        w.ownerName = ownerName;
        String s = called(l.stream().map(SableTrain::id).toList(), key);
        w.name = s;
        for (int i = 2; data.wagons(w.name, owner) != null; i++) w.name = s + " " + i;
        w.dimension = car.level().dimension().location().toString();
        w.at = Control.map().net.berths.get(b).name();
        w.full = Math.ceil(Loco.length(car) + 2);
        for (SableTrain c : l) w.cars.add(c.id());
        End end = e.get(Double.isNaN(e.get(0).tip) ? 1 : 0), z = e.get(end == e.get(0) ? 1 : 0);
        w.near = end.wheel;
        w.far = z.wheel;
        w.gap = 2 * (Double.isNaN(end.tip) ? 2 : end.tip) + JOINT;
        w.chunks = TrainChunks.hold(car.level(), w.id, TrainChunks.wanted(car, l));
        data.wagons.put(w.id, w);
        data.setDirty();
        Control.rebuild();
        return w;
    }

    static String called(Collection<UUID> cars, String key) {
        Set<String> all = new HashSet<>();
        for (UUID u : cars) {
            all.add(cars.size() == 1 ? Fleet.name(u) : Fleet.name(u).replaceAll("\\s*\\d+$", ""));
        }
        String s = all.size() == 1 ? all.iterator().next().trim() : "";
        return s.isEmpty() ? Tongue.cars(cars, key) : s;
    }

    private static String title(DispatchData data, Collection<UUID> cars, UUID owner) {
        String s = called(cars, "kreiat_dispatch.fleet.role.1"), r = s;
        for (int i = 2; data.wagons(r, owner) != null; i++) r = s + " " + i;
        return r;
    }

    private static boolean fetch(DispatchData data, TrainRec o, SableTrain car) {
        TIGHT.remove(o.train);
        Journal j = Control.journal();
        TrackMap m = Control.map();
        WagonRec what = null;
        TrainRec by = null;
        End near = null, far = null;
        double least = Double.POSITIVE_INFINITY;
        for (WagonRec w : data.wagons.values()) {
            List<SableTrain> cars = w.around == null && Fleet.may(data, w, o.owner) && w.dimension.equals(o.dimension)
                    && !wanted(data, w) ? Shunt.live(w) : null;
            int b = j.wagons(w.id.toString());
            if (cars == null || b < 0 || !cars.stream().allMatch(c -> bare(c) && may(data, c.id()) && fuelled(c))) {
                continue;
            }
            double own = Math.ceil(Loco.length(cars.get(0)) + 2);
            List<End> ends = ends(cars.get(0));
            if (ends.size() < 2) continue;
            if (!fits(o, own)) {
                TIGHT.put(o.train, tight(o, own));
                continue;
            }
            String at = m.net.berths.get(b).name();
            for (TrainRec t : data.trains.values()) {
                if (t.cars.size() == 1 && t.tows.isEmpty() && free(data, t, o)) {
                    for (int e = 0; e < 2; e++) {
                        End a = ends.get(Sweep.end(m.cluster(b), ends, e));
                        if (Double.isNaN(a.tip)) continue;
                        Journal c = j.copy();
                        c.unpark(at);
                        c.stand("fetch", o.owner.toString(), at, 1 - e);
                        String id = t.train.toString();
                        Set<Integer> doors = c.doors(id, "fetch", e);
                        double way = doors.isEmpty() ? Double.POSITIVE_INFINITY
                                : c.distance(id, doors), both = t.length + own;
                        if (!(way < 1e15)) continue;
                        c.unpark(at);
                        Set<Integer> to = doors(o, car, both, q -> c.between(id, both, Set.of(b), Set.of(q)));
                        if (to.isEmpty() || !((way += c.between(id, both, Set.of(b), to)) < least)) {
                            continue;
                        }
                        least = way;
                        what = w;
                        by = t;
                        near = a;
                        far = ends.get(ends.get(0) == a ? 1 : 0);
                    }
                }
            }
        }
        if (what == null) return false;
        double tip = ends(Loco.train(by.train)).stream().mapToDouble(End::tip).max().orElse(2);
        what.near = near.wheel;
        what.far = far.wheel;
        what.gap = near.tip + tip + JOINT;
        Fleet.lend(data, what, by.owner, by.ownerName);
        help(data, by, o).stage = HelpRec.FETCH;
        Run r = new Run();
        r.owner = by.owner;
        r.stops.add(m.net.berths.get(j.wagons(what.id.toString())).place());
        r.ops.add("+" + what.name);
        Stock.worked(by);
        by.run = r;
        data.setDirty();
        Control.rebuild();
        Service.LOG.info("Train {}: too heavy, {} will bring helper wagon '{}' from '{}' ({} blocks)", o.name, by.name,
                what.name, r.stops.get(0), Math.round(least));
        return true;
    }

    static boolean fetching(TrainRec train) {
        HelpRec h = help(train);
        return h != null && h.stage == HelpRec.FETCH && train.run != null && !train.run.ops.isEmpty();
    }

    static void fetched(DispatchData data, TrainRec t) {
        HelpRec help = data.helps.get(t.train);
        TrainRec o = data.trains.get(help.host);
        SableTrain car = o == null ? null : Loco.train(o.train);
        t.tows.clear();
        for (UUID u : t.cars) {
            if (!u.equals(t.train)) t.tows.add(u);
        }
        if (o != null && (car == null || !Control.placed(o.train) || Loco.body(car) == null)) return;
        Set<Integer> to = o == null ? Set.of() : doors(o, car, t);
        if (to.isEmpty()) {
            quit(data, help, o, true);
            return;
        }
        summon(help, t, o, to);
        data.setDirty();
        Control.rebuild();
        Service.LOG.info("Train {}: taking a helper wagon to train {}", t.name, o.name);
    }

    private static void split(DispatchData data, HelpRec help, TrainRec t, TrainRec o, SableTrain car, long now) {
        TrainRec w = new TrainRec();
        w.train = t.tows.iterator().next();
        w.owner = t.owner;
        w.ownerName = t.ownerName;
        w.dimension = t.dimension;
        w.name = title(data, t.tows, t.owner);
        w.cars.addAll(t.tows);
        w.at = o.at;
        t.cars.removeAll(t.tows);
        t.tows.clear();
        w.length = span(car, w.cars);
        t.length = span(car, t.cars);
        HelpRec g = new HelpRec();
        g.tractor = w;
        g.host = o.train;
        g.origin = t.train.toString();
        g.stage = HelpRec.JOINED;
        g.done = o.done;
        g.wagon = true;
        help.carrier = true;
        data.helps.put(w.train, g);
        Job job = new Job();
        job.calm = false;
        job.since = now;
        JOBS.put(w.train, job);
    }

    private static double span(SableTrain car, Set<UUID> cars) {
        List<SableTrain> order = new ArrayList<>();
        List<Vec3> v = Dock.wheels(car, order);
        double r = 8;
        Vec3 was = null;
        for (int i = 0; i < v.size(); i++) {
            if (cars.contains(order.get(i / 2).id())) {
                if (was != null) r += was.distanceTo(v.get(i));
                was = v.get(i);
            }
        }
        return Math.ceil(r);
    }

    private static void carried(DispatchData data, HelpRec help, TrainRec t, TrainRec o, SableTrain car,
            List<SableTrain> cars, Job job, boolean here, long now) {
        if (now < job.next || !o.legs.isEmpty() || !Control.placed(o.train) || Loco.partial(car)
                || Math.abs(car.speed()) > 0.001) {
            return;
        }
        job.next = now + 40;
        if (release(data, help, t, o, car, cars, job, now)) return;
        List<SableTrain> order = new ArrayList<>();
        Dock.wheels(car, order);
        boolean edge = !order.isEmpty()
                && (t.cars.contains(order.get(0).id()) || t.cars.contains(order.get(order.size() - 1).id()));
        if (!here && !edge && !job.tried) {
            job.tried = true;
            return;
        }
        if (!here && !edge && Swap.wanted(o) || ++job.tries < 10) return;

        help.carrier = false;
        help.done = o.done;
        for (HelpRec g : of(o)) {
            if (g.wagon && g.origin.equals(t.train.toString())) {
                t.tows.addAll(g.tractor.cars);
                t.cars.addAll(g.tractor.cars);
                t.length += g.tractor.length;
                data.helps.remove(g.tractor.train);
                JOBS.remove(g.tractor.train);
            }
        }
        data.setDirty();
        Service.LOG.info("Train {}: cannot uncouple {} here, going on together", o.name, t.name);
    }

    static void parked(DispatchData data, WagonRec wagons) {
        for (HelpRec help : List.copyOf(data.helps.values())) {
            if (help.wagon && wagons.cars.containsAll(help.tractor.cars)) {
                data.helps.remove(help.tractor.train);
                JOBS.remove(help.tractor.train);
                data.setDirty();
            }
        }
    }

    static Set<String> depots(DispatchData data, UUID owner) {
        Set<String> r = new LinkedHashSet<>();
        for (Depot depot : data.depots) {
            if (depot.owner().equals(owner) && Control.map().place(depot.place()) != null) {
                r.add(Control.map().place(depot.place()));
            }
        }
        return r;
    }

    static Set<Integer> doors(DispatchData data, TrainRec t, Run run) {
        TrackMap m = Control.map();
        if (m == null || Control.journal() == null) return Set.of();
        if (run.home) {
            String p = m.place(run.stops.get(0));
            Set<Integer> all = p == null ? new TreeSet<>() : new TreeSet<>(m.net.place(p)), free = new TreeSet<>(all);
            free.removeIf(b -> !Control.free(b, t.train));
            if (!free.isEmpty()) return free;
            int at = m.berth(t.at);
            if (at >= 0 && !Control.free(at, t.train)) all.remove(at);
            return all;
        }
        HelpRec h = data.helps.get(t.train);
        TrainRec o = data.trains.get(run.help);
        SableTrain car = o == null ? null : Loco.train(o.train);
        if (h == null || car == null || h.stage != HelpRec.CALLED || !Control.placed(o.train)) {
            return Set.of();
        }
        Job j = job(t);
        if (Service.now - j.looked >= 20 || j.map != m) {
            j.looked = Service.now;
            j.map = m;
            j.doors = doors(o, car, t);
        }
        return j.doors;
    }

    static boolean work(DispatchData data, TrainRec t, long now) {
        HelpRec help = data.helps.get(t.train);
        Job j = job(t);
        if (help == null || help.stage != HelpRec.CALLED || now < j.next) return false;
        j.next = now + 20;
        TrainRec o = data.trains.get(help.host);
        SableTrain car = Loco.train(t.train), y = o == null ? null : Loco.train(o.train);
        if (car == null || y == null || Math.abs(car.speed()) > 0.001 || Math.abs(y.speed()) > 0.001
                || !Control.placed(o.train)) {
            return false;
        }
        Loco.reseat(y);
        Loco.reseat(car);
        if (!locate(j, t, o, car, y) || !Control.assist(t, o, Control.map().items(j.road))) return false;
        help.stage = HelpRec.NEAR;
        j.since = 0;
        data.setDirty();
        Service.LOG.info("Train {}: approaching train {}, {} blocks to go", t.name, o.name, Math.round(j.edge));
        return false;
    }

    static void tick(MinecraftServer server, DispatchData data) {
        long now = Service.time();
        for (HelpRec help : List.copyOf(data.helps.values())) {
            if (data.helps.get(help.tractor.train) == help) step(data, help, now);
        }
        if (Service.starting() || server.getTickCount() % 20 != 11) return;
        spares(data, now);
        if (Control.map() != null && Control.journal() != null) {
            for (TrainRec t : List.copyOf(data.trains.values())) taken(data, t);
        }
        for (TrainRec o : List.copyOf(data.trains.values())) {
            if (!Cab.heavy(o)) {
                SAID.remove(o.train);
                CUT.remove(o.train);
                ASKED.remove(o.train);
                continue;
            }
            if (call(data, o)) {
                SAID.remove(o.train);
                ASKED.remove(o.train);
                continue;
            }

            if (now - ASKED.computeIfAbsent(o.train, k -> now) < PATIENCE) continue;

            if (SAID.add(o.train)) {
                TrainStatusChat.cannotContinue(Loco.train(o.train),
                        Component.translatable("kreiat_dispatch.engine.heavy" + (CUT.contains(o.train) ? ".cut" : ""),
                            o.name));
            }
        }
    }

    private static void step(DispatchData data, HelpRec h, long now) {
        TrainRec o = data.trains.get(h.host), t = h.tractor;
        if (h.stage == HelpRec.JOINED) {
            if (o != null) joined(data, h, t, o, now);
            return;
        }

        if (data.trains.get(t.train) != t) {
            data.helps.remove(t.train);
            JOBS.remove(t.train);
            data.setDirty();
            return;
        }
        if (t.trouble.equals("loading") || o != null && o.trouble.equals("loading")) return;
        if (o == null || t.run == null || (h.stage == HelpRec.FETCH ? t.run.ops.isEmpty() : !h.host.equals(t.run.help))
                || Set.of("player", "foreign", "derailed", "split", "torn", "lost").contains(t.trouble)) {
            quit(data, h, o, true);
            return;
        }

        if (h.stage != HelpRec.NEAR) {
            if (Shunt.joining(t) || !t.tows.isEmpty() && h.stage == HelpRec.FETCH) return;
            if (o.legs.isEmpty() && o.where.isEmpty() && Control.placed(o.train)) quit(data, h, o, false);
        } else {
            near(data, h, t, o, now);
        }
    }

    private static void quit(DispatchData data, HelpRec h, TrainRec o, boolean refuse) {
        TrainRec t = h.tractor;
        data.helps.remove(t.train);
        JOBS.remove(t.train);
        data.setDirty();
        if (refuse && o != null) REFUSED.put(key(t, o), Service.time() + REFUSE);
        Service.LOG.info("Train {}: help cancelled", t.name);

        if (t.run == null || t.run.help != null || h.stage == HelpRec.FETCH && !t.run.ops.isEmpty()) {
            t.run = home(data, t, h.origin, null, 0);
            SableTrain car = Loco.train(t.train);
            if (h.stage == HelpRec.NEAR && car != null && !t.trouble.equals("player") && !t.trouble.equals("foreign")) {
                Loco.clear(car);
            }
        }
        Control.rebuild();
    }

    private static void near(DispatchData data, HelpRec help, TrainRec t, TrainRec o, long now) {
        SableTrain x = Loco.train(t.train), y = Loco.train(o.train);
        if (x == null || y == null) return;
        Job j = job(t);
        if (SableScheduleRuntime.consistCars(x).size() > t.cars.size()) {
            join(data, help, t, o, y, j, now);
            return;
        }
        j.key = SableScheduleRuntime.consistKey(x);
        j.hostKey = SableScheduleRuntime.consistKey(y);
        if (!Control.placed(t.train) || !Control.placed(o.train)) {
            if (j.lost == 0) {
                j.lost = now;
            } else if (now - j.lost > 400) quit(data, help, o, true);
            return;
        }
        j.lost = 0;

        boolean ready = Cab.roll(t);
        if (Service.now % 5 != 0 || !ready) return;
        SableScheduleRuntime runtime = SableScheduleRuntime.forConsist(x);
        var c = x.car().carriage().center();
        if (c != null && (j.was == null || j.was.distanceTo(new Vec3(c.x, c.y, c.z)) > 0.3)) {
            j.was = new Vec3(c.x, c.y, c.z);
            j.stall = now;
        }

        if (now - j.stall >= STALL && runtime != null && runtime.state != SableScheduleRuntime.State.POST_TRANSIT) {
            Loco.clear(x);
            j.was = null;
            j.since = now;
            return;
        }
        if (Math.abs(x.speed()) > 0.001) {
            j.since = now;
            return;
        }
        if (now - j.since < 30
                || runtime != null && runtime.state != SableScheduleRuntime.State.POST_TRANSIT && now - j.since < 600) {
            return;
        }
        if (!locate(j, t, o, x, y) || Double.isNaN(j.own.tip)) {
            if (now - j.since > 1200) quit(data, help, o, true);
            return;
        }
        double gap = j.host.tip + j.own.tip + JOINT;
        if (j.tries == 0 && j.edge - gap > BEFORE + 3) {
            if (++j.far > 6) {
                quit(data, help, o, true);
            } else {
                drive(data, t, x, j, gap + BEFORE, false, now);
            }
            return;
        }
        if (!Double.isNaN(j.asked)) {
            j.lack = Math.clamp(j.lack + j.edge - j.asked - (j.edge < gap ? 0 : 0.5), 0, 12);
        }
        if (j.tries >= TRIES) {
            if (++j.rounds >= ROUNDS) {
                Service.LOG.warn("Train {}: could not couple to train {}", t.name, o.name);
                quit(data, help, o, true);
                return;
            }
            j.tries = 0;
            j.lack = 0;
            j.asked = Double.NaN;
            drive(data, t, x, j, j.tail + BACK, true, now);
            return;
        }
        j.tries++;
        j.asked = gap - PUSH - j.tries + 1;
        Service.LOG.info("Train {}: {} is {} blocks away, creeping up ({})", t.name, o.name,
                Math.round((j.edge - gap) * 10) / 10.0, j.tries);
        drive(data, t, x, j, j.asked - j.lack, false, now);
    }

    private static void drive(DispatchData data, TrainRec train, SableTrain car, Job job, double at, boolean back,
            long now) {
        TrackMap.Spot spot = job.road.at(at);
        job.mark = TrackMap.point(spot.seg(),
                new TrackMap.Mark(UUID.randomUUID(), train.name, null, spot.at(), back ? spot.sense()
                    : -spot.sense(), false),
                spot.at());
        job.since = job.stall = now;
        job.was = null;
        train.move = UUID.randomUUID();
        data.setDirty();
        Loco.creep(car, train.move, job.mark);
    }

    private static void join(DispatchData data, HelpRec help, TrainRec t, TrainRec o, SableTrain car, Job job,
            long now) {
        List<SableTrain> cars = SableScheduleRuntime.consistCars(car);
        Set<UUID> all = new LinkedHashSet<>();
        for (SableTrain c : cars) all.add(c.id());
        if (!all.containsAll(o.cars) || !all.containsAll(t.cars)) return;

        for (UUID k : new UUID[] {SableScheduleRuntime.consistKey(car), job.key, job.hostKey, t.train, o.train}) {
            if (k != null) Loco.clear(car, k);
        }
        Loco.rest(Loco.train(t.train));
        help.stage = HelpRec.JOINED;
        help.done = o.done;
        t.run = null;
        t.toward = null;
        t.move = null;
        t.aim = null;
        t.legs.clear();
        t.trouble = t.where = "";
        data.trains.remove(t.train);
        Service.quit(t);
        Service.recar(o, all);
        o.length = Math.ceil(Control.length(car));
        o.legs.clear();
        o.move = null;
        o.aim = null;
        o.chunks = TrainChunks.hold(car.level(), o.train, TrainChunks.wanted(car, cars));
        TrainChunks.release(t.train);
        Cab.helped(o);
        Job k = new Job();
        k.calm = false;
        k.since = now;
        JOBS.put(t.train, k);
        if (!t.tows.isEmpty() && t.cars.containsAll(t.tows) && t.tows.size() < t.cars.size()) {
            split(data, help, t, o, car, now);
        } else {
            t.tows.clear();
        }
        Loco.label(Loco.train(t.train), t.name, state(t));
        data.setDirty();
        Control.rebuild();
        Service.LOG.info("Train {}: helper {} coupled, {} wagons now", o.name, t.name, cars.size());
    }

    private static void joined(DispatchData data, HelpRec help, TrainRec t, TrainRec o, long now) {
        SableTrain car = Loco.train(o.train);
        if (car == null || o.trouble.equals("loading")) return;
        List<SableTrain> cars = SableScheduleRuntime.consistCars(car);
        Set<UUID> all = new HashSet<>();
        for (SableTrain c : cars) all.add(c.id());
        Job j = job(t);

        boolean here = o.run != null && o.run.tug != null, turn = here && o.run.stop == Swap.MID
                && (o.run.off ? !help.wagon && o.run.tug.equals(t.train) && o.at.equals(o.run.flip)
                    : help.carrier && o.run.flip.isEmpty());
        if (Flip.active(o) || here && !turn && j.cut == 0) return;
        boolean gone = Collections.disjoint(all, t.cars), still = Math.abs(car.speed()) < 0.001;
        if (j.cut > 0) {
            if (gone) {
                restore(data, help, t, o, car, cars, j.home);
                return;
            }
            if (now - j.cut < 100) return;
            j.cut = 0;
            j.next = now + 200;
            Service.recar(o, all);
            return;
        }
        if (gone) {
            SableTrain x = Loco.train(t.train);
            if (j.lost == 0) j.lost = now;
            if (now - j.lost > 100 && still && x != null && !x.isGhost() && !Loco.partial(car)) {
                Service.LOG.warn("Train {}: helper {} broke away", o.name, t.name);
                restore(data, help, t, o, car, cars, home(data, t, help.origin, null, 0));
            }
            return;
        }
        j.lost = 0;
        if (!j.calm) {
            if (!still) {
                j.since = now;
            } else if (now - j.since >= CALM && !Loco.partial(car)) j.calm = true;
            return;
        }
        if (help.carrier) {
            carried(data, help, t, o, car, cars, j, here, now);
            return;
        }
        if (!here && Swap.wanted(o)) {
            if (now >= j.next && still && o.legs.isEmpty() && Control.placed(o.train) && !Loco.partial(car)) {
                j.next = now + 20;
                if (o.run.arrivedAt < 0) Swap.start(data, o, car, help, false);
            }
            return;
        }
        if (!here && o.run != null && !j.force && (o.run.then == 2 || o.done == help.done && o.run.far == 0
                && !moved(help, o)) || now < j.next || !still || !o.legs.isEmpty() || !Control.placed(o.train)
                    || Loco.partial(car)) {
            return;
        }
        j.next = now + 40;
        if (!here && !o.at.equals(j.stuck) && Swap.inside(car, help)) {
            if (o.run != null && o.run.arrivedAt >= 0 && !j.force) return;
            if (Swap.start(data, o, car, help, true)) {
                j.stuck = o.at;
                j.force = false;
                return;
            }
        }
        if (!help.wagon && release(data, help, t, o, car, cars, j, now)) return;

        Service.LOG.info("Train {}: cannot uncouple helper {} here, it has no way out", o.name, t.name);
        help.done = o.done;
        j.stuck = o.at;
        j.kept = j.force;
        j.force = false;
        j.next = now + 1200;
    }

    private static boolean release(DispatchData data, HelpRec help, TrainRec t, TrainRec o, SableTrain y,
            List<SableTrain> cars, Job job, long now) {
        TrackMap.Cluster track = Control.cluster(o.at);
        if (track == null || Control.standing(cars) != track.idx || !Control.free(track.idx, o.train)) {
            return false;
        }
        List<SableTrain> order = new ArrayList<>();
        List<Vec3> v = Dock.wheels(y, order);
        if (v.size() != 2 * cars.size()) return false;
        boolean first = t.cars.contains(order.get(0).id());
        int n = t.cars.size(), cut = first ? n - 1 : order.size() - n - 1;
        for (int i = 0; i < order.size(); i++) {
            if (t.cars.contains(order.get(i).id()) != (first ? i <= cut : i > cut)) return false;
        }
        double mine = Dock.along(track, v.get(first ? 0 : v.size() - 1))[0],
                other = Dock.along(track, v.get(first ? v.size() - 1 : 0))[0];
        job.home = home(data, t, help.origin, track, mine > other ? 1 : 0);
        if (job.home == null) return false;
        Set<UUID> rest = new LinkedHashSet<>();
        for (SableTrain x : cars) {
            if (!t.cars.contains(x.id())) rest.add(x.id());
        }
        Loco.clear(y);
        if (!ConnectorDetachers.decoupleBetween(y.level(), order.get(cut).car().subLevelId(),
                order.get(cut + 1).car().subLevelId())) {
            return false;
        }
        Service.recar(o, rest);
        job.cut = now;
        return true;
    }

    private static void restore(DispatchData data, HelpRec help, TrainRec t, TrainRec o, SableTrain car,
            List<SableTrain> cars, Run home) {
        Set<UUID> rest = new LinkedHashSet<>();
        for (SableTrain x : cars) rest.add(x.id());
        data.helps.remove(t.train);
        JOBS.remove(t.train);
        if (help.wagon) {
            Service.recar(o, rest);
            o.length = Math.ceil(Control.length(car));
            data.setDirty();
            Control.rebuild();
            return;
        }
        t.at = o.at;
        t.legs.clear();
        t.move = null;
        t.trouble = t.where = "";
        t.run = home;
        data.trains.put(t.train, t);
        Service.recar(o, rest);
        Service.add(t);
        o.length = Math.ceil(Control.length(car));
        SableTrain x = Loco.train(t.train);
        if (x != null) {
            t.chunks = TrainChunks.hold(x.level(), t.train, TrainChunks.wanted(x, SableScheduleRuntime.consistCars(x)));
        }
        data.setDirty();
        Control.rebuild();
        Service.LOG.info("Train {}: helper {} uncoupled, going to '{}'", o.name, t.name, home == null ? "?"
                : home.stops.get(0));
    }

    static boolean depot(DispatchData data, TrainRec train) {
        TrackMap.Cluster track = Control.cluster(train.at);
        if (track != null) {
            for (Depot x : data.depots) {
                if (x.owner().equals(train.owner) && track.place.equals(Control.map().place(x.place()))) {
                    return true;
                }
            }
        }
        return false;
    }

    static int waiting(DispatchData data, Depot depot) {
        String p = Control.map() == null ? null : Control.map().place(depot.place());
        int n = 0;
        if (p != null) {
            for (TrainRec train : data.trains.values()) {
                TrackMap.Cluster track = Control.cluster(train.at);
                if (train.run == null && train.legs.isEmpty() && train.owner.equals(depot.owner()) && track != null
                        && track.place.equals(p) && Cab.tractor(train)) {
                    n++;
                }
            }
        }
        return n;
    }

    static Run back(DispatchData data, TrainRec train) {
        return !Cab.tractor(train) || !depot(data, train) ? null : trip(train, Control.cluster(train.at).place);
    }

    static Run trip(TrainRec train, String place) {
        Run run = new Run();
        run.owner = train.owner;
        run.home = true;
        run.stops.add(place);
        return run;
    }

    static void leave(DispatchData data, TrainRec train) {
        leave(data, train, "");
    }

    static void leave(DispatchData data, TrainRec train, String origin) {
        leave(data, train, origin, Set.of());
    }

    static void leave(DispatchData data, TrainRec train, String origin, Set<Integer> not) {
        if (train.hold || (train.run = home(data, train, origin, null, 0, not)) == null) return;
        data.setDirty();
        Control.begin(data, train);
    }

    static boolean aside(DispatchData data, TrainRec t, Set<Integer> not) {
        if (t.run.pick && t.run.ops.size() == 1 && t.run.ops.get(0).isEmpty()) return false;

        TrackMap m = Control.map();
        TrackMap.Cluster best = null;
        double near = 1e15;
        for (TrackMap.Cluster track : m.clusters) {
            if (not.contains(track.idx)
                    || track.place.equals(Control.cluster(t.at) == null ? "" : Control.cluster(t.at).place)
                    || m.net.berths.get(track.idx).length() < t.length || !Control.free(track.idx, t.train)) {
                continue;
            }
            double v = Control.journal().distance(t.train.toString(), Set.of(track.idx));
            if (v < 1e15) {
                v += (m.loop(track.idx) ? 8000 : 0)
                        + (track.marks.stream().anyMatch(q -> q.station() != null) ? 2500 : 0);
            }
            if (v < near) {
                near = v;
                best = track;
            }
        }
        if (best == null) return false;
        Run q = trip(t, best.place);
        q.home = false;
        q.pick = true;
        q.ops.add("");
        q.back = t.run;
        t.run = q;
        data.setDirty();
        Control.begin(data, t);
        return true;
    }

    private static void taken(DispatchData data, TrainRec t) {
        Run r = t.run;
        if (r == null || !r.home || !t.legs.isEmpty() || !t.trouble.isEmpty() || !Control.placed(t.train)
                || Control.journal().moving(t.train.toString())) {
            return;
        }
        String p = Control.map().place(r.stops.get(0));
        if (p != null) {
            for (int b : Control.map().net.place(p)) {
                if (Control.free(b, t.train)) return;
            }
        }
        t.run = home(data, t, "", null, 0);
        data.setDirty();
        Control.rebuild();
        Service.LOG.info("Train {}: '{}' is already taken, {}", t.name, r.stops.get(0), t.run == null ? "staying here"
                : "going to '" + t.run.stops.get(0) + "'");
    }

    private static Run home(DispatchData data, TrainRec train, String origin, TrackMap.Cluster track, int end) {
        return home(data, train, origin, track, end, Set.of());
    }

    private static Run home(DispatchData data, TrainRec train, String origin, TrackMap.Cluster track, int end,
            Set<Integer> not) {
        TrackMap m = Control.map();
        if (m == null || Control.journal() == null) return null;

        if (Shunter.base(train) != null) {
            for (Set<String> l : Shunter.parks(train)) {
                String best = null;
                double near = Double.POSITIVE_INFINITY;
                for (String p : l) {
                    double far = far(m, train, p, track, end, not);
                    if (far < near) {
                        near = far;
                        best = p;
                    }
                }
                if (best != null) return trip(train, best);
            }
            return null;
        }
        Set<String> depots = depots(data, train.owner), spare = new LinkedHashSet<>();
        for (TrackMap.Cluster c : m.clusters) {
            if (c.marks.stream().allMatch(q -> q.station() == null)) spare.add(c.place);
        }
        String from = origin.isEmpty() ? null : m.place(origin);
        Set<String> was = from == null ? Set.of() : Set.of(from);
        for (Set<String> l : List.of(from != null && depots.contains(from)
                ? was : Set.<String>of(), depots, was, spare)) {
            String best = null;
            double near = Double.POSITIVE_INFINITY;
            for (String p : l) {
                double far = far(m, train, p, track, end, not);
                if (far < near) {
                    near = far;
                    best = p;
                }
            }
            if (best != null) return trip(train, best);
        }
        return null;
    }

    private static double far(TrackMap map, TrainRec t, String place, TrackMap.Cluster track, int end,
            Set<Integer> not) {
        Set<Integer> to = new TreeSet<>();
        for (int b : map.net.place(place)) {
            if ((track == null || b != track.idx) && !not.contains(b) && map.net.berths.get(b).length() >= t.length
                    && Control.free(b, t.train)) {
                to.add(b);
            }
        }
        double r = Double.POSITIVE_INFINITY;
        if (to.isEmpty()) return r;
        if (track == null) {
            SableTrain x = Loco.train(t.train);
            var p = x == null ? null : x.car().carriage().center();
            for (TrackMap.Cluster c : map.clusters) {
                if (p != null && to.contains(c.idx)) {
                    Vec3 v = c.seg.pos((c.left + c.right) / 2);
                    r = Math.min(r, Math.hypot(v.x - p.x, v.z - p.z));
                }
            }
            return r;
        }
        for (Net.Leg leg : map.net.legs) {
            if (!leg.pull() && leg.from() == track.idx && leg.fromEnd() == end) {
                r = Math.min(r,
                        leg.length() + (to.contains(leg.to()) ? 0 : Control.journal().after(leg, t.length, true, to)));
            }
        }
        return r >= 1e15 ? Double.POSITIVE_INFINITY : r;
    }

    static Component why(TrainRec o) {
        for (HelpRec help : of(o)) {
            if (help.stage != HelpRec.JOINED) {
                return Component.translatable("kreiat_dispatch.why.heavy." + (help.stage == HelpRec.NEAR ? "near"
                        : help.stage == HelpRec.FETCH || !help.tractor.tows.isEmpty() ? "fetch"
                        : "called"), help.tractor.name);
            }
        }
        if (o.run != null && TIGHT.containsKey(o.train) && ahead(o).contains(TIGHT.get(o.train))) {
            return Component.translatable("kreiat_dispatch.why.heavy.long", TIGHT.get(o.train));
        }
        return Component.translatable("kreiat_dispatch.why.heavy"
                + (!SAID.contains(o.train) ? ".look" : CUT.contains(o.train) ? ".cut" : ""));
    }

    static Component state(TrainRec train) {
        HelpRec h = help(train);
        TrainRec o = h == null ? null : Service.data().trains.get(h.host);
        return o == null ? null
                : Component.translatable("kreiat_dispatch.why.helps."
                    + (h.carrier ? "gave" : h.stage == HelpRec.CALLED && !train.tows.isEmpty() ? "tows" : h.stage),
                        o.name);
    }
}
