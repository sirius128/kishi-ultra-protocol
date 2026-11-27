# Android アプリ

| モジュール | アプリ名 | パッケージ名 | 概要 |
|---|---|---|---|
| `probe/` | Kishi Probe | `dev.kishi.probe` | 振動と LED を直接制御する検証用アプリ。**コントローラーの設定を書き換える操作を含みます** |
| `dump/` | Kishi Dump | `dev.kishi.dump` | 設定値を読み取るだけの専用アプリ。`Get` 以外のコマンドを送信するコードを含みません |

Kishi Dump に書き込み処理が誤って混入しないよう、これら 2 つのアプリは意図的にプロトコル実装を共通化せず、完全に独立して実装しています。

どちらも `minSdk 26` / `targetSdk 35` で、外部ライブラリには依存していません。

## ビルド方法

```sh
tools/build_dist.sh          # リポジトリのルートで実行。dist/kishi-{probe,dump}-<version>.apk を生成
```

Android Studio を使わずにビルドする場合は、JDK 17 以上と Android SDK（`build-tools` 35）が必要です。`android/local.properties` に `sdk.dir=…` を記述するか、環境変数 `ANDROID_HOME` を設定してください。

## インストール方法

Kishi 本体がスマートフォンの USB-C ポートを占有するため、`adb` はワイヤレスデバッグ経由で接続します。

1. 端末の「開発者向けオプション → ワイヤレスデバッグ」を有効にします。
2. `adb pair <IP>:<ペア用ポート>` を実行した後、`adb connect <IP>:<ポート>` で接続します。
3. `adb install -r dist/kishi-dump-<version>.apk` でインストールします。

ビルドされた APK はローカルのデバッグ鍵で署名されます。別の PC でビルドした APK を上書きインストールする場合は、既存のアプリを先にアンインストールしてください。

また、他のアプリが Kishi を使用していると、USB インターフェースを取得できない場合があります。実行前にこれらのアプリを終了しておいてください。

---

## Kishi Dump

コントローラー本体に保存されている設定値を読み取り、JSON 形式で表示するアプリです。手元の個体だけでなく、未変更の個体から設定値を確認する用途も想定しています。

- アプリを起動すると自動で読み取りを開始します（初回は USB 接続の許可ダイアログが表示されます）。コントローラーを挿し直した際も自動で再読込します。
- 画面上のボタン：**再読込** / **保存**（`Download/kishi_dump_<日時>.json` へ保存）/ **共有** / **コピー**。ファイルへの自動保存は行いません。
- 取得対象：ファームウェアバージョン、入力モード、DFU 情報、LED 輝度、Haptics インターフェースの `Mode`・各ゲイン・`EQ`・`MotorFeature`・`BandGain`（`ALL` / `R` / `L`）、およびデバイスレポート。
- シリアル番号（V25 `00/82`）は取得しません。

**安全機構**: `ReadOnlyKishi.kt` の送信関数では、最上位ビット（`0x80`）が立っている `Get` コマンド以外は例外を送出し、送信をブロックするよう実装しています。

`adb` からの実行：
`adb shell am start -n dev.kishi.dump/.DumpActivity --es cmd dump` を実行し、`adb logcat -s KishiDump` で出力を確認できます。

---

## Kishi Probe

振動や LED の制御コマンドを直接コントローラーへ送信する検証用アプリです。

| 区分 | ボタン | 設定の書き込み |
|---|---|---|
| 接続 | 接続 / 権限、情報読取、デバイスレポート | なし（読み取りのみ） |
| 有効化 | 有効化 (V25)、有効化 (Haptics IF) | **あり**（`Mode` および各ゲインを `100` に書き換える） |
| ストリーム | 50Hz / 80Hz / 30Hz 1 秒（SDK エンコーダの出力） | `StreamFrame` 送信のみ（保存設定は変更しない） |
| 自作フレーム | 振幅・周波数スライダー、再生、L/R 交互、停止 | `StreamFrame` 送信のみ |
| LED | 赤・緑・青・4 色、消灯、Effect、明るさ MAX | **あり**（LED 設定を変更） |
| 旧方式 | 旧 PCM 60Hz | 未検証 |

コントローラーの設定値を変更する前には、必ず Kishi Dump で現在の値をバックアップしておいてください。

### `adb` からの操作

`tools/kp.sh <cmd> [arg] [待ち秒]` を使うと、コマンドの実行とログの確認を行えます。利用可能なコマンドの一覧は `MainActivity.runCommand` を参照してください。

```sh
tools/kp.sh info              # デバイス情報の読み取り
tools/kp.sh play50 1          # 50Hz の振動を 1 秒間再生
tools/kp.sh custom 63,50,63,80,2
tools/kp.sh led ff0000
tools/kp.sh hif 8d,000000     # 任意の Haptics IF コマンドを送信（Get 系は安全）
tools/kp.sh v25 00,81         # 任意の V25 コマンドを送信（リセット・DFU 系は拒否）
```

コマンドは `AdbCommandReceiver` へのブロードキャスト経由で受け渡されます。このレシーバーには `android.permission.DUMP` 権限を要求しているため、`adb`（`shell`）以外の通常アプリからは操作できません。

### ファイル構成

| ファイル | 役割 |
|---|---|
| `Protocol.kt` | V25 の 90 バイトレポート、Haptics IF パケット、15 バイトフレーム生成、および旧 PCM フレームの実装 |
| `KishiUsb.kt` | インターフェース名による USB 接続管理。V25 の `SET`/`GET_REPORT` 通信と、Haptics の Interrupt OUT / 専用スレッドによる IN 受信を担当 |
| `MainActivity.kt` | 画面 UI およびコマンドのディスパッチ処理 |
| `AdbCommandReceiver.kt` | `adb` 専用のブロードキャスト受信窓口 |
