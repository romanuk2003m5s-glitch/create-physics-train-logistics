package com.roma.kreiatdispatch;

import com.simibubi.create.AllSoundEvents;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

public final class FlapItem extends BlockItem {

    public FlapItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        BlockState state = level.getBlockState(pos);
        ItemStack stack = context.getItemInHand();
        if (Post.is(state)) {
            if (level instanceof ServerLevel w && context.getPlayer() instanceof ServerPlayer who
                    && Post.mine(who, w, pos)) {
                stack.set(KreiatDispatch.LINK.get(),
                        new Post.Link(GlobalPos.of(level.dimension(), pos.immutable()), who.getScoreboardName()));
                say(who, "linked", who.getScoreboardName());
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        Post.Link k = stack.get(KreiatDispatch.LINK.get());

        if (k != null && state.getBlock() instanceof Flap && context.getClickedFace() == state.getValue(Side.FACING)
                && level.getBlockEntity(pos) instanceof FlapEntity flapEntity && !k.at().equals(flapEntity.link())) {
            if (context.getPlayer() instanceof ServerPlayer who) {
                flapEntity.link(k.at());
                say(who, "joined", k.name());
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return super.useOn(context);
    }

    private static void say(ServerPlayer player, String key, String name) {
        player.displayClientMessage(Component.translatable("kreiat_dispatch.flap." + key, name), true);
        AllSoundEvents.CONFIRM.playOnServer(player.level(), player.blockPosition());
    }

    @Override
    protected boolean updateCustomBlockEntityTag(BlockPos pos, Level level, Player who, ItemStack stack,
            BlockState state) {
        boolean r = super.updateCustomBlockEntityTag(pos, level, who, stack, state);
        Post.Link k = stack.get(KreiatDispatch.LINK.get());
        if (!level.isClientSide && k != null && level.getBlockEntity(pos) instanceof FlapEntity flapEntity) {
            flapEntity.link(k.at());
        }
        return r;
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return stack.has(KreiatDispatch.LINK.get()) || super.isFoil(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext tooltipContext, List<Component> text,
            TooltipFlag tooltipFlag) {
        Post.Link link = stack.get(KreiatDispatch.LINK.get());
        if (link != null) {
            text.add(Component.translatable("kreiat_dispatch.flap.linked", link.name()).withStyle(ChatFormatting.GOLD));
        }
        super.appendHoverText(stack, tooltipContext, text, tooltipFlag);
    }
}
