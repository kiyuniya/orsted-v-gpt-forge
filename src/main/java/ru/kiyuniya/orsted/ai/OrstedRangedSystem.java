package ru.kiyuniya.orsted.ai;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.phys.Vec3;
import ru.kiyuniya.orsted.entity.OrstedEntity;

/**
 * Стрельба из лука и арбалета: натяжка, прицеливание и выстрел, как у игрока.
 * Стрелы берутся из инвентаря Орстеда и расходуются. Работает только на сервере.
 */
public final class OrstedRangedSystem {
    /** Столько тиков натягивается лук до полной силы (как у игрока). */
    private static final int BOW_DRAW_TICKS = 20;

    private final OrstedEntity orsted;
    private int cooldown;

    public OrstedRangedSystem(OrstedEntity orsted) {
        this.orsted = orsted;
    }

    public boolean isHoldingRanged() {
        return OrstedEntity.isRangedWeapon(orsted.getMainHandItem());
    }

    /**
     * Один тик стрельбы по цели.
     *
     * @return true, если Орстед сейчас целится/заряжает и стоит держать позицию
     */
    public boolean tick(LivingEntity target) {
        if (cooldown > 0) cooldown--;
        ItemStack weapon = orsted.getMainHandItem();
        if (!OrstedEntity.isRangedWeapon(weapon)) return false;

        boolean lineOfSight = orsted.hasLineOfSight(target);
        if (weapon.getItem() instanceof CrossbowItem) {
            return tickCrossbow(weapon, target, lineOfSight);
        }
        return tickBow(weapon, target, lineOfSight);
    }

    private boolean tickBow(ItemStack weapon, LivingEntity target, boolean lineOfSight) {
        if (!orsted.hasAmmo()) {
            if (orsted.isUsingItem()) orsted.stopUsingItem();
            return false;
        }
        if (!orsted.isUsingItem()) {
            if (cooldown <= 0 && lineOfSight) orsted.startUsingItem(InteractionHand.MAIN_HAND);
            return true;
        }
        if (orsted.getUsedItemHand() != InteractionHand.MAIN_HAND) return false;
        if (!lineOfSight) {
            // Цель скрылась — опускаем лук, как сделал бы игрок.
            orsted.stopUsingItem();
            return false;
        }
        aimAt(target, 0.0D);
        if (orsted.getTicksUsingItem() >= BOW_DRAW_TICKS) {
            shootArrow(weapon, target);
            orsted.stopUsingItem();
            cooldown = 6;
        }
        return true;
    }

    private void shootArrow(ItemStack weapon, LivingEntity target) {
        int slot = orsted.findAmmoSlot();
        if (slot < 0) return;
        ItemStack ammo = orsted.getInventory().getStackInSlot(slot);
        AbstractArrow arrow = ProjectileUtil.getMobArrow(orsted, ammo, 1.0F);
        if (weapon.getItem() instanceof ProjectileWeaponItem projectileWeapon) {
            arrow = projectileWeapon.customArrow(arrow);
        }

        double dx = target.getX() - orsted.getX();
        double dy = target.getY(0.3333333333333333D) - arrow.getY();
        double dz = target.getZ() - orsted.getZ();
        double flat = Math.sqrt(dx * dx + dz * dz);
        arrow.shoot(dx, dy + flat * 0.2D, dz, 1.6F, 3.0F);

        orsted.playSound(SoundEvents.ARROW_SHOOT, 1.0F,
                1.0F / (orsted.getRandom().nextFloat() * 0.4F + 0.8F));
        orsted.level().addFreshEntity(arrow);

        ammo.shrink(1);
        if (ammo.isEmpty()) orsted.getInventory().setStackInSlot(slot, ItemStack.EMPTY);
        orsted.applyExertion(0.05F);
    }

    private boolean tickCrossbow(ItemStack weapon, LivingEntity target, boolean lineOfSight) {
        if (CrossbowItem.isCharged(weapon)) {
            if (orsted.isUsingItem()) orsted.stopUsingItem();
            if (cooldown <= 0 && lineOfSight) {
                // Арбалет стреляет вдоль взгляда, поэтому сначала точно наводимся (с поправкой на падение болта).
                aimAt(target, 0.1D);
                CrossbowItem.performShooting(orsted.level(), orsted, InteractionHand.MAIN_HAND,
                        weapon, 1.6F, 2.0F);
                cooldown = 10;
            }
            return true;
        }
        if (!orsted.hasAmmo()) return false;
        if (!orsted.isUsingItem()) {
            if (cooldown <= 0) orsted.startUsingItem(InteractionHand.MAIN_HAND);
            return true;
        }
        if (orsted.getTicksUsingItem() >= CrossbowItem.getChargeDuration(weapon) + 1) {
            // Вызывает штатную зарядку арбалета; стрела берётся через OrstedEntity#getProjectile.
            orsted.releaseUsingItem();
            cleanEmptyAmmoSlots();
        }
        return true;
    }

    private void cleanEmptyAmmoSlots() {
        for (int slot = 0; slot < orsted.getInventory().getSlots(); slot++) {
            ItemStack stack = orsted.getInventory().getStackInSlot(slot);
            if (stack.isEmpty() && stack != ItemStack.EMPTY) {
                orsted.getInventory().setStackInSlot(slot, ItemStack.EMPTY);
            }
        }
    }

    private void aimAt(LivingEntity target, double arcPerBlock) {
        double flat = Math.sqrt(orsted.distanceToSqr(target.getX(), orsted.getY(), target.getZ()));
        Vec3 aim = target.position().add(0.0D, target.getBbHeight() * 0.6D + flat * arcPerBlock, 0.0D);
        orsted.lookAt(EntityAnchorArgument.Anchor.EYES, aim);
    }
}
