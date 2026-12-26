package com.github.tvbox.osc.mobile.data.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.github.tvbox.osc.cache.RoomDataManger
import com.github.tvbox.osc.mobile.data.EpisodeStream
import com.github.tvbox.osc.mobile.data.PlayRequest
import com.github.tvbox.osc.mobile.data.VodItem
import com.github.tvbox.osc.mobile.data.push.localVideoItem
import com.github.tvbox.osc.mobile.data.resolveEpisodeStream
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 状态只在主线程修改，磁盘索引按提交顺序写入。任务不持有详情页或 Activity。 */
internal object OfflineDownloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val indexIO = Dispatchers.IO.limitedParallelism(1)
    private val state = MutableStateFlow<List<DownloadItem>?>(null)
    val items = state.asStateFlow()
    private lateinit var app: Context
    private lateinit var store: OfflineStore
    private var current: Job? = null
    private var currentId: String? = null
    private var transfer: OfflineTransfer? = null
    private data class Stream(val url: String, val headers: Map<String, String>, val live: Boolean)
    private var immediate: Pair<String, Stream>? = null

    fun load(context: Context) {
        if (::store.isInitialized) return
        app = context.applicationContext
        OfflineDownloadPrefs.load(app)
        store = OfflineStore(File(app.noBackupFilesDir, "offline-v1"))
        scope.launch {
            state.value = withContext(indexIO) { store.load(::mediaDirectory) }
        }
    }

    fun enqueue(batch: List<DownloadItem>, playing: PlayRequest?) {
        enqueue(batch, playing, OfflineDownloadPrefs.storage.value)
    }

    fun enqueue(batch: List<DownloadItem>, playing: PlayRequest?, storage: DownloadStorage) {
        val existing = state.value ?: return
        val keys = existing.mapTo(hashSetOf()) { it.key }
        val added = batch.filter { keys.add(it.key) }.map { it.copy(storage = storage) }
        if (added.isEmpty()) return
        // 立即执行的当前集可以沿用用户手动换解析或交互验证得到的地址。
        // 其余任务及重试都在实际轮到时重新取址，不在队列中保存临时凭据。
        if (playing != null && added.first().id == batch.first().id && existing.none { it.status.active }) {
            immediate = added.first().id to Stream(playing.url, playing.headers.toMap(), playing.isLive)
        }
        state.value = existing + added
        added.forEach(::persist)
        start()
    }

    fun resume(id: String) {
        val item = find(id) ?: return
        if (item.status != DownloadStatus.PAUSED && item.status != DownloadStatus.FAILED) return
        update(item.copy(status = DownloadStatus.QUEUED, error = ""))
        start()
    }

    fun pause(id: String) {
        val item = find(id) ?: return
        if (!item.status.active) return
        if (immediate?.first == id) immediate = null
        update(item.copy(status = DownloadStatus.PAUSED))
        if (currentId == id) {
            transfer?.cancel()
            current?.cancel()
        }
    }

    fun remove(id: String) {
        val item = find(id) ?: return
        val job = current.takeIf { currentId == id }
        pause(id)
        state.value = state.value.orEmpty().filterNot { it.id == id }
        scope.launch {
            job?.join()
            val deletedMedia = withContext(indexIO) { deleteMedia(item) }
            val deletedTask = withContext(indexIO) { store.directory(id).deleteRecursively() }
            if (!deletedMedia || !deletedTask) Toast.makeText(app, "部分文件未能删除", Toast.LENGTH_SHORT).show()
        }
    }

    suspend fun playbackItem(item: DownloadItem): VodItem = withContext(Dispatchers.IO) {
        require(item.status == DownloadStatus.DONE)
        require(item.entry.matches(Regex("""index\.m3u8|video\.[a-z0-9]+""")))
        val entry = File(mediaDirectory(item), item.entry)
        localVideoItem(app, Uri.fromFile(entry), item.label)
    }

    private fun find(id: String) = state.value?.firstOrNull { it.id == id }

    private fun update(value: DownloadItem, save: Boolean = true) {
        val rows = state.value ?: return
        if (rows.none { it.id == value.id }) return
        state.value = rows.map { if (it.id == value.id) value else it }
        if (save) persist(value)
    }

    private fun persist(item: DownloadItem) {
        scope.launch {
            try {
                withContext(indexIO) { store.save(item) }
            } catch (_: Exception) {
                if (find(item.id) != null) Toast.makeText(app, "下载记录无法保存，请检查存储空间", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun start() {
        try {
            if (app.startForegroundService(Intent(app, OfflineDownloadService::class.java)) == null) {
                stopQueue("当前本体缺少下载服务，请更新本体后重试")
            }
        } catch (_: Exception) {
            stopQueue("无法启动下载服务，请检查本体版本或后台运行权限")
        }
    }

    fun stopQueue(reason: String) {
        state.value.orEmpty().filter { it.status.active }.forEach {
            pause(it.id)
            update(it.copy(status = DownloadStatus.FAILED, error = reason))
        }
    }

    /** 串行取址与传输。取消后等旧任务关闭文件，再允许重试写同一目录。 */
    suspend fun drain() = coroutineScope {
        while (true) {
            ensureActive()
            val next = state.value?.firstOrNull { it.status == DownloadStatus.QUEUED } ?: break
            currentId = next.id
            current = launch { download(next) }
            try {
                current?.join()
            } finally {
                transfer = null
                currentId = null
                current = null
            }
        }
    }

    private suspend fun resolve(item: DownloadItem): Stream {
        immediate?.takeIf { it.first == item.id }?.let {
            immediate = null
            return it.second
        }
        val key = item.key
        val stream = when (val result = resolveEpisodeStream(
            key.source, key.flag, key.episode, key.quality.ifBlank { null },
            item.qualityIndex, allowInteractiveChallenge = false,
        )) {
            is EpisodeStream.Failure -> throw DownloadError(result.message)
            is EpisodeStream.Redirect -> throw DownloadError("请先打开推送详情，再选择实际剧集")
            is EpisodeStream.Ready -> result
        }
        if (key.quality.isNotBlank() && stream.qualities.getOrNull(stream.qualityIndex)?.name != key.quality) {
            throw DownloadError("该画质已不可用，请重新选集")
        }
        return Stream(stream.resolved.url, stream.resolved.headers, stream.isLive)
    }

    private suspend fun download(item: DownloadItem) {
        val key = item.key
        update(item.copy(status = DownloadStatus.RESOLVING), save = false)
        try {
            if (key.source != "push_fallback" && key.api != RoomDataManger.currentHistoryApi()) {
                throw DownloadError("请切回添加任务时的接口再重试")
            }
            val stream = resolve(item)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (stream.live) throw DownloadError("不支持下载直播")
            val running = item.copy(status = DownloadStatus.DOWNLOADING)
            update(running, save = false)
            val worker = OfflineTransfer(mediaDirectory(item), stream.headers) { progress ->
                scope.launch {
                    if (currentId == item.id && find(item.id)?.status == DownloadStatus.DOWNLOADING) {
                        update(running.copy(progress = progress), save = false)
                    }
                }
            }
            transfer = worker
            val media = withContext(Dispatchers.IO) { worker.download(stream.url) }
            update(item.copy(status = DownloadStatus.DONE, entry = media.name,
                progress = DownloadProgress(media.bytes, 1f)))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (immediate?.first == item.id) immediate = null
            val active = find(item.id) ?: return
            if (active.status == DownloadStatus.PAUSED || active.status == DownloadStatus.QUEUED) return
            // 网络和站源异常可能带签名地址，禁止把原始异常写进记录。
            val message = (error as? DownloadError)?.message ?: "下载中断，请检查网络、站源或可用空间后重试"
            update(active.copy(status = DownloadStatus.FAILED, error = message))
        }
    }

    private fun mediaDirectory(item: DownloadItem): File = when (item.storage) {
        DownloadStorage.PRIVATE -> store.directory(item.id)
        DownloadStorage.PUBLIC -> OfflineMediaPaths.publicDirectory(item)
    }

    private fun deleteMedia(item: DownloadItem): Boolean {
        val directory = mediaDirectory(item)
        if (!directory.exists()) return true
        if (item.storage == DownloadStorage.PRIVATE) return directory.deleteRecursively()
        // 公共目录只删除本下载器生成的文件，用户手动放入同一任务目录的文件会被保留。
        directory.listFiles().orEmpty().forEach { file ->
            if (isGeneratedMedia(file.name) && !file.delete()) return false
        }
        return directory.listFiles().orEmpty().isEmpty() && directory.delete()
    }

    private fun isGeneratedMedia(name: String): Boolean = name == "index.m3u8" ||
        name == "video.part" || name == "chunk.part" || name == "resume" || name == "segments" ||
        name.matches(Regex("video\\.[a-z0-9]+")) || name.matches(Regex("(?:seg|init)\\d+\\.(?:ts|m4s|mp4)"))
}
