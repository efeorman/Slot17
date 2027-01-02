package nl.slot17.core

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/** A reply in Android Auto is understood in every language, in the very words the app tells people to use. */
class CarRepliesTest {
    private val folder = File("../../shared/i18n")
    private val help = "An urgent beep becomes a message from Slot17, which Android Auto shows and reads out, at most one every 30 seconds. " +
        "Reply police, ambulance, fire or nothing to note what you saw."

    @AfterTest fun english() = I18n.use("en", emptyMap())

    @Test fun everyLanguage() {
        val all = ProtocolJson.decodeFromString(ListSerializer(I18n.Language.serializer()), File(folder, "languages.json").readText())
        assertEquals(31, all.size)
        val wrong = mutableListOf<String>()
        for (l in all) {
            I18n.use(l.code, if (l.code == "en") emptyMap() else
                ProtocolJson.decodeFromString(MapSerializer(String.serializer(), String.serializer()), File(folder, "${l.code}.json").readText()))
            val buttons = mapOf(Sighting.Label.POLICE to listOf(tr("Police")), Sighting.Label.AMBULANCE to listOf(tr("Ambulance")), Sighting.Label.FIRE to listOf(tr("Fire")),
                Sighting.Label.UNKNOWN to listOf(tr("Other")), Sighting.Label.NOTHING to listOf(tr("Nothing"), tr("Saw nothing")))
            for ((label, texts) in buttons) for (text in texts) for (said in listOf(text, text.uppercase(), "  ${text.lowercase()}!"))
                if (CarMessages.label(said) != label) wrong.add("${l.code}: \"$said\" is ${CarMessages.label(said)}, not $label")
            // The explanation names four words; each must be one that is understood.
            val words = tr(help).trimEnd('.', '。').split('.', '。', '，').last { it.isNotBlank() }.let { if (l.code == "zh-Hant") tr(help) else it }
                .split(Regex("[^\\p{L}\\p{M}]+")).filter { it.isNotEmpty() }
            val understood = (1..2).flatMap { n -> words.windowed(n).mapNotNull { CarMessages.label(it.joinToString(" ")) } }.toSet()
            for (label in buttons.keys - Sighting.Label.UNKNOWN) if (label !in understood) wrong.add("${l.code}: the word for $label in the explanation is not understood")
        }
        assertEquals("", wrong.joinToString("\n"))
    }
}
