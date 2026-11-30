package ridl.codegen.kotlin.types

import ridl.codegen.v1.ModelOuterClass.Interface
import ridl.codegen.v1.ModelOuterClass.Model
import ridl.codegen.v1.ModelOuterClass.Service
import ridl.codegen.v1.ModelOuterClass.Spellings

internal class MalformedShape(detail: String) : IllegalArgumentException("malformed codegen model: $detail")

internal class ShapeName(val spellings: Spellings, val service: Service? = null) {
    val kind: String get() = if (service == null) "interface" else "service"
}

/** Returns null for a legacy inline shape whose service has no spellings. */
internal fun Model.shapeName(iface: Interface): ShapeName? {
    val name = when (iface.identityCase) {
        Interface.IdentityCase.DECLARED -> ShapeName(iface.declared)
        Interface.IdentityCase.SERVICE -> {
            if (!iface.hasInlineOfService()) throw MalformedShape("an inline service shape has no `inline_of_service`")
            val index = iface.inlineOfService
            val service = servicesList.getOrNull(index)
                ?: throw MalformedShape("`inline_of_service` ${index.toUInt()} is out of range for $servicesCount services")
            if (!service.hasDeclared()) return null
            ShapeName(service.declared, service)
        }
        else -> throw MalformedShape("an interface has no identity")
    }
    if (name.spellings.declared.isEmpty()) throw MalformedShape("an interface shape has no `declared` spelling")
    if (name.spellings.camel.isEmpty()) throw MalformedShape("an interface shape has no `camel` spelling")
    if (name.service != null && name.spellings.snake.isEmpty()) throw MalformedShape("an inline service shape has no `snake` spelling")
    return name
}
