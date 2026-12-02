package ru.kiyuniya.orsted.ai;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Chicken;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.animal.Rabbit;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.EnderMan;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ToolActions;
import ru.kiyuniya.orsted.data.OrstedConfig;
import ru.kiyuniya.orsted.data.OrstedWorldMemory;
import ru.kiyuniya.orsted.entity.OrstedEntity;
import ru.kiyuniya.orsted.entity.OrstedReaction;

import java.util.Comparator;
import java.util.List;

/**
 * Бой, охота и добыча еды Орстеда. Работает только на сервере.
 *
 * Принципы:
 * - сражается только с враждебными мобами (интерфейс {@link Enemy}); игроков, питомцев, жителей и големов не трогает;
 * - слишком сильных (босс-уровень) и опасных особым образом (крипер, странник Края, хранитель) избегает;
 * - при низком здоровье отступает и не возвращается в бой, пока не восстановится;
 * - голодный и без еды охотится на обычных животных, не трогая скот рядом с постройками игроков;
 * - после охоты подбирает и съедает выпавшую еду.
 */
public final class OrstedCombatSystem {
    /** Дальность обзора при поиске врагов. */
    private static final double SIGHT_RANGE = 14.0D;
    /** Квадрат дистанции удара (чуть меньше 3 блоков, как у игрока). */
    private static final double MELEE_REACH_SQR = 7.5D;
    private static final float RETREAT_HEALTH = 10.0F;
    private static final float RECOVER_HEALTH = 20.0F;
    /** Выше этого запаса здоровья моб считается слишком сильным для самостоятельного боя. */
    private static final float MAX_TARGET_HEALTH = 60.0F;
    private static final int MAX_FIGHT_TICKS = 20 * 30;

    private final OrstedEntity orsted;
    private final OrstedRangedSystem ranged;
    private int weaponSwitchCooldown;
    private boolean stealthCache;
    private LivingEntity target;
    private boolean huntingFood;
    private boolean retreating;
    private int attackCooldown;
    private int retargetCooldown;
    private int strafeTicks;
    private float strafeSide = 1.0F;
    private int fightTicks;
    private int repathTicks;
    private int fleeTicks;
    private Vec3 fleeFrom;
    private ItemEntity lootTarget;
    private int lootSearchCooldown;

    public OrstedCombatSystem(OrstedEntity orsted) {
        this.orsted = orsted;
        this.ranged = new OrstedRangedSystem(orsted);
    }

    public boolean isFighting() {
        return target != null;
    }

    /** Может ли боевая система сама разобраться с этим существом (иначе работает обычная логика отступления). */
    public boolean handles(LivingEntity entity) {
        return OrstedConfig.ENABLE_COMBAT.get() && isHostileTarget(entity);
    }

    /**
     * Владелец ударил враждебного моба: Орстед немедленно принимает ту же цель.
     * Игроки, питомцы, жители и нейтральные существа никогда не становятся целью.
     */
    /** Ответ на PvP: защищает владельца и самого Орстеда, а также поддерживает цель владельца. */
    public void onPlayerCombatTrigger(Player player) {
        if (orsted.level().isClientSide || !OrstedConfig.ENABLE_PLAYER_COMBAT.get()
                || player == null || player == orsted.getOwner()
                || !player.isAlive() || player.isSpectator() || player.isCreative()
                || player.level() != orsted.level()
                || orsted.distanceToSqr(player) > 24.0D * 24.0D) return;
        assign(player, false);
        retreating = false;
        retargetCooldown = 0;
        attackCooldown = 0;
    }

    /** Положительный ответ на вопрос о Хитогами запускает мгновенную игровую атаку. */
    public void executeRecognitionKill(Player player) {
        if (player == null || player.level() != orsted.level()
                || player == orsted.getOwner() || !player.isAlive()
                || player.isSpectator() || player.isCreative()
                || !OrstedConfig.ENABLE_PLAYER_COMBAT.get()) return;
        assign(player, false);
        retreating = false;
        player.hurt(orsted.damageSources().mobAttack(orsted), 100000.0F);
        release();
    }

    public void onOwnerAttacked(LivingEntity attacked) {
        if (orsted.level().isClientSide || !OrstedConfig.ENABLE_COMBAT.get()
                || attacked == null || attacked.level() != orsted.level()
                || !isHostileTarget(attacked)) return;
        if (orsted.distanceToSqr(attacked) > 24.0D * 24.0D) return;
        assign(attacked, false);
        retargetCooldown = 0;
    }

    /**
     * Один тик боевой логики.
     *
     * @param owner владелец, если он рядом (может быть null)
     * @return true, если боевая система сейчас управляет Орстедом и остальной мозг должен уступить
     */
    public boolean tick(Player owner) {
        if (orsted.level().isClientSide || !(orsted.level() instanceof ServerLevel level)) return false;
        if (!OrstedConfig.ENABLE_COMBAT.get()) {
            release();
            return false;
        }
        if (attackCooldown > 0) attackCooldown--;
        if (retargetCooldown > 0) retargetCooldown--;
        if (orsted.isSleeping() || orsted.isPassenger()) {
            release();
            return false;
        }

        float health = orsted.getHealth();
        if (health <= RETREAT_HEALTH) retreating = true;
        else if (health >= RECOVER_HEALTH) retreating = false;

        if (avoidCreeper(level, owner)) return true;

        if (target != null && !isStillValid(target)) release();

        if (retargetCooldown <= 0 && !retreating) {
            retargetCooldown = 10;
            if (target == null || huntingFood) {
                LivingEntity hostile = findHostile(level, owner);
                if (hostile != null) {
                    assign(hostile, false);
                } else if (target == null && wantsFood()) {
                    LivingEntity prey = findPrey(level);
                    if (prey != null) assign(prey, true);
                }
            }
        }

        if (target == null) {
            stopBlocking();
            return tickFoodLoot(level);
        }

        if (++fightTicks > MAX_FIGHT_TICKS) {
            // Цель недостижима или бой затянулся — отпускаем, чтобы не застрять.
            release();
            retargetCooldown = 100;
            return false;
        }

        if (retreating && !huntingFood && !(target instanceof Player)) {
            retreatFrom(owner, target.position(), true);
            if (orsted.distanceToSqr(target) > 18.0D * 18.0D) release();
            return true;
        }

        fight();
        return true;
    }

    private void assign(LivingEntity newTarget, boolean hunting) {
        target = newTarget;
        huntingFood = hunting;
        fightTicks = 0;
        orsted.equipBestMeleeWeapon();
        if (!hunting) {
            orsted.equipShieldIfAvailable();
            orsted.setReactionFromAwareness(OrstedReaction.ALERT, 24);
        }
    }

    private void release() {
        if (huntingFood && target instanceof Sheep sheep && !sheep.isAlive()
                && sheep.getColor() == DyeColor.WHITE && orsted.level() instanceof ServerLevel level) {
            // Обычная охота даёт и мясо, и шерсть: отдельные ножницы для первой кровати не обязательны.
            Block.popResource(level, sheep.blockPosition(), new ItemStack(Items.WHITE_WOOL, 1 + orsted.getRandom().nextInt(3)));
        }
        if (target != null || huntingFood) {
            orsted.getNavigation().stop();
            orsted.setPlayerLikeRunning(false);
        }
        target = null;
        huntingFood = false;
        strafeTicks = 0;
        fightTicks = 0;
        stopBlocking();
    }

    private void stopBlocking() {
        if (orsted.isUsingItem() && orsted.getUsedItemHand() == InteractionHand.OFF_HAND) {
            orsted.stopUsingItem();
        }
    }

    // ---------------------------------------------------------------- бой

    private void fight() {
        double distanceSqr = orsted.distanceToSqr(target);
        orsted.getLookControl().setLookAt(target, 40.0F, 40.0F);

        if (!huntingFood) {
            chooseWeapon(distanceSqr);
            if (ranged.isHoldingRanged() && orsted.hasAmmo() && distanceSqr >= 9.0D) {
                stopBlocking();
                fightRanged(distanceSqr);
                return;
            }
        }
        boolean inReach = distanceSqr <= MELEE_REACH_SQR && orsted.hasLineOfSight(target);

        // Щит: поднимаем, когда враг рядом и удар ещё на перезарядке; опускаем перед собственной атакой.
        if (!huntingFood) {
            ItemStack offhand = orsted.getOffhandItem();
            boolean hasShield = !offhand.isEmpty() && offhand.canPerformAction(ToolActions.SHIELD_BLOCK);
            boolean enemyClose = distanceSqr < 20.0D;
            if (hasShield && enemyClose && attackCooldown > 3 && !orsted.isUsingItem()) {
                orsted.startUsingItem(InteractionHand.OFF_HAND);
            } else if (orsted.isUsingItem() && (!enemyClose || attackCooldown <= 3)) {
                stopBlocking();
            }
        }

        if (strafeTicks > 0) {
            // Короткий шаг в сторону и назад после удара — как у живого игрока в ближнем бою.
            strafeTicks--;
            orsted.getNavigation().stop();
            orsted.setPlayerLikeRunning(false);
            orsted.getMoveControl().strafe(-0.35F, 0.45F * strafeSide);
        } else if (inReach) {
            orsted.getNavigation().stop();
            orsted.setPlayerLikeRunning(false);
        } else {
            orsted.setPlayerLikeRunning(distanceSqr > 16.0D);
            if (distanceSqr > 36.0D) orsted.tryBunnyHop();
            if (orsted.getNavigation().isDone() || repathTicks-- <= 0) {
                orsted.getNavigation().moveTo(target, 1.35D);
                repathTicks = 8;
            }
            if (orsted.horizontalCollision && orsted.onGround()) {
                orsted.getJumpControl().jump();
            }
        }

        if (inReach && attackCooldown <= 0) {
            if (orsted.isUsingItem()) orsted.stopUsingItem();
            orsted.swing(InteractionHand.MAIN_HAND);
            orsted.doHurtTarget(target);
            orsted.applyExertion(0.1F);
            attackCooldown = cooldownFor(orsted.getMainHandItem());
            if (orsted.getRandom().nextInt(3) == 0) {
                strafeTicks = 6 + orsted.getRandom().nextInt(6);
                strafeSide = orsted.getRandom().nextBoolean() ? 1.0F : -1.0F;
            }
        }
    }

    /** Дальнее оружие на дистанции от ~7 блоков, ближнее — когда враг подошёл вплотную. */
    private void chooseWeapon(double distanceSqr) {
        if (weaponSwitchCooldown > 0) {
            weaponSwitchCooldown--;
            return;
        }
        boolean holdingRanged = ranged.isHoldingRanged();
        if (!holdingRanged && distanceSqr >= 49.0D && orsted.canShootRanged()) {
            stopBlocking();
            orsted.equipRangedWeapon();
            weaponSwitchCooldown = 40;
        } else if (holdingRanged && (distanceSqr < 16.0D || !orsted.hasAmmo())) {
            if (orsted.isUsingItem()) orsted.stopUsingItem();
            orsted.equipBestMeleeWeapon();
            weaponSwitchCooldown = 40;
        }
    }

    /** Стрельба с «кайтингом»: держит дистанцию, отходит назад и шагает вбок, как игрок-лучник. */
    private void fightRanged(double distanceSqr) {
        ranged.tick(target);
        boolean sight = orsted.hasLineOfSight(target);
        if (distanceSqr < 49.0D) {
            orsted.setPlayerLikeRunning(false);
            orsted.getNavigation().stop();
            orsted.getMoveControl().strafe(-0.5F, 0.3F * strafeSide);
        } else if (distanceSqr > 18.0D * 18.0D || !sight) {
            orsted.setPlayerLikeRunning(false);
            if (orsted.getNavigation().isDone() || repathTicks-- <= 0) {
                orsted.getNavigation().moveTo(target, 1.1D);
                repathTicks = 10;
            }
        } else {
            orsted.setPlayerLikeRunning(false);
            orsted.getNavigation().stop();
            if (strafeTicks > 0) {
                strafeTicks--;
                orsted.getMoveControl().strafe(0.0F, 0.35F * strafeSide);
            } else if (orsted.getRandom().nextInt(50) == 0) {
                strafeTicks = 8 + orsted.getRandom().nextInt(8);
                strafeSide = orsted.getRandom().nextBoolean() ? 1.0F : -1.0F;
            }
        }
    }

    /**
     * Нужно ли красться: рядом есть существо, которое лучше не злить (крипер, странник Края,
     * хранитель или слишком сильный моб) и которое ещё не заметило Орстеда. Приседание, как у игрока,
     * уменьшает шанс быть замеченным.
     */
    public boolean wantsStealth() {
        if (orsted.level().isClientSide) return false;
        if (orsted.tickCount % 20 == 0) {
            stealthCache = target == null && !orsted.level().getEntitiesOfClass(Mob.class,
                    orsted.getBoundingBox().inflate(16.0D, 6.0D, 16.0D),
                    m -> m.isAlive() && m.getTarget() == null
                            && (m instanceof EnderMan || m instanceof Warden || m instanceof Creeper
                            || (m instanceof Enemy && m.getMaxHealth() > MAX_TARGET_HEALTH))).isEmpty();
        }
        return stealthCache;
    }

    private static int cooldownFor(ItemStack weapon) {
        if (weapon.getItem() instanceof AxeItem) return 20;
        if (weapon.getItem() instanceof SwordItem) return 12;
        return 10;
    }

    private boolean isStillValid(LivingEntity entity) {
        if (entity == null || !entity.isAlive() || entity.isRemoved() || entity.level() != orsted.level()) return false;
        if (orsted.distanceToSqr(entity) > 24.0D * 24.0D) return false;
        if (huntingFood) {
            return entity instanceof Animal animal && isHuntable(animal) && wantsFood();
        }
        if (entity instanceof Player player) {
            return OrstedConfig.ENABLE_PLAYER_COMBAT.get() && player != orsted.getOwner()
                    && !player.isCreative() && !player.isSpectator();
        }
        return isHostileTarget(entity);
    }

    private boolean isHostileTarget(LivingEntity entity) {
        if (!(entity instanceof Mob mob) || !(entity instanceof Enemy) || !entity.isAlive()) return false;
        if (entity instanceof Creeper || entity instanceof EnderMan || entity instanceof Ghast
                || entity instanceof Shulker) return false;
        if (entity.getMaxHealth() > MAX_TARGET_HEALTH) return false;
        // Нейтральные мобы (например, свинозомби) — только если уже разозлены.
        if (entity instanceof NeutralMob && mob.getTarget() == null) return false;
        return true;
    }

    private LivingEntity findHostile(ServerLevel level, Player owner) {
        // Сначала проверяем последнюю цель владельца — это резерв на случай,
        // если событие удара прошло до загрузки/обновления companion-сущности.
        LivingEntity ownerTarget = owner == null ? null : owner.getLastHurtMob();
        if (ownerTarget != null && isHostileTarget(ownerTarget)
                && orsted.distanceToSqr(ownerTarget) <= 24.0D * 24.0D
                && orsted.hasLineOfSight(ownerTarget)) {
            return ownerTarget;
        }
        LivingEntity lastHurtBy = orsted.getLastHurtByMob();
        if (lastHurtBy != null && isHostileTarget(lastHurtBy)
                && orsted.distanceToSqr(lastHurtBy) <= 20.0D * 20.0D) {
            return lastHurtBy;
        }
        AABB box = orsted.getBoundingBox().inflate(SIGHT_RANGE, 5.0D, SIGHT_RANGE);
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (Mob mob : level.getEntitiesOfClass(Mob.class, box, this::isHostileTarget)) {
            boolean threatensUs = mob.getTarget() == orsted || (owner != null && mob.getTarget() == owner);
            double distance = orsted.distanceToSqr(mob);
            if (!threatensUs && (distance > 10.0D * 10.0D || !orsted.hasLineOfSight(mob))) continue;
            double score = distance - (threatensUs ? 100.0D : 0.0D);
            if (score < bestScore) {
                bestScore = score;
                best = mob;
            }
        }
        return best;
    }

    // ---------------------------------------------------------------- крипер

    /** Креперы опасны взрывом: Орстед не лезет в ближний бой, а быстро отходит. */
    private boolean avoidCreeper(ServerLevel level, Player owner) {
        if (fleeTicks > 0) {
            fleeTicks--;
            if (fleeFrom != null) retreatFrom(owner, fleeFrom, false);
            return true;
        }
        if (orsted.tickCount % 5 != 0) return false;
        List<Creeper> creepers = level.getEntitiesOfClass(Creeper.class,
                orsted.getBoundingBox().inflate(6.0D),
                c -> c.isAlive() && (c.getSwellDir() > 0 || c.getTarget() != null));
        if (creepers.isEmpty()) return false;
        Creeper nearest = creepers.stream()
                .min(Comparator.<Creeper>comparingDouble(c -> orsted.distanceToSqr(c))).orElse(null);
        if (nearest == null) return false;
        release();
        fleeFrom = nearest.position();
        fleeTicks = 25;
        retreatFrom(owner, fleeFrom, false);
        return true;
    }

    private void retreatFrom(Player owner, Vec3 danger, boolean towardOwner) {
        orsted.setPlayerLikeRunning(true);
        Vec3 destination;
        if (towardOwner && owner != null && owner.isAlive() && orsted.distanceToSqr(owner) > 16.0D) {
            destination = owner.position();
        } else {
            Vec3 away = orsted.position().subtract(danger);
            away = new Vec3(away.x, 0.0D, away.z);
            if (away.lengthSqr() < 0.01D) away = new Vec3(1.0D, 0.0D, 0.0D);
            destination = orsted.position().add(away.normalize().scale(8.0D));
        }
        if (orsted.getNavigation().isDone() || repathTicks-- <= 0) {
            orsted.getNavigation().moveTo(destination.x, destination.y, destination.z, 1.5D);
            repathTicks = 15;
        }
        orsted.setReactionFromAwareness(OrstedReaction.ALERT, 20);
    }

    // ---------------------------------------------------------------- еда

    private boolean wantsFood() {
        return OrstedConfig.ENABLE_HUNGER.get() && OrstedConfig.ALLOW_HUNTING_ANIMALS.get()
                && (orsted.getFoodLevel() <= 14 || countStoredFood() < 6);
    }

    /** Считает не только сытость, но и запас сырой/готовой еды в личных слотах. */
    private int countStoredFood() {
        int count = 0;
        for (int slot = 0; slot < orsted.getInventory().getSlots(); slot++) {
            ItemStack stack = orsted.getInventory().getStackInSlot(slot);
            if (stack.isEdible()) count += stack.getCount();
        }
        return count;
    }

    private LivingEntity findPrey(ServerLevel level) {
        AABB box = orsted.getBoundingBox().inflate(20.0D, 6.0D, 20.0D);
        OrstedWorldMemory memory = OrstedWorldMemory.get(level);
        return level.getEntitiesOfClass(Animal.class, box, this::isHuntable).stream()
                // Не трогаем скот у построек игроков (загоны, фермы).
                .filter(a -> !memory.isNearPlayerPlacedBlock(a.blockPosition(), 3))
                .min(Comparator.<Animal>comparingDouble(a -> orsted.distanceToSqr(a)))
                .orElse(null);
    }

    private boolean isHuntable(Animal animal) {
        if (!animal.isAlive() || animal.isBaby() || animal instanceof OrstedEntity) return false;
        if (animal instanceof TamableAnimal tamable && tamable.isTame()) return false;
        return animal instanceof Cow || animal instanceof Pig || animal instanceof Sheep
                || animal instanceof Chicken || animal instanceof Rabbit;
    }

    /** Подбирает и съедает еду с земли — выпавшую с добычи или оставленную игроками. */
    private boolean tickFoodLoot(ServerLevel level) {
        // Подбирает мясо и рыбу в запас даже при полном голоде, но не переполняет инвентарь.
        if (!OrstedConfig.ENABLE_HUNGER.get() || countStoredFood() >= 12) {
            lootTarget = null;
            return false;
        }
        if (lootTarget != null && !lootTarget.isAlive()) lootTarget = null;
        if (lootTarget == null) {
            if (lootSearchCooldown-- > 0) return false;
            lootSearchCooldown = 20;
            AABB box = orsted.getBoundingBox().inflate(12.0D, 4.0D, 12.0D);
            lootTarget = level.getEntitiesOfClass(ItemEntity.class, box,
                            item -> item.isAlive() && item.getItem().isEdible()).stream()
                    .min(Comparator.<ItemEntity>comparingDouble(i -> orsted.distanceToSqr(i))).orElse(null);
            if (lootTarget == null) return false;
        }
        if (orsted.distanceToSqr(lootTarget) <= 2.25D) {
            if (!orsted.consumeGroundFood(lootTarget)) orsted.collectGroundItem(lootTarget);
            lootTarget = null;
            orsted.getNavigation().stop();
            return true;
        }
        orsted.setPlayerLikeRunning(false);
        if (orsted.getNavigation().isDone() || repathTicks-- <= 0) {
            orsted.getNavigation().moveTo(lootTarget, 1.1D);
            repathTicks = 10;
        }
        return true;
    }
}
