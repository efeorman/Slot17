package nl.slot17.app

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.slot17.core.ProtocolJson
import nl.slot17.core.TeamReservation
import nl.slot17.core.TeamStatus
import nl.slot17.core.TeamTicket

/**
 * The Slot17 team's inbox at support.slot17.cloud, straight from this phone (1.12): no server needed. The phone asks
 * for a code, sends its own log and (only when asked) its drive data there, and hands the code with its upload token to
 * the Pi, which sends the package itself in pieces. Nothing can be read back from the inbox: the upload token
 * only adds to that one package and says how far it is; the delete token takes it back.
 */
class TeamInbox(private val base: String = BASE) {
    private fun open(path: String, method: String, timeoutS: Int = 30): HttpURLConnection =
        (URL(if (path.isEmpty()) base else "$base/$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = timeoutS * 1000
            readTimeout = timeoutS * 1000
            useCaches = false
            setRequestProperty("User-Agent", "Slot17-Android")
        }

    private suspend fun perform(c: HttpURLConnection, body: ByteArray? = null): Result<ByteArray> = withContext(Dispatchers.IO) {
        try {
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/octet-stream")
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val status = c.responseCode
            if (status != 200) Result.failure(HttpStatus(status)) else Result.success(c.inputStream.readBytes())
        } catch (e: IOException) {
            Result.failure(e)
        } finally {
            c.disconnect()
        }
    }

    /** A code for a package still to come. Only after the person agreed: the consent header says so. */
    suspend fun reserve(): Result<TeamReservation> =
        perform(open("", "POST").apply { setRequestProperty("X-Slot17-Consent", "yes") }, ByteArray(0)).mapCatching {
            ProtocolJson.decodeFromString(TeamReservation.serializer(), it.decodeToString())
        }

    /** This phone's log ("app-log.txt") or drive data ("drive-data-with-places.json"), beside the package. */
    suspend fun phoneFile(t: TeamTicket, name: String, data: ByteArray): Result<ByteArray> =
        perform(open("${t.code}/phone/$name", "PUT", 120).apply { setRequestProperty("Authorization", "Bearer ${t.uploadToken}") }, data)

    suspend fun status(t: TeamTicket): Result<TeamStatus> =
        perform(open(t.code, "GET").apply { setRequestProperty("Authorization", "Bearer ${t.uploadToken}") }).mapCatching {
            ProtocolJson.decodeFromString(TeamStatus.serializer(), it.decodeToString())
        }

    /** Takes it back: deleted from the inbox at once. Already gone (404) counts as done. */
    suspend fun delete(t: TeamTicket): Result<Unit> {
        val r = perform(open(t.code, "DELETE").apply { setRequestProperty("X-Delete-Token", t.deleteToken) })
        return if (r.isSuccess || ServerClient.status(r.exceptionOrNull()) == 404) Result.success(Unit) else Result.failure(r.exceptionOrNull()!!)
    }

    companion object {
        const val BASE = "https://support.slot17.cloud/v2/packages"

        /** Why the inbox refused, in the app's words. */
        fun why(error: Throwable?): String = when (ServerClient.status(error)) {
            400 -> "the Slot17 team's inbox refused it"
            403 -> "the code's token is not right"
            404 -> "the Slot17 team's inbox no longer has it"
            413 -> "it is over 10 GB"
            429 -> "too many packages today; try again tomorrow"
            507 -> "the Slot17 team's inbox is full; try again later"
            else -> errorWords(error)
        }
    }
}
