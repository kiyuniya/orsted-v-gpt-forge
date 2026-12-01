package ru.kiyuniya.orsted.entity;

/**
 * Режим поведения компаньона.
 * ACTIVE совмещает сопровождение и автономные мирные задачи.
 * PASSIVE следует за владельцем, замечает опасности и не начинает добычу/сбор.
 */
public enum OrstedMode {
    ACTIVE(0, "Активный"),
    PASSIVE(2, "Пассивный");

    private final int id;
    private final String displayName;

    OrstedMode(int id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    public int getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    /**
     * Совместимость со старыми сохранениями:
     * 0 = FOLLOW и 1 = AUTONOMOUS теперь оба становятся ACTIVE,
     * 2 = STAY переводится в PASSIVE.
     */
    public static OrstedMode byId(int id) {
        return id == 2 ? PASSIVE : ACTIVE;
    }

    public OrstedMode toggleFollowAutonomous() {
        return this == ACTIVE ? PASSIVE : ACTIVE;
    }

    public boolean isActive() {
        return this == ACTIVE;
    }
}
