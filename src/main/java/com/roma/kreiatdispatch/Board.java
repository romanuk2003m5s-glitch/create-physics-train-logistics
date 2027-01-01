package com.roma.kreiatdispatch;

import com.roma.kreiatdispatch.DispatchData.*;
import java.util.*;
import java.util.concurrent.*;
import kreiat.dispatch.core.*;
import kreiat.dispatch.core.Forecast.*;

/**
 * Time: measures how trains really run and builds a traffic forecast for the next hour.
 */
final class Board {
    static final long PAST = 12000;
    static final long LATE = 2400;
    private static final Motion HEAVY = new Motion(1.4, 0.0022, 0.005), LIGHT = new Motion(1.4, 0.01, 0.01);
    private static final int EVERY = 100;

    private record Job(long epoch, Result result, double ms) {}
    private record Promise(long left, Arrival arrival) {}

    record Check(String place, long said, long was) {

        double error() {
            return Math.abs(said - was) / (double) Math.max(1, was);
        }
    }

    private static Clock clock;
    private static Times times = new Times();
    private static Map<String, Motion> motion = new HashMap<>();
    private static final Map<UUID, Long> IDLE = new HashMap<>(), LEFT = new HashMap<>();
    private static final Map<UUID, Promise> PROMISED = new HashMap<>();
    private static final Map<UUID, Deque<Check>> CHECKS = new HashMap<>();
    private static final Map<UUID, Deque<Bar>> SEEN = new HashMap<>();
    private static final Map<UUID, Bar> CURRENT = new HashMap<>();
    private static final ExecutorService THREAD = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "kreiat-dispatch forecast");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static Future<Job> job;
    private static Result last;
    private static double cost;
    private static long epoch, next;

    static void forget() {
        epoch++;
        clock = null;
        motion = new HashMap<>();
        IDLE.clear();
        LEFT.clear();
        PROMISED.clear();
        CHECKS.clear();
        SEEN.clear();
        CURRENT.clear();
        job = null;
        last = null;
        next = 0;
        cost = 0;
    }

    static void drop(UUID t) {
        abort(t);
        IDLE.remove(t);
        CHECKS.remove(t);
        SEEN.remove(t);
        CURRENT.remove(t);
    }

    static Result last() {
        return last;
    }

    static double cost() {
        return cost;
    }

    static Collection<Check> checks(UUID t) {
        return CHECKS.getOrDefault(t, new ArrayDeque<>());
    }

    static void network(DispatchData data, Net net) {
        times = data.times;
        if (clock == null || !clock.serves(net)) {
            motion = new HashMap<>();
            clock = new Clock(net, data.times, motion);
        }
    }

    static void granted(TrainRec t, Net net, Net.Leg leg, boolean first, long now) {
        if (first) {
            clock.granted(t.train.toString(), t.length, leg, Cab.engine(t).equals("off"), now);
            IDLE.remove(t.train);
            seen(t.train, Kind.RUN, net.berths.get(leg.from()).place(), net.berths.get(leg.to()).place(), leg.length(),
                    now);
        } else {
            clock.extended(t.train.toString(), leg);
        }
    }

    static void moving(TrainRec t, long now) {
        clock.moving(t.train.toString(), now);
    }

    static void passed(TrainRec t, Net net, Net.Leg leg, long now) {
        clock.passed(t.train.toString(), now);
        if (leg != null) {
            seen(t.train, Kind.RUN, net.berths.get(leg.from()).place(), net.berths.get(leg.to()).place(), leg.length(),
                    now);
        }
    }

    static void arrived(TrainRec t, String place, long now) {
        clock.arrived(t.train.toString(), now);
        IDLE.put(t.train, now);
        seen(t.train, Kind.WAIT, place, place, 0, now);
    }

    static void abort(UUID t) {
        if (clock != null) clock.abort(t.toString());
        PROMISED.remove(t);
        LEFT.remove(t);
    }

    static void stands(TrainRec t, String place, long now) {
        seen(t.train, Kind.STAND, place, place, 0, now);
        Promise promise = PROMISED.remove(t.train);
        if (promise == null || !promise.arrival.place().equals(place)) return;
        Check check = new Check(place, promise.arrival.at() - promise.left, now - promise.left);
        Deque<Check> q = CHECKS.computeIfAbsent(t.train, k -> new ArrayDeque<>());
        q.addLast(check);
        if (q.size() > 20) q.removeFirst();
    }

    private static String dwell(TrainRec train, int stop) {
        return dwell(train, train.run, stop);
    }

    private static String dwell(TrainRec t, Run run, int stop) {
        return t.train + "|dwell|" + run.stops.get(stop) + (!run.fuel.isEmpty() ? "|fuel" : run.haul == null ? ""
                : run.haul.from() != null && stop == 0 ? "|load|" + run.haul.good() : "|unload|" + run.haul.good());
    }

    static void leaves(TrainRec t, String place, long now, long arrived) {
        if (!Control.stays(t) && !t.run.go && t.run.every == 0) {
            times.add(dwell(t, t.run.stop), now - arrived);
        }
        seen(t.train, Kind.WAIT, place, place, 0, now);
        PROMISED.remove(t.train);
        LEFT.put(t.train, now);
        next = 0;
    }

    private static void seen(UUID t, Kind kind, String from, String to, double length, long now) {
        Bar was = CURRENT.get(t);
        Deque<Bar> q = SEEN.computeIfAbsent(t, k -> new ArrayDeque<>());
        if (was != null && now - was.start() >= 20) {
            q.addLast(new Bar(was.train(), was.kind(), was.from(), was.to(), was.start(), now, was.why(), was.other(),
                    was.length()));
        }
        while (!q.isEmpty() && q.peekFirst().end() < now - PAST) q.removeFirst();
        CURRENT.put(t, new Bar(t.toString(), kind, from, to, now, now, Journal.Why.NONE, null, length));
    }

    static List<Bar> past(UUID t, long now) {
        List<Bar> r = new ArrayList<>(SEEN.getOrDefault(t, new ArrayDeque<>()));
        Bar bar = CURRENT.get(t);
        if (bar != null) {
            r.add(new Bar(bar.train(), bar.kind(), bar.from(), bar.to(), bar.start(), now, bar.why(), bar.other(),
                    bar.length()));
        }
        r.removeIf(x -> x.end() < now - PAST);
        return r;
    }

    static void tick(DispatchData data, Journal journal, TrackMap map, int step, long now) {
        if (job != null && job.isDone()) {
            try {
                Job j = job.get();
                if (j.epoch == epoch) {
                    last = j.result;
                    cost = j.ms;
                    for (Iterator<Map.Entry<UUID, Long>> it = LEFT.entrySet().iterator(); it.hasNext();) {
                        var e = it.next();
                        if (last.from() < e.getValue()) continue;
                        Arrival arrival = last.next(e.getKey().toString());
                        if (arrival != null) PROMISED.put(e.getKey(), new Promise(e.getValue(), arrival));
                        it.remove();
                    }
                }
            } catch (ExecutionException e) {
                Service.LOG.warn("Could not build the traffic forecast", e.getCause());
            } catch (InterruptedException | CancellationException e) {}
            job = null;
        }
        if (job != null || journal == null || clock == null || now < next) return;
        next = now + Math.max(EVERY, (long) (cost / 2));
        List<Line> lines = new ArrayList<>();
        Map<String, Long> idle = new HashMap<>();
        for (TrainRec t : data.trains.values()) {
            if (Control.placed(t.train)) {
                String id = t.train.toString();
                motion.put(id, t.length >= Control.HEAVY ? HEAVY : LIGHT);
                idle.put(id, Cab.engine(t).equals("off") ? now - Forecast.COLD - 1 : IDLE.getOrDefault(t.train, now));
                Run r = t.run;
                if (r == null) continue;
                Route w = route(data, t, map);
                if (w == null) continue;
                lines.add(new Line(id, w.places, r.stop,
                        w.flip >= 0 ? Flip.began(t) < 0 ? -1 : now - Flip.began(t) : r.arrivedAt < 0 ? -1
                            : now - r.arrivedAt,
                        w.dwell, Control.stays(t) && !r.go, r.left, r.every, r.next, Control.priority(t), w.busy,
                        w.hooks, r.did, Shunt.front(t), w.pulls));
            }
        }
        Journal copy = journal.copy();

        for (TrainRec t : data.trains.values()) {
            if (Control.placed(t.train)) {
                WagonRec wagons = Flip.of(t);
                if (wagons != null) copy.settle(t.train.toString(), wagons.at, wagons.full);
            }
        }
        Times times = data.times.copy();
        Map<String, Motion> how = Map.copyOf(motion);
        List<Rolling> rolling = clock.rolling(now);
        long e = epoch, horizon = cost > 300 ? 36000 : 72000;
        job = THREAD.submit(() -> {
            long t0 = System.nanoTime();
            Result r = Forecast.run(copy, times, how, lines, rolling, idle, step, now, horizon);
            return new Job(e, r, (System.nanoTime() - t0) / 1e6);
        });
    }

    private static final class Route {
        final List<String> places = new ArrayList<>();
        final List<Long> dwell = new ArrayList<>();
        final List<Forecast.Hook> hooks = new ArrayList<>();
        final Set<Integer> pulls = new HashSet<>();
        final Map<Run, int[]> slot = new IdentityHashMap<>();
        boolean busy;
        int flip = -1;
    }

    private static final String FLIP = "|flip";

    static void flipped(long ticks) {
        if (times != null && ticks > 0) times.add(FLIP, ticks);
    }

    static Arrival flip(DispatchData data, TrainRec t) {
        TrackMap map = Control.map();
        Route w = map == null || t.run == null || t.run.flip.isEmpty() ? null : route(data, t, map);
        if (w == null || w.flip < 0) return null;
        if (Flip.began(t) >= 0) return new Arrival("", 0, w.places.get(w.flip), Flip.began(t), 0);
        if (last != null) {
            for (Arrival arrival : last.arrivals()) {
                if (arrival.stop() == w.flip && arrival.train().equals(t.train.toString())
                        && arrival.place().equals(w.places.get(w.flip))) {
                    return arrival;
                }
            }
        }
        return new Arrival("", 0, w.places.get(w.flip), -1, 0);
    }

    private static final int LAPS = 3;
    private static Route made;
    private static Run madeOf;
    private static long madeAt;

    private static Route route(DispatchData data, TrainRec train, TrackMap map) {
        if (made != null && madeOf == train.run && madeAt == Service.now) return made;
        Route w = made = new Route();
        madeOf = train.run;
        madeAt = Service.now;
        for (Run q = train.run; q != null; q = q.back) {
            boolean first = q == train.run;

            if (!first && Sort.pending(q)) continue;
            w.busy |= Stock.handles(q);
            int[] at = new int[q.stops.size()];

            String side = first && !q.flip.isEmpty() && q.tug == null && map.berth(q.flip) < map.net.berths.size()
                    && map.berth(q.flip) >= 0 ? map.net.berths.get(map.berth(q.flip)).place() : null;
            w.slot.put(q, at);
            for (int lap = first || q.every > 0 ? 1 : Math.min(LAPS, q.left); lap > 0; lap--) {
                for (int i = first || at[at.length - 1] > 0 ? 0 : q.stop; i < at.length; i++) {
                    String place = map.place(q.stops.get(i));
                    if (place == null) {
                        if (first) made = null;
                        return made;
                    }
                    if (side != null && i == q.stop) {
                        w.flip = w.places.size();
                        w.places.add(side);
                        w.dwell.add((long) times.get(FLIP, 2400));
                    }
                    int n = w.places.size() - 1;
                    long stand = stand(data, train, q, i);

                    if ((!first || w.flip == n && n >= 0) && place.equals(w.places.get(n))) {
                        w.dwell.set(n, w.dwell.get(n) + (q.stop == i && train.run.act ? 0 : stand));
                    } else {
                        w.places.add(place);
                        w.dwell.add(stand);
                        n++;
                    }
                    if (at[i] == 0) at[i] = n;
                    if (i >= q.stop && Control.pulls(train, q, i)) w.pulls.add(n);
                    Shunt.ahead(data, train, q, i, n, w.hooks);
                }
            }
            if (q.left > 1 || q.every > 0) break;
        }
        return w;
    }

    private static long stand(DispatchData data, TrainRec train, Run run, int i) {
        if (run.haul != null) return Stock.stands(data, run, i);
        long n = (long) times.get(dwell(train, run, i), run.fuel.isEmpty() ? Service.DWELL : 600);
        return i < run.acts.size() && !run.acts.get(i).isEmpty() ? n + Stock.acts(data, train, run, i) : n;
    }

    static long at(DispatchData data, TrainRec t, Run q, int i) {
        TrackMap map = Control.map();
        Route w = map == null || last == null || t.run == null ? null : route(data, t, map);
        int[] l = w == null ? null : w.slot.get(q);
        if (l == null || i >= l.length || l[i] >= w.places.size()) return -1;
        for (Arrival arrival : last.arrivals()) {
            if (arrival.stop() == l[i] && arrival.train().equals(t.train.toString())
                    && arrival.place().equals(w.places.get(l[i]))) {
                return Math.max(0, arrival.at());
            }
        }
        return -1;
    }

    static long arrival(TrainRec t) {
        if (last == null || t.run == null || t.run.arrivedAt >= 0) return -1;
        Arrival a = last.next(t.train.toString());
        return a == null || a.stop() != t.run.stop ? -1 : a.at();
    }

    static long departure(TrainRec t) {
        if (last == null) return -1;
        for (Bar bar : last.bars()) {
            if (bar.train().equals(t.train.toString()) && bar.kind() == Kind.RUN) return bar.start();
        }
        return -1;
    }
}
