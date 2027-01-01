package com.roma.kreiatdispatch.client;

import com.lycoris.loconautics.content.controls.panel.PanelBlockEntity;
import com.lycoris.loconautics.content.controls.panel.PanelPartType;
import com.lycoris.loconautics.content.quadrant.QuadrantSlot;
import com.roma.kreiatdispatch.FlapEntity;
import com.roma.kreiatdispatch.Hat;
import com.roma.kreiatdispatch.KreiatDispatch;
import com.roma.kreiatdispatch.Machinist;
import com.roma.kreiatdispatch.Plate;
import com.roma.kreiatdispatch.Plough;
import com.roma.kreiatdispatch.PloughEntity;
import com.roma.kreiatdispatch.Signal;
import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllItems;
import com.simibubi.create.content.contraptions.actors.psi.PortableStorageInterfaceBlockEntity;
import com.simibubi.create.content.contraptions.actors.seat.SeatEntity;
import com.simibubi.create.content.fluids.tank.FluidTankBlockEntity;
import com.simibubi.create.foundation.ponder.CreateSceneBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.createmod.catnip.math.Pointing;
import net.createmod.ponder.api.PonderPalette;
import net.createmod.ponder.api.element.ElementLink;
import net.createmod.ponder.api.element.EntityElement;
import net.createmod.ponder.api.element.InputElementBuilder;
import net.createmod.ponder.api.element.WorldSectionElement;
import net.createmod.ponder.api.registration.PonderPlugin;
import net.createmod.ponder.api.registration.PonderSceneRegistrationHelper;
import net.createmod.ponder.api.registration.PonderTagRegistrationHelper;
import net.createmod.ponder.api.scene.SceneBuilder;
import net.createmod.ponder.api.scene.SceneBuildingUtil;
import net.createmod.ponder.api.scene.Selection;
import net.createmod.ponder.foundation.PonderScene;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;

public final class Scenes implements PonderPlugin {
    static final ResourceLocation TAG = KreiatDispatch.id("dispatch");

    @Override
    public String getModId() {
        return KreiatDispatch.ID;
    }

    @Override
    public void registerScenes(PonderSceneRegistrationHelper<ResourceLocation> h) {
        h.forComponents(KreiatDispatch.id("railway_ticker"), KreiatDispatch.id("dispatcher_desk"))
                .addStoryBoard("dispatcher", Scenes::dispatcher, TAG)
                .addStoryBoard("driver", Scenes::driver, TAG)
                .addStoryBoard("task", Scenes::task, TAG)
                .addStoryBoard("depot", Scenes::crew, TAG)
                .addStoryBoard("depot", Scenes::shift, TAG)
                .addStoryBoard("task", Scenes::route, TAG)
                .addStoryBoard("task", Scenes::fleet, TAG)
                .addStoryBoard("depot", Scenes::depot, TAG);

        for (var i : BuiltInRegistries.ITEM) {
            if (Hat.is(i)) {
                h.forComponents(BuiltInRegistries.ITEM.getKey(i)).addStoryBoard("driver", Scenes::driver);
            }
        }
        h.forComponents(KreiatDispatch.id("railway_pointer"))
                .addStoryBoard("load", Scenes::load, TAG)
                .addStoryBoard("unload", Scenes::unload, TAG)
                .addStoryBoard("settings", Scenes::settings, TAG)
                .addStoryBoard("store", Scenes::store, TAG)
                .addStoryBoard("fluids", Scenes::fluids, TAG)
                .addStoryBoard("refuel", Scenes::refuel, TAG)
                .addStoryBoard("contact", Scenes::contact, TAG);
        h.forComponents(KreiatDispatch.id("station_board")).addStoryBoard("board", Scenes::board, TAG);
        h.forComponents(KreiatDispatch.id("station_sign"), KreiatDispatch.id("station_clock")).addStoryBoard("signs",
                Scenes::signs, TAG);
        h.forComponents(KreiatDispatch.id("main_signal"), KreiatDispatch.id("junction_signal"),
                KreiatDispatch.id("shunting_signal"), KreiatDispatch.id("obstacle_signal")).addStoryBoard("signals",
                Scenes::signals, TAG);
        h.forComponents(KreiatDispatch.id("track_cleaner"))
                .addStoryBoard("cleaner", Scenes::cleaner, TAG)
                .addStoryBoard("sweep", Scenes::sweep, TAG);
    }

    @Override
    public void registerTags(PonderTagRegistrationHelper<ResourceLocation> h) {
        h.registerTag(TAG)
                .addToIndex()
                .item(KreiatDispatch.things().get(0), true, false)
                .title("Train Logistics")
                .description("Everything that helps the dispatcher run physics trains")
                .register();
        var all = h.addToTag(TAG);
        for (var i : KreiatDispatch.things()) all.add(BuiltInRegistries.ITEM.getKey(i));
    }

    private static final int READ = 80;

    private final CreateSceneBuilder s;
    private final SceneBuildingUtil u;

    private Scenes(SceneBuilder scene, SceneBuildingUtil util) {
        s = new CreateSceneBuilder(scene);
        this.u = util;
    }

    public Scenes() {
        s = null;
        u = null;
    }

    private static Scenes open(SceneBuilder scene, SceneBuildingUtil util, String id, String title, int x, int z,
            int size, float scale) {
        Scenes scenes = new Scenes(scene, util);
        scenes.s.title(id, title);
        scenes.s.configureBasePlate(x, z, size);
        scenes.s.scaleSceneView(scale);
        scenes.s.showBasePlate();
        scenes.s.idle(10);
        return scenes;
    }

    private void say(String text, Vec3 at) {
        say(text, at, READ);
    }

    private void say(String text, Vec3 at, int ticks) {
        s.overlay().showText(ticks).text(text).pointAt(at).attachKeyFrame();
        s.idle(ticks + 10);
    }

    private void with(String text, Vec3 at) {
        s.overlay().showText(READ).text(text).pointAt(at).attachKeyFrame();
    }

    private InputElementBuilder click(Vec3 at, Pointing from, ItemStack item) {
        var i = s.overlay().showControls(at, from, 50).rightClick();
        return item.isEmpty() ? i : i.withItem(item);
    }

    private final Demo menu = new Demo();

    private void act(Consumer<Demo> c) {
        s.addInstruction((PonderScene ponderScene) -> menu.with(() -> c.accept(menu)));
    }

    private void menu(Supplier<Screen> first) {
        s.addInstruction((PonderScene ponderScene) -> {
            menu.start();
            ponderScene.addElement(menu);
            menu.with(() -> menu.open(first.get()));
        });
        s.idle(12);
    }

    private void tell(String text) {
        var t = s.getScene().registerText(text);
        s.addKeyframe();
        act(d -> d.say(t));
        s.idle(34);
    }

    private void press(String id) {
        press(() -> id, null);
    }

    private void press(String id, Consumer<Demo> what) {
        press(() -> id, what);
    }

    private void pick(Supplier<String> word) {
        press(() -> "=" + word.get(), null);
    }

    private void press(Supplier<String> id, Consumer<Demo> what) {
        act(d -> d.go(id.get()));
        s.idle(19);
        act(d -> d.push(id.get(), what));
        s.idle(14);
    }

    private void done() {
        act(Demo::close);
        s.idle(14);
    }

    private void box(PonderPalette ponderPalette, Selection what, int ticks) {
        s.overlay().showOutline(ponderPalette, what, what, ticks);
    }

    private void show(int x, int y, int z, int a, int b, int c, Direction from) {
        s.world().showSection(u.select().fromTo(x, y, z, a, b, c), from);
    }

    private BlockPos at(int x, int y, int z) {
        return u.grid().at(x, y, z);
    }

    private Vec3 top(int x, int y, int z) {
        return u.vector().topOf(x, y, z);
    }

    private Vec3 side(int x, int y, int z, Direction d) {
        return u.vector().blockSurface(at(x, y, z), d);
    }

    private static ItemStack pointer() {
        return new ItemStack(KreiatDispatch.POINTER.get());
    }

    private static ItemStack wrench() {
        return AllItems.WRENCH.asStack();
    }

    private ElementLink<EntityElement> seated(Vec3 at, float yaw, Function<Level, ? extends Entity> who) {
        return s.world().createEntity(l -> {
            Entity entity = who.apply(l);
            entity.setYRot(yaw);
            entity.yRotO = yaw;
            entity.setYHeadRot(yaw);
            entity.setYBodyRot(yaw);
            if (entity instanceof LivingEntity b) {
                b.yBodyRotO = yaw;
                b.yHeadRotO = yaw;
            }
            SeatEntity seat = new SeatEntity(l);
            seat.setPos(at.x, at.y, at.z);
            entity.startRiding(seat, true);
            seat.positionRider(entity);
            entity.xo = entity.getX();
            entity.yo = entity.getY();
            entity.zo = entity.getZ();
            return entity;
        });
    }

    private static Entity crew(Level level, int outfit) {
        var m = KreiatDispatch.MACHINIST.get().create(level);
        m.outfit(outfit);
        if (outfit == Machinist.MACHINIST) m.setItemSlot(EquipmentSlot.HEAD, hat());
        return m;
    }

    private static ItemStack hat() {
        return new ItemStack(KreiatDispatch.HAT.get());
    }

    private static final class Rake {
        final List<ElementLink<WorldSectionElement>> parts = new ArrayList<>();
        final List<BlockPos> wheels = new ArrayList<>(), engines = new ArrayList<>();
        final List<ElementLink<EntityElement>> crew = new ArrayList<>();
        Vec3 off = Vec3.ZERO;
    }

    private Rake car(int x, int z, double far) {
        Rake rake = new Rake();
        var t = s.world().showIndependentSection(u.select()
                .position(x - 1, 2, z)
                .add(u.select().position(x + 6, 2, z))
                .add(u.select().fromTo(x, 2, z - 1, x + 5, 4, z + 1)), Direction.DOWN);
        rake.off = new Vec3(far, 0, 0);
        if (far != 0) s.world().moveSection(t, rake.off, 0);
        rake.parts.add(t);
        rake.wheels.add(at(x + 1, 2, z));
        rake.wheels.add(at(x + 4, 2, z));
        return rake;
    }

    private Rake loco(int x, int z, double far) {
        Rake rake = car(x, z, far);
        rake.engines.add(at(x + 3, 3, z));
        rake.engines.add(at(x + 4, 3, z));
        return rake;
    }

    private static Vec3 cab(int x, int z) {
        return new Vec3(x + 1.5, 3, z + .5);
    }

    private void board(Rake rake, int x, int z) {
        rake.crew.add(seated(cab(x, z).add(rake.off), 90, l -> crew(l, Machinist.MACHINIST)));
    }

    private Rake train(int z, double far) {
        Rake rake = loco(3, z, far);
        join(rake, car(11, z, far));
        s.idle(12);
        board(rake, 3, z);
        fire(rake, true);
        return rake;
    }

    private static void join(Rake rake, Rake b) {
        rake.parts.addAll(b.parts);
        rake.wheels.addAll(b.wheels);
        rake.engines.addAll(b.engines);
        rake.crew.addAll(b.crew);
    }

    private void fire(Rake rake, boolean on) {
        for (BlockPos pos : rake.engines) {
            var both = u.select().position(pos.north()).add(u.select().position(pos.south()));
            s.world().modifyBlocks(both, b -> b.setValue(BlockStateProperties.LIT, on), false);
            s.world().setKineticSpeed(u.select().fromTo(pos.north(), pos.south()), on ? 64 : 0);
        }
    }

    private void roll(Rake rake, double by, int ticks) {
        for (var p : rake.parts) s.world().moveSection(p, u.vector().of(by, 0, 0), ticks);
        for (BlockPos pos : rake.wheels) s.world().animateBogey(pos, (float) -by, ticks);
        rake.off = rake.off.add(by, 0, 0);
        if (rake.crew.isEmpty()) {
            s.idle(ticks);
            return;
        }
        for (int i = 0; i < ticks; i++) {
            for (var c : rake.crew) {
                s.world().modifyEntity(c, e -> e.setPos(e.getX() + by / ticks, e.getY(), e.getZ()));
            }
            s.idle(1);
        }
    }

    private void arrive(Rake rake) {
        double far = rake.off.x;
        roll(rake, -far * .7, 40);
        roll(rake, -far * .2, 20);
        roll(rake, -far * .1, 20);
        s.idle(10);
    }

    private void leave(Rake rake) {
        roll(rake, -.6, 20);
        roll(rake, -2.4, 25);
        for (var p : rake.parts) s.world().hideIndependentSection(p, Direction.WEST);
        for (var c : rake.crew) s.world().modifyEntity(c, Entity::discard);
        rake.crew.clear();
        roll(rake, -3, 15);
        s.idle(5);
    }

    private void pour(BlockPos from, int steps, int each, BlockPos... pos) {
        for (int i = 0; i < steps; i++) {
            s.world().modifyBlockEntity(from, FluidTankBlockEntity.class,
                    b -> b.getTankInventory().drain(each, IFluidHandler.FluidAction.EXECUTE));
            for (BlockPos p : pos) {
                s.world().modifyBlockEntity(p, FluidTankBlockEntity.class,
                        b -> b.getTankInventory().fill(new FluidStack(Fluids.LAVA, each / pos.length),
                            IFluidHandler.FluidAction.EXECUTE));
            }
            s.idle(10);
        }
    }

    private void goods(int z, boolean on, int ticks, ItemStack what) {
        if (on) s.overlay().showControls(top(12, 4, z), Pointing.DOWN, ticks).withItem(what);
    }

    private void hatch(boolean on, BlockPos... all) {
        for (BlockPos pos : all) {
            s.world().modifyBlockEntityNBT(u.select().position(pos), PortableStorageInterfaceBlockEntity.class, n -> {
                n.putFloat("Distance", 1);
                n.putFloat("Timer", on ? 9999 : 5);
            });
        }
    }

    static void dispatcher(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "dispatcher", "Hiring a dispatcher", 0, 0, 7, 1);
        scenes.show(4, 1, 3, 4, 1, 3, Direction.DOWN);
        scenes.s.idle(15);
        scenes.say("The railway ticker is the dispatcher's workplace", scenes.side(4, 1, 3, Direction.NORTH));
        scenes.show(2, 1, 3, 2, 1, 3, Direction.DOWN);
        scenes.s.idle(15);
        Vec3 seat = new Vec3(2.5, 1, 3.5);
        var who = scenes.seated(seat, 180, EntityType.VILLAGER::create);
        scenes.say("Put a seat next to it and sit a villager or an animal down", scenes.top(2, 1, 3));
        scenes.with("Click them with an empty hand, and you have a dispatcher", scenes.top(2, 2, 3));
        scenes.click(scenes.top(2, 2, 3), Pointing.DOWN, ItemStack.EMPTY);
        scenes.s.idle(30);
        scenes.s.world().modifyEntity(who, Entity::discard);
        scenes.seated(seat, 180, l -> crew(l, 1));
        scenes.s.effects().indicateSuccess(scenes.at(4, 1, 3));
        scenes.s.idle(70);
        scenes.with("Right-click the ticker or the dispatcher to open the menu", scenes.top(4, 1, 3));
        scenes.click(scenes.top(4, 1, 3), Pointing.DOWN, ItemStack.EMPTY);
        scenes.s.idle(100);
        scenes.with("Sneak and click to dismiss the dispatcher", scenes.top(2, 2, 3));
        scenes.click(scenes.top(2, 2, 3), Pointing.DOWN, ItemStack.EMPTY).whileSneaking();
        scenes.s.idle(100);
        for (int x = 1; x <= 3; x++) {
            scenes.show(x, 1, 5, x, 1, 5, Direction.DOWN);
            scenes.s.idle(5);
        }
        scenes.s.idle(10);
        scenes.say("A desk opens the same menu and works without a dispatcher. Desks side by side become one",
                scenes.top(2, 1, 5));
        scenes.s.markAsFinished();
    }

    static void driver(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "driver", "Who drives the train", 1, 0, 9, .85f);
        scenes.show(0, 1, 5, 10, 1, 5, Direction.DOWN);
        scenes.s.idle(10);
        Rake rake = scenes.loco(3, 5, 0);
        scenes.s.idle(20);
        Vec3 head = new Vec3(4.5, 5.2, 5.5);
        var who = scenes.seated(cab(3, 5), 90, EntityType.VILLAGER::create);
        scenes.s.idle(10);
        scenes.say("Sit a villager or an animal down on any seat of the locomotive. For now it is just a passenger",
                head, 90);
        scenes.with("Click it with a driver's hat, and it becomes the driver", head);
        scenes.click(head, Pointing.DOWN, hat());
        scenes.s.idle(30);
        scenes.s.world().modifyEntity(who, Entity::discard);
        scenes.board(rake, 3, 5);
        Vec3 cap = new Vec3(4.5, 4.75, 5.5);
        scenes.s.effects().indicateSuccess(scenes.at(4, 3, 5));
        scenes.s.idle(70);
        scenes.say("Now the dispatcher runs this train. In the menu it gets the tick \"Run by the dispatcher\"", cap,
                90);
        scenes.say("A ticked train without a driver goes nowhere, and the Problems tab says so", cap, 90);
        scenes.with("Sneak and click the driver to take the hat back", cap);
        scenes.click(cap, Pointing.DOWN, ItemStack.EMPTY).whileSneaking();
        scenes.s.idle(95);
        scenes.show(7, 1, 1, 7, 2, 2, Direction.SOUTH);
        scenes.s.idle(15);
        BlockPos panel = scenes.at(7, 2, 1);
        Vec3 face = scenes.side(7, 2, 1, Direction.NORTH);
        scenes.with("The driver can use the buttons, switches and levers of the locomotive", face);
        QuadrantSlot[] slots = {QuadrantSlot.TOP_LEFT, QuadrantSlot.TOP_RIGHT, QuadrantSlot.BOTTOM_LEFT,
                QuadrantSlot.BOTTOM_RIGHT};
        PanelPartType[] parts = {PanelPartType.SWITCH, PanelPartType.BUTTON, PanelPartType.LEVER, PanelPartType.SWITCH};
        for (int i = 0; i < 4; i++) {
            int k = i;
            scenes.s.idle(8);
            scenes.s.world().modifyBlockEntity(panel, PanelBlockEntity.class,
                    e -> e.putPart(slots[k], parts[k].read(new CompoundTag())));
        }
        scenes.s.idle(READ - 20);
        scenes.say("Just label them: \"engine\", \"light\", \"horn\", \"cleaner\"", face, 90);
        scenes.fire(rake, true);
        scenes.say("He starts the engine, turns on the lights at night and honks at animals. Brakes and couplers are left alone",
                face, 110);
        scenes.leave(rake);
        scenes.s.markAsFinished();
    }

    static void task(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "task", "Giving trains work", 4, 0, 13, .62f);
        Rake rake = scenes.yard(7);
        scenes.arrive(rake);
        scenes.say("Where goods run short, the dispatcher sends a train without being asked", scenes.top(13, 4, 7), 90);
        scenes.say("You can order a trip yourself: open the dispatcher's menu", scenes.top(6, 4, 7), 70);
        scenes.menu(MapScreen::new);
        scenes.tell("Press \"New task\"");
        scenes.press("task");
        scenes.tell("\"Carry cargo\": choose what to carry");
        scenes.press("good");
        scenes.pick(Demo::iron);
        scenes.tell("Where from and where to is filled in at once, but you can change it");
        scenes.press("to");
        scenes.pick(Demo::plant);
        scenes.tell("The locomotive and the wagons are chosen by the dispatcher. They are shown at the bottom");
        scenes.s.idle(45);
        scenes.tell("Press \"Send\"");
        scenes.press("go", d -> d.sent(false, Demo.mine(), Demo.plant()));
        scenes.tell("The Trains tab shows where the train is going and what it will do there");
        scenes.s.idle(50);
        scenes.done();
        scenes.leave(rake);
        scenes.s.markAsFinished();
    }

    private Rake yard(double far) {
        for (int z = 3; z <= 7; z += 4) show(2, 1, z, 18, 1, z, Direction.DOWN);
        show(15, 1, 5, 15, 1, 5, Direction.DOWN);
        s.idle(10);
        return train(7, far);
    }

    private Rake sidings() {
        for (int z = 3; z <= 11; z += 4) show(3, 1, z, 17, 1, z, Direction.DOWN);
        show(15, 1, 5, 15, 1, 5, Direction.DOWN);
        s.idle(15);
        Rake rake = car(11, 7, 0);
        s.idle(15);
        return rake;
    }

    private void fetch(Rake wagon) {
        Rake rake = loco(3, 7, -5);
        s.idle(12);
        board(rake, 3, 7);
        fire(rake, true);
        arrive(rake);
        join(rake, wagon);
        s.idle(10);
        leave(rake);
    }

    static void crew(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "crew", "Putting a train together", 4, 0, 13, .58f);
        Rake wagon = scenes.sidings();
        scenes.say("You can choose the locomotive and the wagons yourself", scenes.top(13, 4, 7), 70);
        scenes.menu(() -> new TaskScreen(null, null).with(Demo.IRON));
        scenes.tell("In a new task press \"Change\"");
        scenes.press("change");
        scenes.tell("Locomotives are on the left");
        scenes.press("car" + Demo.SHUNTER, d -> ((WhoScreen) d.screen()).loco(Demo.SHUNTER));
        scenes.tell("Wagons are on the right, station by station. Tick the ones you need");
        scenes.press("car" + Demo.ORE2, d -> ((WhoScreen) d.screen()).cars(Demo.ORE2));
        scenes.press("car" + Demo.BOX, d -> ((WhoScreen) d.screen()).cars(Demo.BOX));
        scenes.tell("The finished train is at the bottom. Press \"Done\"");
        scenes.s.idle(20);
        scenes.press("done");
        scenes.tell("Press \"Send\"");
        scenes.press("go", d -> {});
        scenes.done();
        scenes.with("The locomotive fetches the wagons by itself, wherever they are", scenes.top(13, 4, 7));
        scenes.fetch(wagon);
        scenes.s.markAsFinished();
    }

    static void shift(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "shift", "Moving wagons", 4, 0, 13, .58f);
        Rake wagon = scenes.sidings();
        scenes.say("Wagons can be moved to another station without any cargo", scenes.top(13, 4, 7), 70);
        scenes.menu(() -> new TaskScreen(null, null));
        scenes.tell("In a new task open \"Move wagons\"");
        scenes.press("tab1");
        scenes.tell("Tick the wagons. A tick in the heading takes them all");
        scenes.press("cars");
        scenes.press("head" + Demo.ORE, d -> ((WhoScreen) d.screen()).cars(Demo.ORE, Demo.ORE2));
        scenes.press("done");
        scenes.tell("Choose the station where they should stand");
        scenes.press("place");
        scenes.pick(Demo::plant);
        scenes.tell("Press \"Send\"");
        scenes.press("go", d -> {});
        scenes.done();
        scenes.fetch(wagon);
        scenes.s.markAsFinished();
    }

    static void route(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "route", "Own route", 4, 0, 13, .62f);
        Rake rake = scenes.yard(7);
        scenes.arrive(rake);
        scenes.menu(() -> new TaskScreen(null, null));
        scenes.tell("In a new task open \"Own route\"");
        scenes.press("tab2");
        scenes.tell("Choose what to do at the stop: load, unload, leave wagons or just stop");
        scenes.press("what0");
        scenes.pick(Demo::iron);
        scenes.tell("Add as many stops as you need");
        scenes.press("add");
        scenes.press("where2");
        scenes.pick(Demo::depot);
        scenes.tell("Once or again and again, every few minutes");
        scenes.press("often");
        scenes.press("item3");
        scenes.tell("Press \"Send\"");
        scenes.press("go", d -> d.sent(false, Demo.mine(), Demo.plant(), Demo.depot()));
        scenes.tell("The Trains tab shows every stop. Click a train to change or cancel its trip");
        scenes.s.idle(50);
        scenes.done();
        scenes.leave(rake);
        scenes.s.markAsFinished();
    }

    static void fleet(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "fleet", "Setting up locomotives and wagons", 4, 0, 13, .62f);
        scenes.yard(0);
        scenes.s.idle(15);
        scenes.menu(FleetScreen::new);
        scenes.tell("The Wagons tab lists every locomotive and wagon. Click one");
        scenes.press("car" + Demo.SHUNTER, d -> ((FleetScreen) d.screen()).pick(Demo.SHUNTER));
        scenes.tell("\"Run by the dispatcher\": with this tick it gets work. It also needs a driver");
        scenes.press("use", d -> ((FleetScreen) d.screen()).set("use", "1"));
        scenes.tell("The subtype says what work suits it. A shunter sorts wagons and builds trains");
        scenes.press("load");
        scenes.pick(() -> Component.translatable("kreiat_dispatch.fleet.load.shunt").getString());
        scenes.tell("Choose the station where the shunter works");
        scenes.press("base");
        scenes.pick(Demo::depot);
        scenes.tell("A wagon can be kept for one kind of cargo");
        scenes.press("car" + Demo.BOX, d -> ((FleetScreen) d.screen()).pick(Demo.BOX));
        scenes.press("load");
        scenes.pick(() -> Component.translatable("kreiat_dispatch.fleet.load.ore").getString());
        scenes.s.idle(40);
        scenes.done();
        scenes.s.markAsFinished();
    }

    static void depot(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "depot", "Depot, tractor and shunter", 4, 0, 13, .58f);
        for (int z = 3; z <= 11; z += 4) scenes.show(3, 1, z, 17, 1, z, Direction.DOWN);
        scenes.show(15, 1, 5, 15, 1, 5, Direction.DOWN);
        scenes.s.idle(20);
        scenes.box(PonderPalette.GREEN, util.select().position(15, 1, 5), 90);
        scenes.say("Menu, Stations tab: press \"Make a depot\"", scenes.top(15, 1, 5));
        Rake wagon = scenes.car(11, 7, 0), idle = scenes.loco(6, 11, 8);
        scenes.s.idle(12);
        scenes.board(idle, 6, 11);
        scenes.fire(idle, true);
        scenes.arrive(idle);
        scenes.fire(idle, false);
        scenes.say("Wagons and locomotives without work go there to wait", scenes.side(13, 2, 6, Direction.NORTH));

        Rake shunter = scenes.loco(3, 7, -5);
        scenes.s.idle(12);
        scenes.board(shunter, 3, 7);
        scenes.fire(shunter, true);
        scenes.arrive(shunter);
        scenes.say("A shunter sorts wagons and builds trains. Set its subtype to \"shunter\" and choose a station in \"Based at\"",
                scenes.top(6, 4, 7), 120);
        join(shunter, wagon);
        scenes.roll(shunter, -1.5, 30);
        scenes.box(PonderPalette.GREEN, util.select().position(15, 1, 5), 90);
        scenes.say("It works only on the tracks of that station", scenes.top(15, 1, 5));
        scenes.leave(shunter);
        Rake tractor = scenes.car(11, 3, 0);
        for (int x = 12; x <= 15; x++) tractor.engines.add(scenes.at(x, 3, 3));
        scenes.s.idle(20);
        scenes.say("A wagon with its own engine is a tractor. It waits in the depot", scenes.top(13, 3, 3));
        Rake heavy = scenes.loco(3, 3, -5);
        scenes.s.idle(12);
        scenes.board(heavy, 3, 3);
        scenes.fire(heavy, true);
        scenes.arrive(heavy);
        scenes.fire(tractor, true);
        scenes.say("When a train is too heavy, a tractor is brought and coupled right behind the locomotive",
                scenes.top(13, 3, 3), 100);
        join(heavy, tractor);
        scenes.leave(heavy);
        scenes.s.markAsFinished();
    }

    private static Scenes yard(SceneBuilder scene, SceneBuildingUtil util, String id, String title) {
        Scenes scenes = open(scene, util, id, title, 4, 0, 13, .62f);
        scenes.show(2, 1, 6, 18, 1, 6, Direction.DOWN);
        scenes.s.idle(5);
        return scenes;
    }

    static void load(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = yard(scene, util, "load", "Pointing out a loading place");
        scenes.show(8, 1, 3, 8, 1, 3, Direction.DOWN);
        scenes.s.idle(5);
        scenes.show(13, 1, 2, 15, 6, 4, Direction.DOWN);
        scenes.s.idle(20);
        scenes.with("Hold the pointer and press [Alt] to choose: loading, unloading, refuelling or a plain wrench",
                scenes.top(14, 6, 3));
        scenes.s.overlay().showControls(scenes.top(14, 6, 3), Pointing.DOWN, 60).withItem(pointer());
        scenes.s.idle(100);
        Vec3 dock = scenes.side(13, 3, 3, Direction.WEST), store = scenes.side(13, 5, 3, Direction.WEST);
        scenes.with("Loading: first click the loader by the tracks", dock);
        scenes.click(scenes.side(13, 3, 3, Direction.WEST), Pointing.UP, pointer());
        scenes.box(PonderPalette.WHITE, util.select().position(13, 3, 3), 190);
        scenes.s.idle(95);
        scenes.with("Then the storage the goods are taken from", store);
        scenes.click(scenes.top(14, 6, 3), Pointing.DOWN, pointer());
        scenes.box(PonderPalette.GREEN, util.select().fromTo(13, 4, 2, 15, 6, 4), 90);
        scenes.s.idle(95);
        scenes.box(PonderPalette.BLUE, util.select().position(8, 1, 3), 80);
        scenes.say("The point belongs to the nearest station by itself", scenes.top(8, 1, 3));
        Rake rake = scenes.train(6, 7);
        scenes.arrive(rake);
        scenes.hatch(true, scenes.at(13, 3, 3), scenes.at(13, 3, 5));
        scenes.s.idle(15);
        scenes.say("A train stops so that the wagon's hatch meets the loader", new Vec3(13.5, 3.5, 4.5));
        scenes.goods(6, true, 80, new ItemStack(Items.RAW_IRON));
        scenes.say("The hopper of the point opens only while a train is loading",
                scenes.side(13, 3, 2, Direction.WEST));
        scenes.goods(6, false, 0, null);
        scenes.hatch(false, scenes.at(13, 3, 3), scenes.at(13, 3, 5));
        scenes.s.idle(20);
        scenes.leave(rake);
        scenes.s.markAsFinished();
    }

    static void unload(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = yard(scene, util, "unload", "Pointing out an unloading place");
        scenes.show(8, 1, 3, 8, 1, 3, Direction.DOWN);
        scenes.s.idle(5);
        scenes.show(13, 1, 1, 16, 3, 3, Direction.DOWN);
        scenes.s.idle(20);
        Vec3 dock = scenes.side(13, 3, 3, Direction.WEST), store = scenes.side(14, 1, 1, Direction.NORTH),
                left = scenes.top(15, 3, 2);
        scenes.with("Unloading works the same way: first the unloader", dock);
        scenes.click(scenes.top(13, 3, 3), Pointing.DOWN, pointer());
        scenes.box(PonderPalette.WHITE, util.select().position(13, 3, 3), 190);
        scenes.s.idle(95);
        scenes.with("Then the storage the goods should end up in", store);
        scenes.click(left, Pointing.DOWN, pointer());
        scenes.box(PonderPalette.GREEN, util.select().fromTo(14, 1, 1, 16, 3, 3), 90);
        scenes.s.idle(95);
        Rake rake = scenes.train(6, 7);
        scenes.arrive(rake);
        scenes.hatch(true, scenes.at(13, 3, 3), scenes.at(13, 3, 5));
        scenes.s.idle(15);
        scenes.goods(6, true, 80, new ItemStack(Items.RAW_IRON));
        scenes.say("Now trains bring here whatever this place is short of", store);
        scenes.goods(6, false, 0, null);
        scenes.hatch(false, scenes.at(13, 3, 3), scenes.at(13, 3, 5));
        scenes.s.idle(20);
        scenes.leave(rake);
        scenes.with("Sneak and click with the pointer to remove a point", store);
        scenes.click(left, Pointing.DOWN, pointer()).whileSneaking();
        scenes.s.idle(95);
        scenes.s.markAsFinished();
    }

    static void settings(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "settings", "Setting up a point", 0, 0, 7, 1);
        scenes.show(4, 1, 2, 6, 3, 4, Direction.DOWN);
        scenes.s.idle(15);
        Vec3 face = scenes.top(5, 3, 3), low = scenes.top(1, 3, 3);
        scenes.with("Click a finished point with the pointer to open its settings", face);
        scenes.click(face, Pointing.DOWN, pointer());
        scenes.s.idle(95);
        scenes.with("Loading: put items or Create filters into the slots. Only these will be taken", face);
        scenes.s.overlay().showControls(face, Pointing.DOWN, 60).withItem(new ItemStack(Items.RAW_IRON));
        scenes.s.idle(95);
        scenes.say("Leave the slots empty, and everything may be taken", face);
        scenes.show(0, 1, 2, 2, 3, 4, Direction.DOWN);
        scenes.s.idle(15);
        scenes.with("Unloading: put in what is needed here and scroll to set how much to keep", low);
        scenes.s.overlay().showControls(low, Pointing.DOWN, 60).scroll().withItem(new ItemStack(Items.COAL));
        scenes.s.idle(95);
        scenes.say("Once there is less than that, a train is on its way", low);
        scenes.with("A click with an empty hand clears a slot", low);
        scenes.s.overlay().showControls(low, Pointing.DOWN, 60).leftClick();
        scenes.s.idle(95);
        scenes.s.markAsFinished();
    }

    static void store(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = yard(scene, util, "store", "Storage far from the tracks");
        scenes.show(5, 1, 1, 7, 3, 3, Direction.DOWN);
        scenes.s.idle(5);
        scenes.show(8, 1, 2, 12, 3, 3, Direction.DOWN);
        scenes.s.idle(5);
        scenes.show(13, 1, 3, 13, 3, 3, Direction.DOWN);
        var belt = util.select().fromTo(8, 2, 2, 12, 2, 3);
        scenes.s.world().setKineticSpeed(belt, 0);
        scenes.s.idle(20);
        scenes.say("The storage does not have to stand by the tracks: goods may travel by belt", scenes.top(10, 2, 3),
                90);
        Vec3 dock = scenes.top(13, 3, 3);
        scenes.with("Click the loader by the tracks first", dock);
        scenes.click(dock, Pointing.DOWN, pointer());
        scenes.box(PonderPalette.WHITE, util.select().position(13, 3, 3), 280);
        scenes.s.idle(95);
        scenes.with("Then the storage", scenes.top(6, 3, 2));
        scenes.click(scenes.top(6, 3, 2), Pointing.DOWN, pointer());
        scenes.box(PonderPalette.GREEN, util.select().fromTo(5, 1, 1, 7, 3, 3), 190);
        scenes.s.idle(95);
        scenes.with("Then the funnel that lets goods out", scenes.top(8, 3, 3));
        scenes.click(scenes.top(8, 3, 3), Pointing.DOWN, pointer());
        scenes.box(PonderPalette.RED, util.select().position(8, 3, 3), 90);
        scenes.s.idle(95);
        Rake rake = scenes.train(6, 7);
        scenes.arrive(rake);
        scenes.hatch(true, scenes.at(13, 3, 3), scenes.at(13, 3, 5));
        scenes.s.world().setKineticSpeed(belt, -32);
        scenes.goods(6, true, 90, new ItemStack(Items.IRON_INGOT));
        with3(scenes, "The funnel opens only while a train is loading, so nothing spills", scenes.top(8, 3, 3));
        scenes.s.idle(40);
        scenes.goods(6, false, 0, null);
        scenes.hatch(false, scenes.at(13, 3, 3), scenes.at(13, 3, 5));
        scenes.s.idle(20);
        scenes.leave(rake);
        scenes.say("Several storages can be clicked in a row. A stock ticker adds its whole network",
                scenes.top(7, 3, 3), 100);
        scenes.s.markAsFinished();
    }

    private static void with3(Scenes scenes, String text, Vec3 at) {
        scenes.with(text, at);
        for (int i = 0; i < 3; i++) {
            scenes.s.world().flapFunnel(scenes.at(8, 3, 3), true);
            scenes.s.world().createItemOnBelt(scenes.at(8, 2, 3), Direction.WEST, new ItemStack(Items.IRON_INGOT));
            scenes.s.idle(30);
        }
    }

    static void fluids(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = yard(scene, util, "fluids", "Loading liquids");
        scenes.show(13, 1, 1, 13, 3, 3, Direction.DOWN);
        scenes.s.idle(20);
        Vec3 dock = scenes.top(13, 3, 3), tank = scenes.side(13, 2, 1, Direction.WEST),
                left = scenes.side(13, 2, 1, Direction.EAST);
        scenes.with("Liquids: click the hose or the fluid interface by the tracks", dock);
        scenes.click(dock, Pointing.DOWN, pointer());
        scenes.box(PonderPalette.WHITE, util.select().position(13, 3, 3), 190);
        scenes.s.idle(95);
        scenes.with("Then the tank", tank);
        scenes.click(left, Pointing.RIGHT, pointer());
        scenes.box(PonderPalette.GREEN, util.select().fromTo(13, 1, 1, 13, 3, 1), 90);
        scenes.s.idle(95);
        scenes.with("Is the tank still empty? Hold a bucket of the liquid in your other hand", tank);
        scenes.click(left, Pointing.RIGHT, new ItemStack(Items.LAVA_BUCKET));
        scenes.s.idle(95);
        Rake rake = scenes.train(6, 7);
        scenes.arrive(rake);
        scenes.hatch(true, scenes.at(13, 3, 3), scenes.at(13, 3, 5));
        scenes.s.idle(15);
        scenes.with("The tank wagon stops with its hatch at the interface and takes the liquid",
                new Vec3(13.5, 3.5, 4.5));
        scenes.pour(scenes.at(13, 1, 1), 9, 2000, scenes.at(12, 3, 6), scenes.at(13, 3, 6), scenes.at(14, 3, 6),
                scenes.at(15, 3, 6));
        scenes.hatch(false, scenes.at(13, 3, 3), scenes.at(13, 3, 5));
        scenes.s.idle(20);
        scenes.leave(rake);
        scenes.s.markAsFinished();
    }

    static void refuel(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = yard(scene, util, "refuel", "Refuelling a train");
        scenes.show(8, 1, 1, 8, 3, 3, Direction.DOWN);
        scenes.s.idle(20);
        Vec3 dock = scenes.top(8, 3, 3), tank = scenes.side(8, 2, 1, Direction.WEST);
        scenes.with("Refuelling mode: click the hose or the fluid interface by the tracks", dock);
        scenes.click(dock, Pointing.DOWN, pointer());
        scenes.box(PonderPalette.WHITE, util.select().position(8, 3, 3), 190);
        scenes.s.idle(95);
        scenes.with("Then the tank of fuel", tank);
        scenes.click(scenes.side(8, 2, 1, Direction.EAST), Pointing.RIGHT, pointer());
        scenes.box(PonderPalette.GREEN, util.select().fromTo(8, 1, 1, 8, 3, 1), 90);
        scenes.s.idle(95);
        Rake rake = scenes.train(6, 7);
        scenes.with("A locomotive low on fuel comes here by itself, before any other work", tank);
        scenes.arrive(rake);
        scenes.hatch(true, scenes.at(8, 3, 3), scenes.at(8, 3, 5));
        scenes.fire(rake, false);
        scenes.s.idle(15);
        scenes.with("It stops with its own hatch at the interface and fills up", new Vec3(9.5, 3.5, 4.5));
        scenes.pour(scenes.at(8, 1, 1), 9, 1400, scenes.at(8, 3, 6));
        scenes.hatch(false, scenes.at(8, 3, 3), scenes.at(8, 3, 5));
        scenes.fire(rake, true);
        scenes.say("With a full tank it goes back to its trip", scenes.top(6, 4, 6), 60);
        scenes.leave(rake);
        scenes.s.markAsFinished();
    }

    static void contact(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = yard(scene, util, "contact", "Contact points and other mods' loaders");
        scenes.show(13, 1, 3, 13, 3, 3, Direction.DOWN);
        scenes.s.idle(5);
        Rake rake = scenes.train(6, 7);
        scenes.arrive(rake);
        Vec3 two = scenes.top(16, 3, 5), box = scenes.top(13, 3, 3);
        scenes.box(PonderPalette.BLUE, util.select().position(13, 3, 5), 90);
        scenes.box(PonderPalette.BLUE, util.select().position(16, 3, 5), 90);
        scenes.say("A wagon's hatches are found by themselves", two);
        scenes.with("To use a certain one, click it with the pointer: this is the contact point", two);
        scenes.click(two, Pointing.DOWN, pointer());
        scenes.box(PonderPalette.GREEN, util.select().position(16, 3, 5), 90);
        scenes.s.idle(100);
        scenes.roll(rake, -3, 40);
        scenes.hatch(true, scenes.at(16, 3, 5));
        scenes.s.idle(10);
        scenes.say("Now the wagon stops with this very spot at the loader. Click again to clear it", box, 90);
        scenes.hatch(false, scenes.at(16, 3, 5));
        scenes.s.idle(15);
        scenes.leave(rake);
        scenes.with("A loader from another mod? Click it once, and the dispatcher learns this block", box);
        scenes.click(box, Pointing.DOWN, pointer());
        scenes.box(PonderPalette.WHITE, util.select().position(13, 3, 3), 90);
        scenes.s.idle(100);
        scenes.s.markAsFinished();
    }

    static void board(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "board", "Using the station board", 0, 0, 9, .9f);
        scenes.show(6, 1, 2, 6, 1, 2, Direction.DOWN);
        scenes.s.idle(15);
        scenes.with("Click a desk with the board in hand: it is now linked to that dispatcher", scenes.top(6, 1, 2));
        scenes.click(scenes.top(6, 1, 2), Pointing.DOWN, new ItemStack(u(KreiatDispatch.id("station_board"))));
        scenes.s.idle(100);
        scenes.show(2, 1, 6, 5, 1, 6, Direction.DOWN);
        for (int x = 5; x >= 2; x--) {
            scenes.s.idle(4);
            scenes.show(x, 2, 6, x, 3, 6, Direction.DOWN);
        }
        scenes.s.idle(15);
        Vec3 mid = new Vec3(4, 3, 6.2);
        scenes.say("Boards side by side become one screen", mid);
        scenes.show(6, 2, 6, 6, 2, 7, Direction.WEST);
        scenes.s.idle(10);
        Selection all = util.select().fromTo(2, 2, 6, 6, 3, 7);
        scenes.s.world().setKineticSpeed(all, 16);
        scenes.s.effects().rotationSpeedIndicator(scenes.at(6, 2, 6));
        scenes.s.world().modifyBlockEntityNBT(util.select().fromTo(2, 2, 6, 5, 3, 6), FlapEntity.class,
                n -> n.put("Ink", FlapEntity.sample()));
        scenes.say("Bring rotation to any edge and the screen comes alive", scenes.top(6, 2, 6));
        scenes.with("Click the screen with a wrench to choose what it shows", mid);
        scenes.s.overlay().showControls(mid, Pointing.DOWN, 60).rightClick().withItem(wrench());
        scenes.s.idle(95);
        scenes.say("Trains, departures, stock, map, graph, or the next train at this track", mid, 90);
        scenes.say("Only trains and storages of the linked dispatcher are shown", mid);
        scenes.s.markAsFinished();
    }

    private static Item u(ResourceLocation id) {
        return BuiltInRegistries.ITEM.get(id);
    }

    static void signs(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "signs", "Station signs and clocks", 0, 0, 7, 1);
        scenes.show(0, 1, 5, 6, 1, 5, Direction.DOWN);
        scenes.show(6, 1, 3, 6, 1, 3, Direction.DOWN);
        scenes.s.idle(10);
        scenes.s.world().modifyBlockEntityNBT(util.select().fromTo(1, 2, 3, 2, 2, 3), Plate.Entity.class,
                n -> n.putString("Name", Component.translatable("kreiat_dispatch.ponder.demo.place").getString()));
        scenes.show(1, 1, 3, 2, 2, 3, Direction.DOWN);
        scenes.s.idle(15);
        Vec3 sign = new Vec3(2, 2.6, 3.4);
        scenes.say("The sign finds the name of the nearest station by itself", sign);
        scenes.say("Signs side by side become one long sign. On the ground they stand on posts", sign, 90);
        scenes.show(4, 1, 1, 4, 2, 1, Direction.DOWN);
        scenes.s.idle(15);
        scenes.say("The clock shows the time of day. It fits on the ground, on a wall or under a ceiling",
                scenes.top(4, 2, 1), 90);
        scenes.s.markAsFinished();
    }

    private void lamp(int x, int y, Signal.Aspect aspect) {
        s.world().modifyBlock(at(x, y, 3), t -> t.setValue(Signal.ASPECT, aspect), false);
    }

    static void signals(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "signals", "Reading the signals", 0, 0, 9, .9f);
        scenes.s.rotateCameraY(-35);
        scenes.show(0, 1, 5, 8, 1, 5, Direction.DOWN);
        scenes.s.idle(5);
        scenes.show(1, 1, 3, 1, 4, 3, Direction.DOWN);
        scenes.s.idle(15);
        Vec3 main = scenes.side(1, 4, 3, Direction.WEST);
        scenes.with("Signals stand beside the track with their lamps towards the train. A wrench turns them", main);
        scenes.s.overlay()
                .showControls(scenes.side(1, 2, 3, Direction.NORTH), Pointing.RIGHT, 50)
                .rightClick()
                .withItem(wrench());
        scenes.s.idle(100);
        scenes.lamp(1, 4, Signal.Aspect.GREEN);
        scenes.say("Green: the way is clear", main, 60);
        scenes.lamp(1, 4, Signal.Aspect.YELLOW);
        scenes.say("Yellow: only the nearest stretch is free", main, 60);
        scenes.lamp(1, 4, Signal.Aspect.RED);
        scenes.say("Red: somebody is there", main, 60);
        scenes.show(3, 1, 3, 3, 4, 3, Direction.DOWN);
        scenes.s.idle(15);
        scenes.lamp(3, 4, Signal.Aspect.SIDE);
        scenes.say("Before a switch: the upper lamps are for the straight track, the lower ones for the branch",
                scenes.top(3, 4, 3), 100);
        scenes.show(5, 1, 3, 5, 1, 3, Direction.DOWN);
        scenes.s.idle(15);
        scenes.lamp(5, 1, Signal.Aspect.GREEN);
        scenes.say("The low one is for shunting inside a station", scenes.top(5, 1, 3));
        scenes.show(7, 1, 3, 7, 4, 3, Direction.DOWN);
        scenes.s.idle(15);
        scenes.lamp(7, 4, Signal.Aspect.RED);
        scenes.say("This one lights up when blocks lie on the track ahead", scenes.top(7, 4, 3));
        scenes.say("Signals only show the way. The dispatcher's trains pass each other safely without them too",
                scenes.top(4, 1, 5), 100);
        scenes.s.markAsFinished();
    }

    private void blade(Selection selection, Consumer<CompoundTag> c) {
        s.world().modifyBlockEntityNBT(selection, PloughEntity.class, n -> {
            c.accept(n);
            n.putInt("Turn", n.getInt("Turn") + 1);
        });
    }

    private static CompoundTag state(BlockState s) {
        return NbtUtils.writeBlockState(s);
    }

    static void cleaner(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "cleaner", "Clearing the tracks", 0, 0, 9, .95f);
        scenes.s.rotateCameraY(-35);
        var all = util.select().fromTo(2, 2, 3, 3, 3, 5);
        scenes.show(0, 1, 4, 8, 1, 4, Direction.DOWN);
        scenes.s.idle(10);
        var x = scenes.s.world().showIndependentSection(util.select().fromTo(2, 2, 4, 3, 3, 4), Direction.EAST);
        scenes.s.idle(5);
        scenes.s.world().showSectionAndMerge(util.select().fromTo(2, 2, 3, 3, 3, 3), Direction.SOUTH, x);
        scenes.s.world().showSectionAndMerge(util.select().fromTo(2, 2, 5, 3, 3, 5), Direction.NORTH, x);
        scenes.s.idle(15);
        Vec3 blade = new Vec3(2.7, 2.9, 4.5), beam = scenes.top(3, 3, 4);
        scenes.say("The cleaner goes in front of a locomotive. Several side by side become one blade", blade, 90);
        scenes.s.world().showSectionAndMerge(util.select().fromTo(4, 2, 4, 6, 2, 4), Direction.WEST, x);
        scenes.s.idle(15);
        scenes.s.world().setKineticSpeed(util.select().fromTo(2, 2, 3, 6, 3, 5), 64);
        scenes.blade(all, n -> {
            n.putByte("Drop", (byte) Plough.DOWN);
            n.putBoolean("Work", true);
        });
        scenes.say("Rotation from behind lowers it to the rails and spins the drill", scenes.top(5, 2, 4));
        scenes.show(0, 2, 4, 0, 2, 4, Direction.DOWN);
        scenes.s.idle(15);
        scenes.s.world().moveSection(x, util.vector().of(-.8, 0, 0), 20);
        for (int i = 0; i < 10; i++) {
            scenes.s.idle(3);
            scenes.s.world().incrementBlockBreakingProgress(scenes.at(0, 2, 4));
        }
        scenes.s.idle(5);
        scenes.say("Blocks on the track ahead are broken", scenes.top(0, 1, 4), 60);
        scenes.s.world().moveSection(x, util.vector().of(.8, 0, 0), 20);
        scenes.s.idle(25);
        scenes.with("A wrench on the blade: with or without the drill", blade);
        scenes.s.overlay().showControls(blade, Pointing.RIGHT, 50).rightClick().withItem(wrench());
        scenes.s.idle(20);
        scenes.blade(all, n -> n.putByte("Drill", (byte) 0));
        scenes.s.idle(75);
        scenes.with("A wrench on the beam: pistons and how far apart they are", beam);
        scenes.s.overlay().showControls(beam, Pointing.DOWN, 50).rightClick().withItem(wrench());
        scenes.s.idle(20);
        scenes.blade(util.select().fromTo(3, 3, 3, 3, 3, 5), n -> n.putByte("Jacks", (byte) 0));
        scenes.blade(util.select().position(3, 3, 4), n -> n.putByte("Jacks", (byte) 2));
        scenes.s.idle(75);
        scenes.with("Any block in hand covers the blade or its stripes. An empty hand takes it back", blade);
        scenes.s.overlay()
                .showControls(blade, Pointing.RIGHT, 50)
                .rightClick()
                .withItem(new ItemStack(Items.YELLOW_CONCRETE));
        scenes.s.idle(20);
        scenes.blade(all, n -> n.put("Skin", state(Blocks.YELLOW_CONCRETE.defaultBlockState())));
        scenes.s.idle(10);
        scenes.blade(all, n -> n.put("Trim", state(AllBlocks.INDUSTRIAL_IRON_BLOCK.getDefaultState())));
        scenes.s.idle(70);
        scenes.say("Label its lever in the cab \"cleaner\", and the driver switches it on before an obstacle",
                scenes.top(5, 2, 4), 100);
        scenes.s.markAsFinished();
    }

    static void sweep(SceneBuilder scene, SceneBuildingUtil util) {
        Scenes scenes = open(scene, util, "sweep", "How a train clears the track", 4, 0, 13, .62f);
        scenes.show(1, 1, 6, 19, 1, 6, Direction.DOWN);
        scenes.s.idle(10);
        var all = util.select().fromTo(11, 2, 5, 12, 3, 7);
        Rake rake = scenes.loco(13, 6, 0);
        var blade = scenes.s.world().showIndependentSection(all, Direction.DOWN);
        rake.parts.add(blade);
        scenes.s.idle(12);
        scenes.board(rake, 13, 6);
        scenes.say("This locomotive has a cleaner in front", scenes.top(12, 3, 6), 70);
        for (int[] p : WASTE) {
            scenes.show(p[0], 2, p[1], p[0], 2, p[1], Direction.DOWN);
            scenes.s.idle(3);
        }
        scenes.s.idle(10);
        scenes.say("Blocks on the track do not stop it", scenes.top(8, 2, 6), 70);
        scenes.fire(rake, true);
        scenes.s.world().setKineticSpeed(all, 64);
        scenes.blade(all, n -> {
            n.putByte("Drop", (byte) Plough.DOWN);
            n.putBoolean("Work", true);
        });
        scenes.with("Before an obstacle the driver lowers the blade, and the drill breaks everything in the way",
                scenes.top(11, 2, 6));
        scenes.s.idle(30);
        int at = 11;
        for (int[] p : WASTE) {
            if (at > p[0] + 1) {
                scenes.roll(rake, p[0] + 1 - at, (at - p[0] - 1) * 9);
                at = p[0] + 1;
            }
            for (int i = 0; i < 4; i++) {
                scenes.s.idle(2);
                scenes.s.world().incrementBlockBreakingProgress(scenes.at(p[0], 2, p[1]));
            }
            scenes.s.world().destroyBlock(scenes.at(p[0], 2, p[1]));
            if (p == WASTE[2]) {
                scenes.with("Blocks beside the rails go too, if the train would hit them", scenes.top(5, 1, 7));
            }
        }
        scenes.s.idle(55);
        scenes.say("If the track is closed for another train, the dispatcher sends one with a cleaner",
                scenes.top(10, 4, 6), 100);
        scenes.leave(rake);
        scenes.s.markAsFinished();
    }

    private static final int[][] WASTE = {{9, 6}, {7, 6}, {7, 5}, {5, 7}, {5, 6}};
}
