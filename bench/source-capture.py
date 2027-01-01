#!/usr/bin/env python3
"""Host-only verification of the production source resolver and capture-builder calls."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SOURCES = {
    "android/content/SharedPreferences.java": """
package android.content;
public interface SharedPreferences {
    boolean getBoolean(String key, boolean fallback);
    Editor edit();
    interface Editor {
        Editor putBoolean(String key, boolean value);
        void apply();
    }
}
""",
    "android/content/Intent.java": """
package android.content;
public class Intent {
    private final java.util.Map<String, Object> values = new java.util.HashMap<>();
    public Intent putExtra(String key, String value) { values.put(key,value); return this; }
    public Intent putExtra(String key, int value) { values.put(key,value); return this; }
    public Intent putExtra(String key, long value) { values.put(key,value); return this; }
    public Intent putExtra(String key, boolean value) { values.put(key,value); return this; }
    public String getStringExtra(String key) { return (String) values.get(key); }
    public int getIntExtra(String key, int fallback) { return (Integer) values.getOrDefault(key,fallback); }
    public long getLongExtra(String key, long fallback) { return (Long) values.getOrDefault(key,fallback); }
    public boolean getBooleanExtra(String key, boolean fallback) { return (Boolean) values.getOrDefault(key,fallback); }
}
""",
    "android/os/UserHandle.java": """
package android.os;
public record UserHandle(int id) {
    public static UserHandle getUserHandleForUid(int uid) { return new UserHandle(uid / 100000); }
}
""",
    "android/os/Process.java": """
package android.os;
public class Process {
    public static UserHandle myUserHandle() { return new UserHandle(0); }
}
""",
    "android/content/pm/PackageInfo.java": """
package android.content.pm;
public class PackageInfo {
    public String packageName, sharedUserId;
    public long firstInstallTime = 10, lastUpdateTime = 20;
    public ApplicationInfo applicationInfo = new ApplicationInfo();
    public static class ApplicationInfo { public boolean enabled = true; public int uid; }
}
""",
    "android/content/pm/PackageManager.java": """
package android.content.pm;
public class PackageManager {
    public final java.util.Map<String, PackageInfo> packages = new java.util.HashMap<>();
    public final java.util.Map<Integer, String[]> owners = new java.util.HashMap<>();
    public final java.util.Map<Integer, String> names = new java.util.HashMap<>();
    public PackageInfo getPackageInfo(String name, int flags) throws NameNotFoundException {
        if (!packages.containsKey(name)) throw new NameNotFoundException();
        return packages.get(name);
    }
    public String[] getPackagesForUid(int uid) { return owners.get(uid); }
    public String getNameForUid(int uid) { return names.get(uid); }
    public static class NameNotFoundException extends Exception { }
}
""",
    "android/media/AudioAttributes.java": """
package android.media;
public class AudioAttributes {
    public static final int USAGE_MEDIA = 1;
    public static final int USAGE_GAME = 14;
}
""",
    "android/media/projection/MediaProjection.java": """
package android.media.projection;
public class MediaProjection { }
""",
    "android/media/AudioPlaybackCaptureConfiguration.java": """
package android.media;
import android.media.projection.MediaProjection;
public class AudioPlaybackCaptureConfiguration {
    public final java.util.Set<Integer> uids = new java.util.HashSet<>();
    public final java.util.Set<Integer> usages = new java.util.HashSet<>();
    public static class Builder {
        private final AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration();
        public Builder(MediaProjection projection) { if (projection == null) throw new AssertionError(); }
        public Builder addMatchingUid(int uid) { config.uids.add(uid); return this; }
        public Builder addMatchingUsage(int usage) { config.usages.add(usage); return this; }
        public AudioPlaybackCaptureConfiguration build() { return config; }
    }
}
""",
    "local/jbl/wifiaudio/Fixture.java": """
package local.jbl.wifiaudio;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.PackageInfo;
import android.media.AudioAttributes;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.projection.MediaProjection;
import java.util.Set;

public class Fixture {
    public static void main(String[] args) {
        PackageManager pm = new PackageManager();
        PackageInfo a = add(pm, "test.source.a", 10101);
        PackageInfo b = add(pm, "test.source.b", 10102);
        Intent aRequest = new Intent();
        SourceCapture.resolve(pm, a.packageName).putIn(aRequest);
        restrictions(SourceCapture.recheck(pm, aRequest), 10101, 10102);
        restrictions(SourceCapture.resolve(pm, b.packageName), 10102, 10101);
        sharedOccupancy(1, false);
        sharedOccupancy(2, true);
        sharedOccupancy(2, false);
        sharedMembershipRace();
        appleCompatibility();
        compatibilityPreferences();
        rejects(() -> SourceCapture.recheck(pm, new Intent()));
        rejects(() -> SourceCapture.resolve(pm, "test.missing"));
        pm.owners.put(10101, new String[]{a.packageName, b.packageName});
        rejects(() -> SourceCapture.recheck(pm, aRequest));
        pm.owners.remove(10101);
        rejects(() -> SourceCapture.resolve(pm, a.packageName));
        pm.owners.put(10101, new String[]{a.packageName});
        pm.names.put(10101, "hidden.shared:10101");
        rejects(() -> SourceCapture.resolve(pm, a.packageName));
        pm.names.put(10101, a.packageName);
        a.sharedUserId = "hidden.peer";
        rejects(() -> SourceCapture.recheck(pm, aRequest));
        a.sharedUserId = null;
        a.applicationInfo.enabled = false;
        rejects(() -> SourceCapture.recheck(pm, aRequest));
        a.applicationInfo.enabled = true;
        a.lastUpdateTime++;
        rejects(() -> SourceCapture.recheck(pm, aRequest));
        a.lastUpdateTime--;
        a.firstInstallTime++;
        rejects(() -> SourceCapture.recheck(pm, aRequest));
        a.firstInstallTime--;
        a.applicationInfo.uid = 10103;
        pm.owners.put(10103, new String[]{a.packageName});
        pm.names.put(10103, a.packageName);
        rejects(() -> SourceCapture.recheck(pm, aRequest));
        System.out.println("Two distinct source UIDs emitted mutually exclusive builder rules; "
                + "missing, disabled, ambiguous, declared shared, changed and reused sources rejected.");
    }
    static void sharedOccupancy(int actualOwners, boolean showPeer) {
        PackageManager pm = new PackageManager();
        int uid = 10444;
        PackageInfo selected = add(pm, "test.shared.source", uid);
        selected.sharedUserId = "test.shared";
        pm.names.put(uid, "test.shared:10444");
        String peer = "test.shared.peer";
        if (actualOwners == 2) {
            PackageInfo sibling = new PackageInfo();
            sibling.packageName = peer;
            sibling.applicationInfo.uid = uid;
            sibling.sharedUserId = selected.sharedUserId;
            pm.packages.put(peer, sibling);
        }
        String[] visible = showPeer ? new String[]{selected.packageName, peer} : new String[]{selected.packageName};
        pm.owners.put(uid, visible);
        rejects(() -> SourceCapture.resolve(pm, selected.packageName));
        System.out.printf("Declared shared UID: actual owners=%d, visible owners=%d: blocked%n",
                actualOwners, visible.length);
    }
    static void sharedMembershipRace() {
        PackageManager pm = new PackageManager();
        int uid = 10445;
        PackageInfo selected = add(pm, "test.race.source", uid);
        selected.sharedUserId = "test.race.shared";
        pm.names.put(uid, "test.race.shared:10445");
        String[] snapshot = pm.getPackagesForUid(uid);
        if (snapshot.length != 1) throw new AssertionError("Expected a complete singleton snapshot");
        rejects(() -> SourceCapture.resolve(pm, selected.packageName));

        // Model a hypothetical relaxed implementation pinning only the mixer UID.
        Set<Integer> hypotheticalMixer = Set.of(uid);
        int peerUid = uid;
        pm.owners.put(uid, new String[]{selected.packageName, "test.race.peer"});
        if (!hypotheticalMixer.contains(peerUid) || snapshot.length != 1) {
            throw new AssertionError("Expected membership to change without altering the UID rule");
        }
        rejects(() -> SourceCapture.resolve(pm, selected.packageName));

        // A later snapshot can miss an intervening change altogether.
        pm.owners.put(uid, new String[]{selected.packageName});
        if (!java.util.Arrays.equals(snapshot, pm.getPackagesForUid(uid))) {
            throw new AssertionError("Expected identical snapshots around the intervening membership change");
        }
        rejects(() -> SourceCapture.resolve(pm, selected.packageName));
        System.out.println("Mock complete singleton before/after a peer joins/leaves: UID rule "
                + "would still include the peer; actual source guard remained closed at each step.");
    }
    static void appleCompatibility() {
        PackageManager pm = new PackageManager();
        PackageInfo apple = add(pm, SourceCapture.APPLE_MUSIC, 10446);
        PackageInfo other = add(pm, "test.other", 10447);
        apple.sharedUserId = "test.apple.group";
        pm.names.put(10446, "test.apple.group:10446");
        rejects(() -> SourceCapture.resolve(pm, apple.packageName));
        rejects(() -> SourceCapture.resolve(pm, other.packageName, true));
        SourceCapture oneVisible = SourceCapture.resolve(pm, apple.packageName, true);
        if (!oneVisible.capturesUidGroup()) throw new AssertionError("Compatibility scope was lost");
        restrictions(oneVisible, 10446, 10447);
        pm.owners.put(10446, new String[]{apple.packageName, "test.same.uid.peer"});
        Intent appleRequest = new Intent();
        SourceCapture.resolve(pm, apple.packageName, true).putIn(appleRequest);
        restrictions(SourceCapture.recheck(pm, appleRequest), 10446, 10447);
        Intent mismatch = new Intent();
        SourceCapture.resolve(pm, apple.packageName, true).putIn(mismatch);
        mismatch.putExtra(SourceCapture.PACKAGE, other.packageName);
        rejects(() -> SourceCapture.recheck(pm, mismatch));
        Intent optOut = new Intent();
        SourceCapture.resolve(pm, apple.packageName, true).putIn(optOut);
        optOut.putExtra("sourceUidGroup", false);
        rejects(() -> SourceCapture.recheck(pm, optOut));
        apple.lastUpdateTime++;
        rejects(() -> SourceCapture.recheck(pm, appleRequest));
        apple.lastUpdateTime--;
        apple.firstInstallTime++;
        rejects(() -> SourceCapture.recheck(pm, appleRequest));
        apple.firstInstallTime--;
        apple.sharedUserId = "test.changed.group";
        rejects(() -> SourceCapture.recheck(pm, appleRequest));
        apple.sharedUserId = "test.apple.group";
        pm.names.put(10446, "test.changed.group:10446");
        rejects(() -> SourceCapture.recheck(pm, appleRequest));
        pm.names.put(10446, "test.apple.group:10446");
        pm.owners.put(10446, new String[]{other.packageName});
        rejects(() -> SourceCapture.recheck(pm, appleRequest));
        pm.owners.put(10446, new String[]{apple.packageName});
        apple.applicationInfo.uid = 10448;
        pm.owners.put(10448, new String[]{apple.packageName});
        pm.names.put(10448, "test.apple.group:10448");
        rejects(() -> SourceCapture.recheck(pm, appleRequest));
        apple.applicationInfo.uid = 110446;
        pm.owners.put(110446, new String[]{apple.packageName});
        pm.names.put(110446, "test.apple.group:10446");
        rejects(() -> SourceCapture.resolve(pm, apple.packageName, true));
        pm.packages.remove(apple.packageName);
        rejects(() -> SourceCapture.resolve(pm, apple.packageName, true));
        System.out.println("Apple-only opt-in: accepted one or multiple visible peers, matched only the resolved UID, "
                + "and rejected strict mode, opt-out, package mismatch, other user, and identity changes.");
    }
    static final class FakePreferences implements android.content.SharedPreferences {
        final java.util.Map<String, Boolean> disk;
        FakePreferences(java.util.Map<String, Boolean> disk) { this.disk = disk; }
        public boolean getBoolean(String key, boolean fallback) { return disk.getOrDefault(key, fallback); }
        public Editor edit() {
            return new Editor() {
                public Editor putBoolean(String key, boolean value) { disk.put(key, value); return this; }
                public void apply() { }
            };
        }
    }
    static void compatibilityPreferences() {
        PackageManager pm = new PackageManager();
        PackageInfo apple = add(pm, SourceCapture.APPLE_MUSIC, 10446);
        PackageInfo other = add(pm, "test.alternative", 10447);
        apple.sharedUserId = "test.apple.group";
        pm.names.put(10446, "test.apple.group:10446");
        java.util.Map<String, Boolean> disk = new java.util.HashMap<>();
        FakePreferences prefs = new FakePreferences(disk);
        if (!AppleMusicCompatibility.available(pm, apple.packageName) || !AppleMusicCompatibility.preferred(prefs)
                || AppleMusicCompatibility.available(pm, other.packageName)) {
            throw new AssertionError("Fresh default must be Apple Music only");
        }
        AppleMusicCompatibility.setPreferred(prefs, false);
        if (AppleMusicCompatibility.available(pm, other.packageName)
                || !AppleMusicCompatibility.available(pm, apple.packageName)
                || AppleMusicCompatibility.preferred(new FakePreferences(disk))) {
            throw new AssertionError("User opt-out must survive a source switch and restart");
        }
        rejects(() -> SourceCapture.resolve(pm, apple.packageName, AppleMusicCompatibility.preferred(prefs)));
        restrictions(SourceCapture.resolve(pm, other.packageName, false), 10447, 10446);
        pm.packages.remove(apple.packageName);
        if (AppleMusicCompatibility.available(pm, apple.packageName)) throw new AssertionError("Missing source");
        System.out.println("Apple compatibility fresh default, saved opt-out, source switch and missing source passed.");
    }
    static void restrictions(SourceCapture source, int wanted, int other) {
        AudioPlaybackCaptureConfiguration config = source.configuration(new MediaProjection());
        if (!config.uids.equals(Set.of(wanted)) || config.uids.contains(other)
                || !config.usages.equals(Set.of(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME))) {
            throw new AssertionError("Unexpected UID or usage matcher");
        }
    }
    static PackageInfo add(PackageManager pm, String name, int uid) {
        PackageInfo info = new PackageInfo();
        info.packageName = name;
        info.applicationInfo.uid = uid;
        pm.packages.put(name, info);
        pm.owners.put(uid, new String[]{name});
        pm.names.put(uid, name);
        return info;
    }
    static void rejects(Runnable test) {
        try { test.run(); } catch (IllegalStateException expected) { return; }
        throw new AssertionError("Unsafe source accepted");
    }
}
""",
}

with tempfile.TemporaryDirectory() as work:
    paths = []
    for name, code in SOURCES.items():
        path = Path(work) / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(code)
        paths.append(str(path))
    real = ROOT / "src/local/jbl/wifiaudio/SourceCapture.java"
    subprocess.run(["javac", "-d", work, str(real), str(real.with_name("AppleMusicCompatibility.java")), *paths],
                   check=True)
    subprocess.run(["java", "-cp", work, "local.jbl.wifiaudio.Fixture"], check=True)
