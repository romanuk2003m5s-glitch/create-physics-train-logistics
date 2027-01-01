package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.knuckle.KnuckleBlockEntity;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.roma.kreiatdispatch.DispatchData.*;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.lang.reflect.Method;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.Property;
import org.joml.Vector3d;

/**
 * Coupling on a curve: the knuckles are offset sideways, but the joints are already at working distance.
 */
final class Hooks {
    // The joints of coupled knuckles are 2 apart; from this distance Loconautics closes the gap smoothly by itself.
    private static final double REACH = 2.35, TILT = 0.4;
    private static Method be, sub;
    private static boolean broken;

    static boolean apart(Object a, Object b) {
        if (sub == null || broken) return false;
        try {
            SableTrain x = SableTrainRegistry.bySubLevel(((ServerSubLevel) sub.invoke(a)).getUniqueId()),
                    y = SableTrainRegistry.bySubLevel(((ServerSubLevel) sub.invoke(b)).getUniqueId());
            TrainRec train = x == null ? null : Service.rec(x.id()), o = y == null ? null : Service.rec(y.id());

            if (x != null && y != null && (train == null) != (o == null)) {
                TrainRec p = train != null ? train : o;
                UUID w = train != null ? y.id() : x.id();
                return !p.trouble.equals("player")
                        && Service.data().wagons.values().stream().anyMatch(g -> g.cars.contains(w))
                        && !ours(x.car().subLevelId(), y.car().subLevelId());
            }

            return train != null && o != null && train != o && !Rescue.pair(train, o) && !Rescue.pair(o, train)
                    && !train.trouble.equals("player") && !o.trouble.equals("player");
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    static boolean mates(Object a, Object b) {
        if (broken) return false;
        try {
            if (be == null) {
                sub = a.getClass().getDeclaredMethod("sub");
                sub.setAccessible(true);
                be = a.getClass().getDeclaredMethod("be");
                be.setAccessible(true);
            }
            ServerSubLevel x = (ServerSubLevel) sub.invoke(a), y = (ServerSubLevel) sub.invoke(b);
            if (x == y || !ours(x.getUniqueId(), y.getUniqueId())) return false;
            Vector3d[] p = hinge(x, (KnuckleBlockEntity) be.invoke(a)), q = hinge(y, (KnuckleBlockEntity) be.invoke(b));

            return p[1].dot(q[1]) < -0.7 && Math.abs(p[0].y - q[0].y) < TILT && p[0].distance(q[0]) <= REACH;
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken = true;
            Service.LOG.warn("Coupling on curves is not available", e);
            return false;
        }
    }

    private static Vector3d[] hinge(ServerSubLevel s, KnuckleBlockEntity k) {
        Direction side = Direction.NORTH;
        for (Property<?> p : k.getBlockState().getProperties()) {
            if (p instanceof DirectionProperty f) side = k.getBlockState().getValue(f);
        }
        var at = k.getBlockPos();
        Vector3d way = new Vector3d(side.getStepX(), 0, side.getStepZ());
        Vector3d h = new Vector3d(at.getX() + 0.5, at.getY() + 0.4375, at.getZ() + 0.5).sub(way.x / 2, 0, way.z / 2);
        return new Vector3d[] {s.logicalPose().transformPosition(h), s.logicalPose().transformNormal(way)};
    }

    private static boolean ours(UUID a, UUID b) {
        SableTrain car = SableTrainRegistry.bySubLevel(a), y = SableTrainRegistry.bySubLevel(b);
        if (car == null || y == null) return false;
        TrainRec train = Service.rec(car.id()), o = Service.rec(y.id());
        if (train != null && o != null) return Rescue.pair(train, o) || Rescue.pair(o, train);
        if (train == null && o == null) return false;
        TrainRec p = train != null ? train : o;
        WagonRec w = Shunt.joining(p) ? Shunt.wagons(p) : Flip.joining(p) ? Flip.of(p) : null;
        return w != null && w.cars.contains(train != null ? y.id() : car.id());
    }
}
