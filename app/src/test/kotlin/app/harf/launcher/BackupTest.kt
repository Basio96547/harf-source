package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private val saved = Backup(
        mapOf("columns" to 5, "iconScale" to 1.1f, "locked" to true, "iconShape" to "Circle", "hidden" to setOf("a/b#0", "c/d#10"), "none" to emptySet<String>(), "text" to "سطر\nو\tآخر \\n"),
        emptyList<DrawerSpot>().withNew(listOf("a", "b", "c")).joined("a", "b", "ألعاب"),
        "سطر أول\n\nسطر ثالث\t",
    )
    private fun refusal(text: String) = assertThrows(BadBackup::class.java) { readBackup(text) }.message!!

    @Test fun comesBackAsItWas() {
        assertEquals(saved, readBackup(saved.toText()))
        val empty = Backup(emptyMap(), emptyList(), "")
        assertEquals(empty, readBackup(empty.toText()))
    }

    @Test fun anyDamageIsRefused() {
        val text = saved.toText()
        for (cut in listOf(text.dropLast(1), text.substringBeforeLast('\n'), text.substringBefore('\n'), text.replace("Circle", "Square"), "$text\n"))
            assertTrue(cut, "ناقص" in refusal(cut))
    }

    @Test fun foreignAndNewerFilesSayWhy() {
        for (other in listOf("", "كلام", "{\"a\":1}")) assertTrue("ليس نسخة" in refusal(other))
        assertTrue("أحدث" in refusal(saved.toText().replaceFirst("harf-backup 1", "harf-backup 2")))
        assertTrue("ناقص" in refusal(saved.toText().replaceFirst("harf-backup 1", "harf-backup one")))
    }
}
