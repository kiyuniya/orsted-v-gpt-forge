package ru.kiyuniya.orsted.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.items.ItemStackHandler;
import ru.kiyuniya.orsted.data.OrstedWorldMemory;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedMode;
import ru.kiyuniya.orsted.entity.OrstedReaction;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;

/**
 * Самостоятельный режим: подбирает ресурсы, делает простые заготовки,
 * собирает готовый результат печей и берёт нужные припасы из безопасных контейнеров.
 *
 * Сбор ограничен природными блоками. Постройки защищаются сохранённой памятью блоков
 * игрока и дополнительной проверкой характерных элементов жилых зон.
 */
public final class OrstedIndependentWorkGoal extends Goal {
    private final OrstedEntity orsted;
    private ItemEntity targetItem;
    private BlockPos targetBlock;
    private BlockPos targetContainer;
    private int mineTicks;
    private int requiredMineTicks;
    private int repathTicks;
    private int idleCooldown;
    private int interruptTicks;
    private int localTicks;
    private boolean quietZone;
    private boolean busy;

    public OrstedIndependentWorkGoal(OrstedEntity orsted) {
        this.orsted = orsted;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK, Flag.JUMP));
    }

    @Override
    public boolean canUse() {
        return orsted.isTame() && orsted.getMode() == OrstedMode.AUTONOMOUS;
    }

    @Override
    public boolean canContinueToUse() {
        return orsted.isAlive() && orsted.getMode() == OrstedMode.AUTONOMOUS;
    }

    @Override
    public void start() {
        clearTargets();
        idleCooldown = 0;
    }

    @Override
    public void tick() {
        if (interruptTicks > 0 || orsted.getActivityInterruptTicks() > 0) {
            if (interruptTicks > 0) interruptTicks--;
            busy = false;
            orsted.getNavigation().stop();
            return;
        }

        if (orsted.level().isClientSide || !(orsted.level() instanceof ServerLevel level)) return;
        localTicks++;
        if (localTicks % 20 == 0) {
            quietZone = OrstedContext.shouldStayQuiet(level, orsted.blockPosition());
            orsted.setPlayerLikeCrouching(quietZone);
            if (quietZone) orsted.setPlayerLikeRunning(false);
        }

        // Проверяем реальные рецепты Minecraft на собственном хранилище, не открывая меню игрока.
        if (localTicks % 100 == 0 && OrstedCraftingSystem.craftOne(orsted, level)) {
            busy = true;
            return;
        }
        // Резервный безопасный набор простых заготовок, если модпак меняет рецепты.
        if (localTicks % 40 == 0) craftBasicMaterials();

        if (targetItem != null && !targetItem.isAlive()) targetItem = null;
        if (targetBlock != null && !isStillValidResource(level, targetBlock)) {
            targetBlock = null;
            mineTicks = 0;
            busy = false;
        }

        if (targetItem != null) {
            handleItemPickup();
            return;
        }
        if (targetContainer != null) {
            handleContainer(level);
            return;
        }
        if (targetBlock != null) {
            handleMining(level);
            return;
        }

        busy = false;
        if (idleCooldown > 0) {
            idleCooldown--;
            return;
        }

        // Сначала подбирает выпавшее полезное, затем проверяет контейнеры и ресурсы.
        targetItem = findUsefulGroundItem();
        if (targetItem != null) {
            moveTo(targetItem, 1.0D);
            return;
        }

        targetContainer = findUsefulContainer(level);
        if (targetContainer != null) {
            moveTo(targetContainer, 0.9D);
            return;
        }

        targetBlock = findNaturalResource(level);
        if (targetBlock != null) {
            BlockState state = level.getBlockState(targetBlock);
            float hardness = state.getDestroySpeed(level, targetBlock);
            ItemStack tool = getMiningTool(state);
            float speed = Math.max(0.5F, tool.getDestroySpeed(state));
            requiredMineTicks = Math.max(12, Math.min(160, (int) Math.ceil(hardness * 30.0F / speed)));
            moveTo(targetBlock, 0.9D);
            return;
        }

        // Нет безопасной задачи — небольшая разведка неподалёку, а не бесцельная беготня по миру.
        idleCooldown = 80 + orsted.getRandom().nextInt(80);
        if (orsted.getOwner() != null && orsted.distanceToSqr(orsted.getOwner()) > 20.0D) {
            Vec3 offset = new Vec3((orsted.getRandom().nextDouble() - 0.5D) * 8.0D,
                    0.0D, (orsted.getRandom().nextDouble() - 0.5D) * 8.0D);
            Vec3 destination = orsted.position().add(offset);
            orsted.getNavigation().moveTo(destination.x, destination.y, destination.z, 0.75D);
        }
    }

    private void handleItemPickup() {
        busy = false;
        orsted.getLookControl().setLookAt(targetItem, 25.0F, 25.0F);
        if (orsted.distanceToSqr(targetItem) <= 2.25D) {
            orsted.collectGroundItem(targetItem);
            targetItem = null;
            orsted.getNavigation().stop();
            return;
        }
        repathTicks--;
        if (repathTicks <= 0 || orsted.getNavigation().isDone()) {
            moveTo(targetItem, 1.0D);
        }
    }

    private void handleContainer(ServerLevel level) {
        if (!level.hasChunkAt(targetContainer)) {
            targetContainer = null;
            return;
        }
        orsted.getLookControl().setLookAt(targetContainer.getX() + 0.5D,
                targetContainer.getY() + 0.5D, targetContainer.getZ() + 0.5D);
        if (orsted.distanceToSqr(Vec3.atCenterOf(targetContainer)) > 5.0D) {
            repathTicks--;
            if (repathTicks <= 0 || orsted.getNavigation().isDone()) {
                moveTo(targetContainer, 0.9D);
            }
            busy = false;
            return;
        }

        BlockEntity blockEntity = level.getBlockEntity(targetContainer);
        if (blockEntity instanceof Container container) {
            busy = true;
            orsted.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            collectFromContainer(container);
        }
        busy = false;
        targetContainer = null;
        orsted.getNavigation().stop();
        idleCooldown = 100;
    }

    private void collectFromContainer(Container container) {
        int taken = 0;

        // У печей готовый результат хранится в третьем слоте и может быть любым полезным продуктом плавки.
        if (container instanceof AbstractFurnaceBlockEntity) {
            ItemStack result = container.getItem(2);
            if (!result.isEmpty() && isUsefulSmeltedResult(result)
                    && orsted.canStoreItem(result.copyWithCount(Math.min(4, result.getCount())))) {
                ItemStack output = container.removeItem(2, Math.min(4, result.getCount()));
                if (!output.isEmpty() && orsted.storeItemFromWork(output)) {
                    taken += output.getCount();
                    container.setChanged();
                } else if (!output.isEmpty()) {
                    container.setItem(2, output);
                    container.setChanged();
                }
            }
        }

        for (int slot = 0; slot < container.getContainerSize() && taken < 6; slot++) {
            if (container instanceof AbstractFurnaceBlockEntity && slot == 2) continue;
            ItemStack existing = container.getItem(slot);
            if (existing.isEmpty() || !isUsefulContainerItem(existing)) continue;
            if (!orsted.canStoreItem(existing.copyWithCount(1))) continue;

            ItemStack one = container.removeItem(slot, 1);
            if (one.isEmpty()) continue;
            if (orsted.storeItemFromWork(one)) {
                taken++;
                container.setChanged();
            } else {
                ItemStack remainder = container.getItem(slot);
                if (remainder.isEmpty()) container.setItem(slot, one);
                else if (ItemStack.isSameItemSameTags(remainder, one)
                        && remainder.getCount() + one.getCount() <= remainder.getMaxStackSize()) {
                    remainder.grow(one.getCount());
                } else {
                    Block.popResource(orsted.level(), targetContainer, one);
                }
                container.setChanged();
            }
        }
    }

    private boolean isUsefulSmeltedResult(ItemStack stack) {
        return stack.isEdible() || stack.is(Items.IRON_INGOT) || stack.is(Items.GOLD_INGOT)
                || stack.is(Items.COPPER_INGOT) || stack.is(Items.CHARCOAL)
                || stack.is(Items.GLASS) || stack.is(Items.BRICK)
                || stack.is(Items.STONE) || stack.is(Items.SMOOTH_STONE)
                || stack.is(Items.BAKED_POTATO);
    }

    private boolean isUsefulContainerItem(ItemStack stack) {
        if (stack.isEdible()) return orsted.getFoodLevel() <= 16;
        ItemStackHandler storage = orsted.getInventory();
        if (stack.is(Items.TORCH)) return countItem(storage, Items.TORCH) < 8;
        if (stack.is(Items.COBBLESTONE)) return countItem(storage, Items.COBBLESTONE) < 32;
        if (stack.is(Items.OAK_PLANKS)) return countItem(storage, Items.OAK_PLANKS) < 24;
        if (stack.is(Items.COAL)) return countItem(storage, Items.COAL) < 16;
        if (stack.is(Items.STICK)) return countItem(storage, Items.STICK) < 16;
        return false;
    }

    private BlockPos findUsefulContainer(ServerLevel level) {
        if (orsted.getFoodLevel() > 12
                && countItem(orsted.getInventory(), Items.COBBLESTONE) >= 24
                && countItem(orsted.getInventory(), Items.OAK_PLANKS) >= 16) {
            return null;
        }

        BlockPos origin = orsted.blockPosition();
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -8; dx <= 8; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -8; dz <= 8; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    BlockState state = level.getBlockState(pos);
                    boolean allowedBlock = state.is(net.minecraft.world.level.block.Blocks.CHEST)
                            || state.is(net.minecraft.world.level.block.Blocks.TRAPPED_CHEST)
                            || state.is(net.minecraft.world.level.block.Blocks.BARREL)
                            || state.is(net.minecraft.world.level.block.Blocks.FURNACE)
                            || state.is(net.minecraft.world.level.block.Blocks.BLAST_FURNACE)
                            || state.is(net.minecraft.world.level.block.Blocks.SMOKER);
                    if (!allowedBlock || !OrstedWorldMemory.isSafeToAccessContainer(level, pos)) continue;

                    BlockEntity blockEntity = level.getBlockEntity(pos);
                    if (!(blockEntity instanceof Container container) || !hasUsefulItem(container)) continue;
                    double distance = origin.distSqr(pos);
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = pos.immutable();
                    }
                }
            }
        }
        return best;
    }

    private boolean hasUsefulItem(Container container) {
        if (container instanceof AbstractFurnaceBlockEntity) {
            ItemStack result = container.getItem(2);
            return !result.isEmpty() && orsted.canStoreItem(result);
        }
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (isUsefulContainerItem(container.getItem(i))
                    && orsted.canStoreItem(container.getItem(i).copyWithCount(1))) return true;
        }
        return false;
    }

    private ItemEntity findUsefulGroundItem() {
        List<ItemEntity> items = orsted.level().getEntitiesOfClass(ItemEntity.class,
                new AABB(orsted.blockPosition()).inflate(9.0D),
                item -> item.isAlive() && orsted.canStoreItem(item.getItem()));
        return items.stream().min(Comparator.comparingDouble(orsted::distanceToSqr)).orElse(null);
    }

    private BlockPos findNaturalResource(ServerLevel level) {
        if (quietZone || OrstedContext.shouldStayQuiet(level, orsted.blockPosition())) return null;

        boolean needWood = countItem(orsted.getInventory(), Items.OAK_PLANKS) < 24
                && countTag(orsted.getInventory(), ItemTags.LOGS) < 8;
        boolean needStone = countItem(orsted.getInventory(), Items.COBBLESTONE) < 32
                && hasPickaxe();
        if (!needWood && !needStone) return null;

        BlockPos origin = orsted.blockPosition();
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -10; dx <= 10; dx++) {
            for (int dy = -3; dy <= 5; dy++) {
                for (int dz = -10; dz <= 10; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    BlockState state = level.getBlockState(pos);
                    boolean log = needWood && state.is(BlockTags.LOGS) && hasLeavesNear(level, pos);
                    boolean stone = needStone && (state.is(net.minecraft.world.level.block.Blocks.STONE)
                            || state.is(net.minecraft.world.level.block.Blocks.COAL_ORE)
                            || state.is(net.minecraft.world.level.block.Blocks.DEEPSLATE_COAL_ORE));
                    if ((!log && !stone) || !OrstedWorldMemory.isSafeToHarvest(level, pos)) continue;
                    float hardness = state.getDestroySpeed(level, pos);
                    if (hardness <= 0.0F || hardness > 4.0F) continue;
                    if (level.getBlockState(pos.above()).isAir()
                            && level.getBlockState(pos.below()).is(net.minecraft.world.level.block.Blocks.LAVA)) continue;
                    double distance = origin.distSqr(pos);
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        best = pos.immutable();
                    }
                }
            }
        }
        return best;
    }

    private boolean hasLeavesNear(ServerLevel level, BlockPos logPos) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -2; dy <= 3; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    if (level.getBlockState(logPos.offset(dx, dy, dz)).is(BlockTags.LEAVES)) return true;
                }
            }
        }
        return false;
    }

    private boolean isStillValidResource(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos) || quietZone) return false;
        BlockState state = level.getBlockState(pos);
        return state.is(BlockTags.LOGS) || state.is(net.minecraft.world.level.block.Blocks.STONE)
                || state.is(net.minecraft.world.level.block.Blocks.COAL_ORE)
                || state.is(net.minecraft.world.level.block.Blocks.DEEPSLATE_COAL_ORE);
    }

    private void handleMining(ServerLevel level) {
        if (!level.hasChunkAt(targetBlock)) {
            clearTargets();
            return;
        }
        if (quietZone || (localTicks % 20 == 0 && OrstedContext.shouldStayQuiet(level, targetBlock))) {
            clearTargets();
            return;
        }
        Vec3 center = Vec3.atCenterOf(targetBlock);
        orsted.getLookControl().setLookAt(center.x, center.y, center.z);
        if (orsted.distanceToSqr(center) > 4.0D) {
            busy = false;
            repathTicks--;
            if (repathTicks <= 0 || orsted.getNavigation().isDone()) {
                moveTo(targetBlock, 0.9D);
            }
            return;
        }

        busy = true;
        orsted.getNavigation().stop();
        mineTicks++;
        if (mineTicks % 8 == 0) {
            orsted.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        }
        if (mineTicks >= requiredMineTicks) {
            BlockState state = level.getBlockState(targetBlock);
            ItemStack tool = getMiningTool(state);
            level.destroyBlock(targetBlock, true, orsted);
            if (!tool.isEmpty() && tool.isDamageableItem()) {
                tool.hurtAndBreak(1, orsted,
                        entity -> entity.broadcastBreakEvent(net.minecraft.world.entity.EquipmentSlot.MAINHAND));
            }
            targetBlock = null;
            mineTicks = 0;
            busy = false;
            orsted.setReactionFromAwareness(OrstedReaction.INTERESTED, 18);
            idleCooldown = 30;
        }
    }

    private ItemStack getMiningTool(BlockState state) {
        ItemStack main = orsted.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND);
        if (main.getItem() instanceof PickaxeItem && main.getDestroySpeed(state) > 1.0F) return main;
        return ItemStack.EMPTY;
    }

    private boolean hasPickaxe() {
        ItemStack main = orsted.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND);
        return main.getItem() instanceof PickaxeItem && main.getDestroySpeed(
                net.minecraft.world.level.block.Blocks.STONE.defaultBlockState()) > 1.0F;
    }

    private void craftBasicMaterials() {
        ItemStackHandler storage = orsted.getInventory();

        // 1 log -> 4 planks. Never consume an ingredient unless there is room for the output.
        if (countTag(storage, ItemTags.LOGS) > 0 && countItem(storage, Items.OAK_PLANKS) < 40
                && orsted.canStoreItem(new ItemStack(Items.OAK_PLANKS, 4))) {
            for (int slot = 0; slot < storage.getSlots(); slot++) {
                if (storage.getStackInSlot(slot).is(ItemTags.LOGS)) {
                    ItemStack ingredient = storage.extractItem(slot, 1, false);
                    if (!ingredient.isEmpty() && orsted.storeItemFromWork(new ItemStack(Items.OAK_PLANKS, 4))) {
                        busy = true;
                        orsted.setReactionFromAwareness(OrstedReaction.THINKING, 18);
                        return;
                    }
                    if (!ingredient.isEmpty()) storage.insertItem(slot, ingredient, false);
                }
            }
        }

        // 2 planks -> 4 sticks.
        if (countItem(storage, Items.OAK_PLANKS) >= 2 && countItem(storage, Items.STICK) < 24
                && orsted.canStoreItem(new ItemStack(Items.STICK, 4))) {
            for (int slot = 0; slot < storage.getSlots(); slot++) {
                ItemStack planks = storage.getStackInSlot(slot);
                if (planks.is(Items.OAK_PLANKS) && planks.getCount() >= 2) {
                    ItemStack ingredients = storage.extractItem(slot, 2, false);
                    if (!ingredients.isEmpty() && orsted.storeItemFromWork(new ItemStack(Items.STICK, 4))) {
                        busy = true;
                        orsted.setReactionFromAwareness(OrstedReaction.THINKING, 18);
                        return;
                    }
                    if (!ingredients.isEmpty()) storage.insertItem(slot, ingredients, false);
                }
            }
        }

        // 4 planks -> crafting table.
        if (countItem(storage, Items.OAK_PLANKS) >= 4
                && countItem(storage, Items.CRAFTING_TABLE) == 0
                && orsted.canStoreItem(new ItemStack(Items.CRAFTING_TABLE))) {
            for (int slot = 0; slot < storage.getSlots(); slot++) {
                ItemStack planks = storage.getStackInSlot(slot);
                if (planks.is(Items.OAK_PLANKS) && planks.getCount() >= 4) {
                    ItemStack ingredients = storage.extractItem(slot, 4, false);
                    if (!ingredients.isEmpty() && orsted.storeItemFromWork(new ItemStack(Items.CRAFTING_TABLE))) {
                        busy = true;
                        orsted.setReactionFromAwareness(OrstedReaction.THINKING, 18);
                        return;
                    }
                    if (!ingredients.isEmpty()) storage.insertItem(slot, ingredients, false);
                }
            }
        }
        busy = false;
    }

    private int countItem(ItemStackHandler handler, net.minecraft.world.item.Item item) {
        int count = 0;
        for (int slot = 0; slot < handler.getSlots(); slot++) {
            ItemStack stack = handler.getStackInSlot(slot);
            if (stack.is(item)) count += stack.getCount();
        }
        return count;
    }

    private int countTag(ItemStackHandler handler, net.minecraft.tags.TagKey<net.minecraft.world.item.Item> tag) {
        int count = 0;
        for (int slot = 0; slot < handler.getSlots(); slot++) {
            ItemStack stack = handler.getStackInSlot(slot);
            if (stack.is(tag)) count += stack.getCount();
        }
        return count;
    }

    private void moveTo(ItemEntity item, double speed) {
        orsted.getNavigation().moveTo(item, speed);
        repathTicks = 10;
    }

    private void moveTo(BlockPos pos, double speed) {
        orsted.getNavigation().moveTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D, speed);
        repathTicks = 10;
    }

    private void clearTargets() {
        targetItem = null;
        targetBlock = null;
        targetContainer = null;
        mineTicks = 0;
        busy = false;
    }

    public boolean isBusy() {
        return busy || targetItem != null || targetBlock != null || targetContainer != null;
    }

    public void interruptForHit(int ticks) {
        interruptTicks = Math.max(interruptTicks, ticks);
        clearTargets();
        orsted.getNavigation().stop();
    }

    @Override
    public void stop() {
        clearTargets();
        orsted.getNavigation().stop();
    }
}
