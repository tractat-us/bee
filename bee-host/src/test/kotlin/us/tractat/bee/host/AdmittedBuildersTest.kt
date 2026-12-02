package us.tractat.bee.host

import us.tractat.bee.mcp.Admitted
import us.tractat.kuilt.test.assertAll
import java.io.File
import java.lang.classfile.Attributes
import java.lang.classfile.ClassFile
import java.lang.classfile.ClassModel
import java.lang.classfile.instruction.NewObjectInstruction
import java.util.jar.JarFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Only the socket gate builds an [Admitted] (`docs/architecture/access.md` § The gate, bee#284).
 * Kotlin can't say so: [Admitted] lives in bee-mcp, which bee-host depends on, so its constructors
 * are public. So this reads the bytecode of every production class of each module that can see
 * [Admitted], and finds every `new` of one of its cases, wherever it sits: a function, a lambda or
 * an anonymous object all carry the source file they were compiled from.
 *
 * It reads compiled classes, not source, so it sees what was built, however it was spelled. The
 * modules it reads are derived twice: from the test's classpath, and from every build file that
 * depends on bee-mcp, which the classpath must cover ([everyModuleThatSeesAdmittedIsRead]).
 */
class AdmittedBuildersTest {
    @Test
    fun onlyTheSocketGateBuildsAnAdmitted() {
        val cases = requireNotNull(Admitted::class.java.permittedSubclasses) { "rig: Admitted compiled with no PermittedSubclasses" }
            .map { it.name.replace('.', '/') }.toSet()
        val builders = productionClasses().filter { model -> model.builds(cases) }.map { it.source() }.toSet()
        assertAll(
            { assertTrue(cases.isNotEmpty(), "rig: Admitted has cases") },
            { assertEquals(setOf("us/tractat/bee/host/SocketGate.kt"), builders, "every source that builds an Admitted") },
        )
    }

    @Test
    fun everyModuleThatSeesAdmittedIsRead() {
        val dependents = File("..").listFiles().orEmpty()
            .filter { it.resolve("build.gradle.kts").isFile && MAIN_DEPENDENCY.containsMatchIn(it.resolve("build.gradle.kts").readText()) }
            .map { it.name }.toSet() + "bee-mcp"
        val read = productionRoots().map { root -> MODULE.find(root.path)?.groupValues?.get(1) }.toSet()
        assertAll(
            { assertTrue("bee-host" in dependents, "rig: the build files were read: $dependents") },
            { assertTrue(read.containsAll(dependents), "modules that can build an Admitted but aren't on this test's classpath: ${dependents - read}") },
        )
    }

    private fun ClassModel.builds(cases: Set<String>): Boolean = methods().any { method ->
        method.code().map { code -> code.elementStream().anyMatch { it is NewObjectInstruction && it.className().asInternalName() in cases } }.orElse(false)
    }

    /** The class's package and the source file it was compiled from: `us/tractat/bee/host/SocketGate.kt`. */
    private fun ClassModel.source(): String {
        val file = findAttribute(Attributes.sourceFile()).map { it.sourceFile().stringValue() }.orElse("<no source file>")
        return thisClass().asInternalName().substringBeforeLast('/') + "/" + file
    }

    /** Every class of bee's own under a production root ([productionRoots]). */
    private fun productionClasses(): List<ClassModel> = productionRoots().flatMap { root ->
        if (root.isDirectory) {
            root.walkTopDown().filter { it.isFile && it.extension == "class" && it.relativeTo(root).path.startsWith(OWN) }.map { it.readBytes() }.toList()
        } else {
            JarFile(root).use { jar ->
                jar.entries().toList().filter { it.name.startsWith(OWN) && it.name.endsWith(".class") }.map { jar.getInputStream(it).readBytes() }
            }
        }
    }.map(ClassFile.of()::parse)

    /** The classpath's production output of bee's own modules: their main classes, never a test's or a test fixture's. */
    private fun productionRoots(): List<File> = System.getProperty("java.class.path").split(File.pathSeparator).map(::File)
        .filter { MODULE.containsMatchIn(it.path) && (it.path.endsWith("/classes/kotlin/main") || (it.extension == "jar" && "test-fixtures" !in it.name)) }

    private companion object {
        const val OWN = "us/tractat/bee/"

        /** A module's own build output: `<repo>/bee-<name>/build/…`. */
        val MODULE = Regex("/(bee-[a-z0-9]+)/build/")

        /** A build file's production dependency on bee-mcp, which puts [Admitted] in reach. */
        val MAIN_DEPENDENCY = Regex("""^\s*(implementation|api)\(project\(":bee-mcp"\)\)""", RegexOption.MULTILINE)
    }
}
