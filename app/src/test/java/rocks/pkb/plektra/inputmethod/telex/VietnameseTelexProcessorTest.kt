package rocks.pkb.plektra.inputmethod.telex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import rocks.pkb.plektra.inputmethod.telex.VietnameseTelexProcessor.Options
import rocks.pkb.plektra.inputmethod.telex.VietnameseTelexProcessor.ToneStyle

class VietnameseTelexProcessorTest {

    private val classic = Options(toneStyle = ToneStyle.CLASSIC)
    private val modern = Options(toneStyle = ToneStyle.MODERN)
    private val noStandaloneW = Options(standaloneW = false)

    // Each key goes through rewrite() exactly as the IME does: the processor sees only the
    // text before the cursor, and a null result means the key is inserted as typed.

    @Test
    fun `tone mark moves when later keys change the vowel cluster`() {
        assertTyping(
            "buooir" to "buổi",
            "buoiro" to "buổi",
            "buoroi" to "buổi",
            "burooi" to "buổi",
            "chieeuf" to "chiều",
            "chieufe" to "chiều",
            "chiefeu" to "chiều",
            "chifeeu" to "chiều",
        )
    }

    @Test
    fun `w turns the whole uo cluster into uo horn wherever it is typed`() {
        assertTyping(
            "nguowif" to "người",
            "nguwowif" to "người",
            "nguoiwf" to "người",
            "nguoifw" to "người",
            "truowngf" to "trường",
            "truongwf" to "trường",
            "truongfw" to "trường",
            "dduowngf" to "đường",
        )
    }

    @Test
    fun `any mix of horns on uo becomes uo horn when more letters follow`() {
        assertTyping(
            "nguwoif" to "người",
            "nguowif" to "người",
            "nguwowif" to "người",
            "nguoiwf" to "người",
            "ngwoif" to "người",
            "nuwocs" to "nước",
            "nuowcs" to "nước",
            "nuwowcs" to "nước",
            "nwowcs" to "nước",
            "truwongf" to "trường",
            "truowngf" to "trường",
            "trwowngf" to "trường",
            "ruwouj" to "rượu",
            "ruowuj" to "rượu",
        )
    }

    @Test
    fun `uo with one horn and nothing after stays as typed`() {
        assertTyping(
            "thuowr" to "thuở",
            "thuorw" to "thuở",
            "huow" to "huơ",
            "quow" to "quơ",
            "thuwowr" to "thưở",
            "huoww" to "huow",
        )
    }

    @Test
    fun `wow on its own is the English word`() {
        assertTyping(
            "wow" to "wow",
            "Wow" to "Wow",
            "WOW" to "WOW",
            "wowcs" to "ước",
        )
    }

    @Test
    fun `tone position follows the rhyme`() {
        assertTyping(
            "cuar" to "của",
            "muaf" to "mùa",
            "luaj" to "lụa",
            "kiaf" to "kìa",
            "muwaf" to "mừa",
            "giuwax" to "giữa",
            "gif" to "gì",
            "giaf" to "già",
            "giair" to "giải",
            "quaanf" to "quần",
            "quys" to "quý",
            "khuyeens" to "khuyến",
            "nguyeenx" to "nguyễn",
            "thuyeenf" to "thuyền",
            "chuyeenj" to "chuyện",
            "khuyur" to "khuỷu",
            "tieengs" to "tiếng",
            "tiengse" to "tiếng",
            "vieetj" to "việt",
            "vietej" to "việt",
            "hoangf" to "hoàng",
            "ngoaif" to "ngoài",
            "hueej" to "huệ",
            "huees" to "huế",
        )
    }

    @Test
    fun `classic style puts the tone on the first vowel of oa oe uy`() {
        assertTyping(
            "hoaf" to "hòa",
            "thuys" to "thúy",
            "hoef" to "hòe",
            "khoer" to "khỏe",
            options = classic,
        )
    }

    @Test
    fun `modern style puts the tone on the second vowel of oa oe uy`() {
        assertTyping(
            "hoaf" to "hoà",
            "thuys" to "thuý",
            "hoef" to "hoè",
            "khoer" to "khoẻ",
            options = modern,
        )
    }

    @Test
    fun `both styles agree when a final consonant follows`() {
        for (options in listOf(classic, modern)) {
            assertTyping(
                "hoangf" to "hoàng",
                "toans" to "toán",
                "huynhf" to "huỳnh",
                "quys" to "quý",
                options = options,
            )
        }
    }

    @Test
    fun `classic style is the default`() {
        assertTyping("hoaf" to "hòa", "thuys" to "thúy")
    }

    @Test
    fun `repeating a key undoes it`() {
        assertTyping(
            "tass" to "tas",
            "taa" to "tâ",
            "taaa" to "taa",
            "tww" to "tw",
            "xooong" to "xoong",
            "moww" to "mow",
            "herr" to "her",
            "ddd" to "đd",
        )
    }

    @Test
    fun `z clears marks and is a letter when there is nothing to clear`() {
        assertTyping(
            "tasz" to "ta",
            "tuowrz" to "tuo",
            "tz" to "tz",
        )
    }

    @Test
    fun `standalone w becomes u horn`() {
        assertTyping(
            "w" to "ư",
            "tw" to "tư",
            "nhw" to "như",
            "mwa" to "mưa",
            "wf" to "ừ",
        )
    }

    @Test
    fun `standalone w can be turned off`() {
        assertTyping(
            "tw" to "tw",
            "tuw" to "tư",
            options = noStandaloneW,
        )
    }

    @Test
    fun `words that are not Vietnamese come back as typed`() {
        assertTyping(
            "windows" to "windows",
            "facebook" to "facebook",
            "telex" to "telex",
            "google" to "google",
            "hello" to "hello",
            "tool" to "tool",
            "we" to "we",
        )
    }

    @Test
    fun `d stroke`() {
        assertTyping(
            "ddi" to "đi",
            "Ddi" to "Đi",
            "DDI" to "ĐI",
            "ddaau" to "đâu",
        )
    }

    @Test
    fun `case is kept per letter`() {
        assertTyping(
            "Vieetj" to "Việt",
            "VIEETJ" to "VIỆT",
            "NGUOWIF" to "NGƯỜI",
            "Tas" to "Tá",
        )
    }

    @Test
    fun `only the current word is rewritten`() {
        assertEquals("xin chào", type("xin chaof"))
        assertEquals("Tiếng Việt", type("Tieengs Vieetj"))
        assertEquals("(người)", type("(nguoiwf") + ")")
    }

    @Test
    fun `retyping after backspace rebuilds the word`() {
        // người, backspace → ngườ; typing i again puts the tone back where it belongs.
        val afterBackspace = type("nguoiwf").dropLast(1)
        assertEquals("ngườ", afterBackspace)
        assertEquals("người", type("i", startText = afterBackspace))
        // bủ was typed with the tone on u; ooi still ends up as buổi.
        assertEquals("buổi", type("ooi", startText = "bủ"))
    }

    @Test
    fun `text written in the other style keeps working`() {
        // hoà came from elsewhere (modern style); typing on rebuilds it with the chosen style.
        assertEquals("hoàn", type("n", startText = "hoà"))
        assertEquals("hõa", type("x", startText = "hoà", options = classic))
    }

    @Test
    fun `rewrite only replaces the part of the word that changed`() {
        val rewrite = requireNotNull(VietnameseTelexProcessor.rewrite("xin chao", 'f'))
        assertEquals(2, rewrite.replaceCount)
        assertEquals("ào", rewrite.replacement)
    }

    @Test
    fun `plain letters return null so the key is typed normally`() {
        assertNull(VietnameseTelexProcessor.rewrite("ta", 'k'))
        assertNull(VietnameseTelexProcessor.rewrite("tel", 'e'))
        assertNull(VietnameseTelexProcessor.rewrite("tele", 'x'))
        assertNull(VietnameseTelexProcessor.rewrite("Tele", 'x'))
        assertNull(VietnameseTelexProcessor.rewrite("ta", '1'))
        assertNull(VietnameseTelexProcessor.rewrite("ta", '.'))
    }

    @Test
    fun `a paragraph comes out right whether tones are typed last or early`() {
        val paragraph = "Tiếng Việt là ngôn ngữ của người Việt và là ngôn ngữ chính thức tại Việt Nam. " +
            "Hôm nay trời đẹp quá, chúng tôi đi dạo quanh hồ Gươm, ăn kem Tràng Tiền và uống cà phê sữa đá. " +
            "Khuya rồi mà còn thức, chuyện trò rôm rả suốt đêm; huỳnh quang nhấp nháy, ngoằn ngoèo, " +
            "khuỷu tay, quyết tâm, giữa trưa, oai phong, xoăn tít, hoàng hôn, khỏe mạnh, thúy, hòa bình, " +
            "tuần lễ, thuyền buồm, Nguyễn, quý giá, giường, gửi, hươu, rượu, yêu thương, khuếch đại, " +
            "luống cuống, quẫy đạp, nghiêng ngả, gìn giữ, ưng ý, ừ, ĐƯỜNG PHỐ."
        for (toneEarly in listOf(false, true)) {
            val keys = paragraph.split(" ").joinToString(" ") { telexKeys(it, toneEarly) }
            assertEquals("toneEarly=$toneEarly, keys: $keys", paragraph, type(keys, options = classic))
        }
    }

    /** Telex keys for [text]: vowel marks right after their letter, the tone last or after the first vowel. */
    private fun telexKeys(text: String, toneEarly: Boolean): String {
        val toneKeys = mapOf('\u0301' to 's', '\u0300' to 'f', '\u0309' to 'r', '\u0303' to 'x', '\u0323' to 'j')
        var toneKey: Char? = null
        val letters = mutableListOf<String>()
        for (ch in text) {
            if (ch == 'đ' || ch == 'Đ') {
                letters += if (ch == 'Đ') "DD" else "dd"
                continue
            }
            val nfd = java.text.Normalizer.normalize(ch.toString(), java.text.Normalizer.Form.NFD)
            val base = nfd[0]
            val w = if (base.isUpperCase()) 'W' else 'w'
            val keys = StringBuilder().append(base)
            for (mark in nfd.drop(1)) {
                when (mark) {
                    '\u0302' -> keys.append(base)
                    '\u0306', '\u031B' -> keys.append(w)
                    else -> toneKey = toneKeys[mark]
                }
            }
            letters += keys.toString()
        }
        val tone = toneKey ?: return letters.joinToString("")
        val firstVowel = letters.indexOfFirst { it[0].lowercaseChar() in "aeiouy" }
        val at = if (toneEarly) firstVowel else letters.indexOfLast { it[0].isLetter() }
        letters[at] = letters[at] + tone
        return letters.joinToString("")
    }

    // Behaviour the previous engine already had.

    @Test
    fun `shape keys convert base vowels`() {
        assertRewrite("ca", 'a', "câ")
        assertRewrite("trang", 'w', "trăng")
        assertRewrite("de", 'e', "dê")
        assertRewrite("mo", 'w', "mơ")
        assertRewrite("tu", 'w', "tư")
        assertRewrite("d", 'd', "đ")
        assertTypedAfter("đ", 'd', "đd")
    }

    @Test
    fun `uow creates uo horn cluster`() {
        assertRewrite("tuo", 'w', "tuơ")
        assertRewrite("tuoi", 'w', "tươi")
        assertRewrite("tuong", 'w', "tương")
    }

    @Test
    fun `dau plus a becomes dau with circumflex`() {
        assertRewrite("đau", 'a', "đâu")
    }

    @Test
    fun `tone keys apply and replace last tone`() {
        assertRewrite("ta", 's', "tá")
        assertRewrite("tá", 'f', "tà")
    }

    @Test
    fun `tone target handles common Vietnamese clusters`() {
        assertRewrite("hoa", 'f', "hòa")
        assertRewrite("qua", 's', "quá")
        assertRewrite("gia", 'f', "già")
        assertRewrite("giai", 'r', "giải")
        assertRewrite("thuy", 's', "thúy")
        assertRewrite("thuy", 's', "thuý", modern)
        assertRewrite("huê", 's', "huế")
        assertRewrite("tươ", 'r', "tưở")
    }

    @Test
    fun `z clears diacritics in syllable`() {
        assertRewrite("tưở", 'z', "tuo")
    }

    @Test
    fun `repeating tone key emits literal key`() {
        assertRewrite("hẻ", 'r', "her")
    }

    @Test
    fun `repeating shape key can escape transformed vowel`() {
        assertRewrite("xô", 'o', "xoo")
        assertRewrite("mơ", 'w', "mow")
    }

    @Test
    fun `uppercase keys preserve case in transformations and escapes`() {
        assertRewrite("TA", 'S', "TÁ")
        assertRewrite("D", 'D', "Đ")
        assertRewrite("Ô", 'O', "OO")
        assertRewrite("Ư", 'W', "UW", noStandaloneW)
        assertRewrite("Ư", 'W', "W")
    }

    @Test
    fun `layout activation is tied to layout id`() {
        assertEquals(true, VietnameseTelexProcessor.isActiveForLayout("vietnamese_telex_qwerty"))
        assertEquals(false, VietnameseTelexProcessor.isActiveForLayout("qwerty"))
    }

    private fun type(keys: String, startText: String = "", options: Options = Options()): String {
        var text = startText
        for (key in keys) {
            val rewrite = VietnameseTelexProcessor.rewrite(text, key, options)
            text = if (rewrite == null) {
                text + key
            } else {
                text.dropLast(rewrite.replaceCount) + rewrite.replacement
            }
        }
        return text
    }

    private fun assertTyping(vararg cases: Pair<String, String>, options: Options = Options()) {
        val mismatches = cases.mapNotNull { (keys, expected) ->
            val actual = type(keys, options = options)
            if (actual == expected) null else "  $keys → $actual (expected $expected)"
        }
        if (mismatches.isNotEmpty()) {
            fail("${mismatches.size} of ${cases.size} cases wrong:\n" + mismatches.joinToString("\n"))
        }
    }

    private fun assertRewrite(
        textBeforeCursor: String,
        keyChar: Char,
        expected: String,
        options: Options = Options(),
    ) {
        val rewrite = VietnameseTelexProcessor.rewrite(textBeforeCursor, keyChar, options)
        requireNotNull(rewrite) { "Expected rewrite for '$textBeforeCursor' + '$keyChar'" }
        val result = textBeforeCursor.dropLast(rewrite.replaceCount) + rewrite.replacement
        assertEquals(expected, result)
    }

    private fun assertTypedAfter(textBeforeCursor: String, keyChar: Char, expected: String) {
        assertEquals(expected, type(keyChar.toString(), startText = textBeforeCursor))
    }

    @Test
    fun `a rewrite that brings back the typed keys says so`() {
        assertTrue(VietnameseTelexProcessor.rewrite("người", 'm')!!.restoresKeys)
        assertTrue(VietnameseTelexProcessor.rewrite("tôi", 'k')!!.restoresKeys)
        assertFalse(VietnameseTelexProcessor.rewrite("ca", 's')!!.restoresKeys)
        assertFalse(VietnameseTelexProcessor.rewrite("cá", 's')!!.restoresKeys) // undo: "cas"
        assertFalse(VietnameseTelexProcessor.rewrite("nguoi", 'w')!!.restoresKeys)
        assertNull(VietnameseTelexProcessor.rewrite("cam", 'm'))
    }

    // Item 1: "Kiểm tra chính tả" off lets marks go on any word with a vowel (teencode).
    private val freeMarks = Options(spellCheck = false)

    @Test
    fun `with spell check off, marks go on words that are not Vietnamese`() {
        assertTyping(
            "qaays" to "qấy",
            "zaayj" to "zậy",
            "fair" to "fải",
            "faair" to "fẩi",
            "bits" to "bít",
            "jooj" to "jộ",
            options = freeMarks,
        )
    }

    @Test
    fun `with spell check off, the usual Telex still works`() {
        assertTyping(
            "nguoiwf" to "người",
            "tass" to "tas",
            "chaof" to "chào",
            "wa" to "ưa",
            "ww" to "w",
            "wow" to "wow",
            "vieetj" to "việt",
            "hoafz" to "hoa",
            "zaaz" to "za",
            options = freeMarks,
        )
    }

    @Test
    fun `with spell check on, the same keys come back as typed`() {
        assertTyping("qaays" to "qaays", "zaayj" to "zaayj", "fair" to "fair", "bits" to "bít", "windows" to "windows")
    }
}

