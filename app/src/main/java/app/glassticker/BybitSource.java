package app.glassticker;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;

/**
 * 바이비트 USDT 무기한 선물(linear) 시세. 공개 시세 API(v5)라 키가 필요 없다.
 * 종목 목록에서 심볼을 "bybit:SOXSUSDT" 처럼 적으면 이 소스를 쓴다.
 *
 * 등락률은 전일 종가 대비가 아니라 "24시간 전 가격 대비"다(무기한 선물은 24시간 거래라 종가가 없다).
 */
public final class BybitSource implements QuoteSource {

    static final String PREFIX = "bybit:";

    private static final String[] HOSTS = {"api.bybit.com", "api.bytick.com"};

    @Override
    public Quote fetch(Instrument inst) throws IOException {
        String symbol = URLEncoder.encode(
                inst.symbol.substring(PREFIX.length()).trim().toUpperCase(java.util.Locale.ROOT),
                "UTF-8");
        IOException last = null;
        for (String host : HOSTS) {
            try {
                String base = "https://" + host + "/v5/market/";
                String ticker = Http.get(base + "tickers?category=linear&symbol=" + symbol);
                String kline;
                try {
                    // 5분봉 288개 = 24시간. 그래프용이라 실패해도 현재가는 보여 준다.
                    kline = Http.get(base + "kline?category=linear&symbol=" + symbol
                            + "&interval=5&limit=288");
                } catch (IOException e) {
                    kline = null;
                }
                return parse(inst, ticker, kline, System.currentTimeMillis());
            } catch (IOException e) {
                last = e;
            }
        }
        throw last == null ? new IOException("no host") : last;
    }

    static Quote parse(Instrument inst, String tickerBody, String klineBody, long nowMs)
            throws IOException {
        try {
            JSONObject root = new JSONObject(tickerBody);
            if (root.optInt("retCode", -1) != 0) {
                throw new IOException("바이비트: " + root.optString("retMsg", "오류"));
            }
            JSONArray list = root.getJSONObject("result").optJSONArray("list");
            if (list == null || list.length() == 0) {
                throw new IOException("바이비트에 없는 종목: " + inst.symbol);
            }
            JSONObject t = list.getJSONObject(0);
            double m = inst.multiplier;
            double price = t.optDouble("lastPrice", Double.NaN) * m;
            if (Double.isNaN(price)) {
                throw new IOException("현재가 없음: " + inst.symbol);
            }
            double prev = t.optDouble("prevPrice24h", Double.NaN) * m;
            double high = t.optDouble("highPrice24h", Double.NaN) * m;
            double low = t.optDouble("lowPrice24h", Double.NaN) * m;
            if (Double.isNaN(high) || Double.isNaN(low)) {
                high = price;
                low = price;
            }
            return new Quote(inst, price, prev, high, low, closes(klineBody, m), nowMs / 1000L,
                    nowMs);
        } catch (JSONException e) {
            throw new IOException("응답 해석 실패: " + e.getMessage(), e);
        }
    }

    /** 캔들 목록은 최신이 먼저 온다. 시간순(오래된 것 → 최신) 종가 배열로 바꾼다. */
    private static double[] closes(String klineBody, double m) {
        if (klineBody == null) {
            return new double[0];
        }
        try {
            JSONArray list = new JSONObject(klineBody).getJSONObject("result")
                    .optJSONArray("list");
            if (list == null) {
                return new double[0];
            }
            int n = list.length();
            double[] out = new double[n];
            int k = 0;
            for (int i = n - 1; i >= 0; i--) {
                JSONArray candle = list.optJSONArray(i);
                double close = candle == null ? Double.NaN : candle.optDouble(4, Double.NaN);
                if (!Double.isNaN(close)) {
                    out[k++] = close * m;
                }
            }
            return k == n ? out : java.util.Arrays.copyOf(out, k);
        } catch (JSONException e) {
            return new double[0];
        }
    }
}
