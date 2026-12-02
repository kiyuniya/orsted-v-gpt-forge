package ru.kiyuniya.orsted.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.items.ItemStackHandler;
import ru.kiyuniya.orsted.data.OrstedConfig;
import ru.kiyuniya.orsted.data.OrstedWorldMemory;
import ru.kiyuniya.orsted.entity.OrstedEntity;

import java.util.Comparator;
import java.util.List;

/**
 * Личное жилище Орстеда. Он выбирает свободную ровную площадку, собирает материалы,
 * строит небольшой закрытый дом и размещает внутри собственные кровать, сундук и верстак.
 * Строительство оплачивается его инвентарём, а поставленные блоки защищаются памятью мира.
 */
public final class OrstedHomeSystem {
    private static final int WALL_RADIUS = 2;
    private static final int WALL_BLOCKS = 55; // 30 стен + 25 блоков крыши
    private static final int REQUIRED_WHITE_WOOL = 3;

    private final OrstedEntity orsted;
    private int buildCooldown;
    private int homeRepathCooldown;
    private int storageCooldown;
    private int storageRepathCooldown;
    private Sheep woolTarget;

    public OrstedHomeSystem(OrstedEntity orsted) {
        this.orsted = orsted;
    }

    /**
     * Возвращает true, когда строительство, добыча шерсти или перенос припасов
     * прямо сейчас занимает Орстеда и остальные мирные задачи должны подождать.
     */
    public boolean tick(ServerLevel level) {
        if (!OrstedConfig.ENABLE_AUTONOMOUS_HOME.get()) return false;

        BlockPos home = orsted.getHomePosition();
        if (orsted.hasHome() && home == null) {
            // Дом сохранён в другом измерении. Не создаём второй и не теряем координаты.
            return false;
        }

        if (home == null) {
            craftPlanksFromLogs();
            if (!hasBedOrWool()) {
                if (tryShearWhiteSheep(level)) return true;
            }

            if (prepareHomeItems()) return true;
            if (!hasConstructionKit()) return false;

            BlockPos site = findHomeSite(level);
            if (site == null) return false;
            orsted.setHomePosition(site);
            orsted.setReactionFromAwareness(ru.kiyuniya.orsted.entity.OrstedReaction.THINKING, 30);
            return true;
        }

        if (!level.hasChunkAt(home)) return false;

        // Строитель физически приходит на выбранную площадку и работает уже рядом с ней.
        if (orsted.distanceToSqr(Vec3.atCenterOf(home)) > 9.0D) {
            if (homeRepathCooldown > 0) homeRepathCooldown--;
            if (homeRepathCooldown <= 0 || orsted.getNavigation().isDone()) {
                orsted.getNavigation().moveTo(home.getX() + 0.5D, home.getY(), home.getZ() + 0.5D, 0.95D);
                homeRepathCooldown = 25;
            }
            return true;
        }
        orsted.getNavigation().stop();

        if (!isHomeComplete(level, home)) {
            if (buildCooldown > 0) {
                buildCooldown--;
                return true;
            }
            if (placeNextWallOrRoof(level, home)) {
                buildCooldown = 4;
                return true;
            }
            if (placeDoor(level, home)) {
                buildCooldown = 4;
                return true;
            }
            if (placeChest(level, home)) {
                buildCooldown = 4;
                return true;
            }
            if (placeBed(level, home)) {
                buildCooldown = 4;
                return true;
            }
            if (placeCraftingTable(level, home)) {
                buildCooldown = 4;
                return true;
            }
            if (placeInteriorTorch(level, home)) {
                buildCooldown = 4;
                return true;
            }
            return false;
        }

        return manageOwnChest(level, home);
    }

    private boolean hasBedOrWool() {
        return countItem(Items.WHITE_BED) > 0 || countItem(Items.WHITE_WOOL) >= REQUIRED_WHITE_WOOL;
    }

    private boolean hasConstructionKit() {
        return countItem(Items.OAK_PLANKS) >= WALL_BLOCKS
                && countItem(Items.OAK_DOOR) > 0
                && countItem(Items.CHEST) > 0
                && countItem(Items.WHITE_BED) > 0
                && countItem(Items.CRAFTING_TABLE) > 0;
    }

    private boolean prepareHomeItems() {
        ItemStackHandler inventory = orsted.getInventory();

        if (countItem(Items.CHEST) == 0 && countItem(Items.OAK_PLANKS) >= 8
                && orsted.canStoreItem(new ItemStack(Items.CHEST))) {
            consume(Items.OAK_PLANKS, 8);
            orsted.storeItemFromWork(new ItemStack(Items.CHEST));
            return true;
        }

        if (countItem(Items.OAK_DOOR) == 0 && countItem(Items.OAK_PLANKS) >= 6
                && orsted.canStoreItem(new ItemStack(Items.OAK_DOOR, 3))) {
            consume(Items.OAK_PLANKS, 6);
            orsted.storeItemFromWork(new ItemStack(Items.OAK_DOOR, 3));
            return true;
        }

        if (countItem(Items.CRAFTING_TABLE) == 0 && countItem(Items.OAK_PLANKS) >= 4
                && orsted.canStoreItem(new ItemStack(Items.CRAFTING_TABLE))) {
            consume(Items.OAK_PLANKS, 4);
            orsted.storeItemFromWork(new ItemStack(Items.CRAFTING_TABLE));
            return true;
        }

        if (countItem(Items.WHITE_BED) == 0 && countItem(Items.WHITE_WOOL) >= REQUIRED_WHITE_WOOL
                && countItem(Items.OAK_PLANKS) >= 3
                && orsted.canStoreItem(new ItemStack(Items.WHITE_BED))) {
            consume(Items.WHITE_WOOL, REQUIRED_WHITE_WOOL);
            consume(Items.OAK_PLANKS, 3);
            orsted.storeItemFromWork(new ItemStack(Items.WHITE_BED));
            return true;
        }

        // Превращает добытые брёвна в доски, если их пока не хватает для дома.
        if (countItem(Items.OAK_PLANKS) < WALL_BLOCKS && craftPlanksFromLogs()) return true;
        return false;
    }

    private boolean craftPlanksFromLogs() {
        ItemStackHandler inventory = orsted.getInventory();
        if (countItem(Items.OAK_PLANKS) >= WALL_BLOCKS + 24) return false;
        if (!orsted.canStoreItem(new ItemStack(Items.OAK_PLANKS, 4))) return false;

        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack log = inventory.getStackInSlot(slot);
            if (log.isEmpty() || !log.is(ItemTags.LOGS)) continue;
            inventory.extractItem(slot, 1, false);
            orsted.storeItemFromWork(new ItemStack(Items.OAK_PLANKS, 4));
            return true;
        }
        return false;
    }

    private boolean tryShearWhiteSheep(ServerLevel level) {
        ItemStack shears = findShears();
        if (shears == null) {
            // Ножницы крафтятся только из собственных железных слитков.
            if (countItem(Items.IRON_INGOT) >= 2 && orsted.canStoreItem(new ItemStack(Items.SHEARS))) {
                consume(Items.IRON_INGOT, 2);
                orsted.storeItemFromWork(new ItemStack(Items.SHEARS));
                return true;
            }
            return false;
        }

        if (woolTarget == null || !woolTarget.isAlive() || woolTarget.isSheared()
                || woolTarget.getColor() != DyeColor.WHITE) {
            woolTarget = level.getEntitiesOfClass(Sheep.class,
                            new AABB(orsted.blockPosition()).inflate(16.0D, 6.0D, 16.0D),
                            sheep -> sheep.isAlive() && !sheep.isSheared()
                                    && sheep.getColor() == DyeColor.WHITE)
                    .stream().min(Comparator.comparingDouble(orsted::distanceToSqr)).orElse(null);
        }
        if (woolTarget == null) return false;

        orsted.getLookControl().setLookAt(woolTarget, 25.0F, 25.0F);
        if (orsted.distanceToSqr(woolTarget) > 5.0D) {
            if (orsted.getNavigation().isDone()) orsted.getNavigation().moveTo(woolTarget, 1.0D);
            return true;
        }

        orsted.getNavigation().stop();
        orsted.swing(InteractionHand.MAIN_HAND);
        woolTarget.shear(SoundSource.NEUTRAL);
        if (shears.hurt(1, orsted.getRandom(), null)) shears.shrink(1);
        for (ItemEntity drop : level.getEntitiesOfClass(ItemEntity.class,
                new AABB(woolTarget.blockPosition()).inflate(2.5D))) {
            orsted.collectGroundItem(drop);
        }
        woolTarget = null;
        return true;
    }

    private ItemStack findShears() {
        ItemStack main = orsted.getItemBySlot(EquipmentSlot.MAINHAND);
        if (main.is(Items.SHEARS)) return main;
        ItemStackHandler inventory = orsted.getInventory();
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            if (inventory.getStackInSlot(slot).is(Items.SHEARS)) return inventory.getStackInSlot(slot);
        }
        return null;
    }

    private BlockPos findHomeSite(ServerLevel level) {
        BlockPos origin = orsted.blockPosition();
        // Ищем кольцами от ближайшей площадки к дальней, чтобы не сканировать
        // тысячи блоков и не выбирать место за спиной у NPC без необходимости.
        for (int radius = 4; radius <= 14; radius += 2) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.abs(dx) != radius && Math.abs(dz) != radius) continue;
                    for (int dy = -1; dy <= 1; dy++) {
                        BlockPos candidate = origin.offset(dx, dy, dz);
                        if (isSuitableSite(level, candidate)) return candidate.immutable();
                    }
                }
            }
        }
        return null;
    }

    private boolean isSuitableSite(ServerLevel level, BlockPos anchor) {
        if (!level.hasChunkAt(anchor)) return false;
        // Ровная площадка 5x5: не выкапывает землю и не срубает деревья ради фундамента.
        for (int x = -WALL_RADIUS; x <= WALL_RADIUS; x++) {
            for (int z = -WALL_RADIUS; z <= WALL_RADIUS; z++) {
                BlockPos floor = anchor.offset(x, -1, z);
                if (!level.hasChunkAt(floor)) return false;
                BlockState floorState = level.getBlockState(floor);
                if (!floorState.blocksMotion() || !floorState.getFluidState().isEmpty()
                        || floorState.is(Blocks.MAGMA_BLOCK) || floorState.is(Blocks.CAMPFIRE)
                        || floorState.is(Blocks.SOUL_CAMPFIRE)) return false;

                for (int y = 0; y <= 2; y++) {
                    BlockPos buildPos = anchor.offset(x, y, z);
                    if (!level.hasChunkAt(buildPos)) return false;
                    BlockState state = level.getBlockState(buildPos);
                    if ((!state.isAir() && !state.canBeReplaced())
                            || !state.getFluidState().isEmpty() || state.hasBlockEntity()) return false;
                }
            }
        }
        // Дорогую проверку памяти мира делаем только для действительно свободной площадки.
        return !OrstedWorldMemory.get(level).isNearPlayerPlacedBlock(anchor, 6)
                && !OrstedWorldMemory.looksLikeBuiltArea(level, anchor, 6);
    }

    private boolean placeNextWallOrRoof(ServerLevel level, BlockPos home) {
        // Две стены высотой в два блока; в южной стене оставляем место под дверь.
        for (int y = 0; y <= 1; y++) {
            for (int x = -WALL_RADIUS; x <= WALL_RADIUS; x++) {
                for (int z = -WALL_RADIUS; z <= WALL_RADIUS; z++) {
                    if (Math.abs(x) != WALL_RADIUS && Math.abs(z) != WALL_RADIUS) continue;
                    if (x == 0 && z == WALL_RADIUS) continue;
                    BlockPos pos = home.offset(x, y, z);
                    if (canPlaceAt(level, pos)) {
                        return placePlank(level, pos);
                    }
                }
            }
        }

        // Плоская крыша из досок.
        for (int x = -WALL_RADIUS; x <= WALL_RADIUS; x++) {
            for (int z = -WALL_RADIUS; z <= WALL_RADIUS; z++) {
                BlockPos pos = home.offset(x, 2, z);
                if (canPlaceAt(level, pos)) return placePlank(level, pos);
            }
        }
        return false;
    }

    private boolean placePlank(ServerLevel level, BlockPos pos) {
        if (countItem(Items.OAK_PLANKS) <= 0 || !canPlaceAt(level, pos)) return false;
        if (!consume(Items.OAK_PLANKS, 1)) return false;
        level.setBlock(pos, Blocks.OAK_PLANKS.defaultBlockState(), 3);
        markOwnBlock(level, pos);
        playPlaceSound(level, pos);
        return true;
    }

    private boolean placeDoor(ServerLevel level, BlockPos home) {
        BlockPos lower = home.offset(0, 0, WALL_RADIUS);
        BlockPos upper = lower.above();
        if (level.getBlockState(lower).is(Blocks.OAK_DOOR)
                && level.getBlockState(upper).is(Blocks.OAK_DOOR)) return false;
        if (!canPlaceAt(level, lower) || !canPlaceAt(level, upper)) return false;
        if (countItem(Items.OAK_DOOR) <= 0) return false;

        ItemStackHandler inventory = orsted.getInventory();
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            if (!inventory.getStackInSlot(slot).is(Items.OAK_DOOR)) continue;
            inventory.extractItem(slot, 1, false);
            break;
        }

        BlockState door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH);
        level.setBlock(upper, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 2);
        level.setBlock(lower, door.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER), 3);
        markOwnBlock(level, lower);
        markOwnBlock(level, upper);
        playPlaceSound(level, lower);
        return true;
    }

    private boolean placeChest(ServerLevel level, BlockPos home) {
        BlockPos pos = home.offset(-1, 0, 0);
        if (!canPlaceAt(level, pos) || countItem(Items.CHEST) <= 0) return false;
        if (!consume(Items.CHEST, 1)) return false;
        BlockState chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH);
        level.setBlock(pos, chest, 3);
        markOwnBlock(level, pos);
        playPlaceSound(level, pos);
        return true;
    }

    private boolean placeBed(ServerLevel level, BlockPos home) {
        BlockPos foot = home.offset(1, 0, 0);
        BlockPos head = foot.relative(Direction.SOUTH);
        if (level.getBlockState(foot).is(Blocks.WHITE_BED)
                && level.getBlockState(head).is(Blocks.WHITE_BED)) {
            orsted.setHomeBedPosition(foot);
            return false;
        }
        if (!canPlaceAt(level, foot) || !canPlaceAt(level, head)
                || countItem(Items.WHITE_BED) <= 0) return false;
        if (!consume(Items.WHITE_BED, 1)) return false;

        BlockState bed = Blocks.WHITE_BED.defaultBlockState().setValue(BedBlock.FACING, Direction.SOUTH);
        level.setBlock(head, bed.setValue(BedBlock.PART, BedPart.HEAD), 2);
        level.setBlock(foot, bed.setValue(BedBlock.PART, BedPart.FOOT), 3);
        markOwnBlock(level, foot);
        markOwnBlock(level, head);
        orsted.setHomeBedPosition(foot);
        playPlaceSound(level, foot);
        return true;
    }

    private boolean placeCraftingTable(ServerLevel level, BlockPos home) {
        BlockPos pos = home.offset(0, 0, 1);
        if (!canPlaceAt(level, pos) || countItem(Items.CRAFTING_TABLE) <= 0) return false;
        if (!consume(Items.CRAFTING_TABLE, 1)) return false;
        level.setBlock(pos, Blocks.CRAFTING_TABLE.defaultBlockState(), 3);
        markOwnBlock(level, pos);
        playPlaceSound(level, pos);
        return true;
    }

    private boolean placeInteriorTorch(ServerLevel level, BlockPos home) {
        BlockPos pos = home.offset(0, 0, -1);
        if (!canPlaceAt(level, pos) || countItem(Items.TORCH) <= 0) return false;
        if (!consume(Items.TORCH, 1)) return false;
        level.setBlock(pos, Blocks.TORCH.defaultBlockState(), 3);
        markOwnBlock(level, pos);
        playPlaceSound(level, pos);
        return true;
    }

    private boolean isHomeComplete(ServerLevel level, BlockPos home) {
        for (int y = 0; y <= 1; y++) {
            for (int x = -WALL_RADIUS; x <= WALL_RADIUS; x++) {
                for (int z = -WALL_RADIUS; z <= WALL_RADIUS; z++) {
                    if (Math.abs(x) != WALL_RADIUS && Math.abs(z) != WALL_RADIUS) continue;
                    if (x == 0 && z == WALL_RADIUS) continue;
                    if (canPlaceAt(level, home.offset(x, y, z))) return false;
                }
            }
        }
        for (int x = -WALL_RADIUS; x <= WALL_RADIUS; x++) {
            for (int z = -WALL_RADIUS; z <= WALL_RADIUS; z++) {
                if (canPlaceAt(level, home.offset(x, 2, z))) return false;
            }
        }

        BlockPos doorLower = home.offset(0, 0, WALL_RADIUS);
        if (canPlaceAt(level, doorLower) || canPlaceAt(level, doorLower.above())) return false;
        return !canPlaceAt(level, home.offset(-1, 0, 0))
                && !canPlaceAt(level, home.offset(1, 0, 0))
                && !canPlaceAt(level, home.offset(1, 0, 1));
    }

    private boolean manageOwnChest(ServerLevel level, BlockPos home) {
        if (storageCooldown > 0) {
            storageCooldown--;
            return false;
        }
        storageCooldown = 100;

        BlockPos chestPos = home.offset(-1, 0, 0);
        if (!level.hasChunkAt(chestPos)) return false;
        BlockEntity blockEntity = level.getBlockEntity(chestPos);
        if (!(blockEntity instanceof Container chest)) return false;

        if (countOccupiedSlots() < 30) return false;
        if (orsted.distanceToSqr(Vec3.atCenterOf(chestPos)) > 12.25D) {
            if (storageRepathCooldown > 0) storageRepathCooldown--;
            if (storageRepathCooldown <= 0 || orsted.getNavigation().isDone()) {
                orsted.getNavigation().moveTo(chestPos.getX() + 0.5D, chestPos.getY(), chestPos.getZ() + 0.5D, 0.9D);
                storageRepathCooldown = 30;
            }
            return true;
        }

        orsted.getNavigation().stop();
        boolean changed = false;
        ItemStackHandler inventory = orsted.getInventory();
        for (int sourceSlot = 0; sourceSlot < inventory.getSlots(); sourceSlot++) {
            ItemStack stack = inventory.getStackInSlot(sourceSlot);
            if (stack.isEmpty()) continue;
            int keep = reserveCount(stack);
            int movable = stack.getCount() - keep;
            if (movable <= 0) continue;

            int inserted = insertIntoChest(chest, stack.copyWithCount(movable));
            if (inserted > 0) {
                inventory.extractItem(sourceSlot, inserted, false);
                changed = true;
            }
        }
        if (changed) {
            chest.setChanged();
            orsted.swing(InteractionHand.MAIN_HAND);
        }
        return changed;
    }

    private int insertIntoChest(Container chest, ItemStack offered) {
        int remaining = offered.getCount();
        for (int slot = 0; slot < chest.getContainerSize() && remaining > 0; slot++) {
            if (!chest.canPlaceItem(slot, offered)) continue;
            ItemStack existing = chest.getItem(slot);
            if (existing.isEmpty()) {
                int moved = Math.min(remaining, offered.getMaxStackSize());
                chest.setItem(slot, offered.copyWithCount(moved));
                remaining -= moved;
            } else if (ItemStack.isSameItemSameTags(existing, offered)) {
                int moved = Math.min(remaining, existing.getMaxStackSize() - existing.getCount());
                if (moved > 0) {
                    existing.grow(moved);
                    remaining -= moved;
                }
            }
        }
        return offered.getCount() - remaining;
    }

    private int reserveCount(ItemStack stack) {
        if (stack.isEdible()) return Math.min(8, stack.getCount());
        if (stack.is(Items.OAK_PLANKS)) return Math.min(16, stack.getCount());
        if (stack.is(ItemTags.LOGS)) return Math.min(8, stack.getCount());
        if (stack.is(Items.COBBLESTONE)) return Math.min(16, stack.getCount());
        if (stack.is(Items.COAL) || stack.is(Items.CHARCOAL)) return Math.min(8, stack.getCount());
        if (stack.is(Items.TORCH) || stack.is(Items.STICK)) return Math.min(8, stack.getCount());
        if (stack.is(Items.WHITE_WOOL)) return Math.min(3, stack.getCount());
        if (stack.getItem() instanceof net.minecraft.world.item.BlockItem) return Math.min(16, stack.getCount());
        return stack.getCount();
    }

    private int countOccupiedSlots() {
        int occupied = 0;
        ItemStackHandler inventory = orsted.getInventory();
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            if (!inventory.getStackInSlot(slot).isEmpty()) occupied++;
        }
        return occupied;
    }

    private boolean canPlaceAt(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) return false;
        BlockState state = level.getBlockState(pos);
        return (state.isAir() || state.canBeReplaced()) && state.getFluidState().isEmpty()
                && !state.hasBlockEntity();
    }

    private void markOwnBlock(ServerLevel level, BlockPos pos) {
        OrstedWorldMemory.get(level).markPlayerPlaced(pos);
    }

    private void playPlaceSound(ServerLevel level, BlockPos pos) {
        level.playSound(null, pos, SoundEvents.WOOD_PLACE, SoundSource.BLOCKS,
                0.7F, 0.9F + orsted.getRandom().nextFloat() * 0.2F);
    }

    private int countItem(net.minecraft.world.item.Item item) {
        int total = 0;
        ItemStackHandler inventory = orsted.getInventory();
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    private boolean consume(net.minecraft.world.item.Item item, int amount) {
        if (countItem(item) < amount) return false;
        ItemStackHandler inventory = orsted.getInventory();
        int left = amount;
        for (int slot = 0; slot < inventory.getSlots() && left > 0; slot++) {
            if (!inventory.getStackInSlot(slot).is(item)) continue;
            left -= inventory.extractItem(slot, left, false).getCount();
        }
        return left <= 0;
    }
}
