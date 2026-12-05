package com.zenithmobile.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenithmobile.app.ui.MainViewModel
import com.zenithmobile.app.ui.UiDialog

/**
 * 公共组件：全 App 共用的卡片、开关行、页面顶栏、对话框宿主。
 * 统一用 Material 3 Expressive 组件，风格自动对齐云析。
 */

/** 二级页面顶栏（子页从底部导航进入时用） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubPageScaffold(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
    content: @Composable (Modifier) -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            // ★ 不用 M3 的 TopAppBar：它的 containerColor 走 animateColorAsState，
            //   切主题时要渐变约 300ms，而页面背景是瞬时切换的 —— 两者不同步，
            //   中间就出现「上黑下白」两截色（就是切换瞬间闪一下白的来源）。
            //   这里用普通 Row 画顶栏，颜色跟着 colorScheme 立刻变，零过渡。
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .height(64.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                } else {
                    Spacer(Modifier.width(12.dp))
                }
                Text(
                    title,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                actions()
            }
        }
    ) { inner ->
        content(Modifier.padding(inner))
    }
}

/** 圆角卡片（云析 SectionCard 风格：surfaceContainerLow + 大圆角 + 16dp 内边距） */
@Composable
fun ZenithCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

/** 云析风格：圆形图标底（primaryContainer 圆底 + 20dp 图标） */
@Composable
fun CardIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier
) {
    androidx.compose.material3.Surface(
        modifier = modifier.size(40.dp),
        shape = androidx.compose.foundation.shape.CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer
    ) {
        androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

/** 云析风格：卡片标题行 = 圆形图标 + 标题 */
@Composable
fun SectionHeader(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    modifier: Modifier = Modifier
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        CardIcon(icon)
        Spacer(Modifier.width(14.dp))
        Text(
            title,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/** 云析风格：圆点 + 粗标题 + 灰色描述 */
@Composable
fun BulletRow(
    title: String,
    description: String,
    modifier: Modifier = Modifier
) {
    Row(modifier, verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .size(6.dp)
                .padding(top = 6.dp)
                .background(MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape)
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface)
            Text(description, fontSize = 12.sp, lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 卡片小标题（对齐原 CardTitle：13sp 大写风格、字距、灰色） */
@Composable
fun CardTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** 带开关的一行 */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.5f.sp, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) {
                Text(
                    subtitle, fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** 说明文字 */
@Composable
fun Dim(text: String, modifier: Modifier = Modifier, mono: Boolean = false) {
    Text(
        text,
        modifier = modifier,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/** 等宽文字 */
@Composable
fun Mono(text: String, modifier: Modifier = Modifier, size: Int = 11, bold: Boolean = false) {
    Text(
        text,
        modifier = modifier,
        fontSize = size.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        color = MaterialTheme.colorScheme.onSurface
    )
}

/** 输入框 */
@Composable
fun Field(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
    number: Boolean = false,
    password: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        modifier = modifier.fillMaxWidth(),
        singleLine = singleLine,
        minLines = minLines,
        textStyle = androidx.compose.ui.text.TextStyle(
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            fontSize = 13.sp
        ),
        visualTransformation = if (password)
            androidx.compose.ui.text.input.PasswordVisualTransformation()
        else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = if (number) androidx.compose.ui.text.input.KeyboardType.Number
            else androidx.compose.ui.text.input.KeyboardType.Text
        ),
        shape = MaterialTheme.shapes.medium
    )
}

/** 全局对话框宿主：单一 AlertDialog 处理 1~3 个按钮 */
@Composable
fun ZenithDialogHost(vm: MainViewModel) {
    val d = vm.dialog ?: return
    AlertDialog(
        onDismissRequest = { vm.dismissDialog() },
        title = { Text(d.title, fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                Text(d.body, fontSize = 13.sp, lineHeight = 19.sp)
                if (d.items != null) {
                    Spacer(Modifier.height(8.dp))
                    d.items.forEachIndexed { i, item ->
                        TextButton(
                            onClick = { d.onItem?.invoke(i); vm.dismissDialog() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(item, fontSize = 13.sp, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { d.positive.second?.invoke(); vm.dismissDialog() }) {
                Text(d.positive.first)
            }
        },
        dismissButton = {
            Row {
                d.neutral?.let { n ->
                    TextButton(onClick = { n.second?.invoke(); vm.dismissDialog() }) { Text(n.first) }
                }
                d.negative?.let { n ->
                    TextButton(onClick = { n.second?.invoke(); vm.dismissDialog() }) { Text(n.first) }
                }
            }
        }
    )
}

/** Toast 消费 */
@Composable
fun ZenithToastHost(vm: MainViewModel) {
    val msg = vm.toast ?: return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(msg) {
        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
        vm.consumeToast()
    }
}
