package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.roma.kreiatdispatch.DispatchData.*;
import java.util.*;
import kreiat.dispatch.core.Journal;
import kreiat.dispatch.core.Net;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

/**
 * The way is blocked by wagons that may be moved: a free locomotive takes them and leaves them on a track where
 * nobody minds.
 */
final class Sweep {
    private static final int EVERY = 40;
    private static final int PATIENCE = 200, REFUSE = 6000;
    private static final double STATION = 1e6;
    private static final double TURN = 4e6;
    private static final double WORSE = 1e6;
    private static final int TIDY = 200, LONG = 7200;

    private record Group(List<SableTrain> cars, int berth, WagonRec rec, boolean may, String name) {

        List<UUID> ids() {
            return cars.stream().map(SableTrain::id).toList();
        }

        int rank() {
            return !may ? 2 : rec != null && rec.put ? 1 : 0;
        }
    }

    private static final Map<UUID, Long> SINCE = new HashMap<>();
    private static final Map<UUID, Component> SAYS = new HashMap<>();
    private static final Map<UUID, UUID> WORK = new HashMap<>();
    private static final Map<UUID, Run> RUNS = new HashMap<>();
    private static final Map<UUID, Long> REFUSED = new HashMap<>();

    private static final class Turn {
        Run run;
        int stop;
        long since, next;
        boolean wait;
    }

    private static final Map<UUID, Turn> TURNS = new HashMap<>();

    static void forget() {
        TURNS.clear();
        SINCE.clear();
        SAYS.clear();
        NOBODY.clear();
        WORK.clear();
        RUNS.clear();
        REFUSED.clear();
        known = false;
    }

    private static boolean known;

    private static void recall(DispatchData data) {
        known = true;
        for (TrainRec t : data.trains.values()) {
            for (Run r = t.run; r != null; r = r.back) {
                if (r.sweep != null && data.wagons.containsKey(r.sweep)) {
                    RUNS.put(t.train, r);
                    WORK.put(t.train, r.sweep);
                }
            }
        }
    }

    static Component state(TrainRec t) {
        return SAYS.get(t.train);
    }

    private static final Map<UUID, Optional<UUID>> NOBODY = new HashMap<>();

    static boolean needed(DispatchData data, TrainRec l) {
        return NOBODY.entrySet().stream().anyMatch(e -> !e.getKey().equals(l.train)
                && data.trains.containsKey(e.getKey())
                && free(data, data.trains.get(e.getKey()), l, e.getValue().orElse(null)));
    }

    static void tick(MinecraftServer server, DispatchData data) {
        if (server.getTickCount() % EVERY != 11 || Control.map() == null || Control.journal() == null) {
            return;
        }
        long now = Service.time();
        if (!known) recall(data);
        WORK.entrySet().removeIf(e -> {
            TrainRec l = data.trains.get(e.getKey());
            for (Run r = l == null ? null : l.run; r != null; r = r.back) {
                if (r == RUNS.get(e.getKey())) return false;
            }
            RUNS.remove(e.getKey());

            REFUSED.put(e.getValue(), now + REFUSE);
            return true;
        });
        for (TrainRec t : List.copyOf(data.trains.values())) {
            if (!blocked(t)) {
                SINCE.remove(t.train);
                NOBODY.remove(t.train);
                Turn turn = TURNS.get(t.train);
                if (turn == null || !turn.wait || turn.run != t.run) SAYS.remove(t.train);
                continue;
            }
            if (now - SINCE.computeIfAbsent(t.train, k -> now) < PATIENCE) continue;
            Component text = clear(data, t, now);
            if (text == null) {
                SAYS.remove(t.train);
            } else {
                SAYS.put(t.train, text);
            }
        }
        TURNS.keySet().retainAll(data.trains.keySet());
        NOBODY.keySet().retainAll(data.trains.keySet());
        if (server.getTickCount() / EVERY % (TIDY / EVERY) == 0) tidy(data, now);
    }

    private static void tidy(DispatchData data, long now) {
        if (!WORK.isEmpty()) return;
        for (Group group : groups(data)) {
            if (group.may && Control.map().loop(group.berth) && !stands(group)
                    && data.trains.values()
                        .stream()
                        .noneMatch(t -> t.run != null && t.run.ops.contains("+" + group.name))
                    && (group.rec == null || REFUSED.getOrDefault(group.rec.id, 0L) <= now)) {
                String name = group.name.isBlank() ? Tongue.cars(group.ids(), "kreiat_dispatch.fleet.wagons")
                        : group.name;
                send(data, null, group, Set.of(), name, now);
                if (!WORK.isEmpty()) return;
            }
        }
    }

    private static boolean stands(Group group) {
        return Control.map().cluster(group.berth).marks.stream().anyMatch(q -> q.station() != null);
    }

    static boolean waits(DispatchData data, TrainRec t) {
        Run r = t.run;
        if (r == null || Control.map() == null || Control.journal() == null || !t.legs.isEmpty()
                || !Control.placed(t.train) || r.stop >= r.stops.size() || !r.flip.isEmpty() || !r.ops.isEmpty()
                || r.sort || r.help != null || r.tug != null || t.kind.equals("emergency")) {
            return false;
        }
        long now = Service.time();
        Turn w = TURNS.computeIfAbsent(t.train, k -> new Turn());
        if (w.run != r || w.stop != r.stop) {
            w.run = r;
            w.stop = r.stop;
            w.since = now;
            w.next = 0;
        }
        if (now < w.next) return w.wait;
        w.next = now + EVERY;
        Component text = now - w.since < LONG ? turn(data, t, now) : null;
        w.wait = text != null;
        if (text != null) SAYS.put(t.train, text);
        return w.wait;
    }

    private static Component turn(DispatchData data, TrainRec t, long now) {
        Journal j = Control.journal();
        TrackMap m = Control.map();
        String at = t.run.stops.get(t.run.stop), place = m.place(at), id = t.train.toString();
        if (place == null) return null;
        Set<Integer> goal = Control.goal(t, place);
        double way = j.distance(id, goal);
        if (Double.isInfinite(way) || way < Journal.REAR) return null;
        for (Group group : groups(data)) {
            if (!group.may || without(j, m, group).distance(id, goal) + Journal.REAR > way) continue;
            String name = group.name.isBlank() ? Tongue.cars(group.ids(), "kreiat_dispatch.fleet.wagons") : group.name;
            if (group.rec != null) {
                for (var e : WORK.entrySet()) {
                    if (e.getValue().equals(group.rec.id)) {
                        return says("turn", name, data.trains.get(e.getKey()).name);
                    }
                }
            }
            if (group.rec != null
                    && (REFUSED.getOrDefault(group.rec.id, 0L) > now || Shunt.taker(data, group.rec) != null)) {
                return null;
            }
            Set<UUID> had = Set.copyOf(WORK.keySet());
            send(data, t, group, goal, name, now);
            for (UUID u : WORK.keySet()) {
                if (!had.contains(u)) return says("turn", name, data.trains.get(u).name);
            }
            return null;
        }
        return null;
    }

    static boolean before(DispatchData data, TrainRec train, Run run) {
        WagonRec w = run.sweep == null ? null : data.wagons.get(run.sweep);
        return w != null && w.around == null && !train.cars.containsAll(w.cars)
                && run.stop <= run.ops.indexOf("+" + w.name);
    }

    static boolean works(TrainRec t) {
        return WORK.containsKey(t.train);
    }

    static boolean locked(TrainRec t) {
        Long a = SINCE.get(t.train);
        return a != null && Service.time() - a > 200 && blocked(t);
    }

    static boolean stuck(TrainRec t) {
        Long a = SINCE.get(t.train);
        return a != null && Service.time() - a > 600;
    }

    private static boolean blocked(TrainRec t) {
        if (t.run == null || !t.legs.isEmpty() || t.run.arrivedAt >= 0 || !t.trouble.isEmpty() || !t.where.isEmpty()
                || !Control.placed(t.train) || WORK.containsKey(t.train) || Flip.active(t)
                || Shunt.missing(Service.data(), t)) {
            return false;
        }
        Journal.Reason r = Control.reason(t);
        return r != null && r.why() == Journal.Why.NO_WAY;
    }

    private static Component says(String key, Object... a) {
        return Component.translatable("kreiat_dispatch.sweep." + key, a);
    }

    private static Component clear(DispatchData data, TrainRec t, long now) {
        Journal j = Control.journal();
        TrackMap m = Control.map();
        String at = t.run.stops.get(t.run.stop), place = m.place(at), id = t.train.toString();
        if (place == null) return null;
        Set<Integer> goal = Control.goal(t, place);
        Group best = null;
        for (Group group : groups(data)) {
            if (group.rec != null && group.rec == target(data, t)) continue;
            if (Double.isInfinite(way(data, t, without(j, m, group), goal))) continue;

            if (best == null || group.rank() < best.rank()) best = group;
        }

        if (best != null && best.rank() == 1 && t.run.home) return null;
        if (best == null) return pair(data, t, goal, now);
        String name = best.name.isBlank() ? Tongue.cars(best.ids(), "kreiat_dispatch.fleet.wagons") : best.name;
        if (best.rec != null) {
            for (var e : WORK.entrySet()) {
                if (e.getValue().equals(best.rec.id)) {
                    return says("going", at, name, data.trains.get(e.getKey()).name);
                }
            }
        }
        TrainRec who = best.rec == null ? null : Shunt.taker(data, best.rec);
        if (who != null) return who == t ? null : says("going", at, name, who.name);
        if (!best.may) return says("ask", at, name);
        if (best.rec != null && REFUSED.getOrDefault(best.rec.id, 0L) > now) {
            return says("failed", at, name);
        }

        if (best.rec != null && goal.contains(best.berth) && Build.aside(data, t)) return null;
        Component text = send(data, t, best, goal, name, now);

        return best.rec != null && !WORK.containsValue(best.rec.id) && Build.aside(data, t) ? null : text;
    }

    private static Component pair(DispatchData data, TrainRec t, Set<Integer> goal, long now) {
        Journal j = Control.journal();
        TrackMap m = Control.map();
        int here = Control.standing(List.of(Loco.train(t.train)));
        List<Group> all = groups(data);
        all.removeIf(g -> !g.may
                || g.rec != null && (REFUSED.getOrDefault(g.rec.id, 0L) > now || Shunt.taker(data, g.rec) != null));
        all.sort(Comparator.comparingInt(g -> g.berth == here ? 0 : 1));
        for (Group group : all) {
            if (group.berth == here || goal.contains(group.berth)) {
                for (Group h : all) {
                    if (h != group && h.berth != group.berth) {
                        if (Double.isInfinite(way(data, t, without(without(j, m, group), m, h), goal))) {
                            continue;
                        }
                        for (Group x : List.of(group, h)) {
                            String name = x.name.isBlank() ? Tongue.cars(x.ids(), "kreiat_dispatch.fleet.wagons")
                                    : x.name;
                            if (x.rec != null && WORK.containsValue(x.rec.id)) return null;
                            Set<UUID> had = Set.copyOf(WORK.keySet());
                            Component text = send(data, t, x, x == group ? h : group, goal, name, now);
                            if (!had.containsAll(WORK.keySet())) return text;
                        }
                    }
                }
            }
        }
        return null;
    }

    private static WagonRec target(DispatchData data, TrainRec train) {
        Shunt.Op o = Shunt.op(train.run, train.run.stop);
        WagonRec w = o == null || !o.take() ? null : data.wagons(o.name(), train.owner);
        return w == null || w.around != null || Control.journal().wagons(w.id.toString()) < 0 ? null : w;
    }

    private static double way(DispatchData data, TrainRec t, Journal journal, Set<Integer> goal) {
        WagonRec wagons = target(data, t);
        String id = t.train.toString();
        if (wagons == null) return journal.distance(id, goal);
        double v = Double.POSITIVE_INFINITY;
        for (int e = 0; e < 2; e++) {
            Set<Integer> to = journal.doors(id, wagons.id.toString(), e);
            if (!to.isEmpty()) {
                double q = journal.distance(id, to);
                if (q < 1e15) v = Math.min(v, q);
            }
        }
        return v;
    }

    private static List<Group> groups(DispatchData data) {
        List<Group> r = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (TrainRec train : data.trains.values()) seen.addAll(train.cars);
        for (WagonRec w : data.wagons.values()) {
            seen.addAll(w.cars);
            List<SableTrain> l = w.around == null ? Shunt.live(w) : null;
            int b = Control.journal().wagons(w.id.toString());
            if (l != null && b >= 0) {
                r.add(new Group(l, b, w, !Rescue.wanted(data, w)
                        && w.cars.stream().allMatch(u -> Fleet.shift(data, u)), w.name));
            }
        }
        for (SableTrain x : SableTrainRegistry.all()) {
            if (x.isGhost() || x.car() == null || !seen.add(x.id())) continue;
            List<SableTrain> l = SableScheduleRuntime.consistCars(x);
            for (SableTrain c : l) seen.add(c.id());
            int b = Math.abs(x.speed()) > 0.001
                    || l.stream().anyMatch(c -> Service.rec(c.id()) != null || Loco.body(c) == null) ? -1
                        : Control.standing(l);
            if (b < 0) continue;
            String n = l.stream().map(c -> Fleet.name(c.id())).filter(q -> !q.isBlank()).findFirst().orElse("");
            r.add(new Group(l, b, null, l.stream().allMatch(c -> Fleet.shift(data, c.id())), n));
        }
        return r;
    }

    private static Journal without(Journal journal, TrackMap map, Group group) {
        Journal c = journal.copy();
        c.unpark(map.net.berths.get(group.berth).name());

        if (group.rec == null) {
            for (int i : Control.near(group.cars)) {
                if (i >= TrackMap.RES) c.close(map.net.resources.get(i - TrackMap.RES).name(), false);
            }
        }
        return c;
    }

    private static Component send(DispatchData data, TrainRec train, Group group, Set<Integer> goal, String name,
            long now) {
        return send(data, train, group, null, goal, name, now);
    }

    private static Component send(DispatchData data, TrainRec t, Group group, Group also, Set<Integer> goal,
            String name, long now) {
        Journal j = Control.journal();
        TrackMap m = Control.map();
        Net.Berth from = m.net.berths.get(group.berth);
        String at = t == null ? from.place() : t.run.stops.get(t.run.stop);
        List<SableTrain> order = new ArrayList<>();
        List<Vec3> v = Dock.wheels(group.cars.get(0), order);
        List<Rescue.End> ends = Rescue.ends(group.cars.get(0));
        if (v.size() < 2 || ends.size() < 2) return says("failed", at, name);
        double length = Math.ceil(Loco.length(group.cars.get(0)) + 2), near = Double.POSITIVE_INFINITY;

        UUID theirs = Fleet.owner(data, group.cars.get(0).id());
        TrainRec loco = null;
        int side = 0, target = -1, rank = 9;
        boolean any = false;
        Own held = own(data, t), own = held == null || held.berth.equals(from.name()) ? null : held;
        TrackMap.Cluster track = Control.cluster(from.name());
        for (TrainRec l : data.trains.values()) {
            boolean self = l == t;
            if (self ? own == null && !alone(data, t) : !free(data, t, l, theirs)) continue;
            Own mine = self ? own : null;

            boolean away = !self && !Shunter.covers(l, group.berth);
            if (away && t == null) continue;

            if (mine == null) any = true;
            String id = l.train.toString();

            for (int e = 0; e < 2; e++) {
                if (Double.isNaN(ends.get(end(track, ends, e)).tip())) continue;
                Journal c = without(j, m, group);
                c.stand("sweep", l.owner.toString(), from.name(), 1 - e);
                if (mine != null) c.stand("own", l.owner.toString(), mine.berth, mine.shut);

                if (group.rec != null && group.rec.open != e) {
                    if (group.rec.around != null) continue;
                    Journal o = without(j, m, group);
                    o.stand("sweep", l.owner.toString(), from.name(), e);
                    if (mine != null) o.stand("own", l.owner.toString(), mine.berth, mine.shut);
                    Set<Integer> same = o.doors(id, "sweep", group.rec.open);
                    if (!same.isEmpty() && o.distance(id, same) < 1e15) continue;
                }
                Set<Integer> doors = c.doors(id, "sweep", e);
                double way = doors.isEmpty() ? Double.POSITIVE_INFINITY : c.distance(id, doors);

                int q = mine != null ? 5 : away ? 4 : self ? 3 : l.kind.equals("shunt") ? 0 : l.kind.equals("heavy") ? 2
                        : 1;
                if (Double.isInfinite(way) || q > rank || q == rank && !(way < near)) continue;
                int b = target(data, t, l, group, also, goal, length + (mine != null ? Yard.own(l) : l.length) + 2,
                        mine);
                if (b < 0) continue;
                near = way;
                rank = q;
                loco = l;
                side = e;
                target = b;
            }
        }
        if (t != null) {
            if (loco == null && !any) {
                NOBODY.put(t.train, Optional.ofNullable(theirs));
            } else {
                NOBODY.remove(t.train);
            }
        }
        if (loco == null) return says(any ? "nowhere" : "nobody", at, name);
        WagonRec w = group.rec;
        if (w == null) {
            Rescue.End a = ends.get(end(track, ends, side)), z = ends.get(1 - end(track, ends, side));
            SableTrain car = Loco.train(loco.train);
            double tip = car == null ? Double.NaN
                    : Rescue.ends(car)
                        .stream()
                        .mapToDouble(Rescue.End::tip)
                        .filter(q -> !Double.isNaN(q))
                        .max()
                        .orElse(Double.NaN);
            if (Double.isNaN(tip)) return says("nobody", at, name);
            w = new WagonRec();
            w.id = UUID.randomUUID();
            w.name = name;
            w.owner = loco.owner;
            w.ownerName = loco.ownerName;
            w.dimension = loco.dimension;
            w.at = from.name();
            w.full = length;
            w.near = a.wheel();
            w.far = z.wheel();
            w.gap = a.tip() + tip + 1;
            for (SableTrain q : group.cars) w.cars.add(q.id());
            for (int i = 2; data.wagons(w.name, w.owner) != null; i++) w.name = name + " " + i;
            w.chunks = TrainChunks.hold(group.cars.get(0).level(), w.id,
                    TrainChunks.wanted(group.cars.get(0), group.cars));
            data.wagons.put(w.id, w);
        }
        Fleet.lend(data, w, loco.owner, loco.ownerName);
        Run r = new Run();
        r.owner = loco.owner;
        String kept = "";
        if (loco == t && own != null) {
            String s = Rescue.called(own.cars, "kreiat_dispatch.build.wagons");
            kept = s;
            for (int i = 2; data.wagons(kept, t.owner) != null; i++) kept = s + " " + i;
            r.stops.add(m.net.berths.get(m.berth(own.berth)).place());
            r.ops.add("-@" + String.join(",", own.cars.stream().map(UUID::toString).toList()) + " " + kept);
        }
        r.stops.add(from.place());
        r.stops.add(m.net.berths.get(target).place());
        r.ops.add("+" + w.name);
        r.ops.add("-@" + String.join(",", w.cars.stream().map(UUID::toString).toList()) + " " + w.name);
        if (!kept.isEmpty()) {
            r.stops.add(r.stops.get(0));
            r.ops.add("+" + kept);
        }
        if (loco == t) {
            r.pick = true;
            r.back = t.run;
        }
        r.sweep = w.id;
        loco.run = r;
        RUNS.put(loco.train, r);
        WORK.put(loco.train, w.id);
        data.setDirty();
        Control.rebuild();
        Service.LOG.info("Train {}: the way to '{}' is blocked by wagons '{}', {} will move them: {} -> {}", t == null ? "-"
                : t.name, at, w.name, loco.name, from.place(), m.net.berths.get(target).place());
        return says("going", at, w.name, loco.name);
    }

    static int end(TrackMap.Cluster track, List<Rescue.End> ends, int e) {
        boolean first = Dock.along(track, ends.get(0).wheel())[0] < Dock.along(track, ends.get(1).wheel())[0];
        return first == (e == 0) ? 0 : 1;
    }

    private record Own(Set<UUID> cars, String berth, int shut) {}

    private static Own own(DispatchData data, TrainRec t) {
        SableTrain x = t == null ? null : Loco.train(t.train);
        Flip.Head a = x == null ? null : Flip.head(x);
        if (a == null || a.together() >= a.order().size() || !ready(data, t, x)) return null;
        int b = Control.standing(a.order());
        TrackMap.Cluster track = b < 0 ? null : Control.map().cluster(b);
        if (track == null || Control.laid(data, b)) return null;
        Set<UUID> cars = new LinkedHashSet<>();
        for (int i = a.together(); i < a.order().size(); i++) {
            if (!Fleet.shift(data, a.car(i).id())) return null;
            cars.add(a.car(i).id());
        }
        return new Own(cars, Control.map().net.berths.get(b).name(), 1 - a.front(track));
    }

    private static boolean alone(DispatchData data, TrainRec t) {
        SableTrain car = Loco.train(t.train);
        return Yard.bare(t) && ready(data, t, car) && Rescue.ends(car).stream().anyMatch(q -> !Double.isNaN(q.tip()));
    }

    private static boolean ready(DispatchData data, TrainRec t, SableTrain car) {
        return blocked(t) && !t.hold && t.toward == null && !data.helps.containsKey(t.train) && t.run.help == null
                && t.run.tug == null && t.run.clean.isEmpty() && Fuel.ready(t) && car != null
                && Math.abs(car.speed()) < 0.001 && Loco.twoCabs(car);
    }

    private static boolean free(DispatchData data, TrainRec t, TrainRec l, UUID theirs) {
        if (l == t || !Yard.bare(l) || !(t != null && l.owner.equals(t.owner)) && !l.owner.equals(theirs)
                || t != null && !l.dimension.equals(t.dimension) || t == null && l.run != null || l.hold
                || !l.legs.isEmpty() || l.toward != null || data.helps.containsKey(l.train)) {
            return false;
        }
        if (l.run != null && !l.run.home || !l.trouble.isEmpty() || !l.where.isEmpty() || !Control.placed(l.train)
                || !Fuel.ready(l) || Flip.active(l)) {
            return false;
        }
        SableTrain car = Loco.train(l.train);
        return car != null && Math.abs(car.speed()) < 0.001 && Loco.twoCabs(car)
                && Rescue.ends(car).stream().anyMatch(q -> !Double.isNaN(q.tip()));
    }

    private static int target(DispatchData data, TrainRec t, TrainRec l, Group group, Group also, Set<Integer> goal,
            double room, Own own) {
        Journal j = Control.journal();
        TrackMap m = Control.map();
        int best = -1;
        double least = Double.POSITIVE_INFINITY;
        Journal clear = without(j, m, group), light = without(j, m, group);

        light.resize(l.train.toString(), room);
        for (Net.Berth b : m.net.berths) {
            if (b.idx() == group.berth || also != null && b.idx() == also.berth
                    || own != null && b.name().equals(own.berth) || goal.contains(b.idx()) || b.length() < room
                    || !Control.free(b.idx(), l.train)) {
                continue;
            }
            boolean[] out = new boolean[2];
            for (Net.Leg leg : m.net.legs) {
                if (leg.from() == b.idx()) out[leg.fromEnd()] = true;
            }
            if (!out[0] || !out[1]) continue;
            double way = light.between(l.train.toString(), Set.of(group.berth), Set.of(b.idx()));
            TrackMap.Cluster track = Control.cluster(b.name());
            if (track != null && track.marks.stream().anyMatch(q -> q.station() != null)) way += STATION;
            if (m.loop(b.idx())) {
                if (t == null) continue;
                way += TURN;
            }
            if (!(way < least)) continue;
            Journal after = without(j, m, group);
            try {
                after.park("", "", b.name());
            } catch (IllegalStateException e) {
                continue;
            }
            boolean ok = true;
            for (TrainRec o : data.trains.values()) {
                if ((o != l || o == t) && o.run != null && Control.placed(o.train)) {
                    String p = m.place(o.run.stops.get(o.run.stop));
                    Set<Integer> to = o == t ? goal : p == null ? Set.of() : Control.goal(o, p);
                    if (to.isEmpty()
                            || !Double.isInfinite(way(data, o, o == t && also != null ? without(after, m, also)
                                : after, to))) {
                        continue;
                    }
                    if (o == t || !Double.isInfinite(way(data, o, j, to))) {
                        ok = false;
                        break;
                    }

                    if (!Double.isInfinite(way(data, o, clear, to))) way += WORSE;
                }
            }
            if (!(way < least)) continue;

            if (ok && own != null) {
                String id = l.train.toString();
                after.stand("own", l.owner.toString(), own.berth, own.shut);
                after.resize(id, Yard.own(l));
                Set<Integer> back = after.doors(id, "own", 1 - own.shut);
                ok = !back.isEmpty() && !Double.isInfinite(after.between(id, Set.of(b.idx()), back));
            }
            if (ok) {
                least = way;
                best = b.idx();
            }
        }
        return best;
    }

    private Sweep() {}
}
