package app.glassticker;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 시세 → 화면(Page) → Rokid 커스텀 뷰 JSON.
 *
 * 커스텀 뷰는 안드로이드 레이아웃을 닮은 {type, props, children} 트리를 받는다
 * (LinearLayout / RelativeLayout / TextView / ImageView). 처음 한 번 전체 트리로 열고,
 * 이후에는 바뀐 글자만 [{"action":"update","id":..,"props":{"text":..}}] 로 갱신한다.
 * org.json 의 toString() 은 줄바꿈 없는 한 줄 JSON 을 만든다(들여쓰기된 JSON 은 조용히 실패한다는 보고가 있음).
 */
public final class BoardRenderer {

    private static final String GREEN = "#FF00FF00";
    private static final String BLACK = "#FF000000";

    private BoardRenderer() {
    }

    // ---------- 시세 → Page ----------

    public static List<Page> pages(Config cfg, List<Quote> quotes, long nowMs, boolean stale) {
        List<Page> out = new ArrayList<>();
        if (quotes.isEmpty()) {
            return out;
        }
        String time = new SimpleDateFormat("HH:mm", Locale.KOREA).format(new Date(nowMs));
        String head = "시세 " + time + (stale ? " (갱신 지연)" : "");

        if (cfg.mode == Config.MODE_BOARD || cfg.mode == Config.MODE_BOTH) {
            int boards = (quotes.size() + Config.ROWS - 1) / Config.ROWS;
            for (int b = 0; b < boards; b++) {
                String h = boards > 1 ? head + "  " + (b + 1) + "/" + boards : head;
                Page p = new Page(h);
                for (int i = 0; i < Config.ROWS; i++) {
                    int qi = b * Config.ROWS + i;
                    if (qi >= quotes.size()) {
                        break;
                    }
                    Quote q = quotes.get(qi);
                    String right = num(q.price, q.inst.decimals);
                    if (q.hasChange()) {
                        right += "  " + pct(q.changePct());
                    }
                    p.row(i, q.inst.label, right);
                }
                out.add(p);
            }
        }
        if (cfg.mode == Config.MODE_GRAPH || cfg.mode == Config.MODE_BOTH) {
            for (Quote q : quotes) {
                out.add(graphPage(cfg, q, head));
            }
        }
        return out;
    }

    static Page graphPage(Config cfg, Quote q, String head) {
        Page p = new Page(head);
        int d = q.inst.decimals;
        p.row(0, q.inst.label, num(q.price, d));
        if (q.hasChange()) {
            p.row(1, signed(q.change(), d) + "  " + pct(q.changePct()), "");
        }
        int row = 2;
        String spark = Sparkline.render(q.series, cfg.sparkWidth, cfg.sparkStyle);
        if (!spark.isEmpty()) {
            p.row(row++, spark, "");
        }
        p.row(row, "저 " + num(q.low, d), "고 " + num(q.high, d));
        return p;
    }

    public static Page messagePage(String message) {
        return new Page("글래스 시세판").row(0, message, "");
    }

    static String num(double v, int decimals) {
        return String.format(Locale.US, "%,." + decimals + "f", v);
    }

    static String signed(double v, int decimals) {
        return (v >= 0 ? "+" : "-") + num(Math.abs(v), decimals);
    }

    static String pct(double v) {
        return String.format(Locale.US, "%+.2f%%", v);
    }

    // ---------- Page → 커스텀 뷰 JSON ----------

    public static String openJson(Config cfg, Page page) {
        try {
            if (page.kind == Page.TEXT) {
                return openTextJson(cfg, page);
            }
            JSONObject root = node("LinearLayout", new JSONObject()
                    .put("layout_width", "match_parent")
                    .put("layout_height", "match_parent")
                    .put("orientation", "vertical")
                    .put("gravity", cfg.vAlign)
                    .put("paddingTop", cfg.padDp + "dp")
                    .put("paddingBottom", cfg.padDp + "dp")
                    .put("paddingStart", "12dp")
                    .put("paddingEnd", "12dp")
                    .put("backgroundColor", BLACK));
            JSONArray children = new JSONArray();
            int headSize = Math.max(12, cfg.textSizeSp - 4);
            children.put(node("TextView", new JSONObject()
                    .put("id", "head")
                    .put("layout_width", "match_parent")
                    .put("layout_height", "wrap_content")
                    .put("text", text(page.head))
                    .put("textSize", headSize + "sp")
                    .put("textColor", GREEN)
                    .put("marginBottom", "4dp")));
            for (int i = 0; i < Config.ROWS; i++) {
                JSONObject rowNode = node("RelativeLayout", new JSONObject()
                        .put("layout_width", "match_parent")
                        .put("layout_height", "wrap_content"));
                JSONArray cells = new JSONArray();
                cells.put(node("TextView", cell(cfg, "l" + i, page.left[i])
                        .put("layout_alignParentStart", "true")));
                cells.put(node("TextView", cell(cfg, "r" + i, page.right[i])
                        .put("layout_alignParentEnd", "true")));
                rowNode.put("children", cells);
                children.put(rowNode);
            }
            root.put("children", children);
            return root.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Claude 답변용 화면: 머리글 + 화면 폭에 맞춰 줄바꿈되는 본문 하나. */
    private static String openTextJson(Config cfg, Page page) throws JSONException {
        JSONObject root = node("LinearLayout", new JSONObject()
                .put("layout_width", "match_parent")
                .put("layout_height", "match_parent")
                .put("orientation", "vertical")
                .put("gravity", cfg.vAlign)
                .put("paddingTop", cfg.padDp + "dp")
                .put("paddingBottom", cfg.padDp + "dp")
                .put("paddingStart", "12dp")
                .put("paddingEnd", "12dp")
                .put("backgroundColor", BLACK));
        JSONArray children = new JSONArray();
        children.put(node("TextView", new JSONObject()
                .put("id", "head")
                .put("layout_width", "match_parent")
                .put("layout_height", "wrap_content")
                .put("text", text(page.head))
                .put("textSize", Math.max(12, cfg.textSizeSp - 4) + "sp")
                .put("textColor", GREEN)
                .put("marginBottom", "4dp")));
        children.put(node("TextView", new JSONObject()
                .put("id", "body")
                .put("layout_width", "match_parent")
                .put("layout_height", "wrap_content")
                .put("text", text(page.body))
                .put("textSize", cfg.textSizeSp + "sp")
                .put("textColor", GREEN)));
        root.put("children", children);
        return root.toString();
    }

    /**
     * 긴 답변을 한 화면 분량(maxChars)씩 나눈다. 되도록 줄바꿈·공백에서 끊는다.
     */
    public static List<String> chunks(String text, int maxChars) {
        List<String> out = new ArrayList<>();
        String rest = text == null ? "" : text.trim();
        while (rest.length() > maxChars) {
            int cut = -1;
            for (int i = maxChars; i > maxChars / 2; i--) {
                if (Character.isWhitespace(rest.charAt(i))) {
                    cut = i;
                    break;
                }
            }
            if (cut < 0) {
                cut = maxChars;
            }
            out.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        if (!rest.isEmpty() || out.isEmpty()) {
            out.add(rest);
        }
        return out;
    }

    /**
     * 바뀐 칸만 담은 갱신 JSON. 바뀐 게 없으면 null. prev 가 null 이면 모든 칸을 보낸다.
     * prev 와 next 는 같은 종류(kind)여야 한다. 종류가 바뀌면 호출 쪽에서 화면을 새로 연다.
     */
    public static String updateJson(Page prev, Page next) {
        try {
            JSONArray arr = new JSONArray();
            if (prev == null || !prev.head.equals(next.head)) {
                arr.put(update("head", next.head));
            }
            if (next.kind == Page.TEXT) {
                if (prev == null || !prev.body.equals(next.body)) {
                    arr.put(update("body", next.body));
                }
                return arr.length() == 0 ? null : arr.toString();
            }
            for (int i = 0; i < Config.ROWS; i++) {
                if (prev == null || !prev.left[i].equals(next.left[i])) {
                    arr.put(update("l" + i, next.left[i]));
                }
                if (prev == null || !prev.right[i].equals(next.right[i])) {
                    arr.put(update("r" + i, next.right[i]));
                }
            }
            return arr.length() == 0 ? null : arr.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static JSONObject node(String type, JSONObject props) throws JSONException {
        return new JSONObject().put("type", type).put("props", props);
    }

    private static JSONObject cell(Config cfg, String id, String value) throws JSONException {
        return new JSONObject()
                .put("id", id)
                .put("layout_width", "wrap_content")
                .put("layout_height", "wrap_content")
                .put("text", text(value))
                .put("textSize", cfg.textSizeSp + "sp")
                .put("textColor", GREEN);
    }

    private static JSONObject update(String id, String value) throws JSONException {
        return new JSONObject()
                .put("action", "update")
                .put("id", id)
                .put("props", new JSONObject().put("text", text(value)));
    }

    /** 빈 문자열 대신 공백 한 칸을 보내 줄 높이를 유지한다. */
    private static String text(String s) {
        return s == null || s.isEmpty() ? " " : s;
    }
}
