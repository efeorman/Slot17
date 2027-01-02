package nl.slot17.app

import android.content.Context
import android.os.SystemClock
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlinx.serialization.KSerializer
import nl.slot17.core.LogExport
import nl.slot17.core.ProtocolJson

/** Seconds on a clock that keeps counting while the phone sleeps, so ages only ever overstate. */
fun mono(): Double = SystemClock.elapsedRealtimeNanos() / 1e9

private val ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)
private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

/** The ISO time Swift's JSONEncoder writes, which the server's drive report reads. */
fun isoTime(ms: Long): String = ISO.format(Instant.ofEpochMilli(ms))

/** The one thread that writes files: what is saved first is also written first, and the screen never waits for it. */
private val disk = Executors.newSingleThreadExecutor { r -> Thread(r, "slot17-files").apply { isDaemon = true } }

private fun later(work: () -> Unit) = disk.execute { runCatching(work) }

/** Waits for everything asked for before it. Not for the main thread, except at the start and for what must be certain. */
private fun <T> inTurn(work: () -> T): T = disk.submit(Callable { work() }).get()

/**
 * An error in the same English words on every phone, for the log and behind a button. Android's own messages can hold an
 * address and are in the phone's language.
 */
fun errorWords(e: Throwable?): String = when (e) {
    null -> "unknown"
    is HttpStatus, is Explained -> e.message ?: "unknown"
    is java.net.SocketTimeoutException -> "timed out"
    is java.net.UnknownHostException -> "server not found"
    is java.net.ConnectException, is java.net.NoRouteToHostException -> "cannot connect"
    is javax.net.ssl.SSLException -> "secure connection failed"
    is java.net.SocketException, is java.io.EOFException -> "connection lost"
    else -> e.javaClass.simpleName
}

/** A reason in the app's own words. */
class Explained(why: String) : java.io.IOException(why)

/** The app's own log: recent lines in memory, everything in a file the Logs screen can send. */
class EventLog(private val file: File) {
    private val recentLines = ArrayDeque<String>()
    val recent: List<String> get() = synchronized(this) { recentLines.toList() }

    fun write(text: String) {
        val line = "${STAMP.format(Instant.now())} $text"
        synchronized(this) {
            recentLines.addLast(line)
            while (recentLines.size > 300) recentLines.removeFirst()
            later {
                if (file.length() > MAX_FILE) file.writeBytes(tailBytes(MAX_FILE / 2))
                file.appendText(line + "\n")
            }
        }
    }

    /**
     * The newest part, for whoever gets a copy: without places, and for a server nothing older than [sinceMs], when its
     * link was set. Reads the file, so not on the main thread.
     */
    fun tail(maxBytes: Int, sinceMs: Long = 0): ByteArray =
        LogExport.clean(inTurn { tailBytes(maxBytes.toLong()) }.decodeToString(), if (sinceMs > 0) STAMP.format(Instant.ofEpochMilli(sinceMs)) else null).encodeToByteArray()

    private fun tailBytes(max: Long): ByteArray {
        if (!file.exists()) return ByteArray(0)
        val all = file.readBytes()
        if (all.size <= max) return all
        var start = (all.size - max).toInt()
        while (start < all.size && all[start] != '\n'.code.toByte()) start++
        return all.copyOfRange(minOf(start + 1, all.size), all.size)
    }

    fun clear() = synchronized(this) {
        recentLines.clear()
        later { file.writeText("") }
    }

    companion object {
        private const val MAX_FILE = 4L * 1024 * 1024
    }
}

/** The last part sent of a drive was not the whole of it. */
const val DRIVE_MORE = "driveUploadMore"

/** Small things saved on the phone: settings and history as JSON files, the rest in preferences. */
class Store(context: Context) {
    private val dir = context.filesDir
    val prefs = context.getSharedPreferences("slot17", Context.MODE_PRIVATE)

    fun <T> load(name: String, serializer: KSerializer<T>): T? = readText(name)?.let { runCatching { ProtocolJson.decodeFromString(serializer, it) }.getOrNull() }

    /** In the background. [value] must not change afterwards. [done] hears, on the writing thread, whether it is kept. */
    fun <T> save(name: String, serializer: KSerializer<T>, value: T, done: (Boolean) -> Unit = {}) = later { done(write(name, serializer, value)) }

    /** At once; false when the phone did not keep it. */
    fun <T> saveNow(name: String, serializer: KSerializer<T>, value: T): Boolean = inTurn { write(name, serializer, value) }

    /** Written whole to a temporary file first, so a crash never leaves half a file. */
    private fun <T> write(name: String, serializer: KSerializer<T>, value: T): Boolean = runCatching {
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(ProtocolJson.encodeToString(serializer, value))
        Files.move(tmp.toPath(), File(dir, name).toPath(), StandardCopyOption.REPLACE_EXISTING)     // the old one stays when this fails
        true
    }.getOrDefault(false)

    fun readText(name: String): String? = runCatching { inTurn { File(dir, name).takeIf { it.exists() }?.readText() } }.getOrNull()
    fun writeText(name: String, text: String) = later { File(dir, name).writeText(text) }
    fun delete(name: String) = later { File(dir, name).delete() }

    /** The private link. App-private storage, excluded from backups (allowBackup is off). */
    var link: String?
        get() = prefs.getString("link", null)
        set(value) { prefs.edit().apply { if (value == null) remove("link") else putString("link", value) }.apply() }

    /** Another link, and with it, in one write, the time before which nothing goes to it. */
    fun changeLink(text: String, now: Long) =
        prefs.edit().putString("link", text).putLong("linkSince", now).putLong("lastDriveUpload", now).remove(DRIVE_MORE).apply()
}
