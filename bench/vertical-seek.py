#!/usr/bin/env python3
"""Host fixture for production SeekBar arbitration and its quarter-turn geometry."""
from pathlib import Path
import subprocess
import tempfile
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
sources = root / "src/local/jbl/wifiaudio"
activity = (sources / "MainActivity.java").read_text()
assert '"开始投放"' in activity and '"停止投放"' in activity
assert "setCompoundDrawablesRelativeWithIntrinsicBounds" in activity
assert "new FrameLayout.LayoutParams(dp(168), dp(68), Gravity.CENTER)" in activity

key = "{http://schemas.android.com/apk/res/android}"
for name, path in [("remote_play", "M7,4L21,12L7,20Z"), ("remote_stop", "M6,6L18,6L18,18L6,18Z")]:
    vector = ET.parse(root / f"res/drawable/{name}.xml").getroot()
    assert vector.find("path").get(key + "pathData") == path
    assert vector.find("path").get(key + "fillColor") == "@color/remote_action_glyph"
    assert int(vector.get(key + "width")[:-2]) >= 24

fixtures = {
    "android/content/Context.java": """package android.content; public class Context { }""",
    "android/view/ViewParent.java": """package android.view;
public interface ViewParent { void requestDisallowInterceptTouchEvent(boolean disallow); }""",
    "android/view/View.java": """package android.view;
public class View { public static final int LAYOUT_DIRECTION_LTR = 0; }""",
    "android/view/KeyEvent.java": """package android.view;
public class KeyEvent { public static final int KEYCODE_DPAD_UP=19, KEYCODE_DPAD_DOWN=20, KEYCODE_PLUS=81, KEYCODE_MINUS=69; }""",
    "android/view/MotionEvent.java": """package android.view;
public class MotionEvent {
    public static final int ACTION_DOWN=0, ACTION_UP=1, ACTION_MOVE=2, ACTION_CANCEL=3;
    public final int action;
    public final float x;
    public MotionEvent(int action, float x) { this.action=action; this.x=x; }
    public int getActionMasked() { return action; }
}""",
    "android/widget/SeekBar.java": """package android.widget;
import android.content.Context;
import android.view.*;
public class SeekBar extends View {
    public int layoutDirection=-1, lastKey;
    public boolean enabled=true;
    public float rotation, lastX;
    public ViewParent parent;
    public SeekBar(Context context) {}
    public void setLayoutDirection(int value) { layoutDirection=value; }
    public void setRotation(float value) { rotation=value; }
    public boolean isEnabled() { return enabled; }
    public ViewParent getParent() { return parent; }
    public boolean onTouchEvent(MotionEvent event) { lastX=event.x; return enabled; }
    public boolean onKeyDown(int keyCode, KeyEvent event) { lastKey=keyCode; return true; }
}""",
    "local/jbl/wifiaudio/VerticalFixture.java": """package local.jbl.wifiaudio;
import android.content.Context;
import android.view.*;
import java.util.ArrayList;
import static android.view.MotionEvent.*;

public final class VerticalFixture {
    private static void require(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        VerticalVolumeSeekBar slider = new VerticalVolumeSeekBar(new Context());
        require(slider.rotation == -90f && slider.layoutDirection == View.LAYOUT_DIRECTION_LTR);
        var locks = new ArrayList<Boolean>();
        slider.parent=locks::add;
        VolumeSlider.Range grid=VolumeSlider.Range.verified(3,15,3);
        VolumeSlider state=new VolumeSlider();
        state.reset(grid,9);
        state.beginTouch();
        slider.onTouchEvent(new MotionEvent(ACTION_DOWN,84));
        require(locks.equals(java.util.List.of(true)));
        // Inverse rotation about the slot center maps physical y to the native horizontal x.
        float upper=84+(84-16);
        float lower=84+(84-152);
        slider.onTouchEvent(new MotionEvent(ACTION_MOVE,lower));
        state.advancePreview(index(grid,slider.lastX),true);
        require(state.preview()==3 && state.confirmPreview()==null);
        slider.onTouchEvent(new MotionEvent(ACTION_MOVE,upper));
        state.advancePreview(index(grid,slider.lastX),true);
        require(state.preview()==15);
        slider.onTouchEvent(new MotionEvent(ACTION_UP,upper));
        require(locks.equals(java.util.List.of(true,false)));
        require(state.releaseTouch()==15 && state.releaseTouch()==null);
        locks.clear();
        slider.onTouchEvent(new MotionEvent(ACTION_DOWN,84));
        slider.onTouchEvent(new MotionEvent(ACTION_CANCEL,84));
        require(locks.equals(java.util.List.of(true,false)));
        locks.clear();
        slider.enabled=false;
        slider.onTouchEvent(new MotionEvent(ACTION_DOWN,84));
        require(locks.isEmpty());
        slider.onKeyDown(KeyEvent.KEYCODE_DPAD_UP,new KeyEvent());
        require(slider.lastKey==KeyEvent.KEYCODE_PLUS);
        slider.onKeyDown(KeyEvent.KEYCODE_DPAD_DOWN,new KeyEvent());
        require(slider.lastKey==KeyEvent.KEYCODE_MINUS);
        System.out.println("Action vectors and labels, vertical direction, keyboard direction, scroll lock, and one-shot release passed.");
    }
    static int index(VolumeSlider.Range grid,float x) {
        return Math.round(grid.lastIndex() * (x-16)/136);
    }
}
""",
}
with tempfile.TemporaryDirectory() as folder:
    work = Path(folder)
    files = []
    for name, code in fixtures.items():
        file = work / name
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(code)
        files.append(str(file))
    real = [str(sources / name) for name in ("VerticalVolumeSeekBar.java", "VolumeSlider.java")]
    subprocess.run(["javac", "-d", folder, *real, *files], check=True)
    subprocess.run(["java", "-cp", folder, "local.jbl.wifiaudio.VerticalFixture"], check=True)
