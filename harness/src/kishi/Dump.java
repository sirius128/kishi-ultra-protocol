package kishi;

import com.win.comm.interfs.IHapticBulkTransfer;
import com.win.comm.interfs.ITransfer;
import com.win.haptic.encoder.RzInterHapticEncoder;
import com.win.razer_iot_sdk.cpp.Razer_CMD_SDK;
import com.win.razer_iot_sdk.interfs.IOuter;
import com.win.razer_iot_sdk.interfs.IPoster;

import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * libRazer_IoT_SDK.so をデバイス無しで呼び出し、ワイヤフォーマットとエンコーダ出力をダンプする。
 * 実行: CLASSPATH=dump.dex app_process / kishi.Dump <cmds|reset|encode> [...]（harness/README.md）
 */
public final class Dump {
    static final String UID = "DefaultUniqueDeviceID";

    static String hex(byte[] b) {
        if (b == null) return "null";
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    static byte[] h(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return out;
    }

    static final class LogTransfer implements ITransfer, IHapticBulkTransfer {
        public boolean write(byte[] buf, int len, int timeout) {
            byte[] c = new byte[Math.min(len, buf.length)];
            System.arraycopy(buf, 0, c, 0, c.length);
            System.out.println("  [transfer.write len=" + len + "] " + hex(c));
            return true;
        }
        public boolean read(byte[] buf, int[] len, int timeout) {
            if (len != null && len.length > 0) len[0] = 0;
            return false;
        }
        public int getHapticMaxPacketSize() { return 64; }
        public boolean sendHapticBulk(byte[] buf, int len) {
            System.out.println("  [bulk len=" + len + "] " + hex(buf));
            return true;
        }
    }

    static final class Poster extends IPoster {}
    static final class Outer extends IOuter {
        @Override public int onResult(String s) { System.out.println("  [outer] " + s); return 0; }
    }

    static void setup(Razer_CMD_SDK sdk) {
        LogTransfer t = new LogTransfer();
        sdk.setSdkTransferInfo(t, new Poster(), new Outer(), 1, 90, false, UID);
        sdk.setSdkTransferInfo(t, new Poster(), new Outer(), 5, 90, false, UID);
    }

    static void mk(Razer_CMD_SDK sdk, int proto, String name, String payloadHex) {
        byte[] p = h(payloadHex);
        try {
            byte[] r = sdk.makePayload(proto, name, p, false, 0, UID);
            System.out.println("P" + proto + " " + name + " in=" + payloadHex + " -> len=" + (r == null ? -1 : r.length) + " " + hex(r));
        } catch (Throwable e) {
            System.out.println("P" + proto + " " + name + " ERR " + e);
        }
    }

    static void cmds() {
        Razer_CMD_SDK sdk = Razer_CMD_SDK.INSTANCE;
        System.out.println("cpp version: " + sdk.getCppVersion());
        setup(sdk);
        String rgb4 = "ff000000ff000000ffffffff";
        // V25 (protocol 1)
        mk(sdk, 1, "SetChromaFrame", "0000000003" + rgb4);
        mk(sdk, 1, "SetChromaEffect", "010001000000");
        mk(sdk, 1, "SetChromaEffect", "010000000000");
        mk(sdk, 1, "SetChromaBrightness", "000000");
        mk(sdk, 1, "GetChromaEffect", "");
        mk(sdk, 1, "GetChromaBrightness", "");
        mk(sdk, 1, "SetHapticStateControl", "000101");
        mk(sdk, 1, "SetHapticIntensity", "000164");
        mk(sdk, 1, "SetMasterVolume", "0064");
        mk(sdk, 1, "SetInterhapticsMode", "00");
        mk(sdk, 1, "GetInterhapticsMode", "00");
        mk(sdk, 1, "SetInterhapticsHapticsGain", "0000000064");
        mk(sdk, 1, "GetInterhapticsHapticsGain", "0000000000");
        mk(sdk, 1, "IhHE_GetDeviceReport", "");
        mk(sdk, 1, "GetFirmwareVersion", "");
        mk(sdk, 1, "SetLEDEffect", "001300");
        mk(sdk, 1, "GetControlInputMode", "");
        mk(sdk, 1, "SetInterhapticsStreamFrame", "000102030405060708090a0b0c0d0e");
        // Haptics (protocol 5)
        String[] p5 = {
            "SetInterhapticsStreamFrame:000102030405060708090a0b0c0d0e",
            "GetInterhapticsHapticsGain:0000000000", "SetInterhapticsHapticsGain:0000000064",
            "GetInterhapticsPerceptionVolume:0000000000", "SetInterhapticsPerceptionVolume:0000000064",
            "GetInterhapticsTransientVolume:0000000000", "SetInterhapticsTransientVolume:0000000064",
            "GetInterhapticsSignalGain:0000000000", "SetInterhapticsSignalGain:0000000064",
            "GetInterhapticsBandGain:00", "SetInterhapticsBandGain:0003006400640064",
            "GetInterhapticsEqualizationParameter:000000", "GetInterhapticsMotorFeature:000000",
            "SetInterhapticsMotorFeature:000000003200000000001e0190",
            "GetInterhapticsMetadataLength:", "GetInterhapticsMetadataContent:00003b",
            "IhHE_GetDeviceReport:", "GetInterhapticsMode:00", "SetInterhapticsMode:00",
            "GetInterhapticsHapticIntensityLevel:00", "SetInterhapticsHapticIntensityLevel:0064",
            "SetHapticStateControl:000101", "SetChromaFrame:0000000003" + rgb4,
        };
        String step = "01" + "fffc3fe1ff0ff873f87fc3fe1ff0e0" + "00".repeat(49);
        mk(sdk, 5, "SetInterhapticsStreamFrame", step);
        mk(sdk, 1, "SetInterhapticsStreamFrame", step);
        mk(sdk, 5, "SetInterhapticsStreamFrame", "1e" + "00".repeat(3));
        for (String e : p5) {
            String[] kv = e.split(":", -1);
            mk(sdk, 5, kv[0], kv[1]);
        }
    }

    /** リセット・工場出荷系コマンドのワイヤフォーマット（送信はしない） */
    static void reset() {
        Razer_CMD_SDK sdk = Razer_CMD_SDK.INSTANCE;
        setup(sdk);
        String[] names = {"SetFactoryReset", "SetDeviceFactoryDefaultSettings", "GetDeviceFactoryDefaultSettings",
                "SetDeviceReset", "SetProfileReset", "GetProfileReset", "GetDFUDeviceInformation", "SetDFUChipSelection"};
        String[] payloads = {"", "00", "0000", "000000"};
        for (int proto : new int[]{1, 5})
            for (String n : names)
                for (String p : payloads) mk(sdk, proto, n, p);
    }

    static void encode(String reportPath, String paramsPath) throws Exception {
        String report = new String(Files.readAllBytes(Paths.get(reportPath)), "UTF-8").trim();
        String params = new String(Files.readAllBytes(Paths.get(paramsPath)), "UTF-8").trim();
        RzInterHapticEncoder enc = new RzInterHapticEncoder();
        int[] id = {0};
        System.out.println("setupEncoder ret=" + enc.setupEncoderJNI(report, id) + " id=" + id[0]);
        System.out.println("updateParams ret=" + enc.updateEncoderParametersFromJSONOnDeviceJNI(id[0], params));
        double sr = 4000;
        int n = 240; // per channel, 60 ms
        double[][] cases = { // {freqHz, amp(0..1), frames}
            {0, 0, 3}, {50, 1.0, 6}, {50, 0.5, 4}, {50, 0.1, 4}, {30, 1.0, 4}, {80, 1.0, 4}, {120, 1.0, 4}, {200, 1.0, 4},
        };
        long phase = 0;
        for (double[] c : cases) {
            for (int f = 0; f < (int) c[2]; f++) {
                short[] pcm = new short[n * 2];
                for (int i = 0; i < n; i++) {
                    double v = c[1] * 32767 * Math.sin(2 * Math.PI * c[0] * (phase + i) / sr);
                    pcm[2 * i] = (short) v;          // L
                    pcm[2 * i + 1] = (short) (v * (f % 2 == 0 ? 1 : 0)); // R: 偶数フレームのみ
                }
                phase += n;
                int r = enc.encodeHapticsOnDeviceJNI(id[0], pcm, pcm.length, 2, sr, 1.0);
                long sz = enc.getHapticPayloadSizeJNI(id[0]);
                byte[] out = new byte[(int) Math.max(sz, 0)];
                int g = enc.getHapticPayloadJNI(id[0], out, sz);
                System.out.printf("ENC f=%5.0f a=%.2f #%d R=%s ret=%d sz=%d get=%d %s%n",
                        c[0], c[1], f, (f % 2 == 0 ? "on " : "off"), r, sz, g, hex(out));
            }
        }
        enc.terminateEncoderJNI(id[0]);
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || args[0].equals("cmds")) cmds();
        else if (args[0].equals("encode")) encode(args[1], args[2]);
        else if (args[0].equals("reset")) reset();
    }
}
