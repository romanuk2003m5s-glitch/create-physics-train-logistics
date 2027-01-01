package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.roma.kreiatdispatch.DispatchData.*;
import java.util.*;
import java.util.function.Consumer;
import kreiat.dispatch.core.Supply.Role;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class Choice {

    public record Ask(int no, List<String> goods, List<String> stops, List<UUID> cars, Optional<UUID> loco,
            boolean move) implements CustomPacketPayload {
        static final Type<Ask> TYPE = new Type<>(KreiatDispatch.id("choice_ask"));
        static final StreamCodec<RegistryFriendlyByteBuf, Ask> CODEC = StreamCodec.of((b, x) -> {
            b.writeVarInt(x.no);
            b.writeCollection(x.goods, (o, s) -> o.writeUtf(s));
            b.writeCollection(x.stops, (o, s) -> o.writeUtf(s));
            b.writeCollection(x.cars, (o, u) -> o.writeUUID(u));
            b.writeOptional(x.loco, (o, u) -> o.writeUUID(u));
            b.writeBoolean(x.move);
        }, b -> new Ask(b.readVarInt(), b.readList(o -> o.readUtf()), b.readList(o -> o.readUtf()),
                b.readList(o -> o.readUUID()), b.readOptional(o -> o.readUUID()), b.readBoolean()));

        @Override
        public Type<Ask> type() {
            return TYPE;
        }
    }

    public record Answer(int no, Optional<UUID> loco, List<UUID> cars, int minutes, List<String> way, Component wrong,
            boolean later) implements CustomPacketPayload {
        static final Type<Answer> TYPE = new Type<>(KreiatDispatch.id("choice"));
        static final StreamCodec<RegistryFriendlyByteBuf, Answer> CODEC = StreamCodec.of((b, x) -> {
            b.writeVarInt(x.no);
            b.writeOptional(x.loco, (o, u) -> o.writeUUID(u));
            b.writeCollection(x.cars, (o, u) -> o.writeUUID(u));
            b.writeVarInt(x.minutes + 1);
            b.writeCollection(x.way, (o, s) -> o.writeUtf(s));
            ComponentSerialization.STREAM_CODEC.encode(b, x.wrong);
            b.writeBoolean(x.later);
        }, b -> new Answer(b.readVarInt(), b.readOptional(o -> o.readUUID()), b.readList(o -> o.readUUID()),
                b.readVarInt() - 1, b.readList(o -> o.readUtf()), ComponentSerialization.STREAM_CODEC.decode(b),
                b.readBoolean()));

        @Override
        public Type<Answer> type() {
            return TYPE;
        }
    }

    public static Consumer<Answer> answers = v -> {};

    static void register(PayloadRegistrar r) {
        r.playToClient(Answer.TYPE, Answer.CODEC, (v, c) -> answers.accept(v));
        r.playToServer(Ask.TYPE, Ask.CODEC, (v, c) -> {
            if (!(c.player() instanceof ServerPlayer p) || v.goods.size() > 16 || v.stops.size() > 16
                    || v.cars.size() > 64) {
                return;
            }
            Answer answer;
            try {
                answer = pick(p, DispatchData.get(p.server), v);
            } catch (RuntimeException error) {
                Service.LOG.warn("Could not decide which train to send", error);
                answer = wrong(v, "no_loco");
            }
            PacketDistributor.sendToPlayer(p, answer);
        });
    }

    private static final int MOST = 3;
    private static final double WRONG = 6000, TOWED = 5000, INNER = 4000, THIRST = 4000, SHUNTER = 3000, FAR = 1e6;

    private record Row(String at, List<UUID> cars, double each) {}
    private record Plan(UUID loco, List<UUID> cars, double cost, double blocks, List<String> way) {}

    static Answer pick(ServerPlayer player, DispatchData data, Ask ask) {
        return Control.map() == null || Control.journal() == null ? wrong(ask, "wait")
                : pick(player.getUUID(), data, Fleet.all(player, data), ask);
    }

    static Answer pick(UUID p, DispatchData data, Fleet.Cars all, Ask ask) {
        Map<UUID, Fleet.Car> by = new HashMap<>();
        for (Fleet.Car car : all.cars()) by.put(car.id(), car);
        List<Row> rows = rows(p, data);
        List<Fleet.Car> locos = all.cars()
                .stream()
                .filter(c -> c.role() == Fleet.LOCO && c.mine()
                    && (ask.loco.isPresent() ? c.id().equals(ask.loco.get()) : !c.busy()))
                .toList();

        boolean anyone = all.cars()
                .stream()
                .anyMatch(c -> c.role() == Fleet.LOCO && c.mine() && local(data, ask, c, rows));
        if (locos.isEmpty()) return wrong(ask, "no_loco", anyone);
        Plan best = null;
        boolean none = false, dry = false;
        for (Fleet.Car car : locos) {
            List<UUID> own = List.of();
            for (Build.Group group : all.trains()) {
                if (group.id().equals(car.id())) own = group.cars();
            }
            if (!local(data, ask, car, rows)) continue;
            Plan q = plan(p, data, ask, car, own, by, rows);
            if (q == null) {
                none = true;
                continue;
            }

            if (ask.loco.isEmpty() && data.trains.get(car.id()) instanceof TrainRec train
                    && Stock.dry(data, train, q.blocks, ask.stops.size())) {
                dry = true;
                continue;
            }
            if (best == null || q.cost < best.cost) best = q;
        }
        if (best == null && dry) return wrong(ask, "dry", true);
        if (best == null) {
            return none
                    ? wrong(ask, "no_cars",
                        ask.goods.stream().allMatch(g -> all.cars().stream().anyMatch(c -> fits(c, g))))
                    : wrong(ask, "shunter", anyone);
        }
        double ticks = best.blocks / Stock.SUPPLY.speed + 600 * ask.stops.size();
        for (String g : ask.goods) ticks += handling(data, p, ask, g, best.cars);
        return new Answer(ask.no, Optional.of(best.loco), best.cars, best.blocks < 1e6 && !ask.stops.isEmpty()
                ? (int) Math.clamp(Math.round(ticks / 1200), 1, 999) : -1, best.way, Component.empty(), false);
    }

    private static Answer wrong(Ask ask, String why) {
        return new Answer(ask.no, Optional.empty(), List.of(), -1, List.of(),
                Component.translatable("kreiat_dispatch.choice." + why), false);
    }

    private static Answer wrong(Ask ask, String why, boolean later) {
        return new Answer(ask.no, Optional.empty(), List.of(), -1, List.of(),
                Component.translatable("kreiat_dispatch.choice." + why), later);
    }

    private static boolean local(DispatchData data, Ask ask, Fleet.Car car, List<Row> rows) {
        TrainRec train = data.trains.get(car.id());
        if (train == null || ask.loco.isPresent() || Shunter.base(train) == null) return true;
        for (String s : ask.stops) {
            if (!Shunter.covers(train, s)) return false;
        }
        for (Row row : rows) {
            if (row.cars.stream().anyMatch(ask.cars::contains) && !Shunter.zone(train, Control.map().berth(row.at))) {
                return false;
            }
        }
        return ask.move;
    }

    private static Plan plan(UUID p, DispatchData data, Ask ask, Fleet.Car car, List<UUID> own, Map<UUID, Fleet.Car> by,
            List<Row> rows) {
        TrainRec train = data.trains.get(car.id());
        double length = train == null ? 40 : train.length, most = Double.POSITIVE_INFINITY, cost = 0;
        for (String s : ask.stops) {
            String place = Control.map().place(s);
            if (place != null) {
                most = Math.min(most,
                        Control.map()
                            .net.place(place)
                            .stream()
                            .mapToDouble(b -> Control.map().net.berths.get(b).length())
                            .max()
                            .orElse(0));
            }
        }
        List<UUID> wagons = own.stream().filter(u -> !motor(by.get(u))).toList();
        List<UUID> take = new ArrayList<>();
        Set<Row> visit = new LinkedHashSet<>();
        if (!ask.cars.isEmpty()) {
            for (UUID u : ask.cars) {
                take.add(u);
                for (Row r : rows) {
                    if (r.cars.contains(u)) visit.add(r);
                }
            }
        } else if (ask.goods.isEmpty() && !ask.move) {
            take.addAll(wagons);
        } else {
            for (String good : ask.goods) {
                long need = amount(data, p, ask, good);
                int n = 0;
                for (UUID u : wagons) {
                    if (fits(by.get(u), good) && !take.contains(u)) {
                        take.add(u);
                        need -= room(by.get(u), good);
                        n++;
                    }
                }

                String from = train == null ? "" : train.at;
                List<Row> near = new ArrayList<>(rows);
                Map<Row, Double> far = new HashMap<>();
                for (Row r : near) {
                    far.put(r, train == null ? 0 : Stock.blocks(data, train, from, r.at)
                            + (r.cars.isEmpty() || fits(by.get(r.cars.get(0)), good) ? 0 : INNER));
                }
                near.sort(Comparator.comparingDouble(far::get));
                for (Row r : near) {
                    boolean gap = false;
                    for (UUID u : r.cars) {
                        if (need <= 0 && n > 0 || n >= MOST) break;
                        if (take.contains(u)) continue;
                        if (!fits(by.get(u), good)) {
                            gap = true;
                            continue;
                        }
                        if (length + r.each > most) break;
                        if (gap) {
                            cost += INNER;
                            gap = false;
                        }
                        take.add(u);
                        visit.add(r);
                        need -= room(by.get(u), good);
                        length += r.each;
                        n++;
                    }
                    if (need <= 0 && n > 0 || n >= MOST) break;
                }
                if (n == 0) return null;
            }
        }

        if (wagons.stream().anyMatch(u -> !take.contains(u))) cost += TOWED;
        if (train != null && train.kind.equals("shunt")) cost += ask.move ? -SHUNTER : WRONG;
        double blocks = 0;
        if (train == null) {
            cost += FAR;
        } else {
            String at = train.at;
            for (Row r : visit) {
                blocks += Stock.blocks(data, train, at, r.at);
                at = r.at;
            }
            for (String s : ask.stops) {
                if (!s.equals(at)) blocks += Stock.blocks(data, train, at, s);
                at = s;
            }
            if (!(blocks < FAR)) blocks = FAR;
            if (!Fuel.lasts(data, train, blocks, ask.stops.size(), false)) cost += THIRST;
        }
        List<UUID> r = new ArrayList<>(own.stream().filter(u -> motor(by.get(u)) || take.contains(u)).toList());
        if (r.isEmpty()) r.add(car.id());
        for (UUID u : take) {
            if (!r.contains(u)) r.add(u);
        }
        List<String> way = new ArrayList<>();
        for (Row row : visit) {
            var c = Control.cluster(row.at);
            if (c != null && !way.contains(c.place)) way.add(c.place);
        }
        way.addAll(ask.stops);
        return new Plan(car.id(), r, cost + blocks, blocks, way);
    }

    static boolean motor(Fleet.Car car) {
        return car == null || car.role() == Fleet.LOCO || car.role() == Fleet.TRACTOR;
    }

    static boolean fits(Fleet.Car car, String good) {
        return !motor(car) && car.takes(good) && Purpose.takes(car.load(), good);
    }

    private static long room(Fleet.Car car, String good) {
        return Fleet.room(car.id(), good);
    }

    private static long amount(DispatchData data, UUID who, Ask ask, String good) {
        long have = 0, room = 0;
        boolean to = false;
        for (String s : new LinkedHashSet<>(ask.stops)) {
            ShelfRec x = data.takes(s, good, who, Role.SOURCE), y = data.takes(s, good, who, Role.STORE);
            if (x != null) have += x.shelf.have;
            if (y != null) {
                room += y.shelf.room;
                to = true;
            }
        }
        return Math.max(1, to ? Math.min(have, room) : have);
    }

    private static double handling(DispatchData data, UUID who, Ask ask, String good, List<UUID> cars) {
        long n = 0;
        for (UUID u : cars) n += Fleet.room(u, good);
        n = Math.min(n, amount(data, who, ask, good));
        double r = 0;
        for (String s : ask.stops) {
            for (Role role : List.of(Role.SOURCE, Role.STORE)) {
                if (data.takes(s, good, who, role) != null) {
                    r += Stock.pours(data, s, good, role == Role.SOURCE, n);
                }
            }
        }
        return r;
    }

    private static List<Row> rows(UUID p, DispatchData data) {
        List<Row> r = new ArrayList<>();
        for (Build.Group group : Build.groups(p, data)) {
            if (group.ok()) {
                WagonRec wagons = Fleet.left(data, group.id());
                SableTrain car = Loco.train(group.id());
                if (car == null || group.cars().isEmpty()) continue;
                List<SableTrain> order = new ArrayList<>();
                List<Vec3> v = Dock.wheels(car, order);
                List<UUID> cars = new ArrayList<>(order.stream()
                        .map(SableTrain::id)
                        .filter(group.cars()::contains)
                        .toList());
                if (cars.size() != group.cars().size()) {
                    cars = new ArrayList<>(group.cars());
                } else if (wagons != null && wagons.near != null && !v.isEmpty()
                        && v.get(0).distanceToSqr(wagons.near) > v.get(v.size() - 1).distanceToSqr(wagons.near)) {
                    Collections.reverse(cars);
                }
                String at = wagons != null ? wagons.at : null;
                if (at == null) {
                    int b = Control.standing(SableScheduleRuntime.consistCars(car));
                    if (b >= 0) at = Control.map().net.berths.get(b).name();
                }
                if (at != null) {
                    r.add(new Row(at, cars, (wagons == null ? Loco.length(car) : wagons.full) / cars.size()));
                }
            }
        }
        return r;
    }

    private Choice() {}
}
