package ru.kiyuniya.orsted.init;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import ru.kiyuniya.orsted.OrstedMod;
import ru.kiyuniya.orsted.entity.OrstedEntity;

/** Реестр сущностей мода. */
public final class ModEntities {
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, OrstedMod.MODID);

    public static final RegistryObject<EntityType<OrstedEntity>> ORSTED = ENTITY_TYPES.register("orsted",
            () -> EntityType.Builder.of(OrstedEntity::new, MobCategory.CREATURE)
                    .sized(0.62F, 1.92F)
                    .clientTrackingRange(10)
                    .updateInterval(3)
                    .build("orsted:orsted"));

    private ModEntities() {
    }
}
