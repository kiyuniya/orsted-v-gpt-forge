package ru.kiyuniya.orsted.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.Container;
import ru.kiyuniya.orsted.data.OrstedConfig;
import ru.kiyuniya.orsted.entity.OrstedEntity;

import java.util.EnumSet;

/** Необязательный поиск еды в обычных сундуках; выключен в конфигурации по умолчанию. */
public final class SearchChestForFoodGoal extends Goal {
    private final OrstedEntity orsted;
    private BlockPos targetPos;
    private int retryDelay;

    public SearchChestForFoodGoal(OrstedEntity orsted) {
        this.orsted = orsted;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!OrstedConfig.ENABLE_HUNGER.get() || !OrstedConfig.ALLOW_CHEST_FOOD_SEARCH.get()
                || orsted.getFoodLevel() > 8 || orsted.hasFoodInInventory()) {
            return false;
        }
        if (retryDelay > 0) {
            retryDelay--;
            return false;
        }

        BlockPos origin = orsted.blockPosition();
        double bestDistance = Double.MAX_VALUE;
        BlockPos best = null;
        for (int dx = -12; dx <= 12; dx++) {
            for (int dz = -12; dz <= 12; dz++) {
                for (int dy = -4; dy <= 4; dy++) {
                    BlockPos candidate = origin.offset(dx, dy, dz);
                    if (!orsted.level().hasChunkAt(candidate)) {
                        continue;
                    }
                    if (!orsted.level().getBlockState(candidate).is(Blocks.CHEST)
                            && !orsted.level().getBlockState(candidate).is(Blocks.TRAPPED_CHEST)) {
                        continue;
                    }
                    BlockEntity blockEntity = orsted.level().getBlockEntity(candidate);
                    if (!(blockEntity instanceof Container container) || !containsFood(container)) {
                        continue;
                    }
                    double distance = origin.distSqr(candidate);
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = candidate.immutable();
                    }
                }
            }
        }
        targetPos = best;
        retryDelay = 100;
        return targetPos != null;
    }

    @Override
    public boolean canContinueToUse() {
        if (targetPos == null || orsted.getFoodLevel() > 12 || orsted.hasFoodInInventory()) {
            return false;
        }
        if (!orsted.level().hasChunkAt(targetPos)) {
            return false;
        }
        BlockEntity blockEntity = orsted.level().getBlockEntity(targetPos);
        return blockEntity instanceof Container container && containsFood(container)
                && orsted.distanceToSqr(targetPos.getX() + 0.5D, targetPos.getY() + 0.5D,
                targetPos.getZ() + 0.5D) <= 324.0D;
    }

    @Override
    public void start() {
        if (targetPos != null) {
            orsted.getNavigation().moveTo(targetPos.getX() + 0.5D,
                    targetPos.getY(), targetPos.getZ() + 0.5D, 0.85D);
        }
    }

    @Override
    public void tick() {
        if (targetPos == null) {
            return;
        }
        orsted.getLookControl().setLookAt(targetPos.getX() + 0.5D,
                targetPos.getY() + 0.5D, targetPos.getZ() + 0.5D);
        if (orsted.distanceToSqr(targetPos.getX() + 0.5D, targetPos.getY() + 0.5D,
                targetPos.getZ() + 0.5D) <= 4.0D) {
            BlockEntity blockEntity = orsted.level().getBlockEntity(targetPos);
            if (blockEntity instanceof Container container) {
                takeOneFood(container);
            }
        } else if (orsted.getNavigation().isDone()) {
            orsted.getNavigation().moveTo(targetPos.getX() + 0.5D,
                    targetPos.getY(), targetPos.getZ() + 0.5D, 0.85D);
        }
    }

    @Override
    public void stop() {
        targetPos = null;
        retryDelay = 200;
        orsted.getNavigation().stop();
    }

    private boolean takeOneFood(Container container) {
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stored = container.getItem(slot);
            if (stored.isEdible()) {
                ItemStack food = container.removeItem(slot, 1);
                if (!food.isEmpty()) {
                    if (orsted.eatFood(food)) {
                        container.setChanged();
                        return true;
                    }
                    container.setItem(slot, food);
                    container.setChanged();
                }
            }
        }
        return false;
    }

    private static boolean containsFood(Container container) {
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            if (container.getItem(slot).isEdible()) {
                return true;
            }
        }
        return false;
    }
}
