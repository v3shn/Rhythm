package com.v3shn.rhythm

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.unshoo.pixelmusic.data.stream.CloudStreamSecurity
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest

/** A version offered in update.json, which tools/prepare-update.ps1 writes. */
class Update(val code: Int, val name: String, val file: String, val size: Long, val sha256: String, val notes: String)

/** Finds and downloads new versions from the project's GitHub releases. */
class Updater(private val http: OkHttpClient, private val base: String = RELEASES, private val pause: Long = 1500,
              private val trusted: (String) -> Boolean = { CloudStreamSecurity.isSafeRemoteStreamUrl(it, HOSTS) }) {

    /** A failure that another try would not change. */
    private class Refused(message: String) : IOException(message)
    /** The newest release, or null if it has no update information. */
    fun latest(): Update? = open(base + "update.json") { response ->
        try {
            val o = JSONObject(response.peekBody(64L shl 10).string())
            Update(o.getInt("code"), o.getString("name"), o.getString("file"), o.getLong("size"),
                o.getString("sha256").lowercase(), o.optString("notes")).also {
                if (!it.file.matches(Regex("[A-Za-z0-9._-]+\\.apk")) || !it.sha256.matches(Regex("[0-9a-f]{64}")) ||
                    it.size !in 1..LIMIT) throw JSONException("Unexpected value")
            }
        } catch (e: JSONException) { throw IOException("The update information is damaged.", e) }
    }

    /**
     * Save the update to [target], which appears only when every byte is right.
     * After a lost connection it goes on from the same place. One download runs at a time.
     */
    @Synchronized fun download(update: Update, target: File, progress: (Int) -> Unit) {
        val chunk = ByteArray(16 shl 10)
        val digest = MessageDigest.getInstance("SHA-256")
        fun matches() = digest.digest().joinToString("") { "%02x".format(it) } == update.sha256
        // The user may have closed the installer last time.
        if (target.length() == update.size) {
            target.inputStream().use { while (true) { val count = it.read(chunk); if (count < 0) break; digest.update(chunk, 0, count) } }
            if (matches()) return
        }
        val part = File(target.path + ".part")
        try {
            var total = 0L
            var shown = -1
            var failures = 0
            part.outputStream().use { output ->
                while (total < update.size) {
                    val start = total
                    try {
                        open(base + update.file, start) { response ->
                            val source = response.body()!!.source()
                            // A server may send the whole file again.
                            if (response.code() != 206) source.skip(start)
                            while (true) {
                                val count = source.read(chunk)
                                if (count < 0) break
                                total += count
                                if (total > update.size) throw Refused(DAMAGED)
                                digest.update(chunk, 0, count)
                                output.write(chunk, 0, count)
                                val percent = (total * 100 / update.size).toInt()
                                if (percent != shown) { shown = percent; progress(percent) }
                            }
                            if (total < update.size) throw Refused(DAMAGED)
                        } ?: throw Refused("The update file is missing.")
                    } catch (e: Refused) {
                        throw e
                    } catch (e: IOException) {
                        failures = if (total > start) 1 else failures + 1
                        if (failures > 3) throw IOException("The download stopped. Check your network and tap Update again.", e)
                        Thread.sleep(pause)
                    }
                }
            }
            if (!matches()) throw Refused(DAMAGED)
            target.delete()
            if (!part.renameTo(target)) throw Refused("Could not save the update.")
        } finally {
            part.delete()
        }
    }

    /** GitHub answers with redirects. Follow them only to its own hosts. */
    private fun <T : Any> open(address: String, start: Long = 0, read: (Response) -> T): T? {
        var url = HttpUrl.parse(address) ?: throw Refused("Invalid update address.")
        repeat(6) {
            val request = Request.Builder().url(url).header("Accept-Encoding", "identity")
            if (start > 0) request.header("Range", "bytes=$start-")
            http.newCall(request.build()).execute().use { r ->
                if (r.isRedirect) url = r.header("Location")?.let { url.resolve(it) }?.takeIf { trusted(it.toString()) }
                    ?: throw Refused("The update server sent an unexpected address.")
                else if (r.code() == 404) return null
                else if (!r.isSuccessful) throw Refused("The update server returned HTTP ${r.code()}.")
                else return read(r)
            }
        }
        throw Refused("The update server is not responding correctly.")
    }
    companion object {
        const val RELEASES = "https://github.com/v3shn/Rhythm/releases/latest/download/"
        private val HOSTS = setOf("github.com", "githubusercontent.com")
        private const val LIMIT = 64L shl 20
        private const val DAMAGED = "The update file is damaged. Try again later."
        const val FILE = "update.apk"
        const val AUTHORITY = "com.v3shn.rhythm.update"
    }
}

/** Lets the Android installer read the downloaded update, and nothing else. Used from Android 7. */
class UpdateFile : ContentProvider() {
    private fun file() = File(context!!.filesDir, Updater.FILE)
    override fun onCreate() = true
    override fun getType(uri: Uri) = "application/vnd.android.package-archive"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException()
        return ParcelFileDescriptor.open(file(), ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor =
        MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf<Any>(Updater.FILE, file().length())) }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
}
