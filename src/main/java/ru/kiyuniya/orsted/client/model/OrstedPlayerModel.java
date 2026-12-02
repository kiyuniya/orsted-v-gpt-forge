package ru.kiyuniya.orsted.client.model;

import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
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
        applyArmPoses(entity);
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
                case POINTING -> {
                    // Короткий указательный жест: двигается только свободная рука,
                    // без резкого выкручивания плеча или кисти.
                    if (rightArmPose == ArmPose.EMPTY) {
                        rightArm.xRot = Mth.lerp(weight * 0.62F, rightArm.xRot, -1.22F);
                        rightArm.yRot = Mth.lerp(weight * 0.62F, rightArm.yRot, -0.04F);
                        rightArm.zRot = Mth.lerp(weight * 0.62F, rightArm.zRot, -0.08F);
                    } else if (leftArmPose == ArmPose.EMPTY) {
                        leftArm.xRot = Mth.lerp(weight * 0.62F, leftArm.xRot, -1.22F);
                        leftArm.yRot = Mth.lerp(weight * 0.62F, leftArm.yRot, 0.04F);
                        leftArm.zRot = Mth.lerp(weight * 0.62F, leftArm.zRot, 0.08F);
                    }
                }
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
                case SHIVER -> {
                    float tremble = Mth.sin(ageInTicks * 2.4F) * 0.045F * weight;
                    body.zRot += tremble;
                    head.zRot -= tremble * 0.6F;
                    if (rightArmPose == ArmPose.EMPTY) rightArm.xRot += tremble * 2.0F - 0.25F * weight;
                    if (leftArmPose == ArmPose.EMPTY) leftArm.xRot -= tremble * 2.0F + 0.25F * weight;
                }
                case STRETCH -> {
                    head.xRot -= 0.15F * weight;
                    if (rightArmPose == ArmPose.EMPTY) {
                        rightArm.xRot = Mth.lerp(weight * 0.85F, rightArm.xRot, -2.1F);
                    }
                    if (leftArmPose == ArmPose.EMPTY) {
                        leftArm.xRot = Mth.lerp(weight * 0.85F, leftArm.xRot, -2.1F);
                    }
                }
                case AMAZED -> {
                    head.xRot -= 0.28F * weight;
                    if (rightArmPose == ArmPose.EMPTY) rightArm.zRot += 0.25F * weight;
                    if (leftArmPose == ArmPose.EMPTY) leftArm.zRot -= 0.25F * weight;
                }
                default -> {
                }
            }
        }

        // Финальная страховка: даже если несколько реакций наложились, шея не выкручивается.
        float maxYaw = Mth.DEG_TO_RAD * entity.getMaxHeadYRot();
        head.yRot = Mth.clamp(head.yRot, -maxYaw, maxYaw);
        head.xRot = Mth.clamp(head.xRot, -0.58F, 0.58F);
        head.zRot = Mth.clamp(head.zRot, -0.12F, 0.12F);

        // (внешний слой копируется ниже)
        // В PlayerModel внешний слой должен повторять итоговые координаты основы,
        // включая жесты, поворот, crouch и наклон корпуса.
        hat.copyFrom(head);
        jacket.copyFrom(body);
        leftSleeve.copyFrom(leftArm);
        rightSleeve.copyFrom(rightArm);
        leftPants.copyFrom(leftLeg);
        rightPants.copyFrom(rightLeg);
    }

    /** Позы рук как у игрока: натяжка лука, заряд арбалета, поднятый щит. */
    private void applyArmPoses(OrstedEntity entity) {
        ArmPose mainPose = poseFor(entity, InteractionHand.MAIN_HAND);
        ArmPose offPose = poseFor(entity, InteractionHand.OFF_HAND);
        if (mainPose.isTwoHanded()) {
            offPose = entity.getOffhandItem().isEmpty() ? ArmPose.EMPTY : ArmPose.ITEM;
        }
        if (entity.getMainArm() == HumanoidArm.RIGHT) {
            rightArmPose = mainPose;
            leftArmPose = offPose;
        } else {
            rightArmPose = offPose;
            leftArmPose = mainPose;
        }
    }

    private static ArmPose poseFor(OrstedEntity entity, InteractionHand hand) {
        ItemStack stack = entity.getItemInHand(hand);
        if (stack.isEmpty()) return ArmPose.EMPTY;
        if (entity.isUsingItem() && entity.getUsedItemHand() == hand) {
            switch (stack.getUseAnimation()) {
                case BLOCK:
                    return ArmPose.BLOCK;
                case BOW:
                    return ArmPose.BOW_AND_ARROW;
                case CROSSBOW:
                    return ArmPose.CROSSBOW_CHARGE;
                case SPEAR:
                    return ArmPose.THROW_SPEAR;
                default:
                    return ArmPose.ITEM;
            }
        }
        if (hand == InteractionHand.MAIN_HAND && stack.is(Items.CROSSBOW) && CrossbowItem.isCharged(stack)) {
            return ArmPose.CROSSBOW_HOLD;
        }
        return ArmPose.ITEM;
    }
}
