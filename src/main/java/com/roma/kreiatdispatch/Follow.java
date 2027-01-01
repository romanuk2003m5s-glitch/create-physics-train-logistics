package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.*;
import java.util.*;

/**
 * At a switch a wagon turns where the wagon ahead of it already is.
 */
public final class Follow {
    private static final double REACH = 64;

    public static Map.Entry<TrackNode, TrackEdge> pick(UUID body, TrackGraph graph, TravellingPoint p, boolean forward,
            List<Map.Entry<TrackNode, TrackEdge>> all, Map.Entry<TrackNode, TrackEdge> now) {
        if (body == null || graph == null || p == null || p.node1 == null || p.node2 == null || all.size() < 2) {
            return now;
        }
        SableTrain t = SableTrainRegistry.bySubLevel(body);
        if (t == null || !Service.serves(t.id())) return now;
        List<TravellingPoint> set = new ArrayList<>();
        for (SableTrain c : SableScheduleRuntime.consistCars(t)) {
            if (c.car() != null) {
                boolean any = false;
                for (var b : c.car().bogeys()) {
                    if (b.rail() != null) {
                        any = true;
                        set.add(b.rail().leading());
                        set.add(b.rail().trailing());
                    }
                }
                if (!any && c.car().carriage() != null) {
                    set.add(c.car().carriage().leading());
                    set.add(c.car().carriage().trailing());
                }
            }
        }
        set.removeIf(q -> q == p || q == null || q.edge == null || q.node1 == null || q.node2 == null);
        TrackNode node = forward ? p.node2 : p.node1;
        Map.Entry<TrackNode, TrackEdge> best = null;
        double least = REACH;
        for (var e : all) {
            double d = ahead(graph, node, e.getKey(), e.getValue(), set, least);
            if (d < least) {
                least = d;
                best = e;
            }
        }
        boolean first = best == null;
        if (first) best = planned(t, forward ? p.node1 : p.node2, node, all);
        if (best == null || best.getKey() == now.getKey()) return now;
        Service.LOG.info("Wagon {}: switch at {}, turning {}", body.toString().substring(0, 4),
                node.getLocation().getLocation(), first ? "as permitted" : "after the wagon ahead");
        return best;
    }

    /**
     * The first bogie goes where it is permitted: for two and a half minutes Loconautics pulls it along the branch
     * taken last time.
     */
    private static Map.Entry<TrackNode, TrackEdge> planned(SableTrain car, TrackNode from, TrackNode node,
            List<Map.Entry<TrackNode, TrackEdge>> all) {
        for (SableTrain c : SableScheduleRuntime.consistCars(car)) {
            var way = Points.rails(c);
            for (int i = 0; i + 1 < way.size(); i++) {
                if (way.get(i).getFirst() == from && way.get(i).getSecond() == node) {
                    for (var e : all) {
                        if (e.getKey() == way.get(i + 1).getSecond()) return e;
                    }
                }
            }
        }
        return null;
    }

    private static double ahead(TrackGraph graph, TrackNode node, TrackNode to, TrackEdge edge,
            List<TravellingPoint> set, double limit) {
        record Step(double d, TrackNode a, TrackNode b, TrackEdge e) {}
        PriorityQueue<Step> q = new PriorityQueue<>(Comparator.comparingDouble(Step::d));
        Set<TrackEdge> seen = new HashSet<>();
        q.add(new Step(0, node, to, edge));
        double r = limit;
        while (!q.isEmpty()) {
            Step step = q.poll();
            if (step.d >= r) break;
            if (!seen.add(step.e)) continue;
            double len = step.e.getLength();
            for (TravellingPoint p : set) {
                boolean same = p.node1 == step.a && p.node2 == step.b;
                if (same || p.node1 == step.b && p.node2 == step.a) {
                    r = Math.min(r, step.d + (same ? p.position : len - p.position));
                }
            }
            for (var n : graph.getConnectionsFrom(step.b).entrySet()) {
                if (n.getKey() != step.a && step.e.canTravelTo(n.getValue())) {
                    q.add(new Step(step.d + len, step.b, n.getKey(), n.getValue()));
                }
            }
        }
        return r;
    }

    private Follow() {}
}
