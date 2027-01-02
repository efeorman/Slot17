package nl.slot17.app

import android.app.LocaleManager
import android.content.Context
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import nl.slot17.core.I18n
import nl.slot17.core.ProtocolJson

/**
 * The app's language: the phone's, unless one is chosen. The choice is Android's own per-app language from Android 13
 * on (so it also shows in the phone's settings), and a preference before that. The tables are shared/i18n.
 */
object Lang {
    var all by mutableStateOf(listOf(I18n.Language(I18n.ENGLISH, "English", "Hello")))
        private set
    /** The language on the screen now. Everything shown reads it, so a change redraws it all. */
    var code by mutableStateOf(I18n.ENGLISH)
        private set
    /** The language chosen in the app, or null: follow the phone. */
    var chosen by mutableStateOf<String?>(null)
        private set
    /** Called after a change, for what is drawn outside the app's own screen. */
    var onChange: () -> Unit = {}

    val current: I18n.Language get() = all.firstOrNull { it.code == code } ?: all.first()

    fun start(context: Context) {
        read(context, "languages.json")?.let { text ->
            runCatching { ProtocolJson.decodeFromString(ListSerializer(I18n.Language.serializer()), text) }.getOrNull()
                ?.takeIf { it.isNotEmpty() }?.let { all = it }
        }
        update(context)
    }

    /** Reads the choice and the phone's list again: at the start, and when Android says that either changed. */
    fun update(context: Context) {
        val before = code
        chosen = storedChoice(context)
        val now = chosen ?: phoneLanguage(context)
        if (now != before || I18n.code != now) load(context, now)
        if (now != before) onChange()
    }

    /** Null follows the phone again. */
    fun choose(context: Context, wanted: String?) {
        prefs(context).edit().apply { if (wanted == null) remove(KEY) else putString(KEY, wanted) }.apply()
        if (Build.VERSION.SDK_INT >= 33) runCatching {
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                if (wanted == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(wanted)
            handedOver(context)                     // only when Android took it
        }
        val before = code
        chosen = wanted
        val now = wanted ?: phoneLanguage(context)
        if (now != before) { load(context, now); onChange() }
    }

    /** The language the phone's own list leads to, whatever is chosen here. */
    fun phoneLanguage(context: Context): String = I18n.match(phoneTags(context), all.map { it.code })

    private fun phoneTags(context: Context): List<String> {
        val list = (if (Build.VERSION.SDK_INT >= 33) runCatching {
            context.getSystemService(LocaleManager::class.java).systemLocales
        }.getOrNull()?.takeIf { !it.isEmpty } else null) ?: Resources.getSystem().configuration.locales
        return (0 until list.size()).map { list[it].toLanguageTag() }
    }

    private fun storedChoice(context: Context): String? {
        val codes = all.map { it.code }
        val kept = prefs(context).getString(KEY, null)?.takeIf { it in codes }
        if (Build.VERSION.SDK_INT >= 33) {
            val own = runCatching { context.getSystemService(LocaleManager::class.java).applicationLocales }.getOrNull()
            if (own != null) {
                if (own.isEmpty) {
                    // Chosen here before the phone went to Android 13: Android gets it once. After that its own
                    // setting is the one that counts, also when it is put back to the phone's language.
                    if (kept == null || prefs(context).getBoolean(HANDED_OVER, false)) return null
                    choose(context, kept)
                    return kept
                }
                handedOver(context)                 // chosen in Android's settings: an older choice here is over
                return I18n.match((0 until own.size()).map { own[it].toLanguageTag() }, codes)
            }
        }
        return kept
    }

    private fun handedOver(context: Context) {
        if (!prefs(context).getBoolean(HANDED_OVER, false)) prefs(context).edit().putBoolean(HANDED_OVER, true).apply()
    }

    private fun load(context: Context, wanted: String) {
        val table = if (wanted == I18n.ENGLISH) emptyMap() else table(context, wanted)
        I18n.use(wanted, table)
        code = wanted
    }

    private fun table(context: Context, code: String): Map<String, String> = read(context, "$code.json")?.let {
        runCatching { ProtocolJson.decodeFromString(MapSerializer(String.serializer(), String.serializer()), it) }.getOrNull()
    } ?: emptyMap()

    private fun read(context: Context, name: String): String? =
        runCatching { context.assets.open(name).use { it.readBytes().decodeToString() } }.getOrNull()

    /** For tests: words of its own, without a file. */
    internal fun useTable(wanted: String, table: Map<String, String>) {
        I18n.use(wanted, table)
        code = wanted
    }

    private fun prefs(context: Context) = context.getSharedPreferences("slot17", Context.MODE_PRIVATE)
    private const val KEY = "language"
    private const val HANDED_OVER = "languageHandedOver"
}
