package btm.m.auraplayer.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import btm.m.auraplayer.AuraViewModel
import btm.m.auraplayer.BuildConfig
import btm.m.auraplayer.data.PROVIDER_KUGOU
import btm.m.auraplayer.data.PROVIDER_KUWO
import btm.m.auraplayer.data.PROVIDER_NETEASE
import btm.m.auraplayer.data.PROVIDER_QQ
import btm.m.auraplayer.provider.CustomSourceConfig
import btm.m.auraplayer.provider.CustomSourceStore
import btm.m.auraplayer.provider.LxSourceScript
import btm.m.auraplayer.provider.ProviderDiagnostics
import kotlinx.coroutines.CancellationException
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
    var showImportChooser by rememberSaveable { mutableStateOf(false) }
    var showTemplate by rememberSaveable { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<CustomSourceConfig?>(null) }
    val lxManager = remember { model.app.providers.lxSources }
    var lxScripts by remember { mutableStateOf(lxManager.scripts()) }
    var lxDetail by remember { mutableStateOf<LxSourceScript?>(null) }
    var importing by remember { mutableStateOf(false) }
    var diagnostics by remember { mutableStateOf<String?>(null) }

    fun launchImport(readName: suspend () -> String) {
        if (importing) return
        importing = true
        scope.launch {
            try {
                val (name, configs, scripts) = withContext(Dispatchers.IO) {
                    val name = readName()
                    model.app.providers.reload()
                    Triple(name, store.load(), lxManager.scripts())
                }
                customs = configs
                lxScripts = scripts
                Toast.makeText(
                    context,
                    tr("source_imported", "已导入音源：%s").format(name),
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                importError = error.message ?: tr("source_file_invalid", "音源文件无效")
            } finally {
                importing = false
            }
        }
    }

    val jsonPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) launchImport { store.import(uri, context.contentResolver).name }
    }

    val lxPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) launchImport { lxManager.import(uri, context.contentResolver).name }
    }

    val builtinGroup: @Composable () -> Unit = {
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
    val importedGroup: @Composable () -> Unit = {
        Group(tr("imported_sources", "已导入音源")) {
            Preference(
                title = tr("import_source", "导入音源"),
                summary = if (importing) tr("source_importing", "正在导入…") else "Clio JSON / LX Music JS",
                enabled = !importing,
            ) { showImportChooser = true }
            if (customs.isEmpty() && lxScripts.isEmpty()) {
                Text(
                    tr("imported_sources_empty", "暂无已导入音源"),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
            customs.forEach { config ->
                Preference(
                    title = config.name,
                    summary = "Clio JSON · ${config.id}",
                    enabled = !importing,
                ) { pendingDelete = config }
            }
            lxScripts.forEach { script ->
                Preference(
                    title = script.name,
                    summary = "LX Music JS · ${lxScriptSummary(script)}",
                    enabled = !importing,
                ) { lxDetail = script }
            }
        }
    }
    val toolsGroup: @Composable () -> Unit = {
        Group(tr("source_tools", "工具")) {
            Preference(
                title = tr("source_diagnostics", "音源诊断"),
                summary = tr("source_diagnostics_summary", "查看最近的换源、播放与下载解析记录"),
            ) { diagnostics = ProviderDiagnostics.read(context).ifBlank { tr("source_diagnostics_empty", "暂无记录") } }
        }
    }
    val layout = LocalAuraLayout.current
    val carWide = BuildConfig.CLIO_CAR_EDITION && layout.landscape && layout.width >= 1180f
    if (carWide) {
        val threeColumns = layout.width >= 1700f
        LazyColumn(
            pageContentModifier(),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item("sources_grid") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { builtinGroup() }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        importedGroup()
                        if (!threeColumns) toolsGroup()
                    }
                    if (threeColumns) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { toolsGroup() }
                    }
                }
            }
        }
    } else {
        LazyColumn(
            pageContentModifier(),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item("builtin_sources") { builtinGroup() }
            item("imported_sources") { importedGroup() }
            item("source_tools") { toolsGroup() }
        }
    }

    WindowDialog(
        show = showImportChooser,
        title = tr("import_source", "导入音源"),
        titleTextAlign = TextAlign.Start,
        onDismissRequest = { showImportChooser = false },
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
            Preference(
                title = tr("source_format_clio_json", "Clio 接口（.json）"),
                summary = tr("source_format_clio_json_summary", "搜索与播放接口配置，不执行脚本"),
            ) {
                showImportChooser = false
                jsonPicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            }
            Preference(title = tr("source_json_template", "查看 JSON 模板")) {
                showImportChooser = false
                showTemplate = true
            }
            Preference(
                title = tr("source_format_lx_js", "LX Music（.js）"),
                summary = tr("source_format_lx_js_summary", "导入时会运行脚本，只选择可信文件"),
            ) {
                showImportChooser = false
                lxPicker.launch(arrayOf("application/javascript", "text/javascript", "text/plain", "*/*"))
            }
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
        title = tr("source_json_template", "查看 JSON 模板"),
        titleTextAlign = TextAlign.Start,
        onDismissRequest = { showTemplate = false; showImportChooser = true },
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
            GlassDialogButton(
                onClick = { showTemplate = false; showImportChooser = true },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            ) { Text(tr("done", "完成")) }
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
    val version = script.version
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
            "用于解析所支持平台的播放和下载链接。",
        ),
    )
}
