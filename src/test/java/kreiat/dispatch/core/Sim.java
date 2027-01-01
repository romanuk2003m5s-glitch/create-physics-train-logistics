package kreiat.dispatch.core;

import java.util.*;

final class Sim {
    static final boolean LOG = Boolean.getBoolean("log");

    static final class Body {
        ArrayDeque<Object[]> todo = new ArrayDeque<>();
        int berth;
        long next;
    }

    final Net net;
    Journal j;
    final List<Dispatcher> ds = new ArrayList<>();
    final Random rnd;
    final Map<String, Body> body = new LinkedHashMap<>();
    final Set<String> halted = new HashSet<>();
    final List<Map<String, Integer>> onRes = new ArrayList<>();
    final List<Set<String>> onBerth = new ArrayList<>();
    final List<Journal.Permit> extra = new ArrayList<>();
    String hitcher = "";

    private boolean mine(String who, String id) {
        return who.equals(id) || who.equals("ваг") && id.equals(hitcher);
    }

    long now, moves, yields, worst, spent;
    int maxSame;
    long breakEvery;
    String sick;

    Sim(Net n, long seed) {
        net = n;
        j = new Journal(n);
        rnd = new Random(seed);
        for (var r : n.resources) onRes.add(new HashMap<>());
        for (var b : n.berths) onBerth.add(new HashSet<>());
    }

    Dispatcher depot(String o) {
        var d = new Dispatcher(o, j);
        ds.add(d);
        return d;
    }

    void train(String id, Dispatcher dispatcher, double len, String berth, int end) {
        j.addTrain(id, dispatcher.owner, len, berth, end);
        dispatcher.addTrain(id);
        put(id, berth);
    }

    void put(String id, String berth) {
        Body b = new Body();
        b.berth = net.berthIdx(berth);
        body.put(id, b);
        onBerth.get(b.berth).add(id);
    }

    void step() {
        now += 10;
        if (breakEvery > 0 && now % breakEvery == 0) {
            if (sick != null) {
                halted.remove(sick);
                j.broken(sick, null);
                sick = null;
            } else {
                sick = new ArrayList<>(body.keySet()).get(rnd.nextInt(body.size()));
                halted.add(sick);
                j.broken(sick, "зламався");
            }
        }
        for (var d : ds) d.tick(now);
        long t0 = System.nanoTime();
        var ps = new ArrayList<>(extra);
        extra.clear();
        ps.addAll(j.tick(now));
        long dt = System.nanoTime() - t0;
        spent += dt;
        worst = Math.max(worst, dt);
        for (var p : ps) {
            moves++;
            if (p.yield()) yields++;
            if (LOG) {
                System.out.println(now + " " + p.train() + " " + net.berths.get(p.leg().from()).name() + " -> "
                        + net.berths.get(p.leg().to()).name() + (p.yield() ? " (відсунути)" : ""));
            }
            Body b = body.get(p.train());
            Tests.ok(p.leg().from() == (b.todo.isEmpty() ? b.berth : ((Net.Leg) b.todo.peekLast()[0]).to()),
                    "хід не звідти");
            if (b.todo.isEmpty()) b.next = now + 10 + rnd.nextInt(60);
            b.todo.add(new Object[] {p.leg(), 0});
        }
        for (var e : body.entrySet()) {
            Body b = e.getValue();
            if (!b.todo.isEmpty() && b.next <= now && !halted.contains(e.getKey())) advance(e.getKey(), b);
        }
    }

    private void advance(String id, Body body) {
        Object[] cur = body.todo.peek();
        Net.Leg leg = (Net.Leg) cur[0];
        int i = (int) cur[1];
        int n = leg.uses().size();
        body.next = now + 10 + (long) (leg.length() / (n + 1) * (0.5 + rnd.nextDouble()));
        if (i < n) {
            enter(id, leg.uses().get(i));
            if (i == 1) leaveBerth(id, leg.from());
        } else {
            Tests.ok(onBerth.get(leg.to()).stream().allMatch(x -> mine(x, id)),
                    "двоє на " + net.berths.get(leg.to()).name() + ": " + id + onBerth.get(leg.to()));
            Tests.ok(j.distance(id, Set.of(leg.to())) == 0 || !body.todo.isEmpty(), "");
            onBerth.get(leg.to()).add(id);
        }
        if (i >= 1) {
            var u = leg.uses().get(i - 1);
            if (u.berth()) {
                leaveBerth(id, u.res());
            } else {
                leave(id, u.res());
            }
        }
        if (i == n) {
            leaveBerth(id, leg.from());
            body.todo.poll();
            body.berth = leg.to();
            if (body.todo.isEmpty()) {
                for (var d : ds) {
                    if (d.owner.equals(j.owner(id))) d.arrived(id, now);
                }
            }
        } else {
            cur[1] = i + 1;
        }
    }

    private void enter(String id, Net.Use use) {
        if (use.berth()) {
            Tests.ok(onBerth.get(use.res()).stream().allMatch(x -> mine(x, id)),
                    "проїзд крізь зайняту " + net.berths.get(use.res()).name() + ": " + id + onBerth.get(use.res()));
            onBerth.get(use.res()).add(id);
            return;
        }
        var m = onRes.get(use.res());
        for (var e : m.entrySet()) {
            Tests.ok(e.getKey().equals(id) || use.dir() != 0 && e.getValue() == use.dir(),
                    "зіткнення на " + net.resources.get(use.res()).name() + ": " + id + " і " + e.getKey());
        }
        m.put(id, use.dir());
        maxSame = Math.max(maxSame, m.size());
    }

    private void leave(String id, int r) {
        onRes.get(r).remove(id);
        j.passed(id, false, r);
    }

    private void leaveBerth(String id, int b) {
        if (onBerth.get(b).remove(id)) j.passed(id, true, b);
    }

    int done() {
        int s = 0;
        for (var d : ds) s += d.finished().size();
        return s;
    }

    String state() {
        var b = new StringBuilder("t=" + now);
        for (var id : body.keySet()) {
            b.append("\n  ")
                    .append(id)
                    .append(" ")
                    .append(j.at(id))
                    .append(j.moving(id) ? " їде " : " ")
                    .append(j.reason(id));
        }
        return b.toString();
    }
}
