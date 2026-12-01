package ridl.rt.attach

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import ridl.rt.contract.CatalogHash
import ridl.rt.contract.CatalogRef
import ridl.rt.contract.Interface
import ridl.rt.contract.InterfaceNo
import ridl.rt.contract.Kind
import ridl.rt.contract.Member
import ridl.rt.contract.Ordinal
import ridl.rt.contract.Sizes
import ridl.rt.encoding.Encoding

class AttachTest {
    @Test
    fun `table entries keep the descriptor fields and snapshot their input`() {
        val row = Member(Ordinal(1u), Kind.Signal, "speed", null, emptyList(), emptyList())
        val iface = object : Interface {
            override val catalog = CatalogRef("vehicle", CatalogHash(ByteArray(32)))
            override val number = InterfaceNo(4u)
            override val provisional = false
            override val name = "Speed"
            override val members = mutableListOf(row)
            override fun sizes(encoding: Encoding): Sizes = error("not needed for an attach entry")
        }
        val entry = InterfaceUse.of(iface, Role.Both)
        val rows = mutableListOf(entry)
        val descriptor = byteArrayOf(1, 2, 3)
        val catalog = CatalogUse(iface.catalog, descriptor, rows)

        iface.members.clear()
        rows.clear()
        descriptor.fill(0)
        catalog.descriptor!!.fill(0)

        assertSame(iface.catalog, entry.catalog)
        assertEquals(iface.number, entry.number)
        assertEquals(iface.name, entry.name)
        assertEquals(listOf(row), entry.members)
        assertEquals(Role.Both, entry.role)
        assertEquals(listOf(entry), catalog.interfaces)
        assertArrayEquals(byteArrayOf(1, 2, 3), catalog.descriptor)
    }
}
