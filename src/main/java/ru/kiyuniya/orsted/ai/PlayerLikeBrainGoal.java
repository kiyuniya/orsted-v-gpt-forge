package ru.kiyuniya.orsted.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.items.ItemStackHandler;
import ru.kiyuniya.orsted.data.OrstedConfig;
import ru.kiyuniya.orsted.data.OrstedWorldMemory;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedMode;
import ru.kiyuniya.orsted.entity.OrstedReaction;
import ru.kiyuniya.orsted.ai.OrstedIndependentWorkGoal;

import java.util.EnumSet;

/**
 * Единый планировщик Орстеда.
 *
 * Приоритеты строго упорядочены:
 * 1. Не застрять в чужом интерфейсе/транспорте и сохранить безопасную позу.
 * 2. Реагировать на угрозу владельцу и возвращаться к нему.
 * 3. Следовать за перемещающимся владельцем.
 * 4. В активном режиме выполнять короткие автономные задачи, пока владелец спокоен.
 * 5. В пассивном режиме только сопровождать и наблюдать.
 *
 * Это устраняет конфликт двух Goal с одинаковыми MOVE/LOOK/JUMP-флагами:
 * добыча и следование больше не конкурируют за один Navigation.
 */
public final class PlayerLikeBrainGoal extends Goal {
    private final OrstedEntity orsted;
    private final OrstedIndependentWorkGoal workPlanner;

    private Vec3 lastOwnerPosition;
    private Vec3 lastDestination;
    private float lastOwnerYaw;
    private float lastOwnerPitch;
    private int ownerStillTicks;
    private int repathTicks;
    private int idleLookTicks;
    private int jumpCooldown;
    private int bridgeCooldown;
    private int bridgeCrouchTicks;
    private int torchCooldown;
    private int workStartDelay;
    private boolean workStarted;
    private boolean stealthZone;

    public PlayerLikeBrainGoal(OrstedEntity orsted) {
        this.orsted = orsted;
        this.workPlanner = new OrstedIndependentWorkGoal(orsted);
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK, Flag.JUMP));
    }

    @Override
    public boolean canUse() {
        return true;
    }

    @Override
    public boolean canContinueToUse() {
        return orsted.isAlive();
    }

    @Override
    public void start() {
        lastOwnerPosition = null;
        lastDestination = null;
        ownerStillTicks = 0;
        repathTicks = 0;
        workStartDelay = 0;
        cancelCurrentTask();
    }

    @Override
    public void tick() {
        if (orsted.level().isClientSide) return;

        if (orsted.getActivityInterruptTicks() > 0) {
            cancelCurrentTask();
            orsted.getNavigation().stop();
            orsted.setPlayerLikeRunning(false);
            return;
        }

        if (jumpCooldown > 0) jumpCooldown--;
        if (bridgeCooldown > 0) bridgeCooldown--;
        if (bridgeCrouchTicks > 0) bridgeCrouchTicks--;

        if (orsted.tickCount % 20 == 0) {
            stealthZone = OrstedContext.shouldStayQuiet(orsted.level(), orsted.blockPosition());
        }

        LivingEntity ownerEntity = orsted.getOwner();
        boolean ownerPresent = ownerEntity instanceof Player present && present.isAlive()
                && present.level() == orsted.level();

        // Бой и добыча еды имеют приоритет над сопровождением и работой.
        // Это же работает без владельца: Орстед защищает себя и кормится сам.
        if (orsted.getCombat().tick(ownerPresent ? (Player) ownerEntity : null)) {
            cancelCurrentTask();
            return;
        }

        maybePlaceTorch();

        if (!ownerPresent) {
            // Владелец не в сети, в другом измерении или мёртв — Орстед живёт своей жизнью.
            handleOwnerless();
            return;
        }
        Player owner = (Player) ownerEntity;

        // Ванильные сущности-транспорт и модовые стулья, использующие passenger API.
        if (synchronizeVehicle(owner)) {
            cancelCurrentTask();
            return;
        }

        Vec3 ownerMotion = owner.getDeltaMovement();
        double ownerSpeed = ownerMotion.horizontalDistance();
        double distanceSqr = orsted.distanceToSqr(owner);
        updateOwnerActivity(owner);
        boolean ownerAfk = ownerStillTicks >= 20 * 7;

        boolean mimicCrouch = owner.isCrouching() && distanceSqr <= 576.0D;
        boolean socialCrouch = orsted.getSocialBrain().wantsCrouchEcho();
        boolean afkCrouch = ownerAfk && distanceSqr <= 9.0D;
        boolean stealthCrouch = stealthZone;
        // Игрок приседает на краю обрыва, когда стоит или аккуратно двигается, и крадётся рядом с опасными мобами.
        boolean edgeCrouch = (ownerAfk || owner.isCrouching() || ownerStillTicks > 20) && nearDangerousEdge();
        orsted.setPlayerLikeCrouching(mimicCrouch || socialCrouch || afkCrouch || stealthCrouch
                || edgeCrouch || bridgeCrouchTicks > 0 || orsted.getCombat().wantsStealth()
                || orsted.getAmbient().wantsCrouch());

        // Если владелец получил урон, любое мирное занятие отменяется.
        // Враждебных мобов отбивает боевая система (выше по стеку); для остальных угроз
        // Орстед возвращается, держится рядом, перекрывает опасное направление и помогает отступить.
        LivingEntity recentAttacker = findNearbyThreat(owner);
        if (recentAttacker != null) {
            cancelCurrentTask();
            handleOwnerThreat(owner, recentAttacker, ownerMotion, distanceSqr);
            return;
        }

        // После грубого обращения Орстед временно прекращает общение и отходит в безопасное место.
        // Дружелюбные сигналы владельца обрабатывает OrstedSocialBrain; после примирения
        // обычное сопровождение и автономные задачи автоматически возобновляются.
        if (orsted.getSocialBrain().shouldAvoidOwner()) {
            cancelCurrentTask();
            handleOwnerDispleasure(owner);
            return;
        }

        // Окружающая среда может временно забрать управление, например для посадки
        // в лодку или спасения из опасного блока. Это происходит после проверки угроз владельцу.
        if (orsted.getEnvironmentBrain().tickOwnerEnvironment(owner)) {
            cancelCurrentTask();
            return;
        }

        boolean ownerUsingInterface = owner.containerMenu != owner.inventoryMenu;
        boolean ownerBusy = ownerUsingInterface || owner.isUsingItem()
                || owner.isSleeping() || owner.isFallFlying() || owner.isPassenger();

        // Орстеду разрешено отходить за ресурсами, сундуками и к верстаку,
        // не возвращаясь к владельцу после каждого шага. Срочное сопровождение включается,
        // когда владелец действительно убегает или расстояние становится большим.
        boolean ownerTravelingFast = owner.isSprinting() || ownerSpeed > 0.15D;
        double freeWillRadius = OrstedConfig.FREE_WILL_RADIUS.get();
        boolean freeWill = orsted.getMode() != OrstedMode.PASSIVE
                && ownerStillTicks >= OrstedConfig.FREE_WILL_AFTER_SECONDS.get() * 20
                && !ownerBusy && distanceSqr <= freeWillRadius * freeWillRadius;
        double workRadiusSqr = freeWill ? freeWillRadius * freeWillRadius : 196.0D;
        boolean mustFollow = ownerBusy || distanceSqr > workRadiusSqr
                || (ownerTravelingFast && distanceSqr > 36.0D);

        if (mustFollow) {
            cancelCurrentTask();
            followOwner(owner, ownerMotion, distanceSqr);
            return;
        }

        // Пассивный режим не добывает, не крафтит, не собирает ресурсы и не строит.
        if (orsted.getMode() == OrstedMode.PASSIVE) {
            cancelCurrentTask();
            followOwner(owner, ownerMotion, distanceSqr);
            return;
        }

        // Активный Орстед начинает заниматься делами и рядом с идущим владельцем,
        // если тот не убегает и остаётся в пределах рабочего радиуса.
        if (!workStarted && workStartDelay > 0) workStartDelay--;
        boolean closeEnoughToWork = distanceSqr <= 196.0D || freeWill;
        boolean ownerNotEscaping = !ownerTravelingFast || distanceSqr <= 36.0D;
        if (!workStarted && workStartDelay <= 0 && closeEnoughToWork
                && ownerNotEscaping && !ownerBusy) {
            workPlanner.start();
            workStarted = true;
        }

        if (workStarted) {
            workPlanner.tick();
            if (workPlanner.isBusy()) {
                if (orsted.isPlayerLikeRunning() && stealthZone) {
                    orsted.setPlayerLikeRunning(false);
                }
                return;
            }

            // Если работ нет, Орстед возвращается к владельцу и осматривается,
            // но не начинает бесконечно пересоздавать ту же задачу каждый тик.
            workPlanner.stop();
            workStarted = false;
            workStartDelay = 10;
        }

        if (distanceSqr > 5.0D) {
            followOwner(owner, ownerMotion, distanceSqr);
        } else {
            orsted.getNavigation().stop();
            orsted.setPlayerLikeRunning(false);
            lookAtOwnerIfFree(owner);
            updateIdleGaze(owner);
        }
    }

    private void handleOwnerDispleasure(Player owner) {
        orsted.setPlayerLikeCrouching(false);
        orsted.setPlayerLikeRunning(false);
        orsted.setReactionFromAwareness(OrstedReaction.SAD, 24);

        BlockPos home = orsted.getSavedBedPosition();
        if (home != null && orsted.distanceToSqr(Vec3.atCenterOf(home)) > 16.0D) {
            if (orsted.getNavigation().isDone() || repathTicks-- <= 0) {
                orsted.getNavigation().moveTo(home.getX() + 0.5D, home.getY(), home.getZ() + 0.5D, 1.0D);
                repathTicks = 30;
            }
            return;
        }

        Vec3 away = orsted.position().subtract(owner.position());
        away = new Vec3(away.x, 0.0D, away.z);
        if (away.lengthSqr() < 0.01D) away = new Vec3(1.0D, 0.0D, 0.0D);
        Vec3 retreat = owner.position().add(away.normalize().scale(7.0D));
        if (orsted.distanceToSqr(retreat) > 4.0D
                && (orsted.getNavigation().isDone() || repathTicks-- <= 0)) {
            orsted.getNavigation().moveTo(retreat.x, retreat.y, retreat.z, 1.0D);
            repathTicks = 35;
        } else if (orsted.distanceToSqr(retreat) <= 4.0D) {
            orsted.getNavigation().stop();
        }
        orsted.getLookControl().setLookAt(owner, 20.0F, 20.0F);
    }

    private boolean synchronizeVehicle(Player owner) {
        Entity ownerVehicle = owner.getVehicle();

        if (ownerVehicle != null && !orsted.isPassenger()) {
            if (orsted.startRiding(ownerVehicle)) {
                orsted.setPlayerLikeRunning(false);
                orsted.setPlayerLikeCrouching(false);
                return true;
            }
        }

        if (orsted.isPassenger()) {
            if (ownerVehicle == orsted.getVehicle()) {
                orsted.setPlayerLikeRunning(false);
                return true;
            }
            if (ownerVehicle == null) {
                orsted.stopRiding();
            } else if (orsted.getVehicle() != ownerVehicle && orsted.startRiding(ownerVehicle)) {
                return true;
            }
        }
        return false;
    }

    private LivingEntity findNearbyThreat(Player owner) {
        LivingEntity attacker = owner.getLastHurtByMob();
        if (attacker == null || !attacker.isAlive() || attacker.level() != owner.level()) return null;
        if (owner.distanceToSqr(attacker) > 18.0D * 18.0D) return null;
        if (attacker instanceof Player player && (player.isCreative() || player.isSpectator())) return null;
        // Враждебных мобов отбивает боевая система; отступление остаётся для остальных угроз.
        if (orsted.getCombat().handles(attacker)) return null;
        return attacker;
    }

    private void handleOwnerThreat(Player owner, LivingEntity attacker, Vec3 ownerMotion, double distanceSqr) {
        orsted.setReactionFromAwareness(OrstedReaction.ALERT, 26);
        orsted.getLookControl().setLookAt(attacker, 25.0F, 25.0F);

        // Если игрок отступает, Орстед бежит за ним, а не к атакующей цели.
        Vec3 horizontalMotion = new Vec3(ownerMotion.x, 0.0D, ownerMotion.z);
        boolean ownerRetreating = horizontalMotion.lengthSqr() > 0.0004D;
        Vec3 destination;

        if (ownerRetreating) {
            Vec3 retreatDirection = horizontalMotion.normalize();
            destination = owner.position().subtract(retreatDirection.scale(1.55D));
        } else {
            // Если владелец стоит, выбираем точку рядом с ним, не устремляясь на противника.
            Vec3 awayFromThreat = owner.position().subtract(attacker.position());
            awayFromThreat = new Vec3(awayFromThreat.x, 0.0D, awayFromThreat.z);
            if (awayFromThreat.lengthSqr() < 0.001D) {
                awayFromThreat = new Vec3(0.0D, 0.0D, 1.0D);
            }
            destination = owner.position().add(awayFromThreat.normalize().scale(1.25D));
        }

        orsted.setPlayerLikeRunning(distanceSqr > 4.0D || ownerRetreating);
        if (distanceSqr > 4.0D || orsted.getNavigation().isDone()) {
            orsted.getNavigation().moveTo(destination.x, destination.y, destination.z, 1.65D);
        }
    }

    private void followOwner(Player owner, Vec3 ownerMotion, double distanceSqr) {
        boolean ownerRunning = owner.isSprinting() || ownerMotion.horizontalDistanceSqr() > 0.045D;
        boolean catchUp = distanceSqr > 25.0D;
        boolean run = catchUp || (ownerRunning && distanceSqr > 5.0D);
        orsted.setPlayerLikeRunning(run && !stealthZone && !owner.isCrouching());
        // Привычка игроков: на длинной дистанции бежать прыжками.
        if (run && !stealthZone && distanceSqr > 36.0D) orsted.tryBunnyHop();

        Vec3 forward = new Vec3(ownerMotion.x, 0.0D, ownerMotion.z);
        if (forward.lengthSqr() < 0.0004D) {
            Vec3 look = owner.getViewVector(1.0F);
            forward = new Vec3(look.x, 0.0D, look.z);
        }
        if (forward.lengthSqr() < 0.0001D) {
            forward = new Vec3(0.0D, 0.0D, 1.0D);
        } else {
            forward = forward.normalize();
        }

        Vec3 side = new Vec3(-forward.z, 0.0D, forward.x);
        double sideSign = (orsted.getUUID().getLeastSignificantBits() & 1L) == 0L ? 1.0D : -1.0D;
        double followDistance = ownerRunning ? 2.45D : (owner.isCrouching() ? 1.1D : 1.65D);
        Vec3 destination = owner.position()
                .subtract(forward.scale(followDistance))
                .add(side.scale(0.38D * sideSign));

        if (distanceSqr <= 4.0D && ownerMotion.horizontalDistanceSqr() < 0.001D) {
            orsted.getNavigation().stop();
            orsted.setPlayerLikeRunning(false);
            lookAtOwnerIfFree(owner);
            updateIdleGaze(owner);
            return;
        }

        double speed = run ? (distanceSqr > 100.0D ? 1.95D : 1.72D)
                : (ownerMotion.horizontalDistanceSqr() > 0.015D ? 1.25D : 1.12D);
        if (orsted.isPlayerLikeCrouching()) speed = 0.62D;

        repathTicks--;
        if (repathTicks <= 0 || lastDestination == null
                || destination.distanceToSqr(lastDestination) > 0.8D
                || orsted.getNavigation().isDone()) {
            orsted.getNavigation().moveTo(destination.x, destination.y, destination.z, speed);
            lastDestination = destination;
            repathTicks = 5;
        }

        lookAtOwnerIfFree(owner);
        updatePlayerLikeJump(owner, ownerMotion, destination);

        Vec3 movement = orsted.getDeltaMovement();
        if (movement.horizontalDistanceSqr() > 0.0025D) {
            float yaw = (float) (Math.atan2(-movement.x, movement.z) * (180.0D / Math.PI));
            orsted.setYRot(rotlerp(orsted.getYRot(), yaw, 22.0F));
            orsted.setYBodyRot(orsted.getYRot());
        }

        // Если путь упёрся в краткий разрыв, активный Орстед может поставить
        // один безопасный блок-мост из собственного запаса.
        if (orsted.getMode().isActive()
                && (orsted.horizontalCollision || orsted.getNavigation().isDone())
                && distanceSqr > 16.0D && bridgeCooldown <= 0) {
            tryBuildShortBridge(destination);
        }
    }

    private void tryBuildShortBridge(Vec3 destination) {
        if (!(orsted.level() instanceof ServerLevel level)) return;
        Vec3 direction = destination.subtract(orsted.position());
        direction = new Vec3(direction.x, 0.0D, direction.z);
        if (direction.lengthSqr() < 0.01D) return;
        direction = direction.normalize();

        BlockPos nextFeet = BlockPos.containing(
                orsted.getX() + direction.x * 1.25D,
                orsted.getY(),
                orsted.getZ() + direction.z * 1.25D);
        BlockPos bridgePos = nextFeet.below();

        if (!level.hasChunkAt(bridgePos) || !level.getBlockState(nextFeet).getCollisionShape(level, nextFeet).isEmpty()) {
            return;
        }
        if (!OrstedWorldMemory.isSafeToBuild(level, bridgePos)) return;

        // Не строит над лавой, огнём и жидкостями; не создаёт платформу над бездонным провалом.
        if (!level.getBlockState(bridgePos).getFluidState().isEmpty()) return;
        boolean landingBelow = false;
        for (int depth = 1; depth <= 3; depth++) {
            BlockPos below = bridgePos.below(depth);
            if (!level.hasChunkAt(below)) return;
            BlockState belowState = level.getBlockState(below);
            if (belowState.is(Blocks.LAVA) || belowState.is(Blocks.FIRE)
                    || belowState.is(Blocks.SOUL_FIRE)) return;
            if (belowState.blocksMotion()) {
                landingBelow = true;
                break;
            }
        }
        if (!landingBelow) return;

        ItemStackHandler storage = orsted.getInventory();
        int slot = findBuildingBlockSlot(storage);
        if (slot < 0) return;

        var blockItem = (net.minecraft.world.item.BlockItem) storage.getStackInSlot(slot).getItem();
        BlockState placedState = blockItem.getBlock().defaultBlockState();
        if (!placedState.blocksMotion() || placedState.hasBlockEntity()) return;

        var one = storage.extractItem(slot, 1, false);
        if (one.isEmpty()) return;
        if (level.setBlock(bridgePos, placedState, 3)) {
            bridgeCooldown = 30;
            // Игрок строит мост, приседая (шифт), чтобы не сорваться с края.
            bridgeCrouchTicks = 25;
            orsted.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            orsted.setReactionFromAwareness(OrstedReaction.INTERESTED, 18);
        } else {
            storage.insertItem(slot, one, false);
        }
    }

    private int findBuildingBlockSlot(ItemStackHandler storage) {
        for (int slot = 0; slot < storage.getSlots(); slot++) {
            var stack = storage.getStackInSlot(slot);
            if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.world.item.BlockItem)) continue;
            var state = ((net.minecraft.world.item.BlockItem) stack.getItem()).getBlock().defaultBlockState();
            if (state.blocksMotion() && !state.hasBlockEntity()
                    && !stack.is(net.minecraft.world.item.Items.CHEST)
                    && !stack.is(net.minecraft.world.item.Items.BARREL)
                    && !stack.is(net.minecraft.world.item.Items.CRAFTING_TABLE)) {
                return slot;
            }
        }
        return -1;
    }

    private boolean updateOwnerActivity(Player owner) {
        if (lastOwnerPosition == null) {
            lastOwnerPosition = owner.position();
            lastOwnerYaw = owner.getYRot();
            lastOwnerPitch = owner.getXRot();
            return true;
        }

        boolean moved = owner.position().distanceToSqr(lastOwnerPosition) > 0.0025D;
        boolean looked = Math.abs(net.minecraft.util.Mth.wrapDegrees(owner.getYRot() - lastOwnerYaw)) > 2.0F
                || Math.abs(owner.getXRot() - lastOwnerPitch) > 2.0F;
        if (moved || looked) {
            ownerStillTicks = 0;
            lastOwnerPosition = owner.position();
            lastOwnerYaw = owner.getYRot();
            lastOwnerPitch = owner.getXRot();
            return true;
        }
        ownerStillTicks++;
        return false;
    }

    private void updatePlayerLikeJump(Player owner, Vec3 ownerMotion, Vec3 destination) {
        if (jumpCooldown > 0 || !orsted.onGround()) return;
        boolean pathGoesUp = false;
        var path = orsted.getNavigation().getPath();
        if (path != null && !path.isDone()) {
            BlockPos next = path.getNextNodePos();
            pathGoesUp = next.getY() > orsted.blockPosition().getY()
                    && orsted.blockPosition().distSqr(next) <= 8.0D;
        }
        boolean mirrorJump = ownerMotion.y > 0.16D && orsted.distanceToSqr(owner) < 49.0D;
        boolean obstacleAhead = orsted.horizontalCollision;
        boolean sprintJump = owner.isSprinting()
                && destination.distanceToSqr(orsted.position()) > 4.0D && obstacleAhead;
        if (pathGoesUp || mirrorJump || obstacleAhead || sprintJump) {
            orsted.getJumpControl().jump();
            jumpCooldown = owner.isSprinting() ? 6 : 9;
        }
    }

    private void lookAtOwnerIfFree(Player owner) {
        if (!orsted.getAwareness().isActivelyObserving()) {
            orsted.getLookControl().setLookAt(owner, 25.0F, 30.0F);
        }
    }

    private void updateIdleGaze(Player owner) {
        if (orsted.getAwareness().isActivelyObserving()) return;
        idleLookTicks--;
        if (idleLookTicks <= 0) {
            idleLookTicks = 65 + orsted.getRandom().nextInt(75);
            if (orsted.getRandom().nextFloat() < 0.22F) {
                float yaw = owner.getYRot() + (orsted.getRandom().nextFloat() - 0.5F) * 80.0F;
                double radians = Math.toRadians(yaw);
                Vec3 glance = owner.position().add(-Math.sin(radians) * 3.0D,
                        1.25D, Math.cos(radians) * 3.0D);
                orsted.getLookControl().setLookAt(glance.x, glance.y, glance.z);
            }
        }
    }

    /**
     * Самостоятельная жизнь без владельца: работа и разведка рядом, поход к кровати ночью.
     * Бой и поиск еды уже обработаны боевой системой выше по стеку.
     */
    private void handleOwnerless() {
        if (orsted.isPassenger()) orsted.stopRiding();

        boolean selfDirected = orsted.isTame() && OrstedConfig.SELF_DIRECTED_WITHOUT_OWNER.get()
                && orsted.getMode().isActive();
        if (!selfDirected) {
            cancelCurrentTask();
            handleUnownedIdle();
            return;
        }

        if (goHomeToSleep()) {
            cancelCurrentTask();
            return;
        }

        orsted.setPlayerLikeCrouching(stealthZone || nearDangerousEdge() || orsted.getCombat().wantsStealth()
                || orsted.getAmbient().wantsCrouch());
        if (!workStarted && workStartDelay > 0) workStartDelay--;
        if (!workStarted && workStartDelay <= 0) {
            workPlanner.start();
            workStarted = true;
        }
        if (workStarted) {
            workPlanner.tick();
            if (workPlanner.isBusy()) {
                if (orsted.isPlayerLikeRunning() && stealthZone) orsted.setPlayerLikeRunning(false);
                return;
            }
            workPlanner.stop();
            workStarted = false;
            workStartDelay = 10;
        }
        handleUnownedIdle();
    }

    /** Ночью идёт к своей кровати; засыпание выполняет сама сущность, когда подойдёт достаточно близко. */
    private boolean goHomeToSleep() {
        long time = orsted.level().getDayTime() % 24000L;
        boolean night = time >= 13000L && time <= 23000L;
        if (!night) return false;
        if (orsted.isSleeping()) return true;
        BlockPos bed = orsted.getSavedBedPosition();
        if (bed == null) return false;
        if (orsted.distanceToSqr(Vec3.atCenterOf(bed)) <= 6.25D) {
            orsted.getNavigation().stop();
            orsted.setPlayerLikeRunning(false);
            return true;
        }
        orsted.setPlayerLikeRunning(false);
        if (orsted.getNavigation().isDone() || repathTicks-- <= 0) {
            orsted.getNavigation().moveTo(bed.getX() + 0.5D, bed.getY(), bed.getZ() + 0.5D, 1.0D);
            repathTicks = 40;
        }
        return true;
    }

    /** Как игрок, ставит факел в тёмном месте, чтобы рядом не спавнились мобы (если есть факелы). */
    private void maybePlaceTorch() {
        if (torchCooldown > 0) {
            torchCooldown--;
            return;
        }
        torchCooldown = 40;
        if (!orsted.getMode().isActive() || stealthZone || orsted.isInWaterOrBubble() || !orsted.onGround()) return;
        if (!(orsted.level() instanceof ServerLevel level)) return;
        BlockPos pos = orsted.blockPosition();
        if (level.getMaxLocalRawBrightness(pos) > 7) return;

        var torch = Blocks.TORCH.defaultBlockState();
        if (!level.isEmptyBlock(pos) || !torch.canSurvive(level, pos)) return;
        if (!OrstedWorldMemory.isSafeToBuild(level, pos)) return;

        ItemStackHandler storage = orsted.getInventory();
        for (int slot = 0; slot < storage.getSlots(); slot++) {
            if (!storage.getStackInSlot(slot).is(net.minecraft.world.item.Items.TORCH)) continue;
            storage.extractItem(slot, 1, false);
            level.setBlock(pos, torch, 3);
            level.playSound(null, pos, net.minecraft.sounds.SoundEvents.WOOD_PLACE,
                    net.minecraft.sounds.SoundSource.BLOCKS, 1.0F, 1.0F);
            orsted.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            return;
        }
    }

    private boolean edgeCached;

    /** Стоит ли Орстед рядом с обрывом глубиной от 3 блоков (воду под обрывом считаем безопасной). */
    private boolean nearDangerousEdge() {
        if (orsted.tickCount % 5 == 0) edgeCached = computeEdge();
        return edgeCached;
    }

    private boolean computeEdge() {
        if (!orsted.onGround() || orsted.isInWaterOrBubble()) return false;
        Level level = orsted.level();
        BlockPos feet = orsted.blockPosition();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                BlockPos side = feet.offset(dx, 0, dz);
                if (!level.hasChunkAt(side)) continue;
                if (!level.getBlockState(side).getCollisionShape(level, side).isEmpty()) continue;
                int drop = 0;
                for (int dy = 1; dy <= 3; dy++) {
                    BlockPos below = side.below(dy);
                    BlockState state = level.getBlockState(below);
                    if (!state.getCollisionShape(level, below).isEmpty() || !state.getFluidState().isEmpty()) break;
                    drop++;
                }
                if (drop >= 3) return true;
            }
        }
        return false;
    }

    private void handleUnownedIdle() {
        orsted.setPlayerLikeCrouching(false);
        orsted.setPlayerLikeRunning(false);
        orsted.getNavigation().stop();
        if (orsted.getAwareness().isActivelyObserving()) return;
        idleLookTicks--;
        if (idleLookTicks <= 0) {
            idleLookTicks = 45 + orsted.getRandom().nextInt(80);
            float yaw = orsted.getYRot() + (orsted.getRandom().nextFloat() - 0.5F) * 80.0F;
            orsted.getLookControl().setLookAt(
                    orsted.getX() + Math.sin(Math.toRadians(yaw)) * 3.0D,
                    orsted.getEyeY(),
                    orsted.getZ() + Math.cos(Math.toRadians(yaw)) * 3.0D);
        }
    }

    public boolean isDoingWork() {
        return workStarted && workPlanner.isBusy();
    }

    public void cancelCurrentTask() {
        if (workStarted) workPlanner.stop();
        workStarted = false;
        lastDestination = null;
    }

    public void interruptCurrentTask(int ticks) {
        cancelCurrentTask();
        workPlanner.interruptForHit(ticks);
    }

    @Override
    public void stop() {
        cancelCurrentTask();
        orsted.getNavigation().stop();
        orsted.setPlayerLikeCrouching(false);
        orsted.setPlayerLikeRunning(false);
    }

    private static float rotlerp(float current, float target, float amount) {
        float difference = net.minecraft.util.Mth.wrapDegrees(target - current);
        return current + net.minecraft.util.Mth.clamp(difference, -amount, amount);
    }
}
