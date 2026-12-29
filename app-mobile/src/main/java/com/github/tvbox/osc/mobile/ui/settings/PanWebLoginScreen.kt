package com.github.tvbox.osc.mobile.ui.settings

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.github.tvbox.osc.mobile.data.pan.PanAccountCenter
import com.github.tvbox.osc.mobile.data.pan.PanCredentialLogic
import com.github.tvbox.osc.mobile.data.pan.PanDrive

/** 各网盘官方网页登录入口与 cookie 域名 */
val PanDrive.webLogin: Pair<String, List<String>>?
    get() = when (this) {
        PanDrive.QUARK -> "https://pan.quark.cn" to
            listOf("https://pan.quark.cn", "https://uop.quark.cn", "https://drive.quark.cn")
        PanDrive.UC -> "https://drive.uc.cn" to
            listOf("https://drive.uc.cn", "https://uop.uc.cn", "https://pc-api.uc.cn")
        PanDrive.BAIDU -> "https://pan.baidu.com" to
            listOf("https://pan.baidu.com", "https://passport.baidu.com")
        PanDrive.PAN115 -> "https://115.com" to
            listOf("https://115.com", "https://passportapi.115.com")
        PanDrive.TIANYI -> "https://cloud.189.cn" to
            listOf("https://cloud.189.cn", "https://open.e.189.cn")
        PanDrive.XUNLEI -> "https://pan.xunlei.com" to
            listOf("https://pan.xunlei.com", "https://xluser-ssl.xunlei.com")
        // 阿里需要 refresh_token、123 需要 token、移动需要 Authorization，
        // 网页 cookie 不能替代，不提供网页登录
        else -> null
    }

/**
 * 网页登录：在内置 WebView 打开网盘官方页面，用户登录后点「完成登录」，
 * 从 CookieManager 收集 cookie 并校验身份字段后存入账号中心。
 * 扫码登录在官方页面内完成（页面自带二维码时）。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PanWebLoginScreen(drive: PanDrive, onBack: () -> Unit) {
    val context = LocalContext.current
    val login = drive.webLogin
    Column(Modifier.fillMaxSize()) {
        SettingsTopBar(title = "${drive.label}登录", onBack = onBack)
        if (login == null) {
            Text(
                "该网盘暂不支持网页登录，请返回粘贴登录信息。",
                modifier = Modifier.padding(20.dp),
            )
            return@Column
        }
        val (startUrl, cookieUrls) = login
        val webView = remember {
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                // 桌面 UA 避免被跳到 App 下载页，登录 cookie 与网页版一致
                settings.userAgentString =
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = WebViewClient()
                loadUrl(startUrl)
            }
        }
        DisposableEffect(webView) {
            onDispose {
                webView.stopLoading()
                webView.destroy()
            }
        }
        AndroidView(factory = { webView }, modifier = Modifier.weight(1f).fillMaxWidth())
        Button(
            onClick = {
                val manager = CookieManager.getInstance()
                val merged = LinkedHashMap<String, String>()
                for (url in cookieUrls) {
                    val raw = manager.getCookie(url).orEmpty()
                    for (part in raw.split(';')) {
                        val trimmed = part.trim()
                        val eq = trimmed.indexOf('=')
                        if (eq > 0) merged[trimmed.substring(0, eq)] = trimmed.substring(eq + 1)
                    }
                }
                val cookie = merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
                // 网页 cookie 里要有登录身份字段才算登录成功，防匿名 cookie 误存
                val identityOk = when (drive) {
                    PanDrive.TIANYI -> merged.keys.any {
                        it.equals("COOKIE", true) || it.contains("login", true)
                    }
                    PanDrive.XUNLEI -> merged.keys.any {
                        it.equals("sessionid", true) || it.equals("userid", true)
                    }
                    else -> true
                }
                if (identityOk && PanCredentialLogic.looksValid(drive, cookie)) {
                    PanAccountCenter.saveCredential(context, drive, cookie)
                    Toast.makeText(context, "${drive.label}已连接", Toast.LENGTH_SHORT).show()
                    onBack()
                } else {
                    Toast.makeText(
                        context,
                        "还没检测到登录状态，请先在页面里完成登录",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        ) {
            Text("完成登录")
        }
    }
}
