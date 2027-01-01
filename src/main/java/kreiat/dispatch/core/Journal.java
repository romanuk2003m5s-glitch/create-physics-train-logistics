package kreiat.dispatch.core;

import java.util.*;
import java.util.function.IntToDoubleFunction;
import java.util.function.IntUnaryOperator;
import kreiat.dispatch.core.Net.Leg;
import kreiat.dispatch.core.Net.Use;
import kreiat.dispatch.core.Planner.Move;
import kreiat.dispatch.core.Planner.Task;

/**
 * The shared track journal: one per world.
 */
public final class Journal {
    public static final int EMERGENCY = 3, FUEL = 2, URGENT = 1, NORMAL = 0;

    public enum Why {
        NONE, NOT_CHECKED, TRACK_BUSY, ONCOMING, WOULD_JAM, OTHERS_TURN, EMERGENCY, NO_WAY, NO_TRACK, BROKEN, WORKING,
                SHUNTS
    }

    public record Reason(Why why, String other) {}
    public record Permit(String train, Leg leg, boolean yield) {}
    record Item(boolean berth, int idx, int dir) {}

    static final class Train {
        final int n;
        final String id;
        final String owner;
        double length;
        final boolean turns;
        final ArrayDeque<Item> held = new ArrayDeque<>();
        int pos;
        boolean[] goal;
        boolean active;
        int priority;
        long since, activeSince;
        boolean ready = true, checked = true;
        String broken;
        Reason reason = new Reason(Why.NONE, null);
        final Set<Integer> failed = new HashSet<>();
        long failedAt = -1;
        boolean heavy, first;
        double[] cost;
        double turn;
        Set<Integer> then;
        long keepUntil;
        List<Leg> kept = List.of();
        String heading;
        Planner.Routes ahead;
        long aheadAt;
        boolean soft;
        int shut = -1;
        long retryAt;
        int limit;

        Train(int n, String id, String owner, double length, boolean turns) {
            this.turns = turns;
            this.n = n;
            this.id = id;
            this.owner = owner;
            this.length = length;
        }

        int body = -1;
        boolean pulls;
        boolean pulled;
        boolean[] sweeps;
        boolean rolling;

        boolean moving() {
            return rolling;
        }

        boolean one, mild, shunt;
        double[] rear, rest;

        int at() {
            return pos >> 2;
        }

        int state() {
            return one ? pos : pos & ~2;
        }

        void enter(int end) {
            pos = Net.pos(pos >> 2, end, Net.front(pos) == end);
        }

        boolean atGoal() {
            return goal != null && goal[state()];
        }
    }

    public long starveTicks = 12000;
    public long keepTicks = 200;
    public long agingTicks = 6000;
    public int searchLimit = 3000, quickLimit = 120, searchesPerTick = 3;
    public final Net net;
    private final List<Train> trains = new ArrayList<>();
    private final Map<String, Train> byId = new LinkedHashMap<>();
    private final Map<Integer, String[]> parked = new TreeMap<>();
    private final boolean[] closed;
    private final Map<Integer, Integer> over = new HashMap<>();

    private boolean closed(Use use, Leg leg) {
        return closed[use.res()] && over.getOrDefault(use.res(), -1) != leg.to();
    }

    private boolean[] litter;
    private final int[] lastDir, streak;
    private final Map<String, Long> served = new TreeMap<>();
    private List<Move> plan = new ArrayList<>();
    private boolean replan;
    private final Map<String, String> guests = new TreeMap<>();
    private Planner.Routes[] routes;
    private long version, now;
    private long rails;

    public Journal(Net net) {
        this.net = net;
        closed = new boolean[net.resources.size()];
        lastDir = new int[closed.length];
        streak = new int[closed.length];
    }

    public void addTrain(String id, String owner, double length, String berth, int enteredEnd) {
        addTrain(id, owner, length, true, berth, enteredEnd);
    }

    public void addTrain(String id, String owner, double length, boolean turns, String berth, int enteredEnd) {
        int b = net.berthIdx(berth);
        room(id);
        String who = occupant(b, null);
        if (who != null) throw new IllegalStateException(berth + " is taken: " + who);
        if (length > net.berths.get(b).length()) {
            throw new IllegalArgumentException(id + " does not fit at " + berth);
        }
        Train train = new Train(trains.size(), id, owner, length, turns);
        train.pos = Net.pos(b, enteredEnd, false);
        train.held.add(new Item(true, b, 0));
        weigh(train);
        trains.add(train);
        byId.put(id, train);
        changed();
    }

    public void front(String train, int front) {
        front(train, front, false);
    }

    public void front(String train, int front, boolean mild) {
        Train t = train(train);
        t.mild = mild;
        t.pos = Net.pos(t.at(), t.pos & 1, front >= 0 && front == (t.pos & 1));
        one(t, front >= 0);
    }

    public void shunt(String train) {
        Train t = train(train);
        t.shunt = t.mild = true;
        weigh(t);
    }

    public void pulls(String train, boolean on) {
        Train t = train(train);
        if (t.pulls == on) return;
        t.pulls = on;
        t.failed.clear();
        t.ahead = null;
        routes = null;
        version++;
    }

    private double brief(Leg leg, double length) {
        return Math.max(Math.min(leg.length(), length), leg.length() - spare(leg.to(), length));
    }

    private double spare(int berth, double length) {
        return Math.max(0, net.berths.get(berth).length() - length);
    }

    private double[] spare(double length) {
        double[] r = new double[net.berths.size()];
        for (int i = 0; i < r.length; i++) r[i] = spare(i, length);
        return r;
    }

    public int front(String train) {
        Train t = train(train);
        return t.one ? Net.front(t.pos) : -1;
    }

    public void back(String train, boolean back, boolean mild) {
        Train t = train(train);
        t.mild = mild;
        t.pos = Net.pos(t.at(), t.pos & 1, back);
        one(t, true);
    }

    private void one(Train train, boolean one) {
        train.one = one;

        if (!one && train.goal != null) train.goal = aim(set(train.goal), null);
        weigh(train);
        changed();
    }

    public boolean back(String train) {
        Train t = train(train);
        return t.one && (t.pos & 2) != 0;
    }

    public int swap(String train, Set<Integer> berths, IntToDoubleFunction around, double least) {
        return swap(train, berths, around, least, 0);
    }

    public int swap(String train, Set<Integer> berths, IntToDoubleFunction around, double least, double worse) {
        Train t = train(train);
        if (!t.one || t.moving()) return -1;
        Task k = task(false);
        k.goal[t.n] = aim(berths, null);
        k.cache = null;
        double[] rest = Planner.distances(k, t.n), way = Planner.reach(k, t.n);
        double best = rest[t.state()] - least;
        int r = -1;
        for (int p = 0; p < way.length; p++) {
            if (way[p] != Planner.INF && net.berths.get(p >> 2).length() >= t.length) {
                int f = Net.front(p);
                double v = way[p] + rest[Net.pos(p >> 2, f, false)];
                if (v < best) v += around.applyAsDouble((p >> 2) * 2 + f);
                if (v < best) {
                    best = v;
                    r = p >> 2;
                }
            }
        }
        if (r < 0 || worse <= 0) return r;
        k.rear = k.rear.clone();
        k.rear[t.n] = new double[net.legs.size()];
        Arrays.fill(k.rear[t.n], 1e9);
        k.cache = null;
        return Planner.distances(k, t.n)[t.state()] < best + worse ? -1 : r;
    }

    public void resize(String train, double length) {
        Train t = train(train);
        t.length = length;
        weigh(t);
        version++;
    }

    public double[] ways(int from, int end, double length) {
        return ways(from, end, length, false);
    }

    public double[] ways(int from, int end, double length, boolean mild) {
        return ways(from, end, length, mild, true);
    }

    public double[] ways(int from, int end, double length, boolean mild, boolean stays) {
        double[] r = new double[2 * net.berths.size()];
        Arrays.fill(r, Planner.INF);
        for (Leg leg : net.out.get(from)) {
            if (leg.fromEnd() == end) {
                Task task = alone(Net.pos(leg.to(), leg.toEnd(), leg.pull()), length, from, mild);
                if (!stays) task.blockedBerth[from] = parked.containsKey(from);
                task.rear = new double[][] {new double[net.legs.size()]};
                for (Leg x : net.legs) {
                    task.rear[0][x.idx()] = mild ? 300 + brief(x, length) : net.blind(x.to()) ? 300 + x.length()
                            : Planner.REAR + 10 * (x.length() + x.slow());
                }
                if (!task.usable(0, leg)) continue;
                double[] d = Planner.reach(task, 0);
                for (int p = 0; p < d.length; p++) {
                    if (d[p] != Planner.INF) {
                        int q = (p >> 2) * 2 + Net.front(p);
                        r[q] = Math.min(r[q], d[p] + task.cost[0][leg.idx()]);
                    }
                }
            }
        }
        return r;
    }

    public double round(int from, int fromEnd, double length, int to, int toEnd) {
        return round(from, fromEnd, length, to, toEnd, false);
    }

    public double round(int from, int fromEnd, double length, int to, int toEnd, boolean mild) {
        double best = Planner.INF;
        Task free = alone(0, length, from, mild), task = alone(0, length, from, mild);
        free.blockedBerth[to] = false;
        task.blockedBerth[to] = true;
        for (Leg leg : net.out.get(from)) {
            if (leg.fromEnd() == fromEnd) {
                if (leg.to() == to) {
                    if (leg.toEnd() == toEnd && free.usable(0, leg)) {
                        best = Math.min(best, task.cost[0][leg.idx()]);
                    }
                    continue;
                }
                if (!task.usable(0, leg)) continue;
                task.pos[0] = Net.pos(leg.to(), leg.toEnd(), leg.pull());
                double[] d = Planner.reach(task, 0);
                for (Leg e : net.legs) {
                    if (e.to() == to && e.toEnd() == toEnd && e.from() != from && free.usable(0, e)) {
                        for (int s = 0; s < 4; s++) {
                            if (d[e.from() * 4 + s] != Planner.INF && net.canLeave(e.from() * 4 + s, e, true)) {
                                best = Math.min(best, task.cost[0][leg.idx()] + d[e.from() * 4 + s] + (mild
                                        ? task.step(0, e.from() * 4 + s, e) : task.cost[0][e.idx()]));
                            }
                        }
                    }
                }
            }
        }
        return best;
    }

    private Task alone(int pos, double length, int blocked, boolean mild) {
        double[] cost = new double[net.legs.size()];
        for (Leg leg : net.legs) {
            cost[leg.idx()] = (mild ? brief(leg, length) : leg.length()) + leg.slow() + 300;
        }
        boolean[] b = new boolean[net.berths.size()];
        for (int i : parked.keySet()) b[i] = true;
        if (blocked >= 0) b[blocked] = true;
        Task task = new Task(net, new int[] {pos}, new double[] {length}, new boolean[1], new boolean[1][], b,
                closed.clone(), new boolean[] {true}, new double[][] {cost}, new double[] {600});
        task.litter = litter;
        if (mild) {
            task.rest = new double[][] {spare(length)};
            task.pulls = new boolean[] {true};
        }
        return task;
    }

    public void heavy(String train, boolean heavy) {
        train(train).heavy = heavy;
    }

    private void weigh(Train t) {
        t.ahead = null;
        boolean fast = t.priority >= EMERGENCY, heavy = t.heavy && !fast;
        double hop = fast ? 100 : 300, bend = fast ? 0 : heavy ? 400 : 100, crowd = fast ? 0 : heavy ? 800 : 200;
        t.turn = fast ? 400 : heavy ? 2000 : 600;
        t.cost = new double[net.legs.size()];
        for (Leg l : net.legs) {
            t.cost[l.idx()] = (t.shunt ? brief(l, t.length) : l.length()) + l.slow() + hop + bend * l.bends();

            for (Use use : l.uses()) {
                if (use.berth()) t.cost[l.idx()] += hop + 200;
            }
        }
        t.rest = t.shunt ? spare(t.length) : null;
        t.rear = null;
        if (t.one) {
            t.rear = new double[net.legs.size()];
            for (Leg l : net.legs) {
                t.rear[l.idx()] = t.shunt ? 300 + brief(l, t.length) : fast || t.mild ? 300 + l.length()
                        : Planner.REAR + 10 * (l.length() + l.slow());
            }
        }
        if (crowd == 0 || t.goal == null) return;
        for (Train o : trains) {
            if (o != t) {
                boolean[] b = new boolean[net.berths.size()], r = new boolean[net.resources.size()];
                b[o.at()] = true;
                for (Item item : o.held) (item.berth ? b : r)[item.idx] = true;
                for (Move move : plan) {
                    if (move.train() == o.n) {
                        b[move.leg().to()] = true;
                        for (Use use : move.leg().uses()) (use.berth() ? b : r)[use.res()] = true;
                    }
                }
                for (Leg l : net.legs) {
                    boolean meets = b[l.to()];
                    for (Use use : l.uses()) meets |= (use.berth() ? b : r)[use.res()];
                    if (meets) t.cost[l.idx()] += crowd;
                }
            }
        }
    }

    private void room(String id) {
        if (byId.containsKey(id)) throw new IllegalArgumentException("train already exists: " + id);
        if (trains.size() == 64) throw new IllegalStateException("more than 64 trains");
    }

    public void addOnWay(String id, String owner, double length, boolean turns, List<Leg> legs, int passed) {
        room(id);
        List<Item> h = new ArrayList<>();
        h.add(new Item(true, legs.get(0).from(), 0));
        int at = legs.get(0).from();
        for (Leg leg : legs) {
            if (leg.from() != at) throw new IllegalArgumentException("legs are not in a row");
            for (Use use : leg.uses()) h.add(new Item(use.berth(), use.res(), use.dir()));
            h.add(new Item(true, at = leg.to(), 0));
        }

        if (length > net.berths.get(at).length()) {
            throw new IllegalArgumentException(id + " does not fit at " + net.berths.get(at).name());
        }
        h.subList(0, passed).clear();
        for (Item item : h) {
            if (item.berth) {
                String who = occupant(item.idx, null, id);
                if (who != null) {
                    throw new IllegalStateException(net.berths.get(item.idx).name() + " is taken: " + who);
                }
            } else {
                for (Train train : trains) {
                    for (Item x : seen(train, id)) {
                        if (!x.berth && x.idx == item.idx && (x.dir == 0 || x.dir != item.dir)) {
                            throw new IllegalStateException(net.resources.get(item.idx).name() + " is taken: "
                                    + train.id);
                        }
                    }
                }
            }
        }
        Train t = new Train(trains.size(), id, owner, length, turns);
        t.held.addAll(h);
        t.pos = Net.pos(at, legs.get(legs.size() - 1).toEnd(), false);
        t.pulled = legs.get(legs.size() - 1).pull();
        t.rolling = true;
        weigh(t);
        trains.add(t);
        byId.put(id, t);
        changed();
    }

    public Map<String, Long> served() {
        return new TreeMap<>(served);
    }

    public void restoreServed(Map<String, Long> s) {
        served.putAll(s);
    }

    public static final double REAR = Planner.REAR;

    public void park(String id, String owner, String berth) {
        int b = net.berthIdx(berth);
        String who = occupant(b, null);
        if (who != null) throw new IllegalStateException(berth + " is taken: " + who);
        parked.put(b, new String[] {id, owner});
        changed();
    }

    public void unpark(String berth) {
        int b = net.berthIdx(berth);
        if (parked.remove(b) == null) return;
        for (Train train : trains) {
            if (train.shut >> 1 == b) train.shut = -1;
        }
        changed();
    }

    public void leave(String train, String wagons, double length, int end) {
        Train t = train(train);
        if (t.moving()) throw new IllegalStateException(train + " is moving");
        stand(wagons, t.owner, net.berths.get(t.at()).name(), end);
        t.length = length;
    }

    public void stand(String wagons, String owner, String berth, int end) {
        int b = net.berthIdx(berth);
        if (parked.containsKey(b)) throw new IllegalStateException("track is taken: " + parked.get(b)[0]);
        for (Train train : trains) {
            if (train.at() == b) {
                if (train.moving()) {
                    train.broken = "join";
                } else {
                    train.shut = b * 2 + end;
                    train.soft = false;
                }
            }
        }
        parked.put(b, new String[] {wagons, owner});
        changed();
    }

    public int wagons(String id) {
        for (var e : parked.entrySet()) {
            if (e.getValue()[0].equals(id)) return e.getKey();
        }
        return -1;
    }

    int end(String train) {
        return train(train).pos & 1;
    }

    boolean standing(String train) {
        return parked.containsKey(train(train).at());
    }

    public Set<Integer> doors(String train, String wagons, int end) {
        Train t = train(train);
        int b = wagons(wagons);
        Set<Integer> r = new TreeSet<>();
        if (b < 0) return r;
        if (t.at() == b) {
            if (t.shut != b * 2 + end) r.add(b);
            return r;
        }
        return around(train, wagons, end);
    }

    public Set<Integer> around(String train, String wagons, int end) {
        Train t = train(train);
        int b = wagons(wagons);
        Set<Integer> r = new TreeSet<>();
        if (b >= 0) {
            for (Leg leg : net.legs) {
                if (leg.to() == b && leg.from() != b && leg.toEnd() == end && fits(t, leg)
                        && t.shut != leg.from() * 2 + leg.fromEnd()) {
                    r.add(leg.from());
                }
            }
        }
        return r;
    }

    public boolean behind(String train, String wagons, int end) {
        Train t = train(train);
        int b = wagons(wagons);
        if (b < 0 || !t.one) return false;
        if (t.at() == b) return Net.front(t.pos) == end;
        for (Leg leg : net.out.get(t.at())) {
            if (leg.to() == b && leg.toEnd() == end && fits(t, leg) && net.canLeave(t.pos, leg, t.turns)
                    && t.shut != leg.from() * 2 + leg.fromEnd() && Net.front(Net.next(t.pos, leg)) == end) {
                return true;
            }
        }
        return false;
    }

    public double hop(String train, Leg leg) {
        Train t = train(train);
        return hop(t, leg, true);
    }

    private static double hop(Train train, Leg leg, boolean push) {
        double rear = train.rear == null ? 0 : train.rear[leg.idx()];
        return train.cost[leg.idx()]
                + (leg.pull() ? train.turn + Planner.PULL + rear * (push ? leg.share() : 1 - leg.share()) : push ? rear
                    : 0);
    }

    private boolean fits(Train train, Leg leg) {
        if (net.berths.get(leg.from()).length() < train.length
                || leg.from() != train.at() && parked.containsKey(leg.from()) || littered(train, leg)) {
            return false;
        }
        if (leg.pull() && (!train.turns || train.length > leg.room() || !train.pulls)) return false;
        for (int i = 0; i < leg.uses().size(); i++) {
            Use use = leg.uses().get(i);
            if (use.berth() ? parked.containsKey(use.res())
                    || net.berths.get(use.res()).length() >= train.length && !leg.turns(i) : closed(use, leg)) {
                return false;
            }
        }
        return true;
    }

    public record Idle(String train, Set<Integer> way) {}

    public Idle idle(String train, String wagons, int end) {
        Train t = train(train);
        int b = wagons(wagons);
        if (b < 0 || t.moving() || t.goal != null || t.broken != null || replan) return null;
        Idle r = null;
        double best = Double.POSITIVE_INFINITY;
        String[] who = parked.remove(b);
        try {
            for (Leg leg : net.out.get(t.at())) {
                if (leg.to() == b && leg.toEnd() == end && fits(t, leg) && net.canLeave(t.pos, leg, t.turns)
                        && t.shut != leg.from() * 2 + leg.fromEnd()) {
                    Reason reason = obstacle(t, leg, true);
                    if (reason == null) return null;
                    double c = hop(t, leg, (Net.next(t.pos, leg) & 2) != 0);
                    if (reason.why() != Why.TRACK_BUSY || c >= best) continue;
                    for (Train o : trains) {
                        if (o.id.equals(reason.other()) && o.goal == null && !o.moving() && o.broken == null) {
                            Set<Integer> way = new TreeSet<>(List.of(b));
                            for (Use use : leg.uses()) {
                                if (use.berth()) way.add(use.res());
                            }
                            r = new Idle(o.id, way);
                            best = c;
                        }
                    }
                }
            }
        } finally {
            parked.put(b, who);
        }
        return r;
    }

    public Permit join(String train, String wagons, int end) {
        Train t = train(train);
        int b = wagons(wagons);
        if (b < 0 || t.moving() || t.goal != null || t.broken != null || replan) return null;

        List<Leg> ways = new ArrayList<>(net.out.get(t.at()));
        ways.sort(Comparator.comparingDouble(l -> (t.one && Net.front(Net.next(t.pos, l)) != end ? 1e6 : 0)
                + hop(t, l, (Net.next(t.pos, l) & 2) != 0)));
        for (Leg leg : ways) {
            if (leg.to() == b && leg.toEnd() == end && fits(t, leg) && net.canLeave(t.pos, leg, t.turns)
                    && t.shut != leg.from() * 2 + leg.fromEnd()) {
                String[] who = parked.remove(b);
                routes = null;
                try {
                    if (obstacle(t, leg, true) != null || emergencyAhead(t, leg, plan.size()) != null) {
                        continue;
                    }
                    Task k = task(true);
                    int[] p = k.pos.clone();
                    p[t.n] = k.next(t.n, p[t.n], leg);
                    k.frozen[t.n] = true;
                    List<Move> next = Planner.solve(k.with(p, k.goal), searchLimit);
                    if (next == null) continue;
                    plan = next;
                } finally {
                    parked.put(b, who);
                    routes = null;
                }
                Permit permit = grant(t, leg);
                t.broken = "join";
                changed();
                return permit;
            }
        }
        return null;
    }

    public void joined(String train, String wagons, double length) {
        Train t = train(train);
        int b = wagons(wagons);
        if (b >= 0) parked.remove(b);
        t.length = length;
        t.shut = -1;
        t.broken = null;
        changed();
    }

    private Collection<Item> seen(Train train, String viewer) {
        return past(train, viewer) ? List.copyOf(train.held).subList(0, train.body) : train.held;
    }

    private boolean past(Train train, String viewer) {
        return viewer != null && train.body >= 0 && train.body < train.held.size()
                && train.id.equals(guests.get(viewer));
    }

    public void body(String train, int n) {
        Train t = train(train);
        n = n < 0 ? -1 : Math.max(1, Math.min(n, t.held.size()));
        if (t.body == n) return;
        t.body = n;
        changed();
    }

    public void guest(String train, String host) {
        if (Objects.equals(guests.get(train), host)) return;
        if (host == null) {
            guests.remove(train);
        } else {
            guests.put(train, host);
        }
        changed();
    }

    public boolean shared(String host) {
        for (Train train : trains) {
            if (host.equals(guests.get(train.id)) && using(train.id)) return true;
        }
        return false;
    }

    public boolean using(String train) {
        Train t = train(train), h = byId.get(guests.getOrDefault(train, ""));
        if (h != null && h != t) {
            for (Item item : t.held) {
                for (Item j : h.held) {
                    if (item.berth == j.berth && item.idx == j.idx) return true;
                }
            }
        }
        return false;
    }

    public double distance(String train, Set<Integer> berths, String host) {
        String was = guests.put(train, host);
        try {
            return distance(train, berths);
        } finally {
            if (was == null) {
                guests.remove(train);
            } else {
                guests.put(train, was);
            }
        }
    }

    public boolean assist(String train, String host, List<Use> way) {
        Train t = train(train), h = train(host);
        if (replan || t.moving() || t.goal != null || t.broken != null || h.moving() && h.broken == null
                || !clear(t, h, way)) {
            return false;
        }
        for (Use use : way) {
            if (!use.berth() || t.held.stream().noneMatch(i -> i.berth && i.idx == use.res())) {
                t.held.add(new Item(use.berth(), use.res(), 0));
            }
        }
        t.rolling = true;
        t.broken = "join";
        changed();
        return true;
    }

    public void addAssist(String id, String owner, double length, boolean turns, String berth, String host,
            List<Use> way) {
        room(id);
        Train train = new Train(trains.size(), id, owner, length, turns);
        if (!clear(train, byId.get(host), way)) {
            throw new IllegalStateException("way to " + host + " is taken");
        }
        train.pos = Net.pos(net.berthIdx(berth), 0, false);
        for (Use use : way) train.held.add(new Item(use.berth(), use.res(), 0));
        train.rolling = true;
        train.broken = "join";
        weigh(train);
        trains.add(train);
        byId.put(id, train);
        changed();
    }

    public void settle(String train, String berth, double length) {
        int b = net.berthIdx(berth);
        Train t = train(train);
        for (Train o : trains) {
            if (o != t) {
                for (Item item : o.held) {
                    if (item.berth && item.idx == b) return;
                }
            }
        }
        if (parked.containsKey(b)) return;
        t.held.clear();
        t.held.add(new Item(true, b, 0));
        t.pos = Net.pos(b, 0, false);
        t.length = length;
        t.rolling = t.one = false;
        t.broken = null;
        t.body = t.shut = -1;
        weigh(t);
        changed();
    }

    private boolean clear(Train train, Train h, List<Use> way) {
        for (Use use : way) {
            if (use.berth() ? parked.containsKey(use.res()) : closed[use.res()]) return false;
            for (Train o : trains) {
                if (o != train && o != h) {
                    for (Item item : o.held) {
                        if (item.berth == use.berth() && item.idx == use.res()) return false;
                    }
                }
            }
        }
        return true;
    }

    public void beside(String id, String owner, double length, boolean turns, String berth, int enteredEnd, int end) {
        int b = net.berthIdx(berth);
        room(id);
        Train train = null;
        for (Train x : trains) {
            for (Item item : x.held) {
                if (item.berth && item.idx == b) {
                    if (train != null || x.moving() && x.at() == b) {
                        throw new IllegalStateException(berth + " is taken: " + x.id);
                    }
                    train = x;
                }
            }
        }
        if (train == null || parked.containsKey(b)) throw new IllegalStateException(berth + " is taken");
        Train t = new Train(trains.size(), id, owner, length, turns);
        t.pos = Net.pos(b, enteredEnd, false);
        t.held.add(new Item(true, b, 0));
        t.shut = b * 2 + 1 - end;
        if (!train.moving()) train.shut = b * 2 + end;

        for (Train x : train.moving() ? List.of(t) : List.of(t, train)) {
            if (x.turns) {
                x.enter(x.shut & 1);
                x.soft = true;
            } else {
                x.soft = false;
            }
        }
        weigh(t);
        trains.add(t);
        byId.put(id, t);
        changed();
    }

    private void left(Train train, int berth) {
        if (parked.containsKey(berth)) return;
        boolean open = train.shut >> 1 == berth && train.shut >= 0;
        if (open) train.shut = -1;
        for (Train o : trains) {
            if (o != train && o.shut >= 0 && o.shut >> 1 == berth) {
                o.shut = -1;
                open = true;
            }
        }
        if (open) changed();
    }

    public List<String> close(String res, boolean close) {
        return close(res, close, -1);
    }

    public List<String> close(String res, boolean close, int berth) {
        int r = net.res(res);
        if (r >= closed.length) throw new IllegalArgumentException("no such section: " + res);
        closed[r] = close;
        if (close && berth >= 0) {
            over.put(r, berth);
        } else {
            over.remove(r);
        }
        changed();
        List<String> stop = new ArrayList<>();
        if (close) {
            for (Train train : trains) {
                for (Item item : train.held) {
                    if (!item.berth && item.idx == r) {
                        stop.add(train.id);
                        break;
                    }
                }
            }
        }
        return stop;
    }

    public void litter(Set<Integer> legs) {
        boolean[] b = legs(legs);
        if (Arrays.equals(b, litter)) return;
        litter = b;
        changed();
    }

    public void sweeps(String train, Set<Integer> legs) {
        Train t = train(train);
        boolean[] b = legs(legs);
        if (Arrays.equals(b, t.sweeps)) return;
        t.sweeps = b;
        changed();
    }

    private boolean[] legs(Set<Integer> l) {
        if (l.isEmpty()) return null;
        boolean[] b = new boolean[net.legs.size()];
        for (int i : l) b[i] = true;
        return b;
    }

    public boolean opens(String train, Leg leg) {
        return task(false).usable(train(train).n, leg);
    }

    private boolean littered(Train train, Leg leg) {
        return litter != null && litter[leg.idx()] && (train.sweeps == null || !train.sweeps[leg.idx()]);
    }

    private boolean[] aim(Set<Integer> berths, IntUnaryOperator face) {
        boolean[] r = new boolean[4 * net.berths.size()];
        for (int b : berths) {
            int f = face == null ? -1 : face.applyAsInt(b);
            for (int e = 0; e < 4; e++) r[b * 4 + e] = f < 0 || Net.front(b * 4 + e) == f;
        }
        return r;
    }

    public boolean stands(String train, Set<Integer> berths, IntUnaryOperator face) {
        Train t = train(train);
        return !t.moving() && aim(berths, t.one ? face : null)[t.state()];
    }

    public void request(String train, Set<Integer> berths, int priority) {
        request(train, berths, null, null, priority);
    }

    public void request(String train, Set<Integer> berths, IntUnaryOperator face, Set<Integer> then, int priority) {
        Train t = train(train);
        if (berths.isEmpty()) throw new IllegalArgumentException("empty goal");
        if (t.goal != null) cancel(train);
        long least = Long.MAX_VALUE;
        boolean mine = false;
        for (Train o : trains) {
            if (o.goal != null) {
                least = Math.min(least, served(o.owner));
                mine |= o.owner.equals(t.owner);
            }
        }

        if (!mine && least != Long.MAX_VALUE) served.put(t.owner, Math.max(served(t.owner), least));
        t.goal = aim(berths, t.one ? face : null);
        t.priority = priority;
        t.since = now;
        t.active = false;
        t.retryAt = 0;
        t.limit = quickLimit;
        t.then = priority >= EMERGENCY ? then : null;
        t.kept = List.of();
        weigh(t);
        version++;
    }

    public void cancel(String train) {
        Train t = train(train);
        t.goal = null;
        t.then = null;
        t.kept = List.of();

        if (t.active || inTheWay(train)) replan = true;
        plan.removeIf(m -> m.train() == t.n);
        t.active = t.first = false;
        version++;
    }

    public void ready(String train, boolean ready) {
        Train t = train(train);
        if (t.ready != ready) {
            t.ready = ready;
            version++;
        }
    }

    public void broken(String train, String why) {
        Train t = train(train);
        if (!Objects.equals(t.broken, why)) {
            t.broken = why;
            changed();
        }
    }

    public void passed(String train, boolean berth, int idx) {
        Train t = train(train);
        if (!t.moving()) return;
        Item last = t.held.peekLast();
        int at = 0;
        for (Iterator<Item> it = t.held.iterator(); it.hasNext(); at++) {
            Item item = it.next();
            if (item == last) return;
            if (item.berth == berth && item.idx == idx) {
                it.remove();
                if (at < t.body) t.body = Math.max(1, t.body - 1);
                if (t.broken != null) changed();
                if (berth) left(t, idx);
                return;
            }
        }
    }

    public boolean arrived(String train) {
        return arrived(train, false);
    }

    public boolean arrived(String train, boolean wide) {
        Train t = train(train);
        while (!wide && t.held.size() > 1) {
            Item item = t.held.pollFirst();
            if (item.berth) left(t, item.idx);
        }
        t.rolling = false;
        if (t.broken != null) changed();
        if (!t.atGoal()) return false;
        t.keepUntil = now + keepTicks;
        t.goal = null;
        t.active = t.first = false;
        t.reason = new Reason(Why.NONE, null);
        return true;
    }

    public boolean holds(String train, String resource) {
        for (Item item : train(train).held) {
            if (!item.berth && net.resources.get(item.idx).name().equals(resource)) return true;
        }
        return false;
    }

    public void check(String train, String berth, int enteredEnd) {
        Train t = train(train);
        int b = net.berthIdx(berth);
        place(t, List.of(new Item(true, b, 0)), Net.pos(b, enteredEnd, false));
    }

    public void checkBetween(String train, String from, String to, boolean tailOnFrom) {
        int a = net.berthIdx(from), b = net.berthIdx(to);
        for (Leg leg : net.out.get(a)) {
            if (leg.to() == b) {
                List<Item> h = new ArrayList<>();
                if (tailOnFrom) h.add(new Item(true, a, 0));
                for (Use use : leg.uses()) h.add(new Item(use.berth(), use.res(), use.dir()));
                h.add(new Item(true, b, 0));
                place(train(train), h, Net.pos(b, leg.toEnd(), false));
                return;
            }
        }
        throw new IllegalArgumentException("no leg " + from + " - " + to);
    }

    private void place(Train train, List<Item> held, int pos) {
        for (Item item : held) {
            if (item.berth) {
                if (parked.containsKey(item.idx)) {
                    throw new IllegalStateException("track is taken: " + parked.get(item.idx)[0]);
                }

                for (Train o : trains) {
                    if (o != train && o.checked) {
                        for (Item x : o.held) {
                            if (x.berth && x.idx == item.idx) {
                                throw new IllegalStateException("track is taken: " + o.id);
                            }
                        }
                    }
                }
            }
        }
        train.held.clear();
        train.held.addAll(held);
        train.pos = pos;
        train.rolling = held.size() > 1;
        train.checked = true;
        changed();
    }

    List<Item> held(String train) {
        return List.copyOf(train(train).held);
    }

    public Reason reason(String train) {
        return train(train).reason;
    }

    public String at(String train) {
        return net.berths.get(train(train).at()).name();
    }

    public boolean moving(String train) {
        return train(train).moving();
    }

    public String owner(String train) {
        return train(train).owner;
    }

    public List<String> ids() {
        return List.copyOf(byId.keySet());
    }

    public double length(String train) {
        return train(train).length;
    }

    public boolean turns(String train) {
        return train(train).turns;
    }

    List<Leg> legsHeld(String train) {
        List<Item> h = new ArrayList<>(train(train).held);
        LinkedList<Leg> r = new LinkedList<>();

        for (int end = h.size() - 1; end > 0;) {
            Leg best = null;
            boolean whole = false;
            if (!h.get(end).berth) return List.of();
            for (Leg leg : net.legs) {
                if (leg.to() == h.get(end).idx) {
                    int n = leg.uses().size(), k = 0;
                    while (k < n && k < end && same(h.get(end - 1 - k), leg.uses().get(n - 1 - k))) k++;
                    boolean w = k == n && k < end && h.get(end - 1 - k).berth && h.get(end - 1 - k).idx == leg.from();
                    if (!w && k < end) continue;
                    if (best == null || w && !whole || w == whole && leg.length() < best.length()) {
                        best = leg;
                        whole = w;
                    }
                }
            }
            if (best == null) return List.of();
            r.addFirst(best);
            end = whole ? end - 1 - best.uses().size() : 0;
        }
        return r;
    }

    private static boolean same(Item item, Use use) {
        return item.berth == use.berth() && item.idx == use.res();
    }

    public boolean hasGoal(String train) {
        return train(train).goal != null;
    }

    public boolean inTheWay(String train) {
        Train t = train(train);
        for (Move move : plan) {
            if (move.train() == t.n) return true;
        }
        return false;
    }

    public double distance(String train, Set<Integer> berths) {
        return distance(train(train), aim(berths, null));
    }

    public double distance(String train, Set<Integer> berths, IntUnaryOperator face) {
        Train t = train(train);
        return distance(t, aim(berths, t.one ? face : null));
    }

    public String cutBy(String train, Set<Integer> berths) {
        Train t = train(train);
        if (distance(train, berths) != Planner.INF) return null;
        for (Train o : trains) {
            if (o != t && o.broken != null) {
                String was = o.broken;
                o.broken = null;
                try {
                    Task k = task(false);
                    k.cache = null;
                    k.goal[t.n] = aim(berths, null);
                    if (Planner.distances(k, t.n)[t.state()] != Planner.INF) return o.id;
                } finally {
                    o.broken = was;
                }
            }
        }
        return null;
    }

    public double without(String train, Set<Integer> to, Set<Integer> berths, Set<Integer> res) {
        Train t = train(train);
        Task k = task(false);
        k.cache = null;
        k.goal[t.n] = aim(to, null);
        for (int b : berths) k.blockedBerth[b] = false;
        for (int r : res) k.closedRes[r] = false;
        return Planner.distances(k, t.n)[t.state()];
    }

    public double past(String train, Set<Integer> to, int berth) {
        Train t = train(train);
        Task k = task(false);
        k.cache = null;
        k.goal[t.n] = aim(to, null);
        k.blockedBerth[berth] = true;
        return Planner.distances(k, t.n)[t.state()];
    }

    private double distance(Train train, boolean[] goal) {
        Task k = task(false);
        k.goal[train.n] = goal;
        return Planner.distances(k, train.n)[train.state()];
    }

    Planner.Routes routesOf(String train) {
        Train t = train(train);
        Task k = task(false);
        k.goal[t.n] = t.goal;
        k.cache = null;
        return k.routes(t.n);
    }

    public List<Leg> route(String train, List<Leg> first, List<Set<Integer>> stops) {
        Train t = train(train);
        int at = t.state();
        for (Leg leg : first) {
            at = leg.from() == at >> 2 ? Net.next(at, leg) : Net.pos(leg.to(), leg.toEnd(), leg.pull());
        }
        if (!t.one) at &= ~2;
        List<Leg> r = new ArrayList<>();
        Task k = task(false);
        k.cache = null;
        if (k.ownBerth == null) k.ownBerth = new boolean[trains.size()][];
        boolean[] was = k.ownBerth[t.n] != null ? k.ownBerth[t.n] : k.blockedBerth;
        for (Set<Integer> s : stops) {
            k.goal[t.n] = aim(s, null);
            if (k.goal[t.n] == null) continue;

            boolean[] shut = was.clone();
            for (int b : s) shut[b] = false;
            k.ownBerth[t.n] = shut;
            Planner.Routes routes = new Planner.Routes(k, t.n, null);
            if (routes.dist[at] == Planner.INF) continue;
            for (int n = 0; !k.goal[t.n][at] && routes.next[at] != null && n < 200; n++) {
                Leg leg = routes.next[at];
                r.add(leg);
                at = k.next(t.n, at, leg);
            }
        }
        return r;
    }

    public double after(Leg leg, double length, boolean turns, Set<Integer> berths) {
        return after(leg, length, turns, false, false, berths);
    }

    public double after(Leg leg, double length, boolean turns, boolean one, boolean back, Set<Integer> berths) {
        boolean[] goal = aim(berths, null);
        double[] cost = new double[net.legs.size()];
        for (Leg x : net.legs) cost[x.idx()] = x.length() + x.slow() + 300;
        int at = Net.pos(leg.to(), leg.toEnd(), one && back);
        Task task = new Task(net, new int[] {at}, new double[] {length}, new boolean[1], new boolean[][] {goal},
                new boolean[net.berths.size()], closed.clone(), new boolean[] {turns}, new double[][] {cost},
                new double[] {600});
        task.litter = litter;
        if (one) {
            task.rear = new double[][] {new double[net.legs.size()]};
            for (Leg x : net.legs) task.rear[0][x.idx()] = Planner.REAR + 10 * (x.length() + x.slow());
        }
        return Planner.distances(task, 0)[at] + (one && back ? Planner.REAR + 10 * (leg.length() + leg.slow()) : 0);
    }

    public double between(String train, Set<Integer> from, Set<Integer> to) {
        return between(train, train(train).length, from, to);
    }

    public double between(String train, double length, Set<Integer> from, Set<Integer> to) {
        Train t = train(train);
        boolean[] goal = aim(to, null);
        double[] cost = new double[net.legs.size()];
        for (Leg leg : net.legs) cost[leg.idx()] = leg.length() + leg.slow();
        Task task = new Task(net, new int[] {0}, new double[] {length}, new boolean[1], new boolean[][] {goal},
                new boolean[net.berths.size()], closed.clone(), new boolean[] {t.turns}, new double[][] {cost},
                new double[] {0});
        task.litter = litter;
        task.sweeps = new boolean[][] {t.sweeps};
        double[] d = Planner.distances(task, 0);
        double best = Planner.INF;
        for (int b : from) {
            best = Math.min(best, Math.min(d[Net.pos(b, 0, false)], d[Net.pos(b, 1, false)]));
        }
        return best;
    }

    public List<Permit> tick(long now) {
        this.now = now;
        List<Permit> out = new ArrayList<>();
        for (Train train : trains) {
            if (!train.checked) {
                train.reason = new Reason(Why.NOT_CHECKED, null);
                return out;
            }
        }
        int budget = searchesPerTick;
        if (replan) {
            rebuild();
            replan = false;
        }
        boolean strict = false;
        List<Train> order = order();

        boolean alarm = alarm();
        for (Train train : trains) {
            strict |= train.active && !train.atGoal() && now - train.activeSince > starveTicks;
        }
        boolean[] stuck = stuck();
        if (!strict) {
            for (Train train : order) {
                if (train.goal == null || train.active || stuck[train.n] || now < train.retryAt) continue;
                if (budget-- <= 0) break;
                admit(train);
            }
        }
        for (Train train : trains) keep(train);
        boolean again = true;
        while (again) {
            again = false;
            for (Train train : order) {
                if (stuck[train.n]) {
                    train.reason = new Reason(Why.BROKEN, train.broken == null ? stuckBehind(train) : null);
                    continue;
                }
                if (!train.ready) {
                    train.reason = new Reason(Why.WORKING, null);
                    continue;
                }
                if (train.active && train.atGoal()) continue;
                if (train.goal == null) train.reason = new Reason(Why.NONE, null);
                Permit permit = fromPlan(train, strict);
                if (permit == null && !strict && !alarm && train.active && !train.atGoal() && budget > 0) {
                    int[] used = {0};
                    permit = overtake(train, used);
                    budget -= used[0];
                }
                if (permit != null) {
                    out.add(permit);
                    again = true;
                }
            }
        }
        return out;
    }

    private void admit(Train t) {
        Task k = task(true);
        int[] end = k.pos.clone();
        for (Move move : plan) end[move.train()] = k.next(move.train(), end[move.train()], move.leg());
        boolean[][] only = new boolean[trains.size()][];
        only[t.n] = t.goal;
        int limit = Math.max(quickLimit, t.limit);
        List<Move> tail = Planner.solve(k.with(end, only), limit);
        List<Move> next = null;
        if (tail != null) {
            next = new ArrayList<>(plan);
            next.addAll(tail);
        }
        if (t.first && !plan.isEmpty()) {
            List<Move> p = aheadOfAll(t, k, limit);
            if (p != null) next = p;
        }
        boolean alarm = t.first || alarm();
        k.goal[t.n] = t.goal;
        if (next == null && (t.first || !alarm)) next = Planner.solve(k, limit);
        if (next != null && !alarm) {
            List<Train> line = new ArrayList<>(List.of(t));
            for (Train o : order()) {
                if (o != t && o.active && !o.atGoal()) line.add(o);
            }
            next = better(k, line, next);
        }
        if (next == null) {
            t.limit = Math.min(searchLimit, limit * 2);
            t.retryAt = now + 100;
            boolean way = distance(t, t.goal) != Planner.INF;
            t.reason = new Reason(way ? Why.NO_TRACK : Why.NO_WAY, null);
            return;
        }
        plan = next;
        t.active = true;
        t.activeSince = now;
        served.merge(t.owner, 1L, Long::sum);
        version++;
    }

    private boolean alarm() {
        for (Train train : trains) {
            if (train.first && train.active && !train.atGoal()) return true;
        }
        return false;
    }

    private List<Move> aheadOfAll(Train e, Task task, int limit) {
        List<Train> line = new ArrayList<>();
        for (Train t : order()) {
            if (t.first && (t == e || t.active) && !t.atGoal()) line.add(t);
        }
        for (Train t : order()) {
            if (!t.first && t.active && !t.atGoal()) line.add(t);
        }
        List<Move> r = new ArrayList<>();
        int[] at = task.pos.clone();
        for (Train t : line) {
            boolean[][] only = new boolean[trains.size()][];
            only[t.n] = t.goal;
            List<Move> p = Planner.solve(task.with(at, only), limit);
            if (p == null) return null;
            r.addAll(p);
            for (Move move : p) at[move.train()] = task.next(move.train(), at[move.train()], move.leg());
        }
        return r;
    }

    private void keep(Train t) {
        boolean wait = t.goal == null && now < t.keepUntil;
        if (keepTicks < 0 || t.then == null || t.broken != null || !(wait || t.first && t.active)) {
            t.kept = List.of();
            return;
        }
        if (!t.kept.isEmpty()) return;
        int pos = t.state();

        Task k = task(false);
        for (Move move : plan) {
            if (move.train() == t.n && t.goal != null && !t.goal[pos]) pos = k.next(t.n, pos, move.leg());
        }
        k.goal[t.n] = aim(t.then, null);
        k.cache = null;
        Planner.Routes r = k.routes(t.n);
        List<Leg> way = new ArrayList<>();
        for (int i = 0; i < 200 && !k.goal[t.n][pos]; i++) {
            Leg l = r.next[pos];
            if (l == null) return;
            way.add(l);
            pos = k.next(t.n, pos, l);
        }
        t.kept = way;
    }

    private static boolean clash(Leg leg, Leg b) {
        if (Planner.touches(leg, b.to())) return true;
        for (Use use : b.uses()) {
            if (use.berth() && Planner.touches(leg, use.res())) return true;
            for (Use x : leg.uses()) {
                if (x.berth() == use.berth() && x.res() == use.res()) return true;
            }
        }
        return false;
    }

    private String emergencyAhead(Train t, Leg l, int before) {
        if (t.first) return null;
        Set<Integer> still = new HashSet<>();
        for (int i = 0; i < plan.size(); i++) {
            Train e = trains.get(plan.get(i).train());
            if (!e.first) continue;
            if (i < before && clash(plan.get(i).leg(), l)) return e.id;
            if (i > before) still.add(e.n);
        }
        for (Train e : trains) {
            if (e != t && !still.contains(e.n)) {
                for (Leg k : e.kept) {
                    if (clash(k, l)) return e.id;
                }
            }
        }
        return null;
    }

    private Permit fromPlan(Train t, boolean strict) {
        for (int i = 0; i < plan.size(); i++) {
            Move move = plan.get(i);
            if (move.train() != t.n) continue;
            String who = trainTo(move.leg().to(), i);
            if (who != null && !canGoFirst(i)) {
                t.reason = new Reason(Why.OTHERS_TURN, who);
                return null;
            }
            who = emergencyAhead(t, move.leg(), i);
            if (who != null) {
                t.reason = new Reason(Why.EMERGENCY, who);
                return null;
            }
            if (!canExtend(t, move.leg())) return null;
            Reason no = obstacle(t, move.leg(), !strict && i > 0);
            if (no != null) {
                t.reason = no;
                return null;
            }
            plan.remove(i);
            return grant(t, move.leg());
        }
        return null;
    }

    private boolean canGoFirst(int i) {
        int[] at = new int[trains.size()];
        for (Train t : trains) at[t.n] = t.at();
        Move first = plan.get(i);
        at[first.train()] = first.leg().to();
        for (int k = 0; k < plan.size(); k++) {
            if (k != i) {
                Move move = plan.get(k);
                for (int t = 0; t < at.length; t++) {
                    if (t != move.train() && !past(trains.get(t), trains.get(move.train()).id)
                            && Planner.touches(move.leg(), at[t])) {
                        return false;
                    }
                }
                at[move.train()] = move.leg().to();
            }
        }
        return true;
    }

    private boolean canExtend(Train train, Leg leg) {
        if (!train.moving()) return true;
        if (train.pulled) return false;
        int berths = 0;
        for (Item item : train.held) {
            if (item.berth) berths++;
        }
        return berths < 2 && leg.fromEnd() != (train.pos & 1);
    }

    private static double cost(Task task, int[] pos, List<Move> p) {
        int[] at = pos.clone();
        double s = 0;
        for (Move move : p) {
            s += task.step(move.train(), at[move.train()], move.leg()) + 1;
            at[move.train()] = task.next(move.train(), at[move.train()], move.leg());
        }
        return s;
    }

    public void heading(String train, String place) {
        Train t = train(train);
        if (Objects.equals(t.heading, place)) return;
        t.heading = place;
        t.ahead = null;
        version++;
    }

    public Map<String, String> headings() {
        Map<String, String> r = new TreeMap<>();
        for (Train train : trains) {
            if (train.heading != null) r.put(train.id, train.heading);
        }
        return r;
    }

    private Planner.Routes ahead(Train train) {
        if (train.ahead == null || train.aheadAt != rails) {
            Task k = task(false);
            k.goal[train.n] = aim(net.place(train.heading), null);
            train.ahead = new Planner.Routes(k, train.n, null);
            train.aheadAt = rails;
        }
        return train.ahead;
    }

    private static final double SHUT = 20000;

    private double worth(Task task, int[] from, List<Move> p) {
        double s = cost(task, from, p);
        int[] at = from.clone();
        for (Move move : p) at[move.train()] = task.next(move.train(), at[move.train()], move.leg());
        for (Train t : trains) {
            if (t.heading != null && !task.frozen[t.n]) s += later(task, t, at);
        }
        return s;
    }

    private double later(Task task, Train train, int[] at) {
        Planner.Routes routes = ahead(train);
        if (routes.dist[at[train.n]] == Planner.INF) return SHUT;
        double shut = 0;
        Set<Integer> asked = new HashSet<>();
        for (int p = at[train.n], i = 0; i < 200 && !routes.goal[p]; i++) {
            Leg leg = routes.next[p];
            for (Train o : trains) {
                if (o != train && o.n != task.ghost[train.n] && Planner.touches(leg, at[o.n] >> 2) && asked.add(o.n)) {
                    double v = leave(task, o, at);
                    if (v >= Planner.REAR) shut += v;
                }
            }
            p = task.next(train.n, p, leg);
        }
        return shut == 0 ? routes.dist[at[train.n]]
                : Math.min(routes.dist[at[train.n]] + shut, around(task, train, at, routes));
    }

    private double leave(Task task, Train train, int[] at) {
        double r = SHUT;
        if (!task.frozen[train.n]) {
            for (Leg leg : net.out.get(at[train.n] >> 2)) {
                if (task.canLeave(train.n, at[train.n], leg) && Planner.free(at, train.n, leg, task.ghost[train.n])
                        && task.usable(train.n, leg)) {
                    r = Math.min(r, task.step(train.n, at[train.n], leg));
                }
            }
        }
        return r;
    }

    private double around(Task task, Train train, int[] at, Planner.Routes routes) {
        double[] d = new double[routes.dist.length];
        Arrays.fill(d, Planner.INF);
        PriorityQueue<double[]> q = new PriorityQueue<>(Comparator.comparingDouble(a -> a[0]));
        d[at[train.n]] = 0;
        q.add(new double[] {0, at[train.n]});
        while (!q.isEmpty()) {
            double[] c = q.poll();
            int p = (int) c[1];
            if (c[0] > d[p]) continue;
            if (routes.goal[p]) return c[0];
            for (Leg leg : net.out.get(p >> 2)) {
                if (routes.usable[leg.idx()] && task.canLeave(train.n, p, leg)
                        && Planner.free(at, train.n, leg, task.ghost[train.n])) {
                    double v = c[0] + task.step(train.n, p, leg);
                    int s = task.next(train.n, p, leg);
                    if (v < d[s]) {
                        d[s] = v;
                        q.add(new double[] {v, s});
                    }
                }
            }
        }
        return Planner.INF;
    }

    private record Turn(Train train, boolean[] goal) {}

    private static final double LEAST = 3000;
    private static final int TRIES = 14;

    private List<Move> better(Task task, List<Train> line, List<Move> plan) {
        double best = worth(task, task.pos, plan);
        if (best <= ideal(task, line)) return plan;
        List<Train> aside = aside(task, line, plan);
        int left = TRIES;
        List<List<Turn>> ways = new ArrayList<>();

        for (Train a : line) {
            if (line.size() > 1) {
                List<Turn> w = new ArrayList<>(List.of(new Turn(a, a.goal)));
                for (Train o : line) {
                    if (o != a) w.add(new Turn(o, o.goal));
                }
                ways.add(w);
            }
        }

        List<List<Turn>> spots = new ArrayList<>();
        for (Train y : aside) {
            boolean busy = line.contains(y);
            int from = task.pos[y.n];
            if (busy) {
                for (Move move : plan) {
                    if (move.train() == y.n) {
                        from = task.next(y.n, from, move.leg());
                        if (y.goal[from]) break;
                    }
                }
            }
            for (boolean[] g : spots(task, line, y, from)) {
                List<Turn> w = new ArrayList<>();
                if (busy) w.add(new Turn(y, y.goal));
                w.add(new Turn(y, g));
                for (Train o : line) {
                    if (o != y) w.add(new Turn(o, o.goal));
                }
                spots.add(w);
            }
        }

        for (int i = 0; i < Math.max(ways.size(), spots.size()); i++) {
            for (List<List<Turn>> all : List.of(spots, ways)) {
                if (i >= all.size() || left < all.get(i).size()) continue;
                left -= all.get(i).size();
                List<Move> p = inTurn(task, all.get(i));
                double v = p == null ? Planner.INF : worth(task, task.pos, p);
                if (v < best - 1) {
                    best = v;
                    plan = p;
                }
            }
        }
        return plan;
    }

    private double ideal(Task task, List<Train> line) {
        double s = LEAST;
        for (Train train : line) s += task.routes(train.n).dist[task.pos[train.n]];
        for (Train train : trains) {
            if (train.heading != null && !task.frozen[train.n]) {
                double v = Planner.INF;
                if (line.contains(train)) {
                    for (int p = 0; p < train.goal.length; p++) {
                        if (train.goal[p]) v = Math.min(v, ahead(train).dist[p]);
                    }
                } else {
                    v = ahead(train).dist[task.pos[train.n]];
                }
                s += Math.min(v, SHUT);
            }
        }
        return s;
    }

    private List<Train> aside(Task task, List<Train> line, List<Move> plan) {
        Set<Train> r = new LinkedHashSet<>();
        int[] at = task.pos.clone();
        for (Move move : plan) {
            Train t = trains.get(move.train());
            if (!line.contains(t) || t.goal[at[t.n]]) r.add(t);
            at[t.n] = task.next(t.n, at[t.n], move.leg());
        }
        return new ArrayList<>(r);
    }

    private List<boolean[]> spots(Task task, List<Train> line, Train train, int from) {
        int[] at = task.pos.clone();
        at[train.n] = from;
        double[] way = Planner.reach(task.with(at, task.goal), train.n), far = train.heading == null ? null
                : ahead(train).dist;
        boolean[] not = new boolean[net.berths.size()];
        for (int p : at) not[p >> 2] = true;
        for (Train t : line) {
            for (int p = 0; p < t.goal.length; p++) {
                if (t.goal[p]) not[p >> 2] = true;
            }
        }
        List<double[]> l = new ArrayList<>();
        for (int p = 0; p < way.length; p++) {
            if (way[p] != Planner.INF && !not[p >> 2]) {
                l.add(new double[] {way[p] + (far == null ? 0 : Math.min(far[p], SHUT)), p});
            }
        }
        l.sort(Comparator.comparingDouble(a -> a[0]));
        List<boolean[]> r = new ArrayList<>();
        for (double[] a : l) {
            int p = (int) a[1];
            if (not[p >> 2]) continue;
            not[p >> 2] = true;
            boolean[] g = new boolean[way.length];
            g[p] = true;
            r.add(g);
            if (r.size() == 3) break;
        }
        return r;
    }

    private List<Move> inTurn(Task task, List<Turn> line) {
        List<Move> r = new ArrayList<>();
        int[] at = task.pos.clone();
        for (Turn turn : line) {
            boolean[][] only = new boolean[trains.size()][];
            only[turn.train.n] = turn.goal;
            List<Move> p = Planner.solve(task.with(at, only), quickLimit);
            if (p == null) return null;
            r.addAll(p);
            for (Move move : p) at[move.train()] = task.next(move.train(), at[move.train()], move.leg());
        }
        return r;
    }

    private String trainTo(int berth, int before) {
        for (int i = 0; i < before; i++) {
            if (Planner.touches(plan.get(i).leg(), berth)) return trains.get(plan.get(i).train()).id;
        }
        return null;
    }

    private Permit overtake(Train train, int[] used) {
        Task k = task(true);
        double[] d = k.routes(train.n).dist;
        if (train.failedAt != version) {
            train.failed.clear();
            train.failedAt = version;
        }
        List<Leg> legs = new ArrayList<>();
        int from = train.state();
        for (Leg leg : net.out.get(train.at())) {
            if (k.canLeave(train.n, from, leg) && k.usable(train.n, leg) && d[k.next(train.n, from, leg)] < d[from]
                    && !train.failed.contains(leg.idx()) && canExtend(train, leg) && obstacle(train, leg, true) == null
                    && emergencyAhead(train, leg, plan.size()) == null) {
                legs.add(leg);
            }
        }
        legs.sort(Comparator.comparingDouble(l -> k.step(train.n, from, l) + d[k.next(train.n, from, l)]));
        for (Leg leg : legs) {
            if (used[0]++ >= 2) break;
            int[] p = k.pos.clone();
            p[train.n] = k.next(train.n, from, leg);
            List<Move> next = Planner.solve(k.with(p, k.goal), quickLimit);
            if (next != null && worth(k, p, next) + k.step(train.n, from, leg) + 1 <= worth(k, k.pos, plan) + 1e-6) {
                plan = next;
                return grant(train, leg);
            }
            train.failed.add(leg.idx());
            if (next == null) train.reason = new Reason(Why.WOULD_JAM, null);
        }
        return null;
    }

    private Permit grant(Train train, Leg leg) {
        for (Use use : leg.uses()) {
            train.held.add(new Item(use.berth(), use.res(), use.dir()));
            if (use.berth()) continue;
            streak[use.res()] = lastDir[use.res()] == use.dir() ? streak[use.res()] + 1 : 1;
            lastDir[use.res()] = use.dir();
        }
        train.held.add(new Item(true, leg.to(), 0));
        train.pos = Net.next(train.pos, leg);
        train.pulled = leg.pull();
        train.rolling = true;
        train.reason = new Reason(Why.NONE, null);
        version++;
        return new Permit(train.id, leg, !train.active);
    }

    private Reason obstacle(Train train, Leg leg, boolean fair) {
        if (littered(train, leg)) return new Reason(Why.NO_WAY, null);
        String who = occupant(leg.to(), train, train.id);
        if (who != null) return new Reason(Why.TRACK_BUSY, who);
        for (Use use : leg.uses()) {
            if (use.berth()) {
                who = occupant(use.res(), train, train.id);
                if (who != null) return new Reason(Why.TRACK_BUSY, who);
                continue;
            }
            if (closed(use, leg)) return new Reason(Why.NO_WAY, null);
            for (Train o : trains) {
                if (o != train) {
                    for (Item item : seen(o, train.id)) {
                        if (!item.berth && item.idx == use.res() && (use.dir() == 0 || item.dir != use.dir())) {
                            return new Reason(Why.ONCOMING, o.id);
                        }
                    }
                }
            }
            if (fair && use.dir() != 0 && lastDir[use.res()] == use.dir() && streak[use.res()] >= 2) {
                String w = waitingAgainst(train, use);
                if (w != null) return new Reason(Why.OTHERS_TURN, w);
            }
        }
        return null;
    }

    private String waitingAgainst(Train t, Use use) {
        Set<Integer> first = new HashSet<>();
        for (Move move : plan) {
            if (first.add(move.train()) && move.train() != t.n) {
                Train o = trains.get(move.train());
                if (o.ready && o.active) {
                    for (Use x : move.leg().uses()) {
                        if (x.res() == use.res() && x.dir() == -use.dir()) return o.id;
                    }
                }
            }
        }
        return null;
    }

    private String occupant(int berth, Train except) {
        return occupant(berth, except, null);
    }

    private String occupant(int berth, Train except, String viewer) {
        if (parked.containsKey(berth)) return parked.get(berth)[0];
        for (Train train : trains) {
            if (train != except) {
                for (Item item : seen(train, viewer)) {
                    if (item.berth && item.idx == berth) return train.id;
                }
            }
        }
        return null;
    }

    private List<Train> order() {
        Map<String, Train> oldestUrgent = new HashMap<>();
        for (Train train : trains) {
            if (train.goal != null && train.priority > NORMAL) {
                oldestUrgent.merge(train.owner, train, (a, b) -> b.since < a.since ? b : a);
            }
        }
        Map<Train, Long> level = new HashMap<>();
        for (Train train : trains) {
            int p = oldestUrgent.get(train.owner) == train ? train.priority : NORMAL;
            train.first = train.goal != null && p >= EMERGENCY;
            level.put(train, train.goal == null ? -1L : (train.first ? 1000 : p) + (now - train.since) / agingTicks);
        }
        List<Train> r = new ArrayList<>(trains);
        r.sort(Comparator.comparingLong((Train train) -> -level.get(train))
                .thenComparingLong(t -> served(t.owner))
                .thenComparingLong(t -> t.since)
                .thenComparingInt(t -> t.n));
        return r;
    }

    private long served(String owner) {
        return served.getOrDefault(owner, 0L);
    }

    private boolean[] stuck() {
        boolean[] s = new boolean[trains.size()];
        for (Train train : trains) s[train.n] = train.broken != null || holdsClosed(train);
        for (boolean more = true; more;) {
            more = false;
            for (Train train : trains) {
                if (!s[train.n] && train.moving()) {
                    for (Train o : trains) {
                        if (s[o.n] && o.moving() && shares(train, o)) {
                            s[train.n] = more = true;
                            break;
                        }
                    }
                }
            }
        }
        return s;
    }

    private String stuckBehind(Train train) {
        for (Train o : trains) {
            if (o != train && o.broken != null && shares(train, o)) return o.id;
        }
        return null;
    }

    private boolean holdsClosed(Train train) {
        for (Item item : train.held) {
            if (!item.berth && closed[item.idx]
                    && train.held.stream().noneMatch(b -> b.berth && b.idx == over.getOrDefault(item.idx, -1))) {
                return true;
            }
        }
        return false;
    }

    private boolean shares(Train train, Train b) {
        for (Item item : seen(train, b.id)) {
            if (!item.berth) {
                for (Item j : seen(b, train.id)) {
                    if (!j.berth && item.idx == j.idx) return true;
                }
            }
        }
        return false;
    }

    private Task task(boolean goals) {
        int n = trains.size();
        int[] pos = new int[n];
        double[] len = new double[n];
        boolean[] turns = new boolean[n];
        boolean[] frozen = stuck();
        boolean[][] goal = new boolean[n][];
        double[][] cost = new double[n][];
        double[] turn = new double[n];
        boolean[] blocked = new boolean[net.berths.size()], shut = closed.clone();
        for (int b : parked.keySet()) blocked[b] = true;
        for (Train train : trains) {
            pos[train.n] = train.state();
            len[train.n] = train.length;
            turns[train.n] = train.turns;
            cost[train.n] = train.cost;
            turn[train.n] = train.turn;
            if (goals && train.active) goal[train.n] = train.goal;
            if (frozen[train.n]) {
                for (Item item : train.held) {
                    if (item.berth) {
                        blocked[item.idx] = true;
                    } else {
                        shut[item.idx] = true;
                    }
                }
            }
        }
        Task k = new Task(net, pos, len, frozen, goal, blocked, shut, turns, cost, turn);
        if (routes == null || routes.length != n) routes = new Planner.Routes[n];
        k.cache = routes;
        k.rear = new double[n][];
        k.rest = new double[n][];
        k.litter = litter;
        k.sweeps = new boolean[n][];
        k.pulls = new boolean[n];
        for (Train train : trains) k.pulls[train.n] = train.pulls;
        for (Train train : trains) {
            k.rear[train.n] = train.rear;
            k.rest[train.n] = train.rest;
            k.sweeps[train.n] = train.sweeps;
        }
        k.shut = new int[n];
        k.soft = new boolean[n];
        for (Train train : trains) {
            k.shut[train.n] = train.shut;
            k.soft[train.n] = train.soft;
        }
        k.ghost = new int[n];
        Arrays.fill(k.ghost, -1);
        for (Train train : trains) {
            Train h = byId.get(guests.getOrDefault(train.id, ""));
            if (h == null || !past(h, train.id)) continue;
            k.ghost[train.n] = h.n;
            if (k.ownBerth == null) {
                k.ownBerth = new boolean[n][];
                k.ownRes = new boolean[n][];
            }
            boolean[] b = k.ownBerth[train.n] = new boolean[blocked.length], s = k.ownRes[train.n] = closed.clone();
            for (int x : parked.keySet()) b[x] = true;
            for (Train o : trains) {
                if (frozen[o.n]) {
                    for (Item item : seen(o, train.id)) {
                        if (item.berth) {
                            b[item.idx] = true;
                        } else {
                            s[item.idx] = true;
                        }
                    }
                }
            }
        }
        return k;
    }

    private void rebuild() {
        List<Train> active = new ArrayList<>();
        for (Train t : order()) {
            if (t.active) active.add(t);
        }
        boolean[] stuck = stuck();
        for (Iterator<Train> it = active.iterator(); it.hasNext();) {
            Train t = it.next();
            if (t.atGoal()) continue;
            if (stuck[t.n] || distance(t, t.goal) == Planner.INF) {
                postpone(t, Why.NO_WAY);
                it.remove();
            }
        }
        Task k = task(true);
        if (!stillWorks(k)) {
            plan = new ArrayList<>();
            int[] at = k.pos.clone();
            for (Train t : active) {
                if (t.atGoal()) continue;
                boolean[][] only = new boolean[trains.size()][];
                only[t.n] = t.goal;
                List<Move> p = Planner.solve(k.with(at, only), quickLimit);
                if (p == null) {
                    postpone(t, Why.NO_TRACK);
                    continue;
                }
                plan.addAll(p);
                for (Move move : p) at[move.train()] = k.next(move.train(), at[move.train()], move.leg());
            }
            active.removeIf(t -> !t.active || t.atGoal());
            if (!plan.isEmpty() && !alarm()) plan = better(k, active, plan);
        }
        version++;
    }

    private boolean stillWorks(Task task) {
        int[] at = task.pos.clone();
        boolean[] done = new boolean[at.length];
        for (Train t : trains) done[t.n] = !t.active || t.atGoal();
        for (Move move : plan) {
            int t = move.train();
            if (task.frozen[t] || !task.canLeave(t, at[t], move.leg()) || !task.usable(t, move.leg())) {
                return false;
            }
            if (!Planner.free(at, t, move.leg(), task.ghost[t])) return false;
            at[t] = task.next(t, at[t], move.leg());
            if (!done[t] && task.goal[t][at[t]]) done[t] = true;
        }
        for (boolean d : done) {
            if (!d) return false;
        }
        return true;
    }

    private void postpone(Train train, Why why) {
        train.active = false;
        train.reason = new Reason(why, null);
    }

    private void changed() {
        replan = true;
        routes = null;
        version++;
        rails++;
    }

    private Train train(String id) {
        Train t = byId.get(id);
        if (t == null) throw new IllegalArgumentException("no such train: " + id);
        return t;
    }

    private static Set<Integer> set(boolean[] g) {
        Set<Integer> s = new TreeSet<>();
        for (int i = 0; i < g.length; i++) {
            if (g[i]) s.add(i >> 2);
        }
        return s;
    }

    public Journal copy() {
        Journal journal = new Journal(net);
        for (Train train : trains) {
            Train x = new Train(train.n, train.id, train.owner, train.length, train.turns);
            x.held.addAll(train.held);
            x.pos = train.pos;
            x.goal = train.goal;
            x.active = train.active;
            x.priority = train.priority;
            x.since = train.since;
            x.activeSince = train.activeSince;
            x.ready = train.ready;
            x.checked = train.checked;
            x.broken = train.broken;
            x.reason = train.reason;
            x.heavy = train.heavy;
            x.first = train.first;
            x.cost = train.cost;
            x.turn = train.turn;
            x.one = train.one;
            x.mild = train.mild;
            x.shunt = train.shunt;
            x.rest = train.rest;
            x.rear = train.rear;
            x.then = train.then;
            x.keepUntil = train.keepUntil;
            x.kept = train.kept;
            x.retryAt = train.retryAt;
            x.limit = train.limit;
            x.rolling = train.rolling;
            x.shut = train.shut;
            x.soft = train.soft;
            x.body = train.body;
            x.sweeps = train.sweeps;
            x.heading = train.heading;
            journal.trains.add(x);
            journal.byId.put(x.id, x);
        }
        journal.parked.putAll(parked);
        journal.guests.putAll(guests);
        System.arraycopy(closed, 0, journal.closed, 0, closed.length);
        journal.over.putAll(over);
        journal.litter = litter;
        System.arraycopy(lastDir, 0, journal.lastDir, 0, lastDir.length);
        System.arraycopy(streak, 0, journal.streak, 0, streak.length);
        journal.served.putAll(served);
        journal.plan = new ArrayList<>(plan);
        journal.replan = replan;
        journal.version = version;
        journal.now = now;
        journal.starveTicks = starveTicks;
        journal.keepTicks = keepTicks;
        journal.agingTicks = agingTicks;
        journal.searchLimit = searchLimit;
        journal.quickLimit = quickLimit;
        journal.searchesPerTick = searchesPerTick;
        return journal;
    }

    public static final int FORMAT = 1;

    public record SavedTrain(String id, String owner, double length, boolean turns, boolean heavy, String berth,
            int end, List<String> goal, int priority, long since, String broken) {}
    public record Saved(int format, List<SavedTrain> trains, Map<String, List<String>> parked, List<String> closed,
            Map<String, Long> served) {}

    public Saved save() {
        List<SavedTrain> ts = new ArrayList<>();
        for (Train train : trains) {
            List<String> g = null;
            if (train.goal != null) {
                g = new ArrayList<>();
                for (int b : set(train.goal)) g.add(net.berths.get(b).name());
            }
            ts.add(new SavedTrain(train.id, train.owner, train.length, train.turns, train.heavy,
                    net.berths.get(train.at()).name(), train.pos & 1, g, train.priority, train.since, train.broken));
        }
        Map<String, List<String>> p = new TreeMap<>();
        parked.forEach((b, v) -> p.put(net.berths.get(b).name(), List.of(v)));
        List<String> c = new ArrayList<>();
        for (int i = 0; i < closed.length; i++) {
            if (closed[i]) c.add(net.resources.get(i).name());
        }
        return new Saved(FORMAT, ts, p, c, new TreeMap<>(served));
    }

    public static Journal load(Net net, Saved saved) {
        if (saved.format != FORMAT) {
            throw new IllegalArgumentException("unknown journal format: " + saved.format);
        }
        Journal journal = new Journal(net);
        saved.parked.forEach((b, v) -> journal.park(v.get(0), v.get(1), b));
        for (String c : saved.closed) journal.close(c, true);
        for (SavedTrain savedTrain : saved.trains) {
            journal.addTrain(savedTrain.id, savedTrain.owner, savedTrain.length, savedTrain.turns, savedTrain.berth,
                    savedTrain.end);
            Train x = journal.train(savedTrain.id);
            x.checked = false;
            x.broken = savedTrain.broken;
            x.heavy = savedTrain.heavy;
            if (savedTrain.goal != null) {
                Set<Integer> g = new TreeSet<>();
                for (String b : savedTrain.goal) g.add(net.berthIdx(b));
                x.goal = journal.aim(g, null);
                x.priority = savedTrain.priority;
                x.since = savedTrain.since;
            }
            journal.weigh(x);
        }
        journal.served.putAll(saved.served);
        return journal;
    }
}
