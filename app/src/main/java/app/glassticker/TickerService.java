package app.glassticker;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * 시세를 주기적으로 받아 안경 시세판을 갱신하는 포그라운드 서비스.
 * 폰 화면이 꺼져 있어도 돌도록 알림을 띄우고 부분 웨이크락을 잡는다.
 */
public final class TickerService extends Service {

    static final String ACTION_START = "app.glassticker.START";
    static final String ACTION_STOP = "app.glassticker.STOP";
    static final String ACTION_RESHOW = "app.glassticker.RESHOW";
    static final String ACTION_RELOAD = "app.glassticker.RELOAD";
    /** Claude 대화를 켜거나 끈다(안경 AI 버튼과 같은 동작. 폰에서 시험할 때 쓴다). */
    static final String ACTION_CLAUDE = "app.glassticker.CLAUDE";

    // 화면(MainActivity)이 1초마다 읽어 가는 상태
    static volatile boolean running;
    static volatile String linkStatus = "";
    static volatile String dataStatus = "";
    static volatile String preview = "";
    static volatile String claudeStatus = "";

    private static final String TAG = "GlassTicker";
    private static final String CHANNEL = "ticker";
    private static final int NOTIFICATION_ID = 1;

    private final QuoteSource yahoo = new YahooSource();
    private final QuoteSource bybit = new BybitSource();
    private final Map<String, Quote> quotes = new HashMap<>();

    private ScheduledExecutorService exec;
    private ScheduledFuture<?> fetchTask;
    private ScheduledFuture<?> rotateTask;
    private ScheduledFuture<?> claudeTask;
    private GlassesLink link;
    private Settings settings;
    private PowerManager.WakeLock wakeLock;

    // 아래 값들은 exec 스레드에서만 만진다
    private Config cfg;
    private List<Instrument> instruments = new ArrayList<>();
    private int intervalSec = 30;
    private int pageIndex;
    private long lastOkMs;
    private volatile String summary = "시세 불러오는 중…";

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null || intent.getAction() == null
                ? ACTION_START : intent.getAction();

        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        try {
            createChannel();
            startForeground(NOTIFICATION_ID, buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } catch (RuntimeException e) {
            Log.e(TAG, "startForeground failed", e);
            dataStatus = "백그라운드 실행을 시작하지 못했습니다: " + e.getMessage();
            stopSelf();
            return START_NOT_STICKY;
        }

        if (exec == null) {
            settings = new Settings(this);
            exec = Executors.newSingleThreadScheduledExecutor();
            link = new GlassesLink(this, new GlassesLink.Listener() {
                @Override
                public void onLinkStatus(String status) {
                    linkStatus = status;
                }

                @Override
                public void onAiKey() {
                    runOnExec(TickerService.this::toggleClaude);
                }
            });
            // Claude 화면의 글자가 바뀔 때마다 안경 화면을 다시 그린다.
            ClaudeSession.setListener(() -> runOnExec(this::renderSafely));
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GlassTicker:poll");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
            running = true;
            exec.execute(this::reload);
        } else if (ACTION_RELOAD.equals(action) || ACTION_START.equals(action)) {
            exec.execute(this::reload);
        } else if (ACTION_RESHOW.equals(action)) {
            link.reshow();
        } else if (ACTION_CLAUDE.equals(action)) {
            runOnExec(this::toggleClaude);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        ClaudeSession.setListener(null);
        if (!ClaudeSession.idle()) {
            ClaudeRelayService.endSession("시세판을 중지해 대화를 끝냈습니다");
        }
        if (exec != null) {
            exec.shutdownNow();
            exec = null;
        }
        if (link != null) {
            link.stop();
            link = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        linkStatus = "";
        dataStatus = "중지됨";
        super.onDestroy();
    }

    // ---------- exec 스레드 ----------

    /** 설정을 다시 읽고 주기 작업과 안경 연결을 맞춘다. */
    private void reload() {
        try {
            cfg = settings.config();
            instruments = Instrument.parseAll(settings.instrumentsText());
            intervalSec = settings.intervalSec();
            int rotateSec = settings.rotateSec();
            pageIndex = 0;

            String token = settings.token();
            String host = settings.tokenHost();
            if (token.isEmpty() || host.isEmpty()) {
                linkStatus = "Hi Rokid 승인이 필요합니다 (시세는 아래 미리보기에서 확인 가능)";
            } else {
                link.start(token, host, settings.autoReopen(), settings.claudeEnabled());
            }

            if (fetchTask != null) {
                fetchTask.cancel(false);
            }
            if (rotateTask != null) {
                rotateTask.cancel(false);
            }
            if (claudeTask != null) {
                claudeTask.cancel(false);
            }
            claudeTask = exec.scheduleWithFixedDelay(this::claudeTick, 1, 1, TimeUnit.SECONDS);
            fetchTask = exec.scheduleWithFixedDelay(this::fetchAll, 0, intervalSec,
                    TimeUnit.SECONDS);
            rotateTask = exec.scheduleWithFixedDelay(this::rotate, rotateSec, rotateSec,
                    TimeUnit.SECONDS);
        } catch (RuntimeException e) {
            Log.e(TAG, "reload failed", e);
            dataStatus = "설정 적용 실패: " + e.getMessage();
        }
    }

    private void fetchAll() {
        try {
            if (instruments.isEmpty()) {
                dataStatus = "종목 목록이 비어 있습니다";
                render();
                return;
            }
            int ok = 0;
            String error = null;
            for (Instrument inst : instruments) {
                try {
                    QuoteSource source = inst.symbol.startsWith(BybitSource.PREFIX) ? bybit : yahoo;
                    quotes.put(inst.key(), source.fetch(inst));
                    ok++;
                } catch (Exception e) {
                    error = inst.label + ": " + e.getMessage();
                }
            }
            long now = System.currentTimeMillis();
            if (ok > 0) {
                lastOkMs = now;
            }
            if (error == null) {
                dataStatus = "시세 " + ok + "종목 수신";
            } else {
                dataStatus = "시세 " + ok + "/" + instruments.size() + "종목 수신 — " + error;
            }
            render();
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.notify(NOTIFICATION_ID, buildNotification());
        } catch (Throwable t) {
            // 주기 작업이 예외로 죽으면 다시 돌지 않으므로 여기서 모두 잡는다.
            Log.e(TAG, "fetch failed", t);
            dataStatus = "시세 갱신 오류: " + t.getMessage();
        }
    }

    private void rotate() {
        try {
            pageIndex++;
            render();
        } catch (Throwable t) {
            Log.e(TAG, "rotate failed", t);
        }
    }

    private void runOnExec(Runnable r) {
        ScheduledExecutorService e = exec;
        if (e != null && !e.isShutdown()) {
            try {
                e.execute(r);
            } catch (RuntimeException ignored) {
                // 중지되는 순간에 들어온 요청은 버린다
            }
        }
    }

    private void renderSafely() {
        try {
            render();
        } catch (Throwable t) {
            Log.e(TAG, "render failed", t);
        }
    }

    // ---------- Claude 대화 ----------

    /** 안경 AI 버튼: 대화 중이 아니면 시작하고, 대화 중이면 끝낸다. */
    private void toggleClaude() {
        try {
            if (!settings.claudeEnabled()) {
                claudeStatus = "Claude 호출이 꺼져 있습니다";
                return;
            }
            if (!ClaudeSession.idle()) {
                ClaudeRelayService.endSession("AI 버튼으로 대화를 끝냈습니다");
                return;
            }
            String error = ClaudeRelayService.startSession(this, settings.claudeClickVoice());
            if (error != null) {
                ClaudeSession.note = error;
                // 안경에도 이유를 잠깐 보여 준다.
                link.show(Page.text("Claude", error), cfg);
            }
        } catch (Throwable t) {
            Log.e(TAG, "toggleClaude failed", t);
        }
    }

    /** 1초마다: 답변 쪽 넘김을 반영하고, 너무 오래 조용하면 대화를 끝낸다. */
    private void claudeTick() {
        try {
            claudeStatus = ClaudeSession.note;
            ClaudeSession.Snapshot s = ClaudeSession.snapshot();
            if (s.state == ClaudeSession.IDLE) {
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (s.state == ClaudeSession.OPENING && now - s.armedAt > 15000) {
                ClaudeRelayService.endSession("Claude 화면이 열리지 않았습니다 — 폰 잠금과 기본 디지털 비서 설정을 확인하세요");
                return;
            }
            int autoEnd = settings.claudeAutoEndSec();
            if (s.state == ClaudeSession.ACTIVE && autoEnd > 0) {
                int pages = BoardRenderer.chunks(s.text, settings.claudeChars()).size();
                long readingMs = 3000L + (pages - 1) * settings.claudePageSec() * 1000L;
                if (now - s.lastChangeAt > readingMs + autoEnd * 1000L) {
                    ClaudeRelayService.endSession("조용해서 대화를 자동으로 끝냈습니다");
                    return;
                }
            }
            render();
        } catch (Throwable t) {
            Log.e(TAG, "claudeTick failed", t);
        }
    }

    /** 대화 중일 때 안경에 띄울 화면. 대화 중이 아니면 null. */
    private Page claudePage() {
        ClaudeSession.Snapshot s = ClaudeSession.snapshot();
        if (s.state == ClaudeSession.IDLE) {
            return null;
        }
        if (s.state == ClaudeSession.OPENING) {
            return Page.text("Claude", "Claude 여는 중…");
        }
        if (s.text.isEmpty()) {
            return Page.text("Claude", "듣는 중 — 말씀하세요");
        }
        List<String> chunks = BoardRenderer.chunks(s.text, settings.claudeChars());
        long quiet = SystemClock.elapsedRealtime() - s.lastChangeAt;
        int idx;
        if (quiet < 3000 || chunks.size() == 1) {
            // 글자가 계속 늘어나는 동안에는 맨 끝 쪽을 따라간다.
            idx = chunks.size() - 1;
        } else {
            // 멈춘 뒤에는 처음부터 한 쪽씩 넘긴다.
            idx = (int) Math.min(chunks.size() - 1,
                    (quiet - 3000) / (settings.claudePageSec() * 1000L));
        }
        String head = chunks.size() > 1 ? "Claude " + (idx + 1) + "/" + chunks.size() : "Claude";
        return Page.text(head, chunks.get(idx));
    }

    private void render() {
        Page claude = claudePage();
        if (claude != null) {
            preview = claude.preview();
            link.show(claude, cfg);
            return;
        }
        List<Quote> ordered = new ArrayList<>();
        for (Instrument inst : instruments) {
            Quote q = quotes.get(inst.key());
            if (q != null) {
                ordered.add(q);
            }
        }
        long now = System.currentTimeMillis();
        boolean stale = lastOkMs > 0 && now - lastOkMs > Math.max(3L * intervalSec, 120L) * 1000L;
        List<Page> pages = BoardRenderer.pages(cfg, ordered, lastOkMs > 0 ? lastOkMs : now, stale);
        Page page;
        if (pages.isEmpty()) {
            page = BoardRenderer.messagePage("시세 불러오는 중…");
        } else {
            pageIndex = Math.floorMod(pageIndex, pages.size());
            page = pages.get(pageIndex);
        }
        preview = page.preview();
        if (!ordered.isEmpty()) {
            Quote q = ordered.get(0);
            summary = q.inst.label + " " + BoardRenderer.num(q.price, q.inst.decimals)
                    + (q.hasChange() ? " " + BoardRenderer.pct(q.changePct()) : "");
        }
        link.show(page, cfg);
    }

    // ---------- 알림 ----------

    private void createChannel() {
        NotificationChannel ch = new NotificationChannel(CHANNEL, "시세판 실행",
                NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    private Notification buildNotification() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), flags);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, TickerService.class).setAction(ACTION_STOP), flags);
        PendingIntent reshow = PendingIntent.getService(this, 2,
                new Intent(this, TickerService.class).setAction(ACTION_RESHOW), flags);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("글래스 시세판 실행 중")
                .setContentText(summary)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder((Icon) null, "중지", stop).build())
                .addAction(new Notification.Action.Builder((Icon) null, "안경에 다시 띄우기",
                        reshow).build())
                .build();
    }
}
