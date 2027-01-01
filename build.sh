#!/bin/sh
# Builds the LSPosed module APK -> build/MotoLauncherTweaks.apk. "./build.sh debug" = the .test app.
set -eu
cd "$(dirname "$0")"
V=${1:-release}
case $V in debug) T=Debug ;; *) T=Release ;; esac
sh ./gradlew --no-daemon -q ":app:assemble$T"
mkdir -p build
N=MotoLauncherTweaks; [ "$V" = debug ] && N=$N-test
cp "app/build/outputs/apk/$V/app-$V.apk" "build/$N.apk"
echo "Built build/$N.apk"
