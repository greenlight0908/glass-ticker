package app.glassticker;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.util.Log;

/**
 * 폰의 Hi Rokid 앱(안경과의 블루투스 연결을 쥐고 있는 공식 앱)을 찾고, 승인 토큰을 받는다.
 *
 * 공식 CXR-L SDK 의 상위 API 는 구버전에서 중국판 패키지만 바라보기 때문에,
 * 글로벌판에서도 동작하도록 같은 인텐트 규약을 직접 쓴다
 * (오픈소스 CxrGlobal / AssistBridge 프로젝트가 글로벌판 실기기에서 확인한 방식).
 */
final class RokidHost {
    static final String GLOBAL = "com.rokid.sprite.global.aiapp";
    static final String CHINA = "com.rokid.sprite.aiapp";

    static final String ACTION_AUTH = "com.rokid.sprite.aiapp.externalapp.AUTHORIZATION";
    static final String AUTH_ACTIVITY =
            "com.rokid.sprite.aiapp.externalapp.auth.AuthorizationActivity";
    static final String ACTION_SERVICE = "com.rokid.sprite.aiapp.externalapp.MEDIA_STREAM_SERVICE";
    static final String EXTRA_AUTH_RESULT = "auth_result";
    static final String EXTRA_AUTH_TOKEN = "auth_token";
    static final String EXTRA_AUTH_PACKAGE = "auth_package";
    static final int AUTH_RESULT_SUCCESS = 2001;

    static final int REQUEST_AUTH = 8301;
    private static final String TAG = "GlassTicker";

    private RokidHost() {
    }

    static boolean installed(Context ctx, String pkg) {
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** 설정값(auto / 패키지명)에 따라 실제로 쓸 Hi Rokid 패키지. 없으면 null. */
    static String resolve(Context ctx, String choice) {
        if (GLOBAL.equals(choice) || CHINA.equals(choice)) {
            return installed(ctx, choice) ? choice : null;
        }
        if (installed(ctx, GLOBAL)) {
            return GLOBAL;
        }
        if (installed(ctx, CHINA)) {
            return CHINA;
        }
        return null;
    }

    /** Hi Rokid 의 승인 화면을 띄운다. 결과는 Activity.onActivityResult 로 온다. */
    @SuppressWarnings("deprecation")
    static boolean requestAuthorization(Activity activity, String host) {
        try {
            Intent explicit = new Intent().setComponent(new ComponentName(host, AUTH_ACTIVITY));
            activity.startActivityForResult(explicit, REQUEST_AUTH);
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "explicit auth intent failed, trying action", e);
        }
        try {
            Intent byAction = new Intent(ACTION_AUTH).setPackage(host);
            activity.startActivityForResult(byAction, REQUEST_AUTH);
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "auth intent failed", e);
            return false;
        }
    }

    /** 승인 결과에서 토큰을 꺼낸다. 실패·취소면 빈 문자열. */
    static String parseToken(int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            return "";
        }
        if (data.getIntExtra(EXTRA_AUTH_RESULT, -1) != AUTH_RESULT_SUCCESS) {
            return "";
        }
        String token = data.getStringExtra(EXTRA_AUTH_TOKEN);
        return token == null ? "" : token;
    }
}
