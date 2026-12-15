package app.glassticker;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

/** 설정·상태 화면. 레이아웃 XML 없이 코드로만 구성한다. */
public final class MainActivity extends Activity {

    private static final String[] MODES = {"시세판만", "종목별 그래프만", "시세판 + 그래프 번갈아"};
    private static final String[] ALIGNS = {"위", "가운데", "아래"};
    private static final String[] ALIGN_VALUES = {"top", "center", "bottom"};
    private static final String[] SPARKS = {"블록 ▁▃▅▇", "기호 _-¯ (블록이 깨질 때)", "끄기"};
    private static final String[] HOSTS = {"자동", "Hi Rokid 글로벌판", "Rokid 중국판"};
    private static final String[] HOST_VALUES = {
            Settings.HOST_AUTO, RokidHost.GLOBAL, RokidHost.CHINA};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Settings settings;
    private int pad;

    private TextView statusView;
    private TextView previewView;
    private EditText instrumentsEdit;
    private EditText intervalEdit;
    private EditText rotateEdit;
    private EditText textSizeEdit;
    private EditText padEdit;
    private EditText sparkWidthEdit;
    private Spinner modeSpin;
    private Spinner alignSpin;
    private Spinner sparkSpin;
    private Spinner hostSpin;
    private CheckBox autoReopenBox;
    private CheckBox claudeBox;
    private CheckBox claudeClickVoiceBox;
    private EditText claudeCharsEdit;
    private EditText claudePageEdit;
    private EditText claudeAutoEndEdit;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            showStatus();
            ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new Settings(this);
        pad = dp(16);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        // 시스템 바·노치 영역만큼 안쪽 여백을 준다(가장자리까지 그리는 최신 안드로이드 대응).
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.ime());
            v.setPadding(bars.left + pad, bars.top + pad, bars.right + pad, bars.bottom + pad);
            return insets;
        });
        setContentView(scroll);

        TextView title = text("글래스 시세판", 22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(text("로키드 안경에 지수·환율을 상시 표시합니다.", 14));

        root.addView(section("상태"));
        statusView = text("", 14);
        root.addView(statusView);

        root.addView(button("1. Hi Rokid 연결 승인", v -> authorize()));
        root.addView(button("2. 시세판 시작", v -> startTicker()));
        root.addView(button("안경에 다시 띄우기", v -> sendToService(TickerService.ACTION_RESHOW)));
        root.addView(button("중지", v -> stopService(new Intent(this, TickerService.class))));

        root.addView(section("안경 화면 미리보기"));
        previewView = text("시작하면 여기에 안경에 보내는 내용이 보입니다.", 14);
        previewView.setTypeface(Typeface.MONOSPACE);
        root.addView(previewView);

        root.addView(section("종목 (한 줄에 하나: 표시명,심볼,배수,소수자리)"));
        instrumentsEdit = new EditText(this);
        instrumentsEdit.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        instrumentsEdit.setMinLines(6);
        instrumentsEdit.setTextSize(14);
        instrumentsEdit.setText(settings.instrumentsText());
        root.addView(instrumentsEdit);
        root.addView(text("심볼은 Yahoo Finance 표기입니다. 예: NQ=F 나스닥100 선물, ES=F S&P500 선물, "
                + "^KS11 코스피, ^KQ11 코스닥, KRW=X 원/달러, ^IXIC 나스닥, ^GSPC S&P500.\n"
                + "바이비트 USDT 무기한 선물은 앞에 bybit: 를 붙입니다. 예: bybit:SOXSUSDT, bybit:SOXLUSDT, "
                + "bybit:BTCUSDT (등락률은 24시간 전 대비).\n"
                + "위에서부터 6개가 첫 화면에 나옵니다.", 12));

        Config c = settings.config();
        root.addView(section("표시"));
        modeSpin = spinner(MODES, c.mode);
        root.addView(labeled("화면 구성", modeSpin));
        intervalEdit = number(settings.intervalSec());
        root.addView(labeled("시세 갱신 주기(초, 10 이상)", intervalEdit));
        rotateEdit = number(settings.rotateSec());
        root.addView(labeled("화면 넘김 간격(초)", rotateEdit));
        textSizeEdit = number(c.textSizeSp);
        root.addView(labeled("글자 크기(sp)", textSizeEdit));
        alignSpin = spinner(ALIGNS, indexOf(ALIGN_VALUES, c.vAlign));
        root.addView(labeled("세로 위치", alignSpin));
        padEdit = number(c.padDp);
        root.addView(labeled("위아래 여백(dp)", padEdit));
        sparkSpin = spinner(SPARKS, c.sparkStyle);
        root.addView(labeled("그래프 모양", sparkSpin));
        sparkWidthEdit = number(c.sparkWidth);
        root.addView(labeled("그래프 글자 수", sparkWidthEdit));
        autoReopenBox = new CheckBox(this);
        autoReopenBox.setText("안경에서 화면이 닫혀도 자동으로 다시 띄우기");
        autoReopenBox.setChecked(settings.autoReopen());
        root.addView(autoReopenBox);
        hostSpin = spinner(HOSTS, indexOf(HOST_VALUES, settings.hostChoice()));
        root.addView(labeled("폰의 Rokid 앱", hostSpin));

        root.addView(section("Claude (안경 AI 버튼으로 부르기)"));
        root.addView(text("AI 버튼을 누르면 폰의 Claude 앱이 열리고, 화면에 새로 나오는 글자가 안경에 뜹니다. "
                + "한 번 더 누르면 끝납니다. 평소에는 마이크를 켜지 않습니다.", 12));
        claudeBox = new CheckBox(this);
        claudeBox.setText("안경 AI 버튼으로 Claude 부르기 (로키드 기본 비서 대신)");
        claudeBox.setChecked(settings.claudeEnabled());
        root.addView(claudeBox);
        root.addView(button("① 접근성에서 'Claude 중계' 켜기", v -> open(
                android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS, null)));
        root.addView(button("② 기본 디지털 비서를 Claude로", v -> open(
                android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS,
                android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)));
        root.addView(button("폰에서 시험: Claude 켜기/끄기",
                v -> sendToService(TickerService.ACTION_CLAUDE)));
        claudeCharsEdit = number(settings.claudeChars());
        root.addView(labeled("답변 한 화면 글자 수", claudeCharsEdit));
        claudePageEdit = number(settings.claudePageSec());
        root.addView(labeled("답변 쪽 넘김(초)", claudePageEdit));
        claudeAutoEndEdit = number(settings.claudeAutoEndSec());
        root.addView(labeled("조용하면 자동 종료(초, 0=끄기)", claudeAutoEndEdit));
        claudeClickVoiceBox = new CheckBox(this);
        claudeClickVoiceBox.setText("Claude가 열리면 음성 버튼 자동으로 누르기 (실험)");
        claudeClickVoiceBox.setChecked(settings.claudeClickVoice());
        root.addView(claudeClickVoiceBox);
        root.addView(button("진단: Claude 화면 구조 복사", v -> copyDump()));

        root.addView(button("설정 저장 · 적용", v -> saveSettings(true)));

        root.addView(text("\n시세는 Yahoo Finance 비공식 엔드포인트(몇 분~20분 지연 가능)와 바이비트 공개 API에서 받습니다. "
                + "참고용이며 매매 판단의 근거로 쓰기에는 부적합합니다.", 12));

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.post(refresh);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(refresh);
        super.onPause();
    }

    // ---------- 동작 ----------

    private void authorize() {
        saveSettings(false);
        String host = RokidHost.resolve(this, settings.hostChoice());
        if (host == null) {
            toast("폰에 Hi Rokid 앱이 보이지 않습니다. 설치·로그인 후 안경을 연결해 주세요.");
            return;
        }
        pendingHost = host;
        if (!RokidHost.requestAuthorization(this, host)) {
            toast("Hi Rokid 승인 화면을 열지 못했습니다. Hi Rokid 를 최신 버전으로 올려 보세요.");
        }
    }

    private String pendingHost = "";

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != RokidHost.REQUEST_AUTH) {
            return;
        }
        String token = RokidHost.parseToken(resultCode, data);
        if (token.isEmpty()) {
            toast("승인되지 않았습니다.");
            return;
        }
        String host = pendingHost.isEmpty()
                ? RokidHost.resolve(this, settings.hostChoice()) : pendingHost;
        settings.setToken(token, host == null ? "" : host);
        toast("승인 완료");
        if (TickerService.running) {
            sendToService(TickerService.ACTION_RELOAD);
        }
    }

    private void startTicker() {
        saveSettings(false);
        startForegroundService(
                new Intent(this, TickerService.class).setAction(TickerService.ACTION_START));
    }

    private void sendToService(String action) {
        if (!TickerService.running) {
            toast("먼저 '시세판 시작'을 눌러 주세요.");
            return;
        }
        startService(new Intent(this, TickerService.class).setAction(action));
    }

    private void saveSettings(boolean apply) {
        settings.save(
                instrumentsEdit.getText().toString(),
                modeSpin.getSelectedItemPosition(),
                intOf(intervalEdit, 30),
                intOf(rotateEdit, 8),
                intOf(textSizeEdit, 18),
                ALIGN_VALUES[alignSpin.getSelectedItemPosition()],
                intOf(padEdit, 24),
                sparkSpin.getSelectedItemPosition(),
                intOf(sparkWidthEdit, 20),
                autoReopenBox.isChecked(),
                HOST_VALUES[hostSpin.getSelectedItemPosition()]);
        settings.saveClaude(
                claudeBox.isChecked(),
                intOf(claudeCharsEdit, 90),
                intOf(claudePageEdit, 6),
                intOf(claudeAutoEndEdit, 30),
                claudeClickVoiceBox.isChecked());
        if (apply) {
            if (TickerService.running) {
                startService(new Intent(this, TickerService.class)
                        .setAction(TickerService.ACTION_RELOAD));
                toast("적용했습니다.");
            } else {
                toast("저장했습니다.");
            }
        }
    }

    private void open(String action, String fallbackAction) {
        try {
            startActivity(new Intent(action));
        } catch (RuntimeException e) {
            if (fallbackAction != null) {
                open(fallbackAction, null);
            } else {
                toast("설정 화면을 열지 못했습니다. 폰 설정에서 직접 찾아 주세요.");
            }
        }
    }

    private void copyDump() {
        String dump = ClaudeRelayService.dump();
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        cm.setPrimaryClip(ClipData.newPlainText("claude-screen", dump));
        toast(dump.startsWith("==") ? "복사했습니다. 그대로 붙여 넣어 보내 주세요." : dump);
    }

    private void showStatus() {
        StringBuilder sb = new StringBuilder();
        String host = RokidHost.resolve(this, settings.hostChoice());
        sb.append("Rokid 앱: ").append(host == null ? "설치 안 됨" : host).append('\n');
        sb.append("승인: ").append(settings.token().isEmpty() ? "필요" : "완료").append('\n');
        sb.append("실행: ").append(TickerService.running ? "켜짐" : "꺼짐");
        if (!TickerService.dataStatus.isEmpty()) {
            sb.append('\n').append("시세: ").append(TickerService.dataStatus);
        }
        if (!TickerService.linkStatus.isEmpty()) {
            sb.append('\n').append("안경: ").append(TickerService.linkStatus);
        }
        if (settings.claudeEnabled()) {
            String assistant = ClaudeRelayService.defaultAssistantPackage(this);
            sb.append('\n').append("Claude: 접근성 ")
                    .append(ClaudeRelayService.enabled() ? "켜짐" : "꺼짐")
                    .append(", 기본 비서 ")
                    .append(ClaudeRelayService.CLAUDE_PKG.equals(assistant) ? "Claude"
                            : assistant.isEmpty() ? "확인 안 됨" : assistant);
            if (!TickerService.claudeStatus.isEmpty()) {
                sb.append('\n').append("Claude 상태: ").append(TickerService.claudeStatus);
            }
        }
        statusView.setText(sb);
        if (TickerService.running && !TickerService.preview.isEmpty()) {
            previewView.setText(TickerService.preview);
        }
    }

    // ---------- 화면 조립 도우미 ----------

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView text(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        return t;
    }

    private TextView section(String s) {
        TextView t = text(s, 16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(20), 0, dp(6));
        return t;
    }

    private Button button(String label, View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(onClick);
        b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private EditText number(int value) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(value));
        e.setTextSize(14);
        return e;
    }

    private Spinner spinner(String[] items, int selected) {
        Spinner s = new Spinner(this);
        ArrayAdapter<String> a = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
        s.setSelection(Math.max(0, Math.min(items.length - 1, selected)));
        return s;
    }

    private View labeled(String label, View field) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(6), 0, 0);
        row.addView(text(label, 13));
        row.addView(field);
        return row;
    }

    private static int indexOf(String[] values, String v) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(v)) {
                return i;
            }
        }
        return 0;
    }

    private static int intOf(EditText e, int fallback) {
        try {
            return Integer.parseInt(e.getText().toString().trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
