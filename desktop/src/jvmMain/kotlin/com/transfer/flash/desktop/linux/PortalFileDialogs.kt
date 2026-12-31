@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.desktop.linux

import com.sun.jna.Native
import com.transfer.flash.ui.shims.FlashFileDialogs
import com.transfer.flash.ui.shims.FlashFileType
import java.awt.Window
import java.io.File
import java.net.URI
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusMemberName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.matchrules.DBusMatchRuleBuilder
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

/**
 * The slice of the XDG Desktop Portal that opens file windows.
 * Specification: https://flatpak.github.io/xdg-desktop-portal/docs/doc-org.freedesktop.portal.FileChooser.html
 */
internal object PortalApi {
    const val BUS_NAME = "org.freedesktop.portal.Desktop"
    const val PATH = "/org/freedesktop/portal/desktop"

    /** `(us)`: 0 for a file name pattern, then the pattern. */
    @JvmSuppressWildcards
    class Rule(
        @field:Position(0) val kind: UInt32,
        @field:Position(1) val pattern: String,
    ) : Struct()

    /** `(sa(us))`: the name in the type list, then its rules. */
    @JvmSuppressWildcards
    class Filter(
        @field:Position(0) val name: String,
        @field:Position(1) val rules: List<Rule>,
    ) : Struct()

    @DBusInterfaceName("org.freedesktop.portal.FileChooser")
    @JvmSuppressWildcards
    interface FileChooser : DBusInterface {
        @DBusMemberName("OpenFile")
        fun openFile(parentWindow: String, title: String, options: Map<String, Variant<*>>): DBusPath

        @DBusMemberName("SaveFile")
        fun saveFile(parentWindow: String, title: String, options: Map<String, Variant<*>>): DBusPath
    }

    @DBusInterfaceName("org.freedesktop.portal.Request")
    @JvmSuppressWildcards
    interface Request : DBusInterface {
        @DBusMemberName("Close")
        fun close()

        /** Signal `Response(u response, a{sv} results)`: 0 is done, 1 is cancelled, 2 is closed some other way. */
        class Response(
            path: String,
            val response: UInt32,
            val results: Map<String, Variant<*>>,
        ) : DBusSignal(path, response, results)
    }
}

/**
 * The desktop's own file window (KDE, GNOME and others), asked for through the XDG Desktop Portal (ADR-411).
 *
 * Throws when the desktop has no portal, so the caller can use another window. Once the portal has taken the request
 * nothing throws any more: a second window on top of the first would be worse than none.
 */
internal class PortalFileDialogs(
    private val connect: () -> DBusConnection = { DBusConnectionBuilder.forSessionBus().withShared(false).build() },
) : FlashFileDialogs {
    private val current = AtomicReference<Job?>(null)

    override suspend fun openFiles(title: String, type: FlashFileType?, multiple: Boolean, owner: Window?): List<File> =
        ask(owner, options(type) + ("multiple" to Variant(multiple))) { parent, options ->
            openFile(parent, title, options)
        }

    override suspend fun saveFile(title: String, suggestedName: String, type: FlashFileType?, owner: Window?): File? =
        ask(owner, options(type) + ("current_name" to Variant(suggestedName))) { parent, options ->
            saveFile(parent, title, options)
        }.firstOrNull()

    override suspend fun chooseFolder(title: String, startIn: File?, owner: Window?): File? {
        val options = HashMap<String, Variant<*>>()
        options["directory"] = Variant(true)
        // The portal wants the path as bytes with a zero at the end.
        if (startIn != null) options["current_folder"] = Variant(startIn.absolutePath.toByteArray() + 0, "ay")
        return ask(owner, options) { parent, all -> openFile(parent, title, all) }.firstOrNull()
    }

    private fun options(type: FlashFileType?): Map<String, Variant<*>> {
        if (type == null) return emptyMap()
        val wanted = PortalApi.Filter(type.label, type.extensions.map { PortalApi.Rule(UInt32(0), anyCase(it)) })
        val all = PortalApi.Filter("All files", listOf(PortalApi.Rule(UInt32(0), "*")))
        return mapOf("filters" to Variant(listOf(wanted, all), "a(sa(us))"))
    }

    /**
     * Opens one window and waits for its answer. The window does not block Flash, so it can end up behind it; asking
     * again closes the old one and opens a new one in front.
     */
    private suspend fun ask(
        owner: Window?,
        options: Map<String, Variant<*>>,
        open: PortalApi.FileChooser.(parent: String, options: Map<String, Variant<*>>) -> DBusPath,
    ): List<File> {
        val parent = parentWindow(owner)
        return coroutineScope {
            val me = coroutineContext.job
            current.getAndSet(me)?.cancel()
            try {
                withContext(Dispatchers.IO) { request(parent, options, open) }
            } finally {
                current.compareAndSet(me, null)
            }
        }
    }

    private suspend fun request(
        parent: String,
        options: Map<String, Variant<*>>,
        open: PortalApi.FileChooser.(parent: String, options: Map<String, Variant<*>>) -> DBusPath,
    ): List<File> {
        val bus = connect()
        try {
            val answer = CompletableDeferred<List<File>>()
            val token = "flash_" + UUID.randomUUID().toString().replace("-", "")
            val expected = "${PortalApi.PATH}/request/${bus.uniqueName.removePrefix(":").replace('.', '_')}/$token"
            // Listen BEFORE asking, or a fast answer is missed.
            bus.onResponse(expected, answer)
            // A portal that crashes never answers.
            bus.addSigHandler(
                DBus.NameOwnerChanged::class.java,
                DBusSigHandler<DBus.NameOwnerChanged> { change ->
                    if (change.name == PortalApi.BUS_NAME && change.newOwner.isEmpty()) answer.complete(emptyList())
                },
            )
            val portal =
                bus.getRemoteObject(PortalApi.BUS_NAME, PortalApi.PATH, PortalApi.FileChooser::class.java)
            val handle = portal.open(parent, options + ("handle_token" to Variant(token))).path
            // Portals before 0.9 chose the path themselves.
            if (handle != expected) bus.onResponse(handle, answer)
            try {
                return answer.await()
            } finally {
                if (!answer.isCompleted) {
                    runCatching {
                        bus.getRemoteObject(PortalApi.BUS_NAME, handle, PortalApi.Request::class.java).close()
                    }
                }
            }
        } finally {
            runCatching { bus.close() }
        }
    }

    private fun DBusConnection.onResponse(path: String, answer: CompletableDeferred<List<File>>) {
        val rule = DBusMatchRuleBuilder.create()
            .withType(PortalApi.Request.Response::class.java)
            .withPath(path)
            .build()
        addSigHandler(
            rule,
            DBusSigHandler<PortalApi.Request.Response> { signal ->
                answer.complete(if (signal.response.toInt() == 0) files(signal.results["uris"]?.value) else emptyList())
            },
        )
    }

    companion object {
        /** `jpg` as `*.[jJ][pP][gG]`: portal patterns are case-sensitive, and many cameras write `.JPG`. */
        fun anyCase(extension: String): String =
            extension.map { c -> if (c.isLetter()) "[${c.lowercaseChar()}${c.uppercaseChar()}]" else "$c" }
                .joinToString("", prefix = "*.")

        /** The local files among the portal's addresses. Anything else (a network place) is not a file Flash can read. */
        fun files(uris: Any?): List<File> {
            val list = when (uris) {
                is List<*> -> uris
                is Array<*> -> uris.asList()
                else -> emptyList()
            }
            return list.mapNotNull { uri -> runCatching { File(URI(uri as String)) }.getOrNull() }
        }

        /** Keeps the window in front of [owner]. Empty (no owner) when Java cannot tell the X11 window's number. */
        private fun parentWindow(owner: Window?): String =
            runCatching { "x11:" + Native.getWindowID(checkNotNull(owner)).toString(16) }.getOrDefault("")
    }
}
