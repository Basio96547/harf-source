package app.harf.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTilesTest {
    private val record = "custom(com.samsung.android.app.smartcapture/com.samsung.android.app.screenrecorder.view.RecordScreenTile)"

    // إعداد جوال سامسونج، وسطور `dumpsys` كما يكتبها أندرويد 15.
    @Test fun phonePanelIsReadInItsOrderWithStates() {
        val dump = """
            CustomTile:
                QSTile${'$'}State[spec=$record,icon=null,iconSupplier=x,label=مسجل الشاشة,stateDescription=null,dualTarget=false,isTransient=false,state=1]
            CustomTile:
                QSTile${'$'}State[spec=custom(ch.protonvpn.android/.components.QuickTileService),label=متصل: 228, x,stateDescription=2,state=2]
            NfcTile:
                QSTile${'$'}BooleanState[spec=Nfc,icon=y,label=NFC,state=0,value=false]
        """.trimIndent()
        assertEquals(
            listOf("RotationLock -1", "custom(ch.protonvpn.android/.components.QuickTileService) 2", "$record 1", "Nfc 0"),
            tilesIn("RotationLock,custom(ch.protonvpn.android/.components.QuickTileService),$record,Nfc\n", dump),
        )
        assertTrue(tilesIn("null\n", dump).isEmpty())
        // لوحة سامسونج لا تُكتب كما نعرف: الأزرار تبقى، وحالها لا يُعرف.
        assertEquals(listOf("Dnd -1"), tilesIn("Dnd", "Can't find service"))
    }

    @Test fun systemKeysAreOursAndAppTilesKeepTheirName() {
        assertEquals(Toggle.Eyes.name, toggleOf("BlueLightFilter"))
        assertEquals(Toggle.Rotate.name, toggleOf("RotationLock"))
        // خفت سامسونج زر تطبيق في لوحته، ومفتاح نظام هنا، فلا يظهر مرتين.
        assertEquals(Toggle.Dim.name, toggleOf("custom(com.samsung.accessibility/.vision.viewclear.extradim.ReduceBrightnessTileService)"))
        assertEquals("tile:com.sec.android.app.soundalive/.DolbyTile", toggleOf("custom(com.sec.android.app.soundalive/.DolbyTile)"))
        assertNull(toggleOf("SecondScreen"))
    }

    @Test fun reportCountsTilesWithoutNamingApps() {
        val line = tilesLine(listOf("Nfc 1", "SecondScreen -1", "$record 2"))
        assertTrue(line, "3، منها 1 لتطبيقات، وعُرف حال 2" in line && "SecondScreen" in line)
        assertTrue(line, "samsung" !in line)
        assertTrue("لم تُقرأ" in tilesLine(null))
    }
}
