package dev.kishi.dump

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager

/**
 * Kishi Ultra 読み取り専用アクセス。
 *
 * 安全策: 送信できるのは「Get」コマンドだけ。
 *  - V25: id の最上位ビット (0x80) が立っているものだけ送る。
 *  - Haptics IF: cmd の最上位ビット (0x80) が立っているものだけ送る（0x90/0x91 もこれに該当）。
 * それ以外は例外を投げて送信しない。Set 系コマンドを組み立てるコードはこのアプリに存在しない。
 */
class ReadOnlyKishi(private val usb: UsbManager, val device: UsbDevice) {

    private var conn: UsbDeviceConnection? = null
    private var v25If: UsbInterface? = null
    private var hapIf: UsbInterface? = null
    private var hapOut: UsbEndpoint? = null
    private var hapIn: UsbEndpoint? = null

    val hasV25 get() = v25If != null
    val hasHaptics get() = hapOut != null && hapIn != null

    fun open(log: (String) -> Unit): Boolean {
        val c = usb.openDevice(device) ?: run { log("openDevice に失敗"); return false }
        conn = c
        for (i in 0 until device.interfaceCount) {
            val itf = device.getInterface(i)
            if (itf.interfaceClass != UsbConstants.USB_CLASS_HID) continue
            val name = itf.name ?: ""
            when {
                name.contains("Protocol2.5") || name.contains("Protocol 2.5") ->
                    if (c.claimInterface(itf, true)) v25If = itf
                name.contains("Haptics") -> if (c.claimInterface(itf, true)) {
                    hapIf = itf
                    for (e in 0 until itf.endpointCount) {
                        val ep = itf.getEndpoint(e)
                        if (ep.type != UsbConstants.USB_ENDPOINT_XFER_INT) continue
                        if (ep.direction == UsbConstants.USB_DIR_OUT) hapOut = ep else hapIn = ep
                    }
                }
            }
        }
        return hasV25 || hasHaptics
    }

    fun close() {
        conn?.let { c ->
            v25If?.let { c.releaseInterface(it) }
            hapIf?.let { c.releaseInterface(it) }
            c.close()
        }
        conn = null; v25If = null; hapIf = null; hapOut = null; hapIn = null
    }

    // ---------------- V25 (Feature report 90B) ----------------

    data class V25Result(val status: Int, val args: ByteArray)

    fun v25Get(cls: Int, id: Int, args: ByteArray = ByteArray(0)): V25Result? {
        check(id and 0x80 != 0) { "V25 id 0x%02x は Get ではないため送信しない".format(id) }
        val c = conn ?: return null
        val itf = v25If ?: return null
        val req = ByteArray(90)
        req[5] = args.size.toByte(); req[6] = cls.toByte(); req[7] = id.toByte()
        args.copyInto(req, 8)
        var x = 0
        for (i in 2 until 88) x = x xor (req[i].toInt() and 0xFF)
        req[88] = x.toByte()
        if (c.controlTransfer(0x21, 0x09, 0x0300, itf.id, req, req.size, 1000) < 0) return null
        val resp = ByteArray(90)
        repeat(30) {
            Thread.sleep(3)
            if (c.controlTransfer(0xA1, 0x01, 0x0300, itf.id, resp, resp.size, 1000) < 0) return null
            val st = resp[0].toInt() and 0xFF
            if (st != 0x01) { // 0x01 = BUSY
                val n = (resp[5].toInt() and 0xFF).coerceAtMost(80)
                return V25Result(st, resp.copyOfRange(8, 8 + n))
            }
        }
        return V25Result(0x01, ByteArray(0))
    }

    // ---------------- Haptics IF (Interrupt 64B) ----------------

    data class HifResult(val status: Int, val payload: ByteArray, val raw: ByteArray)

    /** Get を送り、同じ cmd の応答 (Report 1) を待つ。 */
    fun hifGet(cmd: Int, payload: ByteArray = ByteArray(0), timeoutMs: Long = 400): HifResult? {
        check(cmd and 0x80 != 0) { "Haptics cmd 0x%02x は Get ではないため送信しない".format(cmd) }
        require(payload.size <= 59)
        val c = conn ?: return null
        val out = hapOut ?: return null
        val inp = hapIn ?: return null
        // 古い応答を捨てる
        val buf = ByteArray(64)
        while (c.bulkTransfer(inp, buf, buf.size, 5) > 0) { /* drain */ }
        val pkt = ByteArray(64)
        pkt[0] = 0x02; pkt[1] = (4 + payload.size).toByte(); pkt[2] = 0; pkt[3] = 0x01; pkt[4] = cmd.toByte()
        payload.copyInto(pkt, 5)
        if (c.bulkTransfer(out, pkt, pkt.size, 200) < 0) return null
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val n = c.bulkTransfer(inp, buf, buf.size, 50)
            if (n <= 5) continue
            if (buf[0].toInt() != 0x01 || (buf[4].toInt() and 0xFF) != cmd) continue
            val len = (buf[1].toInt() and 0xFF)
            val pn = (len - 4).coerceIn(0, n - 5)
            return HifResult(buf[2].toInt() and 0xFF, buf.copyOfRange(5, 5 + pn), buf.copyOf(n))
        }
        return null
    }

    companion object {
        const val RAZER_VID = 0x1532
    }
}
