package com.roma.kreiatdispatch.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.roma.kreiatdispatch.Chart;
import com.roma.kreiatdispatch.Choice;
import com.roma.kreiatdispatch.Fleet;
import com.roma.kreiatdispatch.Hat;
import com.roma.kreiatdispatch.KreiatDispatch;
import com.roma.kreiatdispatch.Machinist;
import com.roma.kreiatdispatch.Needs;
import com.roma.kreiatdispatch.Wire;
import com.simibubi.create.foundation.item.ItemDescription;
import com.simibubi.create.foundation.item.KineticStats;
import com.simibubi.create.foundation.item.TooltipModifier;
import com.simibubi.create.foundation.item.render.SimpleCustomRenderer;
import net.createmod.catnip.lang.FontHelper;
import net.createmod.ponder.foundation.PonderIndex;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

@Mod(value = KreiatDispatch.ID, dist = Dist.CLIENT)
@EventBusSubscriber(modid = KreiatDispatch.ID, value = Dist.CLIENT)
public final class DispatchClient {

    public DispatchClient(ModContainer mod) {
        mod.registerExtensionPoint(IConfigScreenFactory.class, (m, back) -> new SetupScreen(back));
    }

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent e) {
        e.enqueueWork(DispatchClient::start);
    }

    private static ItemDescription hat;
    private static String tongue = "";

    /**
     * The hat belongs to another mod, so its description is added on top and not through the Create registry, where
     * every item fits only once.
     */
    private static void hat(ItemTooltipEvent e) {
        if (!Hat.is(e.getItemStack().getItem())) return;
        String now = Minecraft.getInstance().getLanguageManager().getSelected();
        if (!now.equals(tongue)) {
            tongue = now;
            hat = ItemDescription.create("item.kreiat_dispatch.driver_hat", FontHelper.Palette.STANDARD_CREATE);
        }
        if (hat != null) e.getToolTip().addAll(1, hat.getCurrentLines());
    }

    private static void start() {
        Wire.screen = BoardScreen::accept;
        Chart.plans = MapScreen::accept;
        Chart.moves = MapScreen::accept;
        Chart.routes = MapScreen::accept;
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            MapScreen.forget();
            NeedScreen.all = null;
            FleetScreen.forget();
            FlapScreen.forget();
        });
        Needs.show = v -> NeedScreen.all = v.list();
        Fleet.cars = v -> {
            FleetScreen.all = v;
            Picture.soon(v.cars());
        };
        Choice.answers = Crew::accept;

        for (var i : KreiatDispatch.things()) {
            if (!Hat.is(i)) {
                TooltipModifier.REGISTRY.register(i, new ItemDescription.Modifier(i,
                        FontHelper.Palette.STANDARD_CREATE).andThen(TooltipModifier.mapNull(KineticStats.create(i))));
            }
        }
        NeoForge.EVENT_BUS.addListener(DispatchClient::hat);
        NeoForge.EVENT_BUS.addListener(Strip::draw);
        PonderIndex.addPlugin(new Scenes());
        BigMap.start();
        Picture.start();
        PointHud.start();
        Wire.opens = o -> {
            var mc = Minecraft.getInstance();
            var t = o.train().map(BoardScreen::train).orElse(null);
            if (o.train().isPresent() && t == null) return;
            mc.setScreen(t == null ? Panel.main() : new TripScreen(null, t));
        };
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post post) -> FlapScreen.tick());
    }

    @SubscribeEvent
    public static void items(RegisterClientExtensionsEvent e) {
        PointerRenderer.init();
        StationRenderers.init();
        e.registerItem(SimpleCustomRenderer.create(KreiatDispatch.POINTER.get(), new PointerRenderer()),
                KreiatDispatch.POINTER.get());
    }

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers e) {
        e.registerEntityRenderer(KreiatDispatch.MACHINIST.get(), Renderer::new);
        e.registerBlockEntityRenderer(KreiatDispatch.PLOUGH_ENTITY.get(), PloughRenderer::new);
        e.registerBlockEntityRenderer(KreiatDispatch.FLAP_ENTITY.get(), c -> new StationRenderers.Board());
        e.registerBlockEntityRenderer(KreiatDispatch.PLATE_ENTITY.get(), c -> new StationRenderers.Sign());
        e.registerBlockEntityRenderer(KreiatDispatch.DIAL_ENTITY.get(), c -> new StationRenderers.Clock());
    }

    @SubscribeEvent
    public static void models(ModelEvent.ModifyBakingResult e) {
        e.getModels().replaceAll((k, m) -> k.id().equals(KreiatDispatch.id("track_cleaner")) ? new PloughModel(m) : m);
    }

    private static final ModelLayerLocation CREW = new ModelLayerLocation(KreiatDispatch.id("crew"), "main");

    @SubscribeEvent
    public static void reload(RegisterClientReloadListenersEvent e) {
        e.registerReloadListener((ResourceManagerReloadListener) x -> {
            Guise.forget();
            FlapScreen.Pixels.forget();
        });
    }

    @SubscribeEvent
    public static void layers(EntityRenderersEvent.RegisterLayerDefinitions e) {
        e.registerLayerDefinition(CREW, CrewModel::create);
    }

    private static final class Renderer extends MobRenderer<Machinist, CrewModel> {
        private static final ResourceLocation SKIN =
                ResourceLocation.withDefaultNamespace("textures/entity/villager/villager.png");
        private static final ResourceLocation[] DRESS = {KreiatDispatch.id("textures/entity/machinist.png"),
                KreiatDispatch.id("textures/entity/dispatcher.png")};

        Renderer(EntityRendererProvider.Context context) {
            super(context, new CrewModel(context.bakeLayer(CREW)), 0.5f);
            addLayer(new RenderLayer<>(this) {

                @Override
                public void render(PoseStack pose, MultiBufferSource buffers, int light, Machinist machinist,
                        float swing, float amount, float partial, float age, float yaw, float pitch) {
                    getParentModel().show(false, true);
                    renderColoredCutoutModel(getParentModel(), DRESS[Math.floorMod(machinist.outfit(), DRESS.length)],
                            pose, buffers, light, machinist, -1);

                    getParentModel().show(true, true);
                }
            });
        }

        @Override
        public void render(Machinist machinist, float yaw, float partial, PoseStack pose, MultiBufferSource buffers,
                int light) {
            LivingEntity animal = Guise.dummy(machinist);
            if (animal != null) {
                float body = Mth.rotLerp(partial, machinist.yBodyRotO, machinist.yBodyRot),
                        age = machinist.tickCount + partial;
                pose.pushPose();
                setupRotations(machinist, pose, age, body, partial, 1);
                pose.scale(-1, -1, 1);
                pose.translate(0, -1.501f, 0);
                boolean done = Guise.render(machinist, animal, pose, buffers, light, age,
                        Mth.wrapDegrees(Mth.rotLerp(partial, machinist.yHeadRotO, machinist.yHeadRot) - body),
                        Mth.lerp(partial, machinist.xRotO, machinist.getXRot()));
                pose.popPose();
                if (done) {
                    if (shouldShowName(machinist)) {
                        renderNameTag(machinist, machinist.getDisplayName(), pose, buffers, light, partial);
                    }
                    return;
                }
            }
            getModel().show(true, false);
            super.render(machinist, yaw, partial, pose, buffers, light);
        }

        @Override
        protected void renderNameTag(Machinist machinist, Component text, PoseStack pose, MultiBufferSource buffers,
                int light, float partial) {
            pose.pushPose();
            pose.translate(0, machinist.lift(), 0);
            super.renderNameTag(machinist, text, pose, buffers, light, partial);
            pose.popPose();
        }

        @Override
        public ResourceLocation getTextureLocation(Machinist machinist) {
            return SKIN;
        }
    }
}
