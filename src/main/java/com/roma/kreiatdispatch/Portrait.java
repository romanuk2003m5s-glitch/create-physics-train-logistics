package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.sable.SubLevelBlocks;
import com.lycoris.loconautics.trainphysics.SableTrain;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.joml.Vector3d;

/**
 * The real look of the locomotive and helper wagons for the screens.
 */
public final class Portrait {
    private static final int KEEP = 100, DEEP = 40, HEAVY = 6000, MOST = 3;

    public record Cell(BlockPos at, BlockState state, CompoundTag tag) {}

    public record Look(UUID train, boolean one, long stamp, int car, int cars, Direction front, float rail, float side,
            List<Cell> cells) implements CustomPacketPayload {
        static final Type<Look> TYPE = new Type<>(KreiatDispatch.id("look"));
        static final StreamCodec<RegistryFriendlyByteBuf, Look> CODEC = StreamCodec.of(Look::write, Look::read);

        @Override
        public Type<Look> type() {
            return TYPE;
        }

        private static void write(FriendlyByteBuf buf, Look look) {
            buf.writeUUID(look.train);
            buf.writeBoolean(look.one);
            buf.writeLong(look.stamp);
            buf.writeVarInt(look.car);
            buf.writeVarInt(look.cars);
            buf.writeEnum(look.front);
            buf.writeFloat(look.rail);
            buf.writeFloat(look.side);
            BlockPos pos = look.cells.isEmpty() ? BlockPos.ZERO : look.cells.get(0).at;
            buf.writeBlockPos(pos);
            buf.writeCollection(look.cells, (o, c) -> {
                o.writeByte(c.at.getX() - pos.getX());
                o.writeByte(c.at.getY() - pos.getY());
                o.writeByte(c.at.getZ() - pos.getZ());
                o.writeVarInt(Block.getId(c.state));
                o.writeNbt(c.tag);
            });
        }

        private static Look read(FriendlyByteBuf buf) {
            UUID t = buf.readUUID();
            boolean one = buf.readBoolean();
            long s = buf.readLong();
            int car = buf.readVarInt(), cars = buf.readVarInt();
            Direction f = buf.readEnum(Direction.class);
            float rail = buf.readFloat(), side = buf.readFloat();
            BlockPos pos = buf.readBlockPos();
            return new Look(t, one, s, car, cars, f, rail, side,
                    buf.readList(o -> new Cell(pos.offset(o.readByte(), o.readByte(), o.readByte()),
                        Block.stateById(o.readVarInt()), o.readNbt())));
        }
    }

    public record Want(UUID train, boolean one, long stamp) implements CustomPacketPayload {
        static final Type<Want> TYPE = new Type<>(KreiatDispatch.id("want_look"));
        static final StreamCodec<RegistryFriendlyByteBuf, Want> CODEC = StreamCodec.of((b, x) -> {
            b.writeUUID(x.train);
            b.writeBoolean(x.one);
            b.writeLong(x.stamp);
        }, b -> new Want(b.readUUID(), b.readBoolean(), b.readLong()));

        @Override
        public Type<Want> type() {
            return TYPE;
        }
    }

    public static Consumer<Look> looks = v -> {};

    private record Done(long at, long stamp, List<Look> cars) {}
    private record Key(UUID id, boolean one) {}

    private static final class Job {
        SableTrain near;
        boolean ahead;
        final List<SableTrain> order;
        final List<Look> done = new ArrayList<>();
        final Map<UUID, Long> who = new HashMap<>();
        long hash = 1;

        Job(List<SableTrain> o) {
            order = o;
        }
    }

    private static final Map<Key, Done> READY = new HashMap<>();
    private static final Map<Key, Job> JOBS = new LinkedHashMap<>();

    static void forget() {
        READY.clear();
        JOBS.clear();
    }

    static void register(PayloadRegistrar r) {
        r.playToClient(Look.TYPE, Look.CODEC, (v, c) -> looks.accept(v));
        r.playToServer(Want.TYPE, Want.CODEC, (v, c) -> {
            if (c.player() instanceof ServerPlayer p) want(p, v);
        });
    }

    private static void want(ServerPlayer player, Want v) {
        Key key = new Key(v.train, v.one);
        Done done = READY.get(key);
        if (done != null && Service.time() - done.at < KEEP && Service.time() >= done.at) {
            send(player, done, v.stamp);
            return;
        }
        Job job = JOBS.get(key);
        if (job == null) {
            DispatchData d = Service.data();
            SableTrain t = d == null || !v.one && !d.trains.containsKey(v.train) ? null : Loco.train(v.train);

            if (t == null || t.isGhost()) {
                if (done != null) send(player, done, v.stamp);
                return;
            }
            List<SableTrain> order = new ArrayList<>();
            if (Dock.wheels(t, order).isEmpty()) return;
            if (order.size() > 1 && Loco.numbers(t).getOrDefault(order.get(0).car().subLevelId(), 0) != 1) {
                Collections.reverse(order);
            }

            if (v.one) {
                int i = order.indexOf(t);
                job = new Job(new ArrayList<>(List.of(t)));
                if (order.size() > 1 && i >= 0) {
                    job.ahead = i > 0;
                    job.near = order.get(i > 0 ? i - 1 : 1);
                }
                JOBS.put(key, job);
                job.who.put(player.getUUID(), v.stamp);
                return;
            }
            SableTrain head = order.get(0);
            order.removeIf(c -> !Cab.engines(Loco.body(c)));
            if (order.isEmpty()) order.add(head);
            while (order.size() > MOST) order.remove(order.size() - 1);
            JOBS.put(key, job = new Job(order));
        }
        job.who.put(player.getUUID(), v.stamp);
    }

    private static void send(ServerPlayer player, Done done, long has) {
        if (done.stamp != has) {
            for (Look look : done.cars) PacketDistributor.sendToPlayer(player, look);
        }
    }

    static void tick(MinecraftServer server) {
        long until = System.nanoTime() + 2_000_000;
        while (!JOBS.isEmpty() && System.nanoTime() < until) step(server);
    }

    private static void step(MinecraftServer server) {
        var it = JOBS.entrySet().iterator();
        var e = it.next();
        Job job = e.getValue();
        Look l = null;
        try {
            l = look(e.getKey().id, job);
        } catch (RuntimeException error) {
            Service.LOG.warn("Could not capture the look of a wagon", error);
        }

        if (l == null) {
            it.remove();
            return;
        }
        job.done.add(l);
        if (job.done.size() < job.order.size()) return;
        it.remove();
        List<Look> all = new ArrayList<>();
        for (Look x : job.done) {
            all.add(new Look(x.train, e.getKey().one, job.hash, x.car, x.cars, x.front, x.rail, x.side, x.cells));
        }
        Done d = new Done(Service.time(), job.hash, all);
        READY.put(e.getKey(), d);
        job.who.forEach((u, stamp) -> {
            ServerPlayer player = server.getPlayerList().getPlayer(u);
            if (player != null) send(player, d, stamp);
        });
    }

    private static Vector3d center(SableTrain t) {
        var c = t.car().carriage();
        var a = c.leadingPos();
        var b = c.trailingPos();
        return new Vector3d((a.x + b.x) / 2, (a.y + b.y) / 2, (a.z + b.z) / 2);
    }

    private static Look look(UUID train, Job job) {
        int n = job.done.size();
        SableTrain t = job.order.get(n);
        ServerSubLevel sub = Loco.body(t);
        if (sub == null || t.car().carriage().leadingPos() == null || t.car().carriage().trailingPos() == null) {
            return null;
        }

        Vector3d way = center(t);
        if (job.near != null) {
            way = job.ahead ? center(job.near).sub(way) : way.sub(center(job.near));
        } else if (n > 0) {
            way = center(job.order.get(n - 1)).sub(way);
        } else if (job.order.size() > 1) {
            way.sub(center(job.order.get(1)));
        } else {
            var a = t.car().carriage().leadingPos();
            var b = t.car().carriage().trailingPos();
            way = new Vector3d(a.x - b.x, a.y - b.y, a.z - b.z);
        }
        sub.logicalPose().orientation().transformInverse(way);
        Direction front = Math.abs(way.x) > Math.abs(way.z) ? way.x > 0 ? Direction.EAST : Direction.WEST : way.z > 0
                ? Direction.SOUTH : Direction.NORTH;

        int nx = front.getStepZ(), nz = -front.getStepX();
        Map<BlockPos, BlockState> all = new HashMap<>();
        SubLevelBlocks.forEachBlock(sub, (p, s) -> {
            if (s.isAir()) return true;
            BlockPos pos = p.immutable();
            all.put(pos, s);
            return true;
        });
        if (all.isEmpty()) return null;
        var level = sub.getLevel();
        List<Cell> r = new ArrayList<>();
        Vector3d mid = sub.logicalPose().transformPositionInverse(center(t));
        BlockPos any = BlockPos.containing(mid.x, mid.y, mid.z);

        BlockPos to = new BlockPos(nx, 0, nz);
        Set<BlockPos> seen = new HashSet<>();
        Map<BlockPos, BlockPos> near = new HashMap<>();
        for (BlockPos pos : all.keySet()) {
            near.merge(new BlockPos(nx != 0 ? 0 : pos.getX(), pos.getY(), nz != 0 ? 0 : pos.getZ()), pos,
                    (a, b) -> deep(a, to) >= deep(b, to) ? a : b);
        }
        for (BlockPos pos : near.values()) {
            for (int k = 0; k < DEEP; k++, pos = pos.subtract(to)) {
                BlockState state = all.get(pos);
                if (state == null) continue;
                seen.add(pos);
                if (state.isSolidRender(level, pos)) break;
            }
        }
        List<BlockPos> order = new ArrayList<>(seen);
        order.sort(null);
        for (BlockPos pos : order) {
            BlockState state = all.get(pos);
            BlockEntity be = state.hasBlockEntity() ? level.getBlockEntity(pos) : null;
            CompoundTag tag = be == null ? null : be.getUpdateTag(level.registryAccess());
            if (tag != null && (tag.isEmpty() || tag.sizeInBytes() > HEAVY)) tag = null;
            r.add(new Cell(pos, state, tag));
            job.hash = job.hash * 31 + pos.subtract(any).hashCode() * 17L + Block.getId(state);

            if (tag != null && tag.contains("Material")) {
                job.hash = job.hash * 31 + tag.get("Material").hashCode();
            }
            if (tag != null && tag.contains("material_data")) {
                job.hash = job.hash * 31 + tag.get("material_data").hashCode();
            }
        }
        return new Look(train, false, 0, n, job.order.size(), front, (float) mid.y,
                (float) (front.getStepX() != 0 ? mid.z : mid.x), r);
    }

    private static int deep(BlockPos pos, BlockPos to) {
        return pos.getX() * to.getX() + pos.getY() * to.getY() + pos.getZ() * to.getZ();
    }

    private Portrait() {}
}
