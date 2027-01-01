package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.Schedule;
import com.mojang.serialization.Codec;
import com.simibubi.create.AllCreativeModeTabs;
import com.simibubi.create.api.stress.BlockStressValues;
import java.util.ArrayList;
import java.util.List;
import net.createmod.catnip.data.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(KreiatDispatch.ID)
public final class KreiatDispatch {
    public static final String ID = "kreiat_dispatch";
    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(Registries.ENTITY_TYPE, ID);
    public static final DeferredHolder<EntityType<?>, EntityType<Machinist>> MACHINIST = ENTITIES.register("machinist",
            () -> EntityType.Builder.of(Machinist::new, MobCategory.MISC)
                .sized(0.6f, 1.95f)
                .vehicleAttachment(new Vec3(0, 0.54, 0))
                .clientTrackingRange(10)
                .build("machinist"));
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    public static final DeferredBlock<Ticker> TICKER = BLOCKS.registerBlock("railway_ticker", Ticker::new,
            BlockBehaviour.Properties.of()
                .mapColor(MapColor.TERRACOTTA_YELLOW)
                .strength(2, 6)
                .sound(SoundType.NETHERITE_BLOCK)
                .noOcclusion()
                .lightLevel(s -> 3));
    private static final DeferredItem<BlockItem> TICKER_ITEM = ITEMS.registerSimpleBlockItem(TICKER);
    public static final DeferredBlock<Plough> PLOUGH = BLOCKS.registerBlock("track_cleaner", Plough::new,
            BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(2, 6)
                .sound(SoundType.COPPER)
                .noOcclusion());
    private static final DeferredItem<BlockItem> PLOUGH_ITEM = ITEMS.registerSimpleBlockItem(PLOUGH);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ID);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<PloughEntity>> PLOUGH_ENTITY =
            BLOCK_ENTITIES.register("track_cleaner",
                () -> BlockEntityType.Builder.of(KreiatDispatch::plough, PLOUGH.get()).build(null));

    private static PloughEntity plough(BlockPos pos, BlockState state) {
        return new PloughEntity(PLOUGH_ENTITY.get(), pos, state);
    }

    private static BlockBehaviour.Properties brass() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.TERRACOTTA_YELLOW)
                .strength(2, 6)
                .sound(SoundType.NETHERITE_BLOCK)
                .noOcclusion();
    }

    public static final DeferredBlock<Flap> FLAP = BLOCKS.registerBlock("station_board", Flap::new, brass());
    public static final DeferredBlock<Console> CONSOLE = BLOCKS.registerBlock("dispatcher_desk", Console::new,
            brass().lightLevel(s -> 3));
    public static final DeferredBlock<Plate> PLATE = BLOCKS.registerBlock("station_sign", Plate::new, brass());
    public static final DeferredBlock<Dial> DIAL = BLOCKS.registerBlock("station_clock", Dial::new,
            brass().lightLevel(s -> 5));

    private static DeferredBlock<Signal> signal(String id, Signal.Kind kind) {
        return BLOCKS.registerBlock(id, p -> new Signal(p, kind), brass().lightLevel(Signal::light));
    }

    public static final DeferredBlock<Signal> MAIN_SIGNAL = signal("main_signal", Signal.Kind.MAIN),
            FORK_SIGNAL = signal("junction_signal", Signal.Kind.FORK),
            SHUNT_SIGNAL = signal("shunting_signal", Signal.Kind.SHUNT),
            ALARM_SIGNAL = signal("obstacle_signal", Signal.Kind.ALARM);
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<Signal.Entity>> SIGNAL_ENTITY =
            BLOCK_ENTITIES.register("signal", () -> BlockEntityType.Builder.of(KreiatDispatch::signal,
                MAIN_SIGNAL.get(), FORK_SIGNAL.get(), SHUNT_SIGNAL.get(), ALARM_SIGNAL.get()).build(null));

    private static Signal.Entity signal(BlockPos pos, BlockState state) {
        return new Signal.Entity(SIGNAL_ENTITY.get(), pos, state);
    }

    private static final List<DeferredItem<? extends BlockItem>> STATION =
            List.of(ITEMS.registerItem("station_board", p -> new FlapItem(FLAP.get(), p)),
            ITEMS.registerSimpleBlockItem(CONSOLE),
            ITEMS.registerItem("station_sign", p -> new Plate.Held(PLATE.get(), p)),
            ITEMS.registerSimpleBlockItem(DIAL), ITEMS.registerSimpleBlockItem(MAIN_SIGNAL),
            ITEMS.registerSimpleBlockItem(FORK_SIGNAL), ITEMS.registerSimpleBlockItem(SHUNT_SIGNAL),
            ITEMS.registerSimpleBlockItem(ALARM_SIGNAL));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FlapEntity>> FLAP_ENTITY =
            BLOCK_ENTITIES.register("station_board",
                () -> BlockEntityType.Builder.of(KreiatDispatch::flap, FLAP.get()).build(null));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<Plate.Entity>> PLATE_ENTITY =
            BLOCK_ENTITIES.register("station_sign",
                () -> BlockEntityType.Builder.of(KreiatDispatch::plate, PLATE.get()).build(null));
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<Dial.Entity>> DIAL_ENTITY =
            BLOCK_ENTITIES.register("station_clock",
                () -> BlockEntityType.Builder.of(KreiatDispatch::dial, DIAL.get()).build(null));

    private static FlapEntity flap(BlockPos pos, BlockState state) {
        return new FlapEntity(FLAP_ENTITY.get(), pos, state);
    }

    private static Plate.Entity plate(BlockPos pos, BlockState state) {
        return new Plate.Entity(PLATE_ENTITY.get(), pos, state);
    }

    private static Dial.Entity dial(BlockPos pos, BlockState state) {
        return new Dial.Entity(DIAL_ENTITY.get(), pos, state);
    }

    private static final DeferredRegister.DataComponents PARTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, ID);
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Integer>> KIND =
            PARTS.registerComponentType("kind",
                b -> b.persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT));
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<Post.Link>> LINK =
            PARTS.registerComponentType("desk",
                b -> b.persistent(Post.Link.CODEC).networkSynchronized(Post.Link.STREAM));
    public static final DeferredItem<Hat> HAT = ITEMS.registerItem("driver_hat", Hat::new,
            new Item.Properties().stacksTo(1));
    public static final DeferredItem<Pointer> POINTER = ITEMS.registerItem("railway_pointer", Pointer::new,
            new Item.Properties().stacksTo(1));

    public static List<Item> things() {
        List<Item> l =
                new ArrayList<>(List.of(TICKER_ITEM.get(), STATION.get(1).get(), HAT.get(), POINTER.get(),
                    PLOUGH_ITEM.get()));
        for (var i : STATION) {
            if (!l.contains(i.get())) l.add(i.get());
        }
        return l;
    }

    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB,
            ID);
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> TAB = TABS.register("main",
            () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.kreiat_dispatch.main"))
            .icon(() -> new ItemStack(TICKER_ITEM.get()))
            .withTabsBefore(AllCreativeModeTabs.PALETTES_CREATIVE_TAB.getId())
            .displayItems((p, out) -> things().forEach(out::accept))
            .build());

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ID, path);
    }

    public KreiatDispatch(IEventBus bus, ModContainer mod) {
        mod.registerConfig(ModConfig.Type.COMMON, Settings.SPEC);
        bus.addListener((ModConfigEvent.Loading e) -> Settings.load());
        bus.addListener((ModConfigEvent.Reloading e) -> Settings.load());
        ENTITIES.register(bus);
        BLOCKS.register(bus);
        ITEMS.register(bus);
        PARTS.register(bus);
        BLOCK_ENTITIES.register(bus);
        TABS.register(bus);
        bus.addListener((EntityAttributeCreationEvent e) -> e.put(MACHINIST.get(), Machinist.attributes().build()));
        bus.addListener((RegisterPayloadHandlersEvent e) -> Wire.register(e));
        bus.addListener((RegisterTicketControllersEvent e) -> TrainChunks.register(e));
        bus.addListener((FMLCommonSetupEvent e) -> e.enqueueWork(() -> {
            registerCondition();
            BlockStressValues.IMPACTS.register(FLAP.get(), () -> .25);
        }));
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> Commands.register(e.getDispatcher()));
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent e) -> Service.started(e.getServer()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer player) Tongue.met(player);
        });
        Builder.start();
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> Dock.release(e.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> {
            TrainChunks.forget();
            Service.forget();
        });
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post post) -> Service.tick(post.getServer()));

        // before Loconautics: an empty hand must not take the schedule from our driver
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST,
                (PlayerInteractEvent.EntityInteractSpecific e) -> Service.onTouch(e));
    }

    private static void registerCondition() {
        Schedule.CONDITION_TYPES.add(Pair.of(PermitCondition.ID, PermitCondition::new));

        // Loconautics shows the movement as a shadow Create schedule, which needs a condition with the same name
        com.simibubi.create.content.trains.schedule.Schedule.CONDITION_TYPES.add(Pair.of(PermitCondition.ID,
                PermitShadow::new));
    }
}
