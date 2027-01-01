package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Wire;
import com.roma.kreiatdispatch.Wire.Train;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.*;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

public final class BigMap {
    private static boolean asked;
    private static List<Component> tip;

    static void start() {
        NeoForge.EVENT_BUS.addListener((ScreenEvent.Render.Post post) -> {
            if (tip == null) return;
            var l = tip;
            tip = null;
            Skin.hint(post.getGuiGraphics(), Minecraft.getInstance().font, l, post.getMouseX(), post.getMouseY());
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut loggingOut) -> {
            asked = false;
            tip = null;
        });
    }

    public static void open() {
        if (asked) return;
        var c = Minecraft.getInstance().getConnection();
        if (c == null || !c.hasChannel(Wire.ASK)) return;
        asked = true;
        PacketDistributor.sendToServer(new Wire.Watch(1));
    }

    public static void shut() {
        if (!asked) return;
        asked = false;

        if (Minecraft.getInstance().getConnection() != null && !(Minecraft.getInstance().screen instanceof Panel)) {
            PacketDistributor.sendToServer(new Wire.Watch(0));
        }
    }

    public static boolean train(UUID id) {
        Train t = null;
        if (asked && BoardScreen.view != null) {
            for (Train x : BoardScreen.view.trains()) {
                if (x.shade().isPresent() && x.shade().get().equals(id)) t = x;
            }
        }
        if (t == null) return false;
        List<Component> l = new ArrayList<>();
        l.add(Component.literal(t.name()));
        l.addAll(MapScreen.about(Minecraft.getInstance().font, t, t.speed()));
        tip = l;
        return true;
    }

    public static boolean station(String name) {
        if (!asked || BoardScreen.view == null || !BoardScreen.view.stations().contains(name)) return false;
        List<Component> l = new ArrayList<>();
        l.add(Component.literal(name));
        l.addAll(MapScreen.inside(name));
        if (l.size() == 1) l.add(Component.translatable("kreiat_dispatch.map.nothing"));
        tip = l;
        return true;
    }

    private BigMap() {}
}
