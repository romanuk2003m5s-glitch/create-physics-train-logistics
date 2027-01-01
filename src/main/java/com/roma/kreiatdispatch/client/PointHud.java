package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Pointer;
import com.roma.kreiatdispatch.Wire;
import com.simibubi.create.AllKeys;
import java.util.*;
import net.createmod.catnip.outliner.Outliner;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

final class PointHud {
    private static List<Wire.Spot> spots = List.of();
    private static Optional<BlockPos> half = Optional.empty();
    private static boolean alt;
    private static final int DOCK = 0xF4F4F4, STORE = 0x55C078, VALVE = 0xE2553D;

    static void start() {
        Wire.spots = s -> {
            spots = s.all();
            half = s.half();
        };
        Wire.menu = m -> Minecraft.getInstance().setScreen(new PointScreen(m));
        NeoForge.EVENT_BUS.addListener((InputEvent.Key key) -> {
            var mc = Minecraft.getInstance();
            if (key.getAction() == GLFW.GLFW_PRESS && mc.player != null
                    && AllKeys.TOOL_MENU.doesModifierAndCodeMatch(key.getKey())) {
                alt = mc.screen == null || Pointer.held(mc.player) != ItemStack.EMPTY;
            }
        });
        NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post post) -> tick());
        NeoForge.EVENT_BUS.addListener((RenderGuiLayerEvent.Post post) -> {
            if (post.getName().equals(VanillaGuiLayers.CROSSHAIR)) look(post.getGuiGraphics());
        });
    }

    static ItemStack tool() {
        var p = Minecraft.getInstance().player;
        if (p == null) return ItemStack.EMPTY;
        ItemStack stack = Pointer.held(p);
        return !stack.isEmpty() ? stack : Pointer.wrench(p.getMainHandItem()) ? p.getMainHandItem()
                : Pointer.wrench(p.getOffhandItem()) ? p.getOffhandItem() : ItemStack.EMPTY;
    }

    private static void tick() {
        var mc = Minecraft.getInstance();
        if (alt) {
            alt = false;
            ItemStack stack = tool();

            boolean toolbox = mc.screen != null && mc.screen.getClass().getSimpleName().equals("RadialToolboxMenu");
            if (!stack.isEmpty() && !mc.player.isSpectator()
                    && (mc.screen == null || toolbox && !Pointer.wrench(stack))) {
                mc.setScreen(new PointMenu(stack));
            }
        }
        if (mc.player == null || Pointer.held(mc.player).isEmpty()) return;
        var o = Outliner.getInstance();
        half.ifPresent(p -> {
            int c = Pointer.color(Pointer.kind(Pointer.held(mc.player)));
            Vec3 to = mc.hitResult instanceof BlockHitResult q && q.getType() == HitResult.Type.BLOCK
                    ? Vec3.atCenterOf(q.getBlockPos())
                    : mc.player.getEyePosition().add(mc.player.getLookAngle().scale(4));

            boolean store = false;
            for (Wire.Spot q : spots) {
                for (int k = 0; k + 1 < q.boxes().size(); k += 2) {
                    store |= box(q, k).contains(Vec3.atCenterOf(p));
                }
            }
            if (!store) {
                o.showAABB("kreiat_half", new AABB(p).inflate(0.05)).colored(DOCK).lineWidth(1 / 16f);
            }
            o.showLine("kreiat_half_line", Vec3.atCenterOf(p), to).colored(c).lineWidth(1 / 24f);
        });
        for (int i = 0; i < spots.size(); i++) {
            Wire.Spot spot = spots.get(i);
            int c = Pointer.color(spot.kind());
            for (int k = 0; k + 1 < spot.boxes().size(); k += 2) {
                AABB b = box(spot, k);
                o.showAABB("kreiat_point_" + i + "_" + k, b.inflate(0.02 + 0.02 * spot.kind()))
                        .colored(STORE)
                        .lineWidth(1 / 16f);
                int n = i, m = k;

                if (spot.valves().isEmpty()) {
                    spot.dock().ifPresent(d -> o.showLine("kreiat_line_" + n + "_" + m, b.getCenter(),
                            Vec3.atCenterOf(d)).colored(c).lineWidth(1 / 32f));
                }
            }
            int n = i;
            for (BlockPos pos : spot.valves()) {
                o.showAABB("kreiat_valve_" + i + "_" + pos.asLong(), new AABB(pos).inflate(0.03))
                        .colored(VALVE)
                        .lineWidth(1 / 24f);
                spot.dock().ifPresent(d -> o.showLine("kreiat_way_" + n + "_" + pos.asLong(), Vec3.atCenterOf(pos),
                        Vec3.atCenterOf(d)).colored(c).lineWidth(1 / 32f));
            }
            spot.dock().ifPresent(d -> o.showAABB("kreiat_dock_" + n, new AABB(d).inflate(0.03 + 0.02 * spot.kind()))
                    .colored(DOCK)
                    .lineWidth(1 / 24f));
        }
    }

    private static AABB box(Wire.Spot spot, int k) {
        return AABB.encapsulatingFullBlocks(spot.boxes().get(k), spot.boxes().get(k + 1));
    }

    private static void look(GuiGraphics graphics) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || mc.options.hideGui || Pointer.held(mc.player).isEmpty()
                || !(mc.hitResult instanceof BlockHitResult blockHitResult)
                || blockHitResult.getType() != HitResult.Type.BLOCK) {
            return;
        }
        BlockPos pos = blockHitResult.getBlockPos();
        List<Component> l = new ArrayList<>();
        for (Wire.Spot spot : spots) {
            boolean on = spot.dock().isPresent() && spot.dock().get().equals(pos);
            for (int k = 0; k + 1 < spot.boxes().size(); k += 2) {
                on |= box(spot, k).contains(Vec3.atCenterOf(pos));
            }
            boolean tap = spot.valves().contains(pos);
            on |= tap;
            if (on) {
                if (!l.isEmpty()) l.add(Component.empty());
                l.addAll(spot.lines());
                if (tap) {
                    l.add(Component.translatable("kreiat_dispatch.pointer.valve").withStyle(ChatFormatting.GRAY));
                }
            }
        }
        if (l.isEmpty()) return;
        l.add(Component.translatable("kreiat_dispatch.pointer.keys").withStyle(ChatFormatting.DARK_GRAY));
        graphics.renderComponentTooltip(mc.font, l, graphics.guiWidth() / 2 + 6, graphics.guiHeight() / 2 + 14);
    }
}
