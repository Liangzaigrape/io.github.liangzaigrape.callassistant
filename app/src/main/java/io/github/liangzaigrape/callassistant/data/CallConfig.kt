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
         * 保存配置。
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
                        .apply()
                    true
                } else false
            } catch (_: Throwable) {
                false
            }
            if (ok) {
                _state.value = config
                return true
            }
            // 兜底：写文件
            return saveToFile(config)
        }

        private fun saveToFile(config: CallConfig): Boolean {
            return try {
                val dir = File(CONFIG_DIR)
                if (!dir.exists()) dir.mkdirs()
                val props = Properties().apply {
                    setProperty(KEY_AUTO_ANSWER, config.autoAnswer.toString())
                    setProperty(KEY_AUTO_SPEAKER, config.autoSpeaker.toString())
                    setProperty(KEY_DELAY_MS, config.autoAnswerDelayMs.toString())
                }
                File(CONFIG_FILE).outputStream().use { props.store(it, "CallAssistant config") }
                _state.value = config
                true
            } catch (_: Throwable) {
                false
            }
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
                return fromPrefs
            }
            val fromFile = readFile()
            if (fromFile != null) {
                _state.value = fromFile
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
    }
}
