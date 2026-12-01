package ru.kiyuniya.orsted.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedReaction;

import java.util.Comparator;
import java.util.List;

/**
 * Система восприятия окружения. Работает как лёгкий sensory layer поверх основного brain:
 * выбирает важные цели внимания, замечает опасность, действия владельца, погоду и изменения мира.
 * Она не телепортирует NPC и не вмешивается в маршрутизацию.
 */
public final class OrstedAwareness {
    private final OrstedEntity orsted;
    private LivingEntity watchedEntity;
    private BlockPos watchedBlock;
    private Vec3 watchedPosition;
    private int watchTicks;
    private int scanCooldown;
    private int eventCooldown;
    private int ambientCooldown;
    private boolean previousRain;
    private boolean previousThunder;
    private int previousTimePhase = -1;
    private boolean previousWasInWater;

    public OrstedAwareness(OrstedEntity orsted) {
        this.orsted = orsted;
    }

    /** Пока есть активная цель наблюдения, sensory layer имеет приоритет над взглядом за владельцем. */
    public boolean isActivelyObserving() {
        return watchTicks > 0
                && (watchedEntity != null || watchedBlock != null || watchedPosition != null);
    }

    public void tick() {
        if (orsted.level().isClientSide || !orsted.isAlive()) {
            return;
        }

        if (eventCooldown > 0) eventCooldown--;
        if (ambientCooldown > 0) ambientCooldown--;

        updateWeatherAndTime();
        updateWatchedTarget();

        if (scanCooldown > 0) {
            scanCooldown--;
            return;
        }
        scanCooldown = 12;
        scanNearbyEntities();

        if (watchedEntity == null && watchedBlock == null && watchedPosition == null
                && ambientCooldown == 0) {
            inspectNearbyBlocks();
        }
    }

    /** Внешний сигнал от звукового события: Орстед оценивает громкость, расстояние и категорию звука. */
    public void onSoundHeard(Vec3 soundPosition, net.minecraft.sounds.SoundSource source, float volume) {
        if (soundPosition == null || source == null || volume < 0.22F) return;
        double distanceSqr = orsted.distanceToSqr(soundPosition);
        if (distanceSqr > 256.0D || distanceSqr < 2.25D || eventCooldown > 0) return;

        OrstedReaction reaction;
        int duration;
        if (source == net.minecraft.sounds.SoundSource.HOSTILE) {
            reaction = OrstedReaction.ALERT;
            duration = 34;
        } else if (source == net.minecraft.sounds.SoundSource.PLAYERS) {
            reaction = OrstedReaction.LISTENING;
            duration = 26;
        } else if (source == net.minecraft.sounds.SoundSource.BLOCKS && volume >= 0.55F) {
            reaction = OrstedReaction.CURIOUS;
            duration = 24;
        } else if (source == net.minecraft.sounds.SoundSource.NEUTRAL && volume >= 0.7F) {
            reaction = OrstedReaction.STARTLED;
            duration = 20;
        } else {
            return;
        }

        react(reaction, duration, soundPosition);
    }

    /** Внешний сигнал: кто-то получил урон поблизости. */
    public void onNearbyHurt(LivingEntity victim) {
        if (victim == null || !victim.isAlive()) return;

        LivingEntity owner = orsted.getOwner();
        if (victim == orsted) {
            react(OrstedReaction.STARTLED, 28, victim.getEyePosition());
        } else if (victim == owner) {
            react(OrstedReaction.WORRIED, 48, victim.getEyePosition());
        } else if (victim instanceof Player) {
            react(OrstedReaction.ALERT, 40, victim.getEyePosition());
        } else if (victim instanceof Animal || victim instanceof Villager) {
            react(OrstedReaction.CONCERNED, 34, victim.getEyePosition());
        } else {
            react(OrstedReaction.STARTLED, 24, victim.getEyePosition());
        }
    }

    /** Внешний сигнал: рядом умерло существо. */
    public void onNearbyDeath(LivingEntity victim) {
        if (victim == null || victim == orsted) return;
        if (victim == orsted.getOwner()) {
            react(OrstedReaction.WORRIED, 60, victim.position());
        } else if (victim instanceof Animal || victim instanceof Villager) {
            react(OrstedReaction.SAD, 42, victim.position());
        } else if (victim instanceof Monster) {
            react(OrstedReaction.RELIEVED, 32, victim.position());
        } else {
            react(OrstedReaction.CURIOUS, 28, victim.position());
        }
    }

    /** Внешний сигнал: владелец взаимодействовал с объектом в пределах видимости. */
    public void onOwnerInteraction(Entity target, Player player) {
        if (target == null || player == null || player != orsted.getOwner()) return;
        react(OrstedReaction.CURIOUS, 38, target.getEyePosition());
    }

    /** Внешний сигнал: владелец ломает или ставит блок неподалёку. */
    public void onOwnerWorldAction(BlockPos position, boolean placed) {
        if (position == null) return;
        react(placed ? OrstedReaction.INTERESTED : OrstedReaction.THINKING,
                30, Vec3.atCenterOf(position));
    }

    /** Владелец подпрыгнул: Орстед коротко переводит взгляд и отвечает жестом. */
    public void onOwnerJump(Player player) {
        if (ambientCooldown > 0 || player == null) return;
        ambientCooldown = 24;
        react(OrstedReaction.INTERESTED, 18, player.position().add(0.0D, 1.2D, 0.0D));
    }

    /** Владелец сорвался с высоты: Орстед реагирует тревогой и смотрит на него. */
    public void onOwnerFall(LivingEntity fallen, float distance) {
        if (fallen == null || distance < 3.0F || ambientCooldown > 0) return;
        ambientCooldown = 42;
        react(distance >= 6.0F ? OrstedReaction.STARTLED : OrstedReaction.WORRIED,
                30, fallen.getEyePosition());
    }

    /** Владелец восстановил здоровье. */
    public void onOwnerHeal(LivingEntity healed) {
        if (ambientCooldown > 0 || healed == null) return;
        ambientCooldown = 32;
        react(OrstedReaction.RELIEVED, 24, healed.getEyePosition());
    }

    /** Владелец завершил еду. */
    public void onOwnerFinishedFood(Player player) {
        if (ambientCooldown > 0 || player == null) return;
        ambientCooldown = 36;
        react(OrstedReaction.HAPPY, 22, player.getEyePosition());
    }

    /** Владелец сменил экипировку: короткое любопытное наблюдение. */
    public void onOwnerEquipmentChanged(LivingEntity wearer) {
        if (ambientCooldown > 0 || wearer == null) return;
        ambientCooldown = 28;
        react(OrstedReaction.CURIOUS, 20, wearer.getEyePosition());
    }

    private void react(OrstedReaction reaction, int duration, Vec3 target) {
        if (eventCooldown > 0 && reaction.getPriority() < orsted.getCurrentReaction().getPriority()) {
            return;
        }
        eventCooldown = 8;
        watchTicks = duration;
        watchedEntity = null;
        watchedBlock = null;
        watchedPosition = target;
        orsted.setReactionFromAwareness(reaction, duration);
        if (target != null) {
            orsted.getLookControl().setLookAt(target.x, target.y, target.z);
        }
    }

    private void watchEntity(LivingEntity target, OrstedReaction reaction, int duration) {
        watchedEntity = target;
        watchedBlock = null;
        watchedPosition = null;
        watchTicks = duration;
        orsted.setReactionFromAwareness(reaction, duration);
        orsted.getLookControl().setLookAt(target, 30.0F, 30.0F);
    }

    private void watchBlock(BlockPos target, OrstedReaction reaction, int duration) {
        watchedEntity = null;
        watchedBlock = target.immutable();
        watchedPosition = null;
        watchTicks = duration;
        orsted.setReactionFromAwareness(reaction, duration);
        orsted.getLookControl().setLookAt(target.getX() + 0.5D,
                target.getY() + 0.5D, target.getZ() + 0.5D);
    }

    private void updateWatchedTarget() {
        if (watchTicks <= 0) {
            watchedEntity = null;
            watchedBlock = null;
            watchedPosition = null;
            return;
        }

        watchTicks--;
        if (watchedEntity != null && watchedEntity.isAlive()
                && orsted.distanceToSqr(watchedEntity) <= 400.0D) {
            orsted.getLookControl().setLookAt(watchedEntity, 30.0F, 30.0F);
        } else if (watchedBlock != null && orsted.level().hasChunkAt(watchedBlock)) {
            orsted.getLookControl().setLookAt(watchedBlock.getX() + 0.5D,
                    watchedBlock.getY() + 0.5D, watchedBlock.getZ() + 0.5D);
        } else if (watchedPosition != null) {
            orsted.getLookControl().setLookAt(watchedPosition.x, watchedPosition.y, watchedPosition.z);
        } else {
            watchedEntity = null;
            watchedBlock = null;
            watchedPosition = null;
        }
    }

    private void scanNearbyEntities() {
        AABB area = orsted.getBoundingBox().inflate(11.0D, 5.0D, 11.0D);
        List<Entity> nearby = orsted.level().getEntities(orsted, area,
                entity -> entity.isAlive() && entity != orsted.getOwner());

        Entity best = nearby.stream()
                .filter(this::isInterestingEntity)
                .min(Comparator.comparingDouble(this::interestScore))
                .orElse(null);

        LivingEntity owner = orsted.getOwner();
        if (owner instanceof Player player && orsted.distanceToSqr(player) <= 64.0D
                && isLookingAt(player, orsted, 0.965D) && ambientCooldown == 0) {
            ambientCooldown = 45;
            react(OrstedReaction.NOD, 24, player.getEyePosition());
            return;
        }

        if (best instanceof Monster monster) {
            if (orsted.distanceToSqr(monster) < 144.0D) {
                watchEntity(monster, OrstedReaction.ALERT, 36);
            } else {
                watchEntity(monster, OrstedReaction.CURIOUS, 24);
            }
            return;
        }

        if (best instanceof Player player) {
            boolean playerLooksAtOrsted = isLookingAt(player, orsted, 0.94D);
            watchEntity(player, playerLooksAtOrsted ? OrstedReaction.GREETING : OrstedReaction.CURIOUS,
                    playerLooksAtOrsted ? 44 : 26);
            return;
        }

        if (best instanceof Villager villager) {
            watchEntity(villager, OrstedReaction.CURIOUS, 28);
            return;
        }

        if (best instanceof Animal animal) {
            watchEntity(animal, OrstedReaction.INTERESTED, 28);
            return;
        }

        if (best instanceof ItemEntity item) {
            watchBlock(item.blockPosition(), OrstedReaction.CURIOUS, 20);
        }
    }

    private boolean isInterestingEntity(Entity target) {
        double distance = orsted.distanceToSqr(target);
        if (target instanceof Monster) return distance <= 196.0D;
        if (target instanceof Player) return distance <= 100.0D;
        if (target instanceof Villager || target instanceof Animal) return distance <= 64.0D;
        return target instanceof ItemEntity && distance <= 25.0D;
    }

    private double interestScore(Entity target) {
        double distance = orsted.distanceToSqr(target);
        if (target instanceof Monster) return distance * 0.55D;
        if (target instanceof Player) return distance * 0.8D;
        if (target instanceof Villager || target instanceof Animal) return distance;
        return distance * 1.35D;
    }

    private void inspectNearbyBlocks() {
        BlockPos origin = orsted.blockPosition();
        BlockPos nearest = null;
        int nearestPriority = Integer.MAX_VALUE;
        double nearestDistance = Double.MAX_VALUE;

        for (int dx = -6; dx <= 6; dx++) {
            for (int dy = -2; dy <= 4; dy++) {
                for (int dz = -6; dz <= 6; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (!orsted.level().hasChunkAt(pos)) continue;
                    BlockState state = orsted.level().getBlockState(pos);
                    int priority = interestPriority(state);
                    if (priority == Integer.MAX_VALUE) continue;
                    double distance = origin.distSqr(pos);
                    if (priority < nearestPriority || (priority == nearestPriority && distance < nearestDistance)) {
                        nearest = pos.immutable();
                        nearestPriority = priority;
                        nearestDistance = distance;
                    }
                }
            }
        }

        if (nearest != null && ambientCooldown == 0) {
            ambientCooldown = 50;
            OrstedReaction reaction = nearestPriority <= 1
                    ? OrstedReaction.INTERESTED : OrstedReaction.CURIOUS;
            watchBlock(nearest, reaction, 30);
        }
    }

    private int interestPriority(BlockState state) {
        if (state.is(Blocks.LAVA) || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)) return 0;
        if (state.is(Blocks.BELL) || state.is(Blocks.NOTE_BLOCK) || state.is(Blocks.AMETHYST_BLOCK)) return 1;
        if (state.is(Blocks.CHEST) || state.is(Blocks.BARREL) || state.is(Blocks.CRAFTING_TABLE)) return 2;
        if (state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE)
                || state.is(Blocks.FURNACE) || state.is(Blocks.BLAST_FURNACE)) return 3;
        if (state.is(Blocks.FLOWER_POT) || state.is(Blocks.LANTERN) || state.is(Blocks.TORCH)) return 4;
        return Integer.MAX_VALUE;
    }

    private void updateWeatherAndTime() {
        boolean rain = orsted.level().isRaining();
        boolean thunder = orsted.level().isThundering();

        if (thunder && !previousThunder && ambientCooldown == 0) {
            ambientCooldown = 70;
            react(OrstedReaction.STARTLED, 38,
                    orsted.position().add(0.0D, 6.0D, 0.0D));
        } else if (rain && !previousRain && ambientCooldown == 0) {
            ambientCooldown = 70;
            react(OrstedReaction.CURIOUS, 32,
                    orsted.position().add(0.0D, 5.0D, 0.0D));
        }
        previousRain = rain;
        previousThunder = thunder;

        long time = orsted.level().getDayTime() % 24000L;
        int phase = time < 1000L ? 0 : time < 6000L ? 1 : time < 12000L ? 2
                : time < 14000L ? 3 : time < 18000L ? 4 : 5;
        if (previousTimePhase != -1 && phase != previousTimePhase && ambientCooldown == 0) {
            ambientCooldown = 90;
            react(phase == 0 ? OrstedReaction.NOD : OrstedReaction.CURIOUS,
                    34, orsted.position().add(0.0D, 4.0D, 0.0D));
        }
        previousTimePhase = phase;

        boolean inWater = orsted.isInWater();
        if (inWater && !previousWasInWater && ambientCooldown == 0) {
            ambientCooldown = 60;
            react(OrstedReaction.STARTLED, 22, orsted.position().add(0.0D, 1.5D, 0.0D));
        }
        previousWasInWater = inWater;
    }

    private static boolean isLookingAt(Entity observer, Entity target, double minimumDot) {
        Vec3 towardTarget = target.getEyePosition().subtract(observer.getEyePosition()).normalize();
        return observer.getViewVector(1.0F).normalize().dot(towardTarget) >= minimumDot;
    }
}
