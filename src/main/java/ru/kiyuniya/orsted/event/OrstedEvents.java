package ru.kiyuniya.orsted.event;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.LivingDrownEvent;
import net.minecraftforge.event.entity.living.LivingHealEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.living.LivingEquipmentChangeEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.event.entity.item.ItemTossEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.PlayLevelSoundEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.kiyuniya.orsted.OrstedMod;
import ru.kiyuniya.orsted.data.OrstedConfig;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedReaction;
import ru.kiyuniya.orsted.ai.OrstedSocialBrain;
import ru.kiyuniya.orsted.ai.OrstedContext;
import ru.kiyuniya.orsted.data.OrstedWorldMemory;

/** Серверные события, которые сенсорная система Орстеда преобразует в реакции. */
@Mod.EventBusSubscriber(modid = OrstedMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class OrstedEvents {
    private OrstedEvents() {
    }

    @SubscribeEvent
    public static void onOrstedDeath(LivingDeathEvent event) {
        if (OrstedConfig.ENABLE_RESPAWN.get()
                && event.getEntity() instanceof OrstedEntity orsted && !orsted.level().isClientSide) {
            event.setCanceled(true);
            orsted.returnAfterDefeat();
        }
    }

    @SubscribeEvent
    public static void onNearbyLivingHurt(LivingHurtEvent event) {
        LivingEntity victim = event.getEntity();

        // Когда игрок ударяет занятого Орстеда, тот прекращает текущую задачу.
        // Если NPC ничем не занят, он отвечает только в безопасном игровом контексте.
        if (victim instanceof OrstedEntity orsted
                && event.getSource().getEntity() instanceof Player attacker) {
            // Получив удар от игрока, Орстед всегда прерывает текущую задачу,
            // прекращает движение и показывает реакцию; ответного урона не наносит.
            orsted.interruptCurrentWork(80);
            if (orsted.getOwner() == attacker) orsted.getSocialBrain().onOwnerHit();
            orsted.setReactionFromAwareness(OrstedReaction.STARTLED, 36);
            orsted.getLookControl().setLookAt(attacker, 25.0F, 25.0F);
        }

        if (!(victim.level() instanceof ServerLevel level)) return;

        // PvP-ответ: Орстед защищает владельца или себя, а также вступает в бой,
        // когда владелец сам атакует другого игрока.
        if (event.getSource().getEntity() instanceof Player attacker) {
            if (victim instanceof OrstedEntity attackedOrsted) {
                attackedOrsted.getCombat().onPlayerCombatTrigger(attacker);
            }
            if (victim instanceof Player victimPlayer) {
                AABB playerArea = victimPlayer.getBoundingBox().inflate(24.0D, 12.0D, 24.0D);
                for (OrstedEntity companion : level.getEntitiesOfClass(OrstedEntity.class, playerArea)) {
                    if (companion.getOwner() == victimPlayer || companion.getOwner() == attacker) {
                        companion.getCombat().onPlayerCombatTrigger(
                                companion.getOwner() == victimPlayer ? attacker : victimPlayer);
                    }
                }
            }
        }

        // Если владелец ударил враждебного моба, его Орстед получает ту же цель
        // сразу, даже если моб ещё не успел переключить агрессию на компаньона.
        if (event.getSource().getEntity() instanceof Player attacker) {
            AABB ownerArea = attacker.getBoundingBox().inflate(24.0D, 12.0D, 24.0D);
            for (OrstedEntity companion : level.getEntitiesOfClass(OrstedEntity.class, ownerArea)) {
                if (companion.getOwner() == attacker) {
                    companion.getCombat().onOwnerAttacked(victim);
                }
            }
        }

        AABB area = victim.getBoundingBox().inflate(14.0D, 7.0D, 14.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            observer.getEnvironmentBrain().onDamage(victim, event.getSource());
            observer.getAwareness().onNearbyHurt(victim);
            if (observer.getOwner() == victim) {
                observer.getSocialBrain().onSignal(OrstedSocialBrain.Signal.OWNER_HURT, 2.0D);
            }
        }
    }

    @SubscribeEvent
    public static void onNearbyDrowning(LivingDrownEvent event) {
        LivingEntity victim = event.getEntity();
        if (!(victim.level() instanceof ServerLevel level)) return;
        AABB area = victim.getBoundingBox().inflate(14.0D, 8.0D, 14.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            observer.getEnvironmentBrain().onDrowning(victim);
            if (observer.getOwner() == victim) {
                observer.getAwareness().onNearbyHurt(victim);
            }
        }
    }

    @SubscribeEvent
    public static void onOwnerDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || player.level().isClientSide || !(player.level() instanceof ServerLevel level)) return;

        AABB search = player.getBoundingBox().inflate(32.0D, 16.0D, 32.0D);
        for (OrstedEntity companion : level.getEntitiesOfClass(OrstedEntity.class, search)) {
            if (companion.getOwner() == player) {
                companion.stashSuppliesAtOwnerDeath(player);
            }
        }
    }

    @SubscribeEvent
    public static void onNearbyLivingDeath(LivingDeathEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim instanceof OrstedEntity || !(victim.level() instanceof ServerLevel level)) return;

        AABB area = victim.getBoundingBox().inflate(14.0D, 7.0D, 14.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            observer.getAwareness().onNearbyDeath(victim);
        }
    }

    @SubscribeEvent
    public static void onPlayerEntityInteraction(PlayerInteractEvent.EntityInteract event) {
        Player player = event.getEntity();
        if (player.level().isClientSide) return;

        AABB area = event.getTarget().getBoundingBox().inflate(12.0D, 6.0D, 12.0D);
        if (!(player.level() instanceof ServerLevel level)) return;
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            observer.getAwareness().onOwnerInteraction(event.getTarget(), player);
            if (observer.getOwner() == player) {
                observer.getEnvironmentBrain().onOwnerInteractEntity(player, event.getTarget());
                if (event.getTarget() == observer) {
                    observer.getSocialBrain().onOwnerPat();
                } else {
                    observer.getSocialBrain().onSignal(OrstedSocialBrain.Signal.ENTITY_INTERACT);
                }
            }
        }
    }

    @SubscribeEvent
    public static void onPlayerEntityInteractionSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        Player player = event.getEntity();
        if (player.level().isClientSide || !(player.level() instanceof ServerLevel level)) return;

        AABB area = event.getTarget().getBoundingBox().inflate(12.0D, 6.0D, 12.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            if (observer.getOwner() != player) continue;
            observer.getEnvironmentBrain().onOwnerInteractEntity(player, event.getTarget());
            if (event.getTarget() == observer) {
                observer.getSocialBrain().onOwnerPat();
            } else {
                observer.getSocialBrain().onSignal(OrstedSocialBrain.Signal.ENTITY_INTERACT);
            }
        }
    }

    @SubscribeEvent
    public static void onOwnerPlaceBlock(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getEntity() instanceof Player player) || player.level().isClientSide
                || !(player.level() instanceof ServerLevel level)) return;
        OrstedWorldMemory.get(level).markPlayerPlaced(event.getPos());
        AABB area = new AABB(event.getPos()).inflate(12.0D, 6.0D, 12.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            if (observer.getOwner() == player) {
                observer.getAwareness().onOwnerWorldAction(event.getPos(), true);
                observer.getEnvironmentBrain().onOwnerWorldAction(player, event.getPos(), true);
                observer.getSocialBrain().onSignal(OrstedSocialBrain.Signal.BLOCK_PLACE, 0.8D);
            }
        }
    }

    @SubscribeEvent
    public static void onOwnerFall(LivingFallEvent event) {
        if (!(event.getEntity() instanceof Player player) || player.level().isClientSide
                || !(player.level() instanceof ServerLevel level)) return;
        AABB area = player.getBoundingBox().inflate(12.0D, 6.0D, 12.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            if (observer.getOwner() == player) {
                observer.getAwareness().onOwnerFall(player, event.getDistance());
            }
        }
    }

    @SubscribeEvent
    public static void onOwnerBreakBlock(BlockEvent.BreakEvent event) {
        Player player = event.getPlayer();
        if (player.level().isClientSide || !(player.level() instanceof ServerLevel level)) return;

        OrstedWorldMemory.get(level).unmarkPlayerPlaced(event.getPos());
        AABB area = new AABB(event.getPos()).inflate(12.0D, 6.0D, 12.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            observer.getAwareness().onOwnerWorldAction(event.getPos(), false);
            if (observer.getOwner() == player) {
                observer.getSocialBrain().onSignal(OrstedSocialBrain.Signal.BLOCK_BREAK, 0.8D);
            }
        }
    }

    @SubscribeEvent
    public static void onNearbyJump(LivingEvent.LivingJumpEvent event) {
        if (!(event.getEntity() instanceof Player player) || player.level().isClientSide
                || !(player.level() instanceof ServerLevel level)) return;
        AABB area = player.getBoundingBox().inflate(12.0D, 6.0D, 12.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            observer.getAwareness().onOwnerJump(player);
            if (observer.getOwner() == player) observer.getSocialBrain().onJump();
        }
    }

    @SubscribeEvent
    public static void onOwnerHeal(LivingHealEvent event) {
        LivingEntity healed = event.getEntity();
        if (!(healed instanceof Player) || healed.level().isClientSide
                || !(healed.level() instanceof ServerLevel level)) return;
        AABB area = healed.getBoundingBox().inflate(12.0D, 6.0D, 12.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            if (observer.getOwner() == healed) {
                observer.getAwareness().onOwnerHeal(healed);
                observer.getSocialBrain().onSignal(OrstedSocialBrain.Signal.OWNER_HEALED, 1.2D);
            }
        }
    }

    @SubscribeEvent
    public static void onOwnerUseItemStart(LivingEntityUseItemEvent.Start event) {
        if (!(event.getEntity() instanceof Player player) || player.level().isClientSide
                || !(player.level() instanceof ServerLevel level)) return;
        AABB area = player.getBoundingBox().inflate(12.0D, 6.0D, 12.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            if (observer.getOwner() == player) {
                observer.getSocialBrain().onSignal(OrstedSocialBrain.Signal.ITEM_USE, 0.45D);
            }
        }
    }

    @SubscribeEvent
    public static void onOwnerFinishFood(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof Player player) || !event.getItem().isEdible()
                || player.level().isClientSide || !(player.level() instanceof ServerLevel level)) return;
        AABB area = player.getBoundingBox().inflate(12.0D, 6.0D, 12.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            if (observer.getOwner() == player) {
                observer.getAwareness().onOwnerFinishedFood(player);
                observer.getSocialBrain().onSignal(OrstedSocialBrain.Signal.FOOD_FINISHED, 0.8D);
            }
        }
    }

    @SubscribeEvent
    public static void onOwnerEquipmentChanged(LivingEquipmentChangeEvent event) {
        LivingEntity wearer = event.getEntity();
        if (!(wearer instanceof Player) || wearer.level().isClientSide
                || !(wearer.level() instanceof ServerLevel level)) return;
        AABB area = wearer.getBoundingBox().inflate(12.0D, 6.0D, 12.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            if (observer.getOwner() == wearer) {
                observer.getAwareness().onOwnerEquipmentChanged(wearer);
                observer.getSocialBrain().onSignal(OrstedSocialBrain.Signal.ENTITY_INTERACT, 0.5D);
            }
        }
    }

    @SubscribeEvent
    public static void onOwnerTossItem(ItemTossEvent event) {
        Player player = event.getPlayer();
        if (player.level().isClientSide || !(player.level() instanceof ServerLevel level)) return;
        ItemEntity item = event.getEntity();
        AABB area = item.getBoundingBox().inflate(10.0D, 5.0D, 10.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            if (observer.getOwner() == player) {
                observer.getSocialBrain().onOwnerDroppedItem(item);
            }
        }
    }

    @SubscribeEvent
    public static void onOwnerPickupItem(EntityItemPickupEvent event) {
        Player player = event.getEntity();
        if (player.level().isClientSide || !(player.level() instanceof ServerLevel level)) return;
        AABB area = player.getBoundingBox().inflate(10.0D, 5.0D, 10.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            if (observer.getOwner() == player) {
                observer.getSocialBrain().onSignal(OrstedSocialBrain.Signal.ITEM_PICKUP, 0.7D);
            }
        }
    }

    @SubscribeEvent
    public static void onOwnerRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        Player player = event.getEntity();
        if (player.level().isClientSide || !(player.level() instanceof ServerLevel level)) return;
        AABB area = player.getBoundingBox().inflate(12.0D, 6.0D, 12.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            if (observer.getOwner() == player) {
                observer.getEnvironmentBrain().onOwnerFocusBlock(player, event.getPos());
                observer.getSocialBrain().onOwnerFocusedAt(Vec3.atCenterOf(event.getPos()));
            }
        }
    }

    @SubscribeEvent
    public static void onOwnerLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        Player player = event.getEntity();
        if (player.level().isClientSide || !(player.level() instanceof ServerLevel level)) return;
        AABB area = player.getBoundingBox().inflate(12.0D, 6.0D, 12.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            if (observer.getOwner() == player) {
                observer.getEnvironmentBrain().onOwnerFocusBlock(player, event.getPos());
                observer.getEnvironmentBrain().onOwnerWorldAction(player, event.getPos(), false);
                observer.getSocialBrain().onOwnerFocusedAt(Vec3.atCenterOf(event.getPos()));
                observer.getSocialBrain().onSignal(OrstedSocialBrain.Signal.BLOCK_BREAK, 0.3D);
            }
        }
    }

    @SubscribeEvent
    public static void onServerChatAnswer(ServerChatEvent event) {
        ServerPlayer player = event.getPlayer();
        if (!(player.level() instanceof ServerLevel level)) return;

        // Вопрос может быть виден всему чату, но ответ принимает только адресат.
        AABB area = player.getBoundingBox().inflate(128.0D, 32.0D, 128.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            if (observer.getRecognition().onChatAnswer(player, event.getRawText())) {
                event.setCanceled(true);
                return;
            }
        }
    }

    @SubscribeEvent
    public static void onSoundAtPosition(PlayLevelSoundEvent.AtPosition event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        float volume = event.getOriginalVolume();
        if (volume < 0.22F) return;

        Vec3 soundPosition = event.getPosition();
        AABB area = new AABB(soundPosition, soundPosition).inflate(16.0D, 8.0D, 16.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            observer.getAwareness().onSoundHeard(soundPosition, event.getSource(), volume);
        }
    }

    @SubscribeEvent
    public static void onSoundAtEntity(PlayLevelSoundEvent.AtEntity event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        float volume = event.getOriginalVolume();
        if (volume < 0.22F) return;

        Vec3 soundPosition = event.getEntity().position();
        AABB area = event.getEntity().getBoundingBox().inflate(16.0D, 8.0D, 16.0D);
        for (OrstedEntity observer : level.getEntitiesOfClass(OrstedEntity.class, area)) {
            observer.getAwareness().onSoundHeard(soundPosition, event.getSource(), volume);
        }
    }
}
