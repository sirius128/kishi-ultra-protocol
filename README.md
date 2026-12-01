<a id="english"></a>

# kishi-protocol

**English** | [日本語](#japanese)

A repository of technical research and verification tools for controlling the haptics (vibration) and LEDs of the Razer Kishi Ultra (codename: Denise T1) from your own software.

This is a record of independent technical verification performed on hardware in hand. It is not official Razer information, and this project is not affiliated with Razer Inc. in any way.

## Key findings

- **LED control**: The LEDs can be controlled with the 90-byte HID Feature report (Protocol 2.5) shared across Razer products.
- **Haptics**: The controller does not stream raw PCM audio. Instead, a 15-byte frame (holding amplitude and frequency for 4 points on each of the L/R channels) is sent to the Haptics interface every 60 ms. Vibration driven by hand-built frames has been confirmed on a real Android device.
- **Persistent settings**: Haptics settings are stored on the controller itself. If the gain or EQ is overwritten with 0, the controller stops vibrating no matter which app drives it (this actually happened during the investigation).

See [docs/protocol.md](docs/protocol.md) for the full specification and for how to recover from overwritten settings.

## Repository layout

| Path | Description |
|---|---|
| `docs/protocol.md` | Protocol specification |
| `docs/device_report.json` | Device report read from the real device (also used as encoder input by the harness) |
| `android/` | Two Android verification apps (see [android/README.md](android/README.md)) |
| `android/dump/` | **Kishi Dump**: a read-only app that only reads the settings stored in the controller |
| `android/probe/` | **Kishi Probe**: an app for testing vibration and LEDs (includes the ability to write settings) |
| `harness/` | A harness that calls the Razer SDK (`libRazer_IoT_SDK.so`) without a controller attached (see [harness/README.md](harness/README.md)) |
| `tools/kp.sh` | Shell script for driving Kishi Probe over `adb` |
| `tools/build_dist.sh` | Script that builds both Android apps and writes the APKs to `dist/` |

`vendor/` (third-party files) and `dist/` (built APKs) are not tracked by Git.

## Usage

```sh
tools/build_dist.sh
adb install -r dist/kishi-dump-0.1.apk
```

See [android/README.md](android/README.md) for installation steps and detailed instructions.

## Cautions

- Kishi Probe and some scripts under `tools/` overwrite settings stored on the controller. Always back up the current settings with Kishi Dump before writing anything.
- Do not send `Set` commands whose specification and behavior are not well understood. In particular, never send reset or DFU commands ([protocol.md](docs/protocol.md) §3.4).
- Use the code and tools in this repository at your own risk.

## License

[MIT License](LICENSE). Razer, Kishi and Interhaptics are trademarks of their respective owners. Razer's SDK libraries and configuration files are not covered by this license and are not included in this repository.

---

<a id="japanese"></a>

# kishi-protocol

[English](#english) | **日本語**

Razer Kishi Ultra（コードネーム：Denise T1）の振動（ハプティクス）と LED を、自作のソフトウェアから制御するための技術調査と検証ツールをまとめたリポジトリです。

手元の実機を用いた独立した技術検証の記録であり、Razer の公式情報ではありません。また、Razer 社とは一切関係ありません。

## 主な調査結果

- **LED 制御**: Razer 製品共通の 90 バイト HID Feature レポート（Protocol 2.5）を使って制御できます。
- **振動（ハプティクス）**: 生の PCM 音声をそのままストリーミングする方式ではありません。60ms ごとに 15 バイトのフレーム（L/R 各チャンネル 4 点分の振幅と周波数を格納）を Haptics インターフェースへ送信する仕組みです。Android 実機において、自作フレームで振動することを確認済みです。
- **設定の永続化**: ハプティクス関連の設定値はコントローラー本体に保存されます。ゲインや EQ を 0 で上書きしてしまうと、どのアプリから使っても振動しなくなります（実際に調査中に発生しました）。

仕様の詳細と、設定を上書きしてしまった場合の復旧方法は [docs/protocol.md](docs/protocol.md) を参照してください。

## リポジトリ構成

| パス | 概要 |
|---|---|
| `docs/protocol.md` | プロトコル仕様書 |
| `docs/device_report.json` | 実機から取得したデバイスレポート（harness のエンコーダ入力にも使用） |
| `android/` | Android 向け検証アプリ 2 種（詳細は [android/README.md](android/README.md)） |
| `android/dump/` | **Kishi Dump**: コントローラー内の設定値を読み取るだけの専用アプリ |
| `android/probe/` | **Kishi Probe**: 振動・LED の動作検証アプリ（設定値の書き込み機能を含む） |
| `harness/` | 実機を接続せずに Razer SDK（`libRazer_IoT_SDK.so`）を呼び出すためのハーネス（詳細は [harness/README.md](harness/README.md)） |
| `tools/kp.sh` | `adb` 経由で Kishi Probe を操作するためのシェルスクリプト |
| `tools/build_dist.sh` | 2 つの Android アプリをビルドし、`dist/` に APK を出力するスクリプト |

`vendor/`（第三者のファイル）と `dist/`（ビルド済みの APK）は Git の管理対象外です。

## 使い方

```sh
tools/build_dist.sh
adb install -r dist/kishi-dump-0.1.apk
```

インストール手順や詳しい操作方法は [android/README.md](android/README.md) をご覧ください。

## 注意事項

- Kishi Probe および `tools/` 配下の一部スクリプトは、コントローラー本体に保存されている設定値を書き換えます。書き込みを行う前に、必ず Kishi Dump で現在の設定値をバックアップしてください。
- 仕様や挙動が十分に把握できていない `Set` 系コマンドは送信しないでください。特にリセット系や DFU 系のコマンド（[protocol.md](docs/protocol.md) §3.4）は絶対に送らないでください。
- 本リポジトリのコードやツールの使用は自己責任でお願いします。

## ライセンス

[MIT License](LICENSE) です。Razer、Kishi、Interhaptics は各社の商標です。Razer の SDK ライブラリや設定ファイルは本ライセンスの対象外であり、本リポジトリにも含まれていません。
