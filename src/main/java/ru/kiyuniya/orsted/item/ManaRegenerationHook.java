package ru.kiyuniya.orsted.item;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;

/**
 * API-точка интеграции с внешней системой маны.
 * В Minecraft 1.20.1 нет собственной маны, поэтому мод не подменяет её выдуманной шкалой.
 * Мод, добавляющий ману, может передать свою реализацию и вызвать applyWithCloak.
 */
@FunctionalInterface
public interface ManaRegenerationHook {
    float modifyManaRegeneration(LivingEntity wearer, float currentRegeneration);

    /** Базовый бонус плаща — +25% к регенерации, если он надет в слот нагрудника. */
    static float applyWithCloak(LivingEntity wearer, float baseRegeneration,
                               ManaRegenerationHook externalHook) {
        float adjusted = baseRegeneration;
        if (wearer != null
                && wearer.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof OrstedCloakItem) {
            adjusted *= 1.25F;
        }
        if (externalHook != null) {
            adjusted = externalHook.modifyManaRegeneration(wearer, adjusted);
        }
        return Math.max(0.0F, adjusted);
    }
}
