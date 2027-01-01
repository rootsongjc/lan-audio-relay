package local.jbl.wifiaudio;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.ActivityNotFoundException;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.content.res.AssetFileDescriptor;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.InputStream;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int ACCESS_AUDIO = 1;
    private static final int PROJECTION = 2;
    private static final String OPEN_LIVE = "local.jbl.wifiaudio.OPEN_LIVE";
    private static final String APPLE_MUSIC = SourceCapture.APPLE_MUSIC;
    private static final String SOURCE_KEY = SourceCapture.PACKAGE;
    private static final String PREFERENCES = "rememberedRenderer";
    private static final String DEFAULT_DISPLAY_CONSENT = "defaultDisplayConsent";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private boolean busy;
    private boolean requestingCapture;
    private Intent captureOptions;
    private Dlna.Renderer renderer;
    private ClipServer server;
    private MediaPlayer phoneTone;
    private ImageButton find;
    private Button sendTone;
    private Button startCapture;
    private Button cancelCapture;
    private CheckBox lowLatency;
    private Button playToggle;
    private Button liveAac;

    private TextView liveStatus;
    private Button sendCapture;
    private Button discard;
    private Button stopServing;
    private TextView selection;
    private TextView selectionDetails;
    private TextView transfer;
    private TextView http;
    private TextView capture;
    private TextView source;
    private TextView sourceScope;
    private TextView liveSummary;
    private LinearLayout settings;
    private LinearLayout settingsPanel;
    private ImageButton settingsToggle;
    private LinearLayout advanced;
    private Button advancedToggle;
    private ImageButton sourcePicker;
    private Button openSource;
    private Button appleAudioHelp;
    private CheckBox launchSource;
    private CheckBox defaultDisplayConsent;
    private CheckBox appleUidGroup;
    private TextView appleUidWarning;
    private ImageButton appleScopeInfo;
    private TextView volumeStatus;
    private TextView volumeDetails;
    private final VolumeSlider sliderState = new VolumeSlider();
    private SeekBar volumeSlider;
    private Button volumeApply;
    private TextView volumePreview;
    private TextView volumeRange;
    private ImageButton volumeRefresh;
    private RenderingVolume.Capability volumeCapability;
    private Integer volume;
    private boolean volumeBusy;
    private long playerToken;
    private long playerDeadline;
    private String pendingPlayer;

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            updateLabel(capture, CaptureService.status);
            startCapture.setEnabled(!requestingCapture && !CaptureService.running);
            updateLabel(liveStatus, CaptureService.liveStatus);
            cancelCapture.setEnabled(CaptureService.running && !CaptureService.liveRunning);
            boolean targetReady = !busy && renderer != null && !requestingCapture && playerToken == 0
                    && !CaptureService.liveRunning;
            find.setEnabled(!busy && !volumeBusy && !requestingCapture && !CaptureService.liveRunning);
            sendTone.setEnabled(targetReady);
            sendCapture.setEnabled(targetReady && CaptureService.clip != null && !CaptureService.running);
            lowLatency.setEnabled(!requestingCapture && !CaptureService.running);
            boolean live = CaptureService.liveRunning;
            playToggle.setEnabled(live || (targetReady && !CaptureService.running));
            renderPlayAction(live);
            liveAac.setEnabled(targetReady && !CaptureService.running);
            String state = CaptureService.liveState;
            if (requestingCapture) state = "等待 Android 授权";
            else if (CaptureService.running && !live) state = "正在捕获测试片段";
            else if ("待开始".equals(state)) state = renderer == null ? "等待音箱" : "准备就绪";
            else if (state.startsWith("已向 JBL 发送")) state = state.contains("同 UID") ? "正在串流 · 同 UID 应用组" : "正在串流";
            else if (state.startsWith("正在连接")) state = "正在连接音箱";
            updateLabel(liveSummary, state);
            sourcePicker.setEnabled(!requestingCapture && playerToken == 0 && !CaptureService.running);
            launchSource.setEnabled(!requestingCapture && playerToken == 0 && !CaptureService.running);
            defaultDisplayConsent.setEnabled(ProjectionPrompt.supportsDefaultDisplay()
                    && !requestingCapture && !CaptureService.running);
            appleUidGroup.setEnabled(!requestingCapture && playerToken == 0 && !CaptureService.running);
            renderVolumeControls();
            maybeOpenSelectedPlayer();
            discard.setEnabled(!busy && CaptureService.clip != null);
            stopServing.setEnabled(!busy && server != null);
            ui.postDelayed(this, 200);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(color(R.color.screen_background));
        LinearLayout content = column();
        content.setPadding(dp(16), dp(10), dp(16), dp(24));
        scroll.addView(content);
        setContentView(scroll);
        ScreenInsets.apply(getWindow(), scroll);

        LinearLayout header = row(content);
        TextView title = label("无线音频", 23, R.color.ink, true);
        title.setAccessibilityHeading(true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        settingsToggle = iconAction(header, R.drawable.remote_settings, "打开设置和诊断", false,
                view -> setSettings(settingsPanel.getVisibility() != View.VISIBLE));

        LinearLayout device = card(content, R.color.surface, 22);
        String remembered = getSharedPreferences(PREFERENCES, MODE_PRIVATE).getString("name", null);
        LinearLayout speaker = row(device);
        glyph(speaker, R.drawable.remote_bar, 54, 44);
        LinearLayout speakerDetails = rowLabels(speaker);
        selection = label(remembered == null ? "尚未选择音箱" : remembered, 20, R.color.ink, true);
        selection.setAccessibilityHeading(true);
        speakerDetails.addView(selection);
        liveSummary = label("", 13, R.color.status_ink, false);
        liveSummary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        speakerDetails.addView(liveSummary);
        find = iconAction(speaker, R.drawable.remote_next, "查找或更换音箱", false, view -> discover(false));

        LinearLayout playback = card(content, R.color.surface_tint, 22);
        LinearLayout sourceRow = row(playback);
        glyph(sourceRow, R.drawable.remote_music, 28, 42);
        LinearLayout sourceLabels = rowLabels(sourceRow);
        sourceLabels.addView(label("音频来源", 13, R.color.ink_secondary, false));
        source = label("", 17, R.color.ink, true);
        sourceLabels.addView(source);
        sourceScope = label("", 13, R.color.ink_secondary, false);
        sourceLabels.addView(sourceScope);
        sourcePicker = iconAction(sourceRow, R.drawable.remote_next, "更换来源", false, view -> chooseSource());
        playToggle = button(playback, "开始投放", view -> {
            if (CaptureService.liveRunning) stopCapture();
            else requestCapture(LiveAudio.Format.WAV);
        });
        stylePlayAction();
        playToggle.setEnabled(false);
        renderPlayAction(false);

        LinearLayout compatibility = row(playback);
        appleUidGroup = checkBox(compatibility, "Apple Music 兼容");
        appleUidGroup.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        appleUidGroup.setTextSize(14);
        appleScopeInfo = iconAction(compatibility, R.drawable.remote_info, "了解同 UID 应用组范围", false,
                view -> new AlertDialog.Builder(this).setTitle("Apple Music 兼容范围")
                        .setMessage("系统按 UID 捕获声音。启用后，共用该 UID 的其他应用也可能随 Apple Music 串流。")
                        .setPositiveButton("关闭", null).show());
        appleUidWarning = label("可能包含其他同 UID 应用的声音", 13, R.color.warning_ink, false);
        appleUidWarning.setPadding(dp(4), 0, dp(4), dp(2));
        playback.addView(appleUidWarning);

        LinearLayout volumeCard = card(content, R.color.surface, 22);
        LinearLayout volumeRow = row(volumeCard);
        volumeRow.setGravity(Gravity.TOP);
        LinearLayout volumeInfo = rowLabels(volumeRow);
        heading(volumeInfo, "JBL 音量");
        volumeStatus = label("待连接", 24, R.color.ink, true);
        volumeStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        volumeInfo.addView(volumeStatus);
        volumeRange = label("连接音箱后读取范围", 13, R.color.ink_secondary, false);
        volumeInfo.addView(volumeRange);
        volumeRefresh = iconAction(row(volumeInfo), R.drawable.remote_refresh, "刷新 JBL 音量", false,
                view -> updateVolume(null));
        volumePreview = label("", 14, R.color.status_ink, true);
        volumeInfo.addView(volumePreview);
        volumeApply = button(volumeInfo, "应用预览音量", view -> {
            Integer requested = sliderState.confirmPreview();
            if (requested != null) updateVolume(requested);
        });
        volumeSlider = new VerticalVolumeSeekBar(this);
        volumeSlider.setFocusable(true);
        volumeSlider.setContentDescription("JBL 音量，上移调高，下移调低");
        volumeSlider.setEnabled(false);
        styleVolumeTrack(volumeSlider);
        FrameLayout sliderSlot = new FrameLayout(this);
        sliderSlot.setClipChildren(false);
        sliderSlot.setBackground(shape(R.color.status_surface, 32));
        volumeRow.addView(sliderSlot, new LinearLayout.LayoutParams(dp(68), dp(168)));
        // Rotate an explicitly measured native SeekBar; the transformed touch area is 68 x 168 dp.
        sliderSlot.addView(volumeSlider, new FrameLayout.LayoutParams(dp(168), dp(68), Gravity.CENTER));
        volumeSlider.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                sliderState.cancel();
                syncVolumeSlider();
            }
            return false;
        });
        volumeSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar slider) {
                sliderState.beginTouch();
                renderVolumeControls();
            }

            @Override public void onProgressChanged(SeekBar slider, int index, boolean fromUser) {
                if (!fromUser || volumeBusy) return;
                sliderState.advancePreview(index, true);
                renderVolumeControls();
            }

            @Override public void onStopTrackingTouch(SeekBar slider) {
                Integer requested = sliderState.releaseTouch();
                if (requested == null) syncVolumeSlider();
                else updateVolume(requested);
            }
        });
        syncVolumeSlider();

        settingsPanel = card(content, R.color.surface, 18);
        settings = column();
        settingsPanel.addView(settings);
        selectionDetails = text(settings, remembered == null ? "" : rememberedDetails(remembered));
        openSource = button(settings, "打开来源应用", view -> openPlayer(sourcePackage()));
        launchSource = checkBox(settings, "授权后打开来源应用");
        launchSource.setChecked(getSharedPreferences(PREFERENCES, MODE_PRIVATE).getBoolean("launchSource", true));
        launchSource.setOnCheckedChangeListener((view, checked) ->
                getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit().putBoolean("launchSource", checked).apply());
        defaultDisplayConsent = checkBox(settings, "整屏授权");
        boolean supportsDefaultDisplay = ProjectionPrompt.supportsDefaultDisplay();
        defaultDisplayConsent.setEnabled(supportsDefaultDisplay);
        defaultDisplayConsent.setChecked(supportsDefaultDisplay && getSharedPreferences(PREFERENCES, MODE_PRIVATE)
                .getBoolean(DEFAULT_DISPLAY_CONSENT, false));
        defaultDisplayConsent.setOnCheckedChangeListener((view, checked) ->
                getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
                        .putBoolean(DEFAULT_DISPLAY_CONSENT, checked).apply());
        if (supportsDefaultDisplay) {
            text(settings, "开启后向 Android 请求整屏权限，范围比单应用授权更广。每次开始仍需系统确认，"
                    + "部分手机仍会显示应用选择。应用不会读取、录制或发送画面，"
                    + "只采集系统允许的所选来源 UID 音频（Apple Music 兼容模式下为同 UID 应用组）。");
        } else {
            text(settings, "整屏授权选项需要 Android 14 或更新系统。此手机继续使用普通系统授权。");
        }
        appleAudioHelp = button(settings, "Apple Music 手机音量指引", view -> showAppleAudioHelp());
        refreshSource();

        advancedToggle = disclosure(settingsPanel, "展开高级诊断", view -> setAdvanced(advanced.getVisibility() != View.VISIBLE));
        advanced = column();
        settingsPanel.addView(advanced);
        lowLatency = checkBox(advanced, "低延迟模式");
        if (state != null) lowLatency.setChecked(state.getBoolean(LiveSession.LOW_LATENCY));
        liveAac = button(advanced, "开始 AAC 测试", view -> requestCapture(LiveAudio.Format.AAC));
        button(advanced, "在手机播放计时脉冲", view -> playOnPhone("timing-pulse.wav"));
        liveStatus = text(advanced, "");
        volumeDetails = text(advanced, "");
        button(advanced, "固定或更新桌面快捷方式", view -> pinShortcut());

        heading(advanced, "DLNA 测试");
        sendTone = button(advanced, "向 JBL 发送测试音", view -> send(false));
        transfer = text(advanced, "");
        http = text(advanced, "");
        stopServing = button(advanced, "关闭片段传输", view -> {
            closeServer();
            http.setText("已关闭片段传输");
        });

        heading(advanced, "播放捕获测试");
        capture = text(advanced, "");
        startCapture = button(advanced, "开始 10 秒捕获", view -> requestCapture(null));
        cancelCapture = button(advanced, "取消捕获", view -> stopCapture());
        button(advanced, "在手机播放测试音", view -> playOnPhone("test-tone.mp3"));
        sendCapture = button(advanced, "向 JBL 发送捕获片段", view -> send(true));
        discard = button(advanced, "丢弃捕获片段", view -> {
            closeServer();
            CaptureService.clip = null;
            CaptureService.status = "Clip discarded.";
            http.setText("已关闭片段传输");
        });
        setSettings(state != null && state.getBoolean("settings"));
        setAdvanced(state != null && state.getBoolean("advanced"));
        if (state != null) restoreCaptureRequest(state);
        ui.post(refresh);
        if (!requestingCapture && (remembered != null || OPEN_LIVE.equals(getIntent().getAction()))) discover(true);
    }

    @SuppressWarnings("deprecation")
    private void restoreCaptureRequest(Bundle state) {
        requestingCapture = state.getBoolean("requestingCapture");
        captureOptions = state.getParcelable("captureOptions");
        playerToken = state.getLong("playerToken");
        playerDeadline = state.getLong("playerDeadline");
        pendingPlayer = state.getString("pendingPlayer");
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("requestingCapture", requestingCapture);
        state.putParcelable("captureOptions", captureOptions);
        state.putBoolean(LiveSession.LOW_LATENCY, lowLatency.isChecked());
        state.putBoolean("settings", settingsPanel.getVisibility() == View.VISIBLE);
        state.putBoolean("advanced", advanced.getVisibility() == View.VISIBLE);
        state.putLong("playerToken", playerToken);
        state.putLong("playerDeadline", playerDeadline);
        state.putString("pendingPlayer", pendingPlayer);
    }

    private void setSettings(boolean visible) {
        settingsPanel.setVisibility(visible ? View.VISIBLE : View.GONE);
        settingsToggle.setContentDescription(visible ? "收起设置和诊断" : "打开设置和诊断");
    }

    private void setAdvanced(boolean visible) {
        advanced.setVisibility(visible ? View.VISIBLE : View.GONE);
        advancedToggle.setText(visible ? "收起高级诊断" : "展开高级诊断");
    }

    private String sourcePackage() {
        return getSharedPreferences(PREFERENCES, MODE_PRIVATE).getString(SOURCE_KEY, APPLE_MUSIC);
    }

    private void showAppleAudioHelp() {
        new AlertDialog.Builder(this).setTitle("只调低手机上的 Apple Music")
                .setMessage("在小米声音设置中查找「多应用媒体音调节」或「声音助手」。"
                        + "播放时按音量键并打开分应用音量面板，只把 Apple Music 滑块调到最低非零档。"
                        + "保持视频应用和总媒体音量原值。"
                        + "\n\n这台手机上，Apple Music 滑块到零会让 JBL 也静音。"
                        + "若视频使 Apple Music 暂停，请先恢复播放，再确认 JBL 仍有声音。")
                .setPositiveButton("打开手机声音设置", (dialog, which) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_SOUND_SETTINGS));
                    } catch (ActivityNotFoundException | SecurityException error) {
                        android.widget.Toast.makeText(this, "请手动打开设置并搜索「多应用媒体音」",
                                android.widget.Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("关闭", null).show();
    }

    private void refreshSource() {
        String chosen = sourcePackage();
        PackageManager pm = getPackageManager();
        boolean apple = APPLE_MUSIC.equals(chosen);
        appleAudioHelp.setVisibility(apple ? View.VISIBLE : View.GONE);
        boolean available = AppleMusicCompatibility.available(pm, chosen);
        android.content.SharedPreferences prefs = getSharedPreferences(PREFERENCES, MODE_PRIVATE);
        ((View) appleUidGroup.getParent()).setVisibility(available ? View.VISIBLE : View.GONE);
        appleUidWarning.setVisibility(available ? View.VISIBLE : View.GONE);
        appleUidGroup.setOnCheckedChangeListener(null);
        appleUidGroup.setChecked(available && AppleMusicCompatibility.preferred(prefs));
        appleUidGroup.setOnCheckedChangeListener((view, checked) -> {
            AppleMusicCompatibility.setPreferred(prefs, checked);
            refreshSource();
        });
        if (chosen.isEmpty()) {
            source.setText("尚未选择");
            sourceScope.setText("请选择一个来源应用");
            sourceScope.setVisibility(View.VISIBLE);
            openSource.setEnabled(false);
            return;
        }
        boolean self = getPackageName().equals(chosen);
        Intent intent = self ? null : pm.getLaunchIntentForPackage(chosen);
        String label = self ? "本应用（测试音）" : APPLE_MUSIC.equals(chosen) ? "Apple Music" : chosen;
        if (intent != null && intent.getComponent() != null) {
            try {
                label = pm.getApplicationLabel(pm.getApplicationInfo(chosen, 0)).toString();
            } catch (PackageManager.NameNotFoundException ignored) { }
        }
        String scope;
        try {
            boolean uidGroup = appleUidGroup.isChecked();
            SourceCapture.resolve(pm, chosen, uidGroup);
            scope = "";
        } catch (RuntimeException error) {
            scope = error.getMessage();
        }
        source.setText(label);
        sourceScope.setText(scope);
        sourceScope.setVisibility(scope.isEmpty() ? View.GONE : View.VISIBLE);
        openSource.setEnabled(intent != null);
    }

    @SuppressWarnings("deprecation")
    private void chooseSource() {
        PackageManager pm = getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        java.util.Map<String, String> labels = new java.util.LinkedHashMap<>();
        for (ResolveInfo info : pm.queryIntentActivities(launcher, 0)) {
            if (info.activityInfo == null) continue;
            String name = info.activityInfo.packageName;
            if (!getPackageName().equals(name)) labels.putIfAbsent(name, info.loadLabel(pm).toString());
        }
        java.util.List<String> packages = new java.util.ArrayList<>(labels.keySet());
        java.text.Collator collator = java.text.Collator.getInstance();
        packages.sort((a, b) -> collator.compare(labels.get(a), labels.get(b)));
        packages.remove(APPLE_MUSIC);
        if (labels.containsKey(APPLE_MUSIC)) packages.add(0, APPLE_MUSIC);
        packages.add(0, getPackageName());
        CharSequence[] options = new CharSequence[packages.size()];
        options[0] = "本应用（测试音）";
        for (int i = 1; i < packages.size(); i++) options[i] = labels.get(packages.get(i));
        new AlertDialog.Builder(this).setTitle("选择来源应用")
                .setSingleChoiceItems(options, packages.indexOf(sourcePackage()), (dialog, index) -> {
                    String next = packages.get(index);
                    getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit().putString(SOURCE_KEY, next).apply();
                    refreshSource();
                    dialog.dismiss();
                }).setNegativeButton("取消", null).show();
    }

    private void maybeOpenSelectedPlayer() {
        if (playerToken == 0) return;
        if (CaptureService.playerReady == playerToken && hasWindowFocus()) {
            String chosen = pendingPlayer;
            pendingPlayer = null;
            playerToken = 0;
            openPlayer(chosen);
        } else if (SystemClock.elapsedRealtime() >= playerDeadline) {
            pendingPlayer = null;
            playerToken = 0;
        }
    }

    private void openPlayer(String chosen) {
        if (chosen == null || chosen.isEmpty()) return;
        try {
            Intent intent = getPackageManager().getLaunchIntentForPackage(chosen);
            if (intent != null) {
                startActivity(intent);
                return;
            }
        } catch (RuntimeException ignored) {
            // The selected app might have been removed or disabled since it was chosen.
        }
        refreshSource();
        android.widget.Toast.makeText(this, "无法打开来源应用，请重新选择", android.widget.Toast.LENGTH_LONG).show();
    }

    private void renderVolumeControls() {
        boolean ready = !busy && !volumeBusy && renderer != null;
        volumeSlider.setEnabled(ready && sliderState.available());
        volumeRefresh.setEnabled(ready && !sliderState.tracking() && renderer.volume != null);
        Integer preview = sliderState.preview();
        volumePreview.setVisibility(preview == null ? View.GONE : View.VISIBLE);
        if (preview != null) updateLabel(volumePreview, "预览 " + preview);
        volumeApply.setVisibility(preview != null && !sliderState.tracking() ? View.VISIBLE : View.GONE);
        volumeApply.setEnabled(ready && sliderState.available());
        if (Build.VERSION.SDK_INT >= 30) {
            String description = preview != null ? "预览 " + preview : volumeStatus.getText().toString();
            if (!description.contentEquals(volumeSlider.getStateDescription() == null ? "" : volumeSlider.getStateDescription())) {
                volumeSlider.setStateDescription(description);
            }
        }
    }

    private void syncVolumeSlider() {
        volumeSlider.setMax(sliderState.lastIndex());
        volumeSlider.setKeyProgressIncrement(1);
        volumeSlider.setProgress(sliderState.readbackIndex());
        renderVolumeControls();
    }

    private void updateVolume(Integer requested) {
        Dlna.Renderer target = renderer;
        if (target == null || volumeBusy || sliderState.tracking() || (requested != null && busy)) return;
        if (target.volume == null) {
            volumeStatus.setText("不可用");
            volumeRange.setText("音箱未提供可用的音量控制");
            volumeDetails.setText(target.volumeIssue);
            return;
        }
        RenderingVolume.Capability known = volumeCapability;
        Integer expected = volume;
        if (requested != null && (known == null || !known.set || expected == null)) {
            syncVolumeSlider();
            return;
        }
        volumeBusy = true;
        sliderState.cancel();
        volumeStatus.setText(requested == null ? "读取中…" : "调整中 · 上次读数 " + expected);
        renderVolumeControls();
        worker.execute(() -> {
            try {
                RenderingVolume.Capability capability = requested == null ? RenderingVolume.readCapability(target) : known;
                if (!capability.get) {
                    finishVolume(target, capability, null, capability.issue);
                    return;
                }
                int current = requested == null ? RenderingVolume.readCurrent(target)
                        : RenderingVolume.setTarget(target, capability, expected, requested);
                String detail = capability.issue;
                if (capability.range != null && !capability.range.contains(current)) detail = "当前音量超出公布范围";
                finishVolume(target, capability, current, "JBL 当前音量  " + current
                        + (detail == null ? "" : " · " + detail));
            } catch (RenderingVolume.Failure error) {
                finishVolume(target, null, error.confirmedVolume, error.getMessage());
            }
        });
    }

    private void finishVolume(Dlna.Renderer target, RenderingVolume.Capability capability, Integer value, String text) {
        onUi(() -> {
            if (renderer != target) return;
            volumeBusy = false;
            volumeCapability = capability;
            volume = value;
            VolumeSlider.Range range = capability == null ? null : capability.range;
            sliderState.reset(range, value);
            volumeStatus.setText(value != null ? String.valueOf(value) + (sliderState.available() ? "" : "（只读）")
                    : "不可用");
            volumeRange.setText(sliderState.available()
                    ? "范围 " + range.minimum + "–" + range.valueAt(range.lastIndex()) + " · 步长 " + range.step
                    : "滑块停用 · 可刷新或查看高级诊断");
            volumeDetails.setText(text);
            syncVolumeSlider();
        });
    }

    private void stopCapture() {
        playerToken = 0;
        pendingPlayer = null;
        if (CaptureService.running) startService(new Intent(this, CaptureService.class).setAction(CaptureService.STOP));
    }

    private void pinShortcut() {
        ShortcutManager manager = getSystemService(ShortcutManager.class);
        worker.execute(() -> {
            String message;
            try {
                ShortcutInfo shortcut = new ShortcutInfo.Builder(this, "jbl-live")
                        .setShortLabel("无线音频")
                        .setIcon(Icon.createWithResource(this, R.drawable.ic_audio_legacy))
                        .setIntent(new Intent(this, MainActivity.class).setAction(OPEN_LIVE))
                        .build();
                boolean pinned = manager.getPinnedShortcuts().stream().anyMatch(item -> shortcut.getId().equals(item.getId()));
                if (pinned) {
                    message = manager.updateShortcuts(java.util.Collections.singletonList(shortcut))
                            ? "已更新桌面快捷方式" : "暂时无法更新桌面快捷方式";
                } else {
                    message = manager.isRequestPinShortcutSupported() && manager.requestPinShortcut(shortcut, null)
                            ? "请在桌面确认添加快捷方式" : "当前桌面不支持固定快捷方式";
                }
            } catch (RuntimeException error) {
                message = "Could not request a shortcut: " + error.getMessage();
            }
            String result = message;
            onUi(() -> android.widget.Toast.makeText(this, result, android.widget.Toast.LENGTH_LONG).show());
        });
    }

    private void discover(boolean useRemembered) {
        if (busy || volumeBusy || requestingCapture || CaptureService.liveRunning) return;
        busy = true;
        renderer = null;
        volume = null;
        volumeCapability = null;
        volumeBusy = false;
        volumeStatus.setText("待连接");
        volumeRange.setText("连接音箱后读取范围");
        sliderState.reset(null, null);
        syncVolumeSlider();
        closeServer();
        selection.setText("正在查找…");
        selectionDetails.setText("");
        transfer.setText("");
        http.setText("");
        worker.execute(() -> {
            try {
                List<Dlna.Renderer> found = Dlna.discover(this);
                onUi(() -> choose(found, useRemembered));
            } catch (Exception error) {
                onUi(() -> {
                    selection.setText("查找失败");
                    selectionDetails.setText(error.getMessage());
                });
            } finally {
                onUi(() -> busy = false);
            }
        });
    }

    private void choose(List<Dlna.Renderer> found, boolean useRemembered) {
        if (found.isEmpty()) {
            selection.setText("未发现音箱");
            selectionDetails.setText("请确认手机与音箱连接同一 Wi-Fi");
            return;
        }
        if (useRemembered) {
            android.content.SharedPreferences prefs = getSharedPreferences(PREFERENCES, MODE_PRIVATE);
            String name = prefs.getString("name", "");
            String ip = prefs.getString("ip", "");
            String control = prefs.getString("control", "");
            for (Dlna.Renderer candidate : found) {
                if (name.equals(candidate.name) && ip.equals(candidate.ip.getHostAddress())
                        && control.equals(candidate.control.toString())) {
                    select(candidate);
                    return;
                }
            }
        }
        selection.setText("请选择 JBL 音箱");
        String[] options = new String[found.size()];
        for (int i = 0; i < options.length; i++) options[i] = found.get(i).label();
        new AlertDialog.Builder(this).setTitle("选择音箱")
                .setItems(options, (dialog, index) -> select(found.get(index))).setNegativeButton("取消", (dialog, which) -> selection.setText("尚未选择音箱"))
                .setOnCancelListener(dialog -> selection.setText("尚未选择音箱")).show();
    }

    private void select(Dlna.Renderer target) {
        renderer = target;
        selection.setText(renderer.name);
        selectionDetails.setText(renderer.label());
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
                .putString("name", target.name).putString("ip", target.ip.getHostAddress())
                .putString("control", target.control.toString()).apply();
        volume = null;
        volumeCapability = null;
        volumeBusy = false;
        updateVolume(null);
    }

    private void send(boolean captured) {
        Dlna.Renderer target = renderer;
        byte[] clip = CaptureService.clip;
        if (busy || requestingCapture || CaptureService.liveRunning || target == null || (captured && clip == null)) return;
        String title = captured ? "Captured phone playback" : "Bundled synthetic tone";
        String mime = captured ? "audio/wav" : "audio/mpeg";
        String suffix = captured ? ".wav" : ".mp3";
        busy = true;
        closeServer();
        transfer.setText("Preparing " + title.toLowerCase(java.util.Locale.ROOT) + "…");
        http.setText("Waiting for renderer HTTP request.");
        worker.execute(() -> {
            ClipServer host = null;
            String action = "Prepare clip";
            try {
                byte[] bytes = captured ? clip : bundledTone();
                Dlna.Wifi wifi = Dlna.wifi(this);
                if (!wifi.network.equals(target.wifi.network) || !wifi.address.equals(target.wifi.address)) {
                    throw new IOException("Wi-Fi changed. Find renderers again.");
                }
                host = new ClipServer(wifi.address, target.ip, bytes, mime, suffix,
                        event -> onUi(() -> http.setText(event)));
                attachServer(host);
                host.start();
                action = "SetAVTransportURI";
                Dlna.setUri(target, host.url(), title, mime);
                action = "Play";
                Dlna.play(target);
                onUi(() -> transfer.setText(title + ": renderer accepted SetAVTransportURI and Play."));
            } catch (Exception error) {
                if (host != null) host.close();
                String failed = action;
                onUi(() -> {
                    closeServer();
                    transfer.setText(failed + " failed: " + error.getMessage());
                });
            } finally {
                onUi(() -> busy = false);
            }
        });
    }

    private byte[] bundledTone() throws IOException {
        try (InputStream stream = getAssets().open("test-tone.mp3")) {
            return Dlna.readBounded(stream, 200_000);
        }
    }

    private void attachServer(ClipServer host) {
        ui.post(() -> {
            if (isDestroyed() || isFinishing()) {
                host.close();
                return;
            }
            server = host;
            ui.postDelayed(() -> {
                if (server == host) {
                    closeServer();
                    http.append("\nServing window ended.");
                }
            }, 45000);
        });
    }

    private void closeServer() {
        if (server != null) {
            server.close();
            server = null;
        }
    }

    private void requestCapture(LiveAudio.Format liveFormat) {
        if (requestingCapture || playerToken != 0 || CaptureService.running) return;
        Intent request = new Intent(this, CaptureService.class);
        try {
            SourceCapture.resolve(getPackageManager(), sourcePackage(), appleUidGroup.isChecked()).putIn(request);
        } catch (RuntimeException error) {
            new AlertDialog.Builder(this).setMessage(error.getMessage()).setPositiveButton("选择来源", (dialog, which) ->
                    chooseSource()).setNegativeButton("取消", null).show();
            return;
        }
        if (liveFormat != null) {
            if (busy || renderer == null) return;
            Dlna.putLiveTarget(request, renderer);
            request.putExtra(LiveSession.FORMAT, liveFormat.name());
            request.putExtra(LiveSession.LOW_LATENCY, lowLatency.isChecked());
            request.putExtra("launchSource", launchSource.isChecked());
            request.putExtra(CaptureService.PLAYER_TOKEN, SystemClock.elapsedRealtimeNanos());
            closeServer();
        }
        request.putExtra(DEFAULT_DISPLAY_CONSENT, defaultDisplayConsent.isChecked());
        captureOptions = request;
        requestingCapture = true;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.RECORD_AUDIO }, ACCESS_AUDIO);
        } else {
            projectionPrompt();
        }
    }

    @SuppressWarnings("deprecation")
    private void projectionPrompt() {
        if (captureOptions == null) return;
        MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
        boolean defaultDisplay = captureOptions.getBooleanExtra(DEFAULT_DISPLAY_CONSENT, false);
        try {
            startActivityForResult(ProjectionPrompt.createIntent(manager, defaultDisplay), PROJECTION);
        } catch (ActivityNotFoundException error) {
            captureFeedback("无法打开 Android 授权界面");
            captureOptions = null;
            requestingCapture = false;
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != ACCESS_AUDIO) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) projectionPrompt();
        else {
            captureFeedback("Android denied the audio permission.");
            captureOptions = null;
            requestingCapture = false;
        }
    }

    private void captureFeedback(String message) {
        if (captureOptions != null && captureOptions.hasExtra(LiveSession.FORMAT)) {
            CaptureService.liveStatus = message;
            CaptureService.liveState = "未开始，请查看授权或高级诊断";
        } else CaptureService.status = message;
    }

    @Override protected void onActivityResult(int code, int result, Intent consent) {
        super.onActivityResult(code, result, consent);
        if (code != PROJECTION) return;
        if (result == RESULT_OK && consent != null && captureOptions != null) {
            try {
                SourceCapture.recheck(getPackageManager(), captureOptions);
                captureOptions.removeExtra(DEFAULT_DISPLAY_CONSENT);
                startForegroundService(captureOptions.putExtra(CaptureService.RESULT_DATA, consent));
                String chosen = captureOptions.getStringExtra(SOURCE_KEY);
                if (captureOptions.getBooleanExtra("launchSource", false) && chosen != null
                        && !chosen.equals(getPackageName())) {
                    playerToken = captureOptions.getLongExtra(CaptureService.PLAYER_TOKEN, 0);
                    playerDeadline = SystemClock.elapsedRealtime() + 10000;
                    pendingPlayer = chosen;
                }
            } catch (RuntimeException error) {
                captureFeedback("Unable to start foreground capture: " + error.getMessage());
            }
        } else {
            captureFeedback("Projection consent was cancelled.");
        }
        captureOptions = null;
        requestingCapture = false;
    }

    private void playOnPhone(String asset) {
        closePlayer();
        try (AssetFileDescriptor tone = getAssets().openFd(asset)) {
            phoneTone = new MediaPlayer();
            phoneTone.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL).build());
            phoneTone.setDataSource(tone.getFileDescriptor(), tone.getStartOffset(), tone.getLength());
            phoneTone.setOnPreparedListener(MediaPlayer::start);
            phoneTone.setOnCompletionListener(player -> closePlayer());
            phoneTone.prepareAsync();
        } catch (IOException | RuntimeException error) {
            closePlayer();
            new AlertDialog.Builder(this).setMessage("Phone tone failed: " + error.getMessage())
                    .setPositiveButton("OK", null).show();
        }
    }

    private void closePlayer() {
        if (phoneTone != null) {
            phoneTone.release();
            phoneTone = null;
        }
    }

    private void onUi(Runnable action) {
        ui.post(() -> {
            if (!isFinishing() && !isDestroyed()) action.run();
        });
    }

    @Override protected void onDestroy() {
        ui.removeCallbacks(refresh);
        closeServer();
        closePlayer();
        worker.shutdownNow();
        super.onDestroy();
    }

    private String rememberedDetails(String name) {
        String address = getSharedPreferences(PREFERENCES, MODE_PRIVATE).getString("ip", "");
        return address.isEmpty() ? name : name + "（上次地址 " + address + "）";
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private int color(int resource) { return getColor(resource); }

    private GradientDrawable shape(int fill, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color(fill));
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(layout, new LinearLayout.LayoutParams(-1, -2));
        return layout;
    }

    private LinearLayout rowLabels(LinearLayout row) {
        LinearLayout labels = column();
        if (row.getOrientation() == LinearLayout.HORIZONTAL) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            params.setMarginEnd(dp(8));
            row.addView(labels, params);
        } else {
            row.addView(labels, new LinearLayout.LayoutParams(-1, -2));
        }
        return labels;
    }

    private LinearLayout card(LinearLayout parent, int fill, int radius) {
        LinearLayout card = column();
        GradientDrawable surface = shape(fill, radius);
        surface.setStroke(dp(1), color(R.color.stroke));
        card.setBackground(surface);
        card.setPadding(dp(16), dp(14), dp(16), dp(16));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(12);
        parent.addView(card, params);
        return card;
    }

    private void divider(LinearLayout parent) {
        View line = new View(this);
        line.setBackgroundColor(color(R.color.stroke));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1));
        params.setMargins(0, dp(12), 0, dp(12));
        parent.addView(line, params);
    }

    private void glyph(LinearLayout parent, int drawable, int width, int height) {
        ImageView icon = new ImageView(this);
        icon.setImageResource(drawable);
        icon.setImageTintList(ColorStateList.valueOf(color(R.color.accent)));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(width), dp(height));
        params.setMarginEnd(dp(8));
        parent.addView(icon, params);
    }

    private ImageButton iconAction(LinearLayout parent, int drawable, String description, boolean primary,
            View.OnClickListener listener) {
        ImageButton button = new ImageButton(this);
        button.setContentDescription(description);
        button.setImageResource(drawable);
        button.setImageTintList(new ColorStateList(new int[][] {{android.R.attr.state_enabled}, {}},
                new int[] {color(R.color.accent), color(R.color.ink_secondary)}));
        int size = primary ? 56 : 48;
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_enabled},
                shape(primary ? R.color.accent : R.color.status_surface, size / 2));
        background.addState(new int[]{}, shape(R.color.surface_tint, size / 2));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x4874A6A1), background, null));
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setOnClickListener(listener);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(size), dp(size));
        params.setMarginStart(dp(4));
        parent.addView(button, params);
        return button;
    }

    private Button disclosure(LinearLayout parent, String title, View.OnClickListener click) {
        Button action = button(parent, title, click);
        action.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        action.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3374A6A1), null,
                shape(R.color.surface, 12)));
        ((LinearLayout.LayoutParams) action.getLayoutParams()).topMargin = 0;
        return action;
    }

    private static void updateLabel(TextView target, String value) {
        if (!value.contentEquals(target.getText())) target.setText(value);
    }

    private TextView label(String value, int size, int ink, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color(ink));
        text.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        text.setLineSpacing(dp(2), 1f);
        return text;
    }

    private void heading(LinearLayout content, String value) {
        TextView title = label(value, 18, R.color.ink, true);
        title.setAccessibilityHeading(true);
        title.setPadding(0, 0, 0, dp(8));
        content.addView(title, new LinearLayout.LayoutParams(-1, -2));
    }

    private TextView text(LinearLayout content, String value) {
        TextView text = label(value, 14, R.color.ink_secondary, false);
        text.setTextIsSelectable(true);
        content.addView(text, new LinearLayout.LayoutParams(-1, -2));
        return text;
    }

    private CheckBox checkBox(LinearLayout content, String value) {
        CheckBox checkbox = new CheckBox(this);
        checkbox.setText(value);
        checkbox.setTextColor(color(R.color.ink));
        checkbox.setMinHeight(dp(48));
        content.addView(checkbox, new LinearLayout.LayoutParams(-1, -2));
        return checkbox;
    }

    private void renderPlayAction(boolean live) {
        int icon = live ? R.drawable.remote_stop : R.drawable.remote_play;
        if (Integer.valueOf(icon).equals(playToggle.getTag())) return;
        playToggle.setTag(icon);
        playToggle.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        playToggle.setText(live ? "停止投放" : "开始投放");
    }

    private void stylePlayAction() {
        int[][] states = {{android.R.attr.state_enabled}, {}};
        playToggle.setTextColor(new ColorStateList(states,
                new int[]{color(R.color.on_accent), color(R.color.ink_secondary)}));
        StateListDrawable fills = new StateListDrawable();
        fills.addState(states[0], shape(R.color.accent, 20));
        fills.addState(states[1], shape(R.color.status_surface, 20));
        playToggle.setBackground(new RippleDrawable(ColorStateList.valueOf(0x4874A6A1), fills, null));
        playToggle.setCompoundDrawableTintList(null);
        playToggle.setPadding(dp(18), dp(8), dp(18), dp(8));
        playToggle.setCompoundDrawablePadding(dp(10));
        playToggle.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        playToggle.setMinimumHeight(dp(56));
    }

    private void styleVolumeTrack(SeekBar slider) {
        GradientDrawable rail = shape(R.color.stroke, 8);
        ClipDrawable fill = new ClipDrawable(shape(R.color.accent, 8), Gravity.LEFT, ClipDrawable.HORIZONTAL);
        LayerDrawable track = new LayerDrawable(new android.graphics.drawable.Drawable[]{rail, fill});
        track.setId(0, android.R.id.background);
        track.setId(1, android.R.id.progress);
        slider.setProgressDrawable(track);
        slider.setProgressTintList(ColorStateList.valueOf(color(R.color.accent)));
        slider.setProgressBackgroundTintList(ColorStateList.valueOf(color(R.color.stroke)));
        slider.setMinHeight(dp(12));
        slider.setMaxHeight(dp(12));
        GradientDrawable knob = shape(R.color.accent, 12);
        knob.setSize(dp(24), dp(24));
        slider.setThumb(knob);
        slider.setThumbTintList(new ColorStateList(new int[][]{{android.R.attr.state_enabled}, {}},
                new int[]{color(R.color.accent), color(R.color.ink_secondary)}));
        slider.setPadding(dp(16), 0, dp(16), 0);
    }

    private void styleButton(Button button) {
        int[][] states = {{android.R.attr.state_enabled}, {}};
        button.setTextColor(new ColorStateList(states, new int[] {
                color(R.color.accent), color(R.color.ink_secondary)}));
        StateListDrawable shapeStates = new StateListDrawable();
        shapeStates.addState(states[0], shape(R.color.status_surface, 14));
        shapeStates.addState(states[1], shape(R.color.surface_tint, 14));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3374A6A1),
                shapeStates, null));
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setMinimumHeight(dp(48));
    }

    private Button button(LinearLayout content, String value, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(value);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setMinWidth(dp(48));
        button.setSingleLine(false);
        button.setOnClickListener(listener);
        styleButton(button);
        boolean inline = content.getOrientation() == LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(inline ? -2 : -1, -2);
        if (inline) params.setMarginEnd(dp(6));
        else params.topMargin = dp(8);
        content.addView(button, params);
        return button;
    }
}
