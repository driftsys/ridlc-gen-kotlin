package ridl.codegen.kotlin.types

import com.squareup.kotlinpoet.ANY
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.BOOLEAN
import com.squareup.kotlinpoet.BYTE_ARRAY
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.INT
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.LIST
import com.squareup.kotlinpoet.LONG
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.NOTHING
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.STAR
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.TypeVariableName
import com.squareup.kotlinpoet.UNIT
import com.squareup.kotlinpoet.joinToCode
import ridl.codegen.kotlin.Options
import ridl.codegen.kotlin.PLUGIN
import ridl.codegen.kotlin.WireEncoding
import ridl.codegen.v1.ModelOuterClass.Clause
import ridl.codegen.v1.ModelOuterClass.ComparisonOp
import ridl.codegen.v1.ModelOuterClass.ContractKind
import ridl.codegen.v1.ModelOuterClass.Interaction
import ridl.codegen.v1.ModelOuterClass.Interface
import ridl.codegen.v1.ModelOuterClass.Spellings
import ridl.codegen.v1.ModelOuterClass.Model
import ridl.codegen.v1.ModelOuterClass.Param
import ridl.codegen.v1.ModelOuterClass.Payload
import ridl.codegen.v1.ModelOuterClass.PayloadSizes
import ridl.codegen.v1.ModelOuterClass.ScalarClass
import ridl.codegen.v1.ModelOuterClass.SizeState
import ridl.codegen.v1.ModelOuterClass.StreamForm
import ridl.codegen.v1.ModelOuterClass.StreamShape
import ridl.codegen.v1.ModelOuterClass.Timing
import ridl.codegen.v1.ModelOuterClass.TimingMode
import ridl.codegen.v1.ModelOuterClass.TypeRef
import ridl.codegen.v1.ModelOuterClass.Visibility

private const val RT = "ridl.rt"

/** The size of a catalog hash, `CatalogHash.SIZE` (ADR-0014 decision 15). */
private const val CATALOG_HASH_SIZE = 32

private val INTERFACE = ClassName("$RT.contract", "Interface")
private val INTERACTION = ClassName("$RT.contract", "Interaction")
private val CATALOG_REF = ClassName("$RT.contract", "CatalogRef")
private val CATALOG_HASH = ClassName("$RT.contract", "CatalogHash")
private val INTERFACE_NO = ClassName("$RT.contract", "InterfaceNo")
private val ORDINAL = ClassName("$RT.contract", "Ordinal")
private val MEMBER = ClassName("$RT.contract", "Member")
private val KIND = ClassName("$RT.contract", "Kind")
private val TIMING = ClassName("$RT.contract", "Timing")
private val TIMING_MODE = ClassName("$RT.contract", "TimingMode")
private val PAYLOAD_INFO = ClassName("$RT.contract", "PayloadInfo")
private val STREAM_INFO = ClassName("$RT.contract", "StreamInfo")
private val STREAM_NO = ClassName("$RT.contract", "StreamNo")
private val STREAM_FORM = ClassName("$RT.contract", "StreamForm")
private val SIZES = ClassName("$RT.contract", "Sizes")
private val ENCODING = ClassName("$RT.encoding", "Encoding")
private val ENCODED = ClassName("$RT.port", "Encoded")
private val SIGNAL = ClassName("$RT.contract", "Signal")
private val EVENT = ClassName("$RT.contract", "Event")
private val COMMAND = ClassName("$RT.contract", "Command")
private val QUERY = ClassName("$RT.contract", "Query")
private val FIXED = ClassName("$RT.contract", "Fixed")
private val DURATION = ClassName("$RT.sample", "Duration")
private val SAMPLE = ClassName("$RT.sample", "Sample")
private val OCCURRENCE = ClassName("$RT.sample", "Occurrence")
private val PROVENANCE = ClassName("$RT.sample", "Provenance")
private val CAUSE = ClassName("$RT.sample", "Cause")
private val DETECTION = ClassName("$RT.sample", "Detection")
private val CONTRACT = ClassName("$RT.error", "Contract")
private val TRANSPORT = ClassName("$RT.error", "Transport")
private val VERIFY_ERROR = ClassName("$RT.payload", "VerifyError")
private val PAYLOAD = ClassName("$RT.payload", "Payload")
private val SIGNAL_READER = ClassName("$RT.port", "SignalReader")
private val CHECK = ClassName("$RT.port", "Check")
private val PAYLOAD_CHECK = MemberName("$RT.payload", "check")
private val STREAM_CALLER = ClassName("$RT.port", "StreamCaller")
private val STREAM_HANDLER = ClassName("$RT.port", "StreamHandler")
private val STREAM_CALL = ClassName("$RT.coroutines", "StreamCall")
private val ELEMENT_CHUNKS = MemberName("$RT.coroutines", "elementChunks")
private val BYTE_CHUNKS = MemberName("$RT.coroutines", "byteChunks")
private val TEXT_CHUNKS = MemberName("$RT.coroutines", "textChunks")
private val CLAIM_STREAM = MemberName("$RT.coroutines", "claimStream")
private val DRIVE_REPLY = MemberName("$RT.coroutines", "driveReply")
private val CONSUME_UPLOAD = MemberName("$RT.coroutines", "consumeUpload")
private val SETTLE_UPLOAD = MemberName("$RT.coroutines", "settleUpload")
private val FLOW = ClassName("kotlinx.coroutines.flow", "Flow")
private val COROUTINE_SCOPE_OF = MemberName("kotlinx.coroutines", "coroutineScope")
private val LAUNCH = MemberName("kotlinx.coroutines", "launch")

/** What a codec object's name adds to its type's: `Codec.kt`, `Proto3Codec.kt` and `PodbufCodec.kt` name them so (docs/design.md §4). */
private fun codecSuffix(encoding: WireEncoding): String = when (encoding) {
    WireEncoding.FlatBuffers -> "Codec"
    WireEncoding.Proto3 -> "Proto3Codec"
    WireEncoding.Podbuf -> "PodbufCodec"
}

/** How the face's prose names [encoding]: `FlatBuffers`, as the Rust tables' docs do, `proto3` and `podbuf`. */
private fun prose(encoding: WireEncoding): String = when (encoding) {
    WireEncoding.FlatBuffers -> "FlatBuffers"
    WireEncoding.Proto3 -> "proto3"
    WireEncoding.Podbuf -> "podbuf"
}

/** The chunk bound of a byte or text stream whose member has no limit of its own: `CALL_CEILING`. */
private const val CALL_STREAM_LIMIT = 16_128

/** The shortest limit of a byte or text stream, which must hold a whole UTF-8 character. */
private const val SHORTEST_RAW_LIMIT = 4
private val SIGNAL_WRITER = ClassName("$RT.port", "SignalWriter")
private val EVENT_SOURCE = ClassName("$RT.port", "EventSource")
private val EVENT_SINK = ClassName("$RT.port", "EventSink")
private val CALLER = ClassName("$RT.port", "Caller")
private val HANDLER = ClassName("$RT.port", "Handler")
private val CORRELATION = ClassName("$RT.port", "Correlation")
private val CLAIM_ID = ClassName("$RT.port", "ClaimId")
private val READ_ERROR = ClassName("$RT.port", "ReadError")
private val SEND_ERROR = ClassName("$RT.port", "SendError")
private val SETTLE_ERROR = ClassName("$RT.port", "SettleError")
private val SETTLE_TOO_LARGE = SETTLE_ERROR.nestedClass("TooLarge")
private val SERVE_ERROR = ClassName("$RT.port", "ServeError")
private val PROVIDER_ERROR = ClassName("$RT.error", "ProviderError")
private val BYTE_BUFFER = ClassName("java.nio", "ByteBuffer")
private val RESULT = ClassName("kotlin", "Result")
private val CLOCK = ClassName("$RT.port", "Clock")
private val WAKEABLE = ClassName("$RT.port", "Wakeable")
private val INTEREST = ClassName("$RT.port", "Interest")
private val CALL_ERROR = ClassName("$RT.error", "CallError")
private val CLIENT_ERROR = ClassName("$RT.error", "ClientError")
private val TIMESTAMP = ClassName("$RT.sample", "Timestamp")
private val WAKER = ClassName("$RT.task", "Waker")
private val BLOCK_ON = MemberName("$RT.task", "blockOn")
private val AWAIT_POLL = MemberName("$RT.coroutines", "awaitPoll")
private val SIGNAL_STATE = ClassName("$RT.coroutines", "SignalState")
private val SIGNAL_STATES = ClassName("$RT.coroutines", "SignalStates")
private val POLL_GRID = ClassName("$RT.coroutines", "PollGrid")
private val COROUTINE_SCOPE = ClassName("kotlinx.coroutines", "CoroutineScope")
private val SUPERVISOR_JOB = MemberName("kotlinx.coroutines", "SupervisorJob")
private val DISPATCHERS = ClassName("kotlinx.coroutines", "Dispatchers")
/** The `Any` methods without parameters, which a signal's client method cannot take the name of. */
private val ANY_METHODS = setOf("hashCode", "toString")
private val RAW_SAMPLE = ClassName("$RT.port", "RawSample")
private val MUTEX = ClassName("kotlinx.coroutines.sync", "Mutex")
private val WITH_LOCK = MemberName("kotlinx.coroutines.sync", "withLock")
private val TIME_DURATION = ClassName("kotlin.time", "Duration")
private val TIME_SOURCE = ClassName("kotlin.time", "TimeSource")
private val VALUE_TIME_MARK = TIME_SOURCE.nestedClass("Monotonic").nestedClass("ValueTimeMark")

/**
 * What [FacesEmitter.emit] produced: the file, or nothing; the interfaces it
 * skipped, as warnings; and the package-level names the faced ones take.
 */
class EmittedFaces internal constructor(
    val path: String,
    val text: String?,
    val errors: List<String>,
    val warnings: List<String>,
    val claims: List<Claim> = emptyList(),
    internal val attachOutputs: Map<Int, AttachOutput> = emptyMap(),
)

internal class AttachOutput(val descriptor: ClassName, val publisher: TypeSpec?, val client: TypeSpec?)

/**
 * `Faces.kt`: the interaction face of every interface shape (declared, or a
 * service's inline shape) of the package (docs/design.md §5, ADR-0023), the
 * Rust face of the pinned release spelled in Kotlin. Per interface: the
 * descriptor object and one descriptor
 * per interaction; `<Iface>Publisher<W>`; `<Iface>Provider`; and the clients,
 * bound to exactly the ports their kinds need (RA-19). An interface that waits
 * — an event, a command or a query — gets the blocking `<Iface>Client`, the
 * suspending `<Iface>AsyncClient`, and, with a call, `serve` and `serveAsync`
 * on its descriptor, all over the internal poll face `<Iface>PollClient`, one
 * internal `<Iface><Member>Call` per call and the descriptor's internal
 * `dispatch`, with the Rust settlement table; a signal-only interface gets
 * one plain `<Iface>Client`. An `internal` interface gets its descriptors,
 * `internal`, and no face, as the Rust backend gives it none
 * (driftsys/ridl#832). A shape with no supported face interaction also keeps
 * its descriptors but gets no face (`hasFace`). An interface the face cannot
 * carry is skipped with a warning naming why; the names a faced
 * interface takes are its claims, which the generator checks with every other
 * file's.
 */
class FacesEmitter internal constructor(
    private val model: Model,
    private val options: Options,
    private val links: Links = Links(model, options.kotlinPackage),
) {
    private val pkg = options.kotlinPackage
    private val file = FileSpec.builder(pkg, "Faces").jvmName("Faces")
    private val wires = Wires(model, pkg)
    private val inits = Inits(model, pkg, wires)
    private val warnings = mutableListOf<String>()

    /**
     * The encodings the package carries a codec for, FlatBuffers, proto3 then
     * podbuf, as the Rust backend orders its size tables, whatever the
     * manifest's order.
     */
    private val carried = WireEncoding.entries.filter { it in options.encodings }

    /**
     * Whether the package carries one encoding: the face then names that
     * encoding's codec objects directly, the shape of a FlatBuffers-only face
     * since before podbuf. With several, each use picks the codec of its
     * port's encoding (docs/design.md §5).
     */
    private val single = carried.size == 1

    /**
     * Whether the package carries every encoding: a `when` over the port's
     * encoding then has an arm per entry of the runtime's `Encoding`, which
     * `WireEncoding` mirrors, and no `else`, which Kotlin warns is redundant.
     */
    private val every = carried.size == WireEncoding.entries.size

    /** Whether any interface has a face, not its descriptors alone: the file then needs the shared helpers. */
    private var faces = false

    /** Whether any interface faced has an event, a command or a query: the file then needs the wait helpers. */
    private var waits = false

    /** Whether any interface faced has a command or a query: the file then needs the call helpers. */
    private var calls = false

    /** Whether any interface faced has a signal: the file then needs the signal helper. */
    private var sampled = false

    /** The top-level types of the interfaces faced so far, and what each is generated for. */
    private val claims = mutableListOf<Claim>()

    /**
     * The interfaces [emit] gives a descriptor or a face. The doc links
     * read these before any file is written, so this emitter is spent after it.
     */
    internal fun interfaceOutputs(): InterfaceOutputs {
        val described = mutableSetOf<Int>()
        val faced = mutableSetOf<Int>()
        for ((index, iface) in model.interfacesList.withIndex()) {
            val shape = model.shapeName(iface) ?: continue
            try {
                if (Face(iface, shape, mutableListOf(), mutableListOf(), Extensions()).emit()) faced += index
                described += index
            } catch (_: Refusal) {
                // A refused shape emits neither a descriptor nor a face.
            }
        }
        return InterfaceOutputs(described, faced)
    }

    /**
     * The declared names of [iface]'s signals whose client method, a function without parameters, has the
     * signature of an `Any` method: it would return a `Sample`, not the `Int` or `String` `Any` declares.
     */
    private fun anyMethodClashes(iface: Interface): List<Spellings> = iface.slotsList
        .filter { it.hasInteraction() && it.interaction.hasSignal() && it.interaction.streamsCount == 0 }
        .map { it.interaction.name }
        .filter { it.camelMethod() in ANY_METHODS }

    private fun Spellings.camelMethod(): String = camel.replaceFirstChar(Char::lowercaseChar)

    fun emit(): EmittedFaces {
        val path = pkg.replace('.', '/') + "/Faces.kt"
        // A malformed catalog hash refuses the whole model, as the Rust backend
        // refuses it (driftsys/ridl#378): inside the per-interface walk below it
        // would only skip each interface. The hash is read, never computed.
        val hash = model.catalog.hash.size()
        if (hash != CATALOG_HASH_SIZE) {
            return EmittedFaces(path, null, listOf("$PLUGIN: malformed codegen model: `Catalog.hash` is $hash bytes, not $CATALOG_HASH_SIZE"), emptyList())
        }
        val attachOutputs = mutableMapOf<Int, AttachOutput>()
        val errors = mutableListOf<String>()
        for ((index, iface) in model.interfacesList.withIndex()) {
            val shape = model.shapeName(iface)
            if (shape == null) {
                warnings += "$PLUGIN: service shape `${iface.service.dotted}` has no generated descriptor or face: the host predates ridl 0.24.0"
                continue
            }
            val clashes = anyMethodClashes(iface)
            errors += clashes.map { member ->
                "$PLUGIN: signal `${member.declared}` of ${shape.kind} `${model.name.dotted}.${shape.spellings.declared}` is generated as a client method " +
                    "with the signature of `Any.${member.camelMethod()}()`, which the consumer's Kotlin build rejects; rename it"
            }
            if (clashes.isNotEmpty()) continue
            val types = mutableListOf<TypeSpec>()
            val own = mutableListOf<Claim>()
            val extensions = Extensions()
            try {
                Face(iface, shape, types, own, extensions).emit()
            } catch (refusal: Refusal) {
                warnings += "$PLUGIN: ${shape.kind} `${model.name.dotted}.${shape.spellings.declared}` has no generated " +
                    "face: ${refusal.message}"
                continue
            }
            val name = shape.spellings.camel
            attachOutputs[index] = AttachOutput(
                ClassName(pkg, name),
                types.find { it.name == "${name}Publisher" },
                types.find { it.name == "${name}Client" },
            )
            types.forEach(file::addType)
            claims += own
            extensions.functions.forEach(file::addFunction)
            extensions.properties.forEach(file::addProperty)
        }
        if (claims.isEmpty()) return EmittedFaces(path, null, errors, warnings, claims)
        if (faces) addHelpers()
        if (waits) addWaitHelpers()
        if (calls) addCallHelpers()
        if (sampled) addSignalHelpers()
        // A deprecated payload is still carried, as Rust carries it under `#[allow(deprecated)]`.
        if (model.reachesDeprecated()) file.addAnnotation(AnnotationSpec.builder(Suppress::class).addMember("%S", "DEPRECATION").build())
        file.addFileComment("Generated by %L from `%L`. Do not edit.", PLUGIN, model.name.dotted)
        return EmittedFaces(path, file.build().toString(), errors, warnings, claims, attachOutputs)
    }

    /** The file-private helpers every face of the file shares. */
    private fun addHelpers() {
        val t = TypeVariableName("T")
        val v = TypeVariableName("V")
        val codec = PAYLOAD.parameterizedBy(t, v)
        file.addFunction(
            FunSpec.builder("encoded").addModifiers(KModifier.PRIVATE).addTypeVariable(t).addTypeVariable(v)
                .addParameter("codec", codec).addParameter("value", t).returns(BYTE_BUFFER)
                .addStatement("val out = %T.allocate(codec.maxSize)", BYTE_BUFFER)
                .addStatement("codec.encode(value, out)")
                .addStatement("out.flip()")
                .addStatement("return out")
                .build(),
        )
        file.addFunction(
            FunSpec.builder("checked").addModifiers(KModifier.PRIVATE).addTypeVariable(t).addTypeVariable(v)
                .addKdoc("[buf] verified and decoded, or the [%T] the binding detected.", DETECTION)
                .addParameter("codec", codec).addParameter("buf", BYTE_BUFFER).returns(RESULT.parameterizedBy(t))
                .beginControlFlow("return try")
                .addStatement("%T.success(codec.decode(codec.verify(buf)))", RESULT)
                .nextControlFlow("catch (e: %T)", VERIFY_ERROR)
                .addStatement("%T.failure(detection(e))", RESULT)
                .endControlFlow()
                .build(),
        )
        file.addFunction(
            FunSpec.builder("detection").addModifiers(KModifier.PRIVATE)
                .addParameter("error", VERIFY_ERROR).returns(DETECTION)
                .addStatement(
                    "return if (error is %T.Contract) %T.InvalidValue(error.violation) else %T.Corrupt",
                    VERIFY_ERROR, DETECTION, DETECTION,
                )
                .build(),
        )
        file.addFunction(
            FunSpec.builder("callOutcome").addModifiers(KModifier.PRIVATE).addTypeVariable(t).addTypeVariable(v)
                .addKdoc("[buf] verified and decoded, or the call error it settles or is read as.")
                .addParameter("codec", codec).addParameter("buf", BYTE_BUFFER).returns(RESULT.parameterizedBy(t))
                .beginControlFlow("return try")
                .addStatement("%T.success(codec.decode(codec.verify(buf)))", RESULT)
                .nextControlFlow("catch (e: %T)", VERIFY_ERROR)
                .addStatement(
                    "%T.failure(if (e is %T.Contract) %T.InvalidValue(e.violation) else %T.Corrupt)",
                    RESULT, VERIFY_ERROR, CONTRACT, TRANSPORT,
                )
                .endControlFlow()
                .build(),
        )
        file.addFunction(
            FunSpec.builder("settle").addModifiers(KModifier.PRIVATE)
                .addKdoc("Settles [claim]: `true` when the handler accepted the settlement, `false` when it threw.")
                .addParameter("handler", HANDLER).addParameter("claim", CLAIM_ID)
                .addParameter("outcome", RESULT.parameterizedBy(BYTE_BUFFER)).returns(BOOLEAN)
                .beginControlFlow("return try")
                .addStatement("handler.settle(claim, outcome)")
                .addStatement("true")
                .nextControlFlow("catch (_: %T)", SETTLE_ERROR)
                .addStatement("false")
                .endControlFlow()
                .build(),
        )
        file.addFunction(
            FunSpec.builder("settleReply").addModifiers(KModifier.PRIVATE)
                .addKdoc(
                    "Settles [claim] with a query's [reply]: `true` when the handler accepted the last settlement. A reply " +
                        "refused as too large leaves the claim settleable and nothing else holds it, so it settles again " +
                        "with `Transport.Corrupt`, what `ridl-transport-ws` answers (driftsys/ridl#1260, ADR-0030). Any " +
                        "other refusal is left to the handler.",
                )
                .addParameter("handler", HANDLER).addParameter("claim", CLAIM_ID)
                .addParameter("reply", BYTE_BUFFER).returns(BOOLEAN)
                .beginControlFlow("return try")
                .addStatement("handler.settle(claim, %T.success(reply))", RESULT)
                .addStatement("true")
                .nextControlFlow("catch (_: %T)", SETTLE_TOO_LARGE)
                .addStatement("settle(handler, claim, %T.failure(%T.Corrupt))", RESULT, TRANSPORT)
                .nextControlFlow("catch (_: %T)", SETTLE_ERROR)
                .addStatement("false")
                .endControlFlow()
                .build(),
        )
    }

    private fun addSignalHelpers() {
        val t = TypeVariableName("T")
        val v = TypeVariableName("V")
        file.addFunction(
            FunSpec.builder("sampled").addModifiers(KModifier.PRIVATE).addTypeVariable(t).addTypeVariable(v)
                .addKdoc(
                    "The sample of [signal] a read copied into [buf], with the provenance, freshness and envelope the " +
                        "runtime resolved. A channel with no value under `Init` or `Invalid` holds its init value; the last " +
                        "good value under `Invalid` is decoded as it is; bytes that fail their check here, none under `Live` " +
                        "included, read as the init value under `Provenance.Invalid` with what was detected.",
                )
                .addParameter("codec", PAYLOAD.parameterizedBy(t, v)).addParameter("signal", SIGNAL.parameterizedBy(t))
                .addParameter("raw", RAW_SAMPLE).addParameter("buf", BYTE_BUFFER).returns(SAMPLE.parameterizedBy(t))
                .beginControlFlow(
                    "if (raw.len == 0 && (raw.provenance == %T.Init || raw.provenance is %T.Invalid))",
                    PROVENANCE, PROVENANCE,
                )
                .addStatement("return %T(signal.init(), raw.provenance, raw.freshness, raw.envelope)", SAMPLE)
                .endControlFlow()
                .addStatement("buf.flip()")
                .addStatement("return checked(codec, buf).fold(")
                .addStatement("  { %T(it, raw.provenance, raw.freshness, raw.envelope) },", SAMPLE)
                .addStatement(
                    "  { %T(signal.init(), %T.Invalid(%T.Detected(it as %T)), raw.freshness, raw.envelope) },",
                    SAMPLE, PROVENANCE, CAUSE, DETECTION,
                )
                .addStatement(")")
                .build(),
        )
    }

    private fun addWaitHelpers() {
        file.addFunction(
            FunSpec.builder("deadline").addModifiers(KModifier.PRIVATE)
                .addKdoc("The wall-clock point [timeout] after now, or `null` for no bound.")
                .addParameter("timeout", TIME_DURATION.copy(nullable = true)).returns(VALUE_TIME_MARK.copy(nullable = true))
                .addStatement("return timeout?.let { %T.Monotonic.markNow() + it }", TIME_SOURCE)
                .build(),
        )
    }

    private fun addCallHelpers() {
        val t = TypeVariableName("T")
        val v = TypeVariableName("V")
        file.addFunction(
            FunSpec.builder("request").addModifiers(KModifier.PRIVATE).addTypeVariable(t).addTypeVariable(v)
                .addKdoc("[value] encoded, or `ClientError.Send(SendError.Contract(Contract.PreconditionFailed))` when its `require` failed: nothing is sent.")
                .addParameter("allowed", BOOLEAN).addParameter("codec", PAYLOAD.parameterizedBy(t, v)).addParameter("value", t)
                .returns(BYTE_BUFFER)
                .beginControlFlow("if (!allowed)")
                .addStatement("throw %T.Send(%T.Contract(%T.PreconditionFailed))", CLIENT_ERROR, SEND_ERROR, CONTRACT)
                .endControlFlow()
                .addStatement("return encoded(codec, value)")
                .build(),
        )
        file.addFunction(
            FunSpec.builder("deadlineAfter").addModifiers(KModifier.PRIVATE)
                .addKdoc("[now] plus [max], saturating at the largest timestamp.")
                .addParameter("now", TIMESTAMP).addParameter("max", DURATION).returns(TIMESTAMP)
                .addStatement("return %T(if (%T.MAX_VALUE - max.micros < now.micros) %T.MAX_VALUE else now.micros + max.micros)", TIMESTAMP, LONG, LONG)
                .build(),
        )
        file.addType(interactionCall())
    }

    private fun interactionCall(): TypeSpec {
        val p = TypeVariableName("P", listOf(CALLER, CLOCK, WAKEABLE, ENCODED))
        val t = TypeVariableName("T", ANY)
        val correlationOrNull = CORRELATION.copy(nullable = true)
        return TypeSpec.classBuilder(INTERACTION_CALL).addModifiers(KModifier.INTERNAL, KModifier.ABSTRACT)
            .addKdoc(
                "One command or query in flight: the counterpart of the Rust named future. It is sent when it is " +
                    "created; `SendError.Busy` leaves it unsent, to retry on a later poll. Each [poll] registers " +
                    "its interest, reads the port once and returns: `null` while waiting, the outcome, or a thrown " +
                    "`ClientError`. Past its deadline, the port's `now()` plus the member's `max`, an unsent call " +
                    "throws `Send(Busy)` and a sent one is forgotten and throws `Call(Undelivered)` for a command or " +
                    "`Call(Timeout)` for a query. A call that finished forgets itself, and polling it again throws " +
                    "`IllegalStateException`.",
            )
            .addTypeVariable(p).addTypeVariable(t)
            .primaryConstructor(
                FunSpec.constructorBuilder()
                    .addParameter("port", p).addParameter("iface", INTERFACE_NO).addParameter("ord", ORDINAL)
                    .addParameter("query", BOOLEAN).addParameter("args", BYTE_BUFFER)
                    .addParameter("max", DURATION.copy(nullable = true)).build(),
            )
            .addProperty(PropertySpec.builder("port", p, KModifier.PROTECTED).initializer("port").build())
            .addProperty(PropertySpec.builder("query", BOOLEAN, KModifier.PRIVATE).initializer("query").build())
            // No trace context yet: the face passes `null`, as the Rust face
            // passes `None`, until driftsys/ridl#754 has it call the hook.
            .addProperty(
                PropertySpec.builder("send", LambdaTypeName.get(returnType = CORRELATION), KModifier.PRIVATE)
                    .initializer("if (query) { { port.query(iface, ord, args, null) } } else { { port.command(iface, ord, args, null) } }")
                    .build(),
            )
            .addProperty(
                PropertySpec.builder("deadline", TIMESTAMP.copy(nullable = true), KModifier.PRIVATE)
                    .initializer("max?.let { deadlineAfter(port.now(), it) }").build(),
            )
            .addProperty(PropertySpec.builder("correlation", correlationOrNull, KModifier.PRIVATE).mutable().initializer("null").build())
            .addProperty(PropertySpec.builder("done", BOOLEAN, KModifier.PRIVATE).mutable().initializer("false").build())
            .addInitializerBlock(CodeBlock.of("trySend()\n"))
            .addFunction(
                FunSpec.builder("read").addModifiers(KModifier.PROTECTED, KModifier.ABSTRACT)
                    .addKdoc("The outcome of the call sent under [c], or `null` while it is not known; throws `ClientError` for a failed one.")
                    .addParameter("c", CORRELATION).returns(t.copy(nullable = true)).build(),
            )
            .addFunction(FunSpec.builder("sent").returns(BOOLEAN).addStatement("return correlation != null").build())
            .addFunction(
                FunSpec.builder("poll").addParameter("waker", WAKER).returns(t.copy(nullable = true))
                    .addStatement("check(!done) { %S }", "a call that finished is polled again")
                    .beginControlFlow("if (correlation == null)")
                    .addStatement("port.wakeOn(%T.Slot, waker)", INTEREST)
                    .beginControlFlow("if (!trySend())")
                    .beginControlFlow("if (expired())")
                    .addStatement("done = true")
                    .addStatement("throw %T.Send(%T.Busy)", CLIENT_ERROR, SEND_ERROR)
                    .endControlFlow()
                    .addStatement("return null")
                    .endControlFlow()
                    .endControlFlow()
                    .addStatement("val c = correlation!!")
                    .addStatement("port.wakeOn(%T.Outcome(c), waker)", INTEREST)
                    .addStatement("val result = try { read(c) } catch (e: %T) { finish(c); throw e }", CLIENT_ERROR)
                    .beginControlFlow("if (result != null)")
                    .addStatement("finish(c)")
                    .addStatement("return result")
                    .endControlFlow()
                    .beginControlFlow("if (expired())")
                    .addStatement("finish(c)")
                    .addStatement("throw %T.Call(if (query) %T.Timeout else %T.Undelivered)", CLIENT_ERROR, TRANSPORT, TRANSPORT)
                    .endControlFlow()
                    .addStatement("return null")
                    .build(),
            )
            .addFunction(
                FunSpec.builder("cancel")
                    .addKdoc("Forgets a sent call that has no outcome yet, once; a call that finished is left alone.")
                    .beginControlFlow("if (!done)")
                    .addStatement("done = true")
                    .addStatement("correlation?.let { port.forget(it) }")
                    .endControlFlow()
                    .build(),
            )
            .addFunction(
                FunSpec.builder("block").addParameter("timeout", TIME_DURATION.copy(nullable = true)).returns(t)
                    .addKdoc("Waits for the outcome on this thread, at most [timeout]; when it passes, cancels the call and throws what the call's state says.")
                    .addStatement("val result = %M(deadline(timeout)) { poll(it) }", BLOCK_ON)
                    .beginControlFlow("if (result != null)")
                    .addStatement("return result")
                    .endControlFlow()
                    .addStatement("val wasSent = sent()")
                    .addStatement("cancel()")
                    .addStatement(
                        "throw if (wasSent) %T.Call(if (query) %T.Timeout else %T.Undelivered) else %T.Send(%T.Busy)",
                        CLIENT_ERROR, TRANSPORT, TRANSPORT, CLIENT_ERROR, SEND_ERROR,
                    )
                    .build(),
            )
            .addFunction(
                FunSpec.builder("await").addModifiers(KModifier.SUSPEND).returns(t)
                    .addKdoc("Suspends until the outcome; a cancelled coroutine cancels the call.")
                    .addStatement("return %M(::cancel, ::poll)", AWAIT_POLL)
                    .build(),
            )
            .addFunction(
                FunSpec.builder("trySend").addModifiers(KModifier.PRIVATE).returns(BOOLEAN)
                    .beginControlFlow("return try")
                    .addStatement("correlation = send()")
                    .addStatement("true")
                    .nextControlFlow("catch (e: %T)", SEND_ERROR)
                    .beginControlFlow("if (e != %T.Busy)", SEND_ERROR)
                    .addStatement("done = true")
                    .addStatement("throw %T.Send(e)", CLIENT_ERROR)
                    .endControlFlow()
                    .addStatement("false")
                    .endControlFlow()
                    .build(),
            )
            .addFunction(
                FunSpec.builder("expired").addModifiers(KModifier.PRIVATE).returns(BOOLEAN)
                    .addStatement("val at = deadline ?: return false")
                    .addStatement("return port.now() > at")
                    .build(),
            )
            .addFunction(
                FunSpec.builder("finish").addModifiers(KModifier.PRIVATE).addParameter("c", CORRELATION)
                    .addStatement("done = true")
                    .addStatement("port.forget(c)")
                    .build(),
            )
            .build()
    }

    /** The top-level extensions one face adds to the file: its fixed and derived operations. */
    private class Extensions {
        val functions = mutableListOf<FunSpec>()
        val properties = mutableListOf<PropertySpec>()
    }

    /** One interaction the face carries, with the names and types the emitter needs for it. */
    private class Member(
        val ordinal: Int,
        val interaction: Interaction,
        val descriptor: ClassName,
    ) {
        val declared: String get() = interaction.name.declared
        val camel: String get() = interaction.name.camel
        val method: String get() = camel.replaceFirstChar(Char::lowercaseChar)
    }

    /**
     * A payload the face sends or receives: a declared named type, or a
     * struct the lowering induced for a call's parameter list or a query's
     * reply (driftsys/ridl#713). [ref] is the declared type's reference, and
     * `null` for an induced struct; [typeName] is what the member's
     * `PayloadInfo` names, the reference as written or the induced name.
     */
    private class Named(val type: ClassName, val typeName: String, val ref: TypeRef?) {
        /** Its codec object in [encoding], in the package that declares it: `<Type>Codec`, `<Type>Proto3Codec` or `<Type>PodbufCodec`. */
        fun codec(encoding: WireEncoding): ClassName = ClassName(type.packageName, type.simpleName + codecSuffix(encoding))
    }

    private fun declared(ref: TypeRef): Named {
        val (owner, declaration) = wires.declarationOf(ref)
        return Named(ClassName(owner, declaration.name.camel), ref.reference, ref)
    }

    /**
     * The struct induced at `Model.tuples[index]`, whose payload states are
     * [sizes]. Each carried encoding's codec gives it a codec only when it is
     * bounded there, so an interface that sends it unbounded in one is
     * skipped, in the words of Rust's `induced_name` and in its order:
     * FlatBuffers, proto3, podbuf.
     */
    private fun induced(index: Int, sizes: PayloadSizes): Named {
        val name = model.getTuples(index).name.rust
        if (name.isEmpty()) refuse("an induced call struct has no name")
        if (WireEncoding.FlatBuffers in carried) {
            val bounded = model.flatbuffers.rootsList.any { it.hasTuple() && it.tuple == index && it.hasMaxSize() }
            if (!bounded) refuse("`${model.name.dotted}.$name` has no finite FlatBuffers bound")
        }
        if (WireEncoding.Proto3 in carried) {
            proto3Unbounded(if (sizes.hasProto3()) sizes.proto3 else null)
                ?.let { refuse("`${model.name.dotted}.$name` has no finite proto3 bound: $it") }
        }
        if (WireEncoding.Podbuf in carried && !(sizes.hasPodbuf() && sizes.podbuf.stateCase == SizeState.StateCase.BOUNDED)) {
            refuse(
                "`${model.name.dotted}.$name` has no finite podbuf bound: its largest buffer does not fit a u32 offset, " +
                    "or an array or map of it passes a descriptor limit",
            )
        }
        return Named(ClassName(pkg, name), name, null)
    }

    /**
     * The one argument of a call method: the declared parameter, sent as it
     * is, or `args`, the induced struct whose fields are the parameters.
     */
    private class Argument(val name: String, val param: Param?, val payload: Named)

    private inner class Face(
        private val iface: Interface,
        private val shape: ShapeName,
        private val types: MutableList<TypeSpec>,
        private val claims: MutableList<Claim>,
        private val extensions: Extensions,
    ) {
        private val name = shape.spellings.camel
        private val declaredName = shape.spellings.declared
        private val subject = "${shape.kind} `$declaredName`"
        private val self = ClassName(pkg, name)
        private val internal = iface.visibility == Visibility.VISIBILITY_INTERNAL
        private val members = iface.slotsList.filter { it.hasInteraction() }.map { slot ->
            Member(slot.ordinal, slot.interaction, ClassName(pkg, name + slot.interaction.name.camel))
        }

        // A member with a stream is not a plain call (#105), which would send it without its stream. Since ridl 0.15 such
        // a member has a request, so `streams` alone says so. It keeps its descriptor and its size rows either way.
        private val faced = members.filter { it.interaction.streamsCount == 0 }
        /**
         * The members with a stream the face carries, as the Rust face's
         * `supported_stream_reply`, `_command` and `_query` name them: every
         * other stream member stays out, a member with several stream
         * parameters first (driftsys/ridl#1224).
         */
        private val streamed = members.filter { streamShape(it) != null }
        private val signals = faced.filter { it.interaction.hasSignal() }
        private val events = faced.filter { it.interaction.hasEvent() }
        private val commands = faced.filter { it.interaction.hasCommand() }
        private val queries = faced.filter { it.interaction.hasQuery() }
        private val waits = events.isNotEmpty() || commands.isNotEmpty() || queries.isNotEmpty() || streamed.isNotEmpty()
        private val hasFace = !internal && (waits || signals.isNotEmpty())

        /**
         * What `sizes`, `codec` and `replyCodec` throw for an encoding the
         * package carries no codec for, which [encoding] reads, as a `%P`
         * template.
         */
        private fun noCodec(encoding: String = "encoding"): String =
            "$subject has no \${$encoding.encodingName} codec: its package carries " +
                if (single) "${carried.single().key} only" else carried.joinToString(" and ") { it.key }

        /**
         * [payload]'s codec on a port whose encoding [encoding] reads: the one
         * codec object when the package carries one encoding; with several,
         * [descriptor]'s [function] picks it, or, for a stream's element, which
         * no descriptor holds, a `when` over the carried encodings.
         */
        private fun codecOn(payload: Named, encoding: String, descriptor: ClassName?, function: String = "codec"): CodeBlock {
            if (single) return CodeBlock.of("%T", payload.codec(carried.single()))
            if (descriptor != null) return CodeBlock.of("%T.%N(%L)", descriptor, function, encoding)
            val choice = CodeBlock.builder().add("when (%L) {\n", encoding).indent()
            for (e in carried) choice.add("%T.%L -> %T\n", ENCODING, e.name, payload.codec(e))
            if (!every) choice.add("else -> throw IllegalArgumentException(%P)\n", noCodec(encoding))
            return choice.unindent().add("}").build()
        }

        /** The descriptor's private size table in [encoding]: `FLATBUFFERS_SIZES`, `PROTO3_SIZES`, `PODBUF_SIZES`. */
        private fun sizesName(encoding: WireEncoding): String = "${encoding.name.uppercase()}_SIZES"

        /**
         * The body of a function that returns, for the encoding [subject]
         * names, the one of [values] at that encoding's place in [carried],
         * and throws `IllegalArgumentException` for any other there is.
         */
        private fun pick(subject: String, values: List<CodeBlock>): CodeBlock {
            val code = CodeBlock.builder().beginControlFlow("return when (%L)", subject)
            carried.zip(values).forEach { (encoding, value) -> code.addStatement("%T.%L -> %L", ENCODING, encoding.name, value) }
            if (!every) code.addStatement("else -> throw IllegalArgumentException(%P)", noCodec(subject))
            return code.endControlFlow().build()
        }

        private fun named(payload: Payload?, what: String): Named {
            if (payload == null || !payload.hasType()) refuse("$what must be a single named type")
            if (WireEncoding.FlatBuffers in carried && !payload.hasFlatbuffersMaxSize()) {
                refuse("$what `${payload.type.reference}` has no FlatBuffers bound")
            }
            // Kotlin's own: the Rust face checks only an induced tuple's proto3
            // and podbuf bounds. For a type of this package that encoding's codec
            // has already refused the package, so only a payload from another
            // package gets here.
            if (WireEncoding.Proto3 in carried && proto3Unbounded(if (payload.sizes.hasProto3()) payload.sizes.proto3 else null) != null) {
                refuse("$what `${payload.type.reference}` has no proto3 bound")
            }
            val podbuf = payload.sizes.podbuf
            if (WireEncoding.Podbuf in carried && !(payload.sizes.hasPodbuf() && podbuf.stateCase == SizeState.StateCase.BOUNDED)) {
                refuse("$what `${payload.type.reference}` has no podbuf bound")
            }
            return declared(payload.type)
        }

        /**
         * The KDoc of an item a user calls or implements for [m] (ADR-0028
         * decision 6): the interaction's doc text, [sentence], its rules and
         * tags, and the `@param` of [param].
         */
        private fun memberDoc(m: Member, sentence: String, param: Param? = null): String =
            links.kdoc(DocParts.of(m.interaction), sentence, listOfNotNull(param?.let { it.name.property to DocParts.of(it) }))

        /** [memberDoc] for a call method, whose one argument is [argument]. */
        private fun memberDoc(m: Member, sentence: String, argument: Argument): String {
            if (argument.param != null) return memberDoc(m, sentence, argument.param)
            val params = if (m.interaction.hasCommand()) m.interaction.command.paramsList else m.interaction.query.paramsList
            return links.kdoc(DocParts.of(m.interaction), sentence, fields = params.map { it.name.property to DocParts.of(it) })
        }

        private fun kind(m: Member): String = if (m.interaction.hasQuery()) "query" else "command"

        private fun signalPayload(m: Member) = named(m.interaction.signal.payload, "signal `${m.declared}`'s payload")
        private fun eventPayload(m: Member) = named(m.interaction.event.payload, "event `${m.declared}`'s payload")

        /**
         * The call's argument: the single declared named parameter, or the
         * struct the lowering induced for every other parameter list, none
         * included (driftsys/ridl#713), which leaves out a stream parameter. A
         * stream parameter sits beside the argument, so the struct's name gives
         * way to one named `args`. Refused only for a parameter no struct field holds: one with no
         * declared type, or a stream in a model that induced nothing.
         */
        private fun argument(m: Member): Argument {
            val command = m.interaction.command
            val query = m.interaction.query
            val isCommand = m.interaction.hasCommand()
            val params = if (isCommand) command.paramsList else query.paramsList
            if (if (isCommand) command.hasRequest() else query.hasRequest()) {
                val request = if (isCommand) command.request else query.request
                val param = params.first { !it.type.hasStream() }
                return Argument(param.name.property, param, named(request, "interaction `${m.declared}`'s parameter"))
            }
            if (if (isCommand) command.hasRequestTuple() else query.hasRequestTuple()) {
                val name = if (params.any { it.type.hasStream() && it.name.property == "args" }) "request" else "args"
                return Argument(
                    name,
                    null,
                    if (isCommand) induced(command.requestTuple.index, command.requestSizes) else induced(query.requestTuple.index, query.requestSizes),
                )
            }
            if (params.any { !it.hasType() }) refuse("interaction `${m.declared}` declares a parameter with no type")
            refuse("interaction `${m.declared}` declares a stream parameter, which has no payload type")
        }

        /**
         * The query's reply: the declared named type, or the struct the
         * lowering induced for a tuple reply or for no declared return type.
         * A fallible `T | E` reply induces nothing and is refused.
         */
        private fun reply(m: Member): Named {
            val query = m.interaction.query
            if (query.hasReplyPayload()) return named(query.replyPayload, "query `${m.declared}`'s reply")
            if (query.hasReplyTuple()) return induced(query.replyTuple.index, query.replySizes)
            if (query.reply.hasValue()) refuse("query `${m.declared}`'s reply must be a named type or a tuple")
            refuse("query `${m.declared}`'s reply is a fallible `T | E`, which the face does not carry")
        }

        /** How the face carries [m]'s streams, or `null` when it has none or a form the face does not carry. */
        private fun streamShape(m: Member): StreamShapeKind? = streamShape(m.interaction)

        private fun replyStream(m: Member): StreamShape = m.interaction.streamsList.first { it.no == 0 }

        private fun parameterStream(m: Member): StreamShape = m.interaction.streamsList.first { it.no == 1 }

        /** The Kotlin type of one value of [stream]: its element, or a run of bytes or text. */
        private fun streamValue(stream: StreamShape): TypeName = when (stream.form) {
            StreamForm.STREAM_FORM_BYTES -> BYTE_ARRAY
            StreamForm.STREAM_FORM_TEXT -> STRING
            else -> declared(stream.element).type
        }

        /**
         * The `StreamChunks` of [stream] on [m], over a port whose encoding
         * [encoding] reads: a byte or text stream's chunk is bounded by the
         * member's limit.
         */
        private fun chunks(m: Member, stream: StreamShape, encoding: String): CodeBlock {
            val limit = if (m.interaction.hasLimit()) m.interaction.limit else CALL_STREAM_LIMIT
            return when (stream.form) {
                StreamForm.STREAM_FORM_ELEMENTS -> CodeBlock.of("%M(%L)", ELEMENT_CHUNKS, codecOn(declared(stream.element), encoding, null))
                else -> {
                    if (limit < SHORTEST_RAW_LIMIT) refuse("byte or text stream member `${m.declared}` has limit $limit, below $SHORTEST_RAW_LIMIT")
                    CodeBlock.of("%M(%L)", if (stream.form == StreamForm.STREAM_FORM_BYTES) BYTE_CHUNKS else TEXT_CHUNKS, limit)
                }
            }
        }

        /** The name of [m]'s stream parameter: a Kotlin parameter beside its argument. */
        private fun streamParameter(m: Member): String {
            val params = if (m.interaction.hasCommand()) m.interaction.command.paramsList else m.interaction.query.paramsList
            return params.first { it.type.hasStream() }.name.property
        }

        /** What a call's rows name: its argument, then a query's reply, which a streamed reply does not have. */
        private fun callPayloads(m: Member): List<Named> {
            val streamedReply = m.interaction.streamsList.any { it.no == 0 }
            return if (m.interaction.hasCommand() || streamedReply) listOf(argument(m).payload) else listOf(argument(m).payload, reply(m))
        }

        fun emit(): Boolean {
            add(descriptor(), "the descriptor of $subject")
            members.forEachIndexed { row, m ->
                add(interaction(m, row), "the descriptor of member `${m.declared}` of $subject")
            }
            if (!hasFace) return false
            val hasCalls = commands.isNotEmpty() || queries.isNotEmpty() || streamed.isNotEmpty()
            for (m in commands + queries) add(call(m), "the call of member `${m.declared}` of $subject")
            if (waits) {
                // An interface of stream members alone has nothing a poll or blocking client carries.
                if (events.isNotEmpty() || commands.isNotEmpty() || queries.isNotEmpty() || signals.isNotEmpty()) {
                    add(client(ClassName(pkg, "${name}PollClient"), pollFace = true), "the poll client of $subject")
                    add(blockingClient(), "the client of $subject")
                }
                add(asyncClient(), "the async client of $subject")
            } else if (signals.isNotEmpty()) {
                add(client(ClassName(pkg, "${name}Client"), pollFace = false), "the client of $subject")
                add(signalAsyncClient(), "the async client of $subject")
            }
            if (signals.isNotEmpty() || events.isNotEmpty()) add(publisher(), "the publisher of $subject")
            if (hasCalls) add(provider(), "the provider of $subject")
            // Set last: an interface refused above adds nothing to the file, helpers included.
            this@FacesEmitter.faces = true
            if (waits) this@FacesEmitter.waits = true
            if (hasCalls) this@FacesEmitter.calls = true
            if (signals.isNotEmpty()) this@FacesEmitter.sampled = true
            return true
        }

        /** Adds [type] to the face, and claims its name for [source]. `InteractionCall_` is claimed by no one: no ridl name reaches it. */
        private fun add(type: TypeSpec, source: String) {
            types += type
            claims += Claim(type.name!!, source)
        }

        private fun TypeSpec.Builder.visibility(): TypeSpec.Builder = apply { if (internal) addModifiers(KModifier.INTERNAL) }

        // -- the descriptors ---------------------------------------------------

        private fun descriptor(): TypeSpec {
            // The model's hash, copied byte for byte: `emit` refused any other size.
            val hashCode = CodeBlock.of("%T(byteArrayOf(%L))", CATALOG_HASH, model.catalog.hash.toByteArray().joinToString())
            // The model's `Catalog.package`, the name of the unit, as the Rust backend reads it: since ridl 0.7.0 a
            // unit can hold several source packages, so `Model.name` is not the catalog's name.
            val catalogName = model.catalog.`package`
            val calls = members.filter { it.interaction.hasCommand() } + members.filter { it.interaction.hasQuery() }
            val rows = if (members.isEmpty()) CodeBlock.of("emptyList()") else
                CodeBlock.of("listOf(\n%L,\n)", members.map { row(it) }.joinToCode(",\n"))
            val docs = shape.service?.let(DocParts::of) ?: DocParts.of(iface)
            val builder = TypeSpec.objectBuilder(self).visibility()
                .doc(links.kdoc(docs, "The descriptor of $subject."))
                .addSuperinterface(INTERFACE)
                .addProperty(
                    PropertySpec.builder("catalog", CATALOG_REF, KModifier.OVERRIDE)
                        .initializer("%T(%S, %L)", CATALOG_REF, catalogName, hashCode).build(),
                )
                .addProperty(
                    PropertySpec.builder("number", INTERFACE_NO, KModifier.OVERRIDE)
                        .initializer("%T(%Lu)", INTERFACE_NO, iface.number).build(),
                )
                .addProperty(PropertySpec.builder("provisional", BOOLEAN, KModifier.OVERRIDE).initializer("%L", iface.provisional).build())
                .addProperty(PropertySpec.builder("name", STRING, KModifier.OVERRIDE).initializer("%S", declaredName).build())
                .addProperty(
                    PropertySpec.builder("members", LIST.parameterizedBy(MEMBER), KModifier.OVERRIDE)
                        .initializer(rows).build(),
                )
            // One size table per encoding the package carries, FlatBuffers, proto3 then podbuf, as the Rust backend's `Sizes<E>`.
            for (encoding in carried) {
                val callCodecs = calls.flatMap { callPayloads(it) }.map { it.codec(encoding) }.distinct()
                val eventCodecs = events.map { eventPayload(it).codec(encoding) }.distinct()
                builder.addProperty(
                    PropertySpec.builder(sizesName(encoding), SIZES, KModifier.PRIVATE)
                        .addKdoc(
                            "The size table in %L, %L the package carries a codec for, from each codec's `maxSize`.",
                            prose(encoding), if (single) "the one encoding" else "one of the encodings",
                        )
                        .initializer(
                            "%T(\n%T.%L,\nlistOf(%L),\n%L,\n%L,\n)", SIZES, ENCODING, encoding.name,
                            members.map { reservationRow(it, encoding) }.joinToCode(", "), largest(callCodecs), largest(eventCodecs),
                        ).build(),
                )
            }
            val sizes = FunSpec.builder("sizes").addModifiers(KModifier.OVERRIDE).addParameter("encoding", ENCODING).returns(SIZES)
            if (single) {
                val encoding = carried.single()
                sizes.addStatement("require(encoding == %T.%L) { %P }", ENCODING, encoding.name, noCodec())
                    .addStatement("return %L", sizesName(encoding))
            } else {
                sizes.addCode(pick("encoding", carried.map { CodeBlock.of("%L", sizesName(it)) }))
            }
            builder.addFunction(sizes.build())
            if (!hasFace) return builder.build()
            builder.addFunction(checkCatalog()).addFunction(checkEncoding())
            if (signals.isNotEmpty()) builder.addFunction(bindChecks())
            for (m in commands + queries) {
                builder.addType(
                    TypeSpec.classBuilder(correlation(m).simpleName)
                        .addKdoc("Identifies one sent %L `%L` to its caller: returned by its send method, accepted by its own outcome method only.",
                            if (m.interaction.hasCommand()) "command" else "query", m.declared)
                        .addModifiers(KModifier.INTERNAL, KModifier.VALUE).addAnnotation(JvmInline::class)
                        .primaryConstructor(FunSpec.constructorBuilder().addParameter("correlation", CORRELATION).build())
                        .addProperty(PropertySpec.builder("correlation", CORRELATION).initializer("correlation").build())
                        .build(),
                )
            }
            if (events.isNotEmpty()) builder.addType(eventType()).addFunction(takeEvent())
            if (commands.isNotEmpty() || queries.isNotEmpty() || streamed.isNotEmpty()) {
                builder.addProperty(
                    PropertySpec.builder("SERVE_BUDGET", INT, KModifier.PRIVATE, KModifier.CONST).initializer("32")
                        .addKdoc(
                            "The most claims one pass of `serve` and `serveAsync` takes (driftsys/ridl#568). A pass that " +
                                "took this many wakes its own waker, so a coroutine serving a claim stream that never " +
                                "ends lets its dispatcher run other coroutines between passes.",
                        ).build(),
                )
                builder.addFunction(dispatch()).addFunction(claimServed()).addFunction(servePass())
                // A stream needs a coroutine to run in, so an interface that carries one has no blocking `serve`.
                if (streamed.isEmpty()) builder.addFunction(serve())
                builder.addFunction(serveAsync())
            }
            return builder.build()
        }

        /**
         * `checkCatalog`, the descriptor's comparison of a port's catalog with
         * its own (ADR-0023 decision 8): the poll client, the plain client, the
         * publisher, `serve` and `serveAsync` call it once per binding, before
         * they use the port; the blocking and async clients reach it through
         * the poll client they build. The whole `CatalogRef` is compared, name
         * and hash. A mismatch is a defect in how the program was assembled,
         * so it throws `IllegalStateException`, where the Rust face panics.
         */
        private fun checkCatalog(): FunSpec = FunSpec.builder("checkCatalog").addModifiers(KModifier.INTERNAL)
            .addKdoc(
                "Throws `IllegalStateException` unless [found] is the catalog the face of %L was generated " +
                    "from, [catalog] (ADR-0023 decision 8). Every client, the publisher, `serve` and `serveAsync` call it " +
                    "once per binding, before they use the port.",
                subject,
            )
            .addParameter("found", CATALOG_REF)
            .addStatement(
                "check(found == catalog) { %P }",
                "the face of $subject was generated from catalog \$catalog, " +
                    "but the port is attached to catalog \$found",
            )
            .build()

        /**
         * `checkEncoding`, the descriptor's check of a port's encoding: every
         * binding that calls [checkCatalog] calls it too, so a face is never
         * built over a port whose bytes the package has no codec for. Rust
         * reads the encoding from the port's type and refuses such a port at
         * compile time (driftsys/ridl#887); Kotlin reads it from the port's
         * value, so it throws `IllegalArgumentException`, as `sizes` does.
         */
        private fun checkEncoding(): FunSpec = FunSpec.builder("checkEncoding").addModifiers(KModifier.INTERNAL)
            .addKdoc(
                "Throws `IllegalArgumentException` unless the package carries a codec for [found], the encoding of a " +
                    "port a face of %L is built over (driftsys/ridl#887). Every client, the publisher, " +
                    "`serve` and `serveAsync` call it once per binding, beside `checkCatalog`.",
                subject,
            )
            .addParameter("found", ENCODING)
            .addStatement("sizes(found)")
            .build()

        /** The sentence every binding's KDoc carries about [checkCatalog]: what throws, and how a program avoids it. */
        private fun catalogThrows(port: String, timing: String): String =
            "Throws `IllegalStateException` when [$port] is attached to a catalog other than the one this face was " +
                "generated from, that is, when the package name or the catalog hash differs (ADR-0023 decision 8); " +
                "$timing. A program that must not throw compares `$port.catalog == ${self.simpleName}.catalog` first."

        private fun claimServed(): FunSpec = FunSpec.builder("claimServed").addModifiers(KModifier.PRIVATE)
            .addParameter("handler", HANDLER)
            .addStatement(
                "try { handler.serve(number, listOf(%L)) } catch (e: %T) { throw %T.Serve(e) }",
                (commands + queries + streamed).map { ordinal(it) }.joinToCode(", "), SERVE_ERROR, PROVIDER_ERROR,
            )
            .build()

        /**
         * The start of a member with a stream, once its arguments passed: each
         * stream runs in [scope], so `dispatch` goes on to the next claim. A
         * command's acknowledgment comes first, as for a plain command.
         */
        private fun drive(m: Member, value: String): CodeBlock {
            val code = CodeBlock.builder()
            val parameter = if (streamShape(m) == StreamShapeKind.Reply) {
                null
            } else {
                CodeBlock.of("%M(handler, claim.id, %L)", CLAIM_STREAM, chunks(m, parameterStream(m), "handler.encoding"))
            }
            val args = listOfNotNull(CodeBlock.of("%L", value), parameter).joinToCode(", ")
            when {
                streamShape(m) != StreamShapeKind.Upload -> {
                    code.addStatement(
                        "scope.%M { %M(handler, claim.id, %L, provider.%N(%L)) }",
                        LAUNCH, DRIVE_REPLY, chunks(m, replyStream(m), "handler.encoding"), m.method, args,
                    )
                    code.addStatement("true")
                }
                m.interaction.hasQuery() -> {
                    val reply = reply(m)
                    code.beginControlFlow("scope.%M", LAUNCH)
                        .beginControlFlow("%M(handler, claim.id)", SETTLE_UPLOAD)
                        .addStatement("val reply = provider.%N(%L)", m.method, args)
                        .addStatement("if (!%T.ensure(%L, reply)) throw %T.ContractBroken", m.descriptor, value, CONTRACT)
                        .addStatement("encoded(%L, reply)", codecOn(reply, "handler.encoding", m.descriptor, "replyCodec"))
                        .endControlFlow()
                        .endControlFlow()
                        .addStatement("true")
                }
                else -> {
                    code.addStatement("val ok = settle(handler, claim.id, %T.success(%T.allocate(0)))", RESULT, BYTE_BUFFER)
                        .addStatement("scope.%M { %M(handler, claim.id) { provider.%N(%L) } }", LAUNCH, CONSUME_UPLOAD, m.method, args)
                        .addStatement("ok")
                }
            }
            return code.build()
        }

        /** What a handler of this interface must be: a stream extension and `Wakeable` only for an interface with a carried stream. */
        private fun handlerBounds(wakes: Boolean): List<TypeName> = buildList {
            add(if (streamed.isNotEmpty()) STREAM_HANDLER else HANDLER)
            if (wakes) add(WAKEABLE)
            add(ENCODED)
        }

        /** One pass of `serve`: registers for the next claim, then settles the claims waiting, at most [SERVE_BUDGET]. */
        private fun servePass(): FunSpec {
            val h = TypeVariableName("H", handlerBounds(wakes = true))
            return FunSpec.builder("servePass").addModifiers(KModifier.PRIVATE).addTypeVariable(h)
                .addParameter("handler", h).addParameter("provider", ClassName(pkg, "${name}Provider"))
                .addParameter("buffer", BYTE_BUFFER).addParameter("until", VALUE_TIME_MARK.copy(nullable = true))
                .apply { if (streamed.isNotEmpty()) addParameter("scope", COROUTINE_SCOPE) }
                .addParameter("waker", WAKER)
                .returns(NOTHING.copy(nullable = true))
                .addStatement("handler.wakeOn(%T.Claim(number), waker)", INTEREST)
                .addStatement("dispatch(handler, provider, buffer, %Luntil, SERVE_BUDGET) { waker.wake() }", if (streamed.isNotEmpty()) "scope, " else "")
                .addStatement("return null")
                .build()
        }

        private fun serve(): FunSpec {
            val h = TypeVariableName("H", listOf(HANDLER, WAKEABLE, ENCODED))
            return FunSpec.builder("serve").addTypeVariable(h)
                .addKdoc(
                    "Serves %L's calls on this thread: registers its members with [handler], then settles each " +
                        "claim as it arrives. Returns when [timeout] passes; with no timeout it returns only by throwing " +
                        "`ProviderError`: `Serve` when [handler] refuses the members, `Claim` when a claim read fails other than on an oversized claim, every " +
                        "claim settled before it staying settled. An exception [provider] throws is thrown unchanged.\n\n%L",
                    subject,
                    catalogThrows("handler", "the comparison is made once, before the members are registered"),
                )
                .addParameter("handler", h).addParameter("provider", ClassName(pkg, "${name}Provider"))
                .addParameter(ParameterSpec.builder("timeout", TIME_DURATION.copy(nullable = true)).defaultValue("null").build())
                .addStatement("checkCatalog(handler.catalog)")
                .addStatement("checkEncoding(handler.encoding)")
                .addStatement("claimServed(handler)")
                .addStatement("val buffer = %T.allocate(sizes(handler.encoding).maxBufferSize)", BYTE_BUFFER)
                // An explicit null: a `Unit?` lambda returning servePass's `Nothing?` fails JVM verification.
                .addStatement("val until = deadline(timeout)")
                .addStatement("%M<%T>(until) { waker -> servePass(handler, provider, buffer, until, waker); null }", BLOCK_ON, UNIT)
                .build()
        }

        private fun correlation(m: Member): ClassName = self.nestedClass("${m.camel}Correlation")

        private fun row(m: Member): CodeBlock {
            val i = m.interaction
            val (kind, payloads) = when {
                i.hasSignal() -> "Signal" to listOf(signalPayload(m))
                i.hasEvent() -> "Event" to listOf(eventPayload(m))
                i.hasCommand() -> "Command" to callPayloads(m)
                i.hasQuery() -> "Query" to callPayloads(m)
                i.hasFixed() -> "Fixed" to listOf(named(i.fixed.named.takeIf { i.fixed.hasNamed() }, "fixed `${m.declared}`'s payload"))
                else -> refuse("`${m.declared}` is not an interaction this plugin reads")
            }
            val timing = if (i.hasFixed() || !i.hasTiming()) CodeBlock.of("null") else timing(i.timing)
            val infos = payloads.map { CodeBlock.of("%T(%S)", PAYLOAD_INFO, it.typeName) }.joinToCode(", ")
            return CodeBlock.of(
                "%T(%T(%Lu), %T.%L, %S, %L, listOf(%L), %L)",
                MEMBER, ORDINAL, m.ordinal, KIND, kind, m.declared, timing, infos, streamInfos(i),
            )
        }

        /**
         * The `streams` of one member's row: one `StreamInfo` per stream, in
         * the model's order. The element is the package-qualified name under
         * `Elements` and `""` under `Bytes` and `Text`.
         */
        private fun streamInfos(i: Interaction): CodeBlock {
            if (i.streamsCount == 0) return CodeBlock.of("emptyList()")
            val entries = i.streamsList.map { stream ->
                val (form, element) = when (stream.form) {
                    StreamForm.STREAM_FORM_BYTES -> "Bytes" to ""
                    StreamForm.STREAM_FORM_TEXT -> "Text" to ""
                    else -> "Elements" to streamElement(stream)
                }
                CodeBlock.of("%T(%T(%Lu), %T.%L, %S)", STREAM_INFO, STREAM_NO, stream.no, STREAM_FORM, form, element)
            }
            return CodeBlock.of("listOf(%L)", entries.joinToCode(", "))
        }

        /** The package-qualified canonical name of a stream's element type; a reference no package declares keeps its canonical string. */
        private fun streamElement(stream: StreamShape): String {
            val element = stream.element
            return if (element.resolved && element.`package`.isNotEmpty()) {
                "${element.`package`}.${element.reference.substringAfterLast('.')}"
            } else {
                element.reference
            }
        }

        /**
         * The member's row of the size table in [encoding], from the
         * `maxSize` of its payloads' codecs in that encoding: the request and then the reply of a query, the
         * request alone of a streamed reply, the one payload of a signal, an event or a command, and `0` for a
         * `fixed`, which is never in flight (driftsys/ridl#904).
         */
        private fun reservationRow(m: Member, encoding: WireEncoding): CodeBlock {
            val i = m.interaction
            val payloads = when {
                i.hasSignal() -> listOf(signalPayload(m))
                i.hasEvent() -> listOf(eventPayload(m))
                i.hasCommand() || i.hasQuery() -> callPayloads(m)
                else -> return CodeBlock.of("0uL")
            }
            return payloads.map { CodeBlock.of("%T.maxSize.toULong()", it.codec(encoding)) }.joinToCode(" + ")
        }

        /** The largest `maxSize` of [codecs], or `0` with none. */
        private fun largest(codecs: List<ClassName>): CodeBlock = when (codecs.size) {
            0 -> CodeBlock.of("0")
            1 -> CodeBlock.of("%T.maxSize", codecs[0])
            else -> CodeBlock.of("maxOf(%L)", codecs.map { CodeBlock.of("%T.maxSize", it) }.joinToCode(", "))
        }

        private fun timing(timing: Timing): CodeBlock {
            val mode = if (timing.mode == TimingMode.TIMING_MODE_STRICT_PERIODIC) "StrictPeriodic" else "Range"
            fun micros(present: Boolean, text: String): CodeBlock =
                if (!present) CodeBlock.of("null") else CodeBlock.of("%T(%L)", DURATION, Literals.long(micros(text).toString()))
            return CodeBlock.of(
                "%T(%T.%L, %L, %L)", TIMING, TIMING_MODE, mode,
                micros(timing.hasMinUs(), timing.minUs), micros(timing.hasMaxUs(), timing.maxUs),
            )
        }

        private fun micros(text: String): Long = text.toLongOrNull()
            ?: text.toBigDecimalOrNull()?.setScale(0, java.math.RoundingMode.HALF_UP)?.toLong()
            ?: refuse("the timing bound `$text` is not a number of microseconds")

        private fun interaction(m: Member, row: Int): TypeSpec {
            val i = m.interaction
            val builder = TypeSpec.objectBuilder(m.descriptor).visibility()
                .addProperty(PropertySpec.builder("iface", INTERFACE, KModifier.OVERRIDE).getter(FunSpec.getterBuilder().addStatement("return %T", self).build()).build())
                .addProperty(PropertySpec.builder("member", MEMBER, KModifier.OVERRIDE).getter(FunSpec.getterBuilder().addStatement("return %T.members[row]", self).build()).build())
                .addProperty(PropertySpec.builder("row", INT, KModifier.OVERRIDE).initializer("%L", row).build())
            when {
                i.streamsCount != 0 && streamShape(m) == null -> {
                    builder.addKdoc("Member `%L` of `%L`.", m.declared, declaredName).addSuperinterface(INTERACTION)
                }
                i.hasSignal() -> {
                    val payload = signalPayload(m)
                    builder.addKdoc("Signal `%L` of `%L`.", m.declared, declaredName)
                        .addSuperinterface(SIGNAL.parameterizedBy(payload.type))
                        .codecs(payload)
                        .addFunction(FunSpec.builder("init").addModifiers(KModifier.OVERRIDE).returns(payload.type).addStatement("return %L", channelInit(m, payload)).build())
                }
                i.hasEvent() -> {
                    val payload = eventPayload(m)
                    builder.addKdoc("Event `%L` of `%L`.", m.declared, declaredName)
                        .addSuperinterface(EVENT.parameterizedBy(payload.type)).codecs(payload)
                }
                i.hasCommand() -> {
                    val arg = argument(m).payload
                    builder.addKdoc("Command `%L` of `%L`.", m.declared, declaredName)
                        .addSuperinterface(COMMAND.parameterizedBy(arg.type)).codecs(arg)
                        .addFunction(clauseFun("require", ContractKind.CONTRACT_KIND_REQUIRE, m, arg, null))
                }
                i.hasQuery() && streamShape(m).let { it == StreamShapeKind.Reply || it == StreamShapeKind.Duplex } -> {
                    val arg = argument(m).payload
                    // A streamed reply has no one value an `ensure` clause reads, as in the Rust face.
                    builder.addKdoc("Query `%L` of `%L`, whose reply is a stream.", m.declared, declaredName)
                        .addSuperinterface(QUERY.parameterizedBy(arg.type, streamValue(replyStream(m))))
                        .codecs(arg)
                        .addFunction(clauseFun("require", ContractKind.CONTRACT_KIND_REQUIRE, m, arg, null))
                        .addFunction(
                            FunSpec.builder("ensure").addModifiers(KModifier.OVERRIDE)
                                .addParameter("args", arg.type).addParameter("reply", streamValue(replyStream(m))).returns(BOOLEAN)
                                .addStatement("return true").build(),
                        )
                }
                i.hasQuery() -> {
                    val arg = argument(m).payload
                    val reply = reply(m)
                    builder.addKdoc("Query `%L` of `%L`.", m.declared, declaredName)
                        .addSuperinterface(QUERY.parameterizedBy(arg.type, reply.type))
                        .codecs(arg)
                        .codecs(reply, reply = true)
                        .addFunction(clauseFun("require", ContractKind.CONTRACT_KIND_REQUIRE, m, arg, null))
                        .addFunction(clauseFun("ensure", ContractKind.CONTRACT_KIND_ENSURE, m, arg, reply))
                }
                i.hasFixed() -> {
                    val payload = named(i.fixed.named.takeIf { i.fixed.hasNamed() }, "fixed `${m.declared}`'s payload")
                    builder.addKdoc("Fixed `%L` of `%L`.", m.declared, declaredName)
                        .addSuperinterface(FIXED.parameterizedBy(payload.type)).codecs(payload)
                }
            }
            return builder.build()
        }

        /**
         * The codecs of an interaction's [payload], or of a query's reply when
         * [reply]: `codec` or `replyCodec`, the one codec object, when the
         * package carries one encoding; with several, one property per
         * encoding, `flatBuffersCodec`, `proto3Codec` and `podbufCodec`, and `codec(encoding)`,
         * which picks one (docs/design.md §5).
         */
        private fun TypeSpec.Builder.codecs(payload: Named, reply: Boolean = false): TypeSpec.Builder = apply {
            val base = if (reply) "replyCodec" else "codec"
            if (single) {
                val codec = payload.codec(carried.single())
                val property = PropertySpec.builder(base, codec).initializer("%T", codec)
                // The reply's has never had a KDoc: a FlatBuffers-only face stays as it was.
                if (!reply) property.addKdoc("The payload's %L codec.", prose(carried.single()))
                addProperty(property.build())
                return@apply
            }
            val what = if (reply) "reply" else "payload"
            val names = carried.map { encoding ->
                val name = encoding.name.replaceFirstChar(Char::lowercaseChar) + base.replaceFirstChar(Char::uppercaseChar)
                val codec = payload.codec(encoding)
                addProperty(PropertySpec.builder(name, codec).addKdoc("The %L's %L codec.", what, prose(encoding)).initializer("%T", codec).build())
                CodeBlock.of("%N", name)
            }
            addFunction(
                FunSpec.builder(base).addParameter("encoding", ENCODING).returns(PAYLOAD.parameterizedBy(payload.type, STAR))
                    .addKdoc(
                        "The %L's codec in [encoding]. Throws `IllegalArgumentException` for an encoding the package carries no codec for.",
                        what,
                    )
                    .addCode(pick("encoding", names)).build(),
            )
        }

        /**
         * The channel's init (ridl §4.4): the signal's own `= value` when it
         * declares one over a named scalar, else the payload type's typl init.
         */
        private fun channelInit(m: Member, payload: Named): CodeBlock {
            val signal = m.interaction.signal
            val ref = checkNotNull(payload.ref) { "a signal's payload is a declared type" }
            val (owner, declaration) = wires.declarationOf(ref)
            if (signal.hasDeclaredInit() && declaration.hasScalar() && signal.init.hasValue()) {
                return inits.named(ClassName(owner, declaration.name.camel), declaration.scalar, signal.init.value, model.isForeign(ref))
            }
            return inits.ofRef(ref)
        }

        // -- the clauses ---------------------------------------------------------

        /**
         * One `require` or `ensure` method: the narrow translator of ADR-0023
         * decision 1, over the lowering's accepted comparisons. The subject is
         * the call's one declared parameter, at its declared index beside a
         * stream parameter (driftsys/ridl#1289), or `result`, a same-package
         * named scalar over an integer or a float; any other clause refuses
         * the interface. A float literal is the directed binary64 bound of
         * [FloatClauses].
         */
        private fun clauseFun(method: String, kind: ContractKind, m: Member, arg: Named, reply: Named?): FunSpec {
            val clauses = (if (m.interaction.hasCommand()) m.interaction.command.clausesList else m.interaction.query.clausesList)
                .filter { it.kind == kind }
            val params = if (m.interaction.hasCommand()) m.interaction.command.paramsList else m.interaction.query.paramsList
            // A comparison names its subject by declared index, which counts a stream parameter: 1 when the stream comes first.
            val declared = argument(m).param?.let(params::indexOf)
            val predicates = clauses.map { predicate(it, declared, arg, reply) }
            val builder = FunSpec.builder(method).addModifiers(KModifier.OVERRIDE)
                .addParameter("args", arg.type)
                .returns(BOOLEAN)
            if (reply != null) builder.addParameter("reply", reply.type)
            if (clauses.isNotEmpty()) {
                builder.addKdoc(
                    "Evaluates the `%L` clauses:\n%L",
                    method, clauses.joinToString("\n") { "`${it.source}`" },
                )
            }
            return builder.addStatement("return %L", if (predicates.isEmpty()) CodeBlock.of("true") else predicates.joinToCode(" && ")).build()
        }

        /**
         * One clause's predicate. [declared] is the index in the call's
         * parameters of the one `args` holds, or `null` when `args` is an
         * induced struct.
         */
        private fun predicate(clause: Clause, declared: Int?, arg: Named, reply: Named?): CodeBlock {
            fun refuseClause(reason: String): Nothing = refuse("cannot translate contract clause `${clause.source}`: $reason")
            if (clause.hasRefused()) refuseClause(clause.refused)
            if (!clause.hasComparison()) refuseClause("no accepted comparison")
            val comparison = clause.comparison
            val (subject, named) = when {
                comparison.hasResult() -> "reply" to (reply ?: refuseClause("`result` outside a query's ensure"))
                comparison.hasParam() && comparison.param == declared -> "args" to arg
                else -> refuseClause("no accepted comparison")
            }
            val ref = named.ref ?: refuseClause("the subject is not a named integer or float scalar")
            if (model.isForeign(ref)) refuseClause("the subject is declared in another package")
            val (_, declaration) = wires.declarationOf(ref)
            if (!declaration.hasScalar()) refuseClause("the subject is not a named integer or float scalar")
            val literal = when (declaration.scalar.class_) {
                ScalarClass.SCALAR_CLASS_INTEGER -> {
                    if (comparison.literal.any { it == '.' || it == 'e' || it == 'E' }) {
                        refuseClause("the literal does not match the subject's numeric type")
                    }
                    Literals.long(comparison.literal)
                }
                ScalarClass.SCALAR_CLASS_FLOAT -> {
                    val direction = when (comparison.op) {
                        ComparisonOp.COMPARISON_OP_LE, ComparisonOp.COMPARISON_OP_GT -> FloatClauses.Direction.DOWN
                        ComparisonOp.COMPARISON_OP_GE, ComparisonOp.COMPARISON_OP_LT -> FloatClauses.Direction.UP
                        ComparisonOp.COMPARISON_OP_EQ, ComparisonOp.COMPARISON_OP_NE -> FloatClauses.Direction.EXACT
                        else -> refuseClause("no accepted comparison")
                    }
                    when (val bound = FloatClauses.bound(comparison.literal, direction)) {
                        is FloatClauses.Bound.Literal -> bound.text
                        is FloatClauses.Bound.Refused -> refuseClause(bound.reason)
                    }
                }
                else -> refuseClause("the subject is not a named integer or float scalar")
            }
            val op = when (comparison.op) {
                ComparisonOp.COMPARISON_OP_LT -> "<"
                ComparisonOp.COMPARISON_OP_LE -> "<="
                ComparisonOp.COMPARISON_OP_GT -> ">"
                ComparisonOp.COMPARISON_OP_GE -> ">="
                ComparisonOp.COMPARISON_OP_EQ -> "=="
                else -> "!="
            }
            return CodeBlock.of("%L.value %L %L", subject, op, literal)
        }

        private fun callClass(m: Member): ClassName = ClassName(pkg, "$name${m.camel}Call")

        private fun call(m: Member): TypeSpec {
            val arg = argument(m).payload
            // Not the ridl parameter's name, which could be `port`.
            val value = "value"
            val query = m.interaction.hasQuery()
            val result = if (query) reply(m).type else UNIT
            val p = TypeVariableName("P", listOf(CALLER, CLOCK, WAKEABLE, ENCODED))
            val read = FunSpec.builder("read").addModifiers(KModifier.OVERRIDE).addParameter("c", CORRELATION).returns(result.copy(nullable = true))
            if (query) {
                val reply = reply(m)
                val codec = codecOn(reply, "port.encoding", m.descriptor, "replyCodec")
                read.addStatement("val buf = %T.allocate(%L.maxSize)", BYTE_BUFFER, codec)
                    .addStatement("val outcome = try { port.reply(c, buf) } catch (e: %T) { throw %T.Read(e) } ?: return null", READ_ERROR, CLIENT_ERROR)
                    .addStatement("outcome.onFailure { throw %T.Call(it as %T) }", CLIENT_ERROR, CALL_ERROR)
                    .addStatement("buf.flip()")
                    .addStatement("return callOutcome(%L, buf).getOrElse { throw %T.Call(it as %T) }", codec, CLIENT_ERROR, CALL_ERROR)
            } else {
                read.addStatement("return port.ack(c)?.getOrElse { throw %T.Call(it as %T) }", CLIENT_ERROR, CALL_ERROR)
            }
            return TypeSpec.classBuilder(callClass(m)).addModifiers(KModifier.INTERNAL)
                .addKdoc("One %L `%L` in flight.", if (query) "query" else "command", m.declared)
                .addTypeVariable(p)
                .primaryConstructor(FunSpec.constructorBuilder().addParameter("port", p).addParameter(value, arg.type).build())
                .superclass(ClassName(pkg, INTERACTION_CALL).parameterizedBy(p, result))
                .addSuperclassConstructorParameter("port")
                .addSuperclassConstructorParameter("%L", number())
                .addSuperclassConstructorParameter("%L", ordinal(m))
                .addSuperclassConstructorParameter("%L", query)
                .addSuperclassConstructorParameter("request(%T.require(%L), %L, %L)", m.descriptor, value, codecOn(arg, "port.encoding", m.descriptor), value)
                .addSuperclassConstructorParameter("%T.member.callDeadline()", m.descriptor)
                .addFunction(read.build())
                .build()
        }

        // -- the client ------------------------------------------------------------

        private fun number(): CodeBlock = CodeBlock.of("%T.number", self)

        private fun ordinal(m: Member): CodeBlock = CodeBlock.of("%T(%Lu)", ORDINAL, m.ordinal)

        private fun client(className: ClassName, pollFace: Boolean): TypeSpec {
            val bounds = buildList<TypeName> {
                if (signals.isNotEmpty()) add(SIGNAL_READER)
                if (events.isNotEmpty()) add(EVENT_SOURCE)
                if (commands.isNotEmpty() || queries.isNotEmpty()) add(CALLER)
                add(ENCODED)
            }
            val p = TypeVariableName("P", bounds)
            val builder = TypeSpec.classBuilder(className)
                .apply { if (pollFace) addModifiers(KModifier.INTERNAL) else visibility() }
                .addKdoc(
                    if (pollFace) {
                        "The poll face of %L: a send returns a correlation, and an outcome is read without " +
                            "waiting. Internal: the clients and `serve` are built over it.\n\n%L"
                    } else {
                        "The consumer face of %L, over exactly the ports its interactions need.\n\n%L"
                    },
                    subject,
                    catalogThrows("port", "the constructor makes the comparison once, before the port is used"),
                )
                .addTypeVariable(p)
                .primaryConstructor(FunSpec.constructorBuilder().addParameter("port", p).build())
                .addProperty(PropertySpec.builder("port", p, KModifier.INTERNAL).initializer("port").build())
                .addInitializerBlock(binding())
            for (m in signals) {
                val payload = signalPayload(m)
                builder.addFunction(
                    FunSpec.builder(m.method).returns(SAMPLE.parameterizedBy(payload.type))
                        .doc(
                            (
                                "Reads signal `${m.declared}`, with the provenance, freshness and envelope the runtime resolved. " +
                                    "A channel with no value under `Init` or `Invalid` holds its init value. A payload that fails " +
                                    "its check is `Provenance.Invalid` with what was detected: the runtime keeps the last good " +
                                    "value, or the init value when there is none (`SignalReader.checkWith`)."
                                ).let { if (pollFace) it else memberDoc(m, it) },
                        )
                        .addStatement("val buf = %T.allocate(%L.maxSize)", BYTE_BUFFER, codecOn(payload, "port.encoding", m.descriptor))
                        .addStatement(
                            "return sampled(%L, %T, port.read(%L, %L, buf), buf)",
                            codecOn(payload, "port.encoding", m.descriptor), m.descriptor, number(), ordinal(m),
                        )
                        .build(),
                )
            }
            if (events.isNotEmpty()) {
                val receiver = Receiver(className, bounds, pollFace || internal)
                subscriptions(receiver, facade = !pollFace)
                extensions.functions += receiver.extension("nextEvent").returns(self.nestedClass("Event").copy(nullable = true))
                    .addKdoc(
                        "Takes the next occurrence of any subscribed event of `%L`, or `null` when none is waiting. An " +
                            "occurrence of another interface, or of an ordinal this one does not declare, throws " +
                            "`ReadError.Contract(Contract.UnknownInteraction)`: the port has already consumed it.",
                        declaredName,
                    )
                    .addStatement("return %T.takeEvent(port)", self).build()
            }
            for (m in commands + queries) builder.addFunction(send(m))
            for (m in commands) {
                builder.addFunction(
                    FunSpec.builder("${m.method}Ack").addParameter("correlation", correlation(m))
                        .returns(RESULT.parameterizedBy(UNIT).copy(nullable = true))
                        .addKdoc("Command `%L`'s delivery acknowledgment once it is known, or `null` while it is not. It does not wait.", m.declared)
                        .addStatement("return port.ack(correlation.correlation)").build(),
                )
            }
            for (m in queries) {
                val reply = reply(m)
                builder.addFunction(
                    FunSpec.builder("${m.method}Reply").addParameter("correlation", correlation(m))
                        .returns(RESULT.parameterizedBy(reply.type).copy(nullable = true))
                        .addKdoc(
                            "Query `%L`'s reply once it is known, or `null` while it is not. It does not wait. A reply " +
                                "that fails its check is a failure: `Contract.InvalidValue` or `Transport.Corrupt`.",
                            m.declared,
                        )
                        .addStatement("val buf = %T.allocate(%L.maxSize)", BYTE_BUFFER, codecOn(reply, "port.encoding", m.descriptor, "replyCodec"))
                        .addStatement("val outcome = port.reply(correlation.correlation, buf) ?: return null")
                        .addStatement("buf.flip()")
                        .addStatement(
                            "return outcome.fold({ callOutcome(%L, buf) }, { %T.failure(it) })",
                            codecOn(reply, "port.encoding", m.descriptor, "replyCodec"), RESULT,
                        )
                        .build(),
                )
            }
            return builder.build()
        }

        private fun serveAsync(): FunSpec {
            val h = TypeVariableName("H", handlerBounds(wakes = true))
            return FunSpec.builder("serveAsync").addModifiers(KModifier.SUSPEND).addTypeVariable(h)
                .addKdoc(
                    "Serves %L's calls, suspending between claims. It never returns normally: it ends by " +
                        "throwing `ProviderError`%L or by the cancellation of its coroutine.\n\n%L",
                    subject,
                    if (streamed.isEmpty()) ", as [serve] does," else ",",
                    catalogThrows("handler", "the comparison is made once, before the members are registered"),
                )
                .addParameter("handler", h).addParameter("provider", ClassName(pkg, "${name}Provider"))
                .returns(NOTHING)
                .addStatement("checkCatalog(handler.catalog)")
                .addStatement("checkEncoding(handler.encoding)")
                .addStatement("claimServed(handler)")
                .addStatement("val buffer = %T.allocate(sizes(handler.encoding).maxBufferSize)", BYTE_BUFFER)
                .apply {
                    if (streamed.isEmpty()) {
                        addStatement("return %M<%T>({}) { waker -> servePass(handler, provider, buffer, null, waker) }", AWAIT_POLL, NOTHING)
                    } else {
                        // Each stream is a child: cancelling this coroutine stops every stream it still drives.
                        addStatement("return %M { %M<%T>({}) { waker -> servePass(handler, provider, buffer, null, this, waker) } }", COROUTINE_SCOPE_OF, AWAIT_POLL, NOTHING)
                    }
                }
                .build()
        }

        /**
         * The ports a waiting client needs (RA-19): a signal reads, an event
         * waits, a call sends and waits on the clock; and the encoding of the
         * port's bytes, which the face reads (driftsys/ridl#887).
         */
        private fun waitingBounds(streams: Boolean = false): List<TypeName> = buildList {
            if (signals.isNotEmpty()) add(SIGNAL_READER)
            if (events.isNotEmpty()) add(EVENT_SOURCE)
            val carriesStreams = streams && streamed.isNotEmpty()
            if (commands.isNotEmpty() || queries.isNotEmpty() || carriesStreams) {
                add(if (carriesStreams) STREAM_CALLER else CALLER)
                add(CLOCK)
            }
            add(WAKEABLE)
            add(ENCODED)
        }

        /** The signal reads, delegated to the poll face. */
        private fun TypeSpec.Builder.delegatedReads(): TypeSpec.Builder = apply {
            for (m in signals) {
                addFunction(
                    FunSpec.builder(m.method).returns(SAMPLE.parameterizedBy(signalPayload(m).type))
                        .doc(memberDoc(m, "Reads signal `${m.declared}`, as the runtime resolved it. It does not wait."))
                        .addStatement("return poll.%N()", m.method).build(),
                )
            }
        }

        /**
         * The constructor of an async client with signals (#76): the port, the
         * scope the signal states poll in, by default one the client owns on
         * `Dispatchers.Default`, and the grid they poll on, by default the
         * process's. An idle state runs no coroutine, so the default scope
         * needs no cancelling.
         */
        /**
         * `bindChecks`, the descriptor's registration of one check per signal
         * with the runtime (driftsys/ridl#1237), so a payload that fails is
         * rejected before it replaces the value the runtime holds: the Rust
         * `Client::new`. A client that reads signals calls it once per binding.
         * With several encodings it also takes `encoding`, the client's port's,
         * because a `SignalReader` states none, and each check picks the codec
         * of that encoding.
         */
        private fun bindChecks(): FunSpec = FunSpec.builder("bindChecks").addModifiers(KModifier.INTERNAL)
            .addKdoc(
                "Registers the check of every signal of %L with [port], so the runtime keeps a signal's " +
                    "last good value when a payload fails. Every client that reads signals calls it once per binding.",
                subject,
            )
            .addParameter("port", SIGNAL_READER)
            // A `SignalReader` states no encoding: with several, the client passes its port's.
            .apply { if (!single) addParameter("encoding", ENCODING) }
            .apply {
                for (m in signals) {
                    addStatement(
                        "port.checkWith(%L, %L, %T { %M(%L, it) })",
                        number(), ordinal(m), CHECK, PAYLOAD_CHECK, codecOn(signalPayload(m), "encoding", m.descriptor),
                    )
                }
            }
            .build()

        /** What a client's constructor runs: the two comparisons, then the signals' checks when it reads any. */
        private fun binding(): CodeBlock = CodeBlock.builder()
            .add("%T.checkCatalog(port.catalog)\n%T.checkEncoding(port.encoding)\n", self, self)
            .apply { if (signals.isNotEmpty()) add(if (single) "%T.bindChecks(port)\n" else "%T.bindChecks(port, port.encoding)\n", self) }
            .build()

        private fun signalConstructor(p: TypeVariableName): FunSpec = FunSpec.constructorBuilder().addParameter("port", p)
            .addParameter(
                ParameterSpec.builder("scope", COROUTINE_SCOPE)
                    .defaultValue("%T(%M() + %T.Default)", COROUTINE_SCOPE, SUPERVISOR_JOB, DISPATCHERS).build(),
            )
            .addParameter(ParameterSpec.builder("grid", POLL_GRID).defaultValue("%T.Default", POLL_GRID).build())
            .build()

        /**
         * The signal states an async client holds (#76), one per signal and
         * period, created on first use. Its name, as every member name of an
         * async client, starts with `_`, which no ridl identifier does, so no
         * signal's extension property is shadowed by a member.
         */
        private fun signalStatesProperty(): PropertySpec = PropertySpec.builder("_signalStates", SIGNAL_STATES, KModifier.INTERNAL)
            .initializer("%T(port, scope, grid)", SIGNAL_STATES).build()

        /**
         * Each signal as a `SignalState`, an extension property of [receiver]'s
         * suspending client (#9, #76): a `StateFlow` of its samples, the
         * client's one state for the signal's default period.
         */
        private fun signalStates(receiver: Receiver) {
            for (m in signals) {
                val payload = signalPayload(m)
                extensions.properties += receiver.extensionVal(m.method, SIGNAL_STATE.parameterizedBy(payload.type))
                    .doc(
                        memberDoc(
                            m,
                            "Signal `${m.declared}` as a `StateFlow` of its samples: each publication a poll reads and a " +
                                "turn to stale or invalid. It polls the port while it has a subscriber, at the signal's rate " +
                                "floor on the client's grid, until 3 s after the last one left; `value` is the last sample " +
                                "polled while it is at most one period and one quantum old, or a fresh read, and `read()` " +
                                "always reads the port. " +
                                "`every(period)` is the same signal at a slower rate, `values` its values alone. See " +
                                "`SignalState`.",
                        ),
                    )
                    .getter(
                        FunSpec.getterBuilder()
                            .addStatement(
                                "return _signalStates.of(%T, null, %L.maxSize) { raw, buf -> sampled(%L, %T, raw, buf) }",
                                m.descriptor, codecOn(payload, "_port.encoding", m.descriptor), codecOn(payload, "_port.encoding", m.descriptor), m.descriptor,
                            )
                            .build(),
                    )
                    .build()
            }
        }

        /**
         * The suspending client of a signal-only interface (#72, #76): each
         * signal as a `SignalState`. Nothing in it waits on the port, so it
         * needs no other port than a `SignalReader`.
         */
        private fun signalAsyncClient(): TypeSpec {
            val bounds = listOf(SIGNAL_READER, ENCODED)
            val p = TypeVariableName("P", bounds)
            val type = ClassName(pkg, "${name}AsyncClient")
            signalStates(Receiver(type, bounds, internal))
            return TypeSpec.classBuilder(type).visibility()
                .addKdoc(
                    "The suspending client of %L: each signal as a `StateFlow` of its samples, polled in " +
                        "[scope] on [grid] while it has a subscriber, an extension (#9, #76).\n\n%L",
                    subject,
                    catalogThrows("port", "the constructor makes the comparison once, before the port is used"),
                )
                .addTypeVariable(p)
                .primaryConstructor(signalConstructor(p))
                .addProperty(PropertySpec.builder("_port", p, KModifier.INTERNAL).initializer("port").build())
                .addInitializerBlock(binding())
                .addProperty(signalStatesProperty())
                .build()
        }

        /**
         * The class a fixed or derived operation extends (#9, driftsys/ridl#580):
         * a client or the publisher, with the bounds of its type parameter.
         * The class holds the member methods alone, and a member wins over an
         * extension of the same name, so a ridl member named like a fixed or
         * derived operation keeps the plain call; the operation stays
         * reachable through an aliased import.
         */
        private inner class Receiver(val type: ClassName, val bounds: List<TypeName>, val internalOnly: Boolean) {
            private val variable = TypeVariableName(if (type.simpleName.endsWith("Publisher")) "W" else "P", bounds)

            /**
             * The member methods that take no argument: the signal reads of a
             * blocking or poll client; none on a publisher, nor on an async
             * client, whose signals are extension properties (#76).
             */
            private val zeroArgMembers: Set<String> =
                if (type.simpleName.endsWith("Publisher") || type == ClassName(pkg, "${name}AsyncClient")) emptySet() else signals.map { it.method }.toSet()

            fun extension(name: String): FunSpec.Builder = FunSpec.builder(name).addTypeVariable(variable)
                .receiver(type.parameterizedBy(variable))
                .apply { if (internalOnly) addModifiers(KModifier.INTERNAL) }
                .apply {
                    // Kotlin 2.2 does not warn on a generic receiver, as every one here is; the annotation keeps a
                    // compiler that does from failing a build with warnings as errors.
                    if (name in zeroArgMembers) {
                        addAnnotation(AnnotationSpec.builder(Suppress::class).addMember("%S", "EXTENSION_SHADOWED_BY_MEMBER").build())
                    }
                }

            fun extensionProperty(name: String, propertyType: TypeName): PropertySpec.Builder =
                extensionVal(name, propertyType).mutable()

            fun extensionVal(name: String, propertyType: TypeName): PropertySpec.Builder =
                PropertySpec.builder(name, propertyType).addTypeVariable(variable)
                    .receiver(type.parameterizedBy(variable))
                    .apply { if (internalOnly) addModifiers(KModifier.INTERNAL) }
        }

        /**
         * `subscribe<Event>` and `unsubscribe<Event>` of every event, as
         * extensions of [receiver]'s client, whose port is its property [port].
         */
        private fun subscriptions(receiver: Receiver, port: String = "port", facade: Boolean = true) {
            for (m in events) {
                val sentence = "Starts delivery of event `${m.declared}`."
                extensions.functions += receiver.extension("subscribe${m.camel}").doc(if (facade) memberDoc(m, sentence) else sentence)
                    .addStatement("%N.subscribe(%L, listOf(%L))", port, number(), ordinal(m)).build()
                extensions.functions += receiver.extension("unsubscribe${m.camel}").addKdoc("Stops delivery of event `%L`.", m.declared)
                    .addStatement("%N.unsubscribe(%L, listOf(%L))", port, number(), ordinal(m)).build()
            }
        }

        private fun blockingClient(): TypeSpec {
            val p = TypeVariableName("P", waitingBounds())
            val poll = ClassName(pkg, "${name}PollClient")
            val builder = TypeSpec.classBuilder(ClassName(pkg, "${name}Client")).visibility()
                .addKdoc(
                    "The blocking client of %L: each call waits on this thread for its outcome, at most " +
                        "its `timeout` when it is set, and throws `ClientError` for a failed call. Use it from one thread at " +
                        "a time. `timeout`, `nextEvent` and the subscriptions are extensions (#9).\n\n%L",
                    subject,
                    catalogThrows("port", "the comparison is made once, by the poll client the constructor builds"),
                )
                .addTypeVariable(p)
                .primaryConstructor(
                    FunSpec.constructorBuilder().addParameter("port", p)
                        .addParameter(ParameterSpec.builder("timeout", TIME_DURATION.copy(nullable = true)).defaultValue("null").build())
                        .build(),
                )
                .addProperty(PropertySpec.builder("port", p, KModifier.INTERNAL).initializer("port").build())
                .addProperty(
                    PropertySpec.builder("timeoutBound", TIME_DURATION.copy(nullable = true), KModifier.INTERNAL).mutable()
                        .initializer("timeout").addKdoc("What the `timeout` extension reads and writes.").build(),
                )
                .addProperty(PropertySpec.builder("poll", poll.parameterizedBy(p), KModifier.PRIVATE).initializer("%T(port)", poll).build())
                .delegatedReads()
            val receiver = Receiver(ClassName(pkg, "${name}Client"), waitingBounds(), internal)
            extensions.properties += receiver.extensionProperty("timeout", TIME_DURATION.copy(nullable = true))
                .addKdoc("The longest a call or `nextEvent` of this client waits, or `null` for no bound.")
                .getter(FunSpec.getterBuilder().addStatement("return timeoutBound").build())
                .setter(FunSpec.setterBuilder().addParameter("value", TIME_DURATION.copy(nullable = true)).addStatement("timeoutBound = value").build())
                .build()
            if (events.isNotEmpty()) {
                subscriptions(receiver)
                extensions.functions += receiver.extension("nextEvent").returns(self.nestedClass("Event").copy(nullable = true))
                    .addKdoc("Waits for the next occurrence of any subscribed event of `%L`, or returns `null` at the client's `timeout`.", declaredName)
                    .addStatement("return %M(deadline(timeoutBound)) { waker ->", BLOCK_ON)
                    .addStatement("  port.wakeOn(%T.Event(%L), waker)", INTEREST, number())
                    .addStatement("  try { %T.takeEvent(port) } catch (e: %T) { throw %T.Read(e) }", self, READ_ERROR, CLIENT_ERROR)
                    .addStatement("}")
                    .build()
            }
            for (m in commands + queries) {
                val argument = argument(m)
                val arg = argument.payload
                val value = argument.name
                val f = FunSpec.builder(m.method).addParameter(value, arg.type)
                    .doc(memberDoc(m, "Calls ${kind(m)} `${m.declared}` and waits for its outcome.", argument))
                if (m.interaction.hasQuery()) {
                    f.returns(reply(m).type).addStatement("return %T(this.port, %N).block(this.timeoutBound)", callClass(m), value)
                } else {
                    f.addStatement("%T(this.port, %N).block(this.timeoutBound)", callClass(m), value)
                }
                builder.addFunction(f.build())
            }
            return builder.build()
        }

        private fun asyncClient(): TypeSpec {
            val p = TypeVariableName("P", waitingBounds(streams = true))
            val builder = TypeSpec.classBuilder(ClassName(pkg, "${name}AsyncClient")).visibility()
                .addKdoc(
                    "The suspending client of %L: each call suspends until its outcome and throws `ClientError` " +
                        "for a failed one; a cancelled call is forgotten. Calls run one at a time: a second concurrent call " +
                        "waits for the first, so use a second client over a second caller handle for concurrency. " +
                        "`nextEvent`, the subscriptions and each signal's state are extensions (#9, #76)%L.\n\n%L",
                    subject,
                    if (signals.isNotEmpty()) "; the signal states poll in [scope] on [grid] while they have a subscriber" else "",
                    catalogThrows("port", "the constructor makes the comparison once, before the port is used"),
                )
                .addTypeVariable(p)
                .primaryConstructor(if (signals.isNotEmpty()) signalConstructor(p) else FunSpec.constructorBuilder().addParameter("port", p).build())
                // Every member name starts with `_`, which no ridl identifier does: no signal's extension is shadowed (#76).
                .addProperty(PropertySpec.builder("_port", p, KModifier.INTERNAL).initializer("port").build())
                .addInitializerBlock(binding())
            if (signals.isNotEmpty()) {
                builder.addProperty(signalStatesProperty())
                signalStates(Receiver(ClassName(pkg, "${name}AsyncClient"), waitingBounds(streams = true), internal))
            }
            if (commands.isNotEmpty() || queries.isNotEmpty() || streamed.isNotEmpty()) {
                builder.addProperty(PropertySpec.builder("_calls", MUTEX, KModifier.PRIVATE).initializer("%T()", MUTEX).build())
            }
            if (events.isNotEmpty()) {
                // The port keeps one event waker per handle: two waits at once would displace and wake each other forever.
                builder.addProperty(PropertySpec.builder("_events", MUTEX, KModifier.INTERNAL).initializer("%T()", MUTEX).build())
                val receiver = Receiver(ClassName(pkg, "${name}AsyncClient"), waitingBounds(streams = true), internal)
                subscriptions(receiver, port = "_port")
                extensions.functions += receiver.extension("nextEvent").addModifiers(KModifier.SUSPEND).returns(self.nestedClass("Event"))
                    .addKdoc(
                        "Suspends until the next occurrence of any subscribed event of `%L`. Concurrent calls take " +
                            "occurrences one at a time.",
                        declaredName,
                    )
                    .addStatement("return _events.%M { %M({}) { waker ->", WITH_LOCK, AWAIT_POLL)
                    .addStatement("  _port.wakeOn(%T.Event(%L), waker)", INTEREST, number())
                    .addStatement("  try { %T.takeEvent(_port) } catch (e: %T) { throw %T.Read(e) }", self, READ_ERROR, CLIENT_ERROR)
                    .addStatement("} }")
                    .build()
            }
            for (m in commands + queries) {
                val argument = argument(m)
                val arg = argument.payload
                val value = argument.name
                val f = FunSpec.builder(m.method).addModifiers(KModifier.SUSPEND).addParameter(value, arg.type)
                    .doc(memberDoc(m, "Calls ${kind(m)} `${m.declared}` and suspends until its outcome.", argument))
                if (m.interaction.hasQuery()) {
                    f.returns(reply(m).type).addStatement("return this._calls.%M { %T(this._port, %N).await() }", WITH_LOCK, callClass(m), value)
                } else {
                    f.addStatement("this._calls.%M { %T(this._port, %N).await() }", WITH_LOCK, callClass(m), value)
                }
                builder.addFunction(f.build())
            }
            for (m in streamed) builder.addFunction(streamMethod(m))
            return builder.build()
        }

        /**
         * A member with a stream on the async client: a reply stream returns a
         * `Flow`, sent when it is collected, and a stream parameter takes one.
         * The blocking client carries no streamed member, as in the Rust face.
         */
        private fun streamMethod(m: Member): FunSpec {
            val argument = argument(m)
            val value = argument.name
            val query = m.interaction.hasQuery()
            val call = CodeBlock.of(
                "%T(this._port, this._calls, %L, %L, %L, %T.member.callDeadline()) { request(%T.require(%N), %L, %N) }",
                STREAM_CALL, number(), ordinal(m), query, m.descriptor, m.descriptor, value, codecOn(argument.payload, "_port.encoding", m.descriptor), value,
            )
            val f = FunSpec.builder(m.method).addParameter(value, argument.payload.type)
            return when (streamShape(m)!!) {
                StreamShapeKind.Reply -> f.returns(FLOW.parameterizedBy(streamValue(replyStream(m))))
                    .doc(memberDoc(m, "Calls query `${m.declared}` when it is collected, and emits its reply stream. A failed call throws `ClientError`; a collector that stops early interrupts the stream.", argument))
                    .addStatement("return %L.reply(%L)", call, chunks(m, replyStream(m), "_port.encoding"))
                StreamShapeKind.Duplex -> {
                    val data = streamParameter(m)
                    f.addParameter(data, FLOW.parameterizedBy(streamValue(parameterStream(m))))
                        .returns(FLOW.parameterizedBy(streamValue(replyStream(m))))
                        .doc(memberDoc(m, "Calls query `${m.declared}` when it is collected, uploads [$data] while it emits the reply stream. A failed call throws `ClientError`.", argument))
                        .addStatement(
                            "return %L.duplex(%L, %N, %L)",
                            call, chunks(m, parameterStream(m), "_port.encoding"), data, chunks(m, replyStream(m), "_port.encoding"),
                        )
                }
                StreamShapeKind.Upload -> {
                    val data = streamParameter(m)
                    f.addModifiers(KModifier.SUSPEND).addParameter(data, FLOW.parameterizedBy(streamValue(parameterStream(m))))
                    if (query) {
                        val reply = reply(m)
                        f.returns(reply.type)
                            .doc(memberDoc(m, "Calls query `${m.declared}`, uploads [$data], and suspends until its reply. A failed call throws `ClientError`.", argument))
                            .addStatement(
                                "return %L.uploadQuery(%L, %N, %L.maxSize) { callOutcome(%L, it).getOrThrow() }",
                                call, chunks(m, parameterStream(m), "_port.encoding"), data,
                                codecOn(reply, "_port.encoding", m.descriptor, "replyCodec"), codecOn(reply, "_port.encoding", m.descriptor, "replyCodec"),
                            )
                    } else {
                        f.doc(memberDoc(m, "Calls command `${m.declared}`, uploads [$data], and suspends until its acknowledgment. A failed call throws `ClientError`.", argument))
                            .addStatement("%L.upload(%L, %N)", call, chunks(m, parameterStream(m), "_port.encoding"), data)
                    }
                    f
                }
            }.build()
        }

        private fun eventType(): TypeSpec {
            val event = self.nestedClass("Event")
            val builder = TypeSpec.interfaceBuilder(event).addModifiers(KModifier.SEALED)
                .addKdoc("One occurrence of an event of %L.", subject)
            for (m in events) {
                val payload = eventPayload(m)
                builder.addType(
                    TypeSpec.classBuilder(m.camel).addModifiers(KModifier.VALUE).addAnnotation(JvmInline::class)
                        .addKdoc("An occurrence of event `%L`.", m.declared)
                        .addSuperinterface(event)
                        .primaryConstructor(FunSpec.constructorBuilder().addParameter("occurrence", OCCURRENCE.parameterizedBy(payload.type)).build())
                        .addProperty(PropertySpec.builder("occurrence", OCCURRENCE.parameterizedBy(payload.type)).initializer("occurrence").build())
                        .build(),
                )
            }
            return builder.build()
        }

        /** The poll of the next occurrence every client's `nextEvent` makes, on the descriptor, where no member can shadow it. */
        private fun takeEvent(): FunSpec {
            val event = self.nestedClass("Event")
            val code = CodeBlock.builder()
                .addStatement("val buf = %T.allocate(sizes(port.encoding).eventSourceBufferSize)", BYTE_BUFFER)
                .addStatement("val occurrence = port.next(buf) ?: return null")
                .beginControlFlow("if (occurrence.iface != %L)", number())
                .addStatement("throw %T.Contract(%T.UnknownInteraction)", READ_ERROR, CONTRACT)
                .endControlFlow()
                .addStatement("buf.flip()")
                .beginControlFlow("return when (occurrence.ord)")
            for (m in events) {
                code.addStatement(
                    "%L -> %T(%T(checked(%L, buf), occurrence.envelope))",
                    ordinal(m), event.nestedClass(m.camel), OCCURRENCE, codecOn(eventPayload(m), "port.encoding", m.descriptor),
                )
            }
            code.addStatement("else -> throw %T.Contract(%T.UnknownInteraction)", READ_ERROR, CONTRACT).endControlFlow()
            val p = TypeVariableName("P", listOf(EVENT_SOURCE, ENCODED))
            return FunSpec.builder("takeEvent").addModifiers(KModifier.INTERNAL).addTypeVariable(p).addParameter("port", p)
                .returns(event.copy(nullable = true))
                .addKdoc(
                    "Takes the next occurrence of any subscribed event of `%L` from [port], or `null` when none is " +
                        "waiting. An occurrence of another interface, or of an ordinal this one does not declare, throws " +
                        "`ReadError.Contract(Contract.UnknownInteraction)`: the port has already consumed it.",
                    declaredName,
                )
                .addCode(code.build()).build()
        }

        private fun send(m: Member): FunSpec {
            val argument = argument(m)
            val arg = argument.payload
            val argName = argument.name
            val kind = if (m.interaction.hasCommand()) "command" else "query"
            return FunSpec.builder(m.method).addParameter(argName, arg.type).returns(correlation(m))
                .addKdoc(
                    "Sends %L `%L` and returns the correlation of its outcome. A `require` clause that fails throws " +
                        "`SendError.Contract(Contract.PreconditionFailed)`, and nothing is sent.",
                    kind, m.declared,
                )
                .beginControlFlow("if (!%T.require(%N))", m.descriptor, argName)
                .addStatement("throw %T.Contract(%T.PreconditionFailed)", SEND_ERROR, CONTRACT)
                .endControlFlow()
                .addStatement(
                    "return %T(this.port.%L(%L, %L, encoded(%L, %N), null))",
                    correlation(m), kind, number(), ordinal(m), codecOn(arg, "this.port.encoding", m.descriptor), argName,
                )
                .build()
        }

        // -- the publisher and the provider ------------------------------------------

        private fun publisher(): TypeSpec {
            val bounds = buildList<TypeName> {
                if (signals.isNotEmpty()) add(SIGNAL_WRITER)
                if (events.isNotEmpty()) add(EVENT_SINK)
                add(ENCODED)
            }
            val w = TypeVariableName("W", bounds)
            val builder = TypeSpec.classBuilder(ClassName(pkg, "${name}Publisher")).visibility()
                .addKdoc(
                    "The provider face of %L's signals and events. `commit` and each signal's `invalidate` " +
                        "and `touch` are extensions (#9).\n\n%L",
                    subject,
                    catalogThrows("port", "the constructor makes the comparison once, before the port is used"),
                )
                .addTypeVariable(w)
                .primaryConstructor(FunSpec.constructorBuilder().addParameter("port", w).build())
                .addProperty(PropertySpec.builder("port", w, KModifier.INTERNAL).initializer("port").build())
                .addInitializerBlock(CodeBlock.of("%T.checkCatalog(port.catalog)\n%T.checkEncoding(port.encoding)\n", self, self))
            val receiver = Receiver(ClassName(pkg, "${name}Publisher"), bounds, internal)
            for (m in signals) {
                val payload = signalPayload(m)
                builder.addFunction(
                    FunSpec.builder(m.method).addParameter("value", payload.type)
                        .doc(memberDoc(m, "Stages a new value for signal `${m.declared}`, published by `commit`."))
                        .addStatement("port.set(%L, %L, encoded(%L, value))", number(), ordinal(m), codecOn(payload, "port.encoding", m.descriptor)).build(),
                )
                extensions.functions += receiver.extension("invalidate${m.camel}")
                    .addKdoc("Stages the invalid state for signal `%L`, with `Cause.Declared`, published by `commit`.", m.declared)
                    .addStatement("port.invalidate(%L, %L)", number(), ordinal(m)).build()
                extensions.functions += receiver.extension("touch${m.camel}")
                    .addKdoc("Stages a re-affirmation of signal `%L`'s current value, published by `commit`.", m.declared)
                    .addStatement("port.touch(%L, %L)", number(), ordinal(m)).build()
            }
            for (m in events) {
                builder.addFunction(
                    FunSpec.builder(m.method).addParameter("value", eventPayload(m).type)
                        .doc(memberDoc(m, "Raises one occurrence of event `${m.declared}`."))
                        .addStatement(
                            "port.raise(%L, %L, encoded(%L, value), null)",
                            number(), ordinal(m), codecOn(eventPayload(m), "port.encoding", m.descriptor),
                        ).build(),
                )
            }
            if (signals.isNotEmpty()) {
                extensions.functions += receiver.extension("commit").addKdoc("Publishes every staged signal change.")
                    .addStatement("port.commit()").build()
            }
            return builder.build()
        }

        private fun provider(): TypeSpec {
            val builder = TypeSpec.interfaceBuilder(ClassName(pkg, "${name}Provider")).visibility()
                .addKdoc("What an application implements to serve %L's calls, driven by `serve` or `serveAsync`.", subject)
            for (m in commands) {
                val argument = argument(m)
                val arg = argument.payload
                builder.addFunction(
                    FunSpec.builder(m.method).addModifiers(KModifier.ABSTRACT)
                        .addParameter(argument.name, arg.type)
                        .doc(
                            memberDoc(
                                m,
                                "Serves command `${m.declared}`. A command has no failure the application reports (ridl " +
                                    "§6.1); arguments that break their constraints or `require` never reach it.",
                                argument,
                            ),
                        ).build(),
                )
            }
            for (m in queries) {
                val argument = argument(m)
                val arg = argument.payload
                builder.addFunction(
                    FunSpec.builder(m.method).addModifiers(KModifier.ABSTRACT)
                        .addParameter(argument.name, arg.type)
                        .returns(reply(m).type)
                        .doc(
                            memberDoc(
                                m,
                                "Serves query `${m.declared}`. A reply that breaks an `ensure` clause is discarded, and " +
                                    "`ContractBroken` settled.",
                                argument,
                            ),
                        )
                        .build(),
                )
            }
            for (m in streamed) builder.addFunction(streamProvider(m))
            return builder.build()
        }

        /** The provider method of a member with a stream: a stream parameter arrives as a `Flow`, and a reply stream leaves as one. */
        private fun streamProvider(m: Member): FunSpec {
            val argument = argument(m)
            val shape = streamShape(m)!!
            val f = FunSpec.builder(m.method).addModifiers(KModifier.ABSTRACT).addParameter(argument.name, argument.payload.type)
            if (shape != StreamShapeKind.Reply) f.addParameter(streamParameter(m), FLOW.parameterizedBy(streamValue(parameterStream(m))))
            when {
                shape != StreamShapeKind.Upload -> f.returns(FLOW.parameterizedBy(streamValue(replyStream(m))))
                    .doc(memberDoc(m, "Serves query `${m.declared}`: the flow it returns is the reply stream, and its end settles the claim.", argument))
                m.interaction.hasQuery() -> f.addModifiers(KModifier.SUSPEND).returns(reply(m).type)
                    .doc(memberDoc(m, "Serves query `${m.declared}`. Collecting the stream parameter throws the `CallError` it stopped with, which settles the call.", argument))
                else -> f.addModifiers(KModifier.SUSPEND)
                    .doc(memberDoc(m, "Serves command `${m.declared}`, already acknowledged. Collecting the stream parameter throws the `CallError` it stopped with.", argument))
            }
            return f.build()
        }

        /**
         * The Rust `dispatch`: one pass over the claims already waiting, each
         * settled — an unknown interface or ordinal `UnknownInteraction`, bytes
         * that fail their structure `Transport.Corrupt`, a constraint
         * `InvalidValue`, a failed `require` `PreconditionFailed`, a failed
         * `ensure` `ContractBroken`. A command settles before its provider
         * method runs, a query after. A query's reply refused as too large is
         * settled again with `Transport.Corrupt`, and a query that is not
         * streamed counts by that second settlement. It returns the settlements
         * the handler accepted.
         */
        private fun dispatch(): FunSpec {
            val provider = ClassName(pkg, "${name}Provider")
            val code = CodeBlock.builder()
                .beginControlFlow("if (buffer.capacity() < sizes(handler.encoding).maxBufferSize)")
                .addStatement("return 0")
                .endControlFlow()
                .addStatement("var settled = 0")
                .addStatement("var left = budget")
                .beginControlFlow("while (true)")
                .addStatement("if (until != null && until.hasPassedNow()) return settled")
                .beginControlFlow("if (left == 0)")
                .addStatement("onBudgetSpent()")
                .addStatement("return settled")
                .endControlFlow()
                .addStatement("buffer.clear()")
                // Only the claim read is the handler's failure: a provider's own ReadError passes unchanged.
                .beginControlFlow("val claim = try")
                .addStatement("handler.nextClaim(buffer)")
                .nextControlFlow("catch (e: %T.ShortClaim)", READ_ERROR)
                // Arguments that do not fit the claim buffer are larger than any valid encoding of this
                // interface's members, so the claim is settled Corrupt unread, whichever member it names. A
                // refused settlement ends the pass: the runtime keeps that claim the next one (driftsys/ridl#569).
                .addStatement("if (!settle(handler, e.claim, %T.failure(%T.Corrupt))) return settled", RESULT, TRANSPORT)
                .addStatement("left -= 1")
                .addStatement("settled += 1")
                .addStatement("continue")
                .nextControlFlow("catch (e: %T)", READ_ERROR)
                .addStatement("throw %T.Claim(e)", PROVIDER_ERROR)
                .endControlFlow()
                .addStatement("if (claim == null) return settled")
                .addStatement("left -= 1")
                .addStatement("val args = buffer.duplicate()")
                .addStatement("args.flip()")
                .beginControlFlow("val accepted = if (claim.iface != number)")
                .addStatement("settle(handler, claim.id, %T.failure(%T.UnknownInteraction))", RESULT, CONTRACT)
                .nextControlFlow("else when (claim.ord)")
            // The decoded argument is always `arg`: a ridl parameter's own name could shadow a local here.
            val value = "arg"
            for (m in commands) {
                val arg = argument(m).payload
                code.beginControlFlow("%L ->", ordinal(m))
                    .addStatement("callOutcome(%L, args).fold(", codecOn(arg, "handler.encoding", m.descriptor))
                    .indent()
                    .beginControlFlow("{ %L ->", value)
                    .beginControlFlow("if (!%T.require(%L))", m.descriptor, value)
                    .addStatement("settle(handler, claim.id, %T.failure(%T.PreconditionFailed))", RESULT, CONTRACT)
                    .nextControlFlow("else")
                    .addStatement("val ok = settle(handler, claim.id, %T.success(%T.allocate(0)))", RESULT, BYTE_BUFFER)
                    .addStatement("provider.%N(%L)", m.method, value)
                    .addStatement("ok")
                    .endControlFlow()
                    .endControlFlow()
                    .addStatement(", { settle(handler, claim.id, %T.failure(it)) },", RESULT)
                    .unindent()
                    .addStatement(")")
                    .endControlFlow()
            }
            for (m in queries) {
                val arg = argument(m).payload
                val reply = reply(m)
                code.beginControlFlow("%L ->", ordinal(m))
                    .addStatement("callOutcome(%L, args).fold(", codecOn(arg, "handler.encoding", m.descriptor))
                    .indent()
                    .beginControlFlow("{ %L ->", value)
                    .beginControlFlow("if (!%T.require(%L))", m.descriptor, value)
                    .addStatement("settle(handler, claim.id, %T.failure(%T.PreconditionFailed))", RESULT, CONTRACT)
                    .nextControlFlow("else")
                    .addStatement("val reply = provider.%N(%L)", m.method, value)
                    .beginControlFlow("if (!%T.ensure(%L, reply))", m.descriptor, value)
                    .addStatement("settle(handler, claim.id, %T.failure(%T.ContractBroken))", RESULT, CONTRACT)
                    .nextControlFlow("else")
                    .addStatement("buffer.clear()")
                    .addStatement("%L.encode(reply, buffer)", codecOn(reply, "handler.encoding", m.descriptor, "replyCodec"))
                    .addStatement("buffer.flip()")
                    .addStatement("settleReply(handler, claim.id, buffer)")
                    .endControlFlow()
                    .endControlFlow()
                    .endControlFlow()
                    .addStatement(", { settle(handler, claim.id, %T.failure(it)) },", RESULT)
                    .unindent()
                    .addStatement(")")
                    .endControlFlow()
            }
            for (m in streamed) {
                val arg = argument(m).payload
                code.beginControlFlow("%L ->", ordinal(m))
                    .addStatement("callOutcome(%L, args).fold(", codecOn(arg, "handler.encoding", m.descriptor))
                    .indent()
                    .beginControlFlow("{ %L ->", value)
                    .beginControlFlow("if (!%T.require(%L))", m.descriptor, value)
                    .addStatement("settle(handler, claim.id, %T.failure(%T.PreconditionFailed))", RESULT, CONTRACT)
                    .nextControlFlow("else")
                    .add(drive(m, value))
                    .endControlFlow()
                    .endControlFlow()
                    .addStatement(", { settle(handler, claim.id, %T.failure(it)) },", RESULT)
                    .unindent()
                    .addStatement(")")
                    .endControlFlow()
            }
            code.addStatement("else -> settle(handler, claim.id, %T.failure(%T.UnknownInteraction))", RESULT, CONTRACT)
                .endControlFlow()
                .addStatement("if (accepted) settled += 1")
                .endControlFlow()
            return FunSpec.builder("dispatch")
                .addKdoc(
                    "Settles every claim of %L that is waiting, and returns how many the handler accepted, a " +
                        "streamed query counting once its coroutine is started, before it settles. It " +
                        "does not wait. [buffer] holds the arguments and then the reply, so it is at least the " +
                        "`maxBufferSize` of the size table in [handler]'s encoding; a shorter one returns 0 and consumes nothing.\n\nEvery claim taken is settled: an unknown " +
                        "interface or ordinal `UnknownInteraction`, bytes that fail their structure `Transport.Corrupt`, a " +
                        "constraint `InvalidValue`, a failed `require` `PreconditionFailed`, a failed `ensure` " +
                        "`ContractBroken`. A command is settled before its provider method runs, because its " +
                        "acknowledgment is a delivery acknowledgment (ridl §6.1); a query after, with the reply. A reply " +
                        "refused as too large is settled again with `Transport.Corrupt`, and a query that is not " +
                        "streamed counts by that second settlement. A claim whose arguments do not fit that size, " +
                        "reported as `ReadError.ShortClaim`, is larger " +
                        "than any valid encoding of this interface's members: it is settled `Transport.Corrupt` by its " +
                        "id without being read, whichever interface or member it names, and when the handler refuses " +
                        "that settlement the pass ends at once, because the runtime keeps that claim the next one " +
                        "(driftsys/ridl#569). Any other read failure of the handler is thrown as `ProviderError.Claim`. " +
                        "Past [until], when it is set, it takes no further claim, so a claim stream that never ends " +
                        "cannot hold it. It takes at most [budget] claims, whether or not their settlement is accepted, " +
                        "except an oversized claim whose settlement is refused; when it stops at that bound, claims may " +
                        "still be waiting, and it calls [onBudgetSpent] (driftsys/ridl#568).",
                    subject,
                )
                .addModifiers(KModifier.INTERNAL).addTypeVariable(TypeVariableName("H", handlerBounds(wakes = streamed.isNotEmpty())))
                .addParameter("handler", TypeVariableName("H")).addParameter("provider", provider).addParameter("buffer", BYTE_BUFFER)
                .apply { if (streamed.isNotEmpty()) addParameter("scope", COROUTINE_SCOPE) }
                .addParameter(ParameterSpec.builder("until", VALUE_TIME_MARK.copy(nullable = true)).defaultValue("null").build())
                .addParameter(ParameterSpec.builder("budget", INT).defaultValue("%T.MAX_VALUE", INT).build())
                .addParameter(ParameterSpec.builder("onBudgetSpent", LambdaTypeName.get(returnType = UNIT)).defaultValue("{}").build())
                .returns(INT).addCode(code.build()).build()
        }
    }
}
