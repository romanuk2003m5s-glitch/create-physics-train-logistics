package com.roma.kreiatdispatch;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.*;
import kreiat.dispatch.core.Supply;
import kreiat.dispatch.core.Times;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;

public final class DispatchData extends SavedData {
    static final int FORMAT = 1;
    private static final String NAME = "kreiat_dispatch";

    static final class Run {
        UUID owner;
        List<String> stops = new ArrayList<>();
        int stop, left = 1;
        long arrivedAt = -1;
        boolean go;
        Supply.Haul haul;
        long aboard = -1;
        String fuel = "";
        Run back;
        boolean dry;
        boolean pump;
        boolean vain;
        int far;
        String looked = "";
        int lookAt;

        // shunting at the stop, see Shunt.Op; empty if none
        List<String> ops = new ArrayList<>();
        String clean = "";

        // which end of that track the locomotive should stand at to get out later; -1 if it does not matter
        int face = -1;

        // when it is over: 1 - wagons to the depot, then park; 2 - just park
        int then;
        boolean pick;
        UUID sweep;
        final List<String> acts = new ArrayList<>();
        String acted = "";
        boolean act;
        final Set<UUID> only = new LinkedHashSet<>();
        final Set<UUID> want = new LinkedHashSet<>();
        boolean sort, skip, whole;
        String rest = "", keep = "", spot = "";

        // fetch wagons for cargo: "amount|good|destination"
        String wish = "";
        String wagons = "";
        String flip = "";
        int did;
        String task = "", whom = "";
        UUID helper;
        String asked = "";
        UUID help;
        UUID tug;
        boolean off;
        boolean home;
        long every, next, late;
    }

    record LegRec(String from, String to, UUID station, String past, int out) {}

    static final class TrainRec {
        UUID train, owner;
        String name = "", ownerName = "", dimension = "minecraft:overworld";
        String trouble = "", where = "";
        Set<UUID> cars = new LinkedHashSet<>();
        long[] chunks = {};
        List<LegRec> legs = new ArrayList<>();
        UUID move;
        String at = "";
        double length;
        String base = "";

        // auto, normal, heavy, emergency: how to choose the path
        String kind = "auto";
        boolean cargo;
        boolean lean;
        boolean hold;
        boolean aside;
        boolean solo;
        int done;
        Run run;
        boolean back;
        boolean turned;
        double more;

        // direction of travel relative to its own nose: 1 or -1; does not change until the permit ends
        int dir;
        UUID toward;
        UUID aim;
        double aimAt, aimFix;
        String aimKey = "";
        UUID aimCar;
        CompoundTag guest = new CompoundTag();
        boolean crewed;
        Long seat;
        CompoundTag hat = new CompoundTag();
        Set<UUID> tows = new LinkedHashSet<>();
    }

    static final class HelpRec {
        static final int CALLED = 0, NEAR = 1, JOINED = 2, FETCH = 3;

        TrainRec tractor;
        UUID host;
        String origin = "";
        boolean wagon;
        boolean carrier;
        int stage, done;
    }

    record Depot(String place, UUID owner, String ownerName) {}

    static final class CarRec {
        String name = "", ownerName = "", load = "";
        UUID owner;
        boolean use = true, common;
        int shift, role = -1, no;
        double power;
        boolean met;
        final Set<Long> marks = new LinkedHashSet<>();

        boolean plain() {
            return !met && marks.isEmpty() && !common && power == 0 && no == 0 && name.isEmpty() && owner == null && use
                    && shift == 0 && role < 0 && load.isEmpty();
        }

        CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putString("Name", name);
            if (owner != null) {
                tag.putUUID("Owner", owner);
                tag.putString("OwnerName", ownerName);
            }
            tag.putBoolean("Use", use);
            tag.putBoolean("Common", common);
            tag.putInt("Shift", shift);
            tag.putInt("Role", role);
            tag.putInt("No", no);
            tag.putString("Load", load);
            tag.putDouble("Power", power);
            tag.putBoolean("Met", met);
            tag.putLongArray("Marks", marks.stream().mapToLong(Long::longValue).toArray());
            return tag;
        }

        static CarRec load(CompoundTag tag) {
            CarRec car = new CarRec();
            car.name = tag.getString("Name");
            if (tag.hasUUID("Owner")) {
                car.owner = tag.getUUID("Owner");
                car.ownerName = tag.getString("OwnerName");
            }
            car.use = tag.getBoolean("Use");
            car.common = tag.getBoolean("Common");
            car.shift = tag.getInt("Shift");
            car.role = tag.getInt("Role");
            car.no = tag.getInt("No");
            car.load = tag.getString("Load");
            car.power = tag.getDouble("Power");
            car.met = tag.getBoolean("Met");
            for (long m : tag.getLongArray("Marks")) car.marks.add(m);
            return car;
        }
    }

    final Map<UUID, CarRec> cars = new LinkedHashMap<>();
    final Set<String> ports = new LinkedHashSet<>();
    final List<Queue.Task> queue = new ArrayList<>();
    final Set<GlobalPos> spots = new LinkedHashSet<>();

    record Model(Map<Long, Integer> made, int role, String load) {}

    final List<Model> models = new ArrayList<>();

    record Gone(CarRec rec, String dimension, Vec3 at, Map<Long, Integer> made) {}

    final List<Gone> gone = new ArrayList<>();

    static final class WagonRec {
        UUID id, owner;
        String name = "", ownerName = "", dimension = "minecraft:overworld", at = "";
        final Set<UUID> cars = new LinkedHashSet<>();
        long[] chunks = {};
        Vec3 near, far;
        double gap, full;
        int open;
        String ready = "";
        boolean put;
        UUID around;
    }

    static final class Want {
        final ItemStack item;
        long target;

        Want(ItemStack item, long target) {
            this.item = item.copyWithCount(1);
            this.target = target;
        }
    }

    static final class ShelfRec {
        final Supply.Shelf shelf;
        final ShelfRec head;
        final List<Want> list = new ArrayList<>();
        String dimension = "minecraft:overworld", ownerName = "", problem = "";
        final List<BlockPos> blocks;
        BlockPos dock;
        boolean dockSet;
        final Set<BlockPos> valves = new LinkedHashSet<>();
        long due, dueUntil;

        long due(long count, long now) {
            return now < dueUntil ? Math.max(count, due) : count;
        }

        boolean fuel;
        boolean missing;
        final Map<BlockPos, Integer> lost = new HashMap<>();
        final Set<BlockPos> big = new HashSet<>();
        long blockedUntil;

        ShelfRec(Supply.Shelf s) {
            shelf = s;
            head = null;
            blocks = new ArrayList<>();
        }

        ShelfRec(Supply.Shelf s, ShelfRec head) {
            shelf = s;
            this.head = head;
            blocks = head.blocks;
            same();
        }

        ShelfRec point() {
            return head == null ? this : head;
        }

        boolean items() {
            return shelf.good.startsWith("item:");
        }

        boolean plans() {
            return head != null || list.isEmpty() || shelf.role == Supply.Role.SOURCE;
        }

        void same() {
            if (head != null) {
                dimension = head.dimension;
                ownerName = head.ownerName;
                dock = head.dock;
                dockSet = head.dockSet;
                missing = head.missing;
            }
        }
    }

    final Map<UUID, TrainRec> trains = new LinkedHashMap<>();
    final List<ShelfRec> shelves = new ArrayList<>();
    final LongOpenHashSet tanks = new LongOpenHashSet();
    final Map<UUID, WagonRec> wagons = new LinkedHashMap<>();
    final Map<UUID, HelpRec> helps = new LinkedHashMap<>();
    final List<Depot> depots = new ArrayList<>();
    final Map<GlobalPos, Post.Owner> posts = new LinkedHashMap<>();
    final Map<String, LongOpenHashSet> seen = new HashMap<>(), fine = new HashMap<>();

    WagonRec wagons(String name, UUID owner) {
        for (WagonRec w : wagons.values()) {
            if (w.name.equalsIgnoreCase(name) && w.owner.equals(owner)) return w;
        }
        return null;
    }

    ShelfRec shelf(String place, String good, UUID owner, boolean fuel, Supply.Role role) {
        for (ShelfRec x : shelves) {
            if (x.fuel == fuel && (role == null || x.shelf.role == role) && x.plans() && x.shelf.place.equals(place)
                    && x.shelf.good.equals(good) && x.shelf.owner.equals(owner.toString())) {
                return x;
            }
        }
        return null;
    }

    ShelfRec takes(String place, String good, UUID owner, Supply.Role role) {
        ShelfRec x = shelf(place, good, owner, false, role);
        if (x == null && good.startsWith("item:")) {
            for (ShelfRec y : shelves) {
                if (y.head == null && !y.fuel && y.items() && y.list.isEmpty() && (role == null || y.shelf.role == role)
                        && y.shelf.place.equals(place) && y.shelf.owner.equals(owner.toString())) {
                    return y;
                }
            }
        }
        return x;
    }

    void remove(ShelfRec shelf) {
        ShelfRec p = shelf.point();
        shelves.removeIf(y -> y.point() == p);
        setDirty();
    }

    List<ShelfRec> goods(ShelfRec head) {
        List<ShelfRec> r = new ArrayList<>();
        for (ShelfRec shelf : shelves) {
            if (shelf.head == head) r.add(shelf);
        }
        return r;
    }

    void same(ShelfRec head) {
        for (ShelfRec shelf : shelves) {
            if (shelf.head == head) shelf.same();
        }
    }

    final Map<UUID, String> tongues = new HashMap<>();
    final Map<String, Long> served = new TreeMap<>();
    final Times times = new Times();

    static DispatchData get(MinecraftServer server) {
        return server.overworld()
                .getDataStorage()
                .computeIfAbsent(new Factory<>(DispatchData::new, DispatchData::load, null), NAME);
    }

    TrainRec byName(String name) {
        for (TrainRec train : trains.values()) {
            if (train.name.equalsIgnoreCase(name)) return train;
        }
        return null;
    }

    private static CompoundTag stock(Supply.Shelf shelf) {
        CompoundTag tag = new CompoundTag();
        tag.putString("Good", shelf.good);
        tag.putLong("Target", shelf.target);
        tag.putLong("Have", shelf.have);
        tag.putLong("Room", shelf.room);
        tag.putLong("Seen", shelf.seen);
        tag.putLong("First", shelf.first());
        tag.putDouble("Rate", shelf.rate);
        return tag;
    }

    private static void restore(Supply.Shelf shelf, CompoundTag tag) {
        shelf.restore(tag.getLong("Have"), tag.getLong("Room"), tag.getLong("Seen"), tag.getLong("First"),
                tag.getDouble("Rate"));
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("Format", FORMAT);
        tag.putLongArray("Tanks", tanks.toLongArray());
        ListTag list = new ListTag();
        for (TrainRec t : trains.values()) list.add(write(t));
        tag.put("Trains", list);
        ListTag listTag = new ListTag(), dp = new ListTag();
        for (HelpRec help : helps.values()) {
            CompoundTag c = new CompoundTag();
            c.putUUID("Host", help.host);
            c.putString("Origin", help.origin);
            c.putInt("Stage", help.stage);
            c.putInt("Done", help.done);
            if (help.wagon) c.putBoolean("Wagon", true);
            if (help.carrier) c.putBoolean("Carrier", true);

            if (help.stage == HelpRec.JOINED) {
                c.put("Rec", write(help.tractor));
            } else {
                c.putUUID("Tractor", help.tractor.train);
            }
            listTag.add(c);
        }
        tag.put("Helps", listTag);
        ListTag desks = new ListTag();
        posts.forEach((q, o) -> {
            CompoundTag c = new CompoundTag();
            c.putString("Dimension", q.dimension().location().toString());
            c.putLong("Pos", q.pos().asLong());
            c.putUUID("Owner", o.id());
            c.putString("OwnerName", o.name());
            desks.add(c);
        });
        tag.put("Desks", desks);
        for (Depot depot : depots) {
            CompoundTag c = new CompoundTag();
            c.putString("Place", depot.place);
            c.putUUID("Owner", depot.owner);
            c.putString("OwnerName", depot.ownerName);
            dp.add(c);
        }
        tag.put("Depots", dp);
        for (var q : List.of(Map.entry("Seen", seen), Map.entry("Fine", fine))) {
            CompoundTag c = new CompoundTag();
            q.getValue().forEach((k, v) -> c.putLongArray(k, v.toLongArray()));
            tag.put(q.getKey(), c);
        }
        CompoundTag sv = new CompoundTag();
        served.forEach(sv::putLong);
        tag.put("Served", sv);
        CompoundTag tm = new CompoundTag();
        times.all().forEach((k, v) -> {
            ListTag l = new ListTag();
            for (double x : v) l.add(DoubleTag.valueOf(x));
            tm.put(k, l);
        });
        tag.put("Times", tm);
        ListTag sh = new ListTag();
        for (ShelfRec x : shelves) {
            if (x.head == null) {
                CompoundTag c = stock(x.shelf);
                var s = x.shelf;
                c.putString("Place", s.place);
                c.putString("Owner", s.owner);
                c.putString("OwnerName", x.ownerName);
                c.putString("Role", s.role.name());
                if (x.items()) {
                    ListTag l = new ListTag(), k = new ListTag();
                    for (Want want : x.list) {
                        CompoundTag q = new CompoundTag();
                        q.put("Item", want.item.save(registries));
                        q.putLong("Target", want.target);
                        l.add(q);
                    }
                    for (ShelfRec y : goods(x)) k.add(stock(y.shelf));
                    c.put("List", l);
                    if (!x.valves.isEmpty()) {
                        c.putLongArray("Valves", x.valves.stream().mapToLong(BlockPos::asLong).toArray());
                    }
                    c.put("Goods", k);
                }
                c.putString("Dimension", x.dimension);
                c.putBoolean("Fuel", x.fuel);
                if (x.dock != null) {
                    c.putLong("Dock", x.dock.asLong());
                    c.putBoolean("DockSet", x.dockSet);
                }
                c.putLongArray("Blocks", x.blocks.stream().mapToLong(BlockPos::asLong).toArray());
                sh.add(c);
            }
        }
        tag.put("Shelves", sh);
        ListTag wg = new ListTag();
        for (WagonRec w : wagons.values()) {
            CompoundTag c = new CompoundTag();
            c.putUUID("Id", w.id);
            c.putUUID("Owner", w.owner);
            c.putString("OwnerName", w.ownerName);
            c.putString("Name", w.name);
            c.putString("Dimension", w.dimension);
            c.putString("At", w.at);
            ListTag cars = new ListTag();
            for (UUID u : w.cars) cars.add(NbtUtils.createUUID(u));
            c.put("Cars", cars);
            c.putLongArray("Chunks", w.chunks);
            ListTag e = new ListTag();
            for (double x : new double[] {w.near.x, w.near.y, w.near.z, w.far.x, w.far.y, w.far.z, w.gap, w.full}) {
                e.add(DoubleTag.valueOf(x));
            }
            c.put("Ends", e);
            if (w.around != null) c.putUUID("Around", w.around);
            if (!w.ready.isEmpty()) c.putString("Ready", w.ready);
            if (w.put) c.putBoolean("Put", true);
            wg.add(c);
        }
        tag.put("Wagons", wg);
        ListTag fl = new ListTag();
        for (var e : cars.entrySet()) {
            if (!e.getValue().plain()) {
                CompoundTag c = e.getValue().save();
                c.putUUID("Id", e.getKey());
                fl.add(c);
            }
        }
        tag.put("Fleet", fl);
        ListTag gn = new ListTag();
        for (Gone x : gone) {
            CompoundTag c = x.rec.save();
            c.putString("Dim", x.dimension);
            c.putDouble("X", x.at.x);
            c.putDouble("Y", x.at.y);
            c.putDouble("Z", x.at.z);
            c.putLongArray("Made", x.made.keySet().stream().mapToLong(Long::longValue).toArray());
            c.putIntArray("Count", x.made.values().stream().mapToInt(Integer::intValue).toArray());
            gn.add(c);
        }
        tag.put("Gone", gn);
        ListTag ml = new ListTag();
        for (Model model : models) {
            CompoundTag c = new CompoundTag();
            c.putInt("Role", model.role);
            c.putString("Load", model.load);
            c.putLongArray("Made", model.made.keySet().stream().mapToLong(Long::longValue).toArray());
            c.putIntArray("Count", model.made.values().stream().mapToInt(Integer::intValue).toArray());
            ml.add(c);
        }
        tag.put("Models", ml);
        ListTag pr = new ListTag();
        for (String x : ports) pr.add(StringTag.valueOf(x));
        tag.put("Ports", pr);
        ListTag sp = new ListTag();
        for (var x : spots) {
            CompoundTag c = new CompoundTag();
            c.putString("Dim", x.dimension().location().toString());
            c.putLong("Pos", x.pos().asLong());
            sp.add(c);
        }
        tag.put("Spots", sp);
        ListTag qu = new ListTag();
        for (Queue.Task task : queue) qu.add(task.save());
        tag.put("Queue", qu);
        CompoundTag tg = new CompoundTag();
        tongues.forEach((u, l) -> tg.putString(u.toString(), l));
        tag.put("Tongues", tg);
        return tag;
    }

    private static Map<Long, Integer> made(CompoundTag tag) {
        Map<Long, Integer> m = new HashMap<>();
        long[] k = tag.getLongArray("Made");
        int[] n = tag.getIntArray("Count");
        for (int i = 0; i < Math.min(k.length, n.length); i++) m.put(k[i], n[i]);
        return m;
    }

    private static CompoundTag write(TrainRec t) {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Train", t.train);
        tag.putUUID("Owner", t.owner);
        tag.putString("OwnerName", t.ownerName);
        tag.putString("Name", t.name);
        tag.putString("Dimension", t.dimension);
        tag.putBoolean("Hold", t.hold);
        if (t.solo) tag.putBoolean("Solo", true);
        if (t.aside) tag.putBoolean("Aside", true);
        if (t.cargo) tag.putBoolean("Cargo", true);
        if (t.toward != null) tag.putUUID("Toward", t.toward);
        if (t.back) tag.putBoolean("Tail", true);
        if (t.turned) tag.putBoolean("Turned", true);
        if (t.aim != null) {
            tag.putUUID("Aim", t.aim);
            tag.putDouble("AimAt", t.aimAt);
            if (t.aimCar != null) tag.putUUID("AimCar", t.aimCar);
        }
        tag.putString("Kind", t.kind);
        if (!t.base.isEmpty()) tag.putString("Base", t.base);
        if (!t.guest.isEmpty()) tag.put("Guest", t.guest);
        if (t.seat != null) tag.putLong("Seat", t.seat);
        tag.putBoolean("Crew", t.crewed);
        if (!t.hat.isEmpty()) tag.put("Hat", t.hat);
        if (!t.tows.isEmpty()) {
            ListTag listTag = new ListTag();
            for (UUID u : t.tows) listTag.add(NbtUtils.createUUID(u));
            tag.put("Tows", listTag);
        }
        tag.putInt("Done", t.done);
        tag.putString("At", t.at);
        tag.putInt("Dir", t.dir);
        tag.putDouble("Length", t.length);
        tag.putLongArray("Chunks", t.chunks);
        ListTag cars = new ListTag();
        for (UUID u : t.cars) cars.add(NbtUtils.createUUID(u));
        tag.put("Cars", cars);
        ListTag legs = new ListTag();
        for (LegRec legRec : t.legs) {
            CompoundTag q = new CompoundTag();
            q.putString("From", legRec.from);
            q.putInt("Out", legRec.out);
            q.putString("To", legRec.to);
            q.putUUID("Station", legRec.station);
            if (!legRec.past.isEmpty()) q.putString("Past", legRec.past);
            legs.add(q);
        }
        tag.put("Legs", legs);
        if (t.move != null) tag.putUUID("Move", t.move);
        if (t.run != null) tag.put("Run", write(t.run));
        return tag;
    }

    private static CompoundTag write(Run run) {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Owner", run.owner);
        ListTag stops = new ListTag();
        for (String n : run.stops) stops.add(StringTag.valueOf(n));
        tag.put("Stops", stops);
        tag.putInt("Stop", run.stop);
        tag.putInt("Left", run.left);
        tag.putLong("ArrivedAt", run.arrivedAt);
        tag.putBoolean("Go", run.go);
        if (run.every > 0) {
            tag.putLong("Every", run.every);
            tag.putLong("Next", run.next);
            tag.putLong("Late", run.late);
        }
        if (run.haul != null) {
            CompoundTag h = new CompoundTag();
            h.putString("Good", run.haul.good());
            if (!run.haul.also().isEmpty()) {
                CompoundTag z = new CompoundTag();
                run.haul.also().forEach(z::putLong);
                h.put("Also", z);
            }
            if (run.haul.from() != null) h.putString("From", run.haul.from());
            h.putInt("Priority", run.haul.priority());
            ListTag listTag = new ListTag();
            for (var e : run.haul.drops()) {
                CompoundTag z = new CompoundTag();
                z.putString("Place", e.place());
                z.putLong("Amount", e.amount());
                listTag.add(z);
            }
            h.put("Drops", listTag);
            tag.put("Haul", h);
        }
        if (!run.fuel.isEmpty()) tag.putString("Fuel", run.fuel);
        if (run.help != null) tag.putUUID("Help", run.help);
        if (run.tug != null) {
            tag.putUUID("Tug", run.tug);
            tag.putBoolean("Off", run.off);
        }
        if (run.home) tag.putBoolean("Home", true);
        if (!run.ops.isEmpty()) {
            ListTag listTag = new ListTag();
            for (String o : run.ops) listTag.add(StringTag.valueOf(o));
            tag.put("Ops", listTag);
            tag.putInt("Did", run.did);
        }
        if (!run.flip.isEmpty()) tag.putString("Flip", run.flip);
        if (run.face >= 0) tag.putInt("Face", run.face);
        if (run.then > 0) tag.putInt("Then", run.then);
        if (run.pick) tag.putBoolean("Pick", true);
        if (run.sweep != null) tag.putUUID("Sweep", run.sweep);
        if (!run.wagons.isEmpty()) tag.putString("Wagons", run.wagons);
        if (!run.wish.isEmpty()) tag.putString("Wish", run.wish);
        if (!run.task.isEmpty()) {
            tag.putString("Task", run.task);
            tag.putString("Whom", run.whom);
        }
        if (run.helper != null) {
            tag.putUUID("Helper", run.helper);
            tag.putString("Asked", run.asked);
        }
        if (!run.want.isEmpty()) {
            ListTag listTag = new ListTag();
            for (UUID u : run.want) listTag.add(NbtUtils.createUUID(u));
            tag.put("Want", listTag);
        }
        if (!run.acts.isEmpty()) {
            ListTag listTag = new ListTag();
            for (String a : run.acts) listTag.add(StringTag.valueOf(a));
            tag.put("Acts", listTag);
            tag.putString("Acted", run.acted);
        }
        if (run.sort) {
            tag.putBoolean("Sort", true);
            tag.putBoolean("Skip", run.skip);
            tag.putString("Rest", run.rest);
            tag.putString("Keep", run.keep);
            tag.putString("Spot", run.spot);
        }
        if (run.whole) tag.putBoolean("Whole", true);
        if (run.act) tag.putBoolean("Act", true);
        if (!run.only.isEmpty()) {
            ListTag listTag = new ListTag();
            for (UUID u : run.only) listTag.add(NbtUtils.createUUID(u));
            tag.put("Only", listTag);
        }
        if (!run.clean.isEmpty()) tag.putString("Clean", run.clean);
        if (run.back != null) tag.put("Back", write(run.back));
        return tag;
    }

    private static Run read(CompoundTag tag, UUID train) {
        Run run = new Run();
        run.owner = tag.getUUID("Owner");
        for (Tag n : tag.getList("Stops", Tag.TAG_STRING)) run.stops.add(n.getAsString());
        run.stop = tag.getInt("Stop");
        run.left = tag.getInt("Left");
        run.arrivedAt = tag.getLong("ArrivedAt");
        run.go = tag.getBoolean("Go");
        run.every = tag.getLong("Every");
        run.next = tag.getLong("Next");
        run.late = tag.getLong("Late");
        if (tag.contains("Haul")) {
            CompoundTag h = tag.getCompound("Haul");
            List<Supply.Drop> l = new ArrayList<>();
            for (Tag z : h.getList("Drops", Tag.TAG_COMPOUND)) {
                l.add(new Supply.Drop(((CompoundTag) z).getString("Place"), ((CompoundTag) z).getLong("Amount")));
            }
            Map<String, Long> also = new LinkedHashMap<>();
            for (String g : h.getCompound("Also").getAllKeys()) {
                also.put(g, h.getCompound("Also").getLong(g));
            }
            run.haul = new Supply.Haul(train.toString(), h.getString("Good"),
                    h.contains("From") ? h.getString("From") : null, l, h.getInt("Priority"), also);
        }
        run.fuel = tag.getString("Fuel");
        if (tag.hasUUID("Help")) run.help = tag.getUUID("Help");
        if (tag.hasUUID("Tug")) {
            run.tug = tag.getUUID("Tug");
            run.off = tag.getBoolean("Off");
        }
        run.home = tag.getBoolean("Home");
        for (Tag o : tag.getList("Ops", Tag.TAG_STRING)) run.ops.add(o.getAsString());
        run.did = tag.getInt("Did");
        run.flip = tag.getString("Flip");
        run.face = tag.contains("Face") ? tag.getInt("Face") : -1;
        run.then = tag.getInt("Then");
        run.pick = tag.getBoolean("Pick");
        if (tag.hasUUID("Sweep")) run.sweep = tag.getUUID("Sweep");
        run.wagons = tag.getString("Wagons");
        run.task = tag.getString("Task");
        run.whom = tag.getString("Whom");
        if (tag.hasUUID("Helper")) {
            run.helper = tag.getUUID("Helper");
            run.asked = tag.getString("Asked");
        }
        for (Tag u : tag.getList("Want", Tag.TAG_INT_ARRAY)) run.want.add(NbtUtils.loadUUID(u));
        run.wish = tag.getString("Wish");
        for (Tag a : tag.getList("Acts", Tag.TAG_STRING)) run.acts.add(a.getAsString());
        run.acted = tag.getString("Acted");
        run.act = tag.getBoolean("Act");
        run.sort = tag.getBoolean("Sort");
        run.skip = tag.getBoolean("Skip");
        run.whole = tag.getBoolean("Whole");
        run.rest = tag.getString("Rest");
        run.keep = tag.getString("Keep");
        run.spot = tag.getString("Spot");
        for (Tag u : tag.getList("Only", Tag.TAG_INT_ARRAY)) run.only.add(NbtUtils.loadUUID(u));
        run.clean = tag.getString("Clean");
        if (tag.contains("Back")) run.back = read(tag.getCompound("Back"), train);
        return run;
    }

    private static TrainRec train(CompoundTag tag) {
        TrainRec t = new TrainRec();
        t.train = tag.getUUID("Train");
        t.guest = tag.getCompound("Guest");
        if (tag.contains("Seat")) t.seat = tag.getLong("Seat");
        t.crewed = !tag.contains("Crew") || tag.getBoolean("Crew");
        t.hat = tag.getCompound("Hat");
        t.owner = tag.getUUID("Owner");
        t.ownerName = tag.getString("OwnerName");
        t.name = tag.getString("Name");
        t.dimension = tag.getString("Dimension");
        t.hold = tag.getBoolean("Hold");
        t.solo = tag.getBoolean("Solo");
        t.aside = tag.getBoolean("Aside");
        t.cargo = tag.getBoolean("Cargo");
        if (tag.hasUUID("Toward")) t.toward = tag.getUUID("Toward");
        t.back = tag.getBoolean("Tail");
        t.turned = tag.getBoolean("Turned");
        if (tag.hasUUID("Aim")) {
            t.aim = tag.getUUID("Aim");
            t.aimAt = tag.getDouble("AimAt");
            if (tag.hasUUID("AimCar")) t.aimCar = tag.getUUID("AimCar");
        }
        if (tag.contains("Kind")) t.kind = tag.getString("Kind");
        t.base = tag.getString("Base");
        t.done = tag.getInt("Done");
        t.at = tag.getString("At");
        t.dir = tag.getInt("Dir");
        t.length = tag.getDouble("Length");
        t.chunks = tag.getLongArray("Chunks");
        for (Tag u : tag.getList("Cars", Tag.TAG_INT_ARRAY)) t.cars.add(NbtUtils.loadUUID(u));
        for (Tag u : tag.getList("Tows", Tag.TAG_INT_ARRAY)) t.tows.add(NbtUtils.loadUUID(u));
        for (Tag l : tag.getList("Legs", Tag.TAG_COMPOUND)) {
            CompoundTag q = (CompoundTag) l;
            t.legs.add(new LegRec(q.getString("From"), q.getString("To"), q.getUUID("Station"), q.getString("Past"),
                    q.contains("Out") ? q.getInt("Out") : -1));
        }
        if (tag.hasUUID("Move")) t.move = tag.getUUID("Move");
        if (tag.contains("Run")) t.run = read(tag.getCompound("Run"), t.train);
        return t;
    }

    private static DispatchData load(CompoundTag tag, HolderLookup.Provider registries) {
        if (tag.getInt("Format") > FORMAT) {
            throw new IllegalStateException("kreiat_dispatch: the world data is newer than the mod");
        }
        DispatchData data = new DispatchData();
        for (long p : tag.getLongArray("Tanks")) data.tanks.add(p);
        for (Tag e : tag.getList("Trains", Tag.TAG_COMPOUND)) {
            TrainRec t = train((CompoundTag) e);
            data.trains.put(t.train, t);
        }
        for (Tag e : tag.getList("Helps", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) e;
            HelpRec help = new HelpRec();
            help.host = c.getUUID("Host");
            help.origin = c.getString("Origin");
            help.stage = c.getInt("Stage");
            help.done = c.getInt("Done");
            help.wagon = c.getBoolean("Wagon");
            help.carrier = c.getBoolean("Carrier");
            help.tractor = c.contains("Rec") ? train(c.getCompound("Rec")) : c.hasUUID("Tractor")
                    ? data.trains.get(c.getUUID("Tractor")) : null;
            if (help.tractor != null) data.helps.put(help.tractor.train, help);
        }
        for (var q : List.of(Map.entry("Seen", data.seen), Map.entry("Fine", data.fine))) {
            CompoundTag c = tag.getCompound(q.getKey());
            for (String k : c.getAllKeys()) q.getValue().put(k, new LongOpenHashSet(c.getLongArray(k)));
        }
        for (Tag e : tag.getList("Desks", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) e;
            data.posts.put(GlobalPos.of(ResourceKey.create(Registries.DIMENSION,
                    ResourceLocation.parse(c.getString("Dimension"))), BlockPos.of(c.getLong("Pos"))),
                        new Post.Owner(c.getUUID("Owner"), c.getString("OwnerName")));
        }
        for (Tag e : tag.getList("Depots", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) e;
            data.depots.add(new Depot(c.getString("Place"), c.getUUID("Owner"), c.getString("OwnerName")));
        }
        for (Tag e : tag.getList("Fleet", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) e;
            data.cars.put(c.getUUID("Id"), CarRec.load(c));
        }
        for (Tag e : tag.getList("Gone", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) e;
            data.gone.add(new Gone(CarRec.load(c), c.getString("Dim"),
                    new Vec3(c.getDouble("X"), c.getDouble("Y"), c.getDouble("Z")), made(c)));
        }
        for (Tag e : tag.getList("Models", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) e;
            data.models.add(new Model(made(c), c.getInt("Role"), c.getString("Load")));
        }
        for (Tag e : tag.getList("Ports", Tag.TAG_STRING)) data.ports.add(e.getAsString());
        for (Tag e : tag.getList("Spots", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) e;
            data.spots.add(GlobalPos.of(ResourceKey.create(Registries.DIMENSION,
                    ResourceLocation.parse(c.getString("Dim"))), BlockPos.of(c.getLong("Pos"))));
        }
        for (Tag e : tag.getList("Queue", Tag.TAG_COMPOUND)) {
            data.queue.add(Queue.Task.load((CompoundTag) e));
        }
        for (String u : tag.getCompound("Tongues").getAllKeys()) {
            data.tongues.put(UUID.fromString(u), tag.getCompound("Tongues").getString(u));
        }
        for (Tag e : tag.getList("Wagons", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) e;
            WagonRec w = new WagonRec();
            w.id = c.getUUID("Id");
            w.owner = c.getUUID("Owner");
            w.ownerName = c.getString("OwnerName");
            w.name = c.getString("Name");
            w.dimension = c.getString("Dimension");
            w.at = c.getString("At");
            for (Tag u : c.getList("Cars", Tag.TAG_INT_ARRAY)) w.cars.add(NbtUtils.loadUUID(u));
            w.chunks = c.getLongArray("Chunks");
            ListTag listTag = c.getList("Ends", Tag.TAG_DOUBLE);
            w.near = new Vec3(listTag.getDouble(0), listTag.getDouble(1), listTag.getDouble(2));
            w.far = new Vec3(listTag.getDouble(3), listTag.getDouble(4), listTag.getDouble(5));
            w.gap = listTag.getDouble(6);
            w.full = listTag.getDouble(7);
            w.ready = c.getString("Ready");
            w.put = c.getBoolean("Put");
            if (c.hasUUID("Around")) w.around = c.getUUID("Around");
            data.wagons.put(w.id, w);
        }
        CompoundTag sv = tag.getCompound("Served");
        for (String k : sv.getAllKeys()) data.served.put(k, sv.getLong(k));
        for (Tag e : tag.getList("Shelves", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) e;
            var s = new Supply.Shelf(c.getString("Place"), c.getString("Good"), c.getString("Owner"),
                    Supply.Role.valueOf(c.getString("Role")), c.getLong("Target"));
            restore(s, c);

            boolean old = s.good.startsWith("item:") && !c.contains("List");
            if (old && !s.good.equals(Cargo.ALL)) {
                s = new Supply.Shelf(s.place, Cargo.ALL, s.owner, s.role, s.target);
            }
            ShelfRec shelf = new ShelfRec(s);
            if (old && !c.getString("Good").equals(Cargo.ALL)) {
                shelf.list.add(new Want(Stock.icon(c.getString("Good")), c.getLong("Target")));
            }

            for (Tag q : c.getList("List", Tag.TAG_COMPOUND)) {
                ItemStack.parse(registries,
                        ((CompoundTag) q).getCompound("Item")).ifPresent(i ->
                            shelf.list.add(new Want(i, ((CompoundTag) q).getLong("Target"))));
            }
            shelf.ownerName = c.getString("OwnerName");
            shelf.dimension = c.getString("Dimension");
            shelf.fuel = c.getBoolean("Fuel");
            if (c.contains("Dock")) {
                shelf.dock = BlockPos.of(c.getLong("Dock"));
                shelf.dockSet = c.getBoolean("DockSet");
            }
            for (long b : c.getLongArray("Blocks")) shelf.blocks.add(BlockPos.of(b));
            for (long b : c.getLongArray("Valves")) shelf.valves.add(BlockPos.of(b));
            data.shelves.add(shelf);
            for (Tag q : c.getList("Goods", Tag.TAG_COMPOUND)) {
                CompoundTag k = (CompoundTag) q;
                var g = new Supply.Shelf(s.place, k.getString("Good"), s.owner, s.role, k.getLong("Target"));
                restore(g, k);
                data.shelves.add(new ShelfRec(g, shelf));
            }
        }
        CompoundTag tm = tag.getCompound("Times");
        for (String k : tm.getAllKeys()) {
            ListTag listTag = tm.getList(k, Tag.TAG_DOUBLE);
            double[] x = new double[listTag.size()];
            for (int i = 0; i < x.length; i++) x[i] = listTag.getDouble(i);
            if (x.length > 0) data.times.put(k, x);
        }
        return data;
    }
}
