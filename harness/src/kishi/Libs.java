package kishi;

import java.io.File;

/** Razer の SDK を読み込む。依存関係の順（エンコーダ → SDK 本体）に絶対パスで読む。 */
public final class Libs {
    private static boolean loaded;
    public static synchronized void load() {
        if (loaded) return;
        String dir = System.getProperty("kishi.libdir", "/data/local/tmp/kishi");
        System.load(dir + "/libRzInterhapticsHapticEncoder.so");
        System.load(dir + "/libRazer_IoT_SDK.so");
        loaded = true;
    }
}
