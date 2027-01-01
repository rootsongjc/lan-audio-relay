#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")"
sdk="${ANDROID_SDK_ROOT:-$PWD/.sdk}"
platform="${ANDROID_PLATFORM_JAR:-$sdk/platforms/android-35/android.jar}"
tools="${ANDROID_BUILD_TOOLS:-$sdk/build-tools/35.0.1}"
[[ -f "$platform" ]] || platform="$sdk/android-35/android.jar"
[[ -x "$tools/aapt2" ]] || tools="$sdk/android-15"
[[ -r "$platform" && -x "$tools/aapt2" ]] || {
  echo 'Android API 35 and Build Tools 35.0.1 required. Set ANDROID_SDK_ROOT or see README.md.' >&2
  exit 1
}
mkdir -p .build
work="$(mktemp -d "$PWD/.build/run.XXXXXX")"
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/classes" "$work/dex" "$work/generated"
"$tools/aapt2" compile --dir res -o "$work/resources.zip"
"$tools/aapt2" link -I "$platform" --manifest AndroidManifest.xml -A assets -0 wav --java "$work/generated" -o "$work/base.apk" "$work/resources.zip"
find src "$work/generated" -name '*.java' -print0 | xargs -0 javac --release 8 -Xlint:all,-options -classpath "$platform" -d "$work/classes"
jar cf "$work/code.jar" -C "$work/classes" .
"$tools/d8" --min-api 29 --lib "$platform" --output "$work/dex" "$work/code.jar"
(cd "$work/dex" && zip -q "$work/base.apk" classes.dex)
"$tools/zipalign" -f 4 "$work/base.apk" "$work/aligned.apk"
apk=jbl-wifi-audio-0.14-unsigned.apk
mv "$work/aligned.apk" "$PWD/.build/$apk"
printf '%s\n' "$PWD/.build/$apk"
