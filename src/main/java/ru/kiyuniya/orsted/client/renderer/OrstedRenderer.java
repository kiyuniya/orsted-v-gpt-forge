package ru.kiyuniya.orsted.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.resources.ResourceLocation;
import ru.kiyuniya.orsted.client.texture.OrstedSkinGenerator;
import ru.kiyuniya.orsted.entity.OrstedEntity;

/** Рендер использует стандартные пропорции и базовые анимации модели игрока. */
public final class OrstedRenderer extends HumanoidMobRenderer<OrstedEntity, PlayerModel<OrstedEntity>> {
    public OrstedRenderer(EntityRendererProvider.Context context) {
        super(context, new PlayerModel<>(context.bakeLayer(ModelLayers.PLAYER), false), 0.38F);
        addLayer(new HumanoidArmorLayer<>(this,
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),
                context.getModelManager()));
        addLayer(new ItemInHandLayer<>(this, context.getItemInHandRenderer()));
        addLayer(new OrstedCloakLayer(this, context.bakeLayer(OrstedCloakLayer.LAYER_LOCATION)));
    }

    @Override
    protected void scale(OrstedEntity entity, PoseStack poseStack, float partialTick) {
        poseStack.scale(1.0F, 1.05F, 1.0F);
    }

    @Override
    public ResourceLocation getTextureLocation(OrstedEntity entity) {
        return OrstedSkinGenerator.getTexture(entity.hasCloakEquipped());
    }
}
