package ru.kiyuniya.orsted.client.model;

import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedReaction;

/**
 * Ванильная модель игрока со штатными слоями скина и дополнительной мимикой.
 * Базовые анимации ходьбы/бега/приседания/плавания сначала рассчитывает PlayerModel,
 * затем поверх них применяются небольшие реакции головы и жесты рук.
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
        // Сбрасываем только собственные дополнительные углы, чтобы они не накапливались между кадрами.
        head.zRot = 0.0F;
        body.y = 0.0F;
        if (rightArmPose == ArmPose.EMPTY) rightArm.zRot = 0.0F;
        if (leftArmPose == ArmPose.EMPTY) leftArm.zRot = 0.0F;

        if (entity.isSprinting() && !entity.isCrouching()) {
            body.xRot = Mth.lerp(0.28F, body.xRot, 0.12F);
            if (rightArmPose == ArmPose.EMPTY) rightArm.xRot -= 0.12F;
            if (leftArmPose == ArmPose.EMPTY) leftArm.xRot += 0.12F;
        }

        if (!entity.onGround() && entity.getDeltaMovement().y > 0.08D && !entity.isSwimming()) {
            body.xRot = Mth.lerp(0.18F, body.xRot, 0.06F);
            if (rightArmPose == ArmPose.EMPTY) rightArm.xRot -= 0.08F;
            if (leftArmPose == ArmPose.EMPTY) leftArm.xRot -= 0.08F;
        }

        // Небольшое дыхание и перенос веса — только когда Орстед действительно стоит.
        if (entity.onGround() && limbSwingAmount < 0.035F && !entity.isCrouching()) {
            float breathing = Mth.sin(ageInTicks * 0.075F) * 0.012F;
            body.xRot += breathing;
            body.y = Mth.sin(ageInTicks * 0.045F) * 0.025F;
            rightArm.zRot += breathing * 0.35F;
            leftArm.zRot -= breathing * 0.35F;
            rightLeg.xRot += Mth.sin(ageInTicks * 0.045F) * 0.012F;
            leftLeg.xRot -= Mth.sin(ageInTicks * 0.045F) * 0.012F;
        }

        float reactionWeight = Mth.clamp(entity.getReactionTicks() / 18.0F, 0.0F, 1.0F);
        reactionWeight = reactionWeight * reactionWeight * (3.0F - 2.0F * reactionWeight);
        if (reactionWeight <= 0.0F) {
            syncOuterSkinLayers();
            return;
        }

        float wave = Mth.sin(ageInTicks * 0.18F);
        switch (entity.getCurrentReaction()) {
            case CURIOUS -> {
                // Наклон головы и короткий внимательный взгляд.
                head.zRot += wave * 0.10F * reactionWeight + 0.08F * reactionWeight;
                head.xRot -= 0.07F * reactionWeight;
            }
            case GREETING -> {
                // Приветственный жест рукой, если рука свободна.
                head.zRot += 0.035F * reactionWeight;
                if (rightArmPose == ArmPose.EMPTY) {
                    rightArm.xRot = Mth.lerp(reactionWeight * 0.45F,
                            rightArm.xRot, -2.15F + wave * 0.12F);
                    rightArm.zRot = Mth.lerp(reactionWeight * 0.4F, rightArm.zRot, -0.22F);
                }
            }
            case NOD -> {
                // Несколько плавных кивков.
                head.xRot += Mth.sin(ageInTicks * 0.22F) * 0.16F * reactionWeight;
            }
            case STARTLED -> {
                // Резко поднимает голову и слегка отводит плечи.
                head.xRot -= 0.13F * reactionWeight;
                if (rightArmPose == ArmPose.EMPTY) {
                    rightArm.xRot = Mth.lerp(reactionWeight * 0.35F, rightArm.xRot, -1.05F);
                }
                if (leftArmPose == ArmPose.EMPTY) {
                    leftArm.xRot = Mth.lerp(reactionWeight * 0.35F, leftArm.xRot, -1.05F);
                }
            }
            case ALERT -> {
                head.xRot -= 0.06F * reactionWeight;
                head.zRot += Mth.sin(ageInTicks * 0.18F) * 0.025F * reactionWeight;
            }
            case WORRIED, CONCERNED -> {
                head.zRot -= 0.12F * reactionWeight;
                head.xRot += 0.08F * reactionWeight;
            }
            case SAD -> {
                head.xRot += 0.19F * reactionWeight;
                head.zRot -= 0.04F * reactionWeight;
            }
            case RELIEVED -> {
                head.xRot += Mth.sin(ageInTicks * 0.3F) * 0.08F * reactionWeight;
                body.xRot += 0.025F * reactionWeight;
            }
            case INTERESTED -> {
                head.zRot += 0.12F * reactionWeight;
                head.yRot += Mth.sin(ageInTicks * 0.12F) * 0.04F * reactionWeight;
            }
            case THINKING -> {
                head.zRot -= 0.15F * reactionWeight;
                if (rightArmPose == ArmPose.EMPTY) {
                    rightArm.xRot = Mth.lerp(reactionWeight * 0.22F, rightArm.xRot, -1.2F);
                    rightArm.zRot = Mth.lerp(reactionWeight * 0.22F, rightArm.zRot, -0.28F);
                }
            }
            case HAPPY -> {
                head.zRot += wave * 0.055F * reactionWeight;
                head.xRot -= Mth.abs(wave) * 0.045F * reactionWeight;
            }
            case HEAD_SHAKE -> {
                // Отрицательное покачивание головой.
                head.yRot += Mth.sin(ageInTicks * 0.28F) * 0.23F * reactionWeight;
            }
            case LISTENING -> {
                head.zRot += 0.10F * reactionWeight;
                head.xRot -= 0.04F * reactionWeight;
            }
            case SLEEPY -> {
                head.xRot += 0.20F * reactionWeight;
                head.yRot += Mth.sin(ageInTicks * 0.035F) * 0.06F * reactionWeight;
            }
            case CONFUSED -> {
                head.zRot += 0.18F * reactionWeight;
                head.yRot += Mth.sin(ageInTicks * 0.2F) * 0.06F * reactionWeight;
            }
            default -> {
            }
        }
        syncOuterSkinLayers();
    }

    /**
     * PlayerModel копирует внешний слой до дополнительных процедурных поправок.
     * Повторно синхронизируем его после анимации, чтобы шляпа, куртка,
     * рукава и штанины двигались вместе с основными частями скина.
     */
    private void syncOuterSkinLayers() {
        hat.copyFrom(head);
        jacket.copyFrom(body);
        leftSleeve.copyFrom(leftArm);
        rightSleeve.copyFrom(rightArm);
        leftPants.copyFrom(leftLeg);
        rightPants.copyFrom(rightLeg);
    }
}
