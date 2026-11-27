package dev.kishi.probe

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * adb 専用のコマンド入口。
 *
 * マニフェストで android.permission.DUMP を要求しているので、送れるのは adb（shell）と
 * システムだけ。ほかのアプリから Kishi の設定を書き換えられないようにするため、
 * Activity の Intent では受け付けない。
 *
 *   adb shell am broadcast -n dev.kishi.probe/.AdbCommandReceiver --es cmd <name> [--es arg <value>]
 *
 * Kishi Probe を前面で開いている必要がある（tools/kp.sh が先に起動する）。
 */
class AdbCommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val cmd = intent.getStringExtra("cmd") ?: return
        val activity = MainActivity.current?.get()
        if (activity == null) {
            Log.w("KishiProbe", "Kishi Probe が開いていないため cmd=$cmd を無視")
            return
        }
        activity.runCommand(cmd, intent.getStringExtra("arg"))
    }
}
