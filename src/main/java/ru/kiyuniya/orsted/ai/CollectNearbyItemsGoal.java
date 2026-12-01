package ru.kiyuniya.orsted.ai;

import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import ru.kiyuniya.orsted.entity.OrstedEntity;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;

/** Подбирает выпавшие предметы и переносит их в личное хранилище. */
public final class CollectNearbyItemsGoal extends Goal {
    private final OrstedEntity orsted;
    private ItemEntity target;

    public CollectNearbyItemsGoal(OrstedEntity orsted) {
        this.orsted = orsted;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        List<ItemEntity> items = orsted.level().getEntitiesOfClass(ItemEntity.class,
                new AABB(orsted.blockPosition()).inflate(8.0D),
                item -> item.isAlive() && orsted.canStoreItem(item.getItem()));
        target = items.stream()
                .min(Comparator.comparingDouble(orsted::distanceToSqr))
                .orElse(null);
        return target != null;
    }

    @Override
    public boolean canContinueToUse() {
        return target != null && target.isAlive()
                && orsted.distanceToSqr(target) <= 144.0D
                && orsted.canStoreItem(target.getItem());
    }

    @Override
    public void start() {
        if (target != null) {
            orsted.getNavigation().moveTo(target, 0.95D);
        }
    }

    @Override
    public void tick() {
        if (target == null || !target.isAlive()) {
            return;
        }
        orsted.getLookControl().setLookAt(target, 25.0F, 25.0F);
        if (orsted.distanceToSqr(target) <= 2.25D) {
            orsted.collectGroundItem(target);
        } else if (orsted.getNavigation().isDone()) {
            orsted.getNavigation().moveTo(target, 0.95D);
        }
    }

    @Override
    public void stop() {
        target = null;
        orsted.getNavigation().stop();
    }
}
