<a id="english"></a>

# Razer Kishi Ultra (Denise T1) Protocol Specification

**English** | [日本語](#japanese)

This document describes the protocol as established by testing on real hardware (firmware 2.4 / 2.5) and by analyzing the output of Razer's SDK library `libRazer_IoT_SDK.so`.

**Notation**: All byte sequences are written in hexadecimal. "BE" means a 2-byte big-endian integer.

---

## 1. Device information

The codename is **Denise T1** and the vendor ID (VID) is `0x1532`.

| PID | Mode | Protocol 2.5 interface | Haptics interface |
|---|---|---|---|
| `0x071A` | HID | Yes | Yes |
| `0x0037` | XInput | Yes | Yes |
| `0x0719` | XInput+ | — | — |
| `0x071D` | macOS / iOS compatible (MFi) | **No** | Yes (but vibration does not work) |

- The current input mode can be read with Protocol 2.5 `GetControlInputMode` (`0C/8A`) (`01` = HID, `02` = XInput).
- For reference, the HID-mode PID of the Kishi V3 is `0x0721` and that of the Kishi V3 Pro is `0x0724`.

## 2. USB interfaces

Identify each interface by its **`iInterface` string descriptor**, not by its number. The layout when connected in HID mode on Android is:

| # | Interface name | Purpose |
|---|---|---|
| 0, 1 | (none) | Standard gamepad input, etc. |
| 2 | `Razer Notify (*)` | Unknown |
| 3 | `Razer Protocol2.5` | Settings, LEDs, device info. Uses 90-byte HID Feature reports (§3) |
| 4 | `Razer HD Haptics Specifications` | Haptics control and streaming. Uses 64-byte Interrupt IN/OUT (§4) |

HID report descriptor of the Haptics interface (Usage Page `0x0E` Haptics, Usage `0x2000`):

```
85 01  In : [3B vendor][1B usage 0x2001-0x20FF][59B vendor]   64B
85 02  Out: same as above                                      64B
85 03  In : [63B vendor]
85 04  Out: [63B vendor]
```

---

## 3. Protocol 2.5 (V25)

### 3.1 Transfer method

```
Send:    controlTransfer(0x21, 0x09 SET_REPORT, 0x0300, ifaceId, buf, 90, timeout)
Receive: controlTransfer(0xA1, 0x01 GET_REPORT, 0x0300, ifaceId, buf, 90, timeout)
```

After sending a command, poll with `GET_REPORT` every few milliseconds until `status` is no longer `BUSY`.

### 3.2 90-byte report structure

```
offset  size  field
0       1     status             0=NEW, 1=BUSY, 2=OK, 3=FAIL, 4=TIMEOUT, 5=UNSUPPORTED
1       1     transaction id     (0 works)
2       2     remaining packets
4       1     protocol type
5       1     data size          (byte length of args)
6       1     command class
7       1     command id         (MSB set = Get)
8       80    args
88      1     checksum           XOR of bytes[2..87]
89      1     reserved           0
```

This format is identical to `razer_report` as defined in OpenRazer.

### 3.3 Commands

| Command | Class/ID | Args | Behavior on Kishi Ultra |
|---|---|---|---|
| `GetFirmwareVersion` | `00/81` | — | `02 05 00 00` (= 2.5.0.0) |
| `GetSerialNumber` | `00/82` | — | Responds (identifies the individual unit; avoid recording or sharing it) |
| `GetDeviceMode` | `00/84` | — | `00 00` |
| `GetControlInputMode` | `0C/8A` | — | `01` (HID) / `02` (XInput) |
| `GetDFUDeviceInformation` | `10/80` | — | `07260020000000071a…` |
| `SetChromaFrame` | `0F/03` | `[0, 0, 0, start, end, R,G,B × n]` | **Changes LED color** (4 zones: `start=0`, `end=3`) |
| `SetChromaEffect` | `0F/02` | `[1, 0, effect, p1, p2, p3, colors…]` (`OFF=0`, `STATIC=1`) | Supported |
| `Set/GetChromaBrightness` | `0F/04`, `0F/84` | `[1, 0, value]` | Default is `0xFF` (may have been changed to `0x80`) |
| `GetChromaEffect` | `0F/82` | — | Supported |
| `SetLEDEffect` | `03/02` | `[0, 0x13, effect]` | Controls the power LED |
| Interhaptics commands | `16/xx` | Same command IDs and payloads as the Haptics interface (§4.2) | Both read and write supported |
| `SetHapticStateControl` / `SetHapticIntensity` | `11/01`, `11/02` | — | `FAIL` (for older models) |
| `Set/GetMasterVolume` | `08/06`, `08/86` | — | `FAIL` |

When sending `StreamFrame` (`16/0E`) via V25, passing the 15-byte payload as-is returns `FAIL`, but wrapping it as `[01] + 64B` (65 bytes total) returns `OK`. For normal use, however, use the dedicated Haptics interface.

### 3.4 Reset / DFU commands (do not send)

| Command | Class/ID | Status / notes |
|---|---|---|
| `SetDeviceFactoryDefaultSettings` | `00/3E` | Argument format unknown |
| `GetDeviceFactoryDefaultSettings` | `00/BE` | `TIMEOUT` (probably not implemented) |
| `SetProfileReset` / `GetProfileReset` | `05/0B`, `05/8B` | `Get` returns `TIMEOUT` |
| `SetDFUChipSelection` | `10/00` | **DFU-related; never send this command** |
| `SetFactoryReset`, `SetDeviceReset` | — | Not generated for V25 or the Haptics interface (for other paths such as BLE) |

The Haptics interface has no command for resetting settings, and there is no known way to restore the haptics settings to factory defaults.

---

## 4. Haptics interface

### 4.1 Packet format

```
Out (Report 2): [02][len][00][01][cmd][payload…]      zero-padded to 64 bytes. len = 4 + payload length
In  (Report 1): [01][len][status][01][cmd][payload…]  status: 0 = OK, 1 = unsupported or invalid argument
```

- Sending an unsupported command returns a packet almost identical to what was sent, with `status = 1`.
- Payloads longer than 59 bytes are split across packets: send `02 3f 80 01 <cmd> <59B>` followed by `02 <len> 01 02 <cmd> <rest>` (`0x80` in byte 2 indicates that more packets follow; byte 3 is a 1-based packet number).

### 4.2 Commands

A `Get` command ID is the corresponding `Set` command ID plus `0x80`. A `Get` request payload is normally `[usage][bodyPart 2B]`; only `Mode` and `BandGain` take just `[usage]`.

| Set | Get | Command | Payload (Set request / Get response) |
|---|---|---|---|
| `07` | `87` | `Mode` | `[usage]`. `0` = DESIGN (normal), `2` = ERM. `1` (A2H) is unsupported |
| `08` | `88` | `HapticsGain` | `[usage][bodyPart 2B][value BE]`. **Vibration strength setting (§4.4)** |
| `09` | `89` | `PerceptionVolume` | Same as above |
| `0A` | `8A` | `TransientVolume` | `Get` returns only `[usage]` |
| `0B` | `8B` | `SignalGain` | `[usage][bodyPart 2B][value BE]` |
| `0C` | `8C` | `BandGain` | `[usage][count][value BE × count]` |
| `0D` | `8D` | `EqualizationParameter` | See §4.3 |
| `0E` | — | `StreamFrame` | 15-byte haptics frame (§5) |
| `0F` | `8F` | `MotorFeature` | See §4.3 |
| `25` | `A5` | `HapticIntensityLevel` | Only in SDK 3.4.5. Set: `[usage][value BE]`, Get: `[usage]`. **Not yet confirmed on hardware** |
| — | `90` | `MetadataLength` | Response: `[len BE]` (`873`) |
| — | `91` | `MetadataContent` | Request: `[offset BE][n]`, response: `[offset BE][n][data]` (device report JSON, §4.5) |

`bodyPart` values: `ALL` = `00 00`, right palm (`116`) = `00 74`, left palm (`216`) = `00 D8`. However, reading with `ALL`, `R`, or `L` all return the same value.

### 4.3 Parameter structures

Field names follow the definitions used in related Razer products (the meaning of each field is partly inferred from its name). All numeric fields are 2-byte big-endian.

```
MotorFeature (13B): [usage][bodyPart 2B][f0][dF0p][dF0n][fMin][fMax]
EQ           (25B): [usage][bodyPart 2B][pa20][pa40][pa60][pa80][pa100][pa200][pa300][pa500][paf0][paf0p][paf0n]
BandGain          : [usage][count][gain × count]
```

### 4.4 Settings stored on the device

The haptics settings are **persisted on the controller itself** and survive power cycles. In normal use, only the vibration strength `HapticsGain` is expected to change; the other items are meant to stay at their factory values.

The table below shows values read with Kishi Dump from a separate unit (FW 2.5.0.0) that was not affected by the overwrite accident. The same values (except `HapticsGain`) have been written back to the author's test unit.

| Item | Value | Notes |
|---|---|---|
| `Mode` | `0` | |
| `HapticsGain` | `67` | Vibration strength. Used in 7 steps: 0, 17, 33, 50, 67, 83, 100. Unknown whether this is the factory value |
| `PerceptionVolume` | `100` | |
| `TransientVolume` | `00` | |
| `SignalGain` | `100` | |
| `BandGain` | `100 × 3` | |
| `EQ` | pa20 `40` / pa40 `49` / pa60 `67` / pa80 `97` / pa100–pa500 `107` / paf0 `22` / paf0p `44` / paf0n `35` | Raw data `0028 0031 0043 0061 006b 006b 006b 006b 0016 002c 0023`. **Setting all points to 0 stops vibration** |
| `MotorFeature` | `f0=50`, `dF0p=55`, `dF0n=45`, `fMin=30`, `fMax=400` | Raw data `0032 0037 002d 001e 0190` |

- Writing to bodyPart ALL (`00 00`) applies the same value to R and L as well.
- If vibration stops after accidentally overwriting values with 0 or similar, writing the values in this table back to bodyPart ALL restores it (confirmed on the test unit). Always save the current values with Kishi Dump before writing.
- `EQ` and `MotorFeature` may be factory-calibrated per unit (unconfirmed, since no data from a second unit onward is available).
- Since the `paf0` values are small, they are presumed to be a correction that attenuates the region around the resonance frequency (f0 = 50 Hz).

### 4.5 Device report (available via `0x91`)

```json
{"Bodypart":[
  {"BodypartID":216,"Characteristics":{"Resolution":{"AllEqual":1,"Angle":1,"Height":1,"Offset":0},
   "ValueReport":[{"ActuatorType":2,"FrequencyMax":400,"FrequencyMin":30,"FrequencyResonance":50,"Height":0,"Theta":0}]},
   "Perception":1,"StreamCharacteristics":{"Bands":3,"Points":4,"Transients":2}},
  {"BodypartID":116, …same as above…}],
 "DeviceName":"Denise T1","Manufacturer":"Razer","InterhapticsID":10000000,"NumberBodyPart":2,
 "StreamBodyType":1,"TargetingType":1,"Version":"1.0","Supported mode":"0,2","SepecialModeID":0}
```

The full JSON is in [device_report.json](device_report.json).

---

## 5. Stream frame (15 bytes / 60 ms)

The payload passed to `SetInterhapticsStreamFrame` (Haptics interface command `0x0E`). One frame is sent every 60 ms.

```
02 13 00 01 0e <15B>    (zero-padded to 64 bytes)
```

### 5.1 Bit layout

Bits are stored **MSB first** (`bit i = (buf[i>>3] >> (7 - (i&7))) & 1`; each field is also MSB first internally).

```
bit 0–6     duration            Duration (ms, 0–127). The SDK encoder uses 127; game rumble uses 30
bit 7       L band flag         1
bit 8–59    L data              4 points × [amplitude 6bit][frequency 7bit]
bit 60      L band terminator   0 (when there are fewer than 3 bands)
bit 61      L transient flag    0 (if 1, followed by [amp 6bit][freq 7bit][timestamp 7bit])
bit 62      R band flag         1
bit 63–114  R data              4 points × [amplitude 6bit][frequency 7bit]
bit 115–    R terminator and zero padding
```

- Each frame holds 4 points (15 ms apart). ch0 is left (L), ch1 is right (R).
- Frequency is computed as `(Hz − 30) / ((400 − 30) / 127)`. Examples: 30 Hz → 5, 50 Hz → 7, 80 Hz → 12, 120 Hz → 18.
- Amplitude ranges from 0 to 63. Game rumble is converted as `motor(0–255) / 255 × 63` with frequency `0`.
- Silent frame: `ff 00 00 00 00 00 00 02 00 00 00 00 00 00 00`.
- A 4-byte payload format `0 (7bit) | 0 (8bit) | low (8bit) | high (8bit)` exists for a legacy special mode (not tested).

### 5.2 SDK encoder output examples

Examples of 15-byte frames produced from 4000 Hz stereo sine-wave input (240 samples/ch).

| Input signal | 15-byte frame |
|---|---|
| Silence | `ff0000000000000200000000000000` |
| 50 Hz L/R | `fffc3fe1ff0ff873f87fc3fe1ff0e0` |
| 50 Hz L only | `fffc3fe1ff0ff872007003801c00e0` |
| 30 Hz L/R | `fffc2fe17f0bf853f85fc2fe17f0a0` |
| 80 Hz L/R | `fffc67e33f19f8c3f8cfc67e33f180` |
| 120 Hz L/R | `fffc97e4bf25f923f92fc97e4bf240` |

The SDK encoder applies heavy compression: for input amplitudes in the 0.1–1.0 range, the output amplitude sticks at or near the maximum of `63`. Frequency components above 150 Hz come out as `0`.

### 5.3 SDK processing pipeline

```
PCM s16 stereo, 4000 Hz, 240 samples/ch (60 ms)
  → RzInterHapticEncoder (libRzInterhapticsHapticEncoder.so)
      setupEncoder(deviceReportJson) / updateEncoderParametersFromJSONOnDevice(params)
      encodeHapticsOnDevice(pcm, channels=2, sampleRate, gain=1.0) → getHapticPayload(15B)
  → makePayload(5, "SetInterhapticsStreamFrame", 15B) = 02 13 00 01 0e <15B>
  → Interrupt OUT on the Haptics interface
```

Encoder parameters are supplied in the file `sensa_profile_ent_0716.json` (not included in this repository). Main settings: input 0–150 Hz mapped to output 30–100 Hz, amplitude window 40 ms, frequency window 125 ms, transients disabled, compressor settings `amp_comp = 0.25` / `ratio = 0.3` / `gamma = 5`.

---

## 6. Legacy format: raw PCM (does not work on Kishi Ultra)

A format for older models. It did not work when tested on a real Kishi Ultra.

```
64B: [55 AA 00 00 00 00 00 30 FE id] [s16le × 24, 4000Hz] [XOR(bytes[2..57])] [00 × 5]
     id: 0x78 mono / 0x79 stereo / 0x7A stop
```

---

<a id="japanese"></a>

# Razer Kishi Ultra（Denise T1）プロトコル仕様

[English](#english) | **日本語**

本ドキュメントは、実機（ファームウェア 2.4 / 2.5）での動作検証および Razer の SDK ライブラリ `libRazer_IoT_SDK.so` の出力解析によって確定したプロトコル仕様をまとめたものです。

**表記ルール**: バイト列はすべて 16 進数で表記します。「BE」は 2 バイトのビッグエンディアン整数を意味します。

---

## 1. デバイス情報

コードネームは **Denise T1**、ベンダー ID（VID）は `0x1532` です。

| PID | モード | Protocol 2.5 インターフェース | Haptics インターフェース |
|---|---|---|---|
| `0x071A` | HID | あり | あり |
| `0x0037` | XInput | あり | あり |
| `0x0719` | XInput+ | — | — |
| `0x071D` | macOS / iOS 互換（MFi） | **なし** | あり（ただし振動は動作しない） |

- 現在の入力モードは、Protocol 2.5 の `GetControlInputMode`（`0C/8A`）で取得できます（`01` = HID、`02` = XInput）。
- 参考として、Kishi V3 の HID モードは `0x0721`、Kishi V3 Pro の HID モードは `0x0724` です。

## 2. USB インターフェース

各インターフェースは番号ではなく、**`iInterface` の文字列ディスクリプタ**で判別してください。Android 上で HID モードとして接続した際の構成は以下のとおりです。

| # | インターフェース名 | 用途 |
|---|---|---|
| 0, 1 | （なし） | 標準的なゲームパッド入力など |
| 2 | `Razer Notify (*)` | 不明 |
| 3 | `Razer Protocol2.5` | 設定・LED・デバイス情報。90 バイトの HID Feature レポートを使用（§3） |
| 4 | `Razer HD Haptics Specifications` | ハプティクス制御・ストリーミング。64 バイトの Interrupt IN/OUT を使用（§4） |

Haptics インターフェースの HID レポートディスクリプタ（Usage Page `0x0E` Haptics、Usage `0x2000`）：

```
85 01  In : [3B vendor][1B usage 0x2001-0x20FF][59B vendor]   64B
85 02  Out: 同上                                                64B
85 03  In : [63B vendor]
85 04  Out: [63B vendor]
```

---

## 3. Protocol 2.5（V25）

### 3.1 送受信方式

```
送信: controlTransfer(0x21, 0x09 SET_REPORT, 0x0300, ifaceId, buf, 90, timeout)
受信: controlTransfer(0xA1, 0x01 GET_REPORT, 0x0300, ifaceId, buf, 90, timeout)
```

コマンドを送信した後は、`status` が `BUSY` でなくなるまで数ミリ秒間隔で `GET_REPORT` をポーリングします。

### 3.2 90 バイトのレポート構造

```
offset  size  フィールド
0       1     status             0=NEW, 1=BUSY, 2=OK, 3=FAIL, 4=TIMEOUT, 5=UNSUPPORTED
1       1     transaction id     （0 で動作）
2       2     remaining packets
4       1     protocol type
5       1     data size          （args のバイト長）
6       1     command class
7       1     command id         （最上位ビットが 1 の場合は Get）
8       80    args
88      1     checksum           bytes[2..87] の XOR
89      1     reserved           0
```

このフォーマットは、OpenRazer で定義されている `razer_report` と同一です。

### 3.3 コマンド一覧

| コマンド | Class/ID | 引数（args） | Kishi Ultra での挙動 |
|---|---|---|---|
| `GetFirmwareVersion` | `00/81` | — | `02 05 00 00`（= 2.5.0.0） |
| `GetSerialNumber` | `00/82` | — | 応答あり（個体識別情報のため記録・共有は避けること） |
| `GetDeviceMode` | `00/84` | — | `00 00` |
| `GetControlInputMode` | `0C/8A` | — | `01`（HID） / `02`（XInput） |
| `GetDFUDeviceInformation` | `10/80` | — | `07260020000000071a…` |
| `SetChromaFrame` | `0F/03` | `[0, 0, 0, start, end, R,G,B × n]` | **LED の色が変化**（4 ゾーン：`start=0`, `end=3`） |
| `SetChromaEffect` | `0F/02` | `[1, 0, effect, p1, p2, p3, colors…]`（`OFF=0`, `STATIC=1`） | 対応 |
| `Set/GetChromaBrightness` | `0F/04`, `0F/84` | `[1, 0, value]` | 既定値は `0xFF`（`0x80` に変更されている場合もある） |
| `GetChromaEffect` | `0F/82` | — | 対応 |
| `SetLEDEffect` | `03/02` | `[0, 0x13, effect]` | 電源 LED の制御 |
| Interhaptics 系コマンド | `16/xx` | Haptics インターフェースと同じコマンド ID・ペイロード（§4.2） | 読み書きともに対応 |
| `SetHapticStateControl` / `SetHapticIntensity` | `11/01`, `11/02` | — | `FAIL`（旧世代機種向け） |
| `Set/GetMasterVolume` | `08/06`, `08/86` | — | `FAIL` |

V25 経由で `StreamFrame`（`16/0E`）を送る場合、15 バイトのペイロードをそのまま渡すと `FAIL` になりますが、`[01] + 64B`（計 65 バイト）の形式で包むと `OK` が返ります。ただし、通常の用途では専用の Haptics インターフェースを使用してください。

### 3.4 リセット・DFU 系コマンド（送信禁止）

| コマンド | Class/ID | 状況・注意点 |
|---|---|---|
| `SetDeviceFactoryDefaultSettings` | `00/3E` | 引数の仕様が不明 |
| `GetDeviceFactoryDefaultSettings` | `00/BE` | `TIMEOUT`（未実装と思われる） |
| `SetProfileReset` / `GetProfileReset` | `05/0B`, `05/8B` | `Get` は `TIMEOUT` |
| `SetDFUChipSelection` | `10/00` | **DFU 関連コマンドのため、絶対に送信しないこと** |
| `SetFactoryReset`, `SetDeviceReset` | — | V25 や Haptics インターフェース向けには生成されない（BLE など別経路用） |

Haptics インターフェースには設定リセット用のコマンドが存在せず、ハプティクス設定を工場出荷時へ戻す既知の手段はありません。

---

## 4. Haptics インターフェース

### 4.1 パケット形式

```
Out (Report 2): [02][len][00][01][cmd][payload…]      64 バイトまでゼロ埋め。len = 4 + payload 長
In  (Report 1): [01][len][status][01][cmd][payload…]  status: 0 = OK、1 = 未対応または引数不正
```

- 未対応のコマンドを送ると、送信内容とほぼ同じパケットが `status = 1` の状態でそのまま返ってきます。
- ペイロードが 59 バイトを超える場合は複数パケットに分割します：`02 3f 80 01 <cmd> <59B>` に続けて `02 <len> 01 02 <cmd> <残り>` を送信します（byte 2 の `0x80` は後続パケットありを示し、byte 3 は 1 始まりのパケット番号です）。

### 4.2 コマンド一覧

`Get` コマンドは、対応する `Set` コマンド ID に `0x80` を加算した値になります。`Get` リクエストのペイロードは原則 `[usage][bodyPart 2B]` ですが、`Mode` と `BandGain` のみ `[usage]` だけを指定します。

| Set | Get | コマンド名 | ペイロード（Set リクエスト / Get レスポンス） |
|---|---|---|---|
| `07` | `87` | `Mode` | `[usage]`。`0` = DESIGN（通常）、`2` = ERM。`1`（A2H）は未対応 |
| `08` | `88` | `HapticsGain` | `[usage][bodyPart 2B][value BE]`。**振動強度の設定値（§4.4）** |
| `09` | `89` | `PerceptionVolume` | 同上 |
| `0A` | `8A` | `TransientVolume` | `Get` では `[usage]` のみが返る |
| `0B` | `8B` | `SignalGain` | `[usage][bodyPart 2B][value BE]` |
| `0C` | `8C` | `BandGain` | `[usage][count][value BE × count]` |
| `0D` | `8D` | `EqualizationParameter` | §4.3 を参照 |
| `0E` | — | `StreamFrame` | 15 バイトのハプティクスフレーム（§5） |
| `0F` | `8F` | `MotorFeature` | §4.3 を参照 |
| `25` | `A5` | `HapticIntensityLevel` | SDK 3.4.5 にのみ存在。Set：`[usage][value BE]`、Get：`[usage]`。**実機での応答は未確認** |
| — | `90` | `MetadataLength` | 応答：`[len BE]`（`873`） |
| — | `91` | `MetadataContent` | 要求：`[offset BE][n]`、応答：`[offset BE][n][data]`（デバイスレポート JSON、§4.5） |

`bodyPart` の指定値は、`ALL` = `00 00`、右手のひら（`116`）= `00 74`、左手のひら（`216`）= `00 D8` です。ただし、`ALL` / `R` / `L` のいずれを指定して読み出しても同じ値が返ります。

### 4.3 パラメータ構造体

フィールド名は Razer の関連製品で使われている定義に合わせています（各フィールドの意味には名前からの推定を含みます）。数値フィールドはすべて 2 バイトのビッグエンディアンです。

```
MotorFeature (13B): [usage][bodyPart 2B][f0][dF0p][dF0n][fMin][fMax]
EQ           (25B): [usage][bodyPart 2B][pa20][pa40][pa60][pa80][pa100][pa200][pa300][pa500][paf0][paf0p][paf0n]
BandGain          : [usage][count][gain × count]
```

### 4.4 本体に保存される設定値

ハプティクスの各種設定値は**コントローラー本体に永続化されており**、電源を切っても保持されます。通常の利用で変更されるのは振動強度の `HapticsGain` だけと考えられ、その他の項目は出荷時の値のまま使われる想定です。

下表は、上書き事故の影響を受けていない別個体（FW 2.5.0.0）を Kishi Dump で読んだ値です。筆者の検証機にも同じ値を書き戻しています（`HapticsGain` を除く）。

| 項目 | 値 | 備考 |
|---|---|---|
| `Mode` | `0` | |
| `HapticsGain` | `67` | 振動強度の設定値。0, 17, 33, 50, 67, 83, 100 の 7 段階で使われる。工場出荷時の値かどうかは不明 |
| `PerceptionVolume` | `100` | |
| `TransientVolume` | `00` | |
| `SignalGain` | `100` | |
| `BandGain` | `100 × 3` | |
| `EQ` | pa20 `40` / pa40 `49` / pa60 `67` / pa80 `97` / pa100〜pa500 `107` / paf0 `22` / paf0p `44` / paf0n `35` | 生データ `0028 0031 0043 0061 006b 006b 006b 006b 0016 002c 0023`。**全点 0 にすると振動しなくなる** |
| `MotorFeature` | `f0=50`, `dF0p=55`, `dF0n=45`, `fMin=30`, `fMax=400` | 生データ `0032 0037 002d 001e 0190` |

- bodyPart ALL（`00 00`）に書き込むと、R / L にも同じ値が反映されます。
- 誤って 0 などで上書きして振動しなくなった場合は、この表の値を bodyPart ALL に書き戻すと復旧します（検証機で確認済み）。書き込む前に、必ず現在の値を Kishi Dump で保存してください。
- `EQ` と `MotorFeature` は、個体ごとに工場で調整された値である可能性があります（2 台目以降のデータが無いため未確認）。
- `paf0` 系が小さいことから、共振周波数（f0 = 50Hz）付近を抑える補正と推定しています。

### 4.5 デバイスレポート（`0x91` で取得可能）

```json
{"Bodypart":[
  {"BodypartID":216,"Characteristics":{"Resolution":{"AllEqual":1,"Angle":1,"Height":1,"Offset":0},
   "ValueReport":[{"ActuatorType":2,"FrequencyMax":400,"FrequencyMin":30,"FrequencyResonance":50,"Height":0,"Theta":0}]},
   "Perception":1,"StreamCharacteristics":{"Bands":3,"Points":4,"Transients":2}},
  {"BodypartID":116, …同上…}],
 "DeviceName":"Denise T1","Manufacturer":"Razer","InterhapticsID":10000000,"NumberBodyPart":2,
 "StreamBodyType":1,"TargetingType":1,"Version":"1.0","Supported mode":"0,2","SepecialModeID":0}
```

JSON の全文は [device_report.json](device_report.json) にあります。

---

## 5. ストリームフレーム（15 バイト / 60ms）

`SetInterhapticsStreamFrame`（Haptics インターフェースのコマンド `0x0E`）に渡すペイロードです。60ms ごとに 1 フレームを送信します。

```
02 13 00 01 0e <15B>    （64 バイトまでゼロ埋め）
```

### 5.1 ビットレイアウト

ビット列は **MSB ファースト**で格納されます（`bit i = (buf[i>>3] >> (7 - (i&7))) & 1`。各フィールド内部も MSB が先頭です）。

```
bit 0–6     duration            持続時間（ms、0–127）。SDK エンコーダは 127、ゲームのランブル振動は 30 を使用
bit 7       L band フラグ       1
bit 8–59    L データ            4 点 × [amplitude 6bit][frequency 7bit]
bit 60      L band 終端         0（バンド数が 3 未満の場合）
bit 61      L transient フラグ  0（1 の場合、続けて [amp 6bit][freq 7bit][timestamp 7bit] が入る）
bit 62      R band フラグ       1
bit 63–114  R データ            4 点 × [amplitude 6bit][frequency 7bit]
bit 115–    R 終端およびゼロパディング
```

- 1 フレームあたり 4 点（15ms 間隔）のデータを持ちます。ch0 が左（L）、ch1 が右（R）です。
- 周波数の計算式は `(Hz − 30) / ((400 − 30) / 127)` です。例：30Hz → 5、50Hz → 7、80Hz → 12、120Hz → 18。
- 振幅（amplitude）の範囲は 0〜63 です。ゲームのランブル振動では `motor(0〜255) / 255 × 63`、周波数 `0` として変換されます。
- 無音フレーム：`ff 00 00 00 00 00 00 02 00 00 00 00 00 00 00`。
- レガシーなスペシャルモード用として、`0 (7bit) | 0 (8bit) | low (8bit) | high (8bit)` の 4 バイトペイロード形式が存在します（動作未検証）。

### 5.2 SDK エンコーダの出力例

4000Hz ステレオ（240 サンプル/ch）の正弦波を入力した際に生成される 15 バイトフレームの例です。

| 入力信号 | 15 バイトフレーム |
|---|---|
| 無音 | `ff0000000000000200000000000000` |
| 50Hz L/R | `fffc3fe1ff0ff873f87fc3fe1ff0e0` |
| 50Hz L のみ | `fffc3fe1ff0ff872007003801c00e0` |
| 30Hz L/R | `fffc2fe17f0bf853f85fc2fe17f0a0` |
| 80Hz L/R | `fffc67e33f19f8c3f8cfc67e33f180` |
| 120Hz L/R | `fffc97e4bf25f923f92fc97e4bf240` |

SDK エンコーダではコンプレッサーが強く効いており、入力振幅が 0.1〜1.0 の範囲であれば、出力の amplitude はほぼ最大値の `63` に張り付きます。また、150Hz を超える周波数成分は `0` になります。

### 5.3 SDK の処理パイプライン

```
PCM s16 ステレオ、4000Hz、240 サンプル/ch（60ms）
  → RzInterHapticEncoder（libRzInterhapticsHapticEncoder.so）
      setupEncoder(deviceReportJson) / updateEncoderParametersFromJSONOnDevice(params)
      encodeHapticsOnDevice(pcm, channels=2, sampleRate, gain=1.0) → getHapticPayload(15B)
  → makePayload(5, "SetInterhapticsStreamFrame", 15B) = 02 13 00 01 0e <15B>
  → Haptics インターフェースの Interrupt OUT
```

エンコーダのパラメータはファイル `sensa_profile_ent_0716.json` で与えます（本リポジトリには含めません）。主な設定は、入力 0–150Hz を出力 30–100Hz へマッピング、振幅の窓長 40ms・周波数の窓長 125ms、transient 無効、コンプレッサー設定 `amp_comp = 0.25` / `ratio = 0.3` / `gamma = 5` です。

---

## 6. 旧方式：生 PCM（Kishi Ultra では動作しない）

旧世代機向けのフォーマットです。Kishi Ultra の実機で試したところ、動作しませんでした。

```
64B: [55 AA 00 00 00 00 00 30 FE id] [s16le × 24, 4000Hz] [XOR(bytes[2..57])] [00 × 5]
     id: 0x78 mono / 0x79 stereo / 0x7A stop
```
