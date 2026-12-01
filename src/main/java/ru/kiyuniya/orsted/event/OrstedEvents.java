package ru.kiyuniya.orsted.event;

import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.kiyuniya.orsted.OrstedMod;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.data.OrstedConfig;

/** Серверные игровые события. */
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
}
