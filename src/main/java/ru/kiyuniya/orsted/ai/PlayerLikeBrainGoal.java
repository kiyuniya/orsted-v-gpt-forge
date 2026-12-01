package ru.kiyuniya.orsted.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import ru.kiyuniya.orsted.ai.OrstedContext;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedMode;

import java.util.EnumSet;

/**
 * Единый контроллер поведения «второго игрока».
 *
 * Не использует FollowOwnerGoal, RandomStrollGoal или AvoidEntityGoal:
 * каждый тик анализирует направление взгляда/движение владельца, выбирает позицию
 * в строю, переключает приседание и бег, планирует прыжки и регулирует дистанцию.
 */
public final class PlayerLikeBrainGoal extends Goal {
    private final OrstedEntity orsted;
    private Vec3 lastOwnerPosition;
    private Vec3 lastDestination;
    private float lastOwnerYaw;
    private float lastOwnerPitch;
    private int ownerStillTicks;
    private int repathTicks;
    private int idleLookTicks;
    private int jumpCooldown;
    private boolean ownerWasCrouching;
    private int sculkScanCooldown;
    private boolean stealthZone;

    public PlayerLikeBrainGoal(OrstedEntity orsted) {
        this.orsted = orsted;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK, Flag.JUMP));
    }

    @Override
    public boolean canUse() {
        return orsted.getMode() != OrstedMode.AUTONOMOUS;
    }

    @Override
    public boolean canContinueToUse() {
        return orsted.getMode() != OrstedMode.AUTONOMOUS;
    }

    @Override
    public void start() {
        lastOwnerPosition = null;
        lastDestination = null;
        ownerStillTicks = 0;
        repathTicks = 0;
    }

    @Override
    public void tick() {
        if (orsted.getActivityInterruptTicks() > 0) {
            orsted.getNavigation().stop();
            orsted.setPlayerLikeRunning(false);
            return;
        }
        if (sculkScanCooldown <= 0) {
            stealthZone = OrstedContext.shouldStayQuiet(orsted.level(), orsted.blockPosition());
            sculkScanCooldown = 20;
        } else {
            sculkScanCooldown--;
        }
        if (orsted.getMode() == OrstedMode.AUTONOMOUS) {
            orsted.getNavigation().stop();
            orsted.setPlayerLikeRunning(false);
            return;
        }
        if (jumpCooldown > 0) jumpCooldown--;
        LivingEntity ownerEntity = orsted.getOwner();
        if (!(ownerEntity instanceof Player owner) || !owner.isAlive() || owner.level() != orsted.level()) {
            handleUnownedIdle();
            return;
        }

        double distanceSqr = orsted.distanceToSqr(owner);
        boolean ownerMovedOrLooked = updateOwnerActivity(owner);
        boolean ownerAfk = ownerStillTicks >= 20 * 7;
        boolean nearEnoughToMirror = distanceSqr <= 100.0D;

        // Поза повторяет shift владельца. В AFK Орстед сам устраивается рядом.
        boolean mimicShift = owner.isCrouching() && nearEnoughToMirror;
        boolean afkShift = ownerAfk && distanceSqr <= 9.0D;
        boolean manualStay = orsted.isManualStayRequested();
        boolean stealthShift = stealthZone;
        orsted.setPlayerLikeCrouching(mimicShift || afkShift || manualStay || stealthShift);
        ownerWasCrouching = owner.isCrouching();

        // Ручной режим ожидания — это действительно остановка, а не просто поза shift.
        if (manualStay) {
            orsted.getNavigation().stop();
            orsted.setPlayerLikeRunning(false);
            lookAtOwnerIfFree(owner, 30.0F, 35.0F);
            return;
        }

        Vec3 ownerMotion = owner.getDeltaMovement();
        double ownerSpeed = Math.sqrt(ownerMotion.x * ownerMotion.x + ownerMotion.z * ownerMotion.z);
        boolean ownerRunning = owner.isSprinting() && ownerSpeed > 0.025D;
        boolean needsToCatchUp = distanceSqr > 25.0D;
        boolean imitateRun = distanceSqr > 100.0D
                || (ownerRunning && distanceSqr > 4.0D)
                || (needsToCatchUp && ownerSpeed > 0.018D);
        orsted.setPlayerLikeRunning(imitateRun && !stealthShift);

        // Выбираем позицию за плечом владельца, а не просто координаты его ног.
        // При движении ориентируемся по фактическому перемещению игрока, а не по камере:
        // это предотвращает рывки, когда владелец оглядывается, продолжая идти вперёд.
        Vec3 forward;
        if (ownerSpeed > 0.018D) {
            forward = new Vec3(ownerMotion.x, 0.0D, ownerMotion.z);
        } else {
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
        double followDistance = ownerRunning ? 2.75D : (owner.isCrouching() ? 1.15D : 1.9D);
        Vec3 destination = owner.position()
                .subtract(forward.scale(followDistance))
                .add(side.scale(0.48D * sideSign));

        boolean ownerStationary = ownerSpeed < 0.012D && !ownerMovedOrLooked;
        if (ownerStationary && distanceSqr < 16.0D) {
            // В простое не топчется вокруг игрока: занимает место рядом и смотрит на него.
            orsted.getNavigation().stop();
            orsted.setPlayerLikeRunning(false);
            if (distanceSqr > 4.0D) {
                moveTo(owner.position().add(side.scale(1.1D * sideSign)), 0.85D);
            } else {
                orsted.getLookControl().setLookAt(owner, 30.0F, 35.0F);
                updateIdleGaze(owner);
            }
            return;
        }

        if (distanceSqr <= 5.0D) {
            orsted.getNavigation().stop();
            orsted.getLookControl().setLookAt(owner, 30.0F, 35.0F);
        } else {
            double speed = imitateRun
                    ? (distanceSqr > 100.0D ? 1.85D : 1.62D)
                    : (ownerSpeed > 0.035D ? 1.28D : 1.12D);
            if (orsted.isPlayerLikeCrouching()) speed = Math.min(speed, 0.62D);
            repathTicks--;
            if (repathTicks <= 0 || lastDestination == null
                    || destination.distanceToSqr(lastDestination) > 1.0D
                    || orsted.getNavigation().isDone()) {
                moveTo(destination, speed);
                lastDestination = destination;
                repathTicks = 8;
            }

            lookAtOwnerIfFree(owner, 25.0F, 30.0F);
            updatePlayerLikeJump(owner, ownerMotion);
        }

        // Вращение корпуса следует за направлением собственного движения, как у игрока.
        Vec3 motion = orsted.getDeltaMovement();
        if (motion.horizontalDistanceSqr() > 0.0025D) {
            float yaw = (float) (Math.atan2(-motion.x, motion.z) * (180.0D / Math.PI));
            orsted.setYRot(rotlerp(orsted.getYRot(), yaw, 18.0F));
            orsted.setYBodyRot(orsted.getYRot());
        } else if (distanceSqr < 9.0D) {
            orsted.setYBodyRot(rotlerp(orsted.getYRot(), owner.getYRot(), 8.0F));
        }
    }

    private boolean updateOwnerActivity(Player owner) {
        if (lastOwnerPosition == null) {
            lastOwnerPosition = owner.position();
            lastOwnerYaw = owner.getYRot();
            lastOwnerPitch = owner.getXRot();
            return true;
        }

        boolean moved = owner.position().distanceToSqr(lastOwnerPosition) > 0.0025D;
        boolean looked = Math.abs(net.minecraft.util.Mth.wrapDegrees(owner.getYRot() - lastOwnerYaw)) > 1.5F
                || Math.abs(owner.getXRot() - lastOwnerPitch) > 1.5F;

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

    private void updatePlayerLikeJump(Player owner, Vec3 ownerMotion) {
        if (jumpCooldown > 0) return;
        PathNavigation navigation = orsted.getNavigation();
        Path path = navigation.getPath();
        boolean pathGoesUp = false;
        if (path != null && !path.isDone()) {
            BlockPos next = path.getNextNodePos();
            pathGoesUp = next.getY() > orsted.blockPosition().getY()
                    && orsted.blockPosition().distSqr(next) <= 6.0D;
        }
        boolean mirrorJump = ownerMotion.y > 0.18D && orsted.distanceToSqr(owner) < 36.0D;
        boolean obstacleAhead = orsted.horizontalCollision;
        if (orsted.onGround() && (pathGoesUp || mirrorJump || obstacleAhead)) {
            orsted.getJumpControl().jump();
            jumpCooldown = 9;
        }
    }

    private void moveTo(Vec3 destination, double speed) {
        orsted.getNavigation().moveTo(destination.x, destination.y, destination.z, speed);
    }

    private void lookAtOwnerIfFree(Player owner, float yawLimit, float pitchLimit) {
        if (!orsted.getAwareness().isActivelyObserving()) {
            orsted.getLookControl().setLookAt(owner, yawLimit, pitchLimit);
        }
    }

    private void updateIdleGaze(Player owner) {
        if (orsted.getAwareness().isActivelyObserving()) return;
        idleLookTicks--;
        if (idleLookTicks <= 0) {
            idleLookTicks = 35 + orsted.getRandom().nextInt(55);
            if (orsted.getRandom().nextFloat() < 0.32F) {
                float yaw = owner.getYRot() + (orsted.getRandom().nextFloat() - 0.5F) * 100.0F;
                double radians = Math.toRadians(yaw);
                Vec3 glance = owner.position().add(-Math.sin(radians) * 4.0D,
                        1.3D, Math.cos(radians) * 4.0D);
                orsted.getLookControl().setLookAt(glance.x, glance.y, glance.z);
            }
        }
    }

    private void handleUnownedIdle() {
        orsted.setPlayerLikeCrouching(false);
        orsted.setPlayerLikeRunning(false);
        orsted.getNavigation().stop();
        if (orsted.getAwareness().isActivelyObserving()) return;
        idleLookTicks--;
        if (idleLookTicks <= 0) {
            idleLookTicks = 30 + orsted.getRandom().nextInt(70);
            float yaw = orsted.getYRot() + (orsted.getRandom().nextFloat() - 0.5F) * 100.0F;
            orsted.getLookControl().setLookAt(orsted.getX() + Math.sin(Math.toRadians(yaw)) * 4.0D,
                    orsted.getEyeY(), orsted.getZ() + Math.cos(Math.toRadians(yaw)) * 4.0D);
        }
    }

    private static float rotlerp(float current, float target, float amount) {
        float difference = net.minecraft.util.Mth.wrapDegrees(target - current);
        return current + net.minecraft.util.Mth.clamp(difference, -amount, amount);
    }

    @Override
    public void stop() {
        orsted.getNavigation().stop();
        orsted.setPlayerLikeCrouching(false);
        orsted.setPlayerLikeRunning(false);
        lastDestination = null;
    }
}
