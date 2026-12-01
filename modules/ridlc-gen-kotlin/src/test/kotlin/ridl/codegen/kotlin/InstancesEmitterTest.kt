package ridl.codegen.kotlin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ridl.codegen.kotlin.types.snakeCase
import ridl.codegen.v1.DeploymentOuterClass
import ridl.codegen.v1.ModelOuterClass
import ridl.codegen.v1.Plugin

/**
 * #137: the instance constants of a system, read from the request's
 * deployment section, under the Rust backend's `instances` module path
 * (`crates/ridl-backend-rust/src/instances.rs` at the pinned release).
 */
class InstancesEmitterTest {
    /** One placed instance: its component, its instance name, its number, and whether the number is provisional. */
    private data class Placed(val component: String, val instance: String, val number: Int, val provisional: Boolean = false)

    private fun request(deployment: List<Placed>?, vararg options: Pair<String, String>): Plugin.CodegenRequest =
        Plugin.CodegenRequest.newBuilder()
            .setSchema(SCHEMA)
            .setModel(
                ModelOuterClass.Model.newBuilder().setName(ModelOuterClass.DottedName.newBuilder().setDotted("veh.adas"))
                    .setCatalog(ModelOuterClass.Catalog.newBuilder().setHash(com.google.protobuf.ByteString.copyFrom(ByteArray(32)))),
            )
            .addAllOptions(options.map { (k, v) -> Plugin.BackendOption.newBuilder().setKey(k).setValue(v).build() })
            .apply {
                if (deployment != null) {
                    setDeployment(
                        DeploymentOuterClass.Deployment.newBuilder().setSystem("veh.adas.Car").setName("Bench").addAllInstances(
                            deployment.map {
                                DeploymentOuterClass.Instance.newBuilder().setComponent(it.component).setInstance(it.instance)
                                    .setMachine("Box").setNumber(it.number).setProvisional(it.provisional).build()
                            },
                        ),
                    )
                }
            }
            .build()

    private fun generated(deployment: List<Placed>?, vararg options: Pair<String, String>): Map<String, String> {
        val response = Generator.generate(request(deployment, *options))
        assertEquals(emptyList<String>(), response.diagnosticsList.map { it.message })
        return response.filesList.associate { it.path to it.text }
    }

    @Test
    fun `snake case is ridl's`() {
        // `ridl_ir::name::snake_case` at the pinned release.
        val cases = mapOf(
            "Cruise" to "cruise", "LaneKeep" to "lane_keep", "HTTPServer" to "http_server", "primaryUnit" to "primary_unit",
            "parseHTTPResponse" to "parse_http_response", "Unit" to "unit", "v2Mode" to "v2_mode", "2nd" to "2nd",
            "already_snake" to "already_snake", "ABC" to "abc",
        )
        for ((name, snake) in cases) assertEquals(snake, snakeCase(name), name)
    }

    @Test
    fun `every numbered instance is a constant under its component path`() {
        val text = generated(
            listOf(
                Placed("veh.adas.Cruise", "primary", 1),
                Placed("veh.adas.Cruise", "backup", 2),
                Placed("veh.ego.status", "Unit", 3, provisional = true),
            ),
        ).getValue("veh/adas/Instances.kt")
        assertTrue("object Instances_" in text, text)
        assertTrue("object veh" in text, text)
        assertTrue("object cruise" in text, text)
        assertTrue("object status" in text, text)
        assertTrue("const val PRIMARY: __ridlAttachInt = 1" in text, text)
        assertTrue("const val BACKUP: __ridlAttachInt = 2" in text, text)
        assertTrue("const val UNIT: __ridlAttachInt = 3" in text, text)
        assertTrue("`veh.adas.Cruise/primary` in `instances.lock`." in text, text)
        assertEquals(1, Regex("Provisional:").findAll(text).count(), text)
        // Sorted by name, as the Rust module is: BACKUP before PRIMARY.
        assertTrue(text.indexOf("BACKUP") < text.indexOf("PRIMARY"), text)
    }

    @Test
    fun `the file is generated with and without an encoding, in the kotlin-package`() {
        val placed = listOf(Placed("veh.adas.Cruise", "primary", 1))
        assertTrue("veh/adas/Instances.kt" in generated(placed).keys)
        assertTrue("com/example/Instances.kt" in generated(placed, "kotlin-package" to "com.example", "encodings" to "flatbuffers").keys)
    }

    @Test
    fun `no deployment section, or no numbered instance, generates no file`() {
        assertEquals(listOf("veh/adas/Types.kt"), generated(null).keys.toList())
        assertEquals(listOf("veh/adas/Types.kt"), generated(emptyList()).keys.toList())
        // `0`: the system IR carries no number for the placement, and the Rust module has no constant for it.
        assertEquals(listOf("veh/adas/Types.kt"), generated(listOf(Placed("veh.adas.Cruise", "primary", 0, true))).keys.toList())
    }

    private fun key(catalog: String, number: Int, name: String, inline: Boolean = false) =
        DeploymentOuterClass.InterfaceKey.newBuilder()
            .setCatalog(catalog).setNumber(number).setName(name).setInline(inline).build()

    private fun spellings(name: String) = ModelOuterClass.Spellings.newBuilder()
        .setDeclared(name).setCamel(name).setSnake(name.lowercase())

    private fun named(name: String, number: Int) = ModelOuterClass.Interface.newBuilder()
        .setDeclared(spellings(name)).setNumber(number)

    private fun attachRows(text: String): List<Pair<String, String>> =
        Regex("""__ridlAttachInterfaceUse\.of\(__ridlAttach(\w+), __ridlAttachRole\.(\w+)\)""")
            .findAll(text).map { it.groupValues[1] to it.groupValues[2] }.toList()

    @Test
    fun `attach rows merge roles across placements and use descriptor number order`() {
        val offered = key("veh.adas", 9, "Drive")
        val both = key("veh.adas", 4, "Status")
        val other = key("veh.other", 4, "Status")
        val foreignDrive = key("veh.other", 9, "Drive")
        val request = request(
            listOf(Placed("veh.adas.HTTPServer", "primary", 0), Placed("veh.adas.HTTPServer", "backup", 0)),
            "encodings" to "flatbuffers",
            "kotlin-package" to "example.override",
        ).toBuilder()
        request.modelBuilder.catalogBuilder.setPackage("veh.adas")
        for (key in listOf(offered, both)) {
            request.modelBuilder.addInterfaces(named(key.name, key.number))
        }
        request.deploymentBuilder.getInstancesBuilder(0).addOffers(offered).addOffers(both).addRequires(other).addRequires(foreignDrive)
        request.deploymentBuilder.getInstancesBuilder(1).addOffers(offered).addRequires(both)
        val response = Generator.generate(request.build())
        assertEquals(emptyList<String>(), response.diagnosticsList.map { it.message })
        val text = response.filesList.single { it.path == "example/override/Instances.kt" }.text
        assertEquals(1, Regex("object HttpServer : __ridlAttachComponent").findAll(text).count(), text)
        assertTrue("const val" !in text, text)
        assertEquals(listOf("Status" to "Both", "Drive" to "Provided"), attachRows(text), text)
        assertEquals(1, Regex("""fun <P> consumerPortStatus\b""").findAll(text).count(), text)
        assertTrue("source.producer(__ridlAttachDrive)" in text && "source.consumer(__ridlAttachStatus.catalog)" in text, text)
        assertTrue("consumerPortDrive" !in text, text)
    }

    @Test
    fun `attach rows match catalog names even when deployment numbers differ`() {
        val request = request(listOf(Placed("veh.adas.Cruise", "unit", 1)), "encodings" to "flatbuffers").toBuilder()
        request.modelBuilder.apply {
            catalogBuilder.setPackage("veh")
            addInterfaces(named("Drive", 1))
            addServices(ModelOuterClass.Service.newBuilder().setDeclared(spellings("Panel")).setInlineShape(1))
            addInterfaces(
                ModelOuterClass.Interface.newBuilder()
                    .setService(ModelOuterClass.DottedName.newBuilder().setDotted("veh.adas.Panel"))
                    .setInlineOfService(0).setNumber(2),
            )
        }
        request.deploymentBuilder.getInstancesBuilder(0)
            .addOffers(key("veh", 19, "adas.Drive"))
            .addRequires(key("veh", 20, "adas.Drive"))
            .addRequires(key("veh", 18, "veh.adas.Panel", inline = true))
            .addOffers(key("veh", 18, "veh.adas.Panel"))
        val response = Generator.generate(request.build())
        assertEquals(emptyList<String>(), response.diagnosticsList.map { it.message })
        val text = response.filesList.single { it.path == "veh/adas/Instances.kt" }.text
        assertEquals(listOf("Panel" to "Required", "Drive" to "Both"), attachRows(text), text)
    }

    @Test
    fun `two unlocked attach interfaces bind separate descriptors`() {
        val request = request(listOf(Placed("veh.adas.Cruise", "unit", 1)), "encodings" to "flatbuffers").toBuilder()
        request.modelBuilder.catalogBuilder.setPackage("veh.adas")
        request.modelBuilder.addInterfaces(named("Drive", 0)).addInterfaces(named("Status", 0))
        request.deploymentBuilder.getInstancesBuilder(0)
            .addOffers(key("veh.adas", 0, "Drive")).addOffers(key("veh.adas", 0, "Status"))
        val response = Generator.generate(request.build())
        assertEquals(emptyList<String>(), response.diagnosticsList.map { it.message })
        val text = response.filesList.single { it.path == "veh/adas/Instances.kt" }.text
        assertEquals(listOf("Drive" to "Provided", "Status" to "Provided"), attachRows(text), text)
        assertTrue("source.producer(__ridlAttachDrive)" in text && "source.producer(__ridlAttachStatus)" in text, text)
    }

    @Test
    fun `legacy requests keep constants and warn without emitting incomplete attach tables`() {
        for ((version, maps) in listOf("0.23.0" to false, "0.24.0-dev" to false, "" to true)) {
            val request = request(listOf(Placed("veh.adas.Cruise", "unit", 1)), "encodings" to "flatbuffers")
                .toBuilder().setToolchain(version)
            request.modelBuilder.catalogBuilder.setPackage("veh.adas")
            request.modelBuilder.addInterfaces(named("Drive", 1))
            request.deploymentBuilder.getInstancesBuilder(0).apply {
                addOffers(DeploymentOuterClass.InterfaceKey.newBuilder().setCatalog("veh.adas").setNumber(1).setName("Drive"))
                if (maps) addMaps("veh.adas")
            }
            for ((input, withEncoding) in listOf(request.build() to true, request.clearOptions().build() to false)) {
                val response = Generator.generate(input)
                if (withEncoding) {
                    val warning = response.diagnosticsList.single()
                    assertEquals(Plugin.DiagnosticSeverity.DIAGNOSTIC_SEVERITY_WARNING, warning.severity)
                    assertTrue("attach tables require ridl 0.24.0 or later" in warning.message, warning.message)
                } else {
                    assertEquals(emptyList<String>(), response.diagnosticsList.map { it.message })
                }
                val text = response.filesList.single { it.path == "veh/adas/Instances.kt" }.text
                assertTrue("const val UNIT: __ridlAttachInt = 1" in text, text)
                assertTrue("CATALOGS" !in text && "producerPortDrive" !in text, text)
            }
        }
    }

    @Test
    fun `a component named like its parent keeps both segments`() {
        val text = generated(listOf(Placed("veh.adas.Adas", "Unit", 1), Placed("veh.adas.Cruise", "Unit", 2)))
            .getValue("veh/adas/Instances.kt")
        assertEquals(2, Regex("""object adas \{""").findAll(text).count(), text)
    }

    @Test
    fun `two instances mapping to one constant are refused, naming both`() {
        val response = Generator.generate(
            request(listOf(Placed("veh.adas.LaneKeep", "Unit", 1), Placed("veh.adas.lane_keep", "Unit", 2))),
        )
        assertEquals(emptyList<Plugin.GeneratedFile>(), response.filesList)
        val message = response.diagnosticsList.single().message
        assertTrue("veh.adas.LaneKeep/Unit" in message, message)
        assertTrue("veh.adas.lane_keep/Unit" in message, message)
    }

    @Test
    fun `one instance placed twice is one constant, unless the numbers differ`() {
        val same = generated(listOf(Placed("veh.adas.Cruise", "primary", 1), Placed("veh.adas.Cruise", "primary", 1)))
            .getValue("veh/adas/Instances.kt")
        assertEquals(1, Regex("const val PRIMARY").findAll(same).count(), same)
        val response = Generator.generate(
            request(listOf(Placed("veh.adas.Cruise", "primary", 1), Placed("veh.adas.Cruise", "primary", 2))),
        )
        assertEquals(emptyList<Plugin.GeneratedFile>(), response.filesList)
        val message = response.diagnosticsList.single().message
        assertTrue("veh.adas.Cruise/primary" in message && "1 and 2" in message, message)
    }

    @Test
    fun `a name Kotlin cannot write bare is escaped`() {
        val text = generated(listOf(Placed("object.in.Is", "2nd", 1))).getValue("veh/adas/Instances.kt")
        assertTrue("object `object`" in text, text)
        assertTrue("object `in`" in text, text)
        assertTrue("object `is`" in text, text)
        assertTrue("const val `2ND`: __ridlAttachInt = 1" in text, text)
    }
}
