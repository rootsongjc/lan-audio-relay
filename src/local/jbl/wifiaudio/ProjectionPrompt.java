package local.jbl.wifiaudio;

import android.content.Intent;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;

final class ProjectionPrompt {
    private ProjectionPrompt() {}

    static boolean supportsDefaultDisplay() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE;
    }

    static Intent createIntent(MediaProjectionManager manager, boolean defaultDisplay) {
        if (defaultDisplay && supportsDefaultDisplay()) {
            return manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay());
        }
        return manager.createScreenCaptureIntent();
    }
}
