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
        // 服务可用时立刻把当前配置写入共享存储，并自检读写通道
        try {
            val current = CallConfig.current()
            val saved = CallConfig.save(current)
            val reread = CallConfig.refresh()
            Log.i(
                TAG,
                "配置通道自检: saved=$saved, reread=$reread, remote=${service.getRemotePreferences("callassistant_config") != null}"
            )
        } catch (t: Throwable) {
            Log.e(TAG, "配置通道自检异常: ${t.message}")
        }
    }

    override fun onServiceDied(service: XposedService) {
        xposedService = null
        _serviceConnected.value = false
        Log.w(TAG, "XposedService 已断开")
    }
}
