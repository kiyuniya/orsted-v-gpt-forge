package ru.kiyuniya.orsted.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

/** Общие правила безопасного взаимодействия с владельцем и миром. */
public final class OrstedContext {
    private OrstedContext() {
    }

    public static boolean isOwnerInCriticalCondition(Player player) {
        if (player == null || !player.isAlive()) return true;
        return player.getHealth() <= player.getMaxHealth() * 0.45F
                || player.getFoodData().getFoodLevel() <= 6;
    }

    public static boolean isUsingInterface(Player player) {
        return player != null && player.containerMenu != player.inventoryMenu;
    }

    public static boolean isCraftingOrManagingItems(Player player) {
        if (!isUsingInterface(player)) return false;
        String menuName = player.containerMenu.getClass().getSimpleName();
        return menuName.contains("Crafting") || menuName.contains("Inventory")
                || menuName.contains("Anvil") || menuName.contains("Smithing")
                || menuName.contains("Grindstone") || menuName.contains("Stonecutter")
                || menuName.contains("Enchantment") || menuName.contains("Merchant");
    }

    public static boolean isChestLikeInterface(Player player) {
        if (!isUsingInterface(player)) return false;
        String menuName = player.containerMenu.getClass().getSimpleName();
        return menuName.contains("Chest") || menuName.contains("Barrel")
                || menuName.contains("ShulkerBox");
    }

    public static boolean isNearSculk(Level level, BlockPos center, int radius) {
        if (level == null || center == null) return false;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -Math.min(5, radius); dy <= Math.min(5, radius); dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    var state = level.getBlockState(pos);
                    if (state.is(Blocks.SCULK_SENSOR) || state.is(Blocks.CALIBRATED_SCULK_SENSOR)
                            || state.is(Blocks.SCULK_SHRIEKER)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Разрешает ненавязчивый сигнал только в спокойном контексте. */
    public static boolean canGentlyAttractAttention(Player player, Level level, BlockPos orstedPos) {
        if (player == null || !player.isAlive() || player.isSpectator()) return false;
        if (isOwnerInCriticalCondition(player) || player.hurtTime > 0 || player.isSleeping()
                || player.isPassenger() || player.isFallFlying() || player.isUsingItem()
                || player.isBlocking()) {
            return false;
        }
        if (isUsingInterface(player)) return false;
        return !isNearSculk(level, orstedPos, 8);
    }

    /** Для долгого просмотра сундука допустим только бесшумный жест, без урона и толчков. */
    public static boolean canNudgeAfterChestSearch(Player player, Level level, BlockPos orstedPos) {
        if (player == null || !player.isAlive() || player.isSpectator()) return false;
        if (!isChestLikeInterface(player) || isOwnerInCriticalCondition(player)
                || player.hurtTime > 0 || player.isSleeping() || player.isPassenger()
                || player.isFallFlying() || player.isUsingItem() || player.isBlocking()) {
            return false;
        }
        return true;
    }

    public static boolean shouldStayQuiet(Level level, BlockPos pos) {
        return isNearSculk(level, pos, 10);
    }
}
