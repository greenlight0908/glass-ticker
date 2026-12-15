package app.glassticker;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 네트워크·안경 없이 돌려 보는 자체 점검. JUnit 없이 main 으로 실행한다.
 * 시세 해석, 숫자 표기, 그래프 문자열, 안경으로 보내는 JSON 의 모양을 확인한다.
 */
public final class SelfCheck {

    private static int checks;

    public static void main(String[] args) throws Exception {
        // Yahoo 차트 응답과 같은 구조의 표본(값은 지어낸 것).
        String body = "{\"chart\":{\"result\":[{\"meta\":{\"currency\":\"KRW\",\"symbol\":\"^KS11\","
                + "\"regularMarketPrice\":2512.34,\"chartPreviousClose\":2499.34,"
                + "\"previousClose\":2499.34,\"regularMarketDayHigh\":2520.5,"
                + "\"regularMarketDayLow\":2490.11,\"regularMarketTime\":1797316200},"
                + "\"timestamp\":[1,2,3,4,5,6],\"indicators\":{\"quote\":[{\"close\":"
                + "[2495.0,2490.11,null,2505.2,2520.5,2512.34]}]}}],\"error\":null}}";

        List<Instrument> defaults = Instrument.parseAll(Instrument.DEFAULTS);
        eq(defaults.size(), 8, "새 기본 종목 수");
        eq(defaults.get(0).symbol, "NQ=F", "첫 줄은 나스닥100 선물");
        eq(defaults.get(1).symbol.startsWith(BybitSource.PREFIX), true, "둘째 줄은 바이비트");

        // 바이비트 v5 응답과 같은 구조의 표본(값은 지어낸 것). 캔들은 최신이 먼저 온다.
        String bybitTicker = "{\"retCode\":0,\"retMsg\":\"OK\",\"result\":{\"category\":\"linear\","
                + "\"list\":[{\"symbol\":\"SOXSUSDT\",\"lastPrice\":\"12.34\",\"prevPrice24h\":\"12.00\","
                + "\"price24hPcnt\":\"0.028333\",\"highPrice24h\":\"12.80\",\"lowPrice24h\":\"11.90\"}]}}";
        String bybitKline = "{\"retCode\":0,\"result\":{\"list\":[[\"3\",\"12.2\",\"12.4\",\"12.1\",\"12.34\",\"1\",\"1\"],"
                + "[\"2\",\"12.0\",\"12.3\",\"12.0\",\"12.20\",\"1\",\"1\"],"
                + "[\"1\",\"11.9\",\"12.1\",\"11.9\",\"12.00\",\"1\",\"1\"]]}}";
        Quote soxs = BybitSource.parse(defaults.get(1), bybitTicker, bybitKline, 0L);
        eq(soxs.price, 12.34, "바이비트 현재가");
        eq(BoardRenderer.pct(soxs.changePct()), "+2.83%", "바이비트 24시간 등락률");
        eq(soxs.series.length, 3, "바이비트 추이 개수");
        eq(soxs.series[0], 12.0, "추이는 오래된 것부터");
        eq(soxs.series[2], 12.34, "추이의 끝은 최신");
        eq(BybitSource.parse(defaults.get(1), bybitTicker, null, 0L).series.length, 0,
                "캔들 없이도 현재가는 나옴");
        boolean bybitThrew = false;
        try {
            BybitSource.parse(defaults.get(1), "{\"retCode\":10001,\"retMsg\":\"symbol invalid\"}",
                    null, 0L);
        } catch (java.io.IOException e) {
            bybitThrew = e.getMessage().contains("symbol invalid");
        }
        eq(bybitThrew, true, "바이비트 오류 응답 처리");

        List<Instrument> insts = Instrument.parseAll(Instrument.OLD_DEFAULTS + "\n# 주석\n\n잘못된줄\n");
        eq(insts.size(), 6, "기본 종목 수");
        eq(insts.get(3).multiplier, 100.0, "엔/원 배수");

        Quote q = YahooSource.parse(insts.get(0), body, 0L);
        eq(q.price, 2512.34, "현재가");
        eq(q.prevClose, 2499.34, "전일 종가");
        eq(q.series.length, 5, "null 을 뺀 추이 개수");
        eq(BoardRenderer.num(q.price, 2), "2,512.34", "천 단위 구분");
        eq(BoardRenderer.pct(q.changePct()), "+0.52%", "등락률");
        eq(BoardRenderer.signed(q.change(), 2), "+13.00", "등락폭");
        eq(BoardRenderer.pct(-0.314), "-0.31%", "음수 등락률");

        // 전일 종가·고저가가 빠진 응답, 배수 적용
        String bare = "{\"chart\":{\"result\":[{\"meta\":{\"regularMarketPrice\":9.251},"
                + "\"indicators\":{\"quote\":[{\"close\":[9.2,9.3,9.251]}]}}],\"error\":null}}";
        Quote jpy = YahooSource.parse(insts.get(3), bare, 0L);
        eq(BoardRenderer.num(jpy.price, 2), "925.10", "100엔당 원화");
        eq(jpy.hasChange(), false, "전일 종가 없음");
        eq(BoardRenderer.num(jpy.high, 2), "930.00", "추이에서 구한 고가");

        // 오류 응답은 예외로
        boolean threw = false;
        try {
            YahooSource.parse(insts.get(0), "{\"chart\":{\"result\":null,\"error\":"
                    + "{\"code\":\"Not Found\",\"description\":\"No data found\"}}}", 0L);
        } catch (java.io.IOException e) {
            threw = e.getMessage().contains("No data found");
        }
        eq(threw, true, "오류 응답 처리");

        eq(Sparkline.render(new double[] {1, 2, 3, 4, 5, 6, 7, 8}, 8, Sparkline.STYLE_BLOCKS),
                "▁▂▃▄▅▆▇█", "블록 그래프");
        eq(Sparkline.render(new double[] {1, 5, 9}, 3, Sparkline.STYLE_ASCII), "_-¯",
                "기호 그래프");
        eq(Sparkline.render(new double[] {3, 3, 3, 3}, 4, Sparkline.STYLE_BLOCKS).length(), 4,
                "변동 없는 추이");
        eq(Sparkline.render(new double[100], 20, Sparkline.STYLE_BLOCKS).length(), 20, "폭 줄이기");

        Config cfg = new Config(Config.MODE_BOTH, 18, "top", 24, Sparkline.STYLE_BLOCKS, 20);
        List<Quote> quotes = new ArrayList<>();
        quotes.add(q);
        quotes.add(jpy);
        List<Page> pages = BoardRenderer.pages(cfg, quotes, 0L, false);
        eq(pages.size(), 3, "시세판 1쪽 + 그래프 2쪽");
        eq(pages.get(0).left[0], "코스피", "시세판 1행 이름");
        eq(pages.get(0).right[0], "2,512.34  +0.52%", "시세판 1행 값");
        eq(pages.get(0).right[1], "925.10", "등락률 없는 행");
        eq(pages.get(1).left[1], "+13.00  +0.52%", "그래프 쪽 등락");

        String open = BoardRenderer.openJson(cfg, pages.get(0));
        eq(open.contains("\n"), false, "한 줄 JSON");
        JSONObject root = new JSONObject(open);
        eq(root.getString("type"), "LinearLayout", "최상위 레이아웃");
        JSONArray kids = root.getJSONArray("children");
        eq(kids.length(), 1 + Config.ROWS, "머리글 + 6행");
        JSONObject firstCell = kids.getJSONObject(1).getJSONArray("children").getJSONObject(0);
        eq(firstCell.getJSONObject("props").getString("id"), "l0", "칸 id");
        eq(firstCell.getJSONObject("props").getString("text"), "코스피", "칸 글자");

        eq(BoardRenderer.updateJson(pages.get(0), pages.get(0)), null, "변화 없으면 갱신 없음");
        JSONArray full = new JSONArray(BoardRenderer.updateJson(null, pages.get(0)));
        eq(full.length(), 1 + 2 * Config.ROWS, "전체 갱신 항목 수");
        JSONArray diff = new JSONArray(BoardRenderer.updateJson(pages.get(0), pages.get(1)));
        eq(diff.getJSONObject(0).getString("action"), "update", "갱신 형식");
        boolean sameHead = true;
        for (int i = 0; i < diff.length(); i++) {
            sameHead &= !"head".equals(diff.getJSONObject(i).getString("id"));
        }
        eq(sameHead, true, "안 바뀐 머리글은 보내지 않음");

        // Claude 답변 화면
        String answer = "안녕하세요. 오늘 코스피는 소폭 올랐습니다. 환율은 큰 변화가 없었고 "
                + "미국 증시는 기술주 중심으로 강세였습니다. 더 궁금한 점이 있으면 말씀해 주세요.";
        List<String> parts = BoardRenderer.chunks(answer, 30);
        StringBuilder joined = new StringBuilder();
        for (String part : parts) {
            eq(part.length() <= 30, true, "쪽 길이 제한");
            joined.append(part).append(' ');
        }
        eq(joined.toString().trim(), answer, "나눈 쪽을 이으면 원문");
        eq(BoardRenderer.chunks("", 30).size(), 1, "빈 답변도 한 쪽");
        eq(BoardRenderer.chunks("가나다라마바사아자차카타파하", 5).size(), 3, "공백 없는 글 나누기");
        Page t1 = Page.text("Claude 1/2", parts.get(0));
        Page t2 = Page.text("Claude 2/2", parts.get(1));
        JSONObject textRoot = new JSONObject(BoardRenderer.openJson(cfg, t1));
        eq(textRoot.getJSONArray("children").length(), 2, "머리글 + 본문");
        eq(textRoot.getJSONArray("children").getJSONObject(1).getJSONObject("props")
                .getString("id"), "body", "본문 id");
        JSONArray textDiff = new JSONArray(BoardRenderer.updateJson(t1, t2));
        eq(textDiff.length(), 2, "머리글과 본문만 갱신");
        eq(t1.equals(pages.get(0)), false, "화면 종류 구분");

        System.out.println("---- Claude ----\n" + t1.preview());
        System.out.println("---- 시세판 ----\n" + pages.get(0).preview());
        System.out.println("---- 그래프 ----\n" + pages.get(1).preview());
        System.out.println("---- 여는 JSON(" + open.length() + "자) ----\n" + open);
        System.out.println("\nOK: " + checks + "개 항목 통과");
    }

    private static void eq(Object actual, Object expected, String what) {
        checks++;
        boolean same = actual == null ? expected == null : actual.equals(expected);
        if (!same) {
            throw new AssertionError(what + ": 기대 " + expected + ", 실제 " + actual);
        }
    }
}
