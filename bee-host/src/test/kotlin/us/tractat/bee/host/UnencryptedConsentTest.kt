package us.tractat.bee.host

import us.tractat.kuilt.test.assertAll
import java.io.File
import java.lang.classfile.Attributes
import java.lang.classfile.ClassFile
import java.lang.classfile.ClassModel
import java.lang.classfile.constantpool.MethodRefEntry
import java.util.jar.JarFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Only `--unencrypted`'s parse makes an [UnencryptedConsent] (`docs/architecture/transport.md`
 * invariant 3): it's the one value that opens plain HTTP on the LAN ([Listener.Unencrypted]). Its
 * constructor is private, so the factory [UnencryptedConsent.fromFlags] is the only way in, and
 * this finds every call to it in bee-host's compiled production classes. It reads bytecode, not
 * source, as [AdmittedBuildersTest] does, so no spelling of the call escapes it.
 */
class UnencryptedConsentTest {
    @Test
    fun onlyHostConfigReadsTheFlag() {
        val callers = productionClasses().filter { it.callsFromFlags() }.map { it.source() }.toSet()
        assertAll(
            { assertTrue(productionClasses().isNotEmpty(), "rig: bee-host's classes were read") },
            { assertEquals(setOf("us/tractat/bee/host/HostConfig.kt"), callers, "every source that calls UnencryptedConsent.fromFlags") },
        )
    }

    /** A call to `fromFlags` on [UnencryptedConsent]'s companion, outside the companion itself. */
    private fun ClassModel.callsFromFlags(): Boolean = thisClass().asInternalName() != COMPANION && constantPool().any { entry ->
        entry is MethodRefEntry && entry.name().stringValue() == FROM_FLAGS && entry.owner().asInternalName() == COMPANION
    }

    private fun ClassModel.source(): String {
        val file = findAttribute(Attributes.sourceFile()).map { it.sourceFile().stringValue() }.orElse("<no source file>")
        return thisClass().asInternalName().substringBeforeLast('/') + "/" + file
    }

    /** bee-host's own main classes: wherever [UnencryptedConsent] was loaded from, a directory or a jar. */
    private fun productionClasses(): List<ClassModel> {
        val root = File(UnencryptedConsent::class.java.protectionDomain.codeSource.location.toURI())
        val bytes = if (root.isDirectory) {
            root.walkTopDown().filter { it.isFile && it.extension == "class" }.map { it.readBytes() }.toList()
        } else {
            JarFile(root).use { jar -> jar.entries().toList().filter { it.name.endsWith(".class") }.map { jar.getInputStream(it).readBytes() } }
        }
        return bytes.map(ClassFile.of()::parse)
    }

    private companion object {
        const val FROM_FLAGS = "fromFlags"
        val COMPANION: String = UnencryptedConsent.Companion::class.java.name.replace('.', '/')
    }
}
