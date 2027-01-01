package local.jbl.wifiaudio;

import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.projection.MediaProjection;
import android.os.Process;
import android.os.UserHandle;

import java.util.Arrays;
import java.util.Objects;

final class SourceCapture {
    static final String PACKAGE = "sourcePackage";
    static final String APPLE_MUSIC = "com.apple.android.music";
    private static final String UID_GROUP = "sourceUidGroup";
    private static final String UID_NAME = "sourceUidName";
    private static final String SHARED_ID = "sourceSharedId";
    private static final String UID = "sourceUid";
    private static final String INSTALLED = "sourceInstalled";
    private static final String UPDATED = "sourceUpdated";

    private final String name;
    private final int uid;
    private final long installed;
    private final long updated;
    private final boolean uidGroup;
    private final String uidName;
    private final String sharedId;

    private SourceCapture(String name, int uid, long installed, long updated, boolean uidGroup, String uidName,
            String sharedId) {
        this.name = name;
        this.uid = uid;
        this.installed = installed;
        this.updated = updated;
        this.uidGroup = uidGroup;
        this.uidName = uidName;
        this.sharedId = sharedId;
    }

    static SourceCapture resolve(PackageManager manager, String name) {
        return resolve(manager, name, false);
    }

    @SuppressWarnings("deprecation")
    static SourceCapture resolve(PackageManager manager, String name, boolean uidGroup) {
        if (name == null || name.isEmpty()) throw new IllegalStateException("请先选择来源应用");
        if (uidGroup && !APPLE_MUSIC.equals(name)) {
            throw new IllegalStateException("同 UID 应用组兼容模式仅适用于 Apple Music");
        }
        try {
            PackageInfo info = manager.getPackageInfo(name, 0);
            if (info.applicationInfo == null || !info.applicationInfo.enabled || !name.equals(info.packageName)
                    || info.applicationInfo.uid < 0) {
                throw new IllegalStateException("来源应用未启用或无法确认 UID");
            }
            // Package visibility can hide peers in getPackagesForUid. Also reject declared shared UIDs.
            if (!uidGroup && info.sharedUserId != null) {
                throw new IllegalStateException("严格模式已阻止共享 UID 来源");
            }
            int uid = info.applicationInfo.uid;
            if (!Process.myUserHandle().equals(UserHandle.getUserHandleForUid(uid))) {
                throw new IllegalStateException("来源 UID 不属于当前 Android 用户");
            }
            String[] owners = manager.getPackagesForUid(uid);
            String uidName = manager.getNameForUid(uid);
            if (owners == null || uidName == null || uidName.isEmpty() || !Arrays.asList(owners).contains(name)) {
                throw new IllegalStateException("无法确认来源应用与 UID 的对应关系，已阻止捕获");
            }
            if (!uidGroup && (owners.length != 1 || !name.equals(uidName))) {
                throw new IllegalStateException("无法确认来源 UID 只属于该应用，已阻止捕获");
            }
            return new SourceCapture(name, uid, info.firstInstallTime, info.lastUpdateTime, uidGroup, uidName,
                    info.sharedUserId);
        } catch (PackageManager.NameNotFoundException error) {
            throw new IllegalStateException("来源应用未安装或不可见，请重新选择", error);
        }
    }

    void putIn(Intent intent) {
        intent.putExtra(PACKAGE, name).putExtra(UID, uid)
                .putExtra(INSTALLED, installed).putExtra(UPDATED, updated)
                .putExtra(UID_GROUP, uidGroup).putExtra(UID_NAME, uidName).putExtra(SHARED_ID, sharedId);
    }

    static SourceCapture recheck(PackageManager manager, Intent request) {
        SourceCapture current = resolve(manager, request.getStringExtra(PACKAGE),
                request.getBooleanExtra(UID_GROUP, false));
        if (current.uid != request.getIntExtra(UID, -1)
                || current.installed != request.getLongExtra(INSTALLED, -1)
                || current.updated != request.getLongExtra(UPDATED, -1)
                || !current.uidName.equals(request.getStringExtra(UID_NAME))
                || !Objects.equals(current.sharedId, request.getStringExtra(SHARED_ID))) {
            throw new IllegalStateException("来源应用已变化，请重新选择并授权");
        }
        return current;
    }

    boolean capturesUidGroup() { return uidGroup; }

    AudioPlaybackCaptureConfiguration configuration(MediaProjection projection) {
        return new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUid(uid)
                .build();
    }
}
