package kreiat.dispatch.core;

import java.util.*;
import kreiat.dispatch.core.Net.Leg;

/**
 * Forecast: plays ahead what the real journal will do, on a copy of it.
 */
public final class Forecast {

    public record Line(String train, List<String> places, int stop, long stood, List<Long> dwell, boolean hold,
            int left, long every, long next, int priority, boolean busy, List<Hook> hooks, int did, int front,
            Set<Integer> pulls) {

        public Line(String train, List<String> places, int stop, long stood, List<Long> dwell, boolean hold, int left,
                long every, long next, int priority) {
            this(train, places, stop, stood, dwell, hold, left, every, next, priority, false, List.of(), 0, -1);
        }

        public Line(String train, List<String> places, int stop, long stood, List<Long> dwell, boolean hold, int left,
                long every, long next, int priority, boolean busy, List<Hook> hooks, int did, int front) {
            this(train, places, stop, stood, dwell, hold, left, every, next, priority, busy, hooks, did, front,
                    Set.of());
        }
    }

    public record Hook(int stop, boolean take, String wagons, double length, int open) {}

    public enum Kind {
        RUN, STAND, WAIT, FREE
    }

    public record Bar(String train, Kind kind, String from, String to, long start, long end, Journal.Why why,
            String other, double length) {}
    public record Arrival(String train, int stop, String place, long at, long leave) {}

    public record Result(long from, long until, List<Bar> bars, List<Arrival> arrivals) {

        public Arrival next(String train) {
            for (Arrival arrival : arrivals) {
                if (arrival.train.equals(train)) return arrival;
            }
            return null;
        }
    }

    public record Rolling(String train, List<Leg> legs, long moved) {}

    public static final long COLD = 600;
    private static final long COUPLE = 200;

    private static final class Body {
        final String id;
        double length;
        final Motion motion;
        Path path;
        double t0;
        int mark;
        List<Path.Mark> marks;
        long idle;
        long stand = -1;
        long wake = Long.MAX_VALUE;
        Journal.Reason why = new Journal.Reason(Journal.Why.NONE, null);
        Line line;
        int stop, left;
        long next;
        int did, front = -1;
        long couple = -1, base;

        Body(String id, double length, Motion m) {
            this.id = id;
            this.length = length;
            motion = m;
        }

        Hook hook(int n) {
            int i = 0;
            if (line != null) {
                for (Hook h : line.hooks) {
                    if (h.stop == n && i++ == did) return h;
                }
            }
            return null;
        }

        double due() {
            return path == null ? Double.POSITIVE_INFINITY : mark < marks.size() ? t0 + path.time(marks.get(mark).x())
                    : t0 + path.time(path.total());
        }
    }

    private final Journal j;
    private final Net net;
    private final Times times;
    private final int step;
    private final Map<String, Body> bodies = new LinkedHashMap<>();
    private final Map<String, Dispatcher> depots = new LinkedHashMap<>();
    private final List<Bar> bars = new ArrayList<>();
    private final List<Arrival> arrivals = new ArrayList<>();
    private final Map<String, Integer> open = new HashMap<>();
    private final long from;
    private long now;

    private Forecast(Journal journal, Times times, int step, long now) {
        this.j = journal;
        net = journal.net;
        this.times = times;
        this.step = step;
        this.now = from = now;
    }

    public static Result run(Journal journal, Times times, Map<String, Motion> motion, List<Line> lines,
            List<Rolling> rolling, Map<String, Long> idle, int step, long now, long horizon) {
        Forecast forecast = new Forecast(journal, times, step, now);
        for (String id : journal.ids()) {
            Body body = new Body(id, journal.length(id), motion.getOrDefault(id, Motion.USUAL));
            body.idle = idle.getOrDefault(id, now);
            forecast.bodies.put(id, body);
        }
        for (Rolling r : rolling) {
            Body body = forecast.bodies.get(r.train);
            if (body == null || r.legs.isEmpty() || !journal.moving(r.train)) continue;
            forecast.set(body, r.legs, r.moved);
        }

        for (Body body : forecast.bodies.values()) {
            if (body.path == null && journal.moving(body.id)) {
                List<Leg> l = journal.legsHeld(body.id);
                if (!l.isEmpty()) {
                    forecast.set(body, l, now);
                    continue;
                }

                for (Leg leg : forecast.net.legs) {
                    if (body.path == null && leg.to() == forecast.net.berthIdx(journal.at(body.id))) {
                        forecast.set(body, List.of(leg), now - 1000000);
                    }
                }
                if (body.path == null) journal.broken(body.id, "?");
            }
        }
        for (Line l : lines) {
            Body body = forecast.bodies.get(l.train);
            if (body == null || l.places.isEmpty() || l.stop >= l.places.size()) continue;
            body.line = l;
            body.stop = l.stop;
            body.left = l.left;
            body.next = l.next;
            if (l.stood >= 0) body.base = body.stand = now - l.stood;
            body.did = l.did;
            body.front = l.front;
            if (l.front > 1) {
                int e = body.path == null ? -1 : body.path.legs.get(0).fromEnd();
                body.front = e < 0 ? -1 : l.front == 2 ? e : 1 - e;
            }
            for (Hook hook : l.hooks) {
                if (hook.open >= 0) forecast.open.put(hook.wagons, hook.open);
            }
            forecast.trip(body, true);
        }
        forecast.play(now + horizon);
        forecast.bars.sort(Comparator.comparing(Bar::train).thenComparingLong(Bar::start));
        forecast.arrivals.sort(Comparator.comparingLong(Arrival::at));
        return new Result(now, now + horizon, forecast.bars, forecast.arrivals);
    }

    private void set(Body body, List<Leg> legs, double moved) {
        body.path = new Path(net, body.id, body.length, body.motion, times, legs);
        body.mark = 0;
        body.marks = new ArrayList<>();
        for (int i = 0; i < legs.size(); i++) body.marks.addAll(body.path.marks(i));
        body.t0 = moved;

        double total = body.path.time(body.path.total());
        if (now - body.t0 > total - 20) body.t0 = now - total + 20;
        while (body.mark < body.marks.size() && body.due() <= now) drop(body);
    }

    private void drop(Body body) {
        Path.Mark m = body.marks.get(body.mark++);
        j.passed(body.id, m.berth(), m.idx());
    }

    private void trip(Body body, boolean first) {
        Line l = body.line;
        List<Dispatcher.Stop> stops = new ArrayList<>();
        for (int i = body.stop; i < l.places.size(); i++) {
            int n = i;
            stops.add(new Dispatcher.Stop(l.places.get(i), new Dispatcher.Work() {

                public boolean step(String id, long t) {
                    return work(body, n, t);
                }

                public boolean busy() {
                    return l.busy || body.hook(n) != null;
                }

                public boolean pulls(String id) {
                    return l.pulls.contains(n);
                }

                public boolean canStart() {
                    Hook h = body.stop == n ? body.hook(n) : null;
                    return h == null || !h.take || j.wagons(h.wagons) >= 0;
                }

                public Set<Integer> berths(String id) {
                    Hook h = body.stop == n ? body.hook(n) : null;

                    if (h == null || !h.take) {
                        return body.stop == n && body.did > 0 ? Set.of(net.berthIdx(j.at(id))) : null;
                    }
                    return j.doors(id, h.wagons, open.getOrDefault(h.wagons, 0));
                }
            }));
        }
        var trip = new Dispatcher.Trip(body.id, j.owner(body.id), l.priority, body.id, stops,
                body.left > 1 ? l.places.get(0) : null);
        Dispatcher dispatcher = depots.computeIfAbsent(j.owner(body.id), o -> new Dispatcher(o, j));
        dispatcher.addTrain(body.id);
        if (first) {
            dispatcher.adopt(body.id, trip);
        } else {
            dispatcher.addTrip(trip, 0);
        }
    }

    private boolean work(Body body, int n, long t) {
        Line l = body.line;
        Hook h = body.hook(n);
        if (h != null && h.take && !couple(body, h, t)) return false;
        if (body.stand < 0) body.base = body.stand = t;
        long until = l.hold ? Long.MAX_VALUE : body.base + l.dwell.get(n);
        if (n == 0 && l.every > 0) until = Math.max(until, body.next);
        body.wake = until;
        if (t < until) return false;
        if (n == 0 && l.every > 0) body.next = following(body.next, l.every, t);
        while ((h = body.hook(n)) != null && !h.take) uncouple(body, h);
        body.did = 0;
        stood(body, n, t);
        if (n + 1 < l.places.size()) {
            body.stop = n + 1;
            return true;
        }
        if (--body.left <= 0) {
            body.line = null;
            return true;
        }
        body.stop = 0;
        trip(body, false);
        return true;
    }

    private boolean couple(Body body, Hook hook, long t) {
        int w = j.wagons(hook.wagons);
        if (body.path != null || w < 0) return false;
        if (net.berthIdx(j.at(body.id)) != w) {
            Journal.Permit permit = j.join(body.id, hook.wagons, open.getOrDefault(hook.wagons, 0));
            body.wake = permit == null ? t + 20 : Long.MAX_VALUE;
            if (permit != null) go(body, permit.leg());
            return false;
        }
        if (body.stand < 0) body.stand = t;
        if (body.couple < 0) body.couple = t + COUPLE;
        body.wake = body.couple;
        if (t < body.couple) return false;
        body.couple = -1;
        body.base = t;
        j.joined(body.id, hook.wagons, hook.length);
        body.length = hook.length;
        body.did++;
        return true;
    }

    private void uncouple(Body body, Hook hook) {
        body.did++;

        int front = body.front < 0 ? 1 - j.end(body.id) : body.front;
        if (j.wagons(hook.wagons) >= 0 || j.standing(body.id)) return;
        j.leave(body.id, hook.wagons, hook.length, 1 - front);
        open.put(hook.wagons, front);
        body.length = hook.length;
    }

    public static long following(long next, long every, long now) {
        next += every;
        return next > now ? next : now + every - Math.floorMod(now - next, every);
    }

    private void stood(Body body, int n, long t) {
        String place = body.line.places.get(n);
        bars.add(new Bar(body.id, Kind.STAND, place, place, Math.max(from, body.stand), t, Journal.Why.NONE, null, 0));
        arrivals.add(new Arrival(body.id, n, place, body.stand, t));
        body.stand = -1;
        body.idle = t;
        body.wake = Long.MAX_VALUE;
    }

    private void play(long end) {
        boolean busy = true;
        while (now <= end) {
            for (Body body : bodies.values()) {
                while (body.path != null && body.due() <= now) {
                    busy = true;
                    if (body.mark < body.marks.size()) {
                        drop(body);
                    } else {
                        ran(body, now);
                        if (body.front >= 0) {
                            for (Leg l : body.path.legs) {
                                body.front = body.front == l.fromEnd() != l.pull() ? 1 - l.toEnd() : l.toEnd();
                            }
                        }
                        body.path = null;
                        body.idle = now;
                        depots.computeIfAbsent(j.owner(body.id), o -> new Dispatcher(o, j)).arrived(body.id, now);
                    }
                }
            }
            for (Body body : bodies.values()) busy |= body.wake <= now;
            for (Dispatcher dispatcher : depots.values()) dispatcher.tick(now);
            for (Journal.Permit permit : j.tick(now)) {
                busy = true;
                go(bodies.get(permit.train()), permit.leg());
            }
            for (Body body : bodies.values()) {
                if (body.path == null) {
                    var r = j.reason(body.id);
                    if (r.why() != Journal.Why.NONE && r.why() != Journal.Why.WORKING) body.why = r;
                }
            }

            double then = now + (busy ? step : 200);
            if (!busy) {
                for (Body body : bodies.values()) {
                    then = Math.min(then, Math.min(Math.ceil(body.due()), body.wake));
                }
            }
            busy = false;
            now = Math.max(now + step, (long) then);
        }
        for (Body body : bodies.values()) {
            if (body.path != null) {
                ran(body, end);
            } else if (body.stand >= 0 && body.line != null) {
                String p = body.line.places.get(body.stop);
                bars.add(new Bar(body.id, Kind.STAND, p, p, Math.max(from, body.stand), end, Journal.Why.NONE, null,
                        0));
                arrivals.add(new Arrival(body.id, body.stop, p, body.stand, Long.MAX_VALUE));
            } else {
                waited(body, end, net.berthIdx(j.at(body.id)));
            }
        }
    }

    private void go(Body body, Leg leg) {
        if (body.path == null) {
            waited(body, now, leg.from());
            boolean cold = now - body.idle > COLD;
            set(body, List.of(leg), now + times.start(body.id, cold));
            body.idle = Long.MAX_VALUE;
            return;
        }
        double x = body.path.where(now - body.t0);
        boolean yet = now < body.t0;
        int at = body.path.legs.size();
        body.path.add(leg);
        body.marks.addAll(body.path.marks(at));
        if (!yet) body.t0 = now - body.path.time(x);
    }

    private void waited(Body body, long t, int berth) {
        long since = Math.max(from, body.idle);
        String at = net.berths.get(berth).place();
        if (t > since && body.idle != Long.MAX_VALUE) {
            boolean free = body.line == null;
            bars.add(new Bar(body.id, free ? Kind.FREE : Kind.WAIT, at, at, since, t, free ? Journal.Why.NONE
                    : body.why.why(), free ? null : body.why.other(), 0));
        }
        body.why = new Journal.Reason(Journal.Why.NONE, null);
    }

    private void ran(Body body, long t) {
        double a = body.t0;
        for (int i = 0; i < body.path.legs.size(); i++) {
            double z = i + 1 == body.path.legs.size() && t < Math.ceil(body.t0 + body.path.time(body.path.total())) ? t
                    : body.t0 + body.path.time(body.path.ends.get(i));
            Leg leg = body.path.legs.get(i);
            if (z > from && a <= t) {
                bars.add(new Bar(body.id, Kind.RUN, net.berths.get(leg.from()).place(),
                        net.berths.get(leg.to()).place(), Math.max(from, Math.round(a)), Math.round(Math.min(z, t)),
                        Journal.Why.NONE, null, leg.length()));
            }
            a = z;
        }
    }
}
