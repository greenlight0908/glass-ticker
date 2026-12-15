package app.glassticker;

/**
 * 숫자 추이를 글자 한 줄짜리 그래프로 바꾼다.
 * 안경으로 이미지를 보내는 채널이 불안정하다는 현장 보고가 있어, 텍스트만으로 그린다.
 */
public final class Sparkline {

    public static final int STYLE_BLOCKS = 0;
    public static final int STYLE_ASCII = 1;
    public static final int STYLE_OFF = 2;

    private static final String BLOCKS = "▁▂▃▄▅▆▇█";
    /** 블록 문자가 안경 글꼴에 없어 네모로 깨질 때 쓰는 대체 문자(3단계). */
    private static final String ASCII = "_-¯";

    private Sparkline() {
    }

    public static String render(double[] series, int width, int style) {
        if (style == STYLE_OFF || series == null || series.length < 2 || width < 2) {
            return "";
        }
        String levels = style == STYLE_ASCII ? ASCII : BLOCKS;
        double[] pts = resample(series, Math.min(width, series.length));
        double min = pts[0];
        double max = pts[0];
        for (double v : pts) {
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        StringBuilder sb = new StringBuilder(pts.length);
        double span = max - min;
        int top = levels.length() - 1;
        for (double v : pts) {
            int idx = span <= 0 ? top / 2 : (int) Math.round((v - min) / span * top);
            sb.append(levels.charAt(Math.max(0, Math.min(top, idx))));
        }
        return sb.toString();
    }

    /** 구간 평균으로 n개 점으로 줄인다. 마지막 점은 항상 최신 값이 되게 한다. */
    static double[] resample(double[] src, int n) {
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            int from = (int) ((long) i * src.length / n);
            int to = (int) ((long) (i + 1) * src.length / n);
            if (to <= from) {
                to = from + 1;
            }
            double sum = 0;
            for (int j = from; j < to; j++) {
                sum += src[j];
            }
            out[i] = sum / (to - from);
        }
        out[n - 1] = src[src.length - 1];
        return out;
    }
}
