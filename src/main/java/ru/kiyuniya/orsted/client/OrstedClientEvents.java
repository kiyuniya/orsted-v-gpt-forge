package ru.kiyuniya.orsted.client;

import net.minecraft.world.item.CreativeModeTabs;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.kiyuniya.orsted.OrstedMod;
import ru.kiyuniya.orsted.client.renderer.OrstedCloakLayer;
import ru.kiyuniya.orsted.client.renderer.OrstedRenderer;
import ru.kiyuniya.orsted.client.screen.OrstedScreen;
import ru.kiyuniya.orsted.init.ModEntities;
import ru.kiyuniya.orsted.init.ModItems;
import ru.kiyuniya.orsted.init.ModMenus;

/** Клиентские регистрации изолированы от общего пакета — Dedicated Server не загружает Minecraft-классы. */
@Mod.EventBusSubscriber(modid = OrstedMod.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class OrstedClientEvents {
    private OrstedClientEvents() {}

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ModEntities.ORSTED.get(), OrstedRenderer::new);
    }

    @SubscribeEvent
    public static void registerLayerDefinitions(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(OrstedCloakLayer.LAYER_LOCATION, OrstedCloakLayer::createLayer);
    }

    @SubscribeEvent
    public static void clientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> MenuScreens.register(ModMenus.ORSTED.get(), OrstedScreen::new));
    }

    @SubscribeEvent
    public static void addCreativeTabItems(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.SPAWN_EGGS) {
            event.accept(ModItems.ORSTED_SPAWN_EGG);
        } else if (event.getTabKey() == CreativeModeTabs.COMBAT) {
            event.accept(ModItems.ORSTED_CLOAK);
        }
    }
}
