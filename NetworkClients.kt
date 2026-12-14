package com.xplore.multitab

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.EnumSet

object NetworkClients {
    // --- SMB2 / SMB3 ---
    fun listSmb(host: String, shareName: String, user: String, pass: String, path: String): List<RemoteEntry> {
        SMBClient().use { client ->
            client.connect(host).use { conn ->
                val auth = if (user.isBlank()) AuthenticationContext.guest() else AuthenticationContext(user, pass.toCharArray(), "")
                conn.authenticate(auth).use { session ->
                    (session.connectShare(shareName) as DiskShare).use { share ->
                        val clean = path.trim('/').replace('/', '\\')
                        return share.list(clean)
                            .filter { it.fileName != "." && it.fileName != ".." }
                            .map { info ->
                                val isDir = (info.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                                val nextPath = if (clean.isEmpty()) info.fileName else "$clean\\${info.fileName}"
                                RemoteEntry(
                                    name = info.fileName,
                                    fullPath = nextPath.replace('\\', '/'),
                                    isDir = isDir,
                                    size = info.endOfFile
                                )
                            }
                            .sortedWith(compareBy<RemoteEntry>({ !it.isDir }, { it.name.lowercase() }))
                    }
                }
            }
        }
    }

    fun downloadSmb(host: String, shareName: String, user: String, pass: String, remotePath: String, destDir: File): File {
        val fileName = remotePath.replace('\\', '/').substringAfterLast('/')
        val outFile = File(destDir, fileName)
        SMBClient().use { client ->
            client.connect(host).use { conn ->
                val auth = if (user.isBlank()) AuthenticationContext.guest() else AuthenticationContext(user, pass.toCharArray(), "")
                conn.authenticate(auth).use { session ->
                    (session.connectShare(shareName) as DiskShare).use { share ->
                        share.openFile(
                            remotePath.replace('/', '\\'),
                            EnumSet.of(AccessMask.GENERIC_READ),
                            null,
                            SMB2ShareAccess.ALL,
                            SMB2CreateDisposition.FILE_OPEN,
                            null
                        ).use { smbFile ->
                            smbFile.inputStream.use { inp ->
                                FileOutputStream(outFile).use { out -> inp.copyTo(out, 64 * 1024) }
                            }
                        }
                    }
                }
            }
        }
        return outFile
    }

    fun uploadSmb(host: String, shareName: String, user: String, pass: String, remoteDir: String, localFile: File) {
        SMBClient().use { client ->
            client.connect(host).use { conn ->
                val auth = if (user.isBlank()) AuthenticationContext.guest() else AuthenticationContext(user, pass.toCharArray(), "")
                conn.authenticate(auth).use { session ->
                    (session.connectShare(shareName) as DiskShare).use { share ->
                        val target = (if (remoteDir.isBlank()) localFile.name else "${remoteDir.trim('/')}/${localFile.name}").replace('/', '\\')
                        share.openFile(
                            target,
                            EnumSet.of(AccessMask.GENERIC_WRITE),
                            null,
                            SMB2ShareAccess.ALL,
                            SMB2CreateDisposition.FILE_OVERWRITE_IF,
                            null
                        ).use { smbFile ->
                            FileInputStream(localFile).use { inp ->
                                smbFile.outputStream.use { out -> inp.copyTo(out, 64 * 1024) }
                            }
                        }
                    }
                }
            }
        }
    }

    // --- FTP ---
    fun listFtp(host: String, port: Int, user: String, pass: String, path: String): List<RemoteEntry> {
        val ftp = FTPClient()
        try {
            ftp.connectTimeout = 8000
            ftp.connect(host, port)
            ftp.login(user.ifBlank { "anonymous" }, pass)
            ftp.enterLocalPassiveMode()
            ftp.setFileType(FTP.BINARY_FILE_TYPE)
            val dir = path.ifBlank { "/" }
            return ftp.listFiles(dir)
                .filter { it.name != "." && it.name != ".." }
                .map { f ->
                    val next = if (dir == "/") "/${f.name}" else "${dir.trimEnd('/')}/${f.name}"
                    RemoteEntry(f.name, next, f.isDirectory, f.size)
                }
                .sortedWith(compareBy<RemoteEntry>({ !it.isDir }, { it.name.lowercase() }))
        } finally {
            try { if (ftp.isConnected) ftp.disconnect() } catch (_: Exception) {}
        }
    }

    fun downloadFtp(host: String, port: Int, user: String, pass: String, remotePath: String, destDir: File): File {
        val outFile = File(destDir, remotePath.substringAfterLast('/'))
        val ftp = FTPClient()
        try {
            ftp.connect(host, port)
            ftp.login(user.ifBlank { "anonymous" }, pass)
            ftp.enterLocalPassiveMode()
            ftp.setFileType(FTP.BINARY_FILE_TYPE)
            FileOutputStream(outFile).use { ftp.retrieveFile(remotePath, it) }
        } finally {
            try { if (ftp.isConnected) ftp.disconnect() } catch (_: Exception) {}
        }
        return outFile
    }

    // --- SFTP & SSH Shell ---
    fun listSftp(host: String, port: Int, user: String, pass: String, path: String): List<RemoteEntry> {
        val session = JSch().getSession(user, host, port)
        session.setPassword(pass)
        session.setConfig("StrictHostKeyChecking", "no")
        session.connect(10000)
        try {
            val ch = session.openChannel("sftp") as ChannelSftp
            ch.connect(10000)
            val dir = path.ifBlank { "/" }
            val out = mutableListOf<RemoteEntry>()
            val raw = ch.ls(dir)
            for (item in raw) {
                val entry = item as ChannelSftp.LsEntry
                if (entry.filename == "." || entry.filename == "..") continue
                val next = if (dir == "/") "/${entry.filename}" else "${dir.trimEnd('/')}/${entry.filename}"
                out.add(RemoteEntry(entry.filename, next, entry.attrs.isDir, entry.attrs.size))
            }
            ch.disconnect()
            return out.sortedWith(compareBy<RemoteEntry>({ !it.isDir }, { it.name.lowercase() }))
        } finally {
            session.disconnect()
        }
    }

    fun downloadSftp(host: String, port: Int, user: String, pass: String, remotePath: String, destDir: File): File {
        val outFile = File(destDir, remotePath.substringAfterLast('/'))
        val session = JSch().getSession(user, host, port)
        session.setPassword(pass)
        session.setConfig("StrictHostKeyChecking", "no")
        session.connect(10000)
        try {
            val ch = session.openChannel("sftp") as ChannelSftp
            ch.connect(10000)
            ch.get(remotePath, outFile.absolutePath)
            ch.disconnect()
        } finally {
            session.disconnect()
        }
        return outFile
    }

    fun runSshCommand(host: String, port: Int, user: String, pass: String, command: String): String {
        val session = JSch().getSession(user, host, port)
        session.setPassword(pass)
        session.setConfig("StrictHostKeyChecking", "no")
        session.connect(10000)
        try {
            val ch = session.openChannel("exec") as ChannelExec
            ch.setCommand(command)
            val out = ch.inputStream
            val err = ch.errStream
            ch.connect(10000)
            val stdout = out.bufferedReader().readText()
            val stderr = err.bufferedReader().readText()
            ch.disconnect()
            return buildString {
                if (stdout.isNotBlank()) append(stdout)
                if (stderr.isNotBlank()) {
                    if (isNotEmpty()) append("\n--- STDERR ---\n")
                    append(stderr)
                }
            }.ifBlank { "(تم التنفيذ بدون مخرجات)" }
        } finally {
            session.disconnect()
        }
    }
}
