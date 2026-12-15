package app.glassticker;

/**
 * 안경 AI 버튼으로 시작한 Claude 대화 한 번의 상태.
 * 접근성 서비스(글자를 읽는 쪽)와 시세판 서비스(안경에 그리는 쪽)가 함께 본다.
 */
final class ClaudeSession {
    static final int IDLE = 0;
    /** 호출은 했지만 아직 폰에 Claude 화면이 보이지 않음 */
    static final int OPENING = 1;
    /** Claude 화면이 보이고, 새로 나타나는 글자를 안경으로 넘기는 중 */
    static final int ACTIVE = 2;

    static final class Snapshot {
        final int state;
        final String text;
        final long armedAt;
        final long lastChangeAt;

        Snapshot(int state, String text, long armedAt, long lastChangeAt) {
            this.state = state;
            this.text = text;
            this.armedAt = armedAt;
            this.lastChangeAt = lastChangeAt;
        }
    }

    private static int state = IDLE;
    private static String text = "";
    private static long armedAt;
    private static long lastChangeAt;
    private static Runnable listener;

    /** 화면에 보여 줄 마지막 안내(왜 끝났는지 등). */
    static volatile String note = "";

    private ClaudeSession() {
    }

    static void setListener(Runnable r) {
        synchronized (ClaudeSession.class) {
            listener = r;
        }
    }

    static Snapshot snapshot() {
        synchronized (ClaudeSession.class) {
            return new Snapshot(state, text, armedAt, lastChangeAt);
        }
    }

    static boolean idle() {
        synchronized (ClaudeSession.class) {
            return state == IDLE;
        }
    }

    static void arm(long now) {
        synchronized (ClaudeSession.class) {
            state = OPENING;
            text = "";
            armedAt = now;
            lastChangeAt = now;
        }
        note = "Claude 호출함";
        fire();
    }

    static void onWindowSeen(long now) {
        synchronized (ClaudeSession.class) {
            if (state != OPENING) {
                return;
            }
            state = ACTIVE;
            lastChangeAt = now;
        }
        note = "Claude 화면 읽는 중";
        fire();
    }

    static void onText(String t, long now) {
        synchronized (ClaudeSession.class) {
            if (state != ACTIVE || t.equals(text)) {
                return;
            }
            text = t;
            lastChangeAt = now;
        }
        fire();
    }

    static void end(String why) {
        synchronized (ClaudeSession.class) {
            if (state == IDLE) {
                return;
            }
            state = IDLE;
            text = "";
        }
        note = why;
        fire();
    }

    private static void fire() {
        Runnable r;
        synchronized (ClaudeSession.class) {
            r = listener;
        }
        if (r != null) {
            r.run();
        }
    }
}
