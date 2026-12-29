package com.github.tvbox.osc.mobile.data.pan

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

/**
 * 网盘登录状态检查：用已存凭证请求各家账号信息接口，
 * 判断登录是否还有效。只做只读请求，不改凭证。
 */
object PanHealthCheck {

    enum class State { VALID, INVALID, UNKNOWN }

    private fun probe(url: String, cookie: String, okMarkers: List<String>): State {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("Cookie", cookie)
        connection.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36",
        )
        val code = runCatching { connection.responseCode }.getOrElse { return State.UNKNOWN }
        if (code in 300..399 || code == 401 || code == 403) return State.INVALID
        val text = runCatching {
            connection.inputStream.bufferedReader().use { it.readText() }
        }.getOrElse { return State.UNKNOWN }
        return if (okMarkers.any { text.contains(it) }) State.VALID else State.INVALID
    }

    /** 阻塞调用，放 IO 线程；不支持检查的网盘返回 UNKNOWN */
    fun check(context: Context, drive: PanDrive): State {
        val credential = PanAccountCenter.credential(context, drive) ?: return State.UNKNOWN
        return runCatching {
            when (drive) {
                PanDrive.QUARK -> probe(
                    "https://pan.quark.cn/account/info?fr=pc&platform=pc",
                    credential,
                    listOf("\"nickname\"", "\"member_type\""),
                )
                PanDrive.UC -> probe(
                    "https://pc-api.uc.cn/1/clouddrive/account/info?pr=UCBrowser&fr=pc&uc_param_str=",
                    credential,
                    listOf("\"nickname\"", "\"member_type\""),
                )
                PanDrive.BAIDU -> probe(
                    "https://pan.baidu.com/rest/2.0/membership/user?method=query",
                    credential,
                    listOf("\"level_info\"", "\"current_value\""),
                )
                PanDrive.PAN115 -> probe(
                    "https://webapi.115.com/files?aid=1&cid=0&offset=0&limit=1",
                    credential,
                    listOf("\"state\":true", "\"state\": true"),
                )
                else -> State.UNKNOWN
            }
        }.getOrElse { State.UNKNOWN }
    }

    val checkable: List<PanDrive> =
        listOf(PanDrive.QUARK, PanDrive.UC, PanDrive.BAIDU, PanDrive.PAN115)
}
