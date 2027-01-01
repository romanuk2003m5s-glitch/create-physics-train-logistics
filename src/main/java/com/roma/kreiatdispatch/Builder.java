package com.roma.kreiatdispatch;

import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.roma.kreiatdispatch.DispatchData.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

/**
 * A wagon belongs to whoever built it.
 */
public final class Builder {

    private record Act(String dimension, Vec3 at, int tick, String name) {}
    private record Born(UUID car, UUID who, String name, boolean split, int until) {}

    private static final Map<UUID, Act> LAST = new HashMap<>();
    private static final List<Born> NEW = new ArrayList<>();
    private static final Map<UUID, Map<Long, Integer>> TAKEN = new HashMap<>();
    private static ServerPlayer presser;
    private static int pressed;
    private static final double NEAR = 48;
    private static final int RECENT = 1200, KEEP = 128;
    private static final double SAME = 0.6;

    static void forget() {
        LAST.clear();
        NEW.clear();
        TAKEN.clear();
        presser = null;
    }

    static void start() {
        NeoForge.EVENT_BUS.addListener((PlayerInteractEvent.RightClickBlock e) -> {
            if (e.getEntity() instanceof ServerPlayer player) {
                LAST.put(player.getUUID(), new Act(player.level().dimension().location().toString(), player.position(),
                        player.server.getTickCount(), player.getScoreboardName()));
            }
        });
    }

    public static void assembles(ServerPlayer player) {
        presser = player;
        pressed = player.server.getTickCount();
    }

    public static void takesApart(ServerPlayer player, BlockPos station) {
        TAKEN.clear();
        for (SableTrain t : SableTrainRegistry.all()) {
            if (t.isGhost() || t.car() == null || t.level() != player.serverLevel()
                    || at(t).distanceTo(Vec3.atCenterOf(station)) > 512) {
                continue;
            }
            Map<Long, Integer> m = Fleet.made(t);
            if (m != null) TAKEN.put(t.id(), m);
        }
    }

    static Vec3 at(SableTrain t) {
        var c = t.car().carriage().center();
        return new Vec3(c.x, c.y, c.z);
    }

    public static void born(SableTrain car) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || !server.isSameThread()) return;
        String by = StackWalker.getInstance().walk(q -> q.map(StackWalker.StackFrame::getClassName)
                .filter(n -> n.contains(".loconautics.") && !n.endsWith("SableTrainRegistry"))
                .findFirst()
                .orElse(""));
        boolean split = by.endsWith("SubLevelSplitWatcher");
        if (!split && !by.endsWith("StationAssembly") && !by.endsWith("AssembledBogeyTrains")
                && !by.endsWith("SableTrainSpawner")) {
            return;
        }
        ServerPlayer player = presser != null && pressed == server.getTickCount() ? presser : null;
        NEW.add(new Born(car.id(), player == null ? null : player.getUUID(), player == null ? ""
                : player.getScoreboardName(), split, server.getTickCount() + 200));
    }

    public static void gone(UUID car) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || !server.isSameThread()) return;
        Map<Long, Integer> made = TAKEN.remove(car);
        SableTrain t = SableTrainRegistry.get(car);
        DispatchData d = Service.data();
        if (made == null || t == null || t.car() == null || d == null) return;
        UUID o = Fleet.owner(d, car);
        if (o == null) return;
        CarRec c = d.cars.getOrDefault(car, new CarRec());
        if (c.owner == null) {
            c.owner = o;
            TrainRec r = Service.rec(car);
            c.ownerName = r == null ? "" : r.ownerName;
        }
        TrainRec r = d.trains.get(car);
        if (r != null) c.name = r.name;
        d.cars.remove(car);
        d.gone.add(new Gone(c, t.level().dimension().location().toString(), at(t), made));
        while (d.gone.size() > KEEP) d.gone.remove(0);
        d.setDirty();
    }

    static void tick(MinecraftServer server, DispatchData data) {
        int now = server.getTickCount();
        for (Iterator<Born> it = NEW.iterator(); it.hasNext();) {
            Born born = it.next();
            SableTrain t = SableTrainRegistry.get(born.car);
            Map<Long, Integer> made = t == null || t.isGhost() || t.car() == null ? null : Fleet.made(t);
            if (made == null) {
                if (t == null || now > born.until) it.remove();
                continue;
            }
            it.remove();
            CarRec had = data.cars.get(born.car);
            if (had != null && had.owner != null) continue;
            settle(data, t, made, born, now);
            data.setDirty();
        }

        if (now % 200 == 7) {
            for (TrainRec train : data.trains.values()) {
                for (UUID u : train.cars) {
                    CarRec c = Fleet.rec(data, u);
                    if (c.owner != null) continue;
                    c.owner = train.owner;
                    c.ownerName = train.ownerName;
                    data.setDirty();
                }
            }
        }
    }

    private static void settle(DispatchData data, SableTrain car, Map<Long, Integer> made, Born born, int now) {
        own(data, car, made, born, now);
        Fleet.meet(data, car.id(), made);
    }

    private static void own(DispatchData data, SableTrain t, Map<Long, Integer> made, Born born, int now) {
        String dim = t.level().dimension().location().toString();
        Vec3 at = at(t);
        if (!born.split) {
            Gone best = null;
            for (Gone g : data.gone) {
                if (g.dimension().equals(dim) && g.at().distanceTo(at) < NEAR && alike(g.made(), made) >= SAME
                        && (best == null || g.at().distanceTo(at) < best.at().distanceTo(at))) {
                    best = g;
                }
            }
            if (best != null) {
                data.gone.remove(best);
                data.cars.put(t.id(), best.rec());
                Service.LOG.info("Wagon rebuilt, same owner as before: {}", best.rec().ownerName);
                return;
            }
        } else {
            SableTrain near = null;
            for (SableTrain x : SableTrainRegistry.all()) {
                if (x != t && x.car() != null && x.level() == t.level() && Fleet.owner(data, x.id()) != null
                        && at(x).distanceTo(at) < NEAR
                        && (near == null || at(x).distanceTo(at) < at(near).distanceTo(at))) {
                    near = x;
                }
            }
            CarRec of = near == null ? null : data.cars.get(near.id());
            if (of != null && of.owner != null) {
                CarRec c = Fleet.rec(data, t.id());
                c.owner = of.owner;
                c.ownerName = of.ownerName;
                return;
            }
        }
        UUID who = born.who;
        String name = born.name;
        if (who == null) {
            int last = now - RECENT;
            for (var e : LAST.entrySet()) {
                if (e.getValue().tick > last && e.getValue().dimension.equals(dim)
                        && e.getValue().at.distanceTo(at) < NEAR) {
                    last = e.getValue().tick;
                    who = e.getKey();
                    name = e.getValue().name;
                }
            }
        }
        if (who == null) return;
        CarRec c = Fleet.rec(data, t.id());
        c.owner = who;
        c.ownerName = name;
        Service.LOG.info("New wagon, owner: {}", name);
    }

    private static double alike(Map<Long, Integer> a, Map<Long, Integer> b) {
        long same = 0, x = 0, y = 0;
        for (var e : a.entrySet()) {
            x += e.getValue();
            same += Math.min(e.getValue(), b.getOrDefault(e.getKey(), 0));
        }
        for (int n : b.values()) y += n;
        return same / (double) Math.max(1, Math.max(x, y));
    }

    private Builder() {}
}
