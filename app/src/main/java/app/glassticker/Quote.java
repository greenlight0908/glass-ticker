package app.glassticker;

/** 한 종목의 현재 시세와 당일 추이. 값에는 이미 Instrument.multiplier 가 곱해져 있다. */
public final class Quote {
    public final Instrument inst;
    public final double price;
    /** 전일 종가. 알 수 없으면 NaN. */
    public final double prevClose;
    public final double high;
    public final double low;
    /** 당일(최근 거래일) 5분 간격 종가. 비어 있을 수 있다. */
    public final double[] series;
    /** 거래소 기준 마지막 체결 시각(유닉스 초). 모르면 0. */
    public final long marketTimeSec;
    public final long fetchedAtMs;

    public Quote(Instrument inst, double price, double prevClose, double high, double low,
            double[] series, long marketTimeSec, long fetchedAtMs) {
        this.inst = inst;
        this.price = price;
        this.prevClose = prevClose;
        this.high = high;
        this.low = low;
        this.series = series;
        this.marketTimeSec = marketTimeSec;
        this.fetchedAtMs = fetchedAtMs;
    }

    public boolean hasChange() {
        return !Double.isNaN(prevClose) && prevClose != 0.0;
    }

    public double change() {
        return price - prevClose;
    }

    public double changePct() {
        return (price - prevClose) / prevClose * 100.0;
    }
}
