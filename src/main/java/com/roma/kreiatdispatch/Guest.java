package com.roma.kreiatdispatch;

import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.roma.kreiatdispatch.DispatchData.TrainRec;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import com.simibubi.create.content.contraptions.actors.seat.SeatEntity;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * An animal at the controls.
 */
final class Guest {
    private static final String[] HIDDEN = {"Brain", "attributes", "Attributes", "ArmorItems", "HandItems", "Pos",
            "Motion", "UUID", "Passengers", "leash", "neoforge:attachments", "NeoForgeData", "CustomName", "Owner"};

    static boolean fits(Entity entity) {
        return entity instanceof Animal animal && animal.isAlive() && !animal.isBaby() && !animal.isVehicle();
    }

    static boolean drives(Entity entity) {
        return fits(entity) || entity instanceof AbstractVillager v && v.isAlive() && !v.isBaby();
    }

    static CompoundTag look(TrainRec train) {
        return look(train.guest);
    }

    static CompoundTag look(CompoundTag tag) {
        if (EntityType.by(tag).map(q -> q == EntityType.VILLAGER || q == EntityType.WANDERING_TRADER).orElse(false)) {
            return new CompoundTag();
        }
        CompoundTag c = tag.copy();
        for (String k : HIDDEN) c.remove(k);
        return c;
    }

    static void take(TrainRec train, Mob mob) {
        mob.stopRiding();
        mob.dropLeash(true, true);
        CompoundTag tag = new CompoundTag();
        if (!mob.save(tag)) return;
        train.guest = tag;
        mob.discard();
    }

    static void pretend(TrainRec train, EntityType<?> type) {
        train.guest = new CompoundTag();
        if (type == EntityType.VILLAGER) return;
        train.guest.putString("id", BuiltInRegistries.ENTITY_TYPE.getKey(type).toString());
        train.guest.putBoolean("KreiatOnlyLook", true);
    }

    static void release(ServerLevel level, TrainRec train, Vec3 at) {
        release(level, train, at, null);
    }

    static void release(ServerLevel level, TrainRec train, Vec3 at, BlockPos seat) {
        CompoundTag tag = train.guest;
        train.guest = new CompoundTag();
        if (tag.isEmpty() || tag.getBoolean("KreiatOnlyLook")) return;
        Vec3 to = seat == null ? at : Vec3.atCenterOf(seat);
        var back = EntityType.loadEntityRecursive(tag, level, e -> {
            e.moveTo(to.x, to.y, to.z, e.getYRot(), 0);
            return level.tryAddFreshEntityWithPassengers(e) ? e : null;
        });
        if (back != null && seat != null) SeatBlock.sitDown(level, seat, back);
    }

    record Driver(Mob mob, BlockPos seat, ItemStack hat) {

        void board(TrainRec train, ServerSubLevel sub) {
            train.crewed = true;
            train.seat = seat.subtract(Dock.corner(sub)).asLong();
            train.hat = hat.isEmpty() ? new CompoundTag() : (CompoundTag) hat.save(mob.registryAccess());
            take(train, mob);
        }
    }

    static ItemStack hat(TrainRec train, Level level) {
        return train.hat.isEmpty() ? train.crewed ? new ItemStack(KreiatDispatch.HAT.get()) : ItemStack.EMPTY
                : ItemStack.parseOptional(level.registryAccess(), train.hat);
    }

    private static void quit(ServerPlayer player, TrainRec t) throws CommandSyntaxException {
        var train = Loco.train(t.train);
        var sub = Loco.body(train);
        if (sub == null) return;
        if (Math.abs(train.speed()) > 0.001) throw Commands.fail("moving", t.name);
        BlockPos seat = Loco.seat(sub);
        ItemStack hat = hat(t, player.level());
        Loco.dismissAll(sub);
        release(player.serverLevel(), t, player.position(), seat);
        t.crewed = false;
        t.hat = new CompoundTag();
        if (!player.isCreative() || !player.getInventory().contains(hat)) {
            player.getInventory().placeItemBackInInventory(hat);
        }
        DispatchData.get(player.server).setDirty();
    }

    static void fire(ServerPlayer player, TrainRec train) throws CommandSyntaxException {
        ItemStack hat = hat(train, player.level());
        CompoundTag was = train.hat;
        train.hat = new CompoundTag();
        try {
            Commands.fire(player.serverLevel(), train);
        } catch (CommandSyntaxException error) {
            train.hat = was;
            throw error;
        }
        if (!player.isCreative() || !player.getInventory().contains(hat)) {
            player.getInventory().placeItemBackInInventory(hat);
        }
    }

    static boolean cap(ServerPlayer player, Entity entity, ItemStack stack) {
        if (!Hat.is(stack.getItem()) || !drives(entity) || !(entity.getVehicle() instanceof SeatEntity seatEntity)) {
            return false;
        }
        if (!(Sable.HELPER.getContaining(entity.level(), seatEntity.blockPosition()) instanceof ServerSubLevel sub)) {
            return false;
        }
        DispatchData data = DispatchData.get(player.server);
        for (var x : SableTrainRegistry.all()) {
            if (Loco.body(x) == sub) {
                try {
                    String why = Loco.unfit(sub);
                    if (why != null) throw Commands.fail(why.equals("no_controller") ? "cap_car" : why);
                    Driver who = new Driver((Mob) entity, seatEntity.blockPosition().immutable(),
                            stack.copyWithCount(1));
                    TrainRec train = Service.rec(x.id());
                    if (train == null) {
                        train = Fleet.hire(player, data, x, who);
                    } else {
                        if (!train.owner.equals(player.getUUID())) throw Commands.fail("not_yours_car");
                        if (Loco.manned(sub)) throw Commands.fail("cap_twice");
                        release(player.serverLevel(), train, player.position());
                        if (!train.hat.isEmpty()) {
                            player.getInventory().placeItemBackInInventory(hat(train, player.level()));
                        }
                        who.board(train, sub);
                        Loco.ensureMachinist(x, sub);
                    }
                    data.setDirty();
                    stack.consume(1, player);
                    player.level().playSound(null, player.blockPosition(), SoundEvents.ARMOR_EQUIP_LEATHER.value(),
                            SoundSource.NEUTRAL, 1, 1);
                    player.displayClientMessage(Component.translatable("kreiat_dispatch.cap.on", train.name), true);
                } catch (CommandSyntaxException error) {
                    player.displayClientMessage(ComponentUtils.fromMessage(error.getRawMessage()), true);
                }
                return true;
            }
        }
        return false;
    }

    private static Animal led(Player player) {
        for (Animal a : player.level().getEntitiesOfClass(Animal.class, player.getBoundingBox().inflate(10),
                a -> a.getLeashHolder() == player && fits(a))) {
            return a;
        }
        return null;
    }

    static boolean touch(ServerPlayer player, TrainRec train, Machinist machinist) {
        ServerLevel level = player.serverLevel();
        ItemStack held = player.getMainHandItem();
        boolean mine = train.owner.equals(player.getUUID());
        Animal animal = mine ? led(player) : null;
        if (animal != null) {
            Component name = animal.getDisplayName();
            release(level, train, player.position());
            take(train, animal);
            machinist.look(look(train));
            DispatchData.get(player.server).setDirty();
            player.displayClientMessage(Component.translatable("kreiat_dispatch.guest.taken", name), true);
            return true;
        }
        if (mine && player.isShiftKeyDown() && (held.isEmpty() || Hat.is(held.getItem()))) {
            String name = train.name;
            try {
                quit(player, train);
                player.displayClientMessage(Component.translatable("kreiat_dispatch.cap.off", name), true);
            } catch (CommandSyntaxException error) {
                player.displayClientMessage(ComponentUtils.fromMessage(error.getRawMessage()), true);
            }
            return true;
        }
        if (!mine || !Hat.is(held.getItem()) || ItemStack.isSameItem(held, hat(train, level))) return false;
        ItemStack old = hat(train, level);
        train.hat = (CompoundTag) held.copyWithCount(1).save(level.registryAccess());
        held.consume(1, player);
        if (!old.isEmpty() && !player.isCreative()) player.getInventory().placeItemBackInInventory(old);
        machinist.wear(hat(train, level));
        DispatchData.get(player.server).setDirty();
        return true;
    }
}
