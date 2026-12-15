package app.glassticker;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Yahoo Finance 차트 엔드포인트(v8/finance/chart)에서 현재가와 당일 5분봉을 읽는다.
 *
 * 주의: 공식 공개 API가 아니다. 가입 없이 쓸 수 있지만 응답 형식이 예고 없이 바뀌거나
 * 요청이 거절(429)될 수 있고, 지수는 거래소 사정에 따라 몇 분~20분 지연될 수 있다.
 */
public final class YahooSource implements QuoteSource {

    private static final String[] HOSTS = {
            "query1.finance.yahoo.com",
            "query2.finance.yahoo.com",
    };
    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/126.0 Mobile Safari/537.36";

    @Override
    public Quote fetch(Instrument inst) throws IOException {
        IOException last = null;
        for (String host : HOSTS) {
            try {
                String url = "https://" + host + "/v8/finance/chart/"
                        + URLEncoder.encode(inst.symbol, "UTF-8")
                        + "?interval=5m&range=1d&includePrePost=false";
                return parse(inst, httpGet(url), System.currentTimeMillis());
            } catch (IOException e) {
                last = e;
            }
        }
        throw last == null ? new IOException("no host") : last;
    }

    private static String httpGet(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", USER_AGENT);
            c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
            String body = in == null ? "" : readAll(in);
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            return body;
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = s.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** 응답 JSON → Quote. 네트워크 없이 검증할 수 있도록 분리해 둔다. */
    static Quote parse(Instrument inst, String body, long nowMs) throws IOException {
        try {
            JSONObject chart = new JSONObject(body).getJSONObject("chart");
            JSONArray result = chart.optJSONArray("result");
            if (result == null || result.length() == 0) {
                JSONObject err = chart.optJSONObject("error");
                String why = err == null ? "" : err.optString("description", "");
                throw new IOException(why.isEmpty() ? "시세 없음: " + inst.symbol : why);
            }
            JSONObject r = result.getJSONObject(0);
            JSONObject meta = r.getJSONObject("meta");
            double m = inst.multiplier;

            double[] series = new double[0];
            JSONObject ind = r.optJSONObject("indicators");
            JSONArray quoteArr = ind == null ? null : ind.optJSONArray("quote");
            JSONObject q0 = quoteArr == null || quoteArr.length() == 0
                    ? null : quoteArr.optJSONObject(0);
            JSONArray closes = q0 == null ? null : q0.optJSONArray("close");
            if (closes != null) {
                double[] tmp = new double[closes.length()];
                int n = 0;
                for (int i = 0; i < closes.length(); i++) {
                    if (closes.isNull(i)) {
                        continue;
                    }
                    double v = closes.optDouble(i, Double.NaN);
                    if (!Double.isNaN(v)) {
                        tmp[n++] = v * m;
                    }
                }
                series = new double[n];
                System.arraycopy(tmp, 0, series, 0, n);
            }

            double price = meta.optDouble("regularMarketPrice", Double.NaN) * m;
            if (Double.isNaN(price) && series.length > 0) {
                price = series[series.length - 1];
            }
            if (Double.isNaN(price)) {
                throw new IOException("현재가 없음: " + inst.symbol);
            }

            double prev = meta.optDouble("previousClose", Double.NaN);
            if (Double.isNaN(prev)) {
                prev = meta.optDouble("chartPreviousClose", Double.NaN);
            }
            prev *= m;

            double high = meta.optDouble("regularMarketDayHigh", Double.NaN) * m;
            double low = meta.optDouble("regularMarketDayLow", Double.NaN) * m;
            if (Double.isNaN(high) || Double.isNaN(low)) {
                high = price;
                low = price;
                for (double v : series) {
                    high = Math.max(high, v);
                    low = Math.min(low, v);
                }
            }

            long marketTime = meta.optLong("regularMarketTime", 0L);
            return new Quote(inst, price, prev, high, low, series, marketTime, nowMs);
        } catch (JSONException e) {
            throw new IOException("응답 해석 실패: " + e.getMessage(), e);
        }
    }
}
