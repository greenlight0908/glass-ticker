package app.glassticker;

/** 화면 구성에 영향을 주는 설정 묶음(불변). 바뀌면 안경 화면을 새로 연다. */
public final class Config {
    public static final int MODE_BOARD = 0;
    public static final int MODE_GRAPH = 1;
    public static final int MODE_BOTH = 2;

    /** 한 화면의 줄 수. 레이아웃의 TextView id(l0..l5, r0..r5)와 맞물려 있다. */
    public static final int ROWS = 6;

    public final int mode;
    public final int textSizeSp;
    /** top / center / bottom */
    public final String vAlign;
    public final int padDp;
    public final int sparkStyle;
    public final int sparkWidth;

    public Config(int mode, int textSizeSp, String vAlign, int padDp, int sparkStyle,
            int sparkWidth) {
        this.mode = mode;
        this.textSizeSp = textSizeSp;
        this.vAlign = vAlign;
        this.padDp = padDp;
        this.sparkStyle = sparkStyle;
        this.sparkWidth = sparkWidth;
    }

    public boolean sameLayout(Config o) {
        return o != null && textSizeSp == o.textSizeSp && padDp == o.padDp
                && vAlign.equals(o.vAlign);
    }
}
