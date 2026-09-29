package local.sade.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.URI

/** Ported from the macOS Tests/test_model.m and Tests/test_playlist.c assertions. */
class CoreTest {
    @Test fun countries() {
        assertEquals("TR", Core.country("TR", "NO", "BBC", ""))
        assertEquals("TR", Core.country("", "Türkiye | Ulusal", "TRT 1", ""))
        assertEquals("NO", Core.country("", "Norway", "NRK 1", ""))
        assertEquals("GB", Core.country("", "Sports", "[UK] Sky", ""))
        assertEquals("TR", Core.country("", "Haber", "A Haber", "ahaber.tr"))
        assertEquals("ZZ", Core.country("", "Arabic", "News", ""))
        assertEquals("NZ", Core.country("NZ", "", "News", ""))
        assertEquals("CAGRI ISTANBUL IGUSOC", Core.fold("çağrı İSTANBUL ığüşöç"))
        assertTrue(Core.countryName("TR").isNotEmpty())
        assertEquals("\uD83C\uDDF3\uD83C\uDDF4", Core.flag("NO"))
        assertTrue("NO" in Core.countryCodes)
        val cases = listOf(
            Triple("TR | ULUSAL", "TR", true), Triple("NORWAY HD", "NO", true), Triple("UK: SPORTS", "GB", true),
            Triple("USA LOCAL", "US", true), Triple("DEUTSCHLAND", "DE", true), Triple("TURKIYE", "TR", true),
            Triple("FRANCE", "FR", false), Triple("PREMIUM SPORTS", "", true), Triple("NORDIC", "", true),
            Triple("ARABIC", "", true), Triple("KURDISH", "", true), Triple("TR / DE", "", true),
            Triple("SOUTH KOREA", "KR", true), Triple("UNITED ARAB EMIRATES", "AE", true), Triple("INTERNATIONAL", "", true),
            Triple("BEIN SPORTS", "", true), Triple("CANAL+", "", true), Triple("TV NORGE", "NO", false),
            Triple("NRK 1", "", true), Triple("[FI] FINLAND", "FI", true), Triple("AUSTRALIA", "AU", true),
            Triple("AUSTRIA", "AT", true), Triple("IRAN FARSI", "IR", true), Triple("AZERBAYCAN", "AZ", true),
            Triple("BELGIUM", "BE", true),
        )
        for ((text, code, codes) in cases) assertEquals(text, code, Core.countryIn(text, codes))
    }

    @Test fun servers() {
        assertEquals("http://example.test:8080/panel", Core.server("example.test:8080/panel/"))
        assertEquals("https://example.test/panel", Core.server(" https://example.test/panel/player_api.php?username=old "))
        assertNull(Core.server("file:///tmp/list"))
        assertNull(Core.server("https://user:secret@example.test"))
    }

    private val source = Source("xtream", "Test", server = "https://example.test:8080/panel", username = "u+ &/=ç", password = "p+ &?/#%")

    @Test fun xtreamUrls() {
        val api = Core.apiUrl(source, "get_live_streams")!!
        val uri = URI(api)
        assertEquals("/panel/player_api.php", uri.path)
        assertFalse(api.contains("+"))
        val query = uri.rawQuery.split('&').associate { it.substringBefore('=') to Core.decode(it.substringAfter('=')) }
        assertEquals(source.username, query["username"])
        assertEquals(source.password, query["password"])
        assertEquals("get_live_streams", query["action"])
        val segments = URI(Core.streamUrl(source, "123", "ts")!!).rawPath.split('/')
        assertEquals(6, segments.size)
        assertEquals(source.username, Core.decode(segments[3]))
        assertEquals(source.password, Core.decode(segments[4]))
        assertEquals("123.ts", segments.last())
    }

    @Test fun xtreamIdsIgnorePassword() {
        val base = Core.server(source.server)!!
        val a = Core.xtreamChannel(source, base, "1", "TRT 1", "TR Ulusal", "", "", null)
        val b = Core.xtreamChannel(source.copy(password = "changed"), base, "1", "TRT 1", "TR Ulusal", "", "", null)
        assertEquals(a.id, b.id)
        assertEquals("TR", a.country)
        assertEquals(Core.sha256("https://example.test:8080/panel|u+ &/=ç|1"), a.id)
    }

    @Test fun playlists() {
        val base = URI("https://example.test/lists/index.m3u")
        val list = Core.parsePlaylist("#EXTM3U\n#EXTINF:-1 group-title=\"TR\",TRT 1\n../live/a.m3u8|User-Agent=One%20Two&Referer=https%3A%2F%2Fexample.test\n#EXTINF:-1,B\nhttps://example.test/b\n#EXTINF:-1,B2\nhttps://example.test/b", base)
        assertEquals(2, list.size)
        assertEquals("https://example.test/live/a.m3u8", list[0].url)
        assertEquals("One Two", list[0].agent)
        assertEquals("https://example.test", list[0].referrer)
        assertEquals("", list[1].agent)
        assertEquals("TR", list[0].country)
        try { Core.parsePlaylist("<html>error</html>", base); fail() } catch (_: SipException) {}
        val hls = Core.parsePlaylist("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\nseg.ts", base)
        assertEquals(1, hls.size)
        assertEquals(base.toString(), hls[0].url)
        try { Core.parsePlaylist("#EXTINF:-1,A\nfile:///etc/passwd", base); fail() } catch (_: SipException) {}
    }

    private fun parse(s: String): Pair<Int, Core.Entry> {
        val last = Core.Entry()
        val n = Core.parseM3U(s) { e ->
            last.name = e.name; last.url = e.url; last.group = e.group; last.country = e.country
            last.agent = e.agent; last.referrer = e.referrer; true
        }
        return n to last
    }

    @Test fun m3uParser() {
        parse("\uFEFF#EXTM3U\r\n#EXTINF:-1 tvg-country=\"TR\" group-title=\"Türkiye | Ulusal\",TRT 1\r\nhttps://example.test/1.m3u8\r\n").let { (n, e) ->
            assertEquals(1, n); assertEquals("TR", e.country); assertEquals("Türkiye | Ulusal", e.group); assertEquals("TRT 1", e.name)
        }
        parse("#EXTM3U\n#EXTINF:-1 tvg-name='Norway News' group-title='NO, News',NRK, Oslo\nhttps://example.test/a?x=1&y=2").let { (n, e) ->
            assertEquals(1, n); assertEquals("NRK, Oslo", e.name); assertEquals("NO, News", e.group); assertTrue(e.url.contains("?x=1&y=2"))
        }
        parse("#EXTINF:-1 tvg-name=Fallback country=NO\nhttps://example.test/a").let { (n, e) ->
            assertEquals(1, n); assertEquals("Fallback", e.name); assertEquals("NO", e.country)
        }
        parse("#EXTINF:-1 group-title = \"TR\",A\n#EXTVLCOPT:http-user-agent=Test Player\n#EXTVLCOPT:http-referrer=https://example.test/\nhttps://example.test/a").let { (n, e) ->
            assertEquals(1, n); assertEquals("TR", e.group); assertEquals("Test Player", e.agent); assertEquals("https://example.test/", e.referrer)
        }
        parse("#EXTINF:-1 group-title=TR,A\n#EXTGRP:NO\nhttps://example.test/a\n#EXTINF:-1,B\nhttps://example.test/b").let { (n, e) ->
            assertEquals(2, n); assertEquals("B", e.name); assertEquals("", e.group)
        }
        assertEquals(4, parse("#EXTM3U\nhttps://example.test/a\nhttp://example.test/b\nrtsp://example.test/c\nudp://@239.1.1.1:1234").first)
        assertEquals(0, parse("garbage\n<script>hello</script>\njavascript:alert(1)\nfile:///etc/passwd").first)
        assertEquals(1, parse("#EXTINF:-1,Relative\n../channels/one.m3u8").first)
        assertEquals(-2, parse("#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10,\nsegment.ts").first)
        assertEquals(1, parse("#EXTINF:-1 tvg-name=\"A, B\" group-title=\"TR News\",\nhttps://example.test/a").first)
        parse("#EXTINF:-1,Not played\n#EXTINF:-1,Replaced\nhttps://example.test/a").let { (n, e) -> assertEquals(1, n); assertEquals("Replaced", e.name) }
        assertEquals(0, parse("#EXTINF:-1,Missing URL").first)
        assertEquals(-1, parse("a\u0000b").first)
        assertEquals(-1, parse("A".repeat(1024 * 1024 + 1)).first)
    }

    @Test fun bigPlaylist() {
        val sb = StringBuilder()
        for (i in 0 until 50_000) sb.append("#EXTINF:-1 tvg-country=\"TR\" group-title=\"TR News\",Channel $i\nhttps://example.test/live/$i.ts\n")
        val t = System.nanoTime()
        assertEquals(50_000, Core.parsePlaylist(sb.toString(), null).size)
        println("50k playlist: ${(System.nanoTime() - t) / 1_000_000} ms")
    }

    @Test fun navigation() {
        assertEquals(-1, Core.adjacentIndex(0, 0, 0, 1))
        assertEquals(0, Core.adjacentIndex(1, 0, 0, -1))
        assertEquals(2, Core.adjacentIndex(3, 1, 0, 1))
        assertEquals(0, Core.adjacentIndex(3, 1, 2, -1))
        assertEquals(2, Core.adjacentIndex(3, 0, 0, -1))
        assertEquals(0, Core.adjacentIndex(3, 2, 2, 1))
        assertEquals(2, Core.adjacentIndex(3, -1, 1, 1))
        assertEquals(0, Core.adjacentIndex(3, -1, -1, 1))
        assertEquals(2, Core.adjacentIndex(3, -1, 999, -1))
    }
}
