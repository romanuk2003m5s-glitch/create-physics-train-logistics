package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.sable.SubLevelBlocks;
import com.lycoris.loconautics.content.transmission.TransmissionBlockEntity;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.roma.kreiatdispatch.DispatchData.TrainRec;
import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.lang.reflect.Field;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.BlockEntity;

final class Power {

    enum State {
        ENGINE, OFF, DRY, BURNT, SLACK, WIRE, BATTERY, MOTOR, DEAD, APART, DOWN, NONE
    }

    record Source(SableTrain car, State state, boolean late) {

        boolean works() {
            return state == State.ENGINE || state == State.WIRE || state == State.BATTERY || state == State.MOTOR;
        }

        boolean diesel() {
            return state.ordinal() < State.WIRE.ordinal();
        }
    }

    private static final Map<UUID, List<Source>> SEEN = new HashMap<>();
    private static final Map<UUID, Long> SLOW = new HashMap<>();
    private static final int SPIN = 60;

    static void forget() {
        SEEN.clear();
        SLOW.clear();
    }

    static void drop(UUID t) {
        SEEN.remove(t);
    }

    static void look(TrainRec t, List<SableTrain> cars) {
        List<ServerSubLevel> subs = new ArrayList<>();
        for (SableTrain car : cars) {
            ServerSubLevel sub = Loco.body(car);
            if (sub == null) return;
            subs.add(sub);
        }

        State wire = wire(subs);
        boolean stored = subs.stream().anyMatch(s -> SubLevelBlocks.blockEntities(s).stream().anyMatch(e -> {
            String n = e.getClass().getSimpleName();
            return n.startsWith("Accumulator") || n.startsWith("CreativeBattery");
        }));
        List<Source> r = new ArrayList<>();
        for (int i = 0; i < cars.size(); i++) {
            Set<Long> pull = new HashSet<>();
            var boxes = SubLevelBlocks.findAll(subs.get(i), TransmissionBlockEntity.class);
            if (boxes.isEmpty()) continue;
            for (var b : boxes) {
                if (b.getSpeed() != 0 && b.network != null) pull.add(b.network);
            }
            boolean engine = false, runs = false, motor = false, turns = false;
            for (var g : SubLevelBlocks.findAll(subs.get(i), GeneratingKineticBlockEntity.class)) {
                boolean on = g.getGeneratedSpeed() != 0;

                if (electric(g)) {
                    motor = true;
                    turns |= on && pull.contains(g.network);
                } else if (g.getClass().getSimpleName().contains("Engine")) {
                    engine = true;
                    runs |= on;
                }
            }
            SableTrain car = cars.get(i);
            if (engine) {
                final State state = !runs ? Fuel.dry(t, car) ? State.DRY : State.OFF : !pull.isEmpty() ? State.ENGINE
                        : motor ? State.BURNT : State.SLACK;
                boolean yet = false;
                if (state == State.BURNT || state == State.SLACK) {
                    yet = Service.time() - SLOW.computeIfAbsent(car.id(), k -> Service.time()) < SPIN;
                } else {
                    SLOW.remove(car.id());
                }
                r.add(new Source(car, yet ? State.OFF : state, yet));
            }
            if (motor && !runs && (!engine || wire != State.NONE)) {
                r.add(new Source(car, !turns ? wire : wire == State.DEAD ? State.WIRE : stored ? State.BATTERY
                        : State.MOTOR, false));
            }
        }
        SEEN.put(t.train, r);
    }

    private static boolean electric(BlockEntity be) {
        return BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock()).getPath().endsWith("electric_motor");
    }

    private static State wire(List<ServerSubLevel> subs) {
        State state = State.NONE;
        for (ServerSubLevel sub : subs) {
            for (BlockEntity be : SubLevelBlocks.blockEntities(sub)) {
                if (be.getClass().getSimpleName().equals("PantographBlockEntity")) {
                    State q = State.DEAD;
                    try {
                        q = !(Boolean) field(be, "extended").get(be) ? State.DOWN
                                : field(be, "lastConnection").get(be) == null ? State.APART : State.DEAD;
                    } catch (ReflectiveOperationException x) {
                        // another version of Electro Energetics: the contact is unknown, count it as no power
                    }
                    if (state == State.NONE || q.ordinal() < state.ordinal()) state = q;
                }
            }
        }
        return state;
    }

    private static Field field(BlockEntity be, String name) throws NoSuchFieldException {
        Field f = be.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    static Component describe(TrainRec t) {
        List<Source> l = SEEN.getOrDefault(t.train, List.of());
        var r = Component.empty();
        if (l.isEmpty()) return r;
        Map<UUID, Integer> no = Loco.numbers(l.get(0).car);
        for (Source source : l) {
            r.append(r.getSiblings().isEmpty() ? "" : ", ")
                    .append(Cab.name(no, source.car, true))
                    .append(Component.translatable("kreiat_dispatch.power."
                        + (source.late ? "starting" : source.state.name().toLowerCase(Locale.ROOT))));
            if (source.diesel()) {
                for (Fuel.Tank tank : Fuel.tanks(t.train)) {
                    if (tank.car().id().equals(source.car.id())) {
                        r.append(" " + (tank.room() == 0 ? 0 : 100 * tank.now() / tank.room()) + "%");
                    }
                }
            }
        }
        return r;
    }

    static Component why(TrainRec t) {
        List<Source> l = SEEN.getOrDefault(t.train, List.of());
        for (Source source : l) {
            if (source.state != State.OFF && source.state != State.DRY
                    && l.stream().noneMatch(q -> q.car.id().equals(source.car.id())
                        && (q.works() || q.state == State.OFF))) {
                return Component.translatable("kreiat_dispatch.why." + source.state.name().toLowerCase(Locale.ROOT),
                        Cab.name(Loco.numbers(Loco.train(t.train)), source.car, true));
            }
        }
        return null;
    }
}
