package ridl.codegen.kotlin.types

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.INT
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.TypeVariableName
import com.squareup.kotlinpoet.joinToCode
import ridl.codegen.kotlin.PLUGIN
import ridl.codegen.v1.DeploymentOuterClass.Deployment
import ridl.codegen.v1.DeploymentOuterClass.Instance
import ridl.codegen.v1.DeploymentOuterClass.InterfaceKey
import ridl.codegen.v1.ModelOuterClass.Interface
import ridl.codegen.v1.ModelOuterClass.Model
import java.util.TreeMap

/** The object the instance constants of the system are nested in. */
internal const val INSTANCES: String = "Instances_"

private val COMPONENT = ClassName("ridl.rt.attach", "Component")
private val CATALOG_USE = ClassName("ridl.rt.attach", "CatalogUse")
private val INTERFACE_USE = ClassName("ridl.rt.attach", "InterfaceUse")
private val ROLE = ClassName("ridl.rt.attach", "Role")
private val PORT_SOURCE = ClassName("ridl.rt.attach", "PortSource")
private val ATTACH_LIST = ClassName("kotlin.collections", "List")
private val ATTACH_RESULT = ClassName("kotlin", "Result")
private val ATTACH_LIST_OF = MemberName("kotlin.collections", "listOf")
private val ATTACH_MAP = MemberName("kotlin", "map", isExtension = true)

/** What [InstancesEmitter.emit] produced: the file, none, or the refusals that replace it. */
class EmittedInstances(val path: String, val text: String?, val errors: List<String>)

/**
 * `Instances.kt`: one constant for the number of each instance of the system
 * (rsdl reference §7), nested in `object Instances_` along the path the Rust
 * backend's `instances` module gives it
 * (`crates/ridl-backend-rust/src/instances.rs` at the pinned release): one
 * object per segment of the component's qualified name in snake case, and
 * the instance name in screaming snake case, both sorted by name. Component
 * markers describe the interfaces generated in this package.
 *
 * The numbers are read from the request's deployment section, the one place
 * a plugin finds them (#137). A deployment places every instance of the
 * system (RSDL-701), so the section carries every number the Rust module
 * does, whichever deployment is selected. With no deployment there is no
 * section and no file, unlike the Rust module written from the system
 * itself. An instance the section
 * carries with the number 0, which the system IR does not number, has no
 * constant, as in the Rust module.
 */
internal class InstancesEmitter(
    private val deployment: Deployment?,
    private val kotlinPackage: String,
    model: Model? = null,
    outputs: Map<Int, AttachOutput> = emptyMap(),
) {
    private val catalog = model?.catalog?.`package`
    private val local = model?.let {
        val pkg = it.name.dotted
        val prefix = if (pkg == catalog) "" else "${pkg.removePrefix("$catalog.")}."
        // Rust's Package::catalog_name uses a unit-relative declared name or a global inline name.
        it.interfacesList.withIndex().associate { (index, iface) ->
            val inline = iface.identityCase == Interface.IdentityCase.SERVICE
            val name = if (inline) iface.service.dotted else prefix + iface.declared.declared
            (name to inline) to outputs[index]
        }
    }.orEmpty()

    /** A module of the Rust tree: its constants and the modules below it, each by name. */
    private class Node {
        val children = TreeMap<String, Node>()
        val constants = TreeMap<String, Constant>()
        val markers = TreeMap<String, Marker>()

        fun descendants(): Sequence<Node> = sequenceOf(this) + children.values.asSequence().flatMap { it.descendants() }
    }

    /** One constant: its lock key, its value, and whether no lock entry holds it yet. */
    private class Constant(val key: String, val number: Int, val provisional: Boolean)

    private class Marker(val component: String, val interfaces: List<UsedInterface>)

    private class UsedInterface(val output: AttachOutput, val offered: Boolean, val required: Boolean)

    fun emit(): EmittedInstances {
        val path = kotlinPackage.replace('.', '/') + "/Instances.kt"
        val placements = deployment?.instancesList.orEmpty()
        if (placements.isEmpty()) return EmittedInstances(path, null, emptyList())
        val root = Node()
        val errors = mutableListOf<String>()
        for (instance in placements.filter { it.number != 0 }) {
            val node = root.componentNode(instance.component)
            val name = snakeCase(instance.instance).uppercase()
            val key = "${instance.component}/${instance.instance}"
            val existing = node.constants[name]
            when {
                existing == null -> node.constants[name] = Constant(key, instance.number, instance.provisional)
                // One instance placed twice by the section is one constant, if both placements have one number.
                existing.key == key && existing.number == instance.number -> {}
                existing.key == key -> errors += "$PLUGIN: the instance `$key` has the numbers ${existing.number} and " +
                    "${instance.number} in the deployment section"
                else -> errors += "$PLUGIN: the instances `${existing.key}` and `$key` both map to the constant " +
                    "`$name` of `$INSTANCES`"
            }
        }
        if (local.isNotEmpty()) {
            for ((component, instances) in placements.groupBy { it.component }) {
                val interfaces = attachInterfaces(instances)
                if (interfaces.isEmpty()) continue
                val node = root.componentNode(component)
                val name = snakeCase(component.substringAfterLast('.')).split('_')
                    .joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }
                val constant = node.constants[name]
                val previous = node.markers.putIfAbsent(name, Marker(component, interfaces))
                when {
                    constant != null -> errors += "$PLUGIN: component `$component` and instance `${constant.key}` " +
                        "both map to `$name` of `$INSTANCES`"
                    previous != null -> errors += "$PLUGIN: components `${previous.component}` and `$component` " +
                        "both map to the marker `$name` of `$INSTANCES`"
                }
            }
        }
        if (errors.isNotEmpty()) return EmittedInstances(path, null, errors)
        if (root.children.isEmpty()) return EmittedInstances(path, null, emptyList())
        val instances = TypeSpec.objectBuilder(INSTANCES)
            .addKdoc(
                "The instances of system `%L`, as deployment `%L` carries them. A number is the one " +
                    "`instances.lock` holds for the instance, except a number marked provisional, which the lock does not hold yet.",
                deployment!!.system,
                deployment.name,
            )
        val file = FileSpec.builder(kotlinPackage, "Instances")
            .addFileComment("Generated by %L. Do not edit.", PLUGIN)
        Imports(file, root).members(root, instances)
        file.addType(instances.build())
        return EmittedInstances(path, file.build().toString(), emptyList())
    }

    // A qualified name can also be shadowed: its first segment may name a nested component object.
    private class Imports(private val file: FileSpec.Builder, root: Node) {
        private val usedNames = root.descendants().flatMap { it.children.keys + it.constants.keys + it.markers.keys }
            .toMutableSet().apply { add(INSTANCES) }
        private val types = mutableSetOf<ClassName>()
        private val members = mutableSetOf<MemberName>()

        private fun alias(name: String): String {
            var candidate = "__ridlAttach$name"
            while (!usedNames.add(candidate)) candidate += "_"
            return candidate
        }

        fun ref(type: ClassName): ClassName = type.also {
            if (types.add(it)) file.addAliasedImport(it, alias(it.simpleName))
        }

        fun ref(type: TypeName): TypeName = type.also {
            when (it) {
                is ClassName -> ref(it)
                is ParameterizedTypeName -> {
                    ref(it.rawType)
                    it.typeArguments.forEach { argument -> ref(argument) }
                }
                is TypeVariableName -> it.bounds.forEach { bound -> ref(bound) }
                else -> error("unsupported attach bound: $it")
            }
        }

        fun ref(member: MemberName): MemberName = member.also {
            if (members.add(it)) file.addAliasedImport(it, alias(it.simpleName))
        }
    }

    private fun Node.componentNode(component: String): Node =
        component.split('.').fold(this) { node, segment ->
            node.children.getOrPut(snakeCase(segment)) { Node() }
        }

    private fun attachInterfaces(instances: List<Instance>): List<UsedInterface> {
        fun InterfaceKey.localId(): Pair<String, Boolean> = name to inline
        val offers = instances.flatMap { it.offersList }.filter { it.catalog == catalog }
        val requires = instances.flatMap { it.requiresList }.filter { it.catalog == catalog }
        val offered = offers.mapTo(mutableSetOf()) { it.localId() }
        val required = requires.mapTo(mutableSetOf()) { it.localId() }
        val keys = (offers + requires).filter { it.localId() in local }
            .sortedBy { it.number.toUInt() }
            .map { it.localId() }
            .distinct()
        return keys.map { key ->
            val output = local[key] ?: return emptyList()
            UsedInterface(output, key in offered, key in required)
        }
    }

    private fun Imports.marker(name: String, marker: Marker): TypeSpec {
        val rows = marker.interfaces.map { used ->
            val role = when {
                used.offered && used.required -> "Both"
                used.offered -> "Provided"
                else -> "Required"
            }
            CodeBlock.of("%T.of(%T, %T.%L)", ref(INTERFACE_USE), ref(used.output.descriptor), ref(ROLE), role)
        }
        val type = TypeSpec.objectBuilder(name)
            .addKdoc("The component `%L`'s interfaces in this package.", marker.component)
            .addSuperinterface(ref(COMPONENT))
            .addProperty(
                PropertySpec.builder("CATALOGS", ref(ATTACH_LIST).parameterizedBy(ref(CATALOG_USE)), KModifier.OVERRIDE)
                    .initializer(
                        "%M(%T(%T.catalog, null, %M(\n%L,\n)))",
                        ref(ATTACH_LIST_OF), ref(CATALOG_USE), ref(marker.interfaces.first().output.descriptor),
                        ref(ATTACH_LIST_OF), rows.joinToCode(",\n"),
                    ).build(),
            )
        for (used in marker.interfaces) {
            if (used.offered) {
                type.addFunction(bind(used.output.descriptor, producer = true))
                used.output.publisher?.let { type.addFunction(bind(used.output.descriptor, producer = true, face = it)) }
            }
            if (used.required) {
                type.addFunction(bind(used.output.descriptor, producer = false))
                used.output.client?.let { type.addFunction(bind(used.output.descriptor, producer = false, face = it)) }
            }
        }
        return type.build()
    }

    private fun Imports.bind(descriptor: ClassName, producer: Boolean, face: TypeSpec? = null): FunSpec {
        val stem = when {
            face == null -> if (producer) "producerPort" else "consumerPort"
            producer -> "provide"
            else -> "require"
        }
        val port = TypeVariableName("P", face?.typeVariables?.single()?.bounds.orEmpty().map { ref(it) })
        val open = if (producer) CodeBlock.of("source.producer(%T)", ref(descriptor))
        else CodeBlock.of("source.consumer(%T.catalog)", ref(descriptor))
        val doc = when (stem) {
            "producerPort" -> "Opens a producer port for [%T] through `source.producer`."
            "consumerPort" -> "Opens a consumer port for the catalog of [%T] through `source.consumer`."
            "provide" -> "Binds a publisher for [%T] through `source.producer`."
            else -> "Binds a client for [%T] through `source.consumer`."
        }
        val function = FunSpec.builder(stem + descriptor.simpleName)
            .addKdoc(doc, ref(descriptor))
            .addTypeVariable(port)
            .addParameter("source", ref(PORT_SOURCE).parameterizedBy(port))
        if (face == null) {
            function.returns(ref(ATTACH_RESULT).parameterizedBy(port)).addStatement("return %L", open)
        } else {
            val type = ref(ClassName(kotlinPackage, checkNotNull(face.name)))
            function.returns(ref(ATTACH_RESULT).parameterizedBy(type.parameterizedBy(port)))
                .addStatement("return %L.%M { %T(it) }", open, ref(ATTACH_MAP), type)
        }
        return function.build()
    }

    private fun Imports.members(node: Node, into: TypeSpec.Builder) {
        for ((name, constant) in node.constants) {
            val property = PropertySpec.builder(name, ref(INT), KModifier.CONST)
                .initializer("%L", constant.number)
                .addKdoc("`%L` in `instances.lock`.", constant.key)
            if (constant.provisional) {
                property.addKdoc("\n\nProvisional: no entry of `instances.lock` holds this number yet, and `ridl lock` writes it.")
            }
            into.addProperty(property.build())
        }
        for ((name, marker) in node.markers) into.addType(marker(name, marker))
        for ((segment, child) in node.children) {
            val inner = TypeSpec.objectBuilder(segment)
            members(child, inner)
            into.addType(inner.build())
        }
    }
}

/**
 * `ridl_ir::name::snake_case` at the pinned release: an `_` before an upper
 * case letter that follows a lower case letter or a digit, or that starts a
 * word after an acronym, and every letter in lower case. Not injective; the
 * emitter refuses two instances it maps to one constant.
 */
internal fun snakeCase(name: String): String = buildString {
    for ((index, current) in name.withIndex()) {
        if (current.isUpperCase() && index > 0) {
            val previous = name[index - 1]
            val nextLower = name.getOrNull(index + 1)?.isLowerCase() == true
            if (previous.isLowerCase() || previous.isNumeric() || (previous.isUpperCase() && nextLower)) append('_')
        }
        append(current.lowercase())
    }
}

/** Rust's `char::is_numeric`: the general categories `Nd`, `Nl` and `No`. */
private fun Char.isNumeric(): Boolean =
    category == CharCategory.DECIMAL_DIGIT_NUMBER || category == CharCategory.LETTER_NUMBER || category == CharCategory.OTHER_NUMBER
