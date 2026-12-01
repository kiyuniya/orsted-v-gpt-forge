package ru.kiyuniya.orsted.client.renderer;

import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.resources.ResourceLocation;
import ru.kiyuniya.orsted.entity.OrstedEntity;

/**
 * Точная ванильная геометрия игрока: обе ноги, обе руки, голова, торс и все overlay-части.
 * Модель читает классическую 64x64 текстуру, не генерирует замену и не масштабирует конечности.
 */
public final class OrstedRenderer extends HumanoidMobRenderer<OrstedEntity, PlayerModel<OrstedEntity>> {
    private static final ResourceLocation ORSTED_SKIN =
            new ResourceLocation("orsted", "textures/entity/orsted.png");

    public OrstedRenderer(EntityRendererProvider.Context context) {
        super(context, new PlayerModel<>(context.bakeLayer(ModelLayers.PLAYER), false), 0.25F);
        addLayer(new HumanoidArmorLayer<>(this,
                new net.minecraft.client.model.HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new net.minecraft.client.model.HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                context.getModelManager()));
        addLayer(new ItemInHandLayer<>(this, context.getItemInHandRenderer()));
    }

    @Override
    public ResourceLocation getTextureLocation(OrstedEntity entity) {
        return ORSTED_SKIN;
    }
}
