package dev.kishi.probe

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.sin

class MainActivity : Activity() {

    private lateinit var usbManager: UsbManager
    private var kishi: KishiUsb? = null
    private val io = Executors.newSingleThreadExecutor()
    private val hapIn = LinkedBlockingQueue<ByteArray>()

    @Volatile private var streaming = false
    private var streamThread: Thread? = null

    private lateinit var logView: TextView
    private lateinit var logScroll: ScrollView
    private val logLines = ArrayDeque<String>()

    // 自作フレーム用スライダー値
    private var ampL = 63; private var hzL = 50
    private var ampR = 63; private var hzR = 50

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val dev = intent.usbDevice()
            when (intent.action) {
                ACTION_PERMISSION -> {
                    val ok = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    log("permission ${if (ok) "granted" else "denied"}")
                    if (ok && dev != null) openDevice(dev)
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    if (dev != null && dev.deviceId == kishi?.device?.deviceId) {
                        log("detached"); stopStream(); io.execute { kishi?.close(); kishi = null }
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usbManager = getSystemService(USB_SERVICE) as UsbManager
        buildUi()
        val filter = IntentFilter().apply {
            addAction(ACTION_PERMISSION); addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(receiver, filter)
        selfTest()
        connect()
        current = java.lang.ref.WeakReference(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) connect()
    }

    /** adb からのコマンド（[AdbCommandReceiver] 経由。tools/kp.sh を参照）。 */
    fun runCommand(cmd: String, arg: String?) = runOnUiThread {
        log("> cmd=$cmd${arg?.let { " arg=$it" } ?: ""}")
        when (cmd) {
            "connect" -> connect()
            "info" -> readInfo()
            "report" -> readDeviceReport()
            "enable_v25" -> enableViaV25()
            "enable_hif" -> enableViaHapticsIf()
            "play50" -> playFrames("official50", arg?.toDoubleOrNull() ?: 1.0) { Frame.OFFICIAL_50HZ }
            "play80" -> playFrames("official80", arg?.toDoubleOrNull() ?: 1.0) { Frame.OFFICIAL_80HZ }
            "play30" -> playFrames("official30", arg?.toDoubleOrNull() ?: 1.0) { Frame.OFFICIAL_30HZ }
            "frame" -> arg?.let { a -> val p = a.split(","); val f = hex(p[0]); playFrames("frame", p.getOrNull(1)?.toDouble() ?: 1.0) { f } }
            // arg = "ampL,hzL,ampR,hzR,seconds"
            "custom" -> {
                val v = (arg ?: "63,50,63,50,1").split(",").map { it.trim().toDouble() }
                val f = Frame.constant(v[0].toInt(), Frame.hzToField(v[1]), v[2].toInt(), Frame.hzToField(v[3]))
                playFrames("custom", v.getOrElse(4) { 1.0 }) { f }
            }
            "alt" -> playFrames("alt", 2.0) { i -> if ((i / 5) % 2 == 0) Frame.constant(63, 7, 0, 7) else Frame.constant(0, 7, 63, 7) }
            "stop" -> stopStream()
            // 周波数フィールドを掃引: 0.6秒ごとに field = 0,8,16..120（amp 63）
            "sweep" -> {
                val fields = (0..127 step (arg?.toIntOrNull() ?: 8)).toList()
                log("sweep fields=$fields (各0.6秒)")
                playFrames("sweep", fields.size * 0.6) { i ->
                    val f = fields[(i / 10).coerceAtMost(fields.size - 1)]
                    if (i % 10 == 0) log("  field=$f (~${(f * 6.67).toInt()}Hz?)")
                    Frame.constant(63, f, 63, f)
                }
            }
            // V25 経由の StreamFrame（class 0x16 id 0x0E）。arg = plain | step
            "v25stream" -> playV25(arg ?: "plain", 3.0)
            // arg = "rrggbb[,rrggbb...]"
            "led" -> {
                val cs = (arg ?: "ff0000").split(",").map { it.trim().toInt(16) }.toIntArray()
                led(if (cs.size == 1) IntArray(4) { cs[0] } else cs)
            }
            "led_off" -> led(IntArray(4))
            "effect_off" -> withKishi { it.v25(V25.setChromaEffectOff(), "SetChromaEffect OFF") }
            "effect_static" -> withKishi { it.v25(V25.setChromaEffectStatic((arg ?: "8000ff").toInt(16)), "SetChromaEffect STATIC") }
            "brightness" -> withKishi { it.v25(V25.setChromaBrightness(arg?.toInt() ?: 255), "SetChromaBrightness") }
            "legacy" -> legacyPcm()
            // 任意の V25 コマンド: arg = "cls,id,argsHex"
            "v25" -> withKishi { k ->
                val p = arg!!.split(",")
                if (V25.isBlocked(p[0].toInt(16), p[1].toInt(16))) { log("V25 ${p[0]}/${p[1]} はリセット・DFU 系なので送らない"); return@withKishi }
                k.v25(V25.build(p[0].toInt(16), p[1].toInt(16), if (p.size > 2) hex(p[2]) else ByteArray(0)), "V25 ${p[0]}/${p[1]}")
            }
            // 任意の Haptics IF コマンド: arg = "cmd,payloadHex"
            "hif" -> withKishi { k ->
                val p = arg!!.split(",")
                k.hapticsCmd(p[0].toInt(16), if (p.size > 1) hex(p[1]) else ByteArray(0))
            }
            else -> log("unknown cmd")
        }
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        stopStream()
        unregisterReceiver(receiver)
        io.execute { kishi?.close() }
        io.shutdown()
        super.onDestroy()
    }

    // ---------------- 接続 ----------------

    private fun connect() {
        val devs = usbManager.deviceList.values.filter { it.vendorId == KishiUsb.RAZER_VID }
        if (devs.isEmpty()) { log("Razer device not found. 接続済み: " + usbManager.deviceList.values.joinToString { "%04x:%04x".format(it.vendorId, it.productId) }); return }
        val dev = devs.first()
        if (usbManager.hasPermission(dev)) { openDevice(dev); return }
        val pi = PendingIntent.getBroadcast(
            this, 0, Intent(ACTION_PERMISSION).setPackage(packageName),
            if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
        )
        usbManager.requestPermission(dev, pi)
        log("requested permission for %04x:%04x".format(dev.vendorId, dev.productId))
    }

    private fun openDevice(dev: UsbDevice) = io.execute {
        kishi?.close()
        val k = KishiUsb(usbManager, dev, ::log)
        log(k.describe())
        if (k.open()) {
            k.onHapticsIn = { hapIn.offer(it); log("hapIN ${it.toHex(HapticsIf.packetLength(it))}") }
            kishi = k
            log("ready: V25=${k.hasV25} Haptics=${k.hasHaptics}")
        }
    }

    private fun withKishi(block: (KishiUsb) -> Unit) = io.execute {
        val k = kishi ?: run { log("not connected"); return@execute }
        try { block(k) } catch (e: Exception) { log("error: $e") }
    }

    // ---------------- 操作 ----------------

    private fun enableViaV25() = withKishi { k ->
        k.v25(V25.setInterhapticsMode(0), "SetInterhapticsMode(DESIGN)")
        k.v25(V25.setHapticStateControl(1, true), "SetHapticStateControl(L,on)")
        k.v25(V25.setHapticStateControl(2, true), "SetHapticStateControl(R,on)")
        k.v25(V25.setHapticIntensity(1, 100), "SetHapticIntensity(L,100)")
        k.v25(V25.setHapticIntensity(2, 100), "SetHapticIntensity(R,100)")
        k.v25(V25.setInterhapticsHapticsGain(100), "SetInterhapticsHapticsGain(100)")
    }

    private fun enableViaHapticsIf() = withKishi { k ->
        hapIn.clear()
        k.hapticsCmd(HapticsIf.CMD_MODE, byteArrayOf(0))
        for (cmd in listOf(HapticsIf.CMD_HAPTICS_GAIN, HapticsIf.CMD_PERCEPTION_VOLUME, HapticsIf.CMD_SIGNAL_GAIN)) {
            k.hapticsCmd(cmd, HapticsIf.gainPayload(100))
        }
        log("sent mode/gain via Haptics IF (応答は hapIN 行)")
    }

    private fun readInfo() = withKishi { k ->
        k.v25(V25.getFirmwareVersion(), "GetFirmwareVersion")
        k.v25(V25.getControlInputMode(), "GetControlInputMode")
        k.v25(V25.getInterhapticsMode(), "GetInterhapticsMode")
        k.v25(V25.getChromaBrightness(), "GetChromaBrightness")
        hapIn.clear()
        for (cmd in listOf(0x87, 0x88, 0x89, 0x8B, 0x8C)) {
            k.hapticsCmd(cmd, if (cmd == 0x87) byteArrayOf(0) else byteArrayOf(0, 0, 0))
            Thread.sleep(20)
        }
    }

    private fun readDeviceReport() = withKishi { k ->
        k.onHapticsIn = { hapIn.offer(it) }
        try {
            hapIn.clear()
            k.hapticsCmd(HapticsIf.CMD_METADATA_LENGTH)
            val lenResp = hapIn.poll(500, TimeUnit.MILLISECONDS) ?: run { log("no response to 0x90"); return@withKishi }
            val total = ((lenResp[5].toInt() and 0xFF) shl 8) or (lenResp[6].toInt() and 0xFF)
            val out = java.io.ByteArrayOutputStream()
            while (out.size() < total) {
                val off = out.size(); val n = minOf(56, total - off)
                k.hapticsCmd(HapticsIf.CMD_METADATA_CONTENT, byteArrayOf((off shr 8).toByte(), off.toByte(), n.toByte()))
                val r = hapIn.poll(500, TimeUnit.MILLISECONDS) ?: break
                out.write(r, 8, n)
            }
            log("device report ($total B): " + String(out.toByteArray()).replace(Regex(" {2,}"), ""))
        } finally {
            k.onHapticsIn = { hapIn.offer(it); log("hapIN ${it.toHex(HapticsIf.packetLength(it))}") }
        }
    }

    private fun playFrames(label: String, seconds: Double, frameAt: (Int) -> ByteArray) {
        stopStream()
        val k = kishi ?: run { log("not connected"); return }
        streaming = true
        streamThread = Thread({
            val n = (seconds * 1000 / Frame.PERIOD_MS).toInt().coerceAtLeast(1)
            val before = k.streamAcks
            var fail = 0
            val t0 = System.nanoTime()
            var i = 0
            while (streaming && (seconds <= 0 || i < n)) {
                if (!k.hapticsCmd(HapticsIf.CMD_STREAM_FRAME, frameAt(i))) fail++
                i++
                val next = t0 + i * Frame.PERIOD_MS * 1_000_000
                val wait = next - System.nanoTime()
                if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
            }
            repeat(3) { k.hapticsCmd(HapticsIf.CMD_STREAM_FRAME, Frame.SILENCE); Thread.sleep(Frame.PERIOD_MS) }
            log("$label: sent=$i fail=$fail acks=${k.streamAcks - before}")
        }, "kishi-stream").apply { start() }
        log("$label: start ${Frame.SILENCE.size}B frames / ${Frame.PERIOD_MS}ms first=${frameAt(0).toHex()}")
    }

    /** plain: args = 15B / step: args = [01] + 15B + 0 埋め（base の applyStepFunction 相当、65B） */
    private fun playV25(mode: String, seconds: Double) {
        stopStream()
        val k = kishi ?: run { log("not connected"); return }
        fun req(f: ByteArray) = if (mode == "step") {
            val a = ByteArray(65); a[0] = 1; f.copyInto(a, 1); V25.build(0x16, 0x0E, a)
        } else V25.build(0x16, 0x0E, f)
        log("v25stream($mode) first=${req(Frame.OFFICIAL_50HZ).toHex(30)}")
        k.v25(req(Frame.OFFICIAL_50HZ), "v25stream first")
        streaming = true
        streamThread = Thread({
            val n = (seconds * 1000 / Frame.PERIOD_MS).toInt()
            var fail = 0
            val t0 = System.nanoTime()
            var i = 0
            while (streaming && i < n) {
                if (!k.v25SendOnly(req(Frame.OFFICIAL_50HZ))) fail++
                i++
                val wait = t0 + i * Frame.PERIOD_MS * 1_000_000 - System.nanoTime()
                if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
            }
            repeat(3) { k.v25SendOnly(req(Frame.SILENCE)); Thread.sleep(Frame.PERIOD_MS) }
            log("v25stream($mode): sent=$i fail=$fail")
        }, "kishi-v25stream").apply { start() }
    }

    private fun stopStream() {
        streaming = false
        streamThread?.join(500)
        streamThread = null
    }

    private fun customFrame() = Frame.constant(ampL, Frame.hzToField(hzL.toDouble()), ampR, Frame.hzToField(hzR.toDouble()))

    private fun led(colors: IntArray) = withKishi { k -> k.v25(V25.setChromaFrame(colors), "SetChromaFrame ${colors.joinToString { "%06x".format(it) }}") }

    private fun legacyPcm() = withKishi { k ->
        k.v25(V25.setHapticStateControl(1, true), "SetHapticStateControl(L,on)")
        k.v25(V25.setHapticStateControl(2, true), "SetHapticStateControl(R,on)")
        val n = LegacyPcm.SR  // 1 秒
        val pcm = ShortArray(n * 2) { (30000 * sin(2 * PI * 60.0 * (it / 2) / LegacyPcm.SR)).toInt().toShort() }
        var ok = 0
        val t0 = System.nanoTime()
        var idx = 0; var i = 0
        while (idx < pcm.size) {
            if (k.hapticsSend(LegacyPcm.frame(pcm, idx))) ok++
            idx += 24; i++
            val wait = t0 + i * 3_000_000L - System.nanoTime()  // 12 stereo samples = 3ms
            if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
        }
        k.hapticsSend(LegacyPcm.frame(ShortArray(0), 0, 0x7A))
        log("legacy PCM: frames=$i ok=$ok")
    }

    private fun selfTest() {
        val ok1 = Frame.build(List(4) { Frame.Point(0, 0) }, List(4) { Frame.Point(0, 0) }).contentEquals(Frame.SILENCE)
        val ok2 = Frame.constant(63, 7, 63, 7).contentEquals(Frame.OFFICIAL_50HZ)
        log("selftest frame builder: silence=$ok1 50Hz=$ok2")
    }

    // ---------------- UI ----------------

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val ctrlScroll = ScrollView(this).apply { addView(controls) }

        fun section(t: String) = controls.addView(TextView(this).apply { text = t; textSize = 15f; setTypeface(null, Typeface.BOLD); setPadding(0, 16, 0, 4) })
        fun row(vararg buttons: Pair<String, () -> Unit>) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            buttons.forEach { (label, fn) ->
                r.addView(Button(this).apply { text = label; isAllCaps = false; textSize = 12f; setOnClickListener { fn() } },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            controls.addView(r)
        }
        fun slider(label: String, max: Int, init: Int, set: (Int) -> Unit) {
            val tv = TextView(this).apply { text = "$label: $init" }
            controls.addView(tv)
            controls.addView(SeekBar(this).apply {
                this.max = max; progress = init
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar, v: Int, user: Boolean) { set(v); tv.text = "$label: $v" }
                    override fun onStartTrackingTouch(s: SeekBar) {}
                    override fun onStopTrackingTouch(s: SeekBar) {}
                })
            })
        }

        section("接続")
        row("接続 / 権限" to ::connect, "情報読取" to ::readInfo, "デバイスレポート" to ::readDeviceReport)
        section("有効化")
        row("有効化 (V25)" to ::enableViaV25, "有効化 (Haptics IF)" to ::enableViaHapticsIf)
        section("ストリーム（SDK エンコーダ出力）")
        row("50Hz 1秒" to { playFrames("official50", 1.0) { Frame.OFFICIAL_50HZ } },
            "80Hz 1秒" to { playFrames("official80", 1.0) { Frame.OFFICIAL_80HZ } },
            "30Hz 1秒" to { playFrames("official30", 1.0) { Frame.OFFICIAL_30HZ } })
        section("自作フレーム")
        slider("L 振幅 (0-63)", 63, ampL) { ampL = it }
        slider("L 周波数 Hz", 400, hzL) { hzL = it }
        slider("R 振幅 (0-63)", 63, ampR) { ampR = it }
        slider("R 周波数 Hz", 400, hzR) { hzR = it }
        row("再生 (連続)" to { playFrames("custom", 0.0) { customFrame() } },
            "L/R 交互 2秒" to { playFrames("alt", 2.0) { i -> if ((i / 5) % 2 == 0) Frame.constant(63, 7, 0, 7) else Frame.constant(0, 7, 63, 7) } },
            "停止" to ::stopStream)
        section("LED (SetChromaFrame)")
        row("赤" to { led(IntArray(4) { 0xFF0000 }) }, "緑" to { led(IntArray(4) { 0x00FF00 }) },
            "青" to { led(IntArray(4) { 0x0000FF }) }, "4色" to { led(intArrayOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFFFF)) })
        row("消灯 Frame" to { led(IntArray(4)) },
            "Effect OFF" to { withKishi { it.v25(V25.setChromaEffectOff(), "SetChromaEffect OFF") } },
            "Effect 紫" to { withKishi { it.v25(V25.setChromaEffectStatic(0x8000FF), "SetChromaEffect STATIC") } },
            "明るさMAX" to { withKishi { it.v25(V25.setChromaBrightness(255), "SetChromaBrightness 255") } })
        section("旧方式（生PCM, 未検証）")
        row("旧PCM 60Hz 1秒" to ::legacyPcm, "ログ消去" to { logLines.clear(); logView.text = "" })

        logView = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 10f; setTextColor(Color.rgb(40, 220, 120)); setBackgroundColor(Color.BLACK); setPadding(8, 8, 8, 8) }
        logScroll = ScrollView(this).apply { addView(logView) }

        root.addView(ctrlScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.3f))
        root.addView(logScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        root.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    private fun log(msg: String) {
        Log.i(TAG, msg)
        runOnUiThread {
            msg.trimEnd().lines().forEach { logLines.addLast(it) }
            while (logLines.size > 400) logLines.removeFirst()
            logView.text = logLines.joinToString("\n")
            logScroll.post { logScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    @Suppress("DEPRECATION")
    private fun Intent.usbDevice(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        else getParcelableExtra(UsbManager.EXTRA_DEVICE)

    companion object {
        private const val TAG = "KishiProbe"
        private const val ACTION_PERMISSION = "dev.kishi.probe.USB_PERMISSION"
        @Volatile var current: java.lang.ref.WeakReference<MainActivity>? = null
    }
}
