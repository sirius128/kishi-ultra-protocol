#!/bin/zsh
# Kishi Probe / Kishi Dump をビルドし、配布用の APK を dist/ に置く。
#   tools/build_dist.sh
# 署名はローカルのデバッグ鍵（~/.android/debug.keystore）。別の PC でビルドした APK とは
# 署名が違うので、上書きインストールするときは先にアンインストールが必要。
set -e
ROOT=${0:A:h:h}
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}
cd $ROOT/android
./gradlew -q assembleDebug
mkdir -p $ROOT/dist
rm -f $ROOT/dist/*.apk(N) $ROOT/dist/SHA256SUMS
for m in probe dump; do
  v=$(sed -nE 's/.*versionName = "(.*)".*/\1/p' $m/build.gradle.kts)
  cp $m/build/outputs/apk/debug/$m-debug.apk $ROOT/dist/kishi-$m-$v.apk
done
cd $ROOT/dist && shasum -a 256 *.apk > SHA256SUMS && ls -l && cat SHA256SUMS
