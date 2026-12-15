package app.glassticker;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 폰의 Claude 앱 화면에 새로 나타나는 글자를 읽어 안경으로 넘기는 접근성 서비스.
 *
 * - 읽는 대상은 Claude 앱(com.anthropic.claude) 창뿐이다. 다른 앱 화면은 보지 않는다.
 * - 평소에는 아무것도 읽지 않는다. 안경 AI 버튼(또는 앱의 테스트 버튼)으로 대화를 시작했을 때만 읽는다.
 * - 읽은 글자는 폰 안에서 Hi Rokid 를 거쳐 안경으로만 간다. 어디에도 저장·전송하지 않는다.
 *
 * Claude 앱의 화면 구조를 모른 채 만든 범용 방식이다: 대화를 시작한 시점의 화면 글자를 기준선으로
 * 잡고, 그 뒤 새로 생긴 글자(내 말의 받아쓰기 + Claude 답)를 답변으로 본다.
 */
public final class ClaudeRelayService extends AccessibilityService {

    static final String CLAUDE_PKG = "com.anthropic.claude";

    private static final String TAG = "GlassTicker";
    private static final int MAX_NODES = 3000;
    private static final String[] STOP_KEYS = {
            "stop", "end", "close", "hang up", "종료", "중지", "끝내", "닫기", "끊기"};
    private static final String[] VOICE_KEYS = {"voice", "음성"};

    private static volatile ClaudeRelayService instance;

    private final Handler h = new Handler(Looper.getMainLooper());
    private Set<String> baseline;
    private boolean seen;
    private long firstSeenAt;
    private long lastSeenAt;
    private boolean clickVoice;
    private boolean voiceClicked;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (ClaudeSession.idle()) {
                return;
            }
            capture();
            h.postDelayed(this, 1000);
        }
    };
    private final Runnable captureR = this::capture;

    // ---------- 다른 클래스에서 부르는 진입점 ----------

    static boolean enabled() {
        return instance != null;
    }

    /** 대화를 시작한다. 시작하지 못하면 이유를, 시작했으면 null 을 돌려준다. */
    static String startSession(Context ctx, boolean clickVoice) {
        ClaudeRelayService s = instance;
        if (s == null) {
            return "접근성 설정에서 '글래스 시세판 Claude 중계'를 켜 주세요";
        }
        if (!RokidHost.installed(ctx, CLAUDE_PKG)) {
            return "폰에 Claude 앱이 보이지 않습니다";
        }
        s.h.post(() -> s.begin(clickVoice));
        return null;
    }

    /** 대화를 끝낸다: Claude 화면의 종료 버튼을 찾아 누르고, 못 찾으면 뒤로 가기를 보낸다. */
    static void endSession(String why) {
        ClaudeRelayService s = instance;
        if (s != null) {
            s.h.post(s::closeClaudeVoice);
        }
        ClaudeSession.end(why);
    }

    /** 진단용: 지금 Claude 앱 화면에서 보이는 글자·버튼 목록. */
    static String dump() {
        ClaudeRelayService s = instance;
        if (s == null) {
            return "접근성 서비스가 꺼져 있습니다.";
        }
        StringBuilder sb = new StringBuilder();
        List<AccessibilityNodeInfo> roots = s.claudeRoots();
        if (roots.isEmpty()) {
            return "Claude 앱 화면이 보이지 않습니다. Claude 앱을 연 상태에서(분할 화면·팝업 화면 등) 다시 눌러 주세요.";
        }
        int[] count = {0};
        for (AccessibilityNodeInfo root : roots) {
            sb.append("== window ==\n");
            dumpNode(root, 0, sb, count);
        }
        return sb.toString();
    }

    /** 기본 비서를 거치지 않고 Claude 앱을 직접 여는 차선책들. */
    static void directLaunch(Context ctx) {
        Intent[] tries = {
                new Intent(Intent.ACTION_VOICE_COMMAND).setPackage(CLAUDE_PKG),
                new Intent(Intent.ACTION_ASSIST).setPackage(CLAUDE_PKG),
                ctx.getPackageManager().getLaunchIntentForPackage(CLAUDE_PKG),
        };
        for (Intent i : tries) {
            if (i == null) {
                continue;
            }
            try {
                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                Log.i(TAG, "launched Claude via " + i.getAction());
                return;
            } catch (RuntimeException e) {
                Log.w(TAG, "launch failed: " + i.getAction());
            }
        }
        ClaudeSession.end("Claude 앱을 열지 못했습니다");
    }

    // ---------- 접근성 서비스 생명주기 ----------

    @Override
    protected void onServiceConnected() {
        instance = this;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        ClaudeSession.end("접근성 서비스가 꺼졌습니다");
        return super.onUnbind(intent);
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (ClaudeSession.idle()) {
            return;
        }
        // 글자가 바뀌었다는 신호가 오면 곧바로 한 번 읽는다(연달아 오면 한 번으로 합친다).
        h.removeCallbacks(captureR);
        h.postDelayed(captureR, 250);
    }

    // ---------- 대화 시작 / 읽기 / 끝내기 (모두 메인 스레드) ----------

    private void begin(boolean wantClickVoice) {
        baseline = null;
        seen = false;
        firstSeenAt = 0;
        lastSeenAt = 0;
        clickVoice = wantClickVoice;
        voiceClicked = false;
        wakeScreen();
        ClaudeSession.arm(SystemClock.elapsedRealtime());

        boolean launched = false;
        if (CLAUDE_PKG.equals(defaultAssistantPackage())) {
            try {
                startActivity(new Intent(this, AssistTrampolineActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                | Intent.FLAG_ACTIVITY_NO_ANIMATION));
                launched = true;
            } catch (RuntimeException e) {
                Log.w(TAG, "trampoline failed", e);
            }
        }
        if (!launched) {
            directLaunch(this);
        }
        h.removeCallbacks(poll);
        h.postDelayed(poll, 500);
    }

    private void capture() {
        if (ClaudeSession.idle()) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        List<AccessibilityNodeInfo> roots = claudeRoots();
        if (roots.isEmpty()) {
            if (seen && now - lastSeenAt > 5000) {
                ClaudeSession.end("Claude 화면이 닫혀 대화를 끝냈습니다");
            }
            return;
        }
        lastSeenAt = now;
        if (!seen) {
            seen = true;
            firstSeenAt = now;
            ClaudeSession.onWindowSeen(now);
        }
        List<String> texts = new ArrayList<>();
        int[] count = {0};
        for (AccessibilityNodeInfo root : roots) {
            collectTexts(root, texts, count);
        }
        if (baseline == null) {
            // 화면이 자리 잡을 때까지 잠깐 기다렸다가, 그때 보이는 글자를 "원래 있던 것"으로 잡는다.
            if (now - firstSeenAt < 800) {
                return;
            }
            baseline = new HashSet<>(texts);
            if (clickVoice && !voiceClicked) {
                voiceClicked = true;
                clickByKeywords(roots, VOICE_KEYS, STOP_KEYS);
            }
            return;
        }
        StringBuilder sb = new StringBuilder();
        String last = null;
        for (String t : texts) {
            if (baseline.contains(t) || t.equals(last)) {
                continue;
            }
            last = t;
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(t);
        }
        ClaudeSession.onText(sb.toString(), now);
    }

    private void closeClaudeVoice() {
        h.removeCallbacks(poll);
        h.removeCallbacks(captureR);
        List<AccessibilityNodeInfo> roots = claudeRoots();
        if (roots.isEmpty()) {
            return;
        }
        if (!clickByKeywords(roots, STOP_KEYS, null)) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        }
    }

    // ---------- 화면 트리 다루기 ----------

    private List<AccessibilityNodeInfo> claudeRoots() {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                AccessibilityNodeInfo root = w.getRoot();
                if (root != null && CLAUDE_PKG.contentEquals(pkg(root))) {
                    out.add(root);
                }
            }
            if (out.isEmpty()) {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root != null && CLAUDE_PKG.contentEquals(pkg(root))) {
                    out.add(root);
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "window query failed", e);
        }
        return out;
    }

    private static CharSequence pkg(AccessibilityNodeInfo n) {
        CharSequence p = n.getPackageName();
        return p == null ? "" : p;
    }

    private static void collectTexts(AccessibilityNodeInfo n, List<String> out, int[] count) {
        if (n == null || count[0]++ > MAX_NODES) {
            return;
        }
        CharSequence cs = n.getText();
        if (cs != null && !n.isEditable() && !n.isPassword()) {
            String t = cs.toString().trim();
            boolean buttonLabel = n.isClickable() && t.length() <= 24;
            if (t.length() >= 2 && !buttonLabel) {
                out.add(t);
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            collectTexts(n.getChild(i), out, count);
        }
    }

    /** 글자나 설명에 keys 중 하나가 들어 있는 누를 수 있는 요소를 찾아 누른다. */
    private static boolean clickByKeywords(List<AccessibilityNodeInfo> roots, String[] keys,
            String[] exclude) {
        int[] count = {0};
        for (AccessibilityNodeInfo root : roots) {
            AccessibilityNodeInfo hit = findClickable(root, keys, exclude, count);
            if (hit != null) {
                return hit.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            }
        }
        return false;
    }

    private static AccessibilityNodeInfo findClickable(AccessibilityNodeInfo n, String[] keys,
            String[] exclude, int[] count) {
        if (n == null || count[0]++ > MAX_NODES) {
            return null;
        }
        if (n.isClickable() && n.isEnabled()) {
            String label = (str(n.getText()) + " " + str(n.getContentDescription()))
                    .toLowerCase(Locale.ROOT);
            if (label.length() <= 60 && containsAny(label, keys)
                    && (exclude == null || !containsAny(label, exclude))) {
                return n;
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo hit = findClickable(n.getChild(i), keys, exclude, count);
            if (hit != null) {
                return hit;
            }
        }
        return null;
    }

    private static void dumpNode(AccessibilityNodeInfo n, int depth, StringBuilder sb,
            int[] count) {
        if (n == null || count[0]++ > MAX_NODES) {
            return;
        }
        String text = str(n.getText());
        String desc = str(n.getContentDescription());
        if (!text.isEmpty() || !desc.isEmpty() || n.isClickable()) {
            for (int i = 0; i < Math.min(depth, 12); i++) {
                sb.append(' ');
            }
            String cls = str(n.getClassName());
            sb.append(cls.substring(cls.lastIndexOf('.') + 1));
            if (n.getViewIdResourceName() != null) {
                sb.append(" #").append(n.getViewIdResourceName());
            }
            if (n.isClickable()) {
                sb.append(" [click]");
            }
            if (n.isEditable()) {
                sb.append(" [edit]");
            }
            if (!text.isEmpty()) {
                sb.append(" text=\"").append(clip(text)).append('"');
            }
            if (!desc.isEmpty()) {
                sb.append(" desc=\"").append(clip(desc)).append('"');
            }
            sb.append('\n');
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            dumpNode(n.getChild(i), depth + 1, sb, count);
        }
    }

    private static String str(CharSequence cs) {
        return cs == null ? "" : cs.toString();
    }

    /** 진단 목록에는 글자의 앞부분만 담는다(대화 내용 전체가 복사되지 않게). */
    private static String clip(String s) {
        String one = s.replace('\n', ' ');
        return one.length() <= 40 ? one : one.substring(0, 40) + "…";
    }

    private static boolean containsAny(String label, String[] keys) {
        for (String k : keys) {
            if (label.contains(k)) {
                return true;
            }
        }
        return false;
    }

    // ---------- 폰 쪽 준비 ----------

    /** 폰의 기본 디지털 비서 앱 패키지. 알 수 없으면 빈 문자열. */
    static String defaultAssistantPackage(Context ctx) {
        try {
            for (String key : new String[] {"voice_interaction_service", "assistant"}) {
                String v = Settings.Secure.getString(ctx.getContentResolver(), key);
                if (v == null || v.isEmpty()) {
                    continue;
                }
                ComponentName cn = ComponentName.unflattenFromString(v);
                if (cn != null) {
                    return cn.getPackageName();
                }
                int slash = v.indexOf('/');
                return slash > 0 ? v.substring(0, slash) : v;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "default assistant lookup failed", e);
        }
        return "";
    }

    private String defaultAssistantPackage() {
        return defaultAssistantPackage(this);
    }

    /** 화면이 꺼져 있으면 켠다. 잠금까지 풀지는 못한다. */
    @SuppressWarnings("deprecation")
    private void wakeScreen() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            PowerManager.WakeLock wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "GlassTicker:claude");
            wl.acquire(10000);
        } catch (RuntimeException e) {
            Log.w(TAG, "wake failed", e);
        }
    }
}
