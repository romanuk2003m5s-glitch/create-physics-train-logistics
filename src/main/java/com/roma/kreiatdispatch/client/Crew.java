package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Build.Group;
import com.roma.kreiatdispatch.Choice;
import com.roma.kreiatdispatch.Fleet;
import com.roma.kreiatdispatch.Fleet.Car;
import com.roma.kreiatdispatch.Purpose;
import java.util.*;
import net.minecraft.Util;
import net.minecraft.network.chat.Component;

final class Crew {
    UUID loco;
    final Set<UUID> cars = new LinkedHashSet<>();
    boolean manual;
    boolean move;
    List<String> goods = List.of(), stops = List.of();
    private Choice.Answer got;
    private Object asked;
    private long when;
    private int no;

    private static int count;
    private static Crew live;

    static void accept(Choice.Answer answer) {
        if (live != null && answer.no() == live.no) live.got = answer;
    }

    static Car car(UUID u) {
        if (FleetScreen.all != null) {
            for (Car c : FleetScreen.all.cars()) {
                if (c.id().equals(u)) return c;
            }
        }
        return null;
    }

    static boolean motor(UUID u) {
        Car c = car(u);
        return c == null || c.role() == Fleet.LOCO || c.role() == Fleet.TRACTOR;
    }

    static boolean fits(Car car, String good) {
        return car != null && car.role() != Fleet.LOCO && car.role() != Fleet.TRACTOR && car.takes(good)
                && Purpose.takes(car.load(), good);
    }

    boolean suits(Car car) {
        return car != null && car.role() != Fleet.LOCO && car.role() != Fleet.TRACTOR
                && (move || goods.isEmpty() || goods.stream().anyMatch(g -> fits(car, g)));
    }

    static List<Group> groups() {
        return FleetScreen.all == null ? List.of() : FleetScreen.all.groups().stream().filter(Group::ok).toList();
    }

    static List<UUID> consist(UUID loco) {
        if (loco != null && FleetScreen.all != null) {
            for (Group group : FleetScreen.all.trains()) {
                if (group.id().equals(loco)) return group.cars();
            }
        }
        return loco == null ? List.of() : List.of(loco);
    }

    void tick() {
        live = this;

        if (FleetScreen.all != null && manual) {
            Set<UUID> free = new HashSet<>(consist(loco()));
            for (Group group : groups()) free.addAll(group.cars());
            cars.retainAll(free);
        }
        if (loco != null && FleetScreen.all != null && car(loco) == null) loco = null;
        Object now = List.of(goods, stops, String.valueOf(loco), manual, List.copyOf(cars), move);
        long time = Util.getMillis();
        if (now.equals(asked) && time - when < 4000) return;
        if (!now.equals(asked)) when = 0;
        asked = now;
        if (manual && cars.isEmpty() || !manual && move) {
            got = null;
            no = ++count;
            return;
        }
        when = time;
        no = ++count;
        Panel.send(new Choice.Ask(no, goods, stops, manual ? List.copyOf(cars)
                : List.of(), Optional.ofNullable(loco), move));
    }

    boolean auto() {
        return loco == null && (!manual || move);
    }

    UUID loco() {
        return loco != null ? loco : got == null ? null : got.loco().orElse(null);
    }

    List<UUID> row() {
        return got == null ? loco == null ? List.of() : consist(loco) : got.cars();
    }

    List<UUID> wagons() {
        return row().stream().filter(u -> !motor(u)).toList();
    }

    int minutes() {
        return got == null ? -1 : got.minutes();
    }

    List<String> way() {
        return got == null || got.way().isEmpty() ? stops : got.way();
    }

    Component wrong() {
        return got == null ? Component.empty() : got.wrong();
    }

    boolean later() {
        return got != null && got.later();
    }

    boolean ready() {
        return got != null && got.loco().isPresent();
    }

    private void own() {
        if (manual) return;
        manual = true;
        cars.clear();
        cars.addAll(wagons0());
        if (loco == null && !move) loco = loco();
    }

    private List<UUID> wagons0() {
        return got == null ? List.of() : got.cars().stream().filter(u -> !motor(u)).toList();
    }

    void toggle(Collection<UUID> l) {
        own();
        if (cars.containsAll(l)) {
            cars.removeAll(l);
        } else {
            cars.addAll(l);
        }
    }

    void pick(UUID u) {
        if (manual) consist(loco()).forEach(cars::remove);
        loco = u;
    }

    void free(boolean on) {
        if (!on) {
            UUID u = loco();
            if (move) {
                loco = u;
            } else {
                own();
                loco = u;
            }
            return;
        }
        loco = null;
        if (!move) {
            manual = false;
            cars.clear();
        }
    }
}
