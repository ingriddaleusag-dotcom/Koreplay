package com.github.tvbox.osc.mobile.ui.player

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Observer
import com.github.tvbox.osc.bean.Subtitle
import com.github.tvbox.osc.bean.SubtitleData
import com.github.tvbox.osc.subtitle.SubtitleSearchCallback
import com.github.tvbox.osc.viewmodel.SubtitleViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 字幕搜索的阶段：先搜字幕包，再展开包内文件 */
private enum class SubtitleSearchStage { Idle, Packages, Files }

/**
 * 字幕面板里的「搜索字幕 / 加载本地字幕」区块。
 * 搜索复用 core 的 SubtitleViewModel（射手网 assrt），选中文件后走
 * PlayerSession.selectExternalSubtitle 挂载，与源给的外挂字幕同一条路。
 */
@Composable
internal fun SubtitleSearchSection(session: PlayerSession, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    // 预填当前片名，去掉「片名 · 第x集」这类集数后缀
    var keyword by remember { mutableStateOf(session.title.substringBefore(" · ").trim()) }
    var stage by remember { mutableStateOf(SubtitleSearchStage.Idle) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var packages by remember { mutableStateOf<List<Subtitle>>(emptyList()) }
    var files by remember { mutableStateOf<List<Subtitle>>(emptyList()) }
    var openedPackage by remember { mutableStateOf<String?>(null) }

    val viewModel = remember { SubtitleViewModel() }
    DisposableEffect(viewModel) {
        val observer = Observer<SubtitleData> { data ->
            loading = false
            val list = data?.subtitleList
            when {
                list == null -> message = "字幕搜索失败，请检查网络后重试"
                list.isEmpty() -> message = if (stage == SubtitleSearchStage.Files) {
                    "这个字幕包里没有可用的字幕文件"
                } else {
                    "没有搜到字幕，换个关键词试试"
                }
                stage == SubtitleSearchStage.Files -> {
                    files = list
                    message = null
                }
                else -> {
                    packages = list
                    message = null
                }
            }
        }
        viewModel.searchResult.observeForever(observer)
        onDispose { viewModel.searchResult.removeObserver(observer) }
    }

    fun search() {
        val word = keyword.trim()
        if (word.isEmpty() || loading) return
        stage = SubtitleSearchStage.Packages
        loading = true
        message = null
        packages = emptyList()
        files = emptyList()
        openedPackage = null
        viewModel.searchResult(word, 1)
    }

    fun openPackage(subtitle: Subtitle) {
        if (loading) return
        stage = SubtitleSearchStage.Files
        loading = true
        message = null
        files = emptyList()
        openedPackage = subtitle.name
        viewModel.getSearchResultSubtitleUrls(subtitle)
    }

    fun pickFile(subtitle: Subtitle) {
        if (loading) return
        loading = true
        message = null
        // assrt 下载地址要先解出直链，回调不在主线程
        viewModel.getSubtitleUrl(subtitle, SubtitleSearchCallback { resolved ->
            val url = resolved.url
            scope.launch {
                loading = false
                if (url.isNullOrBlank()) {
                    message = "字幕直链获取失败，请重试"
                } else {
                    session.selectExternalSubtitle(url)
                    Toast.makeText(context, "已加载字幕：${resolved.name}", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }
            }
        })
    }

    // 本地字幕：setSubtitlePath 只认 http 地址和本地文件路径，
    // content:// 不能直挂，先把选中文件复制到 cacheDir 再挂载
    val pickLocal = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val copied = withContext(Dispatchers.IO) { copySubtitleToCache(context, uri) }
                if (copied == null) {
                    Toast.makeText(context, "字幕文件读取失败，仅支持 .srt/.ass/.ssa/.vtt", Toast.LENGTH_SHORT).show()
                } else {
                    session.selectExternalSubtitle(copied.absolutePath)
                    Toast.makeText(context, "已加载本地字幕：${copied.name}", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }
            }
        }
    }

    PanelSection("添加字幕")
    PanelRow(title = "搜索字幕", detail = if (expanded) "收起" else "射手网") {
        expanded = !expanded
    }
    if (expanded) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    singleLine = true,
                    placeholder = { Text("输入片名", fontSize = 13.sp) },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { search() }, enabled = !loading && keyword.isNotBlank()) {
                    Text("搜索")
                }
            }
            if (loading) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "正在加载…",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            message?.let {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = it,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (openedPackage != null && files.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = openedPackage.orEmpty(),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
                files.forEach { file ->
                    PanelRow(title = file.name.orEmpty()) { pickFile(file) }
                    PanelDivider()
                }
                PanelRow(title = "返回字幕包列表") {
                    files = emptyList()
                    openedPackage = null
                    stage = SubtitleSearchStage.Packages
                }
            } else {
                packages.forEach { subtitle ->
                    PanelRow(title = subtitle.name.orEmpty()) { openPackage(subtitle) }
                    PanelDivider()
                }
            }
        }
    }
    PanelRow(title = "加载本地字幕", detail = ".srt/.ass/.vtt") {
        // 字幕文件 MIME 不统一，放开类型后按扩展名校验
        pickLocal.launch(arrayOf("*/*"))
    }
}

/** 把 SAF 选中的字幕复制到 cacheDir/subtitles，扩展名不支持或读取失败返回 null */
private fun copySubtitleToCache(context: android.content.Context, uri: Uri): File? {
    val displayName = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
    val safeName = displayName?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "subtitle.srt"
    val extension = safeName.substringAfterLast('.', "").lowercase()
    if (extension !in setOf("srt", "ass", "ssa", "vtt")) return null
    val dir = File(context.cacheDir, "subtitles").apply { mkdirs() }
    val target = File(dir, safeName)
    return runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        } ?: return null
        target
    }.getOrNull()
}
