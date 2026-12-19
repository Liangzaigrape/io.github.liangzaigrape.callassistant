package io.github.liangzaigrape.callassistant.root

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.liangzaigrape.callassistant.scope.ScopeRestarter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 调试用广播接收器：允许通过 adb 触发 root 操作，便于远程调试。
 *
 * 用法：
 *   adb shell am broadcast -a io.github.liangzaigrape.callassistant.RESTART_SCOPE
 *   adb shell am broadcast -a io.github.liangzaigrape.callassistant.RESTART_SCOPE --es cmd "am force-stop com.android.incallui"
 */
class DebugReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "CallAssistant"
        const val ACTION_RESTART_SCOPE = "io.github.liangzaigrape.callassistant.RESTART_SCOPE"
        const val ACTION_RUN_ROOT = "io.github.liangzaigrape.callassistant.RUN_ROOT"
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_RESTART_SCOPE -> {
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val report = ScopeRestarter.restartInCallUi()
                        Log.i(TAG, "广播重启作用域: $report")
                    } catch (t: Throwable) {
                        Log.e(TAG, "广播重启作用域失败: ${t.message}")
                    } finally {
                        pending.finish()
                    }
                }
            }

            ACTION_RUN_ROOT -> {
                val cmd = intent.getStringExtra("cmd") ?: "id"
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val result = RootShell.exec(cmd, timeoutSec = 20)
                        Log.i(TAG, "root exec [$cmd] -> success=${result.success} out=${result.output} err=${result.error}")
                    } catch (t: Throwable) {
                        Log.e(TAG, "root exec 失败: ${t.message}")
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
