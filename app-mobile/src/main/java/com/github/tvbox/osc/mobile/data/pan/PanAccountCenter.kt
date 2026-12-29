package com.github.tvbox.osc.mobile.data.pan

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 网盘账号中心：用户在设置里登录一次各网盘，源通过 ENV 读取登录信息
 * （见 docs/source-protocol/网盘账号ENV协议.md），不再每个源单独填 cookie/token。
 *
 * 凭证用 Android Keystore 的 AES-GCM 密钥加密后存 SharedPreferences，
 * 授权表（订阅 → 允许的网盘键）与凭证分离存储。授权按订阅粒度：
 * 源第一次读取某网盘键时弹窗询问，允许后记住、可撤销，未授权返回空。
 */
enum class PanDrive(
    val envKey: String,
    val label: String,
    /** 源可否通过 ENV.set 续期回写（同账号校验通过才接受） */
    val renewable: Boolean,
    /** 续期同账号校验用的 cookie 字段名；null 表示不可续期 */
    val identityField: String?,
    val hint: String,
) {
    QUARK("quark_cookie", "夸克", true, "__pus", "粘贴夸克网页版 cookie（需含 __pus）"),
    QUARK_TICKET("quark_service_ticket", "夸克 service_ticket", false, null, "可选，粘贴夸克 service_ticket"),
    UC("uc_cookie", "UC", true, "__pus", "粘贴 UC 网页版 cookie（需含 __pus）"),
    UC_TOKEN("uc_token", "UC token", false, null, "可选，粘贴 UC token"),
    ALI("ali_token", "阿里云盘", false, null, "粘贴阿里云盘 refresh_token"),
    BAIDU("baidu_cookie", "百度网盘", true, "BDUSS", "粘贴百度网盘 cookie（需含 BDUSS）"),
    PAN115("pan115_cookie", "115 网盘", true, "UID", "粘贴 115 cookie（需含 UID）"),
    TIANYI("tianyi_token", "天翼云盘", false, null, "粘贴天翼云盘 token"),
    PAN123("pan123_token", "123 云盘", false, null, "粘贴 123 云盘 token"),
    YUN139("yun139_authorization", "移动云盘", false, null, "粘贴移动云盘 Authorization（Basic 开头）"),
    XUNLEI("xunlei_cookie", "迅雷云盘", false, null, "粘贴迅雷云盘 cookie"),
    GUANGYA("guangya_refresh_token", "光鸭云盘", false, null, "粘贴光鸭 refresh_token"),
    QUARK_TV("quark_tv_token", "夸克 TV 登录（原画）", false, null, "粘贴夸克 TV 登录 OAuth JSON"),
    UC_TV("uc_tv_token", "UC TV 登录（原画）", false, null, "粘贴 UC TV 登录 OAuth JSON"),
    ;

    companion object {
        fun byEnvKey(key: String): PanDrive? = entries.firstOrNull { it.envKey == key }
    }
}

/** 纯逻辑：cookie 字段提取与续期同账号校验（单测覆盖） */
object PanCredentialLogic {
    /** 从 cookie 串里取某字段的值；字段名大小写敏感，与浏览器一致 */
    fun cookieField(cookie: String, field: String): String? {
        for (part in cookie.split(';')) {
            val trimmed = part.trim()
            val eq = trimmed.indexOf('=')
            if (eq > 0 && trimmed.substring(0, eq).trim() == field) {
                return trimmed.substring(eq + 1).trim().ifEmpty { null }
            }
        }
        return null
    }

    /**
     * 续期回写是否接受：仅可续期网盘、且新旧凭证的身份字段相同。
     * 防源把用户登录替换成源作者自己的账号。
     */
    fun renewalAccepted(drive: PanDrive, current: String?, renewed: String): Boolean {
        if (!drive.renewable || current.isNullOrBlank() || renewed.isBlank()) return false
        val field = drive.identityField ?: return false
        val oldId = cookieField(current, field) ?: return false
        val newId = cookieField(renewed, field) ?: return false
        return oldId == newId
    }

    /** 凭证是否像样：非空且（有身份字段要求时）含该字段 */
    fun looksValid(drive: PanDrive, value: String): Boolean {
        if (value.isBlank()) return false
        val field = drive.identityField ?: return true
        return cookieField(value, field) != null
    }
}

object PanAccountCenter {
    const val PREFS_NAME = "pan_account_center"
    private const val PREFS = PREFS_NAME
    private const val KEY_ALIAS = "koreplay_pan_center"
    private const val AUTH_KEY = "auth_table"
    private const val DENIED_KEY = "denied_table"

    private val gson = Gson()
    private val lock = Any()

    /** 数据版本，Compose 读它刷新界面 */
    var version by mutableIntStateOf(0)
        private set

    /** 待用户决定的授权请求（订阅地址 + 网盘），MobileRoot 弹窗消费 */
    data class AuthRequest(val subscription: String, val drive: PanDrive)

    var pendingRequest by mutableStateOf<AuthRequest?>(null)
        private set

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ── Keystore 加密 ──────────────────────────────────────────────
    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(body, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String? = runCatching {
        val (ivB64, bodyB64) = stored.split(":", limit = 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(),
            GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)),
        )
        String(cipher.doFinal(Base64.decode(bodyB64, Base64.NO_WRAP)), Charsets.UTF_8)
    }.getOrNull()

    // ── 凭证 ──────────────────────────────────────────────────────
    fun saveCredential(context: Context, drive: PanDrive, value: String) {
        if (value.isBlank()) return
        synchronized(lock) {
            prefs(context).edit().putString("cred_${drive.envKey}", encrypt(value.trim())).apply()
            seedJarTokenFile(context, drive, value.trim())
            version++
        }
    }

    /**
     * JAR 源读不到 ENV，约定从 external/TVBox/uc_token.txt、quark_token.txt
     * 读 TV token；保存/退出 TV 登录时同步种子文件。
     */
    private fun seedJarTokenFile(context: Context, drive: PanDrive, value: String?) {
        val fileName = when (drive) {
            PanDrive.UC_TV -> "uc_token.txt"
            PanDrive.QUARK_TV -> "quark_token.txt"
            else -> return
        }
        runCatching {
            val dir = java.io.File(context.getExternalFilesDir(null), "TVBox")
            val file = java.io.File(dir, fileName)
            if (value.isNullOrBlank()) {
                file.delete()
            } else {
                dir.mkdirs()
                file.writeText(value)
            }
        }
    }

    fun credential(context: Context, drive: PanDrive): String? {
        val stored = prefs(context).getString("cred_${drive.envKey}", null) ?: return null
        return decrypt(stored)?.ifBlank { null }
    }

    fun hasCredential(context: Context, drive: PanDrive): Boolean =
        prefs(context).contains("cred_${drive.envKey}")

    fun connectedCount(context: Context): Int = PanDrive.entries.count { hasCredential(context, it) }

    fun removeCredential(context: Context, drive: PanDrive) {
        synchronized(lock) {
            prefs(context).edit().remove("cred_${drive.envKey}").apply()
            seedJarTokenFile(context, drive, null)
            version++
        }
    }

    // ── 授权表：订阅地址 → 允许的 envKey 集合 ─────────────────────
    private fun readTable(context: Context, key: String): MutableMap<String, MutableSet<String>> {
        val json = prefs(context).getString(key, null) ?: return mutableMapOf()
        val type = object : TypeToken<Map<String, List<String>>>() {}.type
        val parsed: Map<String, List<String>> = runCatching { gson.fromJson(json, type) }.getOrNull()
            ?: return mutableMapOf()
        return parsed.mapValues { it.value.toMutableSet() }.toMutableMap()
    }

    private fun writeTable(context: Context, key: String, table: Map<String, Set<String>>) {
        val json = gson.toJson(table.mapValues { it.value.toList() })
        prefs(context).edit().putString(key, json).apply()
    }

    fun isAuthorized(context: Context, subscription: String, drive: PanDrive): Boolean =
        readTable(context, AUTH_KEY)[subscription]?.contains(drive.envKey) == true

    fun authorizations(context: Context): Map<String, Set<String>> = readTable(context, AUTH_KEY)

    fun setAuthorized(context: Context, subscription: String, drive: PanDrive, allowed: Boolean) {
        synchronized(lock) {
            val auth = readTable(context, AUTH_KEY)
            val denied = readTable(context, DENIED_KEY)
            if (allowed) {
                auth.getOrPut(subscription) { mutableSetOf() }.add(drive.envKey)
                denied[subscription]?.remove(drive.envKey)
            } else {
                auth[subscription]?.remove(drive.envKey)
                denied.getOrPut(subscription) { mutableSetOf() }.add(drive.envKey)
            }
            writeTable(context, AUTH_KEY, auth)
            writeTable(context, DENIED_KEY, denied)
            if (pendingRequest?.subscription == subscription && pendingRequest?.drive == drive) {
                pendingRequest = null
            }
            version++
        }
    }

    /**
     * 源读取某网盘键：已授权返回凭证；未授权且中心有该登录、且用户没拒绝过，
     * 记一个待弹窗请求并返回空（本次调用先跑完，用户允许后重启源生效）。
     */
    // ── ENV 私有存储：非网盘键按订阅隔离，源自己的配置/状态 ──────
    private fun privateKey(subscription: String, envKey: String): String {
        val digest = java.security.MessageDigest.getInstance("MD5")
            .digest(subscription.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return "priv_${digest}_$envKey"
    }

    fun privateEnvGet(context: Context, subscription: String, envKey: String): String =
        prefs(context).getString(privateKey(subscription, envKey), null).orEmpty()

    fun privateEnvSet(context: Context, subscription: String, envKey: String, value: String) {
        synchronized(lock) {
            val editor = prefs(context).edit()
            if (value.isEmpty()) {
                editor.remove(privateKey(subscription, envKey))
            } else {
                editor.putString(privateKey(subscription, envKey), value)
            }
            editor.apply()
        }
    }

    fun envValue(context: Context, subscription: String, envKey: String): String {
        val drive = PanDrive.byEnvKey(envKey)
            ?: return privateEnvGet(context, subscription, envKey)
        val stored = credential(context, drive) ?: return ""
        if (isAuthorized(context, subscription, drive)) {
            return stored
        }
        val denied = readTable(context, DENIED_KEY)[subscription]?.contains(envKey) == true
        if (!denied && pendingRequest == null) {
            pendingRequest = AuthRequest(subscription, drive)
        }
        return ""
    }

    /** 包启动时下发给该订阅的全部已授权凭证（envKey → 值） */
    fun authorizedEnv(context: Context, subscription: String): Map<String, String> {
        val allowed = readTable(context, AUTH_KEY)[subscription].orEmpty()
        return PanDrive.entries
            .filter { it.envKey in allowed }
            .mapNotNull { drive -> credential(context, drive)?.let { drive.envKey to it } }
            .toMap()
    }

    /** 源续期回写：同账号校验通过才更新中心凭证 */
    fun renewCredential(context: Context, subscription: String, envKey: String, renewed: String): Boolean {
        val drive = PanDrive.byEnvKey(envKey) ?: run {
            privateEnvSet(context, subscription, envKey, renewed)
            return true
        }
        if (!isAuthorized(context, subscription, drive)) return false
        val current = credential(context, drive)
        if (!PanCredentialLogic.renewalAccepted(drive, current, renewed)) return false
        saveCredential(context, drive, renewed)
        return true
    }

    /** 设置页撤销授权：只移除允许，不记拒绝，下次读取会重新弹窗询问 */
    fun revokeAuthorization(context: Context, subscription: String, drive: PanDrive) {
        synchronized(lock) {
            val auth = readTable(context, AUTH_KEY)
            auth[subscription]?.remove(drive.envKey)
            writeTable(context, AUTH_KEY, auth)
            version++
        }
    }

    /** 弹窗/列表里展示的订阅名：只留主机名，避免完整地址（含可能的 token）外露 */
    fun displaySubscription(subscription: String): String {
        val host = runCatching { java.net.URI(subscription).host }.getOrNull()
        return host ?: subscription.take(40)
    }

    fun dismissPending() {
        pendingRequest = null
    }
}
