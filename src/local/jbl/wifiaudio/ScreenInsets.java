package local.jbl.wifiaudio;

import android.graphics.Color;
import android.graphics.Insets;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;

final class ScreenInsets {
    // Call after setContentView has installed the decor. Theme attributes set the bar icon contrast.
    @SuppressWarnings("deprecation")
    static void apply(Window window, View content) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;

        content.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets system = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(system.left, system.top, system.right, system.bottom);
            return WindowInsets.CONSUMED;
        });
        window.setDecorFitsSystemWindows(false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        // A not-yet-attached root gets its initial insets from the window on attachment.
        if (content.isAttachedToWindow()) content.requestApplyInsets();
    }

    private ScreenInsets() { }
}
