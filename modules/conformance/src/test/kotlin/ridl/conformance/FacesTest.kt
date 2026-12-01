package ridl.conformance

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import ridl.codegen.kotlin.Generator
import ridl.codegen.kotlin.Wire
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * docs/design.md §7, "The face round-trips on the loopback": the generated
 * faces of the corpus packages with interfaces, driven over
 * ridl-rt-kt-loopback by the hand-written probes of `resources/faces/`.
 */
class FacesTest {
    @TempDir
    lateinit var work: Path

    private val probes = mapOf(
        "cabin" to "ridl.conformance.probe.faces.cabin.CabinFaceProbe",
        "kt-values" to "ridl.conformance.probe.faces.values.ValuesFaceProbe",
        "face-induced" to "ridl.conformance.probe.faces.induced.InducedFaceProbe",
        "stream-face" to "ridl.conformance.probe.faces.stream.StreamFaceProbe",
    )

    @TestFactory
    fun `the face round-trips on the loopback`(): List<DynamicTest> = probes.map { (name, facade) ->
        DynamicTest.dynamicTest(name) {
            val requests = Harness.capturedRequests(name, work.resolve("capture-$name")).values.map(Wire::readRequest)
            val sources = requests.flatMap { r ->
                val response = Generator.generate(r)
                assertEquals(emptyList<String>(), response.diagnosticsList.map { it.message })
                response.filesList.map { it.path to it.text }
            }.toMap()
            val probe = checkNotNull(javaClass.getResource("/faces/$name.kt")).readText()
            val compiled = Compiler.compile(sources + ("faces/$name.kt" to probe), work.resolve("compile-$name"))
            assertTrue(compiled.ok, compiled.messages)
            @Suppress("UNCHECKED_CAST")
            val failures = compiled.classLoader!!.loadClass(facade).getMethod("probe").invoke(null) as List<String>
            assertEquals(emptyList<String>(), failures)
        }
    }

    @Test
    fun `inline service descriptors and faces follow Rust's output`() {
        val name = "inline-services"
        val rust = Harness.build(Harness.copyOf(name, work.resolve("input")), work.resolve("rust"), "--emit", "rust")
            .resolve("inline.services.rs").readText()
        val request = Wire.readRequest(Harness.capturedRequest(name, work.resolve("capture")))
        val response = Generator.generate(request)
        assertEquals(emptyList<String>(), response.diagnosticsList.map { it.message })
        val kotlin = response.filesList.single { it.path.endsWith("/Faces.kt") }.text
        val descriptors = setOf(
            "Status", "StatusLevel", "ControlPanel", "ControlPanelLevel", "ControlPanelAlert",
            "ControlPanelSetLimits", "ControlPanelReadLevel", "Calibration", "CalibrationBaseline",
        )
        val rustStructs = Regex("""(?m)^pub struct (\w+);$""").findAll(rust).map { it.groupValues[1] }.toSet()
        val kotlinObjects = Regex("""(?m)^public object (\w+) : """).findAll(kotlin).map { it.groupValues[1] }.toSet()
        assertEquals(descriptors, rustStructs)
        assertEquals(rustStructs, kotlinObjects)
        val rustModules = Regex("""(?m)^pub mod (\w+) \{""").findAll(rust).map { it.groupValues[1] }.toSet()
        for ((iface, module) in listOf("ControlPanel" to "control_panel", "Status" to "status", "Calibration" to "calibration", "Monitor" to "monitor")) {
            val hasClient = Regex("""(?m)^public class ${iface}Client\b""").containsMatchIn(kotlin)
            assertEquals(module in rustModules, hasClient, iface)
        }
        val kotlinClasses = Regex("""(?m)^public class (\w+)\b""").findAll(kotlin).map { it.groupValues[1] }.toSet()
        assertTrue("ControlPanelPublisher" in kotlinClasses)
        assertTrue("ControlPanelAsyncClient" in kotlinClasses)
        assertFalse("CalibrationAsyncClient" in kotlinClasses)
    }
}
