package com.github.tvbox.osc.mobile.data.pan

import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/** 123 云盘账号密码登录：换 JWT token 存入账号中心（pan123_token） */
object Pan123Login {

    /** 阻塞调用，放 IO 线程；成功返回 token，失败抛异常带服务端消息 */
    fun login(passport: String, password: String): String {
        val body = JSONObject()
            .put("passport", passport.trim())
            .put("password", password)
            .put("remember", true)
        val connection = URL("https://login.123pan.com/api/user/sign_in")
            .openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("App-Version", "43")
        connection.setRequestProperty(
            "Referer",
            "https://login.123pan.com/centerlogin?redirect_url=https%3A%2F%2Fwww.123684.com&source_page=website",
        )
        connection.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36",
        )
        connection.outputStream.use { it.write(body.toString().toByteArray()) }
        val stream = if (connection.responseCode < 400) {
            connection.inputStream
        } else {
            connection.errorStream
        }
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        val json = runCatching { JSONObject(text) }.getOrNull()
            ?: error("123 登录服务返回异常（HTTP ${connection.responseCode}）")
        val token = json.optJSONObject("data")?.optString("token").orEmpty()
        if (json.optInt("code", -1) != 200 || token.isEmpty()) {
            error(json.optString("message", "123 登录失败"))
        }
        return token
    }
}
