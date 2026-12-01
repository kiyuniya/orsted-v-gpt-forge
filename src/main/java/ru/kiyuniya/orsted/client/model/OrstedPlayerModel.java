package ru.kiyuniya.orsted.client.model;

import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import ru.kiyuniya.orsted.entity.OrstedEntity;

/**
 * Ванильная модель игрока со слегка усиленной позой бега/прыжка.
 * Геометрия и UV берутся из ModelLayers.PLAYER (стандартный classic skin 64x64).
 */
public final class OrstedPlayerModel extends PlayerModel<OrstedEntity> {
    public OrstedPlayerModel(ModelPart root) {
        super(root, false);
    }

    @Override
    public void setupAnim(OrstedEntity entity, float limbSwing, float limbSwingAmount,
                          float ageInTicks, float netHeadYaw, float headPitch) {
        float animationStrength = entity.isSprinting() ? 1.18F : 1.0F;
        super.setupAnim(entity, limbSwing, limbSwingAmount * animationStrength,
                ageInTicks, netHeadYaw, headPitch);

        if (entity.isSprinting() && !entity.isCrouching()) {
            body.xRot = Mth.lerp(0.28F, body.xRot, 0.12F);
            if (rightArmPose == ArmPose.EMPTY) {
                rightArm.xRot -= 0.12F;
            }
            if (leftArmPose == ArmPose.EMPTY) {
                leftArm.xRot += 0.12F;
            }
        }

        if (!entity.onGround() && entity.getDeltaMovement().y > 0.08D && !entity.isSwimming()) {
            body.xRot = Mth.lerp(0.18F, body.xRot, 0.06F);
            if (rightArmPose == ArmPose.EMPTY) rightArm.xRot -= 0.08F;
            if (leftArmPose == ArmPose.EMPTY) leftArm.xRot -= 0.08F;
        }
    }
}
