package com.xplore.multitab

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

@Composable
fun OverlayTopBar(
    title: String,
    subtitle: String = "",
    onClose: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(XploreColors.BgHeader)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onClose, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = XploreColors.Gold)
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = XploreColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = XploreColors.TextSecondary, fontSize = 11.sp, maxLines = 1)
            }
        }
        actions()
    }
}

@Composable
fun TextEditorOverlay(file: File, onClose: () -> Unit, onToast: (String) -> Unit) {
    var content by remember(file) { mutableStateOf("") }
    var loaded by remember(file) { mutableStateOf(false) }

    LaunchedEffect(file) {
        content = withContext(Dispatchers.IO) {
            try {
                if (file.length() > 1024 * 1024) {
                    val bytes = ByteArray(1024 * 1024)
                    val read = FileInputStream(file).use { it.read(bytes) }
                    String(bytes, 0, read.coerceAtLeast(0), Charsets.UTF_8) + "\n\n--- [تم اقتطاع الملف بعد 1 ميجابايت] ---"
                } else {
                    file.readText(Charsets.UTF_8)
                }
            } catch (e: Exception) {
                "تعذر قراءة الملف: ${e.message}"
            }
        }
        loaded = true
    }

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar(title = "محرر النصوص — ${file.name}", subtitle = FileOps.formatSize(file.length()), onClose = onClose) {
            IconButton(onClick = {
                try {
                    file.writeText(content, Charsets.UTF_8)
                    onToast("تم حفظ الملف بنجاح")
                } catch (e: Exception) {
                    onToast("فشل الحفظ: ${e.message}")
                }
            }) {
                Icon(Icons.Default.Save, contentDescription = "حفظ", tint = XploreColors.Cyan)
            }
        }
        if (!loaded) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = XploreColors.Gold)
            }
        } else {
            BasicTextField(
                value = content,
                onValueChange = { content = it },
                textStyle = TextStyle(color = XploreColors.TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp),
                cursorBrush = SolidColor(XploreColors.Gold),
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)
            )
        }
    }
}

@Composable
fun HexViewerOverlay(file: File, onClose: () -> Unit) {
    var lines by remember(file) { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(file) {
        lines = withContext(Dispatchers.IO) {
            val out = mutableListOf<String>()
            try {
                FileInputStream(file).use { fis ->
                    val buf = ByteArray(16)
                    var offset = 0
                    while (offset < 64 * 1024) {
                        val n = fis.read(buf)
                        if (n <= 0) break
                        val hex = buildString {
                            for (i in 0 until 16) {
                                if (i < n) append("%02X ".format(buf[i])) else append("   ")
                                if (i == 7) append(" ")
                            }
                        }
                        val ascii = buildString {
                            for (i in 0 until n) {
                                val c = buf[i].toInt() and 0xFF
                                append(if (c in 32..126) c.toChar() else '.')
                            }
                        }
                        out.add("%06X  %s |%s|".format(offset, hex, ascii))
                        offset += n
                    }
                }
            } catch (e: Exception) {
                out.add("خطأ في القراءة: ${e.message}")
            }
            out
        }
    }

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar(title = "عارض Hex — ${file.name}", subtitle = "أول 64 كيلوبايت • ${FileOps.formatSize(file.length())}", onClose = onClose)
        LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(8.dp)) {
            items(lines) { line ->
                Text(line, color = XploreColors.TextPrimary, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp)
            }
        }
    }
}

@Composable
fun ImageViewerOverlay(file: File, onClose: () -> Unit) {
    val bmp by produceState<Bitmap?>(initialValue = null, file) {
        value = withContext(Dispatchers.IO) {
            try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, opts)
                var sample = 1
                while (opts.outWidth / sample > 2048 || opts.outHeight / sample > 2048) sample *= 2
                BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            } catch (_: Exception) { null }
        }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar(title = file.name, subtitle = FileOps.formatSize(file.length()), onClose = onClose)
        Box(
            modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(0.8f, 6f)
                    offsetX += pan.x
                    offsetY += pan.y
                }
            },
            contentAlignment = Alignment.Center
        ) {
            val img = bmp
            if (img != null) {
                Image(
                    bitmap = img.asImageBitmap(),
                    contentDescription = file.name,
                    modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = offsetX, translationY = offsetY)
                )
            } else {
                Text("جارٍ تحميل الصورة...", color = XploreColors.TextSecondary)
            }
        }
    }
}

@Composable
fun PdfViewerOverlay(file: File, onClose: () -> Unit) {
    var pageIdx by remember(file) { mutableIntStateOf(0) }
    var pageCount by remember(file) { mutableIntStateOf(0) }
    var pageBmp by remember(file) { mutableStateOf<Bitmap?>(null) }
    var err by remember(file) { mutableStateOf<String?>(null) }

    LaunchedEffect(file, pageIdx) {
        withContext(Dispatchers.IO) {
            try {
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                pfd.use {
                    PdfRenderer(it).use { renderer ->
                        pageCount = renderer.pageCount
                        if (pageCount > 0) {
                            val safeIdx = pageIdx.coerceIn(0, pageCount - 1)
                            renderer.openPage(safeIdx).use { page ->
                                val w = (page.width * 2).coerceAtMost(1800)
                                val h = (page.height * 2).coerceAtMost(2400)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                bmp.eraseColor(android.graphics.Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                pageBmp = bmp
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                err = "تعذر فتح PDF: ${e.message}"
            }
        }
    }

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar(
            title = "عارض PDF — ${file.name}",
            subtitle = if (pageCount > 0) "صفحة ${pageIdx + 1} من $pageCount" else FileOps.formatSize(file.length()),
            onClose = onClose
        ) {
            IconButton(onClick = { if (pageIdx > 0) pageIdx-- }, enabled = pageIdx > 0) {
                Icon(Icons.Default.ChevronLeft, contentDescription = "السابق", tint = XploreColors.Gold)
            }
            IconButton(onClick = { if (pageIdx < pageCount - 1) pageIdx++ }, enabled = pageIdx < pageCount - 1) {
                Icon(Icons.Default.ChevronRight, contentDescription = "التالي", tint = XploreColors.Gold)
            }
        }
        Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
            when {
                err != null -> Text(err!!, color = XploreColors.Danger)
                pageBmp != null -> Image(bitmap = pageBmp!!.asImageBitmap(), contentDescription = "صفحة PDF", modifier = Modifier.fillMaxSize())
                else -> CircularProgressIndicator(color = XploreColors.Gold)
            }
        }
    }
}

@Composable
fun MediaViewerOverlay(file: File, isVideo: Boolean, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar(
            title = if (isVideo) "مشغل الفيديو — ${file.name}" else "مشغل الصوتيات — ${file.name}",
            subtitle = FileOps.formatSize(file.length()),
            onClose = onClose
        )
        if (isVideo) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            val mc = MediaController(ctx)
                            mc.setAnchorView(this)
                            setMediaController(mc)
                            setVideoURI(Uri.fromFile(file))
                            setOnPreparedListener { start() }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            var isPlaying by remember { mutableStateOf(false) }
            var posMs by remember { mutableIntStateOf(0) }
            var durMs by remember { mutableIntStateOf(1) }
            val player = remember(file) {
                MediaPlayer().apply {
                    try {
                        setDataSource(file.absolutePath)
                        prepare()
                        durMs = duration.coerceAtLeast(1)
                        start()
                        isPlaying = true
                    } catch (_: Exception) {
                    }
                }
            }
            DisposableEffect(file) {
                onDispose {
                    try { player.stop(); player.release() } catch (_: Exception) {}
                }
            }
            LaunchedEffect(isPlaying) {
                while (isPlaying) {
                    posMs = try { player.currentPosition } catch (_: Exception) { 0 }
                    delay(400)
                }
            }
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Default.MusicNote, contentDescription = null, tint = XploreColors.Gold, modifier = Modifier.size(72.dp))
                Spacer(Modifier.height(16.dp))
                Text(file.name, color = XploreColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                Slider(
                    value = posMs.toFloat().coerceIn(0f, durMs.toFloat()),
                    onValueChange = {
                        posMs = it.toInt()
                        try { player.seekTo(posMs) } catch (_: Exception) {}
                    },
                    valueRange = 0f..durMs.toFloat()
                )
                Text("${posMs / 1000}s / ${durMs / 1000}s", color = XploreColors.TextSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = {
                        if (isPlaying) { player.pause(); isPlaying = false } else { player.start(); isPlaying = true }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = XploreColors.Gold)
                ) {
                    Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null, tint = XploreColors.BgRoot)
                    Spacer(Modifier.width(6.dp))
                    Text(if (isPlaying) "إيقاف مؤقت" else "تشغيل", color = XploreColors.BgRoot, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun SqliteViewerOverlay(file: File, onClose: () -> Unit) {
    var tables by remember(file) { mutableStateOf<List<String>>(emptyList()) }
    var selectedTable by remember(file) { mutableStateOf<String?>(null) }
    var headers by remember { mutableStateOf<List<String>>(emptyList()) }
    var rows by remember { mutableStateOf<List<List<String>>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(file) {
        withContext(Dispatchers.IO) {
            try {
                SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name", null).use { c ->
                        val list = mutableListOf<String>()
                        while (c.moveToNext()) list.add(c.getString(0))
                        tables = list
                        if (list.isNotEmpty()) selectedTable = list.first()
                    }
                }
            } catch (e: Exception) {
                err = "تعذر فتح قاعدة البيانات: ${e.message}"
            }
        }
    }

    LaunchedEffect(selectedTable) {
        val tbl = selectedTable ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            try {
                SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    db.rawQuery("SELECT * FROM \"$tbl\" LIMIT 100", null).use { c ->
                        headers = c.columnNames.toList()
                        val data = mutableListOf<List<String>>()
                        while (c.moveToNext()) {
                            data.add((0 until c.columnCount).map { idx ->
                                try { c.getString(idx) ?: "NULL" } catch (_: Exception) { "<BLOB>" }
                            })
                        }
                        rows = data
                    }
                }
            } catch (e: Exception) {
                err = e.message
            }
        }
    }

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar(title = "عارض SQLite — ${file.name}", subtitle = "${tables.size} جدول", onClose = onClose)
        if (err != null) {
            Text(err!!, color = XploreColors.Danger, modifier = Modifier.padding(16.dp))
        } else {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).background(XploreColors.BgPane).padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (t in tables) {
                    val active = t == selectedTable
                    Surface(
                        color = if (active) XploreColors.Gold else XploreColors.BgTabInactive,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.clickable { selectedTable = t }
                    ) {
                        Text(t, color = if (active) XploreColors.BgRoot else XploreColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                    }
                }
            }
            LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(8.dp)) {
                if (headers.isNotEmpty()) {
                    item {
                        Row(Modifier.background(XploreColors.BgHeader).padding(vertical = 6.dp)) {
                            for (h in headers) {
                                Text(h, color = XploreColors.Gold, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(130.dp).padding(horizontal = 6.dp))
                            }
                        }
                    }
                }
                items(rows) { r ->
                    Row(Modifier.padding(vertical = 4.dp)) {
                        for (cell in r) {
                            Text(cell, color = XploreColors.TextPrimary, fontSize = 11.sp, maxLines = 2, modifier = Modifier.width(130.dp).padding(horizontal = 6.dp))
                        }
                    }
                    HorizontalDivider(color = XploreColors.Border)
                }
            }
        }
    }
}
