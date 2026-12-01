package ru.kiyuniya.orsted.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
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
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.ShovelItem;
import net.minecraft.world.item.HoeItem;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraftforge.items.ItemStackHandler;
import net.minecraftforge.network.NetworkHooks;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import java.util.UUID;
import ru.kiyuniya.orsted.ai.PlayerLikeBrainGoal;
import ru.kiyuniya.orsted.ai.OrstedAwareness;
import ru.kiyuniya.orsted.ai.OrstedAidSystem;
import ru.kiyuniya.orsted.ai.OrstedAttentionSystem;
import ru.kiyuniya.orsted.ai.OrstedIndependentWorkGoal;
import ru.kiyuniya.orsted.data.OrstedConfig;
import ru.kiyuniya.orsted.inventory.OrstedMenu;

/**
 * Орстед — NPC, который имитирует визуальную модель и поведение игрока. Игровая логика находится только на сервере,
 * а данные, нужные рендеру, синхронизируются обычными средствами Minecraft.
 */
public class OrstedEntity extends TamableAnimal {
    private static final EntityDataAccessor<Byte> DATA_REACTION =
            SynchedEntityData.defineId(OrstedEntity.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Integer> DATA_REACTION_TICKS =
            SynchedEntityData.defineId(OrstedEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Byte> DATA_MODE =
            SynchedEntityData.defineId(OrstedEntity.class, EntityDataSerializers.BYTE);
    private static final int INVENTORY_SIZE = 27;
    private static final int MAX_FOOD = 20;
    private static final UUID PLAYER_SPRINT_BOOST_ID = UUID.fromString("b2d45a4c-82a1-4eab-8d63-4f9b3d6a5c21");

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
    private int activityInterruptTicks;
    private int restCheckCooldown;
    private boolean wasOnGround = true;
    private boolean playerLikeCrouching;
    private boolean playerLikeRunning;
    private OrstedIndependentWorkGoal independentWorkGoal;
    private final OrstedAwareness awareness = new OrstedAwareness(this);
    private final OrstedAidSystem aidSystem = new OrstedAidSystem(this);
    private final OrstedAttentionSystem attentionSystem = new OrstedAttentionSystem(this);

    public OrstedEntity(EntityType<? extends TamableAnimal> type, Level level) {
        super(type, level);
        setCustomName(Component.literal("Орстед"));
        setCustomNameVisible(true);
        setMaxUpStep(0.6F);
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
                .add(Attributes.MOVEMENT_SPEED, 0.115D)
                .add(Attributes.FOLLOW_RANGE, 32.0D)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.0D);
    }

    @Override
    protected void registerGoals() {
        // Один мозг управляет всем поведением: следование, поза, движение, прыжки и idle.
        // Мы намеренно не добавляем типичные FollowOwner/RandomStroll цели мобов.
        goalSelector.addGoal(0, new PlayerLikeBrainGoal(this));
        independentWorkGoal = new OrstedIndependentWorkGoal(this);
        goalSelector.addGoal(1, independentWorkGoal);
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(DATA_REACTION, (byte) OrstedReaction.IDLE.getId());
        entityData.define(DATA_REACTION_TICKS, 0);
        entityData.define(DATA_MODE, (byte) OrstedMode.FOLLOW.getId());
    }

    public OrstedAwareness getAwareness() {
        return awareness;
    }

    public OrstedReaction getCurrentReaction() {
        return OrstedReaction.byId(Byte.toUnsignedInt(entityData.get(DATA_REACTION)));
    }

    public int getReactionTicks() {
        return entityData.get(DATA_REACTION_TICKS);
    }

    /** Синхронизирует жест/мимику с клиента на сервере без отдельного сетевого пакета. */
    public void setReactionFromAwareness(OrstedReaction reaction, int duration) {
        if (level().isClientSide) return;
        entityData.set(DATA_REACTION, (byte) reaction.getId());
        entityData.set(DATA_REACTION_TICKS, Math.max(1, duration));
    }

    private void tickReaction() {
        int remaining = getReactionTicks();
        if (remaining > 0) {
            entityData.set(DATA_REACTION_TICKS, remaining - 1);
        } else if (getCurrentReaction() != OrstedReaction.IDLE) {
            entityData.set(DATA_REACTION, (byte) OrstedReaction.IDLE.getId());
        }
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
            // Единственный предмет приручения — иглобрюх.
            if (!held.is(Items.PUFFERFISH)) {
                player.displayClientMessage(Component.literal("Орстед не спешит доверять незнакомцу. Ему нужен иглобрюх."), true);
                return InteractionResult.CONSUME;
            }
            tame(player);
            setOrderedToSit(false);
            playerLikeCrouching = false;
            setMode(OrstedMode.FOLLOW);
            if (!player.getAbilities().instabuild) {
                held.shrink(1);
            }
            player.displayClientMessage(Component.literal("Орстед принял иглобрюха и теперь следует за вами."), false);
            return InteractionResult.CONSUME;
        }

        if (!isOwnedBy(player)) {
            player.displayClientMessage(Component.literal("Орстед уже связан с другим игроком."), true);
            return InteractionResult.CONSUME;
        }

        if (player.isShiftKeyDown() && held.isEmpty()) {
            OrstedMode nextMode = getMode().toggleFollowAutonomous();
            setMode(nextMode);
            player.displayClientMessage(Component.literal("Орстед: " + nextMode.getDisplayName()), true);
            return InteractionResult.CONSUME;
        }

        if (held.isEmpty()) {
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

        setMode(getMode().toggleFollowAutonomous());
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
        return !stack.isEmpty() && (stack.getItem() instanceof PickaxeItem
                || stack.getItem() instanceof ShovelItem
                || stack.getItem() instanceof HoeItem
                || stack.getItem() instanceof ShearsItem
                || stack.getItem() instanceof FishingRodItem);
    }

    /** Предметы для рук не должны быть предметами атакующего назначения. */
    public static boolean isAllowedHandItem(ItemStack stack) {
        if (stack.isEmpty()) return false;
        return !(stack.getItem() instanceof SwordItem
                || stack.getItem() instanceof BowItem
                || stack.getItem() instanceof CrossbowItem
                || stack.getItem() instanceof TridentItem
                || stack.getItem() instanceof AxeItem
                || stack.getItem() instanceof ShieldItem);
    }

    private void sanitizeWorkHands() {
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND}) {
            ItemStack held = getItemBySlot(slot);
            if (held.isEmpty() || isAllowedHandItem(held)) continue;
            ItemStack stored = held.copy();
            setItemSlot(slot, ItemStack.EMPTY);
            if (!storeItem(stored)) spawnAtLocation(stored);
        }
    }

    /** После приручения Орстед принимает любые непустые предметы. */
    public static boolean isAllowedCompanionItem(ItemStack stack) {
        return !stack.isEmpty();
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
            setReactionFromAwareness(OrstedReaction.HAPPY, 24);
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

        if (activityInterruptTicks > 0) {
            activityInterruptTicks--;
            getNavigation().stop();
            setPlayerLikeRunning(false);
        }
        awareness.tick();
        aidSystem.tick();
        attentionSystem.tick();
        tickReaction();
        updateFoodAndRegeneration();
        if (tickCount % 20 == 0) {
            autoEquipFromInventory();
        }
        if (tickCount == 1 || tickCount % OrstedConfig.BED_SCAN_INTERVAL.get() == 0) {
            searchForBed();
        }
        updateBedResting();
        if (respawnProtectionTicks > 0) {
            respawnProtectionTicks--;
            if (respawnProtectionTicks == 0) {
                setInvulnerable(false);
            }
        }
        updateCrouchPose();
    }

    private void updateCrouchPose() {
        boolean crouching = getMode() == OrstedMode.STAY || playerLikeCrouching;
        setShiftKeyDown(crouching);

        // Не перезаписываем специальные позы плавания, сна и езды на транспорте.
        if (isPassenger() || getPose() == Pose.SLEEPING || getPose() == Pose.SWIMMING
                || isFallFlying() || isVisuallySwimming()) {
            return;
        }
        setPose(crouching ? Pose.CROUCHING : Pose.STANDING);
    }

    /** Приседание — отдельная поза, а не команда питомцу сесть. */
    public void setPlayerLikeCrouching(boolean crouching) {
        this.playerLikeCrouching = crouching;
        if (isOrderedToSit()) setOrderedToSit(false);
        updateCrouchPose();
    }

    public boolean isManualStayRequested() {
        return getMode() == OrstedMode.STAY;
    }

    public OrstedMode getMode() {
        return OrstedMode.byId(Byte.toUnsignedInt(entityData.get(DATA_MODE)));
    }

    public void setMode(OrstedMode mode) {
        if (level().isClientSide || mode == null) return;
        entityData.set(DATA_MODE, (byte) mode.getId());
        getNavigation().stop();
        setPlayerLikeRunning(false);
        setPlayerLikeCrouching(mode == OrstedMode.STAY);
        if (mode != OrstedMode.AUTONOMOUS && independentWorkGoal != null) {
            independentWorkGoal.interruptForHit(1);
        }
    }

    /** Определяет, занят ли Орстед следованием, движением или автономной задачей. */
    public boolean isWorkBusy() {
        if (independentWorkGoal != null && independentWorkGoal.isBusy()) return true;
        if (!getNavigation().isDone() || isSprinting()) return true;
        if (getMode() == OrstedMode.FOLLOW && getOwner() instanceof Player owner) {
            return owner.getDeltaMovement().horizontalDistanceSqr() > 0.001D;
        }
        return false;
    }

    public int getActivityInterruptTicks() {
        return activityInterruptTicks;
    }

    public void interruptCurrentWork(int ticks) {
        activityInterruptTicks = Math.max(activityInterruptTicks, ticks);
        if (independentWorkGoal != null) independentWorkGoal.interruptForHit(ticks);
        getNavigation().stop();
        setPlayerLikeRunning(false);
    }

    /** Сохраняет предметы, добытые автономными задачами. */
    public boolean storeItemFromWork(ItemStack stack) {
        return storeItem(stack);
    }

    public boolean isPlayerLikeCrouching() {
        return playerLikeCrouching;
    }

    public void setPlayerLikeRunning(boolean running) {
        this.playerLikeRunning = running;
        setSprinting(running);

        // У мобов флаг sprint сам по себе не добавляет ускорение игрока.
        // Поэтому применяем такой же относительный бонус к скорости передвижения.
        AttributeInstance movement = getAttribute(Attributes.MOVEMENT_SPEED);
        if (movement == null) return;
        if (running) {
            if (movement.getModifier(PLAYER_SPRINT_BOOST_ID) == null) {
                movement.addTransientModifier(new AttributeModifier(
                        PLAYER_SPRINT_BOOST_ID, "Orsted player sprint boost", 0.30D,
                        AttributeModifier.Operation.MULTIPLY_TOTAL));
            }
        } else {
            movement.removeModifier(PLAYER_SPRINT_BOOST_ID);
        }
    }

    public boolean isPlayerLikeRunning() {
        return playerLikeRunning;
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

    /** В ночное время Орстед самостоятельно ложится на известную кровать и просыпается при опасности. */
    private void updateBedResting() {
        if (restCheckCooldown > 0) {
            restCheckCooldown--;
            return;
        }
        restCheckCooldown = 20;

        long time = level().getDayTime() % 24000L;
        boolean night = time >= 13000L && time <= 23000L;
        boolean bedValid = hasBedSpawn
                && bedSpawnDimension.equals(level().dimension().location().toString())
                && level().hasChunkAt(bedSpawnPos)
                && level().getBlockState(bedSpawnPos).is(BlockTags.BEDS);
        boolean dangerNearby = !level().getEntitiesOfClass(Monster.class,
                getBoundingBox().inflate(12.0D, 6.0D, 12.0D)).isEmpty();

        if (isSleeping()) {
            if (!night || !bedValid || dangerNearby || isOnFire()) {
                stopSleeping();
                if (dangerNearby) setReactionFromAwareness(OrstedReaction.ALERT, 32);
            }
            return;
        }

        if (!night || !bedValid || dangerNearby || isInWaterOrBubble()) return;
        if (distanceToSqr(Vec3.atCenterOf(bedSpawnPos)) <= 6.25D) {
            getNavigation().stop();
            setPlayerLikeRunning(false);
            startSleeping(bedSpawnPos);
            setReactionFromAwareness(OrstedReaction.RELIEVED, 24);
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
                level().playSound(null, blockPosition(), SoundEvents.NOTE_BLOCK_CHIME.value(),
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

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("OrstedFoodLevel", foodLevel);
        tag.putFloat("OrstedSaturation", saturationLevel);
        tag.put("OrstedInventory", inventory.serializeNBT());
        tag.putBoolean("OrstedHasBedSpawn", hasBedSpawn);
        tag.putInt("OrstedRespawnProtectionTicks", respawnProtectionTicks);
        tag.putByte("OrstedMode", (byte) getMode().getId());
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
        sanitizeWorkHands();
        hasBedSpawn = tag.getBoolean("OrstedHasBedSpawn");
        respawnProtectionTicks = Math.max(0, tag.getInt("OrstedRespawnProtectionTicks"));
        OrstedMode savedMode = tag.contains("OrstedMode")
                ? OrstedMode.byId(Byte.toUnsignedInt(tag.getByte("OrstedMode")))
                : (tag.getBoolean("OrstedManualStay") ? OrstedMode.STAY : OrstedMode.FOLLOW);
        setMode(savedMode);
        setInvulnerable(respawnProtectionTicks > 0);
        if (hasBedSpawn) {
            bedSpawnPos = BlockPos.of(tag.getLong("OrstedBedPos"));
            bedSpawnDimension = tag.getString("OrstedBedDimension");
        }
    }
}
