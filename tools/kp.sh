#!/bin/zsh
# Kishi Probe を adb から操作する: kp.sh <cmd> [arg] [wait_sec]
#   例: kp.sh info / kp.sh report / kp.sh play50 1 / kp.sh led ff0000 / kp.sh hif 88,000000
# コマンドの一覧は android/probe/src/main/java/dev/kishi/probe/MainActivity.kt の runCommand。
# 注意: v25 / hif で Set 系（最上位ビットが 0 の id/cmd）を送ると、コントローラー本体の設定が書き換わる。
A=${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}
[ -z "$1" ] && { sed -n 2,5p "$0"; exit 1; }
$A logcat -c
$A shell am start -n dev.kishi.probe/.MainActivity >/dev/null 2>&1   # 前面に出す（コマンドは受け付けない）
sleep 0.5
if [ -n "$2" ]; then
  $A shell am broadcast -n dev.kishi.probe/.AdbCommandReceiver --es cmd "$1" --es arg "$2" >/dev/null
else
  $A shell am broadcast -n dev.kishi.probe/.AdbCommandReceiver --es cmd "$1" >/dev/null
fi
echo "[$(date +%H:%M:%S)] $1 $2"
sleep ${3:-2}
$A logcat -d -s KishiProbe:I AndroidRuntime:E | grep -v 'beginning of' | sed -E 's/^.{31}//'
