package local.jbl.wifiaudio;

import android.content.Context;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.widget.SeekBar;

/** Keeps native range accessibility and turns its touch coordinates upward. */
final class VerticalVolumeSeekBar extends SeekBar {
    VerticalVolumeSeekBar(Context context) {
        super(context);
        setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        setRotation(-90f);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        ViewParent parent = getParent();
        if (parent == null) return super.onTouchEvent(event);
        if (action == MotionEvent.ACTION_DOWN && isEnabled()) {
            // Claim this dedicated vertical touch target before the outer ScrollView catches a move.
            parent.requestDisallowInterceptTouchEvent(true);
        }
        try {
            return super.onTouchEvent(event);
        } finally {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                parent.requestDisallowInterceptTouchEvent(false);
            }
        }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) keyCode = KeyEvent.KEYCODE_PLUS;
        else if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) keyCode = KeyEvent.KEYCODE_MINUS;
        return super.onKeyDown(keyCode, event);
    }
}
