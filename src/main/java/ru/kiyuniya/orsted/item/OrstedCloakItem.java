package ru.kiyuniya.orsted.item;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import java.util.List;

/** Накидка занимает обычный нагрудный слот и поэтому совместима с ванильным инвентарём. */
public final class OrstedCloakItem extends ArmorItem {
    public OrstedCloakItem() {
        super(OrstedArmorMaterial.INSTANCE, ArmorItem.Type.CHESTPLATE, new Properties().stacksTo(1));
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("Легендарный артефакт, ускоряющий регенерацию маны"));
        tooltip.add(Component.literal("+10 защиты"));
        super.appendHoverText(stack, level, tooltip, flag);
    }
}
