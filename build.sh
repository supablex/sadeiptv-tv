#!/bin/zsh
# Build Sade IPTV for Android TV. `./build.sh install` also installs it on $ANDROID_SERIAL (default: Mi TV Stick).
set -e
cd "$(dirname "$0")"
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export PATH=$JAVA_HOME/bin:$PATH
[[ -f local.properties ]] || echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties
./gradlew -q testReleaseUnitTest assembleRelease --console=plain
APK=app/build/outputs/apk/release/app-release.apk
echo "APK: $APK ($(du -h $APK | cut -f1))"
if [[ "$1" == "install" ]]; then
    export ANDROID_SERIAL=${ANDROID_SERIAL:-192.168.0.220:5555}
    adb connect $ANDROID_SERIAL >/dev/null
    adb install -r $APK
fi
