package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.KreiatDispatch;
import java.util.ArrayList;
import java.util.List;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.gui.handlers.IGhostIngredientHandler;
import mezz.jei.api.gui.handlers.IGuiProperties;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.resources.ResourceLocation;

@JeiPlugin
public final class PointJei implements IModPlugin {

    @Override
    public ResourceLocation getPluginUid() {
        return KreiatDispatch.id("point");
    }

    private record Place(int guiLeft, int guiTop, int guiXSize, int guiYSize, int screenWidth,
            int screenHeight) implements IGuiProperties {

        @Override
        public Class<? extends Screen> screenClass() {
            return PointScreen.class;
        }
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration r) {
        r.addGuiScreenHandler(PointScreen.class, s -> s.width == 0 ? null
                : new Place(s.left(), s.top(), PointScreen.W + 8, s.bottom() - s.top(), s.width, s.height));
        r.addGhostIngredientHandler(PointScreen.class, new IGhostIngredientHandler<>() {

            @Override
            public <I> List<Target<I>> getTargetsTyped(PointScreen pointScreen, ITypedIngredient<I> i, boolean start) {
                List<Target<I>> r = new ArrayList<>();
                if (pointScreen.fits(i.getIngredient())) {
                    for (int k = 0; k < pointScreen.slots(); k++) {
                        int n = k;
                        r.add(new Target<I>() {

                            @Override
                            public Rect2i getArea() {
                                return pointScreen.slot(n);
                            }

                            @Override
                            public void accept(I x) {
                                pointScreen.put(x, n);
                            }
                        });
                    }
                }
                return r;
            }

            @Override
            public void onComplete() {}

            @Override
            public <I> boolean quickMove(PointScreen pointScreen, ITypedIngredient<I> i) {
                if (!pointScreen.fits(i.getIngredient())) return false;
                pointScreen.put(i.getIngredient(), -1);
                return true;
            }
        });
    }
}
