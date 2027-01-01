package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.drive.SableTrainDriver;
import com.lycoris.loconautics.trainphysics.rail.RailCarriage;
import com.lycoris.loconautics.trainphysics.state.CreateTrainShadow;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.lycoris.loconautics.trainphysics.station.TrainStations;
import com.roma.kreiatdispatch.DispatchData.*;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.station.GlobalStation;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.UnaryOperator;
import kreiat.dispatch.core.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

/**
 * Connects the dispatcher core to the world: builds the map and the journal, puts real trains on them, carries out
 * permits.
 */
final class Control {
    private static final int EVERY = 5;
    static final double HEAVY = 120;
    private static TrackMap map;
    private static Journal journal;

    static Journal journal() {
        return journal;
    }

    private static long signature;

    private static double alone(TrainRec t) {
        if (t.cars.size() < 2) return Shunt.braking(t) ? -1 : t.length;

        Flip.Head h = LEAST.containsKey(t.train) ? null : Flip.head(Loco.train(t.train));
        return h == null || h.order().size() != t.cars.size() ? -1 : t.length * h.together() / h.order().size();
    }

    private static double rough(TrainRec t) {
        Flip.Head h = Flip.head(Loco.train(t.train));
        return h == null ? t.length / Math.max(1, t.cars.size()) : t.length * h.together() / h.order().size();
    }

    private static final Map<UUID, Double> LEAST = new HashMap<>();
    private static double most;
    private static boolean dirty = true;
    private static final Map<String, Dispatcher> DEPOTS = new HashMap<>();
    private static final Map<UUID, List<Integer>> IN = new HashMap<>();
    private static final Map<String, String> HEADING = new HashMap<>();
    private static final Map<UUID, Set<Long>> RAILS = new HashMap<>();
    private static final Map<Integer, String> FOREIGN = new HashMap<>();
    private static List<String> notes = List.of();

    static void forget() {
        map = null;
        journal = null;
        STRAY.clear();
        ONLY.clear();
        LEAST.clear();
        most = 0;
        signature = 0;
        dirty = true;
        DEPOTS.clear();
        IN.clear();
        RAILS.clear();
        FOREIGN.clear();
        HEADING.clear();
        BACK.clear();
        BLIND.clear();
        notes = List.of();
    }

    static void rebuild() {
        dirty = true;
    }

    static List<Integer> items(UUID train) {
        return IN.getOrDefault(train, List.of());
    }

    static Set<Integer> busy() {
        Set<Integer> r = new HashSet<>(FOREIGN.keySet());
        IN.values().forEach(r::addAll);
        if (journal != null) {
            for (WagonRec w : Service.data().wagons.values()) {
                int b = journal.wagons(w.id.toString());
                if (b >= 0) r.add(b);
            }
        }
        return r;
    }

    static boolean placed(UUID train) {
        return IN.containsKey(train);
    }

    static List<String> notes() {
        return notes;
    }

    private static boolean usable(TrainRec train) {
        return train.trouble.isEmpty() || train.trouble.startsWith("held:") || train.trouble.equals("points");
    }

    private static final Map<UUID, TrackMap.Pull> PULL = new HashMap<>();
    private static final double ASTERN = 0.6;

    private static UUID mark(UUID train) {
        return UUID.nameUUIDFromBytes(("pull/" + train).getBytes(StandardCharsets.UTF_8));
    }

    private static boolean pulling(TrainRec t) {
        return !t.turned && PULL.containsKey(t.train);
    }

    static boolean backing(TrainRec t) {
        return t.turned && !t.legs.isEmpty() && PULL.containsKey(t.train);
    }

    static double slow(UUID car) {
        if (PULL.isEmpty()) return Double.POSITIVE_INFINITY;
        TrainRec train = Service.rec(car);
        return train != null && backing(train) ? ASTERN : Double.POSITIVE_INFINITY;
    }

    private static GlobalStation target(TrainRec t) {
        return station(t.train, pulling(t) ? mark(t.train) : t.legs.get(t.legs.size() - 1).station());
    }

    private static boolean aims(TrainRec t, UUID station) {
        return !t.legs.isEmpty()
                && (pulling(t) ? mark(t.train) : t.legs.get(t.legs.size() - 1).station()).equals(station);
    }

    private static void turn(DispatchData data, TrainRec t, SableTrain train, List<Integer> items) {
        TrackMap.Pull pull = PULL.get(t.train);
        if (!pull.items().containsAll(under(SableScheduleRuntime.consistCars(train), false))) {
            t.more += 6;
            if (pull.stop(t.length, t.more) == null) {
                Service.LOG.info("Train {}: did not fit past the switch", t.name);
                t.more = 0;
                drop(t);
                return;
            }
        } else {
            while (items.size() > 1 && items.get(0) != pull.far()) release(t, items);
            t.turned = true;
            t.more = 0;
            t.dir = 0;
            rails(t);
        }
        GlobalStation station = target(t);
        if (station == null) {
            dirty = true;
            return;
        }
        t.move = UUID.randomUUID();
        data.setDirty();
        Loco.creep(train, t.move, station);
        Service.LOG.info("Train {}: {}", t.name, t.turned ? "past the switch, backing up to " + station.name
                : "tail is still on the switch, moving on a little");
    }

    private static void release(TrainRec t, List<Integer> items) {
        int i = items.remove(0);
        journal.passed(t.train.toString(), i < TrackMap.RES, i < TrackMap.RES ? i : i - TrackMap.RES);
    }

    static Set<Long> railsOf(UUID train) {
        return RAILS.getOrDefault(train, Set.of());
    }

    static int heading(UUID train, UUID station, TravellingPoint nose) {
        TrainRec t = Service.rec(train);
        if (map == null || t == null || !aims(t, station)) return 0;
        TrackMap.Spot s = map.spot(nose.node1, nose.node2, nose.position);
        if (backing(t)) {
            TrackMap.Pull pull = PULL.get(t.train);
            int to = s == null ? 0 : pull.back(s.seg());
            return to == 0 ? t.dir : s.sense() == to ? 1 : -1;
        }
        if (s != null) {
            for (LegRec legRec : t.legs) {
                TrackMap.Cluster track = legRec.out() < 0 ? null : cluster(legRec.from());
                if (track != null && s.seg() == track.seg) {
                    return s.sense() == (legRec.out() == 1 ? 1 : -1) ? 1 : -1;
                }
            }
        }

        return t.dir;
    }

    static void heads(UUID train, int dir) {
        TrainRec t = Service.rec(train);
        if (t != null && !t.legs.isEmpty() && t.dir != dir) {
            t.dir = dir;
            Service.data().setDirty();
        }
    }

    static boolean around(UUID train) {
        TrainRec t = Service.rec(train);
        return t != null && t.legs.size() > 1;
    }

    static Set<Long> allowed(UUID train, UUID station) {
        Set<Long> h = Rescue.allowed(train, station);
        if (h == null) h = Flip.allowed(train, station);
        if (h != null) return h;
        Set<Long> r = RAILS.get(train);
        TrainRec t = Service.rec(train);

        if (t != null && t.legs.isEmpty() && station.equals(t.aim) && map != null) {
            for (TrackMap.Cluster track : map.clusters) {
                if (map.net.berths.get(track.idx).name().equals(t.at)) {
                    return Rescue.under(train, map.edges(track));
                }
            }
        }
        return r == null || t == null || !aims(t, station) ? null : r;
    }

    static Journal.Reason reason(TrainRec train) {
        return sound(cause(train));
    }

    static Journal.Reason sound(Journal.Reason reason) {
        TrainRec o = reason == null || reason.why() != Journal.Why.BROKEN || reason.other() == null ? null
                : Service.data()
                    .trains.values()
                    .stream()
                    .filter(x -> x.train.toString().equals(reason.other()))
                    .findFirst()
                    .orElse(null);
        return o == null || !o.trouble.isEmpty() || !o.where.isEmpty() || o.aside ? reason
                : new Journal.Reason(Journal.Why.SHUNTS, reason.other());
    }

    static Set<Integer> goal(TrainRec train, String place) {
        Set<Integer> s = train.run == null || train.run.help != null || train.run.tug != null
                || !train.run.clean.isEmpty() ? null : Dock.doors(Service.data(), train, train.run, train.run.stop);
        return s == null ? map.net.place(place) : s;
    }

    private static Journal.Reason cause(TrainRec t) {
        if (journal == null || !IN.containsKey(t.train)) return null;
        Journal.Reason r = journal.reason(t.train.toString());
        String place = t.run == null ? null : map.place(t.run.stops.get(t.run.stop));
        if (r.why() == Journal.Why.NONE && place != null
                && (Shunt.op(t.run, t.run.stop) == null
                    || t.legs.isEmpty() && t.run.arrivedAt < 0 && !Shunt.op(t.run, t.run.stop).take())
                && Double.isInfinite(journal.distance(t.train.toString(), goal(t, place)))) {
            r = new Journal.Reason(Journal.Why.NO_WAY, null);
        }

        if (r.why() == Journal.Why.NONE && place != null && t.legs.isEmpty() && t.run.arrivedAt < 0
                && Shunt.op(t.run, t.run.stop) != null && Shunt.op(t.run, t.run.stop).take()) {
            Set<Integer> doors = Shunt.doors(Service.data(), t, t.run, t.run.stop);
            if (doors != null && (doors.isEmpty() || Double.isInfinite(journal.distance(t.train.toString(), doors)))) {
                return new Journal.Reason(Journal.Why.NO_WAY, null);
            }
        }
        if (r.why() == Journal.Why.NO_WAY && place != null
                && map.clusters.stream().noneMatch(c -> c.place.equals(place)
                    && map.net.berths.get(c.idx).length() >= t.length)) {
            return new Journal.Reason(r.why(), "=");
        }
        String litter = r.why() == Journal.Why.NO_WAY && place != null ? Litter.shuts(t, goal(t, place)) : null;
        if (litter != null) return new Journal.Reason(r.why(), "!" + litter);

        String sick = r.why() == Journal.Why.NO_WAY && place != null ? journal.cutBy(t.train.toString(), goal(t, place))
                : null;
        if (sick != null) return new Journal.Reason(Journal.Why.BROKEN, sick);
        if (r.why() == Journal.Why.NO_WAY && place != null) {
            for (TrainRec o : Service.data().trains.values()) {
                if (o.aside && o != t && Loco.train(o.train) != null) {
                    Set<Integer> b = new HashSet<>(), q = new HashSet<>();
                    for (int i : under(SableScheduleRuntime.consistCars(Loco.train(o.train)), true)) {
                        if (FOREIGN.containsKey(i)) {
                            if (i < TrackMap.RES) {
                                b.add(i);
                            } else {
                                q.add(i - TrackMap.RES);
                            }
                        }
                    }
                    if (!Double.isInfinite(journal.without(t.train.toString(), goal(t, place), b, q))) {
                        return new Journal.Reason(Journal.Why.BROKEN, o.train.toString());
                    }
                }
            }
        }

        if (r.why() == Journal.Why.NO_WAY && FOREIGN.isEmpty()) {
            if (place != null) {
                for (TrainRec o : Service.data().trains.values()) {
                    if (o != t && !o.legs.isEmpty()) {
                        TrackMap.Cluster track = cluster(o.legs.get(o.legs.size() - 1).to());
                        if (track != null && track.place.equals(place)) {
                            return new Journal.Reason(Journal.Why.TRACK_BUSY, o.train.toString());
                        }
                    }
                }
            }
            WagonRec by = null;
            int n = 0;
            for (WagonRec w : Service.data().wagons.values()) {
                if (w.around == null) {
                    n++;
                    TrackMap.Cluster track = cluster(w.at);
                    if (w.at.equals(t.at) || by == null && track != null && track.place.equals(place)) {
                        by = w;
                    }
                }
            }
            if (by == null && n == 1) {
                by = Service.data().wagons.values().stream().filter(w -> w.around == null).findFirst().orElse(null);
            }
            if (by != null) return new Journal.Reason(r.why(), "#" + by.name);
        }
        return r.why() == Journal.Why.NO_WAY && !FOREIGN.isEmpty()
                ? new Journal.Reason(r.why(), "@" + FOREIGN.values().iterator().next()) : r;
    }

    static void tick(MinecraftServer server, DispatchData data) {
        int now = server.getTickCount();
        if (now % EVERY != 0) return;

        if (data.trains.isEmpty()) {
            if (now % 40 == 0 && (Chart.watched() || !data.depots.isEmpty() || !data.shelves.isEmpty())) {
                refresh(data);
            }
            return;
        }

        if (Service.starting()) {
            for (TrainRec t : data.trains.values()) {
                if (t.trouble.equals("loading")) return;
            }
        }

        if (map != null) {
            for (TrainRec t : data.trains.values()) aside(data, t, server.overworld().getGameTime());
        }
        boolean stopped = false;
        for (TrainRec t : data.trains.values()) stopped |= stopping(t) && !moving(Loco.train(t.train));
        if (dirty || stopped || now % 40 == 0 || now % 20 == 0 && stale(data)) refresh(data);
        if (journal == null) return;
        long time = server.overworld().getGameTime();
        for (TrainRec t : data.trains.values()) {
            if (IN.containsKey(t.train)) follow(data, t, time);
        }
        if (dirty) return;
        for (TrainRec t : data.trains.values()) {
            if (IN.containsKey(t.train)) {
                body(data, t);
                if (t.toward != null) toward(data, t, now);
            }
        }

        if (now % 40 == 0) {
            for (TrainRec t : data.trains.values()) {
                if (IN.containsKey(t.train) && t.legs.isEmpty()) {
                    SableTrain car = Loco.train(t.train);
                    if (car != null && !moving(car) && journal.turns(t.train.toString()) != Loco.twoCabs(car)) {
                        rebuild();
                        return;
                    }
                }
            }
        }
        if (now % 20 == 0) {
            foreign(data);
            Litter.mark(data);
        }

        for (TrainRec t : data.trains.values()) {
            if (stopping(t) || IN.containsKey(t.train) && !known(Loco.train(t.train))) return;
        }

        for (TrainRec t : data.trains.values()) {
            if (IN.containsKey(t.train) && (Stock.act(data, t) || Sort.step(data, t))) {
                rebuild();
                return;
            }
        }
        for (Dispatcher dispatcher : DEPOTS.values()) dispatcher.tick(time);

        if (settled) {
            settled = false;
            return;
        }

        for (TrainRec t : data.trains.values()) {
            if (t.run != null && t.run.dry && t.run.pump && Stock.thirsty(data, journal, map, t, time)) {
                return;
            }
        }
        for (Journal.Permit permit : journal.tick(time)) apply(data, permit, time);
        if (Service.now % 40 == 0) Queue.tick(server, data);
        Stock.tick(server, data, journal, map, time);
        Board.tick(data, journal, map, EVERY, time);
        if (now % 100 == 0) {
            data.served.clear();
            data.served.putAll(journal.served());
        }
    }

    private static final Map<UUID, Set<UUID>> ROADS = new HashMap<>();

    static boolean runs(UUID owner, UUID graph) {
        Set<UUID> l = ROADS.get(owner);
        return l == null || l.contains(graph);
    }

    static Set<UUID> roads(UUID owner) {
        return ROADS.getOrDefault(owner, Set.of());
    }

    private static void renamed(DispatchData data, TrackMap map, TrackMap b) {
        Map<UUID, String> old = new HashMap<>(), berths = new HashMap<>();
        Map<String, String> places = new HashMap<>(), to = new LinkedHashMap<>();
        Set<String> now = new HashSet<>();
        for (TrackMap.Cluster track : map.clusters) {
            places.put(map.net.berths.get(track.idx).name(), track.place);
            for (TrackMap.Mark mark : track.marks) {
                if (mark.station() != null) old.put(mark.id(), mark.name());
            }
        }
        for (TrackMap.Cluster track : b.clusters) {
            now.add(track.place);
            for (TrackMap.Mark mark : track.marks) now.add(mark.name());
        }
        for (TrackMap.Cluster track : b.clusters) {
            for (TrackMap.Mark mark : track.marks) {
                if (mark.station() != null) {
                    String x = old.get(mark.id());
                    if (x != null && !now.contains(x)) to.putIfAbsent(x, mark.name());
                }
            }
            String x = places.get(b.net.berths.get(track.idx).name());
            if (x != null && !now.contains(x)) to.putIfAbsent(x, track.place);
        }
        if (to.isEmpty()) return;
        UnaryOperator<String> f = x -> to.getOrDefault(x, x);
        for (TrainRec train : data.trains.values()) renamed(train, f);
        for (HelpRec help : data.helps.values()) {
            help.origin = f.apply(help.origin);
            renamed(help.tractor, f);
        }
        data.depots.replaceAll(x -> new DispatchData.Depot(f.apply(x.place()), x.owner(), x.ownerName()));
        for (ShelfRec x : data.shelves) x.shelf.place = f.apply(x.shelf.place);
        data.times.rename(f);
        for (Queue.Task task : data.queue) {
            task.points.replaceAll(x -> new Queue.Point(f.apply(x.place()), x.act(), x.good(), x.off()));
        }
        data.setDirty();
        Service.LOG.info("Stations renamed: {}", to);
    }

    private static void renamed(TrainRec t, UnaryOperator<String> f) {
        t.base = f.apply(t.base);
        for (Run r = t.run; r != null; r = r.back) {
            r.stops.replaceAll(f);
            if (r.haul != null) {
                r.haul = new Supply.Haul(r.haul.train(), r.haul.good(),
                        r.haul.from() == null ? null : f.apply(r.haul.from()),
                        r.haul.drops().stream().map(x -> new Supply.Drop(f.apply(x.place()), x.amount())).toList(),
                        r.haul.priority(), r.haul.also());
            }
            String[] w = r.wish.split("\\|", 3);
            if (w.length == 3) r.wish = w[0] + "|" + w[1] + "|" + f.apply(w[2]);
        }
    }

    private static void refresh(DispatchData data) {
        ROADS.clear();
        Map<UUID, TrackGraph> gs = new LinkedHashMap<>();
        double longest = 20, shortest = 1000;
        for (TrainRec t : data.trains.values()) {
            SableTrain x = Loco.train(t.train);
            if (x == null || x.isGhost()) continue;
            for (SableTrain c : SableScheduleRuntime.consistCars(x)) {
                for (var b : c.car().bogeys()) {
                    TrackGraph g = b.rail().graph();
                    if (g != null && Create.RAILWAYS.trackNetworks.get(g.id) == g) {
                        gs.put(g.id, g);
                        ROADS.computeIfAbsent(t.owner, k -> new HashSet<>()).add(g.id);
                    }
                }
            }

            if (usable(t) && !Shunt.braking(t) && !Flip.braking(t)) t.length = Math.ceil(length(x));
        }

        if (data.trains.isEmpty()) {
            shortest = 20;
            for (TrackGraph g : Create.RAILWAYS.trackNetworks.values()) {
                if (!g.getPoints(EdgePointType.STATION).isEmpty()) gs.put(g.id, g);
            }
        }

        for (TrainRec t : data.trains.values()) {
            longest = Math.max(longest, t.length);
            WagonRec w = Flip.of(t);
            double n = w == null ? alone(t) : w.full;
            if (n > 0) LEAST.merge(t.train, n, Math::min);
            shortest = Math.min(shortest, LEAST.getOrDefault(t.train, rough(t)));
        }
        LEAST.keySet().retainAll(data.trains.keySet());

        for (HelpRec help : data.helps.values()) {
            if (help.stage == HelpRec.JOINED && help.tractor.length > 0) {
                shortest = Math.min(shortest, help.tractor.length);
            }
        }
        for (WagonRec w : data.wagons.values()) longest = Math.max(longest, w.full);

        longest = most = Math.ceil(Math.max(most, longest) / 10) * 10;
        shortest = Math.floor(shortest / 10) * 10;
        long sig = TrackMap.signature(gs.values(), longest, shortest);

        boolean missing = false;
        for (TrainRec t : data.trains.values()) {
            missing |= !IN.containsKey(t.train) && usable(t) && !t.aside;
        }
        if (!dirty && sig == signature && !missing) return;
        if (map == null || sig != signature) {
            long t0 = System.nanoTime();
            TrackMap was = map;
            map = new TrackMap(gs.values(), longest, shortest);
            if (was != null) renamed(data, was, map);
            notes = List.copyOf(new LinkedHashSet<>(map.notes));
            signature = sig;
            Service.LOG.info("Track map: {} tracks, {} sections, {} legs, trains up to {} blocks, {} ms",
                    map.net.berths.size(), map.net.resources.size(), map.net.legs.size(), longest,
                    (System.nanoTime() - t0) / 1000000);
            for (String n : notes) Service.LOG.info("Track map: {}", n);
            dirty = true;
        }
        if (!dirty && journal != null) {
            open(Set.of());
            for (WagonRec w : data.wagons.values()) {
                int b = journal.wagons(w.id.toString());
                if (b >= 0) journal.unpark(map.net.berths.get(b).name());
            }
            for (TrainRec t : data.trains.values()) {
                if (!IN.containsKey(t.train) && usable(t) && !t.aside) place(data, t);
            }
            wagons(data);
            foreign(data);
            return;
        }
        dirty = false;
        if (journal != null) {
            data.served.putAll(journal.served());
            HEADING.putAll(journal.headings());
        }
        journal = new Journal(map.net);
        Board.network(data, map.net);
        journal.restoreServed(data.served);
        DEPOTS.clear();
        IN.clear();
        RAILS.clear();
        PULL.clear();
        FOREIGN.clear();

        List<TrainRec> order = new ArrayList<>(data.trains.values());

        order.sort(Comparator.comparing(t -> BACK.contains(t.train) ? 4 : Rescue.near(t) || Flip.active(t) ? 3
                : t.legs.isEmpty() ? 2 : t.toward != null ? 1 : 0));
        for (TrainRec t : order) {
            if (usable(t) && !t.aside) place(data, t);
        }
        wagons(data);
        foreign(data);
    }

    static TrackMap.Cluster cluster(String berth) {
        if (map != null) {
            for (TrackMap.Cluster track : map.clusters) {
                if (map.net.berths.get(track.idx).name().equals(berth)) return track;
            }
        }
        return null;
    }

    static int standing(List<SableTrain> cars) {
        Set<Integer> on = under(cars, false);
        return on.size() == 1 && on.iterator().next() < TrackMap.RES ? on.iterator().next() : -1;
    }

    static boolean unmoved(WagonRec wagons, List<SableTrain> cars) {
        if (wagons.near == null || wagons.far == null) return false;
        double a = Double.MAX_VALUE, b = a;
        for (SableTrain x : cars) {
            for (var v : Arrays.asList(x.car().carriage().leadingPos(), x.car().carriage().trailingPos())) {
                if (v != null) {
                    a = Math.min(a, v.distanceTo(wagons.near));
                    b = Math.min(b, v.distanceTo(wagons.far));
                }
            }
        }
        return a < 4 && b < 4;
    }

    static boolean open(WagonRec wagons) {
        TrackMap.Cluster track = cluster(wagons.at);
        if (track == null) return false;
        double near = Dock.along(track, wagons.near)[0], far = Dock.along(track, wagons.far)[0];
        wagons.open = near > far ? 1 : 0;

        List<SableTrain> cars = Shunt.live(wagons);
        if (cars == null) return true;
        double a = Double.NaN, b = Double.NaN;
        Vec3 p = null, q = null;
        for (SableTrain x : cars) {
            for (var v : Arrays.asList(x.car().carriage().leadingPos(), x.car().carriage().trailingPos())) {
                if (v == null) return true;
                double at = Dock.along(track, v)[0] * (wagons.open == 1 ? 1 : -1);
                if (p == null || at > a) {
                    a = at;
                    p = v;
                }
                if (q == null || at < b) {
                    b = at;
                    q = v;
                }
            }
        }
        wagons.near = p;
        wagons.far = q;
        return true;
    }

    private static void wagons(DispatchData data) {
        for (WagonRec w : List.copyOf(data.wagons.values())) {
            if (w.around == null) {
                for (TrainRec train : data.trains.values()) {
                    if (!Collections.disjoint(train.cars, w.cars)) {
                        w.cars.removeAll(train.cars);
                        Service.LOG.info("Wagons '{}' are already part of train {}", w.name, train.name);
                        if (w.cars.isEmpty()) {
                            Shunt.has(train, w.name);
                            data.wagons.remove(w.id);
                            TrainChunks.release(w.id);
                            data.setDirty();
                            break;
                        }
                    }
                }
            }
        }
        for (WagonRec w : data.wagons.values()) {
            if (w.around != null && IN.containsKey(w.around)) continue;
            List<SableTrain> cars = Shunt.live(w);
            int b = cars == null ? map.berth(w.at) : standing(cars);
            if (b < 0) continue;
            w.at = map.net.berths.get(b).name();
            if (!open(w)) continue;
            try {
                journal.stand(w.id.toString(), w.owner.toString(), w.at, end(w, b));
            } catch (IllegalStateException e) {
                Service.LOG.warn("Wagons '{}': {}", w.name, e.getMessage());
            }
        }
    }

    static boolean laid(DispatchData data, int berth) {
        return data.wagons.values().stream().anyMatch(w -> map.berth(w.at) == berth);
    }

    static int end(WagonRec wagons, int berth) {
        TrainRec t = beside(null, berth);
        SableTrain x = t == null ? null : Loco.train(t.train);
        TrackMap.Cluster track = map.cluster(berth);
        if (x == null || track == null) return 1 - wagons.open;
        double at = 0;
        int n = 0;
        for (SableTrain y : SableScheduleRuntime.consistCars(x)) {
            for (var v : Arrays.asList(y.car().carriage().leadingPos(), y.car().carriage().trailingPos())) {
                if (v != null) {
                    at += Dock.along(track, v)[0];
                    n++;
                }
            }
        }
        return n == 0 ? 1 - wagons.open
                : (Dock.along(track, wagons.near)[0] + Dock.along(track, wagons.far)[0]) / 2 < at / n ? 0 : 1;
    }

    private static boolean stopping(TrainRec train) {
        return train.where.equals("stopping") && usable(train);
    }

    private static boolean moving(SableTrain car) {
        return car != null && Math.abs(car.speed()) > 0.001;
    }

    private static boolean known(SableTrain car) {
        if (car == null) return false;
        for (SableTrain c : SableScheduleRuntime.consistCars(car)) {
            if (under(List.of(c), false).isEmpty()) return false;
        }
        return true;
    }

    private static boolean stale(DispatchData data) {
        if (map == null) return false;
        for (UUID g : map.graphs) {
            if (!Create.RAILWAYS.trackNetworks.containsKey(g)) return true;
        }
        for (UUID u : IN.keySet()) {
            if (!known(Loco.train(u))) return true;
        }
        return false;
    }

    static double length(SableTrain car) {
        return Loco.length(car) + 2;
    }

    static Set<Integer> near(List<SableTrain> cars) {
        return under(cars, true);
    }

    private static Set<Integer> under(Collection<SableTrain> cars, boolean near) {
        Set<Integer> r = new HashSet<>();
        for (SableTrain c : cars) {
            boolean any = false;
            for (var b : c.car().bogeys()) {
                if (c.isBogeyOffTrack(b.localPos())) continue;
                any = true;
                points(r, b.rail(), near);
            }
            if (!any && !c.isDerailed()) points(r, c.car().carriage(), near);
        }
        return r;
    }

    private static void points(Set<Integer> r, RailCarriage railCarriage, boolean near) {
        if (railCarriage == null || railCarriage.graph() == null || !map.graphs.contains(railCarriage.graph().id)) {
            return;
        }
        map.items(r, railCarriage.leading(), near);
        map.items(r, railCarriage.trailing(), near);
    }

    private static void place(DispatchData data, TrainRec t) {
        SableTrain train = Loco.train(t.train);
        List<SableTrain> cars = SableScheduleRuntime.consistCars(train);
        Set<Integer> on = under(cars, false);
        t.where = "";
        if (!known(train)) {
            t.where = moving(train) ? "stopping" : "offroute";
            return;
        }
        String id = t.train.toString(), owner = t.owner.toString();
        double len = length(train);
        boolean turns = Loco.twoCabs(train);
        if (t.toward != null) journal.guest(id, t.toward.toString());
        if (Rescue.near(t)) {
            List<Integer> way = Rescue.way(t);
            t.where = way != null && way.containsAll(on) ? "" : moving(train) ? "stopping" : "blocked";
            if (!t.where.isEmpty()) return;
            try {
                journal.addAssist(id, owner, len, turns, map.net.berths.get(way.get(0)).name(), t.run.help.toString(),
                        uses(way));
            } catch (IllegalStateException e) {
                t.where = moving(train) ? "stopping" : "blocked";
                return;
            }
            IN.put(t.train, way);
            DEPOTS.computeIfAbsent(owner, o -> new Dispatcher(o, journal)).addTrain(id);
            return;
        }
        if (Flip.active(t)) {
            List<Integer> way = Flip.way(t);
            t.where = way != null ? "" : moving(train) ? "stopping" : "blocked";
            if (way == null) return;
            for (int i : under(cars, true)) {
                if (!way.contains(i)) way.add(i);
            }
            try {
                journal.addAssist(id, owner, len, turns, map.net.berths.get(way.get(0)).name(), null, uses(way));
            } catch (IllegalStateException e) {
                t.where = moving(train) ? "stopping" : "blocked";
                return;
            }
            IN.put(t.train, way);
            DEPOTS.computeIfAbsent(owner, o -> new Dispatcher(o, journal)).addTrain(id);
            return;
        }

        Flip.Head full = Flip.head(train), head = full != null ? full : Swap.front(t, train);

        boolean sort = t.run != null && t.run.sort || Shunter.works(t), mild = full == null || sort;
        List<Net.Leg> legs = saved(t);
        List<Integer> items = legs == null ? null : flat(legs);
        if (legs == null || !legs.get(legs.size() - 1).pull()) t.turned = false;

        boolean creeps = legs == null && on.size() == 1 && on.iterator().next() < TrackMap.RES && Shunt.creeps(t);

        Net.Leg last = null;
        if (legs == null && on.size() > 1 && Shunt.creeps(t)) {
            for (Net.Leg leg : map.net.legs) {
                if (!leg.pull() && leg.to() == map.berth(t.at) && map.items(leg).containsAll(on) && passes(leg, len)
                        && map.net.berths.get(leg.to()).length() >= len) {
                    last = leg;
                    break;
                }
            }
        }
        try {
            if (items != null && items.containsAll(on) && !taken(data, t, left(t, legs, on), on)) {
                while (legs.size() > 1 && gone(t, legs, items, on) >= map.items(legs.get(0)).size()) {
                    legs.remove(0);
                    t.legs.remove(0);
                    items = flat(legs);
                }
                int passed = gone(t, legs, items, on);
                journal.addOnWay(id, owner, len, turns, legs, passed);
                if (head != null) journal.back(id, t.back = tail(t, head, legs), mild);
                if (sort) journal.shunt(id);
                items.subList(0, passed).clear();
            } else if (last != null) {
                items = new ArrayList<>(map.items(last));
                int passed = first(items, on);
                journal.addOnWay(id, owner, len, turns, List.of(last), passed);
                if (head != null) journal.back(id, t.back = tail(t, head, List.of(last)), mild);
                if (sort) journal.shunt(id);
                items.subList(0, passed).clear();
                journal.arrived(id, true);
            } else if (moving(train) && !creeps) {
                if (!t.where.equals("stopping")) {
                    Service.LOG.info("Train {}: braking, the path no longer fits: {}", t.name, items == null
                            ? "path changed " + t.legs : !items.containsAll(on) ? names(on, items)
                            : "taken, " + taker(data, t, left(t, legs, on), on));
                }
                t.where = "stopping";
                return;
            } else {
                boolean had = !t.legs.isEmpty();
                String was = items == null ? "path changed " + t.legs : names(on, items);
                t.legs.clear();
                if (!creeps) t.move = null;
                int b = on.size() == 1 ? on.iterator().next() : TrackMap.RES;

                Set<Integer> wide = b < TrackMap.RES && !creeps && !atMark(t, train, b) ? under(cars, true) : on;
                if (wide.size() > 1) {
                    for (Net.Leg leg : map.net.legs) {
                        if (!leg.pull() && leg.to() == b && map.items(leg).containsAll(wide)
                                && map.net.berths.get(b).length() >= len && (turns || ahead(train, leg))) {
                            on = wide;
                            b = TrackMap.RES;
                            break;
                        }
                    }
                }

                if (b < TrackMap.RES && map.net.berths.get(b).length() < len) {
                    int from = b;
                    Set<Integer> all = under(cars, true);
                    if (map.net.legs.stream().anyMatch(l -> l.from() == from && !l.pull()
                            && map.items(l).containsAll(all) && passes(l, len)
                            && map.net.berths.get(l.to()).length() >= len)) {
                        on = all;
                        b = TrackMap.RES;
                    }
                }
                if (b < TrackMap.RES) {
                    TrainRec by = beside(t, b);
                    if (by == null) {
                        journal.addTrain(id, owner, len, turns, map.net.berths.get(b).name(), end(train, b));
                    } else {
                        journal.beside(id, owner, len, turns, map.net.berths.get(b).name(), end(train, b),
                                middle(train, b) > middle(Loco.train(by.train), b) ? 1 : 0);
                    }
                    if (head != null) journal.front(id, head.front(map.cluster(b)), mild);
                    if (sort) journal.shunt(id);
                    items = new ArrayList<>(List.of(b));
                } else {
                    List<List<Net.Leg>> can = new ArrayList<>();
                    for (Net.Leg leg : map.net.legs) {
                        if (map.items(leg).containsAll(on) && passes(leg, len)
                                && map.net.berths.get(leg.to()).length() >= len && (turns || ahead(train, leg))) {
                            can.add(List.of(leg));
                        }
                    }

                    if (can.isEmpty()) {
                        for (Net.Leg leg : map.net.legs) {
                            if (on.stream().anyMatch(map.items(leg)::contains)) {
                                chain(can, new ArrayList<>(List.of(leg)), on, len);
                            }
                        }
                    }
                    if (!turns) can.removeIf(l -> !ahead(train, l.get(0)));
                    if (can.isEmpty()) {
                        t.where = "offroute";
                        return;
                    }

                    Set<Integer> here = on;
                    can.removeIf(l -> taken(data, t, left(t, l, here), here));
                    if (can.isEmpty()) {
                        t.where = "blocked";
                        return;
                    }

                    String goal = t.run == null ? null : map.place(t.run.stops.get(t.run.stop));
                    Map<List<Net.Leg>, Double> far = new HashMap<>();
                    for (List<Net.Leg> way : can) {
                        Net.Leg leg = way.get(way.size() - 1);
                        List<Integer> x = map.items(leg);
                        int nose = 0;
                        for (int i = 0; i < x.size(); i++) {
                            if (on.contains(x.get(i))) nose = i;
                        }
                        double rest = leg.length() * (1 - (double) nose / (x.size() - 1)), then = goal == null ? 0
                                : journal.after(leg, len, turns, full != null, full != null
                                    && tail(t, full, way), map.net.place(goal));
                        far.put(way, rest + Math.min(then, 1e7));
                    }
                    can.sort(Comparator.comparingDouble(far::get));
                    IllegalStateException busy = null;
                    items = null;
                    for (List<Net.Leg> l : can) {
                        List<Integer> x = flat(l);
                        int passed = first(x, on);
                        try {
                            journal.addOnWay(id, owner, len, turns, l, passed);
                        } catch (IllegalStateException e) {
                            busy = e;
                            continue;
                        }
                        if (head != null) journal.back(id, t.back = tail(t, head, l), mild);
                        if (sort) journal.shunt(id);
                        x.subList(0, passed).clear();
                        items = x;
                        for (Net.Leg leg : l) t.legs.add(rec(leg, null));
                        t.dir = 0;
                        t.aim = null;
                        t.aimCar = null;
                        t.aimKey = "";
                        break;
                    }
                    if (items == null) throw busy;
                }
                if (had) {
                    Service.LOG.info("Train {}: is not where it was recorded ({}), planning the path again", t.name, was);
                }
                if (!creeps && t.legs.isEmpty() && Loco.currentRun(train) != null && Math.abs(train.speed()) < 0.001) {
                    Loco.clear(train);
                }
            }
        } catch (IllegalStateException e) {
            t.where = moving(train) ? "stopping" : "blocked";
            t.legs.clear();
            return;
        } catch (IllegalArgumentException e) {
            t.where = "too_long";
            t.legs.clear();
            return;
        }
        journal.heavy(id, t.kind.equals("heavy") || t.kind.equals("auto") && len >= HEAVY);
        IN.put(t.train, items);
        BACK.remove(t.train);
        if (HEADING.containsKey(id) && map.net.berths.stream().anyMatch(b -> b.place().equals(HEADING.get(id)))) {
            journal.heading(id, HEADING.get(id));
        }
        body(data, t);
        if (t.legs.isEmpty()) t.at = map.net.berths.get(items.get(0)).name();
        rails(t);
        data.setDirty();
        Dispatcher x = DEPOTS.computeIfAbsent(owner, o -> new Dispatcher(o, journal));
        x.addTrain(id);
        trip(data, t);
    }

    private static final Set<UUID> BACK = new HashSet<>();

    private static void aside(DispatchData data, TrainRec t, long now) {
        SableTrain car = Loco.train(t.train);
        boolean lost = Stock.lost(t, now);
        if (car == null || t.trouble.equals("loading")) return;
        boolean out = (t.aside ? !Cab.fit(t) : lost && Cab.stranded(t)) && usable(t) && !Cab.heavy(t)
                && !t.legs.isEmpty() && !moving(car) && known(car) && !Rescue.helped(t) && t.toward == null
                && !Shunt.joining(t) && !Shunt.braking(t) && !Flip.active(t) && !Flip.braking(t);
        if (out == t.aside) return;
        t.aside = out;
        if (!out) BACK.add(t.train);
        Service.LOG.info(out ? "Train {}: broken down, giving the track ahead to others"
                : "Train {}: moving again, planning a path", t.name);
        data.setDirty();
        dirty = true;
    }

    private static boolean taken(DispatchData data, TrainRec train, Collection<Integer> items, Set<Integer> on) {
        return taker(data, train, items, on) != null;
    }

    private static String taker(DispatchData data, TrainRec t, Collection<Integer> items, Set<Integer> on) {
        Set<Integer> way = new HashSet<>(items);
        way.removeAll(on);
        if (way.isEmpty()) return null;
        for (TrainRec o : data.trains.values()) {
            if (o == t || t.train.equals(o.toward) || o.train.equals(t.toward)) continue;
            SableTrain car = Loco.train(o.train);
            Set<Integer> his = car == null ? Set.of() : under(SableScheduleRuntime.consistCars(car), false);
            if (!Collections.disjoint(his, way)) {
                return o.name + ": " + names(his, items.stream().filter(i -> !his.contains(i)).toList());
            }
        }

        Shunt.Op o = t.run == null || t.run.tug != null ? null : Shunt.op(t.run, t.run.stop);
        for (WagonRec w : data.wagons.values()) {
            if (!t.train.equals(w.around) && (o == null || !o.take() || data.wagons(o.name(), t.owner) != w)) {
                List<SableTrain> cars = Shunt.live(w);
                if (cars == null ? way.contains(map.berth(w.at)) : !Collections.disjoint(under(cars, false), way)) {
                    return w.name;
                }
            }
        }
        return null;
    }

    private static boolean tail(TrainRec train, Flip.Head head, List<Net.Leg> legs) {
        Net.Leg end = legs.get(legs.size() - 1);
        boolean there = end.pull() && !train.turned;
        List<Integer> x = flat(there ? legs.subList(0, legs.size() - 1) : legs);
        if (there) {
            List<Integer> go = map.ways.get(end.idx()).pull().ahead();
            x.addAll(x.isEmpty() ? go : go.subList(1, go.size()));
        }
        int a = last(x, under(List.of(head.lead()), false)), z = last(x, under(List.of(head.tail()), false));
        if (a == z || a < 0 || z < 0) return train.back;
        boolean r = a < z;
        for (int i = 1; i < legs.size(); i++) {
            if (legs.get(i).fromEnd() == legs.get(i - 1).toEnd()) r = !r;
        }
        return r != there;
    }

    private static int last(List<Integer> x, Set<Integer> on) {
        for (int i = x.size() - 1; i >= 0; i--) {
            if (on.contains(x.get(i))) return i;
        }
        return -1;
    }

    static void body(DispatchData data, TrainRec o) {
        SableTrain car = Loco.train(o.train);
        List<Integer> items = IN.get(o.train);
        if (journal == null || car == null || items == null) return;
        int n = -1;
        if (!o.legs.isEmpty() && !moving(car)
                && (Cab.heavy(o) || data.trains.values().stream().anyMatch(t -> o.train.equals(t.toward)))) {
            Set<Integer> on = under(SableScheduleRuntime.consistCars(car), true);
            for (int i = 0; i < items.size(); i++) {
                if (on.contains(items.get(i))) n = i + 1;
            }
        }
        journal.body(o.train.toString(), n);
    }

    static boolean shared(TrainRec o) {
        List<Integer> his = IN.get(o.train);
        if (journal == null || his == null || o.legs.isEmpty()) return false;

        for (TrainRec t : Service.data().trains.values()) {
            if (o.train.equals(t.toward) && !IN.containsKey(t.train)) {
                SableTrain car = Loco.train(t.train);
                if (car != null && !Collections.disjoint(under(SableScheduleRuntime.consistCars(car), true), his)) {
                    return true;
                }
            }
        }
        return journal.shared(o.train.toString());
    }

    private static void toward(DispatchData data, TrainRec t, int now) {
        HelpRec help = data.helps.get(t.train);
        TrainRec o = data.trains.get(t.toward);
        if (help != null && help.host.equals(t.toward) || o != null && !IN.containsKey(o.train)) return;
        String id = t.train.toString();
        if (o == null || !journal.using(id)) {
            t.toward = null;
            journal.guest(id, null);
            data.setDirty();
            return;
        }
        if (t.run == null && t.legs.isEmpty() && now % 100 == 0) Rescue.leave(data, t);
    }

    private static void chain(List<List<Net.Leg>> out, List<Net.Leg> way, Set<Integer> on, double len) {
        Net.Leg last = way.get(way.size() - 1);
        if (!passes(last, len) || out.size() > 200) return;
        if (way.size() > 1 && map.net.berths.get(last.to()).length() >= len && flat(way).containsAll(on)) {
            out.add(List.copyOf(way));
            return;
        }
        if (way.size() == 4) return;
        for (Net.Leg leg : map.net.legs) {
            if (leg.from() == last.to() && leg.fromEnd() == 1 - last.toEnd() && on.contains(leg.from())) {
                way.add(leg);
                chain(out, way, on, len);
                way.remove(way.size() - 1);
            }
        }
    }

    private static List<Net.Use> uses(List<Integer> items) {
        List<Net.Use> r = new ArrayList<>();
        for (int i : items) {
            r.add(i < TrackMap.RES ? new Net.Use(i, 0, true) : new Net.Use(i - TrackMap.RES, 0));
        }
        return r;
    }

    static boolean assist(TrainRec t, TrainRec host, List<Integer> way) {
        if (!journal.assist(t.train.toString(), host.train.toString(), uses(way))) return false;
        List<Integer> l = IN.get(t.train);
        for (int i : way) {
            if (!l.contains(i)) l.add(i);
        }
        return true;
    }

    static boolean has(TrainRec t, List<TrackMap.Road> l) {
        Set<Integer> r = new HashSet<>();
        map.items(r, l);
        return IN.getOrDefault(t.train, List.of()).containsAll(r);
    }

    static Set<Integer> berths(TrainRec t) {
        Set<Integer> r = new HashSet<>();
        for (int i : IN.getOrDefault(t.train, List.of())) {
            if (i < TrackMap.RES) r.add(i);
        }
        return r;
    }

    static boolean free(int berth, UUID but) {
        for (var e : IN.entrySet()) {
            if (!e.getKey().equals(but) && e.getValue().contains(berth)) return false;
        }
        return !FOREIGN.containsKey(berth)
                && Service.data().wagons.values().stream().noneMatch(w -> map.berth(w.at) == berth);
    }

    static TrainRec beside(TrainRec t, int berth) {
        for (UUID u : IN.keySet()) {
            if ((t == null || !u.equals(t.train)) && IN.get(u).contains(berth)) {
                SableTrain car = Loco.train(u);
                if (car != null && under(SableScheduleRuntime.consistCars(car), false).contains(berth)) {
                    return Service.data().trains.get(u);
                }
            }
        }
        return null;
    }

    static void shoo(DispatchData data, TrainRec train, int berth) {
        shoo(data, train, beside(train, berth), Set.of(berth));
    }

    static void shoo(DispatchData data, TrainRec t, TrainRec o, Set<Integer> way) {
        if (o == null || o.run != null && !Sweep.locked(o) || o.hold || !o.owner.equals(t.owner) || !o.legs.isEmpty()
                || o.toward != null || !o.trouble.isEmpty() || data.helps.containsKey(o.train)) {
            return;
        }
        if (o.run != null) {
            if (Rescue.aside(data, o, way)) {
                Service.LOG.info("Train {}: no way ahead, letting train {} pass, moving to '{}'", o.name, t.name,
                        o.run.stops.get(0));
            }
            return;
        }
        Rescue.leave(data, o, "", way);
        if (o.run != null) {
            Service.LOG.info("Train {}: in the way of train {} shunting, moving to '{}'", o.name, t.name, o.run.stops.get(0));
        }
    }

    private static double middle(SableTrain t, int berth) {
        double sum = 0;
        int n = 0;
        for (TrackMap.Cluster track : map.clusters) {
            if (track.idx == berth) {
                for (SableTrain x : SableScheduleRuntime.consistCars(t)) {
                    var p = x.car().carriage().center();
                    sum += Dock.along(track, new Vec3(p.x, p.y, p.z))[0];
                    n++;
                }
            }
        }
        return sum / Math.max(1, n);
    }

    private static int end(SableTrain car, int berth) {
        return heading(car) >= 0 ? 0 : 1;
    }

    static int look(SableTrain car) {
        return heading(car);
    }

    static TrackMap map() {
        return map;
    }

    private static int heading(SableTrain car) {
        var p = TrainStations.nosePoint(car);
        var look = SableTrainDriver.headingNose(car);
        if (p == null || p.edge == null || look == null) return 1;
        var s = map.spot(p.node1, p.node2, p.position);
        return s == null ? 1 : p.edge.getDirectionAt(p.position).dot(look) >= 0 == s.sense() > 0 ? 1 : -1;
    }

    private static boolean ahead(SableTrain car, Net.Leg leg) {
        var p = TrainStations.nosePoint(car);
        var s = p == null || p.node1 == null ? null : map.spot(p.node1, p.node2, p.position);

        for (TrackMap.Cluster track : map.clusters) {
            if (s != null && track.seg == s.seg()) {
                if (track.idx == leg.from()) return leg.fromEnd() == (heading(car) > 0 ? 1 : 0);
                if (track.idx == leg.to()) return leg.toEnd() == (heading(car) > 0 ? 0 : 1);
            }
        }
        return true;
    }

    private static boolean passes(Net.Leg leg, double len) {
        if (leg.pull()) return false;
        for (Net.Use use : leg.uses()) {
            if (use.berth() && map.net.berths.get(use.res()).length() >= len) return false;
        }
        return true;
    }

    private static boolean atMark(TrainRec t, SableTrain train, int berth) {
        for (TrackMap.Cluster track : map.clusters) {
            if (track.idx == berth) {
                for (TrackMap.Mark mark : track.marks) {
                    if (Loco.standsAt(train, TrackMap.point(track, mark, t.length))
                            || mark.id().equals(t.aim) && Loco.standsAt(train, station(t.train, t.aim))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static int gone(TrainRec train, List<Net.Leg> legs, List<Integer> items, Set<Integer> on) {
        Net.Leg leg = legs.get(legs.size() - 1);
        int r = first(items, on);
        return leg.pull() && !train.turned ? Math.min(r, items.lastIndexOf(map.ways.get(leg.idx()).pull().far())) : r;
    }

    private static List<Integer> left(TrainRec train, List<Net.Leg> legs, Set<Integer> on) {
        List<Integer> x = flat(legs);
        return x.subList(Math.max(0, gone(train, legs, x, on)), x.size());
    }

    private static int first(List<Integer> items, Set<Integer> on) {
        for (int i = 0; i < items.size(); i++) {
            if (on.contains(items.get(i))) return i;
        }
        return 0;
    }

    private static List<Integer> flat(List<Net.Leg> legs) {
        List<Integer> r = new ArrayList<>();
        for (Net.Leg leg : legs) {
            List<Integer> x = map.items(leg);
            r.addAll(r.isEmpty() ? x : x.subList(1, x.size()));
        }
        return r;
    }

    private static List<Net.Leg> saved(TrainRec train) {
        if (train.legs.isEmpty()) return null;
        List<Net.Leg> r = new ArrayList<>();
        for (LegRec legRec : train.legs) {
            Net.Leg leg = find(legRec);
            if (leg == null) return null;
            r.add(leg);
        }
        return r;
    }

    static Net.Leg leg(TrainRec train) {
        return train.legs.isEmpty() ? null : find(train.legs.get(train.legs.size() - 1));
    }

    private static Net.Leg find(LegRec legRec) {
        for (Net.Leg leg : map.net.legs) {
            if (map.net.berths.get(leg.from()).name().equals(legRec.from())
                    && map.net.berths.get(leg.to()).name().equals(legRec.to()) && past(leg).equals(legRec.past())
                    && (legRec.out() < 0 || legRec.out() == leg.fromEnd())) {
                for (TrackMap.Mark mark : map.ways.get(leg.idx()).marks()) {
                    if (mark.id().equals(legRec.station())) return leg;
                }
            }
        }
        return null;
    }

    private static String past(Net.Leg leg) {
        StringBuilder text = new StringBuilder();
        for (Net.Use use : leg.uses()) {
            if (use.berth()) text.append(map.net.berths.get(use.res()).name()).append(";");
        }

        if (leg.pull()) {
            text.append('<');
            for (Net.Use use : leg.uses()) {
                if (!use.berth()) text.append(map.net.resources.get(use.res()).name()).append(";");
            }
        }
        return text.toString();
    }

    private static LegRec rec(Net.Leg leg, String wanted) {
        List<TrackMap.Mark> ms = map.ways.get(leg.idx()).marks();
        TrackMap.Mark mark = ms.get(0);
        for (TrackMap.Mark x : ms) {
            if (x.name().equals(wanted)) mark = x;
        }
        return new LegRec(map.net.berths.get(leg.from()).name(), map.net.berths.get(leg.to()).name(), mark.id(),
                past(leg), leg.fromEnd());
    }

    private static String names(Set<Integer> on, List<Integer> except) {
        StringBuilder text = new StringBuilder();
        for (int i : on) {
            if (!except.contains(i)) {
                text.append(i >= TrackMap.RES ? map.net.resources.get(i - TrackMap.RES).name()
                        : map.net.berths.get(i).place()).append("; ");
            }
        }
        return text.toString();
    }

    static double road(TrainRec t, List<Set<Integer>> to) {
        double r = 0;
        if (journal != null && map != null && IN.containsKey(t.train)) {
            for (Net.Leg leg : journal.route(t.train.toString(),
                    t.legs.stream().map(Control::find).filter(Objects::nonNull).toList(), to)) {
                r += leg.length();
            }
        }
        return r;
    }

    static Set<Long> route(TrainRec t, List<String> stops) {
        Set<Long> r = new HashSet<>();
        if (journal == null || map == null || !IN.containsKey(t.train)) return r;
        List<Set<Integer>> to = new ArrayList<>();
        for (String s : stops) {
            String p = map.place(s);
            if (p != null) to.add(map.net.place(p));
        }
        for (Net.Leg leg : journal.route(t.train.toString(),
                t.legs.stream().map(Control::find).filter(Objects::nonNull).toList(), to)) {
            r.addAll(map.ways.get(leg.idx()).edges());
        }
        return r;
    }

    private static void rails(TrainRec t) {
        Set<Long> r = new HashSet<>();
        PULL.remove(t.train);
        for (LegRec legRec : t.legs) {
            Net.Leg leg = find(legRec);
            if (leg == null) continue;
            TrackMap.Way way = map.ways.get(leg.idx());
            if (way.pull() == null) {
                r.addAll(way.edges());
                continue;
            }
            r.addAll(t.turned ? way.pull().back() : way.pull().there());
            PULL.put(t.train, way.pull());
        }
        RAILS.put(t.train, r);
    }

    static GlobalStation station(UUID train, UUID id) {
        GlobalStation h = Rescue.station(train, id);
        if (h == null) h = Flip.station(train, id);
        if (h != null) return h;
        TrainRec t = Service.rec(train);
        TrackMap.Pull pull = t == null ? null : PULL.get(t.train);
        if (pull != null && id.equals(mark(t.train))) {
            TrackMap.Spot spot = pull.stop(t.length, t.more);
            if (spot == null) spot = pull.zone().at(pull.zone().len());
            String name = map == null || t.legs.isEmpty() ? t.name : cluster(t.legs.get(t.legs.size() - 1).to()).place;
            return TrackMap.point(spot.seg(), new TrackMap.Mark(id, name, null, spot.at(), spot.sense(), false),
                    spot.at());
        }
        if (map != null && t != null && id.equals(t.aim)) {
            for (TrackMap.Cluster track : map.clusters) {
                for (TrackMap.Mark m : track.marks) {
                    if (m.id().equals(id)) {
                        return TrackMap.point(track, new TrackMap.Mark(id, m.name(), null, t.aimAt, m.sense(), false),
                                t.length);
                    }
                }
            }
        }
        if (map != null && t != null) {
            for (TrackMap.Cluster track : map.clusters) {
                for (TrackMap.Mark m : track.marks) {
                    if (m.station() == null && m.id().equals(id)) return TrackMap.point(track, m, t.length);
                }
            }
        }
        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            GlobalStation st = graph.getPoint(EdgePointType.STATION, id);
            if (st != null) return st;
        }
        return null;
    }

    static void begin(DispatchData data, TrainRec t) {
        if (journal != null && IN.containsKey(t.train)) trip(data, t);
    }

    private static boolean fuelled(DispatchData data, TrainRec train, Run r, int n) {
        if (train.run != r || n != r.stop || !r.fuel.isEmpty() || r.help != null || r.tug != null || r.arrivedAt >= 0
                || Rescue.fetching(train)) {
            return true;
        }
        if (r.go) {
            r.dry = false;
            return true;
        }
        boolean moving = !train.legs.isEmpty();
        String here = (moving ? train.legs.get(train.legs.size() - 1).to() + "*" : train.at) + ">" + n;
        if (r.looked.equals(here) && Service.now < r.lookAt) return !r.dry;
        r.looked = here;
        r.lookAt = Service.now + 40;

        if (moving) {
            boolean was = r.dry;
            r.dry = !Stock.reaches(data, train, r, train.legs.get(train.legs.size() - 1).to());
            if (r.dry && !was) {
                Service.LOG.info("Train {}: not enough fuel to reach '{}', will stop earlier", train.name,
                        r.stops.get(n));
            }
            return !r.dry;
        }
        boolean dry = !Stock.onward(data, train, r);
        if (dry && !r.dry) {
            Service.LOG.info("Train {}: not enough fuel for '{}' and beyond{}", train.name, r.stops.get(n), r.pump
                    ? ", refuelling first" : ", and nowhere to refuel");
        }
        r.dry = dry;
        return !dry;
    }

    private static void trip(DispatchData data, TrainRec t) {
        if (Swap.lost(data, t)) Swap.back(t);
        Run r = t.run;
        if (r == null || Rescue.near(t) || Flip.active(t)) return;
        List<Dispatcher.Stop> stops = new ArrayList<>();
        for (int i = r.stop; i < r.stops.size(); i++) {
            String place = map.place(r.stops.get(i));
            if (place == null) {
                t.where = "no_station";
                return;
            }
            int n = i;
            stops.add(new Dispatcher.Stop(place, new Dispatcher.Work() {

                public boolean step(String id, long now) {
                    return work(data, t, r, n, now);
                }

                public boolean busy() {
                    return Stock.handles(r) || Shunt.op(r, n) != null && Shunt.barred(data, t, r, n) == null
                            || r.help != null || Rescue.fetching(t) || !r.flip.isEmpty();
                }

                public boolean canStart() {
                    return !Flip.here(data, t, r, n) && !kept(t) && !Rescue.due(t) && !Shunt.waits(data, t, r, n)
                            && !Shunter.holds(data, t, r) && !Sweep.waits(data, t) && !Stock.pending(t, r, n)
                            && !Sort.pending(r) && fuelled(data, t, r, n);
                }

                public Set<Integer> berths(String id) {
                    return Sort.doors(r) != null ? Sort.doors(r) : r.help != null || r.home ? Rescue.doors(data, t, r)
                            : r.tug != null && n == Swap.MID ? Swap.doors(t, r) : !r.clean.isEmpty()
                            ? Litter.doors(r, n) : n >= r.ops.size() || r.ops.get(n).isEmpty()
                            ? Flip.doors(data, t, r, n) : Shunt.doors(data, t, r, n);
                }

                public int face(String id, int b) {
                    return Control.face(t, r, n, b);
                }

                public boolean pulls(String id) {
                    return Control.pulls(t, r, n);
                }
            }));
        }
        DEPOTS.get(t.owner.toString()).addTrip(new Dispatcher.Trip(t.name + "/" + t.done, t.owner.toString(),
                priority(t), t.train.toString(), stops, r.left > 1 ? map.place(r.stops.get(0)) : null), 0);
    }

    private static final double OUT = 12000;

    private static boolean rests(Run run, int n) {
        return run.tug == null && run.fuel.isEmpty() && (run.home || run.then == 2) && Shunt.op(run, n) == null;
    }

    static boolean pulls(TrainRec t, Run run, int n) {
        if (run.help != null || run.tug != null || !Loco.twoCabs(Loco.train(t.train))) return false;
        return run.sort || run.home || run.then == 2 || Shunter.works(t) || !run.fuel.isEmpty()
                || Shunt.op(run, n) != null || only(t, run, n);
    }

    private static boolean only(TrainRec t, Run r, int n) {
        if (journal == null || n != r.stop || !t.legs.isEmpty() || !placed(t.train) || n >= r.stops.size()) {
            return false;
        }
        Only was = ONLY.get(t.train);
        if (was != null && was.journal == journal && was.run == r && was.stop == n && was.at.equals(t.at)
                && Service.now < was.until) {
            return was.yes;
        }
        boolean yes = no(t, r, n);
        ONLY.put(t.train, new Only(journal, r, n, t.at, Service.now + 100, yes));
        return yes;
    }

    private record Only(Object journal, Run run, int stop, String at, long until, boolean yes) {}

    private static final Map<UUID, Only> ONLY = new HashMap<>();

    private static boolean no(TrainRec t, Run r, int n) {
        String place = map.place(r.stops.get(n)), id = t.train.toString();
        if (place == null) return false;
        Set<Integer> to = n == r.stop && t.run == r ? goal(t, place) : map.net.place(place);
        Journal c = journal.copy();
        c.pulls(id, false);
        if (!Double.isInfinite(c.distance(id, to))) return false;
        c.pulls(id, true);
        return !Double.isInfinite(c.distance(id, to));
    }

    private static int face(TrainRec t, Run run, int n, int b) {
        if (rests(run, n) && !t.at.equals(map.net.berths.get(b).name()) && Flip.head(Loco.train(t.train)) != null
                && journal.net.door(b) >= 0) {
            int z = journal.net.door(b);
            String id = t.train.toString();
            return journal.distance(id, Set.of(b), q -> z) < journal.distance(id, Set.of(b)) + OUT ? z : -1;
        }
        Shunt.Op o = run.tug == null ? Shunt.op(run, n) : null;
        int f = run.tug != null ? (n == Swap.MID && run.off ? run.face : -1) : o == null ? -1 : o.take()
                ? Sort.facing(Service.data(), t, o, b) : run.face >= 0 ? run.face
                : journal.net.exit(b, after(t, run, n));
        if (f < 0) return -1;
        String id = t.train.toString();
        double way = journal.distance(id, Set.of(b), z -> f);

        if (o != null && o.take() && Sort.bare(Flip.head(Loco.train(t.train)))
                && way > journal.distance(id, Set.of(b)) + Flip.INWARD) {
            return -1;
        }

        if (o != null && !o.take() && run.face < 0 && journal.net.door(b) < 0
                && way > journal.distance(id, Set.of(b)) + OUT) {
            return -1;
        }
        return Double.isInfinite(way) ? -1 : f;
    }

    private static Set<Integer> after(TrainRec train, Run run, int n) {
        String next = n + 1 < run.stops.size() ? run.stops.get(n + 1) : run.every > 0 || run.left > 1 ? run.stops.get(0)
                : run.back != null && run.back.stop < run.back.stops.size() ? run.back.stops.get(run.back.stop) : null;
        Set<Integer> s = new HashSet<>();
        if (next != null && map.place(next) != null) {
            s.addAll(map.net.place(map.place(next)));
        } else {
            for (String q : Rescue.depots(Service.data(), train.owner)) s.addAll(map.net.place(q));
        }
        return s;
    }

    static int priority(TrainRec train) {
        return train.run != null && train.run.haul != null && !train.kind.equals("emergency")
                ? train.run.haul.priority() : train.kind.equals("emergency") ? Journal.EMERGENCY
                : train.run != null && train.run.late > Board.LATE ? Journal.URGENT : Journal.NORMAL;
    }

    static boolean kept(TrainRec t) {
        Run r = t.run;
        if (!stays(t) || r == null || r.tug != null || r.go || r.arrivedAt >= 0 || Stock.handles(r) || !t.legs.isEmpty()
                || journal == null || !IN.containsKey(t.train)) {
            return false;
        }
        String was = map.place(r.stops.get((r.stop + r.stops.size() - 1) % r.stops.size())), id = t.train.toString();
        return was != null && !journal.moving(id)
                && journal.net.place(was).contains(journal.net.berthIdx(journal.at(id)));
    }

    static boolean stays(TrainRec train) {
        return train.hold && (train.run == null || !train.run.sort && !Shunter.works(train));
    }

    static void hold(TrainRec train, boolean on) {
        train.hold = on;
        if (on && train.run != null) train.run.go = false;
    }

    static void go(TrainRec train) {
        if (train.run != null && (train.run.arrivedAt >= 0 || train.run.dry || kept(train))) {
            train.run.go = true;
        }
    }

    private static boolean work(DispatchData data, TrainRec train, Run r, int n, long now) {
        if (train.run != r) return true;
        if (Rescue.fetching(train)) {
            if (Shunt.work(data, train, r, n, now, true)) Rescue.fetched(data, train);
            return false;
        }
        if (r.help != null) return Rescue.work(data, train, now);
        if (r.tug != null) {
            if (!Swap.work(data, train, r, n, now)) return false;
            if (train.run != null && train.run != r) trip(data, train);
            return true;
        }
        if (!r.flip.isEmpty()) {
            Flip.work(data, train, r, now);
            return false;
        }

        if (!Shunt.work(data, train, r, n, now, true)) return false;
        if (r.arrivedAt < 0) {
            r.arrivedAt = now;
            r.go = false;
            data.setDirty();
            Service.LOG.info("Train {}: arrived at {}", train.name, map.berth(train.at) < 0 ? r.stops.get(n)
                    : map.net.berths.get(map.berth(train.at)).place());
            Dock.arrived(data, train);
            Board.stands(train, map.place(r.stops.get(n)), now);
            Fuel.stands(data, train);
        }
        if (Stock.handles(r) ? !Stock.work(data, train, r, n, now) : stays(train) ? !r.go
                : now - r.arrivedAt < Service.DWELL) {
            return false;
        }
        if (r.haul != null) n = r.stop;
        if (!Shunt.work(data, train, r, n, now, false)) return false;
        if (n == 0 && r.every > 0 && !r.go && now < r.next) return false;

        r.dry = false;
        r.looked = "";
        if (n == 0 && r.every > 0) {
            r.late = Math.max(0, now - r.next);
            if (r.late > Board.LATE) {
                Service.LOG.info("Train {}: {} min late", train.name, r.late / 1200);
            }
            r.next = Forecast.following(Math.min(r.next, now), r.every, now);
        }
        long arrived = r.arrivedAt;
        r.arrivedAt = -1;
        r.did = 0;
        r.acted = "";
        Board.leaves(train, map.place(r.stops.get(n)), now, arrived);
        Fuel.leaves(data, train);
        r.go &= train.hold;
        data.setDirty();
        return passed(data, train, r, n);
    }

    private static final double AWAY = 3000;
    private static boolean settled;

    static boolean passed(DispatchData data, TrainRec train, Run r, int n) {
        boolean x = pass(data, train, r, n);
        settled |= train.run != null && train.run != r;
        return x;
    }

    private static boolean pass(DispatchData data, TrainRec t, Run r, int n) {
        if (n + 1 < r.stops.size()) {
            r.stop = n + 1;
            return true;
        }

        if (r.sort) {
            Sort.done(r);
            rebuild();
            return true;
        }
        if (!r.fuel.isEmpty()) {
            for (Run q = r; q.back != null;) {
                if (q.back.fuel.isEmpty()) {
                    q = q.back;
                } else {
                    q.back = q.back.back;
                }
            }
            t.run = r.back;

            String was = r.back != null && r.back.home ? map.place(r.back.stops.get(0)) : null;
            if (was != null && !Rescue.depots(data, t.owner).contains(was)
                    && journal.distance(t.train.toString(), journal.net.place(was)) > AWAY) {
                Service.LOG.info("Train {}: refuelled, '{}' is far away, staying here", t.name, was);
                t.run = null;
                return true;
            }
            if (r.back != null) {
                r.back.arrivedAt = -1;
                r.back.looked = "";
                r.back.dry = false;
                trip(data, t);
            }
            return true;
        }

        if (r.pick || r.act) {
            if (r.act) Stock.acted(r);
            t.run = r.back;
            if (r.back != null) {
                r.back.arrivedAt = -1;
                r.back.looked = "";
                r.back.dry = false;
                trip(data, t);
            }
            return true;
        }

        if (r.then == 2) {
            t.run = null;

            Service.LOG.info("Train {}: wagons are in the depot{}", t.name, r.wish.isEmpty() ? ", going to park" : "");
            if (r.wish.isEmpty()) Rescue.leave(data, t);
            return true;
        }
        if (!r.clean.isEmpty()) {
            t.run = null;
            return true;
        }
        if (r.home) {
            t.run = null;
            Service.LOG.info("Train {}: back at '{}'", t.name, r.stops.get(0));
            return true;
        }
        if (r.vain) {
            Service.LOG.info("Train {}: nothing to load, the trip does not count", t.name);
        } else {
            Service.LOG.info("Train {}: trip done, {} in total", t.name, ++t.done);
        }
        r.vain = false;
        r.stop = 0;
        if (r.every == 0 && --r.left <= 0) {
            t.run = null;
            if (r.then == 1) Build.stow(data, t, r.wagons);
        } else {
            if (r.every == 0) Rescue.again(t);
            trip(data, t);
        }
        return true;
    }

    private static final Map<UUID, Long> BLIND = new HashMap<>();

    static void blind(UUID train, boolean yes) {
        if (yes) {
            BLIND.putIfAbsent(train, (long) Service.now);
        } else {
            BLIND.remove(train);
        }
    }

    private static void follow(DispatchData data, TrainRec t, long now) {
        SableTrain train = Loco.train(t.train);
        if (train == null || !usable(t)) {
            drop(t);
            return;
        }
        String id = t.train.toString();
        journal.broken(id, !t.trouble.isEmpty() ? t.trouble : Shunt.joining(t) || Rescue.near(t) || Flip.active(t)
                ? "join" : Stock.spent(data, t) ? "dry" : null);
        List<SableTrain> cars = SableScheduleRuntime.consistCars(train);
        if (!t.trouble.isEmpty()) {
            Board.abort(t.train);
        } else if (moving(train) && !t.legs.isEmpty()) Board.moving(t, now);

        if (!known(train)) return;
        List<Integer> items = IN.get(t.train);
        if (!items.containsAll(under(cars, false))) {
            Service.LOG.warn("Train {}: found outside its permitted path: {}", t.name, names(under(cars, false), items));
            drop(t);
            return;
        }
        SableScheduleRuntime runtime = SableScheduleRuntime.forConsist(train);
        if (t.legs.isEmpty()) {
            BLIND.remove(t.train);
            Shunt.caught(data, t, train, cars, now);
            return;
        }

        Set<Integer> on = under(cars, true);
        while (items.size() > 1 && !on.contains(items.get(0))
                && !(pulling(t) && items.get(0) == PULL.get(t.train).far())) {
            int i = items.remove(0);
            journal.passed(id, i < TrackMap.RES, i < TrackMap.RES ? i : i - TrackMap.RES);
            if (t.legs.size() > 1 && i < TrackMap.RES && map.net.berths.get(i).name().equals(t.legs.get(1).from())) {
                t.legs.remove(0);
                rails(t);
                data.setDirty();
                Board.passed(t, map.net, find(t.legs.get(0)), now);
            }
        }
        GlobalStation station = target(t);
        if (station == null) {
            dirty = true;
            return;
        }
        boolean still = Math.abs(train.speed()) < 0.001;
        if (t.move == null || !t.move.equals(Loco.currentRun(train))) {
            if (!still) Service.LOG.warn("Train {}: moving without a permit", t.name);
            if (t.move == null) t.move = UUID.randomUUID();
            Loco.issue(train, t.move, station);
            data.setDirty();
            Service.LOG.info("Train {}: permit for {} issued again", t.name, station.name);
            return;
        }
        if (runtime == null) return;
        Long blind = BLIND.get(t.train);
        if (blind != null && still && Service.now - blind > 200) {
            BLIND.remove(t.train);
            Service.LOG.warn("Train {}: cannot follow the given path, planning again: {}", t.name, t.legs);
            Loco.clear(train);
            t.legs.clear();
            t.move = null;
            t.dir = 0;
            dirty = true;
            return;
        }
        if (pulling(t) && still && (runtime.state == SableScheduleRuntime.State.POST_TRANSIT
                || Service.idle(t) >= 100 / EVERY && PULL.get(t.train).items().containsAll(under(cars, false)))) {
            turn(data, t, train, items);
            return;
        }
        if (pulling(t) && runtime.state == SableScheduleRuntime.State.POST_TRANSIT) return;
        if (runtime.state == SableScheduleRuntime.State.POST_TRANSIT) {
            boolean wide = items.size() > 1 && Shunt.joining(t);
            int b = items.get(items.size() - 1);
            if (!wide) items.subList(0, items.size() - 1).clear();
            t.at = map.net.berths.get(b).name();
            t.legs.clear();
            t.turned = false;
            PULL.remove(t.train);
            Board.arrived(t, map.net.berths.get(b).place(), now);
            data.setDirty();
            DEPOTS.get(t.owner.toString()).arrived(id, now, wide);
            if (wide) return;

            Flip.Head full = Flip.head(train), head = full != null ? full : Swap.front(t, train);
            TrackMap.Cluster track = cluster(t.at);
            int f = head == null || track == null ? -1 : head.front(track);
            if (f != journal.front(id)) {
                Service.LOG.info("Train {}: locomotive is at end {}, not {}", t.name, f, journal.front(id));
                journal.front(id, f, full == null || t.run != null && t.run.sort || Shunter.works(t));
            }
        } else if (still && Service.idle(t) == 40 / EVERY && Loco.standsAt(train, station)) {
            Loco.issue(train, t.move, station);
        }
    }

    private static void drop(TrainRec t) {
        Board.abort(t.train);
        if (!wreck(t)) {
            t.legs.clear();
            t.move = null;
        }
        dirty = true;
    }

    private static boolean wreck(TrainRec train) {
        return !usable(train) && !train.trouble.equals("player") && !train.trouble.equals("foreign");
    }

    private static void apply(DispatchData data, Journal.Permit permit, long now) {
        apply(data, permit, now, Double.NaN);
    }

    static void apply(DispatchData data, Journal.Permit permit, long now, double at) {
        TrainRec t = data.trains.get(UUID.fromString(permit.train()));
        SableTrain train = Loco.train(t.train);
        String wanted = t.run == null ? null : t.run.stops.get(t.run.stop);
        LegRec legRec = rec(permit.leg(), wanted);
        boolean first = t.legs.isEmpty();
        if (first) t.dir = 0;
        t.turned = false;
        t.more = 0;

        t.legs.add(legRec);
        Board.granted(t, map.net, permit.leg(), first, now);
        t.move = UUID.randomUUID();
        data.setDirty();
        rails(t);
        t.back = journal.back(permit.train());
        List<Integer> items = IN.get(t.train), more = map.items(permit.leg());
        items.addAll(more.subList(1, more.size()));
        if (Double.isNaN(at)) at = Shunt.level(t, permit.leg(), Sort.stop(t, permit.leg()));
        if (Double.isNaN(at)) {
            Dock.aim(data, map, t, train, permit.leg(), legRec.station(), ahead(train, permit.leg()));
        } else {
            t.aim = legRec.station();
            t.aimAt = at;
            t.aimCar = null;
            t.aimKey = "";
        }
        GlobalStation st = target(t);
        SableScheduleRuntime runtime = SableScheduleRuntime.forConsist(train);
        if (first || runtime == null) {
            Loco.issue(train, t.move, st);
            Cab.depart(t);
        } else {
            Loco.extend(train, runtime, t.move, st);
        }
    }

    private static String near(double x, double z) {
        String r = "?";
        double best = Double.POSITIVE_INFINITY;
        for (TrackMap.Cluster track : map.clusters) {
            for (TrackMap.Mark mark : track.marks) {
                if (mark.station() != null) {
                    var v = track.seg.pos(mark.at());
                    double q = Math.hypot(v.x - x, v.z - z);
                    if (q < best) {
                        best = q;
                        r = mark.name();
                    }
                }
            }
        }
        return r;
    }

    record Stray(String name, UUID owner, String dimension, Vec3 at, boolean off, UUID group) {}

    static final List<Stray> STRAY = new ArrayList<>();

    private static void foreign(DispatchData data) {
        Set<UUID> mine = new HashSet<>();
        Set<Integer> held = new HashSet<>();
        for (UUID u : IN.keySet()) {
            held.addAll(IN.get(u));
            SableTrain t = Loco.train(u);
            if (t != null) {
                for (SableTrain c : SableScheduleRuntime.consistCars(t)) mine.add(c.id());
            }
        }

        for (WagonRec w : data.wagons.values()) {
            if (w.around != null && IN.containsKey(w.around)) {
                mine.addAll(w.cars);
            } else {
                List<SableTrain> l = Shunt.live(w);
                int b = journal.wagons(w.id.toString());
                if (l != null && b >= 0 && standing(l) == b) mine.addAll(w.cars);
            }
        }
        Map<Integer, String> now = new HashMap<>();
        for (SableTrain t : SableTrainRegistry.all()) {
            if (!mine.contains(t.id()) && t.car() != null) {
                var c = t.car().carriage().center();
                for (int i : under(List.of(t), true)) now.putIfAbsent(i, near(c.x, c.z));
            }
        }
        for (var t : Create.RAILWAYS.trains.values()) {
            if (t.graph != null && map.graphs.contains(t.graph.id) && !CreateTrainShadow.isShadow(t)) {
                for (var c : t.carriages) {
                    for (var b : c.bogeys) {
                        if (b != null && b.leading().edge != null) {
                            Set<Integer> on = new HashSet<>();
                            map.items(on, b.leading(), true);
                            map.items(on, b.trailing(), true);
                            var v = b.leading().getPosition(t.graph);
                            for (int i : on) now.putIfAbsent(i, near(v.x, v.z));
                        }
                    }
                }
            }
        }

        for (TrainRec t : data.trains.values()) {
            if (!IN.containsKey(t.train) && wreck(t)) {
                List<Net.Leg> l = saved(t);
                if (l != null) {
                    for (int i : flat(l)) now.putIfAbsent(i, t.name);
                }
                for (Net.Berth berth : map.net.berths) {
                    if (l == null && berth.name().equals(t.at)) now.putIfAbsent(berth.idx(), t.name);
                }
            }
        }

        STRAY.clear();
        Map<Integer, Integer> over = new HashMap<>();
        for (WagonRec w : data.wagons.values()) {
            List<SableTrain> l = w.around != null ? null : Shunt.live(w);
            int b = l == null ? -1 : standing(l);
            TrackMap.Cluster track = b < 0 || b != journal.wagons(w.id.toString()) ? null : map.cluster(b);
            if (track == null || w.near == null || w.far == null) continue;
            double p = Dock.along(track, w.near)[0], q = Dock.along(track, w.far)[0];
            List<Integer> shut = map.over(track, Math.min(p, q), Math.max(p, q));
            for (int i : shut) {
                if (now.putIfAbsent(i, near(w.far.x, w.far.z)) == null) over.put(i, b);
            }

            if (!shut.isEmpty() && l.stream().noneMatch(SableTrain::isDerailed)) {
                STRAY.add(new Stray(w.name, w.owner, w.dimension, w.far, false, w.id));
            }
        }
        for (SableTrain t : SableTrainRegistry.all()) {
            if (t.car() != null && !t.isGhost() && Math.abs(t.speed()) < 0.001 && Service.rec(t.id()) == null) {
                UUID who = Fleet.owner(data, t.id());
                var v = t.car().carriage().center();
                if (who == null || v == null) continue;
                boolean off = t.isDerailed();

                if (off || !mine.contains(t.id()) && standing(List.of(t)) < 0 && !under(List.of(t), false).isEmpty()
                        && SableScheduleRuntime.consistCars(t).stream().noneMatch(Flip::pulls)) {
                    STRAY.add(new Stray(Fleet.name(t.id()), who, t.level().dimension().location().toString(),
                            new Vec3(v.x, v.y, v.z), off, null));
                }
            }
        }
        now.keySet().removeAll(held);
        for (int i : now.keySet()) {
            if (!FOREIGN.containsKey(i)) {
                if (i >= TrackMap.RES) {
                    journal.close(map.net.resources.get(i - TrackMap.RES).name(), true, over.getOrDefault(i, -1));
                } else {
                    try {
                        journal.park("", "", map.net.berths.get(i).name());
                    } catch (IllegalStateException e) {
                        continue;
                    }
                }
                FOREIGN.put(i, now.get(i));
            }
        }
        open(now.keySet());
    }

    private static void open(Set<Integer> still) {
        for (Iterator<Integer> it = FOREIGN.keySet().iterator(); it.hasNext();) {
            int i = it.next();
            if (still.contains(i)) continue;
            if (i >= TrackMap.RES) {
                journal.close(map.net.resources.get(i - TrackMap.RES).name(), false);
            } else {
                journal.unpark(map.net.berths.get(i).name());
            }
            it.remove();
        }
    }
}
