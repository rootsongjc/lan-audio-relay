"""Host-only check of the projection intent selection using Android API stubs."""

import subprocess
import tempfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "src/local/jbl/wifiaudio"
STUBS = {
    "android/content/Intent.java": """
        package android.content;
        public class Intent {}
    """,
    "android/os/Build.java": """
        package android.os;
        public class Build {
            public static class VERSION { public static int SDK_INT; }
            public static class VERSION_CODES { public static final int UPSIDE_DOWN_CAKE = 34; }
        }
    """,
    "android/media/projection/MediaProjectionConfig.java": """
        package android.media.projection;
        import android.os.Build;
        public final class MediaProjectionConfig {
            private MediaProjectionConfig() {}
            public static MediaProjectionConfig createConfigForDefaultDisplay() {
                if (Build.VERSION.SDK_INT < 34) throw new AssertionError("Unavailable API called");
                return new MediaProjectionConfig();
            }
        }
    """,
    "android/media/projection/MediaProjectionManager.java": """
        package android.media.projection;
        import android.content.Intent;
        public class MediaProjectionManager {
            public int normalCalls;
            public int defaultDisplayCalls;
            public Intent createScreenCaptureIntent() {
                normalCalls++;
                return new Intent();
            }
            public Intent createScreenCaptureIntent(MediaProjectionConfig config) {
                if (config == null) throw new AssertionError("Missing default display config");
                defaultDisplayCalls++;
                return new Intent();
            }
        }
    """,
    "local/jbl/wifiaudio/ProjectionPromptFixture.java": """
        package local.jbl.wifiaudio;
        import android.content.Intent;
        import android.media.projection.MediaProjectionManager;
        import android.os.Build;
        public class ProjectionPromptFixture {
            private static void check(int api, boolean optIn, boolean expectDefaultDisplay) {
                Build.VERSION.SDK_INT = api;
                MediaProjectionManager manager = new MediaProjectionManager();
                Intent first = ProjectionPrompt.createIntent(manager, optIn);
                Intent second = ProjectionPrompt.createIntent(manager, optIn);
                if (first == second) throw new AssertionError("Consent intent reused");
                if (manager.defaultDisplayCalls != (expectDefaultDisplay ? 2 : 0)
                        || manager.normalCalls != (expectDefaultDisplay ? 0 : 2)) {
                    throw new AssertionError("Wrong consent request on API " + api + ", opt-in " + optIn);
                }
            }
            public static void main(String[] args) {
                check(29, false, false);
                check(33, true, false);
                check(34, false, false);
                check(34, true, true);
                check(35, true, true);
                System.out.println("Projection intent branching and fresh requests passed");
            }
        }
    """,
}


with tempfile.TemporaryDirectory() as workspace:
    paths = []
    for filename, source in STUBS.items():
        path = Path(workspace) / filename
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(source)
        paths.append(path)
    subprocess.run(["javac", "-d", workspace, APP / "ProjectionPrompt.java", *paths], check=True)
    subprocess.run(["java", "-cp", workspace, "local.jbl.wifiaudio.ProjectionPromptFixture"], check=True)

activity = (APP / "MainActivity.java").read_text()
assert ".getBoolean(DEFAULT_DISPLAY_CONSENT, false)" in activity
assert "if (result == RESULT_OK && consent != null && captureOptions != null)" in activity
assert "SourceCapture.recheck(getPackageManager(), captureOptions);" in activity
assert all("createVirtualDisplay(" not in path.read_text() for path in APP.glob("*.java"))
print("Default-off, OS result gate, selected source recheck and no virtual display verified in source")
