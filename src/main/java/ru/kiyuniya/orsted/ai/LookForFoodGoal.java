package ru.kiyuniya.orsted.ai;

import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;

/** Ищет выпавшие съедобные предметы, когда запас еды NPC опустился. */
public final class LookForFoodGoal extends Goal {
    private final OrstedEntity orsted;
    private ItemEntity target;

    public LookForFoodGoal(OrstedEntity orsted) {
        this.orsted = orsted;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!ru.kiyuniya.orsted.data.OrstedConfig.ENABLE_HUNGER.get()
                || orsted.getFoodLevel() >= 16 || orsted.hasFoodInInventory()) {
            return false;
        }
        List<ItemEntity> candidates = orsted.level().getEntitiesOfClass(ItemEntity.class,
                new AABB(orsted.blockPosition()).inflate(10.0D),
                item -> item.isAlive() && item.getItem().isEdible());
        target = candidates.stream().min(Comparator.comparingDouble(item -> orsted.distanceToSqr(item))).orElse(null);
        return target != null;
    }

    @Override
    public boolean canContinueToUse() {
        return target != null && target.isAlive() && orsted.getFoodLevel() < 20
                && orsted.distanceToSqr(target) <= 256.0D && !orsted.hasFoodInInventory();
    }

    @Override
    public void start() {
        if (target != null) {
            orsted.getNavigation().moveTo(target, 1.05D);
        }
    }

    @Override
    public void tick() {
        if (target == null || !target.isAlive()) {
            return;
        }
        orsted.getLookControl().setLookAt(target, 25.0F, 25.0F);
        if (orsted.distanceToSqr(target) <= 2.0D) {
            orsted.consumeGroundFood(target);
        } else if (orsted.getNavigation().isDone()) {
            orsted.getNavigation().moveTo(target, 1.05D);
        }
    }

    @Override
    public void stop() {
        target = null;
        orsted.getNavigation().stop();
    }
}
