# harness：実機なしで `libRazer_IoT_SDK.so` を呼び出す

Razer の SDK（`libRazer_IoT_SDK.so`）を `app_process` 経由で直接呼び出し、USB 通信を行わずに以下の 2 種類の出力を採取するためのハーネスです。

- `Razer_CMD_SDK.makePayload` が生成するパケット（コマンド名と生バイト列の対応）
- `RzInterHapticEncoder` のエンコード出力（PCM 音声から生成される 15 バイトフレーム）

`src/com/win/...` 配下のファイルは、ネイティブライブラリの JNI 関数シグネチャに合わせた**宣言のみのスタブ**であり、Razer の実装コードは含まれていません。

## 準備

本リポジトリには Razer のネイティブライブラリを含めていません。arm64-v8a 版の次の 2 ファイルを各自で用意し、`vendor/lib/arm64-v8a/` に配置してください。

- `libRazer_IoT_SDK.so`（SDK 本体。`Razer_CMD_SDK` などの JNI 関数）
- `libRzInterhapticsHapticEncoder.so`（エンコーダ。SDK 本体が依存する）

cpp version 3.4.5.030300 と 3.4.3.082000 で動作を確認しています。2 つの版で、`cmds` / `reset` / `encode` の出力は、後述の 1 点を除いて一致しました。

- 3.4.5 では `Get/SetInterhapticsHapticIntensityLevel` が Haptics IF の cmd `0xA5` / `0x25` として生成される（3.4.3 では生成されない）。

その後、arm64 の Android 実機またはエミュレータを `adb` で接続します（Apple Silicon 搭載の Mac であれば、arm64 エミュレータをネイティブに実行できます）。

## 実行方法

```sh
harness/build.sh push
adb shell 'cd /data/local/tmp/kishi && CLASSPATH=dump.dex app_process / kishi.Dump cmds'    # 各コマンドのパケットを生成・表示
adb shell 'cd /data/local/tmp/kishi && CLASSPATH=dump.dex app_process / kishi.Dump reset'   # リセット系コマンド（生成のみ）
```

エンコーダの動作を確認する場合は、デバイスレポート（`docs/device_report.json`）とエンコーダパラメータ（`sensa_profile_ent_0716.json`、本リポジトリには含めない）も端末へ転送します。

```sh
adb push docs/device_report.json vendor/sensa_profile_ent_0716.json /data/local/tmp/kishi/
adb shell 'cd /data/local/tmp/kishi && CLASSPATH=dump.dex app_process / kishi.Dump encode device_report.json sensa_profile_ent_0716.json'
```

`.so` ファイルの読み込み先ディレクトリを変更したい場合は、`-Dkishi.libdir=` オプションで指定できます（既定値：`/data/local/tmp/kishi`）。
