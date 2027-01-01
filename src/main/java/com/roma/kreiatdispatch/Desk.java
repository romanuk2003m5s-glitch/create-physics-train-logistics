package com.roma.kreiatdispatch;

import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import com.simibubi.create.content.contraptions.actors.seat.SeatEntity;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class Desk {
    private static final int NEAR = 2;

    static BlockPos seat(Entity entity) {
        boolean fits = Guest.fits(entity) || entity instanceof AbstractVillager v && v.isAlive() && !v.isBaby();
        if (!fits || !(entity.getVehicle() instanceof SeatEntity seatEntity)) return null;
        BlockPos pos = seatEntity.blockPosition();
        return entity.level().getBlockState(pos).getBlock() instanceof SeatBlock
                && !tickers(entity.level(), pos).isEmpty() ? pos : null;
    }

    static List<BlockPos> tickers(Level level, BlockPos seat) {
        List<BlockPos> r = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(seat.offset(-NEAR, -1, -NEAR), seat.offset(NEAR, 1, NEAR))) {
            if (level.isLoaded(pos)
                    && (level.getBlockState(pos).getBlock() instanceof Ticker
                        || level.getBlockState(pos).getBlock() instanceof Console)) {
                r.add(pos.immutable());
            }
        }
        return r;
    }

    static boolean staffed(Level level, BlockPos ticker) {
        for (Machinist machinist : level.getEntitiesOfClass(Machinist.class, new AABB(ticker).inflate(NEAR + 1))) {
            if (machinist.outfit() == Machinist.DISPATCHER && machinist.getVehicle() instanceof SeatEntity seatEntity
                    && tickers(level, seatEntity.blockPosition()).contains(ticker)) {
                return true;
            }
        }
        return false;
    }

    static boolean hire(Player player, Entity entity) {
        BlockPos pos = seat(entity);
        if (pos == null || !player.getMainHandItem().isEmpty() || player.isShiftKeyDown()) return false;
        ServerLevel level = (ServerLevel) entity.level();
        if (tickers(level, pos).stream().allMatch(t -> staffed(level, t))) {
            player.displayClientMessage(Component.translatable("kreiat_dispatch.dispatcher.no_space"), true);
            return false;
        }
        Component name = entity.hasCustomName() ? entity.getCustomName()
                : Component.translatable("kreiat_dispatch.dispatcher");
        entity.stopRiding();
        CompoundTag kept = new CompoundTag();
        if (!entity.save(kept)) return false;
        Machinist machinist = KreiatDispatch.MACHINIST.get().create(level);
        machinist.hire(kept, entity instanceof LivingEntity && !(entity instanceof AbstractVillager) ? Guest.look(kept)
                : new CompoundTag());
        entity.discard();
        machinist.setPos(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        machinist.setCustomName(name);
        machinist.setCustomNameVisible(true);
        level.addFreshEntity(machinist);
        SeatBlock.sitDown(level, pos, machinist);

        float way =
                (float) (Math.toDegrees(Math.atan2(player.getZ() - machinist.getZ(),
                    player.getX() - machinist.getX())) - 90);
        way = Math.round(way / 90) * 90;
        machinist.setYRot(way);
        machinist.setYBodyRot(way);
        machinist.setYHeadRot(way);
        player.displayClientMessage(Component.translatable("kreiat_dispatch.dispatcher.hired"), true);
        return true;
    }

    static void fire(Machinist machinist, Vec3 at) {
        CompoundTag tag = machinist.kept();
        ServerLevel level = (ServerLevel) machinist.level();
        machinist.discard();
        if (!tag.isEmpty()) {
            EntityType.loadEntityRecursive(tag, level, e -> {
                e.moveTo(at.x, at.y, at.z, e.getYRot(), 0);
                return level.tryAddFreshEntityWithPassengers(e) ? e : null;
            });
        }
    }

    static void open(ServerPlayer player, Entity entity) {
        List<BlockPos> l = entity.getVehicle() instanceof SeatEntity seatEntity
                ? tickers(entity.level(), seatEntity.blockPosition()) : List.of();
        l.sort(Comparator.comparingDouble(q -> q.distToCenterSqr(entity.position())));
        if (l.isEmpty() || Post.mine(player, (ServerLevel) entity.level(), l.get(0))) {
            Wire.open(player, null);
        }
    }

    static void touch(ServerPlayer player, Machinist machinist) {
        if (player.isShiftKeyDown() && player.getItemInHand(InteractionHand.MAIN_HAND).isEmpty()) {
            fire(machinist, player.position());
            player.displayClientMessage(Component.translatable("kreiat_dispatch.dispatcher.fired"), true);
        } else {
            open(player, machinist);
        }
    }
}
