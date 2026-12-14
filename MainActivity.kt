package com.xplore.multitab

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : FragmentActivity() {
    private val legacyPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ensureStoragePermission()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = XploreColors.Gold,
                secondary = XploreColors.Cyan,
                background = XploreColors.BgRoot,
                surface = XploreColors.BgPane
            )) {
                XploreMultiTabApp(onRequestPermission = { ensureStoragePermission(forcePrompt = true) })
            }
        }
    }

    private fun ensureStoragePermission(forcePrompt: Boolean = false) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (!Environment.isExternalStorageManager()) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:$packageName")
                    })
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            }
        } else {
            val needed = arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            if (forcePrompt || needed.any { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }) {
                legacyPermLauncher.launch(needed)
            }
        }
    }
}

@Composable
fun XploreMultiTabApp(onRequestPermission: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("xplore_multitab_prefs", Context.MODE_PRIVATE) }
    val rootStorage = remember { Environment.getExternalStorageDirectory().absolutePath }

    var leftTabs by remember {
        mutableStateOf(listOf(
            TabState(path = rootStorage, title = "التخزين الداخلي"),
            TabState(path = "$rootStorage/Download", title = "التنزيلات")
        ))
    }
    var rightTabs by remember {
        mutableStateOf(listOf(
            TabState(path = "$rootStorage/Documents", title = "المستندات"),
            TabState(path = "$rootStorage/DCIM", title = "الصور")
        ))
    }
    var leftActiveIdx by remember { mutableIntStateOf(0) }
    var rightActiveIdx by remember { mutableIntStateOf(0) }
    var activeSide by remember { mutableStateOf(PaneSide.LEFT) }
    var dualPaneMode by remember { mutableStateOf(true) }

    var showHidden by remember { mutableStateOf(false) }
    var sortField by remember { mutableStateOf(SortField.NAME) }
    var sortAsc by remember { mutableStateOf(true) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var activeOverlay by remember { mutableStateOf<ActiveOverlay>(ActiveOverlay.None) }
    var busyMessage by remember { mutableStateOf<String?>(null) }

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf<File?>(null) }
    var showDeleteConfirm by remember { mutableStateOf<List<File>?>(null) }
    var showBookmarksDialog by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showSearchBar by remember { mutableStateOf(false) }
    var bookmarks by remember {
        mutableStateOf(
            prefs.getStringSet("bookmarks", setOf(rootStorage, "$rootStorage/Download", "$rootStorage/DCIM", "$rootStorage/Documents", "/"))
                .orEmpty().toList().sorted()
        )
    }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    fun getTabs(side: PaneSide) = if (side == PaneSide.LEFT) leftTabs else rightTabs
    fun getIdx(side: PaneSide) = (if (side == PaneSide.LEFT) leftActiveIdx else rightActiveIdx).coerceIn(0, (getTabs(side).size - 1).coerceAtLeast(0))
    fun setTabs(side: PaneSide, list: List<TabState>) { if (side == PaneSide.LEFT) leftTabs = list else rightTabs = list }
    fun setIdx(side: PaneSide, idx: Int) { if (side == PaneSide.LEFT) leftActiveIdx = idx else rightActiveIdx = idx }

    fun updateActiveTab(side: PaneSide, transform: (TabState) -> TabState) {
        val list = getTabs(side).toMutableList()
        val i = getIdx(side)
        if (i in list.indices) { list[i] = transform(list[i]); setTabs(side, list) }
    }

    fun addNewTab(side: PaneSide, path: String = rootStorage) {
        val f = File(path)
        val validPath = if (f.exists() && f.isDirectory) f.absolutePath else rootStorage
        val newTab = TabState(path = validPath, title = File(validPath).name.ifBlank { "/" })
        val list = getTabs(side) + newTab
        setTabs(side, list)
        setIdx(side, list.lastIndex)
        activeSide = side
    }

    fun closeTab(side: PaneSide, index: Int) {
        val list = getTabs(side).toMutableList()
        if (list.size <= 1) { toast("يجب بقاء صفحة واحدة على الأقل في اللوح"); return }
        list.removeAt(index)
        setTabs(side, list)
        if (getIdx(side) >= list.size) setIdx(side, list.lastIndex)
    }

    val activeTab = getTabs(activeSide)[getIdx(activeSide)]
    val oppositeSide = if (activeSide == PaneSide.LEFT) PaneSide.RIGHT else PaneSide.LEFT
    val oppositeTab = getTabs(oppositeSide)[getIdx(oppositeSide)]
    fun selectedFilesInActive(): List<File> = activeTab.selectedPaths.map { File(it) }.filter { it.exists() }

    fun openFileSmart(file: File) {
        if (ArchiveEngine.isZipLike(file)) {
            updateActiveTab(activeSide) { it.copy(zipBrowseFile = file.absolutePath, zipInnerDir = "", selectedPaths = emptySet()) }
            return
        }
        when (file.extension.lowercase()) {
            "txt", "kt", "java", "xml", "json", "yml", "yaml", "md", "html", "css", "js", "py", "sh", "log", "csv", "ini", "cfg", "properties", "gradle" -> {
                activeOverlay = ActiveOverlay.TextEditor(file)
            }
            "png", "jpg", "jpeg", "webp", "bmp", "gif" -> activeOverlay = ActiveOverlay.ImageViewer(file)
            "pdf" -> activeOverlay = ActiveOverlay.PdfViewer(file)
            "mp4", "mkv", "webm", "3gp", "avi" -> activeOverlay = ActiveOverlay.MediaViewer(file, isVideo = true)
            "mp3", "wav", "ogg", "m4a", "flac", "aac" -> activeOverlay = ActiveOverlay.MediaViewer(file, isVideo = false)
            "db", "sqlite", "sqlite3" -> activeOverlay = ActiveOverlay.SqliteViewer(file)
            else -> FileOps.openExternal(context, file)
        }
    }

    fun runFileTransfer(isMove: Boolean) {
        val sources = selectedFilesInActive()
        if (sources.isEmpty()) { toast("حدّد ملفاً أو مجلداً أولاً"); return }
        val destDir = File(oppositeTab.path)
        busyMessage = if (isMove) "جارٍ نقل ${sources.size} عنصر..." else "جارٍ نسخ ${sources.size} عنصر..."
        scope.launch(Dispatchers.IO) {
            var ok = 0
            for (s in sources) if (if (isMove) FileOps.moveRecursive(s, destDir) else FileOps.copyRecursive(s, destDir)) ok++
            withContext(Dispatchers.Main) {
                busyMessage = null
                updateActiveTab(activeSide) { it.copy(selectedPaths = emptySet()) }
                refreshTick++
                toast(if (isMove) "تم نقل $ok عنصر إلى ${destDir.name}" else "تم نسخ $ok عنصر إلى ${destDir.name}")
            }
        }
    }

    fun runZipAction() {
        val zipPath = activeTab.zipBrowseFile
        if (zipPath != null) {
            val destDir = File(oppositeTab.path)
            busyMessage = "جارٍ فك ضغط الأرشيف..."
            scope.launch(Dispatchers.IO) {
                val count = ArchiveEngine.extractAll(zipPath, destDir)
                withContext(Dispatchers.Main) { busyMessage = null; refreshTick++; toast("تم استخراج $count ملف إلى ${destDir.name}") }
            }
            return
        }
        val sources = selectedFilesInActive()
        if (sources.isEmpty()) { toast("حدّد ملفات لضغطها ZIP أو افتح ملف ZIP لفكه"); return }
        val destZip = File(File(oppositeTab.path), if (sources.size == 1) "${sources.first().nameWithoutExtension}.zip" else "archive_${System.currentTimeMillis() % 10000}.zip")
        busyMessage = "جارٍ إنشاء أرشيف ZIP..."
        scope.launch(Dispatchers.IO) {
            val count = ArchiveEngine.compressToZip(sources, destZip)
            withContext(Dispatchers.Main) {
                busyMessage = null
                updateActiveTab(activeSide) { it.copy(selectedPaths = emptySet()) }
                refreshTick++
                toast("تم ضغط $count ملف في ${destZip.name}")
            }
        }
    }

    Box(Modifier.fillMaxSize().background(XploreColors.BgRoot).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            // Top Luxury Bar
            Row(
                Modifier.fillMaxWidth().background(XploreColors.BgHeader).padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("X-plore", color = XploreColors.Gold, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                Spacer(Modifier.width(4.dp))
                Text("Multi-Tab Pro", color = XploreColors.Cyan, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { showSearchBar = !showSearchBar }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Search, "بحث", tint = if (showSearchBar) XploreColors.Cyan else XploreColors.TextPrimary, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = { showBookmarksDialog = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Star, "المفضلة", tint = XploreColors.Gold, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = { dualPaneMode = !dualPaneMode }, modifier = Modifier.size(32.dp)) {
                    Icon(if (dualPaneMode) Icons.Default.ViewStream else Icons.Default.ViewColumn, "لوح/لوحين", tint = XploreColors.TextPrimary, modifier = Modifier.size(19.dp))
                }
                Box {
                    IconButton(onClick = { showSortMenu = true }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.MoreVert, "المزيد", tint = XploreColors.TextPrimary, modifier = Modifier.size(19.dp))
                    }
                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                        SortField.entries.forEach { sf ->
                            DropdownMenuItem(
                                text = { Text("فرز حسب: ${sf.labelAr}" + if (sortField == sf) (if (sortAsc) " ↑" else " ↓") else "") },
                                onClick = { if (sortField == sf) sortAsc = !sortAsc else { sortField = sf; sortAsc = true }; showSortMenu = false }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text(if (showHidden) "إخفاء الملفات المخفية" else "إظهار الملفات المخفية") }, onClick = { showHidden = !showHidden; showSortMenu = false })
                        DropdownMenuItem(text = { Text("فتح جذر النظام / (Root)") }, onClick = { addNewTab(activeSide, "/"); showSortMenu = false })
                        DropdownMenuItem(text = { Text("منح صلاحية التخزين الكامل") }, onClick = { onRequestPermission(); showSortMenu = false })
                    }
                }
            }

            if (showSearchBar) {
                Row(Modifier.fillMaxWidth().background(XploreColors.BgPane).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = activeTab.searchQuery,
                        onValueChange = { q -> updateActiveTab(activeSide) { it.copy(searchQuery = q) } },
                        placeholder = { Text("بحث داخل التبويب النشط...", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    if (activeTab.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { updateActiveTab(activeSide) { it.copy(searchQuery = "") } }) {
                            Icon(Icons.Default.Close, "مسح", tint = XploreColors.TextSecondary)
                        }
                    }
                }
            }

            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (dualPaneMode || activeSide == PaneSide.LEFT) {
                    FilePaneSection(
                        tabs = leftTabs, activeTabIdx = getIdx(PaneSide.LEFT), isActiveSide = activeSide == PaneSide.LEFT,
                        showHidden = showHidden, sortField = sortField, sortAsc = sortAsc, refreshTick = refreshTick,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onFocusSide = { activeSide = PaneSide.LEFT },
                        onSelectTab = { idx -> leftActiveIdx = idx; activeSide = PaneSide.LEFT },
                        onAddTab = { addNewTab(PaneSide.LEFT, leftTabs[getIdx(PaneSide.LEFT)].path) },
                        onCloseTab = { idx -> closeTab(PaneSide.LEFT, idx) },
                        onUpdateTab = { fn -> updateActiveTab(PaneSide.LEFT, fn) },
                        onOpenFile = { f -> activeSide = PaneSide.LEFT; openFileSmart(f) }
                    )
                }

                XploreCenterActionBar(
                    hasSelection = activeTab.selectedPaths.isNotEmpty(),
                    inZipMode = activeTab.zipBrowseFile != null,
                    onCopy = { runFileTransfer(false) },
                    onMove = { runFileTransfer(true) },
                    onNewFolder = { showNewFolderDialog = true },
                    onRename = {
                        val sel = selectedFilesInActive()
                        if (sel.size == 1) showRenameDialog = sel.first() else toast("حدّد عنصراً واحداً لإعادة التسمية")
                    },
                    onDelete = {
                        val sel = selectedFilesInActive()
                        if (sel.isNotEmpty()) showDeleteConfirm = sel else toast("حدّد ملفات للحذف")
                    },
                    onZip = { runZipAction() },
                    onShare = { FileOps.shareFiles(context, selectedFilesInActive()) },
                    onDuplicateTab = { addNewTab(activeSide, activeTab.path) },
                    onNetwork = { activeOverlay = ActiveOverlay.NetworkHub(File(activeTab.path)) },
                    onServers = { activeOverlay = ActiveOverlay.ServersPanel(File(activeTab.path)) },
                    onVault = { activeOverlay = ActiveOverlay.VaultPanel(File(activeTab.path)) },
                    onSync = { activeOverlay = ActiveOverlay.FolderSyncPanel(File(activeTab.path), File(oppositeTab.path)) },
                    onDiskMap = { activeOverlay = ActiveOverlay.DiskMap(File(activeTab.path)) },
                    onApps = { activeOverlay = ActiveOverlay.AppManager },
                    onShell = { activeOverlay = ActiveOverlay.RootShellPanel(File(activeTab.path)) },
                    onHex = {
                        val sel = selectedFilesInActive().firstOrNull { it.isFile }
                        if (sel != null) activeOverlay = ActiveOverlay.HexViewer(sel) else toast("حدّد ملفاً لعرضه بـ Hex")
                    },
                    onProps = { activeOverlay = ActiveOverlay.FileProperties(selectedFilesInActive().firstOrNull() ?: File(activeTab.path)) }
                )

                if (dualPaneMode || activeSide == PaneSide.RIGHT) {
                    FilePaneSection(
                        tabs = rightTabs, activeTabIdx = getIdx(PaneSide.RIGHT), isActiveSide = activeSide == PaneSide.RIGHT,
                        showHidden = showHidden, sortField = sortField, sortAsc = sortAsc, refreshTick = refreshTick,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onFocusSide = { activeSide = PaneSide.RIGHT },
                        onSelectTab = { idx -> rightActiveIdx = idx; activeSide = PaneSide.RIGHT },
                        onAddTab = { addNewTab(PaneSide.RIGHT, rightTabs[getIdx(PaneSide.RIGHT)].path) },
                        onCloseTab = { idx -> closeTab(PaneSide.RIGHT, idx) },
                        onUpdateTab = { fn -> updateActiveTab(PaneSide.RIGHT, fn) },
                        onOpenFile = { f -> activeSide = PaneSide.RIGHT; openFileSmart(f) }
                    )
                }
            }
        }

        // All Full-Screen Overlays
        when (val ov = activeOverlay) {
            ActiveOverlay.None -> Unit
            is ActiveOverlay.TextEditor -> TextEditorOverlay(ov.file, { activeOverlay = ActiveOverlay.None }, ::toast)
            is ActiveOverlay.HexViewer -> HexViewerOverlay(ov.file) { activeOverlay = ActiveOverlay.None }
            is ActiveOverlay.ImageViewer -> ImageViewerOverlay(ov.file) { activeOverlay = ActiveOverlay.None }
            is ActiveOverlay.PdfViewer -> PdfViewerOverlay(ov.file) { activeOverlay = ActiveOverlay.None }
            is ActiveOverlay.MediaViewer -> MediaViewerOverlay(ov.file, ov.isVideo) { activeOverlay = ActiveOverlay.None }
            is ActiveOverlay.SqliteViewer -> SqliteViewerOverlay(ov.file) { activeOverlay = ActiveOverlay.None }
            is ActiveOverlay.DiskMap -> DiskMapOverlay(
                ov.dir,
                onNavigate = { targetDir ->
                    updateActiveTab(activeSide) { it.copy(path = targetDir.absolutePath, title = targetDir.name.ifBlank { "/" }, zipBrowseFile = null) }
                    activeOverlay = ActiveOverlay.None
                },
                onClose = { activeOverlay = ActiveOverlay.None }
            )
            ActiveOverlay.AppManager -> AppManagerOverlay(File(oppositeTab.path), { activeOverlay = ActiveOverlay.None; refreshTick++ }, ::toast)
            is ActiveOverlay.ServersPanel -> ServersPanelOverlay(ov.rootDir, { activeOverlay = ActiveOverlay.None }, ::toast)
            is ActiveOverlay.NetworkHub -> NetworkHubOverlay(ov.localDir, { activeOverlay = ActiveOverlay.None; refreshTick++ }, ::toast)
            is ActiveOverlay.VaultPanel -> VaultPanelOverlay(ov.localDir, selectedFilesInActive(), { activeOverlay = ActiveOverlay.None; refreshTick++ }, ::toast)
            is ActiveOverlay.RootShellPanel -> RootShellOverlay(ov.workDir) { activeOverlay = ActiveOverlay.None; refreshTick++ }
            is ActiveOverlay.FolderSyncPanel -> FolderSyncOverlay(ov.sourceDir, ov.targetDir, { activeOverlay = ActiveOverlay.None }, { refreshTick++ })
            is ActiveOverlay.FileProperties -> FilePropertiesOverlay(ov.file) { activeOverlay = ActiveOverlay.None }
        }

        if (busyMessage != null) {
            Box(Modifier.fillMaxSize().background(XploreColors.BgRoot.copy(alpha = 0.72f)), contentAlignment = Alignment.Center) {
                Surface(color = XploreColors.BgHeader, shape = MaterialTheme.shapes.medium, border = BorderStroke(1.dp, XploreColors.Gold)) {
                    Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = XploreColors.Gold, modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(busyMessage!!, color = XploreColors.TextPrimary, fontSize = 13.sp)
                    }
                }
            }
        }
    }

    if (showNewFolderDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = { Text("مجلد جديد") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("اسم المجلد") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    val clean = name.trim()
                    if (clean.isNotEmpty()) {
                        val created = File(activeTab.path, clean).mkdirs()
                        refreshTick++
                        toast(if (created) "تم إنشاء المجلد" else "تعذر إنشاء المجلد")
                    }
                    showNewFolderDialog = false
                }) { Text("إنشاء", color = XploreColors.Gold) }
            },
            dismissButton = { TextButton(onClick = { showNewFolderDialog = false }) { Text("إلغاء") } }
        )
    }

    showRenameDialog?.let { target ->
        var newName by remember(target) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = null },
            title = { Text("إعادة التسمية") },
            text = { OutlinedTextField(value = newName, onValueChange = { newName = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    val clean = newName.trim()
                    if (clean.isNotEmpty() && clean != target.name) {
                        val ok = target.renameTo(File(target.parentFile, clean))
                        updateActiveTab(activeSide) { it.copy(selectedPaths = emptySet()) }
                        refreshTick++
                        toast(if (ok) "تم تغيير الاسم" else "فشلت إعادة التسمية")
                    }
                    showRenameDialog = null
                }) { Text("حفظ", color = XploreColors.Gold) }
            },
            dismissButton = { TextButton(onClick = { showRenameDialog = null }) { Text("إلغاء") } }
        )
    }

    showDeleteConfirm?.let { list ->
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = null },
            title = { Text("تأكيد الحذف") },
            text = { Text("هل تريد حذف ${list.size} عنصر نهائياً؟") },
            confirmButton = {
                TextButton(onClick = {
                    val targets = list
                    showDeleteConfirm = null
                    scope.launch(Dispatchers.IO) {
                        var deleted = 0
                        for (f in targets) if (f.deleteRecursively()) deleted++
                        withContext(Dispatchers.Main) {
                            updateActiveTab(activeSide) { it.copy(selectedPaths = emptySet()) }
                            refreshTick++
                            toast("تم حذف $deleted عنصر")
                        }
                    }
                }) { Text("حذف", color = XploreColors.Danger) }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = null }) { Text("إلغاء") } }
        )
    }

    if (showBookmarksDialog) {
        AlertDialog(
            onDismissRequest = { showBookmarksDialog = false },
            title = { Text("المفضلة (Bookmarks)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            val updated = (bookmarks + activeTab.path).distinct().sorted()
                            bookmarks = updated
                            prefs.edit().putStringSet("bookmarks", updated.toSet()).apply()
                            toast("تمت إضافة المجلد للمفضلة")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = XploreColors.Gold),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("+ إضافة التبويب الحالي", color = XploreColors.BgRoot, fontWeight = FontWeight.Bold) }
                    bookmarks.forEach { path ->
                        Row(
                            Modifier.fillMaxWidth().background(XploreColors.BgPane, MaterialTheme.shapes.small)
                                .clickable { addNewTab(activeSide, path); showBookmarksDialog = false }.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Folder, null, tint = XploreColors.FolderAmber, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(path, color = XploreColors.TextPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = {
                                val updated = bookmarks - path
                                bookmarks = updated
                                prefs.edit().putStringSet("bookmarks", updated.toSet()).apply()
                            }, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Default.Delete, "إزالة", tint = XploreColors.Danger, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBookmarksDialog = false }) { Text("إغلاق") } }
        )
    }
}

@Composable
private fun FilePaneSection(
    tabs: List<TabState>,
    activeTabIdx: Int,
    isActiveSide: Boolean,
    showHidden: Boolean,
    sortField: SortField,
    sortAsc: Boolean,
    refreshTick: Int,
    modifier: Modifier,
    onFocusSide: () -> Unit,
    onSelectTab: (Int) -> Unit,
    onAddTab: () -> Unit,
    onCloseTab: (Int) -> Unit,
    onUpdateTab: ((TabState) -> TabState) -> Unit,
    onOpenFile: (File) -> Unit
) {
    val tab = tabs[activeTabIdx.coerceIn(0, tabs.lastIndex)]
    val rows by produceState(
        initialValue = emptyList<TreeRowItem>(),
        tab.path, tab.expandedPaths, tab.zipBrowseFile, tab.zipInnerDir, tab.searchQuery, showHidden, sortField, sortAsc, refreshTick
    ) {
        value = withContext(Dispatchers.IO) {
            if (tab.zipBrowseFile != null) ArchiveEngine.listZipEntries(tab.zipBrowseFile, tab.zipInnerDir)
            else FileOps.buildTreeRows(File(tab.path), tab.expandedPaths, showHidden, sortField, sortAsc, tab.searchQuery)
        }
    }

    Column(
        modifier = modifier.background(XploreColors.BgPane)
            .border(if (isActiveSide) 1.dp else 0.5.dp, if (isActiveSide) XploreColors.Gold.copy(alpha = 0.7f) else XploreColors.Border)
            .clickable { onFocusSide() }
    ) {
        Row(
            Modifier.fillMaxWidth().background(XploreColors.BgRoot).horizontalScroll(rememberScrollState()).padding(horizontal = 3.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            tabs.forEachIndexed { idx, t ->
                val selected = idx == activeTabIdx
                Row(
                    Modifier.background(if (selected) XploreColors.BgTabActive else XploreColors.BgTabInactive, MaterialTheme.shapes.extraSmall)
                        .border(0.7.dp, if (selected && isActiveSide) XploreColors.Gold else XploreColors.Border, MaterialTheme.shapes.extraSmall)
                        .clickable { onSelectTab(idx) }.padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(t.title, color = if (selected) XploreColors.GoldSoft else XploreColors.TextSecondary, fontSize = 10.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 88.dp))
                    if (tabs.size > 1) {
                        Spacer(Modifier.width(3.dp))
                        Icon(Icons.Default.Close, "إغلاق", tint = XploreColors.TextSecondary, modifier = Modifier.size(12.dp).clickable { onCloseTab(idx) })
                    }
                }
            }
            Box(
                Modifier.background(XploreColors.BgHeader, MaterialTheme.shapes.extraSmall)
                    .border(0.7.dp, XploreColors.Cyan.copy(alpha = 0.6f), MaterialTheme.shapes.extraSmall)
                    .clickable { onAddTab() }.padding(horizontal = 6.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.Add, "صفحة جديدة", tint = XploreColors.Cyan, modifier = Modifier.size(14.dp)) }
        }

        Row(Modifier.fillMaxWidth().background(XploreColors.BgHeader).padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = {
                    onFocusSide()
                    if (tab.zipBrowseFile != null) {
                        if (tab.zipInnerDir.isEmpty()) onUpdateTab { it.copy(zipBrowseFile = null, zipInnerDir = "") }
                        else onUpdateTab { it.copy(zipInnerDir = tab.zipInnerDir.trimEnd('/').substringBeforeLast('/', "")) }
                    } else {
                        val parent = File(tab.path).parentFile
                        if (parent != null && parent.canRead()) onUpdateTab { it.copy(path = parent.absolutePath, title = parent.name.ifBlank { "/" }, selectedPaths = emptySet()) }
                    }
                },
                modifier = Modifier.size(26.dp)
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "للأعلى", tint = XploreColors.Gold, modifier = Modifier.size(16.dp)) }
            Text(
                if (tab.zipBrowseFile != null) "ZIP: ${File(tab.zipBrowseFile).name}/${tab.zipInnerDir}" else tab.path,
                color = XploreColors.TextSecondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp)
            )
            if (tab.selectedPaths.isNotEmpty()) Text("${tab.selectedPaths.size}", color = XploreColors.Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 4.dp))
        }

        LazyColumn(Modifier.fillMaxSize()) {
            items(rows, key = { if (it.isZipEntry) "zip:${it.zipEntryName}" else it.file.absolutePath }) { row ->
                val isSelected = !row.isZipEntry && tab.selectedPaths.contains(row.file.absolutePath)
                Row(
                    Modifier.fillMaxWidth().background(if (isSelected) XploreColors.BgRowSelected else XploreColors.BgPane)
                        .clickable {
                            onFocusSide()
                            if (row.isZipEntry) {
                                if (row.zipEntryIsDir) onUpdateTab { it.copy(zipInnerDir = row.zipEntryName.trimEnd('/')) }
                            } else if (row.file.isDirectory) {
                                onUpdateTab { it.copy(path = row.file.absolutePath, title = row.file.name.ifBlank { "/" }, selectedPaths = emptySet(), searchQuery = "") }
                            } else onOpenFile(row.file)
                        }
                        .padding(start = (4 + row.depth * 14).dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!row.isZipEntry && row.file.isDirectory) {
                        Icon(
                            if (row.isExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                            "توسيع", tint = XploreColors.TextSecondary,
                            modifier = Modifier.size(18.dp).clickable {
                                onFocusSide()
                                val p = row.file.absolutePath
                                onUpdateTab { it.copy(expandedPaths = if (it.expandedPaths.contains(p)) it.expandedPaths - p else it.expandedPaths + p) }
                            }
                        )
                    } else Spacer(Modifier.width(18.dp))

                    val isDir = if (row.isZipEntry) row.zipEntryIsDir else row.file.isDirectory
                    val displayName = if (row.isZipEntry) row.zipEntryName.trimEnd('/').substringAfterLast('/') else row.file.name
                    val ext = displayName.substringAfterLast('.', "").lowercase()
                    val (ico, tint) = when {
                        isDir -> Icons.Default.Folder to XploreColors.FolderAmber
                        ext in setOf("zip", "rar", "7z", "tar", "gz") -> Icons.Default.FolderZip to XploreColors.ZipOrange
                        ext == "apk" -> Icons.Default.Android to XploreColors.ApkGreen
                        ext == "pdf" -> Icons.Default.PictureAsPdf to XploreColors.Danger
                        ext in setOf("png", "jpg", "jpeg", "webp", "gif") -> Icons.Default.Image to XploreColors.MediaPink
                        ext in setOf("mp4", "mkv", "avi", "webm", "mp3", "wav", "flac") -> Icons.Default.PlayCircle to XploreColors.Cyan
                        ext in setOf("db", "sqlite") -> Icons.Default.Storage to XploreColors.GoldSoft
                        else -> Icons.Default.Description to XploreColors.TextSecondary
                    }
                    Icon(ico, null, tint = tint, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.weight(1f)) {
                        Text(displayName, color = XploreColors.TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val meta = when {
                            row.isZipEntry && row.zipEntryIsDir -> "مجلد مضغوط"
                            row.isZipEntry -> FileOps.formatSize(row.zipEntrySize)
                            row.file.isDirectory -> FileOps.formatDate(row.file.lastModified())
                            else -> "${FileOps.formatSize(row.file.length())} • ${FileOps.formatDate(row.file.lastModified())}"
                        }
                        Text(meta, color = XploreColors.TextSecondary, fontSize = 9.sp, maxLines = 1)
                    }
                    if (!row.isZipEntry) {
                        Box(
                            Modifier.size(22.dp).clickable {
                                onFocusSide()
                                val p = row.file.absolutePath
                                onUpdateTab { it.copy(selectedPaths = if (it.selectedPaths.contains(p)) it.selectedPaths - p else it.selectedPaths + p) }
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(if (isSelected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank, "تحديد", tint = if (isSelected) XploreColors.Gold else XploreColors.Border, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                HorizontalDivider(color = XploreColors.Border.copy(alpha = 0.45f), thickness = 0.5.dp)
            }
        }
    }
}

@Composable
private fun XploreCenterActionBar(
    hasSelection: Boolean,
    inZipMode: Boolean,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onNewFolder: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onZip: () -> Unit,
    onShare: () -> Unit,
    onDuplicateTab: () -> Unit,
    onNetwork: () -> Unit,
    onServers: () -> Unit,
    onVault: () -> Unit,
    onSync: () -> Unit,
    onDiskMap: () -> Unit,
    onApps: () -> Unit,
    onShell: () -> Unit,
    onHex: () -> Unit,
    onProps: () -> Unit
) {
    Column(
        modifier = Modifier.width(44.dp).fillMaxHeight().background(XploreColors.BgCenterBar)
            .border(0.5.dp, XploreColors.Border).verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        CenterBtn(Icons.Default.ContentCopy, "نسخ", if (hasSelection) XploreColors.Gold else XploreColors.TextSecondary, onCopy)
        CenterBtn(Icons.AutoMirrored.Filled.DriveFileMove, "نقل", if (hasSelection) XploreColors.Cyan else XploreColors.TextSecondary, onMove)
        CenterBtn(Icons.Default.CreateNewFolder, "مجلد", XploreColors.FolderAmber, onNewFolder)
        CenterBtn(Icons.Default.Edit, "تسمية", XploreColors.TextPrimary, onRename)
        CenterBtn(Icons.Default.Delete, "حذف", if (hasSelection) XploreColors.Danger else XploreColors.TextSecondary, onDelete)
        CenterBtn(Icons.Default.FolderZip, if (inZipMode) "فك" else "ضغط", XploreColors.ZipOrange, onZip)
        CenterBtn(Icons.Default.Share, "مشاركة", XploreColors.TextPrimary, onShare)
        HorizontalDivider(color = XploreColors.Border, modifier = Modifier.padding(vertical = 2.dp))
        CenterBtn(Icons.Default.Tab, "صفحة+", XploreColors.Cyan, onDuplicateTab)
        CenterBtn(Icons.Default.Lan, "شبكة", XploreColors.Cyan, onNetwork)
        CenterBtn(Icons.Default.Wifi, "خوادم", XploreColors.ApkGreen, onServers)
        CenterBtn(Icons.Default.Lock, "خزنة", XploreColors.Purple, onVault)
        CenterBtn(Icons.Default.Sync, "مزامنة", XploreColors.Gold, onSync)
        CenterBtn(Icons.Default.PieChart, "مساحة", XploreColors.GoldSoft, onDiskMap)
        CenterBtn(Icons.Default.Apps, "تطبيقات", XploreColors.ApkGreen, onApps)
        CenterBtn(Icons.Default.Terminal, "Shell", XploreColors.FolderAmber, onShell)
        CenterBtn(Icons.Default.Code, "Hex", XploreColors.TextSecondary, onHex)
        CenterBtn(Icons.Default.Info, "بصمة", XploreColors.TextSecondary, onProps)
    }
}

@Composable
private fun CenterBtn(icon: ImageVector, label: String, tint: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(16.dp))
        Text(label, color = XploreColors.TextSecondary, fontSize = 8.sp, maxLines = 1)
    }
}
