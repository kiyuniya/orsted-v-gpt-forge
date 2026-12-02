package ru.kiyuniya.orsted.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.HoeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.items.ItemStackHandler;
import ru.kiyuniya.orsted.data.OrstedWorldMemory;
import ru.kiyuniya.orsted.entity.OrstedEntity;

import java.util.Iterator;

/**
 * Хозяйство Орстеда: собственные грядки и готовка еды в печи. Как живой игрок, он:
 * - вскапывает землю мотыгой рядом с водой, сажает семена и сам собирает созревший урожай с пересадкой;
 * - ставит печь, закладывает сырое мясо/рыбу/картофель и топливо, а потом забирает готовое.
 *
 * Орстед работает ТОЛЬКО со своими грядками и своей печью (их координаты хранятся в его NBT).
 * Чужие фермы и печи игроков не трогаются; рядом с постройками игроков он ничего не строит.
 */
public final class OrstedHomesteadSystem {
    private static final int MAX_PLOTS = 12;
    private static final int TASK_TIMEOUT_TICKS = 20 * 30;

    private enum Task { NONE, HARVEST, PLANT, TILL, PLACE_FURNACE, TEND_FURNACE }

    private final OrstedEntity orsted;
    private Task task = Task.NONE;
    private BlockPos target;
    private int taskTicks;
    private int cooldown;
    private int repathTicks;

    public OrstedHomesteadSystem(OrstedEntity orsted) {
        this.orsted = orsted;
    }

    public boolean isActive() {
        return task != Task.NONE;
    }

    public void cancel() {
        task = Task.NONE;
        target = null;
        taskTicks = 0;
    }

    /** @return true, если Орстед сейчас занят хозяйственным делом и остальные задачи должны подождать */
    public boolean tick(ServerLevel level) {
        if (task == Task.NONE) {
            if (cooldown-- > 0) return false;
            cooldown = 40;
            plan(level);
            if (task == Task.NONE) return false;
        }
        if (++taskTicks > TASK_TIMEOUT_TICKS) {
            cancel();
            cooldown = 200;
            return false;
        }
        run(level);
        return task != Task.NONE;
    }

    // ------------------------------------------------------------ планирование

    private void plan(ServerLevel level) {
        if (planCooking(level)) return;
        if (planFarming(level)) return;
    }

    private boolean planFarming(ServerLevel level) {
        // Чистим список грядок и ищем, что собрать или досадить.
        Iterator<BlockPos> it = orsted.getPlots().iterator();
        BlockPos harvest = null;
        BlockPos replant = null;
        while (it.hasNext()) {
            BlockPos crop = it.next();
            if (!level.hasChunkAt(crop)) continue;
            if (!level.getBlockState(crop.below()).is(Blocks.FARMLAND)) {
                it.remove(); // грядка вытоптана, высохла или убрана
                continue;
            }
            if (orsted.distanceToSqr(Vec3.atCenterOf(crop)) > 32.0D * 32.0D) continue;
            BlockState state = level.getBlockState(crop);
            if (state.getBlock() instanceof CropBlock cropBlock) {
                if (cropBlock.isMaxAge(state) && harvest == null) harvest = crop;
            } else if (state.isAir() && replant == null && findSeedSlot() >= 0) {
                replant = crop;
            }
        }
        if (harvest != null) return begin(Task.HARVEST, harvest);
        if (replant != null) return begin(Task.PLANT, replant);

        // Новая грядка: нужны мотыга, семена и свободное место рядом с водой.
        if (orsted.getPlots().size() < MAX_PLOTS && findSeedSlot() >= 0 && findHoe() != null) {
            BlockPos spot = findTillSpot(level);
            if (spot != null) return begin(Task.TILL, spot);
        }
        return false;
    }

    private boolean planCooking(ServerLevel level) {
        BlockPos furnace = orsted.getFurnacePos();
        boolean furnaceValid = furnace != null && level.hasChunkAt(furnace)
                && level.getBlockState(furnace).is(Blocks.FURNACE);
        if (furnace != null && level.hasChunkAt(furnace) && !furnaceValid) orsted.setFurnacePos(null);

        boolean hasRaw = findRawFoodSlot() >= 0;
        boolean hasFuel = findFuelSlot() >= 0;

        if (furnaceValid) {
            if (orsted.distanceToSqr(Vec3.atCenterOf(furnace)) > 40.0D * 40.0D) return false;
            BlockEntity be = level.getBlockEntity(furnace);
            if (be instanceof Container container) {
                boolean hasResult = !container.getItem(2).isEmpty();
                boolean canLoad = container.getItem(0).isEmpty() && hasRaw
                        && (hasFuel || !container.getItem(1).isEmpty());
                if (hasResult || canLoad) return begin(Task.TEND_FURNACE, furnace);
            }
            return false;
        }
        // Своей печи нет: ставим, если есть что готовить, чем топить и из чего построить печь.
        if (hasRaw && hasFuel && (hasItem(Items.FURNACE) || countItem(Items.COBBLESTONE) >= 8)) {
            BlockPos spot = findFurnaceSpot(level);
            if (spot != null) return begin(Task.PLACE_FURNACE, spot);
        }
        return false;
    }

    private boolean begin(Task newTask, BlockPos pos) {
        task = newTask;
        target = pos;
        taskTicks = 0;
        repathTicks = 0;
        return true;
    }

    // ------------------------------------------------------------ выполнение

    private void run(ServerLevel level) {
        if (target == null || !level.hasChunkAt(target)) {
            cancel();
            return;
        }
        double distanceSqr = orsted.distanceToSqr(Vec3.atCenterOf(target));
        orsted.getLookControl().setLookAt(target.getX() + 0.5D, target.getY() + 0.5D, target.getZ() + 0.5D);
        if (distanceSqr > 6.25D) {
            orsted.setPlayerLikeRunning(false);
            if (orsted.getNavigation().isDone() || repathTicks-- <= 0) {
                orsted.getNavigation().moveTo(target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D, 1.0D);
                repathTicks = 15;
            }
            return;
        }
        orsted.getNavigation().stop();
        switch (task) {
            case HARVEST -> doHarvest(level);
            case PLANT -> doPlant(level);
            case TILL -> doTill(level);
            case PLACE_FURNACE -> doPlaceFurnace(level);
            case TEND_FURNACE -> doTendFurnace(level);
            default -> cancel();
        }
        cooldown = 10;
    }

    private void doHarvest(ServerLevel level) {
        BlockState state = level.getBlockState(target);
        if (state.getBlock() instanceof CropBlock crop && crop.isMaxAge(state)) {
            orsted.swing(InteractionHand.MAIN_HAND);
            level.destroyBlock(target, true, orsted);
            // Забираем выпавшее сразу, как игрок.
            for (ItemEntity drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(target).inflate(2.5D))) {
                orsted.collectGroundItem(drop);
            }
            orsted.applyExertion(0.05F);
        }
        cancel();
    }

    private void doPlant(ServerLevel level) {
        int slot = findSeedSlot();
        if (slot >= 0 && level.getBlockState(target).isAir()
                && level.getBlockState(target.below()).is(Blocks.FARMLAND)) {
            ItemStackHandler inv = orsted.getInventory();
            Block crop = cropFor(inv.getStackInSlot(slot).getItem());
            if (crop != null) {
                level.setBlock(target, crop.defaultBlockState(), 3);
                level.playSound(null, target, SoundEvents.CROP_PLANTED, SoundSource.BLOCKS, 1.0F, 1.0F);
                orsted.swing(InteractionHand.MAIN_HAND);
                inv.extractItem(slot, 1, false);
            }
        }
        cancel();
    }

    private void doTill(ServerLevel level) {
        BlockState ground = level.getBlockState(target);
        ItemStack hoe = findHoe();
        if (hoe != null && isTillable(ground) && level.isEmptyBlock(target.above())
                && OrstedWorldMemory.isSafeToBuild(level, target.above())) {
            level.setBlock(target, Blocks.FARMLAND.defaultBlockState(), 3);
            level.playSound(null, target, SoundEvents.HOE_TILL, SoundSource.BLOCKS, 1.0F, 1.0F);
            orsted.swing(InteractionHand.MAIN_HAND);
            if (hoe.hurt(1, orsted.getRandom(), null)) hoe.shrink(1);
            orsted.getPlots().add(target.above().immutable());
            orsted.applyExertion(0.05F);
        }
        cancel();
    }

    private void doPlaceFurnace(ServerLevel level) {
        if (OrstedWorldMemory.isSafeToBuild(level, target)
                && level.getBlockState(target.below()).blocksMotion()) {
            boolean paid = false;
            ItemStackHandler inv = orsted.getInventory();
            for (int slot = 0; slot < inv.getSlots() && !paid; slot++) {
                if (inv.getStackInSlot(slot).is(Items.FURNACE)) {
                    inv.extractItem(slot, 1, false);
                    paid = true;
                }
            }
            if (!paid) paid = consume(Items.COBBLESTONE, 8);
            if (paid) {
                level.setBlock(target, Blocks.FURNACE.defaultBlockState(), 3);
                level.playSound(null, target, SoundEvents.STONE_PLACE, SoundSource.BLOCKS, 1.0F, 1.0F);
                orsted.swing(InteractionHand.MAIN_HAND);
                orsted.setFurnacePos(target.immutable());
                // Своя печь считается постройкой: её не добывают и не ломают автономные задачи.
                OrstedWorldMemory.get(level).markPlayerPlaced(target);
            }
        }
        cancel();
    }

    private void doTendFurnace(ServerLevel level) {
        BlockEntity be = level.getBlockEntity(target);
        if (be instanceof Container furnace && level.getBlockState(target).is(Blocks.FURNACE)) {
            orsted.swing(InteractionHand.MAIN_HAND);
            // Забираем готовое.
            ItemStack result = furnace.getItem(2);
            if (!result.isEmpty() && orsted.storeItemFromWork(result.copy())) {
                furnace.setItem(2, ItemStack.EMPTY);
            }
            // Закладываем сырьё и топливо.
            if (furnace.getItem(0).isEmpty()) {
                int rawSlot = findRawFoodSlot();
                if (rawSlot >= 0) {
                    ItemStack raw = orsted.getInventory().extractItem(rawSlot, 8, false);
                    if (furnace.canPlaceItem(0, raw)) furnace.setItem(0, raw);
                    else orsted.storeItemFromWork(raw);
                }
            }
            if (furnace.getItem(1).isEmpty()) {
                int fuelSlot = findFuelSlot();
                if (fuelSlot >= 0) {
                    ItemStack fuel = orsted.getInventory().extractItem(fuelSlot, 4, false);
                    if (furnace.canPlaceItem(1, fuel)) furnace.setItem(1, fuel);
                    else orsted.storeItemFromWork(fuel);
                }
            }
            furnace.setChanged();
        }
        cancel();
    }

    // ------------------------------------------------------------ поиск мест

    private static boolean isTillable(BlockState state) {
        return state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT_PATH);
    }

    private BlockPos findTillSpot(ServerLevel level) {
        OrstedWorldMemory memory = OrstedWorldMemory.get(level);
        BlockPos origin = orsted.blockPosition();
        for (int attempt = 0; attempt < 24; attempt++) {
            BlockPos p = origin.offset(orsted.getRandom().nextInt(21) - 10,
                    orsted.getRandom().nextInt(5) - 2, orsted.getRandom().nextInt(21) - 10);
            if (!level.hasChunkAt(p) || !isTillable(level.getBlockState(p))) continue;
            if (!level.isEmptyBlock(p.above()) || !OrstedWorldMemory.isSafeToBuild(level, p.above())) continue;
            if (memory.isNearPlayerPlacedBlock(p, 1)) continue;
            if (!hasWaterNearby(level, p)) continue;
            return p.immutable();
        }
        return null;
    }

    /** Увлажнение грядки работает в радиусе 4 блоков от воды. */
    private static boolean hasWaterNearby(ServerLevel level, BlockPos p) {
        for (BlockPos q : BlockPos.betweenClosed(p.offset(-4, 0, -4), p.offset(4, 1, 4))) {
            if (level.getFluidState(q).is(FluidTags.WATER)) return true;
        }
        return false;
    }

    private BlockPos findFurnaceSpot(ServerLevel level) {
        BlockPos origin = orsted.blockPosition();
        for (int attempt = 0; attempt < 20; attempt++) {
            BlockPos p = origin.offset(orsted.getRandom().nextInt(7) - 3, 0, orsted.getRandom().nextInt(7) - 3);
            if (p.equals(origin) || !level.hasChunkAt(p)) continue;
            if (!level.getBlockState(p.below()).blocksMotion()) continue;
            if (!OrstedWorldMemory.isSafeToBuild(level, p)) continue;
            return p.immutable();
        }
        return null;
    }

    // ------------------------------------------------------------ инвентарь

    private static Block cropFor(Item seed) {
        if (seed == Items.WHEAT_SEEDS) return Blocks.WHEAT;
        if (seed == Items.CARROT) return Blocks.CARROTS;
        if (seed == Items.POTATO) return Blocks.POTATOES;
        if (seed == Items.BEETROOT_SEEDS) return Blocks.BEETROOTS;
        return null;
    }

    private int findSeedSlot() {
        ItemStackHandler inv = orsted.getInventory();
        for (int slot = 0; slot < inv.getSlots(); slot++) {
            ItemStack stack = inv.getStackInSlot(slot);
            if (stack.isEmpty() || cropFor(stack.getItem()) == null) continue;
            // Картофель и морковь — ещё и еда: оставляем себе хотя бы немного.
            if ((stack.is(Items.POTATO) || stack.is(Items.CARROT)) && stack.getCount() < 3) continue;
            return slot;
        }
        return -1;
    }

    private ItemStack findHoe() {
        ItemStack main = orsted.getItemBySlot(EquipmentSlot.MAINHAND);
        if (main.getItem() instanceof HoeItem) return main;
        ItemStackHandler inv = orsted.getInventory();
        for (int slot = 0; slot < inv.getSlots(); slot++) {
            if (inv.getStackInSlot(slot).getItem() instanceof HoeItem) return inv.getStackInSlot(slot);
        }
        return null;
    }

    private static boolean isRawFood(ItemStack stack) {
        return stack.is(Items.BEEF) || stack.is(Items.PORKCHOP) || stack.is(Items.CHICKEN)
                || stack.is(Items.MUTTON) || stack.is(Items.RABBIT) || stack.is(Items.COD)
                || stack.is(Items.SALMON) || stack.is(Items.POTATO);
    }

    private int findRawFoodSlot() {
        ItemStackHandler inv = orsted.getInventory();
        for (int slot = 0; slot < inv.getSlots(); slot++) {
            ItemStack stack = inv.getStackInSlot(slot);
            if (!isRawFood(stack)) continue;
            // Картофель для посадки не жарим, пока его мало.
            if (stack.is(Items.POTATO) && stack.getCount() < 6) continue;
            return slot;
        }
        return -1;
    }

    private int findFuelSlot() {
        ItemStackHandler inv = orsted.getInventory();
        for (int slot = 0; slot < inv.getSlots(); slot++) {
            ItemStack stack = inv.getStackInSlot(slot);
            if (stack.isEmpty()) continue;
            boolean cheapFuel = stack.is(Items.COAL) || stack.is(Items.CHARCOAL)
                    || stack.is(ItemTags.PLANKS) || stack.is(ItemTags.LOGS_THAT_BURN);
            if (cheapFuel && ForgeHooks.getBurnTime(stack, RecipeType.SMELTING) > 0) return slot;
        }
        return -1;
    }

    private boolean hasItem(Item item) {
        return countItem(item) > 0;
    }

    private int countItem(Item item) {
        int total = 0;
        ItemStackHandler inv = orsted.getInventory();
        for (int slot = 0; slot < inv.getSlots(); slot++) {
            ItemStack stack = inv.getStackInSlot(slot);
            if (stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    private boolean consume(Item item, int amount) {
        if (countItem(item) < amount) return false;
        ItemStackHandler inv = orsted.getInventory();
        int left = amount;
        for (int slot = 0; slot < inv.getSlots() && left > 0; slot++) {
            if (!inv.getStackInSlot(slot).is(item)) continue;
            left -= inv.extractItem(slot, left, false).getCount();
        }
        return left <= 0;
    }
}
