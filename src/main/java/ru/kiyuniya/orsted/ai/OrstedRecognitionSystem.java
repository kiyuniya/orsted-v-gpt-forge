package ru.kiyuniya.orsted.ai;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.Tag;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedReaction;

import java.util.Comparator;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Запоминает встреченных игроков и задаёт один короткий вопрос при первой встрече.
 * Ответ «да» запускает специальную PvP-реакцию на игрока, о котором был задан вопрос.
 * Ответ «нет» сохраняет нейтральное отношение.
 */
public final class OrstedRecognitionSystem {
    private static final double VIEW_RANGE = 10.0D;
    private static final int QUESTION_TIMEOUT = 20 * 30;
    private static final int QUESTION_COOLDOWN = 20 * 12;

    private final OrstedEntity orsted;
    private final Set<UUID> knownPlayers = new HashSet<>();
    private final Set<UUID> friendlyPlayers = new HashSet<>();

    private UUID pendingTarget;
    private UUID pendingResponder;
    private int pendingTicks;
    private int scanCooldown;
    private int questionCooldown;

    public OrstedRecognitionSystem(OrstedEntity orsted) {
        this.orsted = orsted;
    }

    /** Вызывается каждый серверный тик; проверка игроков ограничена радиусом 10 блоков. */
    public void tick() {
        if (orsted.level().isClientSide || !(orsted.level() instanceof ServerLevel level)) return;

        if (pendingTicks > 0) {
            pendingTicks--;
            if (pendingTicks == 0) {
                // Если ответа не было, не зацикливаем вопрос: считаем встречу нейтральной.
                rememberNeutral(pendingTarget);
                clearPending();
                questionCooldown = QUESTION_COOLDOWN;
            }
        }

        if (scanCooldown > 0) scanCooldown--;
        if (questionCooldown > 0) questionCooldown--;
        if (scanCooldown > 0 || questionCooldown > 0 || pendingTarget != null) return;
        scanCooldown = 10;

        AABB search = orsted.getBoundingBox().inflate(VIEW_RANGE, 4.0D, VIEW_RANGE);
        Player target = level.getEntitiesOfClass(Player.class, search,
                        player -> player.isAlive() && !player.isSpectator()
                                && player != orsted.getOwner()
                                && orsted.distanceToSqr(player) <= VIEW_RANGE * VIEW_RANGE
                                && orsted.hasLineOfSight(player)
                                && !knownPlayers.contains(player.getUUID()))
                .stream()
                .min(Comparator.comparingDouble(orsted::distanceToSqr))
                .orElse(null);
        if (target == null) return;

        Player owner = orsted.getOwner() instanceof Player player
                && player.isAlive() && player.level() == level ? player : null;
        Player responder = owner != null && owner != target ? owner : target;

        pendingTarget = target.getUUID();
        pendingResponder = responder.getUUID();
        pendingTicks = QUESTION_TIMEOUT;

        orsted.getLookControl().setLookAt(target, 18.0F, 12.0F);
        orsted.setReactionFromAwareness(OrstedReaction.POINTING, 50);
        level.getServer().getPlayerList().broadcastSystemMessage(
                Component.literal("Орстед: Вам знакомо имя Хитогами? Ответьте «да» или «нет»."),
                false);
    }

    /**
     * Принимает только короткий ответ от игрока, которому был адресован вопрос.
     * @return true, если сообщение было распознано как ответ и обработано
     */
    public boolean onChatAnswer(Player responder, String rawText) {
        if (responder == null || rawText == null || pendingTarget == null
                || pendingResponder == null || !pendingResponder.equals(responder.getUUID())) {
            return false;
        }

        String answer = rawText.toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        Boolean recognized = parseAnswer(answer);
        if (recognized == null) return false;

        UUID targetId = pendingTarget;
        Player target = orsted.level() instanceof ServerLevel level
                ? level.getPlayerByUUID(targetId) : null;

        knownPlayers.add(targetId);
        if (recognized) {
            friendlyPlayers.remove(targetId);
            orsted.setReactionFromAwareness(OrstedReaction.ALERT, 42);
            responder.displayClientMessage(Component.literal(
                    "Орстед резко реагирует на ответ «да»!"), false);
            if (target != null) {
                orsted.getCombat().executeRecognitionKill(target);
            }
        } else {
            friendlyPlayers.remove(targetId);
            orsted.setReactionFromAwareness(OrstedReaction.CURIOUS, 36);
            responder.displayClientMessage(Component.literal(
                    "Орстед запомнил незнакомца и пока относится к нему нейтрально."), false);
        }

        if (target != null) {
            orsted.getLookControl().setLookAt(target, 18.0F, 12.0F);
        }
        clearPending();
        questionCooldown = QUESTION_COOLDOWN;
        return true;
    }

    public boolean isKnown(Player player) {
        return player != null && knownPlayers.contains(player.getUUID());
    }

    public boolean isFriendly(Player player) {
        return player != null && friendlyPlayers.contains(player.getUUID());
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        ListTag known = new ListTag();
        for (UUID uuid : knownPlayers) known.add(StringTag.valueOf(uuid.toString()));
        ListTag friendly = new ListTag();
        for (UUID uuid : friendlyPlayers) friendly.add(StringTag.valueOf(uuid.toString()));
        tag.put("KnownPlayers", known);
        tag.put("FriendlyPlayers", friendly);
        return tag;
    }

    public void load(CompoundTag tag) {
        knownPlayers.clear();
        friendlyPlayers.clear();
        readUuidList(tag.getList("KnownPlayers", Tag.TAG_STRING), knownPlayers);
        readUuidList(tag.getList("FriendlyPlayers", Tag.TAG_STRING), friendlyPlayers);
        // Дружелюбные UUID всегда должны входить и в список уже знакомых.
        knownPlayers.addAll(friendlyPlayers);
        clearPending();
    }

    private void readUuidList(ListTag list, Set<UUID> destination) {
        for (int i = 0; i < list.size(); i++) {
            try {
                destination.add(UUID.fromString(list.getString(i)));
            } catch (IllegalArgumentException ignored) {
                // Повреждённая отдельная запись не должна ломать загрузку всей сущности.
            }
        }
    }

    private void rememberNeutral(UUID uuid) {
        if (uuid != null) {
            knownPlayers.add(uuid);
            friendlyPlayers.remove(uuid);
        }
    }

    private void clearPending() {
        pendingTarget = null;
        pendingResponder = null;
        pendingTicks = 0;
    }

    private static Boolean parseAnswer(String answer) {
        return switch (answer) {
            case "да", "ага", "конечно", "знаю", "да знаю", "конечно знаю",
                    "знакомо", "я знаю", "помню", "ещё бы" -> Boolean.TRUE;
            case "нет", "неа", "не знаю", "не знакомо", "не знаком",
                    "не знакома", "не помню", "понятия не имею" -> Boolean.FALSE;
            default -> null;
        };
    }
}
