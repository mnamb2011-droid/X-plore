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
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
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
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(
                    colorScheme = darkColorScheme(
                        primary = XploreColors.OrangeFrame,
                        secondary = XploreColors.Cyan,
                        background = XploreColors.BgRoot,
                        surface = XploreColors.BgPane
                    )
                ) {
                    XploreMultiTabApp(onRequestPermission = { ensureStoragePermission(forcePrompt = true) })
                }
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

    fun loadSavedTabs(key: String, defaults: List<String>): List<TabState> {
        val raw = prefs.getString(key, null)
        val paths = if (!raw.isNullOrBlank()) raw.split("\n").filter { it.isNotBlank() } else defaults
        return paths.map { p ->
            val lbl = if (p == rootStorage) "ذاكرة الجهاز" else File(p).name.ifBlank { "Root" }
            TabState(path = p, title = lbl)
        }
    }

    var leftTabs by remember { mutableStateOf(loadSavedTabs("tabs_left", listOf(rootStorage, "$rootStorage/Download"))) }
    var rightTabs by remember { mutableStateOf(loadSavedTabs("tabs_right", listOf("$rootStorage/Documents", "$rootStorage/DCIM"))) }
    var leftActiveIdx by remember { mutableIntStateOf(prefs.getInt("idx_left", 0)) }
    var rightActiveIdx by remember { mutableIntStateOf(prefs.getInt("idx_right", 0)) }
    var activeSide by remember { mutableStateOf(PaneSide.LEFT) }
    var splitDualMode by remember { mutableStateOf(false) }

    LaunchedEffect(leftTabs, rightTabs, leftActiveIdx, rightActiveIdx) {
        prefs.edit()
            .putString("tabs_left", leftTabs.joinToString("\n") { it.path })
            .putString("tabs_right", rightTabs.joinToString("\n") { it.path })
            .putInt("idx_left", leftActiveIdx)
            .putInt("idx_right", rightActiveIdx)
            .apply()
    }

    // Clipboard queue ("نسخ إلى الحافظة")
    var clipboardPaths by remember { mutableStateOf<List<String>>(emptyList()) }
    var showHidden by remember { mutableStateOf(false) }
    var sortField by remember { mutableStateOf(SortField.NAME) }
    var sortAsc by remember { mutableStateOf(true) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var activeOverlay by remember { mutableStateOf<ActiveOverlay>(ActiveOverlay.None) }
    var busyMessage by remember { mutableStateOf<String?>(null) }

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showNewTextFileDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf<List<File>?>(null) }
    var showDeleteConfirm by remember { mutableStateOf<List<File>?>(null) }
    var showBookmarksDialog by remember { mutableStateOf(false) }
    var showMoreToolsMenu by remember { mutableStateOf(false) }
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
        if (ArchiveEngine.isArchiveLike(file)) {
            updateActiveTab(activeSide) { it.copy(zipBrowseFile = file.absolutePath, zipInnerDir = "", selectedPaths = emptySet()) }
            return
        }
        when (file.extension.lowercase()) {
            "txt", "kt", "java", "xml", "json", "yml", "yaml", "md", "html", "css", "js", "py", "sh", "log", "csv", "ini", "cfg", "properties", "gradle", "srt" -> {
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

    fun runFileTransfer(isMove: Boolean, explicitSources: List<File>? = null) {
        val sources = explicitSources ?: selectedFilesInActive()
        if (sources.isEmpty()) { toast("حدّد ملفاً أو مجلداً بعلامة ✓ أولاً"); return }
        val destDir = if (explicitSources != null) File(activeTab.path) else File(oppositeTab.path)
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
        if (sources.isEmpty()) { toast("حدّد ملفات لإنشاء ZIP أو افتح أرشيفاً لفكه"); return }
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
            // Exact Pitch-Black X-plore Top Bar (RTL: menu + dual-pane switch on right, X-plore + back arrow on left)
            Row(
                Modifier.fillMaxWidth().background(XploreColors.BgRoot).padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    IconButton(onClick = { showMoreToolsMenu = true }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.MoreVert, "القائمة", tint = XploreColors.TextPrimary, modifier = Modifier.size(22.dp))
                    }
                    DropdownMenu(expanded = showMoreToolsMenu, onDismissRequest = { showMoreToolsMenu = false }) {
                        DropdownMenuItem(text = { Text("صفحة / تبويب جديد (+)") }, onClick = { addNewTab(activeSide, activeTab.path); showMoreToolsMenu = false })
                        DropdownMenuItem(text = { Text(if (splitDualMode) "عرض لوح واحد كامل" else "عرض لوحين جنباً إلى جنب") }, onClick = { splitDualMode = !splitDualMode; showMoreToolsMenu = false })
                        DropdownMenuItem(text = { Text("بحث بالاسم أو داخل النص") }, onClick = { showSearchBar = !showSearchBar; showMoreToolsMenu = false })
                        DropdownMenuItem(text = { Text("المفضلة (Bookmarks)") }, onClick = { showBookmarksDialog = true; showMoreToolsMenu = false })
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text("عميل الشبكة والسحابة (SMB2/FTP/SFTP/WebDAV)") }, onClick = { activeOverlay = ActiveOverlay.NetworkHub(File(activeTab.path)); showMoreToolsMenu = false })
                        DropdownMenuItem(text = { Text("الخزنة المشفرة (AES-256 Vault)") }, onClick = { activeOverlay = ActiveOverlay.VaultPanel(File(activeTab.path)); showMoreToolsMenu = false })
                        DropdownMenuItem(text = { Text("مزامنة المجلدات (Folder Sync)") }, onClick = { activeOverlay = ActiveOverlay.FolderSyncPanel(File(activeTab.path), File(oppositeTab.path)); showMoreToolsMenu = false })
                        DropdownMenuItem(text = { Text("البحث عن الملفات المكررة (SHA-256)") }, onClick = { activeOverlay = ActiveOverlay.DuplicateFinder(File(activeTab.path)); showMoreToolsMenu = false })
                        DropdownMenuItem(text = { Text("مدير التطبيقات واستخراج APK") }, onClick = { activeOverlay = ActiveOverlay.AppManager; showMoreToolsMenu = false })
                        DropdownMenuItem(text = { Text("طرفية الأوامر / Root / Shizuku") }, onClick = { activeOverlay = ActiveOverlay.RootShellPanel(File(activeTab.path)); showMoreToolsMenu = false })
                        HorizontalDivider()
                        SortField.entries.forEach { sf ->
                            DropdownMenuItem(
                                text = { Text("فرز: ${sf.labelAr}" + if (sortField == sf) (if (sortAsc) " ↑" else " ↓") else "") },
                                onClick = { if (sortField == sf) sortAsc = !sortAsc else { sortField = sf; sortAsc = true }; showMoreToolsMenu = false }
                            )
                        }
                        DropdownMenuItem(text = { Text(if (showHidden) "إخفاء الملفات المخفية" else "إظهار الملفات المخفية") }, onClick = { showHidden = !showHidden; showMoreToolsMenu = false })
                        DropdownMenuItem(text = { Text("منح صلاحية التخزين الكامل") }, onClick = { onRequestPermission(); showMoreToolsMenu = false })
                    }
                }
                IconButton(onClick = { activeSide = oppositeSide }, modifier = Modifier.size(34.dp)) {
                    XplorePhoneStorageIcon(size = 24.dp)
                }
                Spacer(Modifier.weight(1f))
                Text("X-plore", color = XploreColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { navigateUp(activeSide) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "رجوع", tint = XploreColors.TextPrimary, modifier = Modifier.size(22.dp))
                }
            }

            if (showSearchBar) {
                Row(Modifier.fillMaxWidth().background(XploreColors.BgHeader).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = activeTab.searchQuery,
                        onValueChange = { q -> updateActiveTab(activeSide) { it.copy(searchQuery = q) } },
                        placeholder = { Text("ابحث في الملفات...", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = activeTab.searchContent,
                        onClick = { updateActiveTab(activeSide) { it.copy(searchContent = !it.searchContent) } },
                        label = { Text("داخل النص", fontSize = 10.sp) },
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }
            }

            // In RTL LayoutDirection: First child sits on the RIGHT edge (iconic vertical action strip!), second child fills the LEFT pane area — matching the screenshot EXACTLY!
            Row(Modifier.weight(1f).fillMaxWidth()) {
                XploreClassicActionStrip(
                    activeSide = activeSide,
                    hasClipboard = clipboardPaths.isNotEmpty(),
                    inZipMode = activeTab.zipBrowseFile != null,
                    onSwitchPane = { activeSide = oppositeSide },
                    onMoreTools = { showMoreToolsMenu = true },
                    onUpDir = { navigateUp(activeSide) },
                    onDiskMap = { activeOverlay = ActiveOverlay.DiskMap(File(activeTab.path)) },
                    onRename = {
                        val sel = selectedFilesInActive()
                        if (sel.isNotEmpty()) showRenameDialog = sel else toast("حدّد ملفاً أو عدة ملفات لإعادة التسمية")
                    },
                    onCopy = { runFileTransfer(false) },
                    onClipboard = {
                        if (clipboardPaths.isNotEmpty() && selectedFilesInActive().isEmpty()) {
                            val items = clipboardPaths.map { File(it) }.filter { it.exists() }
                            clipboardPaths = emptyList()
                            runFileTransfer(false, explicitSources = items)
                        } else {
                            val sel = selectedFilesInActive()
                            if (sel.isEmpty()) toast("حدّد ملفات للنسخ إلى الحافظة")
                            else {
                                clipboardPaths = sel.map { it.absolutePath }
                                updateActiveTab(activeSide) { it.copy(selectedPaths = emptySet()) }
                                toast("تم وضع ${sel.size} عنصر بالحافظة — اضغط مجدداً للصق")
                            }
                        }
                    },
                    onZip = { runZipAction() },
                    onDelete = {
                        val sel = selectedFilesInActive()
                        if (sel.isNotEmpty()) showDeleteConfirm = sel else toast("حدّد ملفات للحذف")
                    },
                    onNewFolder = { showNewFolderDialog = true },
                    onWifi = { activeOverlay = ActiveOverlay.ServersPanel(File(activeTab.path)) },
                    onFtp = { activeOverlay = ActiveOverlay.ServersPanel(File(activeTab.path)) },
                    onNewTextFile = { showNewTextFileDialog = true }
                )

                if (splitDualMode || activeSide == PaneSide.LEFT) {
                    XploreScreenshotPane(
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

                if (splitDualMode || activeSide == PaneSide.RIGHT) {
                    XploreScreenshotPane(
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
            is ActiveOverlay.DuplicateFinder -> DuplicateFinderOverlay(ov.dir, { activeOverlay = ActiveOverlay.None; refreshTick++ }, ::toast)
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

    // Single OR Batch Rename Dialog
    showRenameDialog?.let { targets ->
        if (targets.size == 1) {
            val target = targets.first()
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
        } else {
            var pattern by remember { mutableStateOf("item_") }
            AlertDialog(
                onDismissRequest = { showRenameDialog = null },
                title = { Text("إعادة تسمية مجمّعة (${targets.size} ملفات)") },
                text = { OutlinedTextField(value = pattern, onValueChange = { pattern = it }, label = { Text("بادئة الترقيم") }, singleLine = true) },
                confirmButton = {
                    TextButton(onClick = {
                        var count = 0
                        targets.forEachIndexed { idx, f ->
                            val ext = if (f.isFile && f.extension.isNotEmpty()) ".${f.extension}" else ""
                            if (f.renameTo(File(f.parentFile, "$pattern${idx + 1}$ext"))) count++
                        }
                        updateActiveTab(activeSide) { it.copy(selectedPaths = emptySet()) }
                        refreshTick++
                        toast("تمت إعادة تسمية $count عنصر")
                        showRenameDialog = null
                    }) { Text("تطبيق", color = XploreColors.OrangeFrame) }
                },
                dismissButton = { TextButton(onClick = { showRenameDialog = null }) { Text("إلغاء") } }
            )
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
                            toast("تعذر الإنشاء: ${e.message}")
                            showNewTextFileDialog = false
                        }
                    }
                }) { Text("إنشاء", color = XploreColors.OrangeFrame) }
            },
            dismissButton = { TextButton(onClick = { showNewTextFileDialog = false }) { Text("إلغاء") } }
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
                    ) { Text("+ إضافة الصفحة الحالية", color = Color.Black, fontWeight = FontWeight.Bold) }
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
private fun XploreScreenshotPane(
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
        tab.path, tab.expandedPaths, tab.zipBrowseFile, tab.zipInnerDir, tab.searchQuery, tab.searchContent, showHidden, sortField, sortAsc, refreshTick
    ) {
        value = withContext(Dispatchers.IO) {
            if (tab.zipBrowseFile != null) ArchiveEngine.listZipEntries(tab.zipBrowseFile, tab.zipInnerDir)
            else FileOps.buildTreeRows(File(tab.path), tab.expandedPaths, showHidden, sortField, sortAsc, tab.searchQuery, tab.searchContent)
        }
    }

    Column(
        modifier = modifier
            .background(XploreColors.BgRoot)
            .clickable { onFocusSide() }
    ) {
        // Ultra-compact multi-tab bar right above the grey X-plore path bar
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF07080A)).horizontalScroll(rememberScrollState()).padding(horizontal = 3.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            tabs.forEachIndexed { idx, t ->
                val selected = idx == activeTabIdx
                Row(
                    Modifier
                        .background(if (selected) XploreColors.BgTabActive else XploreColors.BgTabInactive, RoundedCornerShape(3.dp))
                        .border(if (selected) 1.dp else 0.5.dp, if (selected && isActiveSide) XploreColors.OrangeFrame else XploreColors.Border, RoundedCornerShape(3.dp))
                        .clickable { onSelectTab(idx) }
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(t.title, color = if (selected) XploreColors.TextPrimary else XploreColors.TextSecondary, fontSize = 10.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1, modifier = Modifier.widthIn(max = 96.dp))
                    if (tabs.size > 1) {
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.Close, "إغلاق", tint = XploreColors.TextSecondary, modifier = Modifier.size(12.dp).clickable { onCloseTab(idx) })
                    }
                }
            }
            Box(
                Modifier.background(XploreColors.BgHeader, RoundedCornerShape(3.dp)).border(0.8.dp, XploreColors.TreeBlue, RoundedCornerShape(3.dp))
                    .clickable { onAddTab() }.padding(horizontal = 6.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Default.Add, "صفحة جديدة", tint = XploreColors.TreeBlue, modifier = Modifier.size(14.dp)) }
        }

        // Exact X-plore Grey Path Bar (#5D6167) with mini archive/phone icon at far left edge
        Row(
            Modifier.fillMaxWidth().background(XploreColors.PathBarGrey).padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (tab.zipBrowseFile != null) "${tab.zipBrowseFile}/${tab.zipInnerDir}" else tab.path,
                color = XploreColors.TextPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(5.dp))
            if (tab.zipBrowseFile != null) XploreZipBoxIcon(size = 18.dp) else XplorePhoneStorageIcon(size = 18.dp)
        }

        LazyColumn(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
            item(key = "storage_internal") {
                XploreStorageHeaderRow(
                    title = "ذاكرة الجهاز",
                    path = rootStorage,
                    stats = internalStats,
                    onClick = { onFocusSide(); onUpdateTab { it.copy(path = rootStorage, title = "ذاكرة الجهاز", zipBrowseFile = null, selectedPaths = emptySet()) } }
                )
            }
            item(key = "storage_root") {
                XploreStorageHeaderRow(
                    title = "Root",
                    path = "/",
                    stats = internalStats,
                    onClick = { onFocusSide(); onUpdateTab { it.copy(path = "/", title = "Root", zipBrowseFile = null, selectedPaths = emptySet()) } }
                )
            }

            // Single continuous orange outer rectangle wrapping an open ZIP/TAR archive and all its child rows!
            if (tab.zipBrowseFile != null) {
                item(key = "open_archive_frame") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp, vertical = 2.dp)
                            .border(1.6.dp, XploreColors.OrangeFrame)
                            .background(XploreColors.BgRoot)
                    ) {
                        val zf = File(tab.zipBrowseFile)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onUpdateTab { it.copy(zipBrowseFile = null, zipInnerDir = "") } }
                                .padding(horizontal = 5.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.ArrowDropUp, null, tint = XploreColors.TreeBlue, modifier = Modifier.size(18.dp))
                            XploreZipBoxIcon(size = 30.dp)
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(zf.name, color = XploreColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("📄 ${rows.size}   ${FileOps.formatDate(zf.lastModified())}", color = XploreColors.TextSecondary, fontSize = 10.sp)
                            }
                            Text(FileOps.formatSize(zf.length()), color = XploreColors.TextPrimary, fontSize = 11.5.sp)
                            Spacer(Modifier.width(6.dp))
                            XploreThickCheckmark(checked = false, size = 28.dp)
                        }
                        HorizontalDivider(color = XploreColors.Border, thickness = 0.7.dp)
                        rows.forEachIndexed { idx, entry ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (entry.zipEntryIsDir) onUpdateTab { it.copy(zipInnerDir = entry.zipEntryName.trimEnd('/')) }
                                    }
                                    .padding(start = 16.dp, end = 5.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Vertical orange tree connector line (authentic X-plore branch line!)
                                Canvas(Modifier.width(12.dp).height(26.dp)) {
                                    val midX = size.width * 0.35f
                                    drawLine(XploreColors.OrangeConnector, Offset(midX, 0f), Offset(midX, if (idx == rows.lastIndex) size.height * 0.5f else size.height), strokeWidth = 2f)
                                    drawLine(XploreColors.OrangeConnector, Offset(midX, size.height * 0.5f), Offset(size.width, size.height * 0.5f), strokeWidth = 2f)
                                }
                                val entryBase = entry.zipEntryName.trimEnd('/').substringAfterLast('/')
                                if (entryBase.lowercase().endsWith(".apk")) XploreApkBugIcon(size = 28.dp)
                                else Icon(if (entry.zipEntryIsDir) Icons.Default.Folder else Icons.Default.InsertDriveFile, null, tint = if (entry.zipEntryIsDir) XploreColors.FolderAmber else XploreColors.TextSecondary, modifier = Modifier.size(26.dp))
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(entryBase, color = XploreColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(if (entry.zipEntryIsDir) "مجلد مضغوط" else "ملف مضغوط", color = XploreColors.TextSecondary, fontSize = 10.sp)
                                }
                                if (!entry.zipEntryIsDir) {
                                    Text(FileOps.formatSize(entry.zipEntrySize), color = XploreColors.TextPrimary, fontSize = 11.5.sp)
                                }
                                Spacer(Modifier.width(6.dp))
                                XploreThickCheckmark(checked = false, size = 28.dp)
                            }
                        }
                    }
                }
            } else {
                items(rows, key = { it.file.absolutePath }) { row ->
                    val isSelected = tab.selectedPaths.contains(row.file.absolutePath)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (isSelected) XploreColors.BgRowSelected else XploreColors.BgRoot)
                            .clickable {
                                onFocusSide()
                                if (row.file.isDirectory) {
                                    onUpdateTab { it.copy(path = row.file.absolutePath, title = row.file.name.ifBlank { "Root" }, selectedPaths = emptySet(), searchQuery = "") }
                                } else onOpenFile(row.file)
                            }
                            .padding(start = (5 + row.depth * 18).dp, end = 5.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (row.depth > 0) {
                            Canvas(Modifier.width(10.dp).height(26.dp)) {
                                drawLine(XploreColors.OrangeConnector, Offset(size.width * 0.4f, 0f), Offset(size.width * 0.4f, size.height), strokeWidth = 2f)
                            }
                        }
                        if (row.file.isDirectory || ArchiveEngine.isArchiveLike(row.file)) {
                            Canvas(
                                Modifier.size(16.dp).clickable {
                                    onFocusSide()
                                    if (row.file.isDirectory) {
                                        val p = row.file.absolutePath
                                        onUpdateTab { it.copy(expandedPaths = if (it.expandedPaths.contains(p)) it.expandedPaths - p else it.expandedPaths + p) }
                                    } else onOpenFile(row.file)
                                }
                            ) {
                                val path = Path().apply {
                                    if (row.isExpanded) {
                                        moveTo(size.width * 0.5f, size.height * 0.22f)
                                        lineTo(size.width * 0.85f, size.height * 0.78f)
                                        lineTo(size.width * 0.15f, size.height * 0.78f)
                                        close()
                                    } else {
                                        moveTo(size.width * 0.78f, size.height * 0.5f)
                                        lineTo(size.width * 0.22f, size.height * 0.18f)
                                        lineTo(size.width * 0.22f, size.height * 0.82f)
                                        close()
                                    }
                                }
                                drawPath(path, XploreColors.TreeBlue)
                            }
                        } else Spacer(Modifier.width(16.dp))

                        Spacer(Modifier.width(4.dp))
                        val ext = row.file.extension.lowercase(Locale.ROOT)
                        when {
                            row.file.isDirectory -> Icon(Icons.Default.Folder, null, tint = XploreColors.FolderAmber, modifier = Modifier.size(28.dp))
                            ArchiveEngine.isArchiveLike(row.file) -> XploreZipBoxIcon(size = 28.dp)
                            ext == "apk" -> XploreApkBugIcon(size = 28.dp)
                            ext == "pdf" -> Icon(Icons.Default.PictureAsPdf, null, tint = XploreColors.Danger, modifier = Modifier.size(28.dp))
                            ext in setOf("png", "jpg", "jpeg", "webp", "gif") -> Icon(Icons.Default.Image, null, tint = XploreColors.MediaPink, modifier = Modifier.size(28.dp))
                            ext in setOf("mp4", "mkv", "avi", "webm", "mp3", "wav", "flac") -> Icon(Icons.Default.PlayCircle, null, tint = XploreColors.Cyan, modifier = Modifier.size(28.dp))
                            ext in setOf("db", "sqlite") -> Icon(Icons.Default.Storage, null, tint = XploreColors.GoldSoft, modifier = Modifier.size(28.dp))
                            else -> Icon(Icons.Default.InsertDriveFile, null, tint = XploreColors.TextSecondary, modifier = Modifier.size(26.dp))
                        }
                        Spacer(Modifier.width(8.dp))

                        Column(Modifier.weight(1f)) {
                            val nm = row.file.name
                            val styled = buildAnnotatedString {
                                if (!row.file.isDirectory && nm.contains('.')) {
                                    withStyle(SpanStyle(color = XploreColors.TextPrimary, fontWeight = FontWeight.Bold)) { append(nm.substringBeforeLast('.')) }
                                    withStyle(SpanStyle(color = XploreColors.ExtMuted, fontWeight = FontWeight.Normal)) { append("." + nm.substringAfterLast('.')) }
                                } else {
                                    withStyle(SpanStyle(color = XploreColors.TextPrimary, fontWeight = FontWeight.Bold)) { append(nm) }
                                }
                            }
                            Text(styled, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(FileOps.formatDate(row.file.lastModified()), color = XploreColors.TextSecondary, fontSize = 10.sp, modifier = Modifier.weight(1f))
                                if (!row.file.isDirectory) {
                                    Text(FileOps.formatSize(row.file.length()), color = XploreColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }

                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier.size(30.dp).clickable {
                                onFocusSide()
                                val p = row.file.absolutePath
                                onUpdateTab { it.copy(selectedPaths = if (it.selectedPaths.contains(p)) it.selectedPaths - p else it.selectedPaths + p) }
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            XploreThickCheckmark(checked = isSelected, size = 28.dp)
                        }
                    }
                    HorizontalDivider(color = XploreColors.Border, thickness = 0.6.dp)
                }
            }
        }
    }
}

@Composable
private fun XploreStorageHeaderRow(title: String, path: String, stats: StorageStats, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(XploreColors.BgRoot).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(14.dp)) {
                val p = Path().apply {
                    moveTo(size.width * 0.78f, size.height * 0.5f)
                    lineTo(size.width * 0.22f, size.height * 0.18f)
                    lineTo(size.width * 0.22f, size.height * 0.82f)
                    close()
                }
                drawPath(p, XploreColors.TreeBlue)
            }
            Spacer(Modifier.width(4.dp))
            XplorePhoneStorageIcon(size = 28.dp)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = XploreColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                if (path != "/") {
                    Text("📁 ${stats.dirsCount}    📄 ${stats.filesCount}", color = XploreColors.TextSecondary, fontSize = 10.sp)
                }
                Text(path, color = XploreColors.TextSecondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.Start, modifier = Modifier.width(106.dp)) {
                Text("فارغ", color = XploreColors.TextSecondary, fontSize = 9.5.sp)
                Text("${stats.freeGb}GB/${stats.totalGb}GB", color = XploreColors.TextPrimary, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(3.dp))
                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(1.dp)).background(XploreColors.StorageBarTrack)) {
                    Box(Modifier.fillMaxWidth(stats.usedRatio).fillMaxHeight().background(XploreColors.StorageBarFill))
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        HorizontalDivider(color = XploreColors.Border, thickness = 0.7.dp)
    }
}

@Composable
private fun XploreClassicActionStrip(
    activeSide: PaneSide,
    hasClipboard: Boolean,
    inZipMode: Boolean,
    onSwitchPane: () -> Unit,
    onMoreTools: () -> Unit,
    onUpDir: () -> Unit,
    onDiskMap: () -> Unit,
    onRename: () -> Unit,
    onCopy: () -> Unit,
    onClipboard: () -> Unit,
    onZip: () -> Unit,
    onDelete: () -> Unit,
    onNewFolder: () -> Unit,
    onWifi: () -> Unit,
    onFtp: () -> Unit,
    onNewTextFile: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(58.dp)
            .fillMaxHeight()
            .background(XploreColors.BgCenterBar)
            .border(0.5.dp, XploreColors.Border)
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        XplorePhoneStorageIcon(size = 24.dp)
        Box(Modifier.fillMaxWidth().clickable(onClick = onSwitchPane).padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
            XploreBluePaneArrow(pointLeft = activeSide == PaneSide.LEFT, size = 34.dp)
        }
        StripItem("info", "الأخبار/أدوات", onMoreTools)
        StripItem("up", "أعلى الدليل", onUpDir)
        StripItem("diskmap", "خريطة القرص", onDiskMap)
        StripItem("rename", "إعادة التسمية", onRename)
        StripItem("copy", "نسخ", onCopy)
        StripItem("clipboard", if (hasClipboard) "لصق الآن" else "نسخ إلى الحافظة", onClipboard)
        StripItem("zip", if (inZipMode) "فك ZIP" else "إنشاء ZIP", onZip)
        StripItem("delete", "حذف", onDelete)
        StripItem("newfolder", "مجلد جديد", onNewFolder)
        StripItem("wifi", "خادم الواي فاي", onWifi)
        StripItem("ftp", "خادم FTP", onFtp)
        StripItem("newtxt", "ملف نصي جديد", onNewTextFile)
    }
}

@Composable
private fun StripItem(kind: String, label: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 3.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        XploreColorfulActionIcon(kind = kind, size = 28.dp)
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = XploreColors.TextSecondary,
            fontSize = 8.sp,
            textAlign = TextAlign.Center,
            lineHeight = 9.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
