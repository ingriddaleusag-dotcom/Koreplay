package com.github.tvbox.osc.mobile.data.pan

import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import org.json.JSONObject

/**
 * 夸克/UC TV 版扫码登录（原画）：向网盘开放平台申请二维码，用户用
 * 手机 App 扫码确认后，授权码经 TV 应用合作方服务换成 OAuth token。
 * clientID/signKey 为网盘服务端固定协议参数（与 AList 等开源驱动一致）。
 * 登录信息只存本机账号中心，合作方服务只参与换 token 一步。
 */
object PanTvLogin {

    data class Conf(
        val drive: PanDrive,
        val api: String,
        val clientId: String,
        val signKey: String,
        val appVer: String,
        val channel: String,
        val codeApi: String,
    )

    val QUARK = Conf(
        drive = PanDrive.QUARK_TV,
        api = "https://open-api-drive.quark.cn",
        clientId = "d3194e61504e493eb6222857bccfed94",
        signKey = "kw2dvtd7p4t3pjl2d9ed9yc8yej8kw2d",
        appVer = "1.5.6",
        channel = "CP",
        codeApi = "http://api.extscreen.com/quarkdrive",
    )

    val UC = Conf(
        drive = PanDrive.UC_TV,
        api = "https://open-api-drive.uc.cn",
        clientId = "5acf882d27b74502b7040b0c65519aa7",
        signKey = "l3srvtd7p42l0d0x1u8d7yc8ye9kki4d",
        appVer = "1.6.8",
        channel = "UCTVOFFICIALWEB",
        codeApi = "http://api.extscreen.com/ucdrive",
    )

    fun confFor(drive: PanDrive): Conf? = when (drive) {
        PanDrive.QUARK_TV -> QUARK
        PanDrive.UC_TV -> UC
        else -> null
    }

    class Session(val conf: Conf, val deviceId: String, val queryToken: String, val qrPng: ByteArray)

    private fun md5(text: String): String =
        MessageDigest.getInstance("MD5").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun timestamp(): String = (System.currentTimeMillis() / 1000).toString() + "000"

    private fun deviceParams(conf: Conf, deviceId: String): LinkedHashMap<String, String> =
        linkedMapOf(
            "app_ver" to conf.appVer,
            "device_id" to deviceId,
            "device_brand" to "Xiaomi",
            "platform" to "tv",
            "device_name" to "M2004J7AC",
            "device_model" to "M2004J7AC",
            "build_device" to "M2004J7AC",
            "build_product" to "M2004J7AC",
            "device_gpu" to "Adreno (TM) 550",
            "activity_rect" to "{}",
            "channel" to conf.channel,
        )

    private fun signedGet(conf: Conf, pathname: String, params: Map<String, String>): JSONObject {
        val ts = timestamp()
        val query = params.entries.joinToString("&") {
            "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}"
        }
        val connection = URL("${conf.api}$pathname?$query").openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("Accept", "application/json, text/plain, */*")
        connection.setRequestProperty(
            "User-Agent",
            "Mozilla/5.0 (Linux; U; Android 13; zh-cn; M2004J7AC Build/UKQ1.231108.001) " +
                "AppleWebKit/533.1 (KHTML, like Gecko) Mobile Safari/533.1",
        )
        connection.setRequestProperty("x-pan-tm", ts)
        connection.setRequestProperty("x-pan-token", sha256("GET&$pathname&$ts&${conf.signKey}"))
        connection.setRequestProperty("x-pan-client-id", conf.clientId)
        val text = connection.inputStream.bufferedReader().use { it.readText() }
        return JSONObject(text)
    }

    /** 申请二维码（阻塞调用，放 IO 线程） */
    fun start(conf: Conf): Session {
        val deviceId = md5(timestamp() + conf.clientId).substring(0, 32)
        val ts = timestamp()
        val params = linkedMapOf("req_id" to md5(deviceId + ts).substring(0, 16))
        params.putAll(deviceParams(conf, deviceId))
        params["auth_type"] = "code"
        params["client_id"] = conf.clientId
        params["scope"] = "netdisk"
        params["qrcode"] = "1"
        params["qr_width"] = "460"
        params["qr_height"] = "460"
        val json = signedGet(conf, "/oauth/authorize", params)
        val queryToken = json.optString("query_token")
        val qrData = json.optString("qr_data")
        require(queryToken.isNotEmpty() && qrData.isNotEmpty()) {
            json.optString("message", "获取二维码失败")
        }
        return Session(conf, deviceId, queryToken, Base64.decode(qrData, Base64.DEFAULT))
    }

    sealed interface PollResult {
        data object Waiting : PollResult
        data class Done(val tokenJson: String) : PollResult
        data class Failed(val message: String) : PollResult
    }

    /** 查询扫码状态；确认后换 token（阻塞调用，放 IO 线程） */
    fun poll(session: Session): PollResult {
        val conf = session.conf
        val ts = timestamp()
        val params = linkedMapOf("req_id" to md5(session.deviceId + ts).substring(0, 16))
        params.putAll(deviceParams(conf, session.deviceId))
        params["client_id"] = conf.clientId
        params["scope"] = "netdisk"
        params["query_token"] = session.queryToken
        val json = runCatching { signedGet(conf, "/oauth/code", params) }
            .getOrElse { return PollResult.Failed(it.message ?: "查询扫码状态失败") }
        if (json.optInt("status", -1) != 0) {
            val message = json.optString("message")
            // 未扫码/等待确认时继续轮询，其余错误直接失败
            return if (message.contains("过期") || message.contains("失效")) {
                PollResult.Failed("二维码已过期，请重新打开")
            } else {
                PollResult.Waiting
            }
        }
        val code = json.optString("code")
        if (code.isEmpty()) return PollResult.Waiting
        return exchange(session, code)
    }

    private fun exchange(session: Session, code: String): PollResult {
        val conf = session.conf
        val body = JSONObject()
        body.put("req_id", md5(session.deviceId + timestamp()).substring(0, 16))
        deviceParams(conf, session.deviceId).forEach { (k, v) -> body.put(k, v) }
        body.put("code", code)
        val connection = URL("${conf.codeApi}/token").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "application/json, text/plain, */*")
        connection.outputStream.use { it.write(body.toString().toByteArray()) }
        val text = runCatching {
            connection.inputStream.bufferedReader().use { it.readText() }
        }.getOrElse { return PollResult.Failed(it.message ?: "换取 token 失败") }
        val json = runCatching { JSONObject(text) }.getOrNull()
            ?: return PollResult.Failed("换取 token 失败")
        if (json.optInt("code", -1) != 200) {
            return PollResult.Failed(json.optString("message", "换取 token 失败"))
        }
        val data = json.optJSONObject("data") ?: return PollResult.Failed("换取 token 失败")
        return PollResult.Done(data.toString())
    }
}
