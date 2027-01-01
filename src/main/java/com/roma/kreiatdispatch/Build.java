package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.train.TrainStatusChat;
import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.roma.kreiatdispatch.DispatchData.*;
import java.util.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;

public final class Build {

    public record Group(UUID id, String name, List<UUID> cars, Component where, boolean ok) {

        static void write(RegistryFriendlyByteBuf buf, Group group) {
            buf.writeUUID(group.id);
            buf.writeUtf(group.name);
            buf.writeCollection(group.cars, (o, u) -> o.writeUUID(u));
            ComponentSerialization.STREAM_CODEC.encode(buf, group.where);
            buf.writeBoolean(group.ok);
        }

        static Group read(RegistryFriendlyByteBuf buf) {
            return new Group(buf.readUUID(), buf.readUtf(), buf.readList(o -> o.readUUID()),
                    ComponentSerialization.STREAM_CODEC.decode(buf), buf.readBoolean());
        }
    }

    static final String MARK = "+#";
    static final String DO = "*#";
    static final String OFF = "=#";

    static Set<UUID> cars(String act) {
        int k = act.indexOf(':'), z = act.indexOf('@');
        return Shunt.ids(act.substring(k + 1, z < 0 ? act.length() : z));
    }

    static String good(String act) {
        int z = act.indexOf('@');
        return z < 0 || !act.startsWith("item:", z + 1) && !act.startsWith("fluid:", z + 1) ? "" : act.substring(z + 1);
    }

    static void act(Run run, String a, List<WagonRec> taken) throws CommandSyntaxException {
        int n = run.stops.size() - 1, k = a.indexOf(':');
        Set<UUID> cars = k < 0 ? Set.of() : cars(a);
        if (n < 0 || cars.isEmpty()) return;
        String ids = String.join(",", cars.stream().map(UUID::toString).toList()), good = good(a);
        switch(a.substring(0, k)) {
            case "in", "out" ->
                {
                    while (run.acts.size() <= n) run.acts.add("");
                    run.acts.set(n, a.substring(0, k + 1) + ids + (good.isEmpty() ? "" : "@" + good));
                }
            case "leave" ->
                {
                    String name = null;
                    for (WagonRec wagons : taken) {
                        if (name == null && wagons.cars.stream().anyMatch(cars::contains)) {
                            name = wagons.name;
                        }
                    }
                    run.ops.set(n, "-@" + ids + " "
                            + (name == null ? Rescue.called(cars, "kreiat_dispatch.build.wagons") : name));
                }
            default ->
                {}
        }
    }

    static List<Group> consists(UUID who, DispatchData data) {
        List<Group> r = new ArrayList<>();
        for (SableTrain x : SableTrainRegistry.all()) {
            if (x.isGhost() || x.car() == null || !Fleet.loco(x)) continue;
            List<SableTrain> l = SableScheduleRuntime.consistCars(x);
            UUID o = Fleet.owner(data, x.id());
            if (l.size() < 2 || o != null && !o.equals(who)) continue;
            Map<UUID, Integer> no = Loco.numbers(x);
            r.add(new Group(x.id(), "", l.stream()
                    .sorted(Comparator.comparingInt(c -> c.car() == null ? 99
                        : no.getOrDefault(c.car().subLevelId(), 99)))
                    .map(SableTrain::id)
                    .toList(), Component.empty(), true));
        }
        r.sort(Comparator.comparing(Group::id));
        return r;
    }

    static List<Group> groups(UUID who, DispatchData data) {
        List<Group> r = new ArrayList<>();
        if (Control.map() == null || Control.journal() == null) return r;
        for (WagonRec w : data.wagons.values()) {
            if (!Fleet.may(data, w, who)) continue;
            TrackMap.Cluster track = Control.cluster(w.at);
            boolean going = going(data, w);
            r.add(new Group(w.cars.iterator().next(), w.name, List.copyOf(w.cars), going
                    ? Component.translatable("kreiat_dispatch.build.going")
                    : where(track), !going && track != null && Shunt.live(w) != null));
        }
        for (List<SableTrain> l : loose(data)) {
            int b = Control.standing(l);
            if (b < 0 || l.stream().anyMatch(c -> {
                UUID o = Fleet.owner(data, c.id());
                return o != null && !o.equals(who) && !Fleet.common(data, c.id());
            })) continue;
            r.add(new Group(l.get(0).id(),
                    Rescue.called(l.stream().map(SableTrain::id).toList(), "kreiat_dispatch.build.wagons"),
                    l.stream().map(SableTrain::id).toList(),
                    where(Control.cluster(Control.map().net.berths.get(b).name())), room(data, b)));
        }
        r.sort(Comparator.comparing((Group group) -> !group.ok).thenComparing(Group::name).thenComparing(Group::id));
        return r;
    }

    private static Component where(TrackMap.Cluster track) {
        return track == null ? Component.translatable("kreiat_dispatch.fleet.alone")
                : Component.translatable("kreiat_dispatch.fleet.at", Service.place(track.place));
    }

    private static boolean room(DispatchData data, int b) {
        return Control.free(b, null) || !Control.laid(data, b);
    }

    private static List<List<SableTrain>> loose(DispatchData data) {
        List<List<SableTrain>> r = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (TrainRec train : data.trains.values()) seen.addAll(train.cars);
        for (HelpRec help : data.helps.values()) seen.addAll(help.tractor.cars);
        for (WagonRec w : data.wagons.values()) seen.addAll(w.cars);
        for (SableTrain x : List.copyOf(SableTrainRegistry.all())) {
            if (x.isGhost() || x.car() == null || !seen.add(x.id())) continue;
            List<SableTrain> l = SableScheduleRuntime.consistCars(x);
            for (SableTrain c : l) seen.add(c.id());
            if (Math.abs(x.speed()) > 0.001
                    || l.stream().anyMatch(c -> c.isGhost() || data.trains.containsKey(c.id()) || Loco.body(c) == null
                        || Fleet.loco(c))) {
                continue;
            }
            r.add(l);
        }
        return r;
    }

    private static boolean going(DispatchData data, WagonRec wagons) {
        TrainRec train = Rescue.taker(data, wagons);
        return wagons.around != null || train != null && !Shunter.tidying(train);
    }

    static WagonRec take(Fleet.Who who, DispatchData data, UUID car) throws CommandSyntaxException {
        for (WagonRec w : data.wagons.values()) {
            if (w.cars.contains(car)) {
                if (!Fleet.may(data, w, who.id())) throw Commands.fail("not_yours_car");
                if (going(data, w)) throw Commands.fail("taken", w.name);
                TrainRec train = Rescue.taker(data, w);
                if (train != null) Shunter.yield(data, train);
                Fleet.lend(data, w, who.id(), who.name());
                return w;
            }
        }
        for (TrainRec train : data.trains.values()) {
            if (train.cars.contains(car) && Shunter.works(train)) {
                throw Commands.fail("sorting", train.name);
            }
        }
        for (List<SableTrain> l : loose(data)) {
            if (l.stream().anyMatch(c -> c.id().equals(car))) {
                for (SableTrain c : l) {
                    UUID o = Fleet.owner(data, c.id());
                    if (o != null && !o.equals(who.id()) && !Fleet.common(data, c.id())) {
                        throw Commands.fail("not_yours_car");
                    }
                }
                WagonRec w = Rescue.enlist(data, l, who.id(), who.name(), "kreiat_dispatch.build.wagons");
                if (w == null) {
                    throw Commands.fail("wagons_out",
                            Rescue.called(l.stream().map(SableTrain::id).toList(), "kreiat_dispatch.build.wagons"));
                }
                for (SableTrain c : l) {
                    CarRec q = Fleet.rec(data, c.id());
                    if (q.owner == null) {
                        q.owner = who.id();
                        q.ownerName = who.name();
                    }
                }
                Service.LOG.info("Wagons '{}' ({}) registered", w.name, l.size());
                return w;
            }
        }
        throw Commands.fail("no_wagons", "?");
    }

    static void fits(TrainRec train, double all, List<String> stops) throws CommandSyntaxException {
        TrackMap m = Control.map();
        if (m == null) return;
        for (String s : stops) {
            String p = m.place(s);
            double most = p == null ? 0
                    : m.net.place(p).stream().mapToDouble(b -> m.net.berths.get(b).length()).max().orElse(0);
            if (p != null && most < all) {
                throw Commands.fail("too_long", s, Math.round(all), Math.round(most));
            }
        }
    }

    private static final double GAP = 14;

    static void stow(DispatchData data, TrainRec train, String name) {
        stow(data, train, name, false);
    }

    static void stow(DispatchData data, TrainRec t, String name, boolean quiet) {
        TrackMap m = Control.map();
        SableTrain x = Loco.train(t.train);
        Flip.Head a = x == null ? null : Flip.head(x);
        if (m == null || x == null || Control.journal() == null) return;

        if (a == null || a.together() >= a.order().size()) {
            Rescue.leave(data, t);
            return;
        }
        String id = t.train.toString(), place = null;
        double near = Double.POSITIVE_INFINITY;
        for (Depot depot : data.depots) {
            String p = depot.owner().equals(t.owner) ? m.place(depot.place()) : null;
            if (p != null) {
                for (int b : m.net.place(p)) {
                    int f = m.net.door(b);
                    double far = m.net.berths.get(b).length() < t.length || !Control.free(b, t.train)
                            ? Double.POSITIVE_INFINITY : Control.journal().distance(id, Set.of(b), z -> f);
                    if (far < near) {
                        near = far;
                        place = p;
                    }
                }
            }
        }

        if (place == null) {
            for (Depot depot : data.depots) {
                if (place == null && depot.owner().equals(t.owner) && m.place(depot.place()) != null) {
                    for (String p : Shunter.around(data, m.place(depot.place()), t)) {
                        place = p;
                        break;
                    }
                }
            }
        }
        WagonRec mates = null;

        if (place == null) {
            for (Depot depot : data.depots) {
                String p = depot.owner().equals(t.owner) ? m.place(depot.place()) : null;
                if (p != null) {
                    for (WagonRec w : data.wagons.values()) {
                        TrackMap.Cluster track = Control.cluster(w.at);
                        if (track == null || !p.equals(track.place) || !w.owner.equals(t.owner) || w.around != null
                                || Rescue.wanted(data, w) || Shunt.live(w) == null
                                || !w.cars.stream().allMatch(u -> Rescue.may(data, u))) {
                            continue;
                        }
                        if (m.net.berths.get(track.idx).length() < t.length + w.near.distanceTo(w.far) + GAP) {
                            continue;
                        }
                        Shunt.Op op = new Shunt.Op(true, 0, w.name);
                        double far = Control.journal().distance(id,
                                Control.journal().doors(id, w.id.toString(), w.open), z -> Sort.facing(data, t, op, z));
                        if (far < near) {
                            near = far;
                            place = p;
                            mates = w;
                        }
                    }
                }
            }
        }
        if (place == null) {
            Service.LOG.info("Train {}: no room for the wagons at the depot, keeping them", t.name);
            if (!quiet) {
                TrainStatusChat.cannotContinue(x, Component.translatable("kreiat_dispatch.build.no_depot", t.name));
            }
            return;
        }
        List<UUID> own = new ArrayList<>();
        for (int i = a.together(); i < a.order().size(); i++) own.add(a.car(i).id());
        String s = Rescue.called(own, "kreiat_dispatch.build.wagons"), as = s;
        for (int i = 2; data.wagons(as, t.owner) != null; i++) as = s + " " + i;
        Run r = new Run();
        r.owner = t.owner;
        r.stops.add(place);
        r.ops.add(mates == null ? "-0 " + as : "+" + mates.name + "|-0 " + mates.name);
        r.then = 2;
        t.run = r;
        data.setDirty();
        Service.LOG.info("Train {}: trip finished, taking the wagons to depot '{}'{}", t.name, place, mates == null ? ""
                : ", next to wagons '" + mates.name + "'");
        Control.begin(data, t);
    }

    static boolean aside(DispatchData data, TrainRec t) {
        TrackMap m = Control.map();
        Run r = t.run;
        SableTrain x = Loco.train(t.train);
        Shunt.Op o = r == null || r.stop != r.stops.size() - 1 ? null : Shunt.op(r, r.stop);
        Flip.Head a = x == null || o == null || o.take() ? null : Flip.head(x);
        if (a == null || a.together() >= a.order().size() || r.arrivedAt >= 0) return false;
        Set<UUID> own = new LinkedHashSet<>();
        for (int i = a.together(); i < a.order().size(); i++) own.add(a.car(i).id());

        boolean all = o.cars() == null ? o.from() == 0 || o.from() == 2 : o.cars().containsAll(own);
        String at = r.stops.get(r.stop), place = m.place(at), id = t.train.toString(), op = null;
        List<String> near = Shunter.around(data, place, t);
        if (!near.isEmpty()) {
            r.stops.set(r.stop, near.get(0));
        } else if (all) {
            for (WagonRec w : data.wagons.values()) {
                TrackMap.Cluster track = Control.cluster(w.at);
                if (track == null || !track.place.equals(place) || !w.owner.equals(t.owner) || w.around != null
                        || Rescue.wanted(data, w) || Shunt.live(w) == null
                        || !w.cars.stream().allMatch(u -> Rescue.may(data, u))) {
                    continue;
                }
                if (m.net.berths.get(track.idx).length() < t.length + w.near.distanceTo(w.far) + GAP
                        || Double.isInfinite(Control.journal().distance(id,
                            Control.journal().doors(id, w.id.toString(), w.open)))) {
                    continue;
                }
                op = "+" + w.name + "|-0 " + w.name;
                r.ops.set(r.stop, op);
                break;
            }
        }
        if (near.isEmpty() && op == null) return false;
        Service.LOG.info("Train {}: track '{}' is taken, putting the wagons {}", t.name, at, op == null
                ? "at '" + near.get(0) + "'" : "next to those parked there");
        data.setDirty();
        Control.rebuild();
        return true;
    }

    private Build() {}
}
