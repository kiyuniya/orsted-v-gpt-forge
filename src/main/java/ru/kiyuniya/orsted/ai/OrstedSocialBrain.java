package ru.kiyuniya.orsted.ai;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.items.ItemStackHandler;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedMode;
import ru.kiyuniya.orsted.entity.OrstedReaction;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Социальный слой компаньона.
 *
 * Он не привязан к одному триггеру. В течение короткого окна собирает поток
 * действий владельца, оценивает их частоту/последовательность/ситуацию и выбирает
 * ответ из набора социальных действий. Сигналы имеют затухание по времени.
 *
 * Запоминает небольшую долгосрочную оценку доверия/общительности, а не бесконечный
 * журнал действий. Все игровые решения выполняются на сервере.
 */
public final class OrstedSocialBrain {
    public enum Signal {
        CROUCH_TOGGLE,
        JUMP,
        SPRINT_START,
        SPRINT_STOP,
        EYE_CONTACT,
        ITEM_GIFT,
        ITEM_PICKUP,
        BLOCK_PLACE,
        BLOCK_BREAK,
        ENTITY_INTERACT,
        FOOD_FINISHED,
        OWNER_HURT,
        OWNER_HEALED,
        ORSTED_PATTED,
        ORSTED_HIT,
        MENU_OPEN,
        MENU_CLOSE
    }

    private enum Response {
        MIRROR_CROUCH,
        PLAYFUL_HOP,
        NOD,
        WAVE,
        HAPPY,
        CURIOUS,
        LISTEN,
        GIFT_BACK,
        WAIT
    }

    private record Memory(Signal signal, long tick, double strength) {
    }

    private final OrstedEntity orsted;
    private final Deque<Memory> recent = new ArrayDeque<>();

    private boolean previousCrouching;
    private boolean previousSprinting;
    private boolean previousMenuOpen;
    private int eyeContactTicks;
    private int socialCooldown;
    private int giftCooldown;
    private int crouchEchoTicks;
    private int queuedTicks;
    private Signal queuedSignal;
    private int trust = 20;
    private int playfulAffinity = 20;
    private int cooperationAffinity = 20;
    private int quietTicks;

    public OrstedSocialBrain(OrstedEntity orsted) {
        this.orsted = orsted;
    }

    /** Вызывается каждый серверный тик сущности: здесь распознаются не только события, но и серии действий. */
    public void tick() {
        if (orsted.level().isClientSide || !orsted.isAlive()) return;

        if (socialCooldown > 0) socialCooldown--;
        if (giftCooldown > 0) giftCooldown--;
        if (crouchEchoTicks > 0) crouchEchoTicks--;
        if (quietTicks > 0) quietTicks--;
        if (queuedTicks > 0) queuedTicks--;
        else queuedSignal = null;

        pruneMemory();

        if (!(orsted.getOwner() instanceof Player owner) || !owner.isAlive()
                || owner.level() != orsted.level()) {
            previousCrouching = false;
            previousSprinting = false;
            eyeContactTicks = 0;
            return;
        }

        boolean menuOpen = owner.containerMenu != owner.inventoryMenu;
        if (menuOpen != previousMenuOpen) {
            record(menuOpen ? Signal.MENU_OPEN : Signal.MENU_CLOSE, 0.7D);
            previousMenuOpen = menuOpen;
        }

        // Краевые переходы фиксируют короткие «шифт-пинги», а не просто факт приседания.
        boolean crouching = owner.isCrouching();
        if (crouching && !previousCrouching) {
            record(Signal.CROUCH_TOGGLE, 1.0D);
        }
        previousCrouching = crouching;

        boolean sprinting = owner.isSprinting();
        if (sprinting && !previousSprinting) record(Signal.SPRINT_START, 0.45D);
        if (!sprinting && previousSprinting) record(Signal.SPRINT_STOP, 0.35D);
        previousSprinting = sprinting;

        double distanceSqr = orsted.distanceToSqr(owner);
        boolean ownerLooksAtOrsted = distanceSqr <= 100.0D && isLookingAt(owner, orsted, 0.965D);
        if (ownerLooksAtOrsted) {
            eyeContactTicks++;
            if (eyeContactTicks == 8) {
                record(Signal.EYE_CONTACT, 0.8D);
            }
        } else {
            eyeContactTicks = Math.max(0, eyeContactTicks - 2);
        }

        // Небольшой cooldown означает, что мы не повторяем один жест на каждом тике.
        if (queuedSignal != null && socialCooldown == 0 && canRespond(owner)) {
            respondTo(queuedSignal, owner);
        } else if (socialCooldown == 0 && canRespond(owner)) {
            considerRecentSequence(owner);
        }

        // Длительное нахождение в тихой зоне переключает социальную систему на жесты без звука.
        if (OrstedContext.shouldStayQuiet(orsted.level(), orsted.blockPosition())) {
            quietTicks = Math.max(quietTicks, 30);
        }
    }

    public void onSignal(Signal signal) {
        onSignal(signal, 1.0D);
    }

    public void onSignal(Signal signal, double strength) {
        if (signal == null || orsted.level().isClientSide) return;
        record(signal, strength);

        switch (signal) {
            case CROUCH_TOGGLE, JUMP, EYE_CONTACT, ORSTED_PATTED, ITEM_GIFT -> {
                trust = clamp(trust + 1, 0, 100);
                playfulAffinity = clamp(playfulAffinity + 1, 0, 100);
            }
            case BLOCK_PLACE, BLOCK_BREAK, ITEM_PICKUP, ENTITY_INTERACT -> {
                cooperationAffinity = clamp(cooperationAffinity + 1, 0, 100);
            }
            case ORSTED_HIT -> {
                trust = clamp(trust - 4, 0, 100);
                queuedTicks = 0;
                queuedSignal = null;
                socialCooldown = Math.max(socialCooldown, 30);
            }
            case OWNER_HURT -> {
                queuedTicks = 0;
                queuedSignal = null;
            }
            default -> {
            }
        }

        if (queuedSignal == null || priority(signal) > priority(queuedSignal)) {
            queuedSignal = signal;
            queuedTicks = 75;
        }
    }

    public void onJump() {
        onSignal(Signal.JUMP, 1.25D);
    }

    /** Игрок выбросил предмет в сторону компаньона: воспринимаем это как возможный подарок. */
    public void onOwnerDroppedItem(ItemEntity item) {
        if (item == null || !item.isAlive() || !(orsted.getOwner() instanceof Player owner)) return;
        if (item.distanceToSqr(orsted) > 25.0D || !item.getItem().isEdible()
                && !orsted.canStoreItem(item.getItem())) return;

        Vec3 toOrsted = orsted.position().subtract(owner.position());
        Vec3 toDrop = item.position().subtract(owner.position());
        if (toOrsted.lengthSqr() > 0.01D && toDrop.lengthSqr() > 0.01D
                && toOrsted.normalize().dot(toDrop.normalize()) < 0.25D
                && owner.distanceToSqr(item) > 2.0D) {
            return;
        }

        if (orsted.distanceToSqr(item) <= 3.5D && orsted.collectGroundItem(item)) {
            onSignal(Signal.ITEM_GIFT, 1.8D);
            orsted.setReactionFromAwareness(OrstedReaction.HAPPY, 28);
        } else {
            onSignal(Signal.ITEM_GIFT, 1.0D);
        }
    }

    /** Реакция на непосредственное поглаживание/дружелюбное взаимодействие ПКМ. */
    public void onOwnerPat() {
        onSignal(Signal.ORSTED_PATTED, 1.4D);
    }

    /** Реакция на причинённый Орстеду урон от владельца. */
    public void onOwnerHit() {
        onSignal(Signal.ORSTED_HIT, 1.0D);
    }

    public boolean wantsCrouchEcho() {
        return crouchEchoTicks > 0;
    }

    public int getTrust() {
        return trust;
    }

    public int getPlayfulAffinity() {
        return playfulAffinity;
    }

    public int getCooperationAffinity() {
        return cooperationAffinity;
    }

    private void considerRecentSequence(Player owner) {
        int crouches = count(Signal.CROUCH_TOGGLE, 55);
        int jumps = count(Signal.JUMP, 65);
        int looks = count(Signal.EYE_CONTACT, 90);
        int gifts = count(Signal.ITEM_GIFT, 100);
        int interactions = count(Signal.ENTITY_INTERACT, 80);
        int construction = count(Signal.BLOCK_PLACE, 90) + count(Signal.BLOCK_BREAK, 90);

        // Действия интерпретируются серией и ситуацией, а не изолированным if на каждый тик.
        if (crouches >= 2) {
            respondTo(Signal.CROUCH_TOGGLE, owner);
        } else if (jumps >= 2) {
            respondTo(Signal.JUMP, owner);
        } else if (gifts > 0) {
            respondTo(Signal.ITEM_GIFT, owner);
        } else if (looks > 0 || interactions > 0) {
            respondTo(Signal.EYE_CONTACT, owner);
        } else if (construction >= 2) {
            respondTo(Signal.BLOCK_PLACE, owner);
        } else if (count(Signal.SPRINT_START, 50) > 0) {
            // В беге Орстед не встаёт на пути: отвечает взглядом и корректирует дистанцию.
            orsted.setReactionFromAwareness(OrstedReaction.INTERESTED, 16);
            socialCooldown = 32;
        }
    }

    private void respondTo(Signal signal, Player owner) {
        Response response = chooseResponse(signal, owner);
        if (response == Response.WAIT) {
            queuedSignal = signal;
            queuedTicks = Math.max(queuedTicks, 35);
            return;
        }

        execute(response, owner);
        queuedSignal = null;
        queuedTicks = 0;
        socialCooldown = 28 + orsted.getRandom().nextInt(24);
    }

    /**
     * Utility-подобный выбор: несколько потенциальных реакций получают оценку.
     * Побеждает реакция, наиболее подходящая к сигналу и текущей ситуации.
     */
    private Response chooseResponse(Signal signal, Player owner) {
        double friendly = 0.5D + trust * 0.012D + playfulAffinity * 0.018D;
        double cooperative = 0.5D + cooperationAffinity * 0.02D;
        double crouchScore = count(Signal.CROUCH_TOGGLE, 55) * 1.15D + friendly;
        double jumpScore = count(Signal.JUMP, 65) * 0.85D + friendly;
        double giftScore = count(Signal.ITEM_GIFT, 100) * 1.4D + cooperative;
        double lookScore = count(Signal.EYE_CONTACT, 90) * 0.8D + friendly;
        double buildScore = (count(Signal.BLOCK_PLACE, 90) + count(Signal.BLOCK_BREAK, 90)) * 0.45D
                + cooperative;

        if (!canRespond(owner)) return Response.WAIT;

        return switch (signal) {
            case CROUCH_TOGGLE -> {
                if (crouchScore >= 2.2D && owner.distanceToSqr(orsted) <= 64.0D) {
                    yield Response.MIRROR_CROUCH;
                }
                yield Response.NOD;
            }
            case JUMP -> jumpScore >= 2.1D && owner.distanceToSqr(orsted) <= 100.0D
                    ? Response.PLAYFUL_HOP : Response.HAPPY;
            case ITEM_GIFT -> giftScore >= 2.0D ? Response.GIFT_BACK : Response.HAPPY;
            case ORSTED_PATTED -> trust >= 20 ? Response.HAPPY : Response.NOD;
            case EYE_CONTACT, ENTITY_INTERACT -> lookScore >= 1.6D ? Response.WAVE : Response.NOD;
            case BLOCK_PLACE, BLOCK_BREAK -> buildScore >= 2.2D ? Response.CURIOUS : Response.LISTEN;
            case FOOD_FINISHED -> Response.HAPPY;
            case OWNER_HEALED -> Response.RELIEVED;
            case OWNER_HURT -> Response.WORRIED;
            case ORSTED_HIT -> Response.STARTLED;
            case ITEM_PICKUP -> Response.NOD;
            case MENU_OPEN, MENU_CLOSE -> Response.LISTEN;
            default -> Response.NOD;
        };
    }

    private void execute(Response response, Player owner) {
        switch (response) {
            case MIRROR_CROUCH -> {
                crouchEchoTicks = 24;
                orsted.setPlayerLikeCrouching(true);
                orsted.setReactionFromAwareness(OrstedReaction.HAPPY, 26);
            }
            case PLAYFUL_HOP -> {
                if (orsted.onGround() && !orsted.isPassenger() && !orsted.isInWater()) {
                    orsted.getJumpControl().jump();
                }
                orsted.setReactionFromAwareness(OrstedReaction.HAPPY, 24);
            }
            case NOD -> orsted.setReactionFromAwareness(OrstedReaction.NOD, 24);
            case WAVE -> {
                orsted.swing(InteractionHand.MAIN_HAND);
                orsted.setReactionFromAwareness(OrstedReaction.GREETING, 36);
            }
            case HAPPY -> orsted.setReactionFromAwareness(OrstedReaction.HAPPY, 28);
            case CURIOUS -> orsted.setReactionFromAwareness(OrstedReaction.CURIOUS, 28);
            case LISTEN -> orsted.setReactionFromAwareness(OrstedReaction.LISTENING, 24);
            case GIFT_BACK -> giveSmallGift(owner);
            case WAIT -> {
            }
        }

        orsted.getLookControl().setLookAt(owner, 25.0F, 25.0F);
    }

    private void giveSmallGift(Player owner) {
        if (giftCooldown > 0 || !canRespond(owner)) {
            orsted.setReactionFromAwareness(OrstedReaction.HAPPY, 22);
            return;
        }

        ItemStackHandler storage = orsted.getInventory();
        int[] giftItems = {Items.BREAD.getId(), Items.TORCH.getId(), Items.STICK.getId()};
        for (int slot = 0; slot < storage.getSlots(); slot++) {
            ItemStack stack = storage.getStackInSlot(slot);
            if (stack.isEmpty() || stack.getCount() <= 2) continue;
            if (!(stack.is(Items.BREAD) || stack.is(Items.TORCH) || stack.is(Items.STICK))) continue;
            ItemStack gift = storage.extractItem(slot, 1, false);
            if (!gift.isEmpty()) {
                // Маленький подарок появляется предметом рядом с владельцем, не меняя его GUI.
                orsted.spawnAtLocation(gift);
                giftCooldown = 20 * 60;
                orsted.setReactionFromAwareness(OrstedReaction.GREETING, 34);
                owner.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "Орстед поделился с вами небольшим подарком."), true);
                return;
            }
        }
        orsted.setReactionFromAwareness(OrstedReaction.HAPPY, 24);
    }

    private boolean canRespond(Player owner) {
        if (owner == null || !owner.isAlive() || owner.level() != orsted.level()) return false;
        if (orsted.getMode() == OrstedMode.PASSIVE || orsted.isWorkBusy()) return false;
        if (owner.containerMenu != owner.inventoryMenu || owner.isUsingItem()
                || owner.isSleeping() || owner.isPassenger() || owner.isFallFlying()
                || owner.isBlocking() || owner.hurtTime > 0) return false;
        if (OrstedContext.isOwnerInCriticalCondition(owner)) return false;
        if (orsted.distanceToSqr(owner) > 144.0D) return false;
        return !OrstedContext.shouldStayQuiet(orsted.level(), orsted.blockPosition())
                && quietTicks <= 0;
    }

    private void record(Signal signal, double strength) {
        recent.addLast(new Memory(signal, orsted.tickCount, strength));
        while (recent.size() > 48) recent.removeFirst();
    }

    private int count(Signal signal, int window) {
        int result = 0;
        long now = orsted.tickCount;
        for (Memory memory : recent) {
            long age = now - memory.tick();
            if (memory.signal() == signal && age >= 0 && age <= window) {
                result++;
            }
        }
        return result;
    }

    private void pruneMemory() {
        long now = orsted.tickCount;
        while (!recent.isEmpty() && now - recent.peekFirst().tick() > 120) {
            recent.removeFirst();
        }
    }

    private int priority(Signal signal) {
        return switch (signal) {
            case OWNER_HURT, ORSTED_HIT -> 5;
            case ITEM_GIFT, ORSTED_PATTED -> 4;
            case CROUCH_TOGGLE, JUMP -> 3;
            case EYE_CONTACT, ENTITY_INTERACT -> 2;
            default -> 1;
        };
    }

    private static boolean isLookingAt(Player player, OrstedEntity target, double minDot) {
        Vec3 toward = target.getEyePosition().subtract(player.getEyePosition()).normalize();
        return player.getViewVector(1.0F).normalize().dot(toward) >= minDot;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Trust", trust);
        tag.putInt("PlayfulAffinity", playfulAffinity);
        tag.putInt("CooperationAffinity", cooperationAffinity);
        tag.putInt("GiftCooldown", giftCooldown);
        return tag;
    }

    public void load(CompoundTag tag) {
        trust = clamp(tag.getInt("Trust"), 0, 100);
        playfulAffinity = clamp(tag.getInt("PlayfulAffinity"), 0, 100);
        cooperationAffinity = clamp(tag.getInt("CooperationAffinity"), 0, 100);
        giftCooldown = Math.max(0, tag.getInt("GiftCooldown"));
    }
}
