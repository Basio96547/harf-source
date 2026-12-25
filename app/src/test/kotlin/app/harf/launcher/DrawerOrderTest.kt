package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DrawerOrderTest {
    private val start = emptyList<DrawerSpot>().withNew(listOf("a", "b", "c", "d"))
    private fun List<DrawerSpot>.look() = joinToString(" ") { it.keys.joinToString("+") }

    @Test fun movingTakesThePlace() {
        assertEquals("b c a d", start.moved("a", "c").look())
        assertEquals("d a b c", start.moved("d", "a").look())
        assertEquals("a b c d", start.moved("d", "gone").look())
    }

    @Test fun foldersAreMadeFilledAndEmptied() {
        val two = start.joined("a", "c", "مجلد")
        assertEquals("b c+a d", two.look())
        val folder = two[1]
        assertEquals("مجلد", folder.name)
        val three = two.renamed(folder.id, " عمل \t جديد ").joined("d", folder.id, "مجلد")
        assertEquals("b c+a+d", three.look())
        assertEquals("عمل جديد", three[1].name)
        assertEquals("b a+d c", three.released("c").look())
        // بقي فيه واحد، فلا يبقى مجلدًا.
        val none = three.released("c").released("a")
        assertEquals("b d a c", none.look())
        assertEquals(0, none.count { it.isFolder })
        assertEquals(none.size, none.distinctBy { it.id }.size)
    }

    /** تطبيق خرج من مجلد ثم دخل غيره لا يعطيهما رقمًا واحدًا. */
    @Test fun idsStayDistinct() {
        val spots = start.withNew(listOf("e")).joined("b", "a", "").joined("c", "+1", "").released("a").joined("d", "a", "")
        assertEquals(spots.size, spots.distinctBy { it.id }.size)
        assertEquals("b+c a+d e", spots.look())
    }

    @Test fun hiddenAndNewKeepTheOrder() {
        val spots = start.moved("d", "a").joined("b", "c", "")
        assertEquals("d a c", spots.only(setOf("a", "c", "d")).look())
        assertEquals("d a c+b e", spots.withNew(listOf("a", "e")).look())
        assertEquals("d a c+b", spots.look())
    }

    @Test fun textRoundTrip() {
        val spots = start.joined("a", "b", "ألعاب").moved("d", "c")
        assertEquals(spots, drawerSpots(spots.toText()))
        assertEquals(emptyList<DrawerSpot>(), drawerSpots(""))
        assertNull(drawerSpots("كلام"))
        assertNull(drawerSpots("a\t\ta\nb\t\ta"))
    }
}
