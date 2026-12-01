package btm.m.auraplayer.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.data.PROVIDER_KUGOU
import btm.m.auraplayer.data.PROVIDER_KUWO
import btm.m.auraplayer.data.PROVIDER_NETEASE
import btm.m.auraplayer.data.PROVIDER_QQ
import btm.m.auraplayer.provider.CustomSourceConfig
import btm.m.auraplayer.provider.CustomSourceStore
import btm.m.auraplayer.provider.LxSourceScript
import btm.m.auraplayer.provider.ProviderDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class BuiltInSource(val id: String, val name: String, val summary: String)

private val builtInSources = listOf(
    BuiltInSource(PROVIDER_NETEASE, "网易云音乐", "搜索、歌单与智能换源"),
    BuiltInSource(PROVIDER_QQ, "QQ 音乐", "搜索、歌单与智能换源"),
    BuiltInSource(PROVIDER_KUWO, "酷我音乐", "多平台搜索与换源"),
    BuiltInSource(PROVIDER_KUGOU, "酷狗音乐", "多平台搜索与换源"),
)

@Composable
fun SourcesPage(model: AuraViewModel, padding: PaddingValues) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { CustomSourceStore(context) }
    var enabled by remember { mutableStateOf(store.enabled()) }
    var customs by remember { mutableStateOf(store.load()) }
    var importError by remember { mutableStateOf<String?>(null) }
    var showTemplate by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<CustomSourceConfig?>(null) }
    val lxManager = remember { model.app.providers.lxSources }
    var lxScripts by remember { mutableStateOf(lxManager.scripts()) }
    var lxDetail by remember { mutableStateOf<LxSourceScript?>(null) }
    var lxImporting by remember { mutableStateOf(false) }
    var diagnostics by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { store.import(uri, context.contentResolver) }
            }
            result.onSuccess { config ->
                customs = store.load()
                model.app.providers.reload()
                Toast.makeText(
                    context,
                    tr("source_imported", "已导入音源：%s").format(config.name),
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { error ->
                importError = error.message ?: tr("source_import_failed", "音源文件无效")
            }
        }
    }

    val lxPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            lxImporting = true
            val result = withContext(Dispatchers.IO) {
                runCatching { lxManager.import(uri, context.contentResolver) }
            }
            lxImporting = false
            result.onSuccess { script ->
                lxScripts = lxManager.scripts()
                model.app.providers.reload()
                Toast.makeText(
                    context,
                    tr("lx_imported", "已导入 LX 音源：%s").format(script.name),
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { error ->
                importError = error.message ?: tr("source_import_failed", "音源文件无效")
            }
        }
    }

    LazyColumn(
        pageContentModifier(),
        contentPadding = padding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item("builtin_sources") {
            Group(tr("builtin_sources", "内置平台")) {
                builtInSources.forEach { source ->
                    SwitchPreference(
                        title = source.name,
                        summary = source.summary,
                        checked = source.id in enabled,
                    ) { checked ->
                        store.setEnabled(source.id, checked)
                        enabled = store.enabled()
                        model.app.providers.reload()
                    }
                }
            }
        }
        item("custom_sources") {
            Group(tr("custom_sources", "自定义音源")) {
                if (customs.isEmpty()) {
                    Text(
                        tr(
                            "custom_sources_empty",
                            "尚未导入自定义音源。导入 JSON 文件后，它会参与多平台搜索与智能换源。",
                        ),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
                customs.forEach { config ->
                    Preference(
                        title = config.name,
                        summary = tr("custom_source_summary", "%s · 点击删除").format(config.id),
                    ) { pendingDelete = config }
                }
                Preference(
                    title = tr("import_source", "导入音源文件"),
                    summary = tr("import_source_summary", "选择 Clio 音源 JSON 文件；不执行文件中的代码"),
                ) {
                    picker.launch(arrayOf("application/json"))
                }
                Preference(
                    title = tr("source_format", "查看音源格式"),
                    summary = tr("source_format_summary", "搜索与直链接口的字段映射说明"),
                ) { showTemplate = true }
            }
        }
        item("lx_sources") {
            Group(tr("lx_sources", "LX Music 音源（.js）")) {
                if (lxScripts.isEmpty()) {
                    Text(
                        tr(
                            "lx_sources_empty",
                            "尚未导入 LX 音源。导入 .js 脚本后，它会优先为对应平台提供完整播放与下载链接。",
                        ),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                }
                lxScripts.forEach { script ->
                    Preference(
                        title = script.name,
                        summary = lxScriptSummary(script),
                    ) { lxDetail = script }
                }
                Preference(
                    title = tr("import_lx_source", "导入 LX 音源（.js）"),
                    summary = if (lxImporting) {
                        tr("lx_source_importing", "正在初始化脚本，请稍候…")
                    } else {
                        tr(
                            "import_lx_source_summary",
                            "选择 LX Music 音源脚本。脚本在应用内 WebView 中运行，网络请求由应用代发",
                        )
                    },
                    enabled = !lxImporting,
                ) {
                    lxPicker.launch(arrayOf("application/javascript", "text/javascript", "text/plain", "*/*"))
                }
                Preference(
                    title = tr("source_diagnostics", "音源诊断"),
                    summary = tr("source_diagnostics_summary", "查看最近的换源、播放与下载解析记录"),
                ) { diagnostics = ProviderDiagnostics.read(context).ifBlank { tr("source_diagnostics_empty", "暂无记录") } }
            }
        }
        item("sources_note") {
            Text(
                tr(
                    "sources_note",
                    "自定义音源只发起你配置的 HTTP 请求。接口需要返回 JSON 搜索结果；直链接口返回 URL 文本或包含 url 字段的 JSON。",
                ),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }

    WindowDialog(
        show = diagnostics != null,
        title = tr("source_diagnostics", "音源诊断"),
        titleTextAlign = TextAlign.Start,
        onDismissRequest = { diagnostics = null },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                diagnostics.orEmpty(),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
    }

    WindowDialog(
        show = showTemplate,
        title = tr("source_format", "音源格式"),
        titleTextAlign = TextAlign.Start,
        onDismissRequest = { showTemplate = false },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                CustomSourceConfig.TEMPLATE,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Text(
                tr(
                    "source_template_hint",
                    "itemsPath 支持点路径（例如 data.songs）；字段同样支持点路径。durationUnit 可为 ms 或 s。",
                ),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }

    WindowDialog(
        show = importError != null,
        title = tr("source_import_failed", "导入失败"),
        summary = importError,
        titleTextAlign = TextAlign.Start,
        summaryTextAlign = TextAlign.Start,
        onDismissRequest = { importError = null },
    ) {
        GlassDialogButton(
            onClick = { importError = null },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColorsPrimary(),
        ) {
            Text(tr("done", "完成"))
        }
    }

    val deleteTarget = pendingDelete
    WindowDialog(
        show = deleteTarget != null,
        title = tr("delete_source", "删除这个音源？"),
        summary = deleteTarget?.name,
        titleTextAlign = TextAlign.Start,
        summaryTextAlign = TextAlign.Start,
        onDismissRequest = { pendingDelete = null },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassDialogButton(
                onClick = { pendingDelete = null },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(tr("cancel", "取消"))
            }
            GlassDialogButton(
                onClick = {
                    val target = deleteTarget ?: return@GlassDialogButton
                    store.save(store.load().filterNot { it.id == target.id })
                    customs = store.load()
                    model.app.providers.reload()
                    pendingDelete = null
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) {
                Text(tr("delete", "删除"))
            }
        }
    }

    val lxTarget = lxDetail
    WindowDialog(
        show = lxTarget != null,
        title = lxTarget?.name.orEmpty(),
        summary = lxTarget?.let(::lxScriptDetail),
        titleTextAlign = TextAlign.Start,
        summaryTextAlign = TextAlign.Start,
        onDismissRequest = { lxDetail = null },
    ) {
        val target = lxTarget ?: return@WindowDialog
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassDialogButton(
                onClick = {
                    lxManager.setEnabled(target, !target.enabled)
                    lxScripts = lxManager.scripts()
                    model.app.providers.reload()
                    lxDetail = lxScripts.firstOrNull { it.id == target.id }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) {
                Text(
                    if (target.enabled) tr("source_disable", "停用这个音源")
                    else tr("source_enable", "启用这个音源"),
                )
            }
            GlassDialogButton(
                onClick = {
                    lxManager.delete(target)
                    lxScripts = lxManager.scripts()
                    model.app.providers.reload()
                    lxDetail = null
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(tr("delete", "删除"))
            }
            GlassDialogButton(
                onClick = { lxDetail = null },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(tr("cancel", "取消"))
            }
        }
    }
}

private fun lxScriptSummary(script: LxSourceScript): String {
    val version = script.version.ifBlank { tr("lx_source_generic", "LX 音源") }
    val platforms = if (script.sourceIds.isEmpty()) {
        ""
    } else {
        tr("lx_source_platform_count", "%d 个平台").format(script.sourceIds.size)
    }
    val state = if (script.enabled) tr("source_state_on", "已启用") else tr("source_state_off", "已停用")
    return listOf(version, platforms, state).filter(String::isNotBlank).joinToString(" · ")
}

private fun lxScriptDetail(script: LxSourceScript): String = buildString {
    append(lxScriptSummary(script))
    if (script.sourceIds.isNotEmpty()) {
        append('\n')
        append(script.sourceIds.joinToString(" / ") { it.uppercase() })
    }
    append('\n')
    append(
        tr(
            "lx_source_detail",
            "内置平台取不到播放链接时，会按顺序尝试已启用的 LX 音源。",
        ),
    )
}
