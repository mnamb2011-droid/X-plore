package com.xplore.multitab

import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.PrintWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object WifiServer {
    private var httpSocket: ServerSocket? = null
    private var ftpSocket: ServerSocket? = null
    private val httpRunning = AtomicBoolean(false)
    private val ftpRunning = AtomicBoolean(false)
    private val pool = Executors.newCachedThreadPool()

    @Volatile var currentRoot: File = File("/storage/emulated/0")
    @Volatile var httpPort: Int = 8080
    @Volatile var ftpPort: Int = 2121

    fun isHttpRunning(): Boolean = httpRunning.get()
    fun isFtpRunning(): Boolean = ftpRunning.get()

    fun getLocalIpAddress(): String {
        return try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    if (a is Inet4Address && !a.isLoopbackAddress) {
                        return a.hostAddress ?: "127.0.0.1"
                    }
                }
            }
            "127.0.0.1"
        } catch (_: Exception) {
            "127.0.0.1"
        }
    }

    fun startHttp(rootDir: File, listenPort: Int = 8080): Boolean {
        stopHttp()
        return try {
            currentRoot = rootDir
            httpPort = listenPort
            val ss = ServerSocket(listenPort)
            httpSocket = ss
            httpRunning.set(true)
            pool.execute {
                while (httpRunning.get()) {
                    try {
                        val client = ss.accept()
                        pool.execute { handleHttpClient(client) }
                    } catch (_: Exception) {
                        break
                    }
                }
            }
            true
        } catch (_: Exception) {
            httpRunning.set(false)
            false
        }
    }

    fun stopHttp() {
        httpRunning.set(false)
        try { httpSocket?.close() } catch (_: Exception) {}
        httpSocket = null
    }

    fun startFtp(rootDir: File, listenPort: Int = 2121): Boolean {
        stopFtp()
        return try {
            currentRoot = rootDir
            ftpPort = listenPort
            val ss = ServerSocket(listenPort)
            ftpSocket = ss
            ftpRunning.set(true)
            pool.execute {
                while (ftpRunning.get()) {
                    try {
                        val client = ss.accept()
                        pool.execute { handleFtpClient(client, rootDir) }
                    } catch (_: Exception) {
                        break
                    }
                }
            }
            true
        } catch (_: Exception) {
            ftpRunning.set(false)
            false
        }
    }

    fun stopFtp() {
        ftpRunning.set(false)
        try { ftpSocket?.close() } catch (_: Exception) {}
        ftpSocket = null
    }

    private fun handleHttpClient(socket: Socket) {
        socket.use { s ->
            try {
                val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                val reqLine = reader.readLine() ?: return
                val parts = reqLine.split(" ")
                val rawPath = if (parts.size >= 2) parts[1] else "/"
                val relPath = URLDecoder.decode(rawPath.substringBefore("?"), "UTF-8").trimStart('/')
                val target = if (relPath.isEmpty()) currentRoot else File(currentRoot, relPath)
                val out = s.getOutputStream()

                if (!target.canonicalPath.startsWith(currentRoot.canonicalPath) || !target.exists()) {
                    writeText(out, 404, "text/plain", "404 Not Found")
                    return
                }
                if (target.isDirectory) {
                    writeText(out, 200, "text/html; charset=utf-8", renderDirectoryHtml(target, relPath))
                } else {
                    val header = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Disposition: attachment; filename=\"${target.name}\"\r\nContent-Length: ${target.length()}\r\nConnection: close\r\n\r\n"
                    out.write(header.toByteArray(Charsets.UTF_8))
                    FileInputStream(target).use { it.copyTo(out, 64 * 1024) }
                    out.flush()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun handleFtpClient(control: Socket, rootDir: File) {
        control.use { sock ->
            var cwd = rootDir
            var dataServer: ServerSocket? = null
            try {
                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                val writer = PrintWriter(sock.getOutputStream(), true)
                writer.println("220 X-plore Multi-Tab FTP Server Ready")
                while (true) {
                    val line = reader.readLine() ?: break
                    val cmd = line.substringBefore(' ').uppercase()
                    val arg = if (line.contains(' ')) line.substringAfter(' ').trim() else ""
                    when (cmd) {
                        "USER" -> writer.println("331 User OK, need password")
                        "PASS" -> writer.println("230 Logged in")
                        "SYST" -> writer.println("215 UNIX Type: L8")
                        "FEAT" -> {
                            writer.println("211-Features:")
                            writer.println(" UTF8")
                            writer.println("211 End")
                        }
                        "OPTS" -> writer.println("200 OK")
                        "TYPE" -> writer.println("200 Type set")
                        "PWD" -> {
                            val rel = cwd.canonicalPath.removePrefix(rootDir.canonicalPath).ifEmpty { "/" }
                            writer.println("257 \"$rel\" is current directory")
                        }
                        "CWD" -> {
                            val next = if (arg.startsWith("/")) File(rootDir, arg.trimStart('/')) else File(cwd, arg)
                            if (next.exists() && next.isDirectory && next.canonicalPath.startsWith(rootDir.canonicalPath)) {
                                cwd = next.canonicalFile
                                writer.println("250 Directory changed")
                            } else {
                                writer.println("550 Directory not found")
                            }
                        }
                        "CDUP" -> {
                            val p = cwd.parentFile
                            if (p != null && p.canonicalPath.startsWith(rootDir.canonicalPath)) cwd = p
                            writer.println("250 OK")
                        }
                        "PASV" -> {
                            dataServer?.close()
                            dataServer = ServerSocket(0)
                            val p = dataServer.localPort
                            val ipParts = getLocalIpAddress().replace('.', ',')
                            writer.println("227 Entering Passive Mode ($ipParts,${p / 256},${p % 256}).")
                        }
                        "LIST" -> {
                            val ds = dataServer
                            if (ds == null) {
                                writer.println("425 Use PASV first")
                            } else {
                                writer.println("150 Opening data connection")
                                ds.accept().use { dataSock ->
                                    val dw = PrintWriter(dataSock.getOutputStream(), true)
                                    cwd.listFiles()?.forEach { f ->
                                        val perms = if (f.isDirectory) "drwxr-xr-x" else "-rw-r--r--"
                                        dw.println("$perms 1 user group ${f.length()} Jan 01 00:00 ${f.name}")
                                    }
                                    dw.flush()
                                }
                                writer.println("226 Transfer complete")
                            }
                        }
                        "RETR" -> {
                            val ds = dataServer
                            val f = File(cwd, arg)
                            if (ds == null || !f.isFile) {
                                writer.println("550 File unavailable")
                            } else {
                                writer.println("150 Opening binary data connection")
                                ds.accept().use { dataSock ->
                                    FileInputStream(f).use { it.copyTo(dataSock.getOutputStream(), 64 * 1024) }
                                }
                                writer.println("226 Transfer complete")
                            }
                        }
                        "QUIT" -> {
                            writer.println("221 Goodbye")
                            break
                        }
                        else -> writer.println("502 Command not implemented")
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { dataServer?.close() } catch (_: Exception) {}
            }
        }
    }

    private fun writeText(out: OutputStream, code: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $code OK\r\nContent-Type: $contentType\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(header.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    private fun renderDirectoryHtml(dir: File, relPath: String): String {
        val items = dir.listFiles()?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() })).orEmpty()
        val rows = buildString {
            if (relPath.isNotEmpty()) {
                val parentRel = relPath.substringBeforeLast('/', "")
                append("<tr><td><a href=\"/$parentRel\">.. (للأعلى)</a></td><td>مجلد</td></tr>")
            }
            for (f in items) {
                val href = (if (relPath.isEmpty()) "" else "$relPath/") + URLEncoder.encode(f.name, "UTF-8").replace("+", "%20")
                val icon = if (f.isDirectory) "📁" else "📄"
                val sz = if (f.isDirectory) "مجلد" else FileOps.formatSize(f.length())
                append("<tr><td><a href=\"/$href\">$icon ${f.name}</a></td><td>$sz</td></tr>")
            }
        }
        return """
            <!DOCTYPE html><html dir="rtl" lang="ar"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>X-plore Multi-Tab Wi-Fi Server</title>
            <style>
            body{background:#101318;color:#f0f3f8;font-family:sans-serif;margin:0;padding:18px}
            h2{color:#d8af60;margin-top:0}
            table{width:100%;border-collapse:collapse;background:#151920;border-radius:10px;overflow:hidden}
            td,th{padding:11px 14px;border-bottom:1px solid #28313e;text-align:right}
            a{color:#4cc9f0;text-decoration:none;font-weight:600}
            </style></head><body>
            <h2>X-plore Multi-Tab — خادم الواي فاي</h2>
            <p style="color:#9aa5b5">المسار: /${relPath}</p>
            <table><tr><th>الاسم</th><th>الحجم</th></tr>$rows</table>
            </body></html>
        """.trimIndent()
    }
}
