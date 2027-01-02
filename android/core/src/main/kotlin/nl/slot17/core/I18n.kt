package nl.slot17.core

import kotlinx.serialization.Serializable

/**
 * The app's words in the reader's language. The English text itself is the key, so a missing translation shows
 * English and never an empty label. The tables are `shared/i18n/<code>.json`, the same files for both apps.
 *
 * Only what is shown is translated. The app's log, stored alerts, drive data and support packages stay English, so
 * whoever helps can read them; [trText] translates such a stored text at the moment it is shown.
 */
object I18n {
    @Serializable
    data class Language(val code: String, val name: String, val hello: String, val rtl: Boolean = false)

    const val ENGLISH = "en"

    @Volatile var code: String = ENGLISH
        private set
    @Volatile private var table: Map<String, String> = emptyMap()

    fun use(code: String, table: Map<String, String>) {
        this.table = table
        this.code = code
    }

    fun translate(english: String): String? = table[english]?.takeIf { it.isNotEmpty() }

    /** The decimal mark is a point in these languages; everywhere else in the list it is a comma. */
    private val pointLanguages = setOf("en", "he", "zh-Hant", "ar")
    fun number(text: String): String = if (code in pointLanguages) text else text.replace('.', ',')

    /** The first language of the phone's own list that the app has, or English. */
    fun match(preferred: List<String>, available: Collection<String>): String {
        for (tag in preferred) candidate(tag, available)?.let { return it }
        return ENGLISH
    }

    private fun candidate(tag: String, available: Collection<String>): String? {
        val parts = tag.replace('_', '-').split('-')
        val language = when (val l = parts[0].lowercase()) {
            "iw" -> "he"
            "in" -> "id"
            "no", "nn" -> "nb"
            "mo" -> "ro"
            "sh", "bs", "cnr" -> "sr"
            else -> l
        }
        val rest = parts.drop(1).map { it.lowercase() }
        val wanted = when (language) {
            "pt" -> "pt-PT"
            "sr" -> "sr-Latn"
            // Simplified Chinese is another script; English is the safer choice there.
            "zh" -> if ("hans" !in rest && rest.any { it in setOf("hant", "tw", "hk", "mo") }) "zh-Hant" else return null
            else -> language
        }
        return available.firstOrNull { it.equals(wanted, ignoreCase = true) }
    }
}

/** Marks an English text for translation where it is only stored; [trText] shows it. */
fun k(english: String): String = english

/** An English text of this app in the chosen language, with its `{name}` places filled in. */
fun tr(english: String, vararg values: Pair<String, Any?>): String = trPattern(english, values)

/** [tr] for a text that is found by a pattern instead of written in the call. */
fun trPattern(english: String, values: Array<out Pair<String, Any?>>): String = fill(I18n.translate(english) ?: english, values)

private fun fill(text: String, values: Array<out Pair<String, Any?>>): String {
    if (values.isEmpty()) return text
    return PLACE.replace(text) { m -> values.firstOrNull { it.first == m.groupValues[1] }?.second?.toString() ?: m.value }
}

/**
 * A text that was stored or received in English. A text with numbers is found by its pattern:
 * "waiting 12 s" by the key "waiting {0} s". An unknown text is shown as it came.
 */
fun trText(english: String): String {
    I18n.translate(english)?.let { return it }
    val numbers = mutableListOf<String>()
    val pattern = NUMBER.replace(english) { m -> numbers.add(m.value); "{${numbers.size - 1}}" }
    if (numbers.isEmpty()) return english
    val found = I18n.translate(pattern) ?: return english
    return PLACE.replace(found) { m -> m.groupValues[1].toIntOrNull()?.let(numbers::getOrNull)?.let(I18n::number) ?: m.value }
}

private val PLACE = Regex("""\{(\w+)\}""")
private val NUMBER = Regex("""\d+(?:\.\d+)?""")
