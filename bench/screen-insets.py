#!/usr/bin/env python3
"""Exercise production insets code on host stubs for pre-30, detached, and attached views."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
source = root / "src/local/jbl/wifiaudio"
activity = (source / "MainActivity.java").read_text()
assert activity.index("setContentView(scroll);") < activity.index("ScreenInsets.apply(getWindow(), scroll);")
assert "getInsetsController(" not in activity

fixtures = {
    "android/graphics/Color.java": """
package android.graphics;
public final class Color { public static final int TRANSPARENT = 0; }
""",
    "android/graphics/Insets.java": """
package android.graphics;
public final class Insets { public final int left=9, top=27, right=11, bottom=36; }
""",
    "android/os/Build.java": """
package android.os;
public class Build {
    public static class VERSION { public static int SDK_INT; }
    public static class VERSION_CODES { public static final int R=30; }
}
""",
    "android/view/View.java": """
package android.view;
public class View {
    public interface OnApplyWindowInsetsListener { WindowInsets apply(View v, WindowInsets insets); }
    public OnApplyWindowInsetsListener listener;
    public boolean attached;
    public int requests;
    public int[] padding;
    public void setOnApplyWindowInsetsListener(OnApplyWindowInsetsListener value) { listener=value; }
    public boolean isAttachedToWindow() { return attached; }
    public void requestApplyInsets() {
        if (!attached || listener == null) throw new AssertionError("Unexpected insets request");
        requests++;
    }
    public void setPadding(int left,int top,int right,int bottom) { padding=new int[]{left,top,right,bottom}; }
}
""",
    "android/view/Window.java": """
package android.view;
public class Window {
    public boolean contentInstalled;
    public int calls;
    public void setDecorFitsSystemWindows(boolean fit) { record(!fit); }
    public void setStatusBarColor(int color) { record(color==0); }
    public void setNavigationBarColor(int color) { record(color==0); }
    private void record(boolean valid) {
        if (!contentInstalled || !valid) throw new AssertionError("Window called before decor installation");
        calls++;
    }
}
""",
    "android/view/WindowInsets.java": """
package android.view;
import android.graphics.Insets;
public class WindowInsets {
    public static final WindowInsets CONSUMED=new WindowInsets();
    public static class Type {
        public static int systemBars() { return 1; }
        public static int displayCutout() { return 2; }
    }
    public Insets getInsets(int flags) {
        if (flags != 3) throw new AssertionError("Wrong inset types");
        return new Insets();
    }
}
""",
    "local/jbl/wifiaudio/InsetsFixture.java": """
package local.jbl.wifiaudio;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import java.util.Arrays;

public final class InsetsFixture {
    public static void main(String[] args) {
        Build.VERSION.SDK_INT=29;
        Window legacy = new Window();
        View legacyView = new View();
        ScreenInsets.apply(legacy, legacyView);
        check(legacy.calls==0 && legacyView.listener==null, "Legacy untouched");

        for (int api : new int[]{30, 35}) {
            Build.VERSION.SDK_INT=api;
            for (boolean attached : new boolean[]{false,true}) {
                Window window = new Window();
                window.contentInstalled = true;
                View view = new View();
                view.attached = attached;
                ScreenInsets.apply(window, view);
                check(window.calls==3, "Window setup");
                check(view.requests==(attached ? 1 : 0), "Only request insets on attached root");
                view.attached=true;
                check(view.listener.apply(view,new WindowInsets())==WindowInsets.CONSUMED, "Insets consumed");
                check(Arrays.equals(view.padding,new int[]{9,27,11,36}), "All inset edges padded");
                view.listener.apply(view,new WindowInsets());
                check(Arrays.equals(view.padding,new int[]{9,27,11,36}), "No repeated padding accumulation");
            }
        }
        System.out.println("Layout installed before insets; API 29 fallback and API 30/35 attach cases passed.");
    }
    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
""",
}
with tempfile.TemporaryDirectory() as temp:
    work = Path(temp)
    files = []
    for name, code in fixtures.items():
        path = work / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(code)
        files.append(str(path))
    subprocess.run(["javac", "-d", temp, str(source / "ScreenInsets.java"), *files], check=True)
    subprocess.run(["java", "-cp", temp, "local.jbl.wifiaudio.InsetsFixture"], check=True)
