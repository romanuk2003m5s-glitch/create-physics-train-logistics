package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.sable.SubLevelBlocks;
import com.lycoris.loconautics.common.train.TrainStatusChat;
import com.lycoris.loconautics.content.bearingaxle.BearingAxleBlockEntity;
import com.lycoris.loconautics.content.bearingaxle.BearingAxleValidity;
import com.lycoris.loconautics.content.controls.panel.*;
import com.lycoris.loconautics.content.controls.panelbutton.ButtonPart;
import com.lycoris.loconautics.content.controls.panellever.LeverPart;
import com.lycoris.loconautics.content.controls.panelswitch.SwitchPart;
import com.lycoris.loconautics.content.quadrant.QuadrantSlot;
import com.lycoris.loconautics.content.transmission.TransmissionBlockEntity;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.drive.ConsistPower;
import com.roma.kreiatdispatch.DispatchData.*;
import com.simibubi.create.content.kinetics.KineticNetwork;
import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.*;
import kreiat.dispatch.core.Words;
import kreiat.dispatch.core.Words.Role;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.levelgen.Heightmap;
import org.joml.Vector3d;

/**
 * Driver and buttons: reads the labels on buttons and switches and presses them the way a player does.
 */
final class Cab {
    static final int IDLE = 600;
    private static final int ANSWER = 60;
    private static final int PRIME = 500, PRIMES = 3;
    private static final int BOUNCE = 30;
    private static final int RETRY = 600;
    private static final int LOST = 40;
    private static final int OVER = 20;
    private static final double FULL = 0.9;
    private static final int SPIN = 100;
    private static final int REST = 200, AGAIN = 2;
    private static final int FINE = 2400;
    private static final int SCAN = 100;
    private static final int HORN = 40;
    private static final int EVERY = 5, STEP = 4, AHEAD = 10, ROOF = 3;

    private record Control(BlockPos pos, QuadrantSlot slot, Role role, String label) {}

    private static final class Memo {
        Boolean want;
        boolean settled, failed, stuck;
        int tries, next, still = -1, lost = -1, dark = -1, light = -1, hornOff = -1, hold = -1, blown;
        boolean horn, back, any, can, fresh = true;
        int litter = -1;
        boolean sweep;
        int look, roll;
        List<Control> own;
        Vector3d last;
        List<Integer> motors = List.of(), lame = List.of();
        Component who = Component.empty();
        int extra;
        int scan, since = -1, over = -1, ready;
        int tired, rest, fine;
        boolean bare;
        int primes, primed;
        int pulled;
        boolean empty;
        boolean halt, heavy, told, none;
        final Map<Control, Boolean> pressed = new HashMap<>();
    }

    private static final Map<UUID, Memo> MEMO = new HashMap<>();

    static void forget() {
        MEMO.clear();
        LIMIT.clear();
        LAST.clear();
    }

    private static final Map<UUID, Double> LIMIT = new HashMap<>();

    static void drop(UUID train) {
        MEMO.remove(train);
    }

    static int cargo(TrainRec t) {
        Memo memo = MEMO.get(t.train);
        return 1 + Math.max(1, memo == null ? 1 : memo.motors.size() - memo.extra);
    }

    static boolean tractor(TrainRec t) {
        Memo memo = MEMO.get(t.train);
        return memo != null && !memo.motors.isEmpty() && memo.motors.size() == t.cars.size();
    }

    static boolean heavy(TrainRec t) {
        Memo memo = MEMO.get(t.train);
        return memo != null && memo.told && memo.heavy;
    }

    static void helped(TrainRec t) {
        MEMO.remove(t.train);
    }

    static void depart(TrainRec t) {
        MEMO.computeIfAbsent(t.train, k -> new Memo()).horn = true;
    }

    static void warn(TrainRec t) {
        MEMO.computeIfAbsent(t.train, k -> new Memo()).horn = true;
    }

    static void blow(TrainRec t, int until) {
        MEMO.computeIfAbsent(t.train, k -> new Memo()).hold = until;
    }

    static String engine(TrainRec t) {
        Memo memo = MEMO.get(t.train);
        if (memo == null || memo.want == null || memo.told) return "";
        if (memo.halt) return "starting";
        return memo.failed ? "failed" : memo.want ? memo.settled || t.legs.isEmpty() ? "" : "starting"
                : memo.settled && memo.any && !memo.stuck ? "off" : "";
    }

    private static boolean quiet(TrainRec train, int stood) {
        if (train.run != null && !train.run.fuel.isEmpty() && train.run.arrivedAt >= 0) return stood >= 60;
        long left = Service.standLeft(train);
        return left < 0 ? stood >= IDLE : left > 2 * IDLE && stood >= 60;
    }

    static boolean roll(TrainRec t) {
        Memo memo = MEMO.computeIfAbsent(t.train, k -> new Memo());
        memo.roll = 40;
        return Boolean.TRUE.equals(memo.want) && (memo.settled || memo.failed);
    }

    static boolean tick(TrainRec t, SableTrain train, ServerSubLevel sub, List<SableTrain> cars, int now) {
        Memo memo = MEMO.computeIfAbsent(t.train, k -> new Memo());
        boolean moving = Math.abs(train.speed()) > 0.001;
        if (memo.roll > 0) memo.roll--;
        if (moving || memo.roll > 0 || !t.legs.isEmpty()) {
            memo.still = -1;
        } else if (memo.still < 0) memo.still = now;
        boolean go = memo.still < 0;
        if (go ? !Boolean.TRUE.equals(memo.want) : !Boolean.FALSE.equals(memo.want) && quiet(t, now - memo.still)) {
            memo.want = go;
            again(memo, now);
        }
        if ((now + Math.floorMod(t.train.hashCode(), EVERY)) % EVERY == 0) {
            List<Control> own = memo.own = controls(sub);

            if (go && !moving && memo.want && memo.settled && memo.any && !wrong(memo, cars, true).isEmpty()) {
                if (memo.lost < 0) {
                    memo.lost = now;
                } else if (now - memo.lost >= ANSWER) again(memo, now);
            } else {
                memo.lost = -1;
            }
            boolean empty = go && Fuel.dead(t) != null;

            boolean bare = go && Fuel.bare(t);
            if (memo.bare && !bare && memo.failed) memo.primes = 0;
            if (go && memo.failed && (memo.empty && !empty || memo.bare && !bare)) {
                Service.LOG.info("Train {}: fuel is in, starting the engine", t.name);
                again(memo, now);
            }
            memo.empty = empty;
            memo.bare = bare;
            engines(t, memo, cars, now);
            pull(t, memo, cars, go, moving, now);
            light(memo, train, sub, own, now);
            clean(t, memo, sub, own, now);
        }
        if (horn(memo, train, sub, memo.own, now, !go || memo.settled || memo.failed)) {
            Alarm.sounded(t.train, now);
        }
        return go && (memo.halt || !moving && !memo.settled && !memo.failed);
    }

    private static void pull(TrainRec t, Memo memo, List<SableTrain> cars, boolean go, boolean moving, int now) {
        if (now >= memo.scan) {
            memo.scan = now + SCAN;
            memo.motors = motors(cars);
            for (int n : memo.motors) settle(Loco.body(cars.get(n - 1)), t.name, now);
            memo.extra = (int) memo.motors.stream().filter(n -> Rescue.helper(cars.get(n - 1).id())).count();
        }
        List<Integer> lame = new ArrayList<>();
        double may = 0, load = 0, real = 0;
        boolean jam = false;
        if (go) {
            for (int n : memo.motors) {
                ServerSubLevel sub = n <= cars.size() ? Loco.body(cars.get(n - 1)) : null;
                if (sub == null) return;
                BearingAxleBlockEntity axle = BearingAxleValidity.valid(sub).stream().findFirst().orElse(null);

                if (jammed(sub)) {
                    jam = true;
                } else if (!spins(sub)) lame.add(n);
                if (axle == null) continue;
                double most = power(cars.get(n - 1).id(), axle, jammed(sub));
                may += Math.min(most, axle.networkCapacity());
                real += most;
                load += axle.networkStress();
            }
        }
        if (!lame.equals(memo.lame)) {
            memo.lame = lame;
            Map<UUID, Integer> no = lame.isEmpty() ? Map.of() : Loco.numbers(cars.get(0));
            var who = Component.empty();
            for (int n : lame.stream()
                    .sorted(Comparator.comparing(n -> no.getOrDefault(id(cars.get(n - 1)), n)))
                    .toList()) {
                who.append(who.getSiblings().isEmpty() ? "" : ", ").append(name(no, cars.get(n - 1), true));
            }
            memo.who = who;
        }
        if (moving || !memo.settled) memo.ready = now;
        int pulls = memo.motors.size() - lame.size();
        if (!go || memo.heavy && pulls > memo.pulled) memo.heavy = false;
        if (go && lame.isEmpty()) t.solo = false;

        boolean some = !lame.isEmpty() && (!t.solo || pulls == 0), much = jam || load > FULL * may;
        memo.since = !some ? -1 : memo.since < 0 ? now : memo.since;
        memo.over = !much ? -1 : memo.over < 0 ? now : memo.over;
        if (moving && !memo.halt && !some && !much) memo.pulled = pulls;
        if (!memo.heavy && !some && much && now - memo.over >= OVER) {
            memo.heavy = true;

            if (load > real) memo.tired = AGAIN;
            memo.tired++;
            Service.LOG.warn("Train {}: not enough power, load {} of {} allowed", t.name, Math.round(load),
                    Math.round(may));
        }
        double share = pulls > 0 ? ConsistPower.consistMass(cars.get(0), 0) / pulls : 0;
        if (memo.heavy && load > real && share > 0) LIMIT.put(t.train, share);

        if (!memo.heavy && !some && go && !moving
                && share >= 0.98 * LIMIT.getOrDefault(t.train, Double.POSITIVE_INFINITY)) {
            memo.heavy = true;
            memo.tired = AGAIN + 1;
            memo.pulled = Math.max(memo.pulled, pulls);
            if (!memo.told) {
                Service.LOG.info("Train {}: could not pull a consist like this before, will not go without help", t.name);
            }
        }
        if (moving) memo.rest = now;
        if (!moving || memo.heavy) {
            memo.fine = now;
        } else if (now - memo.fine >= FINE) memo.tired = 0;

        if (memo.heavy && !memo.told && memo.tired <= AGAIN && now - memo.rest >= REST) {
            memo.heavy = false;
            memo.over = -1;
            Service.LOG.info("Train {}: trying to pull away once more", t.name);
        }

        boolean halt = memo.heavy || some && (memo.halt || !moving || pulls > 0 && now - memo.since >= LOST);
        if (halt && !memo.halt && moving && !memo.heavy) {
            Service.LOG.warn("Train {}: {} cannot cope, stopping", t.name, memo.who.getString());
        }
        if (!halt && memo.told) Service.LOG.info("Train {}: enough power again", t.name);
        memo.halt = halt;

        boolean told = halt && !moving && (memo.told || memo.heavy && memo.tired > AGAIN || memo.failed
                || !memo.heavy && memo.settled && now - Math.max(memo.since, memo.ready) >= SPIN);
        if (told && !memo.told) {
            Service.LOG.warn("Train {}: standing, {}", t.name, memo.heavy ? "the consist is too heavy"
                    : "not enough power from " + memo.who.getString());

            if (!memo.heavy) {
                TrainStatusChat.cannotContinue(cars.get(0),
                        Component.translatable("kreiat_dispatch.engine.lame", t.name, memo.who));
            }
        }
        memo.told = told;
        memo.none = pulls == 0 && !lame.isEmpty();
    }

    static boolean halting(TrainRec t) {
        Memo memo = MEMO.get(t.train);
        return memo != null && memo.halt;
    }

    static boolean fit(TrainRec t) {
        Memo memo = MEMO.get(t.train);
        return memo != null && Boolean.TRUE.equals(memo.want) && memo.settled && !memo.halt && !memo.told;
    }

    static boolean stranded(TrainRec t) {
        Memo memo = MEMO.get(t.train);
        return memo != null && memo.told;
    }

    static Component why(TrainRec t) {
        Component dry = Fuel.dead(t);
        Component wire = Power.why(t);
        return dry != null
                ? Component.translatable("kreiat_dispatch.why." + (Fuel.starved(t) ? "starved" : "empty"), dry)
                : wire != null ? wire : MEMO.get(t.train).heavy ? Rescue.why(t)
                : MEMO.get(t.train).who.getString().isEmpty()
                ? Component.translatable("kreiat_dispatch.why.engine.starting")
                : Component.translatable("kreiat_dispatch.why.lame" + (MEMO.get(t.train).none ? ".all" : ""),
                    MEMO.get(t.train).who);
    }

    static void accept(TrainRec t) {
        Memo memo = MEMO.get(t.train);

        if (memo != null) {
            memo.primes = 0;
            if (memo.failed) again(memo, Service.now);
        }
        if (memo == null || !memo.told) return;
        if (!memo.heavy) t.solo = true;
        LIMIT.remove(t.train);
        memo.heavy = false;
        memo.tired = 0;
        memo.over = -1;
    }

    private static List<Integer> motors(List<SableTrain> cars) {
        List<Integer> r = new ArrayList<>();
        for (int i = 0; i < cars.size(); i++) {
            ServerSubLevel sub = Loco.body(cars.get(i));
            if (sub != null && motor(sub)) r.add(i + 1);
        }
        return r;
    }

    static boolean motor(ServerSubLevel sub) {
        return !BearingAxleValidity.valid(sub).isEmpty()
                && !SubLevelBlocks.findAll(sub, TransmissionBlockEntity.class).isEmpty()
                && !SubLevelBlocks.findAll(sub, GeneratingKineticBlockEntity.class).isEmpty();
    }

    private static UUID id(SableTrain car) {
        return car.car().subLevelId();
    }

    static Component name(Map<UUID, Integer> no, SableTrain car, boolean motor) {
        int n = no.getOrDefault(id(car), 0);

        if (motor && Rescue.helper(car.id())) return Component.translatable("kreiat_dispatch.car.helper");
        return n == 1 ? Component.translatable("kreiat_dispatch.car.lead")
                : Component.translatable(motor ? "kreiat_dispatch.car.tractor" : "kreiat_dispatch.car", n);
    }

    static boolean engines(ServerSubLevel sub) {
        return turns(sub) != null;
    }

    private static double power(UUID car, BearingAxleBlockEntity axle, boolean jam) {
        DispatchData d = Service.data();
        CarRec c = d.cars.get(car);
        double now = axle.networkCapacity();
        if (jam && now > 0 && Math.abs(now - LAST.getOrDefault(car, 0.0)) < now * 0.005
                && (c == null || Math.abs(c.power - now) > now * 0.02)) {
            d.cars.computeIfAbsent(car, k -> new CarRec()).power = now;
            d.setDirty();
            Service.LOG.info("Wagon {}: the engine really delivers {}", car.toString().substring(0, 4),
                    Math.round(now));
        }
        LAST.put(car, now);
        return c == null || c.power <= 0 ? Double.POSITIVE_INFINITY : c.power;
    }

    private static final Map<UUID, Double> LAST = new HashMap<>();
    private static final Map<KineticNetwork, Integer> ODD = new WeakHashMap<>();

    private static void settle(ServerSubLevel sub, String name, int now) {
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var k : SubLevelBlocks.findAll(sub, KineticBlockEntity.class)) {
            var n = k.hasNetwork() ? k.getOrCreateNetwork() : null;
            if (n == null || !seen.add(n) || now - ODD.computeIfAbsent(n, q -> now) < SCAN
                    || !((Object) n instanceof Ghost ghost)) {
                continue;
            }
            if (ghost.kreiat$settle()) {
                Service.LOG.info("Train {}: removed phantom load from its shafts", name);
            }
        }
    }

    private static boolean jammed(ServerSubLevel sub) {
        for (TransmissionBlockEntity x : SubLevelBlocks.findAll(sub, TransmissionBlockEntity.class)) {
            if (x.isOverStressed() && Math.abs(x.getTheoreticalSpeed()) > 0.001f) return true;
        }
        return false;
    }

    private static boolean spins(ServerSubLevel sub) {
        for (TransmissionBlockEntity x : SubLevelBlocks.findAll(sub, TransmissionBlockEntity.class)) {
            if (Math.abs(x.getSpeed()) > 0.001f) return true;
        }
        return false;
    }

    private static void again(Memo memo, int now) {
        memo.settled = memo.failed = memo.stuck = false;
        memo.tries = 0;
        memo.next = now;
        memo.lost = -1;
    }

    static boolean canStart(TrainRec t, List<SableTrain> cars) {
        Memo memo = MEMO.computeIfAbsent(t.train, k -> new Memo());
        if (memo.failed) return false;
        if (memo.any) return true;

        if (memo.look-- <= 0) {
            memo.look = 20;
            memo.can = !wrong(new Memo(), cars, true).isEmpty();
        }
        return memo.can;
    }

    private record Act(ServerSubLevel sub, Control k, SableTrain car) {}

    private static List<Act> wrong(Memo memo, List<SableTrain> cars, boolean want) {
        List<Act> r = new ArrayList<>();
        ServerSubLevel cab = Loco.body(cars.get(0));
        List<ServerSubLevel> bodies = new ArrayList<>();
        for (SableTrain car : cars) {
            if (Loco.body(car) != null && !Rescue.helper(car.id())) bodies.add(Loco.body(car));
        }
        boolean remote = false;
        memo.any = false;
        for (SableTrain c : cars) {
            ServerSubLevel sub = Loco.body(c);
            if (sub == null) continue;
            boolean guest = Rescue.helper(c.id());
            Set<String> done = new HashSet<>();
            for (Control control : controls(sub)) {
                boolean car = control.role == Role.ENGINE_CAR && sub == cab;
                if (control.role != Role.ENGINE && control.role != Role.ENGINE_CAR && control.role != Role.ENGINE_STOP
                        || remote && sub != cab && !guest) {
                    continue;
                }
                memo.any = true;
                remote |= car;
                boolean held = control.role == Role.ENGINE_STOP && want && Boolean.TRUE.equals(position(sub, control));
                boolean on = car ? cars(bodies, sub, memo, control) : running(sub, memo, control);
                if (!held && (on == want || control.role == (want ? Role.ENGINE_STOP : Role.ENGINE)
                        && has(sub, want ? Role.ENGINE : Role.ENGINE_STOP))) {
                    continue;
                }
                if (done.add(control.label)) r.add(new Act(sub, control, c));
            }
        }
        return r;
    }

    static void quench(UUID id, String name, List<SableTrain> cars, int now) {
        Memo memo = MEMO.computeIfAbsent(id, k -> new Memo());
        memo.want = false;
        TrainRec train = new TrainRec();
        train.name = name;
        engines(train, memo, cars, now);
    }

    private static void engines(TrainRec train, Memo memo, List<SableTrain> cars, int now) {
        if (memo.primes > 0 && memo.settled && Boolean.TRUE.equals(memo.want) && now - memo.primed > 1200) {
            memo.primes = 0;
        }
        if (memo.want == null || memo.settled) return;
        List<Act> todo = wrong(memo, cars, memo.want);
        if (todo.isEmpty()) {
            if (memo.any && memo.tries > 0) {
                Service.LOG.info("Train {}: engine {}", train.name, memo.want ? "started" : "stopped");
            }
            memo.settled = true;
            memo.failed = false;
            return;
        }
        if (now < memo.next) return;

        if (memo.want && memo.primes < PRIMES) {
            boolean any = false;
            for (SableTrain c : cars) {
                if (Cargo.prime(Loco.body(c), PRIME)) {
                    any = true;
                    Service.LOG.info("Train {}: engine is empty, pumped fuel from the tank, {}", train.name,
                            name(Loco.numbers(cars.get(0)), c, true).getString());
                }
            }
            if (any) {
                memo.primes++;
                memo.primed = now;
                memo.next = now + ANSWER;
                return;
            }
        }

        for (Act act : todo) {
            if (part(act.sub, act.k) instanceof ButtonPart buttonPart && buttonPart.pressed(act.sub.getLevel())) {
                memo.next = now + BOUNCE;
                return;
            }
        }
        if (memo.tries >= 2) {
            StringBuilder who = new StringBuilder();
            Map<UUID, Integer> no = Loco.numbers(cars.get(0));
            for (Act act : todo) {
                who.append(who.isEmpty() ? "" : ", ")
                        .append('«')
                        .append(act.k.label)
                        .append("», ")
                        .append(name(no, act.car, true).getString());
            }
            if (!memo.failed) {
                Service.LOG.warn("Train {}: engine does not {}: {}", train.name, memo.want ? "start"
                        : "stop", who);
            }
            if (memo.want && !memo.failed && memo.motors.size() < 2) {
                TrainStatusChat.cannotContinue(cars.get(0),
                        Component.translatable("kreiat_dispatch.engine.failed", train.name));
            }
            memo.failed = memo.want;
            memo.stuck = memo.settled = !memo.want;
            memo.tries = 0;
            memo.next = now + RETRY;
            return;
        }
        for (Act act : todo) {
            press(act.sub, act.k, memo);
            memo.pressed.put(act.k, memo.want);
        }
        memo.tries++;
        memo.next = now + ANSWER;
    }

    private static boolean has(ServerSubLevel sub, Role r) {
        for (Control control : controls(sub)) {
            if (control.role == r) return true;
        }
        return false;
    }

    private static boolean running(ServerSubLevel sub, Memo memo, Control control) {
        Boolean turns = turns(sub);
        if (turns == null) return on(sub, memo, control);

        for (Control o : controls(sub)) {
            if (o.role == Role.ENGINE && control.role == Role.ENGINE && !o.label.equals(control.label)
                    && position(sub, control) != null) {
                return position(sub, control);
            }
        }
        return turns;
    }

    private static Boolean turns(ServerSubLevel sub) {
        Boolean r = null;
        for (var g : SubLevelBlocks.findAll(sub, GeneratingKineticBlockEntity.class)) {
            if (g.getClass().getSimpleName().contains("Engine")) {
                if (g.getGeneratedSpeed() != 0) return true;
                r = false;
            }
        }
        return r;
    }

    private static boolean cars(List<ServerSubLevel> bodies, ServerSubLevel cab, Memo memo, Control control) {
        boolean known = false;
        for (ServerSubLevel sub : bodies) {
            if (sub != cab) {
                Boolean t = turns(sub);
                if (t != null) {
                    if (t) return true;
                    known = true;
                }
            }
        }
        return !known && on(cab, memo, control);
    }

    private static boolean horn(Memo memo, SableTrain train, ServerSubLevel sub, List<Control> own, int now,
            boolean ready) {
        if (own == null) return false;
        boolean held = now < memo.hold;

        if (memo.fresh || memo.hornOff >= 0 && now >= memo.hornOff && !held) {
            for (Control control : own) {
                if (control.role == Role.HORN && !(part(sub, control) instanceof ButtonPart)
                        && Boolean.TRUE.equals(position(sub, control))) {
                    press(sub, control, memo);
                }
            }
            memo.hornOff = -1;
        }
        memo.fresh = false;
        if (held && (memo.hornOff < 0 || now % EVERY == 0)) memo.horn = true;
        if (!memo.horn || !ready) return false;
        memo.horn = false;
        boolean any = false;
        for (Control control : own) {
            if (control.role == Role.HORN) {
                any = true;

                if (part(sub, control) instanceof ButtonPart buttonPart ? !buttonPart.pressed(sub.getLevel())
                        : !Boolean.TRUE.equals(position(sub, control))) {
                    press(sub, control, memo);
                }
                break;
            }
        }
        if (!any && (!held || now - memo.blown >= HORN)) {
            memo.blown = now;
            Loco.horn(train, Loco.length(train) > 60);
        }
        memo.hornOff = held ? now : now + HORN;
        return true;
    }

    private static void light(Memo memo, SableTrain train, ServerSubLevel sub, List<Control> own, int now) {
        var p = train.car().carriage().center();
        if (p == null) return;
        ServerLevel level = train.level();
        Vector3d here = new Vector3d(p.x, p.y, p.z), way = memo.last == null ? new Vector3d()
                : new Vector3d(here).sub(memo.last);
        memo.last = here;
        way.y = 0;
        if (way.length() > 0.05) {
            Vector3d ahead = forward(sub);
            if (ahead != null) memo.back = ahead.dot(way) < 0;
            way.normalize();
        } else {
            way.zero();
        }
        if (level.isRaining() || !level.isDay() || !level.dimensionType().hasSkyLight() || roofed(level, here, way)) {
            memo.dark = now;
        }
        boolean on = memo.dark >= 0 && now - memo.dark < 60, rear = false;
        for (Control control : own) rear |= control.role == Role.LIGHT_REAR;
        int code = !on ? 0 : memo.back && rear ? 2 : 1;
        if (code == memo.light) return;
        memo.light = code;
        for (Control control : own) {
            if (control.role == Role.LIGHT || control.role == Role.LIGHT_REAR) {
                boolean want = code == (control.role == Role.LIGHT ? 1 : 2);
                if (on(sub, memo, control) != want) {
                    press(sub, control, memo);
                    memo.pressed.put(control, want);
                }
            }
        }
    }

    private static boolean roofed(ServerLevel level, Vector3d at, Vector3d way) {
        int run = 0;
        for (int i = way.lengthSquared() == 0 ? 0 : -2; i <= AHEAD; i++) {
            int x = (int) Math.floor(at.x + way.x * i * STEP), z = (int) Math.floor(at.z + way.z * i * STEP);
            if (!level.hasChunk(x >> 4, z >> 4)) return false;
            if (level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) <= at.y + 4) {
                run = 0;
            } else if (++run >= ROOF) return true;
            if (way.lengthSquared() == 0) return run > 0;
        }
        return false;
    }

    static Vector3d forward(ServerSubLevel sub) {
        Direction way = facing(sub);
        if (way == null) return null;
        Vector3d v = sub.logicalPose().orientation().transform(new Vector3d(way.getStepX(), 0, way.getStepZ()));
        v.y = 0;
        return v;
    }

    static Direction facing(ServerSubLevel sub) {
        var c = Loco.desk(sub);
        return c == null ? null : c.getBlockState().getValue(HorizontalDirectionalBlock.FACING).getOpposite();
    }

    private static void clean(TrainRec train, Memo memo, ServerSubLevel sub, List<Control> own, int now) {
        if (Litter.close(train)) memo.litter = now;
        boolean want = memo.litter >= 0 && now - memo.litter < 60;
        if (!want && !memo.sweep) return;
        memo.sweep = want;
        for (Control control : own) {
            if (control.role == Role.CLEANER && on(sub, memo, control) != want) {
                press(sub, control, memo);
                memo.pressed.put(control, want);
            }
        }
    }

    private static PanelPart part(ServerSubLevel sub, Control control) {
        return sub.getLevel().getBlockEntity(control.pos) instanceof PanelBlockEntity p && p.hasPart(control.slot)
                ? (PanelPart) p.getPart(control.slot) : null;
    }

    private static void press(ServerSubLevel sub, Control control, Memo memo) {
        PanelPart panelPart = part(sub, control);
        if (panelPart == null) return;
        PanelBlockEntity p = (PanelBlockEntity) sub.getLevel().getBlockEntity(control.pos);
        if (!(panelPart instanceof LeverPart leverPart)) {
            panelPart.use(p, control.slot, null);
            return;
        }

        p.replacePart(control.slot, new LeverPart(leverPart.power() > 0 ? 0 : LeverPart.MAX_POWER, leverPart.links(),
                leverPart.body(), leverPart.knobColor(), leverPart.style(), leverPart.options()));
        sub.getLevel().playSound(null, control.pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.3f,
                leverPart.power() > 0 ? 0.5f : 0.6f);
    }

    private static Boolean position(ServerSubLevel sub, Control control) {
        PanelPart panelPart = part(sub, control);
        return panelPart instanceof SwitchPart switchPart ? (Boolean) switchPart.on()
                : panelPart instanceof LeverPart leverPart ? (Boolean) (leverPart.power() > 0) : null;
    }

    private static boolean on(ServerSubLevel sub, Memo memo, Control control) {
        PanelPart panelPart = part(sub, control);
        Boolean set = position(sub, control);
        if (set != null) return set;

        if (panelPart != null) {
            for (PanelTarget panelTarget : panelPart.targets()) {
                BlockState state = sub.getLevel().getBlockState(panelTarget.pos());
                if (state.hasProperty(BlockStateProperties.LIT)) {
                    return state.getValue(BlockStateProperties.LIT);
                }
                for (var q : state.getProperties()) {
                    if (q instanceof BooleanProperty y && y.getName().equals("powering")) {
                        return state.getValue(y);
                    }
                }
            }
        }
        return memo.pressed.getOrDefault(control, false);
    }

    private static List<Control> controls(ServerSubLevel sub) {
        List<Control> r = new ArrayList<>();
        for (Control control : all(sub)) {
            if (control.role != null) r.add(control);
        }
        return r;
    }

    private static List<Control> all(ServerSubLevel sub) {
        List<Control> r = new ArrayList<>();
        for (PanelBlockEntity p : SubLevelBlocks.findAll(sub, PanelBlockEntity.class)) {
            for (QuadrantSlot quadrantSlot : QuadrantSlot.values()) {
                if (!p.hasPart(quadrantSlot) || p.label(quadrantSlot) == null
                        || p.label(quadrantSlot).getString().isBlank()) {
                    continue;
                }
                PanelPart panelPart = (PanelPart) p.getPart(quadrantSlot);
                if (!(panelPart instanceof ButtonPart) && !(panelPart instanceof SwitchPart)
                        && !(panelPart instanceof LeverPart)) {
                    continue;
                }
                Role role = Words.role(p.label(quadrantSlot).getString());

                for (PanelTarget panelTarget : panelPart.targets()) {
                    if (BuiltInRegistries.BLOCK.getKey(sub.getLevel().getBlockState(panelTarget.pos()).getBlock())
                            .getPath()
                            .contains("knuckle")) {
                        role = Role.COUPLER;
                    }
                }
                r.add(new Control(p.getBlockPos(), quadrantSlot, role, p.label(quadrantSlot).getString()));
            }
        }
        return r;
    }

    static List<Component> list(SableTrain lead, List<SableTrain> cars) {
        List<Component> r = new ArrayList<>();
        Map<UUID, Integer> no = Loco.numbers(lead);
        List<Integer> motors = motors(cars);
        for (SableTrain car : cars.stream().sorted(Comparator.comparing(x -> no.getOrDefault(id(x), 99))).toList()) {
            ServerSubLevel sub = Loco.body(car);
            if (sub == null) continue;
            for (Control control : all(sub)) {
                boolean mine = car == lead || control.role == Role.ENGINE || control.role == Role.ENGINE_CAR
                        || control.role == Role.ENGINE_STOP;
                r.add(Component.translatable("kreiat_dispatch.button", control.label,
                        name(no, car, motors.contains(cars.indexOf(car) + 1)),
                        Component.translatable("kreiat_dispatch.role."
                            + (control.role == null || !mine ? "none"
                                : control.role.name().toLowerCase(Locale.ROOT)))));
            }
        }
        return r;
    }
}
