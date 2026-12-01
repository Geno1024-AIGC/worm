package com.geno1024.ai.worm.android.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.geno1024.ai.worm.android.LoginActivity
import com.geno1024.ai.worm.android.WebCheckActivity
import com.geno1024.ai.worm.android.browser.BrowserScreen
import com.geno1024.ai.worm.android.site.Source
import com.geno1024.ai.worm.android.ui.settings.SettingsScreen
import com.geno1024.ai.worm.android.ui.SourceIcons
import com.geno1024.ai.worm.android.ui.theme.ThemePrefs
import com.geno1024.ai.worm.android.ui.theme.ThemeSettings
import com.geno1024.ai.worm.android.ui.theme.WormTheme
import kotlinx.coroutines.launch

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun WormApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val viewModel: WormViewModel = viewModel()
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(false) }
    var showBrowser by remember { mutableStateOf(false) }
    val themePrefs = remember { ThemePrefs(context.applicationContext) }
    var themeSettings by remember { mutableStateOf(themePrefs.snapshot()) }

    fun changeTheme(settings: ThemeSettings) {
        themePrefs.save(settings)
        themeSettings = settings
    }

    WormTheme(
        darkTheme = themeSettings.mode.resolved(isSystemInDarkTheme()),
        preset = themeSettings.preset,
    ) {
        val loginLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) viewModel.refreshCookies()
        }
        val storageLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocumentTree(),
        ) { uri -> if (uri != null) viewModel.useStorage(context, uri) }
        val webCheckLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) viewModel.onBrowserCheckFinished()
        }

        // System back follows the same chain as the top-bar arrow: the drawer closes
        // first, then settings/browser return to the main screen. Only back on the
        // main screen is allowed to finish the activity.
        BackHandler(enabled = (showSettings || showBrowser) && !drawerState.isOpen) {
            showSettings = false
            showBrowser = false
        }

        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                ModalDrawerSheet {
                    Text(
                        "抓取源",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                    for (source in Source.entries.sortedBy { it.label }) {
                        NavigationDrawerItem(
                            label = { Text(source.label) },
                            icon = { Icon(SourceIcons.of(source), contentDescription = null) },
                            selected = ui.source == source,
                            onClick = {
                                viewModel.selectSource(source)
                                showBrowser = false
                                showSettings = false
                                scope.launch { drawerState.close() }
                            },
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    NavigationDrawerItem(
                        label = { Text("浏览") },
                        icon = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
                        selected = showBrowser,
                        onClick = {
                            showSettings = false
                            showBrowser = true
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    NavigationDrawerItem(
                        label = { Text("设置") },
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        selected = showSettings,
                        onClick = {
                            showBrowser = false
                            showSettings = true
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    Text(
                        "从屏幕左侧滑出可随时切换抓取源",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            },
        ) {
            if (showSettings) {
                SettingsScreen(
                    onBack = { showSettings = false },
                    settings = themeSettings,
                    onSettingsChange = ::changeTheme,
                )
            } else if (showBrowser) {
                BrowserScreen(
                    treeUri = ui.storageUri,
                    onBack = { showBrowser = false },
                )
            } else {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text("Worm 媒体采集") },
                        navigationIcon = {
                            IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                Icon(Icons.Default.Menu, contentDescription = "菜单")
                            }
                        },
                    )
                },
            ) { padding ->
                Column(
                    modifier = Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("当前抓取源：${ui.source.label}", style = MaterialTheme.typography.titleMedium)

                    OutlinedTextField(
                        value = ui.subject,
                        onValueChange = viewModel::updateSubject,
                        label = { Text(ui.source.subjectHint) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    if (ui.source == Source.QZONE_ALBUM) {
                        OutlinedTextField(
                            value = ui.albumFilter,
                            onValueChange = viewModel::updateAlbumFilter,
                            label = { Text("相册名过滤（留空=全部相册）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    ui.lastRun?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text(
                        "没有抓取记录时爬全部；有记录时只爬更新。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = ui.forceAll,
                            onCheckedChange = viewModel::setForceAll,
                            enabled = !ui.running,
                        )
                        Text("强制爬全部（忽略上次抓取时间）")
                    }
                    if (ui.source == Source.ZHIHU) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = ui.upgradeZhihuImages,
                                onCheckedChange = viewModel::setUpgradeZhihuImages,
                                enabled = !ui.running,
                            )
                            Text("知乎只给缩略图时尝试大图（失败回退原图）")
                        }
                    }

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("登录态：${if (ui.loginReady) "已就绪" else "未登录"}")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        loginLauncher.launch(
                                            Intent(context, LoginActivity::class.java).apply {
                                                putExtra(LoginActivity.EXTRA_SITE, ui.source.site.name)
                                            },
                                        )
                                    },
                                ) {
                                    Icon(Icons.Default.Person, contentDescription = null)
                                    Text("登录 ${ui.source.site.label}")
                                }
                                OutlinedButton(
                                    onClick = {
                                        val removed = viewModel.clearLogin()
                                        val message = when {
                                            removed < 0 -> "抓取中，不能清除登录态"
                                            removed > 0 -> "已清除 ${ui.source.site.label} 登录态"
                                            else -> "当前没有 ${ui.source.site.label} 登录态"
                                        }
                                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                                    },
                                    enabled = !ui.running,
                                ) {
                                    Text("清除登录态")
                                }
                            }
                            Text("保存到：${ui.storageLabel}", style = MaterialTheme.typography.bodySmall)
                            Button(onClick = { storageLauncher.launch(null) }) {
                                Icon(Icons.Default.Folder, contentDescription = null)
                                Text("选择保存目录")
                            }
                        }
                    }

                    if (ui.source == Source.FACEBOOK) {
                        Text(
                            "Facebook 推荐在登录页点「手动输入」填 access_token=<token>；网页 Cookie 仅作回退。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }

                    Button(
                        onClick = { viewModel.start() },
                        enabled = !ui.running,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (!ui.running) Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Text(if (ui.running) "抓取中…" else "开始抓取")
                    }

                    ui.historyStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    ui.progress?.let { progress ->
                        val total = progress.total?.takeIf { it > 0 }
                        Text("${progress.stage} ${progress.current}${total?.let { "/$it" } ?: ""} ${progress.detail}")
                        if (total != null) {
                            LinearProgressIndicator(
                                progress = { (progress.current.toFloat() / total).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                    ui.resume?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    ui.result?.let { Text(it) }
                    ui.error?.let { Text("错误：$it", color = MaterialTheme.colorScheme.error) }
                    ui.browserCheckUrl?.let { checkUrl ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("需要网页校验", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "接口返回了风控校验页（需要浏览器执行 JS 或完成验证码）。在应用内打开它，" +
                                        "页面会自动校验并写入 Cookie，完成后回到这里重新抓取。",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                SelectionContainer {
                                    Text(checkUrl, style = MaterialTheme.typography.bodySmall)
                                }
                                Button(onClick = {
                                    webCheckLauncher.launch(
                                        Intent(context, WebCheckActivity::class.java).putExtra(
                                            WebCheckActivity.EXTRA_URL,
                                            checkUrl,
                                        ),
                                    )
                                }) {
                                    Text("打开校验页")
                                }
                                ui.browserCheckStatus?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    if (ui.warnings.isNotEmpty()) {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                            as ClipboardManager
                        val warningText = ui.warnings.joinToString("\n") { "· $it" }
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("警告", style = MaterialTheme.typography.titleSmall)
                                    TextButton(onClick = {
                                        clipboard.setPrimaryClip(
                                            ClipData.newPlainText("worm-warnings", warningText),
                                        )
                                        Toast.makeText(context, "警告已复制", Toast.LENGTH_SHORT).show()
                                    }) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = null)
                                        Text("复制")
                                    }
                                }
                                // Long-press to select as well; one shareable block keeps
                                // multi-line copies consistent with the button above.
                                SelectionContainer {
                                    Text(warningText, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("抓取历史 · ${ui.source.label}", style = MaterialTheme.typography.titleSmall)
                                if (ui.history.isNotEmpty()) {
                                    TextButton(onClick = viewModel::toggleAllHistory, enabled = !ui.running) {
                                        val allSelected = ui.history.all { it.key in ui.historySelection }
                                        Text(if (allSelected) "取消全选" else "全选")
                                    }
                                }
                            }
                            if (ui.history.isEmpty()) {
                                Text(
                                    "当前抓取源还没有抓取记录；完成一次抓取后会出现在这里。",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            } else {
                                ui.history.forEach { entry ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = entry.key in ui.historySelection,
                                            onCheckedChange = { viewModel.toggleHistory(entry.key) },
                                            enabled = !ui.running,
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Text(entry.subject)
                                            Text(entry.lastSuccessLabel, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                                Text(
                                    "更新会对所选目标做一次全量重爬，补上之前漏掉的页；已存在的文件跳过。",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Button(
                                    onClick = viewModel::updateHistory,
                                    enabled = !ui.running && ui.historySelection.isNotEmpty(),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("更新所选（${ui.historySelection.size}）")
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }
}
