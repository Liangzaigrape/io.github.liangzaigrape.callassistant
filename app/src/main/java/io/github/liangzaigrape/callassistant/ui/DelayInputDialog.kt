package io.github.liangzaigrape.callassistant.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 接听延迟（毫秒）内联编辑器。
 *
 * 直接在卡片内编辑，避免弹窗嵌套带来的渲染问题。
 */
@Suppress("DEPRECATION")
@Composable
fun DelayInputEditor(
    initial: Long,
    onCancel: () -> Unit,
    onConfirm: (Long) -> Unit,
) {
    var text by remember { mutableStateOf(initial.toString()) }
    val parsed = text.trim().toLongOrNull()
    val valid = parsed != null && parsed in 0L..600_000L

    Column(modifier = Modifier.fillMaxWidth()) {
        TextField(
            value = text,
            onValueChange = { newText ->
                // 只保留数字，最多 6 位
                text = newText.filter { ch -> ch.isDigit() }.take(6)
            },
            modifier = Modifier.fillMaxWidth(),
            label = "接听延迟（毫秒）",
            useLabelAsPlaceholder = true,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (valid) "将在 ${parsed} 毫秒后自动接听" else "请输入 0 ~ 600000 之间的毫秒数",
            color = if (valid) {
                MiuixTheme.colorScheme.onSurface
            } else {
                MiuixTheme.colorScheme.error
            },
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            enabled = valid,
            onClick = { parsed?.let(onConfirm) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("保存")
        }
        Spacer(modifier = Modifier.height(6.dp))
        Button(
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("取消")
        }
    }
}
