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
import net.minecraft.world.Container;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.ProjectileWeaponItem;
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
import ru.kiyuniya.orsted.ai.OrstedAmbientBrain;
import ru.kiyuniya.orsted.ai.OrstedRecognitionSystem;
import ru.kiyuniya.orsted.ai.OrstedCombatSystem;
import ru.kiyuniya.orsted.ai.PlayerLikeBrainGoal;
import net.minecraftforge.common.ToolActions;
import java.util.UUID;
import ru.kiyuniya.orsted.ai.OrstedAwareness;
import ru.kiyuniya.orsted.ai.OrstedEnvironmentBrain;
import ru.kiyuniya.orsted.ai.OrstedAidSystem;
import ru.kiyuniya.orsted.ai.OrstedAttentionSystem;
import ru.kiyuniya.orsted.ai.OrstedSocialBrain;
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
    private static final EntityDataAccessor<Boolean> DATA_PLAYER_CROUCHING =
            SynchedEntityData.defineId(OrstedEntity.class, EntityDataSerializers.BOOLEAN);
    private static final UUID PLAYER_SPRINT_BOOST_ID = UUID.fromString("b2d45a4c-82a1-4eab-8d63-4f9b3d6a5c21");
    private static final int INVENTORY_SIZE = 36;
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
    private BlockPos homePosition = BlockPos.ZERO;
    private String homeDimension = "";
    private boolean hasHome;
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
    private PlayerLikeBrainGoal brainGoal;
    private final OrstedAwareness awareness = new OrstedAwareness(this);
    private final OrstedEnvironmentBrain environmentBrain = new OrstedEnvironmentBrain(this);
    private final OrstedAidSystem aidSystem = new OrstedAidSystem(this);
    private final OrstedAttentionSystem attentionSystem = new OrstedAttentionSystem(this);
    private final OrstedSocialBrain socialBrain = new OrstedSocialBrain(this);
    private final OrstedCombatSystem combat = new OrstedCombatSystem(this);
    private final OrstedAmbientBrain ambientBrain = new OrstedAmbientBrain(this);
    private final OrstedRecognitionSystem recognition = new OrstedRecognitionSystem(this);

    public OrstedEntity(EntityType<? extends TamableAnimal> type, Level level) {
        super(type, level);
        setCustomName(Component.literal("Орстед"));
        setCustomNameVisible(true);
        setMaxUpStep(0.6F);
        getNavigation().setCanFloat(true);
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
                // Кулаки игрока: урон оружия добавляется модификаторами предмета в основной руке.
                .add(Attributes.ATTACK_DAMAGE, 1.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.13D)
                .add(Attributes.FOLLOW_RANGE, 32.0D)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0.0D);
    }

    @Override
    protected void registerGoals() {
        // Один мозг управляет всем поведением: следование, поза, движение, прыжки и idle.
        // Мы намеренно не добавляем типичные FollowOwner/RandomStroll цели мобов.
        // Один планировщик владеет MOVE/LOOK/JUMP и сам переключает задачи по приоритетам.
        // Отдельные цели следования и добычи здесь намеренно не конкурируют между собой.
        brainGoal = new PlayerLikeBrainGoal(this);
        goalSelector.addGoal(0, brainGoal);
        setCanPickUpLoot(true);
    }

    @Override
    protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(DATA_REACTION, (byte) OrstedReaction.IDLE.getId());
        entityData.define(DATA_REACTION_TICKS, 0);
        entityData.define(DATA_MODE, (byte) OrstedMode.ACTIVE.getId());
        entityData.define(DATA_PLAYER_CROUCHING, false);
    }

    public OrstedAwareness getAwareness() {
        return awareness;
    }

    public OrstedEnvironmentBrain getEnvironmentBrain() {
        return environmentBrain;
    }

    /** Позиция сохранённой кровати, если она существует в текущем измерении. */
    public boolean hasHome() {
        return hasHome;
    }

    public BlockPos getHomePosition() {
        if (!hasHome || !homeDimension.equals(level().dimension().location().toString())) return null;
        return homePosition;
    }

    public void setHomePosition(BlockPos position) {
        if (position == null) {
            hasHome = false;
            homePosition = BlockPos.ZERO;
            homeDimension = "";
            return;
        }
        homePosition = position.immutable();
        homeDimension = level().dimension().location().toString();
        hasHome = true;
    }

    /** Кровать, поставленная в собственном доме, становится его постоянной кроватью. */
    public void setHomeBedPosition(BlockPos position) {
        bedSpawnPos = position.immutable();
        bedSpawnDimension = level().dimension().location().toString();
        hasBedSpawn = true;
    }

    public BlockPos getSavedBedPosition() {
        if (!hasBedSpawn || !bedSpawnDimension.equals(level().dimension().location().toString())) return null;
        if (!level().hasChunkAt(bedSpawnPos) || !level().getBlockState(bedSpawnPos).is(BlockTags.BEDS)) return null;
        return bedSpawnPos;
    }

    public OrstedAmbientBrain getAmbient() {
        return ambientBrain;
    }

    public OrstedRecognitionSystem getRecognition() {
        return recognition;
    }

    public OrstedCombatSystem getCombat() {
        return combat;
    }

    public OrstedSocialBrain getSocialBrain() {
        return socialBrain;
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

    /** Голова свободно поворачивается лишь примерно на 48°; дальше разворачивается корпус. */
    @Override
    public int getMaxHeadYRot() {
        return 48;
    }

    /** Убираем чрезмерный наклон вверх/вниз, чтобы шея не выглядела сломанной. */
    @Override
    public int getMaxHeadXRot() {
        return 30;
    }

    /** Плавная скорость движения головы при переводе взгляда. */
    @Override
    public int getHeadRotSpeed() {
        return 8;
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
            setMode(OrstedMode.ACTIVE);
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
            if (accepted) {
                socialBrain.onSignal(OrstedSocialBrain.Signal.ITEM_GIFT, 1.5D);
                if (!player.getAbilities().instabuild) held.shrink(1);
            } else {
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

        if ((isUtilityTool(offered) || isMeleeWeapon(offered)) && getItemBySlot(EquipmentSlot.MAINHAND).isEmpty()) {
            setItemSlot(EquipmentSlot.MAINHAND, offered.copyWithCount(1));
            return true;
        }
        if (isShield(offered) && getItemBySlot(EquipmentSlot.OFFHAND).isEmpty()) {
            setItemSlot(EquipmentSlot.OFFHAND, offered.copyWithCount(1));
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

    /** В руки Орстеда можно класть любые предметы, кроме оружия дальнего боя, для которого нет логики. */
    public static boolean isAllowedHandItem(ItemStack stack) {
        if (stack.isEmpty()) return false;
        return !(stack.getItem() instanceof TridentItem);
    }

    /** Лук или арбалет. */
    public static boolean isRangedWeapon(ItemStack stack) {
        return !stack.isEmpty() && (stack.getItem() instanceof BowItem || stack.getItem() instanceof CrossbowItem);
    }

    /** Индекс слота со стрелами в инвентаре или -1. */
    public int findAmmoSlot() {
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (!stack.isEmpty() && stack.getItem() instanceof ArrowItem) return slot;
        }
        return -1;
    }

    public boolean hasAmmo() {
        return findAmmoSlot() >= 0;
    }

    /** Есть ли лук/арбалет (в руке или инвентаре) и стрелы к нему. */
    public boolean canShootRanged() {
        if (!hasAmmo()) return false;
        if (isRangedWeapon(getItemBySlot(EquipmentSlot.MAINHAND))) return true;
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            if (isRangedWeapon(inventory.getStackInSlot(slot))) return true;
        }
        return false;
    }

    /** Берёт в руку лук (или арбалет) из инвентаря. */
    public void equipRangedWeapon() {
        ItemStack current = getItemBySlot(EquipmentSlot.MAINHAND);
        if (isRangedWeapon(current)) return;
        int bestSlot = -1;
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack candidate = inventory.getStackInSlot(slot);
            if (!isRangedWeapon(candidate)) continue;
            if (bestSlot < 0 || candidate.getItem() instanceof BowItem) bestSlot = slot;
        }
        if (bestSlot < 0) return;
        ItemStack picked = inventory.extractItem(bestSlot, 1, false);
        if (picked.isEmpty()) return;
        if (!current.isEmpty() && !storeItem(current.copy())) {
            inventory.insertItem(bestSlot, picked, false);
            return;
        }
        setItemSlot(EquipmentSlot.MAINHAND, picked);
    }

    /** Заряжаемое оружие (арбалет) берёт стрелы из инвентаря Орстеда, как игрок. */
    @Override
    public ItemStack getProjectile(ItemStack weapon) {
        if (weapon.getItem() instanceof ProjectileWeaponItem) {
            int slot = findAmmoSlot();
            if (slot >= 0) return inventory.getStackInSlot(slot);
        }
        return ItemStack.EMPTY;
    }

    private int bunnyHopCooldown;
    /** Собственные грядки Орстеда (позиции культур) и его печь. */
    private final java.util.List<BlockPos> plots = new java.util.ArrayList<>();
    private BlockPos furnacePos;

    public java.util.List<BlockPos> getPlots() {
        return plots;
    }

    public BlockPos getFurnacePos() {
        return furnacePos;
    }

    public void setFurnacePos(BlockPos pos) {
        this.furnacePos = pos;
    }

    /**
     * «Бег прыжками» — привычка игроков: во время спринта на открытой местности иногда подпрыгивают.
     * Не срабатывает при приседании, в воде, на транспорте и под низким потолком.
     */
    public void tryBunnyHop() {
        if (bunnyHopCooldown > 0) {
            bunnyHopCooldown--;
            return;
        }
        if (!onGround() || isInWaterOrBubble() || playerLikeCrouching || isPassenger() || !playerLikeRunning) return;
        BlockPos head = blockPosition().above(2);
        if (!level().getBlockState(head).getCollisionShape(level(), head).isEmpty()) return;
        getJumpControl().jump();
        bunnyHopCooldown = 9 + random.nextInt(8);
    }

    /** Оружие ближнего боя: меч или топор. */
    public static boolean isMeleeWeapon(ItemStack stack) {
        return !stack.isEmpty() && (stack.getItem() instanceof SwordItem || stack.getItem() instanceof AxeItem);
    }

    public static boolean isShield(ItemStack stack) {
        return !stack.isEmpty() && (stack.getItem() instanceof ShieldItem
                || stack.canPerformAction(ToolActions.SHIELD_BLOCK));
    }

    /** Условная «скорость урона» предмета в основной руке (урон × скорость атаки). */
    private double meleeScore(ItemStack stack) {
        double damage = 1.0D;
        double speed = 4.0D;
        if (!stack.isEmpty()) {
            for (AttributeModifier modifier : stack.getAttributeModifiers(EquipmentSlot.MAINHAND)
                    .get(Attributes.ATTACK_DAMAGE)) {
                damage += modifier.getAmount();
            }
            for (AttributeModifier modifier : stack.getAttributeModifiers(EquipmentSlot.MAINHAND)
                    .get(Attributes.ATTACK_SPEED)) {
                speed += modifier.getAmount();
            }
        }
        return damage * Math.max(0.5D, speed);
    }

    /** Берёт в руку лучший меч/топор из инвентаря, если он сильнее того, что уже в руке. */
    public void equipBestMeleeWeapon() {
        ItemStack current = getItemBySlot(EquipmentSlot.MAINHAND);
        double bestScore = meleeScore(current);
        int bestSlot = -1;
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack candidate = inventory.getStackInSlot(slot);
            if (!isMeleeWeapon(candidate)) continue;
            double score = meleeScore(candidate);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = slot;
            }
        }
        if (bestSlot < 0) return;
        ItemStack picked = inventory.extractItem(bestSlot, 1, false);
        if (picked.isEmpty()) return;
        if (!current.isEmpty() && !storeItem(current.copy())) {
            inventory.insertItem(bestSlot, picked, false);
            return;
        }
        setItemSlot(EquipmentSlot.MAINHAND, picked);
    }

    /** Берёт щит во вторую руку, если он есть в инвентаре, а рука свободна или занята не щитом. */
    public void equipShieldIfAvailable() {
        ItemStack current = getItemBySlot(EquipmentSlot.OFFHAND);
        if (isShield(current)) return;
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            if (!isShield(inventory.getStackInSlot(slot))) continue;
            ItemStack picked = inventory.extractItem(slot, 1, false);
            if (picked.isEmpty()) return;
            if (!current.isEmpty() && !storeItem(current.copy())) {
                inventory.insertItem(slot, picked, false);
                return;
            }
            setItemSlot(EquipmentSlot.OFFHAND, picked);
            return;
        }
    }

    /** Расход сытости на нагрузку (бой, тяжёлые действия). */
    public void applyExertion(float amount) {
        if (!OrstedConfig.ENABLE_HUNGER.get()) return;
        if (saturationLevel > 0.0F) {
            saturationLevel = Math.max(0.0F, saturationLevel - amount);
        } else if (foodLevel > 0 && random.nextInt(8) == 0) {
            foodLevel--;
        }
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
        // Как игрок, сначала ест самую сытную еду (приготовленную), а не сырую.
        int bestSlot = -1;
        int bestNutrition = -1;
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (!stack.isEdible()) continue;
            FoodProperties food = stack.getFoodProperties(this);
            int nutrition = food == null ? 0 : food.getNutrition();
            if (nutrition > bestNutrition) {
                bestNutrition = nutrition;
                bestSlot = slot;
            }
        }
        if (bestSlot < 0) return false;
        ItemStack stack = inventory.getStackInSlot(bestSlot);
        if (!eatFood(stack)) return false;
        if (stack.isEmpty()) inventory.setStackInSlot(bestSlot, ItemStack.EMPTY);
        return true;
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

        // Any active navigation is treated as sprinting, including independent work.
        // Crouching, swimming, passengers, and sleeping keep their normal movement state.
        boolean shouldSprint = !getNavigation().isDone()
                && !isPassenger()
                && !isInWaterOrBubble()
                && !isSleeping()
                && !isPlayerLikeCrouching()
                && activityInterruptTicks <= 0;
        setPlayerLikeRunning(shouldSprint);

        awareness.tick();
        environmentBrain.tick();
        socialBrain.tick();
        ambientBrain.tick();
        recognition.tick();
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
        if (isPassenger() || getPose() == Pose.SLEEPING || isFallFlying()) return;

        boolean swimming = isInWater();
        setSwimming(swimming);
        if (swimming) {
            setShiftKeyDown(false);
            setPose(Pose.SWIMMING);
            return;
        }

        boolean crouching = entityData.get(DATA_PLAYER_CROUCHING) || isOrderedToSit();
        setShiftKeyDown(crouching);
        setPose(crouching ? Pose.CROUCHING : Pose.STANDING);
    }

    /** Устанавливается контроллером игрокоподобного поведения на сервере. */
    public void setPlayerLikeCrouching(boolean crouching) {
        this.playerLikeCrouching = crouching;
        if (!level().isClientSide) entityData.set(DATA_PLAYER_CROUCHING, crouching);
        // Shift — только синхронизируемая поза игрока. Это не команда питомцу сидеть.
        if (isOrderedToSit()) setOrderedToSit(false);
        updateCrouchPose();
    }

    /** Сохранено для совместимости с прежними GUI/модами; режим «сидеть» удалён. */
    public boolean isManualStayRequested() {
        return false;
    }

    public OrstedMode getMode() {
        return OrstedMode.byId(Byte.toUnsignedInt(entityData.get(DATA_MODE)));
    }

    public void setMode(OrstedMode mode) {
        if (level().isClientSide || mode == null) return;
        entityData.set(DATA_MODE, (byte) mode.getId());
        if (brainGoal != null) brainGoal.cancelCurrentTask();
        getNavigation().stop();
        setPlayerLikeRunning(false);
        setPlayerLikeCrouching(false);
        setOrderedToSit(false);
    }

    /** Определяет, занят ли Орстед следованием, движением или автономной задачей. */
    public boolean isWorkBusy() {
        return (brainGoal != null && brainGoal.isDoingWork())
                || !getNavigation().isDone() || isSprinting();
    }

    /** True only while an autonomous task is actively running, not during ordinary follow navigation. */
    public boolean isPerformingAutonomousTask() {
        return brainGoal != null && brainGoal.isDoingWork();
    }

    public int getActivityInterruptTicks() {
        return activityInterruptTicks;
    }

    public void interruptCurrentWork(int ticks) {
        activityInterruptTicks = Math.max(activityInterruptTicks, ticks);
        if (brainGoal != null) brainGoal.interruptCurrentTask(ticks);
        getNavigation().stop();
        setPlayerLikeRunning(false);
    }

    /** Сохраняет предметы, добытые автономными задачами. */
    public boolean storeItemFromWork(ItemStack stack) {
        return storeItem(stack);
    }

    public boolean isPlayerLikeCrouching() {
        return entityData.get(DATA_PLAYER_CROUCHING);
    }

    public void setPlayerLikeRunning(boolean running) {
        this.playerLikeRunning = running;
        setSprinting(running);

        AttributeInstance movement = getAttribute(Attributes.MOVEMENT_SPEED);
        if (movement == null) return;
        if (running) {
            if (movement.getModifier(PLAYER_SPRINT_BOOST_ID) == null) {
                movement.addTransientModifier(new AttributeModifier(
                        PLAYER_SPRINT_BOOST_ID, "Orsted player sprint boost", 0.35D,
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
            } else if ((isUtilityTool(stored) || isMeleeWeapon(stored))
                    && getItemBySlot(EquipmentSlot.MAINHAND).isEmpty()) {
                setItemSlot(EquipmentSlot.MAINHAND, stored.copyWithCount(1));
                stored.shrink(1);
                if (stored.isEmpty()) {
                    inventory.setStackInSlot(slotIndex, ItemStack.EMPTY);
                }
                return;
            } else if (isShield(stored) && getItemBySlot(EquipmentSlot.OFFHAND).isEmpty()) {
                setItemSlot(EquipmentSlot.OFFHAND, stored.copyWithCount(1));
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
        // Как у игрока: уже выбранная кровать остаётся точкой возрождения, пока она существует.
        // Если её чанк сейчас не загружен, точку тоже не трогаем.
        if (hasBedSpawn && bedSpawnDimension.equals(level().dimension().location().toString())
                && (!level().hasChunkAt(bedSpawnPos) || level().getBlockState(bedSpawnPos).is(BlockTags.BEDS))) {
            return;
        }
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

    /**
     * Сохраняет запасы при гибели владельца.
     * Орстед использует ближайший сундук/бочку либо пытается поставить сундук
     * из собственного запаса или из инвентаря владельца. Если место/материалы
     * недоступны, он не уничтожает вещи, а выбрасывает их рядом с местом гибели.
     */
    public void stashSuppliesAtOwnerDeath(Player owner) {
        if (level().isClientSide || owner == null || owner.level() != level()) return;

        BlockPos deathPos = owner.blockPosition();
        Container container = findNearbyStorage(deathPos);
        BlockPos storagePos = container == null ? null : findStoragePosition(deathPos);

        if (container == null) {
            BlockPos placePos = findSafeChestPosition(deathPos);
            if (placePos != null && createEmergencyChest(owner, placePos)) {
                BlockEntity blockEntity = level().getBlockEntity(placePos);
                if (blockEntity instanceof Container created) {
                    container = created;
                    storagePos = placePos;
                }
            }
        }

        if (container == null) {
            dropStoredSupplies(deathPos);
            owner.displayClientMessage(Component.literal(
                    "Орстед не нашёл безопасного места для сундука и оставил припасы рядом."), false);
            return;
        }

        // Сначала кладёт припасы владельца, затем свои материалы. Частичные остатки
        // всегда остаются предметами в мире, а не удаляются из инвентаря.
        transferPlayerInventory(owner, container, storagePos);
        transferOwnInventory(container, storagePos);
        container.setChanged();
        level().playSound(null, storagePos, SoundEvents.CHEST_CLOSE, SoundSource.BLOCKS, 0.7F, 0.9F);
        owner.displayClientMessage(Component.literal(
                "Орстед сложил припасы в сундук рядом с местом гибели."), false);
    }

    private Container findNearbyStorage(BlockPos center) {
        for (int radius = 0; radius <= 4; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dy = -1; dy <= 2; dy++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                        BlockPos pos = center.offset(dx, dy, dz);
                        if (!level().hasChunkAt(pos)) continue;
                        BlockState state = level().getBlockState(pos);
                        if (!(state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST)
                                || state.is(Blocks.BARREL))) continue;
                        BlockEntity blockEntity = level().getBlockEntity(pos);
                        if (blockEntity instanceof Container container) return container;
                    }
                }
            }
        }
        return null;
    }

    private BlockPos findStoragePosition(BlockPos center) {
        for (int radius = 0; radius <= 4; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dy = -1; dy <= 2; dy++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        BlockPos pos = center.offset(dx, dy, dz);
                        if (!level().hasChunkAt(pos)) continue;
                        BlockState state = level().getBlockState(pos);
                        if (state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST)
                                || state.is(Blocks.BARREL)) return pos;
                    }
                }
            }
        }
        return center;
    }

    private BlockPos findSafeChestPosition(BlockPos center) {
        for (int radius = 0; radius <= 3; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    for (int dy = 0; dy <= 1; dy++) {
                        BlockPos pos = center.offset(dx, dy, dz);
                        BlockPos above = pos.above();
                        BlockPos floor = pos.below();
                        if (!level().hasChunkAt(pos) || !level().hasChunkAt(above)
                                || !level().hasChunkAt(floor)) continue;
                        BlockState current = level().getBlockState(pos);
                        BlockState upper = level().getBlockState(above);
                        BlockState support = level().getBlockState(floor);
                        if (!current.getFluidState().isEmpty() || !upper.getFluidState().isEmpty()
                                || !current.getCollisionShape(level(), pos).isEmpty()
                                || !upper.getCollisionShape(level(), above).isEmpty()
                                || !support.blocksMotion() || isHazard(support)) continue;
                        if (level().getBlockEntity(pos) != null) continue;
                        return pos.immutable();
                    }
                }
            }
        }
        return null;
    }

    private boolean createEmergencyChest(Player owner, BlockPos position) {
        int ownChestSlot = findInventoryItem(Items.CHEST);
        int ownerChestSlot = -1;
        for (int i = 0; i < owner.getInventory().items.size(); i++) {
            if (owner.getInventory().items.get(i).is(Items.CHEST)) {
                ownerChestSlot = i;
                break;
            }
        }
        int plankSlot = findInventoryItem(Items.OAK_PLANKS);
        boolean craftChest = ownChestSlot < 0 && ownerChestSlot < 0
                && plankSlot >= 0 && inventory.getStackInSlot(plankSlot).getCount() >= 8;

        if (ownChestSlot < 0 && ownerChestSlot < 0 && !craftChest) return false;
        if (!level().setBlock(position, Blocks.CHEST.defaultBlockState(), 3)) return false;

        if (ownChestSlot >= 0) {
            inventory.extractItem(ownChestSlot, 1, false);
        } else if (ownerChestSlot >= 0) {
            owner.getInventory().removeItem(ownerChestSlot, 1);
        } else {
            inventory.extractItem(plankSlot, 8, false);
        }
        return level().getBlockEntity(position) instanceof Container;
    }

    private int findInventoryItem(net.minecraft.world.item.Item item) {
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            if (inventory.getStackInSlot(slot).is(item)) return slot;
        }
        return -1;
    }

    private void transferPlayerInventory(Player owner, Container container, BlockPos dropPosition) {
        for (int slot = 0; slot < owner.getInventory().items.size(); slot++) {
            ItemStack stack = owner.getInventory().items.get(slot);
            if (stack.isEmpty()) continue;
            ItemStack remainder = insertIntoContainer(container, stack.copy());
            // Не помещённый остаток остаётся в инвентаре игрока и будет обработан
            // обычной логикой смерти Minecraft — повторно на землю его не выбрасываем.
            owner.getInventory().setItem(slot, remainder);
        }

        for (int slot = 0; slot < owner.getInventory().armor.size(); slot++) {
            ItemStack stack = owner.getInventory().armor.get(slot);
            if (stack.isEmpty()) continue;
            ItemStack remainder = insertIntoContainer(container, stack.copy());
            owner.getInventory().armor.set(slot, remainder);
        }

        for (int slot = 0; slot < owner.getInventory().offhand.size(); slot++) {
            ItemStack stack = owner.getInventory().offhand.get(slot);
            if (stack.isEmpty()) continue;
            ItemStack remainder = insertIntoContainer(container, stack.copy());
            owner.getInventory().offhand.set(slot, remainder);
        }
    }

    private void transferOwnInventory(Container container, BlockPos dropPosition) {
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (stack.isEmpty()) continue;
            ItemStack remainder = insertIntoContainer(container, stack.copy());
            // Если контейнер заполнен, остаток сохраняется в слоте самого Орстеда.
            inventory.setStackInSlot(slot, remainder);
        }
    }

    private ItemStack insertIntoContainer(Container container, ItemStack incoming) {
        ItemStack remainder = incoming.copy();
        for (int slot = 0; slot < container.getContainerSize() && !remainder.isEmpty(); slot++) {
            if (!container.canPlaceItem(slot, remainder)) continue;
            ItemStack current = container.getItem(slot);
            if (current.isEmpty()) {
                int moved = Math.min(remainder.getCount(), container.getMaxStackSize());
                ItemStack placed = remainder.copyWithCount(moved);
                container.setItem(slot, placed);
                remainder.shrink(moved);
            } else if (ItemStack.isSameItemSameTags(current, remainder)) {
                int capacity = Math.min(current.getMaxStackSize(), container.getMaxStackSize())
                        - current.getCount();
                if (capacity > 0) {
                    int moved = Math.min(capacity, remainder.getCount());
                    current.grow(moved);
                    remainder.shrink(moved);
                }
            }
        }
        return remainder;
    }

    private void dropStoredSupplies(BlockPos position) {
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (!stack.isEmpty()) {
                net.minecraft.world.level.block.Block.popResource(level(), position, stack.copy());
                inventory.setStackInSlot(slot, ItemStack.EMPTY);
            }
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
        tag.putBoolean("OrstedHasHome", hasHome);
        if (hasHome) {
            tag.putLong("OrstedHomePos", homePosition.asLong());
            tag.putString("OrstedHomeDimension", homeDimension);
        }
        tag.putInt("OrstedRespawnProtectionTicks", respawnProtectionTicks);
        tag.putByte("OrstedMode", (byte) getMode().getId());
        tag.put("OrstedSocial", socialBrain.save());
        tag.put("OrstedRecognition", recognition.save());
        tag.putLongArray("OrstedPlots", plots.stream().mapToLong(BlockPos::asLong).toArray());
        if (furnacePos != null) tag.putLong("OrstedFurnace", furnacePos.asLong());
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
        hasHome = tag.getBoolean("OrstedHasHome");
        if (hasHome) {
            homePosition = BlockPos.of(tag.getLong("OrstedHomePos"));
            homeDimension = tag.getString("OrstedHomeDimension");
        }
        respawnProtectionTicks = Math.max(0, tag.getInt("OrstedRespawnProtectionTicks"));
        OrstedMode savedMode = tag.contains("OrstedMode")
                ? OrstedMode.byId(Byte.toUnsignedInt(tag.getByte("OrstedMode")))
                : (tag.getBoolean("OrstedManualStay") ? OrstedMode.PASSIVE : OrstedMode.ACTIVE);
        setMode(savedMode);
        if (tag.contains("OrstedSocial")) socialBrain.load(tag.getCompound("OrstedSocial"));
        if (tag.contains("OrstedRecognition")) recognition.load(tag.getCompound("OrstedRecognition"));
        plots.clear();
        for (long packed : tag.getLongArray("OrstedPlots")) plots.add(BlockPos.of(packed));
        furnacePos = tag.contains("OrstedFurnace") ? BlockPos.of(tag.getLong("OrstedFurnace")) : null;
        setInvulnerable(respawnProtectionTicks > 0);
        if (hasBedSpawn) {
            bedSpawnPos = BlockPos.of(tag.getLong("OrstedBedPos"));
            bedSpawnDimension = tag.getString("OrstedBedDimension");
        }
    }
}
