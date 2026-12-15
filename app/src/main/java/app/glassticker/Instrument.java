package app.glassticker;

import java.util.ArrayList;
import java.util.List;

/** 시세판에 올릴 종목 한 줄. 설정 화면의 "표시명,심볼[,배수[,소수자리]]" 한 줄에 대응한다. */
public final class Instrument {

    /**
     * 기본 목록. 심볼은 Yahoo Finance 표기이고, "bybit:" 로 시작하면 바이비트 USDT 무기한 선물이다.
     * 한 화면에 6줄이 들어가므로 앞의 6개가 첫 화면에 보인다.
     */
    public static final String DEFAULTS =
            "나스닥100선물,NQ=F\n"
            + "SOXS(바이비트),bybit:SOXSUSDT\n"
            + "코스피,^KS11\n"
            + "코스닥,^KQ11\n"
            + "원/달러,KRW=X\n"
            + "엔/원(100),JPYKRW=X,100\n"
            + "나스닥,^IXIC\n"
            + "S&P500,^GSPC";

    /** 0.2 이하 버전의 기본 목록. 손대지 않고 쓰던 사람은 새 기본 목록으로 바꿔 준다. */
    static final String OLD_DEFAULTS =
            "코스피,^KS11\n"
            + "코스닥,^KQ11\n"
            + "원/달러,KRW=X\n"
            + "엔/원(100),JPYKRW=X,100\n"
            + "나스닥,^IXIC\n"
            + "S&P500,^GSPC";

    public final String label;
    public final String symbol;
    /** 표시 전 곱할 값. 예: 100엔당 원화는 JPYKRW=X 에 100을 곱한다. */
    public final double multiplier;
    public final int decimals;

    public Instrument(String label, String symbol, double multiplier, int decimals) {
        this.label = label;
        this.symbol = symbol;
        this.multiplier = multiplier;
        this.decimals = decimals;
    }

    public String key() {
        return symbol + "|" + label;
    }

    public static List<Instrument> parseAll(String text) {
        List<Instrument> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] p = line.split(",");
            if (p.length < 2) {
                continue;
            }
            String label = p[0].trim();
            String symbol = p[1].trim();
            if (label.isEmpty() || symbol.isEmpty()) {
                continue;
            }
            double mult = 1.0;
            int dec = 2;
            if (p.length >= 3) {
                try {
                    double v = Double.parseDouble(p[2].trim());
                    if (v > 0 && !Double.isInfinite(v)) {
                        mult = v;
                    }
                } catch (NumberFormatException ignored) {
                    // 잘못 적힌 배수는 1로 둔다
                }
            }
            if (p.length >= 4) {
                try {
                    dec = Math.max(0, Math.min(6, Integer.parseInt(p[3].trim())));
                } catch (NumberFormatException ignored) {
                    // 잘못 적힌 소수자리는 2로 둔다
                }
            }
            out.add(new Instrument(label, symbol, mult, dec));
        }
        return out;
    }
}
