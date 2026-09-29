package local.sade.iptv

import java.net.URI
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/** One live channel. For Xtream sources [url] holds the stream id; see [Core.playUrl]. */
class Channel(
    val id: String,
    val name: String,
    val url: String,
    val group: String,
    val country: String,
    val agent: String,
    val referrer: String,
) {
    val fold: String = Core.fold(name)
}

data class Source(
    val type: String,
    val name: String,
    val server: String = "",
    val username: String = "",
    val password: String = "",
    val url: String = "",
)

class SipException(message: String) : Exception(message)

/** Pure logic shared with the macOS version (Model.m + Playlist.c); channel ids stay identical. */
object Core {
    const val MAX_BYTES = 64 * 1024 * 1024
    private const val MAX_LINE = 1024 * 1024
    private const val MAX_ENTRIES = 250_000
    private val marks = Regex("\\p{Mn}+")
    private val tr = Locale("tr", "TR")

    fun fold(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        val s = text.replace('ı', 'i').replace('İ', 'I')
        val base = if (s.all { it.code < 128 }) s else marks.replace(Normalizer.normalize(s, Normalizer.Form.NFKD), "")
        return base.uppercase(Locale.ROOT)
    }

    // ---- Countries -------------------------------------------------------------------------

    private class Country(val code: String, val aliases: List<String>)

    private val countries: List<Country> = listOf(
        "TR" to "TURKEY|TURKIYE|TURKCE|TURKISH|TURK|TUR",
        "NO" to "NORWAY|NORGE|NORSK|NORWEGIAN|NOR",
        "GB" to "UNITED KINGDOM|GREAT BRITAIN|BRITISH|ENGLAND|INGILTERE|UK|GBR",
        "US" to "UNITED STATES|AMERICA|AMERIKA|USA|ABD",
        "DE" to "GERMANY|DEUTSCHLAND|DEUTSCH|GERMAN|ALMANYA|DEU|GER",
        "FR" to "FRANCE|FRENCH|FRANSA|FRA", "NL" to "NETHERLANDS|HOLLAND|HOLLANDA|DUTCH|NLD",
        "SE" to "SWEDEN|SVERIGE|SWEDISH|ISVEC|SWE", "DK" to "DENMARK|DANMARK|DANISH|DANIMARKA|DNK",
        "FI" to "FINLAND|SUOMI|FINNISH|FINLANDIYA|FIN", "IS" to "ICELAND|IZLANDA|ISL",
        "IT" to "ITALY|ITALIA|ITALIAN|ITALYA|ITA", "ES" to "SPAIN|ESPANA|SPANISH|ISPANYA|ESP",
        "PT" to "PORTUGAL|PORTUGUESE|POR|PRT", "BE" to "BELGIUM|BELGIE|BELGIQUE|BELCIKA|BEL",
        "CH" to "SWITZERLAND|SCHWEIZ|SUISSE|ISVICRE|CHE", "AT" to "AUSTRIA|OSTERREICH|AVUSTURYA|AUT",
        "GR" to "GREECE|GREEK|HELLAS|YUNANISTAN|GRC|GRE", "CY" to "CYPRUS|KIBRIS|CYP",
        "PL" to "POLAND|POLSKA|POLISH|POLONYA|POL", "CZ" to "CZECHIA|CZECH|CEKYA|CZE",
        "SK" to "SLOVAKIA|SLOVAK|SLOVAKYA|SVK", "HU" to "HUNGARY|HUNGARIAN|MACARISTAN|HUN",
        "RO" to "ROMANIA|ROMANYA|ROMANIAN|ROU", "BG" to "BULGARIA|BULGARISTAN|BULGARIAN|BGR",
        "HR" to "CROATIA|HRVATSKA|HIRVATISTAN|CROATIAN|HRV", "RS" to "SERBIA|SRBIJA|SIRBISTAN|SRB",
        "BA" to "BOSNIA|BOSNA|BOSNA HERSEK|BIH", "AL" to "ALBANIA|ALBANIAN|ARNAVUTLUK|ALB",
        "MK" to "NORTH MACEDONIA|MACEDONIA|MAKEDONYA|MKD", "ME" to "MONTENEGRO|KARADAG|MNE",
        "SI" to "SLOVENIA|SLOVENIJA|SLOVENYA|SVN", "XK" to "KOSOVO|KOSOVA",
        "RU" to "RUSSIA|RUSSIAN|RUSYA|RUS", "UA" to "UKRAINE|UKRAINIAN|UKRAYNA|UKR",
        "BY" to "BELARUS|BELARUSIAN|BLR", "EE" to "ESTONIA|EESTI|ESTONYA|EST",
        "LV" to "LATVIA|LETONYA|LVA", "LT" to "LITHUANIA|LITVANYA|LTU",
        "IE" to "IRELAND|IRISH|IRLANDA|IRL", "LU" to "LUXEMBOURG|LUKSEMBURG|LUX",
        "AZ" to "AZERBAIJAN|AZERBAYCAN|AZERI|AZE", "GE" to "GEORGIA|GURCISTAN|GEO",
        "AM" to "ARMENIA|ERMENISTAN|ARM", "KZ" to "KAZAKHSTAN|KAZAKISTAN|KAZ",
        "IR" to "IRAN|PERSIAN|FARSI|IRN", "IQ" to "IRAQ|IRAK|IRQ",
        "SY" to "SYRIA|SURIYE|SYR", "LB" to "LEBANON|LUBNAN|LBN",
        "SA" to "SAUDI ARABIA|SAUDI|SUUDI ARABISTAN|KSA|SAU", "AE" to "UNITED ARAB EMIRATES|UAE|BAE|ARE",
        "QA" to "QATAR|KATAR|QAT", "KW" to "KUWAIT|KUVEYT|KWT", "JO" to "JORDAN|URDUN|JOR",
        "IL" to "ISRAEL|ISRAIL|ISR", "PS" to "PALESTINE|FILISTIN|PSE",
        "EG" to "EGYPT|MISIR|EGY", "MA" to "MOROCCO|MAROC|FAS|MAR",
        "DZ" to "ALGERIA|ALGERIE|CEZAYIR|DZA", "TN" to "TUNISIA|TUNISIE|TUNUS|TUN",
        "LY" to "LIBYA|LBY", "ZA" to "SOUTH AFRICA|GUNEY AFRIKA|ZAF",
        "NG" to "NIGERIA|NIJERYA|NGA", "KE" to "KENYA|KEN",
        "IN" to "INDIA|INDIAN|HINDISTAN|IND", "PK" to "PAKISTAN|PAKISTANI|PAK",
        "BD" to "BANGLADESH|BANGLADES|BGD", "AF" to "AFGHANISTAN|AFGANISTAN|AFG",
        "CN" to "CHINA|CHINESE|CIN|CHN", "JP" to "JAPAN|JAPANESE|JAPONYA|JPN",
        "KR" to "SOUTH KOREA|GUNEY KORE|KOR", "TW" to "TAIWAN|TAYVAN|TWN",
        "TH" to "THAILAND|THAI|TAYLAND|THA", "VN" to "VIETNAM|VNM",
        "ID" to "INDONESIA|ENDONEZYA|IDN", "MY" to "MALAYSIA|MALEZYA|MYS",
        "PH" to "PHILIPPINES|FILIPINLER|PHL", "SG" to "SINGAPORE|SINGAPUR|SGP",
        "CA" to "CANADA|KANADA|CAN", "AU" to "AUSTRALIA|AVUSTRALYA|AUS",
        "NZ" to "NEW ZEALAND|YENI ZELANDA|NZL", "BR" to "BRAZIL|BRASIL|BREZILYA|BRA",
        "MX" to "MEXICO|MEKSIKA|MEX", "AR" to "ARGENTINA|ARJANTIN|ARG",
        "CL" to "CHILE|SILI|CHL", "CO" to "COLOMBIA|KOLOMBIYA|COL",
        "PE" to "PERU|PER", "VE" to "VENEZUELA|VEN", "UY" to "URUGUAY|URY",
    ).map { (code, aliases) -> Country(code, aliases.split('|')) }

    private fun alnum(c: Char) = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9'

    private fun tokenMatch(text: String, word: String): Boolean {
        if (word.isEmpty()) return false
        var i = text.indexOf(word)
        while (i >= 0) {
            val end = i + word.length
            if ((i == 0 || !alnum(text[i - 1])) && (end == text.length || !alnum(text[end]))) return true
            i = text.indexOf(word, i + 1)
        }
        return false
    }

    /** Port of sip_country: [text] must already be folded. Ambiguous (multi-country) text yields "". */
    fun countryIn(text: String, codesAllowed: Boolean): String {
        // Single-word aliases match exactly the alnum-delimited tokens; multi-word ones keep the substring scan.
        val tokens = HashSet<String>()
        var start = -1
        for (i in 0..text.length) {
            val word = i < text.length && alnum(text[i])
            if (word && start < 0) start = i
            if (!word && start >= 0) { tokens.add(text.substring(start, i)); start = -1 }
        }
        if (tokens.isEmpty()) return ""
        var found = ""
        for (c in countries) {
            var match = c.aliases.any {
                (codesAllowed || it.length > 3) && (if (' ' in it) tokenMatch(text, it) else it in tokens)
            }
            if (codesAllowed && c.code in tokens) match = true
            if (match) {
                if (found.isNotEmpty() && found != c.code) return ""
                found = c.code
            }
        }
        return found
    }

    val countryCodes: Set<String> by lazy { (Locale.getISOCountries().toSet() + "XK") }

    private val foldedNames: Map<String, String> by lazy { countryCodes.associateBy { fold(countryName(it)) } }

    fun countryName(code: String): String = when {
        code.isEmpty() || code == "ZZ" -> "Diğer"
        code == "XK" -> "Kosova"
        else -> Locale("", code).getDisplayCountry(tr).ifEmpty { code }
    }

    fun flag(code: String): String {
        if (code.length != 2 || code == "ZZ" || !code.all { it in 'A'..'Z' }) return "◎"
        return String(Character.toChars(0x1F1E6 + (code[0] - 'A'))) + String(Character.toChars(0x1F1E6 + (code[1] - 'A')))
    }

    private fun fromText(text: String?, codes: Boolean): String =
        if (text.isNullOrEmpty()) "" else countryIn(fold(text), codes)

    private val separators = charArrayOf(' ', '[', ']', '|', ':', '/', '_', '-', '(', ')')

    /** Port of SIPCountry. [groupCache] memoizes the per-group lookup during a bulk load. */
    fun country(explicit: String?, group: String?, name: String?, tvgId: String?,
                groupCache: MutableMap<String, String>? = null): String {
        val e = fold(explicit).trim()
        if (e.length == 2 && e in countryCodes) return e
        var code = fromText(e, true)
        if (code.isNotEmpty()) return code
        code = if (group == null) "" else groupCache?.getOrPut(group) { fromText(group, true) } ?: fromText(group, true)
        if (code.isNotEmpty()) return code
        if (e.isNotEmpty()) foldedNames[e]?.let { return it }
        val idParts = (tvgId ?: "").split('.')
        val suffix = fold(idParts.last())
        if (idParts.size > 1 && suffix.length == 2 && suffix in countryCodes) return suffix
        val n = fold(name).trim()
        val first = n.split(*separators).firstOrNull { it.isNotEmpty() } ?: ""
        if (first.length <= 3) {
            code = fromText(first, true)
            if (code.isNotEmpty()) return code
        }
        code = fromText(n, false)
        return code.ifEmpty { "ZZ" }
    }

    // ---- Xtream ----------------------------------------------------------------------------

    fun server(input: String): String? {
        var s = input.trim()
        if (!s.contains("://")) s = "http://$s"
        val u = try { URI(s) } catch (_: Exception) { return null }
        val scheme = u.scheme ?: return null
        if (scheme.lowercase() != "http" && scheme.lowercase() != "https") return null
        if (u.host.isNullOrEmpty() || u.rawUserInfo != null) return null
        var path = u.rawPath ?: ""
        if (path.substringAfterLast('/').lowercase() in setOf("player_api.php", "get.php", "xmltv.php")) {
            path = path.substringBeforeLast('/')
        }
        path = path.trimEnd('/')
        return "$scheme://${u.rawAuthority}$path"
    }

    private const val HEX = "0123456789ABCDEF"

    /** Percent-encodes everything except RFC 3986 unreserved characters ('+' included, for PHP panels). */
    fun encode(s: String): String {
        val out = StringBuilder()
        for (b in s.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            if (c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code || c.toChar() in "-._~") {
                out.append(c.toChar())
            } else out.append('%').append(HEX[c shr 4]).append(HEX[c and 15])
        }
        return out.toString()
    }

    /** Decodes %XX sequences only ('+' stays '+'), like -stringByRemovingPercentEncoding. */
    fun decode(s: String): String {
        if (!s.contains('%')) return s
        val out = StringBuilder()
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val v = if (s[i] == '%' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (v != null) { bytes.write(v); i += 3; continue }
            if (bytes.size() > 0) { out.append(bytes.toString("UTF-8")); bytes.reset() }
            out.append(s[i]); i++
        }
        if (bytes.size() > 0) out.append(bytes.toString("UTF-8"))
        return out.toString()
    }

    fun apiUrl(source: Source, action: String?): String? {
        val base = server(source.server) ?: return null
        val q = StringBuilder("$base/player_api.php?username=${encode(source.username)}&password=${encode(source.password)}")
        if (!action.isNullOrEmpty()) q.append("&action=").append(encode(action))
        return q.toString()
    }

    fun streamUrl(source: Source, streamId: String, format: String): String? {
        val base = server(source.server) ?: return null
        if (streamId.isEmpty()) return null
        return "$base/live/${encode(source.username)}/${encode(source.password)}/${encode(streamId)}.$format"
    }

    fun playUrl(source: Source, format: String, channel: Channel): String? =
        if (source.type == "xtream") streamUrl(source, channel.url, format) else channel.url

    private val sha = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }
    private const val LOWER_HEX = "0123456789abcdef"

    fun sha256(s: String): String {
        val digest = sha.get()!!.digest(s.toByteArray(Charsets.UTF_8))
        val out = CharArray(digest.size * 2)
        digest.forEachIndexed { i, b ->
            out[i * 2] = LOWER_HEX[(b.toInt() shr 4) and 15]
            out[i * 2 + 1] = LOWER_HEX[b.toInt() and 15]
        }
        return String(out)
    }

    fun xtreamChannel(source: Source, serverBase: String, streamId: String, name: String, group: String,
                      country: String, epgId: String, groupCache: MutableMap<String, String>?): Channel =
        Channel(
            id = sha256("$serverBase|${source.username}|$streamId"),
            name = name.ifEmpty { "Kanal" }, url = streamId, group = group,
            country = country(country, group, name, epgId, groupCache), agent = "", referrer = "",
        )

    // ---- M3U -------------------------------------------------------------------------------

    class Entry {
        var name = ""; var url = ""; var group = ""; var country = ""
        var tvgId = ""; var agent = ""; var referrer = ""
        fun clear() { name = ""; url = ""; group = ""; country = ""; tvgId = ""; agent = ""; referrer = "" }
    }

    private fun space(c: Char) = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000B' || c == '\u000C'
    private fun trimC(s: String) = s.trim { space(it) }

    private fun metadataComma(s: String): Int {
        var quote = 0.toChar()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (quote != 0.toChar()) {
                if (c == '\\' && i + 1 < s.length) i++ else if (c == quote) quote = 0.toChar()
            } else if (c == '"' || c == '\'') quote = c
            else if (c == ',') return i
            i++
        }
        return -1
    }

    private fun attributes(s: String, e: Entry) {
        var p = 0
        val n = s.length
        while (p < n) {
            while (p < n && space(s[p])) p++
            val keyStart = p
            while (p < n && s[p] != '=' && !space(s[p])) p++
            val key = s.substring(keyStart, p).lowercase(Locale.ROOT)
            while (p < n && space(s[p])) p++
            if (p >= n || s[p] != '=') continue
            p++
            while (p < n && space(s[p])) p++
            val quote = if (p < n && (s[p] == '"' || s[p] == '\'')) s[p++] else 0.toChar()
            val valueStart = p
            while (p < n && (if (quote != 0.toChar()) s[p] != quote else !space(s[p]))) {
                if (quote != 0.toChar() && s[p] == '\\' && p + 1 < n) p++
                p++
            }
            val value = s.substring(valueStart, minOf(p, n))
            when (key) {
                "tvg-name" -> e.name = value
                "group-title" -> e.group = value
                "tvg-country", "country" -> e.country = value
                "tvg-id" -> e.tvgId = value
                "user-agent", "http-user-agent" -> e.agent = value
                "http-referrer" -> e.referrer = value
            }
            if (p < n && quote != 0.toChar()) p++
        }
    }

    private val schemes = listOf("http://", "https://", "rtsp://", "rtmp://", "rtmps://", "udp://", "rtp://")
    private fun allowedUrl(s: String) = schemes.any { s.regionMatches(0, it, 0, it.length, ignoreCase = true) }
    private fun prefix(s: String, p: String) = s.regionMatches(0, p, 0, p.length, ignoreCase = true)

    /** Port of sip_parse_m3u: entry count, -1 invalid/too large, -2 HLS media playlist. */
    fun parseM3U(input: String, cb: (Entry) -> Boolean): Int {
        if (input.indexOf('\u0000') >= 0) return -1
        val text = input.removePrefix("\uFEFF")
        var i = 0
        while (i < text.length) {
            if (text.startsWith("#EXT-X-", i) && (i == 0 || text[i - 1] == '\n' || text[i - 1] == '\r')) return -2
            i = text.indexOfAny(charArrayOf('\n', '\r'), i).let { if (it < 0) text.length else it + 1 }
        }
        val e = Entry()
        var count = 0
        var pending = false
        var offset = 0
        while (offset < text.length) {
            var end = offset
            while (end < text.length && text[end] != '\n' && text[end] != '\r') end++
            if (end - offset > MAX_LINE) return -1
            val line = trimC(text.substring(offset, end))
            offset = end
            while (offset < text.length && (text[offset] == '\n' || text[offset] == '\r')) offset++
            when {
                prefix(line, "#EXTINF:") -> {
                    e.clear(); pending = true
                    val rest = line.substring(8)
                    val comma = metadataComma(rest)
                    attributes(if (comma >= 0) rest.substring(0, comma) else rest, e)
                    if (comma >= 0) trimC(rest.substring(comma + 1)).let { if (it.isNotEmpty()) e.name = it }
                }
                prefix(line, "#EXTGRP:") -> e.group = trimC(line.substring(8))
                prefix(line, "#EXTVLCOPT:http-user-agent=") -> e.agent = line.substring(27)
                prefix(line, "#EXTVLCOPT:http-referrer=") -> e.referrer = line.substring(25)
                line.isNotEmpty() && line[0] != '#' -> {
                    if (allowedUrl(line) || (pending && !line.contains(':') && !line.contains('<'))) {
                        e.url = line
                        if (e.name.isEmpty()) e.name = "Kanal"
                        if (cb(e)) count++
                        if (count > MAX_ENTRIES) return -1
                    }
                    e.clear(); pending = false
                }
            }
        }
        return count
    }

    private val streamSchemes = setOf("http", "https", "rtsp", "rtmp", "rtmps", "udp", "rtp")
    private fun safeHeader(s: String) = s.replace(Regex("[\\r\\n\\u2028\\u2029\\u0085]"), " ")

    /** Port of SIPParsePlaylist (network sources only). */
    fun parsePlaylist(text: String, base: URI?): List<Channel> {
        val out = ArrayList<Channel>()
        val seen = HashSet<String>()
        val groupCache = HashMap<String, String>()
        val n = parseM3U(text) { e ->
            val parts = e.url.split('|')
            val url = try {
                val u = URI(parts[0])
                (if (base != null) base.resolve(u) else u).takeIf { it.isAbsolute }
            } catch (_: Exception) { null } ?: return@parseM3U false
            if (url.scheme?.lowercase() !in streamSchemes) return@parseM3U false
            var agent = if (e.agent.isNotEmpty()) safeHeader(e.agent) else ""
            var referrer = if (e.referrer.isNotEmpty()) safeHeader(e.referrer) else ""
            if (parts.size > 1) for (pair in parts[1].split('&')) {
                val eq = pair.indexOf('=')
                if (eq < 0) continue
                val key = pair.substring(0, eq).lowercase(Locale.ROOT)
                val value = decode(pair.substring(eq + 1))
                if (key == "user-agent") agent = safeHeader(value)
                if (key == "referer" || key == "referrer") referrer = safeHeader(value)
            }
            val abs = url.toString()
            val id = sha256("$abs\n$agent\n$referrer")
            if (!seen.add(id)) return@parseM3U false
            out.add(Channel(id, e.name.ifEmpty { "Kanal" }, abs, e.group,
                country(e.country, e.group, e.name, e.tvgId, groupCache), agent, referrer))
            true
        }
        if (n == -2 && base != null) {
            val abs = base.toString()
            return listOf(Channel(sha256("$abs\n\n"), "Canlı yayın", abs, "", "ZZ", "", ""))
        }
        if (n < 0) throw SipException("Liste biçimi geçersiz veya liste çok büyük.")
        if (n == 0) throw SipException("Bu listede oynatılabilir kanal bulunamadı. M3U içeriğini kontrol edin.")
        return out
    }

    // ---- Navigation ------------------------------------------------------------------------

    /** Navigation follows the filtered list, anchored to playback ([currentIndex], -1 if filtered out). */
    fun adjacentIndex(count: Int, currentIndex: Int, selectedRow: Int, direction: Int): Int {
        if (count == 0) return -1
        var anchor = if (currentIndex in 0 until count) currentIndex else -1
        if (anchor < 0 && selectedRow in 0 until count) anchor = selectedRow
        if (anchor < 0) return if (direction < 0) count - 1 else 0
        return if (direction < 0) (if (anchor == 0) count - 1 else anchor - 1) else (if (anchor == count - 1) 0 else anchor + 1)
    }
}
