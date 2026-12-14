package com.xplore.multitab

import androidx.compose.ui.graphics.Color
import java.io.File
import java.util.UUID

object XploreColors {
    val BgRoot = Color(0xFF101318)
    val BgPane = Color(0xFF151920)
    val BgHeader = Color(0xFF1C222B)
    val BgTabInactive = Color(0xFF181D25)
    val BgTabActive = Color(0xFF262E3B)
    val BgCenterBar = Color(0xFF14181F)
    val BgRowSelected = Color(0xFF2C3647)
    val Gold = Color(0xFFD8AF60)
    val GoldSoft = Color(0xFFE6C884)
    val Cyan = Color(0xFF4CC9F0)
    val FolderAmber = Color(0xFFE5A93B)
    val ZipOrange = Color(0xFFF08A4B)
    val ApkGreen = Color(0xFF6BCB77)
    val MediaPink = Color(0xFFE86A92)
    val Purple = Color(0xFFA78BFA)
    val TextPrimary = Color(0xFFF0F3F8)
    val TextSecondary = Color(0xFF9AA5B5)
    val Border = Color(0xFF28313E)
    val Danger = Color(0xFFE05D5D)
}

enum class SortField(val labelAr: String) {
    NAME("الاسم"),
    DATE("التاريخ"),
    SIZE("الحجم"),
    EXT("الامتداد")
}

enum class PaneSide { LEFT, RIGHT }

enum class RemoteProtocol(val label: String, val defaultPort: Int) {
    SMB("SMB2 / LAN", 445),
    FTP("FTP", 21),
    SFTP("SFTP / SSH", 22)
}

data class RemoteEntry(
    val name: String,
    val fullPath: String,
    val isDir: Boolean,
    val size: Long
)

data class TabState(
    val id: String = UUID.randomUUID().toString(),
    val path: String,
    val title: String = File(path).name.ifBlank { "/" },
    val expandedPaths: Set<String> = emptySet(),
    val selectedPaths: Set<String> = emptySet(),
    val zipBrowseFile: String? = null,
    val zipInnerDir: String = "",
    val searchQuery: String = ""
)

data class TreeRowItem(
    val file: File,
    val depth: Int,
    val isExpanded: Boolean,
    val isZipEntry: Boolean = false,
    val zipEntryName: String = "",
    val zipEntrySize: Long = 0L,
    val zipEntryIsDir: Boolean = false
)

data class AppEntry(
    val label: String,
    val packageName: String,
    val versionName: String,
    val apkPath: String,
    val apkSize: Long,
    val isSystem: Boolean
)

data class DiskNode(
    val file: File,
    val sizeBytes: Long,
    val isDir: Boolean
)

data class SyncReport(
    val copiedCount: Int,
    val updatedCount: Int,
    val skippedCount: Int,
    val errors: List<String>
)

sealed class ActiveOverlay {
    data object None : ActiveOverlay()
    data class TextEditor(val file: File) : ActiveOverlay()
    data class HexViewer(val file: File) : ActiveOverlay()
    data class ImageViewer(val file: File) : ActiveOverlay()
    data class PdfViewer(val file: File) : ActiveOverlay()
    data class MediaViewer(val file: File, val isVideo: Boolean) : ActiveOverlay()
    data class SqliteViewer(val file: File) : ActiveOverlay()
    data class DiskMap(val dir: File) : ActiveOverlay()
    data object AppManager : ActiveOverlay()
    data class ServersPanel(val rootDir: File) : ActiveOverlay()
    data class NetworkHub(val localDir: File) : ActiveOverlay()
    data class VaultPanel(val localDir: File) : ActiveOverlay()
    data class RootShellPanel(val workDir: File) : ActiveOverlay()
    data class FolderSyncPanel(val sourceDir: File, val targetDir: File) : ActiveOverlay()
    data class FileProperties(val file: File) : ActiveOverlay()
}
