package ru.kiyuniya.orsted.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.AvoidEntityGoal;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.FollowOwnerGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.SitWhenOrderedToGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.SimpleMenuProvider;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.DiggerItem;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraftforge.items.ItemStackHandler;
import net.minecraftforge.network.NetworkHooks;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import ru.kiyuniya.orsted.ai.LookForFoodGoal;
import ru.kiyuniya.orsted.ai.ForageBerriesGoal;
import ru.kiyuniya.orsted.ai.SearchChestForFoodGoal;
import ru.kiyuniya.orsted.ai.CollectNearbyItemsGoal;
import ru.kiyuniya.orsted.data.OrstedConfig;
import ru.kiyuniya.orsted.inventory.OrstedMenu;
import ru.kiyuniya.orsted.item.OrstedCloakItem;

/**
 * Орстед — приручаемый NPC-напарник. Игровая логика находится только на сервере,
 * а данные, нужные рендеру, синхронизируются обычными средствами Minecraft.
 */
public class OrstedEntity extends TamableAnimal {
    private static final int INVENTORY_SIZE = 18;
    private static final int MAX_FOOD = 20;

    private final ItemStackHandler inventory = new ItemStackHandler(INVENTORY_SIZE) {
        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return isSupportedGift(stack);
        }
    };
    private int foodLevel = MAX_FOOD;
    private float saturationLevel = 5.0F;
    private BlockPos bedSpawnPos = BlockPos.ZERO;
    private String bedSpawnDimension = "";
    private boolean hasBedSpawn;
    private Vec3 lastOwnerPosition;
    private float lastOwnerYaw;
    private float lastOwnerPitch;
    private int ownerAfkTicks;
    private boolean ownerWasCrouching;
    private int respawnProtectionTicks;
    private boolean wasOnGround = true;

    public OrstedEntity(EntityType<? extends TamableAnimal> type, Level level) {
        super(type, level);
        setCustomName(Component.literal("Орстед"));
        setCustomNameVisible(true);
        setMaxUpStep(1.0F);
        setPathfindingMalus(BlockPathTypes.LAVA, -1.0F);
        setPathfindingMalus(BlockPathTypes.DAMAGE_FIRE, -1.0F);
        setPathfindingMalus(BlockPathTypes.DANGER_FIRE, 8.0F);
        setPathfindingMalus(BlockPathTypes.DAMAGE_OTHER, -1.0F);
        setPathfindingMalus(BlockPathTypes.DANGER_OTHER, 6.0F);
        setPathfindingMalus(BlockPathTypes.DANGER_POWDER_SNOW, 8.0F);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 50.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.31D)
                .add(Attributes.FOLLOW_RANGE, 32.0D)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.25D);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new AvoidEntityGoal<>(this, Monster.class, 7.0F, 1.05D, 1.3D));
        goalSelector.addGoal(2, new SitWhenOrderedToGoal(this));
        goalSelector.addGoal(3, new FollowOwnerGoal(this, 1.15D, 5.0F, 2.0F, false));
        goalSelector.addGoal(4, new LookForFoodGoal(this));
        goalSelector.addGoal(5, new ForageBerriesGoal(this));
        goalSelector.addGoal(6, new SearchChestForFoodGoal(this));
        goalSelector.addGoal(7, new CollectNearbyItemsGoal(this));
        goalSelector.addGoal(8, new WaterAvoidingRandomStrollGoal(this, 0.85D));
        goalSelector.addGoal(9, new LookAtPlayerGoal(this, Player.class, 8.0F));
        goalSelector.addGoal(10, new RandomLookAroundGoal(this));
    }

    @Override
    public int getMaxFallDistance() {
        return 3;
    }

    @Override
    public AgeableMob getBreedOffspring(net.minecraft.server.level.ServerLevel level, AgeableMob other) {
        return null;
    }

    @Override
    protected net.minecraft.sounds.SoundEvent getAmbientSound() {
        return SoundEvents.VILLAGER_AMBIENT;
    }

    @Override
    protected net.minecraft.sounds.SoundEvent getHurtSound(DamageSource source) {
        return SoundEvents.PLAYER_HURT;
    }

    @Override
    protected net.minecraft.sounds.SoundEvent getDeathSound() {
        return SoundEvents.PLAYER_DEATH;
    }

    @Override
    public boolean isFood(ItemStack stack) {
        return stack.isEdible();
    }

    @Override
    public InteractionResult mobInteract(Player player, InteractionHand hand) {
        ItemStack held = player.getItemInHand(hand);
        if (level().isClientSide) {
            return InteractionResult.sidedSuccess(true);
        }

        if (!isTame()) {
            if (held.isEmpty()) {
                player.displayClientMessage(Component.literal("Орстед внимательно смотрит на вас."), true);
                return InteractionResult.CONSUME;
            }
            if (!isSupportedGift(held)) {
                player.displayClientMessage(Component.literal("Орстед не принимает этот предмет."), true);
                return InteractionResult.CONSUME;
            }
            boolean accepted = receiveOfferedItem(held.copyWithCount(1));
            if (!accepted) {
                player.displayClientMessage(Component.literal("В инвентаре Орстеда нет места."), true);
                return InteractionResult.CONSUME;
            }
            tame(player);
            setOrderedToSit(false);
            if (!player.getAbilities().instabuild) {
                held.shrink(1);
            }
            player.displayClientMessage(Component.literal("Орстед признал вас своим напарником."), false);
            return InteractionResult.CONSUME;
        }

        if (!isOwnedBy(player)) {
            player.displayClientMessage(Component.literal("Орстед уже связан с другим игроком."), true);
            return InteractionResult.CONSUME;
        }

        if (player.isShiftKeyDown()) {
            if (player instanceof ServerPlayer serverPlayer) {
                NetworkHooks.openScreen(serverPlayer,
                        new SimpleMenuProvider((id, playerInventory, ignored) -> new OrstedMenu(id, playerInventory, this),
                                Component.literal("Инвентарь Орстеда")),
                        buffer -> buffer.writeInt(getId()));
            }
            return InteractionResult.CONSUME;
        }

        if (!held.isEmpty()) {
            boolean accepted = receiveOfferedItem(held.copyWithCount(1));
            if (accepted && !player.getAbilities().instabuild) {
                held.shrink(1);
            } else if (!accepted) {
                player.displayClientMessage(Component.literal("В инвентаре Орстеда нет места."), true);
            }
            return InteractionResult.CONSUME;
        }

        setOrderedToSit(!isOrderedToSit());
        return InteractionResult.CONSUME;
    }

    private boolean receiveOfferedItem(ItemStack offered) {
        if (!isSupportedGift(offered)) {
            return false;
        }

        if (offered.isEdible() && foodLevel < MAX_FOOD && eatFood(offered)) {
            return true;
        }

        if (isUtilityTool(offered) && getItemBySlot(EquipmentSlot.MAINHAND).isEmpty()) {
            setItemSlot(EquipmentSlot.MAINHAND, offered.copyWithCount(1));
            return true;
        }

        if (offered.getItem() instanceof ArmorItem armorItem) {
            EquipmentSlot slot = armorItem.getEquipmentSlot();
            if (slot == EquipmentSlot.HEAD || slot == EquipmentSlot.CHEST
                    || slot == EquipmentSlot.LEGS || slot == EquipmentSlot.FEET) {
                ItemStack currentlyWorn = getItemBySlot(slot);
                int newDefense = armorItem.getDefense();
                int currentDefense = currentlyWorn.getItem() instanceof ArmorItem currentArmor
                        ? currentArmor.getDefense() : -1;
                if (newDefense > currentDefense) {
                    if (!currentlyWorn.isEmpty() && !storeItem(currentlyWorn.copy())) {
                        return storeItem(offered);
                    }
                    setItemSlot(slot, offered.copy());
                    return true;
                }
            }
        }
        return storeItem(offered);
    }

    public static boolean isUtilityTool(ItemStack stack) {
        return !stack.isEmpty() && (stack.getItem() instanceof DiggerItem
                || stack.getItem() instanceof ShearsItem
                || stack.getItem() instanceof FishingRodItem);
    }

    public static boolean isAllowedCompanionItem(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        return !(stack.getItem() instanceof SwordItem
                || stack.getItem() instanceof BowItem
                || stack.getItem() instanceof CrossbowItem
                || stack.getItem() instanceof TridentItem
                || stack.getItem() instanceof AxeItem
                || stack.getItem() instanceof ShieldItem);
    }

    private static boolean isSupportedGift(ItemStack stack) {
        return isAllowedCompanionItem(stack);
    }

    private boolean storeItem(ItemStack stack) {
        if (!isSupportedGift(stack)) {
            return false;
        }
        ItemStack remaining = stack.copy();
        for (int slot = 0; slot < inventory.getSlots() && !remaining.isEmpty(); slot++) {
            remaining = inventory.insertItem(slot, remaining, false);
        }
        return remaining.isEmpty();
    }

    public boolean eatFood(ItemStack stack) {
        FoodProperties food = stack.getFoodProperties(this);
        if (food == null || foodLevel >= MAX_FOOD) {
            return false;
        }
        int nutrition = food.getNutrition();
        foodLevel = Math.min(MAX_FOOD, foodLevel + nutrition);
        saturationLevel = Math.min(foodLevel, saturationLevel + nutrition * food.getSaturationModifier() * 2.0F);
        if (!level().isClientSide) {
            level().playSound(null, blockPosition(), stack.getEatingSound(), SoundSource.NEUTRAL,
                    0.65F, 0.9F + random.nextFloat() * 0.2F);
            swing(InteractionHand.MAIN_HAND);
        }
        stack.shrink(1);
        return true;
    }

    public boolean hasFoodInInventory() {
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            if (inventory.getStackInSlot(slot).isEdible()) {
                return true;
            }
        }
        return false;
    }

    public boolean consumeFoodFromInventory() {
        if (foodLevel >= MAX_FOOD) {
            return false;
        }
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (stack.isEdible() && eatFood(stack)) {
                if (stack.isEmpty()) {
                    inventory.setStackInSlot(slot, ItemStack.EMPTY);
                }
                return true;
            }
        }
        return false;
    }

    public boolean canStoreItem(ItemStack candidate) {
        if (candidate.isEmpty()) {
            return false;
        }
        ItemStack remainder = candidate.copy();
        for (int slot = 0; slot < inventory.getSlots() && !remainder.isEmpty(); slot++) {
            remainder = inventory.insertItem(slot, remainder, true);
        }
        return remainder.getCount() < candidate.getCount();
    }

    public boolean collectGroundItem(ItemEntity itemEntity) {
        if (itemEntity == null || !itemEntity.isAlive() || itemEntity.getItem().isEmpty()) {
            return false;
        }
        ItemStack ground = itemEntity.getItem();
        ItemStack remainder = ground.copy();
        for (int slot = 0; slot < inventory.getSlots() && !remainder.isEmpty(); slot++) {
            remainder = inventory.insertItem(slot, remainder, false);
        }
        int accepted = ground.getCount() - remainder.getCount();
        if (accepted <= 0) {
            return false;
        }
        if (remainder.isEmpty()) {
            itemEntity.discard();
        } else {
            itemEntity.setItem(remainder);
        }
        return true;
    }

    public boolean consumeGroundFood(ItemEntity itemEntity) {
        if (itemEntity == null || !itemEntity.isAlive() || foodLevel >= MAX_FOOD) {
            return false;
        }
        ItemStack stack = itemEntity.getItem();
        if (!stack.isEdible()) {
            return false;
        }
        ItemStack one = stack.copyWithCount(1);
        if (!eatFood(one)) {
            return false;
        }
        stack.shrink(1);
        if (stack.isEmpty()) {
            itemEntity.discard();
        } else {
            itemEntity.setItem(stack);
        }
        return true;
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) {
            updateCrouchPose();
            return;
        }

        updateOwnerBehaviour();
        updateFoodAndRegeneration();
        if (tickCount % 20 == 0) {
            autoEquipFromInventory();
        }
        if (tickCount == 1 || tickCount % OrstedConfig.BED_SCAN_INTERVAL.get() == 0) {
            searchForBed();
        }
        if (respawnProtectionTicks > 0) {
            respawnProtectionTicks--;
            if (respawnProtectionTicks == 0) {
                setInvulnerable(false);
            }
        }
        updateCrouchPose();
    }

    private void updateCrouchPose() {
        boolean crouching = isOrderedToSit();
        setShiftKeyDown(crouching);
        if (getPose() != Pose.SLEEPING && getPose() != Pose.SWIMMING) {
            setPose(crouching ? Pose.CROUCHING : Pose.STANDING);
        }
    }

    private void updateOwnerBehaviour() {
        LivingEntity owner = getOwner();
        if (owner == null || !owner.isAlive()) {
            return;
        }

        double distanceSqr = distanceToSqr(owner);
        boolean crouchingNearby = owner.isCrouching() && distanceSqr <= 16.0D;
        boolean ownerChanged = false;

        if (lastOwnerPosition == null) {
            lastOwnerPosition = owner.position();
            lastOwnerYaw = owner.getYRot();
            lastOwnerPitch = owner.getXRot();
        } else {
            ownerChanged = owner.position().distanceToSqr(lastOwnerPosition) > 0.0025D
                    || Math.abs(net.minecraft.util.Mth.wrapDegrees(owner.getYRot() - lastOwnerYaw)) > 2.0F
                    || Math.abs(owner.getXRot() - lastOwnerPitch) > 2.0F;
            if (ownerChanged) {
                ownerAfkTicks = 0;
                lastOwnerPosition = owner.position();
                lastOwnerYaw = owner.getYRot();
                lastOwnerPitch = owner.getXRot();
            } else {
                ownerAfkTicks++;
            }
        }

        boolean ownerAfk = ownerAfkTicks >= OrstedConfig.AFK_SECONDS.get() * 20;
        boolean ownerStoppedCrouching = ownerWasCrouching && !owner.isCrouching();
        if (crouchingNearby || (ownerAfk && distanceSqr <= 4.0D)) {
            setOrderedToSit(true);
        } else if (ownerChanged || ownerAfk || ownerStoppedCrouching) {
            setOrderedToSit(false);
        }
        ownerWasCrouching = owner.isCrouching();
    }

    private void updateFoodAndRegeneration() {
        if (!OrstedConfig.ENABLE_HUNGER.get()) {
            return;
        }
        if (tickCount % 20 == 0 && foodLevel <= 14) {
            consumeFoodFromInventory();
        }

        boolean moving = getDeltaMovement().horizontalDistanceSqr() > 0.0125D;
        boolean running = getDeltaMovement().horizontalDistanceSqr() > 0.045D;
        boolean justJumped = wasOnGround && !onGround();
        wasOnGround = onGround();
        if (moving && tickCount % OrstedConfig.FOOD_DRAIN_INTERVAL.get() == 0) {
            float exhaustion = running ? 0.5F : 0.25F;
            if (saturationLevel > 0.0F) {
                saturationLevel = Math.max(0.0F, saturationLevel - exhaustion);
            } else if (foodLevel > 0) {
                foodLevel = Math.max(0, foodLevel - (running ? 2 : 1));
            }
        }
        if (justJumped && saturationLevel > 0.0F) {
            saturationLevel = Math.max(0.0F, saturationLevel - 0.15F);
        }

        if (foodLevel >= OrstedConfig.REGENERATION_FOOD_THRESHOLD.get()
                && getHealth() < getMaxHealth()
                && tickCount % OrstedConfig.REGENERATION_INTERVAL.get() == 0) {
            heal(1.0F);
            if (saturationLevel >= 1.0F) {
                saturationLevel -= 1.0F;
            } else if (foodLevel > 0) {
                foodLevel--;
            }
        }

        if (foodLevel == 0 && level().getDifficulty() != Difficulty.PEACEFUL
                && tickCount % OrstedConfig.STARVATION_INTERVAL.get() == 0) {
            float minimumHealth = switch (level().getDifficulty()) {
                case EASY -> 10.0F;
                case NORMAL -> 1.0F;
                case HARD -> 0.0F;
                default -> 0.0F;
            };
            if (getHealth() > minimumHealth) {
                setHealth(Math.max(minimumHealth, getHealth() - 1.0F));
            }
        }
    }

    private void autoEquipFromInventory() {
        for (int slotIndex = 0; slotIndex < inventory.getSlots(); slotIndex++) {
            ItemStack stored = inventory.getStackInSlot(slotIndex);
            if (stored.isEmpty()) {
                continue;
            }

            if (stored.getItem() instanceof ArmorItem armorItem) {
                EquipmentSlot equipmentSlot = armorItem.getEquipmentSlot();
                if (equipmentSlot != EquipmentSlot.HEAD && equipmentSlot != EquipmentSlot.CHEST
                        && equipmentSlot != EquipmentSlot.LEGS && equipmentSlot != EquipmentSlot.FEET) {
                    continue;
                }
                ItemStack currentlyWorn = getItemBySlot(equipmentSlot);
                int candidateDefense = armorItem.getDefense();
                int currentDefense = currentlyWorn.getItem() instanceof ArmorItem currentArmor
                        ? currentArmor.getDefense() : -1;
                if (candidateDefense > currentDefense) {
                    inventory.setStackInSlot(slotIndex, currentlyWorn.copy());
                    setItemSlot(equipmentSlot, stored.copyWithCount(1));
                    return;
                }
            } else if (isUtilityTool(stored) && getItemBySlot(EquipmentSlot.MAINHAND).isEmpty()) {
                setItemSlot(EquipmentSlot.MAINHAND, stored.copyWithCount(1));
                stored.shrink(1);
                if (stored.isEmpty()) {
                    inventory.setStackInSlot(slotIndex, ItemStack.EMPTY);
                }
                return;
            }
        }
    }

    private void searchForBed() {
        BlockPos origin = blockPosition();
        MutableBlockPos cursor = new MutableBlockPos();
        BlockPos nearest = null;
        double bestDistance = Double.MAX_VALUE;

        for (int dx = -20; dx <= 20; dx++) {
            for (int dy = -5; dy <= 5; dy++) {
                for (int dz = -20; dz <= 20; dz++) {
                    cursor.set(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
                    if (!level().hasChunkAt(cursor) || !level().getBlockState(cursor).is(BlockTags.BEDS)) {
                        continue;
                    }
                    double distance = origin.distSqr(cursor);
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        nearest = cursor.immutable();
                    }
                }
            }
        }

        if (nearest != null) {
            boolean changed = !hasBedSpawn || !nearest.equals(bedSpawnPos)
                    || !level().dimension().location().toString().equals(bedSpawnDimension);
            bedSpawnPos = nearest;
            bedSpawnDimension = level().dimension().location().toString();
            hasBedSpawn = true;
            if (changed) {
                level().playSound(null, blockPosition(), SoundEvents.BLOCK_NOTE_BLOCK_CHIME,
                        SoundSource.NEUTRAL, 0.35F, 1.4F);
                LivingEntity owner = getOwner();
                if (owner instanceof Player player) {
                    player.displayClientMessage(Component.literal("Орстед запомнил ближайшую кровать."), true);
                }
            }
        }
    }

    public void returnAfterDefeat() {
        if (level().isClientSide) {
            return;
        }

        BlockPos destination = null;
        boolean bedWasUsable = hasBedSpawn
                && bedSpawnDimension.equals(level().dimension().location().toString())
                && level().hasChunkAt(bedSpawnPos)
                && level().getBlockState(bedSpawnPos).is(BlockTags.BEDS);
        boolean returnedToBed = false;

        if (bedWasUsable) {
            destination = findSafePosition(bedSpawnPos);
            returnedToBed = destination != null;
        }

        LivingEntity owner = getOwner();
        if (destination == null && owner != null && owner.isAlive() && owner.level() == level()) {
            destination = findSafePosition(owner.blockPosition());
        }
        if (destination == null) {
            destination = findSafePosition(level().getSharedSpawnPos());
        }
        if (destination == null) {
            destination = level().getSharedSpawnPos().above();
        }

        setHealth(getMaxHealth());
        setFoodLevel(Math.max(foodLevel, 12));
        setRemainingFireTicks(0);
        setDeltaMovement(Vec3.ZERO);
        setInvulnerable(true);
        respawnProtectionTicks = OrstedConfig.RESPAWN_PROTECTION_TICKS.get();
        if (respawnProtectionTicks == 0) {
            setInvulnerable(false);
        }
        setOrderedToSit(false);
        moveTo(destination.getX() + 0.5D, destination.getY(), destination.getZ() + 0.5D,
                getYRot(), getXRot());
        getNavigation().stop();
        level().playSound(null, destination, SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.55F, 1.0F);

        if (owner instanceof Player player) {
            String message = returnedToBed
                    ? "Орстед вернулся к своей точке возрождения."
                    : "Кровать недоступна: Орстед вернулся к вам или на мировую точку возрождения.";
            player.displayClientMessage(Component.literal(message), false);
        }
    }

    private BlockPos findSafePosition(BlockPos center) {
        for (int radius = 0; radius <= 3; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue;
                    }
                    for (int dy = 0; dy <= 3; dy++) {
                        BlockPos feet = center.offset(dx, dy, dz);
                        BlockPos head = feet.above();
                        BlockPos floor = feet.below();
                        if (!level().hasChunkAt(head) || !level().hasChunkAt(floor)) {
                            continue;
                        }
                        BlockState floorState = level().getBlockState(floor);
                        BlockState feetState = level().getBlockState(feet);
                        BlockState headState = level().getBlockState(head);
                        if (floorState.blocksMotion()
                                && feetState.getCollisionShape(level(), feet).isEmpty()
                                && headState.getCollisionShape(level(), head).isEmpty()
                                && feetState.getFluidState().isEmpty()
                                && headState.getFluidState().isEmpty()
                                && !isHazard(floorState) && !isHazard(feetState)) {
                            return feet;
                        }
                    }
                }
            }
        }
        return null;
    }

    private boolean isHazard(BlockState state) {
        return state.is(Blocks.LAVA) || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CAMPFIRE)
                || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.CACTUS);
    }

    private void setFoodLevel(int value) {
        foodLevel = Math.max(0, Math.min(MAX_FOOD, value));
    }

    public int getFoodLevel() {
        return foodLevel;
    }

    public void setFoodLevelFromMenuSync(int value) {
        setFoodLevel(value);
    }

    public float getSaturationLevel() {
        return saturationLevel;
    }

    public void setSaturationFromMenuSync(float value) {
        saturationLevel = Math.max(0.0F, Math.min(foodLevel, value));
    }

    public ItemStackHandler getInventory() {
        return inventory;
    }

    public boolean hasCloakEquipped() {
        return getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof OrstedCloakItem;
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("OrstedFoodLevel", foodLevel);
        tag.putFloat("OrstedSaturation", saturationLevel);
        tag.put("OrstedInventory", inventory.serializeNBT());
        tag.putBoolean("OrstedHasBedSpawn", hasBedSpawn);
        tag.putInt("OrstedRespawnProtectionTicks", respawnProtectionTicks);
        if (hasBedSpawn) {
            tag.putLong("OrstedBedPos", bedSpawnPos.asLong());
            tag.putString("OrstedBedDimension", bedSpawnDimension);
        }
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        setFoodLevel(tag.getInt("OrstedFoodLevel"));
        saturationLevel = Math.max(0.0F, Math.min(foodLevel, tag.getFloat("OrstedSaturation")));
        if (tag.contains("OrstedInventory")) {
            inventory.deserializeNBT(tag.getCompound("OrstedInventory"));
        }
        hasBedSpawn = tag.getBoolean("OrstedHasBedSpawn");
        respawnProtectionTicks = Math.max(0, tag.getInt("OrstedRespawnProtectionTicks"));
        setInvulnerable(respawnProtectionTicks > 0);
        if (hasBedSpawn) {
            bedSpawnPos = BlockPos.of(tag.getLong("OrstedBedPos"));
            bedSpawnDimension = tag.getString("OrstedBedDimension");
        }
    }
}
