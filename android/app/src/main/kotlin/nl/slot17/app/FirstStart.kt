package nl.slot17.app

import android.content.Context
import android.content.pm.PackageInfo

/**
 * The language and welcome pages come only at a real first start, never to someone who updates. Decided before the
 * app writes anything, because its first log line already makes a file.
 */
object FirstStart {
    enum class Step { LANGUAGE, WELCOME }

    private const val KEY = "firstStart"
    private const val DONE = "done"
    /** When the app was last installed or updated, as it was when the step was stored. */
    private const val AT = "firstStartAt"

    /** What an app that was used before leaves behind. */
    val USED = setOf("settings.json", "alerts.json", "sightings.json", "bluetooth.json", "track.json", "app.log",
        "support-sent.json", "remote-config.json")

    /**
     * The step to show, or null. [flag] is what an earlier start stored: a step not finished yet, or done. [flagAt] is
     * the install or update it belongs to: after an update nothing of a first start comes back.
     */
    fun decide(flag: String?, files: Collection<String>, prefKeys: Collection<String>, installedAt: Long, updatedAt: Long, flagAt: Long = updatedAt): Step? = when {
        flag != null && flagAt != updatedAt -> null
        flag != null -> Step.entries.firstOrNull { it.name == flag }
        installedAt != updatedAt -> null
        files.any { it in USED } -> null
        prefKeys.any { it !in setOf(KEY, AT) && !it.startsWith("language") } -> null
        else -> Step.LANGUAGE
    }

    /** Decides and remembers it, so the app being closed half-way does not end the first start. */
    fun check(context: Context): Step? {
        val prefs = context.getSharedPreferences("slot17", Context.MODE_PRIVATE)
        val info: PackageInfo? = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val step = decide(prefs.getString(KEY, null), context.filesDir.list()?.toList() ?: emptyList(), prefs.all.keys,
            info?.firstInstallTime ?: 0, info?.lastUpdateTime ?: 0,
            // A step stored before the time was kept with it: of this install, unless an update came since.
            prefs.getLong(AT, info?.firstInstallTime ?: 0))
        prefs.edit().putLong(AT, info?.lastUpdateTime ?: 0).putString(KEY, step?.name ?: DONE).apply()
        return step
    }

    fun save(context: Context, step: Step?) =
        context.getSharedPreferences("slot17", Context.MODE_PRIVATE).edit().putString(KEY, step?.name ?: DONE).apply()
}
