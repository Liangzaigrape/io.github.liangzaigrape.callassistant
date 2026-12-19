package io.github.liangzaigrape.callassistant.xposed

import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam

/**
 * 接听助手 - LSPosed 模块入口 (libxposed API 102)
 *
 * 作用域：com.android.incallui (小米 HyperOS InCallUI)
 *
 * 功能：
 * 1. 自动接听来电（延迟可配置）
 * 2. 接听后自动开启免提（扬声器路由）
 * 3. DexKit 动态定位混淆方法，适配不同 HyperOS 版本
 */
class AutoAnswerModule : XposedModule() {

    companion object {
        const val TAG = "CallAssistant"
        const val TARGET_PACKAGE = "com.android.incallui"
    }

    private var hooker: InCallHooks? = null

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        log(Log.INFO, TAG, "模块已加载: ${param.processName}, framework=$frameworkName ($frameworkVersion)")
    }

    override fun onPackageLoaded(param: PackageLoadedParam) {
        if (param.packageName != TARGET_PACKAGE) return
        log(Log.INFO, TAG, "目标包加载: ${param.packageName}, first=${param.isFirstPackage}, apk=${param.applicationInfo.sourceDir}")
    }

    override fun onPackageReady(param: PackageReadyParam) {
        if (param.packageName != TARGET_PACKAGE) return
        if (!param.isFirstPackage) return
        log(Log.INFO, TAG, "InCallUI 就绪: classLoader=${param.classLoader}")

        try {
            hooker = InCallHooks(this, this, param)
            hooker?.start()
            log(Log.INFO, TAG, "InCallHooks 初始化完成")
        } catch (t: Throwable) {
            log(Log.ERROR, TAG, "InCallHooks 初始化失败: ${t.message}")
            log(Log.ERROR, TAG, Log.getStackTraceString(t))
        }
    }
}
