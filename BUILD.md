# Rebuild and verify v0.14

| Tool | Baseline |
| --- | --- |
| Android SDK Platform | Android 15, API 35, revision 2 |
| Android SDK Build Tools | 35.0.1 |
| Java compiler | JDK 21.0.8 with `--release 8` |
| Host regressions | Python 3.13.13, FFmpeg 8.0.1 and the same JDK |
| Shell tools | Bash, zip, jar |

Install the Android SDK packages `platforms;android-35` and `build-tools;35.0.1` from the Android SDK Manager under its normal terms. Set the SDK root to the installed SDK and put the pinned JDK tools on PATH.

```sh
export ANDROID_SDK_ROOT=/path/to/android-sdk
./build.sh
```

This builds and aligns `.build/jbl-wifi-audio-0.14-unsigned.apk`. It neither creates nor reads a signing key. The tree contains the manifest, resources, assets and Java sources of the phone-verified baseline; the build wrapper is adapted only to leave the result unsigned. Building independently does not recreate the original signed APK digest. Archive layout and timestamps may vary by tool environment. For an exact baseline payload check, compare application ZIP entry names and their uncompressed bytes against the approved signed APK, excluding the signing entries under META-INF. APK Signature Scheme v3 signing data is outside the ZIP member list.

The approved debug APK's version code is 15 and its SHA-256 is `1d5c449b52d70b9ed8a9680206cc424c42e98fa42c5a8bdd0f16e255ca794ef5`. Compare the digest before installation and verify the signature using Build Tools 35.0.1:

```sh
"$ANDROID_SDK_ROOT/build-tools/35.0.1/apksigner" verify --verbose jbl-wifi-audio-consent-debug.apk
```

Only the owner can authorize signing with the original private key. A locally signed test build with a different certificate cannot replace the approved APK in place. See [Android APK signing](https://developer.android.com/tools/apksigner).

## Host checks

```sh
for test in projection-prompt source-capture screen-insets vertical-seek latency smoke; do
  python3 "bench/$test.py" || exit 1
done
```

For the RenderingControl fixture, obtain [kXML2 2.3.0 from Maven Central](https://central.sonatype.com/artifact/net.sf.kxml/kxml2/2.3.0), supply its JAR path and point the fixture to the same Android platform JAR:

```sh
ANDROID_PLATFORM_JAR="$ANDROID_SDK_ROOT/platforms/android-35/android.jar"   python3 bench/rendering-volume.py /path/to/kxml2-2.3.0.jar
```

The kXML2 JAR used for this review has SHA-256 `f264dd9f79a1fde10ce5ecc53221eff24be4c9331c830b7d52f2f08a7b633de2`.

The fixtures exercise local synthetic audio, playback framing and latency, mocked Android permission and UID branches, startup ordering, controls, and local UPnP requests. They do not replace phone and speaker interoperability tests. No speaker is needed.
