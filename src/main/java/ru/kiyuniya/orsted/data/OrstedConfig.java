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
        ALLOW_AUTONOMOUS_CONTAINER_ACCESS = BUILDER.comment("Разрешить автономному Орстеду брать только полезные предметы из незащищённых сундуков, бочек и готовые результаты печей. По умолчанию выключено, чтобы не трогать частные запасы.")
                .define("allowAutonomousContainerAccess", false);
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
        SPEC = BUILDER.build();
    }

    private OrstedConfig() {
    }
}
