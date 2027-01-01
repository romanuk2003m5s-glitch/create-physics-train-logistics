package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.KreiatDispatch;
import java.util.List;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.ContainerScreenEvent;

/**
 * The animated strip above the items of our tab, like in Loconautics and Aeronautics.
 */
public final class Strip {
    private static final int ROW = 9;

    private Strip() {}

    public static void row(List<ItemStack> items) {
        if (items.size() == KreiatDispatch.things().size() && first(items, 0)) {
            for (int i = 0; i < ROW; i++) items.add(0, ItemStack.EMPTY);
        }
    }

    private static boolean first(List<ItemStack> items, int at) {
        return items.size() > at && items.get(at).is(KreiatDispatch.things().get(0));
    }

    static void draw(ContainerScreenEvent.Render.Foreground foreground) {
        if (!(foreground.getContainerScreen() instanceof CreativeModeInventoryScreen s)) return;
        var items = s.getMenu().items;
        if (first(items, ROW) && items.get(0).isEmpty()) {
            foreground.getGuiGraphics().blitSprite(KreiatDispatch.id("banner"), 8, 17, 162, 18);
        }
    }
}
