package local.sade.iptv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Base64
import android.util.Log
import org.json.JSONObject

/**
 * Receives a source from the Mac (tools/mac-aktar.py via `adb shell am start`). Guarded in the manifest by
 * android.permission.DUMP, which only the adb shell / system hold — other apps cannot inject a source.
 */
class ImportActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            val blob = intent.getStringExtra("payload") ?: throw SipException("payload yok")
            if (blob.length > 2_000_000) throw SipException("payload çok büyük")
            val json = JSONObject(String(Base64.decode(blob, Base64.DEFAULT), Charsets.UTF_8))
            val raw = Store.sourceFromJson(json.getJSONObject("source"))
            val source = when (raw.type) {
                "xtream" -> {
                    val server = Core.server(raw.server) ?: throw SipException("sunucu geçersiz")
                    if (raw.username.isEmpty() || raw.password.isEmpty()) throw SipException("giriş bilgisi eksik")
                    raw.copy(server = server)
                }
                "url" -> {
                    if (!raw.url.startsWith("http://", true) && !raw.url.startsWith("https://", true)) throw SipException("bağlantı geçersiz")
                    raw
                }
                else -> throw SipException("desteklenmeyen kaynak türü")
            }
            val store = Store(this)
            json.optJSONArray("favorites")?.let { a -> store.favorites = (0 until a.length()).map { a.getString(it) }.toSet() }
            json.optJSONObject("overrides")?.let { o -> store.overrides = o.keys().asSequence().associateWith { o.getString(it) } }
            store.write(State(source, "ts", 0, emptyList()))
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_IMPORTED, true))
            Log.i("SadeIPTV", "Kaynak aktarıldı")
        } catch (e: Exception) {
            // Parser messages may quote the payload; only log our own messages.
            Log.w("SadeIPTV", "Aktarım başarısız: ${if (e is SipException) e.message else e.javaClass.simpleName}")
        }
        finish()
    }

    companion object { const val EXTRA_IMPORTED = "imported" }
}
