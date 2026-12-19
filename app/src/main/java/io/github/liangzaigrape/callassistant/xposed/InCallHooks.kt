package io.github.liangzaigrape.callassistant.xposed

import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.liangzaigrape.callassistant.data.CallConfig
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Method
import java.util.concurrent.Executors

/**
 * InCallUI hook 核心。
 *
 * 目标（HyperOS 4.0.10 实测，方法名基本未混淆；DexKit 字符串特征兜底适配未来版本）：
 *  - CallList.onCallAdded(android.telecom.Call)          来电入口
 *  - TelecomAdapter.answerCall(String, int)              接听执行
 *  - TelecomAdapter.setAudioRoute(int)                   扬声器路由
 *  - AnswerPresenter.onAnswer(int)                       接听完成回调（触发自动免提）
 */
class InCallHooks(
    private val api: XposedInterface,
    private val module: XposedModule,
    private val param: PackageReadyParam,
) {
    companion object {
        private const val TAG = "CallAssistant"
        private const val VIDEO_STATE_AUDIO_ONLY = 0
        private const val ANSWER_TRIGGER_DELAY_MS = 600L   // 等 CallList 注册完成
        private const val SPEAKER_DELAY_MS = 500L          // 等 InCallService 音频链路建立
        private const val POLL_INTERVAL_MS = 500L          // 轮询间隔
        private const val AOSP_ROUTE_SPEAKER = 4            // android.telecom.CallAudioState.ROUTE_SPEAKER
        private const val SPEAKER_MAX_ATTEMPTS = 12          // 免提等待/重试的最大次数
        private const val SPEAKER_RETRY_INTERVAL_MS = 400L  // 免提重试间隔
        private const val SPEAKER_RETRY_DELAY_MS = 1200L    // 免提重试延迟
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val dexExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ca-dexkit").apply { isDaemon = true }
    }

    // ---- 反射缓存 ----
    private var mTelecomGetInstance: Method? = null
    private var mAnswerCall: Method? = null
    private var mSetAudioRoute: Method? = null
    private var mCallGetId: Method? = null

    private var cachedSpeakerRoute: Int? = null
    // 防止重复自动接听同一通话
    @Volatile private var pendingAutoAnswerId: String? = null
    // 已处理过的通话 id（避免轮询重复触发）
    private val handledCallIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    // 已经自动接听过的通话 id：通话期间不再重复处理
    private val answeredCallIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    // 轮询：用于覆盖「hook 装好之前来电已发生」的情况
    @Volatile private var polling = false

    private fun log(level: Int, msg: String) {
        try {
            module.log(level, TAG, msg)
        } catch (_: Throwable) {
            Log.d(TAG, msg)
        }
    }

    fun start() {
        val apkPath = param.applicationInfo?.sourceDir ?: run {
            log(Log.ERROR, "无法获取 InCallUI apk 路径")
            return
        }
        log(Log.INFO, "InCallUI ready, 开始解析 ($apkPath)")
        dexExecutor.execute {
            try {
                // 1) 直接反射（本机版本实测有效，最快路径）
                resolveByReflection()
            } catch (t: Throwable) {
                log(Log.WARN, "直接反射失败: ${t.message}，尝试 DexKit")
            }
            // 2) 任何缺失的方法用 DexKit 字符串特征补齐（跨版本动态适配）
            if (mAnswerCall == null || mSetAudioRoute == null) {
                try {
                    DexKitBridge.create(apkPath).use { bridge -> resolveByDexKit(bridge) }
                } catch (t: Throwable) {
                    log(Log.ERROR, "DexKit 解析异常: ${t.message}")
                }
            }
            // Hook 安装切回主线程，避免宿主类静态初始化依赖主线程 Looper
            mainHandler.post { installHooks() }
        }
    }

    // ---------- 解析：直接反射（首选） ----------
    private fun resolveByReflection() {
        val cl = param.classLoader

        val telecom = Class.forName("com.android.incallui.TelecomAdapter", false, cl)
        mTelecomGetInstance = telecom.getDeclaredMethod("getInstance").apply { isAccessible = true }
        mAnswerCall = telecom.getDeclaredMethod("answerCall", String::class.java, Int::class.javaPrimitiveType).apply { isAccessible = true }
        mSetAudioRoute = telecom.getDeclaredMethod("setAudioRoute", Int::class.javaPrimitiveType).apply { isAccessible = true }

        val call = Class.forName("com.android.incallui.Call", false, cl)
        mCallGetId = call.getDeclaredMethod("getId").apply { isAccessible = true }
        log(Log.INFO, "反射解析成功: TelecomAdapter.answerCall/setAudioRoute, Call.getId")
    }

    // ---------- 解析：DexKit 字符串特征（动态适配兜底） ----------
    private fun resolveByDexKit(bridge: DexKitBridge) {
        val cl = param.classLoader

        // answerCall: 打印 "error answerCall, call not in call list: "
        if (mAnswerCall == null) {
            bridge.findMethod {
                matcher {
                    usingStrings("error answerCall, call not in call list: ")
                    paramTypes(null, "int")
                    returnType("void")
                }
            }.firstOrNull()?.let { md ->
                mAnswerCall = md.getMethodInstance(cl)
                mTelecomGetInstance = mAnswerCall!!.declaringClass.methods.firstOrNull {
                    it.name == "getInstance" && it.parameterCount == 0 && java.lang.reflect.Modifier.isStatic(it.modifiers)
                }?.apply { isAccessible = true }
                log(Log.INFO, "DexKit 定位 answerCall -> ${mAnswerCall!!.declaringClass.name}.${mAnswerCall!!.name}")
            }
        }

        // setAudioRoute(int): 打印 "setAudioRoute, audio route no change"
        if (mSetAudioRoute == null) {
            bridge.findMethod {
                matcher {
                    usingStrings("setAudioRoute, audio route no change")
                    paramTypes("int")
                    returnType("void")
                }
            }.firstOrNull()?.let { md ->
                mSetAudioRoute = md.getMethodInstance(cl)
                log(Log.INFO, "DexKit 定位 setAudioRoute -> ${mSetAudioRoute!!.declaringClass.name}.${mSetAudioRoute!!.name}")
            }
        }

        // Call.getId: 类含 getTelecommCall 方法（特征字符串不可靠时用方法集匹配）
        if (mCallGetId == null) {
            try {
                bridge.findClass {
                    matcher {
                        className("com.android.incallui.Call")
                    }
                }.firstOrNull()?.let { cd ->
                    val callCls = cd.getInstance(cl)
                    mCallGetId = callCls.methods.firstOrNull { it.name == "getId" && it.parameterCount == 0 }?.apply { isAccessible = true }
                }
            } catch (_: Throwable) {}
        }
    }

    // ---------- 安装 Hook ----------
    private fun installHooks() {
        val cl = param.classLoader

        // Hook 1: CallList.onCallAdded — 来电自动接听
        try {
            // initialize=false：避免在后台线程触发 CallList 的静态初始化
            // （其 <clinit> 会创建 Handler，需要主线程 Looper）
            val callList = Class.forName("com.android.incallui.CallList", false, cl)
            val onCallAdded = callList.getDeclaredMethod("onCallAdded", android.telecom.Call::class.java).apply { isAccessible = true }
            api.hook(onCallAdded).intercept { chain ->
                val r = chain.proceed()
                try {
                    handleIncomingCall(chain.args[0])
                } catch (t: Throwable) {
                    log(Log.ERROR, "handleIncomingCall 失败: ${t.message}")
                }
                r
            }
            log(Log.INFO, "Hook CallList.onCallAdded ✓")
        } catch (t: Throwable) {
            log(Log.ERROR, "Hook onCallAdded 失败: ${t.message}")
        }

        // Hook 2: AnswerPresenter.onAnswer(int) — 接听后自动免提
        try {
            val presenter = Class.forName("com.android.incallui.AnswerPresenter", false, cl)
            val onAnswer = presenter.getDeclaredMethod("onAnswer", Int::class.javaPrimitiveType).apply { isAccessible = true }
            try { api.deoptimize(onAnswer) } catch (_: Throwable) {}
            api.hook(onAnswer).intercept { chain ->
                val r = chain.proceed()
                try {
                    onAnsweredHook()
                } catch (t: Throwable) {
                    log(Log.ERROR, "onAnswerHook 失败: ${t.message}")
                }
                r
            }
            log(Log.INFO, "Hook AnswerPresenter.onAnswer ✓")
        } catch (t: Throwable) {
            // 混淆兜底：DexKit 搜 "AnswerPresenter.onAnswer" 字符串
            try {
                val apkPath = param.applicationInfo?.sourceDir
                if (apkPath != null) {
                DexKitBridge.create(apkPath).use { bridge ->
                    bridge.findMethod {
                        matcher {
                            usingStrings("AnswerPresenter.onAnswer")
                            paramTypes("int")
                            returnType("void")
                        }
                    }.firstOrNull()?.let { md ->
                        val m = md.getMethodInstance(cl)
                        try { api.deoptimize(m) } catch (_: Throwable) {}
                        api.hook(m).intercept { chain ->
                            val r = chain.proceed()
                            try { onAnsweredHook() } catch (_: Throwable) {}
                            r
                        }
                        log(Log.INFO, "DexKit Hook onAnswer(${m.name}) ✓")
                    }
                }
                }
            } catch (t2: Throwable) {
                log(Log.ERROR, "Hook onAnswer 失败: ${t.message} / ${t2.message}")
            }
        }

        log(Log.INFO, "全部 Hook 安装完成，当前配置: ${currentConfig()} (来源=$lastConfigSource)")
        observeManualSpeakerClick(cl)
        startPolling()
    }

    /**
     * 观察「用户手动点免提」的真实调用参数（只记录，不干预）。
     *
     * 目的：确认手动点击走的是哪个类、传的是哪个常量值，
     * 从而让程序化的免提与手动点击完全一致。
     */
    private fun observeManualSpeakerClick(cl: ClassLoader) {
        try {
            val cbp = Class.forName("com.android.incallui.callbutton.CallButtonPresenter", false, cl)
            val m = cbp.getDeclaredMethod("onSpeakerClick").apply { isAccessible = true }
            try { api.deoptimize(m) } catch (_: Throwable) {}
            api.hook(m).intercept { chain ->
                try {
                    // 捕获真实实例，后续自动免提可复用同一路径
                    cachedSpeakerPresenter = chain.thisObject ?: cachedSpeakerPresenter
                    log(Log.INFO, "已缓存真实 CallButtonPresenter 实例（后续自动免提将复用此路径）")
                } catch (_: Throwable) {}
                chain.proceed()
            }
            log(Log.INFO, "观察 hook 已挂上: CallButtonPresenter.onSpeakerClick")
        } catch (t: Throwable) {
            log(Log.WARN, "[诊断] 挂观察 hook 失败: ${t.message}")
        }
    }

    /**
     * 轮询兜底：定期查询 CallList.getIncomingCall()。
     *
     * 背景：InCallUI 进程会被 telephony 复用，而 LSPosed 只在进程启动时注入模块。
     * 当「来电事件」早于「hook 安装完成」时（模块注入有数百毫秒延迟），
     * onCallAdded 不会被触发，轮询可以补上这一窗口。
     */
    private fun startPolling() {
        if (polling) return
        polling = true
        // 用主线程 Handler 递归轮询：CallList 的静态初始化需要主线程 Looper
        mainHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
        log(Log.INFO, "轮询兜底已启动（间隔 ${POLL_INTERVAL_MS}ms）")
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            try {
                val cfg = currentConfig()
                if (cfg.autoAnswer) {
                    val incoming = findIncomingCallId()
                    if (incoming != null && !answeredCallIds.contains(incoming) && handledCallIds.add(incoming)) {
                        log(Log.INFO, "轮询检测到来电 id=$incoming")
                        scheduleAutoAnswer(incoming, cfg)
                    }
                }
            } catch (t: Throwable) {
                // 忽略单次失败
            }
            // 清理已结束的通话记录，避免集合无限增长 / id 复用导致漏接
            if (answeredCallIds.isNotEmpty()) {
                val dead = answeredCallIds.filter { !isCallAlive(it) }
                if (dead.isNotEmpty()) {
                    answeredCallIds.removeAll(dead.toSet())
                    handledCallIds.removeAll(dead.toSet())
                }
            }
            if (polling) mainHandler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    /**
     * 查询当前来电（返回 incallui.Call 的 id）。
     *
     * 注意：这里刻意不做额外的状态过滤——HyperOS 上 InCallUI 与 telecom 两层的状态
     * 同步存在时序差，过滤条件过严会导致漏接（已实测）。
     * 防重复接听由 handledCallIds / answeredCallIds 负责。
     */
    private fun findIncomingCallId(): String? {
        return try {
            val cl = param.classLoader
            val callListCls = Class.forName("com.android.incallui.CallList", false, cl)
            val getInstance = callListCls.getDeclaredMethod("getInstance").apply { isAccessible = true }
            val list = getInstance.invoke(null) ?: return null
            val getIncomingCall = callListCls.getDeclaredMethod("getIncomingCall").apply { isAccessible = true }
            val call = getIncomingCall.invoke(list) ?: return null
            val getId = mCallGetId ?: Class.forName("com.android.incallui.Call", false, cl)
                .getDeclaredMethod("getId").apply { isAccessible = true }.also { mCallGetId = it }
            getId.invoke(call) as? String
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 通过 callId 找到底层 android.telecom.Call。
     */
    private fun findTelecommCall(callId: String): android.telecom.Call? {
        return try {
            val cl = param.classLoader
            val callListCls = Class.forName("com.android.incallui.CallList", false, cl)
            val getInstance = callListCls.getDeclaredMethod("getInstance").apply { isAccessible = true }
            val list = getInstance.invoke(null) ?: return null
            val getCallById = callListCls.getDeclaredMethod("getCallById", String::class.java).apply { isAccessible = true }
            val call = getCallById.invoke(list, callId) ?: return null
            call.javaClass.getDeclaredMethod("getTelecommCall").apply { isAccessible = true }
                .invoke(call) as? android.telecom.Call
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 通话是否仍在进行（用于清理 answeredCallIds）。
     * 依据底层 telecom Call 的状态判断：DISCONNECTED / DISCONNECTING 视为已结束。
     */
    private fun isCallAlive(callId: String): Boolean {
        return try {
            val telecomm = findTelecommCall(callId) ?: return false
            when (telecomm.state) {
                android.telecom.Call.STATE_DISCONNECTED,
                android.telecom.Call.STATE_DISCONNECTING -> false
                else -> true
            }
        } catch (_: Throwable) {
            false
        }
    }

    // ---------- 行为逻辑 ----------

    /**
     * Hook 侧读取配置。
     * 优先用 LSPosed remote preferences（App 与 InCallUI 共享，无需 root），
     * 失败时回退到 CallConfig.refresh()（读文件）。
     */
    private fun currentConfig(): CallConfig {
        return try {
            val prefs = api.getRemotePreferences("callassistant_config")
            if (prefs.contains("auto_answer")) {
                val cfg = CallConfig(
                    autoAnswer = prefs.getBoolean("auto_answer", true),
                    autoSpeaker = prefs.getBoolean("auto_speaker", true),
                    autoAnswerDelayMs = prefs.getLong("auto_answer_delay_ms", 3000L),
                )
                lastConfigSource = "remote"
                lastConfig = cfg
                return cfg
            }
            lastConfigSource = "file"
            val cfg = CallConfig.refresh()
            lastConfig = cfg
            return cfg
        } catch (t: Throwable) {
            lastConfigSource = "fallback(${t.javaClass.simpleName})"
            val cfg = CallConfig.refresh()
            lastConfig = cfg
            return cfg
        }
    }

    /**
     * 找出「开启扬声器」应传给 `AudioModeProvider.setAudioMode(int)` 的常量。
     *
     * ★ 实测结论（本机 HyperOS 4.0.10.0，InCallUI 反编译 + logcat 交叉验证）：
     *
     * 反汇编 `CallButtonPresenter.onSpeakerClick()` 的字节码：
     * ```
     *  5: const/16 v0, 8        // v0 = ROUTE_SPEAKER
     *  7: invoke isAudio(v0)    // 仅当当前是「音频通话」才继续
     * 11: if-eqz v1            // 否则整个分支跳过（这正是自动免提失效的原因）
     * 13: const/4  v0, 5       // ★ 真正传给 setAudioMode 的是 5
     * 15: invoke setAudioMode(v0)
     * ```
     * 即：手动点免提按钮传的是 **5**，而 5 正是 `ROUTE_WIRED_OR_EARPIECE`
     * （本机运行时值：ROUTE_EARPIECE=1 / ROUTE_BLUETOOTH=2 / ROUTE_WIRED_HEADSET=4
     *   / ROUTE_WIRED_OR_EARPIECE=5 / ROUTE_SPEAKER=8）。
     *
     * 传 `ROUTE_SPEAKER`(8) 会让 AudioModeProvider 走到错误分支：
     * UI 图标可能亮起（`speakerChange: true`），但 Telecom 层只发出
     * `pM_USER_SWITCH_BASELINE_ROUTE`（基线路由）而不是
     * `pM_USER_SWITCH_SPEAKER`，底层音频仍留在听筒 ——
     * 表现为「看着开了免提，声音却还是听筒音量」。
     *
     * 因此这里复用系统自己的常量 `ROUTE_WIRED_OR_EARPIECE`，
     * 保证与手动点击按钮的行为完全一致。
     */
    private fun resolveSpeakerAudioMode(): Int {
        speakerAudioMode?.let { return it }
        return try {
            val cl = param.classLoader
            val amp = Class.forName("com.android.incallui.AudioModeProvider", false, cl)

            fun f(name: String): Int? =
                runCatching { amp.getDeclaredField(name).apply { isAccessible = true }.getInt(null) }.getOrNull()

            // 与手动点击 onSpeakerClick() 使用的常量一致（= ROUTE_WIRED_OR_EARPIECE）
            val mode = f("ROUTE_WIRED_OR_EARPIECE") ?: 5
            speakerAudioMode = mode
            log(
                Log.INFO,
                "[免提] 使用常量 ROUTE_WIRED_OR_EARPIECE=$mode（与手动点击一致）；" +
                    "参考 ROUTE_SPEAKER=${f("ROUTE_SPEAKER")} ROUTE_EARPIECE=${f("ROUTE_EARPIECE")}"
            )
            mode
        } catch (t: Throwable) {
            log(Log.WARN, "[免提] 解析扬声器常量失败: ${t.message}")
            5
        }
    }

    @Volatile private var speakerAudioMode: Int? = null

    @Volatile private var lastConfigSource: String = "?"
    @Volatile private var lastConfig: CallConfig = CallConfig()

    private fun handleIncomingCall(rawCall: Any?) {
        if (rawCall == null) return
        val cfg = currentConfig()
        if (!cfg.autoAnswer) return

        val callId = extractCallId(rawCall) ?: return
        if (answeredCallIds.contains(callId)) return
        if (!handledCallIds.add(callId)) return
        log(Log.INFO, "onCallAdded 触发：来电 id=$callId")
        scheduleAutoAnswer(callId, cfg)
    }

    /** 延迟自动接听（由 onCallAdded 与轮询共用） */
    private fun scheduleAutoAnswer(callId: String, cfg: CallConfig) {
        if (pendingAutoAnswerId == callId) return
        pendingAutoAnswerId = callId

        val delay = cfg.autoAnswerDelayMs + ANSWER_TRIGGER_DELAY_MS
        log(Log.INFO, "来电 id=$callId → ${delay}ms 后自动接听")

        mainHandler.postDelayed({
            try {
                // 接听前重读配置（用户可能中途关闭）
                val c = currentConfig()
                if (!c.autoAnswer) {
                    log(Log.INFO, "配置已关闭，取消接听 $callId")
                    return@postDelayed
                }
                doAnswer(callId)
                // 接听成功后移出「待处理」集合：HyperOS 的 callId（Call_0/Call_1…）会被复用，
                // 若长期驻留会导致后续同 id 的来电被误判为「已处理」而不再接听。
                handledCallIds.remove(callId)
                answeredCallIds.add(callId)
            } catch (t: Throwable) {
                log(Log.ERROR, "自动接听执行失败: ${t.message}")
            }
        }, delay)
    }

    /**
     * 执行接听。
     *
     * 使用 `TelecomAdapter.answerCall(String, int)`——这是 InCallUI 内部接听流程所走的路径，
     * 在 HyperOS 上验证可用（telecom.Call.answer() 直调会因缺少 InCallUI 的通话状态同步而不生效）。
     */
    private fun doAnswer(callId: String) {
        val getInstance = mTelecomGetInstance ?: return
        val answerCall = mAnswerCall ?: return
        val adapter = getInstance.invoke(null)
        answerCall.invoke(adapter, callId, VIDEO_STATE_AUDIO_ONLY)
        log(Log.INFO, "已执行自动接听: $callId")

        // 自动接听不经过 AnswerPresenter.onAnswer（那是手动点击路径），
        // 因此这里主动请求免提；onAnswer hook 保留用于处理手动接听场景。
        val speakerOn = currentConfig().autoSpeaker
        log(Log.INFO, "自动接听完成，免提开关=$speakerOn")
        if (speakerOn) {
            // ★ 必须等通话真正建立后再开免提。
            //   原因（实测）：InCallUI 的 `CallButtonPresenter.onSpeakerClick()` 内部会先
            //   `isAudio(ROUTE_SPEAKER)` 判断「当前是否音频通话」，只有为 true 才执行
            //   `setAudioMode()`。接听刚完成时通话状态尚未同步，isAudio 会返回 false，
            //   导致免提请求被静默丢弃 —— 表现为「UI 图标不亮、声音仍是听筒」。
            //   这里改为轮询等待 telecom 层 state == ACTIVE，再触发免提并做多次重试。
            scheduleSpeakerWhenConnected(callId)
        }
    }

    /**
     * 轮询等待通话接通，然后开启免提（带重试）。
     *
     * @param callId 目标通话 id
     */
    private fun scheduleSpeakerWhenConnected(callId: String) {
        var attempts = 0
        mainHandler.postDelayed({
            try {
                attempts++
                val state = telecommStateOf(callId)
                if (state == android.telecom.Call.STATE_ACTIVE) {
                    log(Log.INFO, "通话已接通(state=ACTIVE)，第 $attempts 次尝试开启免提")
                    val ok = enableSpeaker()
                    log(Log.INFO, "免提请求结果=$ok")
                    if (!ok && attempts < SPEAKER_MAX_ATTEMPTS) {
                        scheduleSpeakerWhenConnected(callId)  // 失败则重试
                    }
                } else {
                    log(Log.INFO, "等待通话接通中…state=$state (第 $attempts 次)")
                    if (attempts < SPEAKER_MAX_ATTEMPTS) {
                        mainHandler.postDelayed({
                            scheduleSpeakerWhenConnected(callId)
                        }, SPEAKER_RETRY_INTERVAL_MS)
                    } else {
                        log(Log.WARN, "等待通话接通超时，放弃开启免提")
                    }
                }
            } catch (t: Throwable) {
                log(Log.ERROR, "开启免提失败: ${t.message}")
            }
        }, SPEAKER_DELAY_MS)
    }

    /** 读取底层 telecom Call 的状态（-1 表示取不到） */
    private fun telecommStateOf(callId: String): Int {
        return try {
            val telecomm = findTelecommCall(callId) ?: return -1
            telecomm.state
        } catch (_: Throwable) {
            -1
        }
    }

    private fun onAnsweredHook() {
        val cfg = currentConfig()
        if (!cfg.autoSpeaker) return
        log(Log.INFO, "接听完成 → ${SPEAKER_DELAY_MS}ms 后开免提")
        mainHandler.postDelayed({
            try {
                val c = currentConfig()
                if (!c.autoSpeaker) return@postDelayed
                enableSpeaker()
            } catch (t: Throwable) {
                log(Log.ERROR, "开启免提失败: ${t.message}")
            }
        }, SPEAKER_DELAY_MS)
    }

    /**
     * 开启免提。
     *
     * 依次尝试三条路径（任一成功即返回）：
     * 1. AudioModeProvider.setAudioMode(ROUTE_SPEAKER)
     *    —— 与 UI 上「扬声器」按钮走同一条路径，常量空间与 InCallUI 一致
     * 2. TelecomAdapter.setAudioRoute(ROUTE_SPEAKER)
     *    —— InCallUI 的适配层，会把 AudioModeProvider 常量转成 AOSP 位掩码
     * 3. InCallService.setAudioRoute(CallAudioState.ROUTE_SPEAKER)
     *    —— 直接调用 AOSP 框架 API（位掩码 ROUTE_SPEAKER = 1 << 2）
     */
    /**
     * 开启免提。
     *
     * ★ 实测结论（本机 HyperOS 4.0.10.0，InCallUI 反编译 + logcat 交叉验证）：
     *
     * `AudioModeProvider.setAudioMode(ROUTE_SPEAKER)` **只更新 InCallUI 的内部状态**，
     * 不会真正下发给 Telecom 层。结果是：UI 图标会亮起（`speakerChange: true`），
     * 但 Telecom 只发出 `pM_USER_SWITCH_BASELINE_ROUTE`（基线路由），
     * 底层音频仍留在听筒 —— 表现为「看着开了免提，声音却还是听筒音量」。
     *
     * 必须**显式调用 `TelecomAdapter.setAudioRoute(ROUTE_SPEAKER)`**，
     * Telecom 才会发出 `pM_USER_SWITCH_SPEAKER`，真正把路由切到扬声器。
     *
     * 完整顺序（与用户手动点击按钮的行为一致）：
     *   1. 复用用户手动点击时捕获的真实 CallButtonPresenter 实例（最保险）
     *   2. TelecomAdapter.setAudioRoute(ROUTE_SPEAKER) —— 真正下发路由请求
     *   3. AudioModeProvider.setAudioMode(...) —— 同步 UI 图标状态
     *   4. Call.setAutoSpeaker(true) —— 兜底
     *   5. InCallService.setAudioRoute(AOSP 位掩码) —— 最终兜底
     */
    private fun enableSpeaker(): Boolean {
        val cl = param.classLoader

        // 路径 0：复用用户手动点击免提时捕获的真实 CallButtonPresenter 实例。
        //   CallButtonPresenter 无静态单例（由 UI 组件直接 new），
        //   通过 hook onSpeakerClick 捕获真实实例，用户点过一次后即可复用。
        if (clickSpeakerButtonLikeUser()) return true

        // 路径 1：TelecomAdapter.setAudioRoute(ROUTE_SPEAKER) —— ★ 真正下发路由请求
        var routed = false
        try {
            val ta = Class.forName("com.android.incallui.TelecomAdapter", false, cl)
            val getInstance = ta.getDeclaredMethod("getInstance").apply { isAccessible = true }
            val adapter = getInstance.invoke(null)
            val setAudioRoute = ta.getDeclaredMethod("setAudioRoute", Int::class.javaPrimitiveType)
                .apply { isAccessible = true }
            val route = speakerRouteValue()
            setAudioRoute.invoke(adapter, route)
            routed = true
            log(Log.INFO, "免提(路径1)：TelecomAdapter.setAudioRoute(ROUTE_SPEAKER=$route) ✓")
        } catch (t: Throwable) {
            log(Log.WARN, "免提路径1失败: ${t.message}")
        }

        // 路径 2：AudioModeProvider.setAudioMode —— 同步 InCallUI 内部状态/UI 图标
        try {
            val amp = Class.forName("com.android.incallui.AudioModeProvider", false, cl)
            val getInstance = amp.getDeclaredMethod("getInstance").apply { isAccessible = true }
            val setAudioMode = amp.getDeclaredMethod("setAudioMode", Int::class.javaPrimitiveType)
                .apply { isAccessible = true }
            val mode = resolveSpeakerAudioMode()
            val provider = getInstance.invoke(null)
            setAudioMode.invoke(provider, mode)
            log(Log.INFO, "免提(路径2)：AudioModeProvider.setAudioMode(mode=$mode) ✓")
            routed = true
        } catch (t: Throwable) {
            log(Log.WARN, "免提路径2失败: ${t.message}")
        }

        // 路径 3：Call.setAutoSpeaker(true) —— 系统内置的「自动免提」开关
        try {
            val call = currentInCallUiCall()
            if (call != null) {
                val setAutoSpeaker = call.javaClass
                    .getDeclaredMethod("setAutoSpeaker", Boolean::class.javaPrimitiveType)
                    .apply { isAccessible = true }
                setAutoSpeaker.invoke(call, true)
                log(Log.INFO, "免提(路径3)：Call.setAutoSpeaker(true) ✓")
                routed = true
            }
        } catch (t: Throwable) {
            log(Log.WARN, "免提路径3失败: ${t.message}")
        }

        if (routed) {
            log(Log.INFO, "免提已启用 ✓")
            return true
        }

        // 路径 4：AOSP InCallService.setAudioRoute —— 最终兜底
        try {
            val telecom = Class.forName("com.android.incallui.TelecomAdapter", false, cl)
            val getInstance = telecom.getDeclaredMethod("getInstance").apply { isAccessible = true }
            val adapter = getInstance.invoke(null)
            val svcField = telecom.getDeclaredField("mInCallService").apply { isAccessible = true }
            val service = svcField.get(adapter)
            if (service != null) {
                val setAudioRoute = service.javaClass.methods.firstOrNull {
                    it.name == "setAudioRoute" && it.parameterCount == 1 &&
                        it.parameterTypes[0] == Int::class.javaPrimitiveType
                }?.apply { isAccessible = true }
                if (setAudioRoute != null) {
                    // android.telecom.CallAudioState.ROUTE_SPEAKER = 1 << 2 = 4
                    setAudioRoute.invoke(service, AOSP_ROUTE_SPEAKER)
                    log(Log.INFO, "免提(路径4)：InCallService.setAudioRoute(ROUTE_SPEAKER=4) ✓")
                    return true
                }
            }
            log(Log.WARN, "免提路径4失败：mInCallService 为空或找不到 setAudioRoute")
        } catch (t: Throwable) {
            log(Log.WARN, "免提路径4失败: ${t.message}")
        }

        log(Log.ERROR, "所有免提路径均失败")
        return false
    }

    /** 取当前通话对应的 InCallUI Call 对象 */
    private fun currentInCallUiCall(): Any? {
        return try {
            val cl = param.classLoader
            val callListCls = Class.forName("com.android.incallui.CallList", false, cl)
            val getInstance = callListCls.getDeclaredMethod("getInstance").apply { isAccessible = true }
            val list = getInstance.invoke(null) ?: return null
            // 优先取进行中的通话
            for (getter in listOf("getIncomingCall", "getActiveCall", "getCall")) {
                runCatching {
                    val m = callListCls.getDeclaredMethod(getter).apply { isAccessible = true }
                    val c = m.invoke(list)
                    if (c != null) return c
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 以「用户手动点击免提按钮」的完全相同方式开启扬声器。
     *
     * CallButtonPresenter 没有静态单例（由 UI 组件直接 new），
     * 因此通过 hook `onSpeakerClick` 捕获**真实实例**——一旦用户点过一次，
     * 实例就被缓存下来，后续自动免提直接复用它，行为与手动点击 100% 一致。
     * 用户从未点过时，退回 AudioModeProvider.setAudioMode(speakerMode)。
     */
    private fun clickSpeakerButtonLikeUser(): Boolean {
        val inst = cachedSpeakerPresenter
        if (inst != null) {
            try {
                val m = inst.javaClass.getDeclaredMethod("onSpeakerClick").apply { isAccessible = true }
                m.invoke(inst)
                log(Log.INFO, "免提：复用真实 CallButtonPresenter.onSpeakerClick() ✓")
                return true
            } catch (t: Throwable) {
                log(Log.WARN, "免提：复用 onSpeakerClick 失败: ${t.message}")
                cachedSpeakerPresenter = null
            }
        }
        return false
    }

    /** 缓存真实 CallButtonPresenter 实例（由观察 hook 捕获） */
    @Volatile private var cachedSpeakerPresenter: Any? = null

    private fun extractCallId(rawCall: Any): String? {
        // CallList.onCallAdded 参数是 android.telecom.Call —— 没有 getId
        // 路径：CallList.getCallByTelecommCall(telecomCall) -> incallui.Call.getId()
        return try {
            val cl = param.classLoader
            val callListCls = Class.forName("com.android.incallui.CallList", false, cl)
            val getInstance = callListCls.getDeclaredMethod("getInstance").apply { isAccessible = true }
            val getWrapper = callListCls.getDeclaredMethod("getCallByTelecommCall", android.telecom.Call::class.java).apply { isAccessible = true }
            val wrapper = getWrapper.invoke(getInstance.invoke(null), rawCall) ?: return null
            val getId = mCallGetId ?: Class.forName("com.android.incallui.Call", false, cl).getDeclaredMethod("getId").apply { isAccessible = true }.also { mCallGetId = it }
            getId.invoke(wrapper) as? String
        } catch (t: Throwable) {
            log(Log.WARN, "extractCallId 失败: ${t.message}")
            null
        }
    }

    /** AudioModeProvider.ROUTE_SPEAKER 运行时反射读取（值随版本可能变化） */
    private fun speakerRouteValue(): Int {
        cachedSpeakerRoute?.let { return it }
        return try {
            val cl = param.classLoader
            val amp = Class.forName("com.android.incallui.AudioModeProvider", false, cl)
            val f = amp.getDeclaredField("ROUTE_SPEAKER").apply { isAccessible = true }
            val v = f.getInt(null)
            cachedSpeakerRoute = v
            v
        } catch (t: Throwable) {
            // 兜底：android.telecom.CallAudioState.ROUTE_SPEAKER (bit 4)
            val fallback = 4
            cachedSpeakerRoute = fallback
            log(Log.WARN, "读 ROUTE_SPEAKER 失败(${t.message})，使用兜底值 $fallback")
            fallback
        }
    }
}
