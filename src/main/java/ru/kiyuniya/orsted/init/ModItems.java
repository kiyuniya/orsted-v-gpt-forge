package ru.kiyuniya.orsted.init;

import net.minecraft.world.item.Item;
import net.minecraftforge.common.ForgeSpawnEggItem;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import ru.kiyuniya.orsted.OrstedMod;
import ru.kiyuniya.orsted.item.OrstedCloakItem;

/** Реестр предметов мода. */
public final class ModItems {
    public static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, OrstedMod.MODID);

    public static final RegistryObject<Item> ORSTED_SPAWN_EGG = ITEMS.register("orsted_spawn_egg",
            () -> new ForgeSpawnEggItem(ModEntities.ORSTED, 0xD3D5D8, 0x25252B,
                    new Item.Properties()));

    public static final RegistryObject<Item> ORSTED_CLOAK = ITEMS.register("orsted_cloak", OrstedCloakItem::new);

    private ModItems() {
    }
}
