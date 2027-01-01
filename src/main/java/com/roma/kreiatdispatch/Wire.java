package com.roma.kreiatdispatch;

import com.lycoris.loconautics.trainphysics.state.CreateTrainShadow;
import com.roma.kreiatdispatch.DispatchData.*;
import io.netty.handler.codec.DecoderException;
import java.util.*;
import java.util.function.Consumer;
import kreiat.dispatch.core.Forecast;
import kreiat.dispatch.core.Forecast.Bar;
import kreiat.dispatch.core.Journal;
import kreiat.dispatch.core.Supply;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public final class Wire {
    public static final CustomPacketPayload.Type<Watch> ASK = Watch.TYPE;

    public record Watch(int open) implements CustomPacketPayload {
        static final Type<Watch> TYPE = new Type<>(KreiatDispatch.id("watch"));
        static final StreamCodec<RegistryFriendlyByteBuf, Watch> CODEC = StreamCodec.of((b, x) -> b.writeByte(x.open),
                b -> new Watch(b.readByte()));

        @Override
        public Type<Watch> type() {
            return TYPE;
        }
    }

    public record Train(UUID id, String name, Component type, Component parts, String owner, boolean mine,
            Component state, Component fuel, List<String> stops, int stop, long every, long next, long late,
            boolean hold, boolean cargo, int cut, List<Bar> past, List<Bar> ahead, Optional<UUID> shade, boolean stuck,
            int speed, int tank, List<Way.Halt> way) {}

    public record Shelf(String place, String good, String owner, boolean mine, int kind, ItemStack icon, Component name,
            long have, long room, long target, boolean trouble, Component note, Component word, Optional<BlockPos> at) {

        private static void write(RegistryFriendlyByteBuf buf, Shelf shelf) {
            buf.writeUtf(shelf.place);
            buf.writeUtf(shelf.good);
            buf.writeUtf(shelf.owner);
            buf.writeBoolean(shelf.mine);
            buf.writeByte(shelf.kind);
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, shelf.icon);
            ComponentSerialization.STREAM_CODEC.encode(buf, shelf.name);
            buf.writeVarLong(shelf.have);
            buf.writeVarLong(shelf.room);
            buf.writeVarLong(shelf.target);
            buf.writeBoolean(shelf.trouble);
            ComponentSerialization.STREAM_CODEC.encode(buf, shelf.note);
            ComponentSerialization.STREAM_CODEC.encode(buf, shelf.word);
            buf.writeOptional(shelf.at, (o, q) -> o.writeBlockPos(q));
        }

        private static Shelf read(RegistryFriendlyByteBuf buf) {
            return new Shelf(buf.readUtf(), buf.readUtf(), buf.readUtf(), buf.readBoolean(), buf.readByte(),
                    ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), ComponentSerialization.STREAM_CODEC.decode(buf),
                    buf.readVarLong(), buf.readVarLong(), buf.readVarLong(), buf.readBoolean(),
                    ComponentSerialization.STREAM_CODEC.decode(buf), ComponentSerialization.STREAM_CODEC.decode(buf),
                    buf.readOptional(o -> o.readBlockPos()));
        }
    }

    public record Load(String place, String good, boolean source, ItemStack icon, Component name, long have,
            long free) {

        private static void write(RegistryFriendlyByteBuf buf, Load load) {
            buf.writeUtf(load.place);
            buf.writeUtf(load.good);
            buf.writeBoolean(load.source);
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, load.icon);
            ComponentSerialization.STREAM_CODEC.encode(buf, load.name);
            buf.writeVarLong(load.have);
            buf.writeVarLong(load.free);
        }

        private static Load read(RegistryFriendlyByteBuf buf) {
            return new Load(buf.readUtf(), buf.readUtf(), buf.readBoolean(),
                    ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), ComponentSerialization.STREAM_CODEC.decode(buf),
                    buf.readVarLong(), buf.readVarLong());
        }
    }

    public record View(long time, List<Train> trains, List<String> stations, List<Shelf> shelves, List<Load> loads,
            String near, List<Queue.Row> queue, Component answer) implements CustomPacketPayload {
        static final Type<View> TYPE = new Type<>(KreiatDispatch.id("view"));
        static final StreamCodec<RegistryFriendlyByteBuf, View> CODEC = StreamCodec.of(View::write, View::read);

        @Override
        public Type<View> type() {
            return TYPE;
        }

        private static void write(RegistryFriendlyByteBuf buf, View view) {
            Map<String, Integer> names = new LinkedHashMap<>();
            for (Train train : view.trains) {
                for (List<Bar> l : List.of(train.past, train.ahead)) {
                    for (Bar bar : l) {
                        for (String s : new String[] {bar.from(), bar.to(), bar.other()}) {
                            if (s != null) names.putIfAbsent(s, names.size());
                        }
                    }
                }
            }
            buf.writeVarLong(view.time);
            buf.writeCollection(names.keySet(), (o, s) -> o.writeUtf(s));
            buf.writeCollection(view.stations, (o, s) -> o.writeUtf(s));
            buf.writeUtf(view.near);
            ComponentSerialization.STREAM_CODEC.encode(buf, view.answer);
            buf.writeVarInt(view.queue.size());
            for (Queue.Row row : view.queue) Queue.Row.write(buf, row);
            buf.writeVarInt(view.shelves.size());
            for (Shelf shelf : view.shelves) Shelf.write(buf, shelf);
            buf.writeVarInt(view.loads.size());
            for (Load load : view.loads) Load.write(buf, load);
            buf.writeVarInt(view.trains.size());
            for (Train train : view.trains) {
                buf.writeUUID(train.id);
                buf.writeUtf(train.name);
                ComponentSerialization.STREAM_CODEC.encode(buf, train.type);
                ComponentSerialization.STREAM_CODEC.encode(buf, train.parts);
                buf.writeUtf(train.owner);
                buf.writeBoolean(train.mine);
                ComponentSerialization.STREAM_CODEC.encode(buf, train.state);
                ComponentSerialization.STREAM_CODEC.encode(buf, train.fuel);
                buf.writeCollection(train.stops, (o, s) -> o.writeUtf(s));
                buf.writeVarInt(train.stop);
                buf.writeVarLong(train.every);
                buf.writeVarLong(train.next);
                buf.writeVarLong(train.late);
                buf.writeBoolean(train.hold);
                buf.writeBoolean(train.cargo);
                buf.writeVarInt(train.cut);
                buf.writeOptional(train.shade, (o, u) -> o.writeUUID(u));
                buf.writeBoolean(train.stuck);
                buf.writeVarInt(train.speed);
                buf.writeByte(train.tank);
                buf.writeCollection(train.way, (o, h) -> Way.Halt.write((RegistryFriendlyByteBuf) o, h));
                for (List<Bar> l : List.of(train.past, train.ahead)) {
                    buf.writeVarInt(l.size());
                    for (Bar bar : l) {
                        buf.writeByte(bar.kind().ordinal());
                        buf.writeVarInt(names.get(bar.from()));
                        buf.writeVarInt(names.get(bar.to()));
                        buf.writeVarLong(bar.start());
                        buf.writeVarInt((int) Math.max(0, bar.end() - bar.start()));
                        buf.writeByte(bar.why().ordinal());
                        buf.writeVarInt(bar.other() == null ? 0 : 1 + names.get(bar.other()));
                        buf.writeVarInt((int) Math.round(bar.length()));
                    }
                }
            }
        }

        private static View read(RegistryFriendlyByteBuf buf) {
            long time = buf.readVarLong();
            List<String> names = buf.readList(o -> o.readUtf()), stations = buf.readList(o -> o.readUtf());
            String near = buf.readUtf();
            Component answer = ComponentSerialization.STREAM_CODEC.decode(buf);
            List<Queue.Row> queue = new ArrayList<>();
            for (int n = buf.readVarInt(); n > 0; n--) queue.add(Queue.Row.read(buf));
            List<Shelf> shelves = new ArrayList<>();
            for (int n = buf.readVarInt(); n > 0; n--) shelves.add(Shelf.read(buf));
            List<Load> loads = new ArrayList<>();
            for (int n = buf.readVarInt(); n > 0; n--) loads.add(Load.read(buf));
            List<Train> r = new ArrayList<>();
            for (int n = buf.readVarInt(); n > 0; n--) {
                UUID id = buf.readUUID();
                String name = buf.readUtf();
                Component type = ComponentSerialization.STREAM_CODEC.decode(buf),
                        parts = ComponentSerialization.STREAM_CODEC.decode(buf);
                String owner = buf.readUtf();
                boolean mine = buf.readBoolean();
                Component state = ComponentSerialization.STREAM_CODEC.decode(buf),
                        fuel = ComponentSerialization.STREAM_CODEC.decode(buf);
                List<String> stops = buf.readList(o -> o.readUtf());
                int stop = buf.readVarInt();
                long every = buf.readVarLong(), next = buf.readVarLong(), late = buf.readVarLong();
                boolean hold = buf.readBoolean(), cargo = buf.readBoolean();
                int cut = buf.readVarInt();
                Optional<UUID> shade = buf.readOptional(o -> o.readUUID());
                boolean stuck = buf.readBoolean();
                int speed = buf.readVarInt(), tank = buf.readByte();
                List<Way.Halt> way = buf.readList(o -> Way.Halt.read((RegistryFriendlyByteBuf) o));
                List<List<Bar>> two = new ArrayList<>();
                for (int k = 0; k < 2; k++) {
                    List<Bar> l = new ArrayList<>();
                    for (int m = buf.readVarInt(); m > 0; m--) {
                        Forecast.Kind kind = Forecast.Kind.values()[buf.readByte()];
                        String from = names.get(buf.readVarInt()), to = names.get(buf.readVarInt());
                        long start = buf.readVarLong(), end = start + buf.readVarInt();
                        Journal.Why why = Journal.Why.values()[buf.readByte()];
                        int other = buf.readVarInt();
                        l.add(new Bar(name, kind, from, to, start, end, why, other == 0 ? null
                                : names.get(other - 1), buf.readVarInt()));
                    }
                    two.add(l);
                }
                r.add(new Train(id, name, type, parts, owner, mine, state, fuel, stops, stop, every, next, late, hold,
                        cargo, cut, two.get(0), two.get(1), shade, stuck, speed, tank, way));
            }
            return new View(time, r, stations, shelves, loads, near, queue, answer);
        }
    }

    public record Order(UUID train, String action, List<String> stops, int minutes) implements CustomPacketPayload {
        static final Type<Order> TYPE = new Type<>(KreiatDispatch.id("order"));
        static final StreamCodec<RegistryFriendlyByteBuf, Order> CODEC = StreamCodec.of((b, x) -> {
            b.writeUUID(x.train);
            b.writeUtf(x.action, 16);
            b.writeCollection(x.stops, (o, s) -> o.writeUtf(s));
            b.writeVarInt(x.minutes);
        }, b -> new Order(b.readUUID(), b.readUtf(16), b.readList(o -> o.readUtf()), b.readVarInt()));

        @Override
        public Type<Order> type() {
            return TYPE;
        }
    }

    public record Store(String action, String place, String good, String owner, int kind, long target,
            BlockPos at) implements CustomPacketPayload {
        static final Type<Store> TYPE = new Type<>(KreiatDispatch.id("store"));
        static final StreamCodec<RegistryFriendlyByteBuf, Store> CODEC = StreamCodec.of((b, x) -> {
            b.writeUtf(x.action, 16);
            b.writeUtf(x.place);
            b.writeUtf(x.good);
            b.writeUtf(x.owner);
            b.writeByte(x.kind);
            b.writeVarLong(x.target);
            b.writeBlockPos(x.at);
        },
                b -> new Store(b.readUtf(16), b.readUtf(), b.readUtf(), b.readUtf(), b.readByte(), b.readVarLong(),
                    b.readBlockPos()));

        @Override
        public Type<Store> type() {
            return TYPE;
        }
    }

    public record Open(Optional<UUID> train) implements CustomPacketPayload {
        static final Type<Open> TYPE = new Type<>(KreiatDispatch.id("open"));
        static final StreamCodec<RegistryFriendlyByteBuf, Open> CODEC = StreamCodec.of((b,
                x) -> b.writeOptional(x.train,
                (o, u) -> o.writeUUID(u)), b -> new Open(b.readOptional(o -> o.readUUID())));

        @Override
        public Type<Open> type() {
            return TYPE;
        }
    }

    public record Mode(int kind) implements CustomPacketPayload {
        static final Type<Mode> TYPE = new Type<>(KreiatDispatch.id("mode"));
        static final StreamCodec<RegistryFriendlyByteBuf, Mode> CODEC = StreamCodec.of((b, x) -> b.writeByte(x.kind),
                b -> new Mode(b.readByte()));

        @Override
        public Type<Mode> type() {
            return TYPE;
        }
    }

    public record Spot(int kind, List<BlockPos> boxes, List<BlockPos> valves, Optional<BlockPos> dock,
            List<Component> lines) {}

    public record Spots(List<Spot> all, Optional<BlockPos> half) implements CustomPacketPayload {
        static final Type<Spots> TYPE = new Type<>(KreiatDispatch.id("spots"));
        static final StreamCodec<RegistryFriendlyByteBuf, Spots> CODEC = StreamCodec.of((b, x) -> {
            b.writeVarInt(x.all.size());
            for (Spot spot : x.all) {
                b.writeByte(spot.kind);
                b.writeCollection(spot.boxes, (q, p) -> q.writeBlockPos(p));
                b.writeCollection(spot.valves, (q, p) -> q.writeBlockPos(p));
                b.writeOptional(spot.dock, (q, p) -> q.writeBlockPos(p));
                b.writeVarInt(spot.lines.size());
                for (Component text : spot.lines) ComponentSerialization.STREAM_CODEC.encode(b, text);
            }
            b.writeOptional(x.half, (q, p) -> q.writeBlockPos(p));
        }, b -> {
            List<Spot> r = new ArrayList<>();
            for (int i = b.readVarInt(); i > 0; i--) {
                int kind = b.readByte();
                List<BlockPos> boxes = b.readList(q -> q.readBlockPos()), valves = b.readList(q -> q.readBlockPos());
                Optional<BlockPos> dock = b.readOptional(q -> q.readBlockPos());
                List<Component> l = new ArrayList<>();
                for (int n = b.readVarInt(); n > 0; n--) {
                    l.add(ComponentSerialization.STREAM_CODEC.decode(b));
                }
                r.add(new Spot(kind, boxes, valves, dock, l));
            }
            return new Spots(r, b.readOptional(q -> q.readBlockPos()));
        });

        @Override
        public Type<Spots> type() {
            return TYPE;
        }
    }

    public record Row(ItemStack item, long target, long have) {

        private static void write(RegistryFriendlyByteBuf buf, Row row) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, row.item);
            buf.writeVarLong(row.target);
            buf.writeVarLong(row.have);
        }

        private static Row read(RegistryFriendlyByteBuf buf) {
            return new Row(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), buf.readVarLong(), buf.readVarLong());
        }

        private static void write(RegistryFriendlyByteBuf buf, List<Row> l) {
            buf.writeVarInt(l.size());
            for (Row row : l) write(buf, row);
        }

        private static List<Row> list(RegistryFriendlyByteBuf buf) {
            List<Row> r = new ArrayList<>();
            int n = buf.readVarInt();
            if (n > ROWS) throw new DecoderException("rows " + n);
            while (n-- > 0) r.add(read(buf));
            return r;
        }
    }

    public static final int ROWS = 9;

    public record Menu(BlockPos at, int kind, String good, long target, long have, long all, List<String> places,
            List<Row> list, List<ItemStack> inside, int slots, Component note) implements CustomPacketPayload {
        static final Type<Menu> TYPE = new Type<>(KreiatDispatch.id("menu"));
        static final StreamCodec<RegistryFriendlyByteBuf, Menu> CODEC = StreamCodec.of((b, x) -> {
            b.writeBlockPos(x.at);
            b.writeByte(x.kind);
            b.writeUtf(x.good);
            b.writeVarLong(x.target);
            b.writeVarLong(x.have);
            b.writeVarLong(x.all);
            b.writeCollection(x.places, (o, s) -> o.writeUtf(s));
            Row.write(b, x.list);
            b.writeVarInt(x.inside.size());
            for (ItemStack stack : x.inside) ItemStack.OPTIONAL_STREAM_CODEC.encode(b, stack);
            b.writeVarInt(x.slots);
            ComponentSerialization.STREAM_CODEC.encode(b, x.note);
        }, b -> {
            BlockPos pos = b.readBlockPos();
            int kind = b.readByte();
            String good = b.readUtf();
            long target = b.readVarLong(), have = b.readVarLong(), all = b.readVarLong();
            List<String> places = b.readList(o -> o.readUtf());
            List<Row> list = Row.list(b);
            List<ItemStack> inside = new ArrayList<>();
            for (int n = b.readVarInt(); n > 0; n--) inside.add(ItemStack.OPTIONAL_STREAM_CODEC.decode(b));
            return new Menu(pos, kind, good, target, have, all, places, list, inside, b.readVarInt(),
                    ComponentSerialization.STREAM_CODEC.decode(b));
        });

        @Override
        public Type<Menu> type() {
            return TYPE;
        }
    }

    public record Point(String action, BlockPos at, int kind, String place, String good, long target,
            List<Row> list) implements CustomPacketPayload {
        static final Type<Point> TYPE = new Type<>(KreiatDispatch.id("point"));
        static final StreamCodec<RegistryFriendlyByteBuf, Point> CODEC = StreamCodec.of((b, x) -> {
            b.writeUtf(x.action, 16);
            b.writeBlockPos(x.at);
            b.writeByte(x.kind);
            b.writeUtf(x.place);
            b.writeUtf(x.good);
            b.writeVarLong(x.target);
            Row.write(b, x.list);
        },
                b -> new Point(b.readUtf(16), b.readBlockPos(), b.readByte(), b.readUtf(), b.readUtf(), b.readVarLong(),
                    Row.list(b)));

        @Override
        public Type<Point> type() {
            return TYPE;
        }
    }

    public static Consumer<Spots> spots = v -> {};
    public static Consumer<Menu> menu = v -> {};
    public static Consumer<View> screen = v -> {};
    public static Consumer<Open> opens = v -> {};
    private static final Set<UUID> WATCHING = new HashSet<>();

    static void register(RegisterPayloadHandlersEvent e) {
        var r = e.registrar("1");
        r.playToServer(Watch.TYPE, Watch.CODEC, Wire::watch);
        r.playToServer(Order.TYPE, Order.CODEC, Wire::order);
        Queue.register(r);
        r.playToServer(Store.TYPE, Store.CODEC, Wire::store);
        r.playToServer(Mode.TYPE, Mode.CODEC, (o, c) -> Pointer.mode(c.player(), o.kind));
        r.playToServer(Point.TYPE, Point.CODEC, (o, c) -> {
            if (c.player() instanceof ServerPlayer p) Pointer.change(p, o);
        });
        r.playToClient(Spots.TYPE, Spots.CODEC, (o, c) -> spots.accept(o));
        r.playToClient(Menu.TYPE, Menu.CODEC, (o, c) -> menu.accept(o));
        r.playToClient(View.TYPE, View.CODEC, (v, c) -> screen.accept(v));
        r.playToClient(Open.TYPE, Open.CODEC, (v, c) -> opens.accept(v));
        Chart.register(r);
        Portrait.register(r);
        Fleet.register(r);
        Needs.register(r);
        Choice.register(r);
        Settings.register(r);
    }

    static void open(ServerPlayer player, TrainRec t) {
        WATCHING.add(player.getUUID());
        send(player, null);
        PacketDistributor.sendToPlayer(player, new Open(Optional.ofNullable(t == null ? null : t.train)));
    }

    static void forget() {
        WATCHING.clear();
        Needs.forget();
    }

    private static void watch(Watch w, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer p)) return;
        Chart.watch(p.getUUID(), w.open == 2 || w.open == 4);
        Fleet.watch(p.getUUID(), w.open == 3 || w.open == 4);
        if (w.open == 1 || w.open == 2) Fleet.early(p.getUUID());
        if (w.open == 0) {
            WATCHING.remove(p.getUUID());
            return;
        }
        WATCHING.add(p.getUUID());
        Needs.fresh(p.getUUID());
        send(p, null);
    }

    private static void order(Order o, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer p)) return;
        if (o.action().equals("path")) {
            Chart.ask(p.getUUID(), o.train(), o.stops());
            return;
        }
        send(p, Commands.order(p, o));
    }

    private static void store(Store o, IPayloadContext context) {
        if (!(context.player() instanceof ServerPlayer p)) return;
        send(p, Commands.store(p, o));
    }

    static void answer(ServerPlayer player, Component text) {
        send(player, text);
    }

    static void tick(MinecraftServer server) {
        for (Iterator<UUID> it = WATCHING.iterator(); it.hasNext();) {
            ServerPlayer player = server.getPlayerList().getPlayer(it.next());
            if (player == null) {
                it.remove();
            } else {
                send(player, null);
            }
        }
    }

    private static List<Load> loads(DispatchData data, UUID who) {
        List<Load> r = new ArrayList<>();
        for (ShelfRec x : data.shelves) {
            if (x.fuel || !x.shelf.owner.equals(who.toString())
                    || x.head == null && data.shelves.stream().anyMatch(y -> y.head == x)) {
                continue;
            }
            r.add(new Load(x.shelf.place, x.shelf.good, x.shelf.role == Supply.Role.SOURCE, Stock.icon(x.shelf.good),
                    Stock.name(x.shelf.good), Math.max(0, x.shelf.have), Math.max(0, x.shelf.room)));
        }
        return r;
    }

    /**
     * Loconautics keeps a Create train for every consist: that is what the Create map draws.
     */
    private static Optional<UUID> shade(UUID train) {
        var x = CreateTrainShadow.of(train);
        return x == null ? Optional.empty() : Optional.of(x.id);
    }

    private static int speed(UUID train) {
        var x = Loco.train(train);
        return x == null ? 0 : (int) Math.round(Math.abs(x.speed()) * 200);
    }

    private static void send(ServerPlayer player, Component answer) {
        MinecraftServer s = player.server;
        DispatchData data = DispatchData.get(s);
        long now = s.overworld().getGameTime();
        Forecast.Result result = Board.last();
        UUID desk = player.getUUID();
        List<Train> r = new ArrayList<>();
        for (TrainRec t : data.trains.values()) {
            if (t.owner.equals(desk)) {
                Run x = Shunt.main(t.run);
                String id = t.train.toString();
                List<Bar> ahead = new ArrayList<>();
                if (result != null) {
                    for (Bar bar : result.bars()) {
                        if (bar.train().equals(id) && bar.end() >= now) {
                            ahead.add(bar.other() == null ? bar : new Bar(id, bar.kind(), bar.from(), bar.to(),
                                    bar.start(), bar.end(),
                                    Control.sound(new Journal.Reason(bar.why(), bar.other())).why(),
                                    Service.name(bar.other()), bar.length()));
                        }
                    }
                }
                Component[] type = Stock.type(t);
                r.add(new Train(t.train, t.name, type[0], type[1], t.ownerName, Commands.may(player, t),
                        Service.describe(t), Service.power(t), x == null ? List.of() : Shunt.words(x),
                        x == null ? 0 : x.stop, x == null ? 0 : x.then > 0 ? -1200 : x.every, x == null ? 0 : x.next,
                        x == null ? 0 : x.late, t.hold, t.cargo, Cab.cargo(t), Board.past(t.train, now), ahead,
                        shade(t.train), Service.stuck(t), speed(t.train), Way.tank(t), Way.of(data, t)));
            }
        }

        for (HelpRec help : data.helps.values()) {
            if (help.stage == HelpRec.JOINED && !help.wagon && help.tractor.owner.equals(desk)
                    && Rescue.state(help.tractor) != null) {
                r.add(new Train(help.tractor.train, help.tractor.name,
                        Component.translatable("kreiat_dispatch.type.loco"), Component.empty(), help.tractor.ownerName,
                        false, Rescue.state(help.tractor), Component.empty(), List.of(), 0, 0, 0, 0, false, false, 2,
                        List.of(), List.of(), Optional.empty(), false, 0, -1, List.of()));
            }
        }
        PacketDistributor.sendToPlayer(player, new View(now, r, Service.stations(desk), Commands.shelves(player),
                loads(data, desk), Service.near(player), Queue.rows(data, desk),
                answer == null ? Component.empty() : answer));
        Needs.send(player, data);
    }
}
