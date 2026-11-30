package ridl.codegen.kotlin.types

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.INT
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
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
    private val local = model?.interfacesList.orEmpty().withIndex().associate { (index, iface) ->
        (iface.number to (iface.identityCase == Interface.IdentityCase.SERVICE)) to outputs[index]
    }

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
        members(root, instances)
        val file = FileSpec.builder(kotlinPackage, "Instances")
            .addFileComment("Generated by %L. Do not edit.", PLUGIN)
            .addType(instances.build())
        addAttachImports(file, root)
        return EmittedInstances(path, file.build().toString(), emptyList())
    }

    private fun addAttachImports(file: FileSpec.Builder, root: Node) {
        val usedNames = root.descendants().flatMap { it.children.keys + it.constants.keys + it.markers.keys }.toMutableSet()
        usedNames += INSTANCES
        val references = root.descendants().flatMap { it.markers.values }.flatMap { it.interfaces }
            .flatMap { used ->
                listOfNotNull(
                    used.output.descriptor,
                    used.output.publisher?.name?.takeIf { used.offered }?.let { ClassName(kotlinPackage, it) },
                    used.output.client?.name?.takeIf { used.required }?.let { ClassName(kotlinPackage, it) },
                )
            }
        // A qualified name can also be shadowed: its first segment may name a nested component object.
        for (reference in references.distinct()) {
            var alias = "__ridlAttach${reference.simpleName}"
            while (!usedNames.add(alias)) alias += "_"
            file.addAliasedImport(reference, alias)
        }
    }

    private fun Node.componentNode(component: String): Node =
        component.split('.').fold(this) { node, segment ->
            node.children.getOrPut(snakeCase(segment)) { Node() }
        }

    private fun attachInterfaces(instances: List<Instance>): List<UsedInterface> {
        val offers = instances.flatMap { it.offersList }.toSet()
        val requires = instances.flatMap { it.requiresList }.toSet()
        fun InterfaceKey.localId(): Pair<Int, Boolean> = number to inline
        val keys = (offers + requires).filter { it.catalog == catalog && it.localId() in local }
            .sortedBy { it.number.toUInt() }
        return keys.map { key ->
            val output = local[key.localId()] ?: return emptyList()
            UsedInterface(output, key in offers, key in requires)
        }
    }

    private fun marker(name: String, marker: Marker): TypeSpec {
        val rows = marker.interfaces.map { used ->
            val role = when {
                used.offered && used.required -> "Both"
                used.offered -> "Provided"
                else -> "Required"
            }
            CodeBlock.of("%T.of(%T, %T.%L)", INTERFACE_USE, used.output.descriptor, ROLE, role)
        }
        val type = TypeSpec.objectBuilder(name)
            .addKdoc("The component `%L`'s interfaces in this package.", marker.component)
            .addSuperinterface(COMPONENT)
            .addProperty(
                PropertySpec.builder("CATALOGS", ATTACH_LIST.parameterizedBy(CATALOG_USE), KModifier.OVERRIDE)
                    .initializer(
                        "listOf(%T(%T.catalog, null, listOf(\n%L,\n)))",
                        CATALOG_USE, marker.interfaces.first().output.descriptor, rows.joinToCode(",\n"),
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

    private fun bind(descriptor: ClassName, producer: Boolean, face: TypeSpec? = null): FunSpec {
        val stem = when {
            face == null -> if (producer) "producerPort" else "consumerPort"
            producer -> "provide"
            else -> "require"
        }
        val port = TypeVariableName("P", face?.typeVariables?.single()?.bounds.orEmpty())
        val open = if (producer) CodeBlock.of("source.producer(%T)", descriptor)
        else CodeBlock.of("source.consumer(%T.catalog)", descriptor)
        val function = FunSpec.builder(stem + descriptor.simpleName)
            .addTypeVariable(port)
            .addParameter("source", PORT_SOURCE.parameterizedBy(port))
        if (face == null) {
            function.returns(ATTACH_RESULT.parameterizedBy(port)).addStatement("return %L", open)
        } else {
            val type = ClassName(kotlinPackage, checkNotNull(face.name))
            function.returns(ATTACH_RESULT.parameterizedBy(type.parameterizedBy(port)))
                .addStatement("return %L.map { %T(it) }", open, type)
        }
        return function.build()
    }

    private fun members(node: Node, into: TypeSpec.Builder) {
        for ((name, constant) in node.constants) {
            val property = PropertySpec.builder(name, INT, KModifier.CONST)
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
