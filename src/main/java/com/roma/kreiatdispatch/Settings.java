package com.roma.kreiatdispatch;

import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;
import kreiat.dispatch.core.Words;
import kreiat.dispatch.core.Words.Role;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Settings of the whole mod, kept in config/kreiat_dispatch-common.toml. On a server only its own file counts.
 */
public final class Settings {
    public static final int LENGTH = 200;
    private static final int NAMES = 20;

    public enum Key {
        SPEED(100, 20, 100, "Speed of the trains, % of their top speed"),
        CURVES(75, 30, 100, "Speed on curves, % of the top speed. Lower where the train could tip over"),
        HORN_FAR(20, 10, 45, "How many blocks ahead the horn warns animals and sounds at obstacles"),
        IDLE(30, 0, 600, "After how many seconds of waiting the engine is switched off, 0 = never"),
        RESERVE(20, 0, 100, "Spare fuel for a trip, %"),
        FLEE(70, 0, 100, "How many of the animals run away from the horn, %"),
        LIGHT_NIGHT("Lights at night"),
        LIGHT_RAIN("Lights in the rain"),
        LIGHT_TUNNEL("Lights in tunnels"),
        HORN_START("Horn before departure"),
        HORN_PLAYERS("Horn at players on the tracks"),
        HORN_ANIMALS("Horn at animals and mobs on the tracks"),
        HORN_BLOCKS("Horn at blocks, vehicles and other trains on the tracks"),
        HELPERS("Call a helper engine when a train is too heavy"),
        CLEANERS("Send a train with a Track Cleaner to clear the tracks"),
        CHAT("Messages about the trains in the chat");

        public final int usual, low, high;
        private final String about;

        Key(int usual, int low, int high, String about) {
            this.usual = usual;
            this.low = low;
            this.high = high;
            this.about = about;
        }

        Key(String about) {
            this(1, 0, 1, about);
        }

        private boolean flag() {
            return high == 1;
        }

        private String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum Name {
        ENGINE, ENGINE_STOP, ENGINE_CAR, HORN, LIGHT, LIGHT_REAR, CLEANER, IGNORE;

        private Optional<Role> role() {
            return this == IGNORE ? Optional.empty() : Optional.of(Role.valueOf(name()));
        }
    }

    public record Values(List<Integer> numbers, List<List<String>> names, boolean may) implements CustomPacketPayload {
        static final Type<Values> TYPE = new Type<>(KreiatDispatch.id("settings"));
        static final StreamCodec<RegistryFriendlyByteBuf, Values> CODEC = StreamCodec.of((b, v) -> {
            b.writeCollection(v.numbers, (o, n) -> o.writeVarInt(n));
            b.writeCollection(v.names, (o, l) -> o.writeCollection(l, (q, s) -> q.writeUtf(s)));
            b.writeBoolean(v.may);
        }, b -> new Values(b.readList(o -> o.readVarInt()), b.readList(o -> o.readList(q -> q.readUtf())),
                b.readBoolean()));

        public static final Values USUAL = new Values(Stream.of(Key.values()).map(k -> k.usual).toList(),
                Stream.of(Name.values()).map(n -> List.<String>of()).toList(), true);

        @Override
        public Type<Values> type() {
            return TYPE;
        }

        private Values tidy() {
            List<Integer> n = new ArrayList<>();
            for (Key key : Key.values()) {
                int i = key.ordinal();
                n.add(i < numbers.size() ? Math.clamp(numbers.get(i), key.low, key.high) : key.usual);
            }
            List<List<String>> l = new ArrayList<>();
            for (Name name : Name.values()) {
                int i = name.ordinal();
                l.add(i >= names.size() ? List.of() : names.get(i)
                        .stream()
                        .filter(s -> !s.isBlank() && s.length() <= LENGTH)
                        .limit(NAMES)
                        .toList());
            }
            return new Values(List.copyOf(n), List.copyOf(l), may);
        }
    }

    public record Ask() implements CustomPacketPayload {
        static final Type<Ask> TYPE = new Type<>(KreiatDispatch.id("settings_ask"));
        static final StreamCodec<RegistryFriendlyByteBuf, Ask> CODEC = StreamCodec.unit(new Ask());

        @Override
        public Type<Ask> type() {
            return TYPE;
        }
    }

    public static Consumer<Values> show = v -> {};

    private static final Map<Key, ModConfigSpec.ConfigValue<?>> NUMBERS = new EnumMap<>(Key.class);
    private static final Map<Name, ModConfigSpec.ConfigValue<List<? extends String>>> LABELS =
            new EnumMap<>(Name.class);
    static final ModConfigSpec SPEC = spec();

    private static volatile Values now = Values.USUAL;
    private static volatile Map<String, Optional<Role>> own = Map.of();

    private static ModConfigSpec spec() {
        var b = new ModConfigSpec.Builder();
        b.push("trains");
        for (Key key : Key.values()) {
            b.comment(key.about);
            NUMBERS.put(key, key.flag() ? b.define(key.id(), true)
                    : b.defineInRange(key.id(), key.usual, key.low, key.high));
        }
        b.pop();
        b.comment("Your own names of the buttons in the cab, as written on the button. The usual names work as well.",
                "The driver never touches the buttons listed in \"ignore\".").push("buttons");
        for (Name name : Name.values()) {
            LABELS.put(name, b.defineListAllowEmpty(name.name().toLowerCase(Locale.ROOT), List.of(), () -> "",
                    x -> x instanceof String));
        }
        b.pop();
        return b.build();
    }

    static void load() {
        List<Integer> n = new ArrayList<>();
        for (var x : NUMBERS.values()) n.add(x.get() instanceof Boolean on ? on ? 1 : 0 : (Integer) x.get());
        List<List<String>> l = new ArrayList<>();
        for (var x : LABELS.values()) l.add(List.copyOf(x.get()));
        use(new Values(n, l, true).tidy());
    }

    private static void use(Values v) {
        Map<String, Optional<Role>> m = new HashMap<>();
        for (Name name : Name.values()) {
            for (String s : v.names.get(name.ordinal())) m.putIfAbsent(Words.plain(s), name.role());
        }
        now = v;
        own = m;
    }

    @SuppressWarnings("unchecked")
    public static void save(Values values) {
        Values v = values.tidy();
        NUMBERS.forEach((key, x) -> {
            int n = v.numbers.get(key.ordinal());
            ((ModConfigSpec.ConfigValue<Object>) x).set(key.flag() ? (Object) (n == 1) : (Object) n);
        });
        LABELS.forEach((name, x) -> x.set(v.names.get(name.ordinal())));
        SPEC.save();
        use(v);
    }

    public static Values now() {
        return now;
    }

    public static int get(Key key) {
        return now.numbers.get(key.ordinal());
    }

    public static boolean on(Key key) {
        return get(key) > 0;
    }

    public static double share(Key key) {
        return get(key) / 100.0;
    }

    static int idle() {
        return on(Key.IDLE) ? get(Key.IDLE) * 20 : Integer.MAX_VALUE;
    }

    static Role role(String label) {
        Optional<Role> r = own.get(Words.plain(label));
        return r == null ? Words.role(label) : r.orElse(null);
    }

    static void register(PayloadRegistrar r) {
        r.playToServer(Ask.TYPE, Ask.CODEC, (o, c) -> answer(c));
        r.playBidirectional(Values.TYPE, Values.CODEC, (v, c) -> {
            if (c.flow().isClientbound()) {
                show.accept(v);
            } else {
                if (may(c)) save(v);
                answer(c);
            }
        });
    }

    private static boolean may(IPayloadContext c) {
        return c.player().hasPermissions(2);
    }

    private static void answer(IPayloadContext c) {
        PacketDistributor.sendToPlayer((ServerPlayer) c.player(), new Values(now.numbers, now.names, may(c)));
    }

    private Settings() {}
}
