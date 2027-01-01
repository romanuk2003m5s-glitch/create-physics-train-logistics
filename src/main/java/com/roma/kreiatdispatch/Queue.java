package com.roma.kreiatdispatch;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.roma.kreiatdispatch.DispatchData.*;
import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class Queue {
    public static final int STOP = 0, IN = 1, OUT = 2, LEAVE = 3;
    private static final int MOST = 16;

    public record Point(String place, int act, String good, List<UUID> off) {

        static void write(RegistryFriendlyByteBuf buf, Point point) {
            buf.writeUtf(point.place);
            buf.writeByte(point.act);
            buf.writeUtf(point.good);
            buf.writeCollection(point.off, (o, u) -> o.writeUUID(u));
        }

        static Point read(RegistryFriendlyByteBuf buf) {
            return new Point(buf.readUtf(), buf.readByte(), buf.readUtf(), buf.readList(o -> o.readUUID()));
        }
    }

    public record Ask(Optional<UUID> loco, boolean move, List<UUID> cars, int minutes,
            List<Point> points) implements CustomPacketPayload {
        static final Type<Ask> TYPE = new Type<>(KreiatDispatch.id("queue"));
        static final StreamCodec<RegistryFriendlyByteBuf, Ask> CODEC = StreamCodec.of((b, x) -> {
            b.writeOptional(x.loco, (o, u) -> o.writeUUID(u));
            b.writeBoolean(x.move);
            b.writeCollection(x.cars, (o, u) -> o.writeUUID(u));
            b.writeVarInt(x.minutes + 1);
            b.writeVarInt(x.points.size());
            for (Point point : x.points) Point.write(b, point);
        }, b -> {
            Optional<UUID> loco = b.readOptional(o -> o.readUUID());
            boolean move = b.readBoolean();
            List<UUID> cars = b.readList(o -> o.readUUID());
            int minutes = b.readVarInt() - 1;
            List<Point> l = new ArrayList<>();
            for (int n = Math.min(64, b.readVarInt()); n > 0; n--) l.add(Point.read(b));
            return new Ask(loco, move, cars, minutes, l);
        });

        @Override
        public Type<Ask> type() {
            return TYPE;
        }
    }

    public record Row(UUID id, Component why, List<Way.Halt> way) {

        static void write(RegistryFriendlyByteBuf buf, Row row) {
            buf.writeUUID(row.id);
            ComponentSerialization.STREAM_CODEC.encode(buf, row.why);
            buf.writeVarInt(row.way.size());
            for (Way.Halt halt : row.way) Way.Halt.write(buf, halt);
        }

        static Row read(RegistryFriendlyByteBuf buf) {
            UUID id = buf.readUUID();
            Component why = ComponentSerialization.STREAM_CODEC.decode(buf);
            List<Way.Halt> l = new ArrayList<>();
            for (int n = buf.readVarInt(); n > 0; n--) l.add(Way.Halt.read(buf));
            return new Row(id, why, l);
        }
    }

    static final class Task {
        UUID id = UUID.randomUUID(), loco;
        Fleet.Who owner;
        boolean move;
        final List<UUID> cars = new ArrayList<>();
        int minutes;
        final List<Point> points = new ArrayList<>();
        Component why = Component.empty();
        boolean odd;

        List<String> goods() {
            return points.stream().filter(p -> p.act == IN || p.act == OUT).map(Point::good).distinct().toList();
        }

        CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Id", id);
            if (loco != null) tag.putUUID("Loco", loco);
            tag.putUUID("Owner", owner.id());
            tag.putString("OwnerName", owner.name());
            tag.putBoolean("Move", move);
            tag.putInt("Minutes", minutes);
            tag.put("Cars", ids(cars));
            ListTag listTag = new ListTag();
            for (Point point : points) {
                CompoundTag q = new CompoundTag();
                q.putString("Place", point.place);
                q.putInt("Act", point.act);
                q.putString("Good", point.good);
                q.put("Off", ids(point.off));
                listTag.add(q);
            }
            tag.put("Points", listTag);
            return tag;
        }

        static Task load(CompoundTag tag) {
            Task task = new Task();
            task.id = tag.getUUID("Id");
            if (tag.hasUUID("Loco")) task.loco = tag.getUUID("Loco");
            task.owner = new Fleet.Who(tag.getUUID("Owner"), tag.getString("OwnerName"));
            task.move = tag.getBoolean("Move");
            task.minutes = tag.getInt("Minutes");
            task.cars.addAll(ids(tag.getList("Cars", Tag.TAG_INT_ARRAY)));
            for (Tag e : tag.getList("Points", Tag.TAG_COMPOUND)) {
                CompoundTag q = (CompoundTag) e;
                task.points.add(new Point(q.getString("Place"), q.getInt("Act"), q.getString("Good"),
                        ids(q.getList("Off", Tag.TAG_INT_ARRAY))));
            }
            return task;
        }

        private static ListTag ids(Collection<UUID> l) {
            ListTag listTag = new ListTag();
            for (UUID u : l) listTag.add(NbtUtils.createUUID(u));
            return listTag;
        }

        private static List<UUID> ids(ListTag listTag) {
            return listTag.stream().map(NbtUtils::loadUUID).toList();
        }
    }

    static void register(PayloadRegistrar r) {
        r.playToServer(Ask.TYPE, Ask.CODEC, (v, c) -> {
            if (c.player() instanceof ServerPlayer p) Wire.answer(p, add(p, v));
        });
    }

    static Component add(ServerPlayer player, Ask ask) {
        DispatchData data = DispatchData.get(player.server);
        if (ask.points.isEmpty() || ask.points.size() > 32 || ask.cars.size() > 64 || ask.minutes < -1
                || ask.minutes > 1440) {
            return null;
        }
        if (data.queue.stream().filter(t -> t.owner.id().equals(player.getUUID())).count() >= MOST) {
            return Component.translatable("kreiat_dispatch.queue.full", MOST);
        }
        Task t = new Task();
        t.owner = Fleet.who(player);
        t.loco = ask.loco.orElse(null);
        t.move = ask.move;
        t.cars.addAll(ask.cars);
        t.minutes = ask.minutes;
        for (Point point : ask.points) {
            if (!Service.stationExists(point.place)) {
                return Component.translatable("kreiat_dispatch.err.no_station", point.place);
            }
            t.points.add(point);
        }
        data.queue.add(t);
        data.setDirty();
        Service.LOG.info("Queue: new task {}, {} in total", words(t), data.queue.size());
        tick(player.server, data);
        return data.queue.contains(t) ? Component.translatable("kreiat_dispatch.queue.added") : null;
    }

    static void drop(ServerPlayer player, DispatchData data, UUID id) {
        if (data.queue.removeIf(t -> t.id.equals(id)
                && (t.owner.id().equals(player.getUUID()) || player.hasPermissions(2)))) {
            data.setDirty();
        }
    }

    static String words(Task task) {
        return String.join(" - ", task.points.stream().map(Point::place).toList());
    }

    static List<Row> rows(DispatchData data, UUID who) {
        List<Row> r = new ArrayList<>();
        for (Task task : data.queue) {
            if (task.owner.id().equals(who)) {
                r.add(new Row(task.id, task.why, task.points.stream().map(p -> new Way.Halt(p.place, what(p), -1, false,
                        p.act == IN ? 1 : p.act == OUT ? -1 : 0,
                        p.good.isEmpty() ? ItemStack.EMPTY : Stock.icon(p.good))).toList()));
            }
        }
        return r;
    }

    private static Component what(Point point) {
        return point.act == IN || point.act == OUT
                ? Component.translatable("kreiat_dispatch.halt." + (point.act == IN ? "load" : "unload"),
                    Stock.name(point.good))
                : Component.translatable("kreiat_dispatch.halt." + (point.act == LEAVE ? "leave" : "stop"));
    }

    static void tick(MinecraftServer server, DispatchData data) {
        if (data.queue.isEmpty() || Control.map() == null || Control.journal() == null) return;
        for (Task task : List.copyOf(data.queue)) {
            Component why;
            try {
                why = start(server, data, task);
            } catch (CommandSyntaxException error) {
                why = Commands.told(error);
            } catch (RuntimeException error) {
                if (!task.odd) Service.LOG.warn("Queue: task {} did not start", words(task), error);
                task.odd = true;
                why = say("loco");
            }
            if (why == null) {
                data.queue.remove(task);
                data.setDirty();
            } else {
                task.why = why;
            }
        }
    }

    private static Component start(MinecraftServer server, DispatchData data, Task task) throws CommandSyntaxException {
        for (Point point : task.points) {
            if (!Service.stationExists(point.place)) throw Commands.fail("no_station", point.place);
        }

        TrainRec own = task.loco == null ? null : data.trains.get(task.loco);
        if (own == null) task.loco = null;
        if (own != null ? Fleet.busy(data, own)
                : data.trains.values()
                    .stream()
                    .noneMatch(x -> x.owner.equals(task.owner.id()) && !Fleet.busy(data, x))) {
            return own == null ? say("loco") : Component.translatable("kreiat_dispatch.queue.this", own.name);
        }

        if (!Service.starting() && task.cars.removeIf(u -> Loco.train(u) == null)) {
            data.setDirty();
            if (task.cars.isEmpty()) {
                Service.LOG.info("Queue: the wagons for task {} are gone", words(task));
                data.queue.remove(task);
                return say("cars");
            }
        }
        List<UUID> chosen = List.copyOf(task.cars);
        for (UUID u : chosen) {
            if (Loco.train(u) == null) return say("cars");
        }
        Fleet.Cars all = Fleet.all(task.owner.id(), data);

        for (UUID u : chosen) {
            boolean free = all.groups().stream().anyMatch(g -> g.ok() && g.cars().contains(u));
            for (Build.Group group : all.trains()) {
                if (group.cars().contains(u) && data.trains.get(group.id()) instanceof TrainRec x
                        && !Fleet.busy(data, x)) {
                    free = true;
                }
            }
            if (!free) return say("cars");
        }
        Choice.Answer answer = Choice.pick(task.owner.id(), data, all, new Choice.Ask(0, task.goods(),
                task.points.stream().map(Point::place).toList(), chosen, Optional.ofNullable(task.loco), task.move));
        if (answer.loco().isEmpty()) {
            return say(answer.wrong().getContents() instanceof TranslatableContents c && c.getKey().endsWith("no_cars")
                    ? "cars"
                    : answer.wrong().getContents() instanceof TranslatableContents q && q.getKey().endsWith("dry")
                    ? "dry" : "loco");
        }
        TrainRec x = data.trains.get(answer.loco().get());
        if (x == null || Fleet.busy(data, x)) return say("loco");
        List<String> l = compile(all, task, answer);
        if (l == null) return say("cars");
        Commands.launch(server, task.owner, x, l, task.minutes);
        Service.LOG.info("Queue: {} took task {}, {} left", x.name, words(task), data.queue.size() - 1);
        return null;
    }

    private static List<String> compile(Fleet.Cars all, Task task, Choice.Answer answer) {
        Map<UUID, Fleet.Car> by = new HashMap<>();
        for (Fleet.Car car : all.cars()) by.put(car.id(), car);
        List<UUID> cars = answer.cars().stream().filter(u -> !Choice.motor(by.get(u))).toList(), own = List.of();
        for (Build.Group group : all.trains()) {
            if (group.id().equals(answer.loco().get())) {
                own = group.cars().stream().filter(u -> !Choice.motor(by.get(u))).toList();
            }
        }
        List<String> l = new ArrayList<>();
        List<UUID> drop = own.stream().filter(u -> !cars.contains(u)).toList();
        if (!drop.isEmpty()) l.add(Build.OFF + ids(drop));
        Set<UUID> been = new HashSet<>();
        for (UUID u : cars) {
            for (Build.Group group : all.groups()) {
                if (group.ok() && group.cars().contains(u) && been.add(group.id())) {
                    l.add(Build.MARK + group.id()
                            + (cars.containsAll(group.cars()) ? ""
                                : ":" + ids(group.cars().stream().filter(cars::contains).toList())));
                }
            }
        }
        List<UUID> here = new ArrayList<>(cars);
        for (Point point : task.points) {
            l.add(point.place);
            if (point.act == STOP) continue;
            List<UUID> q = here.stream()
                    .filter(u -> !point.off.contains(u) && (point.act == LEAVE || Choice.fits(by.get(u), point.good)))
                    .toList();
            if (q.isEmpty()) {
                if (point.act == LEAVE) continue;
                return null;
            }
            l.add(Build.DO
                    + (point.act == LEAVE ? "leave:" + ids(q)
                        : (point.act == IN ? "in:" : "out:") + ids(q) + "@" + point.good));
            if (point.act == LEAVE) here.removeAll(q);
        }
        return l;
    }

    private static Component say(String k) {
        return Component.translatable("kreiat_dispatch.queue." + k);
    }

    private static String ids(Collection<UUID> l) {
        return String.join(",", l.stream().map(UUID::toString).toList());
    }

    private Queue() {}
}
