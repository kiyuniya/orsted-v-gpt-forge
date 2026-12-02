package ru.kiyuniya.orsted.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.state.BlockState;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedReaction;

/**
 * «Живая» окружающая мимика: реакции на погоду, время суток, смену измерения, состояние самого Орстеда,
 * редкие блоки рядом и мелкие привычки игрока в простое (подпрыгнуть, дважды присесть, посмотреть в небо,
 * оглянуться, махнуть рукой). Всё редкое, с большими паузами и никогда не мешает бою, работе и сну.
 *
 * Тики считаются раз в секунду, поэтому все задержки в секундах.
 */
public final class OrstedAmbientBrain {
    private final OrstedEntity orsted;
    private int reactionCooldown = 20;
    private int fidgetCooldown = 25;
    private int crouchTapTicks;
    private long lastStretchDay = -1L;
    private long lastDuskDay = -1L;
    private long lastAweDay = -1L;
    private String lastDimension = "";

    public OrstedAmbientBrain(OrstedEntity orsted) {
        this.orsted = orsted;
    }

    /** Мимика «два быстрых приседания» — привычка игроков в простое. */
    public boolean wantsCrouch() {
        return crouchTapTicks > 0 && (crouchTapTicks / 4) % 2 == 1;
    }

    public void tick() {
        if (orsted.level().isClientSide || !(orsted.level() instanceof ServerLevel level)) return;
        if (crouchTapTicks > 0) crouchTapTicks--;
        if (orsted.tickCount % 20 != 7) return;
        if (reactionCooldown > 0) reactionCooldown--;
        if (fidgetCooldown > 0) fidgetCooldown--;

        if (orsted.isSleeping() || orsted.isPassenger() || orsted.getCombat().isFighting()) return;
        if (orsted.getCurrentReaction() != OrstedReaction.IDLE) return;

        if (checkDimensionChange(level)) return;
        if (reactionCooldown <= 0 && contextReaction(level)) {
            reactionCooldown = 30 + orsted.getRandom().nextInt(30);
            return;
        }
        if (fidgetCooldown <= 0 && canFidget()) {
            fidget(level);
            fidgetCooldown = 25 + orsted.getRandom().nextInt(50);
        }
    }

    private boolean checkDimensionChange(ServerLevel level) {
        String dimension = level.dimension().location().toString();
        if (dimension.equals(lastDimension)) return false;
        boolean first = lastDimension.isEmpty();
        lastDimension = dimension;
        if (first) return false;
        if (level.dimension() == Level.NETHER) {
            orsted.setReactionFromAwareness(OrstedReaction.ALERT, 50);
        } else if (level.dimension() == Level.END) {
            orsted.setReactionFromAwareness(OrstedReaction.AMAZED, 60);
        } else {
            orsted.setReactionFromAwareness(OrstedReaction.CURIOUS, 40);
        }
        reactionCooldown = 40;
        return true;
    }

    private boolean contextReaction(ServerLevel level) {
        BlockPos pos = orsted.blockPosition();
        long time = level.getDayTime() % 24000L;
        long day = level.getDayTime() / 24000L;
        boolean overworld = level.dimension() == Level.OVERWORLD;
        boolean sky = level.canSeeSky(pos);

        // Холод: снегопад или замерзание.
        boolean snowing = level.isRaining() && sky && level.getBiome(pos).value().coldEnoughToSnow(pos);
        if (orsted.getTicksFrozen() > 20 || snowing) {
            return react(OrstedReaction.SHIVER, 50);
        }

        // Потребности самого Орстеда.
        if (orsted.getHealth() < orsted.getMaxHealth() * 0.3F) {
            return react(OrstedReaction.WORRIED, 40);
        }
        if (orsted.getFoodLevel() <= 6) {
            return react(OrstedReaction.SAD, 36);
        }

        if (overworld) {
            boolean sunrise = time < 1500L;
            boolean sunset = time >= 12000L && time < 13000L;
            // Рассвет: потягивается.
            if (sunrise && day != lastStretchDay) {
                lastStretchDay = day;
                return react(OrstedReaction.STRETCH, 44);
            }
            // Красивый рассвет/закат на высоте: любуется видом.
            if ((sunrise || sunset) && sky && orsted.getY() > 100.0D && day != lastAweDay) {
                lastAweDay = day;
                orsted.getLookControl().setLookAt(orsted.getX(), orsted.getEyeY() + 4.0D, orsted.getZ() + 12.0D);
                return react(OrstedReaction.AMAZED, 56);
            }
            // Сумерки: задумывается, пора ли домой.
            if (time >= 12500L && time < 13500L && day != lastDuskDay) {
                lastDuskDay = day;
                return react(OrstedReaction.THINKING, 36);
            }
        }

        return scanRareBlocks(level, pos);
    }

    /** Выборочно проверяет случайные клетки рядом, не сканируя весь объём. */
    private boolean scanRareBlocks(ServerLevel level, BlockPos origin) {
        for (int i = 0; i < 24; i++) {
            BlockPos p = origin.offset(orsted.getRandom().nextInt(17) - 8,
                    orsted.getRandom().nextInt(9) - 4, orsted.getRandom().nextInt(17) - 8);
            if (!level.hasChunkAt(p)) continue;
            BlockState state = level.getBlockState(p);
            OrstedReaction reaction = null;
            if (state.is(Blocks.BEACON) || state.is(Blocks.END_PORTAL_FRAME) || state.is(Blocks.NETHER_PORTAL)
                    || state.is(Blocks.END_PORTAL)) {
                reaction = OrstedReaction.AMAZED;
            } else if (state.is(Blocks.SPAWNER) || state.is(Blocks.SCULK_SHRIEKER)) {
                reaction = OrstedReaction.ALERT;
            } else if (state.is(Blocks.ENCHANTING_TABLE) || state.is(Blocks.LECTERN)
                    || state.is(Blocks.BREWING_STAND)) {
                reaction = OrstedReaction.INTERESTED;
            } else if (state.is(Blocks.JUKEBOX) && state.getValue(JukeboxBlock.HAS_RECORD)) {
                reaction = OrstedReaction.LISTENING;
            }
            if (reaction != null) {
                orsted.getLookControl().setLookAt(p.getX() + 0.5D, p.getY() + 0.5D, p.getZ() + 0.5D);
                return react(reaction, 44);
            }
        }
        return false;
    }

    private boolean react(OrstedReaction reaction, int duration) {
        orsted.setReactionFromAwareness(reaction, duration);
        return true;
    }

    // ------------------------------------------------------------ мелкие привычки в простое

    private boolean canFidget() {
        return orsted.onGround() && !orsted.isWorkBusy() && orsted.getNavigation().isDone()
                && !orsted.isPlayerLikeCrouching() && !orsted.isInWaterOrBubble()
                && !orsted.getAwareness().isActivelyObserving();
    }

    private void fidget(ServerLevel level) {
        switch (orsted.getRandom().nextInt(5)) {
            case 0 -> {
                BlockPos head = orsted.blockPosition().above(2);
                if (level.getBlockState(head).getCollisionShape(level, head).isEmpty()) {
                    orsted.getJumpControl().jump();
                }
            }
            case 1 -> crouchTapTicks = 12;
            case 2 -> orsted.getLookControl().setLookAt(orsted.getX(), orsted.getEyeY() + 10.0D, orsted.getZ());
            case 3 -> orsted.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            default -> {
                double yaw = Math.toRadians(orsted.getYRot() + 150.0D + orsted.getRandom().nextInt(60));
                orsted.getLookControl().setLookAt(orsted.getX() - Math.sin(yaw) * 5.0D, orsted.getEyeY(),
                        orsted.getZ() + Math.cos(yaw) * 5.0D);
            }
        }
    }
}
