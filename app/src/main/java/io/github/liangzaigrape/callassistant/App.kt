package io.github.liangzaigrape.callassistant

import android.app.Application
import android.util.Log
import io.github.liangzaigrape.callassistant.data.CallConfig
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class App : Application(), XposedServiceHelper.OnServiceListener {

    companion object {
        private const val TAG = "CallAssistant"

        @Volatile
        var xposedService: XposedService? = null
            private set

        /** LSPosed 服务是否已连接（用于 UI 状态显示） */
        private val _serviceConnected = MutableStateFlow(false)
        val serviceConnected: StateFlow<Boolean> = _serviceConnected
    }

    override fun onCreate() {
        super.onCreate()
        try {
            XposedServiceHelper.registerListener(this)
        } catch (_: Throwable) {
            // 非 LSPosed 环境（模块未启用）——正常降级
        }
    }

    override fun onServiceBind(service: XposedService) {
        xposedService = service
        _serviceConnected.value = true
        Log.i(TAG, "XposedService 已连接: framework=${service.frameworkName} ${service.frameworkVersion}")

        // 服务可用后，从共享存储中**读取真实配置**（而非写入）。
        //
        // ⚠️ 这里绝不能调用 save()：App 冷启动时 LSPosed 服务是异步绑定的，
        // 此时内存里可能还是「默认值」（全开 + 3000ms）。若把默认值写回共享存储，
        // 会覆盖用户此前保存的真实设置 —— 表现为关掉开关、重开 App 后又变回默认开启。
        try {
            val stored = CallConfig.adoptStored()
            Log.i(TAG, "配置已从共享存储读取: $stored")
        } catch (t: Throwable) {
            Log.e(TAG, "读取共享配置异常: ${t.message}")
        }
    }

    override fun onServiceDied(service: XposedService) {
        xposedService = null
        _serviceConnected.value = false
        Log.w(TAG, "XposedService 已断开")
    }
}
