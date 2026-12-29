package com.github.tvbox.osc.mobile.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.github.tvbox.osc.mobile.data.pan.PanAccountCenter
import com.github.tvbox.osc.mobile.data.pan.PanCredentialLogic
import com.github.tvbox.osc.mobile.data.pan.Pan123Login
import com.github.tvbox.osc.mobile.data.pan.PanDrive
import com.github.tvbox.osc.mobile.data.pan.PanHealthCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 网盘账号中心：登录一次，源通过 ENV 读取（见 docs/source-protocol/网盘账号ENV协议.md）。
 * 粘贴或网页登录；授权按订阅管理，可撤销。
 */
@Composable
fun PanAccountSettingScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    // 读 version 让保存/撤销后界面刷新
    @Suppress("UNUSED_EXPRESSION") PanAccountCenter.version
    var editing by remember { mutableStateOf<PanDrive?>(null) }
    var webLogin by remember { mutableStateOf<PanDrive?>(null) }
    var tvLogin by remember { mutableStateOf<PanDrive?>(null) }
    var draft by remember { mutableStateOf("") }
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var health by remember {
        mutableStateOf<Map<PanDrive, PanHealthCheck.State>>(emptyMap())
    }
    var checking by remember { mutableStateOf(false) }

    webLogin?.let { drive ->
        PanWebLoginScreen(drive = drive, onBack = { webLogin = null })
        return
    }

    tvLogin?.let { drive ->
        PanTvLoginScreen(drive = drive, onBack = { tvLogin = null })
        return
    }

    SettingsPage(
        title = "网盘账号",
        onBack = onBack,
        intro = "在这里登录一次网盘，添加的源接口就能直接使用这些登录信息，不用每个源再单独填 cookie。源第一次读取时会弹窗征求你的同意，按订阅授权、可随时撤销。凭证加密保存在本机，不随备份同步。",
    ) {
        SettingsGroup("网盘登录") {
            PanDrive.entries.filter { it != PanDrive.QUARK_TV && it != PanDrive.UC_TV }.forEach { drive ->
                val connected = PanAccountCenter.hasCredential(context, drive)
                SettingsRow(
                    title = drive.label,
                    subtitle = when {
                        !connected -> "未登录"
                        health[drive] == PanHealthCheck.State.VALID -> "已连接 · 登录有效"
                        health[drive] == PanHealthCheck.State.INVALID -> "已连接 · 登录可能已失效，请重新登录"
                        else -> "已连接"
                    },
                    value = if (connected) "更换" else "登录",
                    onClick = {
                        editing = drive
                        draft = ""
                    },
                )
            }
        }

        SettingsGroup("登录状态") {
            SettingsRow(
                title = if (checking) "正在检查…" else "检查登录状态",
                subtitle = "夸克 / UC / 百度 / 115 登录是否还有效",
                value = "检查",
                enabled = !checking,
                onClick = {
                    checking = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            PanHealthCheck.checkable
                                .filter { PanAccountCenter.hasCredential(context, it) }
                                .associateWith { PanHealthCheck.check(context, it) }
                        }
                        health = result
                        checking = false
                        val invalid = result.filterValues {
                            it == PanHealthCheck.State.INVALID
                        }.keys
                        Toast.makeText(
                            context,
                            if (invalid.isEmpty()) {
                                "检查完成，登录状态正常"
                            } else {
                                "${invalid.joinToString("、") { it.label }}登录可能已失效"
                            },
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                },
            )
        }

        val authorizations = PanAccountCenter.authorizations(context)
            .filterValues { it.isNotEmpty() }
        SettingsGroup(
            "已授权的订阅",
            footer = "撤销后，该订阅的源下次读取对应网盘时将拿到空值，并会重新弹窗询问。",
        ) {
            if (authorizations.isEmpty()) {
                SettingsRow(title = "暂无授权", subtitle = "源第一次读取网盘登录时会在这里出现", enabled = false)
            } else {
                authorizations.forEach { (subscription, keys) ->
                    keys.sorted().forEach { envKey ->
                        val drive = PanDrive.byEnvKey(envKey)
                        SettingsRow(
                            title = drive?.label ?: envKey,
                            subtitle = PanAccountCenter.displaySubscription(subscription),
                            value = "撤销",
                            onClick = {
                                if (drive != null) {
                                    PanAccountCenter.revokeAuthorization(context, subscription, drive)
                                    Toast.makeText(context, "已撤销授权", Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                    }
                }
            }
        }

        SettingsGroup(
            "原画播放",
            footer = "夸克和 UC 的免费账号通过网页登录只能播放大视频的压缩版：清晰度更低，没有 HDR、其他音轨和字幕。再以网盘 TV 版登录，网盘文件就会播放原画文件。TV 版登录会经过 TV 应用合作方的服务。",
        ) {
            listOf(PanDrive.QUARK_TV, PanDrive.UC_TV).forEach { drive ->
                val connected = PanAccountCenter.hasCredential(context, drive)
                SettingsRow(
                    title = drive.label,
                    subtitle = if (connected) "已登录" else "未登录",
                    value = if (connected) "更换" else "扫码登录",
                    onClick = { tvLogin = drive },
                )
            }
        }
    }

    editing?.let { drive ->
        val connected = PanAccountCenter.hasCredential(context, drive)
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("${drive.label}登录") },
            text = {
                if (drive == PanDrive.PAN123) {
                    Column {
                        OutlinedTextField(
                            value = account,
                            onValueChange = { account = it },
                            label = { Text("123 账号（手机号/邮箱）") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("123 密码") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            visualTransformation =
                                androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        )
                        Text("或在下方直接粘贴 token")
                    }
                }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text(drive.hint) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
                    minLines = 3,
                )
            },
            confirmButton = {
                if (drive == PanDrive.PAN123) {
                    TextButton(
                        enabled = account.isNotBlank() && password.isNotBlank(),
                        onClick = {
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    runCatching { Pan123Login.login(account, password) }
                                }
                                result.onSuccess { token ->
                                    PanAccountCenter.saveCredential(context, drive, token)
                                    editing = null
                                    password = ""
                                    Toast.makeText(context, "123 云盘已连接", Toast.LENGTH_SHORT).show()
                                }.onFailure {
                                    Toast.makeText(
                                        context,
                                        it.message ?: "123 登录失败",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                    ) { Text("账号登录") }
                }
                if (drive.webLogin != null) {
                    TextButton(onClick = {
                        editing = null
                        webLogin = drive
                    }) { Text("网页登录") }
                }
                TextButton(
                    enabled = draft.isNotBlank(),
                    onClick = {
                        if (!PanCredentialLogic.looksValid(drive, draft)) {
                            Toast.makeText(
                                context,
                                "内容不像${drive.label}的登录信息，请检查后重试",
                                Toast.LENGTH_SHORT,
                            ).show()
                            return@TextButton
                        }
                        PanAccountCenter.saveCredential(context, drive, draft)
                        editing = null
                        Toast.makeText(context, "${drive.label}已连接", Toast.LENGTH_SHORT).show()
                    },
                ) { Text("保存") }
            },
            dismissButton = {
                if (connected) {
                    TextButton(onClick = {
                        PanAccountCenter.removeCredential(context, drive)
                        editing = null
                        Toast.makeText(context, "${drive.label}已退出登录", Toast.LENGTH_SHORT).show()
                    }) { Text("退出登录") }
                } else {
                    TextButton(onClick = { editing = null }) { Text("取消") }
                }
            },
        )
    }
}
