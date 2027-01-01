package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.roma.kreiatdispatch.DispatchData.TrainRec;
import com.roma.kreiatdispatch.Settings.Key;
import com.simibubi.create.content.trains.station.StationBlockEntity;
import com.simibubi.create.content.trains.track.ITrackBlock;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.*;
import org.joml.Vector3d;

/**
 * Clearance: posts, walls and platforms the body would hit.
 */
final class Gauge {
    private static final int TALL = 6, WORK = 60, STILL = 300, EVERY = 40, AFRESH = 1200;
    private static final double STEP = .5, WIDEST = 4, SLACK = .03, TOUCH = .2;

    record Snag(BlockPos pos, Component name, String place) {}

    private static final class Memo {
        Vec3 at;
        int since, seen, told = -AFRESH;
        Snag snag;
    }

    private static final Map<UUID, Memo> MEMOS = new HashMap<>();

    static Snag snag(TrainRec t) {
        Memo memo = MEMOS.get(t.train);
        return memo == null || t.legs.isEmpty() || !t.trouble.isEmpty() ? null : memo.snag;
    }

    static int idle(TrainRec t, int now) {
        Memo memo = MEMOS.get(t.train);
        return memo == null ? 0 : now - memo.since;
    }

    static void watch(TrainRec t, SableTrain x, List<SableTrain> cars, boolean go, int now) {
        var c = x.car().carriage().center();
        if (c == null) return;
        Memo memo = MEMOS.computeIfAbsent(t.train, k -> new Memo());
        boolean gap = now - memo.seen > 5;
        memo.seen = now;
        if (!go || gap || memo.at == null || memo.at.distanceToSqr(c.x, c.y, c.z) >= 1) {
            memo.at = new Vec3(c.x, c.y, c.z);
            memo.since = now;
            memo.snag = null;
            return;
        }
        if (now - memo.since < STILL || (now + t.train.hashCode()) % EVERY != 0) return;
        memo.snag = find(cars);
        if (memo.snag == null || now - memo.told < AFRESH) return;
        memo.told = now;
        Service.LOG.info("Train {}: stuck, blocked by {} at {}", t.name, memo.snag.name.getString(),
                memo.snag.pos.toShortString());
        if (Settings.on(Key.CHAT) && cars.get(0).level() instanceof ServerLevel l
                && l.getServer().getPlayerList().getPlayer(t.owner) instanceof ServerPlayer player) {
            player.sendSystemMessage(Component.translatable("kreiat_dispatch.snag.told", t.name, memo.snag.place,
                    memo.snag.name).withStyle(ChatFormatting.RED));
        }
    }

    private static Snag find(List<SableTrain> cars) {
        for (SableTrain car : cars) {
            ServerSubLevel sub = Loco.body(car);
            if (sub == null) continue;
            var b = sub.boundingBox();
            for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(b.minX() - TOUCH, b.minY() + .1,
                    b.minZ() - TOUCH), BlockPos.containing(b.maxX() + TOUCH, b.maxY(), b.maxZ() + TOUCH))) {
                if (!car.level().isLoaded(pos)) continue;
                BlockState state = car.level().getBlockState(pos);
                if (!solid(state, car.level(), pos)) continue;
                for (AABB box : state.getCollisionShape(car.level(), pos).toAabbs()) {
                    if (touches(sub, box.move(pos))) {
                        return new Snag(pos.immutable(), state.getBlock().getName(),
                                Needs.near(Control.map(), Vec3.atCenterOf(pos)));
                    }
                }
            }
        }
        return null;
    }

    private static boolean solid(BlockState state, Level level, BlockPos pos) {
        return !state.isAir() && !(state.getBlock() instanceof ITrackBlock)
                && !state.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean touches(ServerSubLevel sub, AABB box) {
        double[] lo = {1e9, 1e9, 1e9}, hi = {-1e9, -1e9, -1e9};
        for (int i = 0; i < 8; i++) {
            Vector3d v = sub.logicalPose().transformPositionInverse(new Vector3d((i & 1) == 0 ? box.minX : box.maxX,
                    (i & 2) == 0 ? box.minY : box.maxY, (i & 4) == 0 ? box.minZ : box.maxZ));
            for (int k = 0; k < 3; k++) {
                lo[k] = Math.min(lo[k], v.get(k));
                hi[k] = Math.max(hi[k], v.get(k));
            }
        }
        AABB a = new AABB(lo[0] - TOUCH, lo[1] + .05, lo[2] - TOUCH, hi[0] + TOUCH, hi[1] - .05, hi[2] + TOUCH);
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(a.minX, a.minY, a.minZ),
                BlockPos.containing(a.maxX, a.maxY, a.maxZ))) {
            for (AABB x : sub.getLevel().getBlockState(pos).getCollisionShape(sub.getLevel(), pos).toAabbs()) {
                if (x.move(pos).intersects(a)) return true;
            }
        }
        return false;
    }

    private static final Map<UUID, double[]> CARS = new HashMap<>();
    private static final Deque<SableTrain> QUEUE = new ArrayDeque<>();
    private static double[] reach = new double[TALL];
    private static TrackMap map;
    private static List<TrackMap.Seg> segs = List.of();
    private static int seg;
    private static double at;

    private record Spot(String world, BlockPos pos) {}

    private static final Map<Spot, Component> TIGHT = new LinkedHashMap<>();
    private static final Set<Spot> SEEN = new HashSet<>();

    static void forget() {
        MEMOS.clear();
        CARS.clear();
        QUEUE.clear();
        TIGHT.clear();
        SEEN.clear();
        segs = List.of();
        map = null;
        reach = new double[TALL];
        seg = 0;
        at = 0;
    }

    static void drop(UUID t) {
        MEMOS.remove(t);
    }

    static void tick(MinecraftServer server, DispatchData data) {
        TrackMap m = Control.map();
        if (m == null || Service.starting()) return;
        if (server.getTickCount() % AFRESH == 11 || CARS.isEmpty() && server.getTickCount() % 100 == 11) {
            Set<UUID> all = new HashSet<>();
            QUEUE.clear();
            for (TrainRec t : data.trains.values()) {
                if (Loco.train(t.train) != null) {
                    for (SableTrain car : SableScheduleRuntime.consistCars(Loco.train(t.train))) {
                        QUEUE.add(car);
                        all.add(car.id());
                    }
                }
            }

            if (all.size() > 64) CARS.keySet().retainAll(all);
        }
        if (!QUEUE.isEmpty() && server.getTickCount() % 2 == 0) {
            SableTrain car = QUEUE.poll();
            double[] r = measure(car);
            if (r != null) CARS.put(car.id(), r);
            if (QUEUE.isEmpty()) {
                double[] most = new double[TALL];
                for (double[] x : CARS.values()) {
                    for (int i = 0; i < TALL; i++) most[i] = Math.max(most[i], x[i]);
                }
                if (!Arrays.equals(most, reach)) {
                    reach = most;
                    seg = 0;
                    at = 0;
                    SEEN.clear();
                }
            }
        }
        if (m != map) {
            map = m;
            segs = List.copyOf(m.segs());
            seg = 0;
            at = 0;
            SEEN.clear();
        }
        for (int n = 0; n < WORK && seg < segs.size(); n++) {
            TrackMap.Seg g = segs.get(seg);
            look(server, g, at);
            if ((at += STEP) > g.len()) {
                at = 0;
                seg++;
            }
        }

        if (seg >= segs.size() && !segs.isEmpty()) {
            TIGHT.keySet().removeIf(p -> !SEEN.contains(p));
            SEEN.clear();
            seg = 0;
        }
    }

    private static double[] measure(SableTrain c) {
        ServerSubLevel sub = Loco.body(c);
        var g = c.car().carriage();
        if (sub == null || g.leadingPos() == null || g.trailingPos() == null || g.center() == null) {
            return null;
        }
        var a = g.leadingPos();
        var b = g.trailingPos();
        Vector3d mid = sub.logicalPose()
                .transformPositionInverse(new Vector3d(g.center().x, g.center().y, g.center().z)),
                    way = sub.logicalPose()
                .transformNormalInverse(new Vector3d(a.x - b.x, a.y - b.y, a.z - b.z));
        boolean alongX = Math.abs(way.x) > Math.abs(way.z);
        double middle = alongX ? mid.z : mid.x;
        double[] r = new double[TALL];
        var p = sub.getPlot().getBoundingBox();
        for (BlockPos pos : BlockPos.betweenClosed(p.minX(), p.minY(), p.minZ(), p.maxX(), p.maxY(), p.maxZ())) {
            BlockState state = sub.getLevel().getBlockState(pos);
            if (state.isAir()) continue;
            var v = state.getCollisionShape(sub.getLevel(), pos);
            if (v.isEmpty()) continue;
            AABB box = v.bounds().move(pos);
            double out = Math.max(middle - (alongX ? box.minZ : box.minX), (alongX ? box.maxZ : box.maxX) - middle);
            for (int h = Math.max(0, (int) Math.floor(box.minY - mid.y + .02)); h < TALL
                    && h < box.maxY - mid.y - .02; h++) {
                r[h] = Math.max(r[h], out);
            }
        }

        for (int i = 0; i < TALL; i++) r[i] = Math.floor(r[i] * 10 + .5) / 10;
        return r;
    }

    private static void look(MinecraftServer server, TrackMap.Seg seg, double x) {
        ServerLevel level = server.getLevel(seg.nodes.get(0).getLocation().getDimension());
        if (level == null) return;
        Vec3 p = seg.pos(x), a = seg.pos(Math.max(0, x - .5)), b = seg.pos(Math.min(seg.len(), x + .5));
        double dx = b.x - a.x, dz = b.z - a.z, n = Math.hypot(dx, dz);
        if (n < 1e-6) return;
        dx /= n;
        dz /= n;
        int y = (int) Math.floor(p.y + .01);
        String world = level.dimension().location().toString();
        LevelChunk chunk = null;
        for (int side = -1; side <= 1; side += 2) {
            for (double off = 1; off < WIDEST; off += .9) {
                int bx = (int) Math.floor(p.x - dz * off * side), bz = (int) Math.floor(p.z + dx * off * side);
                if (chunk == null || chunk.getPos().x != bx >> 4 || chunk.getPos().z != bz >> 4) {
                    chunk = level.getChunkSource().getChunkNow(bx >> 4, bz >> 4);
                }
                for (int h = 0; h < TALL; h++) {
                    if (reach[h] <= off - 1.3) continue;
                    BlockPos q = new BlockPos(bx, y + h, bz);

                    Spot spot = new Spot(world, q);
                    if (chunk == null) {
                        if (TIGHT.containsKey(spot)) SEEN.add(spot);
                        continue;
                    }
                    BlockState state = chunk.getBlockState(q);
                    if (!solid(state, level, q)) continue;
                    BlockEntity be = state.hasBlockEntity() ? chunk.getBlockEntity(q) : null;
                    if (be instanceof StationBlockEntity
                            || be != null && (Dock.hatch(be, true) || Dock.hatch(be, false))) {
                        continue;
                    }
                    AABB box = state.getCollisionShape(level, q).bounds().move(q);
                    double near = 9;
                    for (int i = 0; i < 4; i++) {
                        near = Math.min(near, side * (((i & 1) == 0 ? box.minX : box.maxX) - p.x) * -dz
                                + side * (((i & 2) == 0 ? box.minZ : box.maxZ) - p.z) * dx);
                    }
                    if (near < .4 || near >= reach[h] - SLACK) continue;
                    SEEN.add(spot);
                    TIGHT.put(spot, state.getBlock().getName());
                }
            }
        }
    }

    static List<Snag> tight(String world) {
        List<Snag> r = new ArrayList<>();
        TIGHT.forEach((q, name) -> {
            if (q.world.equals(world) && r.stream().noneMatch(x -> x.pos.distSqr(q.pos) < 40 * 40)) {
                r.add(new Snag(q.pos, name, Needs.near(map, Vec3.atCenterOf(q.pos))));
            }
        });
        return r;
    }
}
