package com.transfer.flash.desktop.linux

import com.transfer.flash.ui.shims.FlashFileType
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.bin.EmbeddedDBusDaemon
import org.freedesktop.dbus.connections.AbstractConnection
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** The portal's side is a stand-in on a private message bus, so no window opens. The real windows: device check `DLG-01`. */
class PortalFileDialogsTest {
    private val folder = Files.createTempDirectory("flash-portal").toFile()
    private val address = "unix:path=$folder/bus"
    private var daemon: EmbeddedDBusDaemon? = null
    private var bus: DBusConnection? = null
    private val dialogs = PortalFileDialogs(::connect)

    private fun connect() = DBusConnectionBuilder.forAddress(address).withShared(false).build()

    @Before
    fun startBus() {
        assumeTrue("unix sockets", !System.getProperty("os.name").startsWith("Windows"))
        daemon = EmbeddedDBusDaemon("$address,listen=true").apply { startInBackgroundAndWait() }
    }

    @After
    fun stopBus() {
        runCatching { bus?.close() }
        runCatching { daemon?.close() }
        folder.deleteRecursively()
    }

    /** Answers a request at once with [answer] (code, addresses), or leaves it open when it is null. */
    private class Portal(private val bus: DBusConnection) : PortalApi.FileChooser {
        var answer: Pair<Int, List<String>>? = null
        val asked = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        var method = ""
        var title = ""
        var options: Map<String, Variant<*>> = emptyMap()

        override fun getObjectPath() = PortalApi.PATH
        override fun isRemote() = false
        override fun openFile(parentWindow: String, title: String, options: Map<String, Variant<*>>) = take("open", title, options)
        override fun saveFile(parentWindow: String, title: String, options: Map<String, Variant<*>>) = take("save", title, options)

        private fun take(method: String, title: String, options: Map<String, Variant<*>>): DBusPath {
            this.method = method
            this.title = title
            this.options = options
            val sender = AbstractConnection.getCallInfo().source.removePrefix(":").replace('.', '_')
            val path = "${PortalApi.PATH}/request/$sender/${options.getValue("handle_token").value}"
            bus.exportObject(path, object : PortalApi.Request {
                override fun getObjectPath() = path
                override fun isRemote() = false
                override fun close() { closed.complete(Unit) }
            })
            answer?.let { (code, uris) ->
                bus.sendMessage(PortalApi.Request.Response(path, UInt32(code.toLong()), mapOf("uris" to Variant(uris, "as"))))
            }
            asked.complete(Unit)
            return DBusPath(path)
        }
    }

    private fun portal(answer: Pair<Int, List<String>>?): Portal {
        val connection = bus ?: connect().also { bus = it; it.requestBusName(PortalApi.BUS_NAME) }
        runCatching { connection.unExportObject(PortalApi.PATH) }
        return Portal(connection).also { it.answer = answer; connection.exportObject(PortalApi.PATH, it) }
    }

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000) { block() } }

    @Test
    fun `a desktop without a portal fails so that another window can open`() = test {
        assertFails { dialogs.openFiles("t") }
    }

    @Test
    fun `the chosen files come back with their real names and network places are left out`() = test {
        val portal = portal(0 to listOf("file:///tmp/a%20b/%C3%A9t%C3%A9%20%23%25.JPG", "smb://host/x", "file:///tmp/two.png"))
        val files = dialogs.openFiles("Choose photos", FlashFileType("Photos", listOf("jpg", "3gp")), multiple = true)
        assertEquals(listOf(File("/tmp/a b/été #%.JPG"), File("/tmp/two.png")), files)
        assertEquals("open" to "Choose photos", portal.method to portal.title)
        assertEquals(true, portal.options["multiple"]?.value)
        assertEquals("a(sa(us))", portal.options["filters"]?.sig)
    }

    @Test
    fun `without a type every file is offered`() = test {
        val portal = portal(1 to emptyList())
        dialogs.openFiles("t")
        assertNull(portal.options["filters"])
        assertEquals(false, portal.options["multiple"]?.value)
    }

    @Test
    fun `cancelling and closing the window both choose nothing`() = test {
        for (code in 1..2) {
            portal(code to listOf("file:///tmp/ignored"))
            assertEquals(emptyList(), dialogs.openFiles("t"))
            assertNull(dialogs.saveFile("t", "n"))
            assertNull(dialogs.chooseFolder("t"))
        }
    }

    @Test
    fun `saving suggests the name`() = test {
        val portal = portal(0 to listOf("file:///tmp/my.flashtheme"))
        assertEquals(File("/tmp/my.flashtheme"), dialogs.saveFile("Export", "flash.flashtheme", FlashFileType("Flash theme", listOf("flashtheme"))))
        assertEquals("save", portal.method)
        assertEquals("flash.flashtheme", portal.options["current_name"]?.value)
    }

    @Test
    fun `choosing a folder starts in the given one`() = test {
        val portal = portal(0 to listOf("file:///tmp/new"))
        assertEquals(File("/tmp/new"), dialogs.chooseFolder("t", File("/tmp/old")))
        assertEquals(true, portal.options["directory"]?.value)
        assertEquals("ay", portal.options["current_folder"]?.sig)
    }

    @Test
    fun `asking again closes a window that is still open`() = test {
        val first = portal(null)
        val waiting = async(SupervisorJob()) { dialogs.openFiles("first") }
        first.asked.await()
        portal(0 to listOf("file:///tmp/second"))
        assertEquals(listOf(File("/tmp/second")), dialogs.openFiles("second"))
        first.closed.await()
        assertFailsWith<CancellationException> { waiting.await() }
    }

    @Test
    fun `leaving the screen closes the window`() = test {
        val portal = portal(null)
        val waiting = async(SupervisorJob()) { dialogs.openFiles("t") }
        portal.asked.await()
        waiting.cancel()
        portal.closed.await()
    }

    @Test
    fun `a portal that goes away while its window is open chooses nothing`() = test {
        val portal = portal(null)
        val waiting = async { dialogs.openFiles("t") }
        portal.asked.await()
        // The small bus of this test does not send this itself.
        bus!!.sendMessage(DBus.NameOwnerChanged("/org/freedesktop/DBus", PortalApi.BUS_NAME, ":1.0", ""))
        assertEquals(emptyList(), waiting.await())
    }

    @Test
    fun `patterns match capital letters too`() {
        assertEquals("*.[jJ][pP][gG]", PortalFileDialogs.anyCase("jpg"))
        assertEquals("*.3[gG][pP]", PortalFileDialogs.anyCase("3gp"))
    }
}
