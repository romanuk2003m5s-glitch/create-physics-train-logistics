package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.roma.kreiatdispatch.DispatchData.*;
import com.roma.kreiatdispatch.Settings.Key;
import java.util.*;
import net.minecraft.network.chat.Component;

final class Fuel {
    private static final double KEEP = 0.1;
    private static final int STAND = 1200;
    private static final int EVERY = 100;

    record Tank(SableTrain car, long now, long room, double trips, boolean starved) {

        boolean dry() {
            return starved || now * 50 < room;
        }
    }

    private record Leaving(String from, long at, Map<UUID, Long> tanks) {}

    private static final Map<UUID, List<Tank>> TANKS = new HashMap<>();
    private static final Map<UUID, Integer> LOOKED = new HashMap<>();
    private static final Map<UUID, Leaving> LEFT = new HashMap<>();

    static void forget() {
        Power.forget();
        TANKS.clear();
        LOOKED.clear();
        LEFT.clear();
    }

    static void drop(UUID t) {
        Power.drop(t);
        TANKS.remove(t);
        LOOKED.remove(t);
        LEFT.remove(t);
    }

    static void tick(DispatchData data, TrainRec t, List<SableTrain> cars, int now) {
        if (now >= LOOKED.getOrDefault(t.train, 0)) look(data, t, cars, now);
    }

    private static void look(DispatchData data, TrainRec t, List<SableTrain> cars, int now) {
        LOOKED.put(t.train, now + EVERY);
        List<Tank> r = new ArrayList<>();
        for (SableTrain car : cars) {
            var sub = Loco.body(car);
            if (sub == null) return;
            if (!Cab.engines(sub)) continue;
            Cargo.Content content = Cargo.scan(sub);
            if (content.fuel() < 0) continue;
            double need = t.run == null ? -1 : need(data, t, car.id(), 0);
            r.add(new Tank(car, content.fuel(), content.fuelRoom(), need > 0 ? content.fuel() / need
                    : -1, content.starved()));
        }
        TANKS.put(t.train, r);
        Power.look(t, cars);
    }

    static boolean dry(TrainRec t, SableTrain car) {
        for (Tank tank : TANKS.getOrDefault(t.train, List.of())) {
            if (tank.car.id().equals(car.id())) return tank.dry();
        }
        return false;
    }

    private static String key(TrainRec t, UUID car, String from, String to) {
        return t.train + "|fuel|" + car + "|" + from + ">" + to;
    }

    private static double need(DispatchData data, TrainRec train, UUID car, int stop) {
        List<String> s = train.run.stops;
        double sum = 0;
        for (int i = stop; i < s.size(); i++) {
            String a = s.get(i), b = s.get((i + 1) % s.size());
            if (a.equals(b)) continue;
            String k = key(train, car, a, b);

            double way = spends(data, train, car, Stock.blocks(data, train, a, b)), one = data.times.count(k) > 0
                    ? data.times.get(k, 0) : way;

            if (way > 0) one = Math.min(one, 2 * way);
            if (one < 0) return -1;
            sum += one;
        }
        return sum;
    }

    private static String burn(TrainRec t, UUID car) {
        return t.train + "|burn|" + car;
    }

    private static double spends(DispatchData data, TrainRec train, UUID car, double blocks) {
        return data.times.count(burn(train, car)) == 0 || !(blocks < 1e9) ? -1
                : data.times.get(burn(train, car), 0) * blocks / Stock.SUPPLY.speed;
    }

    private static List<Tank> own(TrainRec t) {
        List<Tank> l = TANKS.getOrDefault(t.train, List.of());
        return l.stream().noneMatch(x -> Rescue.helper(x.car.id())) ? l
                : l.stream().filter(x -> !Rescue.helper(x.car.id())).toList();
    }

    static boolean lasts(DispatchData data, TrainRec train, double blocks, int stops, boolean barely) {
        double way = blocks + stops * Math.min(STAND, Settings.idle()) * Stock.SUPPLY.speed,
                spare = barely ? 1.05 : 1 + Settings.share(Key.RESERVE), keep = barely ? KEEP / 10 : KEEP;
        for (Tank tank : own(train)) {
            double need = spends(data, train, tank.car.id(), way);
            if (tank.now < spare * Math.max(0, need) + keep * tank.room) {
                return false;
            }
        }
        return true;
    }

    static void leaves(DispatchData data, TrainRec t) {
        look(t, data);
        Map<UUID, Long> m = new HashMap<>();
        for (Tank tank : TANKS.getOrDefault(t.train, List.of())) m.put(tank.car.id(), tank.now);
        LEFT.put(t.train, new Leaving(t.run.stops.get(t.run.stop), Service.time(), m));
    }

    static void stands(DispatchData data, TrainRec t) {
        look(t, data);
        Leaving leaving = LEFT.remove(t.train);
        if (leaving == null) return;
        String from = leaving.from, to = t.run.stops.get(t.run.stop);
        for (Tank tank : TANKS.getOrDefault(t.train, List.of())) {
            Long was = leaving.tanks.get(tank.car.id());

            if (was == null || was <= tank.now) continue;
            if (!from.equals(to)) data.times.add(key(t, tank.car.id(), from, to), was - tank.now);
            if (Service.time() - leaving.at > 400) {
                data.times.add(burn(t, tank.car.id()), (was - tank.now) / (double) (Service.time() - leaving.at));
            }
        }
    }

    private static void look(TrainRec t, DispatchData data) {
        SableTrain car = Loco.train(t.train);
        if (car != null) {
            look(data, t, SableScheduleRuntime.consistCars(car), LOOKED.getOrDefault(t.train, 0) - EVERY);
        }
    }

    static boolean measured(DispatchData data, TrainRec train) {
        for (Tank tank : own(train)) {
            if (data.times.count(burn(train, tank.car.id())) == 0) return false;
        }
        return true;
    }

    static boolean below(TrainRec train, double part) {
        for (Tank tank : own(train)) {
            if (tank.now < part * tank.room) return true;
        }
        return false;
    }

    static void refresh(DispatchData data, TrainRec train) {
        look(train, data);
    }

    static Component dead(TrainRec t) {
        for (Tank tank : TANKS.getOrDefault(t.train, List.of())) {
            if (tank.dry()) return Cab.name(Loco.numbers(Loco.train(t.train)), tank.car, true);
        }
        return null;
    }

    static boolean bare(TrainRec t) {
        for (Tank tank : TANKS.getOrDefault(t.train, List.of())) {
            if (tank.now * 50 < tank.room) return true;
        }
        return false;
    }

    static boolean starved(TrainRec t) {
        for (Tank tank : TANKS.getOrDefault(t.train, List.of())) {
            if (tank.dry()) return tank.starved && tank.now * 50 >= tank.room;
        }
        return false;
    }

    static boolean ready(TrainRec train) {
        for (Tank tank : own(train)) {
            if (tank.now * 20 < tank.room) return false;
        }
        return true;
    }

    static List<Tank> tanks(UUID t) {
        return TANKS.getOrDefault(t, List.of());
    }
}
