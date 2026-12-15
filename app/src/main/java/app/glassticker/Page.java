package app.glassticker;

import java.util.Arrays;

/**
 * 안경에 띄울 한 화면.
 * BOARD: 머리글 한 줄 + (왼쪽, 오른쪽) 글자 6줄.  TEXT: 머리글 한 줄 + 줄바꿈되는 본문(Claude 답변용).
 * 두 종류는 레이아웃이 달라서, 종류가 바뀌면 안경 화면을 닫았다가 새로 연다.
 */
public final class Page {
    public static final int BOARD = 0;
    public static final int TEXT = 1;

    public final int kind;
    public final String head;
    /** TEXT 화면의 본문. BOARD 에서는 빈 문자열. */
    public final String body;
    public final String[] left = new String[Config.ROWS];
    public final String[] right = new String[Config.ROWS];

    public Page(String head) {
        this(BOARD, head, "");
    }

    private Page(int kind, String head, String body) {
        this.kind = kind;
        this.head = head;
        this.body = body;
        Arrays.fill(left, "");
        Arrays.fill(right, "");
    }

    public static Page text(String head, String body) {
        return new Page(TEXT, head, body == null ? "" : body);
    }

    public Page row(int i, String l, String r) {
        left[i] = l == null ? "" : l;
        right[i] = r == null ? "" : r;
        return this;
    }

    /** 폰 화면의 미리보기용 문자열. */
    public String preview() {
        if (kind == TEXT) {
            return (head + '\n' + body).trim();
        }
        StringBuilder sb = new StringBuilder(head).append('\n');
        for (int i = 0; i < Config.ROWS; i++) {
            if (left[i].isEmpty() && right[i].isEmpty()) {
                continue;
            }
            sb.append(left[i]);
            if (!right[i].isEmpty()) {
                sb.append("   ").append(right[i]);
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Page)) {
            return false;
        }
        Page p = (Page) o;
        return kind == p.kind && head.equals(p.head) && body.equals(p.body)
                && Arrays.equals(left, p.left) && Arrays.equals(right, p.right);
    }

    @Override
    public int hashCode() {
        return (kind + body.hashCode()) * 31 * 31 * 31 + head.hashCode() * 31 * 31 + Arrays.hashCode(left) * 31 + Arrays.hashCode(right);
    }
}
