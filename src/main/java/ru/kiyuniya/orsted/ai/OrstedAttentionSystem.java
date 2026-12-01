package ru.kiyuniya.orsted.ai;

import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedReaction;

/**
 * Контекстная система привлечения внимания. Приоритет — не мешать игроку:
 * никаких ударов, отталкивания или звуков во время важных действий и рядом со скалком.
 */
public final class OrstedAttentionSystem {
    private final OrstedEntity orsted;
    private int chestSessionTicks;
    private int attentionCooldown;
    private int lastOwnerFood = -1;
    private float lastOwnerHealth = -1.0F;

    public OrstedAttentionSystem(OrstedEntity orsted) {
        this.orsted = orsted;
    }

    public void tick() {
        if (attentionCooldown > 0) attentionCooldown--;
        if (!(orsted.getOwner() instanceof Player owner) || !owner.isAlive()
                || owner.level() != orsted.level()) {
            chestSessionTicks = 0;
            return;
        }

        int food = owner.getFoodData().getFoodLevel();
        float health = owner.getHealth();
        if (lastOwnerHealth >= 0.0F && health < lastOwnerHealth - 2.0F) {
            orsted.setReactionFromAwareness(OrstedReaction.WORRIED, 32);
        } else if (lastOwnerFood >= 0 && food < lastOwnerFood - 3) {
            orsted.setReactionFromAwareness(OrstedReaction.CONCERNED, 28);
        }
        lastOwnerHealth = health;
        lastOwnerFood = food;

        if (OrstedContext.isChestLikeInterface(owner)) {
            chestSessionTicks++;
            if (chestSessionTicks >= 1200 && attentionCooldown == 0) {
                tryChestAttention(owner);
            }
        } else {
            chestSessionTicks = 0;
        }
    }

    private void tryChestAttention(Player owner) {
        if (!OrstedContext.canNudgeAfterChestSearch(owner, orsted.level(), orsted.blockPosition())) {
            // При низком здоровье, голоде, падении или использовании предмета просто ждём.
            return;
        }

        attentionCooldown = 1200;
        chestSessionTicks = 0;
        // Визуальное касание/мах рукой без нанесения урона и без изменения позиции игрока.
        orsted.swing(InteractionHand.MAIN_HAND);
        orsted.setReactionFromAwareness(OrstedReaction.GREETING, 28);

        if (!OrstedContext.shouldStayQuiet(orsted.level(), orsted.blockPosition())) {
            orsted.level().playSound(null, owner.blockPosition(), SoundEvents.NOTE_BLOCK_CHIME.value(),
                    SoundSource.NEUTRAL, 0.12F, 1.8F);
        }
        owner.displayClientMessage(net.minecraft.network.chat.Component.literal(
                "Орстед пытается привлечь ваше внимание."), true);
    }
}
