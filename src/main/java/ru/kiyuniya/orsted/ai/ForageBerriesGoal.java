package ru.kiyuniya.orsted.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import ru.kiyuniya.orsted.entity.OrstedEntity;

import java.util.EnumSet;

/** Ненасильственный поиск еды: Орстед собирает созревшие ягоды поблизости. */
public final class ForageBerriesGoal extends Goal {
    private final OrstedEntity orsted;
    private BlockPos target;
    private int cooldown;

    public ForageBerriesGoal(OrstedEntity orsted) {
        this.orsted = orsted;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!ru.kiyuniya.orsted.data.OrstedConfig.ENABLE_HUNGER.get()
                || orsted.getFoodLevel() > 12 || orsted.hasFoodInInventory()) {
            return false;
        }
        if (cooldown > 0) {
            cooldown--;
            return false;
        }

        BlockPos origin = orsted.blockPosition();
        BlockPos nearest = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -12; dx <= 12; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -12; dz <= 12; dz++) {
                    BlockPos candidate = origin.offset(dx, dy, dz);
                    if (!orsted.level().hasChunkAt(candidate)) {
                        continue;
                    }
                    BlockState state = orsted.level().getBlockState(candidate);
                    if (!(state.getBlock() instanceof SweetBerryBushBlock)
                            || state.getValue(SweetBerryBushBlock.AGE) < 2) {
                        continue;
                    }
                    double distance = origin.distSqr(candidate);
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        nearest = candidate.immutable();
                    }
                }
            }
        }
        target = nearest;
        cooldown = 80;
        return target != null;
    }

    @Override
    public boolean canContinueToUse() {
        if (target == null || orsted.getFoodLevel() > 15 || orsted.hasFoodInInventory()
                || !orsted.level().hasChunkAt(target)) {
            return false;
        }
        BlockState state = orsted.level().getBlockState(target);
        return state.getBlock() instanceof SweetBerryBushBlock
                && state.getValue(SweetBerryBushBlock.AGE) >= 2
                && orsted.distanceToSqr(target.getX() + 0.5D, target.getY() + 0.5D,
                target.getZ() + 0.5D) <= 256.0D;
    }

    @Override
    public void start() {
        if (target != null) {
            orsted.getNavigation().moveTo(target.getX() + 0.5D,
                    target.getY(), target.getZ() + 0.5D, 0.9D);
        }
    }

    @Override
    public void tick() {
        if (target == null || !orsted.level().hasChunkAt(target)) {
            return;
        }
        orsted.getLookControl().setLookAt(target.getX() + 0.5D,
                target.getY() + 0.5D, target.getZ() + 0.5D);
        if (orsted.distanceToSqr(target.getX() + 0.5D, target.getY() + 0.5D,
                target.getZ() + 0.5D) <= 3.0D) {
            BlockState state = orsted.level().getBlockState(target);
            if (state.getBlock() instanceof SweetBerryBushBlock) {
                int age = state.getValue(SweetBerryBushBlock.AGE);
                if (age >= 2) {
                    int amount = age >= 3 ? 2 : 1;
                    orsted.level().setBlock(target,
                            state.setValue(SweetBerryBushBlock.AGE, 1), 3);
                    Block.popResource(orsted.level(), target, new ItemStack(Items.SWEET_BERRIES, amount));
                }
            }
            target = null;
            orsted.getNavigation().stop();
        } else if (orsted.getNavigation().isDone()) {
            orsted.getNavigation().moveTo(target.getX() + 0.5D,
                    target.getY(), target.getZ() + 0.5D, 0.9D);
        }
    }

    @Override
    public void stop() {
        target = null;
        cooldown = Math.max(cooldown, 120);
        orsted.getNavigation().stop();
    }
}
