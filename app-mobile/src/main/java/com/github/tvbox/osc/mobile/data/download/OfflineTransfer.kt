package com.github.tvbox.osc.mobile.data.download

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.io.InterruptedIOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal data class DownloadProgress(val bytes: Long = 0, val fraction: Float? = null)
internal data class SavedMedia(val name: String, val bytes: Long)

/** 每个任务独占一个目录和一个网络请求。只有完整文件或所有分片都已落盘才返回入口。 */
internal class OfflineTransfer(
    private val directory: File,
    private val headers: Map<String, String>,
    private val progress: (DownloadProgress) -> Unit,
) {
    @Volatile private var cancelled = false
    @Volatile private var active: Call? = null
    private var lastUpdate = 0L
    private lateinit var origin: HttpUrl

    fun cancel() {
        cancelled = true
        active?.cancel()
    }

    fun download(url: String): SavedMedia {
        origin = HttpUrl.parse(url) ?: throw DownloadError("仅支持 HTTP 或 HTTPS 点播地址")
        val format = headers.entries.firstOrNull { it.key.equals("TVBox-Format", true) }?.value.orEmpty().lowercase()
        if (format.contains("dash") || origin.encodedPath().endsWith(".mpd", true)) {
            throw DownloadError("暂不支持 DASH 下载")
        }
        if (!directory.exists() && !directory.mkdirs() && !directory.isDirectory) {
            throw DownloadError("无法创建下载目录，请检查存储权限和可用空间")
        }
        if (!directory.isDirectory) throw DownloadError("下载目录不可用，请检查存储权限")
        val partial = File(directory, "video.part")
        val validator = File(directory, "resume")
        val key = digest(origin.toString())
        val token = validator.takeIf { it.isFile }?.readLines()
            ?.takeIf { it.size == 2 && it[0] == key && partial.length() > 0 }?.last()
        val offset = if (token != null) partial.length() else 0L
        var response = get(origin, offset, token)
        if (offset > 0 && (response.code() == 416 ||
                response.code() == 206 && !validRange(response, offset, token))) {
            response.close()
            response = get(origin)
        }
        var base = response.request().url()
        var lines = response.use {
            checkStatus(it)
            if (it.code() == 206) {
                if (offset == 0L || !validRange(it, offset, token)) throw DownloadError("服务器返回了不完整的文件")
                return saveVideo(it, partial, validator, offset, key)
            }
            val prefix = prefix(it)
            if (!prefix.startsWith("#EXTM3U")) {
                if (format == "hls" || format.contains("mpegurl") || format.contains("m3u8") ||
                    base.encodedPath().endsWith(".m3u8", true) || mime(it).contains("mpegurl")) {
                    throw DownloadError("HLS 播放列表无效")
                }
                validateMedia(it, prefix)
                return saveVideo(it, partial, validator, 0, key)
            }
            playlist(it)
        }
        // 在发起下一条请求前先关掉上一条响应，限制嵌套列表深度。
        repeat(4) {
            val variant = OfflineHls.variant(base, lines)
                ?: return saveHls(OfflineHls.media(base, lines))
            get(variant).use {
                checkStatus(it)
                if (it.code() != 200) throw DownloadError("HLS 列表不完整")
                base = it.request().url()
                lines = playlist(it)
            }
        }
        throw DownloadError("HLS 播放列表嵌套过深")
    }

    private fun get(url: HttpUrl, offset: Long = 0, token: String? = null): Response {
        var target = url
        repeat(8) {
            val request = Request.Builder().url(target)
            val sameOrigin = target.scheme() == origin.scheme() && target.host() == origin.host() &&
                target.port() == origin.port()
            headers.forEach { (name, value) ->
                val lower = name.lowercase()
                if (lower !in ignoredHeaders && (sameOrigin || lower in publicHeaders) &&
                    name.isNotBlank() && value.isNotBlank()) {
                    request.header(name, value)
                }
            }
            request.header("Accept-Encoding", "identity")
            if (token != null) request.header("Range", "bytes=$offset-").header("If-Range", token)
            val call = client.newCall(request.build())
            active = call
            checkActive()
            val response = call.execute()
            if (!response.isRedirect) return response
            response.use {
                target = it.header("Location")?.let(target::resolve) ?: throw DownloadError("媒体重定向地址无效")
            }
        }
        throw DownloadError("媒体重定向过多")
    }

    private fun checkStatus(response: Response) {
        if (response.code() != 200 && response.code() != 206) {
            throw DownloadError("下载失败（HTTP ${response.code()}），请重试或换线路")
        }
        if (!response.header("Content-Encoding", "identity").equals("identity", true)) {
            throw DownloadError("不支持该传输编码")
        }
    }

    private fun validator(response: Response): String? =
        response.header("ETag")?.takeIf { it.startsWith('"') && it.endsWith('"') }
            ?: response.header("Last-Modified")?.takeIf { it.isNotBlank() }

    private fun validRange(response: Response, offset: Long, token: String?): Boolean {
        val fields = contentRange.matchEntire(response.header("Content-Range").orEmpty())?.groupValues ?: return false
        val total = fields[3].toLongOrNull() ?: return false
        return token != null && token == validator(response) && fields[1].toLongOrNull() == offset &&
            fields[2].toLongOrNull() == total - 1 && total > offset &&
            response.body()?.contentLength() == total - offset
    }

    private fun saveVideo(response: Response, partial: File, info: File, offset: Long, key: String): SavedMedia {
        if (offset == 0L) {
            // 服务器忽略 Range 或资源变更时从头覆盖，绝不把完整响应拼在残片之后。
            FileOutputStream(partial).close()
            info.delete()
            validator(response)?.let { info.writeText("$key\n$it") }
        }
        val length = response.body()?.contentLength() ?: -1
        val bytes = copy(response, partial, offset > 0) { count ->
            report(offset + count, if (length > 0) (offset + count).toFloat() / (offset + length) else null)
        } + offset
        val suffix = response.request().url().encodedPath().substringAfterLast('.', "").lowercase()
        val ext = suffix.takeIf { it in extensions } ?: when (mime(response)) {
            "video/webm" -> "webm"
            "video/x-matroska" -> "mkv"
            "audio/mpeg" -> "mp3"
            else -> "mp4"
        }
        val target = File(directory, "video.$ext")
        publish(partial, target)
        info.delete()
        return SavedMedia(target.name, bytes)
    }

    private fun saveHls(plan: OfflineHls): SavedMedia {
        val signature = digest(plan.playlist + plan.parts.joinToString("\n") { it.url.toString() })
        val marker = File(directory, "segments")
        if (!marker.isFile || marker.readText() != signature) {
            directory.listFiles()?.filter { it.name.startsWith("seg") || it.name.startsWith("init") }
                ?.forEach { if (!it.delete()) throw DownloadError("旧分片清理失败") }
            marker.writeText(signature)
        }
        var bytes = 0L
        val count = plan.parts.size.toFloat()
        val temp = File(directory, "chunk.part")
        plan.parts.forEachIndexed { index, part ->
            checkActive()
            val file = File(directory, part.file)
            if (file.length() == 0L) {
                get(part.url).use { response ->
                    checkStatus(response)
                    if (response.code() != 200) throw DownloadError("分片返回的字节范围不完整")
                    validateMedia(response, prefix(response))
                    val length = response.body()?.contentLength() ?: -1
                    copy(response, temp, false) { size ->
                        val fraction = if (length > 0) size.toFloat() / length else 0f
                        report(bytes + size, (index + fraction) / count)
                    }
                }
                publish(temp, file)
            }
            bytes += file.length()
            report(bytes, (index + 1) / count)
        }
        val entry = File(directory, "index.m3u8")
        temp.writeText(plan.playlist)
        publish(temp, entry)
        return SavedMedia(entry.name, bytes + entry.length())
    }

    private fun playlist(response: Response): List<String> {
        val source = response.body()?.source() ?: throw DownloadError("HLS 列表为空")
        if (source.request(4L * 1024 * 1024 + 1)) throw DownloadError("HLS 播放列表过大")
        return OfflineHls.lines(source.readUtf8())
    }

    private fun prefix(response: Response) = response.peekBody(256).string().trimStart('\uFEFF', ' ', '\t', '\r', '\n')
    private fun mime(response: Response) = response.header("Content-Type").orEmpty().substringBefore(';').lowercase()

    private fun validateMedia(response: Response, prefix: String) {
        val type = mime(response)
        if (type.startsWith("text/") || type.contains("json") || type.contains("xml") ||
            type.contains("dash") || type.startsWith("image/") || type.contains("mpegurl") ||
            prefix.startsWith("#EXTM3U") || prefix.startsWith("<") || prefix.startsWith('{')) {
            throw DownloadError("站源没有返回可下载的媒体文件，请换线路")
        }
    }

    private inline fun copy(response: Response, file: File, append: Boolean, update: (Long) -> Unit): Long {
        val body = response.body() ?: throw DownloadError("下载内容为空")
        val expected = body.contentLength()
        if (expected > directory.usableSpace && directory.usableSpace > 0) throw DownloadError("存储空间不足")
        var bytes = 0L
        val input = body.byteStream()
        FileOutputStream(file, append).use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                checkActive()
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                bytes += count
                update(bytes)
            }
        }
        if (bytes == 0L || expected >= 0 && bytes != expected) throw DownloadError("下载内容不完整，请重试")
        return bytes
    }

    private fun publish(temp: File, target: File) {
        checkActive()
        Files.move(temp.toPath(), target.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun checkActive() {
        if (cancelled) throw InterruptedIOException("下载已停止")
    }

    private fun report(bytes: Long, fraction: Float?) {
        val now = System.nanoTime()
        if (lastUpdate == 0L || now - lastUpdate >= 350_000_000L) {
            lastUpdate = now
            progress(DownloadProgress(bytes, fraction?.coerceIn(0f, 1f)))
        }
    }

    companion object {
        private val client = OkHttpClient.Builder().followRedirects(false)
            .readTimeout(35, TimeUnit.SECONDS).build()
        private val contentRange = Regex("""bytes (\d+)-(\d+)/(\d+)""")
        private val ignoredHeaders = setOf("tvbox-format", "x-koreplay-preload-key", "host", "range",
            "if-range", "content-length", "connection", "accept-encoding", "transfer-encoding")
        private val publicHeaders = setOf("user-agent", "referer", "origin", "accept", "accept-language")
        private val extensions = setOf("mp4", "mkv", "webm", "mov", "flv", "m4v", "avi", "ts", "mp3", "m4a", "aac", "flac", "ogg", "wav")
        private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
