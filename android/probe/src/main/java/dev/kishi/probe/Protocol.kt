package dev.kishi.probe

/**
 * Kishi Ultra (Denise T1) のワイヤフォーマット。
 * 根拠: docs/protocol.md（libRazer_IoT_SDK.so の makePayload 出力と実機での確認）
 */

/** Razer Protocol 2.5: 90 バイトの HID Feature レポート（"Razer Protocol2.5" インターフェース）。 */
object V25 {
    const val LEN = 90

    // status (byte 0 of response)
    const val ST_NEW = 0x00
    const val ST_BUSY = 0x01
    const val ST_OK = 0x02
    const val ST_FAIL = 0x03
    const val ST_TIMEOUT = 0x04
    const val ST_UNSUPPORTED = 0x05

    fun build(cls: Int, id: Int, args: ByteArray = ByteArray(0)): ByteArray {
        require(args.size <= 80)
        val b = ByteArray(LEN)
        b[5] = args.size.toByte()
        b[6] = cls.toByte()
        b[7] = id.toByte()
        args.copyInto(b, 8)
        var x = 0
        for (i in 2 until 88) x = x xor (b[i].toInt() and 0xFF)
        b[88] = x.toByte()
        return b
    }

    /**
     * 任意コマンド入力（adb の v25）で送らないもの: DFU（class 0x10 の Set）、
     * SetDeviceFactoryDefaultSettings（00/3E）、SetProfileReset（05/0B）。意味が分かっていない。
     */
    fun isBlocked(cls: Int, id: Int) =
        (id and 0x80 == 0) && (cls == 0x10 || (cls == 0x00 && id == 0x3E) || (cls == 0x05 && id == 0x0B))

    fun statusName(s: Int) = when (s) {
        ST_NEW -> "NEW"; ST_BUSY -> "BUSY"; ST_OK -> "OK"; ST_FAIL -> "FAIL"
        ST_TIMEOUT -> "TIMEOUT"; ST_UNSUPPORTED -> "UNSUPPORTED"; else -> "0x%02x".format(s)
    }

    // ---- コマンド ----
    fun getFirmwareVersion() = build(0x00, 0x81)
    fun getControlInputMode() = build(0x0C, 0x8A)

    /** ch: 1=L, 2=R */
    fun setHapticStateControl(ch: Int, on: Boolean) = build(0x11, 0x01, byteArrayOf(0, ch.toByte(), if (on) 1 else 0))
    fun setHapticIntensity(ch: Int, v: Int) = build(0x11, 0x02, byteArrayOf(0, ch.toByte(), v.toByte()))
    fun setMasterVolume(v: Int) = build(0x08, 0x06, byteArrayOf(0, v.toByte()))

    // Interhaptics 系は class 0x16、id は Haptics IF の cmd と同じ
    fun setInterhapticsMode(usage: Int) = build(0x16, 0x07, byteArrayOf(usage.toByte()))
    fun getInterhapticsMode() = build(0x16, 0x87, byteArrayOf(0))
    fun setInterhapticsHapticsGain(gain: Int) = build(0x16, 0x08, byteArrayOf(0, 0, 0, 0, gain.toByte()))

    /** 4 ゾーン等を一括で塗る（volatile）。colors = 0xRRGGBB の配列 */
    fun setChromaFrame(colors: IntArray): ByteArray {
        val args = ByteArray(5 + colors.size * 3)
        args[3] = 0
        args[4] = (colors.size - 1).toByte()
        colors.forEachIndexed { i, c ->
            args[5 + i * 3] = (c shr 16).toByte()
            args[6 + i * 3] = (c shr 8).toByte()
            args[7 + i * 3] = c.toByte()
        }
        return build(0x0F, 0x03, args)
    }

    /** effect: 0=OFF, 1=STATIC。STATIC 時は [count, r, g, b] を付ける（OpenRazer 形式・推測） */
    fun setChromaEffectOff() = build(0x0F, 0x02, byteArrayOf(1, 0, 0, 0, 0, 0))
    fun setChromaEffectStatic(rgb: Int) = build(
        0x0F, 0x02,
        byteArrayOf(1, 0, 1, 0, 0, 1, (rgb shr 16).toByte(), (rgb shr 8).toByte(), rgb.toByte()),
    )
    fun setChromaBrightness(v: Int) = build(0x0F, 0x04, byteArrayOf(1, 0, v.toByte()))
    fun getChromaBrightness() = build(0x0F, 0x84, byteArrayOf(1, 0, 0))
}

/** "Razer HD Haptics Specifications" インターフェース（Interrupt OUT 64B, Report ID 2 / IN Report ID 1）。 */
object HapticsIf {
    const val CMD_MODE = 0x07
    const val CMD_HAPTICS_GAIN = 0x08
    const val CMD_PERCEPTION_VOLUME = 0x09
    const val CMD_TRANSIENT_VOLUME = 0x0A
    const val CMD_SIGNAL_GAIN = 0x0B
    const val CMD_BAND_GAIN = 0x0C
    const val CMD_STREAM_FRAME = 0x0E
    const val CMD_MOTOR_FEATURE = 0x0F
    const val CMD_GET = 0x80
    const val CMD_METADATA_LENGTH = 0x90
    const val CMD_METADATA_CONTENT = 0x91

    /** [02][len=4+n][00][01][cmd][payload] を 64B にゼロ埋め */
    fun packet(cmd: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        require(payload.size <= 59)
        val p = ByteArray(64)
        p[0] = 0x02
        p[1] = (4 + payload.size).toByte()
        p[2] = 0
        p[3] = 0x01
        p[4] = cmd.toByte()
        payload.copyInto(p, 5)
        return p
    }

    /** 受信パケットの意味のある長さ（[01][len][status][01][cmd] の len はヘッダ 4B を含む）。ログを切り詰めないために使う。 */
    fun packetLength(p: ByteArray) = ((p.getOrNull(1)?.toInt()?.and(0xFF) ?: 0) + 1).coerceIn(5, p.size)

    /** usage(0=DESIGN) + bodyPart(00 00=ALL) + value(2B BE) */
    fun gainPayload(value: Int, bodyPart: Int = 0) =
        byteArrayOf(0, (bodyPart shr 8).toByte(), bodyPart.toByte(), (value shr 8).toByte(), value.toByte())
}

/** 15 バイトの Interhaptics ストリームフレーム（60ms = 4 点、L/R）。MSB-first。 */
object Frame {
    const val PERIOD_MS = 60L

    data class Point(val amp: Int, val freq: Int)  // amp 0..63, freq 0..127 (≈6.7Hz/単位)

    fun build(left: List<Point>, right: List<Point>, leftOn: Boolean = true, rightOn: Boolean = true): ByteArray {
        require(left.size == 4 && right.size == 4)
        val w = BitWriter(15)
        w.put(0x7F, 7)
        w.put(if (leftOn) 1 else 0, 1)
        left.forEach { w.put(it.amp.coerceIn(0, 63), 6); w.put(it.freq.coerceIn(0, 127), 7) }
        w.put(0, 2)
        w.put(if (rightOn) 1 else 0, 1)
        right.forEach { w.put(it.amp.coerceIn(0, 63), 6); w.put(it.freq.coerceIn(0, 127), 7) }
        return w.bytes
    }

    fun constant(ampL: Int, freqL: Int, ampR: Int, freqR: Int) =
        build(List(4) { Point(ampL, freqL) }, List(4) { Point(ampR, freqR) })

    /** Hz → 周波数フィールド（30Hz→5, 50→7, 80→12, 120→18 の実測からの近似） */
    fun hzToField(hz: Double) = Math.round(hz / 6.67).toInt().coerceIn(0, 127)

    // SDK エンコーダの実出力（docs/protocol.md §5.2）
    val SILENCE = hex("ff0000000000000200000000000000")
    val OFFICIAL_50HZ = hex("fffc3fe1ff0ff873f87fc3fe1ff0e0")
    val OFFICIAL_80HZ = hex("fffc67e33f19f8c3f8cfc67e33f180")
    val OFFICIAL_30HZ = hex("fffc2fe17f0bf853f85fc2fe17f0a0")

    private class BitWriter(n: Int) {
        val bytes = ByteArray(n)
        private var pos = 0
        fun put(value: Int, bits: Int) {
            for (i in bits - 1 downTo 0) {
                if ((value shr i) and 1 == 1) {
                    val idx = pos shr 3
                    bytes[idx] = (bytes[idx].toInt() or (0x80 ushr (pos and 7))).toByte()
                }
                pos++
            }
        }
    }
}

/** 旧方式: 生 PCM を SendHapticAudioData (class 0xFE) で送る。旧世代機用。Kishi Ultra で効くかは未検証。 */
object LegacyPcm {
    const val SR = 4000

    fun frame(samples: ShortArray, offset: Int, audioSelect: Int = 0x79): ByteArray {
        val f = ByteArray(64)
        byteArrayOf(0x55, 0xAA.toByte(), 0, 0, 0, 0, 0, 0x30, 0xFE.toByte(), audioSelect.toByte()).copyInto(f)
        for (k in 0 until 24) {
            val s = if (offset + k < samples.size) samples[offset + k].toInt() else 0
            f[10 + 2 * k] = s.toByte()
            f[11 + 2 * k] = (s shr 8).toByte()
        }
        var x = 0
        for (i in 2 until 58) x = x xor (f[i].toInt() and 0xFF)
        f[58] = x.toByte()
        return f
    }
}

fun hex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
fun ByteArray.toHex(n: Int = size): String = take(n).joinToString("") { "%02x".format(it) }
