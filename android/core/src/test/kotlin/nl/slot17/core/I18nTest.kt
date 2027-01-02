package nl.slot17.core

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class I18nTest {
    private val codes = listOf("en", "nl", "de", "fr", "pt", "nb", "ar", "he", "zh")

    @AfterTest fun english() = I18n.use("en", emptyMap())

    @Test fun thePhonesListDecides() {
        assertEquals("nl", I18n.match(listOf("nl-BE", "fr-BE"), codes))
        assertEquals("fr", I18n.match(listOf("cy-GB", "fr-CA", "en-GB"), codes))
        assertEquals("en", I18n.match(listOf("en-GB", "nl-NL"), codes))
        assertEquals("en", I18n.match(listOf("cy"), codes))
        assertEquals("en", I18n.match(emptyList(), codes))
    }

    @Test fun oldAndRelatedCodesFindTheirLanguage() {
        assertEquals("he", I18n.match(listOf("iw-IL"), codes))
        assertEquals("nb", I18n.match(listOf("no-NO"), codes))
    }

    @Test fun placesAreFilledAndMayMove() {
        I18n.use("de", mapOf("Chime from {n} dB" to "Ab {n} dB ein Ton", "{a} of {b}" to "{b}: {a}"))
        assertEquals("Ab 35 dB ein Ton", tr("Chime from {n} dB", "n" to 35))
        assertEquals("9: 4", tr("{a} of {b}", "a" to 4, "b" to 9))
        assertEquals("Not in the table", tr("Not in the table"))
    }

    @Test fun aValueThatLooksLikeAPlaceStaysAValue() =
        assertEquals("{b} and x", tr("{a} and {b}", "a" to "{b}", "b" to "x"))

    @Test fun storedTextsKeepTheirNumbers() {
        I18n.use("nl", mapOf("Connected" to "Verbonden", "{0} s ago" to "{0} s geleden"))
        assertEquals("Verbonden", trText("Connected"))
        assertEquals("12 s geleden", trText("12 s ago"))
        assertEquals("Unknown to it", trText("Unknown to it"))
    }
}
