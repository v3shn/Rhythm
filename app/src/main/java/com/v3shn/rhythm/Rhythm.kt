package com.v3shn.rhythm

import android.app.Application
import android.content.ContentUris
import android.content.pm.PackageInfo
import android.os.Build
import android.provider.MediaStore.Audio.Media
import android.util.Log
import android.util.LruCache
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.media.AudioManager
import android.net.Uri
import okhttp3.OkHttpClient
import org.conscrypt.Conscrypt
import org.json.JSONArray
import java.io.InputStream
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.*

/** Song links can carry private keys, so reports leave every link out. */
internal fun hideLinks(text: String) = text.replace(Regex("https?://\\S+"), "[link]")

class Rhythm : Application() {
    val tasks = Executors.newFixedThreadPool(2)
    val images = Executors.newFixedThreadPool(3)
    val bitmaps = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 10).toInt().coerceAtMost(8 shl 20)) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    /** The main color of recent covers. */
    val seeds = LruCache<String, Int>(200)
    // Old Android keeps a font in memory for each time it is opened, so open each one once.
    val bold: Typeface by lazy { Typeface.createFromAsset(assets, "fonts/nunito_bold.ttf") }
    val black: Typeface by lazy { Typeface.createFromAsset(assets, "fonts/nunito_black.ttf") }
    val prefs by lazy { getSharedPreferences("Rhythm", MODE_PRIVATE) }
    val http by lazy { network() }
    val volume by lazy { Volume(getSystemService(AUDIO_SERVICE) as AudioManager) }
    val catalog by lazy {
        Catalog(http, prefs.getString("lookup", null) ?: Saavn.SHARED, prefs.getString("helper", null).orEmpty(),
            listOf({ Nearby.gateways(this) }, { Nearby.shout() }))
    }

    var updater: Updater? = null
        get() = field ?: Updater(http).also { field = it }
    @Suppress("DEPRECATION")
    val version: PackageInfo get() = packageManager.getPackageInfo(packageName, 0)

    override fun onCreate() {
        super.onCreate()
        val system = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            // Keep the first cause for a report. The process ends right after this, so write it at once.
            val cause = generateSequence(e) { it.cause }.take(20).last()
            runCatching {
                prefs.edit().putString("crash", Log.getStackTraceString(cause).take(1800)).putBoolean("crashed", true).commit()
            }
            system?.uncaughtException(thread, e)
        }
    }

    /** Remember the last few problems on the device, for a report the user can choose to send. */
    @Synchronized fun problem(what: String, e: Throwable?) {
        val causes = generateSequence(e) { it.cause }.take(4).joinToString(" < ") { "${it.javaClass.simpleName}: ${it.message}" }
        val line = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date()) + " " + hideLinks("$what: $causes").take(400)
        val lines = prefs.getString("problems", "").orEmpty().lines().filter { it.isNotEmpty() }
        prefs.edit().putString("problems", (lines + line.replace('\n', ' ')).takeLast(8).joinToString("\n")).apply()
    }

    fun report(): String {
        val problems = prefs.getString("problems", "").orEmpty().ifEmpty { "None noted" }
        val crash = prefs.getString("crash", "").orEmpty()
        return "Rhythm ${version.versionName}, Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}\n\n" +
            "Recent problems:\n$problems" + if (crash.isEmpty()) "" else "\n\nLast crash:\n${hideLinks(crash)}"
    }

    fun useHelper(address: String) {
        catalog.helper = address
        if (address.isEmpty()) prefs.edit().remove("helper").apply()
        else prefs.edit().putString("helper", address).apply()
    }

    fun useLookup(address: String) {
        catalog.lookup = address
        if (address == Saavn.SHARED) prefs.edit().remove("lookup").apply()
        else prefs.edit().putString("lookup", address).apply()
    }

    private fun network(): OkHttpClient {
        // Use modern TLS on old Android while retaining certificate and host verification.
        val system = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        system.init(null as KeyStore?)
        val roots = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        val trust = system.trustManagers.filterIsInstance<X509TrustManager>().first()
        trust.acceptedIssuers.forEachIndexed { i, cert -> roots.setCertificateEntry("android$i", cert) }
        resources.openRawResource(R.raw.roots).use { input ->
            CertificateFactory.getInstance("X.509").generateCertificates(input)
                .forEachIndexed { i, cert -> roots.setCertificateEntry("public$i", cert) }
        }
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(roots)
        val manager = factory.trustManagers.filterIsInstance<X509TrustManager>().first()
        val context = SSLContext.getInstance("TLS", Conscrypt.newProvider())
        context.init(null, arrayOf(manager), null)
        return OkHttpClient.Builder()
            .sslSocketFactory(context.socketFactory, manager)
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(12, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    /** The cover of a song, from memory or from its source. Call this in the background. */
    fun cover(t: Track): Bitmap? = bitmaps.get(t.key) ?: if (t.art.isEmpty()) null else runCatching {
        if (t.source == Source.DEVICE) {
            contentResolver.openInputStream(Uri.parse("content://media/external/audio/albumart/${t.art}"))?.use { readImage(it) }
        } else {
            http.newCall(catalog.request(t, true)).execute().use {
                if (it.isSuccessful) it.body()?.byteStream()?.use { input -> readImage(input) } else null
            }
        }
    }.getOrNull()?.also { bitmaps.put(t.key, it) }

    private fun readImage(input: InputStream): Bitmap? {
        val out = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val count = input.read(chunk)
            if (count < 0) break
            if (out.size() + count > 2 shl 20) return null
            out.write(chunk, 0, count)
        }
        val data = out.toByteArray()
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 512) options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        options.inPreferredConfig = Bitmap.Config.RGB_565
        return BitmapFactory.decodeByteArray(data, 0, data.size, options)
    }

    fun library(): List<Track> {
        val fields = arrayOf(Media._ID, Media.TITLE, Media.ARTIST, Media.ALBUM, Media.DURATION, Media.ALBUM_ID)
        val songs = ArrayList<Track>()
        contentResolver.query(Media.EXTERNAL_CONTENT_URI, fields, "is_music != 0", null, "title COLLATE NOCASE")?.use { cursor ->
            while (cursor.moveToNext()) {
                songs += Track(Source.DEVICE, ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, cursor.getLong(0)).toString(),
                    cursor.getString(1) ?: "Untitled", cursor.getString(2) ?: "Unknown artist", cursor.getString(3).orEmpty(),
                    cursor.getInt(4), cursor.getLong(5).toString())
            }
        }
        return songs
    }

    fun saved(name: String): List<Track> {
        val a = JSONArray(prefs.getString(name, "[]"))
        return (0 until a.length()).mapNotNull { runCatching { Track.from(a.getJSONArray(it)) }.getOrNull() }
    }

    fun save(name: String, tracks: List<Track>) {
        val array = JSONArray()
        tracks.forEach { array.put(it.json()) }
        prefs.edit().putString(name, array.toString()).apply()
    }

    fun remember(track: Track) = save("recent", (listOf(track) + saved("recent")).distinctBy { it.key }.take(40))
}
