package app.glassticker;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * 보이지 않는 징검다리 화면. 폰의 "기본 디지털 비서"를 여는 공개 API(showAssist)가
 * 화면(Activity)에서만 호출되기 때문에, 잠깐 떴다가 비서를 부르고 바로 사라진다.
 * 기본 비서가 Claude 로 설정돼 있을 때 Claude 가 열린다.
 */
public final class AssistTrampolineActivity extends Activity {

    private boolean done;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (done) {
            finish();
            return;
        }
        done = true;
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            boolean shown = false;
            try {
                shown = showAssist(null);
            } catch (RuntimeException ignored) {
                // 아래에서 다른 방법으로 다시 시도한다
            }
            if (!shown) {
                ClaudeRelayService.directLaunch(getApplicationContext());
            }
            finish();
        }, 150);
    }
}
