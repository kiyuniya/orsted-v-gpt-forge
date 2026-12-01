package ru.kiyuniya.orsted.entity;

/** Основные режимы поведения компаньона. */
public enum OrstedMode {
    FOLLOW(0, "Следует за вами"),
    AUTONOMOUS(1, "Занимается своими делами"),
    STAY(2, "Остаётся на месте");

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

    public static OrstedMode byId(int id) {
        for (OrstedMode mode : values()) {
            if (mode.id == id) return mode;
        }
        return FOLLOW;
    }

    public OrstedMode toggleFollowAutonomous() {
        return this == AUTONOMOUS ? FOLLOW : AUTONOMOUS;
    }
}
