package com.xplore.multitab

import androidx.compose.ui.graphics.Color
import java.io.File
import java.util.UUID

object XploreColors {
    val BgRoot = Color(0xFF000000)
    val BgPane = Color(0xFF000000)
    val BgHeader = Color(0xFF141619)
    val PathBarGrey = Color(0xFF565A60)
    val BgTabInactive = Color(0xFF121417)
    val BgTabActive = Color(0xFF23272D)
    val BgCenterBar = Color(0xFF000000)
    val BgRowSelected = Color(0xFF182430)
    val Gold = Color(0xFFE5A93B)
    val GoldSoft = Color(0xFFF3C669)
    val Cyan = Color(0xFF29B6F6)
    val TreeBlue = Color(0xFF00AEEF)
    val PaneArrowBlue = Color(0xFF2162E6)
    val OrangeFrame = Color(0xFFE07A18)
    val StorageBarFill = Color(0xFF6AD5C8)
    val StorageBarTrack = Color(0xFF2B3036)
    val CheckDim = Color(0xFF33373D)
    val ExtMuted = Color(0xFF9EA4AD)
    val FolderAmber = Color(0xFFE6A23C)
    val ZipOrange = Color(0xFF3FA9F5)
    val ApkGreen = Color(0xFF76C043)
    val MediaPink = Color(0xFFE86A92)
    val Purple = Color(0xFF9B7BFF)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFF9CA3AF)
    val Border = Color(0xFF262A30)
    val Danger = Color(0xFFD9383A)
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
