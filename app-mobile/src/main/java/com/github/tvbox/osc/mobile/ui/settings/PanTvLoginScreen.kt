package com.github.tvbox.osc.mobile.ui.settings

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.github.tvbox.osc.mobile.data.pan.PanAccountCenter
import com.github.tvbox.osc.mobile.data.pan.PanDrive
import com.github.tvbox.osc.mobile.data.pan.PanTvLogin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * TV 版扫码登录：显示二维码，用户用夸克/UC 手机 App 扫码确认，
 * 成功后 OAuth token 存入账号中心，源通过 ENV 的 *_tv_token 读取。
 */
@Composable
fun PanTvLoginScreen(drive: PanDrive, onBack: () -> Unit) {
    val context = LocalContext.current
    var status by remember { mutableStateOf("正在获取二维码…") }
    var qrBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(drive, attempt) {
        val conf = PanTvLogin.confFor(drive)
        if (conf == null) {
            status = "该网盘不支持 TV 扫码登录"
            return@LaunchedEffect
        }
        status = "正在获取二维码…"
        qrBitmap = null
        val session = withContext(Dispatchers.IO) {
            runCatching { PanTvLogin.start(conf) }
        }.getOrElse {
            status = "获取二维码失败：${it.message ?: "网络错误"}"
            return@LaunchedEffect
        }
        qrBitmap = BitmapFactory.decodeByteArray(session.qrPng, 0, session.qrPng.size)
        status = "请用${drive.label.substringBefore(" ")}手机 App 扫码确认"
        // 轮询扫码状态，最多约 3 分钟
        repeat(90) {
            delay(2_000)
            when (val result = withContext(Dispatchers.IO) { PanTvLogin.poll(session) }) {
                is PanTvLogin.PollResult.Waiting -> Unit
                is PanTvLogin.PollResult.Done -> {
                    PanAccountCenter.saveCredential(context, drive, result.tokenJson)
                    Toast.makeText(context, "${drive.label}已登录", Toast.LENGTH_SHORT).show()
                    onBack()
                    return@LaunchedEffect
                }
                is PanTvLogin.PollResult.Failed -> {
                    status = result.message
                    return@LaunchedEffect
                }
            }
        }
        status = "二维码已过期，请刷新重试"
    }

    Column(Modifier.fillMaxSize()) {
        SettingsTopBar(title = drive.label, onBack = onBack)
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val bitmap = qrBitmap
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "登录二维码",
                    modifier = Modifier.size(240.dp),
                )
            } else {
                CircularProgressIndicator()
            }
            Text(status, modifier = Modifier.padding(top = 20.dp))
            Button(
                onClick = { attempt++ },
                modifier = Modifier.padding(top = 16.dp),
            ) {
                Text("刷新二维码")
            }
            Text(
                "TV 版登录会经过 TV 应用合作方的服务换取 token，登录信息只保存在本机。",
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}
