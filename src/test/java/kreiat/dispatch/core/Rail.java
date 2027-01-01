package kreiat.dispatch.core;

import java.util.*;
import kreiat.dispatch.core.Net.Leg;

final class Rail {

    static final class Body {
        String id;
        double len;
        Motion m;
        Path path;
        int leg, mark;
        List<Path.Mark> marks = new ArrayList<>();
        double x, v, jitter = 1;
        long wait, idle, moved = -1;
        List<Leg> legs = new ArrayList<>();
        List<String> places;
        int stop;
        long stood = -1, every, next;
        int trips;
        double[] promise;
        long promisedAt;
    }

    final Net net;
    final Journal j;
    final Dispatcher d;
    final Random rnd;
    final Map<String, Body> body = new LinkedHashMap<>();
    final Times times = new Times();
    final Map<String, Motion> motion = new HashMap<>();
    final Clock clock;
    final double[] hidden;
    final List<double[]> errors = new ArrayList<>();
    long now, spent, worst;
    int runs;
    double noise = 0.03;
    int horizon = 72000;

    Rail(Net n, long seed) {
        net = n;
        j = new Journal(n);
        d = new Dispatcher("Рута", j);
        rnd = new Random(seed);
        clock = new Clock(n, times, motion);
        hidden = new double[n.legs.size()];
        for (int i = 0; i < hidden.length; i++) hidden[i] = 0.6 + 0.4 * rnd.nextDouble();
    }

    void train(String id, double len, Motion real, String berth, int end, String... places) {
        Body b = new Body();
        b.id = id;
        b.len = len;
        b.m = real;
        b.places = List.of(places);
        j.addTrain(id, "Рута", len, berth, end);
        d.addTrain(id);
        body.put(id, b);
        trip(b);
    }

    void trip(Body body) {
        if (body.places.isEmpty()) return;
        List<Dispatcher.Stop> s = new ArrayList<>();
        for (int i = body.stop; i < body.places.size(); i++) {
            int n = i;
            s.add(new Dispatcher.Stop(body.places.get(i), (t, now) -> work(body, n)));
        }
        d.addTrip(new Dispatcher.Trip(body.id + body.trips, "Рута", 0, body.id, s), 0);
    }

    boolean work(Body body, int n) {
        if (body.stood < 0) {
            body.stood = now;
            if (body.promise != null) {
                double real = now - body.promisedAt;
                errors.add(new double[] {body.trips, Math.abs(body.promise[0] - real) / real, real, body.promise[0]});
                body.promise = null;
            }
        }
        if (now - body.stood < 100 || n == 0 && body.every > 0 && now < body.next) return false;
        if (n == 0 && body.every > 0) body.next = Forecast.following(body.next, body.every, now);
        body.stood = -1;
        body.idle = now;
        body.promisedAt = now;
        body.promise = new double[] {-1};
        if (n + 1 < body.places.size()) {
            body.stop = n + 1;
            return true;
        }
        body.stop = 0;
        body.trips++;
        trip(body);
        return true;
    }

    Forecast.Result look() {
        List<Forecast.Line> lines = new ArrayList<>();
        List<Forecast.Rolling> r = new ArrayList<>();
        Map<String, Long> idle = new HashMap<>();
        for (Body b : body.values()) {
            lines.add(new Forecast.Line(b.id, b.places, b.stop, b.stood < 0 ? -1
                    : now - b.stood, Collections.nCopies(b.places.size(), 100L), false, 1000, b.every, b.next, 0));
            if (b.path != null) {
                r.add(new Forecast.Rolling(b.id, List.copyOf(b.legs), b.moved < 0 ? now + b.wait : b.moved));
            } else {
                idle.put(b.id, b.idle);
            }
        }
        for (Body b : body.values()) {
            if (b.path != null) {
                var h = j.legsHeld(b.id);
                Leg leg = b.legs.get(b.legs.size() - 1);
                if (h.isEmpty() ? j.at(b.id) == null
                        : h.get(h.size() - 1).to() != leg.to() || h.get(h.size() - 1).length() > leg.length()) {
                    throw new AssertionError("ходи за журналом " + h + " замість " + b.legs);
                }
            }
        }
        long t = System.nanoTime();
        var f = Forecast.run(j.copy(), times.copy(), motion, lines, r, idle, 5, now, horizon);
        long dt = System.nanoTime() - t;
        spent += dt;
        worst = Math.max(worst, dt);
        runs++;
        return f;
    }

    void step() {
        now++;
        for (Body b : body.values()) {
            if (b.path != null) roll(b);
        }
        if (now % 5 != 0) return;
        d.tick(now);
        for (var p : j.tick(now)) {
            Body b = body.get(p.train());
            if (b.path == null) {
                b.path = new Path(net, b.id, b.len, b.m, times, List.of());
                b.legs.clear();
                b.marks.clear();
                b.x = b.v = 0;
                b.leg = b.mark = 0;
                boolean cold = now - b.idle > 600;
                b.wait = (cold ? 150 : 30) + rnd.nextInt(10);
                b.jitter = 1 - noise + 2 * noise * rnd.nextDouble();
                b.moved = -1;
                clock.granted(b.id, b.len, p.leg(), cold, now);
            } else {
                clock.extended(b.id, p.leg());
            }
            b.path.add(p.leg());
            b.legs.add(p.leg());
            b.marks.addAll(b.path.marks(b.path.legs.size() - 1));
        }
        for (Body b : body.values()) {
            if (b.promise != null && b.promise[0] < 0) {
                var a = look().next(b.id);
                if (a == null) {
                    b.promise = null;
                } else {
                    b.promise[0] = a.at() - b.promisedAt;
                }
            }
        }
    }

    private void roll(Body body) {
        if (body.wait > 0) {
            body.wait--;
            return;
        }
        if (body.moved < 0) {
            body.moved = now;
            clock.moving(body.id, now);
        }
        double total = body.path.total();
        int l = 0;
        while (l + 1 < body.legs.size() && body.x > body.path.ends.get(l)) l++;
        double top = body.m.top() * hidden[body.legs.get(l).idx()] * body.jitter;
        body.v = Math.min(Math.min(body.v + body.m.accel(), Math.max(top, body.v - body.m.brake())),
                Math.sqrt(2 * body.m.brake() * Math.max(0, total - body.x)) + 0.01);
        body.x += body.v;
        while (body.mark < body.marks.size() && body.marks.get(body.mark).x() <= body.x) {
            var m = body.marks.get(body.mark++);
            j.passed(body.id, m.berth(), m.idx());
            if (m.berth() && m.idx() != body.legs.get(0).from()
                    && body.legs.stream().anyMatch(q -> q.from() == m.idx())) {
                clock.passed(body.id, now);
            }
        }
        if (body.x >= total - 0.05) {
            clock.arrived(body.id, now);
            body.path = null;
            body.idle = now;
            d.arrived(body.id, now);
        }
    }
}
