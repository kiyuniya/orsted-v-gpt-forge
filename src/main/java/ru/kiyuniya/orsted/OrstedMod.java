package ru.kiyuniya.orsted;

import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.config.ModConfig;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.data.OrstedConfig;
import ru.kiyuniya.orsted.init.ModEntities;
import ru.kiyuniya.orsted.init.ModItems;
import ru.kiyuniya.orsted.init.ModMenus;

/** Главный класс мода. Здесь регистрируются только общие, безопасные для сервера компоненты. */
@Mod(OrstedMod.MODID)
public final class OrstedMod {
    public static final String MODID = "orsted";

    public OrstedMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        ModEntities.ENTITY_TYPES.register(modBus);
        ModItems.ITEMS.register(modBus);
        ModMenus.MENUS.register(modBus);
        modBus.addListener(this::registerAttributes);
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, OrstedConfig.SPEC);
    }

    private void registerAttributes(EntityAttributeCreationEvent event) {
        AttributeSupplier.Builder attributes = OrstedEntity.createAttributes();
        event.put(ModEntities.ORSTED.get(), attributes.build());
    }
}
