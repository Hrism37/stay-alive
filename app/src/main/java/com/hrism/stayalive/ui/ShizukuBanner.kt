package com.hrism.stayalive.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hrism.stayalive.shell.GatewayState

@Composable
fun ShizukuBanner(
    state: GatewayState,
    onRecheck: () -> Unit,
    onAuthorize: () -> Unit,
    onOpenShizuku: () -> Unit,
) {
    when (state) {
        is GatewayState.Ready -> Unit
        GatewayState.NotInstalled -> ShizukuBannerCard(
            title = "尚未安装 Shizuku",
            message = "没有 Shizuku 时，应用无法读取进程、开启系统级保活或自动拉起应用。",
            primaryLabel = "下载 Shizuku",
            onPrimary = onOpenShizuku,
            onRecheck = onRecheck,
        )
        GatewayState.NotRunning -> ShizukuBannerCard(
            title = "Shizuku 服务未运行",
            message = "请先打开 Shizuku 并启动服务，然后回到这里。正在运行的应用状态会暂时显示为灰白。",
            primaryLabel = "打开 Shizuku",
            onPrimary = onOpenShizuku,
            onRecheck = onRecheck,
        )
        GatewayState.PermissionDenied -> ShizukuBannerCard(
            title = "需要 Shizuku 授权",
            message = "授权后即可读取应用进程并开启常驻。授权完成会自动刷新，不需要重启应用。",
            primaryLabel = "授权",
            onPrimary = onAuthorize,
            onRecheck = onRecheck,
        )
    }
}

@Composable
private fun ShizukuBannerCard(
    title: String,
    message: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    onRecheck: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = message,
                modifier = Modifier.padding(start = 26.dp, end = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onRecheck) {
                    Text("重新检测")
                }
                FilledTonalButton(onClick = onPrimary) {
                    Text(primaryLabel)
                }
            }
        }
    }
}
