package kreiat.dispatch.core;

import java.util.*;
import kreiat.dispatch.core.Net.Leg;

/**
 * Deadlock check.
 */
final class Planner {

    record Move(int train, Leg leg) {}

    static final class Task {
        final Net net;
        final int[] pos;
        final double[] length;
        final boolean[] frozen;
        final boolean[][] goal;
        final boolean[] blockedBerth, closedRes, turns;
        final double[][] cost;
        final double[] turn;
        double[][] rest;
        double[][] rear;
        int[] shut;
        boolean[] soft;
        int[] ghost;
        boolean[][] ownBerth, ownRes;
        boolean[] pulls;
        boolean[] litter;
        boolean[][] sweeps;
        Routes[] cache;

        Task(Net net, int[] pos, double[] length, boolean[] frozen, boolean[][] goal, boolean[] blockedBerth,
                boolean[] closedRes, boolean[] turns, double[][] cost, double[] turn) {
            this.cost = cost;
            this.turn = turn;
            this.net = net;
            this.pos = pos;
            this.length = length;
            this.frozen = frozen;
            this.goal = goal;
            this.blockedBerth = blockedBerth;
            this.closedRes = closedRes;
            this.turns = turns;
        }

        boolean usable(int t, Leg leg) {
            if (litter != null && litter[leg.idx()] && (sweeps == null || sweeps[t] == null || !sweeps[t][leg.idx()])) {
                return false;
            }
            boolean[] blockedBerth = ownBerth != null && ownBerth[t] != null ? ownBerth[t]
                    : this.blockedBerth, closedRes = ownRes != null && ownRes[t] != null ? ownRes[t] : this.closedRes;
            if (blockedBerth[leg.to()] || net.berths.get(leg.to()).length() < length[t]) return false;
            if (leg.pull()
                    && (!turns[t] || length[t] > leg.room() || (pulls == null || !pulls[t]) && !net.blind(leg.to()))) {
                return false;
            }
            for (int i = 0; i < leg.uses().size(); i++) {
                Net.Use use = leg.uses().get(i);
                if (use.berth()
                        ? blockedBerth[use.res()] || net.berths.get(use.res()).length() >= length[t] && !leg.turns(i)
                        : closedRes[use.res()]) {
                    return false;
                }
            }
            return true;
        }

        boolean canLeave(int t, int pos, Leg leg) {
            return net.canLeave(pos, leg, turns[t])
                    && (shut == null || shut[t] != leg.from() * 2 + leg.fromEnd()
                        || soft != null && soft[t] && (pos >> 2) * 2 + (pos & 1) != shut[t]);
        }

        double step(int t, int pos, Leg leg) {
            boolean push = (next(t, pos, leg) & 2) != 0;
            double v = cost[t][leg.idx()] + (leg.pull()
                    ? turn[t] + PULL
                        + (rear == null || rear[t] == null ? 0
                            : rear[t][leg.idx()] * (push ? leg.share() : 1 - leg.share()))
                    : push ? rear[t][leg.idx()] : 0);
            return leg.fromEnd() == (pos & 1) ? v + turn[t] : rest != null && rest[t] != null ? v + rest[t][leg.from()]
                    : v;
        }

        int next(int t, int pos, Leg leg) {
            int p = Net.next(pos, leg);
            return rear == null || rear[t] == null ? p & ~2 : p;
        }

        Task with(int[] pos, boolean[][] goal) {
            Task task = new Task(net, pos, length, frozen, goal, blockedBerth, closedRes, turns, cost, turn);
            task.cache = cache;
            task.rear = rear;
            task.rest = rest;
            task.shut = shut;
            task.soft = soft;
            task.ghost = ghost;
            task.ownBerth = ownBerth;
            task.ownRes = ownRes;
            task.pulls = pulls;
            task.litter = litter;
            task.sweeps = sweeps;
            return task;
        }

        Routes routes(int t) {
            Routes c = cache == null ? null : cache[t];
            if (c == null || c.goal != goal[t] && goal[t] != null) {
                c = new Routes(this, t, c);
                if (cache != null) cache[t] = c;
            }
            return c;
        }
    }

    static final class Routes {
        final boolean[] goal, usable;
        final double[] dist;
        final Leg[] next;

        Routes(Task task, int t, Routes old) {
            goal = task.goal[t];
            if (old != null) {
                usable = old.usable;
            } else {
                usable = new boolean[task.net.legs.size()];
                for (Leg leg : task.net.legs) usable[leg.idx()] = task.usable(t, leg);
            }
            if (goal == null) {
                dist = null;
                next = null;
                return;
            }
            dist = distances(task, t);
            next = new Leg[dist.length];
            for (int p = 0; p < next.length; p++) {
                double v = INF;
                for (Leg leg : task.net.out.get(p >> 2)) {
                    if (usable[leg.idx()] && task.canLeave(t, p, leg)
                            && task.step(t, p, leg) + dist[task.next(t, p, leg)] < v) {
                        v = task.step(t, p, leg) + dist[task.next(t, p, leg)];
                        next[p] = leg;
                    }
                }
            }
        }
    }

    static final double INF = Double.POSITIVE_INFINITY;
    private static final double BLOCKER = 3000;
    static final double REAR = 4000;
    static final double PULL = 600;

    static double[] distances(Task task, int t) {
        int n = task.net.berths.size() * 4;
        double[] d = new double[n];
        Arrays.fill(d, INF);
        PriorityQueue<double[]> q = new PriorityQueue<>(Comparator.comparingDouble(a -> a[0]));
        for (int b = 0; b < n / 4; b++) {
            for (int e = 0; e < 4; e++) {
                if (task.goal[t][b * 4 + e]) {
                    d[b * 4 + e] = 0;
                    q.add(new double[] {0, b * 4 + e});
                }
            }
        }
        List<List<Leg>> in = new ArrayList<>();
        for (int i = 0; i < n / 4; i++) in.add(new ArrayList<>());
        for (Leg leg : task.net.legs) {
            if (task.usable(t, leg)) in.get(leg.to()).add(leg);
        }
        while (!q.isEmpty()) {
            double[] c = q.poll();
            int p = (int) c[1];
            if (c[0] > d[p]) continue;
            for (Leg leg : in.get(p >> 2)) {
                for (int e = 0; e < 4; e++) {
                    int s = leg.from() * 4 + e;
                    if (task.next(t, s, leg) != p || !task.canLeave(t, s, leg)) continue;
                    double v = c[0] + task.step(t, s, leg);
                    if (v < d[s]) {
                        d[s] = v;
                        q.add(new double[] {v, s});
                    }
                }
            }
        }
        return d;
    }

    static double[] reach(Task task, int t) {
        double[] d = new double[task.net.berths.size() * 4];
        Arrays.fill(d, INF);
        PriorityQueue<double[]> q = new PriorityQueue<>(Comparator.comparingDouble(a -> a[0]));
        d[task.pos[t]] = 0;
        q.add(new double[] {0, task.pos[t]});
        while (!q.isEmpty()) {
            double[] c = q.poll();
            int p = (int) c[1];
            if (c[0] > d[p]) continue;
            for (Leg leg : task.net.out.get(p >> 2)) {
                if (task.canLeave(t, p, leg) && task.usable(t, leg)) {
                    double v = c[0] + task.step(t, p, leg);
                    int s = task.next(t, p, leg);
                    if (v < d[s]) {
                        d[s] = v;
                        q.add(new double[] {v, s});
                    }
                }
            }
        }
        return d;
    }

    private static final class Node {
        final int[] pos;
        final long done;
        final Node parent;
        final List<Move> moves;
        final double h, rear;
        final int g;

        Node(int[] pos, long done, Node parent, List<Move> moves, double h, double rear, int g) {
            this.pos = pos;
            this.done = done;
            this.parent = parent;
            this.moves = moves;
            this.h = h;
            this.rear = rear;
            this.g = g;
        }

        double price() {
            return rear + g * 20.0;
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(pos) * 31 + Long.hashCode(done);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Node node && node.done == done && Arrays.equals(node.pos, pos);
        }
    }

    private final Task k;
    private final Routes[] routes;
    private final long all;

    private Planner(Task task) {
        this.k = task;
        int n = task.pos.length;
        if (n > 64) throw new IllegalArgumentException("more than 64 trains");
        routes = new Routes[n];
        long a = 0;
        for (int t = 0; t < n; t++) {
            routes[t] = task.routes(t);
            if (task.goal[t] != null) a |= 1L << t;
        }
        all = a;
    }

    static List<Move> solve(Task task, int limit) {
        return new Planner(task).search(limit);
    }

    private List<Move> search(int limit) {
        int n = k.pos.length;
        long done = 0;
        for (int t = 0; t < n; t++) {
            if (k.goal[t] != null) {
                if (k.goal[t][k.pos[t]]) {
                    done |= 1L << t;
                } else if (k.frozen[t] || routes[t].dist[k.pos[t]] == INF) return null;
            }
        }
        Node start = new Node(k.pos.clone(), done, null, List.of(), h(k.pos, done), 0, 0);
        PriorityQueue<Node> open =
                new PriorityQueue<>(Comparator.comparingDouble((Node node) -> node.h + node.price()));
        Map<Node, Double> seen = new HashMap<>();
        open.add(start);
        seen.put(start, start.price());
        while (!open.isEmpty() && limit-- > 0) {
            Node node = open.poll();

            if (node.price() > seen.get(node)) {
                limit++;
                continue;
            }
            if (node.done == this.all) {
                ArrayDeque<List<Move>> parts = new ArrayDeque<>();
                for (Node x = node; x != null; x = x.parent) parts.push(x.moves);
                List<Move> r = new ArrayList<>();
                parts.forEach(r::addAll);
                return r;
            }
            boolean[] all = busy(node.pos, -1);
            for (int t = 0; t < n; t++) {
                if (k.frozen[t]) continue;
                boolean[] busy = ghost(t) < 0 ? all : busy(node.pos, t);
                if (k.goal[t] != null && (node.done >> t & 1) == 0) {
                    List<Move> run = freeRun(node.pos, busy, t);
                    if (run != null) push(open, seen, node, t, run);
                }
                for (Leg leg : k.net.out.get(node.pos[t] >> 2)) {
                    if (free(busy, leg) && k.canLeave(t, node.pos[t], leg) && routes[t].usable[leg.idx()]) {
                        push(open, seen, node, t, List.of(new Move(t, leg)));
                    }
                }
            }
        }
        return null;
    }

    private void push(PriorityQueue<Node> open, Map<Node, Double> seen, Node node, int t, List<Move> run) {
        int[] p = node.pos.clone();
        double rear = node.rear;
        for (Move move : run) {
            rear += rear(t, p[t], move.leg);
            p[t] = k.next(t, p[t], move.leg);
        }
        long d = node.done;
        if (k.goal[t] != null && k.goal[t][p[t]]) d |= 1L << t;
        double h = h(p, d);
        if (h == INF) return;
        Node x = new Node(p, d, node, run, h, rear, node.g + run.size());

        Double was = seen.get(x);
        if (was == null || x.price() < was - 1e-6) {
            seen.put(x, x.price());
            open.add(x);
        }
    }

    private double rear(int t, int pos, Leg leg) {
        int n = k.next(t, pos, leg);
        if ((n & 2) == 0 && !leg.pull()) return 0;
        double[] d = routes[t].dist;
        if (d == null || d[pos] == INF || d[n] == INF) return REAR / 2;
        double worse = k.step(t, pos, leg) + d[n] - d[pos];

        return worse <= 1e-6 ? 0 : worse + d[pos];
    }

    static boolean free(boolean[] busy, Leg leg) {
        if (busy[leg.to()]) return false;
        for (Net.Use use : leg.uses()) {
            if (use.berth() && busy[use.res()]) return false;
        }
        return true;
    }

    static boolean free(int[] at, int t, Leg leg, int ghost) {
        for (int o = 0; o < at.length; o++) {
            if (o != t && o != ghost && touches(leg, at[o] >> 2)) return false;
        }
        return true;
    }

    static boolean touches(Leg leg, int berth) {
        if (leg.to() == berth) return true;
        for (Net.Use use : leg.uses()) {
            if (use.berth() && use.res() == berth) return true;
        }
        return false;
    }

    private int ghost(int t) {
        return k.ghost == null ? -1 : k.ghost[t];
    }

    private boolean[] busy(int[] pos, int t) {
        int skip = t < 0 ? -1 : ghost(t);
        boolean[] b = (t >= 0 && k.ownBerth != null && k.ownBerth[t] != null ? k.ownBerth[t] : k.blockedBerth).clone();
        for (int o = 0; o < pos.length; o++) {
            if (o != skip) b[pos[o] >> 2] = true;
        }
        return b;
    }

    private double h(int[] pos, long done) {
        double s = 0;
        boolean[] any = busy(pos, -1);
        for (int t = 0; t < pos.length; t++) {
            if (k.goal[t] == null || (done >> t & 1) != 0) continue;
            double d = routes[t].dist[pos[t]];
            if (d == INF) return INF;
            s += d;
            int p = pos[t];
            boolean[] b = ghost(t) < 0 ? any : busy(pos, t);
            for (int i = 0; i < 200 && !k.goal[t][p]; i++) {
                Leg leg = routes[t].next[p];
                if (!free(b, leg)) s += BLOCKER;
                p = k.next(t, p, leg);
            }
        }
        return s;
    }

    private List<Move> freeRun(int[] pos, boolean[] busy, int t) {
        List<Move> direct = new ArrayList<>();
        for (int p = pos[t];;) {
            if (k.goal[t][p]) return direct;
            Leg leg = routes[t].next[p];
            if (leg == null || !free(busy, leg)) break;
            direct.add(new Move(t, leg));
            p = k.next(t, p, leg);
        }
        int n = k.net.berths.size() * 4;

        double most = k.rear == null || k.rear[t] == null ? INF : routes[t].dist[pos[t]] + REAR;
        double[] d = new double[n];
        Leg[] via = new Leg[n];
        int[] prev = new int[n];
        Arrays.fill(d, INF);
        PriorityQueue<double[]> q = new PriorityQueue<>(Comparator.comparingDouble(a -> a[0]));
        d[pos[t]] = 0;
        q.add(new double[] {0, pos[t]});
        while (!q.isEmpty()) {
            double[] c = q.poll();
            int p = (int) c[1];
            if (c[0] > d[p]) continue;
            if (k.goal[t][p]) {
                LinkedList<Move> r = new LinkedList<>();
                for (; p != pos[t]; p = prev[p]) r.addFirst(new Move(t, via[p]));
                return r.isEmpty() ? null : r;
            }
            for (Leg leg : k.net.out.get(p >> 2)) {
                if (free(busy, leg) && k.canLeave(t, p, leg) && routes[t].usable[leg.idx()]) {
                    double v = c[0] + k.step(t, p, leg);
                    int s = k.next(t, p, leg);
                    if (v < d[s] && v <= most) {
                        d[s] = v;
                        via[s] = leg;
                        prev[s] = p;
                        q.add(new double[] {v, s});
                    }
                }
            }
        }
        return null;
    }
}
