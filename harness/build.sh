#!/bin/zsh
# JNI スタブと kishi.Dump を dex にまとめ、Android（arm64 実機かエミュレータ）へ送る。
#   harness/build.sh            # ビルドだけ
#   harness/build.sh push       # ビルドして /data/local/tmp/kishi へ送る（.so も vendor/ から送る）
set -e
H=${0:A:h}
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
A=$SDK/platform-tools/adb
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}
export PATH=$JAVA_HOME/bin:$PATH
cd $H
rm -rf build && mkdir -p build/classes
javac --release 11 -d build/classes $(find src -name '*.java')
$SDK/build-tools/35.0.0/d8 --min-api 26 --output build $(find build/classes -name '*.class')
mv build/classes.dex build/dump.dex
echo "built: $H/build/dump.dex"
if [ "$1" = push ]; then
  LIB=$H/../vendor/lib/arm64-v8a
  [ -f $LIB/libRazer_IoT_SDK.so ] || { echo "$LIB に .so がない。harness/README.md の「準備」を参照"; exit 1; }
  $A shell mkdir -p /data/local/tmp/kishi
  $A push build/dump.dex $LIB/libRzInterhapticsHapticEncoder.so $LIB/libRazer_IoT_SDK.so /data/local/tmp/kishi/
fi
