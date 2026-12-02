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
import net.minecraft.world.level.block.Blocks;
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
    private boolean exploring;
    private int explorationTicks;
    private boolean busy;
    private final OrstedHomesteadSystem homestead;
    private final OrstedHomeSystem homeSystem;
    private final OrstedFishingSystem fishingSystem;

    public OrstedIndependentWorkGoal(OrstedEntity orsted) {
        this.orsted = orsted;
        this.homestead = new OrstedHomesteadSystem(orsted);
        this.homeSystem = new OrstedHomeSystem(orsted);
        this.fishingSystem = new OrstedFishingSystem(orsted);
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK, Flag.JUMP));
    }

    @Override
    public boolean canUse() {
        return orsted.isTame() && orsted.getMode().isActive();
    }

    @Override
    public boolean canContinueToUse() {
        return orsted.isAlive() && orsted.getMode().isActive();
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
        if (fishingSystem.tick(level)) {
            busy = true;
            return;
        }
        if (homeSystem.tick(level)) {
            busy = true;
            return;
        }
        if (exploring) {
            if (!orsted.getNavigation().isDone() && explorationTicks-- > 0) {
                busy = true;
                return;
            }
            exploring = false;
            busy = false;
        }
        if (localTicks % 20 == 0) {
            quietZone = OrstedContext.shouldStayQuiet(level, orsted.blockPosition());
            orsted.setPlayerLikeCrouching(quietZone);
            if (quietZone) orsted.setPlayerLikeRunning(false);
        }

        // Используем настоящие рецепты мира на собственном хранилище.
        if (localTicks % 40 == 0 && OrstedCraftingSystem.craftOne(orsted, level)) {
            busy = true;
            return;
        }

        // Начатое хозяйственное дело (грядки, печь) доводится до конца.
        if (homestead.isActive() && homestead.tick(level)) {
            busy = true;
            return;
        }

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

        // Хозяйство: урожай, посадка, готовка.
        if (homestead.tick(level)) {
            busy = true;
            return;
        }

        // Нет срочной задачи — короткая безопасная разведка в пределах нескольких блоков.
        idleCooldown = 12 + orsted.getRandom().nextInt(13);
        BlockPos explorationPoint = findSafeExplorationPoint(level);
        if (explorationPoint != null) {
            orsted.setPlayerLikeRunning(false);
            orsted.getNavigation().moveTo(explorationPoint.getX() + 0.5D,
                    explorationPoint.getY(), explorationPoint.getZ() + 0.5D, 0.82D);
            orsted.getLookControl().setLookAt(explorationPoint.getX() + 0.5D,
                    explorationPoint.getY() + 1.0D, explorationPoint.getZ() + 0.5D);
            exploring = true;
            explorationTicks = 65;
            busy = true;
        }
    }

    private BlockPos findSafeExplorationPoint(ServerLevel level) {
        BlockPos origin = orsted.blockPosition();
        for (int attempt = 0; attempt < 8; attempt++) {
            int dx = orsted.getRandom().nextInt(9) - 4;
            int dz = orsted.getRandom().nextInt(9) - 4;
            if (dx == 0 && dz == 0) continue;

            for (int dy = 2; dy >= -2; dy--) {
                BlockPos feet = origin.offset(dx, dy, dz);
                BlockPos floor = feet.below();
                if (!level.hasChunkAt(feet) || !level.hasChunkAt(floor)) continue;
                BlockState floorState = level.getBlockState(floor);
                BlockState feetState = level.getBlockState(feet);
                BlockState headState = level.getBlockState(feet.above());
                if (floorState.blocksMotion() && !floorState.is(Blocks.MAGMA_BLOCK)
                        && !floorState.is(Blocks.CAMPFIRE)
                        && !floorState.is(Blocks.SOUL_CAMPFIRE)
                        && feetState.getCollisionShape(level, feet).isEmpty()
                        && headState.getCollisionShape(level, feet.above()).isEmpty()
                        && feetState.getFluidState().isEmpty()
                        && headState.getFluidState().isEmpty()
                        && !OrstedWorldMemory.get(level).isNearPlayerPlacedBlock(feet, 2)) {
                    return feet.immutable();
                }
            }
        }
        return null;
    }

    private void handleItemPickup() {
        busy = true;
        double distanceSqr = orsted.distanceToSqr(targetItem);
        orsted.setPlayerLikeRunning(distanceSqr > 16.0D);
        orsted.getLookControl().setLookAt(targetItem, 25.0F, 25.0F);

        // Подбирает предмет сразу при входе в стандартный радиус сбора ItemEntity.
        if (distanceSqr <= 2.8D) {
            orsted.collectGroundItem(targetItem);
            targetItem = null;
            orsted.setPlayerLikeRunning(false);
            orsted.getNavigation().stop();
            return;
        }
        repathTicks--;
        if (repathTicks <= 0 || orsted.getNavigation().isDone()) {
            moveTo(targetItem, distanceSqr > 36.0D ? 1.65D : 1.25D);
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
        idleCooldown = 25;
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
        if (stack.isEmpty()) return false;
        if (stack.isEdible()) return orsted.getFoodLevel() <= 16;
        if (OrstedEntity.isUtilityTool(stack)) return true;

        ItemStackHandler storage = orsted.getInventory();
        if (stack.is(Items.TORCH)) return countItem(storage, Items.TORCH) < 24;
        if (stack.is(Items.FISHING_ROD)) return true;
        if (stack.is(Items.WHITE_WOOL)) return countItem(storage, Items.WHITE_WOOL) < 6;
        if (stack.is(Items.COBBLESTONE)) return countItem(storage, Items.COBBLESTONE) < 64;
        if (stack.is(Items.OAK_PLANKS)) return countItem(storage, Items.OAK_PLANKS) < 128;
        if (stack.is(Items.COAL) || stack.is(Items.CHARCOAL)) return countItem(storage, stack.getItem()) < 32;
        if (stack.is(Items.STICK)) return countItem(storage, Items.STICK) < 32;
        if (stack.is(Items.IRON_INGOT) || stack.is(Items.COPPER_INGOT)
                || stack.is(Items.GOLD_INGOT) || stack.is(Items.DIAMOND)
                || stack.is(Items.EMERALD) || stack.is(Items.STRING)
                || stack.is(Items.LEATHER) || stack.is(Items.FLINT)) return true;

        // Любые обычные строительные блоки и материалы блоков разрешены,
        // но не блоки с собственным инвентарём/механизмами и не опасные блоки.
        if (stack.getItem() instanceof net.minecraft.world.item.BlockItem blockItem) {
            BlockState state = blockItem.getBlock().defaultBlockState();
            return state.blocksMotion() && !state.hasBlockEntity()
                    && !state.is(Blocks.CHEST) && !state.is(Blocks.BARREL)
                    && !state.is(Blocks.TNT) && !state.is(Blocks.LAVA)
                    && !state.is(Blocks.FIRE) && !state.is(Blocks.SOUL_FIRE);
        }
        return false;
    }

    private BlockPos findUsefulContainer(ServerLevel level) {
        if (!ru.kiyuniya.orsted.data.OrstedConfig.ALLOW_AUTONOMOUS_CONTAINER_ACCESS.get()) {
            return null;
        }
        BlockPos origin = orsted.blockPosition();
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -12; dx <= 12; dx++) {
            for (int dy = -4; dy <= 4; dy++) {
                for (int dz = -12; dz <= 12; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    BlockState state = level.getBlockState(pos);
                    if (!state.hasBlockEntity() || !OrstedWorldMemory.isSafeToAccessContainer(level, pos)) continue;

                    // Поддерживаются любые ванильные и модовые блоки, чей BlockEntity
                    // реализует стандартный Container: сундуки, бочки, печи и аналоги.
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
        AABB searchArea = new AABB(orsted.blockPosition()).inflate(12.0D, 6.0D, 12.0D);
        List<ItemEntity> items = orsted.level().getEntitiesOfClass(ItemEntity.class,
                searchArea, item -> item.isAlive()
                        && isUsefulContainerItem(item.getItem())
                        && orsted.canStoreItem(item.getItem()));
        return items.stream().min(Comparator.comparingDouble(orsted::distanceToSqr)).orElse(null);
    }

    private BlockPos findNaturalResource(ServerLevel level) {
        if (quietZone || OrstedContext.shouldStayQuiet(level, orsted.blockPosition())) return null;

        ItemStackHandler storage = orsted.getInventory();
        boolean needWood = countItem(storage, Items.OAK_PLANKS) < 128
                && countTag(storage, ItemTags.LOGS) < 32;
        boolean hasPickaxe = hasPickaxe();
        boolean needStone = countItem(storage, Items.COBBLESTONE) < 48 && hasPickaxe;
        boolean needCoal = countItem(storage, Items.COAL) + countItem(storage, Items.CHARCOAL) < 32
                && hasPickaxe;
        boolean needIron = countItem(storage, Items.RAW_IRON) < 16 && hasPickaxe;
        boolean needCopper = countItem(storage, Items.RAW_COPPER) < 16 && hasPickaxe;
        if (!needWood && !needStone && !needCoal && !needIron && !needCopper) return null;

        BlockPos origin = orsted.blockPosition();
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -12; dx <= 12; dx++) {
            for (int dy = -5; dy <= 7; dy++) {
                for (int dz = -12; dz <= 12; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    BlockState state = level.getBlockState(pos);
                    boolean log = needWood && state.is(BlockTags.LOGS) && hasLeavesNear(level, pos);
                    boolean stone = needStone && state.is(Blocks.STONE);
                    boolean coal = needCoal && (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE));
                    boolean iron = needIron && (state.is(Blocks.IRON_ORE) || state.is(Blocks.DEEPSLATE_IRON_ORE));
                    boolean copper = needCopper && (state.is(Blocks.COPPER_ORE)
                            || state.is(Blocks.DEEPSLATE_COPPER_ORE));
                    if ((!log && !stone && !coal && !iron && !copper)
                            || !OrstedWorldMemory.isSafeToHarvest(level, pos)) continue;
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
        if (!level.hasChunkAt(pos) || quietZone
                || !OrstedWorldMemory.isSafeToHarvest(level, pos)) return false;
        BlockState state = level.getBlockState(pos);
        return state.is(BlockTags.LOGS) || state.is(Blocks.STONE)
                || state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE)
                || state.is(Blocks.IRON_ORE) || state.is(Blocks.DEEPSLATE_IRON_ORE)
                || state.is(Blocks.COPPER_ORE) || state.is(Blocks.DEEPSLATE_COPPER_ORE);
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
            idleCooldown = 8;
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
        exploring = false;
        explorationTicks = 0;
        busy = false;
        homestead.cancel();
        fishingSystem.cancel();
    }

    public boolean isBusy() {
        return busy || homestead.isActive() || targetItem != null || targetBlock != null || targetContainer != null
                || fishingSystem.isActive() || (exploring && !orsted.getNavigation().isDone());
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
