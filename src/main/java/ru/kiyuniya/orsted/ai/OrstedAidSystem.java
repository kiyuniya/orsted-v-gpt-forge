package ru.kiyuniya.orsted.ai;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.items.ItemStackHandler;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedReaction;

/**
 * Следит за базовыми потребностями владельца и аккуратно делится избытком.
 * Никогда не забирает предметы у игрока: передача идёт только из хранилища Орстеда.
 */
public final class OrstedAidSystem {
    private final OrstedEntity orsted;
    private int updateCooldown;

    public OrstedAidSystem(OrstedEntity orsted) {
        this.orsted = orsted;
    }

    public void tick() {
        if (updateCooldown > 0) {
            updateCooldown--;
            return;
        }
        updateCooldown = 40;

        if (!(orsted.getOwner() instanceof Player owner) || !owner.isAlive()
                || owner.level() != orsted.level()) return;

        // Никаких передач, пока игрок занят интерфейсом, едой, блокировкой или важным действием.
        if (OrstedContext.isUsingInterface(owner) || owner.isUsingItem()
                || owner.isSleeping() || owner.isPassenger() || owner.isFallFlying()
                || owner.isBlocking()) return;

        int food = owner.getFoodData().getFoodLevel();
        float healthRatio = owner.getHealth() / Math.max(1.0F, owner.getMaxHealth());
        if (healthRatio <= 0.45F || food <= 9) {
            if (giveBestFood(owner, food <= 6 ? 2 : 1)) return;
            orsted.setReactionFromAwareness(OrstedReaction.WORRIED, 28);
        }


        if (shareSurplus(owner, Items.TORCH, 4, 10)) return;
        if (shareSurplus(owner, Items.COBBLESTONE, 8, 24)) return;
        if (shareSurplus(owner, Items.OAK_PLANKS, 4, 16)) return;
        shareSurplus(owner, Items.COAL, 4, 12);
    }

    private boolean giveBestFood(Player owner, int amount) {
        if (orsted.getFoodLevel() < 15) return false;
        ItemStackHandler storage = orsted.getInventory();
        int bestSlot = -1;
        int bestScore = Integer.MIN_VALUE;

        for (int slot = 0; slot < storage.getSlots(); slot++) {
            ItemStack candidate = storage.getStackInSlot(slot);
            if (!candidate.isEdible()) continue;
            var food = candidate.getFoodProperties(owner);
            if (food == null) continue;
            int score = food.getNutrition() * 10 + Math.round(food.getSaturationModifier() * 10.0F);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = slot;
            }
        }
        if (bestSlot < 0) return false;

        ItemStack offered = storage.extractItem(bestSlot, amount, false);
        if (offered.isEmpty()) return false;
        deliver(owner, offered);
        orsted.setReactionFromAwareness(OrstedReaction.HAPPY, 26);
        owner.displayClientMessage(net.minecraft.network.chat.Component.literal(
                "Орстед поделился с вами едой."), true);
        return true;
    }

    private boolean shareSurplus(Player owner, Item item, int amount, int reserve) {
        if (count(owner, item) >= reserve / 2) return false;
        ItemStackHandler storage = orsted.getInventory();
        for (int slot = 0; slot < storage.getSlots(); slot++) {
            ItemStack stack = storage.getStackInSlot(slot);
            int excess = stack.is(item) ? stack.getCount() - reserve : 0;
            if (excess > 0) {
                ItemStack offered = storage.extractItem(slot, Math.min(amount, excess), false);
                if (!offered.isEmpty()) {
                    deliver(owner, offered);
                    orsted.setReactionFromAwareness(OrstedReaction.INTERESTED, 22);
                    return true;
                }
            }
        }
        return false;
    }

    private static int count(Player player, Item item) {
        int count = 0;
        for (ItemStack stack : player.getInventory().items) {
            if (stack.is(item)) count += stack.getCount();
        }
        for (ItemStack stack : player.getInventory().offhand) {
            if (stack.is(item)) count += stack.getCount();
        }
        return count;
    }

    private static void deliver(Player owner, ItemStack offered) {
        if (offered.isEmpty()) return;

        // Помощь должна быть видимой: Орстед кладёт предмет рядом с владельцем,
        // а не телепортирует его прямо в инвентарь.
        owner.drop(offered, false);
    }
}
