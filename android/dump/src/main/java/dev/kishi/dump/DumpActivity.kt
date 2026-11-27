package dev.kishi.dump

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Kishi Ultra の設定値を「読むだけ」のダンプアプリ。
 * シリアル番号は読まない・出力しない。
 */
class DumpActivity : Activity() {

    private lateinit var usb: UsbManager
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var out: TextView
    private var lastJson: String? = null
    private var permissionPending = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val dev = intent.usbDevice()
            when (intent.action) {
                ACTION_PERMISSION -> {
                    permissionPending = false
                    val ok = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (ok && dev != null) runDump(dev) else show("USB の許可が得られませんでした。「再読込」で再試行できます。")
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> if (dev?.vendorId == ReadOnlyKishi.RAZER_VID) out.postDelayed({ start() }, 800)
                UsbManager.ACTION_USB_DEVICE_DETACHED -> if (dev?.vendorId == ReadOnlyKishi.RAZER_VID) show("Kishi が外されました。装着すると自動で読み取ります。")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usb = getSystemService(USB_SERVICE) as UsbManager
        val f = IntentFilter(ACTION_PERMISSION).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED); addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        // ATTACHED/DETACHED はシステムからのブロードキャストなので EXPORTED で受ける（ACTION_PERMISSION は setPackage 付き）
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, RECEIVER_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(receiver, f)

        val pad = (12 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        root.addView(TextView(this).apply {
            text = "コントローラーの設定値を読み出すだけで、書き込みは一切行いません。"
            textSize = 13f
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(this).apply { text = "再読込"; setOnClickListener { start() } })
        row.addView(Button(this).apply { text = "保存"; setOnClickListener { saveClicked() } })
        row.addView(Button(this).apply { text = "共有"; setOnClickListener { share() } })
        row.addView(Button(this).apply { text = "コピー"; setOnClickListener { copy() } })
        root.addView(row)
        out = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 11f; setTextIsSelectable(true) }
        root.addView(ScrollView(this).apply { addView(out) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        show("Kishi を装着すると自動で読み取ります。")
        start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** adb 用: am start -n dev.kishi.dump/.DumpActivity --es cmd dump */
    private fun handleIntent(i: Intent?) {
        if (i?.getStringExtra("cmd") == "dump") start()
    }

    override fun onDestroy() {
        unregisterReceiver(receiver)
        io.shutdown()
        super.onDestroy()
    }

    private fun start() {
        val dev = usb.deviceList.values.firstOrNull { it.vendorId == ReadOnlyKishi.RAZER_VID }
            ?: return show("Kishi が見つかりません。装着すると自動で読み取ります。")
        if (usb.hasPermission(dev)) { runDump(dev); return }
        if (permissionPending) return
        permissionPending = true
        val pi = PendingIntent.getBroadcast(
            this, 0, Intent(ACTION_PERMISSION).setPackage(packageName),
            if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
        )
        usb.requestPermission(dev, pi)
        show("USB の許可を求めています…")
    }

    private fun runDump(dev: UsbDevice) = io.execute {
        show("読み取り中…")
        val k = ReadOnlyKishi(usb, dev)
        try {
            if (!k.open { show(it) }) { show("インターフェースを開けませんでした（他のアプリが使用中なら終了してください）"); return@execute }
            val json = dump(k, dev)
            lastJson = json.toString(2)
            show(summary(json) + "\n\n「保存」でダウンロードフォルダに JSON を保存、「共有」で送信できます。\n\n" + lastJson)
            Log.i(TAG, "DUMP " + json.toString())
        } catch (e: Exception) {
            show("エラー: $e")
        } finally {
            k.close()
        }
    }

    private fun dump(k: ReadOnlyKishi, dev: UsbDevice): JSONObject {
        val root = JSONObject()
        root.put("app", "kishi-dump " + packageManager.getPackageInfo(packageName, 0).versionName)
        root.put("time", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
        root.put("usb", JSONObject().put("vid", "%04x".format(dev.vendorId)).put("pid", "%04x".format(dev.productId))
            .put("product", dev.productName ?: ""))
        root.put("interfaces", JSONArray().apply {
            for (i in 0 until dev.interfaceCount) dev.getInterface(i).let { put("IF#${it.id} ${it.name ?: ""}") }
        })

        // ---- V25（Get のみ。シリアル 0x00/0x82 は読まない） ----
        val v25 = JSONArray()
        if (k.hasV25) {
            val reqs = listOf(
                Triple("FirmwareVersion", 0x00 to 0x81, ByteArray(0)),
                Triple("DeviceMode", 0x00 to 0x84, ByteArray(2)),
                Triple("ControlInputMode", 0x0C to 0x8A, ByteArray(0)),
                Triple("DFUDeviceInformation", 0x10 to 0x80, ByteArray(16)),
                Triple("InterhapticsMode(V25)", 0x16 to 0x87, ByteArray(1)),
                Triple("ChromaBrightness", 0x0F to 0x84, byteArrayOf(1, 0, 0)),
            )
            for ((name, ci, args) in reqs) {
                val r = k.v25Get(ci.first, ci.second, args)
                v25.put(JSONObject().put("name", name).put("class_id", "%02x/%02x".format(ci.first, ci.second))
                    .put("status", r?.let { v25Status(it.status) } ?: "no response")
                    .put("args", r?.args?.hex() ?: ""))
            }
        }
        root.put("v25", v25)

        // ---- Haptics IF（Get のみ） ----
        val hif = JSONArray()
        if (k.hasHaptics) {
            val parts = listOf("ALL" to 0x0000, "R" to 0x0074, "L" to 0x00D8)
            fun get(name: String, cmd: Int, payload: ByteArray, decode: ((ByteArray) -> Any?)? = null) {
                val r = k.hifGet(cmd, payload)
                val o = JSONObject().put("name", name).put("cmd", "%02x".format(cmd)).put("req", payload.hex())
                if (r == null) o.put("status", "no response")
                else {
                    o.put("status", r.status).put("payload", r.payload.hex())
                    decode?.let { d -> runCatching { d(r.payload) }.getOrNull()?.let { o.put("decoded", it) } }
                }
                hif.put(o)
                Thread.sleep(15)
            }
            get("Mode", 0x87, byteArrayOf(0))
            for ((pn, bp) in parts) {
                val p = byteArrayOf(0, (bp shr 8).toByte(), bp.toByte())
                get("HapticsGain[$pn]", 0x88, p, ::decodeValue)
                get("PerceptionVolume[$pn]", 0x89, p, ::decodeValue)
                get("TransientVolume[$pn]", 0x8A, p, ::decodeValue)
                get("SignalGain[$pn]", 0x8B, p, ::decodeValue)
                get("Equalization[$pn]", 0x8D, p)
                get("MotorFeature[$pn]", 0x8F, p, ::decodeMotor)
            }
            get("BandGain", 0x8C, byteArrayOf(0), ::decodeBand)
            root.put("device_report", readDeviceReport(k))
        }
        root.put("haptics", hif)
        return root
    }

    private fun readDeviceReport(k: ReadOnlyKishi): String {
        val lr = k.hifGet(0x90) ?: return "(no response)"
        if (lr.payload.size < 2) return "(bad length ${lr.payload.hex()})"
        val total = ((lr.payload[0].toInt() and 0xFF) shl 8) or (lr.payload[1].toInt() and 0xFF)
        val buf = java.io.ByteArrayOutputStream()
        while (buf.size() < total) {
            val off = buf.size(); val n = minOf(56, total - off)
            val r = k.hifGet(0x91, byteArrayOf((off shr 8).toByte(), off.toByte(), n.toByte())) ?: break
            if (r.payload.size < 3 + n) break
            buf.write(r.payload, 3, n)
        }
        return String(buf.toByteArray(), Charsets.UTF_8).replace(Regex("\\s{2,}"), " ").trim()
    }

    // [usage][bodyPart 2B][value 2B]
    private fun decodeValue(p: ByteArray): Any? = if (p.size >= 5) u16(p, 3) else null

    // [usage][bodyPart 2B][f0][dF0p][dF0n][fMin][fMax]（各 2B BE）
    private fun decodeMotor(p: ByteArray): Any? = if (p.size >= 13) JSONObject()
        .put("f0", u16(p, 3)).put("dF0p", u16(p, 5)).put("dF0n", u16(p, 7))
        .put("fMin", u16(p, 9)).put("fMax", u16(p, 11)) else null

    // [usage][count][value 2B × count]
    private fun decodeBand(p: ByteArray): Any? {
        if (p.size < 2) return null
        val n = p[1].toInt() and 0xFF
        return JSONArray().apply { for (i in 0 until n) if (2 + 2 * i + 1 < p.size) put(u16(p, 2 + 2 * i)) }
    }

    private fun summary(j: JSONObject): String = buildString {
        appendLine("== 要約 ==")
        val v = j.getJSONArray("v25")
        for (i in 0 until v.length()) v.getJSONObject(i).let { appendLine("V25 ${it.getString("name")}: ${it.getString("status")} ${it.getString("args")}") }
        val h = j.getJSONArray("haptics")
        for (i in 0 until h.length()) h.getJSONObject(i).let {
            appendLine("${it.getString("name")}: ${it.opt("decoded") ?: it.optString("payload", it.optString("status"))}")
        }
    }

    private fun fileName() = "kishi_dump_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".json"

    /** 「保存」ボタン: Android 10 以降はダウンロードフォルダへ、それ以前はアプリ専用フォルダへ。 */
    private fun saveClicked() {
        val t = lastJson ?: return toast("まだ読み取っていません")
        val name = fileName()
        val where = runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json")
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)!!
                contentResolver.openOutputStream(uri)!!.use { it.write(t.toByteArray()) }
                "Download/$name"
            } else {
                File(getExternalFilesDir(null) ?: filesDir, name).apply { writeText(t) }.absolutePath
            }
        }.getOrElse { "失敗: $it" }
        toast("保存: $where")
    }

    private fun toast(s: String) = runOnUiThread { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show() }

    private fun copy() {
        val t = lastJson ?: return toast("まだ読み取っていません")
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("kishi dump", t))
        toast("コピーしました")
    }

    private fun share() {
        val t = lastJson ?: return toast("まだ読み取っていません")
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), "ダンプを共有"))
    }

    private fun show(s: String) = runOnUiThread { out.text = s }

    private fun v25Status(s: Int) = when (s) {
        0x02 -> "OK"; 0x01 -> "BUSY"; 0x03 -> "FAIL"; 0x04 -> "TIMEOUT"; 0x05 -> "UNSUPPORTED"; else -> "0x%02x".format(s)
    }

    private fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Suppress("DEPRECATION")
    private fun Intent.usbDevice(): UsbDevice? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        else getParcelableExtra(UsbManager.EXTRA_DEVICE)

    companion object {
        const val TAG = "KishiDump"
        const val ACTION_PERMISSION = "dev.kishi.dump.USB_PERMISSION"
    }
}
