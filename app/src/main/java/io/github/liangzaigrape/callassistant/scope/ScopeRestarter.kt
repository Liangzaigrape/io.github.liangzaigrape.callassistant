package io.github.liangzaigrape.callassistant.scope

import android.content.Context
import android.util.Log
import io.github.liangzaigrape.callassistant.root.RootShell
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 作用域重启器：结束 InCallUI 进程，使模块配置修改立即生效。
 *
 * com.android.incallui 是 telephony 按需绑定的系统应用：
 *  - force-stop 后进程结束
 *  - 下一次来电时 telephony 会重新 bind，模块在新进程中生效
 *  - 若系统未自动拉起，用 root 主动启动 InCallActivity 触发一次 bind
 */
object ScopeRestarter {

    private const val TAG = "CallAssistant"
    const val INCALLUI_PACKAGE = "com.android.incallui"

    data class Report(
        val stopped: Boolean,
        val restarted: Boolean,
        val output: String,
        val seconds: Int,
    )

    private val _state = MutableStateFlow<Report?>(null)
    val lastReport: StateFlow<Report?> = _state

    /**
     * 停止并等待重新拉起 InCallUI。在 IO 线程调用。
     */
    fun restartInCallUi(): Report {
        val t0 = System.currentTimeMillis()

        // 1) root 探测
        if (!RootShell.hasRoot()) {
            val report = Report(false, false, "未获得 root 权限，无法重启作用域", 0)
            _state.value = report
            return report
        }

        // 2) 结束进程
        // 注意：绝不能用 `am force-stop`——那会把应用标记为 stopped 状态，
        // 导致系统不再绑定 InCallService，来电时接听界面不会弹出（致命问题）。
        // 这里用 `kill` 只结束进程，保留组件的 enabled/stopped 状态。
        val pid = RootShell.exec("pidof $INCALLUI_PACKAGE", timeoutSec = 5)
        if (!pid.success || pid.output.isBlank()) {
            val report = Report(false, false, "InCallUI 当前未运行，无需重启", 0)
            _state.value = report
            return report
        }
        val stop = RootShell.exec("kill -9 ${pid.output.trim()}", timeoutSec = 10)
        Log.i(TAG, "kill result=${stop.success} pid=${pid.output.trim()} err=${stop.error}")
        if (!stop.success) {
            val report = Report(false, false, "结束进程失败: ${stop.error}", 0)
            _state.value = report
            return report
        }

        // 3) 等待进程被系统重新拉起
        var restarted = false
        var waited = 0
        while (waited < 8) {
            Thread.sleep(1000)
            waited++
            val alive = RootShell.exec("pidof $INCALLUI_PACKAGE", timeoutSec = 5)
            if (alive.success && alive.output.isNotBlank()) {
                restarted = true
                Log.i(TAG, "InCallUI 已重新拉起 pid=${alive.output.trim()}")
                break
            }
        }

        // 4) 以 root 主动启动 InCallService：
        //    - 清除 PackageManager 的 stopped 标记（否则 telephony 无法 bind，来电界面不弹出）
        //    - 触发 telephony 立即重新绑定，进程随之重启
        val svc = RootShell.exec(
            "am startservice -n $INCALLUI_PACKAGE/com.android.incallui.InCallServiceImpl",
            timeoutSec = 10
        )
        Log.i(TAG, "start InCallService: success=${svc.success} out=${svc.output} err=${svc.error}")
        Thread.sleep(2000)
        val alive = RootShell.exec("pidof $INCALLUI_PACKAGE", timeoutSec = 5)
        if (alive.success && alive.output.isNotBlank()) restarted = true

        // 5) 兜底：确保组件 enabled，且未被标记 stopped
        if (!restarted) {
            val act = RootShell.exec(
                "am start -n $INCALLUI_PACKAGE/com.android.incallui.InCallActivity",
                timeoutSec = 10
            )
            Log.i(TAG, "兜底启动 InCallActivity: success=${act.success} out=${act.output} err=${act.error}")
            Thread.sleep(2000)
            val alive2 = RootShell.exec("pidof $INCALLUI_PACKAGE", timeoutSec = 5)
            if (alive2.success && alive2.output.isNotBlank()) restarted = true
        }
        // 6) 清除 stopped 标记（force-stop 等操作会置位，导致 telephony 不 bind InCallUI，
        //    来电时接听界面完全不弹出）。cmd package unstop 是标准做法。
        val unstop = RootShell.exec("cmd package unstop --user 0 $INCALLUI_PACKAGE", timeoutSec = 10)
        Log.i(TAG, "unstop: success=${unstop.success} out=${unstop.output} err=${unstop.error}")
        RootShell.exec("pm enable $INCALLUI_PACKAGE", timeoutSec = 10)

        val seconds = ((System.currentTimeMillis() - t0) / 1000.0).let { Math.round(it * 10) / 10.0 }.toInt()
        val msg = when {
            restarted -> "InCallUI 已重启，修改立即生效"
            else -> "InCallUI 已停止，来电时将自动加载新配置"
        }
        val report = Report(true, restarted, msg, seconds)
        _state.value = report
        return report
    }

    /** 无 root 时的降级方案：Android 侧 killBackgroundProcesses（普通权限可调用） */
    fun restartViaSystem(context: Context): Boolean {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            am.killBackgroundProcesses(INCALLUI_PACKAGE)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
