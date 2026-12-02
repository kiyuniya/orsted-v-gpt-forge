package ru.kiyuniya.orsted.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.items.ItemStackHandler;
import ru.kiyuniya.orsted.data.OrstedConfig;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedReaction;

import java.util.List;

/**
 * Небольшая автономная рыбалка. Орстед ищет берег, ждёт поклёвку и получает настоящий
 * ванильный улов из fishing loot table с учётом Luck of the Sea на удочке.
 */
public final class OrstedFishingSystem {
    private final OrstedEntity orsted;
    private BlockPos waterTarget;
    private BlockPos shoreTarget;
    private int waitTicks;
    private int searchCooldown;
    private int castCooldown;
    private boolean active;
    private int equippedRodSlot = -1;
    private ItemStack stowedMainHand = ItemStack.EMPTY;
    private boolean swappedRodIntoHand;

    public OrstedFishingSystem(OrstedEntity orsted) {
        this.orsted = orsted;
    }

    public boolean isActive() {
        return active;
    }

    public void cancel() {
        restoreFishingRod();
        waterTarget = null;
        shoreTarget = null;
        waitTicks = 0;
        active = false;
    }

    public boolean tick(ServerLevel level) {
        if (!OrstedConfig.ENABLE_AUTONOMOUS_FISHING.get()
                || !OrstedConfig.ENABLE_HUNGER.get() || countStoredFood() >= 6) {
            cancel();
            return false;
        }

        ItemStack rod = findFishingRod();
        if (rod.isEmpty()) {
            cancel();
            return false;
        }

        if (castCooldown > 0 && !active) {
            castCooldown--;
            return false;
        }

        if (active && (!isValidWater(level, waterTarget) || !level.hasChunkAt(shoreTarget))) {
            cancel();
            searchCooldown = 100;
            return false;
        }

        if (!active) {
            if (searchCooldown > 0) {
                searchCooldown--;
                return false;
            }
            FishingSpot spot = findFishingSpot(level);
            if (spot == null) {
                searchCooldown = 100;
                return false;
            }
            waterTarget = spot.water();
            shoreTarget = spot.shore();
            active = true;
            equipRodForFishing();
            waitTicks = -1;
        }

        orsted.setPlayerLikeRunning(false);
        orsted.getLookControl().setLookAt(waterTarget.getX() + 0.5D,
                waterTarget.getY() + 0.45D, waterTarget.getZ() + 0.5D);

        if (orsted.distanceToSqr(Vec3.atCenterOf(shoreTarget)) > 4.0D) {
            if (orsted.getNavigation().isDone()) {
                orsted.getNavigation().moveTo(shoreTarget.getX() + 0.5D,
                        shoreTarget.getY(), shoreTarget.getZ() + 0.5D, 0.9D);
            }
            return true;
        }

        orsted.getNavigation().stop();
        if (waitTicks < 0) {
            int lure = rod.getEnchantmentLevel(net.minecraft.world.item.enchantment.Enchantments.FISHING_SPEED);
            waitTicks = Math.max(50, 180 + orsted.getRandom().nextInt(180) - lure * 25);
            orsted.swing(getFishingHand());
            orsted.setReactionFromAwareness(OrstedReaction.INTERESTED, 24);
            return true;
        }

        if (waitTicks-- > 0) return true;

        catchFish(level, rod);
        restoreFishingRod();
        active = false;
        waterTarget = null;
        shoreTarget = null;
        castCooldown = 80 + orsted.getRandom().nextInt(100);
        return false;
    }

    private void catchFish(ServerLevel level, ItemStack rod) {
        int luck = rod.getEnchantmentLevel(net.minecraft.world.item.enchantment.Enchantments.FISHING_LUCK);
        LootTable table = level.getServer().getLootData().getLootTable(BuiltInLootTables.FISHING);
        LootParams params = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(waterTarget))
                .withParameter(LootContextParams.TOOL, rod.copy())
                .withLuck(luck)
                .create(LootContextParamSets.FISHING);

        List<ItemStack> catches = table.getRandomItems(params);
        int caught = 0;
        for (ItemStack stack : catches) {
            if (stack.isEmpty()) continue;
            ItemStack copy = stack.copy();
            if (!orsted.storeItemFromWork(copy)) {
                Block.popResource(level, waterTarget, stack.copy());
            } else {
                caught += stack.getCount();
            }
        }

        rod.hurt(1, orsted.getRandom(), null);
        if (rod.isEmpty()) {
            // Удочка сломалась: больше не пытаемся рыбачить, пока не найдём новую.
            cancel();
        }
        level.playSound(null, waterTarget, SoundEvents.FISHING_BOBBER_SPLASH,
                SoundSource.NEUTRAL, 0.55F, 0.9F + orsted.getRandom().nextFloat() * 0.2F);
        orsted.swing(getFishingHand());
        if (caught > 0) {
            orsted.setReactionFromAwareness(OrstedReaction.RELIEVED, 26);
        }
    }


    /** Временно берёт удочку в основную руку, сохраняя прежний предмет до конца рыбалки. */
    private void equipRodForFishing() {
        if (orsted.getItemBySlot(EquipmentSlot.MAINHAND).is(Items.FISHING_ROD)
                || orsted.getItemBySlot(EquipmentSlot.OFFHAND).is(Items.FISHING_ROD)) return;

        ItemStackHandler inventory = orsted.getInventory();
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            if (!inventory.getStackInSlot(slot).is(Items.FISHING_ROD)) continue;
            ItemStack rod = inventory.extractItem(slot, 1, false);
            if (rod.isEmpty()) return;

            equippedRodSlot = slot;
            stowedMainHand = orsted.getItemBySlot(EquipmentSlot.MAINHAND);
            orsted.setItemSlot(EquipmentSlot.MAINHAND, rod);
            swappedRodIntoHand = true;
            return;
        }
    }

    private InteractionHand getFishingHand() {
        return orsted.getItemBySlot(EquipmentSlot.OFFHAND).is(Items.FISHING_ROD)
                ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
    }

    private void restoreFishingRod() {
        if (!swappedRodIntoHand) return;
        ItemStack held = orsted.getItemBySlot(EquipmentSlot.MAINHAND);
        if (held.is(Items.FISHING_ROD)) {
            ItemStack remainder = orsted.getInventory().insertItem(equippedRodSlot, held.copy(), false);
            if (!remainder.isEmpty()) orsted.spawnAtLocation(remainder);
            orsted.setItemSlot(EquipmentSlot.MAINHAND, stowedMainHand);
        } else if (!stowedMainHand.isEmpty()) {
            // Боевое поведение могло уже заменить удочку оружием — не затираем новое оружие.
            if (!orsted.storeItemFromWork(stowedMainHand.copy())) orsted.spawnAtLocation(stowedMainHand.copy());
        }
        stowedMainHand = ItemStack.EMPTY;
        equippedRodSlot = -1;
        swappedRodIntoHand = false;
    }

    private FishingSpot findFishingSpot(ServerLevel level) {
        BlockPos origin = orsted.blockPosition();
        FishingSpot best = null;
        double bestDistance = Double.MAX_VALUE;

        for (int dx = -16; dx <= 16; dx++) {
            for (int dy = -4; dy <= 4; dy++) {
                for (int dz = -16; dz <= 16; dz++) {
                    BlockPos water = origin.offset(dx, dy, dz);
                    if (!isValidWater(level, water)) continue;

                    for (Direction direction : Direction.Plane.HORIZONTAL) {
                        BlockPos shore = water.relative(direction);
                        if (!level.hasChunkAt(shore) || !level.hasChunkAt(shore.below())
                                || !level.getBlockState(shore.below()).blocksMotion()
                                || !level.getFluidState(shore).isEmpty()
                                || !level.getFluidState(shore.above()).isEmpty()
                                || !level.getBlockState(shore).getCollisionShape(level, shore).isEmpty()
                                || !level.getBlockState(shore.above()).getCollisionShape(level, shore.above()).isEmpty()) {
                            continue;
                        }
                        double distance = origin.distSqr(shore);
                        if (distance < bestDistance) {
                            bestDistance = distance;
                            best = new FishingSpot(water.immutable(), shore.immutable());
                        }
                    }
                }
            }
        }
        return best;
    }

    private boolean isValidWater(ServerLevel level, BlockPos water) {
        if (water == null || !level.hasChunkAt(water) || !level.hasChunkAt(water.above())) return false;
        if (!level.getFluidState(water).is(FluidTags.WATER)
                || !level.getBlockState(water.above()).isAir()) return false;

        int waterCount = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos around = water.offset(dx, 0, dz);
                if (level.hasChunkAt(around) && level.getFluidState(around).is(FluidTags.WATER)) {
                    waterCount++;
                }
            }
        }
        return waterCount >= 5;
    }

    private ItemStack findFishingRod() {
        ItemStack mainHand = orsted.getItemBySlot(EquipmentSlot.MAINHAND);
        if (mainHand.is(Items.FISHING_ROD)) return mainHand;
        ItemStack offHand = orsted.getItemBySlot(EquipmentSlot.OFFHAND);
        if (offHand.is(Items.FISHING_ROD)) return offHand;

        ItemStackHandler inventory = orsted.getInventory();
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (stack.is(Items.FISHING_ROD)) return stack;
        }
        return ItemStack.EMPTY;
    }

    private int countStoredFood() {
        int count = 0;
        ItemStackHandler inventory = orsted.getInventory();
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (stack.isEdible()) count += stack.getCount();
        }
        return count;
    }

    private record FishingSpot(BlockPos water, BlockPos shore) {
    }
}
