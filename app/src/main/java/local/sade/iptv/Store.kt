package local.sade.iptv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class State(val source: Source, val format: String, val updated: Long, val channels: List<Channel>)

/**
 * Source credentials + channel cache, encrypted with a random data key that is itself wrapped by an
 * Android Keystore key (never leaves secure hardware). File: "SIT1" || 12-byte IV || AES-GCM(gzip(data)).
 */
class Store(private val context: Context) {
    private val prefs = context.getSharedPreferences("sade", Context.MODE_PRIVATE)
    private val file = File(context.filesDir, "state.bin")
    private val magic = "SIT1".toByteArray()

    private fun dataKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(ALIAS)) {
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
            }.generateKey()
            prefs.edit().remove("dataKey").commit()
        }
        val master = ks.getKey(ALIAS, null) as SecretKey
        prefs.getString("dataKey", null)?.let { stored ->
            val blob = Base64.decode(stored, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, master, GCMParameterSpec(128, blob, 0, 12))
            return SecretKeySpec(c.doFinal(blob, 12, blob.size - 12), "AES")
        }
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, master)
        prefs.edit().putString("dataKey", Base64.encodeToString(c.iv + c.doFinal(raw), Base64.NO_WRAP)).commit()
        return SecretKeySpec(raw, "AES")
    }

    fun read(): State? {
        if (!file.exists()) return null
        val sealed = file.readBytes()
        if (sealed.size < 4 + 12 + 16 || !sealed.copyOfRange(0, 4).contentEquals(magic)) throw SipException(CORRUPT)
        val plain = try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, dataKey(), GCMParameterSpec(128, sealed, 4, 12))
            c.updateAAD(magic)
            c.doFinal(sealed, 16, sealed.size - 16)
        } catch (e: Exception) { throw SipException(CORRUPT) }
        DataInputStream(java.io.BufferedInputStream(GZIPInputStream(ByteArrayInputStream(plain), 65536), 65536)).use { d ->
            if (d.readInt() != 1) throw SipException(CORRUPT)
            val source = sourceFromJson(JSONObject(d.readUTF()))
            val format = d.readUTF()
            val updated = d.readLong()
            val count = d.readInt()
            val strings = HashMap<String, String>()
            fun shared(s: String) = strings.getOrPut(s) { s }
            val channels = ArrayList<Channel>(count)
            repeat(count) {
                channels.add(Channel(d.readUTF(), d.readUTF(), d.readUTF(), shared(d.readUTF()), shared(d.readUTF()),
                    shared(d.readUTF()), shared(d.readUTF())))
            }
            return State(source, format, updated, channels)
        }
    }

    fun write(state: State) {
        val bytes = ByteArrayOutputStream(1 shl 20)
        DataOutputStream(java.io.BufferedOutputStream(GZIPOutputStream(bytes, 65536), 65536)).use { d ->
            d.writeInt(1)
            d.writeUTF(sourceToJson(state.source).toString())
            d.writeUTF(state.format)
            d.writeLong(state.updated)
            d.writeInt(state.channels.size)
            for (c in state.channels) {
                for (s in arrayOf(c.id, c.name, c.url, c.group, c.country, c.agent, c.referrer)) d.writeUTF(s.take(16000))
            }
        }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, dataKey())
        c.updateAAD(magic)
        val sealed = magic + c.iv + c.doFinal(bytes.toByteArray())
        val tmp = File(file.path + ".tmp")
        try {
            tmp.writeBytes(sealed)
            if (!tmp.renameTo(file)) throw SipException(SAVE_FAILED)
        } catch (e: java.io.IOException) {
            tmp.delete(); throw SipException(SAVE_FAILED)
        }
    }

    fun remove() {
        file.delete()
        prefs.edit().remove("lastChannel").commit()
    }

    var favorites: Set<String>
        get() = prefs.getStringSet("favorites", emptySet())!!.toSet()
        set(value) { prefs.edit().putStringSet("favorites", value).apply() }

    var overrides: Map<String, String>
        get() = prefs.getString("overrides", null)?.let { s ->
            val o = JSONObject(s); o.keys().asSequence().associateWith { o.getString(it) }
        } ?: emptyMap()
        set(value) { prefs.edit().putString("overrides", JSONObject(value).toString()).apply() }

    var lastChannel: String?
        get() = prefs.getString("lastChannel", null)
        set(value) { prefs.edit().putString("lastChannel", value).apply() }

    companion object {
        private const val ALIAS = "sade-iptv-master"
        private const val CORRUPT = "Kayıtlı liste okunamadı. Kaynağı yeniden ekleyebilirsiniz."
        private const val SAVE_FAILED = "Liste kaydedilemedi. Boş alanı kontrol edin."

        fun sourceToJson(s: Source) = JSONObject().put("type", s.type).put("name", s.name).put("server", s.server)
            .put("username", s.username).put("password", s.password).put("url", s.url)

        fun sourceFromJson(o: JSONObject) = Source(o.optString("type"), o.optString("name"), o.optString("server"),
            o.optString("username"), o.optString("password"), o.optString("url"))
    }
}
