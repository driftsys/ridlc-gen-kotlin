package ridl.codegen.kotlin

import ridl.codegen.v1.Plugin.CodegenRequest
import ridl.codegen.v1.Plugin.CodegenResponse
import ridl.codegen.kotlin.types.CodecEmitter
import ridl.codegen.kotlin.types.EmittedTypes
import ridl.codegen.kotlin.types.FacesEmitter
import ridl.codegen.kotlin.types.InstancesEmitter
import ridl.codegen.kotlin.types.Links
import ridl.codegen.kotlin.types.MalformedShape
import ridl.codegen.kotlin.types.PodbufCodecEmitter
import ridl.codegen.kotlin.types.Proto3CodecEmitter
import ridl.codegen.kotlin.types.TranscodeEmitter
import ridl.codegen.kotlin.types.TypesEmitter
import ridl.codegen.kotlin.types.collisions
import ridl.codegen.kotlin.types.shapeName
import ridl.codegen.v1.Plugin.Diagnostic
import ridl.codegen.v1.Plugin.DiagnosticSeverity
import ridl.codegen.v1.Plugin.GeneratedFile

/** The schema this plugin reads (IR specification §7). */
const val SCHEMA: String = "ridl.codegen.v1"

/** The plugin's name, as `ridlc` names it in every message. */
const val PLUGIN: String = "ridlc-gen-kotlin"

/**
 * `generate(CodegenRequest) -> CodegenResponse`: the whole plugin, minus the
 * pipe. It opens no file and writes nothing but its return value.
 */
object Generator {
    fun generate(request: CodegenRequest): CodegenResponse {
        // Step 2: a schema this plugin does not read is a backend failure the
        // host reports, not a host failure, so it is a response.
        if (request.schema != SCHEMA) {
            return failure("$PLUGIN reads `$SCHEMA` and the request is `${request.schema}`")
        }
        // Step 3.
        val options = when (val parsed = Options.parse(request)) {
            is Options.Parsed.Refused -> return failure(parsed.messages)
            is Options.Parsed.Ok -> parsed.options
        }
        try {
            request.model.interfacesList.forEach { request.model.shapeName(it) }
        } catch (error: MalformedShape) {
            return failure("$PLUGIN: ${error.message}")
        }
        // Step 4: the files. An interface the face cannot carry is skipped
        // with a warning, and the rest of the package is still generated.
        // With no encoding named, the package is its types alone (#83): the
        // codec and the face, which calls it, are generated per encoding.
        val deployment = if (request.hasDeployment()) request.deployment else null
        val legacyAttach = options.encodings.isNotEmpty() && deployment != null && request.lacksAttachRequirements()
        val response = CodegenResponse.newBuilder()
        if (legacyAttach) {
            response.addDiagnostics(
                diagnostic(
                    DiagnosticSeverity.DIAGNOSTIC_SEVERITY_WARNING,
                    "$PLUGIN: component attach tables require ridl 0.24.0 or later; generated only instance constants for the deployment",
                ),
            )
        }
        if (options.encodings.isEmpty()) {
            val instances = InstancesEmitter(deployment, options.kotlinPackage).emit()
            val types = TypesEmitter(request.model, options).emit()
            val errors = types.errors + instances.errors
            if (errors.isNotEmpty()) return failure(errors)
            val clashes = collisions(request.model.name.dotted, types.claims)
            if (clashes.isNotEmpty()) return failure(clashes)
            val preamble = preamble(request.generatedMarker, request.header)
            val files = listOf(types.path to types.text, instances.path to instances.text)
                .mapNotNull { (path, text) -> text?.let { file(path, preamble + it) } }
            return response.addAllFiles(files).build()
        }
        // A first pass finds the descriptors and client methods that doc
        // links can target (ADR-0028 decision 6).
        val links = Links(request.model, options.kotlinPackage, FacesEmitter(request.model, options).interfaceOutputs())
        val types = TypesEmitter(request.model, options, links).emit()
        // One codec per encoding the package names (docs/design.md §4).
        val coded = listOfNotNull(
            if (WireEncoding.FlatBuffers in options.encodings) WireEncoding.FlatBuffers to CodecEmitter(request.model, options).emit() else null,
            if (WireEncoding.Proto3 in options.encodings) WireEncoding.Proto3 to Proto3CodecEmitter(request.model, options).emit() else null,
            if (WireEncoding.Podbuf in options.encodings) WireEncoding.Podbuf to PodbufCodecEmitter(request.model, options).emit() else null,
        ).toMap()
        val codecs = coded.values.toList()
        val faces = FacesEmitter(request.model, options, links).emit()
        val instances = if (legacyAttach) {
            InstancesEmitter(deployment, options.kotlinPackage).emit()
        } else {
            InstancesEmitter(deployment, options.kotlinPackage, request.model, faces.attachOutputs).emit()
        }
        val errors = types.errors + codecs.flatMap { it.errors } + faces.errors + instances.errors
        if (errors.isNotEmpty()) return failure(errors)
        val transcode = transcode(request, options, coded)
        // Two generated types of one name: every file's names are one
        // package's, so they are checked together.
        val clashes = collisions(request.model.name.dotted, types.claims + codecs.flatMap { it.claims } + transcode.claims + faces.claims)
        if (clashes.isNotEmpty()) return failure(clashes)
        // Every file starts with the host's marker and the project's header
        // (driftsys/ridl#746), as every in-tree backend's file does.
        val preamble = preamble(request.generatedMarker, request.header)
        val files = (
            listOf(types.path to types.text) + codecs.map { it.path to it.text } +
                listOf(transcode.path to transcode.text, faces.path to faces.text, instances.path to instances.text)
            )
            .mapNotNull { (path, text) -> text?.let { file(path, preamble + it) } }
        return response
            .addAllFiles(files)
            .addAllDiagnostics(faces.warnings.map { diagnostic(DiagnosticSeverity.DIAGNOSTIC_SEVERITY_WARNING, it) })
            .build()
    }

    private val toolchainVersion = Regex("""(\d+)\.(\d+)\.(\d+)(-[\w.-]+)?(?:\+[\w.-]+)?""")

    private fun CodegenRequest.lacksAttachRequirements(): Boolean {
        val version = toolchainVersion.matchEntire(toolchain)
        val major = version?.groupValues?.get(1)?.toIntOrNull()
        val minor = version?.groupValues?.get(2)?.toIntOrNull()
        if (version != null && major != null && minor != null) {
            val beforeRelease = version.groupValues[3] == "0" && version.groups[4] != null
            return major == 0 && (minor < 24 || minor == 24 && beforeRelease)
        }
        // A catalog mapping requires at least one required interface in the current protocol.
        return deployment.instancesList.any { it.mapsCount > 0 && it.requiresCount == 0 }
    }

    /**
     * `Transcode.kt` over the types each codec reports, in the order the
     * manifest names the encodings (#136); with `transcode` off, no file.
     */
    private fun transcode(request: CodegenRequest, options: Options, coded: Map<WireEncoding, EmittedTypes>): EmittedTypes {
        val owners = if (options.transcode) options.encodings.map { it to coded.getValue(it).owners } else emptyList()
        return TranscodeEmitter(options.kotlinPackage, request.model.name.dotted, owners).emit()
    }

    private fun file(path: String, text: String): GeneratedFile = GeneratedFile.newBuilder().setPath(path).setText(text).build()

    private fun failure(vararg messages: String): CodegenResponse = failure(messages.toList())

    private fun failure(messages: List<String>): CodegenResponse =
        CodegenResponse.newBuilder()
            .addAllDiagnostics(messages.map { error(it) })
            .build()

    private fun error(message: String): Diagnostic = diagnostic(DiagnosticSeverity.DIAGNOSTIC_SEVERITY_ERROR, message)

    private fun diagnostic(severity: DiagnosticSeverity, message: String): Diagnostic =
        Diagnostic.newBuilder().setSeverity(severity).setMessage(message).build()
}

/**
 * The comment block a generated file starts with: [marker], then each line of
 * [header], each behind `//`, then one blank line. An empty line is a bare
 * `//`, so an empty [marker] with a header gives a bare `//` as line 1. Empty
 * when both are empty, as in a request older than the two fields. The host
 * normalises [header]: lines joined by `\n`, no trailing newline.
 * `ridl_ir::codegen::comment_preamble`.
 */
internal fun preamble(marker: String, header: String): String {
    if (marker.isEmpty() && header.isEmpty()) return ""
    val lines = listOf(marker) + if (header.isEmpty()) emptyList() else header.split('\n')
    return lines.joinToString("") { if (it.isEmpty()) "//\n" else "// $it\n" } + "\n"
}
