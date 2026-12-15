package app.glassticker;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import com.rokid.sprite.aiapp.externalapp.IAiEventCallback;
import com.rokid.sprite.aiapp.externalapp.ICustomViewCallback;
import com.rokid.sprite.aiapp.externalapp.IDeviceStatusCallback;
import com.rokid.sprite.aiapp.externalapp.IMediaStreamService;

/**
 * Hi Rokid 의 외부 앱 서비스에 바인드해서 안경에 커스텀 뷰(시세판)를 띄우고 갱신한다.
 *
 * 흐름: bindService(토큰) → 안경 블루투스 연결 확인 → openCustomView(전체 JSON)
 *       → 이후 updateCustomView(바뀐 글자만).
 * 모든 상태는 전용 스레드(h) 한 곳에서만 만진다. Binder/메인 스레드 콜백은 전부 h 로 넘긴다.
 */
final class GlassesLink {

    interface Listener {
        void onLinkStatus(String status);

        /** Claude 호출 모드에서 안경의 AI 버튼이 눌렸을 때. */
        void onAiKey();
    }

    private static final String TAG = "GlassTicker";
    private static final long OPEN_TIMEOUT_MS = 8000;
    private static final long AI_HOLD_MS = 30000;
    private static final long VERIFY_EVERY_MS = 30000;

    private final Context ctx;
    private final Listener listener;
    private final HandlerThread thread = new HandlerThread("glasses-link");
    private final Handler h;

    private String token = "";
    private String host = "";
    private boolean autoReopen;
    /** true 면 안경 AI 버튼을 로키드 기본 비서 대신 Claude 호출에 쓴다. */
    private boolean claudeMode;
    private long lastAiKeyAt;

    private IMediaStreamService svc;
    private boolean bound;
    private boolean stopped = true;
    private boolean glassOn;
    private boolean viewOpen;
    private boolean opening;
    private boolean selfClosing;
    private boolean dismissed;
    private boolean aiActive;
    private long openingSince;
    private long lastAiAt;
    private long lastVerifyAt;
    private long dismissedAt;
    private int rebindDelayMs = 3000;

    private Config cfg;
    private Page latest;
    private Page sent;
    private Page openPage;
    private String lastStatus = "";

    private final Runnable syncR = this::sync;
    private final Runnable bindR = this::bind;

    GlassesLink(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
        thread.start();
        h = new Handler(thread.getLooper());
    }

    // ---------- 서비스에서 부르는 진입점 (어느 스레드에서나 호출 가능) ----------

    void start(String token, String host, boolean autoReopen, boolean claudeMode) {
        h.post(() -> {
            boolean changed = !token.equals(this.token) || !host.equals(this.host);
            this.token = token;
            this.host = host;
            this.autoReopen = autoReopen;
            if (this.claudeMode != claudeMode) {
                this.claudeMode = claudeMode;
                applyAiKeyMode(claudeMode);
            }
            if (changed && bound) {
                dropBinding();
            }
            stopped = false;
            dismissed = false;
            rebindDelayMs = 3000;
            h.removeCallbacks(bindR);
            bind();
        });
    }

    /** 최신 화면을 넘긴다. 연결돼 있으면 바로 안경에 반영한다. */
    void show(Page page, Config config) {
        h.post(() -> {
            boolean layoutChanged = cfg != null && !cfg.sameLayout(config);
            cfg = config;
            latest = page;
            if (layoutChanged && viewOpen) {
                reopen();
            } else {
                sync();
            }
        });
    }

    /** 안경에서 화면을 닫은 뒤 폰에서 "다시 띄우기"를 눌렀을 때. */
    void reshow() {
        h.post(() -> {
            dismissed = false;
            aiActive = false;
            sync();
        });
    }

    void stop() {
        h.post(() -> {
            stopped = true;
            h.removeCallbacksAndMessages(null);
            if (svc != null && viewOpen) {
                selfClosing = true;
                try {
                    svc.closeCustomView();
                } catch (Exception e) {
                    Log.w(TAG, "closeCustomView failed", e);
                }
            }
            applyAiKeyMode(false);
            dropBinding();
            thread.quitSafely();
        });
    }

    // ---------- 바인딩 ----------

    private void bind() {
        if (stopped || bound) {
            return;
        }
        if (token.isEmpty() || host.isEmpty()) {
            status("Hi Rokid 승인이 필요합니다");
            return;
        }
        Intent intent = new Intent(RokidHost.ACTION_SERVICE)
                .setPackage(host)
                .putExtra(RokidHost.EXTRA_AUTH_TOKEN, token)
                .putExtra(RokidHost.EXTRA_AUTH_PACKAGE, ctx.getPackageName());
        boolean ok;
        try {
            ok = ctx.bindService(intent, conn, Context.BIND_AUTO_CREATE);
        } catch (RuntimeException e) {
            Log.w(TAG, "bindService failed", e);
            ok = false;
        }
        if (ok) {
            bound = true;
            status("Hi Rokid 서비스에 연결하는 중…");
        } else {
            try {
                ctx.unbindService(conn);
            } catch (RuntimeException ignored) {
                // 바인딩이 만들어지지 않았으면 예외가 난다. 무시해도 된다.
            }
            status("Hi Rokid 서비스 연결 실패 — 승인을 다시 받아 보세요");
            scheduleRebind();
        }
    }

    /** 안경 AI 버튼을 눌렀을 때 로키드 기본 비서가 뜨지 않게 막거나(true) 원래대로 돌린다(false). */
    private void applyAiKeyMode(boolean intercept) {
        if (svc == null) {
            return;
        }
        try {
            svc.interruptAiWake(intercept);
        } catch (Exception e) {
            Log.w(TAG, "interruptAiWake failed", e);
        }
    }

    private void scheduleRebind() {
        if (stopped) {
            return;
        }
        h.removeCallbacks(bindR);
        h.postDelayed(bindR, rebindDelayMs);
        rebindDelayMs = Math.min(rebindDelayMs * 2, 60000);
    }

    private void dropBinding() {
        IMediaStreamService s = svc;
        svc = null;
        if (s != null) {
            try {
                s.unregisterCustomViewCallback(viewCb);
                s.unregisterDeviceStatusCallback(deviceCb);
                s.unregistAiEventCallback(aiCb);
            } catch (Exception e) {
                Log.w(TAG, "unregister failed", e);
            }
        }
        if (bound) {
            try {
                ctx.unbindService(conn);
            } catch (RuntimeException ignored) {
                // 이미 끊긴 경우
            }
            bound = false;
        }
        glassOn = false;
        viewOpen = false;
        opening = false;
        sent = null;
    }

    private void onLost(String why) {
        if (stopped) {
            return;
        }
        Log.w(TAG, "link lost: " + why);
        dropBinding();
        status("Hi Rokid 연결 끊김 (" + why + ") — 다시 연결 시도 중");
        scheduleRebind();
    }

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            h.post(() -> onBound(binder));
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            h.post(() -> onLost("서비스 종료"));
        }

        @Override
        public void onBindingDied(ComponentName name) {
            h.post(() -> onLost("바인딩 종료"));
        }

        @Override
        public void onNullBinding(ComponentName name) {
            h.post(() -> onLost("연결 거부 — 승인이 만료됐을 수 있음"));
        }
    };

    private void onBound(IBinder binder) {
        if (stopped || !bound) {
            return;
        }
        try {
            svc = IMediaStreamService.Stub.asInterface(binder);
            svc.registerDeviceStatusCallback(deviceCb);
            svc.registerCustomViewCallback(viewCb);
            svc.registAiEventCallback(aiCb);
            glassOn = svc.isDeviceConnected();
            rebindDelayMs = 3000;
            if (claudeMode) {
                applyAiKeyMode(true);
            }
            Log.i(TAG, "bound, glassOn=" + glassOn);
            if (svc.isCustomViewOpened()) {
                // 이전 실행에서 열어 둔 화면이 남아 있으면 닫고 새로 연다.
                viewOpen = true;
                reopen();
            } else {
                sync();
            }
        } catch (Exception e) {
            onLost("초기화 오류: " + e.getMessage());
        }
    }

    // ---------- 화면 열기 / 갱신 ----------

    private void sync() {
        h.removeCallbacks(syncR);
        if (stopped || svc == null || selfClosing) {
            return;
        }
        if (!glassOn) {
            status("안경 연결 대기 중 — Hi Rokid 앱에서 안경이 연결돼 있는지 확인하세요");
            return;
        }
        if (latest == null || cfg == null) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (aiActive && now - lastAiAt > AI_HOLD_MS) {
            aiActive = false;
        }
        if (aiActive) {
            status("안경 AI 비서 사용 중 — 끝나면 시세판으로 돌아옵니다");
            h.postDelayed(syncR, 5000);
            return;
        }
        if (dismissed) {
            status("안경에서 화면을 닫았습니다 — '안경에 다시 띄우기'를 누르면 돌아옵니다");
            return;
        }
        try {
            if (viewOpen && openPage != null && openPage.kind != latest.kind) {
                // 시세판 ↔ Claude 답변: 레이아웃이 달라서 닫았다가 새로 연다.
                reopen();
                return;
            }
            if (!viewOpen) {
                if (opening) {
                    if (now - openingSince < OPEN_TIMEOUT_MS) {
                        return;
                    }
                    // 열림 콜백이 안 온 경우: 실제로 열렸는지 직접 물어본다.
                    opening = false;
                    if (svc.isCustomViewOpened()) {
                        markOpened();
                        return;
                    }
                }
                Page p = latest;
                if (svc.openCustomView(BoardRenderer.openJson(cfg, p))) {
                    opening = true;
                    openingSince = now;
                    openPage = p;
                    status("안경에 시세판을 여는 중…");
                    h.postDelayed(syncR, OPEN_TIMEOUT_MS + 500);
                } else {
                    status("시세판 열기 실패 — 10초 뒤 다시 시도합니다");
                    h.postDelayed(syncR, 10000);
                }
                return;
            }

            if (now - lastVerifyAt > VERIFY_EVERY_MS) {
                lastVerifyAt = now;
                if (!svc.isCustomViewOpened()) {
                    onViewClosed();
                    return;
                }
            }
            String update = BoardRenderer.updateJson(sent, latest);
            if (update != null) {
                if (svc.updateCustomView(update)) {
                    sent = latest;
                } else {
                    sent = null;
                    lastVerifyAt = 0;
                }
            }
            status("안경에 표시 중");
        } catch (Exception e) {
            onLost("호출 오류: " + e.getMessage());
        }
    }

    private void markOpened() {
        viewOpen = true;
        opening = false;
        sent = openPage;
        lastVerifyAt = SystemClock.elapsedRealtime();
        sync();
    }

    /** 레이아웃 설정이 바뀌었거나 남아 있던 화면을 정리할 때: 닫았다가 새로 연다. */
    private void reopen() {
        if (svc == null) {
            return;
        }
        selfClosing = true;
        try {
            svc.closeCustomView();
        } catch (Exception e) {
            Log.w(TAG, "closeCustomView failed", e);
        }
        h.postDelayed(() -> {
            selfClosing = false;
            viewOpen = false;
            opening = false;
            sent = null;
            sync();
        }, 800);
    }

    private void onViewClosed() {
        viewOpen = false;
        opening = false;
        sent = null;
        if (selfClosing || stopped) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        boolean aiRecent = aiActive || now - lastAiAt < 15000;
        if (!aiRecent && !autoReopen) {
            // AI 비서 때문이 아니라면 사용자가 안경에서 직접 닫은 것으로 보고 존중한다.
            dismissed = true;
            dismissedAt = now;
        }
        h.postDelayed(syncR, 1500);
    }

    // ---------- Hi Rokid → 앱 콜백 (Binder 스레드에서 온다) ----------
    // SDK 버전에 따라 메서드 구성이 조금 달라도 컴파일되도록 @Override 는 붙이지 않는다.

    private final ICustomViewCallback.Stub viewCb = new ICustomViewCallback.Stub() {
        public void onCustomViewOpened() {
            h.post(() -> {
                if (!stopped && !selfClosing) {
                    markOpened();
                }
            });
        }

        public void onCustomViewUpdated() {
        }

        public void onCustomViewClosed() {
            h.post(GlassesLink.this::onViewClosed);
        }

        public void onCustomViewIconsSent() {
        }

        public void onCustomViewError(int code, String msg) {
            h.post(() -> {
                Log.w(TAG, "custom view error " + code + " " + msg);
                opening = false;
                status("안경 화면 오류 " + code + (msg == null ? "" : " " + msg)
                        + " — 10초 뒤 다시 시도합니다");
                h.removeCallbacks(syncR);
                h.postDelayed(syncR, 10000);
            });
        }
    };

    private final IDeviceStatusCallback.Stub deviceCb = new IDeviceStatusCallback.Stub() {
        public void onDeviceConnectChanged(boolean connected) {
            h.post(() -> {
                glassOn = connected;
                if (!connected) {
                    viewOpen = false;
                    opening = false;
                    sent = null;
                }
                sync();
            });
        }

        public void onDeviceInfoNotifiy(String infoJson) {
        }

        public void onWearingStatusNotify(boolean wearing) {
            h.post(() -> {
                if (wearing && dismissed) {
                    // 안경을 다시 쓰면 시세판도 다시 띄운다.
                    dismissed = false;
                    sync();
                }
            });
        }

        public void onCurrentScenesNotify(String scenesJson) {
        }
    };

    private final IAiEventCallback.Stub aiCb = new IAiEventCallback.Stub() {
        public void onAiKeyDown() {
            h.post(() -> {
                lastAiAt = SystemClock.elapsedRealtime();
                if (claudeMode) {
                    if (dismissed && lastAiAt - dismissedAt < 3000) {
                        dismissed = false;
                    }
                    // 버튼 하나에 신호가 여러 번 올 수 있어 1.5초 안의 반복은 무시한다.
                    if (lastAiAt - lastAiKeyAt > 1500) {
                        lastAiKeyAt = lastAiAt;
                        dismissed = false;
                        listener.onAiKey();
                    }
                    return;
                }
                aiActive = true;
                if (dismissed && lastAiAt - dismissedAt < 3000) {
                    // 방금 닫힌 건 사용자가 아니라 AI 비서 호출 때문이었다.
                    dismissed = false;
                }
            });
        }

        public void onAiKeyUp() {
            h.post(() -> lastAiAt = SystemClock.elapsedRealtime());
        }

        public void onAiExit() {
            h.post(() -> {
                aiActive = false;
                lastAiAt = SystemClock.elapsedRealtime();
                // 비서 화면이 걷힌 뒤 시세판이 남아 있는지 확인하고, 글자를 통째로 다시 보낸다.
                sent = null;
                lastVerifyAt = 0;
                h.removeCallbacks(syncR);
                h.postDelayed(syncR, 1200);
            });
        }

        public void onInterruptAiWake(boolean interrupted) {
        }

        public void onGlassAppResumeChange(String from, String to) {
        }
    };

    private void status(String s) {
        if (!s.equals(lastStatus)) {
            lastStatus = s;
            listener.onLinkStatus(s);
        }
    }
}
