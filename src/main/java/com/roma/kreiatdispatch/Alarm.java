package com.roma.kreiatdispatch;

import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.roma.kreiatdispatch.DispatchData.TrainRec;
import com.roma.kreiatdispatch.Settings.Key;
import com.simibubi.create.content.contraptions.AbstractContraptionEntity;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.track.ITrackBlock;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.entity.ambient.AmbientCreature;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * What is on the rails ahead: a structure, a player's train, a minecart, a block, a person or an animal.
 */
final class Alarm {
    private static final int EVERY = 9, QUICK = 3, STEP = 2;
    private static final double SECONDS = 10, LEAST = 48, MOST = 260;
    private static final int STANDING = 200, BORED = 1200, TIRED = 300;
    private static final int FEAR = 100;
    private static final int SLOW = 2, SLOWER = 14, FORGET = 1200;
    private static final int TOUCH = 4;

    private record Spot(Object key, double far) {}

    private static final class Memo {
        Vector3d last, way;
        int next, stood, fear, since, until = -STANDING;
        double run;
        final Map<Object, Double> marks = new HashMap<>();
        final Map<UUID, Integer> minds = new HashMap<>();
        int seen;
    }

    private static final Map<UUID, Memo> MEMO = new HashMap<>();

    static void forget() {
        MEMO.clear();
    }

    static void drop(UUID train) {
        MEMO.remove(train);
    }

    static Vector3d way(UUID train) {
        Memo memo = MEMO.get(train);
        return memo == null ? null : memo.way;
    }

    static void sounded(UUID train, int now) {
        Memo memo = MEMO.get(train);
        if (memo != null) memo.fear = now + FEAR;
    }

    static void tick(TrainRec t, SableTrain train, List<SableTrain> cars, int now) {
        int phase = now + Math.floorMod(t.train.hashCode(), EVERY);
        boolean full = phase % EVERY == 0;
        if (!full && phase % QUICK != 0) return;
        Memo memo = MEMO.computeIfAbsent(t.train, k -> new Memo());
        Vector3d c = train.car().carriage().center();
        if (c == null) return;
        if (memo.last == null) memo.last = new Vector3d(c);
        double gone = memo.last.distance(c);
        if (gone > 0.3) {
            if (gone < 50) {
                memo.way = new Vector3d(c).sub(memo.last).normalize();
                memo.run += gone;
            }
            memo.last = new Vector3d(c);
        }

        ServerSubLevel cab = memo.way == null || t.legs.isEmpty() ? null : Loco.body(train);
        Vector3d nose = cab == null ? null : Cab.forward(cab);
        if (nose == null || nose.dot(memo.way) <= 0) {
            memo.marks.clear();
            return;
        }
        double v = Math.abs(train.speed()) * 20, far = Math.max(LEAST, Math.min(MOST, v * SECONDS));
        int near = Settings.get(Key.HORN_FAR);
        List<Vec3> path = ahead(t.train, cars, memo.way, full ? far : near);
        ServerLevel level = train.level();
        Spot spot = path.isEmpty() ? null : find(level, cars, path, Math.min(path.size(), near / STEP),
                v < 1 ? 14 : Double.MAX_VALUE, k -> memo.marks.getOrDefault(k, Double.MAX_VALUE) <= memo.run);
        boolean first = false;
        if (v < 1) {
            memo.marks.clear();
            if (spot == null) {
                memo.stood = 0;
            } else if (now >= memo.next) {
                memo.next = now + (++memo.stood <= 3 ? STANDING : BORED);
                Cab.warn(t);
            }
        } else {
            memo.marks.values().removeIf(x -> memo.run - x > MOST);
            boolean was = memo.marks.values().stream().anyMatch(x -> x > memo.run);
            if (spot != null && (spot.far > TOUCH || !memo.marks.containsKey(spot.key))) {
                memo.marks.merge(spot.key, memo.run + spot.far, Math::max);
            }
            if (memo.marks.values().stream().anyMatch(x -> x > memo.run)) {
                first = !was;
                if (first && now - memo.until > STANDING) memo.since = now;
                memo.until = now;
                if ((now - memo.since) % BORED < TIRED) {
                    Cab.blow(t, now + QUICK + 2);
                    memo.fear = now + FEAR;
                }
            }
        }
        if (memo.fear > now) {
            if (full || first) {
                scare(level, path.subList(0, Math.min(path.size(), (int) (far / 2 / STEP))), memo, now);
            }
        } else if (now - memo.seen > FORGET) memo.minds.clear();
    }

    private static List<Vec3> ahead(UUID id, List<SableTrain> cars, Vector3d way, double reach) {
        return ahead(id, cars, way, reach, false);
    }

    static List<Vec3> ahead(UUID id, List<SableTrain> cars, Vector3d way, double reach, boolean wagon) {
        List<Vec3> r = new ArrayList<>();
        SableTrain lead = null;
        double best = -Double.MAX_VALUE, front = -Double.MAX_VALUE;
        for (SableTrain c : cars) {
            Vector3d p = c.car().carriage().center();
            if (p != null && p.dot(way) > best) {
                best = p.dot(way);
                lead = c;
            }
        }
        ServerSubLevel body = lead == null ? null : Loco.body(lead);
        if (body == null || !wagon && !lead.id().equals(id) || lead.car().carriage().graph() == null) {
            return r;
        }
        var b = body.boundingBox();
        for (int i = 0; i < 4; i++) {
            front = Math.max(front,
                    ((i & 1) == 0 ? b.minX() : b.maxX()) * way.x + ((i & 2) == 0 ? b.minZ() : b.maxZ()) * way.z);
        }
        TrackGraph g = lead.car().carriage().graph();
        TravellingPoint seed = lead.car().carriage().seedPoint();
        if (seed == null || seed.edge == null) return r;
        TravellingPoint p = new TravellingPoint(seed.node1, seed.node2, seed.edge, seed.position, seed.upsideDown);
        Set<Long> rails = Control.railsOf(id);
        boolean[] end = {false};
        TravellingPoint.ITrackSelector pick = (graph, o) -> {
            Map.Entry<TrackNode, TrackEdge> any = o.getSecond().get(0);
            for (var e : o.getSecond()) {
                if (rails.contains(TrackMap.key(e.getValue().node1, e.getValue().node2))) return e;
            }
            end[0] = o.getSecond().size() > 1;
            return any;
        };
        Vec3 at = p.getPosition(g);
        double sign = 1;
        if (p.travel(g, 1, pick) == 0) {
            sign = -1;
        } else {
            Vec3 d = p.getPosition(g).subtract(at);
            if (d.x * way.x + d.z * way.z < 0) sign = -1;
        }
        boolean out = false;
        for (double s = 0; s < reach + 60 && r.size() * STEP < reach && !end[0]; s += STEP) {
            if (Math.abs(p.travel(g, sign * STEP, pick)) < 0.01) break;
            Vec3 x = p.getPosition(g);
            out |= x.x * way.x + x.z * way.z > front + 0.5;
            if (out) r.add(x);
        }
        return r;
    }

    private static Spot find(ServerLevel level, List<SableTrain> cars, List<Vec3> path, int close, double within,
            Predicate<Object> passed) {
        int n = (int) Math.min(path.size(), Math.ceil(within / STEP));
        AABB all = null;
        for (int i = 0; i < n; i++) {
            AABB box = new AABB(path.get(i), path.get(i)).inflate(2, 3, 2);
            all = all == null ? box : all.minmax(box);
        }
        if (all == null) return null;
        Set<UUID> own = new HashSet<>();
        for (SableTrain c : cars) own.add(c.car().subLevelId());
        boolean blocks = Settings.on(Key.HORN_BLOCKS);
        List<SubLevel> bodies = new ArrayList<>();
        for (SubLevel sub : blocks ? SubLevelContainer.getContainer(level).getAllSubLevels() : List.<SubLevel>of()) {
            var b = sub.boundingBox();
            if (own.contains(sub.getUniqueId()) || b.maxX() < all.minX || b.minX() > all.maxX || b.maxZ() < all.minZ
                    || b.minZ() > all.maxZ || b.maxY() < all.minY || b.minY() > all.maxY) {
                continue;
            }
            SableTrain x = SableTrainRegistry.bySubLevel(sub.getUniqueId());

            if ((x == null || !Service.serves(x.id()) && Fleet.left(Service.data(), x.id()) == null)
                    && !passed.test(sub.getUniqueId())) {
                bodies.add(sub);
            }
        }

        for (int i = 0; i < n; i++) {
            Vec3 p = path.get(i);
            for (var e : level.players()) {
                if (counts(e) && onRails(e, p) && !passed.test(e.getUUID()) && !aboard(level, e)) {
                    return new Spot(e.getUUID(), (i + 1) * STEP);
                }
            }
            for (SubLevel sub : bodies) {
                boolean train = SableTrainRegistry.bySubLevel(sub.getUniqueId()) != null;
                if ((train || i < close) && solid(level, sub, p)) {
                    return new Spot(sub.getUniqueId(), (i + 1) * STEP);
                }
            }
        }
        n = Math.min(n, close);
        for (int i = 0; i < n; i++) {
            Vec3 p = path.get(i);
            if (!level.isLoaded(BlockPos.containing(p))) {
                n = i;
                break;
            }
            for (double h = 1.2; blocks && h < 3; h++) {
                BlockPos pos = BlockPos.containing(p.x, p.y + h, p.z);
                var st = level.getBlockState(pos);
                if (!(st.getBlock() instanceof ITrackBlock) && !st.getCollisionShape(level, pos).isEmpty()
                        && !passed.test(pos)) {
                    return new Spot(pos, (i + 1) * STEP);
                }
            }
        }
        for (int i = 0; i < n; i += 8) {
            AABB box = null;
            for (int j = i; j < Math.min(n, i + 8); j++) {
                AABB x = new AABB(path.get(j), path.get(j)).inflate(1.6, 0, 1.6).expandTowards(0, 3, 0);
                box = box == null ? x : box.minmax(x);
            }
            for (Entity entity : level.getEntities((Entity) null, box.inflate(2, 0, 2), Alarm::counts)) {
                for (int j = i; j < Math.min(n, i + 8); j++) {
                    if (onRails(entity, path.get(j)) && !passed.test(entity.getUUID()) && !aboard(level, entity)) {
                        return new Spot(entity.getUUID(), (j + 1) * STEP);
                    }
                }
            }
        }
        return null;
    }

    private static boolean onRails(Entity entity, Vec3 p) {
        return entity.getY() > p.y - 1.5 && entity.getY() < p.y + 3
                && Math.hypot(entity.getX() - p.x, entity.getZ() - p.z) < 1.4 + entity.getBbWidth() / 2;
    }

    private static boolean aboard(ServerLevel level, Entity entity) {
        for (SubLevel sub : SubLevelContainer.getContainer(level).getAllSubLevels()) {
            var b = sub.boundingBox();
            if (entity.getX() < b.minX() - 1 || entity.getX() > b.maxX() + 1 || entity.getZ() < b.minZ() - 1
                    || entity.getZ() > b.maxZ() + 1 || entity.getY() < b.minY() - 1 || entity.getY() > b.maxY() + 2) {
                continue;
            }
            for (double h = 0.2; h < 3; h++) {
                Vector3d q =
                        sub.logicalPose().transformPositionInverse(new Vector3d(entity.getX(), entity.getY() - h,
                            entity.getZ()));
                if (!level.getBlockState(BlockPos.containing(q.x, q.y, q.z)).isAir()) return true;
            }
        }
        return false;
    }

    private static boolean counts(Entity entity) {
        if (entity.isSpectator() || !entity.isAlive() || entity.isPassenger()) return false;

        if (entity instanceof AmbientCreature) return false;
        if (entity instanceof Player) return Settings.on(Key.HORN_PLAYERS);
        if (entity instanceof LivingEntity) return Settings.on(Key.HORN_ANIMALS);
        return Settings.on(Key.HORN_BLOCKS)
                && (entity instanceof VehicleEntity || entity instanceof AbstractContraptionEntity);
    }

    private static boolean solid(ServerLevel level, SubLevel sub, Vec3 p) {
        var b = sub.boundingBox();
        if (p.x < b.minX() - 1 || p.x > b.maxX() + 1 || p.z < b.minZ() - 1 || p.z > b.maxZ() + 1) {
            return false;
        }
        for (double h = 0.05; h < 3; h += 0.7) {
            for (int side = -1; side <= 1; side++) {
                for (int axis = 0; axis < (side == 0 ? 1 : 2); axis++) {
                    Vector3d q = sub.logicalPose().transformPositionInverse(new Vector3d(p.x + (axis == 0 ? side * 0.8
                            : 0), p.y + h, p.z + (axis == 1 ? side * 0.8 : 0)));
                    if (!level.getBlockState(BlockPos.containing(q.x, q.y, q.z)).isAir()) return true;
                }
            }
        }
        return false;
    }

    private static void scare(ServerLevel level, List<Vec3> path, Memo memo, int now) {
        Set<Mob> done = new HashSet<>();
        memo.seen = now;
        for (int i = 0; i < path.size(); i += 8) {
            AABB box = null;
            for (int j = i; j < Math.min(path.size(), i + 8); j++) {
                AABB x = new AABB(path.get(j), path.get(j)).inflate(5, 3, 5);
                box = box == null ? x : box.minmax(x);
            }
            for (PathfinderMob mob : level.getEntitiesOfClass(PathfinderMob.class, box,
                    x -> (x instanceof Animal || x instanceof AbstractVillager) && x.isAlive() && !x.isPassenger()
                        && !x.isNoAi())) {
                if (done.add(mob)) {
                    var r = mob.getRandom();
                    if (now < memo.minds.computeIfAbsent(mob.getUUID(), k -> r.nextDouble() < Settings.share(Key.FLEE)
                            ? now + SLOW + r.nextInt(SLOWER) : Integer.MAX_VALUE)) {
                        continue;
                    }
                    int at = 0;
                    for (int j = 1; j < path.size(); j++) {
                        if (path.get(j)
                                .distanceToSqr(mob.position()) < path.get(at)
                                .distanceToSqr(mob.position())) {
                            at = j;
                        }
                    }
                    Vec3 p = path.get(at), d = path.get(Math.min(path.size() - 1, at + 1))
                            .subtract(path.get(Math.max(0, at - 1)))
                            .multiply(1, 0, 1)
                            .normalize();
                    double side = (mob.getX() - p.x) * -d.z + (mob.getZ() - p.z) * d.x;
                    if (Math.abs(side) > 5 || d.lengthSqr() < 0.5) continue;
                    if (Math.abs(side) < 0.3) side = (mob.getUUID().hashCode() & 1) == 0 ? 1 : -1;
                    run(mob, p, new Vec3(-d.z, 0, d.x).scale(Math.signum(side)));
                }
            }
        }
    }

    private static void run(PathfinderMob mob, Vec3 rail, Vec3 side) {
        var nav = mob.getNavigation();
        if (mob instanceof TamableAnimal pet && pet.isOrderedToSit()) return;
        for (int s = 1; s >= -1; s -= 2) {
            for (int far = 5 + mob.getRandom().nextInt(4); far >= 4; far -= 2) {
                Vec3 to = rail.add(side.scale(s * far));
                Path path = nav.createPath(BlockPos.containing(to.x, mob.getY(), to.z), 1);
                if (path != null && path.canReach()) {
                    nav.moveTo(path, 1.5);
                    return;
                }
            }
        }
        Vec3 to = DefaultRandomPos.getPosAway(mob, 10, 4, rail);
        if (to != null) nav.moveTo(to.x, to.y, to.z, 1.5);
    }
}
