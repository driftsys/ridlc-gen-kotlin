package ridl.rt.attach

import ridl.rt.contract.CatalogRef
import ridl.rt.contract.Interface
import ridl.rt.contract.InterfaceNo
import ridl.rt.contract.Member
import java.util.Collections

/** The role a component has on an interface. `ridl_rt::attach::Role`. */
public enum class Role {
    Provided,
    Required,
    Both,
}

/** One interface a component uses. `ridl_rt::attach::InterfaceUse`. */
public class InterfaceUse private constructor(
    public val catalog: CatalogRef,
    public val number: InterfaceNo,
    public val name: String,
    public val members: List<Member>,
    public val role: Role,
) {
    public companion object {
        /** Copies the descriptor fields of [iface] into an entry with [role]. */
        public fun of(iface: Interface, role: Role): InterfaceUse =
            InterfaceUse(iface.catalog, iface.number, iface.name, Collections.unmodifiableList(ArrayList(iface.members)), role)
    }
}

/** One catalog a component uses. `ridl_rt::attach::CatalogUse`. */
public class CatalogUse(
    public val catalog: CatalogRef,
    descriptor: ByteArray?,
    interfaces: List<InterfaceUse>,
) {
    private val bytes: ByteArray? = descriptor?.copyOf()

    /** A copy of the catalog descriptor bytes, or `null` when they were not supplied. */
    public val descriptor: ByteArray? get() = bytes?.copyOf()

    /** The interfaces the component uses from [catalog], in interface number order. */
    public val interfaces: List<InterfaceUse> = Collections.unmodifiableList(ArrayList(interfaces))
}

/**
 * Supplies ports without prescribing whether each request attaches to a runtime.
 * `ridl_rt::attach::PortSource`.
 */
public interface PortSource<P> {
    /** A port for the producer of [iface]. */
    public fun producer(iface: Interface): Result<P>

    /** A port that consumes from [catalog]. Each call requests its own port. */
    public fun consumer(catalog: CatalogRef): Result<P>
}

/** A generated component's attach table. `ridl_rt::attach::Component`. */
public interface Component {
    /** One entry per catalog represented by this table. */
    public val CATALOGS: List<CatalogUse>
}
