package nl.slot17.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The app's own line icons on a 24 by 24 grid; the iPhone app draws the same paths. S is a line, F is filled. */
object Icons17 {
    private val made = HashMap<String, ImageVector>()
    /** These point somewhere, so they turn round in a right-to-left language. */
    private val directed = setOf("chevR", "chevL", "back", "undo", "spk", "spkOff", "spkMute")

    operator fun get(name: String): ImageVector = made.getOrPut(name) {
        val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = name in directed)
        for (part in PATHS.getValue(name).split('|')) {
            val nodes = addPathNodes(part.drop(1))
            if (part[0] == 'F') b.addPath(nodes, pathFillType = PathFillType.EvenOdd, fill = SolidColor(Color.Black))
            else b.addPath(nodes, stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round)
        }
        b.build()
    }

    val names: Set<String> get() = PATHS.keys
    /** The lines themselves, for what is drawn outside Compose (the car's screen). */
    fun parts(name: String): List<String> = PATHS.getValue(name).split('|')

    private val PATHS = mapOf(
        "chevR" to "SM9 5l7 7-7 7",
        "chevL" to "SM15 5l-7 7 7 7",
        "chevUD" to "SM8 9l4-4 4 4M8 15l4 4 4-4",
        "back" to "SM20 12H5M11 6l-6 6 6 6",
        "close" to "SM6 6l12 12M18 6L6 18",
        "plus" to "SM12 5v14M5 12h14",
        "minus" to "SM5 12h14",
        "more" to "FM3.3 12a1.7 1.7 0 1 0 3.4 0a1.7 1.7 0 1 0 -3.4 0z|FM10.3 12a1.7 1.7 0 1 0 3.4 0a1.7 1.7 0 1 0 -3.4 0z|FM17.3 12a1.7 1.7 0 1 0 3.4 0a1.7 1.7 0 1 0 -3.4 0z",
        "moreV" to "FM10.3 5a1.7 1.7 0 1 0 3.4 0a1.7 1.7 0 1 0 -3.4 0z|FM10.3 12a1.7 1.7 0 1 0 3.4 0a1.7 1.7 0 1 0 -3.4 0z|FM10.3 19a1.7 1.7 0 1 0 3.4 0a1.7 1.7 0 1 0 -3.4 0z",
        "check" to "SM5 12.5l4.5 4.5L19 7.5",
        "ok" to "SM3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z|SM8 12.3l2.8 2.8 5.4-5.6",
        "warn" to "SM12 4l9 15.5H3zM12 10v4.5M12 17v.3",
        "bad" to "SM7.5 3.5h9a4 4 0 0 1 4 4v9a4 4 0 0 1 -4 4h-9a4 4 0 0 1 -4 -4v-9a4 4 0 0 1 4 -4z|SM12 7.5v5.5M12 16.2v.3",
        "wait" to "SM3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z|SM12 7v5l3 2",
        "off" to "SM3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z|SM8 12h8",
        "spk" to "SM4 9.5h3l5-4v13l-5-4H4zM16 9a4 4 0 0 1 0 6M18.5 6.5a8 8 0 0 1 0 11",
        "spkOff" to "SM4 9.5h3l5-4v13l-5-4H4zM16 9.5l5 5M21 9.5l-5 5",
        "spkMute" to "SM3 9.5h3l5-4v13l-5-4H3z|SM14 12a4 4 0 1 0 8 0a4 4 0 1 0 -8 0z|SM18 10v2.2l1.4.9",
        "bell" to "SM6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 2h-15zM10 20.5a2 2 0 0 0 4 0",
        "bellF" to "FM6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 2h-15z|SM10 20.5a2 2 0 0 0 4 0",
        "bellOff" to "SM8.2 6.3A6 6 0 0 1 18 11v5.3M16.5 18.5h-12l1.500-2V11c0-.7.1-1.300.3-1.900M10 20.5a2 2 0 0 0 4 0M4 4l16 16",
        "bt" to "SM7 8l10 8-5 4V4l5 4-10 8",
        "link" to "SM10 14a4 4 0 0 0 5.700 0l3-3A4 4 0 0 0 13 5.300l-1 1M14 10a4 4 0 0 0-5.700 0l-3 3A4 4 0 0 0 11 18.700l1-1",
        "lost" to "SM12 18.500v.3M8.500 15a5 5 0 0 1 7 0M5.500 12a9 9 0 0 1 3.500-2.300M14 9.200a9 9 0 0 1 4.500 2.800M3 9a13 13 0 0 1 3.500-2.500M10.500 5.200A13 13 0 0 1 21 9M4 3l16 18",
        "stop" to "SM8 5.5h8a2.5 2.5 0 0 1 2.5 2.5v8a2.5 2.5 0 0 1 -2.5 2.5h-8a2.5 2.5 0 0 1 -2.5 -2.5v-8a2.5 2.5 0 0 1 2.5 -2.5z",
        "power" to "SM12 4v8M7.500 7a7 7 0 1 0 9 0",
        "bolt" to "SM13 3L5 13.500h6L10 21l9-11h-6.500z",
        "ant" to "SM12 11v10M7.800 13.200a6 6 0 0 1 0-8.400M16.200 4.800a6 6 0 0 1 0 8.400|SM10 9a2 2 0 1 0 4 0a2 2 0 1 0 -4 0z",
        "live" to "SM6.4 4.5h11.2a1.4 1.4 0 0 1 1.4 1.4v0.8a1.4 1.4 0 0 1 -1.4 1.4h-11.2a1.4 1.4 0 0 1 -1.4 -1.4v-0.8a1.4 1.4 0 0 1 1.4 -1.4z|SM6.4 10.2h11.2a1.4 1.4 0 0 1 1.4 1.4v0.8a1.4 1.4 0 0 1 -1.4 1.4h-11.2a1.4 1.4 0 0 1 -1.4 -1.4v-0.8a1.4 1.4 0 0 1 1.4 -1.4z|SM6.4 15.9h11.2a1.4 1.4 0 0 1 1.4 1.4v0.8a1.4 1.4 0 0 1 -1.4 1.4h-11.2a1.4 1.4 0 0 1 -1.4 -1.4v-0.8a1.4 1.4 0 0 1 1.4 -1.4z",
        "liveF" to "FM6.1 4h11.8a1.6 1.6 0 0 1 1.6 1.6v1.2a1.6 1.6 0 0 1 -1.6 1.6h-11.8a1.6 1.6 0 0 1 -1.6 -1.6v-1.2a1.6 1.6 0 0 1 1.6 -1.6z|FM6.1 9.8h11.8a1.6 1.6 0 0 1 1.6 1.6v1.2a1.6 1.6 0 0 1 -1.6 1.6h-11.8a1.6 1.6 0 0 1 -1.6 -1.6v-1.2a1.6 1.6 0 0 1 1.6 -1.6z|FM6.1 15.6h11.8a1.6 1.6 0 0 1 1.6 1.6v1.2a1.6 1.6 0 0 1 -1.6 1.6h-11.8a1.6 1.6 0 0 1 -1.6 -1.6v-1.2a1.6 1.6 0 0 1 1.6 -1.6z",
        "hist" to "SM4.500 12a7.500 7.500 0 1 0 2.300-5.400M4.500 4.500v3.800h3.800M12 8v4.300l2.800 1.700",
        "histF" to "FM12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18zM11 7h2v4.500l3.300 2-1 1.700L11 12.600z",
        "chip" to "SM9 7h6a2 2 0 0 1 2 2v6a2 2 0 0 1 -2 2h-6a2 2 0 0 1 -2 -2v-6a2 2 0 0 1 2 -2z|SM10 4v3M14 4v3M10 17v3M14 17v3M4 10h3M4 14h3M17 10h3M17 14h3",
        "chipF" to "FM8.500 6h7A2.500 2.500 0 0 1 18 8.500v7a2.500 2.500 0 0 1-2.500 2.500h-7A2.500 2.500 0 0 1 6 15.500v-7A2.500 2.500 0 0 1 8.500 6zM10 10v4h4v-4z|SM10 3.500V6M14 3.500V6M10 18v2.500M14 18v2.500M3.500 10H6M3.500 14H6M18 10h2.500M18 14h2.500",
        "gear" to "SM10.10 5.78L10.59 3.11L13.41 3.11L13.90 5.78L15.05 6.26L17.29 4.72L19.28 6.71L17.74 8.95L18.22 10.10L20.89 10.59L20.89 13.41L18.22 13.90L17.74 15.05L19.28 17.29L17.29 19.28L15.05 17.74L13.90 18.22L13.41 20.89L10.59 20.89L10.10 18.22L8.95 17.74L6.71 19.28L4.72 17.29L6.26 15.05L5.78 13.90L3.11 13.41L3.11 10.59L5.78 10.10L6.26 8.95L4.72 6.71L6.71 4.72L8.95 6.26z|SM9.2 12a2.8 2.8 0 1 0 5.6 0a2.8 2.8 0 1 0 -5.6 0z",
        "gearF" to "FM10.10 5.78L10.59 3.11L13.41 3.11L13.90 5.78L15.05 6.26L17.29 4.72L19.28 6.71L17.74 8.95L18.22 10.10L20.89 10.59L20.89 13.41L18.22 13.90L17.74 15.05L19.28 17.29L17.29 19.28L15.05 17.74L13.90 18.22L13.41 20.89L10.59 20.89L10.10 18.22L8.95 17.74L6.71 19.28L4.72 17.29L6.26 15.05L5.78 13.90L3.11 13.41L3.11 10.59L5.78 10.10L6.26 8.95L4.72 6.71L6.71 4.72L8.95 6.26zM12 8.800a3.200 3.200 0 1 0 0 6.400 3.200 3.200 0 0 0 0-6.400z",
        "rotate" to "SM5.7 10h12.6a2.2 2.2 0 0 1 2.2 2.2v5.1a2.2 2.2 0 0 1 -2.2 2.2h-12.6a2.2 2.2 0 0 1 -2.2 -2.2v-5.1a2.2 2.2 0 0 1 2.2 -2.2z|SM7.500 6.500a6.500 6.500 0 0 1 8.600-.4M16.500 3v3.400h-3.400",
        "plane" to "SM12 3c.9 0 1.500 1 1.500 2.500V9l7 4v2l-7-2v4.500l2 1.500v1.500l-3.500-1-3.500 1V19l2-1.500V13l-7 2v-2l7-4V5.500C10.500 4 11.100 3 12 3z",
        "up" to "SM4 16l5-5 4 4 7-7M15 8h5v5",
        "down" to "SM4 8l5 5 4-4 7 7M15 16h5v-5",
        "steady" to "SM4 12h16M16 8l4 4-4 4",
        "pulse" to "SM3 15h5V8h3v7h10",
        "shield" to "SM12 3l7 3v5.500c0 4.500-3 7.800-7 9.500-4-1.700-7-5-7-9.500V6z",
        "cross" to "SM9.500 4h5v5.500H20v5h-5.500V20h-5v-5.500H4v-5h5.500z",
        "flame" to "SM12.500 3c.3 3.200 4.500 5.200 4.500 10.200a5 5 0 0 1-10 0c0-2 .9-3.400 1.900-4.400.2 1.500.9 2.400 1.700 2.700C10.300 8.800 11 5.500 12.500 3z",
        "quest" to "SM3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z|SM9.500 9.700a2.500 2.500 0 1 1 3.700 2.200c-.8.500-1.200 1-1.200 1.900M12 16.700v.3",
        "none" to "SM9.800 6.300A9.500 9.500 0 0 1 12 6c5.500 0 9 6 9 6a15 15 0 0 1-2.700 3.300M15.500 17.200A8 8 0 0 1 12 18c-5.500 0-9-6-9-6a15 15 0 0 1 3.700-4M4 4l16 16",
        "play" to "FM8 5.500v13l11-6.500z",
        "rec" to "SM3.5 12a8.5 8.5 0 1 0 17 0a8.5 8.5 0 1 0 -17 0z|FM8.5 12a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0z",
        "doc" to "SM7 3.500h7l4 4v13H7zM14 3.500v4h4M10 12.500h5M10 16h5",
        "help" to "SM3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z|SM8.5 12a3.5 3.5 0 1 0 7 0a3.5 3.5 0 1 0 -7 0z|SM5.600 5.600l3.900 3.900M14.500 14.500l3.900 3.900M18.400 5.600l-3.900 3.900M9.500 14.500l-3.900 3.900",
        "trash" to "SM5 7h14M10 7V4.500h4V7M7 7l1 13h8l1-13",
        "share" to "SM12 14V4M8.500 7L12 3.500 15.500 7M7 10.500H5.500V20h13v-9.500H17",
        "copy" to "SM10 8h7a2 2 0 0 1 2 2v8a2 2 0 0 1 -2 2h-7a2 2 0 0 1 -2 -2v-8a2 2 0 0 1 2 -2z|SM5 16V5.500A1.500 1.500 0 0 1 6.500 4H15",
        "info" to "SM3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z|SM12 11v5.500M12 7.500v.3",
        "lock" to "SM8 10.5h8a2 2 0 0 1 2 2v5a2 2 0 0 1 -2 2h-8a2 2 0 0 1 -2 -2v-5a2 2 0 0 1 2 -2z|SM8.500 10.500V8a3.500 3.500 0 0 1 7 0v2.500",
        "pin" to "SM12 21s-6-5.700-6-10.500a6 6 0 0 1 12 0C18 15.300 12 21 12 21z|SM9.8 10.5a2.2 2.2 0 1 0 4.4 0a2.2 2.2 0 1 0 -4.4 0z",
        "levels" to "SM4 7h9M17 7h3M4 12h3M11 12h9M4 17h10M18 17h2|SM13 7a2 2 0 1 0 4 0a2 2 0 1 0 -4 0z|SM7 12a2 2 0 1 0 4 0a2 2 0 1 0 -4 0z|SM14 17a2 2 0 1 0 4 0a2 2 0 1 0 -4 0z",
        "sun" to "SM8 12a4 4 0 1 0 8 0a4 4 0 1 0 -8 0z|SM12 3v2M12 19v2M3 12h2M19 12h2M5.600 5.600L7 7M17 17l1.400 1.400M18.400 5.600L17 7M7 17l-1.400 1.400",
        "demo" to "SM6.5 5.5h11a3 3 0 0 1 3 3v7a3 3 0 0 1 -3 3h-11a3 3 0 0 1 -3 -3v-7a3 3 0 0 1 3 -3z|SM10.500 9.500v5l4.500-2.500z",
        "upd" to "SM19.500 12a7.500 7.500 0 1 1-2.200-5.300M19.500 4.500v4h-4",
        "car" to "SM4.500 17v-4.500l2-5h11l2 5V17M4.500 12.500h15M4.500 17v1.500M19.500 17v1.500M4.500 17h15|SM7.500 14.800v.2M16.500 14.800v.2",
        "note" to "SM5 19l1-4L16.500 4.500l3 3L9 18z",
        "undo" to "SM9 7l-4.500 4.500L9 16M5 11.500h9a5 5 0 0 1 0 10h-2",
        "dot" to "FM7 12a5 5 0 1 0 10 0a5 5 0 1 0 -10 0z",
        "phone" to "SM9.5 3h5a2.5 2.5 0 0 1 2.5 2.5v13a2.5 2.5 0 0 1 -2.5 2.5h-5a2.5 2.5 0 0 1 -2.5 -2.5v-13a2.5 2.5 0 0 1 2.5 -2.5z|SM11 18h2",
        "server" to "SM5.5 5h13a1.5 1.5 0 0 1 1.5 1.5v3a1.5 1.5 0 0 1 -1.5 1.5h-13a1.5 1.5 0 0 1 -1.5 -1.5v-3a1.5 1.5 0 0 1 1.5 -1.5z|SM5.5 13h13a1.5 1.5 0 0 1 1.5 1.5v3a1.5 1.5 0 0 1 -1.5 1.5h-13a1.5 1.5 0 0 1 -1.5 -1.5v-3a1.5 1.5 0 0 1 1.5 -1.5z|SM7.500 8h.3M7.500 16h.3",
        "ear" to "SM5 12a7 7 0 0 1 14 0M8.500 12a3.500 3.500 0 0 1 7 0|FM11.2 12.2a0.8 0.8 0 1 0 1.6 0a0.8 0.8 0 1 0 -1.6 0z|SM12 14.500V20"
    )
}
