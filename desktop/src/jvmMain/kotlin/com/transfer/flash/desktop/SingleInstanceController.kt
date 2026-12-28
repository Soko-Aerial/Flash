@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.desktop

import com.transfer.flash.core.common.logging.FlashLog
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import kotlin.concurrent.thread

/**
 * Ensures that only one instance of the Flash desktop application runs at a time.
 *
 * Mechanism:
 * 1. File Lock: Obtains an exclusive OS-level file lock on `~/.flash/app.lock`.
 *    If the primary process terminates or is terminated by the OS, the kernel
 *    automatically releases the file lock immediately.
 * 2. IPC on Local Loopback: The primary instance starts a local [ServerSocket] on an ephemeral
 *    port bound strictly to `127.0.0.1` and writes this port to `~/.flash/app.port`.
 * 3. Forwarding: When a second instance attempts to launch:
 *    - `tryLock()` fails because the primary instance holds the exclusive OS lock.
 *    - The secondary instance reads `~/.flash/app.port`, connects to `127.0.0.1:<port>`,
 *      sends the `ACTIVATE` command, and exits immediately.
 *    - The primary instance receives `ACTIVATE` and invokes [onActivate], bringing
 *      its existing window to the front, un-minimizing it if needed, and focusing it.
 */
public object SingleInstanceController {

    private const val TAG = "SINGLE_INSTANCE"
    private const val COMMAND_ACTIVATE = "ACTIVATE"
    private const val COMMAND_SEND = "SEND"
    private const val COMMAND_INVITE = "INVITE"
    private const val COMMAND_INVITE_ERROR = "INVITE_ERROR"
    internal const val OPEN_INVITE_ARGUMENT = "--open-invite"
    internal const val INVALID_INVITE_MESSAGE = "That invitation link is invalid or unsupported."
    private const val END_OF_TRANSMISSION = "END_SEND"
    private const val RESPONSE_OK = "OK"

    private var lockFileChannel: FileChannel? = null
    private var fileLock: FileLock? = null
    private var serverSocket: ServerSocket? = null
    private var lockFile: File? = null
    private var portFile: File? = null

    private val pendingInitialFiles = java.util.Collections.synchronizedList(mutableListOf<File>())
    private val inviteLock = Any()
    private val inviteQueue = ArrayDeque<String>()
    private val pendingInvite = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    internal val invites: kotlinx.coroutines.flow.StateFlow<String?> get() = pendingInvite
    private val pendingInviteError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    internal val inviteErrors: kotlinx.coroutines.flow.StateFlow<String?> get() = pendingInviteError

    internal fun enqueueInvite(invite: String) {
        synchronized(inviteLock) {
            if (pendingInvite.value != invite && invite !in inviteQueue) {
                inviteQueue.addLast(invite)
            }
            if (pendingInvite.value == null && inviteQueue.isNotEmpty()) {
                pendingInvite.value = inviteQueue.removeFirst()
            }
        }
    }

    internal fun consumeInvite(invite: String) {
        synchronized(inviteLock) {
            if (pendingInvite.value == invite) {
                pendingInvite.value = if (inviteQueue.isNotEmpty()) inviteQueue.removeFirst() else null
            } else {
                inviteQueue.remove(invite)
            }
        }
    }

    internal fun consumeInviteError(message: String) {
        pendingInviteError.compareAndSet(message, null)
    }

    internal fun hasExplicitInviteArg(args: Array<String>): Boolean =
        extractInviteCandidate(args).first

    /**
     * Extracts `(isExplicitInviteAttempt, rawCandidate)` from CLI arguments.
     * Supports `--open-invite <url>`, `--open-invite=<url>`, single-arg `<url>` (ignoring benign `-` flags),
     * and treats any `flash://` positional arg as an explicit invite attempt so invalid links report an error.
     */
    private fun extractInviteCandidate(args: Array<String>): Pair<Boolean, String?> {
        for (i in args.indices) {
            val arg = args[i].trim()
            if (arg == OPEN_INVITE_ARGUMENT) {
                val next = args.getOrNull(i + 1)?.trim()?.takeUnless { it.startsWith("-") }
                return true to next
            }
            if (arg.startsWith("$OPEN_INVITE_ARGUMENT=")) {
                val value = arg.substringAfter('=').trim()
                return true to value.takeIf { it.isNotEmpty() }
            }
        }
        val positional = args.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("-") }
        if (positional.size == 1) {
            val single = positional.single()
            val cleaned = single.removeSurrounding("\"").trim()
            val looksLikeFlashScheme = cleaned.startsWith("flash://", ignoreCase = true)
            return looksLikeFlashScheme to single
        }
        return false to null
    }

    private fun normalizeInviteLink(raw: String): String? {
        val clean = raw.trim().removeSurrounding("\"").trim()
        if (clean.isEmpty() || clean.length > MAX_LINE_CHARS) return null
        if (clean.any { char -> char.isWhitespace() || char.isISOControl() || char == '"' }) return null
        val normalized = when {
            clean.startsWith("flash://g/1/", ignoreCase = true) ->
                "flash://g/1/" + clean.substring("flash://g/1/".length)
            clean.startsWith("flash://g/2/", ignoreCase = true) ->
                "flash://g/2/" + clean.substring("flash://g/2/".length)
            clean.startsWith("flash://enroll/?", ignoreCase = true) ->
                "flash://enroll?" + clean.substring("flash://enroll/?".length)
            clean.startsWith("flash://enroll?", ignoreCase = true) ->
                "flash://enroll?" + clean.substring("flash://enroll?".length)
            clean.startsWith("https://", ignoreCase = true) -> {
                val httpsNormalized = "https://" + clean.substring("https://".length)
                val unwrapped = com.transfer.flash.core.common.protocol.InviteAppLink.unwrapWithOrigin(httpsNormalized)
                    ?: return null
                if (com.transfer.flash.core.common.protocol.InviteAppLink.isGroupInvite(unwrapped.invite)) {
                    val fragment = httpsNormalized.substringAfter('#')
                    "https://${unwrapped.originHost}${com.transfer.flash.core.common.protocol.InviteAppLink.GROUP_PATH}#$fragment"
                } else {
                    unwrapped.invite
                }
            }
            else -> return null
        }
        return normalized.takeIf {
            it.length <= MAX_LINE_CHARS &&
                it.none { char -> char.isWhitespace() || char.isISOControl() || char == '"' } &&
                (
                    com.transfer.flash.core.common.protocol.InviteAppLink.isGroupInvite(it) ||
                        com.transfer.flash.core.common.protocol.InviteAppLink.unwrap(it)?.let(
                            com.transfer.flash.core.common.protocol.InviteAppLink::isGroupInvite,
                        ) == true ||
                        it.startsWith("flash://enroll?")
                    )
        }
    }

    internal fun parseInviteArg(args: Array<String>): String? {
        val (_, raw) = extractInviteCandidate(args)
        return raw?.let(::normalizeInviteLink)
    }

    @Volatile
    public var onActivate: (() -> Unit)? = null

    @Volatile
    public var onShareFiles: ((List<File>) -> Unit)? = null

    /**
     * Consumes and clears any initial share files received before UI wiring.
     */
    public fun consumeInitialShareFiles(): List<File> {
        synchronized(pendingInitialFiles) {
            val list = pendingInitialFiles.toList()
            pendingInitialFiles.clear()
            return list
        }
    }

    /**
     * Parses valid, existing files or directories from command line arguments.
     */
    public fun parseFilesFromArgs(args: Array<String>): List<File> {
        val files = mutableListOf<File>()
        for (arg in args) {
            val clean = arg.trim().removeSurrounding("\"")
            if (clean.equals("--send", ignoreCase = true)) continue
            if (clean.startsWith("-")) continue
            val file = File(clean)
            if (file.exists()) {
                files.add(file)
            }
        }
        return files
    }

    /**
     * Tries to acquire the single-instance lock.
     *
     * @return `true` if this is the primary instance and execution should proceed.
     *         `false` if another instance is already running; in this case, an activation
     *         message has been sent to the existing instance and this process must exit.
     */
    @Throws(IOException::class)
    public fun acquireOrActivate(
        baseDir: File = DesktopPaths.stateDir(),
        args: Array<String> = emptyArray(),
    ): Boolean {
        baseDir.mkdirs()
        DesktopPaths.restrictToOwner(baseDir)
        lockFile = File(baseDir, "app.lock")
        portFile = File(baseDir, "app.port")

        val (explicitInviteAttempt, rawCandidate) = extractInviteCandidate(args)
        val invite = rawCandidate?.let(::normalizeInviteLink)
        val hasInvalidInvite = explicitInviteAttempt && invite == null
        val files = if (invite == null && !explicitInviteAttempt) parseFilesFromArgs(args) else emptyList()

        val acquired = tryAcquireLock()
        if (acquired) {
            // D1: a crash leaves the previous run's port and token behind. Drop them the moment this run owns the lock,
            // so a second launch waits for this run's file instead of knocking on a dead (or foreign) port.
            portFile?.let { runCatching { java.nio.file.Files.deleteIfExists(it.toPath()) } }
            if (files.isNotEmpty()) {
                pendingInitialFiles.addAll(files)
            }
            if (invite != null) {
                enqueueInvite(invite)
            } else if (hasInvalidInvite) {
                pendingInviteError.value = INVALID_INVITE_MESSAGE
            }
            startActivationServer()
            return true
        }

        // Another instance is already running; ping it to bring its window to front or transfer files
        notifyRunningInstance(files, invite, hasInvalidInvite)
        return false
    }

    private fun tryAcquireLock(): Boolean {
        val file = checkNotNull(lockFile)
        val channel = RandomAccessFile(file, "rw").channel
        try {
            val lock = channel.tryLock() ?: return false
            lockFileChannel = channel
            fileLock = lock
            return true
        } catch (_: OverlappingFileLockException) {
            return false
        } finally {
            if (lockFileChannel !== channel) channel.close()
        }
    }

    private fun startActivationServer() {
        try {
            val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
            serverSocket = server
            val port = server.localPort
            // SEC-D12-01: the port file also carries a random token; a request without it is dropped, so another local
            // process that merely finds the port cannot stage files or steal focus. The file is created owner-only
            // BEFORE the token is written, so it is never readable by another user even for an instant.
            val token = newToken()
            portFile?.let { file -> publishPortFile(file, port.toString() + "\n" + token) }

            thread(name = "FlashSingleInstanceListener", isDaemon = true) {
                while (!server.isClosed) {
                    try {
                        val client = server.accept()
                        client.soTimeout = 3000
                        val reader = client.getInputStream().bufferedReader()
                        val presented = readBoundedLine(reader)
                        if (presented == null || !tokenMatches(presented.trim(), token)) {
                            FlashLog.w(TAG, "Ignoring an activation request without the instance token.")
                            client.close()
                            continue
                        }
                        val line = readBoundedLine(reader)
                        if (line != null) {
                            val trimmed = line.trim()
                            if (trimmed.startsWith(COMMAND_SEND)) {
                                val paths = mutableListOf<String>()
                                val rest = trimmed.substring(COMMAND_SEND.length).trim()
                                if (rest.isNotEmpty()) paths.add(rest)
                                while (paths.size < MAX_SHARED_PATHS) {
                                    val nextLine = readBoundedLine(reader) ?: break
                                    val t = nextLine.trim()
                                    if (t == END_OF_TRANSMISSION || t.isEmpty()) break
                                    paths.add(t)
                                }
                                val validFiles = paths.map { File(it.removeSurrounding("\"")) }.filter { it.exists() }
                                FlashLog.i(TAG, "Received share files request from duplicate instance: ${validFiles.size} items.")
                                val callback = onShareFiles
                                if (callback != null && validFiles.isNotEmpty()) {
                                    javax.swing.SwingUtilities.invokeLater {
                                        onActivate?.invoke()
                                        callback(validFiles)
                                    }
                                } else {
                                    if (validFiles.isNotEmpty()) pendingInitialFiles.addAll(validFiles)
                                    javax.swing.SwingUtilities.invokeLater { onActivate?.invoke() }
                                }
                                client.getOutputStream().bufferedWriter().apply {
                                    write(RESPONSE_OK + "\n")
                                    flush()
                                }
                            } else if (trimmed == COMMAND_INVITE) {
                                val invite = readBoundedLine(reader)?.let { parseInviteArg(arrayOf(it)) }
                                if (invite != null) {
                                    enqueueInvite(invite)
                                } else {
                                    pendingInviteError.value = INVALID_INVITE_MESSAGE
                                }
                                javax.swing.SwingUtilities.invokeLater {
                                    onActivate?.invoke()
                                }
                                client.getOutputStream().bufferedWriter().apply {
                                    write(RESPONSE_OK + "\n")
                                    flush()
                                }
                            } else if (trimmed == COMMAND_INVITE_ERROR) {
                                pendingInviteError.value = INVALID_INVITE_MESSAGE
                                javax.swing.SwingUtilities.invokeLater {
                                    onActivate?.invoke()
                                }
                                client.getOutputStream().bufferedWriter().apply {
                                    write(RESPONSE_OK + "\n")
                                    flush()
                                }
                            } else if (trimmed.startsWith(COMMAND_ACTIVATE)) {
                                FlashLog.i(TAG, "Received activation ping from duplicate instance; focusing window.")
                                javax.swing.SwingUtilities.invokeLater {
                                    onActivate?.invoke()
                                }
                                client.getOutputStream().bufferedWriter().apply {
                                    write(RESPONSE_OK + "\n")
                                    flush()
                                }
                            }
                        }
                        client.close()
                    } catch (_: Throwable) {
                        // Socket closed or timeout
                    }
                }
            }
        } catch (t: Throwable) {
            FlashLog.w(TAG, "Could not bind single instance activation server: ${t.message}")
        }
    }

    /**
     * D1: writes the port file whole or not at all. The text goes to an owner-only temp file next to [file] (created
     * owner-only BEFORE the token is written, SEC-D12-01) and is moved over it, so a reader never sees a truncated
     * token or a mix of two runs.
     */
    internal fun publishPortFile(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + "." + newToken().take(12) + ".tmp")
        try {
            tmp.createNewFile()
            restrictToOwner(tmp)
            tmp.writeText(text)
            try {
                java.nio.file.Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            runCatching { java.nio.file.Files.deleteIfExists(tmp.toPath()) }
        }
    }

    /**
     * Hands this launch's request to the primary. D1: if the port file was a previous run's (dead port, or a token the
     * primary refuses), the primary has not published its own yet: wait for the file to change and try that one.
     */
    private fun notifyRunningInstance(
        files: List<File> = emptyList(),
        invite: String? = null,
        hasInvalidInvite: Boolean = false,
    ) {
        val deadline = System.currentTimeMillis() + PORT_FILE_WAIT_MS
        var tried: List<String>? = null
        while (true) {
            val lines = awaitPortFileLines(deadline, differentFrom = tried)
            if (tried != null && lines == tried) {
                FlashLog.w(TAG, "The running instance did not take the request, and app.port did not change.")
                return
            }
            if (sendToRunningInstance(lines, files, invite, hasInvalidInvite)) return
            tried = lines
            if (System.currentTimeMillis() >= deadline) {
                FlashLog.w(TAG, "The running instance did not take the request before the wait ended.")
                return
            }
        }
    }

    /** One attempt; true when the primary answered [RESPONSE_OK]. */
    private fun sendToRunningInstance(
        lines: List<String>,
        files: List<File>,
        invite: String?,
        hasInvalidInvite: Boolean,
    ): Boolean {
        try {
            val port = lines.getOrNull(0)?.trim()?.toIntOrNull()
            val token = lines.getOrNull(1)?.trim().orEmpty()
            if (port != null && port in 1..65535 && token.isNotEmpty()) {
                FlashLog.i(TAG, "Connecting to primary instance on 127.0.0.1:$port to request activation or send files...")
                Socket(InetAddress.getByName("127.0.0.1"), port).use { socket ->
                    socket.soTimeout = 4000
                    socket.getOutputStream().bufferedWriter().apply {
                        write(token + "\n")
                        if (invite != null) {
                            write(COMMAND_INVITE + "\n")
                            write(invite + "\n")
                        } else if (hasInvalidInvite) {
                            write(COMMAND_INVITE_ERROR + "\n")
                        } else if (files.isNotEmpty()) {
                            write(COMMAND_SEND + "\n")
                            for (f in files) {
                                write(f.absolutePath + "\n")
                            }
                            write(END_OF_TRANSMISSION + "\n")
                        } else {
                            write(COMMAND_ACTIVATE + "\n")
                        }
                        flush()
                    }
                    val resp = socket.getInputStream().bufferedReader().readLine()
                    FlashLog.i(TAG, "Primary instance response: $resp")
                    return resp?.trim() == RESPONSE_OK
                }
            } else {
                FlashLog.w(TAG, "Existing instance running but app.port is missing or invalid.")
            }
        } catch (t: Throwable) {
            FlashLog.w(TAG, "Failed to send activation/send ping to running instance: ${t.message}")
        }
        return false
    }

    private fun newToken(): String {
        val bytes = ByteArray(32)
        java.security.SecureRandom().nextBytes(bytes)
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /**
     * The port file, waiting out the primary instance's startup (it writes the file right after it takes the lock).
     * Without this wait, a second launch in that window found no file, logged "app.port is missing or invalid" and
     * exited without activating anything: the user's click did nothing at all.
     */
    private fun awaitPortFileLines(deadline: Long, differentFrom: List<String>? = null): List<String> {
        while (true) {
            val lines = runCatching { portFile?.takeIf { it.exists() }?.readText()?.lines() }.getOrNull().orEmpty()
            if (lines.size >= 2 && lines[1].isNotBlank() && lines != differentFrom) return lines
            if (System.currentTimeMillis() >= deadline) return lines
            try {
                Thread.sleep(PORT_POLL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return lines
            }
        }
    }

    internal fun tokenMatches(presented: String, expected: String): Boolean =
        java.security.MessageDigest.isEqual(presented.toByteArray(Charsets.UTF_8), expected.toByteArray(Charsets.UTF_8))

    /** One line of at most [MAX_LINE_CHARS] characters; a longer line is treated as the end of the input. */
    private fun readBoundedLine(reader: java.io.Reader): String? {
        val sb = StringBuilder()
        while (sb.length <= MAX_LINE_CHARS) {
            val c = reader.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString()
            if (c != '\r'.code) sb.append(c.toChar())
        }
        return null
    }

    /** Best effort: `0600` where POSIX permissions exist, owner-only flags elsewhere (SEC-D12-01, D12-03). */
    internal fun restrictToOwner(file: File) {
        try {
            java.nio.file.Files.setPosixFilePermissions(
                file.toPath(),
                java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"),
            )
        } catch (_: Throwable) {
            file.setReadable(false, false)
            file.setWritable(false, false)
            file.setReadable(true, true)
            file.setWritable(true, true)
        }
    }

    private const val MAX_LINE_CHARS = 4096
    private const val MAX_SHARED_PATHS = 256

    /** How long a duplicate launch waits for the primary instance to publish `app.port` (SEC-D12-01 ordering). */
    private const val PORT_FILE_WAIT_MS = 3_000L
    private const val PORT_POLL_MS = 50L

    /**
     * Releases locks and sockets on app termination.
     */
    public fun release() {
        synchronized(inviteLock) {
            inviteQueue.clear()
            pendingInvite.value = null
        }
        pendingInviteError.value = null
        try {
            serverSocket?.close()
        } catch (_: Throwable) {}
        serverSocket = null

        // Remove the activation endpoint while we still own the lock. Keep the lock
        // file itself: unlinking it can give two Unix processes different inodes to lock.
        if (fileLock?.isValid == true) runCatching { portFile?.delete() }
        try {
            fileLock?.release()
        } catch (_: Throwable) {}
        fileLock = null

        try {
            lockFileChannel?.close()
        } catch (_: Throwable) {}
        lockFileChannel = null

        portFile = null
        lockFile = null
    }
}
