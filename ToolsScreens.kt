package com.xplore.multitab

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun DiskMapOverlay(dir: File, onNavigate: (File) -> Unit, onClose: () -> Unit) {
    var nodes by remember(dir) { mutableStateOf<List<DiskNode>>(emptyList()) }
    var loading by remember(dir) { mutableStateOf(true) }

    LaunchedEffect(dir) {
        loading = true
        nodes = withContext(Dispatchers.IO) {
            dir.listFiles()?.map { f ->
                DiskNode(file = f, sizeBytes = FileOps.folderSize(f), isDir = f.isDirectory)
            }?.sortedByDescending { it.sizeBytes }.orEmpty()
        }
        loading = false
    }
    val total = nodes.sumOf { it.sizeBytes }.coerceAtLeast(1L)

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar("خريطة القرص (Disk Map)", "${dir.absolutePath} • ${FileOps.formatSize(total)}", onClose)
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = XploreColors.OrangeFrame) }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(nodes) { node ->
                    val ratio = (node.sizeBytes.toFloat() / total.toFloat()).coerceIn(0.01f, 1f)
                    Column(
                        Modifier.fillMaxWidth().background(XploreColors.BgHeader, MaterialTheme.shapes.small)
                            .clickable { if (node.isDir) onNavigate(node.file) }.padding(10.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (node.isDir) Icons.Default.Folder else Icons.Default.InsertDriveFile, null, tint = if (node.isDir) XploreColors.FolderAmber else XploreColors.Cyan, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(node.file.name, color = XploreColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1)
                            Text("${FileOps.formatSize(node.sizeBytes)} (${"%.1f".format(ratio * 100f)}%)", color = XploreColors.StorageBarFill, fontSize = 11.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.fillMaxWidth().height(5.dp).background(XploreColors.StorageBarTrack)) {
                            Box(Modifier.fillMaxWidth(ratio).fillMaxHeight().background(XploreColors.StorageBarFill))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DuplicateFinderOverlay(dir: File, onClose: () -> Unit, onToast: (String) -> Unit) {
    var groups by remember(dir) { mutableStateOf<List<DuplicateGroup>>(emptyList()) }
    var loading by remember(dir) { mutableStateOf(true) }

    LaunchedEffect(dir) {
        loading = true
        groups = withContext(Dispatchers.IO) { FileOps.findDuplicates(dir) }
        loading = false
    }

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar("الملفات المكررة (SHA-256)", "${groups.size} مجموعة مطابقة في ${dir.name}", onClose)
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = XploreColors.OrangeFrame) }
        } else if (groups.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("لا توجد ملفات مكررة في هذا المجلد", color = XploreColors.TextSecondary)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(groups, key = { it.sha256 }) { g ->
                    Column(Modifier.fillMaxWidth().background(XploreColors.BgHeader, MaterialTheme.shapes.small).padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${g.files.size} نسخ • ${FileOps.formatSize(g.sizeBytes)} للنسخة", color = XploreColors.OrangeFrame, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        g.files.forEachIndexed { idx, f ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(f.absolutePath, color = XploreColors.TextPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                if (idx > 0) {
                                    IconButton(onClick = {
                                        if (f.delete()) {
                                            groups = groups.mapNotNull { grp ->
                                                if (grp.sha256 != g.sha256) grp
                                                else {
                                                    val rem = grp.files.filter { it.exists() }
                                                    if (rem.size >= 2) grp.copy(files = rem) else null
                                                }
                                            }
                                            onToast("تم حذف النسخة المكررة: ${f.name}")
                                        }
                                    }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.Delete, "حذف", tint = XploreColors.Danger, modifier = Modifier.size(18.dp))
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

@Composable
fun AppManagerOverlay(backupDestDir: File, onClose: () -> Unit, onToast: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var showSystem by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            pm.getInstalledApplications(0).mapNotNull { info ->
                try {
                    val pkgInfo = pm.getPackageInfo(info.packageName, 0)
                    AppEntry(
                        label = pm.getApplicationLabel(info).toString(),
                        packageName = info.packageName,
                        versionName = pkgInfo.versionName ?: "1.0",
                        apkPath = info.sourceDir,
                        apkSize = File(info.sourceDir).length(),
                        isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    )
                } catch (_: Exception) { null }
            }.sortedBy { it.label.lowercase() }
        }
        loading = false
    }

    val filtered = apps.filter {
        (showSystem || !it.isSystem) && (query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true))
    }

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar("مدير التطبيقات (${filtered.size})", "النسخ الاحتياطي إلى: ${backupDestDir.name}", onClose) {
            TextButton(onClick = { showSystem = !showSystem }) {
                Text(if (showSystem) "إخفاء النظام" else "إظهار النظام", color = XploreColors.Cyan, fontSize = 11.sp)
            }
        }
        OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text("بحث في التطبيقات...", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(8.dp))
        if (loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = XploreColors.OrangeFrame) }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(filtered, key = { it.packageName }) { app ->
                    Row(Modifier.fillMaxWidth().background(XploreColors.BgHeader, MaterialTheme.shapes.small).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        XploreApkBugIcon(size = 26.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(app.label, color = XploreColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text("${app.packageName} • v${app.versionName} • ${FileOps.formatSize(app.apkSize)}", color = XploreColors.TextSecondary, fontSize = 10.sp, maxLines = 1)
                        }
                        IconButton(onClick = {
                            scope.launch(Dispatchers.IO) {
                                val outName = "${app.label.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_")}_${app.versionName}.apk"
                                val dst = File(backupDestDir, outName)
                                val ok = try { File(app.apkPath).copyTo(dst, overwrite = true); true } catch (_: Exception) { false }
                                withContext(Dispatchers.Main) { onToast(if (ok) "تم استخراج APK: ${dst.name}" else "فشل استخراج APK") }
                            }
                        }) { Icon(Icons.Default.Download, "نسخ APK", tint = XploreColors.OrangeFrame) }
                        IconButton(onClick = {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.parse("package:${app.packageName}")
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                        }) { Icon(Icons.Default.Info, "معلومات", tint = XploreColors.Cyan) }
                    }
                }
            }
        }
    }
}

@Composable
fun ServersPanelOverlay(rootDir: File, onClose: () -> Unit, onToast: (String) -> Unit) {
    var httpOn by remember { mutableStateOf(WifiServer.isHttpRunning()) }
    var ftpOn by remember { mutableStateOf(WifiServer.isFtpRunning()) }
    var httpPortTxt by remember { mutableStateOf(WifiServer.httpPort.toString()) }
    var ftpPortTxt by remember { mutableStateOf(WifiServer.ftpPort.toString()) }
    val ip = remember(httpOn, ftpOn) { WifiServer.getLocalIpAddress() }

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar("خادم الواي فاي وخادم FTP", rootDir.absolutePath, onClose)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Surface(color = XploreColors.BgHeader, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("خادم الواي فاي (HTTP Web Server)", color = XploreColors.TreeBlue, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    if (httpOn) Text("http://$ip:${WifiServer.httpPort}/", color = XploreColors.StorageBarFill, fontFamily = FontFamily.Monospace, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(value = httpPortTxt, onValueChange = { httpPortTxt = it.filter(Char::isDigit) }, label = { Text("منفذ HTTP") }, singleLine = true, enabled = !httpOn)
                    Button(
                        onClick = {
                            if (httpOn) { WifiServer.stopHttp(); httpOn = false; onToast("تم إيقاف خادم الواي فاي") }
                            else {
                                val p = httpPortTxt.toIntOrNull()?.coerceIn(1024, 65535) ?: 8080
                                httpOn = WifiServer.startHttp(rootDir, p)
                                onToast(if (httpOn) "يعمل الآن على المنفذ $p" else "تعذر التشغيل")
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = if (httpOn) XploreColors.Danger else XploreColors.TreeBlue)
                    ) { Text(if (httpOn) "إيقاف خادم الواي فاي" else "تشغيل خادم الواي فاي", color = XploreColors.BgRoot, fontWeight = FontWeight.Bold) }
                }
            }

            Surface(color = XploreColors.BgHeader, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("خادم FTP المدمج", color = XploreColors.Purple, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    if (ftpOn) Text("ftp://$ip:${WifiServer.ftpPort}/", color = XploreColors.ApkGreen, fontFamily = FontFamily.Monospace, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(value = ftpPortTxt, onValueChange = { ftpPortTxt = it.filter(Char::isDigit) }, label = { Text("منفذ FTP") }, singleLine = true, enabled = !ftpOn)
                    Button(
                        onClick = {
                            if (ftpOn) { WifiServer.stopFtp(); ftpOn = false; onToast("تم إيقاف خادم FTP") }
                            else {
                                val p = ftpPortTxt.toIntOrNull()?.coerceIn(1024, 65535) ?: 2121
                                ftpOn = WifiServer.startFtp(rootDir, p)
                                onToast(if (ftpOn) "خادم FTP يعمل على المنفذ $p" else "تعذر التشغيل")
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = if (ftpOn) XploreColors.Danger else XploreColors.ApkGreen)
                    ) { Text(if (ftpOn) "إيقاف خادم FTP" else "تشغيل خادم FTP", color = XploreColors.BgRoot, fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
fun NetworkHubOverlay(localDir: File, onClose: () -> Unit, onToast: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var protocol by remember { mutableStateOf(RemoteProtocol.SMB) }
    var host by remember { mutableStateOf("192.168.1.") }
    var port by remember { mutableStateOf("445") }
    var shareName by remember { mutableStateOf("Shared") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var remotePath by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<RemoteEntry>>(emptyList()) }
    var discovered by remember { mutableStateOf<List<DiscoveredHost>>(emptyList()) }
    var sshCmd by remember { mutableStateOf("uname -a && df -h") }
    var sshOut by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    fun loadDir(targetPath: String) {
        loading = true
        err = null
        scope.launch(Dispatchers.IO) {
            try {
                val p = port.toIntOrNull() ?: protocol.defaultPort
                val list = when (protocol) {
                    RemoteProtocol.SMB -> NetworkClients.listSmb(host.trim(), shareName.trim(), user.trim(), pass, targetPath)
                    RemoteProtocol.FTP -> NetworkClients.listFtp(host.trim(), p, user.trim(), pass, targetPath.ifBlank { "/" })
                    RemoteProtocol.SFTP -> NetworkClients.listSftp(host.trim(), p, user.trim(), pass, targetPath.ifBlank { "/" })
                    RemoteProtocol.WEBDAV -> NetworkClients.listWebDav(host.trim(), user.trim(), pass, targetPath)
                }
                withContext(Dispatchers.Main) {
                    remotePath = targetPath
                    entries = list
                    loading = false
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    err = "خطأ اتصال: ${e.message}"
                    loading = false
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar("الشبكة والسحابة (LAN / SMB2 / FTP / SFTP / WebDAV)", "التنزيل إلى: ${localDir.name}", onClose)
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RemoteProtocol.entries.forEach { p ->
                    FilterChip(
                        selected = protocol == p,
                        onClick = {
                            protocol = p
                            port = p.defaultPort.toString()
                            if (p == RemoteProtocol.WEBDAV && !host.startsWith("http")) host = "https://"
                            entries = emptyList()
                            remotePath = ""
                        },
                        label = { Text(p.label, fontSize = 11.sp) }
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text(if (protocol == RemoteProtocol.WEBDAV) "رابط WebDAV / Nextcloud" else "IP / Host") }, singleLine = true, modifier = Modifier.weight(2f))
                if (protocol != RemoteProtocol.WEBDAV) {
                    OutlinedTextField(value = port, onValueChange = { port = it.filter(Char::isDigit) }, label = { Text("Port") }, singleLine = true, modifier = Modifier.weight(1f))
                }
            }
            if (protocol == RemoteProtocol.SMB) {
                OutlinedTextField(value = shareName, onValueChange = { shareName = it }, label = { Text("اسم المشاركة (Share Name)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = user, onValueChange = { user = it }, label = { Text("المستخدم") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(value = pass, onValueChange = { pass = it }, label = { Text("كلمة المرور") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { loadDir("") }, colors = ButtonDefaults.buttonColors(containerColor = XploreColors.OrangeFrame)) {
                    Text("اتصال وتصفح", color = XploreColors.BgRoot, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(onClick = {
                    loading = true
                    scope.launch(Dispatchers.IO) {
                        val found = NetworkClients.scanLanSubnet(WifiServer.getLocalIpAddress())
                        withContext(Dispatchers.Main) {
                            discovered = found
                            loading = false
                            onToast("تم العثور على ${found.size} جهاز على الشبكة")
                        }
                    }
                }) { Text("فحص LAN") }
            }
            if (discovered.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    discovered.forEach { d ->
                        AssistChip(
                            onClick = { host = d.ip },
                            label = { Text("${d.ip} (${d.services.joinToString("/")})", fontSize = 10.sp) }
                        )
                    }
                }
            }
            if (protocol == RemoteProtocol.SFTP) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = sshCmd, onValueChange = { sshCmd = it }, label = { Text("أمر SSH Shell") }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = {
                        loading = true
                        scope.launch(Dispatchers.IO) {
                            val res = try { NetworkClients.runSshCommand(host.trim(), port.toIntOrNull() ?: 22, user.trim(), pass, sshCmd) } catch (e: Exception) { "خطأ: ${e.message}" }
                            withContext(Dispatchers.Main) { sshOut = res; loading = false }
                        }
                    }) { Text("تشغيل") }
                }
                if (sshOut.isNotBlank()) {
                    Text(sshOut, color = XploreColors.ApkGreen, fontFamily = FontFamily.Monospace, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().background(XploreColors.BgHeader).padding(8.dp))
                }
            }
            if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = XploreColors.OrangeFrame)
            if (err != null) Text(err!!, color = XploreColors.Danger, fontSize = 12.sp)

            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(entries) { e ->
                    Row(
                        Modifier.fillMaxWidth().background(XploreColors.BgHeader, MaterialTheme.shapes.small)
                            .clickable {
                                if (e.isDir) loadDir(e.fullPath)
                                else {
                                    loading = true
                                    scope.launch(Dispatchers.IO) {
                                        val msg = try {
                                            val p = port.toIntOrNull() ?: protocol.defaultPort
                                            val saved = when (protocol) {
                                                RemoteProtocol.SMB -> NetworkClients.downloadSmb(host.trim(), shareName.trim(), user.trim(), pass, e.fullPath, localDir)
                                                RemoteProtocol.FTP -> NetworkClients.downloadFtp(host.trim(), p, user.trim(), pass, e.fullPath, localDir)
                                                RemoteProtocol.SFTP -> NetworkClients.downloadSftp(host.trim(), p, user.trim(), pass, e.fullPath, localDir)
                                                RemoteProtocol.WEBDAV -> NetworkClients.downloadWebDav(host.trim(), user.trim(), pass, e.fullPath, localDir)
                                            }
                                            "تم تنزيل: ${saved.name}"
                                        } catch (ex: Exception) { "فشل التنزيل: ${ex.message}" }
                                        withContext(Dispatchers.Main) { loading = false; onToast(msg) }
                                    }
                                }
                            }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(if (e.isDir) Icons.Default.Folder else Icons.Default.CloudDownload, null, tint = if (e.isDir) XploreColors.FolderAmber else XploreColors.Cyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(e.name, color = XploreColors.TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        if (!e.isDir && e.size > 0L) Text(FileOps.formatSize(e.size), color = XploreColors.TextSecondary, fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun VaultPanelOverlay(localDir: File, selectedLocalFiles: List<File>, onClose: () -> Unit, onToast: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var unlocked by remember { mutableStateOf(false) }
    var hasPin by remember { mutableStateOf(VaultEngine.hasPin(context)) }
    var pinInput by remember { mutableStateOf("") }
    var vaultFiles by remember { mutableStateOf<List<File>>(emptyList()) }

    fun refreshVault() { vaultFiles = VaultEngine.listVaultFiles(context) }

    fun triggerBiometric() {
        val act = context as? FragmentActivity ?: return
        val bm = BiometricManager.from(act)
        if (bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL) != BiometricManager.BIOMETRIC_SUCCESS) {
            onToast("البصمة غير مفعّلة على الجهاز، استخدم رمز PIN")
            return
        }
        val prompt = BiometricPrompt(act, ContextCompat.getMainExecutor(act), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                unlocked = true
                refreshVault()
            }
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("فتح خزنة X-plore المشفرة")
            .setSubtitle("تشفير AES-256-GCM")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(info)
    }

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar("الخزنة المشفرة (AES-256 Vault)", if (unlocked) "${vaultFiles.size} ملف مشفر" else "مقفلة", onClose)
        if (!unlocked) {
            Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Default.Lock, null, tint = XploreColors.OrangeFrame, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(12.dp))
                Text(if (hasPin) "أدخل رمز PIN أو استخدم البصمة" else "أنشئ رمز PIN جديد للخزنة", color = XploreColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(value = pinInput, onValueChange = { pinInput = it }, label = { Text("رمز PIN") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            if (!hasPin) {
                                if (pinInput.length < 4) { onToast("أدخل 4 أرقام على الأقل"); return@Button }
                                VaultEngine.setPin(context, pinInput)
                                hasPin = true; unlocked = true; refreshVault()
                            } else if (VaultEngine.verifyPin(context, pinInput)) {
                                unlocked = true; refreshVault()
                            } else onToast("رمز PIN غير صحيح")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = XploreColors.OrangeFrame)
                    ) { Text(if (hasPin) "فتح" else "حفظ وفتح", color = XploreColors.BgRoot, fontWeight = FontWeight.Bold) }
                    if (hasPin) {
                        OutlinedButton(onClick = { triggerBiometric() }) {
                            Icon(Icons.Default.Fingerprint, null, tint = XploreColors.Cyan)
                            Spacer(Modifier.width(4.dp))
                            Text("البصمة")
                        }
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val eligible = selectedLocalFiles.filter { it.isFile }
                Button(
                    onClick = {
                        if (eligible.isEmpty()) { onToast("حدّد ملفات في الصفحة النشطة أولاً"); return@Button }
                        scope.launch(Dispatchers.IO) {
                            eligible.forEach { VaultEngine.encryptIntoVault(context, it, deleteOriginal = false) }
                            withContext(Dispatchers.Main) { refreshVault(); onToast("تم تشفير ${eligible.size} ملف داخل الخزنة") }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = XploreColors.OrangeFrame),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("تشفير الملفات المحددة (${eligible.size}) إلى الخزنة", color = XploreColors.BgRoot, fontWeight = FontWeight.Bold) }

                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(vaultFiles, key = { it.absolutePath }) { vf ->
                        Row(Modifier.fillMaxWidth().background(XploreColors.BgHeader, MaterialTheme.shapes.small).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.EnhancedEncryption, null, tint = XploreColors.Purple, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(vf.name.removeSuffix(".xvault"), color = XploreColors.TextPrimary, fontSize = 13.sp)
                                Text(FileOps.formatSize(vf.length()), color = XploreColors.TextSecondary, fontSize = 10.sp)
                            }
                            IconButton(onClick = {
                                scope.launch(Dispatchers.IO) {
                                    val out = VaultEngine.decryptFromVault(context, vf, localDir)
                                    withContext(Dispatchers.Main) { onToast("تم فك التشفير إلى: ${out.name}") }
                                }
                            }) { Icon(Icons.Default.LockOpen, "فك تشفير", tint = XploreColors.Cyan) }
                            IconButton(onClick = { vf.delete(); refreshVault() }) {
                                Icon(Icons.Default.Delete, "حذف", tint = XploreColors.Danger)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RootShellOverlay(workDir: File, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hasShizuku = remember {
        try { context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0); true } catch (_: Exception) { false }
    }
    var cmd by remember { mutableStateOf("ls -la") }
    var useRoot by remember { mutableStateOf(false) }
    var output by remember { mutableStateOf("المجلد الحالي: ${workDir.absolutePath}\nحالة Shizuku: ${if (hasShizuku) "مثبّت" else "غير مثبّت"}") }
    var running by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar("طرفية الأوامر / Root / Shizuku", workDir.absolutePath, onClose)
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = cmd, onValueChange = { cmd = it }, label = { Text("الأمر (Shell Command)") }, singleLine = true, modifier = Modifier.weight(1f))
                FilterChip(selected = useRoot, onClick = { useRoot = !useRoot }, label = { Text("su", fontWeight = FontWeight.Bold) })
            }
            Button(
                onClick = {
                    running = true
                    scope.launch(Dispatchers.IO) {
                        val res = try {
                            val shell = if (useRoot) "su" else "sh"
                            val proc = ProcessBuilder(shell, "-c", cmd).directory(workDir).redirectErrorStream(true).start()
                            val txt = proc.inputStream.bufferedReader().readText()
                            proc.waitFor()
                            txt.ifBlank { "(تم — رمز الخروج: ${proc.exitValue()})" }
                        } catch (e: Exception) { "خطأ: ${e.message}" }
                        withContext(Dispatchers.Main) { output = res; running = false }
                    }
                },
                enabled = !running,
                colors = ButtonDefaults.buttonColors(containerColor = XploreColors.OrangeFrame)
            ) { Text(if (running) "جارٍ التنفيذ..." else "تنفيذ الأمر", color = XploreColors.BgRoot, fontWeight = FontWeight.Bold) }

            Box(Modifier.weight(1f).fillMaxWidth().background(XploreColors.BgHeader, MaterialTheme.shapes.small).verticalScroll(rememberScrollState()).padding(10.dp)) {
                Text(output, color = XploreColors.ApkGreen, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }
}

@Composable
fun FolderSyncOverlay(sourceDir: File, targetDir: File, onClose: () -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var twoWay by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<SyncReport?>(null) }

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar("مزامنة المجلدات (Folder Sync)", "${sourceDir.name} ⇄ ${targetDir.name}", onClose)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PropRow("المجلد المصدر (اللوح النشط)", sourceDir.absolutePath)
            PropRow("المجلد الهدف (اللوح المقابل)", targetDir.absolutePath)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = twoWay, onCheckedChange = { twoWay = it })
                Text("مزامنة ثنائية الاتجاه (Two-Way Sync)", color = XploreColors.TextPrimary, fontSize = 13.sp)
            }
            Button(
                onClick = {
                    running = true
                    scope.launch(Dispatchers.IO) {
                        val r = FileOps.syncFolders(sourceDir, targetDir, twoWay)
                        withContext(Dispatchers.Main) { report = r; running = false; onDone() }
                    }
                },
                enabled = !running,
                colors = ButtonDefaults.buttonColors(containerColor = XploreColors.OrangeFrame),
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (running) "جارٍ المزامنة..." else "بدء المزامنة الآن", color = XploreColors.BgRoot, fontWeight = FontWeight.Bold) }

            report?.let { r ->
                PropRow("النتيجة", "تم نسخ ${r.copiedCount} جديد • تحديث ${r.updatedCount} • تخطي ${r.skippedCount} • أخطاء: ${r.errors.size}")
            }
        }
    }
}

@Composable
fun FilePropertiesOverlay(file: File, onClose: () -> Unit) {
    var hashes by remember(file) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var computing by remember(file) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().background(XploreColors.BgRoot)) {
        OverlayTopBar("تفاصيل وبصمات الملف", file.name, onClose)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PropRow("المسار", file.absolutePath)
            PropRow("النوع", if (file.isDirectory) "مجلد" else "ملف (${file.extension.uppercase().ifBlank { "عام" }})")
            PropRow("الحجم", if (file.isDirectory) FileOps.formatSize(FileOps.folderSize(file)) else "${FileOps.formatSize(file.length())} (${file.length()} بايت)")
            PropRow("آخر تعديل", FileOps.formatDate(file.lastModified()))
            PropRow("الصلاحيات", "${if (file.canRead()) "r" else "-"}${if (file.canWrite()) "w" else "-"}${if (file.canExecute()) "x" else "-"}")
            if (file.isFile) {
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        computing = true
                        scope.launch(Dispatchers.IO) {
                            val res = FileOps.computeHashes(file)
                            withContext(Dispatchers.Main) { hashes = res; computing = false }
                        }
                    },
                    enabled = !computing,
                    colors = ButtonDefaults.buttonColors(containerColor = XploreColors.OrangeFrame)
                ) { Text(if (computing) "جارٍ الحساب..." else "حساب MD5 / SHA-1 / SHA-256 / CRC32", color = XploreColors.BgRoot, fontWeight = FontWeight.Bold) }
                for ((k, v) in hashes) PropRow(k, v, mono = true)
            }
        }
    }
}

@Composable
private fun PropRow(label: String, value: String, mono: Boolean = false) {
    Column(Modifier.fillMaxWidth().background(XploreColors.BgHeader, MaterialTheme.shapes.small).padding(10.dp)) {
        Text(label, color = XploreColors.OrangeFrame, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Text(value, color = XploreColors.TextPrimary, fontSize = 12.sp, fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default)
    }
}
