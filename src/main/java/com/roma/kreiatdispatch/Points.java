package com.roma.kreiatdispatch;

import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.station.TrainStations;
import com.simibubi.create.content.trains.graph.*;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import java.lang.reflect.*;
import java.util.*;
import net.createmod.catnip.data.Couple;
import net.minecraft.world.phys.Vec3;

/**
 * Switches from other mods: Create Simurail and Steam 'n' Rails.
 */
final class Points {
    private static final String SIMURAIL = "com.crystaelix.simurail.content.track_switch.TrackSwitch",
            RAILWAYS = "com.railwayteam.railways.content.switches.TrackSwitch";
    private static final double AHEAD = 200;

    private record Way(UUID station, List<Couple<TrackNode>> rails) {}

    private static final Map<UUID, Way> WAY = new HashMap<>();
    private static final Map<Class<?>, Map<String, AccessibleObject>> PARTS = new HashMap<>();
    private static Method disabled;
    private static boolean looked, broken;

    static void forget() {
        WAY.clear();
        Lights.forget();
    }

    static void drop(UUID train) {
        WAY.remove(train);
    }

    static void way(SableTrain car, UUID station, List<Couple<TrackNode>> rails) {
        WAY.put(car.id(), new Way(station, rails));
    }

    /**
     * Whether the rails join. A Steam 'n' Rails switch closes the side it is not set to, but for us that side is
     * still a way to go.
     */
    static boolean joins(TrackEdge edge, TrackEdge out) {
        if (edge == null || out == null) return false;
        if (edge.canTravelTo(out)) return true;
        if (!closed(edge) && !closed(out) || edge.isInterDimensional() || out.isInterDimensional()) {
            return false;
        }
        return edge.getDirection(false).dot(out.getDirection(true)) > 7 / 8f;
    }

    private static boolean closed(TrackEdge edge) {
        if (!looked) {
            looked = true;
            try {
                disabled =
                        Class.forName("com.railwayteam.railways.mixin_interfaces.ISwitchDisabledEdge").getMethod("isDisabled",
                            TrackEdge.class);
            } catch (ReflectiveOperationException | LinkageError x) {
                disabled = null;
            }
        }
        try {
            return disabled != null && (boolean) disabled.invoke(null, edge);
        } catch (ReflectiveOperationException x) {
            disabled = null;
            return false;
        }
    }

    static List<Couple<TrackNode>> rails(SableTrain car) {
        Way way = WAY.get(car.id());
        return way == null || Control.allowed(car.id(), way.station) == null ? List.of() : way.rails;
    }

    static boolean ahead(SableTrain t) {
        Way w = WAY.get(t.id());
        if (w == null) return true;

        Set<Long> allowed = Control.allowed(t.id(), w.station);
        if (allowed == null) return true;
        var way = w.rails;
        TrackGraph g = t.car().carriage().graph();
        if (broken || g == null) return true;
        var nose = TrainStations.nosePoint(t);
        if (nose == null || nose.edge == null) return true;
        int at = -1;
        for (int i = 0; i < way.size() && at < 0; i++) {
            if (same(way.get(i), nose.node1, nose.node2)) at = i;
        }
        if (at < 0) return true;

        if (at > 0) way.subList(0, at).clear();
        Set<TrackEdgePoint> set = new HashSet<>();
        double left = AHEAD;
        for (int i = 0; i + 1 < way.size() && left > 0; i++) {
            TrackNode node = way.get(i).getFirst(), b = way.get(i).getSecond(), c = way.get(i + 1).getSecond();
            TrackEdge e = g.getConnectionsFrom(node).get(b);
            if (e == null || !allowed.contains(TrackMap.key(b, c))) return true;
            if (i > 0) left -= e.getLength();
            for (TrackEdgePoint trackEdgePoint : List.copyOf(e.getEdgeData().getPoints())) {
                String kind = trackEdgePoint.getClass().getName();
                if (!kind.equals(SIMURAIL) && !kind.equals(RAILWAYS) || !set.add(trackEdgePoint)) continue;
                try {
                    if (!(kind.equals(SIMURAIL) ? simurail(g, trackEdgePoint, node, b, c)
                            : railways(trackEdgePoint, i > 0 ? way.get(i - 1).getFirst() : null, node, b, c))) {
                        return false;
                    }
                } catch (ReflectiveOperationException | RuntimeException x) {
                    broken = true;
                    Service.LOG.warn("Switch levers are not available", x);
                    return true;
                }
            }
        }
        return true;
    }

    static List<Vec3> line(SableTrain t) {
        List<Vec3> r = new ArrayList<>();
        Way way = WAY.get(t.id());
        TrackGraph g = t.car().carriage().graph();
        var nose = TrainStations.nosePoint(t);
        if (way == null || g == null || nose == null || nose.edge == null
                || Control.allowed(t.id(), way.station) == null) {
            return r;
        }
        var st = Control.station(t.id(), way.station);
        int at = -1;
        for (int i = 0; i < way.rails.size() && at < 0; i++) {
            if (same(way.rails.get(i), nose.node1, nose.node2)) at = i;
        }
        for (int i = at; at >= 0 && i < way.rails.size(); i++) {
            TrackNode node = way.rails.get(i).getFirst(), b = way.rails.get(i).getSecond();
            TrackEdge e = g.getConnectionsFrom(node).get(b);
            if (e == null) break;
            double from = i > at ? 0 : nose.node1 == node ? nose.position / e.getLength()
                    : 1 - nose.position / e.getLength(), to = 1;
            if (i == way.rails.size() - 1 && st != null && st.edgeLocation != null) {
                if (st.edgeLocation.getFirst().equals(node.getLocation())
                        && st.edgeLocation.getSecond().equals(b.getLocation())) {
                    to = st.position / e.getLength();
                } else if (st.edgeLocation.getFirst().equals(b.getLocation())
                        && st.edgeLocation.getSecond().equals(node.getLocation())) {
                    to = 1 - st.position / e.getLength();
                }
            }
            if (i == at && to < from) break;
            int n = e.isTurn() ? Math.max(2, (int) Math.ceil(e.getLength() / 3)) : 1;
            for (int k = r.isEmpty() ? 0 : 1; k <= n; k++) {
                r.add(e.getPosition(g, Math.clamp(from + (to - from) * k / n, 0, 1)));
            }
        }
        return r;
    }

    private static boolean same(Couple<TrackNode> c, TrackNode node, TrackNode b) {
        return c.getFirst() == node && c.getSecond() == b || c.getFirst() == b && c.getSecond() == node;
    }

    private static boolean simurail(TrackGraph graph, TrackEdgePoint trackEdgePoint, TrackNode node, TrackNode b,
            TrackNode c) throws ReflectiveOperationException {
        if (!trackEdgePoint.edgeLocation.getFirst().equals(node.getLocation())
                || !trackEdgePoint.edgeLocation.getSecond().equals(b.getLocation())) {
            return true;
        }
        if (!(boolean) method(trackEdgePoint, "isActive").invoke(trackEdgePoint)
                || c.getLocation().equals(method(trackEdgePoint, "getCurrentExit").invoke(trackEdgePoint))) {
            return true;
        }

        for (int i = 0; i < 2; i++) {
            for (String side : new String[] {"straight", "left", "right"}) {
                if (!c.getLocation().equals(field(trackEdgePoint, side + "Exit").get(trackEdgePoint))) {
                    continue;
                }
                Method set = method(trackEdgePoint, "trySetState");
                set.invoke(trackEdgePoint, constant(set.getParameterTypes()[0], side));
                Service.LOG.info("Switch {} set: {}", b.getLocation().getLocation(), side);
                return c.getLocation().equals(method(trackEdgePoint, "getCurrentExit").invoke(trackEdgePoint));
            }
            if (i == 0) method(trackEdgePoint, "updateExits").invoke(trackEdgePoint, graph);
        }

        Object exit = method(trackEdgePoint, "getCurrentExit").invoke(trackEdgePoint);
        return graph.getConnectionsFrom(b).keySet().stream().noneMatch(n -> n != node && n.getLocation().equals(exit));
    }

    private static boolean railways(TrackEdgePoint trackEdgePoint, TrackNode before, TrackNode node, TrackNode b,
            TrackNode c) throws ReflectiveOperationException {
        Object point = method(trackEdgePoint, "getSwitchPoint").invoke(trackEdgePoint);
        TrackNode want = b.getLocation().equals(point) ? c : node.getLocation().equals(point) ? before : null;
        if (want == null
                || want.getLocation().equals(method(trackEdgePoint, "getSwitchTarget").invoke(trackEdgePoint))) {
            return true;
        }
        Object state = method(trackEdgePoint, "getTargetState").invoke(trackEdgePoint, want.getLocation());
        if (state == null) return true;
        boolean done = (boolean) method(trackEdgePoint, "trySetSwitchState").invoke(trackEdgePoint, state);
        if (done) {
            Service.LOG.info("Switch {} set: {}", ((TrackNodeLocation) point).getLocation(), state);
        }
        return done;
    }

    private static Object constant(Class<?> type, String name) {
        for (Object o : type.getEnumConstants()) {
            if (((Enum<?>) o).name().equalsIgnoreCase(name)) return o;
        }
        return null;
    }

    private static Method method(Object o, String name) throws NoSuchMethodException {
        var m = PARTS.computeIfAbsent(o.getClass(), k -> new HashMap<>());
        if (!m.containsKey(name)) {
            for (Method x : o.getClass().getDeclaredMethods()) {
                if (x.getName().equals(name)) {
                    x.setAccessible(true);
                    m.put(name, x);
                }
            }
        }
        if (m.get(name) instanceof Method x) return x;
        throw new NoSuchMethodException(name);
    }

    private static Field field(Object o, String name) throws NoSuchFieldException {
        var m = PARTS.computeIfAbsent(o.getClass(), k -> new HashMap<>());
        if (!m.containsKey(name)) {
            Field f = o.getClass().getDeclaredField(name);
            f.setAccessible(true);
            m.put(name, f);
        }
        return (Field) m.get(name);
    }

    private Points() {}
}
