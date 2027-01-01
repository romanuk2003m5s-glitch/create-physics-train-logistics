package com.roma.kreiatdispatch;

import com.lycoris.loconautics.trainphysics.rail.RailCarriage;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.*;
import com.simibubi.create.content.trains.signal.SignalBoundary;
import com.simibubi.create.content.trains.station.GlobalStation;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Predicate;
import kreiat.dispatch.core.Net;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class TrackMap {
    static final double CLEAR = 12;
    static final double OVERHANG = 8;
    private static final double GAUGE = 4.5;

    record Mark(UUID id, String name, GlobalStation station, double at, int sense, boolean tail) {

        double at(double length) {
            return tail ? at + sense * length : at;
        }
    }

    record Spot(Seg seg, double at, int sense) {}

    static final class Cluster {
        Seg seg;
        double lo, hi, fit, left, right;
        int idx;
        String place;
        final List<Mark> marks = new ArrayList<>();

        double inside(double at, int sense, double length) {
            return sense > 0 ? Math.min(right, Math.max(left + length, at))
                    : Math.max(left, Math.min(right - length, at));
        }
    }

    /** Rails that cross without joining. */
    record Crossing(double at, String name) {}

    /** From the nose to the station: which way to go, the rails ahead and the same with the rail under the nose. */
    record Route(int way, List<Couple<TrackNode>> ahead, List<Couple<TrackNode>> rails) {}

    static final class Seg {
        final List<TrackNode> nodes = new ArrayList<>();
        final List<Double> at = new ArrayList<>();
        final List<Cluster> clusters = new ArrayList<>();
        final List<double[]> walls = new ArrayList<>();
        final List<Crossing> crossings = new ArrayList<>();
        final List<Mark> marks = new ArrayList<>();
        String[] line;
        TrackGraph graph;
        final double[] clear = {CLEAR, CLEAR};
        double slow;
        int bends;

        double len() {
            return at.get(at.size() - 1);
        }

        TrackNode end(int sense) {
            return sense > 0 ? nodes.get(nodes.size() - 1) : nodes.get(0);
        }

        TrackEdge edge(int sense, boolean last) {
            int i = (sense > 0) == last ? nodes.size() - 2 : 0;
            TrackNode node = nodes.get(i), b = nodes.get(i + 1);
            return graph.getConnectionsFrom(sense > 0 ? node : b).get(sense > 0 ? b : node);
        }

        Vec3 pos(double x) {
            int i = Math.max(0,
                    Math.min(nodes.size() - 2, Collections.binarySearch(at, x) >= 0 ? Collections.binarySearch(at, x)
                        : -Collections.binarySearch(at, x) - 2));
            TrackEdge edge = graph.getConnectionsFrom(nodes.get(i)).get(nodes.get(i + 1));

            if (edge == null) {
                return nodes.get(i).getLocation().getLocation().lerp(nodes.get(i + 1).getLocation().getLocation(),
                        Math.max(0, Math.min(1, (x - at.get(i)) / (at.get(i + 1) - at.get(i)))));
            }
            return edge.getPosition(graph, Math.max(0, Math.min(1, (x - at.get(i)) / edge.getLength())));
        }

        int bent(double a, double b) {
            int n = 0;
            for (double x = Math.max(3, Math.min(a, b)); x <= Math.min(len() - 3, Math.max(a, b)); x += 3) {
                Vec3 p = pos(x - 3), q = pos(x), r = pos(x + 3), u = q.subtract(p).multiply(1, 0, 1).normalize(),
                        v = r.subtract(q).multiply(1, 0, 1).normalize();
                if (u.x * v.x + u.z * v.z < 0.9994) n += 3;
            }
            return n;
        }

        Cluster in(double x) {
            for (int i = 0; i < clusters.size(); i++) {
                Cluster track = clusters.get(i);
                if ((i == 0 || x >= track.lo) && (i == clusters.size() - 1 || x <= track.hi)) return track;
            }
            return null;
        }

        boolean open(double from, double to, int sense) {
            for (double[] w : walls) {
                if (w[0] >= Math.min(from, to) && w[0] <= Math.max(from, to) && w[sense > 0 ? 1 : 2] == 0) {
                    return false;
                }
            }
            return true;
        }
    }

    record Way(Set<Long> edges, List<Mark> marks, String via, Pull pull) {}

    record Pull(Road zone, Set<Integer> items, int far, Set<Long> there, Set<Long> back, List<Integer> ahead) {

        Spot stop(double length, double more) {
            double x = length + ROOM + more;
            return x > zone.len() - 1 ? null : zone.at(x);
        }

        int back(Seg s) {
            for (Piece piece : zone.pieces) {
                if (piece.seg == s) return -piece.sense;
            }
            return 0;
        }
    }

    final Net net = new Net();
    final Map<Long, Spot> edges = new HashMap<>();
    final List<Cluster> clusters = new ArrayList<>();
    final List<Way> ways = new ArrayList<>();
    final List<String> notes = new ArrayList<>();
    final Set<UUID> graphs = new HashSet<>();
    private final double longest, shortest;
    private final Map<Mark, Vec3> near = new LinkedHashMap<>();
    private final Map<TrackNode, List<Seg>> ends = new LinkedHashMap<>();

    static long key(TrackNode node, TrackNode b) {
        int x = Math.min(node.getNetId(), b.getNetId()), y = Math.max(node.getNetId(), b.getNetId());
        return (long) x << 32 | y & 0xffffffffL;
    }

    private static String at(TrackNode node) {
        Vec3 v = node.getLocation().getLocation();
        return Math.round(v.x) + "," + Math.round(v.y) + "," + Math.round(v.z);
    }

    static long signature(Collection<TrackGraph> gs, double longest, double shortest) {
        long h = Double.hashCode(longest) * 31L + Double.hashCode(shortest);
        for (TrackGraph graph : gs) {
            long x = graph.id.hashCode() * 31L + graph.getChecksum();
            for (GlobalStation station : graph.getPoints(EdgePointType.STATION)) {
                x += (station.id.hashCode() * 31L + station.name.hashCode()) * 31 + Double.hashCode(station.position)
                        + (station.assembling ? 1 : 0);
            }
            for (SignalBoundary signal : graph.getPoints(EdgePointType.SIGNAL)) {
                x += signal.id.hashCode() * 17L + (signal.blockEntities.get(true).isEmpty() ? 1 : 0)
                        + (signal.blockEntities.get(false).isEmpty() ? 2 : 0);
            }
            h += x * 1000003L;
        }
        return h;
    }

    TrackMap(Collection<TrackGraph> gs, double longest, double shortest) {
        this.longest = longest;
        this.shortest = shortest;
        List<Seg> segs = new ArrayList<>();
        for (TrackGraph graph : gs) {
            graphs.add(graph.id);
            segments(graph, segs);
        }
        for (TrackGraph graph : gs) points(graph);
        for (Seg seg : segs) {
            clearance(seg);
            bends(seg);
        }
        for (Seg seg : segs) {
            for (Mark mark : seg.marks) near.put(mark, seg.pos(mark.at));
        }
        for (Seg seg : segs) {
            if (seg.marks.isEmpty()) {
                waiting(seg);
            } else {
                berths(seg);
            }
        }
        for (Seg seg : segs) {
            for (String n : seg.line) net.res(n);
            net.res("J" + at(seg.end(-1)));
            net.res("J" + at(seg.end(1)));
            for (Crossing x : seg.crossings) {
                net.res(x.name);
                for (Cluster track : seg.clusters) {
                    if (x.at > track.lo - 6 && x.at < track.hi + 6) {
                        notes.add("track '" + track.place + "' is a crossing: a parked train would block it");
                    }
                }
            }
        }
        for (Cluster track : clusters) {
            for (int sense : new int[] {1, -1}) legs(track, sense);
        }
        for (Cluster track : clusters) {
            if (net.legs.stream().noneMatch(l -> l.from() == track.idx || l.to() == track.idx)) {
                notes.add("no way out of track '" + track.place + "'");
            }
        }
    }

    private static boolean breaks(TrackGraph graph, TrackNode node) {
        var c = graph.getConnectionsFrom(node);
        if (c.size() != 2) return true;
        var it = c.entrySet().iterator();
        var x = it.next();
        var y = it.next();
        TrackEdge edge = graph.getConnectionsFrom(x.getKey()).get(node);
        return edge == null || x.getValue().isInterDimensional() || y.getValue().isInterDimensional()
                || !Points.joins(edge, y.getValue());
    }

    private static final Comparator<TrackNode> PLACE = Comparator.comparingDouble((TrackNode node) -> node.getLocation()
            .getLocation()
            .x).thenComparingDouble(n -> n.getLocation()
            .getLocation()
            .z).thenComparingDouble(n -> n.getLocation()
            .getLocation()
            .y).thenComparing(n -> n.getNormal()
            .toString());

    private static List<TrackNode> next(TrackGraph graph, TrackNode node) {
        List<TrackNode> r = new ArrayList<>(graph.getConnectionsFrom(node).keySet());
        r.sort(PLACE);
        return r;
    }

    private void segments(TrackGraph graph, List<Seg> segs) {
        List<TrackNode> all = new ArrayList<>();
        for (TrackNodeLocation l : graph.getNodes()) all.add(graph.locateNode(l));

        all.sort(PLACE);
        for (TrackNode node : all) {
            if (breaks(graph, node)) {
                for (TrackNode m : next(graph, node)) walk(graph, node, m, segs);
            }
        }

        for (TrackNode node : all) {
            for (TrackNode m : next(graph, node)) {
                if (!edges.containsKey(key(node, m))) walk(graph, node, m, segs);
            }
        }
    }

    private void walk(TrackGraph g, TrackNode from, TrackNode node, List<Seg> segs) {
        if (edges.containsKey(key(from, node)) || g.getConnectionsFrom(from).get(node).isInterDimensional()) {
            return;
        }
        Seg seg = new Seg();
        seg.graph = g;
        seg.nodes.add(from);
        seg.at.add(0.0);
        TrackNode a = from, b = node;
        while (true) {
            TrackEdge edge = g.getConnectionsFrom(a).get(b);
            double off = seg.len();
            edges.put(key(a, b), new Spot(seg, off, a.getNetId() < b.getNetId() ? 1 : -1));
            seg.nodes.add(b);
            seg.at.add(off + edge.getLength());
            if (edge.getEdgeData().hasIntersections()) {
                for (TrackEdgeIntersection i : edge.getEdgeData().getIntersections()) {
                    seg.crossings.add(new Crossing(off + i.location, "X" + i.id));
                }
            }
            if (b == from || breaks(g, b)) break;
            TrackNode next = null;
            for (TrackNode n : g.getConnectionsFrom(b).keySet()) {
                if (n != a) next = n;
            }
            if (next == null || edges.containsKey(key(b, next))) break;
            a = b;
            b = next;
        }
        segs.add(seg);
        ends.computeIfAbsent(seg.end(-1), k -> new ArrayList<>()).add(seg);
        if (seg.end(1) != seg.end(-1)) ends.computeIfAbsent(seg.end(1), k -> new ArrayList<>()).add(seg);
    }

    Spot spot(TrackNode node, TrackNode b, double position) {
        Spot e = edges.get(key(node, b));
        if (e == null) return null;
        int sense = node.getNetId() < b.getNetId() ? e.sense : -e.sense;
        if (sense > 0) return new Spot(e.seg, e.at + position, 1);

        TrackEdge edge = e.seg.graph.getConnectionsFrom(node).get(b);
        return edge == null ? null : new Spot(e.seg, e.at + edge.getLength() - position, -1);
    }

    List<Integer> ahead(Spot spot, boolean own) {
        Seg g = spot.seg;
        List<Integer> r = new ArrayList<>();
        int n = g.clusters.size();
        if (n == 0) r.add(RES + net.res(g.line[0]));
        Cluster track = g.in(spot.at);
        for (int i = spot.sense > 0 ? 0 : n - 1; i >= 0 && i < n; i += spot.sense) {
            Cluster c = g.clusters.get(i);
            if (c == track) {
                if (own) r.add(c.idx);
            } else if (((spot.sense > 0 ? c.lo : c.hi) - spot.at) * spot.sense >= 0) {
                int k = spot.sense > 0 ? i : i + 1;
                if (k > 0 && k < n) r.add(RES + net.res(g.line[k]));
                r.add(c.idx);
            }
        }
        for (Crossing x : g.crossings) {
            if ((x.at - spot.at) * spot.sense > 0) r.add(RES + net.res(x.name));
        }
        r.add(RES + net.res("J" + at(g.end(spot.sense))));
        return r;
    }

    List<Spot> next(Spot spot) {
        Seg g = spot.seg;
        TrackNode node = g.end(spot.sense);
        List<Spot> r = new ArrayList<>();
        for (Seg o : ends.getOrDefault(node, List.of())) {
            for (int d : new int[] {1, -1}) {
                if (o.end(-d) == node && !(o == g && d == -spot.sense)
                        && Points.joins(g.edge(spot.sense, true), o.edge(d, false))) {
                    r.add(new Spot(o, d > 0 ? 0 : o.len(), d));
                }
            }
        }
        return r;
    }

    Spot[] fork(Spot spot) {
        List<Spot> l = next(spot);
        if (l.size() < 2) return null;
        Seg g = spot.seg;
        Vec3 n = g.pos(spot.sense > 0 ? g.len() : 0),
                b = g.pos(spot.sense > 0 ? Math.max(0, g.len() - 1) : Math.min(g.len(), 1));
        double wx = n.x - b.x, wz = n.z - b.z;
        Map<Spot, Double> turn = new HashMap<>();
        for (Spot s : l) {
            double far = Math.min(24, s.seg.len());
            Vec3 v = s.seg.pos(s.sense > 0 ? far : s.seg.len() - far);
            double dx = v.x - n.x, dz = v.z - n.z;
            turn.put(s, Math.atan2(wx * dz - wz * dx, wx * dx + wz * dz));
        }
        l.sort(Comparator.comparingDouble(s -> Math.abs(turn.get(s))));
        return new Spot[] {l.get(0), l.get(1), turn.get(l.get(1)) < turn.get(l.get(0)) ? l.get(1) : null};
    }

    private void points(TrackGraph graph) {
        for (SignalBoundary signal : graph.getPoints(EdgePointType.SIGNAL)) {
            TrackNode node = graph.locateNode(signal.edgeLocation.getFirst()),
                    b = graph.locateNode(signal.edgeLocation.getSecond());
            Spot p = node == null || b == null ? null : spot(node, b, signal.position);
            if (p == null) continue;
            boolean ab = signal.canNavigateVia(b), ba = signal.canNavigateVia(node);
            p.seg.walls.add(new double[] {p.at, (p.sense > 0 ? ab : ba) ? 1 : 0, (p.sense > 0 ? ba : ab) ? 1 : 0});
        }
        for (GlobalStation station : graph.getPoints(EdgePointType.STATION)) {
            if (station.assembling) continue;
            TrackNode node = graph.locateNode(station.edgeLocation.getFirst()),
                    b = graph.locateNode(station.edgeLocation.getSecond());
            Spot p = node == null || b == null ? null : spot(node, b, station.position);
            if (p != null) {
                p.seg.marks.add(new Mark(station.id, station.name, station, p.at, station.canApproachFrom(b) ? p.sense
                        : -p.sense, false));
            }
        }
    }

    private static final int LADDER = 60;

    private void beyond(Seg seg, TrackNode node, double from, Set<Seg> seen, List<Vec3> out) {
        for (Seg o : ends.getOrDefault(node, List.of())) {
            if (seen.add(o)) {
                boolean head = o.end(-1) == node;
                for (double x = 0; from > 0 && x <= Math.min(LADDER + 20 - from, o.len()); x += 1) {
                    out.add(o.pos(head ? x : o.len() - x));
                }
                if (from + o.len() < LADDER) beyond(seg, o.end(head ? 1 : -1), from + o.len(), seen, out);
            }
        }
    }

    private void clearance(Seg seg) {
        for (int e = 0; e < 2; e++) {
            TrackNode node = seg.end(e == 0 ? -1 : 1);
            List<Vec3> near = new ArrayList<>();
            for (Seg o : ends.getOrDefault(node, List.of())) {
                for (int d : new int[] {1, -1}) {
                    if (o.end(-d) == node && !(o == seg && d == (e == 0 ? 1 : -1))) {
                        for (double x = 0; x <= Math.min(130, o == seg ? seg.len() / 2 : o.len()); x += 2) {
                            near.add(o.pos(d > 0 ? x : o.len() - x));
                        }
                    }
                }
            }
            if (near.isEmpty()) continue;
            int max = (int) Math.min(120, seg.len() / 2);
            double[] far = new double[max + 1];
            double top = 0;
            for (int x = 0; x <= max; x++) {
                Vec3 p = seg.pos(e == 0 ? x : seg.len() - x);
                double v = Double.MAX_VALUE;
                for (Vec3 q : near) {
                    v = Math.min(v, Math.abs(p.y - q.y) > 6 ? Double.MAX_VALUE : Math.hypot(p.x - q.x, p.z - q.z));
                }
                far[x] = v;
                top = Math.max(top, v);
            }
            double enough = Math.min(GAUGE, top * 0.9);
            int x = max;
            while (x > 0 && far[x] >= enough) x--;

            List<Vec3> next = new ArrayList<>();
            beyond(seg, node, 0, new HashSet<>(Set.of(seg)), next);
            int m = Math.min(max, x + LADDER);
            double[] far2 = new double[m + 1];
            double top2 = 0;
            for (int k = x; k <= m && !next.isEmpty(); k++) {
                Vec3 p = seg.pos(e == 0 ? k : seg.len() - k);
                far2[k] = Double.MAX_VALUE;
                for (Vec3 q : next) {
                    if (Math.abs(p.y - q.y) <= 6) {
                        far2[k] = Math.min(far2[k], Math.hypot(p.x - q.x, p.z - q.z));
                    }
                }
                top2 = Math.max(top2, far2[k]);
            }
            for (int k = m; k > x && !next.isEmpty(); k--) {
                if (far2[k] < Math.min(GAUGE, top2 * 0.9)) {
                    x = k;
                    break;
                }
            }
            seg.clear[e] = Math.max(CLEAR, x + 1 + OVERHANG);
        }
    }

    private static void bends(Seg seg) {
        boolean was = false;
        for (int i = 1; i < seg.nodes.size(); i++) {
            TrackEdge edge = seg.graph.getConnectionsFrom(seg.nodes.get(i - 1)).get(seg.nodes.get(i));
            double v = 28;
            if (edge.isTurn()) {
                double len = edge.getLength(), tight = 0;
                Vec3 a = edge.getDirectionAt(0).multiply(1, 0, 1).normalize();
                for (int k = 1; k <= 8; k++) {
                    Vec3 b = edge.getDirectionAt(len * k / 8).multiply(1, 0, 1).normalize();
                    tight = Math.max(tight, Math.acos(Math.max(-1, Math.min(1, a.dot(b)))) / (len / 8));
                    a = b;
                }
                if (tight > 1e-4) v = Math.max(5, Math.min(28, 2.7 * Math.sqrt(1 / tight)));
                seg.slow += len * (28 / v - 1);
            }
            if (v < 27 && !was) {
                seg.bends++;
                seg.slow += 40;
            }
            was = v < 27;
        }
    }

    private void waiting(Seg s) {
        double fit = s.len() - s.clear[0] - s.clear[1] - 2;
        boolean dead = ends.get(s.end(-1)).size() == 1 || ends.get(s.end(1)).size() == 1, turn = s.end(1) == s.end(-1);
        s.line = lines(s);
        if (fit < shortest || !s.crossings.isEmpty() || !dead && !turn && !bypass(s)) return;
        Vec3 m = s.pos(s.len() / 2);
        String at = " (" + Math.round(m.x) + ", " + Math.round(m.z) + ")", id = "V" + s.line[0].substring(1);
        Cluster track = new Cluster();
        track.seg = s;
        track.hi = s.len();
        track.left = s.clear[0];
        track.right = s.len() - s.clear[1];
        track.fit = fit;

        String by = near.entrySet()
                .stream()
                .min(Comparator.comparingDouble(e -> e.getValue().distanceToSqr(m)))
                .map(e -> " " + e.getKey().name)
                .orElse("");
        track.place = (turn ? "петля" : dead ? "тупик" : "разъезд") + at + by;
        track.marks.add(virtual(id, track.place, s.len() - s.clear[1], 1, false));
        track.marks.add(virtual(id, track.place, s.clear[0], -1, false));
        track.idx = net.berth(id, track.place, fit, true);
        clusters.add(track);
        s.clusters.add(track);
        s.line = lines(s);
    }

    private static Mark virtual(String berth, String place, double at, int sense, boolean tail) {
        return new Mark(UUID.nameUUIDFromBytes((berth + "/" + sense).getBytes(StandardCharsets.UTF_8)), place, null, at,
                sense, tail);
    }

    boolean bypass(Seg s) {
        double limit = s.len() * 2 + 300;
        record P(Seg seg, int sense, double d) {}
        for (Seg in : ends.get(s.end(-1))) {
            for (int di : new int[] {1, -1}) {
                if (in == s || in.end(di) != s.end(-1) || !Points.joins(in.edge(di, true), s.edge(1, false))) {
                    continue;
                }
                PriorityQueue<P> q = new PriorityQueue<>(Comparator.comparingDouble(P::d));
                Set<String> seen = new HashSet<>();
                q.add(new P(in, di, 0));
                while (!q.isEmpty()) {
                    P p = q.poll();
                    if (!seen.add(System.identityHashCode(p.seg) + "/" + p.sense)) continue;
                    TrackNode node = p.seg.end(p.sense);
                    TrackEdge last = p.seg.edge(p.sense, true);
                    for (Seg o : ends.get(node)) {
                        for (int d : new int[] {1, -1}) {
                            if (o.end(-d) != node || o == p.seg && d == -p.sense
                                    || !Points.joins(last, o.edge(d, false))) {
                                continue;
                            }
                            if (node == s.end(1) && p.d > 0 && o != s
                                    && Points.joins(s.edge(1, true), o.edge(d, false))) {
                                return true;
                            }
                            if (o != s && p.d + o.len() <= limit) q.add(new P(o, d, p.d + o.len()));
                        }
                    }
                }
            }
        }
        return false;
    }

    private String[] lines(Seg seg) {
        String n = at(seg.nodes.get(0)) + "~" + at(seg.nodes.get(1)) + "~" + at(seg.end(1));
        String[] r = new String[seg.clusters.size() + 1];
        for (int i = 0; i < r.length; i++) r[i] = "L" + n + (i == 0 ? "" : "#" + i);
        return r;
    }

    private void berths(Seg s) {
        s.marks.sort(Comparator.comparingDouble(Mark::at));
        List<double[]> spans = new ArrayList<>();
        List<List<Mark>> groups = new ArrayList<>();
        record P(double lo, double hi, Mark m) {}
        List<P> ps = new ArrayList<>();
        for (Mark mark : s.marks) {
            ps.add(mark.sense > 0 ? new P(Math.max(0, mark.at - longest), mark.at, mark)
                    : new P(mark.at, Math.min(s.len(), mark.at + longest), mark));
        }
        ps.sort(Comparator.comparingDouble(P::lo));
        for (P p : ps) {
            boolean same = !groups.isEmpty()
                    && groups.get(groups.size() - 1).stream().anyMatch(m -> m.name.equals(p.m.name));
            if (!spans.isEmpty() && (same || p.lo <= spans.get(spans.size() - 1)[1])) {
                double[] l = spans.get(spans.size() - 1);
                l[1] = Math.max(l[1], p.hi);
                groups.get(groups.size() - 1).add(p.m);
            } else {
                spans.add(new double[] {p.lo, p.hi});
                groups.add(new ArrayList<>(List.of(p.m)));
            }
        }
        for (int i = 0; i < spans.size(); i++) {
            Cluster track = new Cluster();
            track.seg = s;
            track.lo = spans.get(i)[0];
            track.hi = spans.get(i)[1];
            track.marks.addAll(groups.get(i));
            double left = i == 0 ? s.clear[0] : spans.get(i - 1)[1] + 2, right = i == spans.size() - 1
                    ? s.len() - s.clear[1] : spans.get(i + 1)[0] - 2;
            track.left = left;
            track.right = right;
            track.fit = Double.MAX_VALUE;
            for (Mark mark : track.marks) {
                track.fit = Math.min(track.fit, mark.sense > 0 ? mark.at - left : right - mark.at);
            }
            track.place = track.marks.stream().map(m -> m.name).min(Comparator.naturalOrder()).get();
            String id = track.marks.stream().map(m -> m.id.toString()).min(Comparator.naturalOrder()).get();

            for (int d : new int[] {1, -1}) {
                if (Double.isNaN(stop(track, d))) {
                    track.marks.add(virtual(id, track.place, stop(track, -d), d, true));
                }
            }
            for (Mark mark : track.marks) {
                if (!mark.tail
                        && (mark.sense > 0 ? s.len() - mark.at < s.clear[1] && i == spans.size() - 1
                            : mark.at < s.clear[0] && i == 0)) {
                    notes.add("station '" + mark.name + "' is too close to a switch");
                }
            }
            track.idx = net.berth(id, track.place, Math.max(0, track.fit), true);
            clusters.add(track);
            s.clusters.add(track);
        }
        s.line = lines(s);
    }

    private record Step(TrackNode node, Seg via, int sense, double dist, double slow, int bends, List<Object> parts,
            List<Seg> segs, String passed) {}

    private static final int VARIANTS = 4;

    private void legs(Cluster track, int sense) {
        PriorityQueue<Step> q = new PriorityQueue<>(Comparator.comparingDouble(Step::dist));
        Map<String, Integer> seen = new HashMap<>();
        List<Object> parts = new ArrayList<>();
        cross(parts, track.seg);
        along(q, seen, track, (t, d, p, ps, passed, dist) -> leg(track, sense, t, d, p, ps, passed, dist), track.seg,
                sense, track.seg.clusters.indexOf(track) + sense, sense > 0 ? track.hi : track.lo,
                new Step(null, null, 0, 0, 0, 0, parts, List.of(track.seg), ""));
        List<Step> all = new ArrayList<>();
        search(q, seen, track, (t, d, p, ps, passed, dist) -> leg(track, sense, t, d, p, ps, passed, dist), all,
                Double.POSITIVE_INFINITY);
        pulls(track, sense, all);
    }

    private interface Sink {

        void to(Cluster track, int d, Step step, List<Object> parts, String passed, double dist);
    }

    private void search(PriorityQueue<Step> q, Map<String, Integer> seen, Cluster track, Sink sink, List<Step> all,
            double limit) {
        while (!q.isEmpty()) {
            Step step = q.poll();
            if (step.dist > limit) return;
            if (seen.merge("s" + System.identityHashCode(step.via) + "/" + step.sense, 1,
                    Integer::sum) > (step.passed.isEmpty() ? 1 : VARIANTS)) {
                continue;
            }
            if (all != null) all.add(step);
            TrackEdge in = step.via.edge(step.sense, true);
            for (Seg seg : ends.getOrDefault(step.node, List.of())) {
                for (int d : new int[] {1, -1}) {
                    if (seg.end(-d) != step.node || seg == step.via && d == -step.sense
                            || !Points.joins(in, seg.edge(d, false))) {
                        continue;
                    }
                    List<Object> ps = new ArrayList<>(step.parts);
                    ps.add("J" + at(step.node));
                    cross(ps, seg);
                    List<Seg> ss = new ArrayList<>(step.segs);
                    ss.add(seg);
                    along(q, seen, track, sink, seg, d, d > 0 ? 0 : seg.clusters.size() - 1, d > 0 ? 0 : seg.len(),
                            new Step(null, null, 0, step.dist, step.slow + seg.slow, step.bends + seg.bends, ps, ss,
                                step.passed));
                }
            }
        }
    }

    private static final double ASTERN = 600;
    private static final int DEEP = 3, KEEP = 3;

    private void pulls(Cluster from, int out, List<Step> all) {
        record Best(Step there, Road zone, double stop, double room, Cluster to, int in, Step back, List<Object> parts,
                String passed, double behind) {

            double cost() {
                return there.dist + 3 * behind
                        + (zone.pieces.stream().anyMatch(p -> !p.seg.clusters.isEmpty()) ? 300 : 0);
            }
        }
        Map<String, List<Best>> best = new LinkedHashMap<>();
        for (Step step : all) {
            for (Road road : behind(step)) {
                Piece first = road.pieces.get(0);
                double room = road.len() - ROOM - 2, stop = Math.min(longest, room) + ROOM;
                PriorityQueue<Step> q = new PriorityQueue<>(Comparator.comparingDouble(Step::dist));
                q.add(new Step(step.node, first.seg, -first.sense, stop, 0, 0, List.of(), List.of(first.seg), ""));
                search(q, new HashMap<>(), from, (t, e, s, ps, passed, dist) -> {
                    if (dist > ASTERN + stop || step.parts.contains(t) || step.segs.contains(t.seg)) return;
                    for (Piece piece : road.pieces) {
                        if (piece.seg == t.seg || s.segs.lastIndexOf(piece.seg) > 0) return;
                    }
                    List<Best> l = best.computeIfAbsent(t.idx + "/" + e, k -> new ArrayList<>());
                    Best b = new Best(step, road, stop, room, t, e, s, List.copyOf(ps), passed, dist);
                    if (l.stream().anyMatch(x -> x.cost() <= b.cost()
                            && Math.min(x.room, longest) >= Math.min(room, longest))) {
                        return;
                    }
                    l.removeIf(x -> b.cost() <= x.cost() && Math.min(room, longest) >= Math.min(x.room, longest));
                    l.add(b);
                }, null, ASTERN + stop);
            }
        }
        for (List<Best> l : best.values()) {
            l.stream().sorted(Comparator.comparingDouble(Best::cost)).limit(KEEP).forEach(b -> {
                Set<Integer> zone = new LinkedHashSet<>();
                for (double x = 0; x < b.stop; x += 2) items(zone, b.zone.at(x), true);
                items(zone, b.zone.at(b.stop), true);
                int node = RES + net.res("J" + at(b.there.node));
                zone.remove(node);
                List<Integer> go = new ArrayList<>(), parts;
                for (Object x : b.there.parts) go.add(item(x));
                go.add(node);
                List<Integer> ahead = new ArrayList<>(List.of(from.idx));
                ahead.addAll(go);
                ahead.addAll(zone);

                parts = new ArrayList<>(ahead.subList(1, ahead.size()));
                parts.addAll(new ArrayList<>(zone).reversed());
                for (Object x : b.parts) parts.add(item(x));
                List<Net.Use> uses = new ArrayList<>();
                int turn = -1, deep = 0;
                for (int i = 0; i < parts.size(); i++) {
                    if (parts.lastIndexOf(parts.get(i)) == i) {
                        int x = parts.get(i);
                        if (zone.contains(x) && i < parts.size() - b.parts.size()) {
                            if (turn < 0) turn = uses.size();
                            deep++;
                        }
                        uses.add(x < RES ? new Net.Use(x, 0, true) : new Net.Use(x - RES, 0));
                    }
                }

                if (turn < 0
                        || uses.stream().anyMatch(u -> u.berth() && (u.res() == b.to.idx || u.res() == from.idx))) {
                    return;
                }
                net.pull(from.idx, out > 0 ? 1 : 0, b.to.idx, b.in > 0 ? 0 : 1, b.there.dist + b.stop + b.behind,
                        b.there.slow + b.back.slow, b.there.bends + b.back.bends, uses, turn, deep, b.behind, b.room);
                Set<Long> to = new HashSet<>(b.zone.edges()), back = new HashSet<>(b.zone.edges()),
                        es = new HashSet<>();
                for (Seg s : b.there.segs) add(to, s);
                for (Seg s : b.back.segs) add(back, s);
                es.addAll(to);
                es.addAll(back);
                Net.Use far = uses.get(turn);
                ways.add(new Way(es, marks(b.to, b.in), b.there.passed + "<" + b.passed,
                        new Pull(b.zone, zone, far.berth() ? far.res() : RES + far.res(), to, back, ahead)));
            });
        }
    }

    private int item(Object x) {
        return x instanceof Cluster track ? track.idx : RES + net.res((String) x);
    }

    private List<Road> behind(Step step) {
        List<Road> r = new ArrayList<>();
        ArrayDeque<List<Piece>> next = new ArrayDeque<>(List.of(List.of()));
        while (!next.isEmpty()) {
            List<Piece> l = next.poll();
            Piece last = l.isEmpty() ? null : l.get(l.size() - 1);
            Seg via = last == null ? step.via : last.seg;
            int sense = last == null ? step.sense : last.sense;
            TrackNode node = via.end(sense);
            for (Seg o : ends.getOrDefault(node, List.of())) {
                for (int d : new int[] {1, -1}) {
                    if (o.end(-d) != node || o == via && d == -sense || step.segs.contains(o)
                            || l.stream().anyMatch(x -> x.seg == o)
                            || !Points.joins(via.edge(sense, true), o.edge(d, false))) {
                        continue;
                    }
                    List<Piece> x = new ArrayList<>(l);
                    x.add(new Piece(o, d, d > 0 ? 0 : o.len(), d > 0 ? o.len() : 0));
                    Road road = new Road(List.copyOf(x), null);
                    double left = longest + ROOM;
                    for (Piece piece : l) left -= piece.len();

                    double in = d > 0 ? 0 : o.len(), to = in + d * Math.min(left, o.len() - 2);
                    if (road.len() - ROOM - 2 >= shortest && o.open(in, to, d) && o.open(in, to, -d)) {
                        r.add(road);
                    }
                    if (o.len() < left + 2 && x.size() < DEEP && o.open(0, o.len(), d) && o.open(0, o.len(), -d)) {
                        next.add(x);
                    }
                }
            }
        }
        return r;
    }

    private static List<Mark> marks(Cluster track, int in) {
        List<Mark> ms = new ArrayList<>();
        for (Mark mark : track.marks) {
            if (mark.sense == in) ms.add(mark);
        }
        ms.sort(Comparator.comparingDouble(m -> -m.at * in));
        return ms;
    }

    private void along(PriorityQueue<Step> q, Map<String, Integer> seen, Cluster from, Sink sink, Seg seg, int d, int i,
            double at, Step step) {
        List<Object> ps = new ArrayList<>(step.parts);
        String passed = step.passed;
        for (; i >= 0 && i < seg.clusters.size(); i += d) {
            Cluster track = seg.clusters.get(i);
            if (track == from) return;
            if (i - d >= 0 && i - d < seg.clusters.size()) ps.add(seg.line[Math.max(i, i - d)]);
            double stop = stop(track, d);
            if (!seg.open(at, stop, d)) return;
            if (seen.merge("t" + track.idx + "/" + d, 1, Integer::sum) <= (passed.isEmpty() ? 1 : VARIANTS)) {
                sink.to(track, d, step, ps, passed, step.dist + Math.abs(stop - at));
            }
            if (track.fit >= longest) return;
            ps.add(track);
            passed += track.idx + ",";
        }
        double end = d > 0 ? seg.len() : 0;
        if (!seg.open(at, end, d)) return;
        if (seg.clusters.isEmpty()) ps.add(seg.line[0]);
        q.add(new Step(seg.end(d), seg, d, step.dist + Math.abs(end - at), step.slow, step.bends, ps, step.segs,
                passed));
    }

    private double stop(Cluster track, int sense) {
        double r = Double.NaN;
        for (Mark mark : track.marks) {
            if (mark.sense == sense && (Double.isNaN(r) || (mark.at - r) * sense > 0)) {
                r = mark.tail ? Math.max(track.lo, Math.min(track.hi, mark.at(longest))) : mark.at;
            }
        }
        return r;
    }

    static GlobalStation point(Cluster track, Mark mark, double length) {
        return mark.station != null ? mark.station : point(track.seg, mark, mark.at(length));
    }

    static GlobalStation point(Seg seg, Mark mark, double at) {
        double x = Math.max(1, Math.min(seg.len() - 1, at));
        int i = 0;
        while (i < seg.nodes.size() - 2 && seg.at.get(i + 1) <= x) i++;
        TrackNode node = seg.nodes.get(i), b = seg.nodes.get(i + 1);
        GlobalStation station = new GlobalStation();
        station.id = mark.id;
        station.name = mark.name;
        station.setType(EdgePointType.STATION);
        station.edgeLocation = mark.sense > 0 ? Couple.create(node.getLocation(), b.getLocation())
                : Couple.create(b.getLocation(), node.getLocation());
        station.position = mark.sense > 0 ? x - seg.at.get(i) : seg.at.get(i + 1) - x;
        station.blockEntityDimension = node.getLocation().getDimension();
        station.blockEntityPos = BlockPos.containing(seg.pos(x));
        return station;
    }

    private void leg(Cluster from, int out, Cluster track, int in, Step step, List<Object> parts, String passed,
            double dist) {
        List<Net.Use> uses = new ArrayList<>();
        for (Object x : new LinkedHashSet<>(parts)) {
            uses.add(x instanceof Cluster c ? new Net.Use(c.idx, 0, true) : new Net.Use(net.res((String) x), 0));
        }
        net.leg(from.idx, out > 0 ? 1 : 0, track.idx, in > 0 ? 0 : 1, dist, step.slow, step.bends, uses);
        Set<Long> es = new HashSet<>();
        for (Seg seg : step.segs) add(es, seg);
        ways.add(new Way(es, marks(track, in), passed, null));
    }

    Set<Long> edges(Cluster track) {
        Set<Long> r = new HashSet<>();
        add(r, track.seg);
        return r;
    }

    private static void cross(List<Object> names, Seg seg) {
        for (Crossing x : seg.crossings) names.add(x.name);
    }

    void under(Set<Long> r, RailCarriage bogie) {
        if (bogie == null) return;
        for (TravellingPoint p : new TravellingPoint[] {bogie.leading(), bogie.seedPoint(),
                bogie.trailing()}) {
            Spot s = p == null || p.node1 == null || p.node2 == null ? null : spot(p.node1, p.node2, p.position);
            if (s != null) add(r, s.seg);
        }
    }

    private void add(Set<Long> es, Seg seg) {
        for (int i = 1; i < seg.nodes.size(); i++) es.add(key(seg.nodes.get(i - 1), seg.nodes.get(i)));
    }

    static final int RES = 1 << 20;

    boolean items(Set<Integer> out, TravellingPoint p, boolean near) {
        if (p == null || p.node1 == null || p.node2 == null) return false;
        Spot s = spot(p.node1, p.node2, p.position);
        if (s == null) return false;
        items(out, s, near);
        return true;
    }

    void items(Set<Integer> out, Spot spot, boolean near) {
        Seg g = spot.seg;
        int line = 0;
        Cluster track = null;
        for (int i = 0; i < g.clusters.size(); i++) {
            Cluster c = g.clusters.get(i);

            if ((i == 0 || spot.at >= c.lo) && (i == g.clusters.size() - 1 || spot.at <= c.hi)) track = c;
            if (spot.at > c.hi) line = i + 1;
        }
        if (track != null) {
            out.add(track.idx);
        } else {
            out.add(RES + net.res(g.line[line]));
        }
        if (near) {
            if (spot.at < g.clear[0]) out.add(RES + net.res("J" + at(g.end(-1))));
            if (g.len() - spot.at < g.clear[1]) out.add(RES + net.res("J" + at(g.end(1))));
            for (Crossing x : g.crossings) {
                if (Math.abs(x.at - spot.at) < OVERHANG + 4) out.add(RES + net.res(x.name));
            }
        }
    }

    List<Integer> over(Cluster track, double lo, double hi) {
        List<Integer> r = new ArrayList<>();
        if (lo < track.seg.clear[0] - 2) r.add(RES + net.res("J" + at(track.seg.end(-1))));
        if (hi > track.seg.len() - track.seg.clear[1] + 2) r.add(RES + net.res("J" + at(track.seg.end(1))));
        return r;
    }

    List<Integer> items(Net.Leg leg) {
        List<Integer> r = new ArrayList<>();
        r.add(leg.from());
        for (Net.Use use : leg.uses()) r.add(use.berth() ? use.res() : RES + use.res());
        r.add(leg.to());
        return r;
    }

    List<Seg> meet(TrackNode node) {
        return ends.getOrDefault(node, List.of());
    }

    Set<Seg> segs() {
        Set<Seg> r = new LinkedHashSet<>();
        for (Spot spot : edges.values()) r.add(spot.seg);
        return r;
    }

    boolean loop(int berth) {
        Cluster track = cluster(berth);
        return track != null && track.seg.end(1) == track.seg.end(-1);
    }

    Cluster cluster(int berth) {
        for (Cluster track : clusters) {
            if (track.idx == berth) return track;
        }
        return null;
    }

    int berth(String name) {
        for (Cluster track : clusters) {
            if (net.berths.get(track.idx).name().equals(name)) return track.idx;
        }
        return -1;
    }

    String place(String station) {
        for (Cluster track : clusters) {
            for (Mark mark : track.marks) {
                if (mark.station != null && mark.name.equals(station)) return track.place;
            }
        }
        for (Cluster track : clusters) {
            if (track.place.equals(station)) return track.place;
        }
        return null;
    }

    static Route route(TrackGraph graph, TravellingPoint nose, GlobalStation station, Set<Long> allowed, int heading) {
        TrackNode node = graph.locateNode(station.edgeLocation.getFirst()),
                b = graph.locateNode(station.edgeLocation.getSecond());
        if (node == null || b == null) return null;
        record W(TrackNode from, TrackNode to, double d, int dir, W prev) {}
        PriorityQueue<W> q = new PriorityQueue<>(Comparator.comparingDouble(W::d));
        if (heading >= 0) {
            q.add(new W(nose.node1, nose.node2, nose.edge.getLength() - nose.position, 1, null));
        }
        if (heading <= 0) q.add(new W(nose.node2, nose.node1, nose.position, -1, null));
        Set<Long> seen = new HashSet<>();
        while (!q.isEmpty()) {
            W w = q.poll();
            if (w.prev != null && (w.from == node && w.to == b || w.from == b && w.to == node)) {
                LinkedList<Couple<TrackNode>> r = new LinkedList<>();
                List<Couple<TrackNode>> all = new ArrayList<>();
                for (W x = w; x != null; x = x.prev) {
                    if (x.prev != null) r.addFirst(Couple.create(x.from, x.to));
                    all.add(0, Couple.create(x.from, x.to));
                }
                return new Route(w.dir, r, all);
            }
            if (!seen.add((long) w.from.getNetId() << 32 | w.to.getNetId())) continue;
            TrackEdge in = graph.getConnectionsFrom(w.from).get(w.to);
            if (in == null) continue;
            for (var e : graph.getConnectionsFrom(w.to).entrySet()) {
                TrackNode n = e.getKey();
                if (n == w.from || !allowed.contains(key(w.to, n)) || !Points.joins(in, e.getValue())) {
                    continue;
                }
                if ((w.to == node && n == b || w.to == b && n == node) && !station.canApproachFrom(n)) {
                    continue;
                }
                q.add(new W(w.to, n, w.d + e.getValue().getLength(), w.dir, w));
            }
        }
        return null;
    }

    record Piece(Seg seg, int sense, double from, double to) {

        double len() {
            return Math.abs(to - from);
        }
    }

    record Road(List<Piece> pieces, Cluster door) {

        double len() {
            double r = 0;
            for (Piece piece : pieces) r += piece.len();
            return r;
        }

        Spot at(double s) {
            double left = s;
            for (int i = 0; i < pieces.size(); i++) {
                Piece piece = pieces.get(i);
                if (left <= piece.len() || i == pieces.size() - 1) {
                    return new Spot(piece.seg, Math.max(0, Math.min(piece.seg.len(), piece.from + piece.sense * left)),
                            piece.sense);
                }
                left -= piece.len();
            }
            throw new IllegalStateException("empty path");
        }

        double[] find(Vec3 v) {
            double best = Double.MAX_VALUE, at = 0, off = 0;
            for (Piece piece : pieces) {
                double near = Double.MAX_VALUE, x = 0;
                for (double q = 0; q <= piece.len(); q++) {
                    double d = far(piece, q, v);
                    if (d < near) {
                        near = d;
                        x = q;
                    }
                }
                if (near < best + 4) {
                    double mid = x;
                    for (double q = Math.max(0, mid - 1); q <= Math.min(piece.len(), mid + 1); q += 0.05) {
                        double d = far(piece, q, v);
                        if (d < near) {
                            near = d;
                            x = q;
                        }
                    }
                }
                if (near < best) {
                    best = near;
                    at = off + x;
                }
                off += piece.len();
            }
            return new double[] {at, Math.sqrt(best)};
        }

        private static double far(Piece piece, double q, Vec3 v) {
            Vec3 a = piece.seg.pos(piece.from + piece.sense * q);

            return Math.abs(a.y - v.y) > 5 ? 1e6 : (a.x - v.x) * (a.x - v.x) + (a.z - v.z) * (a.z - v.z);
        }

        Set<Long> edges() {
            Set<Long> r = new HashSet<>();
            for (Piece piece : pieces) {
                for (int i = 1; i < piece.seg.nodes.size(); i++) {
                    r.add(key(piece.seg.nodes.get(i - 1), piece.seg.nodes.get(i)));
                }
            }
            return r;
        }
    }

    List<Road> roads(Spot from, Set<Integer> through, double length, double limit) {
        record W(Piece p, W prev, double d) {}
        List<Road> r = new ArrayList<>();
        PriorityQueue<W> q = new PriorityQueue<>(Comparator.comparingDouble(W::d));
        Set<String> seen = new HashSet<>();
        q.add(new W(new Piece(from.seg, from.sense, from.at, from.sense > 0 ? from.seg.len() : 0), null, 0));
        while (!q.isEmpty()) {
            W w = q.poll();
            Piece piece = w.p;
            if (!seen.add(System.identityHashCode(piece.seg) + "/" + piece.sense)) continue;
            Cluster door = null;
            for (int i = piece.sense > 0 ? 0 : piece.seg.clusters.size() - 1; door == null && i >= 0
                    && i < piece.seg.clusters.size(); i += piece.sense) {
                Cluster track = piece.seg.clusters.get(i);
                if (((piece.sense > 0 ? track.right : track.left) - piece.from) * piece.sense > 0
                        && !through.contains(track.idx) && track.fit >= length) {
                    door = track;
                }
            }
            double to = door == null ? piece.to : piece.sense > 0 ? door.right : door.left;

            if (!piece.seg.open(piece.from, to, -piece.sense)) continue;
            if (door != null) {
                LinkedList<Piece> l = new LinkedList<>(List.of(new Piece(piece.seg, piece.sense, piece.from, to)));
                for (W x = w.prev; x != null; x = x.prev) l.addFirst(x.p);
                r.add(new Road(List.copyOf(l), door));
                continue;
            }
            if (w.d + piece.len() > limit) continue;
            TrackNode node = piece.seg.end(piece.sense);
            TrackEdge out = piece.seg.edge(-piece.sense, false);
            for (Seg o : ends.getOrDefault(node, List.of())) {
                for (int d : new int[] {1, -1}) {
                    if (o.end(-d) == node && !(o == piece.seg && d == -piece.sense)
                            && Points.joins(o.edge(-d, true), out)) {
                        q.add(new W(new Piece(o, d, d > 0 ? 0 : o.len(), d > 0 ? o.len() : 0), w, w.d + piece.len()));
                    }
                }
            }
        }
        return r;
    }

    // How far to go past a switch: Loconautics stops 4-7 blocks short of a virtual marker.
    static final double ROOM = 12;
    private static final double TURN = 200;

    List<Road> around(List<Spot> starts, double length, double room, Seg seg, double lo, double hi, double[] extra,
            Predicate<Cluster> free, double limit) {
        record W(Piece p, W prev, boolean turn, int goal, double d) {}
        PriorityQueue<W> q = new PriorityQueue<>(Comparator.comparingDouble(W::d));
        Set<String> seen = new HashSet<>();
        record In(Seg seg, int sense, double from, W prev, boolean turn, double d) {}
        ArrayDeque<In> next = new ArrayDeque<>();
        for (Spot spot : starts) next.add(new In(spot.seg, spot.sense, spot.at, null, false, 0));
        while (true) {
            for (In in; (in = next.poll()) != null;) {
                double end = in.sense > 0 ? in.seg.len() : 0;
                int goal = -1;
                if (in.seg == seg) {
                    if (in.sense > 0 && lo >= in.from - 2) {
                        end = lo;
                        goal = 0;
                    }
                    if (in.sense < 0 && hi <= in.from + 2) {
                        end = hi;
                        goal = 1;
                    }
                }
                Piece p = new Piece(in.seg, in.sense, in.from, end);
                double d = in.d + p.len() + (goal < 0 ? 0 : extra[goal]);
                if (d > limit || !in.seg.open(in.from, end, in.sense)) continue;
                boolean no = false;
                for (Cluster track : in.seg.clusters) {
                    no |= Math.min(in.from, end) < track.hi && Math.max(in.from, end) > track.lo && !free.test(track);
                }
                if (!no) q.add(new W(p, in.prev, in.turn, goal, d));
            }
            W w = q.poll();
            if (w == null) return null;
            if (w.goal >= 0) {
                LinkedList<Road> r = new LinkedList<>();
                LinkedList<Piece> l = new LinkedList<>();
                for (W x = w; x != null; x = x.prev) {
                    l.addFirst(x.p);
                    if (x.turn || x.prev == null) {
                        r.addFirst(new Road(List.copyOf(l), null));
                        l.clear();
                    }
                }
                return List.copyOf(r);
            }
            Piece p = w.p;
            if (!seen.add(System.identityHashCode(p.seg) + "/" + p.sense)) continue;
            TrackNode node = p.seg.end(p.sense);
            for (Seg o : ends.getOrDefault(node, List.of())) {
                for (int d : new int[] {1, -1}) {
                    if (o.end(-d) != node || o == p.seg && d == -p.sense
                            || !Points.joins(p.seg.edge(p.sense, true), o.edge(d, false))) {
                        continue;
                    }
                    double in = d > 0 ? 0 : o.len();
                    next.add(new In(o, d, in, w, false, w.d));

                    if (o == seg || o.len() < length + room) continue;
                    double stop = Math.min(length + room, o.len() - 1), at = in + d * stop;
                    boolean no = !o.open(in, at, d);
                    for (Cluster track : o.clusters) {
                        no |= Math.min(in, at) < track.hi && Math.max(in, at) > track.lo && !free.test(track);
                    }
                    if (no) continue;
                    W there = new W(new Piece(o, d, in, at), w, false, -1, w.d + stop);
                    next.add(new In(o, -d, in + d * Math.max(0, stop - length), there, true, w.d + stop + TURN));
                }
            }
        }
    }

    private final Map<String, Double> rounds = new HashMap<>();

    double around(Cluster track, int front, double length) {
        return rounds.computeIfAbsent(track.idx + "/" + front + "/" + Math.round(length), k -> {
            double out = front == 1 ? track.right : track.left, lo = front == 1 ? track.left
                    : track.left + length + 2, hi = front == 1 ? track.right - length - 2 : track.right;
            if (hi <= lo) return Double.POSITIVE_INFINITY;
            List<Road> l = around(List.of(new Spot(track.seg, out, front == 1 ? 1 : -1)), length, ROOM, track.seg, lo,
                    hi,
                    front == 1 ? new double[] {0, Double.POSITIVE_INFINITY}
                        : new double[] {Double.POSITIVE_INFINITY, 0},
                    x -> true, 3000);
            if (l == null) return Double.POSITIVE_INFINITY;
            double r = 1500 + TURN * (l.size() - 1);
            for (Road road : l) r += road.len();
            return r;
        });
    }

    void items(Set<Integer> out, List<Road> l) {
        for (Road road : l) {
            double len = road.len();
            for (double s = 0; s < len; s += 2) items(out, road.at(s), true);
            items(out, road.at(len), true);
        }
    }

    List<Integer> items(Road road) {
        Set<Integer> l = new LinkedHashSet<>(List.of(road.door.idx));
        double len = road.len();
        for (double s = len; s > 0; s -= 2) items(l, road.at(s), true);
        items(l, road.at(0), true);
        return new ArrayList<>(l);
    }
}
