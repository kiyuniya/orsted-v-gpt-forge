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
import java.util.EnumMap;
import java.util.Map;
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
        BLOCK_INTERACT,
        ITEM_USE,
        ENTITY_INTERACT,
        FOOD_FINISHED,
        OWNER_HURT,
        OWNER_HEALED,
        ORSTED_PATTED,
        ORSTED_HIT,
        MENU_OPEN,
        MENU_CLOSE,
        OWNER_APPROACH,
        OWNER_DEPARTURE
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
    private double previousOwnerDistanceSqr = Double.NaN;
    private int socialCooldown;
    private int giftCooldown;
    private int crouchEchoTicks;
    private int queuedTicks;
    private Signal queuedSignal;
    private int trust = 20;
    private int playfulAffinity = 20;
    private int cooperationAffinity = 20;
    private int quietTicks;
    private int resentmentTicks;
    private int apologyProgress;
    private long lastPatTick = -1L;
    private OwnerState ownerState = OwnerState.EXPLORING;

    public enum OwnerState {
        RESTING, PLAYFUL, TRAVELLING, WORKING, BUSY, DISTRESSED, EXPLORING
    }

    public OwnerState getOwnerState() {
        return ownerState;
    }

    public OrstedSocialBrain(OrstedEntity orsted) {
        this.orsted = orsted;
    }

    /** Вызывается каждый серверный тик сущности: здесь распознаются не только события, но и серии действий. */
    public void tick() {
        if (orsted.level().isClientSide || !orsted.isAlive()) return;

        if (socialCooldown > 0) socialCooldown--;
        if (resentmentTicks > 0) resentmentTicks--;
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
        ownerState = inferOwnerState(owner, menuOpen);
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
        if (!Double.isNaN(previousOwnerDistanceSqr)) {
            if (previousOwnerDistanceSqr > 9.0D && distanceSqr <= 4.0D) {
                onSignal(Signal.OWNER_APPROACH, 0.85D);
            } else if (previousOwnerDistanceSqr <= 4.0D && distanceSqr > 16.0D) {
                onSignal(Signal.OWNER_DEPARTURE, 0.55D);
            }
        }
        previousOwnerDistanceSqr = distanceSqr;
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

        // Обида не означает нападение: Орстед отходит и ждёт понятного примирения.
        // Серия доброжелательных сигналов или прямой подарок снимают состояние быстрее.
        if (resentmentTicks > 0) {
            if (signal == Signal.CROUCH_TOGGLE || signal == Signal.JUMP
                    || signal == Signal.ORSTED_PATTED) {
                apologyProgress++;
            } else if (signal == Signal.ITEM_GIFT) {
                apologyProgress += 3;
            } else if (signal == Signal.FOOD_FINISHED) {
                apologyProgress += 2;
            }
            if (apologyProgress >= 3) {
                resentmentTicks = 0;
                apologyProgress = 0;
                trust = clamp(trust + 8, 0, 100);
                orsted.setReactionFromAwareness(OrstedReaction.RELIEVED, 38);
                queuedSignal = null;
                queuedTicks = 0;
                socialCooldown = 50;
            }
            return;
        }

        switch (signal) {
            case CROUCH_TOGGLE, JUMP, EYE_CONTACT, ORSTED_PATTED, ITEM_GIFT, OWNER_APPROACH -> {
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
            queuedTicks = 160;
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
    /** Владелец указывает на объект взаимодействием: Орстед разделяет направление внимания. */
    public void onOwnerFocusedAt(Vec3 position) {
        if (position == null) return;
        if (orsted.distanceToSqr(position) <= 256.0D) {
            orsted.getLookControl().setLookAt(position.x, position.y, position.z);
            onSignal(Signal.BLOCK_INTERACT, 0.9D);
        }
    }

    public void onOwnerPat() {
        // Один ПКМ может породить Specific и Generic Forge-события в одном тике.
        if (lastPatTick == orsted.tickCount) return;
        lastPatTick = orsted.tickCount;
        onSignal(Signal.ORSTED_PATTED, 1.4D);
    }

    /** Реакция на причинённый Орстеду урон от владельца. */
    public void onOwnerHit() {
        record(Signal.ORSTED_HIT, 1.0D);
        trust = clamp(trust - 8, 0, 100);
        resentmentTicks = Math.max(resentmentTicks, 20 * 20);
        apologyProgress = 0;
        queuedSignal = null;
        queuedTicks = 0;
        socialCooldown = 80;
        orsted.setReactionFromAwareness(OrstedReaction.SAD, 46);
    }

    public boolean shouldAvoidOwner() {
        return resentmentTicks > 0;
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
        if (!canRespond(owner)) return Response.WAIT;

        int crouches = count(Signal.CROUCH_TOGGLE, 55);
        int jumps = count(Signal.JUMP, 65);
        int looks = count(Signal.EYE_CONTACT, 90);
        int gifts = count(Signal.ITEM_GIFT, 100);
        int friendlyTouches = count(Signal.ORSTED_PATTED, 90);
        int cooperation = count(Signal.BLOCK_PLACE, 90) + count(Signal.BLOCK_BREAK, 90)
                + count(Signal.BLOCK_INTERACT, 90) + count(Signal.ITEM_USE, 90)
                + count(Signal.ITEM_PICKUP, 90) + count(Signal.ENTITY_INTERACT, 90);

        double warmth = trust * 0.012D + playfulAffinity * 0.018D;
        double crouchIntent = signalStrength(Signal.CROUCH_TOGGLE, 55);
        double jumpIntent = signalStrength(Signal.JUMP, 65);
        double giftIntent = signalStrength(Signal.ITEM_GIFT, 100);
        double teamwork = cooperationAffinity * 0.018D;
        EnumMap<Response, Double> utility = new EnumMap<>(Response.class);

        // Utility scoring общий для всех сигналов: новые действия добавляются как признаки,
        // а не как отдельный жёсткий сценарий «событие X -> команда Y».
        utility.put(Response.NOD, 0.55D + warmth + looks * 0.18D);
        utility.put(Response.WAVE, 0.15D + warmth + looks * 0.30D + friendlyTouches * 0.10D);
        utility.put(Response.HAPPY, 0.25D + warmth + gifts * 0.22D + friendlyTouches * 0.18D);
        utility.put(Response.CURIOUS, 0.20D + teamwork + cooperation * 0.12D);
        utility.put(Response.LISTEN, 0.35D + teamwork + count(Signal.MENU_OPEN, 70) * 0.08D);
        utility.put(Response.MIRROR_CROUCH, crouches >= 2 ? 0.65D + crouchIntent * 0.55D + warmth : 0.0D);
        utility.put(Response.PLAYFUL_HOP, jumps >= 2 ? 0.55D + jumpIntent * 0.48D + warmth : 0.0D);
        utility.put(Response.GIFT_BACK, gifts > 0 && giftCooldown == 0
                ? 0.4D + giftIntent * 0.30D + teamwork : 0.0D);

        // Внутренняя оценка состояния владельца меняет приоритеты реакций.
        switch (ownerState) {
            case PLAYFUL -> {
                utility.merge(Response.MIRROR_CROUCH, 0.45D, Double::sum);
                utility.merge(Response.PLAYFUL_HOP, 0.35D, Double::sum);
            }
            case WORKING -> {
                utility.merge(Response.CURIOUS, 0.42D, Double::sum);
                utility.merge(Response.LISTEN, 0.28D, Double::sum);
                utility.merge(Response.MIRROR_CROUCH, -0.4D, Double::sum);
                utility.merge(Response.PLAYFUL_HOP, -0.4D, Double::sum);
            }
            case TRAVELLING -> {
                utility.merge(Response.NOD, 0.28D, Double::sum);
                utility.merge(Response.WAVE, 0.12D, Double::sum);
                utility.merge(Response.MIRROR_CROUCH, -0.5D, Double::sum);
                utility.merge(Response.PLAYFUL_HOP, -0.35D, Double::sum);
            }
            case RESTING -> utility.merge(Response.HAPPY, 0.18D, Double::sum);
            case EXPLORING -> utility.merge(Response.CURIOUS, 0.18D, Double::sum);
            case BUSY, DISTRESSED -> utility.merge(Response.LISTEN, 0.5D, Double::sum);
        }

        // Сигнал задаёт тематическое направление, но не единственный возможный ответ.
        double signalBoost = switch (signal) {
            case CROUCH_TOGGLE -> 0.65D;
            case JUMP -> 0.55D;
            case EYE_CONTACT, ENTITY_INTERACT, ORSTED_PATTED -> 0.6D;
            case ITEM_GIFT -> 0.85D;
            case OWNER_APPROACH -> 0.45D;
            case OWNER_DEPARTURE -> 0.15D;
            case BLOCK_PLACE, BLOCK_BREAK, BLOCK_INTERACT, ITEM_USE, ITEM_PICKUP -> 0.55D;
            case FOOD_FINISHED, OWNER_HEALED -> 0.5D;
            default -> 0.0D;
        };

        if (signal == Signal.CROUCH_TOGGLE) utility.merge(Response.MIRROR_CROUCH, signalBoost, Double::sum);
        if (signal == Signal.JUMP) utility.merge(Response.PLAYFUL_HOP, signalBoost, Double::sum);
        if (signal == Signal.ITEM_GIFT) utility.merge(Response.GIFT_BACK, signalBoost, Double::sum);
        if (signal == Signal.EYE_CONTACT || signal == Signal.ENTITY_INTERACT
                || signal == Signal.ORSTED_PATTED || signal == Signal.OWNER_APPROACH) {
            utility.merge(Response.WAVE, signalBoost, Double::sum);
            utility.merge(Response.NOD, signalBoost * 0.7D, Double::sum);
        }
        if (signal == Signal.OWNER_DEPARTURE) utility.merge(Response.LISTEN, signalBoost, Double::sum);
        if (signal == Signal.BLOCK_PLACE || signal == Signal.BLOCK_BREAK
                || signal == Signal.BLOCK_INTERACT || signal == Signal.ITEM_USE
                || signal == Signal.ITEM_PICKUP) {
            utility.merge(Response.CURIOUS, signalBoost, Double::sum);
        }
        if (signal == Signal.FOOD_FINISHED || signal == Signal.OWNER_HEALED) {
            utility.merge(Response.HAPPY, signalBoost, Double::sum);
        }

        // Низкая сытость, опасность, GUI, скалк и рабочая задача запрещают шумные/игривые жесты.
        if (OrstedContext.isOwnerInCriticalCondition(owner) || owner.hurtTime > 0
                || OrstedContext.shouldStayQuiet(orsted.level(), orsted.blockPosition())) {
            utility.put(Response.MIRROR_CROUCH, 0.0D);
            utility.put(Response.PLAYFUL_HOP, 0.0D);
            utility.put(Response.WAVE, 0.0D);
            utility.put(Response.GIFT_BACK, 0.0D);
            utility.merge(Response.LISTEN, 0.8D, Double::sum);
        }

        Response best = Response.NOD;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (Map.Entry<Response, Double> entry : utility.entrySet()) {
            double score = entry.getValue() + orsted.getRandom().nextDouble() * 0.12D;
            if (score > bestScore) {
                bestScore = score;
                best = entry.getKey();
            }
        }

        // Если владелец просто прошёл мимо, не превращаем каждый тик в навязчивое представление.
        if (bestScore < 0.72D) return Response.WAIT;
        return best;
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
        for (int slot = 0; slot < storage.getSlots(); slot++) {
            ItemStack stack = storage.getStackInSlot(slot);
            if (stack.isEmpty() || stack.getCount() <= 2) continue;
            if (!(stack.is(Items.BREAD) || stack.is(Items.TORCH) || stack.is(Items.STICK))) continue;
            ItemStack gift = storage.extractItem(slot, 1, false);
            if (!gift.isEmpty()) {
                // Маленький подарок появляется предметом рядом с владельцем, не меняя его GUI.
                owner.drop(gift, false);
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
        if (resentmentTicks > 0) return false;
        if (orsted.getMode() == OrstedMode.PASSIVE || orsted.isPerformingAutonomousTask()) return false;
        if (owner.containerMenu != owner.inventoryMenu || owner.isUsingItem()
                || owner.isSleeping() || owner.isPassenger() || owner.isFallFlying()
                || owner.isBlocking() || owner.hurtTime > 0) return false;
        if (OrstedContext.isOwnerInCriticalCondition(owner)) return false;
        double distanceSqr = orsted.distanceToSqr(owner);
        if (distanceSqr > 144.0D) return false;
        // Не пытается общаться жестами, когда владелец быстро уходит и ему нужно догонять.
        if ((owner.isSprinting() || owner.getDeltaMovement().horizontalDistanceSqr() > 0.035D)
                && distanceSqr > 9.0D) return false;
        return !OrstedContext.shouldStayQuiet(orsted.level(), orsted.blockPosition())
                && quietTicks <= 0;
    }

    private OwnerState inferOwnerState(Player owner, boolean menuOpen) {
        if (OrstedContext.isOwnerInCriticalCondition(owner) || owner.hurtTime > 0) {
            return OwnerState.DISTRESSED;
        }
        if (menuOpen || owner.isUsingItem() || owner.isSleeping()
                || owner.isPassenger() || owner.isFallFlying()) {
            return OwnerState.BUSY;
        }
        if (owner.isSprinting() || owner.getDeltaMovement().horizontalDistanceSqr() > 0.045D) {
            return OwnerState.TRAVELLING;
        }
        if (count(Signal.BLOCK_PLACE, 70) + count(Signal.BLOCK_BREAK, 70)
                + count(Signal.BLOCK_INTERACT, 70) >= 3) {
            return OwnerState.WORKING;
        }
        if (count(Signal.CROUCH_TOGGLE, 55) >= 2 || count(Signal.JUMP, 65) >= 2) {
            return OwnerState.PLAYFUL;
        }
        if (owner.getDeltaMovement().horizontalDistanceSqr() < 0.0008D) {
            return OwnerState.RESTING;
        }
        return OwnerState.EXPLORING;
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

    /** Сумма сигналов с учётом силы события и затухания старых наблюдений. */
    private double signalStrength(Signal signal, int window) {
        double result = 0.0D;
        long now = orsted.tickCount;
        for (Memory memory : recent) {
            long age = now - memory.tick();
            if (memory.signal() == signal && age >= 0 && age <= window) {
                double decay = 1.0D - (double) age / Math.max(1.0D, window);
                result += memory.strength() * decay;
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
        tag.putInt("ResentmentTicks", resentmentTicks);
        return tag;
    }

    public void load(CompoundTag tag) {
        trust = clamp(tag.getInt("Trust"), 0, 100);
        playfulAffinity = clamp(tag.getInt("PlayfulAffinity"), 0, 100);
        cooperationAffinity = clamp(tag.getInt("CooperationAffinity"), 0, 100);
        giftCooldown = Math.max(0, tag.getInt("GiftCooldown"));
        resentmentTicks = Math.max(0, Math.min(20 * 60, tag.getInt("ResentmentTicks")));
        apologyProgress = 0;
    }
}
