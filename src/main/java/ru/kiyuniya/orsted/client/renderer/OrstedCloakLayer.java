package ru.kiyuniya.orsted.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import ru.kiyuniya.orsted.OrstedMod;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.item.OrstedCloakItem;

/** Длинная задняя часть плаща и объёмный меховой воротник поверх стандартной модели игрока. */
public final class OrstedCloakLayer extends RenderLayer<OrstedEntity, PlayerModel<OrstedEntity>> {
    public static final ModelLayerLocation LAYER_LOCATION =
            new ModelLayerLocation(new ResourceLocation(OrstedMod.MODID, "orsted_cloak"), "main");
    private static final ResourceLocation TEXTURE =
            new ResourceLocation(OrstedMod.MODID, "textures/entity/orsted_cloak.png");
    private final ModelPart cloak;

    public OrstedCloakLayer(RenderLayerParent<OrstedEntity, PlayerModel<OrstedEntity>> parent, ModelPart cloak) {
        super(parent);
        this.cloak = cloak;
    }

    public static LayerDefinition createLayer() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild("cape", CubeListBuilder.create().texOffs(0, 0)
                .addBox(-5.0F, -5.5F, 2.25F, 10.0F, 16.0F, 1.0F, new CubeDeformation(0.03F)), PartPose.ZERO);
        root.addOrReplaceChild("fur_collar", CubeListBuilder.create().texOffs(24, 0)
                .addBox(-5.5F, -7.0F, -2.0F, 11.0F, 3.0F, 5.0F, new CubeDeformation(0.12F)), PartPose.ZERO);
        return LayerDefinition.create(mesh, 64, 32);
    }

    @Override
    public void render(PoseStack poseStack, MultiBufferSource buffer, int packedLight,
                       OrstedEntity entity, float limbSwing, float limbSwingAmount,
                       float partialTick, float ageInTicks, float netHeadYaw, float headPitch) {
        if (!(entity.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof OrstedCloakItem)) return;
        cloak.copyFrom(getParentModel().body);
        VertexConsumer consumer = buffer.getBuffer(RenderType.entityCutoutNoCull(TEXTURE));
        cloak.render(poseStack, consumer, packedLight, OverlayTexture.NO_OVERLAY,
                1.0F, 1.0F, 1.0F, 1.0F);
    }
}
