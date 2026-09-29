package local.sade.iptv

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Port of SIPLoader: Xtream (streamed JSON, 57k+ channels on 1 GB devices) and M3U URLs. */
class Loader {
    @Volatile var cancelled = false
    @Volatile private var connection: HttpURLConnection? = null

    fun cancel() { cancelled = true; connection?.disconnect() }

    private fun checkCancel() { if (cancelled) throw SipException("İşlem iptal edildi.") }

    /** Opens [url], following up to 5 redirects (also http→https). Returns the stream and the final URL. */
    private fun open(url: String): Pair<InputStream, String> {
        var current = url
        repeat(6) {
            checkCancel()
            val c = try { URL(current).openConnection() as HttpURLConnection } catch (_: Exception) {
                throw SipException("Bağlantı geçersiz.")
            }
            connection = c
            c.connectTimeout = 25_000
            c.readTimeout = 25_000
            c.instanceFollowRedirects = false
            c.useCaches = false
            c.setRequestProperty("User-Agent", "VLC/3.0.23 LibVLC/3.0.23")
            val status = try { c.responseCode } catch (e: Exception) {
                checkCancel(); throw SipException("Bağlantı kurulamadı. İnterneti ve sunucu adresini kontrol edin.")
            }
            if (status in 300..399) {
                val location = c.getHeaderField("Location") ?: throw SipException("Sunucu HTTP $status hatası verdi.")
                c.disconnect()
                current = URI(current).resolve(location).toString()
                if (!current.startsWith("http://", true) && !current.startsWith("https://", true)) {
                    throw SipException("Bağlantı geçersiz.")
                }
                return@repeat
            }
            if (status !in 200..299) {
                c.disconnect()
                throw SipException(if (status == 401 || status == 403)
                    "Sunucu erişimi reddetti. Adres, kullanıcı adı ve şifreyi kontrol edin." else "Sunucu HTTP $status hatası verdi.")
            }
            if (c.contentLengthLong > Core.MAX_BYTES) { c.disconnect(); throw SipException(TOO_BIG) }
            return LimitedStream(c.inputStream) to current
        }
        throw SipException("Sunucu çok fazla yönlendirme yaptı.")
    }

    private inner class LimitedStream(private val inner: InputStream) : InputStream() {
        private var total = 0L
        private fun count(n: Int): Int {
            if (n > 0) { total += n; if (total > Core.MAX_BYTES) throw SipException(TOO_BIG) }
            checkCancel()
            return n
        }
        override fun read(): Int = inner.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = count(inner.read(b, off, len))
        override fun close() = inner.close()
    }

    private fun <T> network(block: () -> T): T = try { block() } catch (e: SipException) { throw e } catch (e: Exception) {
        checkCancel(); throw SipException("Bağlantı koptu. Yeniden deneyin.")
    }

    private fun text(url: String): String = network { open(url).first.use { it.readBytes() }.toString(Charsets.UTF_8) }

    private fun badXtream(): Nothing = throw SipException("Sunucu beklenen Xtream yanıtını vermedi. Sunucu adresini kontrol edin.")

    fun load(source: Source): State {
        val (channels, format) = if (source.type == "xtream") xtream(source) else m3u(source) to "ts"
        if (channels.isEmpty()) throw SipException("Bu kaynakta canlı kanal bulunamadı.")
        return State(source, format, System.currentTimeMillis(), channels)
    }

    private fun xtream(source: Source): Pair<List<Channel>, String> {
        val base = Core.server(source.server) ?: throw SipException("Sunucu adresi geçersiz.")
        val auth = try { JSONObject(text(Core.apiUrl(source, null)!!)) } catch (e: SipException) { throw e } catch (_: Exception) { badXtream() }
        val user = auth.optJSONObject("user_info")
        if (user == null || user.opt("auth")?.toString() != "1") {
            throw SipException("Xtream girişi başarısız. Kullanıcı adı ve şifreyi kontrol edin.")
        }
        val status = user.optString("status").lowercase()
        if (status.isNotEmpty() && status != "active") throw SipException("Xtream hesabı aktif değil. Sağlayıcınızdan hesap durumunu kontrol edin.")
        val formats = user.optJSONArray("allowed_output_formats")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val format = if ("ts" in formats) "ts" else if ("m3u8" in formats) "m3u8" else "ts"
        // Category failure must not prevent watching otherwise valid channels.
        val groups = HashMap<String, String>()
        try {
            val cats = JSONArray(text(Core.apiUrl(source, "get_live_categories")!!))
            for (i in 0 until cats.length()) cats.optJSONObject(i)?.let {
                groups[it.opt("category_id")?.toString() ?: ""] = it.optString("category_name")
            }
        } catch (e: SipException) { if (cancelled) throw e } catch (_: Exception) {}
        val out = ArrayList<Channel>(60_000)
        val seen = HashSet<String>()
        val groupCache = HashMap<String, String>()
        network {
            val stream = open(Core.apiUrl(source, "get_live_streams")!!).first
            JsonReader(InputStreamReader(stream.buffered(65536), Charsets.UTF_8)).use { r ->
                if (r.peek() != JsonToken.BEGIN_ARRAY) badXtream()
                r.beginArray()
                while (r.hasNext()) {
                    if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
                    var sid = ""; var name = ""; var cat = ""; var kind = ""; var country = ""; var epg = ""
                    r.beginObject()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "stream_id" -> sid = scalar(r)
                            "name" -> name = scalar(r)
                            "category_id" -> cat = scalar(r)
                            "stream_type" -> kind = scalar(r)
                            "country" -> country = scalar(r)
                            "epg_channel_id" -> epg = scalar(r)
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    if (sid.isEmpty() || (kind.isNotEmpty() && kind != "live") || !seen.add(sid)) continue
                    val group = groups[cat] ?: ""
                    out.add(Core.xtreamChannel(source, base, sid, name, group, country, epg, groupCache))
                }
            }
        }
        return out to format
    }

    private fun scalar(r: JsonReader): String = when (r.peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> r.nextString()
        JsonToken.BOOLEAN -> r.nextBoolean().toString()
        else -> { r.skipValue(); "" }
    }

    private fun m3u(source: Source): List<Channel> {
        val url = source.url
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            throw SipException("M3U bağlantısı http:// veya https:// ile başlamalı.")
        }
        val (bytes, final) = network {
            val (stream, final) = open(url)
            val buffer = ByteArrayOutputStream()
            stream.use { it.copyTo(buffer, 65536) }
            buffer.toByteArray() to final
        }
        val text = decodeText(bytes)
        return Core.parsePlaylist(text, try { URI(final) } catch (_: Exception) { null })
    }

    private fun decodeText(bytes: ByteArray): String {
        for (name in listOf("UTF-8", "windows-1254")) {
            try {
                return Charset.forName(name).newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {}
        }
        return String(bytes, Charsets.ISO_8859_1)
    }

    companion object { private const val TOO_BIG = "Liste 64 MB sınırını aşıyor." }
}
