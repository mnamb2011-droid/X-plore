package com.xplore.multitab

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class MainActivity : FragmentActivity() {
    private val legacyPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ensureStoragePermission()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = XploreColors.OrangeFrame,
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

private data class StorageStats(val freeGb: Long, val totalGb: Long, val usedRatio: Float, val dirsCount: Int, val filesCount: Int)

private fun readStorageStats(path: String): StorageStats {
    return try {
        val st = StatFs(path)
        val total = st.totalBytes.coerceAtLeast(1L)
        val free = st.availableBytes.coerceAtLeast(0L)
        val totalGb = total / (1024L * 1024L * 1024L)
        val freeGb = free / (1024L * 1024L * 1024L)
        val usedRatio = ((total - free).toFloat() / total.toFloat()).coerceIn(0.02f, 1f)
        val children = File(path).listFiles()
        val dirs = children?.count { it.isDirectory } ?: 0
        val files = children?.count { it.isFile } ?: 0
        StorageStats(freeGb, totalGb, usedRatio, dirs, files)
    } catch (_: Exception) {
        StorageStats(0, 0, 0.5f, 0, 0)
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
            TabState(path = rootStorage, title = "ذاكرة الجهاز"),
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
    // Classic X-plore Portrait mode: 1 full-width pane + right action bar (toggleable to split dual-pane!)
    var splitDualMode by remember { mutableStateOf(false) }

    var showHidden by remember { mutableStateOf(false) }
    var sortField by remember { mutableStateOf(SortField.NAME) }
    var sortAsc by remember { mutableStateOf(true) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var activeOverlay by remember { mutableStateOf<ActiveOverlay>(ActiveOverlay.None) }
    var busyMessage by remember { mutableStateOf<String?>(null) }

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showNewTextFileDialog by remember { mutableStateOf(false) }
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
        val label = if (validPath == rootStorage) "ذاكرة الجهاز" else File(validPath).name.ifBlank { "Root" }
        val newTab = TabState(path = validPath, title = label)
        val list = getTabs(side) + newTab
        setTabs(side, list)
        setIdx(side, list.lastIndex)
        activeSide = side
    }

    fun closeTab(side: PaneSide, index: Int) {
        val list = getTabs(side).toMutableList()
        if (list.size <= 1) { toast("يجب بقاء صفحة واحدة على الأقل"); return }
        list.removeAt(index)
        setTabs(side, list)
        if (getIdx(side) >= list.size) setIdx(side, list.lastIndex)
    }

    val activeTab = getTabs(activeSide)[getIdx(activeSide)]
    val oppositeSide = if (activeSide == PaneSide.LEFT) PaneSide.RIGHT else PaneSide.LEFT
    val oppositeTab = getTabs(oppositeSide)[getIdx(oppositeSide)]
    fun selectedFilesInActive(): List<File> = activeTab.selectedPaths.map { File(it) }.filter { it.exists() }

    fun navigateUp(side: PaneSide) {
        val tab = getTabs(side)[getIdx(side)]
        if (tab.zipBrowseFile != null) {
            if (tab.zipInnerDir.isEmpty()) updateActiveTab(side) { it.copy(zipBrowseFile = null, zipInnerDir = "") }
            else updateActiveTab(side) { it.copy(zipInnerDir = tab.zipInnerDir.trimEnd('/').substringBeforeLast('/', "")) }
        } else {
            val parent = File(tab.path).parentFile
            if (parent != null && parent.canRead()) {
                val lbl = if (parent.absolutePath == rootStorage) "ذاكرة الجهاز" else parent.name.ifBlank { "Root" }
                updateActiveTab(side) { it.copy(path = parent.absolutePath, title = lbl, selectedPaths = emptySet()) }
            }
        }
    }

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
        if (sources.isEmpty()) { toast("حدّد ملفات لإنشاء ZIP أو افتح ملف ZIP لفكه"); return }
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
            // Classic Pitch-Black X-plore Top Bar
            Row(
                Modifier.fillMaxWidth().background(XploreColors.BgRoot).padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { navigateUp(activeSide) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع", tint = XploreColors.TextPrimary, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(6.dp))
                Text("X-plore", color = XploreColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                Spacer(Modifier.width(8.dp))
                Surface(color = XploreColors.BgTabActive, shape = RoundedCornerShape(4.dp)) {
                    Text(
                        if (activeSide == PaneSide.LEFT) "لوح 1" else "لوح 2",
                        color = XploreColors.OrangeFrame,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { showSearchBar = !showSearchBar }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Search, "بحث", tint = if (showSearchBar) XploreColors.Cyan else XploreColors.TextPrimary, modifier = Modifier.size(20.dp))
                }
                // Classic X-plore Dual-Pane Switch Button
                IconButton(onClick = { activeSide = oppositeSide }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.SwapHoriz, "تبديل اللوح", tint = XploreColors.ApkGreen, modifier = Modifier.size(24.dp))
                }
                Box {
                    IconButton(onClick = { showSortMenu = true }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.MoreVert, "القائمة", tint = XploreColors.TextPrimary, modifier = Modifier.size(22.dp))
                    }
                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(if (splitDualMode) "عرض لوح واحد كامل (نمط X-plore)" else "عرض لوحين جنباً إلى جنب") },
                            onClick = { splitDualMode = !splitDualMode; showSortMenu = false }
                        )
                        DropdownMenuItem(text = { Text("المفضلة (Bookmarks)") }, onClick = { showBookmarksDialog = true; showSortMenu = false })
                        HorizontalDivider()
                        SortField.entries.forEach { sf ->
                            DropdownMenuItem(
                                text = { Text("فرز حسب: ${sf.labelAr}" + if (sortField == sf) (if (sortAsc) " ↑" else " ↓") else "") },
                                onClick = { if (sortField == sf) sortAsc = !sortAsc else { sortField = sf; sortAsc = true }; showSortMenu = false }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text(if (showHidden) "إخفاء الملفات المخفية" else "إظهار الملفات المخفية") }, onClick = { showHidden = !showHidden; showSortMenu = false })
                        DropdownMenuItem(text = { Text("منح صلاحية التخزين الكامل") }, onClick = { onRequestPermission(); showSortMenu = false })
                    }
                }
            }

            if (showSearchBar) {
                Row(Modifier.fillMaxWidth().background(XploreColors.BgHeader).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = activeTab.searchQuery,
                        onValueChange = { q -> updateActiveTab(activeSide) { it.copy(searchQuery = q) } },
                        placeholder = { Text("بحث في المجلد الحالي...", fontSize = 12.sp) },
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

            // Main X-plore Layout: Active Pane (or Left+Right Split) + Iconic Right Vertical Action Bar
            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (splitDualMode || activeSide == PaneSide.LEFT) {
                    ClassicXplorePane(
                        rootStorage = rootStorage,
                        tabs = leftTabs,
                        activeTabIdx = getIdx(PaneSide.LEFT),
                        isActiveSide = activeSide == PaneSide.LEFT,
                        showHidden = showHidden,
                        sortField = sortField,
                        sortAsc = sortAsc,
                        refreshTick = refreshTick,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        onFocusSide = { activeSide = PaneSide.LEFT },
                        onSelectTab = { idx -> leftActiveIdx = idx; activeSide = PaneSide.LEFT },
                        onAddTab = { addNewTab(PaneSide.LEFT, leftTabs[getIdx(PaneSide.LEFT)].path) },
                        onCloseTab = { idx -> closeTab(PaneSide.LEFT, idx) },
                        onUpdateTab = { fn -> updateActiveTab(PaneSide.LEFT, fn) },
                        onOpenFile = { f -> activeSide = PaneSide.LEFT; openFileSmart(f) }
                    )
                }

                // Iconic X-plore Vertical Action Bar (with big blue arrow to flip panes!)
                ClassicXploreActionBar(
                    activeSide = activeSide,
                    hasSelection = activeTab.selectedPaths.isNotEmpty(),
                    inZipMode = activeTab.zipBrowseFile != null,
                    onSwitchPane = { activeSide = oppositeSide },
                    onUpDir = { navigateUp(activeSide) },
                    onDiskMap = { activeOverlay = ActiveOverlay.DiskMap(File(activeTab.path)) },
                    onRename = {
                        val sel = selectedFilesInActive()
                        if (sel.size == 1) showRenameDialog = sel.first() else toast("حدّد عنصراً واحداً لإعادة التسمية")
                    },
                    onCopy = { runFileTransfer(false) },
                    onMove = { runFileTransfer(true) },
                    onZip = { runZipAction() },
                    onDelete = {
                        val sel = selectedFilesInActive()
                        if (sel.isNotEmpty()) showDeleteConfirm = sel else toast("حدّد ملفات للحذف")
                    },
                    onNewFolder = { showNewFolderDialog = true },
                    onNewTextFile = { showNewTextFileDialog = true },
                    onServers = { activeOverlay = ActiveOverlay.ServersPanel(File(activeTab.path)) },
                    onNetwork = { activeOverlay = ActiveOverlay.NetworkHub(File(activeTab.path)) },
                    onVault = { activeOverlay = ActiveOverlay.VaultPanel(File(activeTab.path)) },
                    onSync = { activeOverlay = ActiveOverlay.FolderSyncPanel(File(activeTab.path), File(oppositeTab.path)) },
                    onApps = { activeOverlay = ActiveOverlay.AppManager },
                    onShell = { activeOverlay = ActiveOverlay.RootShellPanel(File(activeTab.path)) },
                    onShare = { FileOps.shareFiles(context, selectedFilesInActive()) },
                    onHex = {
                        val sel = selectedFilesInActive().firstOrNull { it.isFile }
                        if (sel != null) activeOverlay = ActiveOverlay.HexViewer(sel) else toast("حدّد ملفاً لعرضه بـ Hex")
                    },
                    onProps = { activeOverlay = ActiveOverlay.FileProperties(selectedFilesInActive().firstOrNull() ?: File(activeTab.path)) },
                    onAddTab = { addNewTab(activeSide, activeTab.path) }
                )

                if (splitDualMode || activeSide == PaneSide.RIGHT) {
                    ClassicXplorePane(
                        rootStorage = rootStorage,
                        tabs = rightTabs,
                        activeTabIdx = getIdx(PaneSide.RIGHT),
                        isActiveSide = activeSide == PaneSide.RIGHT,
                        showHidden = showHidden,
                        sortField = sortField,
                        sortAsc = sortAsc,
                        refreshTick = refreshTick,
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

        // Full-Screen Overlays
        when (val ov = activeOverlay) {
            ActiveOverlay.None -> Unit
            is ActiveOverlay.TextEditor -> TextEditorOverlay(ov.file, { activeOverlay = ActiveOverlay.None; refreshTick++ }, ::toast)
            is ActiveOverlay.HexViewer -> HexViewerOverlay(ov.file) { activeOverlay = ActiveOverlay.None }
            is ActiveOverlay.ImageViewer -> ImageViewerOverlay(ov.file) { activeOverlay = ActiveOverlay.None }
            is ActiveOverlay.PdfViewer -> PdfViewerOverlay(ov.file) { activeOverlay = ActiveOverlay.None }
            is ActiveOverlay.MediaViewer -> MediaViewerOverlay(ov.file, ov.isVideo) { activeOverlay = ActiveOverlay.None }
            is ActiveOverlay.SqliteViewer -> SqliteViewerOverlay(ov.file) { activeOverlay = ActiveOverlay.None }
            is ActiveOverlay.DiskMap -> DiskMapOverlay(
                ov.dir,
                onNavigate = { targetDir ->
                    updateActiveTab(activeSide) { it.copy(path = targetDir.absolutePath, title = targetDir.name.ifBlank { "Root" }, zipBrowseFile = null) }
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
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.78f)), contentAlignment = Alignment.Center) {
                Surface(color = XploreColors.BgHeader, shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, XploreColors.OrangeFrame)) {
                    Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = XploreColors.OrangeFrame, modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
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
                }) { Text("إنشاء", color = XploreColors.OrangeFrame) }
            },
            dismissButton = { TextButton(onClick = { showNewFolderDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showNewTextFileDialog) {
        var name by remember { mutableStateOf("new_note.txt") }
        AlertDialog(
            onDismissRequest = { showNewTextFileDialog = false },
            title = { Text("ملف نصي جديد") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("اسم الملف") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    val clean = name.trim()
                    if (clean.isNotEmpty()) {
                        val f = File(activeTab.path, clean)
                        try {
                            if (!f.exists()) f.createNewFile()
                            refreshTick++
                            showNewTextFileDialog = false
                            activeOverlay = ActiveOverlay.TextEditor(f)
                        } catch (e: Exception) {
                            toast("تعذر إنشاء الملف: ${e.message}")
                            showNewTextFileDialog = false
                        }
                    }
                }) { Text("إنشاء وتحرير", color = XploreColors.OrangeFrame) }
            },
            dismissButton = { TextButton(onClick = { showNewTextFileDialog = false }) { Text("إلغاء") } }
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
                }) { Text("حفظ", color = XploreColors.OrangeFrame) }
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
                        colors = ButtonDefaults.buttonColors(containerColor = XploreColors.OrangeFrame),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("+ إضافة التبويب الحالي", color = Color.Black, fontWeight = FontWeight.Bold) }
                    bookmarks.forEach { path ->
                        Row(
                            Modifier.fillMaxWidth().background(XploreColors.BgHeader, RoundedCornerShape(4.dp))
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
private fun ClassicXplorePane(
    rootStorage: String,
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
    val internalStats by produceState(initialValue = StorageStats(0, 0, 0.5f, 0, 0), rootStorage, refreshTick) {
        value = withContext(Dispatchers.IO) { readStorageStats(rootStorage) }
    }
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
        modifier = modifier
            .background(XploreColors.BgPane)
            .clickable { onFocusSide() }
    ) {
        // Multi-Tab Strip (صفحات متعددة غير محدودة بأسلوب X-plore الأسود)
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF0A0C0E)).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            tabs.forEachIndexed { idx, t ->
                val selected = idx == activeTabIdx
                Row(
                    Modifier
                        .background(if (selected) XploreColors.BgTabActive else XploreColors.BgTabInactive, RoundedCornerShape(4.dp))
                        .border(
                            width = if (selected) 1.2.dp else 0.5.dp,
                            color = if (selected && isActiveSide) XploreColors.OrangeFrame else XploreColors.Border,
                            shape = RoundedCornerShape(4.dp)
                        )
                        .clickable { onSelectTab(idx) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        t.title,
                        color = if (selected) XploreColors.TextPrimary else XploreColors.TextSecondary,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 105.dp)
                    )
                    if (tabs.size > 1) {
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.Close, "إغلاق", tint = XploreColors.TextSecondary, modifier = Modifier.size(13.dp).clickable { onCloseTab(idx) })
                    }
                }
            }
            Box(
                Modifier
                    .background(XploreColors.BgHeader, RoundedCornerShape(4.dp))
                    .border(0.8.dp, XploreColors.TreeBlue, RoundedCornerShape(4.dp))
                    .clickable { onAddTab() }
                    .padding(horizontal = 7.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Add, "صفحة جديدة", tint = XploreColors.TreeBlue, modifier = Modifier.size(15.dp))
            }
        }

        // Classic X-plore Grey Path Bar (#565A60)
        Row(
            Modifier.fillMaxWidth().background(XploreColors.PathBarGrey).padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (tab.zipBrowseFile != null) "${tab.zipBrowseFile}/${tab.zipInnerDir}" else tab.path,
                color = XploreColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(6.dp))
            Icon(
                if (tab.zipBrowseFile != null) Icons.Default.FolderZip else Icons.Default.Smartphone,
                contentDescription = null,
                tint = if (tab.zipBrowseFile != null) XploreColors.ZipOrange else XploreColors.StorageBarFill,
                modifier = Modifier.size(18.dp)
            )
        }

        // Scrollable File List with Classic X-plore Storage Header Rows + Orange Expanded Tree Box
        LazyColumn(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
            // Quick Root Rows ("ذاكرة الجهاز" & "Root") just like X-plore screenshot!
            item(key = "hdr_internal") {
                XploreStorageRow(
                    title = "ذاكرة الجهاز",
                    path = rootStorage,
                    stats = internalStats,
                    isActive = tab.path == rootStorage && tab.zipBrowseFile == null,
                    onClick = {
                        onFocusSide()
                        onUpdateTab { it.copy(path = rootStorage, title = "ذاكرة الجهاز", zipBrowseFile = null, selectedPaths = emptySet()) }
                    }
                )
            }
            item(key = "hdr_root") {
                XploreStorageRow(
                    title = "Root",
                    path = "/",
                    stats = internalStats,
                    isActive = tab.path == "/" && tab.zipBrowseFile == null,
                    onClick = {
                        onFocusSide()
                        onUpdateTab { it.copy(path = "/", title = "Root", zipBrowseFile = null, selectedPaths = emptySet()) }
                    }
                )
            }

            // If browsing inside a ZIP archive, wrap its header & entries in the iconic Orange Border Box!
            if (tab.zipBrowseFile != null) {
                item(key = "zip_parent_box") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp, vertical = 2.dp)
                            .border(1.5.dp, XploreColors.OrangeFrame, RoundedCornerShape(3.dp))
                            .background(Color(0xFF0A0A0A))
                            .clickable { onUpdateTab { it.copy(zipBrowseFile = null, zipInnerDir = "") } }
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.ArrowDropUp, null, tint = XploreColors.TreeBlue, modifier = Modifier.size(18.dp))
                        Icon(Icons.Default.FolderZip, null, tint = XploreColors.ZipOrange, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(File(tab.zipBrowseFile).name, color = XploreColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("انقر لإغلاق الأرشيف • ${rows.size} عنصر", color = XploreColors.TextSecondary, fontSize = 10.sp)
                        }
                        Text(FileOps.formatSize(File(tab.zipBrowseFile).length()), color = XploreColors.TextPrimary, fontSize = 12.sp)
                    }
                }
            }

            items(rows, key = { if (it.isZipEntry) "zip:${it.zipEntryName}" else it.file.absolutePath }) { row ->
                val isSelected = !row.isZipEntry && tab.selectedPaths.contains(row.file.absolutePath)
                val inOrangeBox = row.isExpanded || row.depth > 0 || tab.zipBrowseFile != null
                val boxModifier = if (row.isExpanded) {
                    Modifier.padding(horizontal = 2.dp).border(1.3.dp, XploreColors.OrangeFrame, RoundedCornerShape(2.dp))
                } else if (row.depth > 0 || tab.zipBrowseFile != null) {
                    Modifier.padding(horizontal = 2.dp).border(1.dp, XploreColors.OrangeFrame.copy(alpha = 0.65f))
                } else {
                    Modifier
                }

                Column(boxModifier.fillMaxWidth().background(if (isSelected) XploreColors.BgRowSelected else XploreColors.BgRoot)) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                onFocusSide()
                                if (row.isZipEntry) {
                                    if (row.zipEntryIsDir) onUpdateTab { it.copy(zipInnerDir = row.zipEntryName.trimEnd('/')) }
                                } else if (row.file.isDirectory) {
                                    onUpdateTab { it.copy(path = row.file.absolutePath, title = row.file.name.ifBlank { "Root" }, selectedPaths = emptySet(), searchQuery = "") }
                                } else onOpenFile(row.file)
                            }
                            .padding(start = (4 + row.depth * 16).dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Iconic X-plore Blue Tree Triangle (▶ / ▲)
                        if (!row.isZipEntry && (row.file.isDirectory || ArchiveEngine.isZipLike(row.file))) {
                            Icon(
                                imageVector = if (row.isExpanded) Icons.Default.ArrowDropUp else Icons.Default.PlayArrow,
                                contentDescription = "توسيع",
                                tint = XploreColors.TreeBlue,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable {
                                        onFocusSide()
                                        if (row.file.isDirectory) {
                                            val p = row.file.absolutePath
                                            onUpdateTab { it.copy(expandedPaths = if (it.expandedPaths.contains(p)) it.expandedPaths - p else it.expandedPaths + p) }
                                        } else {
                                            onOpenFile(row.file)
                                        }
                                    }
                            )
                        } else {
                            Spacer(Modifier.width(18.dp))
                        }

                        // Large Colorful X-plore File Icon
                        val isDir = if (row.isZipEntry) row.zipEntryIsDir else row.file.isDirectory
                        val displayName = if (row.isZipEntry) row.zipEntryName.trimEnd('/').substringAfterLast('/') else row.file.name
                        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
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
                        Icon(ico, null, tint = tint, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(8.dp))

                        // Bold White Base Name + Muted Grey Extension (Exact X-plore Typography)
                        Column(Modifier.weight(1f)) {
                            val styledName = buildAnnotatedString {
                                if (!isDir && displayName.contains('.')) {
                                    val base = displayName.substringBeforeLast('.')
                                    val dotExt = "." + displayName.substringAfterLast('.')
                                    withStyle(SpanStyle(color = XploreColors.TextPrimary, fontWeight = FontWeight.Bold)) { append(base) }
                                    withStyle(SpanStyle(color = XploreColors.ExtMuted, fontWeight = FontWeight.Normal)) { append(dotExt) }
                                } else {
                                    withStyle(SpanStyle(color = XploreColors.TextPrimary, fontWeight = FontWeight.Bold)) { append(displayName) }
                                }
                            }
                            Text(styledName, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = if (row.isZipEntry) (if (row.zipEntryIsDir) "مجلد مضغوط" else "ملف مضغوط") else FileOps.formatDate(row.file.lastModified()),
                                    color = XploreColors.TextSecondary,
                                    fontSize = 10.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                if (!isDir) {
                                    val sz = if (row.isZipEntry) row.zipEntrySize else row.file.length()
                                    Text(FileOps.formatSize(sz), color = XploreColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }

                        // Iconic Big X-plore Right-Side Checkmark (✓)
                        if (!row.isZipEntry) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clickable {
                                        onFocusSide()
                                        val p = row.file.absolutePath
                                        onUpdateTab { it.copy(selectedPaths = if (it.selectedPaths.contains(p)) it.selectedPaths - p else it.selectedPaths + p) }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "تحديد",
                                    tint = if (isSelected) XploreColors.OrangeFrame else XploreColors.CheckDim,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                    }
                    if (!inOrangeBox) {
                        HorizontalDivider(color = XploreColors.Border, thickness = 0.6.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun XploreStorageRow(
    title: String,
    path: String,
    stats: StorageStats,
    isActive: Boolean,
    onClick: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(if (isActive) Color(0xFF0E1318) else XploreColors.BgRoot)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 7.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.PlayArrow, null, tint = XploreColors.TreeBlue, modifier = Modifier.size(16.dp))
            Icon(Icons.Default.Smartphone, null, tint = XploreColors.StorageBarFill, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = XploreColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                if (path != "/") {
                    Text("📁 ${stats.dirsCount}   📄 ${stats.filesCount}", color = XploreColors.TextSecondary, fontSize = 10.sp)
                }
                Text(path, color = XploreColors.TextSecondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(105.dp)) {
                Text("فارغ", color = XploreColors.TextSecondary, fontSize = 10.sp)
                Text("${stats.freeGb}GB/${stats.totalGb}GB", color = XploreColors.TextPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(3.dp))
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(XploreColors.StorageBarTrack)) {
                    Box(Modifier.fillMaxWidth(stats.usedRatio).fillMaxHeight().background(XploreColors.StorageBarFill))
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        HorizontalDivider(color = XploreColors.Border, thickness = 0.7.dp)
    }
}

@Composable
private fun ClassicXploreActionBar(
    activeSide: PaneSide,
    hasSelection: Boolean,
    inZipMode: Boolean,
    onSwitchPane: () -> Unit,
    onUpDir: () -> Unit,
    onDiskMap: () -> Unit,
    onRename: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onZip: () -> Unit,
    onDelete: () -> Unit,
    onNewFolder: () -> Unit,
    onNewTextFile: () -> Unit,
    onServers: () -> Unit,
    onNetwork: () -> Unit,
    onVault: () -> Unit,
    onSync: () -> Unit,
    onApps: () -> Unit,
    onShell: () -> Unit,
    onShare: () -> Unit,
    onHex: () -> Unit,
    onProps: () -> Unit,
    onAddTab: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(56.dp)
            .fillMaxHeight()
            .background(XploreColors.BgCenterBar)
            .border(0.5.dp, XploreColors.Border)
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Big Blue Pane-Switch Arrow (Exact X-plore Signature!)
        Box(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onSwitchPane)
                .padding(vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (activeSide == PaneSide.LEFT) Icons.AutoMirrored.Filled.ArrowForward else Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "اللوح الآخر",
                tint = XploreColors.PaneArrowBlue,
                modifier = Modifier.size(34.dp)
            )
        }

        ActionTile(Icons.Default.SubdirectoryArrowLeft, "أعلى الدليل", XploreColors.ApkGreen, onUpDir)
        ActionTile(Icons.Default.PieChart, "خريطة القرص", XploreColors.GoldSoft, onDiskMap)
        ActionTile(Icons.Default.Edit, "إعادة التسمية", XploreColors.Cyan, onRename)
        ActionTile(Icons.Default.ContentCopy, "نسخ", if (hasSelection) XploreColors.TextPrimary else XploreColors.TextSecondary, onCopy)
        ActionTile(Icons.AutoMirrored.Filled.DriveFileMove, "نقل", if (hasSelection) XploreColors.Cyan else XploreColors.TextSecondary, onMove)
        ActionTile(Icons.Default.FolderZip, if (inZipMode) "فك ZIP" else "إنشاء ZIP", XploreColors.FolderAmber, onZip)
        ActionTile(Icons.Default.Delete, "حذف", XploreColors.Danger, onDelete)
        ActionTile(Icons.Default.CreateNewFolder, "مجلد جديد", XploreColors.FolderAmber, onNewFolder)
        ActionTile(Icons.Default.NoteAdd, "ملف نصي جديد", XploreColors.TextPrimary, onNewTextFile)
        ActionTile(Icons.Default.Wifi, "خادم الواي فاي", XploreColors.TreeBlue, onServers)
        ActionTile(Icons.Default.Dns, "خادم FTP", XploreColors.Purple, onServers)
        ActionTile(Icons.Default.Lan, "شبكة SMB", XploreColors.Cyan, onNetwork)
        ActionTile(Icons.Default.Lock, "الخزنة", XploreColors.Purple, onVault)
        ActionTile(Icons.Default.Sync, "مزامنة", XploreColors.Gold, onSync)
        ActionTile(Icons.Default.Apps, "التطبيقات", XploreColors.ApkGreen, onApps)
        ActionTile(Icons.Default.Terminal, "Shell", XploreColors.OrangeFrame, onShell)
        ActionTile(Icons.Default.Share, "مشاركة", XploreColors.TextPrimary, onShare)
        ActionTile(Icons.Default.Code, "Hex", XploreColors.TextSecondary, onHex)
        ActionTile(Icons.Default.Info, "بصمات", XploreColors.TreeBlue, onProps)
        ActionTile(Icons.Default.Tab, "صفحة +", XploreColors.OrangeFrame, onAddTab)
    }
}

@Composable
private fun ActionTile(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = XploreColors.TextSecondary,
            fontSize = 8.5.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
