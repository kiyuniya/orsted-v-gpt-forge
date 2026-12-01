package ru.kiyuniya.orsted.client.renderer;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.geom.ModelPart;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.resources.ResourceLocation;
import ru.kiyuniya.orsted.client.model.OrstedPlayerModel;
import ru.kiyuniya.orsted.entity.OrstedEntity;

/** Рендер полностью использует ванильный силуэт игрока и переданный владельцем скин. */
public final class OrstedRenderer extends HumanoidMobRenderer<OrstedEntity, OrstedPlayerModel> {
    private static final ResourceLocation ORSTED_SKIN =
            new ResourceLocation("orsted", "textures/entity/orsted.png");

    public OrstedRenderer(EntityRendererProvider.Context context) {
        super(context, new OrstedPlayerModel(context.bakeLayer(ModelLayers.PLAYER)), 0.25F);
        addLayer(new HumanoidArmorLayer<>(this,
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                context.getModelManager()));
        addLayer(new ItemInHandLayer<>(this, context.getItemInHandRenderer()));
    }

    @Override
    public ResourceLocation getTextureLocation(OrstedEntity entity) {
        return ORSTED_SKIN;
    }
}
