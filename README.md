# kishi-protocol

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
