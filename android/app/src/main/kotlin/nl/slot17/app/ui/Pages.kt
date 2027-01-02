package nl.slot17.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key

/** Every page by its name. [pageIds] is what the tests walk through. */
val pageIds = listOf("history", "pi", "settings", "welcome", "bt", "link", "checks", "conn", "btdev", "net", "health", "logs", "logfile", "diag", "help", "helpwhat",
    "sounds", "levels", "notif", "language", "screen", "lock", "carauto", "examples", "location", "demo", "about", "limits", "server")

@Composable
fun PageOf(route: Route, root: Boolean = false, tabs: Boolean = true) = key(route, root) {
    when (route.id) {
        "history" -> HistoryPage(route)
        "pi" -> PiPage(route)
        "settings" -> SettingsPage(route)
        "welcome" -> WelcomePage(route)
        "bt" -> PairPage(route)
        "link" -> LinkPage(route)
        "checks" -> ChecksPage(route)
        "conn" -> ConnectionPage(route)
        "btdev" -> BluetoothPage(route)
        "net" -> NetworkPage(route)
        "health" -> HealthPage(route)
        "logs" -> LogsPage(route)
        "logfile" -> LogTextPage(route)
        "diag" -> DiagnosticsPage(route)
        "help" -> HelpPage(route)
        "helpwhat" -> HelpContentsPage(route)
        "sounds" -> SoundsPage(route)
        "levels" -> LevelsPage(route)
        "notif" -> NoticesPage(route)
        "language" -> LanguagePage(route)
        "screen" -> ScreenPage(route)
        "lock" -> CarPage(route)
        "carauto" -> AndroidAutoPage(route)
        "examples" -> ExamplesPage(route)
        "location" -> LocationPage(route)
        "demo" -> DemoPage(route)
        "about" -> AboutPage(route)
        "limits" -> LimitsPage(route)
        "server" -> ServerSettingsPage(route)
    }
}
