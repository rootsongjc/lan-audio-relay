# LAN Audio Relay

[简体中文](README.zh-CN.md)

LAN Audio Relay is an Android test app that sends eligible media playback from one selected source to a compatible DLNA speaker on the same home Wi-Fi. It uses Android playback capture and DLNA AVTransport. The reference test setup used a Xiaomi Civi 5 Pro and JBL Bar 300. The app is independent of Apple and JBL.

## Download v0.14

**[Download the Android APK](https://github.com/rootsongjc/lan-audio-relay/releases/download/v0.14/jbl-wifi-audio-consent-debug.apk)** · [GitHub release page](https://github.com/rootsongjc/lan-audio-relay/releases/tag/v0.14) · [SHA256SUMS](https://github.com/rootsongjc/lan-audio-relay/releases/download/v0.14/SHA256SUMS)

v0.14 is a prerelease for testing. The APK uses a debug/test signature. See [installation and checksum verification](#install-the-test-apk).

The project's source code is licensed under the [Apache License 2.0](LICENSE). See [Third-party notices](THIRD_PARTY_NOTICES.md) for dependency, asset, and trademark information.

## Why I built it

On my previous iPhone, Apple Music played smoothly over AirPlay on my JBL Bar 300 while another app could still play sound on the phone. After switching to a mainland-China Xiaomi Civi 5 Pro, Android Apple Music showed no compatible Google Cast target with my mainland-China Bar 300. That describes this hardware and region combination. Availability can differ across devices and regions.

I wanted to keep using Wi-Fi, especially when Bluetooth was already in use, and leave the soundbar attached to the TV without powering on the TV or manually changing inputs. This prototype sends consented, eligible playback over DLNA. It does not implement AirPlay, Cast or exclusive audio routing for another app.

## Install the test APK

The v0.14 baseline is package `local.jbl.wifiaudio`, version code 15, for Android 10 or later (target Android 15). The phone-verified APK is distributed as a GitHub release asset.

Verify `jbl-wifi-audio-consent-debug.apk` before installing:

```sh
shasum -a 256 jbl-wifi-audio-consent-debug.apk
```

Expected SHA-256: `1d5c449b52d70b9ed8a9680206cc424c42e98fa42c5a8bdd0f16e255ca794ef5`.

Open the APK on a device you own and approve Android's sideload prompt if required. Alternatively, on an already authorized ADB device:

```sh
adb install -r jbl-wifi-audio-consent-debug.apk
```

The APK is debuggable and carries the prototype's debug/test signature. An in-place update requires the same package and signing identity and a permitted version code. A build signed with a different key cannot update this app in place. Keep your approved older APK available before testing.

## Use

1. Connect the phone and speaker to the same private IPv4 Wi-Fi. Select the discovered DLNA speaker. Guest networks, Wi-Fi client isolation and some VPN configurations may block discovery or playback.
2. Choose the source app, start casting and approve Android's audio and projection prompts. Play media in the chosen app. Each new capture session needs fresh system consent. Use **Stop casting** to end the session.
3. On Android 14+, the optional **整屏授权** switch requests consent for the whole default display. It is off by default. This grants broader display scope than single-app sharing, and the system still asks for confirmation. Some devices may retain the app chooser. The app creates no virtual display and reads, records and sends no screen frames. The audio filter remains the selected UID in either mode.
4. The Apple Music compatibility setting applies only when Apple Music is the resolved source and defaults on for that source in this build. Android matches the source's UID, so eligible playback from another app sharing that UID may also be captured. Switch compatibility off to use strict mode, which can refuse Apple Music when it declares a shared UID. The Android screen picker does not determine the audio filter.
5. Where the speaker advertises compatible DLNA RenderingControl, the **JBL volume** slider uses the reported range and sends an adjustment on release. Refresh reads the speaker's reported value. Device volume adjustment was verified on the reference Bar 300. An accepted Set response or reported value alone does not establish an audible change.
6. On compatible HyperOS builds, if local Apple Music and the speaker can both be heard, try the lowest **nonzero** value on the Apple Music per-app media slider only. In the reference setup, the lowest nonzero Apple Music setting kept the JBL playing and mobile video audible. Exact zero silenced the captured stream on the JBL without establishing any change to the JBL volume setting. The app never adjusts phone volume automatically. Other phones may behave differently, and Android audio focus may interrupt simultaneous playback.

## Privacy and limitations

- Only playback Android permits from the selected same-user UID is eligible. There is no all-audio mode, microphone capture, cloud service, analytics, or broad package inventory. Protected or opted-out audio may be silent. Apple Music playback capture depends on device, app, content, and platform policy.
- The app serves audio directly over local HTTP for the selected speaker. The LAN transport is unencrypted. Use it only on a trusted home network. Short diagnostic clips are held in app memory. Device and source preferences stay on the phone.
- The prototype was exercised on a Bar 300 with the TV off. Other speakers, transports and automatic input switching are device-dependent. The reference setup previously showed roughly 1–2 seconds of steady-state offset with buffering changes. First playback can take longer. Neither is a guaranteed latency or synchronization target.
- Android and speaker versions can affect discovery, capture, output and volume. This is a test build, with no claim of official vendor integration.

## Roll back

Turn **整屏授权** off to return to the ordinary consent flow. To return to 0.13, back up any needed settings manually, uninstall v0.14 and reinstall the trusted 0.13 APK obtained separately. Uninstalling clears the app's preferences and permission grants. An ordinary in-place downgrade is not part of this procedure.

## Build and verify

See [BUILD.md](BUILD.md) for pinned tools, unsigned build instructions and host regressions. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for dependency and rights information.

[Android playback capture](https://developer.android.com/media/platform/av-capture) · [Android projection consent](https://developer.android.com/media/grow/media-projection#opt-out)
