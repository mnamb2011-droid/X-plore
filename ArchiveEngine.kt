package com.xplore.multitab

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

object ArchiveEngine {
    fun isArchiveLike(file: File): Boolean {
        val lower = file.name.lowercase()
        val ext = file.extension.lowercase()
        return file.isFile && (
            ext in setOf("zip", "apk", "jar", "epub", "docx", "xlsx", "pptx", "tar", "tgz") ||
                lower.endsWith(".tar.gz")
            )
    }

    fun isZipLike(file: File): Boolean = isArchiveLike(file)

    private fun isTarArchive(path: String): Boolean {
        val low = path.lowercase()
        return low.endsWith(".tar") || low.endsWith(".tgz") || low.endsWith(".tar.gz")
    }

    fun listZipEntries(archivePath: String, innerDir: String): List<TreeRowItem> {
        val prefix = if (innerDir.isEmpty()) "" else innerDir.trimEnd('/') + "/"
        val dirs = linkedSetOf<String>()
        val fileRows = mutableListOf<TreeRowItem>()
        try {
            if (isTarArchive(archivePath)) {
                BufferedInputStream(FileInputStream(archivePath)).use { bis ->
                    val raw = if (archivePath.lowercase().endsWith(".gz") || archivePath.lowercase().endsWith(".tgz")) {
                        GzipCompressorInputStream(bis)
                    } else bis
                    TarArchiveInputStream(raw).use { tis ->
                        var e: TarArchiveEntry? = tis.nextEntry
                        while (e != null) {
                            val name = e.name.trimStart('.', '/')
                            if (name.startsWith(prefix) && name != prefix) {
                                val rest = name.removePrefix(prefix)
                                val slash = rest.indexOf('/')
                                if (slash >= 0) {
                                    dirs.add(rest.substring(0, slash))
                                } else if (!e.isDirectory) {
                                    fileRows.add(
                                        TreeRowItem(
                                            file = File(archivePath),
                                            depth = 0,
                                            isExpanded = false,
                                            groupRootPath = archivePath,
                                            isZipEntry = true,
                                            zipEntryName = name,
                                            zipEntrySize = e.size.coerceAtLeast(0L),
                                            zipEntryIsDir = false
                                        )
                                    )
                                }
                            }
                            e = tis.nextEntry
                        }
                    }
                }
            } else {
                ZipFile(archivePath).use { zf ->
                    val entries = zf.entries()
                    while (entries.hasMoreElements()) {
                        val e = entries.nextElement()
                        val name = e.name
                        if (!name.startsWith(prefix) || name == prefix) continue
                        val rest = name.removePrefix(prefix)
                        val slashIdx = rest.indexOf('/')
                        if (slashIdx >= 0) {
                            dirs.add(rest.substring(0, slashIdx))
                        } else if (!e.isDirectory) {
                            fileRows.add(
                                TreeRowItem(
                                    file = File(archivePath),
                                    depth = 0,
                                    isExpanded = false,
                                    groupRootPath = archivePath,
                                    isZipEntry = true,
                                    zipEntryName = name,
                                    zipEntrySize = e.size.coerceAtLeast(0L),
                                    zipEntryIsDir = false
                                )
                            )
                        }
                    }
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        val dirRows = dirs.sorted().map { d ->
            TreeRowItem(
                file = File(archivePath),
                depth = 0,
                isExpanded = false,
                groupRootPath = archivePath,
                isZipEntry = true,
                zipEntryName = prefix + d + "/",
                zipEntrySize = 0L,
                zipEntryIsDir = true
            )
        }
        return dirRows + fileRows.sortedBy { it.zipEntryName.lowercase() }
    }

    fun extractAll(archivePath: String, destDir: File): Int {
        var count = 0
        val cleanBaseName = File(archivePath).name.removeSuffix(".tar.gz").substringBeforeLast('.')
        val outBase = File(destDir, cleanBaseName).apply { mkdirs() }
        val baseCanon = outBase.canonicalPath
        if (isTarArchive(archivePath)) {
            BufferedInputStream(FileInputStream(archivePath)).use { bis ->
                val raw = if (archivePath.lowercase().endsWith(".gz") || archivePath.lowercase().endsWith(".tgz")) {
                    GzipCompressorInputStream(bis)
                } else bis
                TarArchiveInputStream(raw).use { tis ->
                    var e: TarArchiveEntry? = tis.nextEntry
                    while (e != null) {
                        val outFile = File(outBase, e.name)
                        if (outFile.canonicalPath.startsWith(baseCanon)) {
                            if (e.isDirectory) outFile.mkdirs()
                            else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { tis.copyTo(it, 64 * 1024) }
                                count++
                            }
                        }
                        e = tis.nextEntry
                    }
                }
            }
        } else {
            ZipFile(archivePath).use { zf ->
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    val outFile = File(outBase, e.name)
                    if (!outFile.canonicalPath.startsWith(baseCanon)) continue
                    if (e.isDirectory) outFile.mkdirs()
                    else {
                        outFile.parentFile?.mkdirs()
                        zf.getInputStream(e).use { inp ->
                            FileOutputStream(outFile).use { out -> inp.copyTo(out, 64 * 1024) }
                        }
                        count++
                    }
                }
            }
        }
        return count
    }

    fun compressToZip(sources: List<File>, destZip: File): Int {
        var count = 0
        ZipOutputStream(FileOutputStream(destZip)).use { zos ->
            fun addItem(file: File, basePath: String) {
                val entryName = if (basePath.isEmpty()) file.name else "$basePath/${file.name}"
                if (file.isDirectory) {
                    val children = file.listFiles()
                    if (children.isNullOrEmpty()) {
                        zos.putNextEntry(ZipEntry("$entryName/"))
                        zos.closeEntry()
                    } else {
                        for (child in children) addItem(child, entryName)
                    }
                } else {
                    zos.putNextEntry(ZipEntry(entryName))
                    FileInputStream(file).use { it.copyTo(zos, 64 * 1024) }
                    zos.closeEntry()
                    count++
                }
            }
            for (s in sources) addItem(s, "")
        }
        return count
    }
}
