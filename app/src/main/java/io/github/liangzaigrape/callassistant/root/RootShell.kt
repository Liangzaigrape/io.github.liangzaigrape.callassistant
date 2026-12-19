package io.github.liangzaigrape.callassistant.root

import android.util.Log
import java.io.DataOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Root shell 执行器。
 * 设备环境：ResuKISU v4.2.0 (KernelSU 分支，管理器包名 com.resukisu.resukisu)。
 * su 位于 /data/adb/ksu/bin/su（KernelSU 系标准路径），授权通过 ResuKISU 管理器弹窗。
 */
object RootShell {

    private const val TAG = "CallAssistant"
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ca-root").apply { isDaemon = true }
    }

    data class Result(
        val success: Boolean,
        val output: String,
        val error: String,
    )

    /** 是否已获得 root（缓存探测结果） */
    @Volatile private var rootChecked = false
    @Volatile private var hasRoot = false

    fun hasRoot(forceCheck: Boolean = false): Boolean {
        if (rootChecked && !forceCheck) return hasRoot
        val r = exec("id", timeoutSec = 5)
        val ok = r.success && r.output.contains("uid=0")
        hasRoot = ok
        rootChecked = true
        Log.d(TAG, "root check: $ok (${r.output.trim()})")
        return ok
    }

    /**
     * 以 root 执行命令。
     * su 后端按顺序尝试（ResuKISU/KernelSU 标准路径优先）：
     *   /data/adb/ksu/bin/su → su(PATH) → /data/adb/ap/bin/su → /data/adb/magisk/su
     */
    fun exec(command: String, timeoutSec: Long = 15): Result {
        val suPaths = listOf(
            "/data/adb/ksu/bin/su",   // ResuKISU (KernelSU 分支)
            "su",                      // 任意挂载到 PATH 的 su
            "/data/adb/ap/bin/su",    // APatch 兜底
            "/data/adb/magisk/su",    // Magisk 兜底
        )
        var lastError = ""
        for (su in suPaths) {
            try {
                val future = executor.submit<Result> { execWith(su, command, timeoutSec) }
                val result = future.get(timeoutSec + 5, TimeUnit.SECONDS)
                if (result.success) return result
                lastError = result.error
                // su 不存在 / 不可访问时尝试下一个路径
                if (result.error.contains("not found", ignoreCase = true) ||
                    result.error.contains("inaccessible", ignoreCase = true) ||
                    result.error.contains("denied", ignoreCase = true) ||
                    result.error.contains("No such file", ignoreCase = true)
                ) continue
                // su 存在但授权被拒 → 不再尝试其它路径
                return result
            } catch (e: TimeoutException) {
                lastError = "timeout: $su"
            } catch (e: Exception) {
                lastError = e.message ?: e.toString()
            }
        }
        return Result(false, "", lastError)
    }

    private fun execWith(suPath: String, command: String, timeoutSec: Long): Result {
        return try {
            val pb = ProcessBuilder(suPath)
            pb.redirectErrorStream(false)
            val process = pb.start()

            DataOutputStream(process.outputStream).use { os ->
                os.writeBytes(command)
                os.writeBytes("\n")
                os.writeBytes("exit\n")
                os.flush()
            }

            val out = StringBuilder()
            val err = StringBuilder()
            val t1 = Thread { process.inputStream.bufferedReader().forEachLine { out.appendLine(it) } }
            val t2 = Thread { process.errorStream.bufferedReader().forEachLine { err.appendLine(it) } }
            t1.start(); t2.start()

            val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return Result(false, out.toString(), "timeout after ${timeoutSec}s ($suPath)")
            }
            t1.join(2000); t2.join(2000)

            val ok = process.exitValue() == 0
            Result(ok, out.toString().trim(), err.toString().trim())
        } catch (t: Throwable) {
            Result(false, "", "${t.javaClass.simpleName}: ${t.message}")
        }
    }
}
