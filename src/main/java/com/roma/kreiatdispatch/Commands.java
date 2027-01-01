package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.*;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.roma.kreiatdispatch.DispatchData.*;
import com.simibubi.create.AllBlocks;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import kreiat.dispatch.core.Supply.Role;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static net.minecraft.commands.Commands.*;

final class Commands {

    static void register(CommandDispatcher<CommandSourceStack> d) {
        SuggestionProvider<CommandSourceStack> names = (c, b) -> suggest(DispatchData.get(c.getSource().getServer())
                .trains.values()
                .stream()
                .map(t -> t.name), b);
        SuggestionProvider<CommandSourceStack> stations = (c, b) -> {
            var who = c.getSource().getEntity();
            return suggest(Service.stations(who == null ? null : who.getUUID()).stream(), b);
        };
        d.register(literal("kdispatch")
                .then(literal("take")
                        .then(argument("name", StringArgumentType.greedyString()).executes(Commands::take)))
                .then(literal("map")
                        .requires(x -> x.hasPermission(2))
                        .executes(Commands::map))
                .then(literal("list").executes(Commands::list))
                .then(literal("run")
                        .then(argument("train", StringArgumentType.string())
                                .suggests(names)
                                .then(argument("times", IntegerArgumentType.integer(1, 1000))
                                        .then(argument("stations", StringArgumentType.greedyString())
                                                .executes(Commands::run)))))
                .then(literal("every")
                        .then(argument("train", StringArgumentType.string())
                                .suggests(names)
                                .then(argument("minutes", IntegerArgumentType.integer(1, 1440))
                                        .then(argument("stations", StringArgumentType.greedyString())
                                                .executes(Commands::every)))))
                .then(literal("forecast").executes(Commands::forecast))
                .then(literal("store")
                        .then(argument("station", StringArgumentType.string())
                                .suggests(stations)
                                .then(argument("target", IntegerArgumentType.integer(1))
                                        .executes(c -> shelf(c, Role.STORE, false))
                                        .then(argument("pos", BlockPosArgument.blockPos())
                                                .executes(c -> shelf(c, Role.STORE, false))
                                                .then(argument("good", StringArgumentType.greedyString())
                                                        .executes(c -> shelf(c, Role.STORE, false)))))))
                .then(literal("source")
                        .then(argument("station", StringArgumentType.string())
                                .suggests(stations)
                                .executes(c -> shelf(c, Role.SOURCE, false))
                                .then(argument("pos", BlockPosArgument.blockPos())
                                        .executes(c -> shelf(c, Role.SOURCE, false))
                                        .then(argument("good", StringArgumentType.greedyString())
                                                .executes(c -> shelf(c, Role.SOURCE, false))))))
                .then(literal("fuel")
                        .then(argument("station", StringArgumentType.string())
                                .suggests(stations)
                                .then(argument("target", IntegerArgumentType.integer(1))
                                        .executes(c -> shelf(c, Role.STORE, true))
                                        .then(argument("pos", BlockPosArgument.blockPos())
                                                .executes(c -> shelf(c, Role.STORE, true))
                                                .then(argument("good", StringArgumentType.greedyString())
                                                        .executes(c -> shelf(c, Role.STORE, true)))))))
                .then(literal("depot")
                        .then(argument("station", StringArgumentType.string())
                                .suggests(stations)
                                .then(argument("on", BoolArgumentType.bool()).executes(Commands::depot))))
                .then(literal("shelves")
                        .executes(Commands::shelves)
                        .then(literal("remove")
                                .then(argument("number", IntegerArgumentType.integer(1))
                                        .executes(Commands::removeShelf)))
                        .then(literal("dock")
                                .then(argument("number", IntegerArgumentType.integer(1))
                                        .executes(c -> dock(c, true))
                                        .then(literal("auto").executes(c -> dock(c, false)))
                                        .then(argument("pos", BlockPosArgument.blockPos())
                                                .executes(c -> dock(c, true))))))
                .then(literal("wagons")
                        .executes(Commands::wagons)
                        .then(literal("leave")
                                .then(argument("train", StringArgumentType.string())
                                        .suggests(names)
                                        .then(argument("from", IntegerArgumentType.integer(2, 999))
                                                .then(argument("name", StringArgumentType.greedyString())
                                                        .executes(c -> shunt(c, false))))))
                        .then(literal("take")
                                .then(argument("train", StringArgumentType.string())
                                        .suggests(names)
                                        .then(argument("name", StringArgumentType.greedyString())
                                                .suggests(Commands::left)
                                                .executes(c -> shunt(c, true)))))
                        .then(literal("forget")
                                .then(argument("name", StringArgumentType.greedyString())
                                        .suggests(Commands::left)
                                        .executes(Commands::forget))))
                .then(literal("cargo")
                        .then(argument("train", StringArgumentType.string())
                                .suggests(names)
                                .then(argument("on", BoolArgumentType.bool())
                                        .executes(c -> with(c, t -> t.cargo = BoolArgumentType.getBool(c, "on"))))))
                .then(literal("hold")
                        .then(argument("train", StringArgumentType.string())
                                .suggests(names)
                                .then(argument("on", BoolArgumentType.bool())
                                        .executes(c -> with(c, t -> Control.hold(t, BoolArgumentType.getBool(c, "on")))))))
                .then(literal("kind")
                        .then(argument("train", StringArgumentType.string())
                                .suggests(names)
                                .then(argument("kind", StringArgumentType.word())
                                        .suggests((c, b) -> SharedSuggestionProvider.suggest(KINDS, b))
                                        .executes(Commands::kind))))
                .then(literal("driver")
                        .then(argument("train", StringArgumentType.string())
                                .suggests(names)
                                .then(argument("animal", ResourceLocationArgument.id())
                                        .suggests((c, b) -> SharedSuggestionProvider.suggest(DRIVERS, b))
                                        .executes(Commands::driver))))
                .then(literal("buttons")
                        .then(argument("train", StringArgumentType.string())
                                .suggests(names)
                                .executes(Commands::buttons)))
                .then(literal("go")
                        .then(argument("train", StringArgumentType.string())
                                .suggests(names)
                                .executes(c -> with(c, Control::go))))
                .then(literal("resume")
                        .executes(Commands::resumeNear)
                        .then(argument("train", StringArgumentType.string())
                                .suggests(names)
                                .executes(c -> with(c, Service::accept))))
                .then(literal("last")
                        .then(argument("train", StringArgumentType.string())
                                .suggests(names)
                                .executes(c -> with(c, Commands::last))))
                .then(literal("cancel")
                        .then(argument("train", StringArgumentType.string())
                                .suggests(names)
                                .executes(Commands::cancel)))
                .then(literal("release")
                        .then(argument("train", StringArgumentType.string())
                                .suggests(names)
                                .executes(Commands::release))));
    }

    private static void last(TrainRec t) {
        if (t.run != null) t.run.left = 1;
    }

    private static CompletableFuture<Suggestions> suggest(Stream<String> names, SuggestionsBuilder b) {
        return SharedSuggestionProvider.suggest(names.map(x -> '"' + x + '"'), b);
    }

    private static CompletableFuture<Suggestions> left(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder b) {
        return SharedSuggestionProvider.suggest(DispatchData.get(ctx.getSource().getServer())
                .wagons.values()
                .stream()
                .filter(w -> w.around == null)
                .map(w -> w.name), b);
    }

    private static String text(CommandContext<CommandSourceStack> ctx, String key) {
        return StringArgumentType.getString(ctx, key).replace("\"", "").replace("|", " ").trim();
    }

    private static boolean sees(CommandContext<CommandSourceStack> ctx, UUID owner) {
        var e = ctx.getSource().getEntity();
        return ctx.getSource().hasPermission(2) || e != null && e.getUUID().equals(owner);
    }

    private static int wagons(CommandContext<CommandSourceStack> ctx) {
        DispatchData data = DispatchData.get(ctx.getSource().getServer());
        if (data.wagons.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.translatable("kreiat_dispatch.wagons.empty"), false);
        }
        for (WagonRec w : data.wagons.values()) {
            if (w.around == null && (sees(ctx, w.owner) || Fleet.common(data, w.cars))) {
                var at = Control.cluster(w.at);
                ctx.getSource().sendSuccess(() -> Component.translatable("kreiat_dispatch.wagons", w.name, w.ownerName,
                        w.cars.size(), at == null ? Component.literal("?") : Service.place(at.place)), false);
            }
        }
        return data.wagons.size();
    }

    private static int shunt(CommandContext<CommandSourceStack> ctx, boolean take) throws CommandSyntaxException {
        TrainRec t = mine(ctx);
        DispatchData data = DispatchData.get(ctx.getSource().getServer());
        String name = text(ctx, "name");
        if (t.run != null) throw fail("busy", t.name);
        WagonRec w = data.wagons(name, t.owner);
        if (take ? w == null : w != null) throw fail(take ? "no_wagons" : "wagons_taken", name);
        var at = Control.cluster(take ? w.at : t.at);
        if (at == null || !Control.placed(t.train)) throw fail("loading");
        Run r = new Run();
        r.owner = t.owner;
        r.stops.add(at.place);
        r.ops.add(take ? "+" + name : "-" + IntegerArgumentType.getInteger(ctx, "from") + " " + name);
        t.run = r;
        Control.rebuild();
        data.setDirty();
        ctx.getSource().sendSuccess(() -> Component.translatable("kreiat_dispatch.wagons." + (take ? "take" : "leave"),
                t.name, name), false);
        return 1;
    }

    private static int forget(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        DispatchData data = DispatchData.get(ctx.getSource().getServer());
        String name = text(ctx, "name");
        var e = ctx.getSource().getEntity();
        WagonRec w = data.wagons.values()
                .stream()
                .filter(x -> x.around == null && x.name.equalsIgnoreCase(name)
                    && (ctx.getSource().hasPermission(2) || e != null && e.getUUID().equals(x.owner)))
                .findFirst()
                .orElseThrow(() -> fail("no_wagons", name));
        data.wagons.remove(w.id);
        TrainChunks.release(w.id);
        Control.rebuild();
        data.setDirty();
        ctx.getSource().sendSuccess(() -> Component.translatable("kreiat_dispatch.wagons.forget", w.name), false);
        return 1;
    }

    private static final List<String> KINDS = List.of("auto", "normal", "heavy", "shunt", "emergency");

    private static int kind(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        String k = StringArgumentType.getString(ctx, "kind");
        if (!KINDS.contains(k)) throw fail("kind", String.join(", ", KINDS));
        return with(ctx, t -> {
            t.kind = k;
            Control.rebuild();
        });
    }

    private static final List<String> DRIVERS = List.of("villager", "pig", "chicken", "cow", "sheep", "wolf", "cat",
            "fox", "goat", "rabbit", "panda", "polar_bear", "horse");

    private static int driver(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        var id = ResourceLocationArgument.getId(ctx, "animal");
        var type = BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElseThrow(() -> fail("unknown", id.toString()));
        return with(ctx, t -> {
            Guest.release(ctx.getSource().getLevel(), t, ctx.getSource().getPosition());
            Guest.pretend(t, type);
        });
    }

    private static int buttons(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        String name = StringArgumentType.getString(ctx, "train");
        TrainRec t = DispatchData.get(ctx.getSource().getServer()).byName(name);
        if (t == null) throw fail("unknown", name);
        SableTrain car = Loco.train(t.train);
        if (car == null) throw fail("loading");
        List<Component> l = Cab.list(car, SableScheduleRuntime.consistCars(car));
        ctx.getSource().sendSuccess(() -> Component.literal(t.name
                + ": ").append(Component.translatable("kreiat_dispatch.buttons", l.size())), false);
        for (Component text : l) ctx.getSource().sendSuccess(() -> text, false);
        return l.size();
    }

    private static int resumeNear(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        TrainRec best = null;
        double dist = 64 * 64;
        for (TrainRec t : DispatchData.get(ctx.getSource().getServer()).trains.values()) {
            for (UUID u : t.cars) {
                SableTrain x = Loco.train(u);
                var p = x == null || x.level() != ctx.getSource().getLevel() ? null : x.car().carriage().center();
                double d = p == null ? dist : ctx.getSource().getPosition().distanceToSqr(p.x, p.y, p.z);
                if (d < dist) {
                    dist = d;
                    best = t;
                }
            }
        }
        if (best == null) throw fail("no_train");
        TrainRec t = best;
        var e = ctx.getSource().getEntity();
        if (!ctx.getSource().hasPermission(2) && (e == null || !e.getUUID().equals(t.owner))) {
            throw fail("not_yours", t.ownerName);
        }
        Service.accept(t);
        DispatchData.get(ctx.getSource().getServer()).setDirty();
        ctx.getSource().sendSuccess(() -> Component.literal(t.name + ": ").append(Service.describe(t)), false);
        return 1;
    }

    static Component told(CommandSyntaxException error) {
        return ComponentUtils.fromMessage(error.getRawMessage());
    }

    static CommandSyntaxException fail(String key, Object... a) {
        return new SimpleCommandExceptionType(Component.translatable("kreiat_dispatch.err." + key, a)).create();
    }

    private static int take(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        var src = ctx.getSource();
        DispatchData data = DispatchData.get(src.getServer());
        String name = StringArgumentType.getString(ctx, "name").trim().replace("\"", "");
        SableTrain best = null;
        double dist = 24 * 24;
        Vec3 at = src.getPosition();
        for (SableTrain t : SableTrainRegistry.all()) {
            if (t.level() != src.getLevel()) continue;
            var p = t.car().carriage().center();
            if (p == null) continue;
            double x = at.distanceToSqr(p.x, p.y, p.z);
            if (x < dist) {
                dist = x;
                best = t;
            }
        }
        if (best == null) throw fail("no_train");
        TrainRec t = hire(data, best, name, src.getEntity() == null ? new UUID(0, 0) : src.getEntity().getUUID(),
                src.getTextName(), null);
        src.sendSuccess(() -> Component.translatable("kreiat_dispatch.taken", name, t.cars.size()), false);
        int apart = Loco.apart(Loco.train(t.train));
        if (apart > 0) {
            src.sendSuccess(() -> Component.translatable("kreiat_dispatch.taken.apart", apart), false);
        }
        return 1;
    }

    static TrainRec hire(DispatchData data, SableTrain best, String name, UUID owner, String ownerName,
            Guest.Driver who) throws CommandSyntaxException {
        if (data.byName(name) != null
                || data.helps.values().stream().anyMatch(h -> h.tractor.name.equalsIgnoreCase(name))) {
            throw fail("name_taken", name);
        }

        String why = "loading";
        SableTrain loco = null;
        for (SableTrain t : SableScheduleRuntime.consistCars(best)) {
            if (data.trains.containsKey(t.id())) throw fail("already", data.trains.get(t.id()).name);
            if (Rescue.helper(t.id())) throw fail("already", Service.rec(t.id()).name);
            var sub = Loco.body(t);
            if (sub == null) continue;
            String w = Loco.unfit(sub);
            if (w == null && loco == null) {
                loco = t;
            } else if (w != null && !w.equals("no_controller") || why.equals("loading")) {
                why = w == null ? why : w;
            }
        }
        if (loco == null) throw fail(why);
        if (Loco.foreignSchedule(loco)) throw fail("foreign");

        // Loconautics only sees loaded wagons: a train taken like this would leave without the rest
        if (Loco.partial(loco)) throw fail("partial");

        UUID built = Fleet.owner(data, loco.id());
        if (built != null && !built.equals(owner)) {
            throw fail("not_yours_loco", data.cars.containsKey(loco.id()) ? data.cars.get(loco.id()).ownerName : "?");
        }
        TrainRec t = new TrainRec();
        t.train = loco.id();
        t.name = name;
        t.owner = owner;
        t.ownerName = ownerName;
        t.dimension = loco.level().dimension().location().toString();
        if (data.cars.containsKey(t.train) && KINDS.contains(data.cars.get(t.train).load)) {
            t.kind = data.cars.get(t.train).load;
        }
        for (SableTrain car : SableScheduleRuntime.consistCars(loco)) t.cars.add(car.id());
        data.trains.put(t.train, t);
        Service.add(t);
        if (who != null) who.board(t, Loco.body(loco));
        Loco.ensureMachinist(loco, Loco.body(loco));
        data.setDirty();
        return t;
    }

    private static int list(CommandContext<CommandSourceStack> ctx) {
        DispatchData data = DispatchData.get(ctx.getSource().getServer());
        if (data.trains.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.translatable("kreiat_dispatch.empty"), false);
        }
        for (TrainRec train : data.trains.values()) {
            if (sees(ctx, train.owner)) {
                ctx.getSource().sendSuccess(() -> Component.literal(train.name + " (" + train.ownerName
                        + "): ").append(train.kind.equals("auto")
                        ? Component.empty()
                        : Component.translatable("kreiat_dispatch.kind." + train.kind).append(". "))
                            .append(Service.describe(train))
                            .append(train.run != null && train.run.every > 0
                        ? Component.translatable("kreiat_dispatch.done.every", train.done, train.run.every / 1200)
                        : Component.translatable("kreiat_dispatch.done", train.done,
                            train.run == null ? 0 : train.run.left)), false);
            }
        }
        for (HelpRec help : data.helps.values()) {
            if (help.stage == HelpRec.JOINED && !help.wagon && sees(ctx, help.tractor.owner)) {
                ctx.getSource().sendSuccess(() -> Component.literal(help.tractor.name + " (" + help.tractor.ownerName
                        + "): ").append(Rescue.state(help.tractor) == null ? Component.empty()
                            : Rescue.state(help.tractor)), false);
            }
        }
        for (Queue.Task task : data.queue) {
            if (sees(ctx, task.owner.id())) {
                ctx.getSource().sendSuccess(() -> Component.translatable("kreiat_dispatch.queue.row", Queue.words(task),
                        task.why), false);
            }
        }
        return data.trains.size();
    }

    private static int map(CommandContext<CommandSourceStack> ctx) {
        TrackMap m = Control.map();
        if (m == null) {
            ctx.getSource().sendSuccess(() -> Component.translatable("kreiat_dispatch.empty"), false);
            return 0;
        }
        StringBuilder text = new StringBuilder();
        for (var x : m.clusters) {
            text.append(x.place).append(" [").append(Math.round(x.fit)).append("]:");
            for (var l : m.net.legs) {
                if (l.from() == x.idx) {
                    text.append(" -> ")
                            .append(m.net.berths.get(l.to()).place())
                            .append(" ")
                            .append(Math.round(l.length()));
                }
            }
            text.append("\n");
        }
        for (String n : Control.notes()) text.append("! ").append(n).append("\n");
        ctx.getSource().sendSuccess(() -> Component.literal(text.toString()), false);
        return m.clusters.size();
    }

    private static TrainRec mine(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        String name = StringArgumentType.getString(ctx, "train");
        TrainRec train = DispatchData.get(ctx.getSource().getServer()).byName(name);
        if (train == null) {
            DispatchData data = DispatchData.get(ctx.getSource().getServer());
            for (HelpRec help : data.helps.values()) {
                if (help.tractor.name.equalsIgnoreCase(name) && data.trains.containsKey(help.host)) {
                    throw fail("helps", name, data.trains.get(help.host).name);
                }
            }
            throw fail("unknown", name);
        }
        var e = ctx.getSource().getEntity();
        if (!ctx.getSource().hasPermission(2) && (e == null || !e.getUUID().equals(train.owner))) {
            throw fail("not_yours", train.ownerName);
        }
        return train;
    }

    private static int with(CommandContext<CommandSourceStack> ctx,
            Consumer<TrainRec> f) throws CommandSyntaxException {
        TrainRec train = mine(ctx);
        f.accept(train);
        DispatchData.get(ctx.getSource().getServer()).setDirty();
        ctx.getSource().sendSuccess(() -> Component.literal(train.name + ": ").append(Service.describe(train)), false);
        return 1;
    }

    private static int run(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        TrainRec train = start(ctx, IntegerArgumentType.getInteger(ctx, "times"), 0);
        ctx.getSource().sendSuccess(() -> Component.translatable("kreiat_dispatch.run", train.name,
                String.join(" - ", Shunt.words(train.run)), train.run.left), false);
        return 1;
    }

    private static int every(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        int m = IntegerArgumentType.getInteger(ctx, "minutes");
        TrainRec train = start(ctx, Integer.MAX_VALUE, m * 1200L);
        ctx.getSource().sendSuccess(() -> Component.translatable("kreiat_dispatch.every", train.name,
                String.join(" - ", Shunt.words(train.run)), m), false);
        return 1;
    }

    private static List<String> names(String s) {
        List<String> r = new ArrayList<>();
        if (s.indexOf('"') >= 0) {
            for (var m = Pattern.compile("\"([^\"]+)\"").matcher(s); m.find();) r.add(m.group(1).trim());
        } else {
            for (String x : s.split(";")) {
                if (!x.isBlank()) r.add(x.trim());
            }
        }
        return r;
    }

    private static TrainRec start(CommandContext<CommandSourceStack> ctx, int times,
            long every) throws CommandSyntaxException {
        TrainRec train = mine(ctx);
        begin(ctx.getSource().getServer(), train, names(StringArgumentType.getString(ctx, "stations")), times, every,
                null);
        return train;
    }

    private static void begin(MinecraftServer server, TrainRec train, List<String> stops, int times, long every,
            Fleet.Who who) throws CommandSyntaxException {
        if (train.run != null && who == null) throw fail("busy", train.name);
        Run r = new Run();
        r.owner = train.owner;
        r.left = times;
        r.every = every;
        r.next = server.overworld().getGameTime();
        List<Run> pre = new ArrayList<>();
        List<List<Run>> picks = new ArrayList<>();
        double all = train.length;
        List<WagonRec> taken = new ArrayList<>();
        for (String s : stops) {
            s = s.trim();
            if (s.isEmpty()) continue;

            if (who != null && s.startsWith(Build.MARK)) {
                int k = s.indexOf(':');
                Set<UUID> car = Shunt.ids(s.substring(Build.MARK.length(), k < 0 ? s.length() : k)), want = k < 0
                        ? Set.of() : Shunt.ids(s.substring(k + 1));
                if (car.isEmpty()) throw fail("no_wagons", "?");
                WagonRec w = Build.take(who, DispatchData.get(server), car.iterator().next());
                var at = Control.cluster(w.at);
                if (at == null) throw fail("no_wagons", w.name);
                taken.add(w);
                Run pick = new Run();
                pick.owner = train.owner;
                pick.pick = true;
                pick.stops.add(at.place);
                pick.ops.add("+" + w.name);
                pick.want.addAll(want.isEmpty() ? w.cars : want);
                List<Run> both = new ArrayList<>(List.of(pick));
                picks.add(both);
                List<UUID> extra = w.cars.stream().filter(u -> !want.isEmpty() && !want.contains(u)).toList();
                if (!extra.isEmpty()) both.add(Sort.run(train, extra, "", w.name));
                all += Shunt.len(w) * (w.cars.size() - extra.size()) / w.cars.size();
                continue;
            }

            if (who != null && s.startsWith(Build.OFF)) {
                Set<UUID> extra = Shunt.ids(s.substring(Build.OFF.length()));
                extra.retainAll(train.cars);
                if (!extra.isEmpty()) {
                    pre.add(Sort.run(train, extra, "",
                            Sort.free(DispatchData.get(server), train,
                                Rescue.called(extra, "kreiat_dispatch.build.wagons"))));
                }
                all -= train.length * extra.size() / Math.max(1, train.cars.size());
                continue;
            }
            if (who != null && s.startsWith(Build.DO)) {
                Build.act(r, s.substring(Build.DO.length()), taken);
                continue;
            }
            Shunt.Op op = Service.stationExists(s) ? null : Shunt.Op.parse(s.replace("|", " "));
            if (op == null) {
                if (!Service.stationExists(s)) throw fail("no_station", s);
                r.stops.add(s);
                r.ops.add("");
            } else if (op.take()) {
                WagonRec w = DispatchData.get(server).wagons(op.name(), train.owner);
                var at = w == null ? null : Control.cluster(w.at);
                String place = at == null ? null : at.place;
                for (int i = 0; i < r.ops.size() && place == null; i++) {
                    for (String q : r.ops.get(i).split("\\|")) {
                        var x = Shunt.Op.parse(q);
                        if (x != null && !x.take() && x.name().equalsIgnoreCase(op.name())) {
                            place = r.stops.get(i);
                        }
                    }
                }
                if (place == null) throw fail("no_wagons", op.name());
                r.stops.add(place);
                r.ops.add("+" + op.name());
            } else {
                if (r.stops.isEmpty()) throw fail("leave_first");
                int i = r.ops.size() - 1;
                r.ops.set(i, (r.ops.get(i).isEmpty() ? "" : r.ops.get(i) + "|")
                        + (op.cars() == null ? "-" + op.from() + " " + op.name() : s));
            }
        }
        for (List<Run> x : shortest(DispatchData.get(server), train, picks, r.stops.isEmpty()
                ? null : r.stops.get(0))) {
            pre.addAll(x);
        }
        if (r.ops.stream().allMatch(String::isEmpty)) r.ops.clear();
        if (r.stops.isEmpty() && pre.isEmpty()) throw fail("no_station", "");
        if (!pre.isEmpty()) Build.fits(all, r.stops);
        if (!taken.isEmpty()) r.wagons = taken.get(0).name;

        train.run = r;
        for (int i = pre.size() - 1; i >= 0; i--) {
            pre.get(i).back = train.run.stops.isEmpty() ? null : train.run;
            train.run = pre.get(i);
        }
        Control.rebuild();
        DispatchData.get(server).setDirty();
    }

    static boolean launch(MinecraftServer server, Fleet.Who who, TrainRec train, List<String> stops,
            int minutes) throws CommandSyntaxException {
        begin(server, train, stops, minutes <= 0 ? 1 : Integer.MAX_VALUE, Math.max(0, minutes) * 1200L, who);
        Run r = Shunt.main(train.run);
        if (minutes >= 0 || r == null) return true;
        r.then = 1;
        return !Rescue.depots(DispatchData.get(server), train.owner).isEmpty();
    }

    private static List<List<Run>> shortest(DispatchData data, TrainRec train, List<List<Run>> l, String to) {
        if (l.size() < 2 || l.size() > 5) return l;
        List<List<Run>> best = l;
        double least = Double.POSITIVE_INFINITY;
        Deque<List<Integer>> q = new ArrayDeque<>(List.of(List.<Integer>of()));
        while (!q.isEmpty()) {
            List<Integer> a = q.poll();
            if (a.size() < l.size()) {
                for (int i = 0; i < l.size(); i++) {
                    if (!a.contains(i)) {
                        List<Integer> b = new ArrayList<>(a);
                        b.add(i);
                        q.add(b);
                    }
                }
                continue;
            }
            double way = 0;
            String at = train.at;
            for (int i : a) {
                String x = l.get(i).get(0).stops.get(0);
                way += far(data, train, at, x);
                at = x;
            }
            if (to != null) way += far(data, train, at, to);

            if (way < least - 1) {
                least = way;
                best = a.stream().map(l::get).toList();
            }
        }
        return best;
    }

    private static double far(DispatchData data, TrainRec train, String a, String b) {
        var m = Control.map();
        return m == null || a.equals(b) || m.place(a) != null && m.place(a).equals(m.place(b))
                || Control.cluster(a) != null && Control.cluster(a).place.equals(b) ? 0
                    : Stock.blocks(data, train, a, b);
    }

    static boolean may(ServerPlayer player, TrainRec train) {
        return player.hasPermissions(2) || player.getUUID().equals(train.owner);
    }

    static Component order(ServerPlayer player, Wire.Order o) {
        TrainRec t = DispatchData.get(player.server).trains.get(o.train());
        if (o.action().equals("unqueue")) {
            Queue.drop(player, DispatchData.get(player.server), o.train());
            return null;
        }
        try {
            if (o.action().equals("build")) {
                if (t != null && Fleet.busy(DispatchData.get(player.server), t)) throw fail("busy", t.name);
                t = Fleet.hire(player, DispatchData.get(player.server), o.train());
            }
            if (t == null) throw fail("unknown", "?");
            if (!may(player, t)) throw fail("not_yours", t.ownerName);
            switch(o.action()) {
                case "run", "build" -> {
                    if (o.stops().size() > 32 || o.minutes() < -1 || o.minutes() > 1440) return null;
                    if (t.run != null && t.run.tug != null) throw fail("busy", t.name);
                    if (!launch(player.server, Fleet.who(player), t, o.stops(), o.minutes())) {
                        return Component.translatable("kreiat_dispatch.build.none");
                    }
                }
                case "cancel" -> stop(t);
                case "hold" -> Control.hold(t, !t.hold);
                case "go" -> Control.go(t);
                case "resume" -> Service.accept(t);
                case "cargo" -> t.cargo = !t.cargo;
                default -> {
                    return null;
                }
            }
            DispatchData.get(player.server).setDirty();
            return null;
        } catch (CommandSyntaxException error) {
            return told(error);
        }
    }

    static Component store(ServerPlayer player, Wire.Store o) {
        DispatchData data = DispatchData.get(player.server);
        if (o.action().equals("ignore")) {
            Litter.ignore(player, o.at());
            return null;
        }
        try {
            if (o.kind() != 3 && (o.action().equals("add") || o.action().equals("dock"))) {
                if (!player.level().isLoaded(o.at()) || player.distanceToSqr(o.at().getCenter()) > 32 * 32) {
                    throw fail("no_store");
                }
            }
            if (o.kind() == 3) {
                if (o.action().equals("add")) {
                    depot(data, o.place(), player.getUUID(), player.getScoreboardName(), true);
                } else if (o.action().equals("remove")) {
                    for (Depot x : List.copyOf(data.depots)) {
                        if (x.place().equals(o.place()) && x.owner().toString().equals(o.owner())) {
                            if (!player.hasPermissions(2) && !player.getUUID().equals(x.owner())) {
                                throw fail("not_yours", x.ownerName());
                            }
                            depot(data, x.place(), x.owner(), x.ownerName(), false);
                        }
                    }
                }
                return null;
            }
            if (o.target() < 0 || o.target() > 10_000_000 || o.kind() < 0 || o.kind() > 2) return null;
            if (o.action().equals("add")) {
                if (!Service.stationExists(o.place())) throw fail("no_station", o.place());
                String wrong = Stock.add(player.server, data, player.serverLevel(), o.at(), o.place(), null,
                        player.getUUID(), player.getScoreboardName(), o.kind() == 0 ? Role.SOURCE : Role.STORE,
                        o.target(), o.kind() == 2);
                if (wrong != null) throw fail(wrong);
                for (var y : data.shelves) {
                    if (y.head == null && o.kind() > 0 && y.fuel == (o.kind() == 2) && y.shelf.place.equals(o.place())
                            && y.blocks.contains(o.at())) {
                        y.shelf.target = o.target() * unit(y);
                    }
                }
                data.setDirty();
                return null;
            }
            DispatchData.ShelfRec x = null;
            for (var y : data.shelves) {
                if (y.fuel == (o.kind() == 2) && y.shelf.role == (o.kind() == 0 ? Role.SOURCE : Role.STORE)
                        && y.shelf.place.equals(o.place()) && y.shelf.good.equals(o.good())
                        && y.shelf.owner.equals(o.owner())) {
                    x = y;
                }
            }
            if (x == null) return null;
            if (!owns(player, x)) throw fail("not_yours", x.ownerName);
            switch(o.action()) {
                case "target" -> {
                    if (x.shelf.role == Role.STORE && o.target() > 0) {
                        x.shelf.target = o.target() * unit(x);
                        for (var w : x.point().list) {
                            if (x.head != null && Feed.fits(player.level(), w.item, Stock.icon(x.shelf.good))) {
                                w.target = o.target();
                                break;
                            }
                        }
                    }
                }
                case "dock", "auto" -> {
                    String wrong = Stock.dock(data, x, player.serverLevel(),
                            o.action().equals("dock") ? o.at() : null);
                    if (wrong != null) throw fail(wrong);
                }
                case "remove" -> {
                    var h = x.point();
                    var icon = Stock.icon(x.shelf.good);
                    if (x.head != null) h.list.removeIf(w -> Feed.fits(player.level(), w.item, icon));
                    if (x.head == null || h.list.isEmpty()) {
                        data.remove(x);
                    } else {
                        Stock.look(player.server, data, h);
                    }
                    Feed.renew(data);
                }
                default -> {
                    return null;
                }
            }
            data.setDirty();
            return null;
        } catch (CommandSyntaxException error) {
            return told(error);
        }
    }

    private static void depot(DispatchData data, String place, UUID owner, String name,
            boolean on) throws CommandSyntaxException {
        if (on && !Service.stationExists(place)) throw fail("no_station", place);
        data.depots.removeIf(x -> x.place().equals(place) && x.owner().equals(owner));
        if (on) data.depots.add(new Depot(place, owner, name));
        data.setDirty();
    }

    private static int depot(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        var e = ctx.getSource().getEntity();
        String place = StringArgumentType.getString(ctx, "station");
        boolean on = BoolArgumentType.getBool(ctx, "on");
        DispatchData data = DispatchData.get(ctx.getSource().getServer());

        UUID owner = e != null ? e.getUUID()
                : data.trains.values().stream().map(t -> t.owner).findFirst().orElse(new UUID(0, 0));
        String name = e != null ? ctx.getSource().getTextName()
                : data.trains.values().stream().map(t -> t.ownerName).findFirst().orElse("");
        depot(data, place, owner, name, on);
        ctx.getSource().sendSuccess(() -> Component.translatable("kreiat_dispatch.depot." + (on ? "on" : "off"),
                place), false);
        return 1;
    }

    private static long unit(DispatchData.ShelfRec rec) {
        return rec.shelf.good.startsWith("fluid:") ? 1000 : 1;
    }

    static boolean owns(ServerPlayer player, DispatchData.ShelfRec rec) {
        return player.hasPermissions(2) || player.getUUID().toString().equals(rec.shelf.owner);
    }

    static List<Wire.Shelf> shelves(ServerPlayer player) {
        List<Wire.Shelf> r = new ArrayList<>();
        DispatchData data = DispatchData.get(player.server);
        UUID desk = player.getUUID();
        for (Depot depot : data.depots) {
            if (depot.owner().equals(desk)) {
                int n = Rescue.waiting(data, depot);
                r.add(new Wire.Shelf(depot.place(), "", depot.owner().toString(),
                        player.hasPermissions(2) || player.getUUID().equals(depot.owner()), 3,
                        AllBlocks.TRACK_STATION.asStack(), Component.translatable("kreiat_dispatch.depot.waits", n), n,
                        0, 0, false, Component.translatable("kreiat_dispatch.depot.note", depot.place(), n),
                        Component.empty(), Optional.empty()));
            }
        }
        for (var x : data.shelves) {
            if (x.shelf.owner.equals(desk.toString()) && x.plans() && (x.head == null || x.shelf.role == Role.STORE)) {
                r.add(new Wire.Shelf(x.shelf.place, x.shelf.good, x.shelf.owner, owns(player, x),
                        x.fuel ? 2 : x.shelf.role == Role.SOURCE ? 0 : 1,
                        x.head == null && !x.list.isEmpty() ? x.list.get(0).item : Stock.icon(x.shelf.good),
                        Pointer.goods(x), x.shelf.have, x.shelf.room, x.shelf.target, !x.problem.isEmpty(),
                        Component.empty()
                            .append(Stock.name(x.shelf.good))
                            .append(x.dock == null ? Component.translatable("kreiat_dispatch.shelf.no_dock")
                                : Component.empty())
                            .append(problem(x)),
                        Way.word(data, x), Chart.spot(player, x)));
            }
        }
        return r;
    }

    private static void stop(TrainRec train) {
        if (train.run != null && train.run.tug != null) {
            train.run.back = null;
            return;
        }
        train.run = null;
        train.trouble = "";
        Control.rebuild();
    }

    private static String good(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        String good;
        try {
            good = StringArgumentType.getString(ctx, "good").trim();
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (good.equals("*")) return Cargo.ALL;
        if (good.startsWith("item:") || good.startsWith("fluid:")) return good;
        var id = ResourceLocation.tryParse(good);
        if (id != null && BuiltInRegistries.FLUID.containsKey(id)) return "fluid:" + id;
        if (id != null && BuiltInRegistries.ITEM.containsKey(id)) return "item:" + id;
        throw fail("bad_good");
    }

    private static int shelf(CommandContext<CommandSourceStack> ctx, Role role,
            boolean fuel) throws CommandSyntaxException {
        var src = ctx.getSource();
        String place = StringArgumentType.getString(ctx, "station");
        if (!Service.stationExists(place)) throw fail("no_station", place);
        BlockPos pos = block(ctx);
        String good = good(ctx);
        long target = role == Role.SOURCE ? 0 : IntegerArgumentType.getInteger(ctx, "target");
        DispatchData data = DispatchData.get(src.getServer());
        UUID owner = src.getEntity() == null ? new UUID(0, 0) : src.getEntity().getUUID();
        String wrong = Stock.add(src.getServer(), data, src.getLevel(), pos, place, good, owner, src.getTextName(),
                role, target, fuel);
        if (wrong != null) throw fail(wrong);
        var x = data.shelves.get(data.shelves.size() - 1);
        for (var y : data.shelves) {
            if (y.head == null && y.fuel == fuel && y.shelf.role == role && y.shelf.place.equals(place)
                    && y.blocks.contains(pos)) {
                x = y;
            }
        }
        if (x.shelf.good.startsWith("fluid:") && role == Role.STORE) x.shelf.target = target * 1000;
        var done = x;
        src.sendSuccess(() -> line(done), false);
        return 1;
    }

    private static Component line(DispatchData.ShelfRec rec) {
        var s = rec.shelf;
        return Component.translatable("kreiat_dispatch.shelf."
                + (rec.fuel ? "fuel" : s.role.name().toLowerCase(Locale.ROOT)),
                s.place, Pointer.goods(rec), Stock.amount(s.good, s.have), Stock.amount(s.good, s.target),
                Stock.amount(s.good, s.room))
                    .append(rec.dock == null ? Component.translatable("kreiat_dispatch.shelf.no_dock")
                        : Component.empty())
                    .append(problem(rec));
    }

    private static Component problem(DispatchData.ShelfRec shelf) {
        return shelf.problem.isEmpty() ? Component.empty() : Component.literal(" | ").append(trouble(shelf));
    }

    static Component trouble(DispatchData.ShelfRec shelf) {
        return Component.translatable("kreiat_dispatch.shelf.problem." + shelf.problem.split(":")[0],
                shelf.problem.substring(shelf.problem.indexOf(':') + 1));
    }

    private static int shelves(CommandContext<CommandSourceStack> ctx) {
        var l = DispatchData.get(ctx.getSource().getServer()).shelves;
        if (l.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.translatable("kreiat_dispatch.shelf.none"), false);
        }
        var heads = l.stream().filter(x -> x.head == null).toList();
        for (int i = 0; i < heads.size(); i++) {
            if (!sees(ctx, UUID.fromString(heads.get(i).shelf.owner))) continue;
            var t = Component.literal((i + 1) + ". ").append(line(heads.get(i)));
            for (var y : l) {
                if (y.head == heads.get(i)) {
                    t.append("\n    ")
                            .append(Stock.name(y.shelf.good))
                            .append(": " + y.shelf.have + (y.shelf.target > 0 ? " / " + y.shelf.target : ""))
                            .append(problem(y));
                }
            }
            ctx.getSource().sendSuccess(() -> t, false);
        }
        return heads.size();
    }

    private static BlockPos block(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        try {
            return BlockPosArgument.getBlockPos(ctx, "pos");
        } catch (IllegalArgumentException e) {
            if (!(ctx.getSource().getPlayerOrException().pick(10, 1, false) instanceof BlockHitResult hit)
                    || hit.getType() == HitResult.Type.MISS) {
                throw fail("no_store");
            }
            return hit.getBlockPos();
        }
    }

    private static int dock(CommandContext<CommandSourceStack> ctx, boolean set) throws CommandSyntaxException {
        var x = myShelf(ctx);
        String wrong = Stock.dock(DispatchData.get(ctx.getSource().getServer()), x,
                ctx.getSource().getLevel(), set ? block(ctx) : null);
        if (wrong != null) throw fail(wrong);
        ctx.getSource().sendSuccess(() -> line(x), false);
        return 1;
    }

    private static DispatchData.ShelfRec myShelf(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        DispatchData data = DispatchData.get(ctx.getSource().getServer());
        int i = IntegerArgumentType.getInteger(ctx, "number") - 1;
        var heads = data.shelves.stream().filter(q -> q.head == null).toList();
        if (i >= heads.size()) throw fail("no_store");
        var x = heads.get(i);
        var e = ctx.getSource().getEntity();
        if (!ctx.getSource().hasPermission(2) && (e == null || !e.getUUID().toString().equals(x.shelf.owner))) {
            throw fail("not_yours", x.ownerName);
        }
        return x;
    }

    private static int removeShelf(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        DispatchData data = DispatchData.get(ctx.getSource().getServer());
        data.remove(myShelf(ctx));
        Feed.renew(data);
        return shelves(ctx);
    }

    private static int forecast(CommandContext<CommandSourceStack> ctx) {
        var f = Board.last();
        DispatchData data = DispatchData.get(ctx.getSource().getServer());
        if (f == null) {
            ctx.getSource().sendSuccess(() -> Component.translatable("kreiat_dispatch.forecast.none"), false);
            return 0;
        }
        long now = ctx.getSource().getServer().overworld().getGameTime();
        for (TrainRec t : data.trains.values()) {
            var line = Component.literal(t.name + ": ");
            int n = 0;
            for (var a : f.arrivals()) {
                if (a.train().equals(t.train.toString()) && a.at() >= now && n++ < 4) {
                    line.append(n > 1 ? ", " : "")
                            .append(a.place())
                            .append(" - ")
                            .append(Service.minutes(a.at() - now));
                }
            }
            var seen = Board.checks(t.train);
            if (!seen.isEmpty()) {
                line.append(Component.translatable("kreiat_dispatch.forecast.error",
                        Math.round(100 * seen.stream().mapToDouble(Board.Check::error).average().orElse(0)),
                        seen.size()));
            }
            ctx.getSource().sendSuccess(() -> line, false);
        }
        ctx.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "%.0f ms", Board.cost())),
                false);
        return f.arrivals().size();
    }

    private static int cancel(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return with(ctx, Commands::stop);
    }

    private static int release(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        TrainRec train = mine(ctx);
        fire(ctx.getSource().getLevel(), train);
        ctx.getSource().sendSuccess(() -> Component.translatable("kreiat_dispatch.released", train.name), false);
        return 1;
    }

    static void fire(ServerLevel level, TrainRec t) throws CommandSyntaxException {
        SableTrain train = Loco.train(t.train);

        if (train != null && Math.abs(train.speed()) > 0.001) throw fail("moving", t.name);

        if (Rescue.helped(t)) throw fail("helped", t.name);
        if (train != null) {
            if (!Loco.foreignSchedule(train)) Loco.clear(train);
            var sub = Loco.body(train);
            BlockPos seat = sub == null ? null : Loco.seat(sub);
            if (sub != null) Loco.dismissAll(sub);
            var c = train.car().carriage().center();
            Vec3 at = new Vec3(c.x, c.y + 1, c.z);

            Guest.release(level, t, at, seat);
            var hat = Guest.hat(t, level);
            t.hat = new CompoundTag();
            if (!hat.isEmpty()) Containers.dropItemStack(level, at.x, at.y + 1, at.z, hat);
        }
        TrainChunks.release(t.train);
        DispatchData data = DispatchData.get(level.getServer());
        data.trains.remove(t.train);
        Service.drop(t);
        Control.rebuild();
        data.setDirty();
    }
}
