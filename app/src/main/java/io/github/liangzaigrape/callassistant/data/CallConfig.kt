package io.github.liangzaigrape.callassistant.data

import android.content.SharedPreferences
import io.github.liangzaigrape.callassistant.App
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.Properties

/**
 * 模块配置。
 *
 * 存储策略（两级）：
 * 1. **LSPosed Remote Preferences**（首选）：App 进程与 InCallUI 进程共享同一份存储，
 *    由框架托管，不需要 root 权限，也不需要额外的文件读写权限。
 * 2. **文件兜底**：`/data/local/tmp/autoanswer/config.properties`，
 *    需要 root 写权限；仅在 remote preferences 不可用时启用。
 *
 * ⚠️ 重要约束：**默认值绝不能被写回存储**。
 * App 冷启动时 LSPosed 服务是异步绑定的，若此时就把「默认配置」写进共享存储，
 * 会覆盖掉用户此前保存的真实设置（表现为：关掉开关、重开 App 后又变回默认开启）。
 * 因此 [save] 只在用户显式操作时调用；服务连接时走 [adoptStored] 读取真实值。
 */
data class CallConfig(
    val autoAnswer: Boolean = true,
    val autoSpeaker: Boolean = true,
    val autoAnswerDelayMs: Long = 3000L,
) {
    companion object {
        const val CONFIG_DIR = "/data/local/tmp/autoanswer"
        const val CONFIG_FILE = "$CONFIG_DIR/config.properties"

        private const val KEY_AUTO_ANSWER = "auto_answer"
        private const val KEY_AUTO_SPEAKER = "auto_speaker"
        private const val KEY_DELAY_MS = "auto_answer_delay_ms"

        /** LSPosed remote preferences 的命名空间 */
        private const val PREFS_NAME = "callassistant_config"

        private val _state = MutableStateFlow(load())
        val state: StateFlow<CallConfig> = _state

        /**
         * 是否已从持久化存储中读到过有效配置。
         *
         * App 冷启动时 LSPosed 服务是异步绑定的，类初始化阶段往往还读不到 remote
         * preferences，只能落到文件或默认值。此标记用于区分「读到的是真实用户配置」
         * 与「只是默认值」，避免 UI 把默认值当成用户设置展示 / 反写。
         */
        @Volatile var loadedFromStore: Boolean = false
            private set

        fun current(): CallConfig = _state.value

        // ---------- remote preferences ----------

        private fun remotePrefs(): SharedPreferences? =
            try {
                App.xposedService?.getRemotePreferences(PREFS_NAME)
            } catch (_: Throwable) {
                null
            }

        // ---------- App 侧写入 ----------

        /**
         * 保存配置（**仅在用户显式操作时调用**）。
         *
         * 用 `commit()` 而非 `apply()`：apply 是异步落盘，若 App 随即被系统回收，
         * 设置可能丢失（表现为「后台划掉再打开，配置又变回默认」）。
         *
         * @return true 表示写入成功
         */
        fun save(config: CallConfig): Boolean {
            // 先尝试 remote preferences（无需权限）
            val ok = try {
                val prefs = remotePrefs()
                if (prefs != null) {
                    prefs.edit()
                        .putBoolean(KEY_AUTO_ANSWER, config.autoAnswer)
                        .putBoolean(KEY_AUTO_SPEAKER, config.autoSpeaker)
                        .putLong(KEY_DELAY_MS, config.autoAnswerDelayMs)
                        .commit()
                } else false
            } catch (_: Throwable) {
                false
            }
            if (ok) {
                _state.value = config
                // 顺带写一份文件作为冗余备份（失败不影响主流程）
                runCatching { saveToFileInternal(config) }
                return true
            }
            // 兜底：写文件
            return saveToFile(config)
        }

        private fun saveToFile(config: CallConfig): Boolean {
            return try {
                saveToFileInternal(config)
                _state.value = config
                true
            } catch (_: Throwable) {
                false
            }
        }

        private fun saveToFileInternal(config: CallConfig) {
            val dir = File(CONFIG_DIR)
            if (!dir.exists()) dir.mkdirs()
            val props = Properties().apply {
                setProperty(KEY_AUTO_ANSWER, config.autoAnswer.toString())
                setProperty(KEY_AUTO_SPEAKER, config.autoSpeaker.toString())
                setProperty(KEY_DELAY_MS, config.autoAnswerDelayMs.toString())
            }
            File(CONFIG_FILE).outputStream().use { props.store(it, "CallAssistant config") }
        }

        /**
         * 服务连接后采用存储中的真实值。
         *
         * 关键：**绝不在这里写入默认值**。若存储里还没有任何有效配置，
         * 只更新内存状态（保持默认值供 UI 展示），但不落盘 ——
         * 等用户第一次显式保存时再写入。
         *
         * @return 实际采用的配置
         */
        fun adoptStored(): CallConfig {
            val stored = readRemote() ?: readFile()
            if (stored != null) {
                _state.value = stored
                loadedFromStore = true
            }
            return _state.value
        }

        // ---------- Hook 侧读取 ----------

        /**
         * 重新读取配置。
         * Hook 进程（InCallUI）里 App.xposedService 为 null（模块 App 不被自己 hook），
         * 因此这里优先读文件；若 remote preferences 可读则以 remote preferences 为准。
         */
        fun refresh(): CallConfig {
            val fromPrefs = readRemote()
            if (fromPrefs != null) {
                _state.value = fromPrefs
                loadedFromStore = true
                return fromPrefs
            }
            val fromFile = readFile()
            if (fromFile != null) {
                _state.value = fromFile
                loadedFromStore = true
                return fromFile
            }
            return _state.value
        }

        private fun readRemote(): CallConfig? = try {
            val prefs = remotePrefs() ?: return null
            if (!prefs.contains(KEY_AUTO_ANSWER)) return null
            CallConfig(
                autoAnswer = prefs.getBoolean(KEY_AUTO_ANSWER, true),
                autoSpeaker = prefs.getBoolean(KEY_AUTO_SPEAKER, true),
                autoAnswerDelayMs = prefs.getLong(KEY_DELAY_MS, 3000L),
            )
        } catch (_: Throwable) {
            null
        }

        private fun readFile(): CallConfig? = try {
            val f = File(CONFIG_FILE)
            if (!f.exists()) return null
            val props = Properties()
            f.inputStream().use { props.load(it) }
            CallConfig(
                autoAnswer = props.getProperty(KEY_AUTO_ANSWER)?.toBooleanStrictOrNull() ?: return null,
                autoSpeaker = props.getProperty(KEY_AUTO_SPEAKER)?.toBooleanStrictOrNull() ?: return null,
                autoAnswerDelayMs = props.getProperty(KEY_DELAY_MS)?.toLongOrNull() ?: return null,
            )
        } catch (_: Throwable) {
            null
        }

        private fun load(): CallConfig {
            readRemote()?.let { return it }
            readFile()?.let { return it }
            return CallConfig()
        }

        init {
            // 类初始化时若已读到有效配置，标记为「来自存储」
            loadedFromStore = try {
                remotePrefs()?.contains(KEY_AUTO_ANSWER) == true || File(CONFIG_FILE).exists()
            } catch (_: Throwable) {
                false
            }
        }
    }
}
