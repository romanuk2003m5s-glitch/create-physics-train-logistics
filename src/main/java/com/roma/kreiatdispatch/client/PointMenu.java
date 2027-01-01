package com.roma.kreiatdispatch.client;

import com.mojang.math.Axis;
import com.roma.kreiatdispatch.KreiatDispatch;
import com.roma.kreiatdispatch.Pointer;
import com.roma.kreiatdispatch.Wire;
import com.simibubi.create.AllItems;
import com.simibubi.create.AllKeys;
import net.createmod.catnip.gui.UIRenderHelper;
import net.createmod.catnip.theme.Color;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

final class PointMenu extends Screen {
    private static final int[] ORDER = {3, Pointer.LOAD, Pointer.FUEL, Pointer.UNLOAD};
    private static final int IN = 46, OUT = 104;

    private final int now;
    private int picked, age;
    private boolean done;

    PointMenu(ItemStack held) {
        super(Component.translatable("item.kreiat_dispatch.railway_pointer"));
        now = Pointer.wrench(held) ? 3 : Pointer.kind(held);
        picked = now;
    }

    private static ItemStack icon(int mode) {
        if (mode == 3) return AllItems.WRENCH.asStack();
        ItemStack stack = new ItemStack(KreiatDispatch.POINTER.get());
        stack.set(KreiatDispatch.KIND.get(), mode);
        return stack;
    }

    private static int color(int mode) {
        return mode == 3 ? 0xE4B763 : Pointer.color(mode);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        age++;
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mx, int my, float p) {
        graphics.fill(0, 0, width, height, 0x50000000);
    }

    @Override
    public void render(GuiGraphics graphics, int mx, int my, float partial) {
        renderBackground(graphics, mx, my, partial);
        double dx = mx - width / 2.0, dy = my - height / 2.0;
        if (dx * dx + dy * dy > 18 * 18) {
            picked = ORDER[Math.floorMod((int) Math.round(Math.toDegrees(Math.atan2(dx, -dy)) / 90), 4)];
        }
        float grow = Math.min(1, (age + partial) / 3f),
                k = Math.min(1, Math.min(width, height) / 2f / (OUT + 26)) * (0.8f + 0.2f * grow);
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(width / 2f, height / 2f, 0);
        pose.scale(k, k, 1);
        for (int i = 0; i < 4; i++) {
            int mode = ORDER[i];
            boolean on = mode == picked;
            Color a = new Color(on ? color(mode) : 0x2B211D, false).setAlpha(on ? 0.75f : 0.62f),
                    b = new Color(on ? color(mode) : 0x2B211D, false).setAlpha(on ? 0.45f : 0.82f),
                    rim = new Color(on ? color(mode) : 0x9E6947, false).setAlpha(1f);
            pose.pushPose();
            pose.mulPose(Axis.ZP.rotationDegrees(90 * i));
            UIRenderHelper.drawRadialSector(graphics, IN, OUT, -134, 88, a, b);
            UIRenderHelper.drawRadialSector(graphics, OUT + 2, OUT + 4, -134, 88, rim, rim);
            pose.popPose();
        }
        for (int i = 0; i < 4; i++) {
            int mode = ORDER[i], x = new int[] {0, 75, 0, -75}[i], y = new int[] {-75, 0, 75, 0}[i];
            pose.pushPose();
            pose.translate(x, y - 6, 0);
            float z = mode == picked ? 2.9f : 2.4f;
            pose.scale(z, z, 1);
            graphics.renderItem(icon(mode), -8, -8);
            pose.popPose();
            Component text = Component.translatable("kreiat_dispatch.pointer.kind." + mode);
            pose.pushPose();
            pose.translate(x, y + 17, 200);
            pose.scale(0.8f, 0.8f, 1);
            graphics.drawCenteredString(font, text, 0, 0, mode == picked ? 0xFFFFFF : 0xEDD8BB);
            pose.popPose();
        }
        int y = -9;
        for (var l : font.split(Component.translatable("kreiat_dispatch.pointer.about." + picked),
                (int) (IN * 1.7 / 0.8))) {
            pose.pushPose();
            pose.scale(0.8f, 0.8f, 1);
            graphics.drawCenteredString(font, l, 0, y - 6, 0xF8F8EC);
            pose.popPose();
            y += 10;
        }
        graphics.drawCenteredString(font,
                Component.translatable("kreiat_dispatch.pointer.release", AllKeys.TOOL_MENU.getBoundKey()), 0, OUT + 12,
                0xCDBCA8);
        pose.popPose();
    }

    private void pick() {
        if (done) return;
        done = true;
        if (picked != now) {
            PacketDistributor.sendToServer(new Wire.Mode(picked));
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.2f));
        }
        onClose();
    }

    @Override
    public boolean keyReleased(int key, int scan, int mods) {
        if (!AllKeys.TOOL_MENU.getKeybind().matches(key, scan)) return super.keyReleased(key, scan, mods);
        pick();
        return true;
    }

    @Override
    public boolean mouseClicked(double x, double y, int b) {
        pick();
        return true;
    }
}
