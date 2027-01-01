package local.jbl.wifiaudio;

import android.content.SharedPreferences;
import android.content.pm.PackageManager;

final class AppleMusicCompatibility {
    private static final String KEY = "appleUidGroup";

    static boolean available(PackageManager manager, String source) {
        if (!SourceCapture.APPLE_MUSIC.equals(source)) return false;
        try {
            return SourceCapture.resolve(manager, source, true).capturesUidGroup();
        } catch (RuntimeException error) {
            return false;
        }
    }

    static boolean preferred(SharedPreferences preferences) { return preferences.getBoolean(KEY, true); }

    static void setPreferred(SharedPreferences preferences, boolean enabled) {
        preferences.edit().putBoolean(KEY, enabled).apply();
    }

    private AppleMusicCompatibility() { }
}
