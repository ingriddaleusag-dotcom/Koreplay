package com.github.tvbox.osc.mobile.ui.download

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.tvbox.osc.mobile.data.DetailUiState
import com.github.tvbox.osc.mobile.data.PlayRequest
import com.github.tvbox.osc.mobile.data.VodItem
import com.github.tvbox.osc.mobile.data.download.DownloadItem
import com.github.tvbox.osc.mobile.data.download.DownloadStorage
import com.github.tvbox.osc.mobile.data.download.DownloadStatus
import com.github.tvbox.osc.mobile.data.download.EpisodeKey
import com.github.tvbox.osc.mobile.data.download.OfflineDownloadPrefs
import com.github.tvbox.osc.mobile.data.download.OfflineDownloads
import com.github.tvbox.osc.mobile.data.download.OfflineMediaPaths
import com.github.tvbox.osc.mobile.ui.adaptive.adaptivePage
import com.github.tvbox.osc.mobile.ui.settings.SettingsTopBar
import com.github.tvbox.osc.mobile.ui.settings.formatBytes
import java.io.IOException
import kotlinx.coroutines.launch

@Composable
internal fun DownloadsScreen(onBack: () -> Unit, onPlay: (VodItem) -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { OfflineDownloads.load(context) }
    var showSettings by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().adaptivePage().navigationBarsPadding()) {
        SettingsTopBar(title = "离线下载", onBack = onBack) {
            com.github.tvbox.osc.mobile.ui.settings.SettingsTopIcon(Icons.Rounded.Settings, "下载设置") {
                showSettings = true
            }
        }
        DownloadList(onPlay)
    }
    if (showSettings) DownloadStorageDialog(onDismiss = { showSettings = false })
}

@Composable
private fun DownloadStorageDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val selected by OfflineDownloadPrefs.storage.collectAsStateWithLifecycle()
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        if (hasPublicStorageAccess(context)) {
            OfflineDownloadPrefs.set(context, DownloadStorage.PUBLIC)
        } else {
            Toast.makeText(context, "未获得公共存储权限，仍使用应用私有存储", Toast.LENGTH_SHORT).show()
        }
    }
    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (hasPublicStorageAccess(context)) {
            OfflineDownloadPrefs.set(context, DownloadStorage.PUBLIC)
        } else {
            Toast.makeText(context, "未获得公共存储权限，仍使用应用私有存储", Toast.LENGTH_SHORT).show()
        }
    }

    fun select(storage: DownloadStorage) {
        if (storage != DownloadStorage.PUBLIC || hasPublicStorageAccess(context)) {
            OfflineDownloadPrefs.set(context, storage)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageLegacy()) {
            runCatching {
                settingsLauncher.launch(Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    android.net.Uri.parse("package:${context.packageName}"),
                ))
            }.recoverCatching {
                settingsLauncher.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }.onFailure {
                Toast.makeText(context, "无法打开文件访问权限设置", Toast.LENGTH_SHORT).show()
            }
        } else {
            permissionLauncher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("下载保存位置") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "只影响之后新加入的任务，已有下载和进行中的任务保持原位置。任务记录仍保存在应用私有目录。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DownloadStorageChoice(
                    selected = selected == DownloadStorage.PRIVATE,
                    title = "应用私有存储",
                    subtitle = "仅本应用可见，沿用旧版本目录",
                    onClick = { select(DownloadStorage.PRIVATE) },
                )
                DownloadStorageChoice(
                    selected = selected == DownloadStorage.PUBLIC,
                    title = "公共目录保存",
                    subtitle = OfflineMediaPaths.publicRoot().absolutePath,
                    onClick = { select(DownloadStorage.PUBLIC) },
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
    )
}

private fun hasPublicStorageAccess(context: android.content.Context): Boolean {
    val legacy = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager() || (Environment.isExternalStorageLegacy() && legacy)
    } else {
        legacy
    }
}

@Composable
private fun DownloadStorageChoice(
    selected: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onClick)
            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadSheet(
    state: DetailUiState,
    onClose: () -> Unit,
    onPlay: (VodItem) -> Unit,
    downloadRequest: () -> PlayRequest?,
) {
    val info = state.info ?: return
    val source = state.currentSource ?: return
    val context = LocalContext.current
    LaunchedEffect(Unit) { OfflineDownloads.load(context) }
    val downloads by OfflineDownloads.items.collectAsStateWithLifecycle()
    var managing by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.78f)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (managing) "离线下载" else "选择下载剧集", modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { managing = !managing }) {
                    Text(if (managing) "返回选集" else "下载管理")
                }
            }
            if (managing) {
                DownloadList { item -> onClose(); onPlay(item) }
            } else if (downloads == null) {
                CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            } else {
                val quality = state.currentQuality?.name.orEmpty().takeIf {
                    state.sourceIndex == state.playingSourceIndex
                }.orEmpty()
                val keys = remember(info.id, info.sourceKey, info.historyApi, source, quality) {
                    source.episodes.map {
                        EpisodeKey(info.historyApi, info.sourceKey, info.id, source.flag, it.url, quality)
                    }
                }
                val known = remember(downloads) { downloads.orEmpty().associate { it.key to it.status } }
                val available = remember(keys, known) { keys.indices.filter { keys[it] !in known } }
                var selected by remember(keys) {
                    mutableStateOf(setOf(state.episodeIndex).intersect(available.toSet()))
                }
                val chosen = selected.intersect(available.toSet())
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        listOf(source.flag, quality.ifBlank { "默认画质" }).filter(String::isNotBlank).joinToString(" · "),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val all = chosen.size == available.size
                    TextButton(enabled = available.isNotEmpty(), onClick = {
                        selected = if (all) emptySet() else available.toSet()
                    }) { Text(if (all && available.isNotEmpty()) "取消全选" else "全选") }
                }
                val indices = remember(keys, state.reversed) {
                    keys.indices.toList().let { if (state.reversed) it.reversed() else it }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(90.dp), modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(indices, key = { it }) { index ->
                        val status = known[keys[index]]
                        val checked = index in chosen
                        Surface(
                            checked = checked, enabled = status == null,
                            onCheckedChange = { selected = if (it) chosen + index else chosen - index },
                            shape = RoundedCornerShape(12.dp),
                            color = when {
                                checked -> MaterialTheme.colorScheme.primary
                                status != null -> MaterialTheme.colorScheme.surfaceContainerLow
                                else -> MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                        ) {
                            Column(Modifier.heightIn(min = 54.dp).padding(6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(source.episodes[index].name.ifBlank { "第${index + 1}集" },
                                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (status != null) Text(status.label, style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Button(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    enabled = chosen.isNotEmpty(),
                    onClick = {
                        val playing = state.playingEpisodeIndex.takeIf {
                            state.playingSourceIndex == state.sourceIndex && it in chosen
                        }
                        val order = chosen.sortedBy { if (it == playing) -1 else it }
                        val batch = order.map { index ->
                            DownloadItem(keys[index], info.name,
                                source.episodes[index].name.ifBlank { "第${index + 1}集" },
                                if (quality.isBlank()) 0 else state.qualityIndex)
                        }
                        OfflineDownloads.enqueue(batch, if (playing != null) downloadRequest() else null)
                        managing = true
                    },
                ) { Text(if (chosen.isEmpty()) "请选择剧集" else "下载选中的 ${chosen.size} 集") }
            }
        }
    }
}

@Composable
private fun DownloadList(onPlay: (VodItem) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { OfflineDownloads.load(context) }
    val state by OfflineDownloads.items.collectAsStateWithLifecycle()
    val rows = state.orEmpty()
    var deleting by remember { mutableStateOf<DownloadItem?>(null) }
    if (rows.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            if (state == null) CircularProgressIndicator() else {
                Icon(Icons.Rounded.Download, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(12.dp))
                Text("还没有下载", style = MaterialTheme.typography.titleMedium)
                Text("在影片详情的选集栏点下载图标，选择要离线观看的剧集。",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    val saved = rows.count { it.status == DownloadStatus.DONE }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("已完成 $saved / ${rows.size}  ·  ${formatBytes(rows.sumOf { it.progress.bytes })}",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        }
        items(rows.sortedBy { if (it.status.active) 0 else 1 }, key = { it.id }) { item ->
            DownloadRow(item, onRemove = { deleting = item }) {
                scope.launch {
                    try {
                        onPlay(OfflineDownloads.playbackItem(item))
                    } catch (error: IOException) {
                        Toast.makeText(context, error.message ?: "本地文件无法打开", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }
    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除下载？") },
            text = {
                Text(
                    if (item.storage == DownloadStorage.PUBLIC) {
                        "将删除「${item.label}」的任务记录，以及 Movies/Koreplay 中由该任务生成的视频、清单和分片。其它文件不会删除。"
                    } else {
                        "将删除「${item.label}」的任务和应用私有目录中的本地文件。"
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = { OfflineDownloads.remove(item.id); deleting = null }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun DownloadRow(item: DownloadItem, onRemove: () -> Unit, onPlay: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val status = item.status
    val fraction = item.progress.fraction
    Surface(shape = RoundedCornerShape(16.dp), color = scheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(item.label, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val detail = listOf(item.key.flag, item.key.quality, status.label,
                        if (fraction != null && status != DownloadStatus.DONE) "${(fraction * 100).toInt()}%" else "",
                        if (item.progress.bytes > 0) formatBytes(item.progress.bytes) else "")
                    Text(detail.filter(String::isNotBlank).joinToString(" · "), color = scheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                }
                when (status) {
                    DownloadStatus.DONE -> IconButton(onClick = onPlay) {
                        Icon(Icons.Rounded.PlayArrow, "播放下载", tint = scheme.primary)
                    }
                    DownloadStatus.PAUSED -> IconButton(onClick = { OfflineDownloads.resume(item.id) }) {
                        Icon(Icons.Rounded.Download, "继续下载", tint = scheme.primary)
                    }
                    DownloadStatus.FAILED -> IconButton(onClick = { OfflineDownloads.resume(item.id) }) {
                        Icon(Icons.Rounded.Refresh, "重试下载", tint = scheme.primary)
                    }
                    else -> IconButton(onClick = { OfflineDownloads.pause(item.id) }) {
                        Icon(Icons.Rounded.Pause, "暂停下载", tint = scheme.primary)
                    }
                }
                IconButton(onClick = onRemove) {
                    Icon(Icons.Rounded.DeleteOutline, "删除下载", tint = scheme.onSurfaceVariant)
                }
            }
            if (item.error.isNotBlank()) Text(item.error, color = scheme.error,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            val bar = Modifier.fillMaxWidth().padding(top = 10.dp, end = 10.dp)
            if (status == DownloadStatus.DOWNLOADING || status == DownloadStatus.RESOLVING) {
                if (fraction == null || status == DownloadStatus.RESOLVING) LinearProgressIndicator(modifier = bar)
                else LinearProgressIndicator(progress = { fraction }, modifier = bar)
            }
        }
    }
}
