package app.harf.launcher

import java.util.BitSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetsTest {
    // أرقام الحماية كما يعطيها النظام.
    private val open = 0
    private val wep = 1
    private val psk = 2
    private val eap = 3
    private val sae = 4
    private val owe = 6

    private fun quoted(name: String) = "\"$name\""
    private fun beacon(name: String, waves: Int, vararg types: Int) = Beacon(quoted(name), types.toList(), waves)
    private fun keys(vararg bits: Int) = BitSet().apply { bits.forEach(::set) }

    /** ما أعطاه محاكي أندرويد 15 نفسه: شبكة مفتوحة، يصفها النظام محفوظة مرتين بالرقم نفسه (مفتوحة وOWE). */
    @Test fun emulatorSample() {
        val seen = listOf(Beacon("\"AndroidWifi\"", listOf(0), wavesOf(-50)))
        val known = listOf(keys(0), keys(9)).map { Known(0, "\"AndroidWifi\"", securityOf(it, wep = false)) }
        assertEquals(listOf(open, owe), known.map { it.security })
        assertEquals(listOf(Net("\"AndroidWifi\"", open, 3, id = 0)), netsOf(seen, known, null))
        val now = netsOf(seen, known, Current(0, "\"AndroidWifi\"", open, 3, Tie.Joined)).single()
        assertEquals("AndroidWifi" to Tie.Joined, now.name to now.tie)
        // غير متصل: يقول النظام `<unknown ssid>`.
        assertEquals(1, netsOf(seen, known, Current(-1, "<unknown ssid>", -1, 0, Tie.Joining)).size)
    }

    @Test fun manyPointsAreOneNetwork() {
        val seen = listOf(beacon("بيت", 1, psk), beacon("بيت", 3, psk, sae), beacon("بيت", 2, sae), beacon("بيت", 2, open))
        val nets = netsOf(seen, listOf(Known(7, quoted("بيت"), sae)), null)
        assertEquals(listOf(Net(quoted("بيت"), psk, 3, id = 7), Net(quoted("بيت"), open, 2)), nets)
        // WPA3 وحده يُحفظ WPA3.
        assertEquals(sae, netsOf(listOf(beacon("x", 1, sae)), emptyList(), null).single().security)
    }

    @Test fun joinedThenStrongestThenSaved() {
        val seen = listOf(beacon("ب", 2, psk), beacon("ضعيفة", 0, open), beacon("قوية", 3, psk), beacon("أ", 2, psk), beacon("محفوظة", 2, psk), beacon("مكتب", 1, psk))
        val known = listOf(Known(1, quoted("محفوظة"), psk), Known(2, quoted("مكتب"), psk), Known(3, quoted("بعيدة"), psk))
        val nets = netsOf(seen, known, Current(2, quoted("مكتب"), psk, 1, Tie.Joined))
        assertEquals(listOf("مكتب", "قوية", "محفوظة", "أ", "ب", "ضعيفة"), nets.map { it.name })
    }

    @Test fun oddNames() {
        val names = listOf("My \"Home\" WiFi", "قهوة ☕️ المساء", " فراغ ", "a\\b, [WPA2]", "\"", "👨‍👩‍👧")
        val nets = netsOf(names.map { beacon(it, 1, psk) }, emptyList(), null)
        assertEquals(names.map { it.trim() }.toSet(), nets.map { it.name }.toSet())
        // ما يُعاد إلى النظام هو ما أعطاه حرفًا بحرف.
        assertEquals(names.map(::quoted).toSet(), nets.map { it.ssid }.toSet())
        // ليس نصًا: يكتبه النظام بالست عشري بلا علامتي تنصيص.
        assertEquals("c7e1c8edca", Net("c7e1c8edca", psk, 1).name)
        // اسم يقلب ما بعده، واسم لا يُرى منه شيء.
        assertEquals("moc.knab", Net(quoted("\u202Emoc.knab\n"), open, 1).name)
        assertEquals("شبكة بلا اسم", Net(quoted("\u200F \u202E"), open, 1).name)
    }

    @Test fun hiddenNetworksShowOnlyWhenJoined() {
        val seen = listOf(Beacon("", listOf(psk), 3), beacon("", 3, psk), beacon("\u0000\u0000\u0000", 3, psk), Beacon("000000", listOf(psk), 3))
        assertEquals(emptyList<Net>(), netsOf(seen, listOf(Known(4, quoted("مخفية"), psk)), null))
        assertEquals(listOf(Net(quoted("مخفية"), psk, 2, id = 4, tie = Tie.Joined)), netsOf(seen, listOf(Known(4, quoted("مخفية"), psk)), Current(4, quoted("مخفية"), psk, 2, Tie.Joined)))
    }

    @Test fun locks() {
        fun lock(security: Int) = Net("\"x\"", security, 1).lock
        assertEquals(listOf(Lock.None, Lock.None, Lock.Password, Lock.Password, Lock.Password, Lock.Account, Lock.Account, Lock.Account), listOf(open, owe, wep, psk, sae, eap, 9, 13).map(::lock))
        assertEquals(wep, securityOf(keys(0), wep = true))
        assertEquals(psk, securityOf(keys(1, 8), wep = false))
        assertEquals(eap, securityOf(keys(2, 3), wep = false))
        assertEquals(Lock.Account, lock(securityOf(keys(13), wep = false)))
        assertTrue(Net("\"x\"", psk, 1).needsKey)
        assertFalse(Net("\"x\"", psk, 1, id = 3).needsKey)
        assertTrue(Net("\"x\"", psk, 1, id = 3, trouble = WRONG_PASSWORD).needsKey)
        assertFalse(Net("\"x\"", open, 1).needsKey)
    }

    @Test fun passwordsAsTheSystemWantsThem() {
        assertNull(keyOf("1234567", psk))
        assertEquals("\"12345678\"", keyOf("12345678", psk))
        assertEquals("\"a\"b c$(id);\"", keyOf("a\"b c$(id);", psk))
        assertEquals("\"${"a".repeat(63)}\"", keyOf("a".repeat(63), psk))
        // 64 خانة ست عشرية مفتاح جاهز، وغيرها أطول من المسموح.
        assertEquals("ab".repeat(32), keyOf("ab".repeat(32), psk))
        assertNull(keyOf("xy".repeat(32), psk))
        assertEquals("\"سر\"", keyOf("سر", sae))
        assertNull(keyOf("", sae))
        assertEquals("\"abcde\"", keyOf("abcde", wep))
        assertEquals("0123456789", keyOf("0123456789", wep))
        assertNull(keyOf("abcdef", wep))
    }

    @Test fun trialEndsInOneClearState() {
        val net = Net("\"x\"", psk, 2, id = 5)
        assertEquals(Trial.Going, trialOf(net, 1_000))
        assertEquals(Trial.Going, trialOf(net.copy(tie = Tie.Joining), 20_000))
        assertEquals(Trial.Done, trialOf(net.copy(tie = Tie.Joined), 60_000))
        assertEquals(Trial.WrongKey, trialOf(net.copy(trouble = WRONG_PASSWORD), 4_000))
        assertEquals(Trial.WrongKey, trialOf(net.copy(trouble = AUTHENTICATION_FAILED), 4_000))
        // مفتوحة لا كلمة لها لتخطئ.
        assertEquals(Trial.Failed, trialOf(net.copy(security = open, trouble = AUTHENTICATION_FAILED), 4_000))
        assertEquals(Trial.Away, trialOf(net.copy(trouble = NOT_FOUND), 4_000))
        assertEquals(Trial.Going, trialOf(null, 3_000))
        assertEquals(Trial.Away, trialOf(null, 9_000))
        assertEquals(Trial.Failed, trialOf(net, 26_000))
    }

    @Test fun whatTheRowSays() {
        val net = Net("\"x\"", psk, 2)
        assertNull(net.says(null))
        assertEquals("محفوظة", net.copy(id = 1).says(null))
        assertEquals("يتصل…", net.copy(id = 1).says(Trial.Going))
        assertEquals("يتصل…", net.copy(id = 1, tie = Tie.Joining).says(null))
        assertEquals("متصل", net.copy(id = 1, tie = Tie.Joined).says(Trial.Going))
        assertEquals("كلمة المرور خاطئة", net.says(Trial.WrongKey))
        assertEquals("كلمة المرور خاطئة", net.copy(id = 1, trouble = WRONG_PASSWORD).says(null))
        // أطفأها أحد من إعدادات الجوال (7): ما زالت محفوظة.
        assertEquals("محفوظة", net.copy(id = 1, trouble = 7).says(null))
        assertEquals("خارج النطاق", net.says(Trial.Away))
        assertEquals("تُضبط من الإعدادات", net.copy(security = eap).says(null))
    }

    @Test fun wavesMatchTheStatusLine() {
        assertEquals(listOf(3, 3, 2, 2, 1, 1, 0, 0), listOf(-30, -57, -58, -67, -68, -77, -78, -127).map(::wavesOf))
    }
}
