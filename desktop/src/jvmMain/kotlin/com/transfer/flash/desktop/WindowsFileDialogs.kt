package com.transfer.flash.desktop

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.COMUtils
import com.sun.jna.platform.win32.COM.Unknown
import com.sun.jna.platform.win32.Guid.CLSID
import com.sun.jna.platform.win32.Guid.IID
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.WTypes
import com.sun.jna.platform.win32.WinNT.HRESULT
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.transfer.flash.ui.shims.FlashFileDialogs
import com.transfer.flash.ui.shims.FlashFileType
import java.awt.Window
import java.io.File
import java.lang.ref.Reference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The Windows file window (`IFileOpenDialog` / `IFileSaveDialog`, Windows Vista and later), called through JNA (ADR-411).
 *
 * `java.awt.FileDialog` is not a substitute: it opens the older Windows window and ignores the file type filter.
 *
 * Throws when Windows cannot open the window, so the caller can use another one.
 *
 * @param beforeShow for tests: sees each window after it is set up and before it is shown.
 */
internal class WindowsFileDialogs(
    private val beforeShow: (WindowsFileDialog) -> Unit = {},
) : FlashFileDialogs {
    private val isOpen = AtomicBoolean(false)

    override suspend fun openFiles(title: String, type: FlashFileType?, multiple: Boolean, owner: Window?): List<File> =
        ask(owner, save = false) {
            setTitle(title)
            addOptions(FOS_FILEMUSTEXIST or if (multiple) FOS_ALLOWMULTISELECT else 0)
            setTypes(type)
        }

    override suspend fun saveFile(title: String, suggestedName: String, type: FlashFileType?, owner: Window?): File? =
        ask(owner, save = true) {
            setTitle(title)
            setFileName(suggestedName)
            setTypes(type)
            type?.extensions?.firstOrNull()?.let { setDefaultExtension(it) }
        }.firstOrNull()

    override suspend fun chooseFolder(title: String, startIn: File?, owner: Window?): File? =
        ask(owner, save = false) {
            setTitle(title)
            addOptions(FOS_PICKFOLDERS)
            startIn?.let { setFolder(it) }
        }.firstOrNull()

    /** One window at a time: Windows blocks the owner while it is open, so a second request is a stray click. */
    private suspend fun ask(owner: Window?, save: Boolean, setUp: WindowsFileDialog.() -> Unit): List<File> {
        if (!isOpen.compareAndSet(false, true)) return emptyList()
        val ownerHandle = owner?.let { runCatching { Native.getWindowPointer(it) }.getOrNull() }
        return suspendCancellableCoroutine { waiting ->
            // These windows need a single-threaded COM apartment, and Show() runs its own message loop.
            thread(name = "flash-file-window", isDaemon = true) {
                val result = runCatching {
                    inApartment {
                        WindowsFileDialog.create(save).use { dialog ->
                            dialog.addOptions(FOS_FORCEFILESYSTEM or FOS_NOCHANGEDIR)
                            dialog.setUp()
                            beforeShow(dialog)
                            if (dialog.show(ownerHandle)) dialog.results() else emptyList()
                        }
                    }
                }
                isOpen.set(false)
                waiting.resumeWith(result)
            }
        }
    }

    private fun <T> inApartment(block: () -> T): T {
        COMUtils.checkRC(Ole32.INSTANCE.CoInitializeEx(null, Ole32.COINIT_APARTMENTTHREADED))
        try {
            return block()
        } finally {
            Ole32.INSTANCE.CoUninitialize()
        }
    }

    private companion object {
        const val FOS_NOCHANGEDIR = 0x8
        const val FOS_PICKFOLDERS = 0x20
        const val FOS_FORCEFILESYSTEM = 0x40
        const val FOS_ALLOWMULTISELECT = 0x200
        const val FOS_FILEMUSTEXIST = 0x1000
    }
}

/**
 * One COM window. The numbers are positions in the interfaces' method tables, in the order `ShObjIdl_core.h` declares
 * them; a wrong one calls a different method, so every one used here is exercised by `WindowsFileDialogsTest`.
 */
internal class WindowsFileDialog private constructor(pointer: Pointer, private val save: Boolean) : AutoCloseable {
    private val com = ComObject(pointer)

    /** Returns false when the person cancelled. */
    fun show(owner: Pointer?): Boolean {
        val result = com.invoke(SHOW, owner)
        if (result == CANCELLED) return false
        COMUtils.checkRC(HRESULT(result))
        return true
    }

    fun setTitle(title: String) = com.call(SET_TITLE, WString(title))

    fun setFileName(name: String) = com.call(SET_FILE_NAME, WString(name))

    fun fileName(): String = com.text(GET_FILE_NAME)

    fun setDefaultExtension(extension: String) = com.call(SET_DEFAULT_EXTENSION, WString(extension))

    fun options(): Int = IntByReference().also { com.call(GET_OPTIONS, it) }.value

    /** Adds to what Windows sets by default (it asks before replacing a file when saving). */
    fun addOptions(flags: Int) = com.call(SET_OPTIONS, options() or flags)

    fun setTypes(type: FlashFileType?) {
        if (type == null) return
        val texts = listOf(type.label, type.extensions.joinToString(";") { "*.$it" }, "All files", "*.*").map(::wide)
        // COMDLG_FILTERSPEC[2]: two string pointers each.
        val table = Memory(texts.size.toLong() * Native.POINTER_SIZE)
        texts.forEachIndexed { i, text -> table.setPointer(i.toLong() * Native.POINTER_SIZE, text) }
        com.call(SET_FILE_TYPES, texts.size / 2, table)
        Reference.reachabilityFence(texts)
    }

    /** Opens in [folder]. A folder that no longer exists is no reason to refuse the window. */
    fun setFolder(folder: File) {
        val item = PointerByReference()
        val found = Function.getFunction("shell32", "SHCreateItemFromParsingName").invokeInt(
            arrayOf(WString(folder.absolutePath), null, SHELL_ITEM.pointer, item),
        )
        if (found >= 0) ComObject(item.value).use { com.call(SET_FOLDER, it.pointer) }
    }

    fun folder(): File = com.child(GET_FOLDER).use { it.file() }

    fun results(): List<File> {
        if (save) return listOf(com.child(GET_RESULT).use { it.file() })
        return com.child(GET_RESULTS).use { items ->
            val count = IntByReference().also { items.call(ARRAY_GET_COUNT, it) }.value
            (0 until count).map { i -> items.child(ARRAY_GET_ITEM_AT, i).use { it.file() } }
        }
    }

    override fun close() = com.close()

    private fun ComObject.file() = File(text(ITEM_GET_DISPLAY_NAME, SIGDN_FILESYSPATH))

    private class ComObject(pointer: Pointer) : Unknown(pointer), AutoCloseable {
        fun invoke(method: Int, vararg args: Any?): Int = _invokeNativeInt(method, arrayOf(pointer, *args))

        fun call(method: Int, vararg args: Any?) = COMUtils.checkRC(HRESULT(invoke(method, *args)))

        /** A method whose last argument receives another object. */
        fun child(method: Int, vararg args: Any?): ComObject =
            ComObject(PointerByReference().also { call(method, *args, it) }.value)

        /** A method whose last argument receives a string that this side must free. */
        fun text(method: Int, vararg args: Any?): String {
            val text = PointerByReference().also { call(method, *args, it) }.value
            try {
                return text.getWideString(0)
            } finally {
                Ole32.INSTANCE.CoTaskMemFree(text)
            }
        }

        override fun close() {
            Release()
        }
    }

    companion object {
        fun create(save: Boolean): WindowsFileDialog {
            val dialog = PointerByReference()
            COMUtils.checkRC(
                Ole32.INSTANCE.CoCreateInstance(
                    if (save) FILE_SAVE_DIALOG else FILE_OPEN_DIALOG,
                    null,
                    WTypes.CLSCTX_INPROC_SERVER,
                    if (save) I_FILE_SAVE_DIALOG else I_FILE_OPEN_DIALOG,
                    dialog,
                ),
            )
            return WindowsFileDialog(dialog.value, save)
        }

        private fun wide(text: String) =
            Memory((text.length + 1L) * Native.WCHAR_SIZE).apply { setWideString(0, text) }

        private val FILE_OPEN_DIALOG = CLSID("{DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7}")
        private val FILE_SAVE_DIALOG = CLSID("{C0B4E2F3-BA21-4773-8DBA-335EC946EB8B}")
        private val I_FILE_OPEN_DIALOG = IID("{D57C7288-D4AD-4768-BE02-9D969532D960}")
        private val I_FILE_SAVE_DIALOG = IID("{84BCCD23-5FDE-4CDB-AEA4-AF64B83D78AB}")
        private val SHELL_ITEM = IID("{43826D1E-E718-42EE-BC55-A1E261C37BFE}")

        /** `HRESULT_FROM_WIN32(ERROR_CANCELLED)`. */
        private const val CANCELLED = 0x800704C7.toInt()
        private const val SIGDN_FILESYSPATH = 0x80058000.toInt()

        // IModalWindow, IFileDialog, then IFileOpenDialog.
        private const val SHOW = 3
        private const val SET_FILE_TYPES = 4
        private const val SET_OPTIONS = 9
        private const val GET_OPTIONS = 10
        private const val SET_FOLDER = 12
        private const val GET_FOLDER = 13
        private const val SET_FILE_NAME = 15
        private const val GET_FILE_NAME = 16
        private const val SET_TITLE = 17
        private const val GET_RESULT = 20
        private const val SET_DEFAULT_EXTENSION = 22
        private const val GET_RESULTS = 27

        // IShellItem and IShellItemArray.
        private const val ITEM_GET_DISPLAY_NAME = 5
        private const val ARRAY_GET_COUNT = 7
        private const val ARRAY_GET_ITEM_AT = 8
    }
}
