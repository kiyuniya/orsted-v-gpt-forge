package ru.kiyuniya.orsted.entity;

/** Состояния мимики и жестов. Числовой id синхронизируется клиенту для анимации модели игрока. */
public enum OrstedReaction {
    IDLE(0, 0),
    CURIOUS(1, 2),
    GREETING(2, 3),
    NOD(3, 2),
    STARTLED(4, 4),
    ALERT(5, 5),
    WORRIED(6, 4),
    SAD(7, 2),
    RELIEVED(8, 1),
    INTERESTED(9, 2),
    THINKING(10, 2),
    CONCERNED(11, 3),
    HAPPY(12, 1),
    HEAD_SHAKE(13, 2),
    LISTENING(14, 2),
    SLEEPY(15, 1),
    CONFUSED(16, 2),
    SHIVER(17, 2),
    STRETCH(18, 1),
    AMAZED(19, 2),
    POINTING(20, 2);

    private final int id;
    private final int priority;

    OrstedReaction(int id, int priority) {
        this.id = id;
        this.priority = priority;
    }

    public int getId() {
        return id;
    }

    public int getPriority() {
        return priority;
    }

    public static OrstedReaction byId(int id) {
        for (OrstedReaction reaction : values()) {
            if (reaction.id == id) return reaction;
        }
        return IDLE;
    }
}
