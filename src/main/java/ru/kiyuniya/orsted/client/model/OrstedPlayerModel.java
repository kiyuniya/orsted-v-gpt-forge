package ru.kiyuniya.orsted.client.model;

import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedReaction;

/**
 * Базовая анимация полностью берётся из PlayerModel Minecraft.
 * Дополнительные реакции короткие и накладываются поверх ванильной анимации.
 */
public final class OrstedPlayerModel extends PlayerModel<OrstedEntity> {
    public OrstedPlayerModel(ModelPart root) {
        super(root, false);
    }

    @Override
    public void setupAnim(OrstedEntity entity, float limbSwing, float limbSwingAmount,
                          float ageInTicks, float netHeadYaw, float headPitch) {
        // Ходьба, бег, crouch, плавание, езда и полёт — штатная логика PlayerModel.
        super.setupAnim(entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);

        // Никакого постоянного качания головы или корпуса в idle.
        // Только короткий жест, если сервер действительно прислал реакцию.
        float progress = Mth.clamp(entity.getReactionTicks() / 20.0F, 0.0F, 1.0F);
        float weight = progress * progress * (3.0F - 2.0F * progress);
        if (weight > 0.001F) {
            float gesture = Mth.sin((20.0F - entity.getReactionTicks()) * 0.24F);
            switch (entity.getCurrentReaction()) {
                case CURIOUS, INTERESTED -> {
                    head.zRot += 0.065F * weight;
                    head.xRot -= 0.035F * weight;
                }
                case GREETING -> {
                    if (rightArmPose == ArmPose.EMPTY) {
                        rightArm.xRot = Mth.lerp(weight * 0.55F, rightArm.xRot,
                                -1.85F + gesture * 0.08F);
                        rightArm.zRot = Mth.lerp(weight * 0.45F, rightArm.zRot, -0.16F);
                    }
                }
                case NOD -> head.xRot += gesture * 0.09F * weight;
                case HEAD_SHAKE -> head.yRot += gesture * 0.12F * weight;
                case STARTLED -> {
                    head.xRot -= 0.07F * weight;
                    if (rightArmPose == ArmPose.EMPTY) {
                        rightArm.xRot = Mth.lerp(weight * 0.25F, rightArm.xRot, -0.75F);
                    }
                    if (leftArmPose == ArmPose.EMPTY) {
                        leftArm.xRot = Mth.lerp(weight * 0.25F, leftArm.xRot, -0.75F);
                    }
                }
                case ALERT, LISTENING -> head.xRot -= 0.035F * weight;
                case WORRIED, CONCERNED -> {
                    head.zRot -= 0.065F * weight;
                    head.xRot += 0.035F * weight;
                }
                case SAD, SLEEPY -> head.xRot += 0.09F * weight;
                case RELIEVED -> body.xRot += 0.018F * weight;
                case THINKING -> {
                    head.zRot -= 0.07F * weight;
                    if (rightArmPose == ArmPose.EMPTY) {
                        rightArm.xRot = Mth.lerp(weight * 0.18F, rightArm.xRot, -0.9F);
                    }
                }
                case HAPPY -> head.xRot -= Mth.abs(gesture) * 0.025F * weight;
                case CONFUSED -> head.zRot += 0.085F * weight;
                default -> {
                }
            }
        }

        // В PlayerModel внешний слой должен повторять итоговые координаты основы,
        // включая жесты, поворот, crouch и наклон корпуса.
        hat.copyFrom(head);
        jacket.copyFrom(body);
        leftSleeve.copyFrom(leftArm);
        rightSleeve.copyFrom(rightArm);
        leftPants.copyFrom(leftLeg);
        rightPants.copyFrom(rightLeg);
    }
}
