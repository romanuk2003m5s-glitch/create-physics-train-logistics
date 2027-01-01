package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.ScheduleConductor;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.*;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

public final class Machinist extends PathfinderMob {

    public Machinist(EntityType<? extends Machinist> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        setSilent(true);
    }

    private static final EntityDataAccessor<Integer> LIFT = SynchedEntityData.defineId(Machinist.class,
            EntityDataSerializers.INT);

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(LIFT, 0);
        builder.define(OUTFIT, MACHINIST);
        builder.define(LOOK, new CompoundTag());
    }

    public int lift() {
        return entityData.get(LIFT);
    }

    void lift(int blocks) {
        entityData.set(LIFT, blocks);
    }

    public static final int MACHINIST = 0, DISPATCHER = 1;
    private static final EntityDataAccessor<Integer> OUTFIT = SynchedEntityData.defineId(Machinist.class,
            EntityDataSerializers.INT);

    public int outfit() {
        return entityData.get(OUTFIT);
    }

    public void outfit(int o) {
        entityData.set(OUTFIT, o);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("Outfit", outfit());
        tag.put("Look", look());
        if (!kept.isEmpty()) tag.put("Kept", kept);
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        entityData.set(OUTFIT, tag.getInt("Outfit"));
        entityData.set(LOOK, tag.getCompound("Look"));
        kept = tag.getCompound("Kept");
    }

    private CompoundTag kept = new CompoundTag();
    private int loose;

    CompoundTag kept() {
        return kept;
    }

    void hire(CompoundTag who, CompoundTag look) {
        kept = who;
        entityData.set(OUTFIT, DISPATCHER);
        look(look);
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide || tickCount % 10 != 0) return;
        if (outfit() != DISPATCHER) {
            if (isPassenger()) {
                loose = 0;
            } else if (++loose > 4) discard();
            return;
        }
        if (isPassenger() && !Desk.tickers(level(), getVehicle().blockPosition()).isEmpty()) {
            loose = 0;
            return;
        }

        if (++loose > 2) Desk.fire(this, position());
    }

    private static final EntityDataAccessor<CompoundTag> LOOK = SynchedEntityData.defineId(Machinist.class,
            EntityDataSerializers.COMPOUND_TAG);

    public CompoundTag look() {
        return entityData.get(LOOK);
    }

    void look(CompoundTag tag) {
        if (!tag.equals(look())) entityData.set(LOOK, tag);
    }

    void wear(ItemStack hat) {
        var on = EquipmentSlot.HEAD;
        if (ItemStack.matches(getItemBySlot(on), hat)) return;
        setItemSlot(on, hat);
        setDropChance(on, 0);
    }

    static AttributeSupplier.Builder attributes() {
        return Mob.createMobAttributes().add(Attributes.MAX_HEALTH, 20).add(Attributes.MOVEMENT_SPEED, 0.3);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        return source.is(DamageTypeTags.BYPASSES_INVULNERABILITY) && super.hurt(source, amount);
    }

    /**
     * The seat unloads together with the wagon, and Loconautics takes it for a dismissal: it drops the schedule as an
     * item. Clear the driver mark for the moment of getting off.
     */
    @Override
    public void removeVehicle() {
        var data = getPersistentData();
        boolean hat = data.contains(ScheduleConductor.TRAIN_HAT);
        data.remove(ScheduleConductor.TRAIN_HAT);
        super.removeVehicle();
        if (hat) data.putBoolean(ScheduleConductor.TRAIN_HAT, true);
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public boolean removeWhenFarAway(double distance) {
        return false;
    }

    @Override
    public boolean canBeLeashed() {
        return false;
    }

    @Override
    public boolean isPersistenceRequired() {
        return true;
    }

    @Override
    protected boolean canRide(Entity vehicle) {
        return true;
    }

    @Override
    @SuppressWarnings("deprecation")
    public boolean canBeAffected(MobEffectInstance effect) {
        return false;
    }

    @Override
    public boolean canAttack(LivingEntity target) {
        return false;
    }

    @Override
    public boolean canBeSeenAsEnemy() {
        return false;
    }

    @Override
    protected boolean shouldDropLoot() {
        return false;
    }

    @Override
    public boolean isAlwaysTicking() {
        return false;
    }

    @Override
    public boolean skipAttackInteraction(Entity attacker) {
        return attacker instanceof Player;
    }
}
