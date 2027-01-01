package com.roma.kreiatdispatch;

import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.station.TrainStations;
import com.roma.kreiatdispatch.DispatchData.*;
import com.roma.kreiatdispatch.Signal.Aspect;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackNode;
import java.util.*;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

final class Lights {
    private static final double SIDE = 7, UP = 4, SEE = 200;
    private static final int DEEP = 12;

    static final class Place {
        TrackMap map;
        Direction facing;
        TrackMap.Spot spot;
    }

    private static TrackMap mine;
    private static Set<Integer> busy = Set.of();
    private static int at = -1, looked = -1;

    static void forget() {
        mine = null;
        busy = Set.of();
        at = looked = -1;
    }

    static BlockState show(ServerLevel level, BlockPos pos, BlockState state, Signal.Kind kind, Place place) {
        TrackMap m = Control.map();
        if (m == null || Service.data().trains.isEmpty()) return state.setValue(Signal.ASPECT, Aspect.OFF);
        Direction side = state.getValue(Signal.FACING);
        if (place.map != m || place.facing != side) {
            if (looked == level.getServer().getTickCount()) return state;
            looked = level.getServer().getTickCount();
            place.spot = find(m, level, pos, side);
            place.map = m;
            place.facing = side;
        }
        TrackMap.Spot x = place.spot;
        if (x == null) return state.setValue(Signal.ASPECT, Aspect.OFF);
        if (kind == Signal.Kind.ALARM) {
            return state.setValue(Signal.ASPECT, Litter.ahead(m, x, SEE) ? Aspect.RED : Aspect.OFF);
        }
        refresh(m, level.getServer().getTickCount());
        if (kind == Signal.Kind.FORK) {
            TrackMap.Spot[] to = m.fork(x);
            if (to != null) return fork(m, state.setValue(Signal.LEFT, to[2] != null), x, to);
        }
        int n = granted(m, x, null);
        if (n < 0) n = look(m, x.seg(), x.sense(), x.at(), true, 0, 0);
        return state.setValue(Signal.ASPECT, kind == Signal.Kind.SHUNT && n > 0 ? Aspect.GREEN : of(n));
    }

    private static Aspect of(int n) {
        return n <= 0 ? Aspect.RED : n == 1 ? Aspect.YELLOW : Aspect.GREEN;
    }

    private static BlockState fork(TrackMap map, BlockState state, TrackMap.Spot spot, TrackMap.Spot[] to) {
        int a = granted(map, spot, to[0].seg()), b = granted(map, spot, to[1].seg());
        if (a < 0 && b < 0) {
            int near = until(map, spot);
            a = near < 0 ? 0 : look(map, to[0].seg(), to[0].sense(), to[0].at(), false, near, 1);
            b = near < 0 ? 0 : look(map, to[1].seg(), to[1].sense(), to[1].at(), false, near, 1);
        }
        return state.setValue(Signal.ASPECT, a > 0 ? of(a) : b > 0 ? Aspect.SIDE : Aspect.RED);
    }

    private static void refresh(TrackMap map, int now) {
        if (mine == map && at >= 0 && now - at < 5 && now >= at) return;
        mine = map;
        at = now;
        busy = Control.busy();
        Litter.on(map, busy);
    }

    private static int granted(TrackMap map, TrackMap.Spot x, TrackMap.Seg to) {
        for (TrainRec t : Service.data().trains.values()) {
            if (t.legs.isEmpty() || !Control.placed(t.train)) continue;
            SableTrain car = Loco.train(t.train);
            var nose = car == null ? null : TrainStations.nosePoint(car);
            if (nose == null || nose.edge == null) continue;
            List<Couple<TrackNode>> way = Points.rails(car);
            int from = -1, hit = -1;
            for (int i = 0; i < way.size() && hit < 0; i++) {
                TrackNode node = way.get(i).getFirst(), b = way.get(i).getSecond();
                if (from < 0 && (node == nose.node1 && b == nose.node2 || node == nose.node2 && b == nose.node1)) {
                    from = i;
                }
                if (from < 0) continue;
                TrackMap.Spot q = map.spot(node, b,
                        i > from ? 0 : node == nose.node1 ? nose.position : nose.edge.getLength() - nose.position);
                TrackEdge e = x.seg().graph.getConnectionsFrom(node).get(b);
                if (q == null || e == null || q.seg() != x.seg() || q.sense() != x.sense()) continue;
                double left = (x.at() - q.at()) * q.sense();
                if (left < 0 || left > e.getLength() + .01) continue;
                TrackMap.Spot end = map.spot(node, b, e.getLength());
                if (end != null && (end.at() - x.at()) * q.sense() >= -.01) hit = i;
            }
            if (hit < 0) continue;
            if (to != null) {
                boolean there = false;
                for (int i = hit; i < way.size() && !there; i++) {
                    TrackMap.Spot q = map.spot(way.get(i).getFirst(), way.get(i).getSecond(), 0);
                    if (q == null || q.seg() == x.seg()) continue;
                    if (q.seg() != to) break;
                    there = true;
                }
                if (!there) continue;
            }
            List<Integer> his = Control.items(t.train);
            Set<Integer> on = new HashSet<>();
            map.items(on, x, false);
            int i = 0, n = entry(x) ? 1 : 0;
            while (i < his.size() && !on.contains(his.get(i))) i++;
            for (i++; i < his.size(); i++) {
                if (his.get(i) < TrackMap.RES) n++;
            }
            return Math.max(1, Math.min(2, n));
        }
        return -1;
    }

    private static boolean entry(TrackMap.Spot spot) {
        TrackMap.Cluster track = spot.seg().in(spot.at());
        return track != null
                && Math.abs((spot.sense() > 0 ? track.hi : track.lo) - spot.at()) > (track.hi - track.lo) / 2
                && ((spot.sense() > 0 ? track.hi : track.lo) - spot.at()) * spot.sense() > 0;
    }

    private static int until(TrackMap map, TrackMap.Spot spot) {
        int got = 0;
        for (int i : map.ahead(spot, entry(spot))) {
            if (busy.contains(i)) return -1;
            if (i < TrackMap.RES) got++;
        }
        return Math.min(1, got);
    }

    private static int look(TrackMap map, TrackMap.Seg g, int sense, double from, boolean first, int got, int deep) {
        TrackMap.Spot spot = new TrackMap.Spot(g, from, sense);
        for (int i : map.ahead(spot, !first || entry(spot))) {
            if (busy.contains(i)) return got;
            if (i < TrackMap.RES && ++got >= 2) return 2;
        }
        int best = got;
        if (deep < DEEP) {
            for (TrackMap.Spot n : map.next(spot)) {
                best = Math.max(best, look(map, n.seg(), n.sense(), n.at(), false, got, deep + 1));
            }
        }
        return best;
    }

    private static TrackMap.Spot find(TrackMap map, ServerLevel level, BlockPos p, Direction side) {
        TrackMap.Spot spot = null;
        double best = Double.POSITIVE_INFINITY, px = p.getX() + .5, pz = p.getZ() + .5;
        for (TrackMap.Seg seg : map.segs()) {
            if (seg.nodes.get(0).getLocation().getDimension() == level.dimension()) {
                for (double x = 0; x <= seg.len(); x += 1) {
                    Vec3 v = seg.pos(x);
                    double dx = v.x - px, dz = v.z - pz, d = Math.hypot(dx, dz);
                    if (d > SIDE || Math.abs(v.y - p.getY()) > UP) continue;
                    Vec3 a = seg.pos(Math.max(0, x - 1)), b = seg.pos(Math.min(seg.len(), x + 1));
                    double tx = b.x - a.x, tz = b.z - a.z, n = Math.hypot(tx, tz);
                    if (n < 1e-6) continue;
                    double along = (tx * side.getStepX() + tz * side.getStepZ()) / n;
                    if (Math.abs(along) < .6) continue;
                    int sense = along < 0 ? 1 : -1;

                    double right = (dx * -tz + dz * tx) * sense / n;
                    double cost = d + (right > 0 ? 1.5 : 0);
                    if (cost < best) {
                        best = cost;
                        spot = new TrackMap.Spot(seg, x, sense);
                    }
                }
            }
        }
        return spot;
    }

    private Lights() {}
}
