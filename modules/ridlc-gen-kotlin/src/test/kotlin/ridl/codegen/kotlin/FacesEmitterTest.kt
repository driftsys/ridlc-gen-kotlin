package ridl.codegen.kotlin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ridl.codegen.kotlin.types.EmittedFaces
import ridl.codegen.kotlin.types.FacesEmitter
import ridl.codegen.kotlin.types.Links
import com.google.protobuf.ByteString
import ridl.codegen.v1.ModelOuterClass.AbsentCause
import ridl.codegen.v1.ModelOuterClass.Catalog
import ridl.codegen.v1.ModelOuterClass.Clause
import ridl.codegen.v1.ModelOuterClass.Comparison
import ridl.codegen.v1.ModelOuterClass.ComparisonOp
import ridl.codegen.v1.ModelOuterClass.Constraint
import ridl.codegen.v1.ModelOuterClass.DeclKind
import ridl.codegen.v1.ModelOuterClass.Declaration
import ridl.codegen.v1.ModelOuterClass.DocLink
import ridl.codegen.v1.ModelOuterClass.CommandShape
import ridl.codegen.v1.ModelOuterClass.ContractKind
import ridl.codegen.v1.ModelOuterClass.DottedName
import ridl.codegen.v1.ModelOuterClass.EventShape
import ridl.codegen.v1.ModelOuterClass.Family
import ridl.codegen.v1.ModelOuterClass.Init
import ridl.codegen.v1.ModelOuterClass.Interaction
import ridl.codegen.v1.ModelOuterClass.InteractionSlot
import ridl.codegen.v1.ModelOuterClass.Interface
import ridl.codegen.v1.ModelOuterClass.IntWidth
import ridl.codegen.v1.ModelOuterClass.Model
import ridl.codegen.v1.ModelOuterClass.Param
import ridl.codegen.v1.ModelOuterClass.Payload
import ridl.codegen.v1.ModelOuterClass.PayloadSizes
import ridl.codegen.v1.ModelOuterClass.PodbufProjection
import ridl.codegen.v1.ModelOuterClass.SizeAbsent
import ridl.codegen.v1.ModelOuterClass.SizeState
import ridl.codegen.v1.ModelOuterClass.Scalar
import ridl.codegen.v1.ModelOuterClass.ScalarClass
import ridl.codegen.v1.ModelOuterClass.Service
import ridl.codegen.v1.ModelOuterClass.Shape
import ridl.codegen.v1.ModelOuterClass.SignalShape
import ridl.codegen.v1.ModelOuterClass.StreamForm
import ridl.codegen.v1.ModelOuterClass.StreamShape
import ridl.codegen.v1.ModelOuterClass.StreamType
import ridl.codegen.v1.ModelOuterClass.Timing
import ridl.codegen.v1.ModelOuterClass.TimingMode
import ridl.codegen.v1.ModelOuterClass.Spellings
import ridl.codegen.v1.ModelOuterClass.Type
import ridl.codegen.v1.ModelOuterClass.TupleRef
import ridl.codegen.v1.ModelOuterClass.TypeRef
import ridl.codegen.v1.ModelOuterClass.Visibility
import ridl.codegen.v1.ModelOuterClass.Fallible
import ridl.codegen.v1.ModelOuterClass.FbRoot
import ridl.codegen.v1.ModelOuterClass.FbUnbounded
import ridl.codegen.v1.ModelOuterClass.Field
import ridl.codegen.v1.ModelOuterClass.FixedShape
import ridl.codegen.v1.ModelOuterClass.FlatBuffersProjection
import ridl.codegen.v1.ModelOuterClass.InducedName
import ridl.codegen.v1.ModelOuterClass.InducedTuple
import ridl.codegen.v1.ModelOuterClass.InteractionPath
import ridl.codegen.v1.ModelOuterClass.QueryShape
import ridl.codegen.v1.ModelOuterClass.Reply
import ridl.codegen.v1.Plugin

/** What `Faces.kt` skips, and how: an interface the face cannot carry is a warning, not a failed package. */
class FacesEmitterTest {
    private val options = Options("kt.demo", listOf(WireEncoding.FlatBuffers))

    /** A catalog hash no placeholder spells: bytes 1 to 32. */
    private val hash = ByteArray(32) { (it + 1).toByte() }

    /** Package `kt.demo`, with its catalog. */
    private fun demo() = Model.newBuilder().setName(DottedName.newBuilder().setDotted("kt.demo"))
        .setCatalog(Catalog.newBuilder().setPackage("kt.demo").setHash(ByteString.copyFrom(hash)))

    private fun spelled(name: String) = Spellings.newBuilder().setDeclared(name).setCamel(name.replaceFirstChar(Char::uppercaseChar)).build()

    private fun model(command: CommandShape): Model {
        val interaction = Interaction.newBuilder().setName(spelled("go")).setCommand(command)
        val iface = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1)
            .addSlots(InteractionSlot.newBuilder().setOrdinal(1).setInteraction(interaction))
        return demo().addInterfaces(iface).build()
    }

    @Test
    fun `a call whose parameter has no type skips its interface with a warning`() {
        val command = CommandShape.newBuilder()
            .addParams(Param.newBuilder().setName(spelled("a")))
            .addParams(Param.newBuilder().setName(spelled("b")))
            .build()
        val emitted = FacesEmitter(model(command), options).emit()
        assertNull(emitted.text, "no interface is left to face")
        assertEquals(emptyList<String>(), emitted.errors)
        val warning = emitted.warnings.single()
        assertTrue("`kt.demo.Drive`" in warning && "declares a parameter with no type" in warning, warning)
    }

    /**
     * Package `kt.demo` with `Level` and interface `Drive`, whose command `go`
     * takes two `Level`s and so sends `DriveGoParams`, the struct the
     * lowering induced at `Model.tuples[0]` (driftsys/ridl#713); a root
     * bounds it when [bounded].
     */
    private fun induced(bounded: Boolean): Model {
        val param = { name: String -> Param.newBuilder().setName(spelled(name)).setType(Type.newBuilder().setNamed(level)) }
        val field = { name: String -> Field.newBuilder().setName(spelled(name)).setType(Type.newBuilder().setNamed(level)) }
        val command = CommandShape.newBuilder().addParams(param("a").setDoc("The first.")).addParams(param("b"))
            .setRequestTuple(TupleRef.newBuilder().setIndex(0))
        val tuple = InducedTuple.newBuilder()
            .setName(InducedName.newBuilder().setRust("DriveGoParams"))
            .addFields(field("a")).addFields(field("b"))
            .setInteraction(InteractionPath.newBuilder().setInterface(0).setSlot(0).addSegments("Params"))
        val root = FbRoot.newBuilder().setTuple(0)
        if (bounded) root.setMaxSize(40) else root.setUnbounded(FbUnbounded.getDefaultInstance())
        return model(command.build()).toBuilder().addDeclarations(scalar("Level")).addTuples(tuple)
            .setFlatbuffers(FlatBuffersProjection.newBuilder().addRoots(root)).build()
    }

    @Test
    fun `a call with any other parameter list sends the struct the lowering induced for it`() {
        val text = checkNotNull(FacesEmitter(induced(bounded = true), options).emit().text)
        assertTrue("public fun go(args: DriveGoParams) {" in text, text)
        assertTrue("PayloadInfo(\"DriveGoParams\")" in text, "the member row names the induced struct\n$text")
        assertTrue("listOf(DriveGoParamsCodec.maxSize.toULong())" in text, "the size table reserves its codec's bound\n$text")
        assertTrue("fun go(args: DriveGoParams)\n" in text, "the provider takes it too\n$text")
        val listed = "   * @param args The arguments, one property per parameter:\n   * - `a`: The first.\n   * - `b`\n   */\n"
        assertEquals(3, Regex(Regex.escape(listed) + "  public (suspend )?fun go\\(").findAll(text).count(), "each call method lists the parameters\n$text")
    }

    @Test
    fun `an induced struct with no finite bound skips its interface with a warning`() {
        val emitted = FacesEmitter(induced(bounded = false), options).emit()
        assertNull(emitted.text)
        val warning = emitted.warnings.single()
        assertTrue("`kt.demo.DriveGoParams` has no finite FlatBuffers bound" in warning, warning)
    }

    @Test
    fun `a fallible reply skips its interface with a warning`() {
        val query = QueryShape.newBuilder()
            .addParams(Param.newBuilder().setName(spelled("level")).setType(Type.newBuilder().setNamed(level)))
            .setRequest(Payload.newBuilder().setType(level).setFlatbuffersMaxSize(43))
            .setReply(Reply.newBuilder().setFallible(Fallible.getDefaultInstance()))
        val interaction = Interaction.newBuilder().setName(spelled("probe")).setQuery(query)
        val iface = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1)
            .addSlots(InteractionSlot.newBuilder().setOrdinal(1).setInteraction(interaction))
        val emitted = FacesEmitter(demo().addDeclarations(scalar("Level")).addInterfaces(iface).build(), options).emit()
        val warning = emitted.warnings.single()
        assertTrue("query `probe`'s reply is a fallible `T | E`, which the face does not carry" in warning, warning)
    }

    @Test
    fun `a clause the translator refuses names the clause and the reason`() {
        val level = TypeRef.newBuilder().setReference("Level").setResolved(true).setIndex(0).setKind(DeclKind.DECL_KIND_SCALAR)
        val scalar = Declaration.newBuilder().setName(spelled("Level")).setScalar(
            Scalar.newBuilder().setClass_(ScalarClass.SCALAR_CLASS_INTEGER).setIntWidth(IntWidth.INT_WIDTH_U8)
                .setConstraint(Constraint.newBuilder().setMin("0").setMax("100")),
        )
        val refused = Clause.newBuilder().setKind(ContractKind.CONTRACT_KIND_REQUIRE)
            .setSource("level * 2 > 3").setRefused("an arithmetic subject").build()
        val command = CommandShape.newBuilder()
            .addParams(Param.newBuilder().setName(spelled("level")).setType(Type.newBuilder().setNamed(level)))
            .setRequest(Payload.newBuilder().setType(level).setFlatbuffersMaxSize(43))
            .addClauses(refused).build()
        val model = model(command).toBuilder().addDeclarations(scalar).build()
        val warning = FacesEmitter(model, options).emit().warnings.single()
        assertTrue("`level * 2 > 3`" in warning && "an arithmetic subject" in warning, warning)
    }

    /** The faces of a command `go(rate: Rate)` over a float `Rate`, required to compare [op] with [literal]. */
    private fun floatClause(op: ComparisonOp, literal: String): EmittedFaces {
        val rate = TypeRef.newBuilder().setReference("Rate").setResolved(true).setIndex(0).setKind(DeclKind.DECL_KIND_SCALAR)
        val scalar = Declaration.newBuilder().setName(spelled("Rate"))
            .setScalar(Scalar.newBuilder().setClass_(ScalarClass.SCALAR_CLASS_FLOAT))
        val clause = Clause.newBuilder().setKind(ContractKind.CONTRACT_KIND_REQUIRE).setSource("rate ? $literal")
            .setComparison(Comparison.newBuilder().setOp(op).setLiteral(literal).setParam(0))
        val command = CommandShape.newBuilder()
            .addParams(Param.newBuilder().setName(spelled("rate")).setType(Type.newBuilder().setNamed(rate)))
            .setRequest(Payload.newBuilder().setType(rate).setFlatbuffersMaxSize(43))
            .addClauses(clause).build()
        return FacesEmitter(model(command).toBuilder().addDeclarations(scalar).build(), options).emit()
    }

    @Test
    fun `a float bound rounds in the direction that keeps the exact comparison`() {
        // ridl 0.20.0: rounding `0.1` to nearest gives `0.1`, which is above the
        // exact tenth, so `rate <= 0.1` accepted a value the contract forbids.
        for ((op, bound) in listOf(
            ComparisonOp.COMPARISON_OP_LE to "0.09999999999999999",
            ComparisonOp.COMPARISON_OP_GT to "0.09999999999999999",
            ComparisonOp.COMPARISON_OP_GE to "0.1",
            ComparisonOp.COMPARISON_OP_LT to "0.1",
        )) {
            val text = checkNotNull(floatClause(op, "0.1").text) { op.name }
            val symbol = mapOf("COMPARISON_OP_LE" to "<=", "COMPARISON_OP_GT" to ">", "COMPARISON_OP_GE" to ">=", "COMPARISON_OP_LT" to "<")
            assertTrue("Boolean = args.value ${symbol[op.name]} $bound\n" in text, "${op.name}\n$text")
        }
    }

    @Test
    fun `an exact float literal is printed as a Kotlin double`() {
        val text = checkNotNull(floatClause(ComparisonOp.COMPARISON_OP_EQ, "+.5").text)
        assertTrue("Boolean = args.value == 0.5\n" in text, text)
    }

    @Test
    fun `an inexact float equality skips its interface with the Rust face's reason`() {
        for (op in listOf(ComparisonOp.COMPARISON_OP_EQ, ComparisonOp.COMPARISON_OP_NE)) {
            val emitted = floatClause(op, "0.1")
            assertNull(emitted.text)
            val warning = emitted.warnings.single()
            assertTrue(
                "cannot translate contract clause `rate ? 0.1`: the literal has no exact binary64 value, " +
                    "so `==` and `!=` cannot be checked exactly" in warning,
                warning,
            )
        }
    }

    @Test
    fun `a float literal outside the finite range is refused, not clamped`() {
        for (op in listOf(ComparisonOp.COMPARISON_OP_LT, ComparisonOp.COMPARISON_OP_GE)) {
            val warning = floatClause(op, "-1e999").warnings.single()
            assertTrue("the literal is outside the finite binary64 range" in warning, warning)
        }
        val warning = floatClause(ComparisonOp.COMPARISON_OP_LE, "1e10001").warnings.single()
        assertTrue("the literal cannot be read as an exact decimal" in warning, warning)
    }

    /**
     * The faces of a command `push` over `Level` that takes `limit: Level` and
     * a stream of `Level`s, the stream first when [streamFirst], required to
     * compare the parameter at declared index [subject] with 0.
     */
    private fun uploadClause(streamFirst: Boolean, subject: Int): EmittedFaces {
        val limit = Param.newBuilder().setName(spelled("limit")).setType(Type.newBuilder().setNamed(level)).build()
        val data = Param.newBuilder().setName(spelled("data"))
            .setType(Type.newBuilder().setStream(StreamType.newBuilder().setNamed(level))).build()
        val clause = Clause.newBuilder().setKind(ContractKind.CONTRACT_KIND_REQUIRE).setSource("limit > 0")
            .setComparison(
                Comparison.newBuilder().setOp(ComparisonOp.COMPARISON_OP_GT).setLiteral("0")
                    .setLiteralClass(ScalarClass.SCALAR_CLASS_INTEGER).setParam(subject),
            )
        val command = CommandShape.newBuilder()
            .addAllParams(if (streamFirst) listOf(data, limit) else listOf(limit, data))
            .setRequest(levelPayload())
            .addClauses(clause)
        val interaction = Interaction.newBuilder().setName(spelled("push")).setCommand(command)
            .addStreams(StreamShape.newBuilder().setNo(1).setForm(StreamForm.STREAM_FORM_ELEMENTS).setElement(level))
        val iface = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1)
            .addSlots(InteractionSlot.newBuilder().setOrdinal(1).setInteraction(interaction))
        return FacesEmitter(demo().addDeclarations(scalar("Level")).addInterfaces(iface).build(), options).emit()
    }

    @Test
    fun `a require beside a stream parameter reads the parameter at its declared index`() {
        // ridl 0.18.0 (driftsys/ridl#1289): the subject keeps the declared index, 1 when the stream comes first.
        for ((streamFirst, subject) in listOf(false to 0, true to 1)) {
            val emitted = uploadClause(streamFirst, subject)
            assertEquals(emptyList<String>(), emitted.warnings, "streamFirst=$streamFirst")
            val text = checkNotNull(emitted.text) { "streamFirst=$streamFirst" }
            assertTrue("Boolean = args.value > 0L\n" in text, "streamFirst=$streamFirst\n$text")
        }
    }

    @Test
    fun `a require whose subject is the stream parameter skips its interface with a warning`() {
        for ((streamFirst, subject) in listOf(false to 1, true to 0)) {
            val emitted = uploadClause(streamFirst, subject)
            assertNull(emitted.text, "streamFirst=$streamFirst")
            val warning = emitted.warnings.single()
            assertTrue("cannot translate contract clause `limit > 0`: no accepted comparison" in warning, warning)
        }
    }

    @Test
    fun `the descriptor's catalog is the model's, hash included`() {
        val iface = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1).addSlots(command(1, "set", "Set"))
        val text = checkNotNull(faces("Level", iface = iface).text)
        assertTrue("CatalogRef(\"kt.demo\", CatalogHash(byteArrayOf(${hash.joinToString()})))" in text, text)
    }

    @Test
    fun `the descriptor's catalog is named after the unit, not the source package`() {
        // ridl 0.7.0: one catalog per unit, so a subpackage's `Catalog.package` is the unit's name.
        val iface = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(3).addSlots(command(1, "set", "Set"))
        val model = demo().setName(DottedName.newBuilder().setDotted("kt.demo.cluster"))
            .addDeclarations(scalar("Level")).addInterfaces(iface).build()
        val text = checkNotNull(FacesEmitter(model, options).emit().text)
        assertTrue("CatalogRef(\"kt.demo\", CatalogHash(" in text, text)
        assertTrue("\"kt.demo.cluster\"" !in text, text)
    }

    @Test
    fun `an empty catalog name is written as it is, as the Rust backend writes it`() {
        // #65: no fallback to `Model.name`, which names the source package, not the unit.
        // The Rust backend's `catalog_name` reads `Catalog.package` with `unwrap_or_default`.
        val iface = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1).addSlots(command(1, "set", "Set"))
        val model = demo().setCatalog(Catalog.newBuilder().setHash(ByteString.copyFrom(hash)))
            .addDeclarations(scalar("Level")).addInterfaces(iface).build()
        val text = checkNotNull(FacesEmitter(model, options).emit().text)
        assertTrue("CatalogRef(\"\", CatalogHash(" in text, text)
    }

    @Test
    fun `a catalog hash that is not 32 bytes refuses the package`() {
        for (size in listOf(0, 31, 33)) {
            val model = demo().setCatalog(Catalog.newBuilder().setPackage("kt.demo").setHash(ByteString.copyFrom(ByteArray(size))))
            val request = Plugin.CodegenRequest.newBuilder().setSchema(SCHEMA).addOptions(Plugin.BackendOption.newBuilder().setKey("encodings").setValue("flatbuffers")).setModel(model).build()
            val response = Generator.generate(request)
            assertEquals(0, response.filesCount, "no file for a $size-byte hash")
            assertEquals(
                listOf("$PLUGIN: malformed codegen model: `Catalog.hash` is $size bytes, not 32"),
                response.diagnosticsList.map { it.message },
            )
        }
    }

    @Test
    fun `a skipped interface leaves the package generated, with the warning in the response`() {
        val command = CommandShape.newBuilder().addParams(Param.newBuilder().setName(spelled("a"))).addParams(Param.newBuilder().setName(spelled("b"))).build()
        val request = Plugin.CodegenRequest.newBuilder().setSchema(SCHEMA).addOptions(Plugin.BackendOption.newBuilder().setKey("encodings").setValue("flatbuffers")).setModel(model(command)).build()
        val response = Generator.generate(request)
        assertEquals(listOf("kt/demo/Types.kt", "kt/demo/Codec.kt"), response.filesList.map { it.path })
        assertEquals(Plugin.DiagnosticSeverity.DIAGNOSTIC_SEVERITY_WARNING, response.diagnosticsList.single().severity)
    }

    private val level = TypeRef.newBuilder().setReference("Level").setResolved(true).setIndex(0).setKind(DeclKind.DECL_KIND_SCALAR)

    private fun scalar(name: String) = Declaration.newBuilder().setName(spelled(name)).setScalar(
        Scalar.newBuilder().setClass_(ScalarClass.SCALAR_CLASS_INTEGER).setIntWidth(IntWidth.INT_WIDTH_U8),
    )

    /** A command taking one `Level`, spelled [declared] and [camel]. */
    private fun command(ordinal: Int, declared: String, camel: String) = InteractionSlot.newBuilder().setOrdinal(ordinal).setInteraction(
        Interaction.newBuilder().setName(Spellings.newBuilder().setDeclared(declared).setCamel(camel)).setCommand(
            CommandShape.newBuilder()
                .addParams(Param.newBuilder().setName(spelled("level")).setType(Type.newBuilder().setNamed(level)))
                .setRequest(Payload.newBuilder().setType(level).setFlatbuffersMaxSize(43)),
        ),
    )

    private fun faces(vararg declarations: String, iface: Interface.Builder) = FacesEmitter(
        demo()
            .addAllDeclarations(declarations.map { scalar(it).build() }).addInterfaces(iface).build(),
        options,
    ).emit()

    /** The error diagnostics of the whole plugin over [declarations] and [iface]. */
    private fun refusals(vararg declarations: String, iface: Interface.Builder): List<String> = Generator.generate(
        Plugin.CodegenRequest.newBuilder().setSchema(SCHEMA).addOptions(Plugin.BackendOption.newBuilder().setKey("encodings").setValue("flatbuffers")).setModel(
            demo()
                .addAllDeclarations(declarations.map { scalar(it).build() }).addInterfaces(iface),
        ).build(),
    ).diagnosticsList.filter { it.severity == Plugin.DiagnosticSeverity.DIAGNOSTIC_SEVERITY_ERROR }.map { it.message }

    @Test
    fun `two generated types of one name refuse the package, naming both sources`() {
        val iface = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1)
            .addSlots(command(1, "set", "Set")).addSlots(command(2, "set_call", "SetCall"))
        assertEquals(emptyList<String>(), faces("Level", iface = iface).warnings, "the face is not skipped")
        assertEquals(
            listOf(
                "$PLUGIN: `DriveSetCall` is generated twice in package `kt.demo`: for the descriptor of member `set_call` " +
                    "of interface `Drive`, and for the call of member `set` of interface `Drive`; rename one of them",
            ),
            refusals("Level", iface = iface),
        )
    }

    @Test
    fun `a generated type named like a declared one refuses the package`() {
        val iface = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1).addSlots(command(1, "set", "Set"))
        val refusal = refusals("Level", "DriveSet", iface = iface).single()
        assertTrue("for declaration `DriveSet`, and for the descriptor of member `set` of interface `Drive`" in refusal, refusal)
    }

    @Test
    fun `a declaration named like the call base keeps its interface`() {
        val iface = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1).addSlots(command(1, "set", "Set"))
        val emitted = faces("Level", "InteractionCall", iface = iface)
        assertEquals(emptyList<String>(), emitted.warnings)
        assertTrue("internal abstract class InteractionCall_<" in checkNotNull(emitted.text))
    }

    @Test
    fun `an interaction's family and a command's shape change nothing the face emits`() {
        // #88: ridl 0.10 carries both, and every interaction ridl emits is still a dispatch one; the face reads neither.
        fun drive(family: Family, shape: Shape) = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1)
            .addSlots(command(1, "set", "Set").apply { interactionBuilder.setFamily(family).commandBuilder.setShape(shape) })
        assertEquals(
            faces("Level", iface = drive(Family.FAMILY_DISPATCH, Shape.SHAPE_NONE)).text,
            faces("Level", iface = drive(Family.FAMILY_INTENT, Shape.SHAPE_TOGGLE)).text,
        )
    }

    @Test
    fun `an interaction's doc and rules reach every method a user calls or implements for it, and no internal one`() {
        // #86, ADR-0028 decisions 6 and 7.
        val rule = ridl.codegen.v1.ModelOuterClass.Rule.newBuilder().setText("require `level < 100`")
        val iface = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1).addSlots(
            command(1, "set", "Set").apply {
                interactionBuilder.setDoc("Sets the level.").addRules(rule)
                    .commandBuilder.getParamsBuilder(0).setDoc("The new level.")
            },
        )
        val text = checkNotNull(faces("Level", iface = iface).text)
        val documented = "   * Sets the level.\n   *\n   * %s\n   *\n   * Rules:\n   * - require `level < 100`\n   *\n   * @param level The new level.\n   */\n"
        for ((sentence, signature) in listOf(
            "Calls command `set` and waits for its outcome." to "  public fun `set`(level: Level) {",
            "Calls command `set` and suspends until its outcome." to "  public suspend fun `set`(level: Level) {",
        )) {
            assertTrue(documented.format(sentence) + signature in text, "$signature\n$text")
        }
        assertTrue("Serves command `set`." in text && "@param level The new level.\n   */\n  public fun `set`(level: Level)\n" in text, text)
        assertEquals(3, Regex("Sets the level\\.").findAll(text).count(), "the blocking and suspending clients and the provider, not the poll face")
    }

    @Test
    fun `a signal's doc comes before the whole sentence of its read`() {
        val signal = slot(1, "level", "Level", signal = true).apply { interactionBuilder.setDoc("The fill level.") }
        val iface = Interface.newBuilder().setDeclared(spelled("Gauge")).setNumber(1).addSlots(signal)
        val level = scalar("Level").setInit(Init.newBuilder().setDerivable(true).setValue("0").setOneLevel(true)).build()
        val text = checkNotNull(FacesEmitter(demo().addDeclarations(level).addInterfaces(iface).build(), options).emit().text)
        val sentence = "Reads signal `level`, with the provenance, freshness and envelope the runtime resolved. A channel with no " +
            "value under `Init` or `Invalid` holds its init value. A payload that fails its check is `Provenance.Invalid` with " +
            "what was detected: the runtime keeps the last good value, or the init value when there is none " +
            "(`SignalReader.checkWith`)."
        assertTrue("   * The fill level.\n   *\n   * $sentence\n   */\n  public fun level(): Sample<Level> {" in text, text)
    }

    @Test
    fun `an internal interface has its descriptors, internal, and no face`() {
        // driftsys/ridl#832: the Rust backend gives an internal interface no face and crate-visible descriptors.
        val iface = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1)
            .setVisibility(ridl.codegen.v1.ModelOuterClass.Visibility.VISIBILITY_INTERNAL)
            .addSlots(slot(1, "level", "Level", signal = true))
            .addSlots(slot(2, "alarm", "Alarm", signal = false))
            .addSlots(command(3, "set", "Set"))
        val level = scalar("Level").setInit(Init.newBuilder().setDerivable(true).setValue("0").setOneLevel(true)).build()
        val emitted = FacesEmitter(demo().addDeclarations(level).addInterfaces(iface).build(), options).emit()
        assertEquals(emptyList<String>(), emitted.warnings)
        val text = checkNotNull(emitted.text)
        for (descriptor in listOf("Drive", "DriveLevel", "DriveAlarm", "DriveSet")) {
            assertTrue("internal object $descriptor :" in text, "$descriptor is an internal descriptor\n$text")
        }
        assertTrue("override fun sizes(encoding: Encoding): Sizes" in text, "the size table is a descriptor's\n$text")
        val face = listOf(
            "DriveClient", "DrivePollClient", "DriveAsyncClient", "DrivePublisher", "DriveProvider", "DriveSetCall", "SetCorrelation",
            "sealed interface Event", "fun dispatch", "fun serve", "fun checkCatalog", "fun checkEncoding", "fun takeEvent", "fun encoded",
            "fun settle",
        )
        for (item in face) assertFalse(item in text, "no `$item`, which only a face uses\n$text")
    }

    /** A signal, or an event, named [declared] and [camel], over one `Level`. */
    private fun slot(ordinal: Int, declared: String, camel: String, signal: Boolean) = InteractionSlot.newBuilder().setOrdinal(ordinal)
        .setInteraction(
            Interaction.newBuilder().setName(Spellings.newBuilder().setDeclared(declared).setCamel(camel)).apply {
                val payload = Payload.newBuilder().setType(level).setFlatbuffersMaxSize(8)
                if (signal) setSignal(SignalShape.newBuilder().setPayload(payload)) else setEvent(EventShape.newBuilder().setPayload(payload))
            },
        )

    /** The `Faces.kt` of a signal-only interface `Gauge` whose one signal `level` carries [timing]. */
    private fun gauge(timing: Timing?): String {
        val signal = slot(1, "level", "Level", signal = true).apply {
            if (timing != null) interactionBuilder.setTiming(timing)
        }
        val iface = Interface.newBuilder().setDeclared(spelled("Gauge")).setNumber(1).addSlots(signal)
        val level = scalar("Level").setInit(Init.newBuilder().setDerivable(true).setValue("0").setOneLevel(true)).build()
        return checkNotNull(FacesEmitter(demo().addDeclarations(level).addInterfaces(iface).build(), options).emit().text)
    }

    private fun timing(mode: TimingMode, min: String?, max: String?) = Timing.newBuilder().setMode(mode)
        .apply { if (min != null) setMinUs(min) }.apply { if (max != null) setMaxUs(max) }.build()

    @Test
    fun `each signal is a state of the async client, read through one shared decode`() {
        // #76: the timing travels on the descriptor; the runtime turns it into the polling period.
        val text = gauge(timing(TimingMode.TIMING_MODE_RANGE, "20000", "500000"))
        assertTrue("public val <P> GaugeAsyncClient<P>.level: SignalState<Level> where P : SignalReader, P : Encoded" in text, text)
        assertTrue("get() = _signalStates.of(GaugeLevel, null, LevelCodec.maxSize) { raw, buf -> sampled(LevelCodec, GaugeLevel, raw, buf) }" in text, text)
        assertTrue("return sampled(LevelCodec, GaugeLevel, port.read(Gauge.number, Ordinal(1u), buf), buf)" in text, "the blocking read decodes the same way")
        assertFalse("levelFlow" in text, "the cold flow is gone")
    }

    @Test
    fun `a signal-only interface gets a suspending client of signal states, polled in a scope it owns by default`() {
        val text = gauge(null)
        assertTrue("public class GaugeAsyncClient<P>(" in text && ") where P : SignalReader, P : Encoded {" in text, text)
        assertTrue("scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)," in text, text)
        assertTrue("grid: PollGrid = PollGrid.Default," in text, text)
        assertTrue("internal val _signalStates: SignalStates = SignalStates(port, scope, grid)" in text, text)
        assertTrue("internal val _port: P = port" in text, "member names start with _, which no ridl identifier does")
        assertFalse("public fun level(): Sample<Level> = reads.level()" in text, "the async client has no read of its own")
        assertTrue("public fun level(): Sample<Level>" in text, "the blocking client keeps its read")
    }

    @Test
    fun `a member named like a fixed or derived operation keeps its interface and shadows the extension`() {
        val iface = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1)
            .addSlots(slot(1, "next_event", "NextEvent", signal = true))
            .addSlots(slot(2, "subscribe_warning", "SubscribeWarning", signal = true))
            .addSlots(slot(3, "warning", "Warning", signal = false))
            .addSlots(command(4, "set_timeout", "SetTimeout"))
        val level = scalar("Level").setInit(Init.newBuilder().setDerivable(true).setValue("0").setOneLevel(true)).build()
        val emitted = FacesEmitter(
            demo().addDeclarations(level).addInterfaces(iface).build(),
            options,
        ).emit()
        assertEquals(emptyList<String>(), emitted.warnings)
        val text = checkNotNull(emitted.text)
        assertTrue("public fun nextEvent(): Sample<Level>" in text, "the signal keeps its member")
        assertTrue("public val <P> DriveAsyncClient<P>.nextEvent:\n    SignalState<Level>" in text, "the async client's signal is a state")
        assertTrue("\npublic suspend fun <P> DriveAsyncClient<P>.nextEvent(): Drive.Event" in text, "no member to shadow it on the async client")
        val shadowed = "@Suppress(\"EXTENSION_SHADOWED_BY_MEMBER\")\npublic fun <P> DriveClient<P>.nextEvent(): Drive.Event?"
        assertTrue(shadowed in text, "the fixed operation is an extension the member shadows")
        assertTrue("@Suppress(\"EXTENSION_SHADOWED_BY_MEMBER\")\npublic fun <P> DriveClient<P>.subscribeWarning()" in text)
        assertTrue("\npublic fun <P> DriveClient<P>.unsubscribeWarning()" in text, "an extension no member shadows is not suppressed")
        assertTrue("public fun setTimeout(level: Level)" in text, "a command keeps its member")
        assertTrue("public var <P> DriveClient<P>.timeout:" in text, "the timeout is an extension property")
    }

    // -- the encodings the face serves (docs/design.md §5) -------------------------

    /** A payload of one `Level`, bounded in FlatBuffers when [flatBuffers] and in podbuf when [podbuf]. */
    private fun levelPayload(flatBuffers: Boolean = true, proto3: Boolean = true, podbuf: Boolean = true) = Payload.newBuilder().setType(level).apply {
        if (flatBuffers) setFlatbuffersMaxSize(43)
        val sizes = PayloadSizes.newBuilder()
        if (proto3) sizes.setProto3(SizeState.newBuilder().setBounded(3))
        if (podbuf) sizes.setPodbuf(SizeState.newBuilder().setBounded(16))
        setSizes(sizes)
    }

    /**
     * Interface `Drive` of every kind over `Level`: signal `level`, event
     * `alarm`, command `set` and query `probe`, each payload bounded in
     * FlatBuffers, in proto3 and in podbuf.
     */
    private fun everyKind(): Model {
        val param = Param.newBuilder().setName(spelled("level")).setType(Type.newBuilder().setNamed(level))
        val iface = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1)
            .addSlots(InteractionSlot.newBuilder().setOrdinal(1).setInteraction(Interaction.newBuilder().setName(spelled("level")).setSignal(SignalShape.newBuilder().setPayload(levelPayload()))))
            .addSlots(InteractionSlot.newBuilder().setOrdinal(2).setInteraction(Interaction.newBuilder().setName(spelled("alarm")).setEvent(EventShape.newBuilder().setPayload(levelPayload()))))
            .addSlots(InteractionSlot.newBuilder().setOrdinal(3).setInteraction(Interaction.newBuilder().setName(spelled("set")).setCommand(CommandShape.newBuilder().addParams(param).setRequest(levelPayload()))))
            .addSlots(
                InteractionSlot.newBuilder().setOrdinal(4).setInteraction(
                    Interaction.newBuilder().setName(spelled("probe")).setQuery(
                        QueryShape.newBuilder().addParams(param).setRequest(levelPayload()).setReplyPayload(levelPayload())
                            .setReply(Reply.newBuilder().setValue(Type.newBuilder().setNamed(level))),
                    ),
                ),
            )
        val level = scalar("Level").setInit(Init.newBuilder().setDerivable(true).setValue("0").setOneLevel(true)).build()
        return demo().addDeclarations(level).addInterfaces(iface).build()
    }

    private fun everyKindFace(vararg encodings: WireEncoding): String {
        val emitted = FacesEmitter(everyKind(), Options("kt.demo", encodings.toList())).emit()
        assertEquals(emptyList<String>(), emitted.warnings)
        return checkNotNull(emitted.text)
    }

    @Test
    fun `a flatbuffers-only face names no podbuf item`() {
        val text = everyKindFace(WireEncoding.FlatBuffers)
        for (item in listOf("Podbuf", "podbuf", "PODBUF", "flatBuffersCodec", "fun codec(")) assertFalse(item in text, "`$item`\n$text")
        assertTrue("public val codec: LevelCodec = LevelCodec" in text, text)
        assertTrue("require(encoding == Encoding.FlatBuffers)" in text, text)
    }

    @Test
    fun `a podbuf-only face names PodbufCodec and sizes(Podbuf)`() {
        val text = everyKindFace(WireEncoding.Podbuf)
        assertFalse(Regex("\\bLevelCodec\\b").containsMatchIn(text), "no FlatBuffers codec\n$text")
        assertFalse("FlatBuffers" in text || "FLATBUFFERS" in text, text)
        assertTrue("public val codec: LevelPodbufCodec = LevelPodbufCodec" in text, text)
        assertTrue("public val replyCodec: LevelPodbufCodec = LevelPodbufCodec" in text, text)
        assertTrue("private val PODBUF_SIZES: Sizes = Sizes(\n      Encoding.Podbuf," in text, text)
        assertTrue("LevelPodbufCodec.maxSize.toULong() + LevelPodbufCodec.maxSize.toULong()" in text, "the query's row\n$text")
        assertTrue("require(encoding == Encoding.Podbuf)" in text && "its package carries podbuf only" in text, text)
        assertTrue("return PODBUF_SIZES" in text, text)
        assertTrue("encoded(LevelPodbufCodec, level)" in text, "the send encodes with the podbuf codec\n$text")
    }

    @Test
    fun `a two-encoding face picks the codec of the port's encoding`() {
        val text = everyKindFace(WireEncoding.FlatBuffers, WireEncoding.Podbuf)
        assertEquals(text, everyKindFace(WireEncoding.Podbuf, WireEncoding.FlatBuffers), "the manifest's order changes nothing")
        for (descriptor in listOf("DriveLevel", "DriveAlarm", "DriveSet", "DriveProbe")) {
            val body = text.substringAfter("object $descriptor :").substringBefore("\n}\n")
            assertTrue("public val flatBuffersCodec: LevelCodec = LevelCodec" in body, "$descriptor\n$body")
            assertTrue("public val podbufCodec: LevelPodbufCodec = LevelPodbufCodec" in body, "$descriptor\n$body")
            assertTrue("public fun codec(encoding: Encoding): Payload<Level, *> = when (encoding) {" in body, "$descriptor\n$body")
            assertTrue("Encoding.FlatBuffers -> flatBuffersCodec" in body && "Encoding.Podbuf -> podbufCodec" in body, "$descriptor\n$body")
            assertFalse("public val codec:" in body, "$descriptor\n$body")
        }
        val probe = text.substringAfter("object DriveProbe :").substringBefore("\n}\n")
        assertTrue("public val flatBuffersReplyCodec: LevelCodec = LevelCodec" in probe && "public val podbufReplyCodec: LevelPodbufCodec = LevelPodbufCodec" in probe, probe)
        assertTrue("public fun replyCodec(encoding: Encoding): Payload<Level, *> = when (encoding) {" in probe, probe)
        // One table per encoding, and `sizes` picks one.
        assertTrue("private val FLATBUFFERS_SIZES: Sizes = Sizes(\n      Encoding.FlatBuffers," in text, text)
        assertTrue("private val PODBUF_SIZES: Sizes = Sizes(\n      Encoding.Podbuf," in text, text)
        assertTrue("override fun sizes(encoding: Encoding): Sizes = when (encoding) {" in text, text)
        assertTrue("Encoding.FlatBuffers -> FLATBUFFERS_SIZES" in text && "Encoding.Podbuf -> PODBUF_SIZES" in text, text)
        // Every use reads the port's encoding.
        for (use in listOf(
            "encoded(DriveSet.codec(this.port.encoding), level)",
            "callOutcome(DriveProbe.replyCodec(port.encoding), buf)",
            "sampled(DriveLevel.codec(port.encoding), DriveLevel, port.read(",
            "checked(DriveAlarm.codec(port.encoding), buf)",
            "encoded(DriveLevel.codec(port.encoding), value)",
            "encoded(DriveAlarm.codec(port.encoding), value)",
            "callOutcome(DriveSet.codec(handler.encoding), args)",
            "DriveProbe.replyCodec(handler.encoding).encode(reply, buffer)",
            "request(DriveSet.require(value), DriveSet.codec(port.encoding), value)",
            "check(DriveLevel.codec(encoding), it)",
            "Drive.bindChecks(port, port.encoding)",
        )) {
            assertTrue(use in text, "`$use`\n$text")
        }
        assertFalse(Regex("\\bLevel(Podbuf)?Codec\\.maxSize\\b").containsMatchIn(text.substringAfter("class DriveProbeCall")), "no buffer is sized by one encoding's codec\n$text")
    }

    @Test
    fun `checkEncoding refuses proto3 on a flatbuffers+podbuf package`() {
        val text = everyKindFace(WireEncoding.FlatBuffers, WireEncoding.Podbuf)
        val q = "\"\"\""
        val refusal = "else -> throw IllegalArgumentException($q" +
            "interface `Drive` has no ${'$'}{encoding.encodingName} codec: its package carries flatbuffers and podbuf$q)"
        assertTrue(refusal in text.substringAfter("override fun sizes(encoding: Encoding)"), text)
        val check = text.substringAfter("internal fun checkEncoding(found: Encoding) {").substringBefore("}")
        assertEquals("\n    sizes(found)\n  ", check, "checkEncoding accepts what sizes accepts")
    }

    @Test
    fun `a two-encoding interface with a payload unbounded under podbuf is skipped with a warning`() {
        val both = Options("kt.demo", listOf(WireEncoding.FlatBuffers, WireEncoding.Podbuf))
        val declared = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1).addSlots(command(1, "set", "Set"))
        declared.getSlotsBuilder(0).interactionBuilder.commandBuilder.setRequest(levelPayload(podbuf = false))
        val emitted = FacesEmitter(demo().addDeclarations(scalar("Level")).addInterfaces(declared).build(), both).emit()
        assertNull(emitted.text)
        assertEquals(
            listOf("$PLUGIN: interface `kt.demo.Drive` has no generated face: interaction `set`'s parameter `Level` has no podbuf bound"),
            emitted.warnings,
        )
        // The struct induced for a call, bounded in FlatBuffers and not in podbuf: Rust's `induced_name`.
        val induced = FacesEmitter(induced(bounded = true), both).emit()
        assertNull(induced.text)
        assertEquals(
            listOf(
                "$PLUGIN: interface `kt.demo.Drive` has no generated face: `kt.demo.DriveGoParams` has no finite podbuf bound: its " +
                    "largest buffer does not fit a u32 offset, or an array or map of it passes a descriptor limit",
            ),
            induced.warnings,
        )
        // Bounded in podbuf too, it is faced.
        val bounded = induced(bounded = true).toBuilder()
        bounded.getInterfacesBuilder(0).getSlotsBuilder(0).interactionBuilder.commandBuilder
            .setRequestSizes(PayloadSizes.newBuilder().setPodbuf(SizeState.newBuilder().setBounded(24)))
        val faced = FacesEmitter(bounded.build(), both).emit()
        assertEquals(emptyList<String>(), faced.warnings)
        assertTrue("public val podbufCodec: DriveGoParamsPodbufCodec = DriveGoParamsPodbufCodec" in checkNotNull(faced.text), faced.text)
    }

    @Test
    fun `a proto3-only face names Proto3Codec and sizes(Proto3)`() {
        val text = everyKindFace(WireEncoding.Proto3)
        assertFalse(Regex("\\bLevel(Podbuf)?Codec\\b").containsMatchIn(text), "no other encoding's codec\n$text")
        for (item in listOf("FlatBuffers", "FLATBUFFERS", "Podbuf", "PODBUF", "fun codec(")) assertFalse(item in text, "`$item`\n$text")
        assertTrue("public val codec: LevelProto3Codec = LevelProto3Codec" in text, text)
        assertTrue("public val replyCodec: LevelProto3Codec = LevelProto3Codec" in text, text)
        assertTrue("private val PROTO3_SIZES: Sizes = Sizes(\n      Encoding.Proto3," in text, text)
        assertTrue("The size table in proto3, the one encoding the package carries a codec for" in text, text)
        assertTrue("LevelProto3Codec.maxSize.toULong() + LevelProto3Codec.maxSize.toULong()" in text, "the query's row\n$text")
        assertTrue("require(encoding == Encoding.Proto3)" in text && "its package carries proto3 only" in text, text)
        assertTrue("return PROTO3_SIZES" in text, text)
        assertTrue("encoded(LevelProto3Codec, level)" in text, "the send encodes with the proto3 codec\n$text")
    }

    @Test
    fun `a three-encoding face picks the codec of the port's encoding, in the Rust order`() {
        val text = everyKindFace(WireEncoding.FlatBuffers, WireEncoding.Proto3, WireEncoding.Podbuf)
        assertEquals(text, everyKindFace(WireEncoding.Podbuf, WireEncoding.FlatBuffers, WireEncoding.Proto3), "the manifest's order changes nothing")
        for (descriptor in listOf("DriveLevel", "DriveAlarm", "DriveSet", "DriveProbe")) {
            val body = text.substringAfter("object $descriptor :").substringBefore("\n}\n")
            assertTrue("public val proto3Codec: LevelProto3Codec = LevelProto3Codec" in body, "$descriptor\n$body")
            val pick = body.substringAfter("public fun codec(encoding: Encoding): Payload<Level, *> = when (encoding) {").substringBefore("}")
            assertEquals(
                listOf("Encoding.FlatBuffers -> flatBuffersCodec", "Encoding.Proto3 -> proto3Codec", "Encoding.Podbuf -> podbufCodec"),
                pick.lines().map { it.trim() }.filter { it.startsWith("Encoding.") },
                "$descriptor\n$body",
            )
        }
        val probe = text.substringAfter("object DriveProbe :").substringBefore("\n}\n")
        assertTrue("public val proto3ReplyCodec: LevelProto3Codec = LevelProto3Codec" in probe, probe)
        assertTrue("Encoding.Proto3 -> proto3ReplyCodec" in probe, probe)
        // One table per encoding, FlatBuffers, proto3 and podbuf, as Rust's `Sizes<E>`, and `sizes` picks one.
        val tables = Regex("private val (\\w+)_SIZES: Sizes = Sizes\\(\n      Encoding\\.(\\w+),").findAll(text).map { it.groupValues[1] to it.groupValues[2] }
        assertEquals(listOf("FLATBUFFERS" to "FlatBuffers", "PROTO3" to "Proto3", "PODBUF" to "Podbuf"), tables.toList(), text)
        assertTrue("LevelProto3Codec.maxSize.toULong() + LevelProto3Codec.maxSize.toULong()" in text, "the query's proto3 row\n$text")
        assertTrue("Encoding.Proto3 -> PROTO3_SIZES" in text, text)
        // Every encoding is carried, so no `when` over one has an `else`, which Kotlin would warn is redundant.
        assertFalse("else -> throw IllegalArgumentException" in text, text)
    }

    @Test
    fun `an interface whose induced struct is not bounded under proto3 is skipped with Rust's cause`() {
        val p3 = Options("kt.demo", listOf(WireEncoding.FlatBuffers, WireEncoding.Proto3))
        fun absent(cause: AbsentCause) = SizeState.newBuilder().setAbsent(SizeAbsent.newBuilder().setCause(cause)).build()
        // `codec_proto3::bound_state`'s causes, as `descriptors::induced_name` writes them into the interface's note.
        val causes = listOf(
            absent(AbsentCause.ABSENT_CAUSE_NO_BOUND) to
                "a member of it has no finite bound (NoBound): a string or bytes with no length bound; declare the bound in the type",
            absent(AbsentCause.ABSENT_CAUSE_OVERFLOW) to
                "its bound does not fit a u32 (Overflow): a bound past u32::MAX, a sum or product of bounds that does not fit, or a " +
                "nesting past the sizer's depth limit; lower the bounds in the type",
            absent(AbsentCause.ABSENT_CAUSE_REFUSED_MEMBER) to
                "a member of it is one proto3 cannot represent (RefusedMember): an optional array or map, an array of arrays or of " +
                "maps, a map whose value is a collection, a map key outside the integral and string scalars, a field number proto3 " +
                "reserves or exceeds, a name that does not resolve, a live enum value outside int32 in hand-built IR (TYPL-225 " +
                "rejects it in source), or a retired value outside int32 (legal in source)",
            absent(AbsentCause.ABSENT_CAUSE_UNRESOLVED) to "it names a declaration the sizer did not resolve (Unresolved)",
            absent(AbsentCause.ABSENT_CAUSE_NO_MESSAGE) to "no proto3 message defines it (NoMessage)",
            absent(AbsentCause.ABSENT_CAUSE_ENCODING_UNDEFINED) to "no proto3 message defines it (EncodingUndefined)",
            absent(AbsentCause.ABSENT_CAUSE_UNSPECIFIED) to "no proto3 message defines it (Unspecified)",
            SizeState.newBuilder().setUnbounded(FbUnbounded.getDefaultInstance()).build() to "no finite bound exists for it",
            null to "the lowered model carries no proto3 size state for it",
        )
        for ((state, cause) in causes) {
            val model = induced(bounded = true).toBuilder()
            val sizes = PayloadSizes.newBuilder().apply { if (state != null) setProto3(state) }
            model.getInterfacesBuilder(0).getSlotsBuilder(0).interactionBuilder.commandBuilder.setRequestSizes(sizes)
            val emitted = FacesEmitter(model.build(), p3).emit()
            assertNull(emitted.text, cause)
            assertEquals(
                listOf("$PLUGIN: interface `kt.demo.Drive` has no generated face: `kt.demo.DriveGoParams` has no finite proto3 bound: $cause"),
                emitted.warnings,
            )
        }
        // Bounded under proto3, it is faced, with its proto3 codec beside the FlatBuffers one.
        val bounded = induced(bounded = true).toBuilder()
        bounded.getInterfacesBuilder(0).getSlotsBuilder(0).interactionBuilder.commandBuilder
            .setRequestSizes(PayloadSizes.newBuilder().setProto3(SizeState.newBuilder().setBounded(6)))
        val faced = FacesEmitter(bounded.build(), p3).emit()
        assertEquals(emptyList<String>(), faced.warnings)
        assertTrue("public val proto3Codec: DriveGoParamsProto3Codec = DriveGoParamsProto3Codec" in checkNotNull(faced.text), faced.text)
        // FlatBuffers is checked first, as in `induced_name`.
        val both = FacesEmitter(induced(bounded = false), p3).emit()
        assertEquals(listOf("$PLUGIN: interface `kt.demo.Drive` has no generated face: `kt.demo.DriveGoParams` has no finite FlatBuffers bound"), both.warnings)
    }

    @Test
    fun `proto3 refusal precedes podbuf refusal for an induced struct`() {
        val model = induced(bounded = true).toBuilder()
        model.getInterfacesBuilder(0).getSlotsBuilder(0).interactionBuilder.commandBuilder
            .setRequestSizes(PayloadSizes.newBuilder()
                .setProto3(SizeState.newBuilder().setAbsent(SizeAbsent.newBuilder().setCause(AbsentCause.ABSENT_CAUSE_UNRESOLVED)))
                .setPodbuf(SizeState.newBuilder().setUnbounded(FbUnbounded.getDefaultInstance())))
        val emitted = FacesEmitter(model.build(), Options("kt.demo", WireEncoding.entries)).emit()
        assertNull(emitted.text)
        assertEquals(
            listOf("$PLUGIN: interface `kt.demo.Drive` has no generated face: `kt.demo.DriveGoParams` has no finite proto3 bound: it names a declaration the sizer did not resolve (Unresolved)"),
            emitted.warnings,
        )
    }

    @Test
    fun `a reply tuple uses its own proto3 size state`() {
        for (replyBounded in listOf(false, true)) {
            val model = induced(bounded = true).toBuilder()
            model.getTuplesBuilder(0).nameBuilder.setRust("DriveGoReply")
            val bounded = PayloadSizes.newBuilder().setProto3(SizeState.newBuilder().setBounded(6)).build()
            val absent = PayloadSizes.newBuilder().setProto3(
                SizeState.newBuilder().setAbsent(SizeAbsent.newBuilder().setCause(AbsentCause.ABSENT_CAUSE_UNRESOLVED)),
            ).build()
            val query = QueryShape.newBuilder()
                .addParams(Param.newBuilder().setName(spelled("level")).setType(Type.newBuilder().setNamed(level)))
                .setRequest(levelPayload())
                .setRequestSizes(if (replyBounded) absent else bounded)
                .setReplyTuple(TupleRef.newBuilder().setIndex(0))
                .setReplySizes(if (replyBounded) bounded else absent)
            model.getInterfacesBuilder(0).getSlotsBuilder(0).interactionBuilder.clearCommand().setQuery(query)
            val emitted = FacesEmitter(model.build(), Options("kt.demo", listOf(WireEncoding.FlatBuffers, WireEncoding.Proto3))).emit()
            if (replyBounded) {
                assertEquals(emptyList<String>(), emitted.warnings)
                assertTrue("DriveGoReplyProto3Codec" in checkNotNull(emitted.text))
            } else {
                assertNull(emitted.text)
                assertEquals(
                    listOf("$PLUGIN: interface `kt.demo.Drive` has no generated face: `kt.demo.DriveGoReply` has no finite proto3 bound: it names a declaration the sizer did not resolve (Unresolved)"),
                    emitted.warnings,
                )
            }
        }
    }

    @Test
    fun `a stream element selects the proto3 codec on a proto3 port`() {
        val model = everyKind().toBuilder()
        val interaction = model.getInterfacesBuilder(0).getSlotsBuilder(3).interactionBuilder
        interaction.queryBuilder.clearReplyPayload().setReply(
            Reply.newBuilder().setValue(Type.newBuilder().setStream(StreamType.newBuilder().setNamed(level))),
        )
        interaction.addStreams(StreamShape.newBuilder().setNo(0).setForm(StreamForm.STREAM_FORM_ELEMENTS).setElement(level))
        val emitted = FacesEmitter(model.build(), Options("kt.demo", WireEncoding.entries)).emit()
        assertEquals(emptyList<String>(), emitted.warnings)
        val text = checkNotNull(emitted.text)
        assertTrue("Encoding.Proto3 -> LevelProto3Codec" in text, text)
    }

    @Test
    fun `serveAsync links to serve only where serve is emitted`() {
        val withServe = checkNotNull(FacesEmitter(everyKind(), options).emit().text)
        assertTrue("as [serve] does" in withServe, withServe)
        val model = everyKind().toBuilder()
        val interaction = model.getInterfacesBuilder(0).getSlotsBuilder(3).interactionBuilder
        interaction.queryBuilder.clearReplyPayload().setReply(
            Reply.newBuilder().setValue(Type.newBuilder().setStream(StreamType.newBuilder().setNamed(level))),
        )
        interaction.addStreams(StreamShape.newBuilder().setNo(0).setForm(StreamForm.STREAM_FORM_ELEMENTS).setElement(level))
        val streamed = checkNotNull(FacesEmitter(model.build(), options).emit().text)
        assertTrue("It never returns normally" in streamed, streamed)
        assertFalse("[serve]" in streamed, streamed)
    }

    @Test
    fun `a signal named like a parameterless Any method refuses the package`() {
        for ((declared, camel) in listOf("hash_code" to "HashCode", "to_string" to "ToString")) {
            val iface = Interface.newBuilder().setDeclared(spelled("Gauge")).setNumber(1).addSlots(slot(1, declared, camel, signal = true))
            val method = camel.replaceFirstChar(Char::lowercaseChar)
            assertEquals(
                listOf(
                    "$PLUGIN: signal `$declared` of interface `kt.demo.Gauge` is generated as a client method with the signature of " +
                        "`Any.$method()`, which the consumer's Kotlin build rejects; rename it",
                ),
                refusals("Level", iface = iface),
            )
        }
    }

    @Test
    fun `an interface with a named payload not bounded under proto3 is skipped with a warning`() {
        val p3 = Options("kt.demo", listOf(WireEncoding.Proto3))
        val declared = Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(1).addSlots(command(1, "set", "Set"))
        declared.getSlotsBuilder(0).interactionBuilder.commandBuilder.setRequest(levelPayload(proto3 = false))
        val emitted = FacesEmitter(demo().addDeclarations(scalar("Level")).addInterfaces(declared).build(), p3).emit()
        assertNull(emitted.text)
        assertEquals(
            listOf("$PLUGIN: interface `kt.demo.Drive` has no generated face: interaction `set`'s parameter `Level` has no proto3 bound"),
            emitted.warnings,
        )
    }

    @Test
    fun `a podbuf-only package with an interface gets its face`() {
        val request = Plugin.CodegenRequest.newBuilder().setSchema(SCHEMA)
            .addOptions(Plugin.BackendOption.newBuilder().setKey("encodings").setValue("podbuf"))
            .setModel(everyKind().toBuilder().setPodbuf(PodbufProjection.getDefaultInstance())).build()
        val response = Generator.generate(request)
        assertEquals(emptyList<String>(), response.diagnosticsList.map { it.message })
        assertTrue("kt/demo/Faces.kt" in response.filesList.map { it.path }, response.toString())
    }

    private fun inlinePanel() = Interface.newBuilder()
        .setService(DottedName.newBuilder().setDotted("instances.Panel"))
        .setInlineOfService(1).setNumber(1).addSlots(command(1, "set", "Set"))

    private fun panelModel() = demo().addDeclarations(scalar("Level"))
        .addServices(Service.newBuilder().setDeclared(spelled("Monitor")).addInterfaceRefs("Drive"))
        .addServices(
            Service.newBuilder()
                .setDeclared(spelled("control_panel").toBuilder().setSnake("control_panel").setCamel("ControlPanel"))
                .setDoc("Controls the panel.").addSince("1.0").setInlineShape(0),
        ).addInterfaces(inlinePanel())

    private fun faceResponse(model: Model.Builder, encoding: String? = "flatbuffers") = Generator.generate(
        Plugin.CodegenRequest.newBuilder().setSchema(SCHEMA)
            .apply {
                if (encoding != null) addOptions(Plugin.BackendOption.newBuilder().setKey("encodings").setValue(encoding))
            }
            .setModel(model).build(),
    )

    @Test
    fun `an inline face uses the indexed service's spellings and docs`() {
        val model = panelModel().build()
        val links = Links(model, options.kotlinPackage, FacesEmitter(model, options).interfaceOutputs())
        assertEquals("kt.demo.ControlPanelClient.set", links.path("kt.demo.control_panel.set"))
        val text = checkNotNull(FacesEmitter(model, options, links).emit().text)
        for (part in listOf(
            "object ControlPanel : Interface", "val name: String = \"control_panel\"",
            "object ControlPanelSet", "class ControlPanelClient", "interface ControlPanelProvider",
            "Controls the panel.", "@since 1.0",
        )) {
            assertTrue(part in text, "missing $part\n$text")
        }
    }

    @Test
    fun `an internal inline shape has internal descriptors but no face`() {
        val model = panelModel()
        model.getInterfacesBuilder(0).setVisibility(Visibility.VISIBILITY_INTERNAL)
        assertTrue(FacesEmitter(model.build(), options).interfaceOutputs().faced.isEmpty())
        val text = checkNotNull(FacesEmitter(model.build(), options).emit().text)
        assertTrue("internal object ControlPanel : Interface" in text, text)
        assertTrue("internal object ControlPanelSet" in text, text)
        assertFalse("ControlPanelClient" in text, text)
    }

    @Test
    fun `KDoc links to a public fixed-only interface but not its member`() {
        val calibration = Interface.newBuilder().setDeclared(spelled("Calibration")).setNumber(1)
            .addSlots(
                InteractionSlot.newBuilder().setOrdinal(1).setInteraction(
                    Interaction.newBuilder().setName(spelled("baseline"))
                        .setFixed(FixedShape.newBuilder().setNamed(Payload.newBuilder().setType(level).setFlatbuffersMaxSize(43))),
                ),
            )
        val model = demo().addInterfaces(calibration).addDeclarations(
            scalar("Level")
                .addSee(DocLink.newBuilder().setTarget("kt.demo.Calibration"))
                .addSee(DocLink.newBuilder().setTarget("kt.demo.Calibration.baseline")),
        )
        val response = faceResponse(model)
        assertEquals(emptyList<String>(), response.diagnosticsList.map { it.message })
        val types = response.filesList.single { it.path.endsWith("/Types.kt") }.text
        assertTrue("@see kt.demo.Calibration\n" in types, types)
        assertTrue("@see `kt.demo.Calibration.baseline`" in types, types)
    }

    @Test
    fun `an inline shape with only an unsupported stream has untyped descriptors but no face`() {
        val model = panelModel()
        val member = model.getInterfacesBuilder(0).getSlotsBuilder(0).interactionBuilder
        for (number in 1..2) {
            member.addStreams(StreamShape.newBuilder().setNo(number).setForm(StreamForm.STREAM_FORM_ELEMENTS).setElement(level))
            member.commandBuilder.addParams(
                Param.newBuilder().setName(spelled("stream$number")).setType(Type.newBuilder().setStream(StreamType.newBuilder().setNamed(level))),
            )
        }
        val text = checkNotNull(FacesEmitter(model.build(), options).emit().text)
        assertTrue("object ControlPanelSet : Interaction" in text, text)
        assertFalse("ControlPanelClient" in text, text)
        assertFalse("ControlPanelProvider" in text, text)
    }

    @Test
    fun `a legacy inline service without declared spellings does not prevent generation`() {
        val model = panelModel().addInterfaces(
            Interface.newBuilder().setDeclared(spelled("Drive")).setNumber(2).addSlots(command(1, "set", "Set")),
        )
        model.getServicesBuilder(1).clearDeclared()
        val withFace = faceResponse(model)
        val warning = withFace.diagnosticsList.single()
        assertEquals(Plugin.DiagnosticSeverity.DIAGNOSTIC_SEVERITY_WARNING, warning.severity)
        assertEquals("$PLUGIN: service shape `instances.Panel` has no generated descriptor or face: the host predates ridl 0.24.0", warning.message)
        val faces = withFace.filesList.single { it.path.endsWith("/Faces.kt") }.text
        assertTrue("object Drive : Interface" in faces, faces)
        assertEquals(listOf("Drive", "DriveSet"), Regex("""(?m)^public object (\w+) : """).findAll(faces).map { it.groupValues[1] }.toList())
        val typesOnly = faceResponse(model, encoding = null)
        assertEquals(emptyList<String>(), typesOnly.diagnosticsList.map { it.message })
        assertEquals(listOf("kt/demo/Types.kt"), typesOnly.filesList.map { it.path })
    }

    @Test
    fun `malformed inline shapes fail generation even when internal`() {
        val cases = listOf(
            panelModel().apply { getInterfacesBuilder(0).clearInlineOfService() } to "has no `inline_of_service`",
            panelModel().apply { getInterfacesBuilder(0).setInlineOfService(-1) } to "4294967295 is out of range",
            panelModel().apply { getServicesBuilder(1).setDeclared(Spellings.getDefaultInstance()) } to "has no `declared` spelling",
        )
        for ((model, detail) in cases) {
            model.getInterfacesBuilder(0).setVisibility(Visibility.VISIBILITY_INTERNAL)
            val response = faceResponse(model)
            assertEquals(0, response.filesCount)
            val error = response.diagnosticsList.single()
            assertEquals(Plugin.DiagnosticSeverity.DIAGNOSTIC_SEVERITY_ERROR, error.severity)
            assertTrue(error.message.startsWith("$PLUGIN: malformed codegen model:") && detail in error.message, error.message)
        }
    }

    @Test
    fun `inline descriptors claim their package names alongside declarations and interfaces`() {
        val cases = listOf(
            panelModel().addDeclarations(scalar("ControlPanelSet")) to "member `set` of service `control_panel`",
            panelModel().addInterfaces(inlinePanel().clearInlineOfService().setDeclared(spelled("ControlPanel")).setNumber(2)) to
                "descriptor of interface `ControlPanel`",
        )
        for ((model, source) in cases) {
            val response = faceResponse(model)
            assertEquals(0, response.filesCount)
            assertTrue(response.diagnosticsList.any {
                it.severity == Plugin.DiagnosticSeverity.DIAGNOSTIC_SEVERITY_ERROR &&
                    "is generated twice" in it.message && source in it.message && "service `control_panel`" in it.message
            }, response.toString())
        }
    }
}
