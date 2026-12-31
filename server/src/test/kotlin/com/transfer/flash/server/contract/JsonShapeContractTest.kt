package com.transfer.flash.server.contract

import com.transfer.flash.core.hubprotocol.HubContract
import com.transfer.flash.server.admin.AdminAuthService
import com.transfer.flash.server.master.MasterServer
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.serializer
import java.io.File
import java.util.jar.JarFile
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The JSON of every hub request, answer and relay frame, and of both consoles: each field's name, its type, and whether it
 * may be left out. Phones and desktops of any age talk to one hub, so a renamed field or a new required one breaks devices
 * that were installed long ago.
 *
 * A new type or a new OPTIONAL field is fine: copy the new lines from `build/json-shapes/` into `src/test/resources`.
 * Anything else changes the protocol: it needs an ADR and a new field or version next to the old one (docs/protocol.md).
 */
@OptIn(ExperimentalSerializationApi::class)
class JsonShapeContractTest {

    @Test
    fun `hub JSON keeps its field names, types and optional fields`() = compare("hub-json.txt", HubContract::class.java)

    @Test
    fun `admin console JSON keeps its field names, types and optional fields`() = compare("admin-json.txt", AdminAuthService::class.java)

    @Test
    fun `master console JSON keeps its field names, types and optional fields`() = compare("master-json.txt", MasterServer::class.java)

    private fun compare(name: String, anyClassOfTheModule: Class<*>) {
        val actual = serializableClasses(anyClassOfTheModule).map(::line).sorted()
        assertTrue(actual.isNotEmpty(), "no types found next to ${anyClassOfTheModule.name}")
        val copy = File("build/json-shapes/$name").apply { parentFile.mkdirs(); writeText(actual.joinToString("\n", postfix = "\n")) }
        val expected = javaClass.getResource("/json-shapes/$name")?.readText()?.lines()?.filter { it.isNotBlank() }.orEmpty()
        val gone = expected - actual.toSet()
        val new = actual - expected.toSet()
        if (gone.isEmpty() && new.isEmpty()) return
        fail((listOf("$name changed. Read this test's comment, then compare with ${copy.absolutePath}:") + gone.map { "- $it" } + new.map { "+ $it" }).joinToString("\n"))
    }

    private fun serializableClasses(anchor: Class<*>): List<Class<*>> {
        val root = File(anchor.protectionDomain.codeSource.location.toURI())
        val names = if (root.isDirectory) {
            root.walkTopDown().filter { it.extension == "class" }.map { it.relativeTo(root).invariantSeparatorsPath }.toList()
        } else {
            JarFile(root).use { jar -> jar.entries().asSequence().map { it.name }.filter { it.endsWith(".class") }.toList() }
        }
        return names.filter { "\$\$serializer" !in it && !it.startsWith("META-INF") }
            .map { Class.forName(it.removeSuffix(".class").replace('/', '.'), false, anchor.classLoader) }
            .filter { it.isAnnotationPresent(Serializable::class.java) }
    }

    /** `RegisterRequest: deviceId String, name String?, v Int optional` */
    private fun line(type: Class<*>): String {
        val shape = serializer(type).descriptor
        val name = type.name.substringAfterLast('.').replace('$', '.')
        val wireName = shape.serialName.takeIf { '.' !in it }?.let { " as \"$it\"" }.orEmpty()
        return name + wireName + ": " + when (shape.kind) {
            is StructureKind.CLASS, is StructureKind.OBJECT -> (0 until shape.elementsCount).joinToString { i ->
                val optional = if (shape.isElementOptional(i)) " optional" else ""
                "${shape.getElementName(i)} ${typeName(shape.getElementDescriptor(i))}$optional"
            }
            is PolymorphicKind -> "one of its kinds"
            else -> typeName(shape)
        }
    }

    private fun typeName(type: SerialDescriptor): String {
        val name = when (val kind = type.kind) {
            is PrimitiveKind -> kind.toString().lowercase()
            StructureKind.LIST -> "[${typeName(type.getElementDescriptor(0))}]"
            StructureKind.MAP -> "{${typeName(type.getElementDescriptor(0))}: ${typeName(type.getElementDescriptor(1))}}"
            SerialKind.ENUM -> (0 until type.elementsCount).joinToString("|", "(", ")") { type.getElementName(it) }
            else -> type.serialName.removeSuffix("?").substringAfterLast('.')
        }
        return if (type.isNullable) "$name?" else name
    }
}
