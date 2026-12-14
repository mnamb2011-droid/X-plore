package com.xplore.multitab

import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32

object FileOps {
    private val arDateFmt = SimpleDateFormat("d MMMM، h:mm a", Locale("ar", "EG"))

    fun formatSize(bytes: Long): String {
        if (bytes < 1024L) return "${bytes}B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0fKB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.0fMB", mb)
        return String.format(Locale.US, "%.1fGB", mb / 1024.0)
    }

    fun formatDate(millis: Long): String = arDateFmt.format(Date(millis))

    fun listSorted(
        dir: File,
        showHidden: Boolean,
        sortField: SortField,
        ascending: Boolean
    ): List<File> {
        val raw = dir.listFiles()?.toList().orEmpty()
            .filter { showHidden || !it.name.startsWith(".") }

        val cmp = Comparator<File> { a, b ->
            if (a.isDirectory != b.isDirectory) {
                return@Comparator if (a.isDirectory) -1 else 1
            }
            val base = when (sortField) {
                SortField.NAME -> a.name.lowercase(Locale.ROOT).compareTo(b.name.lowercase(Locale.ROOT))
                SortField.DATE -> a.lastModified().compareTo(b.lastModified())
                SortField.SIZE -> a.length().compareTo(b.length())
                SortField.EXT -> a.extension.lowercase(Locale.ROOT).compareTo(b.extension.lowercase(Locale.ROOT))
            }
            if (ascending) base else -base
        }
        return raw.sortedWith(cmp)
    }

    fun buildTreeRows(
        rootDir: File,
        expandedPaths: Set<String>,
        showHidden: Boolean,
        sortField: SortField,
        ascending: Boolean,
        searchQuery: String,
        searchContent: Boolean = false,
        maxDepth: Int = 6
    ): List<TreeRowItem> {
        if (searchQuery.isNotBlank()) {
            val results = mutableListOf<TreeRowItem>()
            searchRecursive(rootDir, searchQuery.trim().lowercase(Locale.ROOT), showHidden, searchContent, results, 300)
            return results
        }
        val out = mutableListOf<TreeRowItem>()
        fun walk(dir: File, depth: Int, activeGroup: String?) {
            val children = listSorted(dir, showHidden, sortField, ascending)
            for (child in children) {
                val isExp = child.isDirectory && expandedPaths.contains(child.absolutePath)
                val grp = activeGroup ?: (if (isExp) child.absolutePath else null)
                out.add(TreeRowItem(file = child, depth = depth, isExpanded = isExp, groupRootPath = grp))
                if (isExp && depth < maxDepth) {
                    walk(child, depth + 1, grp)
                }
            }
        }
        walk(rootDir, 0, null)
        return out
    }

    private fun searchRecursive(
        dir: File,
        query: String,
        showHidden: Boolean,
        searchContent: Boolean,
        out: MutableList<TreeRowItem>,
        limit: Int
    ) {
        if (out.size >= limit) return
        val files = dir.listFiles() ?: return
        for (f in files) {
            if (out.size >= limit) return
            if (!showHidden && f.name.startsWith(".")) continue
            var matched = f.name.lowercase(Locale.ROOT).contains(query)
            if (!matched && searchContent && f.isFile && f.length() in 1..(512 * 1024) &&
                f.extension.lowercase() in setOf("txt", "md", "json", "xml", "kt", "java", "py", "js", "html", "css", "log", "csv", "ini", "yml", "sh", "srt")
            ) {
                matched = try { f.readText(Charsets.UTF_8).lowercase(Locale.ROOT).contains(query) } catch (_: Exception) { false }
            }
            if (matched) {
                out.add(TreeRowItem(file = f, depth = 0, isExpanded = false))
            }
            if (f.isDirectory && f.canRead()) {
                searchRecursive(f, query, showHidden, searchContent, out, limit)
            }
        }
    }

    fun findDuplicates(rootDir: File, maxFiles: Int = 4000): List<DuplicateGroup> {
        val bySize = mutableMapOf<Long, MutableList<File>>()
        var scanned = 0
        val stack = ArrayDeque<File>()
        stack.add(rootDir)
        while (stack.isNotEmpty() && scanned < maxFiles) {
            val cur = stack.removeLast()
            val list = cur.listFiles() ?: continue
            for (f in list) {
                if (f.isDirectory) {
                    if (!f.name.startsWith(".") && f.canRead()) stack.add(f)
                } else if (f.length() > 0L) {
                    scanned++
                    bySize.getOrPut(f.length()) { mutableListOf() }.add(f)
                }
                if (scanned >= maxFiles) break
            }
        }
        val groups = mutableListOf<DuplicateGroup>()
        for ((size, candidates) in bySize) {
            if (candidates.size < 2) continue
            val byHash = mutableMapOf<String, MutableList<File>>()
            for (c in candidates) {
                val h = try { quickSha256(c) } catch (_: Exception) { continue }
                byHash.getOrPut(h) { mutableListOf() }.add(c)
            }
            for ((hash, dupes) in byHash) {
                if (dupes.size >= 2) groups.add(DuplicateGroup(hash, size, dupes))
            }
        }
        return groups.sortedByDescending { it.sizeBytes * (it.files.size - 1) }
    }

    private fun quickSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun copyRecursive(src: File, destDir: File): Boolean {
        if (!destDir.exists()) destDir.mkdirs()
        val target = resolveUniqueTarget(destDir, src.name)
        return if (src.isDirectory) {
            target.mkdirs()
            src.listFiles()?.all { copyRecursive(it, target) } ?: true
        } else {
            FileInputStream(src).use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output, 64 * 1024)
                }
            }
            true
        }
    }

    fun moveRecursive(src: File, destDir: File): Boolean {
        if (!destDir.exists()) destDir.mkdirs()
        val target = resolveUniqueTarget(destDir, src.name)
        if (src.renameTo(target)) return true
        return if (copyRecursive(src, destDir)) {
            src.deleteRecursively()
        } else {
            false
        }
    }

    fun syncFolders(sourceDir: File, targetDir: File, twoWay: Boolean): SyncReport {
        var copied = 0
        var updated = 0
        var skipped = 0
        val errors = mutableListOf<String>()
        fun syncOneWay(src: File, dst: File) {
            if (!dst.exists()) dst.mkdirs()
            val items = src.listFiles() ?: return
            for (item in items) {
                val out = File(dst, item.name)
                try {
                    if (item.isDirectory) syncOneWay(item, out)
                    else if (!out.exists()) {
                        item.copyTo(out, overwrite = true)
                        out.setLastModified(item.lastModified())
                        copied++
                    } else if (item.lastModified() > out.lastModified() + 2000L || item.length() != out.length()) {
                        if (item.lastModified() >= out.lastModified()) {
                            item.copyTo(out, overwrite = true)
                            out.setLastModified(item.lastModified())
                            updated++
                        } else skipped++
                    } else skipped++
                } catch (e: Exception) {
                    errors.add("${item.name}: ${e.message}")
                }
            }
        }
        syncOneWay(sourceDir, targetDir)
        if (twoWay) syncOneWay(targetDir, sourceDir)
        return SyncReport(copied, updated, skipped, errors)
    }

    private fun resolveUniqueTarget(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val base = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var idx = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_($idx)$ext")
            idx++
        }
        return candidate
    }

    fun folderSize(file: File, maxFiles: Int = 5000): Long {
        if (!file.isDirectory) return file.length()
        var total = 0L
        var count = 0
        val stack = ArrayDeque<File>()
        stack.add(file)
        while (stack.isNotEmpty() && count < maxFiles) {
            val cur = stack.removeLast()
            val list = cur.listFiles() ?: continue
            for (c in list) {
                count++
                if (c.isDirectory) stack.add(c) else total += c.length()
                if (count >= maxFiles) break
            }
        }
        return total
    }

    fun computeHashes(file: File): Map<String, String> {
        if (!file.isFile || !file.canRead()) return emptyMap()
        val md5 = MessageDigest.getInstance("MD5")
        val sha1 = MessageDigest.getInstance("SHA-1")
        val sha256 = MessageDigest.getInstance("SHA-256")
        val crc = CRC32()
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md5.update(buf, 0, n)
                sha1.update(buf, 0, n)
                sha256.update(buf, 0, n)
                crc.update(buf, 0, n)
            }
        }
        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
        return linkedMapOf(
            "CRC32" to "%08x".format(crc.value),
            "MD5" to md5.digest().toHex(),
            "SHA-1" to sha1.digest().toHex(),
            "SHA-256" to sha256.digest().toHex()
        )
    }

    fun openExternal(context: Context, file: File) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
            val ext = file.extension.lowercase(Locale.ROOT)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "فتح بواسطة"))
        } catch (_: Exception) {
        }
    }

    fun shareFiles(context: Context, files: List<File>) {
        val valid = files.filter { it.isFile }
        if (valid.isEmpty()) return
        try {
            val uris = ArrayList(valid.map {
                FileProvider.getUriForFile(context, "${context.packageName}.provider", it)
            })
            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).apply {
                    type = "*/*"
                    putExtra(Intent.EXTRA_STREAM, uris.first())
                }
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                }
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(intent, "مشاركة الملفات"))
        } catch (_: Exception) {
        }
    }
}
