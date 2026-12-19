package io.github.liangzaigrape.callassistant.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.liangzaigrape.callassistant.App
import io.github.liangzaigrape.callassistant.BuildConfig
import io.github.liangzaigrape.callassistant.data.CallConfig
import io.github.liangzaigrape.callassistant.root.RootShell
import io.github.liangzaigrape.callassistant.scope.ScopeRestarter
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
fun HomeScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 配置状态（初始从文件读）
    var cfg by remember { mutableStateOf(CallConfig.current()) }
    // 环境状态
    var rootOk by remember { mutableStateOf<Boolean?>(null) }
    var xposedActive by remember { mutableStateOf(App.xposedService != null) }
    var restarting by remember { mutableStateOf(false) }
    var restartMsg by remember { mutableStateOf<String?>(null) }
    var hookTargets by remember { mutableStateOf("") }
    // 接听延迟输入对话框
    var showDelayDialog by remember { mutableStateOf(false) }
    var delayInput by remember { mutableStateOf(cfg.autoAnswerDelayMs.toString()) }

    // 首次进入探测 root 与模块激活状态
    androidx.compose.runtime.LaunchedEffect(Unit) {
        rootOk = withContext(Dispatchers.IO) { RootShell.hasRoot() }
        xposedActive = App.xposedService != null
        // 尝试读取持久化配置（remote preferences 若已连上则能取到真实值）
        cfg = withContext(Dispatchers.IO) { CallConfig.refresh() }
    }

    // LSPosed 服务连接/断开时刷新状态与配置
    val serviceConnected by App.serviceConnected.collectAsState()
    androidx.compose.runtime.LaunchedEffect(serviceConnected) {
        xposedActive = serviceConnected
        if (serviceConnected) {
            // 服务连上 → 从共享存储采纳真实配置（绝不写入默认值）
            cfg = withContext(Dispatchers.IO) { CallConfig.adoptStored() }
            delayInput = cfg.autoAnswerDelayMs.toString()
            hookTargets = withContext(Dispatchers.IO) {
                runCatching {
                    App.xposedService?.runningTargets
                        ?.filter { it.processName.contains("incallui", ignoreCase = true) }
                        ?.joinToString("\n") { "${it.processName} (pid=${it.pid}, ${it.state})" }
                        ?: ""
                }.getOrElse { "" }
            }
        }
    }

    val scrollBehavior = MiuixScrollBehavior()

    fun saveConfig(newCfg: CallConfig) {
        cfg = newCfg
        scope.launch(Dispatchers.IO) {
            val ok = CallConfig.save(newCfg)
            withContext(Dispatchers.Main) {
                if (!ok) Toast.makeText(
                    context,
                    "配置保存失败：LSPosed 服务未连接且无 root 写权限。请确认模块已启用，或授予 root 权限。",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = "接听助手",
                subtitle = "v${BuildConfig.VERSION_NAME} · LSP API 102",
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + 24.dp,
                start = 12.dp,
                end = 12.dp,
            ),
        ) {
            item {
                SmallTitle("功能", modifier = Modifier.padding(horizontal = 4.dp))
                Card {
                    SwitchPreference(
                        title = "自动接听来电",
                        summary = "来电响铃后按设定延迟自动接听",
                        checked = cfg.autoAnswer,
                        onCheckedChange = { saveConfig(cfg.copy(autoAnswer = it)) },
                    )
                    SwitchPreference(
                        title = "接听时自动免提",
                        summary = "接通后自动切换到扬声器（免提）",
                        checked = cfg.autoSpeaker,
                        onCheckedChange = { saveConfig(cfg.copy(autoSpeaker = it)) },
                    )
                    ArrowPreference(
                        title = "接听延迟",
                        summary = "当前：${cfg.autoAnswerDelayMs} 毫秒（点击自定义）",
                        onClick = { showDelayDialog = !showDelayDialog },
                    )
                    if (showDelayDialog) {
                        DelayInputEditor(
                            initial = cfg.autoAnswerDelayMs,
                            onCancel = { showDelayDialog = false },
                            onConfirm = { ms ->
                                saveConfig(cfg.copy(autoAnswerDelayMs = ms))
                                showDelayDialog = false
                            },
                        )
                    }
                }
            }

            item {
                SmallTitle("状态", modifier = Modifier.padding(horizontal = 4.dp))
                Card {
                    SwitchPreference(
                        title = "Root 权限 (ResuKISU)",
                        summary = when (rootOk) {
                            null -> "检测中…"
                            true -> "已授权"
                            false -> "未授权——请在 ResuKISU 管理器中允许"
                        },
                        checked = rootOk == true,
                        onCheckedChange = {
                            scope.launch(Dispatchers.IO) {
                                rootOk = RootShell.hasRoot(forceCheck = true)
                            }
                        },
                        enabled = true,
                    )
                    SwitchPreference(
                        title = "LSPosed 模块",
                        summary = if (xposedActive) "已激活（服务已连接）" else "未激活——请在 LSPosed 中启用并勾选 InCallUI 作用域",
                        checked = xposedActive,
                        onCheckedChange = { xposedActive = App.xposedService != null },
                    )
                    ArrowPreference(
                        title = "模块运行状态",
                        summary = hookTargets.ifEmpty { "尚未检测到注入进程（来电后自动加载）" },
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                val targets = runCatching {
                                    App.xposedService?.runningTargets
                                        ?.map { "${it.processName} (pid=${it.pid}, ${it.state})" }
                                        ?.filter { it.contains("incallui", ignoreCase = true) || it.contains("phone", ignoreCase = true) }
                                        ?.joinToString("\n")
                                        ?: ""
                                }.getOrElse { "读取失败: ${it.message}" }
                                withContext(Dispatchers.Main) {
                                    hookTargets = targets
                                    Toast.makeText(context, targets.ifEmpty { "未检测到 InCallUI 注入进程" }, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                    )
                }
            }

            item {
                SmallTitle("生效", modifier = Modifier.padding(horizontal = 4.dp))
                Card {
                    ArrowPreference(
                        title = "重启电话界面使修改生效",
                        summary = "立即结束 InCallUI 进程并自动重启（来电时无需重启手机）",
                        onClick = {
                            if (restarting) return@ArrowPreference
                            restarting = true
                            restartMsg = null
                            scope.launch(Dispatchers.IO) {
                                val report = runCatching { ScopeRestarter.restartInCallUi() }
                                    .getOrElse { ScopeRestarter.Report(false, false, it.message ?: "异常", 0) }
                                withContext(Dispatchers.Main) {
                                    restarting = false
                                    restartMsg = report.output
                                    Toast.makeText(
                                        context,
                                        if (report.stopped && report.restarted) "InCallUI 已重启，修改生效"
                                        else if (report.stopped) "已停止 InCallUI，系统将自动拉起"
                                        else "失败：${report.output}",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        },
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(12.dp))
                SmallTitle("关于", modifier = Modifier.padding(horizontal = 4.dp))
                Card {
                    ArrowPreference(
                        title = "模块信息",
                        summary = "作用域：com.android.incallui · DexKit 动态适配 · miuix 0.9.5",
                        onClick = {
                            openRepoPage(context)
                        },
                    )
                    ArrowPreference(
                        title = "重置配置为默认值",
                        summary = "若开关状态或延迟数值异常，可重置后再重新设置",
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                val ok = CallConfig.save(CallConfig())
                                withContext(Dispatchers.Main) {
                                    if (ok) {
                                        cfg = CallConfig()
                                        delayInput = CallConfig().autoAnswerDelayMs.toString()
                                        showDelayDialog = false
                                        Toast.makeText(context, "配置已重置为默认值", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "重置失败：无法写入配置存储", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        },
                    )
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

/** 仓库地址 */
private const val REPO_URL = "https://github.com/Liangzaigrape/io.github.liangzaigrape.callassistant"

/**
 * 「模块信息」点击后跳转到系统外部浏览器打开项目仓库页面。
 *
 * 优先使用系统注册的**默认浏览器**（RoleHolder），其次挑选 label/package 形似浏览器的应用，
 * 最后退回系统的通用 VIEW 处理。整条链路都不会跳回本应用自身。
 */
private fun openRepoPage(context: android.content.Context) {
    val uri = android.net.Uri.parse(REPO_URL)
    val viewIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri).apply {
        addCategory(android.content.Intent.CATEGORY_BROWSABLE)
        addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    val pm = context.packageManager

    // 1) 系统默认浏览器（RoleHolder）—— 最准确
    val defaultBrowser = runCatching {
        pm.queryIntentActivities(
            android.content.Intent(android.content.Intent.ACTION_VIEW, uri).apply {
                addCategory(android.content.Intent.CATEGORY_BROWSABLE)
            },
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
        ).firstOrNull()
    }.getOrNull()

    // 2) 兜底：挑选一个真正的浏览器（label 或 package 含 browser / 浏览器 / chrome）
    val browserLike = runCatching {
        pm.queryIntentActivities(viewIntent, 0)
            .filter { it.activityInfo.packageName != context.packageName }
            .filter { info ->
                val label = runCatching { info.loadLabel(pm).toString().lowercase() }.getOrDefault("")
                val pkg = info.activityInfo.packageName.lowercase()
                label.contains("browser") || label.contains("浏览器") ||
                        pkg.contains("browser") || pkg.contains("chrome")
            }
    }.getOrNull().orEmpty()

    val target = defaultBrowser ?: browserLike.firstOrNull()
    if (target != null) {
        viewIntent.setClassName(target.activityInfo.packageName, target.activityInfo.name)
    }

    try {
        context.startActivity(viewIntent)
    } catch (_: android.content.ActivityNotFoundException) {
        // 实在找不到浏览器：退回系统默认处理方式
        try {
            context.startActivity(
                android.content.Intent(android.content.Intent.ACTION_VIEW, uri).apply {
                    addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(context, "未找到可用的浏览器，请手动访问：$REPO_URL", Toast.LENGTH_LONG).show()
        }
    }
}
