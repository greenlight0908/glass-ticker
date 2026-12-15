package app.glassticker;

import android.content.Context;
import android.content.SharedPreferences;

/** SharedPreferences 래퍼. 폰 안에만 저장된다. */
final class Settings {
    static final String HOST_AUTO = "auto";

    private final SharedPreferences p;

    Settings(Context ctx) {
        p = ctx.getApplicationContext().getSharedPreferences("ticker", Context.MODE_PRIVATE);
    }

    String token() {
        return p.getString("token", "");
    }

    void setToken(String token, String host) {
        p.edit().putString("token", token).putString("tokenHost", host).apply();
    }

    /** 승인을 받은 Hi Rokid 패키지. 승인 전이면 빈 문자열. */
    String tokenHost() {
        return p.getString("tokenHost", "");
    }

    String hostChoice() {
        return p.getString("host", HOST_AUTO);
    }

    String instrumentsText() {
        String saved = p.getString("instruments", Instrument.DEFAULTS);
        return saved.trim().equals(Instrument.OLD_DEFAULTS) ? Instrument.DEFAULTS : saved;
    }

    int intervalSec() {
        return clamp(p.getInt("intervalSec", 30), 10, 3600);
    }

    int rotateSec() {
        return clamp(p.getInt("rotateSec", 8), 3, 600);
    }

    boolean autoReopen() {
        return p.getBoolean("autoReopen", false);
    }

    Config config() {
        return new Config(
                clamp(p.getInt("mode", Config.MODE_BOTH), 0, 2),
                clamp(p.getInt("textSizeSp", 18), 12, 40),
                p.getString("vAlign", "top"),
                clamp(p.getInt("padDp", 24), 0, 300),
                clamp(p.getInt("sparkStyle", Sparkline.STYLE_BLOCKS), 0, 2),
                clamp(p.getInt("sparkWidth", 20), 6, 60));
    }

    void save(String instruments, int mode, int intervalSec, int rotateSec, int textSizeSp,
            String vAlign, int padDp, int sparkStyle, int sparkWidth, boolean autoReopen,
            String host) {
        p.edit()
                .putString("instruments", instruments)
                .putInt("mode", mode)
                .putInt("intervalSec", intervalSec)
                .putInt("rotateSec", rotateSec)
                .putInt("textSizeSp", textSizeSp)
                .putString("vAlign", vAlign)
                .putInt("padDp", padDp)
                .putInt("sparkStyle", sparkStyle)
                .putInt("sparkWidth", sparkWidth)
                .putBoolean("autoReopen", autoReopen)
                .putString("host", host)
                .apply();
    }

    // ---------- Claude 중계 ----------

    boolean claudeEnabled() {
        return p.getBoolean("claude", false);
    }

    /** 안경 한 화면에 보여 줄 답변 글자 수. */
    int claudeChars() {
        return clamp(p.getInt("claudeChars", 90), 30, 400);
    }

    int claudePageSec() {
        return clamp(p.getInt("claudePageSec", 6), 2, 60);
    }

    /** 답변이 끝난 뒤 이 시간이 지나면 음성 대화를 끝낸다. 0 이면 자동으로 끝내지 않는다. */
    int claudeAutoEndSec() {
        return clamp(p.getInt("claudeAutoEndSec", 30), 0, 600);
    }

    boolean claudeClickVoice() {
        return p.getBoolean("claudeClickVoice", false);
    }

    void saveClaude(boolean enabled, int chars, int pageSec, int autoEndSec, boolean clickVoice) {
        p.edit()
                .putBoolean("claude", enabled)
                .putInt("claudeChars", chars)
                .putInt("claudePageSec", pageSec)
                .putInt("claudeAutoEndSec", autoEndSec)
                .putBoolean("claudeClickVoice", clickVoice)
                .apply();
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
