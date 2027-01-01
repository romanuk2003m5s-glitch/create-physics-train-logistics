package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.sable.SubLevelBlocks;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.roma.kreiatdispatch.DispatchData.*;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class Fleet {
    public static final int LOCO = 0, TRACTOR = 1, TANK = 2, BOX = 3, OTHER = 4, ROLES = 5;
    private static final int KEEP = 200, MOST = 512;

    public record Car(UUID id, int role, long look, String name, Optional<UUID> owner, String ownerName, boolean mine,
            boolean hired, boolean can, boolean use, boolean shift, Component where, String load, int mouth,
            boolean busy, int no, boolean common, String base) {

        public Component called() {
            return name.isBlank()
                    ? Component.translatable("kreiat_dispatch.fleet.no",
                        Component.translatable("kreiat_dispatch.fleet.role." + role), no)
                    : Component.literal(name);
        }

        public boolean takes(String good) {
            return (mouth & (good.startsWith("fluid:") ? 1 : 2)) != 0;
        }
    }

    public record Cars(List<Car> cars, Map<UUID, String> people, List<Build.Group> groups,
            List<Build.Group> trains) implements CustomPacketPayload {
        static final Type<Cars> TYPE = new Type<>(KreiatDispatch.id("fleet"));
        static final StreamCodec<RegistryFriendlyByteBuf, Cars> CODEC = StreamCodec.of((b, v) -> {
            b.writeVarInt(v.cars.size());
            for (Car car : v.cars) {
                b.writeUUID(car.id);
                b.writeVarInt(car.no);
                b.writeByte(car.role);
                b.writeUtf(car.load);
                b.writeLong(car.look);
                b.writeUtf(car.name);
                b.writeOptional(car.owner, (o, u) -> o.writeUUID(u));
                b.writeUtf(car.ownerName);
                b.writeByte((car.mine ? 1 : 0) + (car.hired ? 2 : 0) + (car.can ? 4 : 0) + (car.use ? 8 : 0)
                        + (car.shift ? 16 : 0) + car.mouth * 32 + (car.busy ? 128 : 0));
                b.writeBoolean(car.common);
                b.writeUtf(car.base);
                ComponentSerialization.STREAM_CODEC.encode(b, car.where);
            }
            b.writeMap(v.people, (o, u) -> o.writeUUID(u), (o, s) -> o.writeUtf(s));
            b.writeVarInt(v.groups.size());
            for (Build.Group group : v.groups) Build.Group.write(b, group);
            b.writeVarInt(v.trains.size());
            for (Build.Group group : v.trains) Build.Group.write(b, group);
        }, b -> {
            List<Car> r = new ArrayList<>();
            for (int n = b.readVarInt(); n > 0; n--) {
                UUID id = b.readUUID();
                int no = b.readVarInt(), role = b.readByte();
                String load = b.readUtf();
                long look = b.readLong();
                String name = b.readUtf();
                Optional<UUID> owner = b.readOptional(o -> o.readUUID());
                String who = b.readUtf();
                int f = b.readByte();
                boolean common = b.readBoolean();
                String base = b.readUtf();
                r.add(new Car(id, role, look, name, owner, who, (f & 1) != 0, (f & 2) != 0, (f & 4) != 0, (f & 8) != 0,
                        (f & 16) != 0, ComponentSerialization.STREAM_CODEC.decode(b), load, f >> 5 & 3, (f & 128) != 0,
                        no, common, base));
            }
            Map<UUID, String> people = b.readMap(LinkedHashMap::new, o -> o.readUUID(), o -> o.readUtf());
            List<Build.Group> groups = new ArrayList<>();
            for (int n = b.readVarInt(); n > 0; n--) groups.add(Build.Group.read(b));
            List<Build.Group> trains = new ArrayList<>();
            for (int n = b.readVarInt(); n > 0; n--) trains.add(Build.Group.read(b));
            return new Cars(r, people, groups, trains);
        });

        @Override
        public Type<Cars> type() {
            return TYPE;
        }
    }

    public record Edit(List<UUID> cars, String what, String value) implements CustomPacketPayload {
        static final Type<Edit> TYPE = new Type<>(KreiatDispatch.id("fleet_edit"));
        static final StreamCodec<RegistryFriendlyByteBuf, Edit> CODEC = StreamCodec.of((b, x) -> {
            b.writeCollection(x.cars, (o, u) -> o.writeUUID(u));
            b.writeUtf(x.what, 16);
            b.writeUtf(x.value, 64);
        }, b -> new Edit(b.readList(o -> o.readUUID()), b.readUtf(16), b.readUtf(64)));

        @Override
        public Type<Edit> type() {
            return TYPE;
        }
    }

    public static Consumer<Cars> cars = v -> {};

    private record Seen(long at, long look, int role, int mouth, long fluid, int slots) {}

    private static final int ALIKE = 4;
    private static final List<Map<Long, Integer>> KINDS = new ArrayList<>();
    private static final Map<UUID, Seen> SEEN = new HashMap<>();
    private static final Map<UUID, Cars> WATCHING = new HashMap<>();
    private static final Map<UUID, Long> EARLY = new HashMap<>();
    private static final Map<UUID, Long> TOLD = new HashMap<>();

    static void forget() {
        Purpose.forget();
        SEEN.clear();
        KINDS.clear();
        WATCHING.clear();
        EARLY.clear();
        TOLD.clear();
    }

    static void early(UUID player) {
        long now = Service.time(), was = TOLD.getOrDefault(player, -1L);
        if (was >= 0 && now >= was && now - was < 6000) return;
        watch(player, true);
        EARLY.put(player, now);
    }

    static void watch(UUID player, boolean on) {
        EARLY.remove(player);
        if (on) {
            WATCHING.put(player, new Cars(List.of(), Map.of(), List.of(), List.of()));
        } else {
            WATCHING.remove(player);
        }
    }

    static void register(PayloadRegistrar r) {
        r.playToClient(Cars.TYPE, Cars.CODEC, (v, c) -> cars.accept(v));
        r.playToServer(Edit.TYPE, Edit.CODEC, Fleet::edit);
    }

    static void tick(MinecraftServer server, DispatchData data) {
        if (WATCHING.isEmpty() && data.queue.isEmpty()) return;
        long now = Service.time(), until = System.nanoTime() + 2_000_000;

        for (SableTrain car : List.copyOf(SableTrainRegistry.all())) {
            Seen seen = SEEN.get(car.id());
            if (seen != null && now >= seen.at && now - seen.at < KEEP) continue;
            look(car, now);
            if (System.nanoTime() > until) break;
        }
        if (server.getTickCount() % 10 != 3) return;
        for (var it = WATCHING.entrySet().iterator(); it.hasNext();) {
            var e = it.next();
            ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
            if (player == null) {
                it.remove();
                continue;
            }
            Cars cars = all(player, data);
            if (!cars.equals(e.getValue())) {
                e.setValue(cars);
                PacketDistributor.sendToPlayer(player, cars);
            }

            if (EARLY.containsKey(e.getKey())
                    && (now - EARLY.get(e.getKey()) > 200
                        || SableTrainRegistry.all().stream().allMatch(t -> SEEN.containsKey(t.id())))) {
                it.remove();
                EARLY.remove(player.getUUID());
                TOLD.put(player.getUUID(), now);
            }
        }
    }

    private static Seen look(SableTrain car, long now) {
        Map<Long, Integer> made = made(car);
        if (made == null) return SEEN.get(car.id());
        var sub = Loco.body(car);
        DispatchData d = Service.data();
        if (d != null) meet(d, car.id(), made);
        Cargo.Content all = Cargo.scan(sub), content = trim(car.id(), all);
        int role = Cab.engines(sub) ? Loco.unfit(sub) == null ? LOCO : TRACTOR
                : all.fluidRoom() == 0 && all.slots() == 0 ? OTHER : all.fluidRoom() > 0 && all.wet() ? TANK : BOX;
        Seen seen = new Seen(now, kind(made), role,
                (content.fluidRoom() > 0 && Dock.mouths(car, true) ? 1 : 0)
                    + (content.slots() > 0 && Dock.mouths(car, false) ? 2 : 0),
                content.fluidRoom(), content.slots());
        SEEN.put(car.id(), seen);
        return seen;
    }

    static Cargo.Content cargo(SableTrain car) {
        return trim(car.id(), Cargo.scan(Loco.body(car)));
    }

    private static Cargo.Content trim(UUID car, Cargo.Content content) {
        if (content.fuel() >= 0 || content.fluidRoom() == 0 || content.slots() == 0) return content;
        DispatchData d = Service.data();
        CarRec r = d == null ? null : d.cars.get(car);
        return content.only(r != null && r.role == TANK || !(r != null && r.role == BOX) && content.wet());
    }

    static void meet(DispatchData data, UUID car, Map<Long, Integer> made) {
        CarRec c = rec(data, car);
        if (c.met) return;
        c.met = true;
        data.setDirty();
        if (c.role >= 0 || !c.load.isEmpty() || data.trains.containsKey(car)) return;
        for (DispatchData.Model model : data.models) {
            if (off(model.made(), made) <= ALIKE) {
                c.role = model.role();
                c.load = model.load();
                return;
            }
        }
    }

    private static void learn(DispatchData data, SableTrain car, CarRec c) {
        Map<Long, Integer> made = made(car);
        if (made == null) return;
        data.models.removeIf(x -> off(x.made(), made) <= ALIKE);
        if (c.role >= 0 || !c.load.isEmpty()) data.models.add(new DispatchData.Model(made, c.role, c.load));
        if (data.models.size() > 200) data.models.remove(0);
    }

    private static final Map<Block, Long> HASH = new IdentityHashMap<>();

    static Map<Long, Integer> made(SableTrain t) {
        var sub = t.isGhost() || t.car() == null ? null : Loco.body(t);
        if (sub == null) return null;
        var level = sub.getLevel();
        Map<Long, Integer> made = new HashMap<>();

        SubLevelBlocks.forEachBlock(sub, (p, b) -> {
            if (b.isAir()) return true;
            long x = HASH.computeIfAbsent(b.getBlock(),
                    k -> (long) BuiltInRegistries.BLOCK.getKey(k).toString().hashCode());
            if (b.hasBlockEntity() && BuiltInRegistries.BLOCK.getKey(b.getBlock()).getPath().contains("copycat")) {
                var e = level.getBlockEntity(p.immutable());
                CompoundTag tag = e == null ? null : e.getUpdateTag(level.registryAccess());
                if (tag != null) {
                    for (String k : new String[] {"Material", "material_data"}) {
                        if (tag.contains(k)) x = x * 1000003 + tag.get(k).toString().hashCode();
                    }
                }
            }
            made.merge(x, 1, Integer::sum);
            return true;
        });
        return made;
    }

    private static int off(Map<Long, Integer> k, Map<Long, Integer> made) {
        int off = 0;
        for (var e : made.entrySet()) off += Math.abs(e.getValue() - k.getOrDefault(e.getKey(), 0));
        for (var e : k.entrySet()) {
            if (!made.containsKey(e.getKey())) off += e.getValue();
        }
        return off;
    }

    private static int kind(Map<Long, Integer> made) {
        for (int i = 0; i < KINDS.size(); i++) {
            if (off(KINDS.get(i), made) <= ALIKE) return i;
        }
        KINDS.add(made);
        return KINDS.size() - 1;
    }

    static CarRec rec(DispatchData data, UUID car) {
        return data.cars.computeIfAbsent(car, k -> new CarRec());
    }

    static WagonRec left(DispatchData data, UUID car) {
        for (WagonRec w : data.wagons.values()) {
            if (w.cars.contains(car)) return w;
        }
        return null;
    }

    static UUID owner(DispatchData data, UUID car) {
        TrainRec train = data.trains.get(car);
        if (train != null) return train.owner;
        CarRec c = data.cars.get(car);
        if (c != null && c.owner != null) return c.owner;
        if ((train = Service.rec(car)) != null) return train.owner;
        WagonRec wagons = left(data, car);
        return wagons == null ? null : wagons.owner;
    }

    static String ownerName(DispatchData data, UUID car) {
        CarRec c = data.cars.get(car);
        if (c != null && !c.ownerName.isEmpty()) return c.ownerName;
        TrainRec train = Service.rec(car);
        WagonRec wagons = train == null ? left(data, car) : null;
        return train != null ? train.ownerName : wagons != null ? wagons.ownerName : "?";
    }

    static int role(DispatchData data, SableTrain car) {
        CarRec c = data.cars.get(car.id());
        if (c != null && c.role >= 0) return c.role;
        Seen seen = SEEN.get(car.id());
        if (seen == null) seen = look(car, Service.time());
        return seen == null ? OTHER : seen.role;
    }

    static boolean loco(SableTrain car) {
        Seen seen = SEEN.get(car.id());
        return seen != null ? seen.role == LOCO : Loco.unfit(Loco.body(car)) == null;
    }

    static boolean use(UUID car) {
        DispatchData d = Service.data();
        CarRec c = d == null ? null : d.cars.get(car);
        return c == null || c.use;
    }

    static boolean common(DispatchData data, UUID car) {
        CarRec c = data.cars.get(car);
        return c != null && c.common;
    }

    static boolean common(DispatchData data, Collection<UUID> cars) {
        return !cars.isEmpty() && cars.stream().allMatch(u -> common(data, u));
    }

    static boolean may(DispatchData data, WagonRec wagons, UUID who) {
        return !wagons.cars.isEmpty()
                && wagons.cars.stream().allMatch(u -> who.equals(owner(data, u)) || common(data, u));
    }

    static void lend(DispatchData data, WagonRec w, UUID to, String who) {
        if (w.owner.equals(to)) return;
        for (UUID u : w.cars) {
            CarRec car = rec(data, u);
            if (car.owner == null) {
                car.owner = w.owner;
                car.ownerName = w.ownerName;
            }
        }
        String s = w.name;
        for (int i = 2; data.wagons(w.name, to) != null; i++) w.name = s + " " + i;
        w.owner = to;
        w.ownerName = who;
        data.setDirty();
    }

    static void home(DispatchData data, WagonRec wagons) {
        CarRec car = wagons.cars.isEmpty() ? null : data.cars.get(wagons.cars.iterator().next());
        if (car != null && car.owner != null && !car.owner.equals(wagons.owner)) {
            lend(data, wagons, car.owner, car.ownerName);
        }
    }

    static boolean shift(DispatchData data, UUID car) {
        CarRec c = data.cars.get(car);
        if (c != null && c.shift != 0) return c.shift > 0;
        if (common(data, car)) return true;
        TrainRec train = Service.rec(car);
        WagonRec wagons = train == null ? left(data, car) : null;
        UUID by = train != null ? train.owner : wagons != null ? wagons.owner : null;
        return by != null && by.equals(owner(data, car));
    }

    static String load(UUID car) {
        DispatchData d = Service.data();
        CarRec c = d == null ? null : d.cars.get(car);
        return c == null ? "" : c.load;
    }

    static String name(UUID car) {
        DispatchData d = Service.data();
        CarRec c = d == null ? null : d.cars.get(car);
        return c == null ? "" : c.name;
    }

    static boolean busy(DispatchData data, TrainRec t) {
        return t.run != null && !(t.run.home && t.run.back == null) || t.hold || t.toward != null
                || !t.trouble.isEmpty() || !t.where.isEmpty() || data.helps.containsKey(t.train) || Rescue.helped(t)
                || Rescue.fetching(t) || Rescue.due(t);
    }

    private static CarRec numbered(DispatchData data, UUID car) {
        CarRec c = rec(data, car);
        if (c.no > 0) return c;
        Set<Integer> taken = new HashSet<>();
        for (CarRec o : data.cars.values()) taken.add(o.no);
        do c.no++; while (taken.contains(c.no));
        data.setDirty();
        return c;
    }

    static long room(UUID car, String good) {
        Seen seen = SEEN.get(car);
        return seen == null ? 0 : good.startsWith("fluid:") ? seen.fluid : (long) seen.slots * Stock.stack(good);
    }

    record Who(UUID id, String name) {}

    static Who who(ServerPlayer player) {
        return new Who(player.getUUID(), player.getScoreboardName());
    }

    static Cars all(ServerPlayer player, DispatchData data) {
        return all(player.getUUID(), data);
    }

    static Cars all(UUID desk, DispatchData data) {
        Map<UUID, String> people = new LinkedHashMap<>();
        for (ServerPlayer player : Service.server().getPlayerList().getPlayers()) {
            people.put(player.getUUID(), player.getScoreboardName());
        }
        for (TrainRec t : data.trains.values()) people.putIfAbsent(t.owner, t.ownerName);
        for (Depot depot : data.depots) people.putIfAbsent(depot.owner(), depot.ownerName());
        for (CarRec c : data.cars.values()) {
            if (c.owner != null) people.putIfAbsent(c.owner, c.ownerName);
        }
        people.values().removeIf(String::isBlank);
        List<Car> r = new ArrayList<>();
        Map<UUID, Map<UUID, Integer>> no = new HashMap<>();
        for (SableTrain x : SableTrainRegistry.all()) {
            Seen seen = SEEN.get(x.id());
            if (seen == null || x.isGhost() || x.car() == null) continue;
            UUID by = owner(data, x.id());
            if (by != null && !by.equals(desk) && !common(data, x.id())) continue;
            TrainRec t = data.trains.get(x.id()), in = Service.rec(x.id());
            CarRec c = numbered(data, x.id());
            int role = c.role >= 0 ? c.role : seen.role;
            UUID o = owner(data, x.id());
            WagonRec wagons = in == null ? left(data, x.id()) : null;
            Component where;
            if (t != null) {
                where = Service.describe(t);
            } else if (in != null) {
                int n = no.computeIfAbsent(in.train,
                        k -> Loco.numbers(Loco.train(k))).getOrDefault(x.car().subLevelId(), 0);
                where = Component.translatable("kreiat_dispatch.fleet.in", n, in.name);
            } else {
                var at = wagons == null ? null : Control.cluster(wagons.at);
                if (at == null && Control.map() != null) {
                    int b = Control.standing(List.of(x));
                    if (b >= 0) at = Control.cluster(Control.map().net.berths.get(b).name());
                }
                where = at == null ? Component.translatable("kreiat_dispatch.fleet.alone")
                        : Component.translatable("kreiat_dispatch.fleet.at", Service.place(at.place));
            }
            boolean can = seen.role == LOCO ? in == null || t != null
                    : in == null || in != null && (seen.role == TANK || seen.role == BOX), use = seen.role == LOCO
                    ? t != null : use(x.id());
            if (seen.role == TRACTOR || seen.role == OTHER) can = false;
            r.add(new Car(x.id(), role, seen.look, t != null ? t.name : c.name, Optional.ofNullable(o),
                    o == null ? "" : people.getOrDefault(o, "?"), o == null || desk.equals(o), t != null, can, use,
                    shift(data, x.id()), where, t != null ? t.kind : c == null ? "" : Purpose.fit(role, c.load),
                    use(x.id()) ? seen.mouth : 0, t != null ? busy(data, t) : in != null || Math.abs(x.speed()) > 0.001,
                    c.no, c.common, t == null ? "" : t.base));
        }
        r.sort(Comparator.comparing(Car::id));
        return new Cars(r, people, Build.groups(desk, data), Build.consists(desk, data));
    }

    private static void edit(Edit e, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer p)) return;
        DispatchData data = DispatchData.get(p.server);
        Component wrong = null;
        int n = 0;
        for (UUID u : e.cars.subList(0, Math.min(MOST, e.cars.size()))) {
            SableTrain car = Loco.train(u);
            if (car == null) continue;
            try {
                change(p, data, car, e, n++);
            } catch (CommandSyntaxException error) {
                if (wrong == null) wrong = Commands.told(error);
            }
        }
        if (e.what.equals("owner") && !e.value.equals("common")) {
            for (WagonRec w : data.wagons.values()) {
                if (e.cars.containsAll(w.cars)) {
                    w.owner = owner(data, w.cars.iterator().next());
                    w.ownerName = data.cars.get(w.cars.iterator().next()).ownerName;
                }
            }
        }
        data.setDirty();
        Wire.answer(p, wrong);
        if (WATCHING.containsKey(p.getUUID())) {
            Cars c = all(p, data);
            WATCHING.put(p.getUUID(), c);
            PacketDistributor.sendToPlayer(p, c);
        }
    }

    static TrainRec hire(ServerPlayer player, DispatchData data, SableTrain car,
            Guest.Driver who) throws CommandSyntaxException {
        UUID was = owner(data, car.id());
        if (was != null && !player.getUUID().equals(was)) throw Commands.fail("not_yours_car");
        CarRec c = rec(data, car.id());
        if (was == null) {
            c.owner = player.getUUID();
            c.ownerName = player.getScoreboardName();
        }
        return hire(player, data, car, c, who);
    }

    private static TrainRec hire(ServerPlayer player, DispatchData data, SableTrain car, CarRec c,
            Guest.Driver who) throws CommandSyntaxException {
        String s = c.name;
        for (int i = 1; s.isBlank() || data.byName(s) != null; i++) {
            s = Tongue.of(c.owner == null ? player.getUUID() : c.owner, "kreiat_dispatch.fleet.train") + " " + i;
        }
        TrainRec train = Commands.hire(data, car, s, c.owner == null ? player.getUUID() : c.owner,
                c.owner == null ? player.getScoreboardName() : c.ownerName, who);
        c.name = train.name;
        return train;
    }

    static TrainRec hire(ServerPlayer player, DispatchData data, UUID id) throws CommandSyntaxException {
        if (data.trains.containsKey(id)) return data.trains.get(id);
        for (HelpRec help : data.helps.values()) {
            if (help.tractor.train.equals(id)) {
                throw Commands.fail("helps", help.tractor.name, data.trains.containsKey(help.host)
                        ? data.trains.get(help.host).name : "?");
            }
        }
        SableTrain car = Loco.train(id);
        if (car == null) throw Commands.fail("unknown", "?");
        change(player, data, car, new Edit(List.of(id), "use", "1"), 0);
        return data.trains.get(id);
    }

    private static void change(ServerPlayer player, DispatchData data, SableTrain car, Edit edit,
            int n) throws CommandSyntaxException {
        UUID id = car.id(), was = owner(data, id);
        TrainRec train = data.trains.get(id);

        if (was != null && !player.getUUID().equals(was)) throw Commands.fail("not_yours_car");
        CarRec c = rec(data, id);

        if (was == null) {
            c.owner = player.getUUID();
            c.ownerName = player.getScoreboardName();
        }
        switch(edit.what) {
            case "name" ->
                {
                    String s = edit.value.replace("\"", "").replace("|", " ").trim();

                    if (train == null) {
                        c.name = n > 0 && !s.isEmpty() ? s + " " + (n + 1) : s;
                        return;
                    }
                    if (s.isEmpty()) return;
                    if (n > 0) s += " " + (n + 1);
                    TrainRec o = data.byName(s);
                    if (o != null && o != train || data.helps.values()
                            .stream()
                            .anyMatch(h -> h.tractor != train
                                && h.tractor.name.equalsIgnoreCase(o == null ? edit.value : o.name))) {
                        throw Commands.fail("name_taken", s);
                    }
                    train.name = s;
                    c.name = s;
                }
            case "owner" ->
                {
                    if (edit.value.equals("common")) {
                        if (!loco(car)) c.common = true;
                        return;
                    }
                    UUID to;
                    try {
                        to = UUID.fromString(edit.value);
                    } catch (IllegalArgumentException q) {
                        return;
                    }
                    String who = all(player, data).people.get(to);
                    if (who == null) return;

                    WagonRec wagons = left(data, id);
                    if (wagons != null && !wagons.owner.equals(to)
                            && (wagons.around != null || Rescue.wanted(data, wagons))) {
                        throw Commands.fail("taken", wagons.name);
                    }
                    if (train != null && !to.equals(train.owner)) {
                        if (train.run != null && (!train.run.ops.isEmpty() || !train.run.flip.isEmpty())
                                || Rescue.helped(train) || Flip.active(train)) {
                            throw Commands.fail("busy", train.name);
                        }
                        train.owner = to;
                        train.ownerName = who;
                        for (Run r = train.run; r != null; r = r.back) r.owner = to;
                        Control.rebuild();
                    }
                    c.owner = to;
                    c.ownerName = who;
                    c.common = false;
                }
            case "role" ->
                {
                    try {
                        c.role = Math.clamp(Integer.parseInt(edit.value), -1, ROLES - 1);
                        if (train == null) c.load = "";
                    } catch (NumberFormatException q) {
                        return;
                    }
                    if (train == null) {
                        learn(data, car, c);
                        look(car, Service.time());
                    }
                }
            case "load" ->
                {
                    Seen seen = SEEN.get(id);
                    int role = c.role >= 0 ? c.role : seen == null ? OTHER : seen.role;
                    if (!List.of(Purpose.of(role)).contains(edit.value)) return;
                    c.load = Purpose.plain(edit.value) ? "" : edit.value;
                    if (train != null && role == LOCO) {
                        train.kind = edit.value;
                        Control.rebuild();
                    } else {
                        learn(data, car, c);
                    }
                }
            case "base" ->
                {
                    if (train == null || !edit.value.isEmpty() && !Service.stationExists(edit.value)) {
                        return;
                    }
                    train.base = edit.value;
                }
            case "shift" ->
                c.shift = edit.value.equals("1") ? 1 : -1;
            case "use" ->
                {
                    boolean on = edit.value.equals("1");
                    Seen seen = SEEN.get(id);
                    if (seen == null || seen.role != LOCO) {
                        c.use = on;
                        return;
                    }
                    if (on == (train != null)) return;
                    if (!on) {
                        Guest.fire(player, train);

                        for (UUID u : train.cars) {
                            CarRec o = rec(data, u);
                            if (o.owner == null) {
                                o.owner = train.owner;
                                o.ownerName = train.ownerName;
                            }
                        }
                        c.name = train.name;
                        c.load = train.kind.equals("auto") ? "" : train.kind;
                        return;
                    }
                    hire(player, data, car, c, null);
                }
            default ->
                {}
        }
    }

    private Fleet() {}
}
