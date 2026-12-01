package ru.kiyuniya.orsted.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.items.ItemStackHandler;
import ru.kiyuniya.orsted.data.OrstedWorldMemory;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedMode;
import ru.kiyuniya.orsted.entity.OrstedReaction;

import java.util.Comparator;
import java.util.List;

/**
 * Environmental decision layer.
 *
 * Perceives living and non-living things, interprets local terrain and selects
 * a small number of safe actions. It does not own the main navigation except
 * during an emergency. The ordinary brain remains responsible for follow/work
 * priorities.
 */
public final class OrstedEnvironmentBrain {
    private final OrstedEntity orsted;

    private int scanCooldown;
    private int boatCooldown;
    private int rescueCooldown;
    private int reactionCooldown;
    private int pendingBoatTicks;
    private int pendingMessageCooldown;
    private Boat preparedBoat;
    private boolean preparedBoatWasUsed;
    private String lastBiomeKey = "";
    private String lastObservedLandmark = "";
    private LivingEntity hazardTarget;
    private int hazardTicks;
    private boolean suffocationRescue;
    private String hazardKind = "";
    private LivingEntity aggressor;
    private int aggressorTicks;

    private record BoatMaterial(Item planks, Item boatItem, Boat.Type type) { }

    private static final List<BoatMaterial> BOAT_MATERIALS = List.of(
            new BoatMaterial(Items.OAK_PLANKS, Items.OAK_BOAT, Boat.Type.OAK),
            new BoatMaterial(Items.SPRUCE_PLANKS, Items.SPRUCE_BOAT, Boat.Type.SPRUCE),
            new BoatMaterial(Items.BIRCH_PLANKS, Items.BIRCH_BOAT, Boat.Type.BIRCH),
            new BoatMaterial(Items.JUNGLE_PLANKS, Items.JUNGLE_BOAT, Boat.Type.JUNGLE),
            new BoatMaterial(Items.ACACIA_PLANKS, Items.ACACIA_BOAT, Boat.Type.ACACIA),
            new BoatMaterial(Items.DARK_OAK_PLANKS, Items.DARK_OAK_BOAT, Boat.Type.DARK_OAK),
            new BoatMaterial(Items.MANGROVE_PLANKS, Items.MANGROVE_BOAT, Boat.Type.MANGROVE),
            new BoatMaterial(Items.CHERRY_PLANKS, Items.CHERRY_BOAT, Boat.Type.CHERRY),
            new BoatMaterial(Items.BAMBOO_PLANKS, Items.BAMBOO_RAFT, Boat.Type.BAMBOO)
    );

    public OrstedEnvironmentBrain(OrstedEntity orsted) {
        this.orsted = orsted;
    }

    /** Called from the owning brain after urgent owner-threat checks, before routine work. */
    public boolean tickOwnerEnvironment(Player owner) {
        if (orsted.level().isClientSide || !(orsted.level() instanceof ServerLevel level)) return false;
        if (hazardTicks > 0 && hazardTarget != null && hazardTarget.isAlive()) {
            if (handleEmergency(level, hazardTarget)) return true;
        }

        if (owner == null || !owner.isAlive() || owner.level() != level) return false;

        if (aggressorTicks > 0 && aggressor != null && aggressor.isAlive()
                && orsted.distanceToSqr(aggressor) < 14.0D * 14.0D) {
            Vec3 away = orsted.position().subtract(aggressor.position());
            away = new Vec3(away.x, 0.0D, away.z);
            if (away.lengthSqr() < 0.01D) away = new Vec3(1.0D, 0.0D, 0.0D);
            Vec3 retreat = orsted.position().add(away.normalize().scale(8.0D));
            orsted.setPlayerLikeRunning(false);
            orsted.getLookControl().setLookAt(aggressor, 20.0F, 20.0F);
            if (orsted.getNavigation().isDone()) {
                orsted.getNavigation().moveTo(retreat.x, retreat.y, retreat.z, 1.0D);
            }
            return true;
        }

        // Joining the owner's boat is the highest-priority non-emergency environmental action.
        if (owner.getVehicle() instanceof Boat ownerBoat) {
            if (!orsted.isPassenger() && ownerBoat.getPassengers().size() < 2
                    && orsted.startRiding(ownerBoat)) {
                preparedBoatWasUsed = true;
                preparedBoat = ownerBoat;
                orsted.setPlayerLikeRunning(false);
                orsted.setPlayerLikeCrouching(false);
                orsted.setReactionFromAwareness(OrstedReaction.RELIEVED, 24);
                return true;
            }
            if (orsted.isPassenger() && orsted.getVehicle() == ownerBoat) return true;

            // Не пытаемся вытолкнуть другого пассажира. Создаём отдельную лодку,
            // если у Орстеда есть собственная лодка или доски.
            if (ownerBoat.getPassengers().size() >= 2 && boatCooldown <= 0) {
                BlockPos water = findWaterNear(owner.blockPosition(), 5);
                if (water != null) {
                    preparedBoat = createBoat(level, water);
                    if (preparedBoat != null) {
                        pendingBoatTicks = 0;
                        preparedBoatWasUsed = false;
                        boatCooldown = 100;
                        orsted.setReactionFromAwareness(OrstedReaction.INTERESTED, 30);
                        owner.displayClientMessage(net.minecraft.network.chat.Component.literal(
                                "Орстед подготовил отдельную лодку: транспорт занят."), true);
                    }
                }
            }
        }

        if (preparedBoat != null) {
            if (!preparedBoat.isAlive()) {
                preparedBoat = null;
                pendingBoatTicks = 0;
            } else if (owner.getVehicle() == preparedBoat) {
                preparedBoatWasUsed = true;
                if (!orsted.isPassenger() && preparedBoat.getPassengers().size() < 2
                        && orsted.startRiding(preparedBoat)) {
                    orsted.setReactionFromAwareness(OrstedReaction.HAPPY, 22);
                    return true;
                }
            } else if (!preparedBoatWasUsed && preparedBoat.getPassengers().isEmpty()) {
                pendingBoatTicks++;
                // Даём владельцу возможность воспользоваться лодкой. Орстед ждёт у берега,
                // а не уходит вплавь и не бросает подготовленный транспорт.
                orsted.getNavigation().stop();
                orsted.setPlayerLikeRunning(false);
                orsted.getLookControl().setLookAt(preparedBoat, 25.0F, 25.0F);
                if (pendingBoatTicks > 120 && owner.distanceToSqr(preparedBoat) > 100.0D) {
                    ItemStack boatItem = new ItemStack(preparedBoat.getDropItem());
                    if (orsted.storeItemFromWork(boatItem)) {
                        preparedBoat.discard();
                        preparedBoat = null;
                        pendingBoatTicks = 0;
                        orsted.setReactionFromAwareness(OrstedReaction.NOD, 18);
                        return false;
                    }
                }
                return true;
            }
        }

        if (boatCooldown > 0) boatCooldown--;
        if (pendingMessageCooldown > 0) pendingMessageCooldown--;

        // Если игрок идёт к большой воде, Орстед готовит лодку вместо бессмысленного
        // входа в глубокую воду. На узком ручье он просто продолжает обычное следование.
        if (orsted.getMode() == OrstedMode.ACTIVE && boatCooldown <= 0
                && owner.getVehicle() == null && !owner.isPassenger()
                && owner.getDeltaMovement().horizontalDistanceSqr() > 0.018D
                && !OrstedContext.isUsingInterface(owner)) {
            BlockPos water = findWaterNear(owner.blockPosition(), 6);
            if (water != null && waterIsWide(level, water, owner.getDeltaMovement())) {
                preparedBoat = createBoat(level, water);
                boatCooldown = 20 * 15;
                if (preparedBoat != null) {
                    pendingBoatTicks = 0;
                    preparedBoatWasUsed = false;
                    orsted.setReactionFromAwareness(OrstedReaction.INTERESTED, 30);
                    orsted.getNavigation().stop();
                    orsted.getLookControl().setLookAt(preparedBoat, 25.0F, 25.0F);
                    return true;
                }

                // Ресурсов нет: Орстед не повторяет бесполезную попытку каждый тик.
                if (pendingMessageCooldown <= 0) {
                    owner.displayClientMessage(net.minecraft.network.chat.Component.literal(
                            "Орстед осмотрел воду, но ему нужна лодка или пять досок одного типа."), true);
                    pendingMessageCooldown = 20 * 20;
                }
                orsted.setReactionFromAwareness(OrstedReaction.THINKING, 26);
            }
        }
        return false;
    }

    /** Игрок указывает на блок: система оценивает и объект, и контекст действия. */
    public void onOwnerFocusBlock(Player owner, BlockPos position) {
        if (owner == null || owner != orsted.getOwner() || position == null
                || !orsted.level().hasChunkAt(position)) return;
        BlockState state = orsted.level().getBlockState(position);
        if (state.is(Blocks.CRAFTING_TABLE) || state.is(Blocks.FURNACE)
                || state.is(Blocks.BLAST_FURNACE) || state.is(Blocks.SMOKER)) {
            reactAt(OrstedReaction.THINKING, position, 30);
        } else if (state.hasBlockEntity()) {
            reactAt(OrstedReaction.CURIOUS, position, 26);
        } else if (state.is(Blocks.WATER) || state.is(Blocks.ICE)
                || state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE)) {
            reactAt(OrstedReaction.INTERESTED, position, 32);
        } else if (state.is(BlockTags.FLOWERS) || state.is(BlockTags.LOGS)
                || state.is(BlockTags.LEAVES)) {
            reactAt(OrstedReaction.CURIOUS, position, 22);
        } else if (isHazardBlock(state) || state.is(Blocks.LAVA)) {
            reactAt(OrstedReaction.ALERT, position, 34);
        }
    }

    /** Игрок взаимодействует с существом: Орстед учитывает тип существа и факт приручения. */
    public void onOwnerInteractEntity(Player owner, Entity target) {
        if (owner == null || owner != orsted.getOwner() || target == null) return;
        if (target instanceof TamableAnimal pet && pet.isTame()) {
            boolean sameOwner = pet.getOwnerUUID() != null
                    && pet.getOwnerUUID().equals(owner.getUUID());
            reactAt(sameOwner ? OrstedReaction.HAPPY : OrstedReaction.CURIOUS,
                    target.blockPosition(), 26);
        } else if (target instanceof Animal animal) {
            reactAt(animal.isBaby() ? OrstedReaction.HAPPY : OrstedReaction.INTERESTED,
                    target.blockPosition(), 26);
        } else if (target instanceof Villager) {
            reactAt(OrstedReaction.GREETING, target.blockPosition(), 26);
        } else if (target instanceof Monster) {
            reactAt(OrstedReaction.ALERT, target.blockPosition(), 30);
        } else if (target instanceof Player) {
            reactAt(OrstedReaction.CURIOUS, target.blockPosition(), 22);
        }
    }

    /** Установка/разрушение блока владельцем меняет локальный контекст. */
    public void onOwnerWorldAction(Player owner, BlockPos position, boolean placed) {
        if (owner == null || owner != orsted.getOwner() || position == null) return;
        if (placed) {
            reactAt(OrstedReaction.INTERESTED, position, 24);
        } else {
            reactAt(OrstedReaction.THINKING, position, 24);
        }
    }

    /** Редкое сенсорное сканирование окружающего мира; не управляет навигацией. */
    public void tick() {
        if (orsted.level().isClientSide || !orsted.isAlive()) return;
        if (scanCooldown > 0) scanCooldown--;
        if (reactionCooldown > 0) reactionCooldown--;
        if (rescueCooldown > 0) rescueCooldown--;
        if (boatCooldown > 0) boatCooldown--;
        if (hazardTicks > 0) hazardTicks--;
        if (aggressorTicks > 0) aggressorTicks--;
        else aggressor = null;

        if (scanCooldown > 0) return;
        scanCooldown = 35;
        observeBiomeAndTerrain();
        observeNearbyCreaturesAndObjects();
    }

    /** Forge-событие урона позволяет распознать не просто факт боли, а её причину. */
    public void onDamage(LivingEntity victim, DamageSource source) {
        if (victim == null || source == null || orsted.level().isClientSide) return;
        boolean isOwner = victim == orsted.getOwner();
        if (victim != orsted && !isOwner) return;

        String kind = source.getMsgId();
        if (victim == orsted && source.getEntity() instanceof LivingEntity attacker
                && attacker != orsted.getOwner()
                && !(attacker instanceof TamableAnimal pet && pet.isTame())) {
            aggressor = attacker;
            aggressorTicks = 100;
            orsted.setReactionFromAwareness(OrstedReaction.ALERT, 30);
        }

        if (kind.equals("inWall") || kind.equals("cramming")) {
            hazardTarget = victim;
            hazardTicks = 100;
            hazardKind = kind;
            suffocationRescue = true;
            orsted.setReactionFromAwareness(OrstedReaction.STARTLED, 34);
        } else if (kind.equals("drown") || kind.equals("lava") || kind.equals("inFire")
                || kind.equals("onFire") || kind.equals("hotFloor") || kind.equals("freeze")) {
            hazardTarget = victim;
            hazardTicks = 70;
            hazardKind = kind;
            suffocationRescue = false;
            orsted.setReactionFromAwareness(OrstedReaction.ALERT, 30);
        }
    }

    /** Дыхание заканчивается: запоминаем пострадавшего и ищем выход на поверхность. */
    public void onDrowning(LivingEntity victim) {
        if (victim == null || orsted.level().isClientSide) return;
        if (victim == orsted || victim == orsted.getOwner()) {
            hazardTarget = victim;
            hazardTicks = 80;
            hazardKind = "drown";
            suffocationRescue = false;
            orsted.setReactionFromAwareness(OrstedReaction.ALERT, 34);
        }
    }

    private boolean handleEmergency(ServerLevel level, LivingEntity victim) {
        if (rescueCooldown > 0) return false;
        rescueCooldown = 8;

        if (victim != orsted && "drown".equals(hazardKind)) {
            BlockPos water = findWaterNear(victim.blockPosition(), 3);
            if (water != null && boatCooldown <= 0) {
                Boat rescueBoat = createBoat(level, water);
                boatCooldown = 20 * 12;
                if (rescueBoat != null) {
                    preparedBoat = rescueBoat;
                    preparedBoatWasUsed = false;
                    pendingBoatTicks = 0;
                    orsted.getNavigation().stop();
                    orsted.setReactionFromAwareness(OrstedReaction.WORRIED, 36);
                    return true;
                }
            }
            BlockPos shore = findSafeLand(level, victim.blockPosition(), 10);
            if (shore != null) {
                orsted.setReactionFromAwareness(OrstedReaction.WORRIED, 36);
                orsted.getNavigation().moveTo(shore.getX() + 0.5D, shore.getY(), shore.getZ() + 0.5D, 1.15D);
                orsted.getLookControl().setLookAt(victim, 25.0F, 25.0F);
                return true;
            }
        }

        if (suffocationRescue) {
            BlockPos trappedBlock = findIntersectingSolidBlock(level, victim);
            if (trappedBlock != null) {
                // При реальной опасности жизни отмеченный игроком блок не защищён:
                // спасение важнее строительной памяти. BlockEntity и неразрушимые блоки
                // по-прежнему исключены, чтобы не уничтожать механизмы и защищённые блоки.
                if (level.destroyBlock(trappedBlock, true, orsted)) {
                    orsted.setReactionFromAwareness(OrstedReaction.RELIEVED, 36);
                    if (victim != orsted && orsted.distanceToSqr(victim) > 4.0D) {
                        orsted.getNavigation().moveTo(victim, 1.25D);
                    }
                    return true;
                }
            }
        }

        BlockPos safe = findSafeLand(level, victim.blockPosition(), 8);
        if (safe != null && victim == orsted) {
            orsted.setPlayerLikeRunning(true);
            orsted.getNavigation().moveTo(safe.getX() + 0.5D, safe.getY(), safe.getZ() + 0.5D, 1.5D);
            orsted.getLookControl().setLookAt(safe.getX() + 0.5D, safe.getY() + 1.0D, safe.getZ() + 0.5D);
            return true;
        }
        if (safe != null && victim != orsted) {
            orsted.getNavigation().moveTo(victim, 1.35D);
            orsted.setReactionFromAwareness(OrstedReaction.WORRIED, 30);
            return true;
        }
        return false;
    }

    private BlockPos findIntersectingSolidBlock(ServerLevel level, LivingEntity victim) {
        AABB body = victim.getBoundingBox().inflate(0.03D);
        BlockPos origin = victim.blockPosition();

        for (int dy = 0; dy <= 2; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    BlockState state = level.getBlockState(pos);
                    if (state.isAir() || state.hasBlockEntity()
                            || state.getDestroySpeed(level, pos) < 0.0F) continue;

                    boolean intersects = state.getCollisionShape(level, pos).toAabbs().stream()
                            .map(local -> local.move(pos))
                            .anyMatch(body::intersects);
                    if (intersects) return pos.immutable();
                }
            }
        }
        return null;
    }

    private BlockPos findSafeLand(ServerLevel level, BlockPos origin, int radius) {
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dy = -3; dy <= 3; dy++) {
                    BlockPos feet = origin.offset(dx, dy, dz);
                    BlockPos floor = feet.below();
                    if (!level.hasChunkAt(feet) || !level.hasChunkAt(floor)) continue;
                    BlockState ground = level.getBlockState(floor);
                    BlockState feetState = level.getBlockState(feet);
                    BlockState headState = level.getBlockState(feet.above());
                    if (!ground.blocksMotion() || isHazardBlock(ground)
                            || !feetState.getCollisionShape(level, feet).isEmpty()
                            || !headState.getCollisionShape(level, feet.above()).isEmpty()
                            || !feetState.getFluidState().isEmpty()
                            || !headState.getFluidState().isEmpty()) continue;

                    double score = origin.distSqr(feet) + (level.canSeeSky(feet) ? 0.0D : 1.5D);
                    if (score < bestScore) {
                        best = feet.immutable();
                        bestScore = score;
                    }
                }
            }
        }
        return best;
    }

    private boolean isHazardBlock(BlockState state) {
        return state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CAMPFIRE)
                || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.CACTUS)
                || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.LAVA);
    }

    private void observeBiomeAndTerrain() {
        if (!(orsted.level() instanceof ServerLevel level) || reactionCooldown > 0) return;
        BlockPos position = orsted.blockPosition();
        var biome = level.getBiome(position);
        String key = biome.unwrapKey().map(resource -> resource.location().toString()).orElse("unknown");
        if (!key.equals(lastBiomeKey)) {
            lastBiomeKey = key;
            if (biome.is(BiomeTags.IS_OCEAN)) {
                reactAt(OrstedReaction.CURIOUS, position.offset(4, 1, 0), 40);
            } else if (biome.is(BiomeTags.IS_RIVER) || biome.is(BiomeTags.IS_BEACH)) {
                reactAt(OrstedReaction.INTERESTED, position.offset(3, 0, 2), 32);
            } else if (biome.is(BiomeTags.IS_MOUNTAIN)) {
                reactAt(OrstedReaction.CURIOUS, position.above(4), 34);
            } else if (biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_JUNGLE)) {
                reactAt(OrstedReaction.INTERESTED, position.offset(3, 1, 0), 28);
            } else if (key.contains("desert")) {
                reactAt(OrstedReaction.CURIOUS, position.offset(2, 1, 2), 28);
            }
        }

        // Наблюдает за панорамой, не пытаясь «взаимодействовать» с морем, скалами или небом.
        if (reactionCooldown == 0 && !level.canSeeSky(position)
                && level.getMaxLocalRawBrightness(position) < 7) {
            reactAt(OrstedReaction.ALERT, position.above(2), 24);
        }
    }

    private void observeNearbyCreaturesAndObjects() {
        if (reactionCooldown > 0) return;
        AABB area = orsted.getBoundingBox().inflate(9.0D, 5.0D, 9.0D);
        List<Entity> nearby = orsted.level().getEntities(orsted, area,
                entity -> entity.isAlive() && entity != orsted.getOwner());

        Entity target = nearby.stream()
                .filter(this::isEnvironmentInteresting)
                .min(Comparator.comparingDouble(this::environmentInterest))
                .orElse(null);

        if (target instanceof Boat boat) {
            orsted.getLookControl().setLookAt(boat, 25.0F, 25.0F);
            orsted.setReactionFromAwareness(boat.getPassengers().isEmpty()
                    ? OrstedReaction.CURIOUS : OrstedReaction.INTERESTED, 24);
            return;
        }

        if (target instanceof Monster monster) {
            orsted.getLookControl().setLookAt(monster, 25.0F, 25.0F);
            orsted.setReactionFromAwareness(OrstedReaction.ALERT, 26);
            return;
        }

        if (target instanceof TamableAnimal tameable) {
            boolean belongsToOwner = orsted.getOwner() != null
                    && tameable.isTame() && tameable.getOwnerUUID() != null
                    && tameable.getOwnerUUID().equals(orsted.getOwner().getUUID());
            orsted.setReactionFromAwareness(belongsToOwner
                    ? OrstedReaction.HAPPY : OrstedReaction.CURIOUS, 28);
            orsted.getLookControl().setLookAt(tameable, 25.0F, 25.0F);
            return;
        }

        if (target instanceof Villager villager) {
            orsted.setReactionFromAwareness(OrstedReaction.GREETING, 26);
            orsted.getLookControl().setLookAt(villager, 25.0F, 25.0F);
            return;
        }

        if (target instanceof Animal animal) {
            orsted.setReactionFromAwareness(animal.isBaby()
                    ? OrstedReaction.HAPPY : OrstedReaction.INTERESTED, 26);
            orsted.getLookControl().setLookAt(animal, 25.0F, 25.0F);
            return;
        }

        if (target instanceof ItemEntity item) {
            orsted.getLookControl().setLookAt(item, 25.0F, 25.0F);
            orsted.setReactionFromAwareness(OrstedReaction.CURIOUS, 20);
            return;
        }

        BlockPos landmark = findInterestingBlock(orsted.blockPosition(), 7);
        if (landmark != null) {
            String signature = orsted.level().getBlockState(landmark).getBlock().toString();
            if (!signature.equals(lastObservedLandmark)) {
                lastObservedLandmark = signature;
                reactAt(OrstedReaction.CURIOUS, landmark, 24);
            }
        }
    }

    private boolean isEnvironmentInteresting(Entity entity) {
        double distance = orsted.distanceToSqr(entity);
        if (entity instanceof Monster) return distance <= 18.0D * 18.0D;
        if (entity instanceof Boat) return distance <= 12.0D * 12.0D;
        if (entity instanceof Player) return distance <= 10.0D * 10.0D;
        if (entity instanceof Villager || entity instanceof Animal) return distance <= 9.0D * 9.0D;
        return entity instanceof ItemEntity && distance <= 5.0D * 5.0D;
    }

    private double environmentInterest(Entity entity) {
        double distance = orsted.distanceToSqr(entity);
        if (entity instanceof Monster) return distance * 0.55D;
        if (entity instanceof Boat) return distance * 0.72D;
        if (entity instanceof Villager) return distance * 0.8D;
        if (entity instanceof Animal) return distance;
        return distance * 1.2D;
    }

    private BlockPos findInterestingBlock(BlockPos origin, int radius) {
        BlockPos best = null;
        int bestScore = Integer.MAX_VALUE;
        double bestDistance = Double.MAX_VALUE;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (!orsted.level().hasChunkAt(pos)) continue;
                    BlockState state = orsted.level().getBlockState(pos);
                    int score = landmarkScore(state);
                    if (score == Integer.MAX_VALUE) continue;
                    double distance = origin.distSqr(pos);
                    if (score < bestScore || (score == bestScore && distance < bestDistance)) {
                        best = pos.immutable();
                        bestScore = score;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private int landmarkScore(BlockState state) {
        if (state.is(Blocks.LAVA) || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.POWDER_SNOW)) return 0;
        if (state.is(Blocks.BELL) || state.is(Blocks.NOTE_BLOCK)
                || state.is(Blocks.AMETHYST_BLOCK)) return 1;
        if (state.is(Blocks.CRAFTING_TABLE) || state.is(Blocks.FURNACE)
                || state.is(Blocks.BLAST_FURNACE) || state.is(Blocks.SMOKER)) return 2;
        if (state.is(Blocks.CHEST) || state.is(Blocks.BARREL)
                || state.is(Blocks.BEE_NEST) || state.is(Blocks.BEEHIVE)) return 3;
        if (state.is(BlockTags.FLOWERS) || state.is(Blocks.SUNFLOWER)
                || state.is(Blocks.LILY_PAD) || state.is(Blocks.SUGAR_CANE)) return 4;
        if (state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)) return 5;
        if (state.is(Blocks.WATER) || state.is(Blocks.ICE)
                || state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE)) return 6;
        if (state.is(Blocks.SAND) || state.is(Blocks.RED_SAND)
                || state.is(Blocks.GRAVEL) || state.is(Blocks.SNOW_BLOCK)) return 7;
        if (state.is(Blocks.CACTUS) || state.is(Blocks.COBWEB)
                || state.is(Blocks.DRIPSTONE_BLOCK)) return 7;
        return Integer.MAX_VALUE;
    }

    private BlockPos findWaterNear(BlockPos origin, int radius) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (!orsted.level().hasChunkAt(pos)) continue;
                    BlockState state = orsted.level().getBlockState(pos);
                    if (!state.is(Blocks.WATER) || !orsted.level().getBlockState(pos.above()).isAir()) continue;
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

    private boolean waterIsWide(ServerLevel level, BlockPos water, Vec3 motion) {
        Vec3 direction = new Vec3(motion.x, 0.0D, motion.z);
        if (direction.lengthSqr() < 0.0001D) return false;
        direction = direction.normalize();

        int waterSamples = 0;
        for (int step = 1; step <= 6; step++) {
            BlockPos sample = BlockPos.containing(
                    water.getX() + 0.5D + direction.x * step * 2.0D,
                    water.getY(),
                    water.getZ() + 0.5D + direction.z * step * 2.0D);
            if (level.hasChunkAt(sample) && level.getBlockState(sample).is(Blocks.WATER)) waterSamples++;
        }
        return waterSamples >= 3 || level.getBiome(water).is(BiomeTags.IS_OCEAN);
    }

    private Boat createBoat(ServerLevel level, BlockPos waterPosition) {
        ItemStackHandler inventory = orsted.getInventory();
        BoatMaterial selected = null;
        int boatSlot = -1;
        int plankSlot = -1;

        for (BoatMaterial material : BOAT_MATERIALS) {
            boatSlot = findItem(inventory, material.boatItem());
            if (boatSlot >= 0) {
                selected = material;
                plankSlot = -1;
                break;
            }

            int candidatePlanks = findItem(inventory, material.planks());
            if (candidatePlanks >= 0 && inventory.getStackInSlot(candidatePlanks).getCount() >= 5) {
                selected = material;
                plankSlot = candidatePlanks;
                break;
            }
        }

        if (selected == null) return null;
        ItemStack consumed = boatSlot >= 0
                ? inventory.extractItem(boatSlot, 1, false)
                : inventory.extractItem(plankSlot, 5, false);
        if (consumed.isEmpty()) return null;

        Boat boat = new Boat(level, waterPosition.getX() + 0.5D,
                waterPosition.getY() + 0.12D, waterPosition.getZ() + 0.5D);
        boat.setVariant(selected.type());
        boat.setYRot(orsted.getYRot());

        if (!level.addFreshEntity(boat)) {
            if (boatSlot >= 0) inventory.insertItem(boatSlot, consumed, false);
            else inventory.insertItem(plankSlot, consumed, false);
            return null;
        }
        orsted.setReactionFromAwareness(OrstedReaction.HAPPY, 30);
        return boat;
    }

    private int findItem(ItemStackHandler inventory, net.minecraft.world.item.Item item) {
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            if (inventory.getStackInSlot(slot).is(item)) return slot;
        }
        return -1;
    }

    private void reactAt(OrstedReaction reaction, BlockPos position, int duration) {
        if (reactionCooldown > 0) return;
        reactionCooldown = 65;
        orsted.setReactionFromAwareness(reaction, duration);
        orsted.getLookControl().setLookAt(position.getX() + 0.5D,
                position.getY() + 0.5D, position.getZ() + 0.5D);
    }
}
