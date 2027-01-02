package nl.slot17.core

import java.text.Normalizer

/**
 * Urgent beeps as messages on an Android Auto screen, which Android Auto reads out. Android only:
 * on an iPhone the Live Activity shows on CarPlay instead.
 *
 * Android Auto wants a reply action on every message. A spoken reply here is a sighting, so "police"
 * or "saw nothing" marks what the driver saw without touching the phone.
 */
object CarMessages {
    /** At most one message per this many seconds, so Android Auto never reads out a string of them. */
    const val MIN_GAP_S = 30.0

    /** The last few messages Android Auto keeps in the conversation. */
    const val KEPT = 5

    fun text(channel: Int, strength: Double?): String =
        "Strong burst on L$channel" + (strength?.let { ", ${Fmt.fixed(it, 0)} dB" } ?: "")

    fun due(nowS: Double, lastS: Double?): Boolean = lastS == null || nowS - lastS >= MIN_GAP_S

    // Understood in every language of the app: English, Dutch and German, and the one word that the Greek buttons shorten.
    private val WORDS: List<Pair<Sighting.Label, List<String>>> = listOf(
        Sighting.Label.NOTHING to listOf("nothing", "none", "niks", "niets", "nichts"),
        Sighting.Label.POLICE to listOf("police", "politie", "polizei"),
        Sighting.Label.AMBULANCE to listOf("ambulance", "ambu", "krankenwagen", "rettungswagen"),
        Sighting.Label.FIRE to listOf("fire", "brandweer", "feuerwehr", "πυροσβεστική"),
        Sighting.Label.UNKNOWN to listOf("other", "anders", "andere", "something"),
    )

    /** The words on the buttons in the app's language: the ones the app tells people to say. */
    private fun own(): List<Pair<Sighting.Label, List<String>>> = listOf(
        Sighting.Label.NOTHING to listOf(tr("Nothing"), tr("Saw nothing")),
        Sighting.Label.POLICE to listOf(tr("Police")),
        Sighting.Label.AMBULANCE to listOf(tr("Ambulance")),
        Sighting.Label.FIRE to listOf(tr("Fire")),
        Sighting.Label.UNKNOWN to listOf(tr("Other")),
    )

    /** What a spoken reply means: "police", "I saw an ambulance", "niks"... or null if it's none of them. */
    fun label(reply: String): Sighting.Label? {
        val said = plain(reply)
        return (own() + WORDS).firstOrNull { (_, keys) -> keys.any { key -> plain(key).let { it.isNotBlank() && it in said } } }?.first
    }

    /**
     * Only its words, each with a space on both sides, so a word is found whole. Without capitals and accents, which
     * speech and typing often leave out. Chinese has no spaces: there every character counts as a word.
     */
    private fun plain(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD).lowercase().replace(ACCENTS, "")
        .replace(HAN, " $0 ").split(NOT_A_LETTER).filter { it.isNotEmpty() }.joinToString(" ", " ", " ")

    private val ACCENTS = Regex("\\p{M}+")
    private val HAN = Regex("\\p{IsHan}")
    private val NOT_A_LETTER = Regex("[^\\p{L}]+")

    /** What the app answers in the conversation after a reply. */
    fun answer(label: Sighting.Label?): String =
        if (label != null) "Marked: ${label.title}" else k("Not understood. Say police, ambulance, fire or nothing.")
}
