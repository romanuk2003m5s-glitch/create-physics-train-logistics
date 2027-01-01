package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.content.schedule.SchedulePath;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.roma.kreiatdispatch.mixin.RuntimeAccessor;
import com.simibubi.create.content.trains.graph.TrackNode;
import java.util.*;
import net.createmod.catnip.data.Couple;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.common.world.chunk.TicketController;

/**
 * Keeps the WHOLE train and the way ahead loaded.
 */
final class TrainChunks {
    private static final double AHEAD = 192;
    private static final int KEEP_TICKS = 100;
    private static TicketController controller;

    private record Held(ServerLevel level, Map<Long, Long> until) {}

    private static final Map<UUID, Held> HELD = new HashMap<>();

    static void register(RegisterTicketControllersEvent e) {
        controller = new TicketController(KreiatDispatch.id("train"), (level, helper) -> {
            for (UUID u : new ArrayList<>(helper.getEntityTickets().keySet())) helper.removeAllTickets(u);
        });
        e.register(controller);
    }

    static void forget() {
        HELD.clear();
    }

    static long[] hold(ServerLevel level, UUID train, Set<Long> want) {
        Held held = HELD.get(train);
        if (held != null && held.level != level) {
            release(train);
            held = null;
        }
        if (held == null) HELD.put(train, held = new Held(level, new HashMap<>()));
        long now = level.getServer().getTickCount();
        for (long c : want) {
            if (held.until.put(c, now + KEEP_TICKS) == null) force(level, train, c, true);
        }
        for (var it = held.until.entrySet().iterator(); it.hasNext();) {
            var e = it.next();
            if (e.getValue() < now) {
                force(level, train, e.getKey(), false);
                it.remove();
            }
        }
        long[] r = new long[held.until.size()];
        int i = 0;
        for (long c : held.until.keySet()) r[i++] = c;
        return r;
    }

    static void release(UUID train) {
        Held held = HELD.remove(train);
        if (held != null) {
            for (long c : held.until.keySet()) force(held.level, train, c, false);
        }
    }

    private static void force(ServerLevel level, UUID train, long c, boolean add) {
        controller.forceChunk(level, train, ChunkPos.getX(c), ChunkPos.getZ(c), add, true);
    }

    static Set<Long> wanted(SableTrain lead, List<SableTrain> cars) {
        Set<Long> r = new HashSet<>();
        for (SableTrain c : cars) {
            var p = c.car().carriage().center();
            if (p != null) around(r, p.x, p.z);

            var sub = Loco.body(c);
            if (sub != null) {
                var q = sub.logicalPose().position();
                around(r, q.x(), q.z());
            }
        }
        SableScheduleRuntime runtime = SableScheduleRuntime.forConsist(lead);
        if (runtime == null || runtime.train() == null) return r;
        SchedulePath path = ((RuntimeAccessor) (Object) runtime).kreiat$path();
        if (path == null || path.route() == null || path.route().isEmpty()) return r;

        List<Couple<TrackNode>> route = path.route();
        double best = Double.MAX_VALUE;
        int from = 0;
        Vec3 head = null;
        for (SableTrain c : cars) {
            var p = c.car().carriage().center();
            if (p == null) continue;
            Vec3 v = new Vec3(p.x, p.y, p.z);
            for (int i = 0; i < route.size(); i++) {
                double d = at(route.get(i).getSecond()).distanceToSqr(v);

                if (d < 1600 ? i > from || best >= 1600 : best >= 1600 && d < best) {
                    best = d;
                    from = i;
                    head = v;
                }
            }
        }
        if (head == null) return r;
        Vec3 prev = head;
        double left = AHEAD;
        for (int i = from; i < route.size() && left > 0; i++) {
            Vec3 to = at(route.get(i).getSecond());
            double len = to.distanceTo(prev);
            for (double s = 0; s < Math.min(len, left); s += 12) {
                around(r, prev.x + (to.x - prev.x) * s / len, prev.z + (to.z - prev.z) * s / len);
            }
            left -= len;
            prev = to;
        }
        return r;
    }

    private static Vec3 at(TrackNode node) {
        return node.getLocation().getLocation();
    }

    private static void around(Set<Long> r, double x, double z) {
        int cx = (int) Math.floor(x) >> 4, cz = (int) Math.floor(z) >> 4;
        for (int i = -1; i <= 1; i++) {
            for (int j = -1; j <= 1; j++) r.add(ChunkPos.asLong(cx + i, cz + j));
        }
    }
}
