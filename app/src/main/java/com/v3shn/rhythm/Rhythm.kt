package com.v3shn.rhythm

import android.app.Application
import android.content.ContentUris
import android.provider.MediaStore.Audio.Media
import android.util.LruCache
import android.graphics.Bitmap
import okhttp3.OkHttpClient
import org.conscrypt.Conscrypt
import org.json.JSONArray
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.*

class Rhythm : Application() {
    val tasks = Executors.newFixedThreadPool(2)
    val images = Executors.newFixedThreadPool(3)
    val bitmaps = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 10).toInt().coerceAtMost(8 shl 20)) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    val prefs by lazy { getSharedPreferences("Rhythm", MODE_PRIVATE) }
    val http by lazy { network() }
    val catalog by lazy { Catalog(http) }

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
