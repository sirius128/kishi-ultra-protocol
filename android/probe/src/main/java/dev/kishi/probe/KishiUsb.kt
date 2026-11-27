package dev.kishi.probe

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager

/**
 * Kishi Ultra の 2 つの制御用インターフェースを掴む。
 *  - "Razer Protocol2.5"              : 90B Feature レポート（V25）
 *  - "Razer HD Haptics Specifications" : Interrupt IN/OUT 64B
 * ゲームパッド入力のインターフェースには触れない。
 */
class KishiUsb(private val usb: UsbManager, val device: UsbDevice, private val log: (String) -> Unit) {

    private var conn: UsbDeviceConnection? = null
    private var v25If: UsbInterface? = null
    private var hapIf: UsbInterface? = null
    private var hapOut: UsbEndpoint? = null
    private var hapIn: UsbEndpoint? = null
    private val v25Lock = Object()
    private val hapLock = Object()

    @Volatile private var reading = false
    private var reader: Thread? = null
    @Volatile var streamAcks = 0
        private set

    val hasV25 get() = v25If != null
    val hasHaptics get() = hapOut != null

    fun describe(): String = buildString {
        appendLine("VID=0x%04x PID=0x%04x name=%s".format(device.vendorId, device.productId, device.productName))
        for (i in 0 until device.interfaceCount) {
            val itf = device.getInterface(i)
            appendLine("  IF#${itf.id} alt=${itf.alternateSetting} class=${itf.interfaceClass}/${itf.interfaceSubclass}/${itf.interfaceProtocol} name=\"${itf.name}\"")
            for (e in 0 until itf.endpointCount) {
                val ep = itf.getEndpoint(e)
                val dir = if (ep.direction == UsbConstants.USB_DIR_IN) "IN" else "OUT"
                val type = when (ep.type) {
                    UsbConstants.USB_ENDPOINT_XFER_INT -> "INT"; UsbConstants.USB_ENDPOINT_XFER_BULK -> "BULK"
                    UsbConstants.USB_ENDPOINT_XFER_ISOC -> "ISOC"; else -> "CTRL"
                }
                appendLine("     EP 0x%02x %s %s max=%d interval=%d".format(ep.address, dir, type, ep.maxPacketSize, ep.interval))
            }
        }
    }

    fun open(): Boolean {
        close()
        val c = usb.openDevice(device) ?: run { log("openDevice failed"); return false }
        conn = c
        for (i in 0 until device.interfaceCount) {
            val itf = device.getInterface(i)
            val name = itf.name ?: ""
            if (itf.interfaceClass != UsbConstants.USB_CLASS_HID) continue
            when {
                name.contains("Protocol2.5") || name.contains("Protocol 2.5") -> {
                    if (c.claimInterface(itf, true)) { v25If = itf; log("claimed V25 IF#${itf.id} \"$name\"") }
                    else log("claim V25 IF#${itf.id} failed")
                }
                name.contains("Haptics") -> {
                    if (c.claimInterface(itf, true)) {
                        hapIf = itf
                        for (e in 0 until itf.endpointCount) {
                            val ep = itf.getEndpoint(e)
                            if (ep.type != UsbConstants.USB_ENDPOINT_XFER_INT) continue
                            if (ep.direction == UsbConstants.USB_DIR_OUT) hapOut = ep else hapIn = ep
                        }
                        log("claimed Haptics IF#${itf.id} out=${hapOut?.address?.let { "0x%02x".format(it) }} in=${hapIn?.address?.let { "0x%02x".format(it) }}")
                    } else log("claim Haptics IF#${itf.id} failed")
                }
            }
        }
        if (v25If == null) log("!! V25 interface not found (XInput / iOS mode?)")
        if (hapOut == null) log("!! Haptics interface not found")
        startReader()
        return v25If != null || hapOut != null
    }

    fun close() {
        reading = false
        reader?.join(300)
        reader = null
        conn?.let { c ->
            v25If?.let { c.releaseInterface(it) }
            hapIf?.let { c.releaseInterface(it) }
            c.close()
        }
        conn = null; v25If = null; hapIf = null; hapOut = null; hapIn = null
    }

    // ---------------- V25 ----------------

    /** SET_REPORT(Feature) → GET_REPORT(Feature) を BUSY の間リトライ。応答 90B（失敗時 null）。 */
    fun v25(req: ByteArray, label: String, quiet: Boolean = false): ByteArray? = synchronized(v25Lock) {
        val c = conn ?: return null
        val itf = v25If ?: run { log("$label: no V25 IF"); return null }
        val w = c.controlTransfer(0x21, 0x09, 0x0300, itf.id, req, req.size, 1000)
        if (w < 0) { log("$label: SET_REPORT failed ($w)"); return null }
        val resp = ByteArray(V25.LEN)
        repeat(20) {
            Thread.sleep(3)
            val r = c.controlTransfer(0xA1, 0x01, 0x0300, itf.id, resp, resp.size, 1000)
            if (r < 0) { log("$label: GET_REPORT failed ($r)"); return null }
            val st = resp[0].toInt() and 0xFF
            if (st != V25.ST_BUSY) {
                if (!quiet || st != V25.ST_OK) {
                    val n = (resp[5].toInt() and 0xFF).coerceAtMost(80)
                    log("$label: ${V25.statusName(st)} cls=%02x id=%02x args=%s".format(resp[6], resp[7], resp.copyOfRange(8, 8 + n).toHex()))
                }
                return resp
            }
        }
        log("$label: still BUSY")
        resp
    }

    /** 応答を待たない SET_REPORT のみ（StreamFrame 等の NO_NEED_RESULT コマンド用）。 */
    fun v25SendOnly(req: ByteArray): Boolean = synchronized(v25Lock) {
        val c = conn ?: return false
        val itf = v25If ?: return false
        return c.controlTransfer(0x21, 0x09, 0x0300, itf.id, req, req.size, 200) >= 0
    }

    // ---------------- Haptics IF ----------------

    fun hapticsSend(pkt: ByteArray): Boolean = synchronized(hapLock) {
        val c = conn ?: return false
        val ep = hapOut ?: return false
        return c.bulkTransfer(ep, pkt, pkt.size, 100) >= 0
    }

    fun hapticsCmd(cmd: Int, payload: ByteArray = ByteArray(0)) = hapticsSend(HapticsIf.packet(cmd, payload))

    private fun startReader() {
        val c = conn ?: return
        val ep = hapIn ?: return
        reading = true
        streamAcks = 0
        reader = Thread({
            val buf = ByteArray(64)
            while (reading) {
                val n = c.bulkTransfer(ep, buf, buf.size, 200)
                if (n <= 0) continue
                val cmd = buf[4].toInt() and 0xFF
                if (buf[0].toInt() == 0x01 && cmd == HapticsIf.CMD_STREAM_FRAME) { streamAcks++; continue }
                onHapticsIn?.invoke(buf.copyOf(n))
            }
        }, "kishi-haptics-in").apply { isDaemon = true; start() }
    }

    /** Haptics IF の IN レポート（StreamFrame の ACK 以外）。 */
    @Volatile var onHapticsIn: ((ByteArray) -> Unit)? = null

    companion object {
        const val RAZER_VID = 0x1532
    }
}
