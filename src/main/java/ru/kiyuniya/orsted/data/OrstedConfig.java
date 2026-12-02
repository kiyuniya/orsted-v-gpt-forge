package ru.kiyuniya.orsted.data;

import net.minecraftforge.common.ForgeConfigSpec;

/** Общие настройки выживания Орстеда. Файл создаётся Forge в папке config. */
public final class OrstedConfig {
    private static final ForgeConfigSpec.Builder BUILDER = new ForgeConfigSpec.Builder();
    public static final ForgeConfigSpec SPEC;

    public static final ForgeConfigSpec.BooleanValue ENABLE_HUNGER;
    public static final ForgeConfigSpec.BooleanValue ENABLE_RESPAWN;
    public static final ForgeConfigSpec.BooleanValue ALLOW_CHEST_FOOD_SEARCH;
    public static final ForgeConfigSpec.BooleanValue ALLOW_AUTONOMOUS_CONTAINER_ACCESS;
    public static final ForgeConfigSpec.BooleanValue ENABLE_COMBAT;
    public static final ForgeConfigSpec.BooleanValue ENABLE_PLAYER_COMBAT;
    public static final ForgeConfigSpec.BooleanValue ALLOW_HUNTING_ANIMALS;
    public static final ForgeConfigSpec.BooleanValue SELF_DIRECTED_WITHOUT_OWNER;
    public static final ForgeConfigSpec.BooleanValue ENABLE_AUTONOMOUS_HOME;
    public static final ForgeConfigSpec.BooleanValue ENABLE_AUTONOMOUS_FISHING;
    public static final ForgeConfigSpec.IntValue FREE_WILL_AFTER_SECONDS;
    public static final ForgeConfigSpec.IntValue FREE_WILL_RADIUS;
    public static final ForgeConfigSpec.IntValue FOOD_DRAIN_INTERVAL;
    public static final ForgeConfigSpec.IntValue REGENERATION_INTERVAL;
    public static final ForgeConfigSpec.IntValue REGENERATION_FOOD_THRESHOLD;
    public static final ForgeConfigSpec.IntValue STARVATION_INTERVAL;
    public static final ForgeConfigSpec.IntValue AFK_SECONDS;
    public static final ForgeConfigSpec.IntValue BED_SCAN_INTERVAL;
    public static final ForgeConfigSpec.IntValue RESPAWN_PROTECTION_TICKS;

    static {
        BUILDER.push("survival");
        ENABLE_HUNGER = BUILDER.comment("Включает голод, насыщение и естественную регенерацию Орстеда.")
                .define("enableHunger", true);
        ENABLE_RESPAWN = BUILDER.comment("Возвращать Орстеда после смертельного урона.")
                .define("enableRespawn", true);
        ALLOW_CHEST_FOOD_SEARCH = BUILDER.comment("Разрешить старой системе искать еду в сундуках. По умолчанию выключено.")
                .define("allowChestFoodSearch", false);
        ALLOW_AUTONOMOUS_CONTAINER_ACCESS = BUILDER.comment("Разрешить активному Орстеду читать стандартные контейнеры и безопасно забирать полезные материалы. Контейнеры в распознанных постройках пропускаются.")
                .define("allowAutonomousContainerAccess", true);
        FOOD_DRAIN_INTERVAL = BUILDER.comment("Интервал в тиках между расходом еды во время движения.")
                .defineInRange("foodDrainInterval", 100, 20, 2400);
        REGENERATION_INTERVAL = BUILDER.comment("Интервал в тиках между восстановлением 1 HP.")
                .defineInRange("regenerationInterval", 80, 20, 2400);
        REGENERATION_FOOD_THRESHOLD = BUILDER.comment("Минимальная сытость для естественной регенерации (0–20).")
                .defineInRange("regenerationFoodThreshold", 18, 1, 20);
        STARVATION_INTERVAL = BUILDER.comment("Интервал в тиках между потерей HP при полном истощении.")
                .defineInRange("starvationInterval", 160, 20, 2400);
        AFK_SECONDS = BUILDER.comment("Через сколько секунд неподвижности владельца Орстед садится рядом.")
                .defineInRange("afkSeconds", 7, 3, 60);
        BED_SCAN_INTERVAL = BUILDER.comment("Как часто искать ближайшую кровать, в тиках.")
                .defineInRange("bedScanInterval", 1200, 200, 12000);
        RESPAWN_PROTECTION_TICKS = BUILDER.comment("Длительность защиты после возвращения, в тиках.")
                .defineInRange("respawnProtectionTicks", 60, 0, 600);
        BUILDER.pop();

        BUILDER.push("autonomy");
        ENABLE_COMBAT = BUILDER.comment("Орстед сражается с враждебными мобами.")
                .define("enableCombat", true);
        ENABLE_PLAYER_COMBAT = BUILDER.comment("Разрешить Орстеду атаковать игроков в PvP при защите владельца/себя и при ответе «да» на вопрос о Хитогами.")
                .define("enablePlayerCombat", true);
        ALLOW_HUNTING_ANIMALS = BUILDER.comment("Голодный Орстед без еды может охотиться на коров, свиней, овец, кур и кроликов (мимо огороженных построек игроков).")
                .define("allowHuntingAnimals", true);
        SELF_DIRECTED_WITHOUT_OWNER = BUILDER.comment("Если владелец не в сети, в другом измерении или мёртв, Орстед живёт своей жизнью: работает, ест, ночью идёт спать.")
                .define("selfDirectedWithoutOwner", true);
        ENABLE_AUTONOMOUS_HOME = BUILDER.comment("Разрешить активному Орстеду собирать материалы и строить собственный дом с кроватью, сундуком и верстаком.")
                .define("enableAutonomousHome", true);
        ENABLE_AUTONOMOUS_FISHING = BUILDER.comment("Разрешить активному Орстеду рыбачить удочкой и складывать улов в личный инвентарь.")
                .define("enableAutonomousFishing", true);
        FREE_WILL_AFTER_SECONDS = BUILDER.comment("Через сколько секунд бездействия владельца Орстед может уйти по своим делам.")
                .defineInRange("freeWillAfterSeconds", 45, 10, 600);
        FREE_WILL_RADIUS = BUILDER.comment("Максимальное удаление от владельца для самостоятельных дел, в блоках.")
                .defineInRange("freeWillRadius", 40, 10, 128);
        BUILDER.pop();
        SPEC = BUILDER.build();
    }

    private OrstedConfig() {
    }
}
