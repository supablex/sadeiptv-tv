package local.sade.iptv

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.util.concurrent.Executors

/** Port of SIPPlayer: serialized libVLC playback so rapid zapping never overlaps connections. */
class Player(context: Context, private val onStatus: (String, Boolean) -> Unit) {
    private val libVLC = LibVLC(context, arrayListOf("--no-stats", "--no-sub-autodetect-file", "--no-osd"))
    private val player = MediaPlayer(libVLC)
    private val queue = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var desired = 0
    private var armed = -1
    var active = false
        private set
    private var playing = false

    private val stallCheck = Runnable {
        if (active && !playing) report("Yayın bekleniyor. Gerekirse başka kanal deneyin.", false)
    }

    init {
        player.setEventListener { e ->
            if (armed != desired) return@setEventListener
            when (e.type) {
                MediaPlayer.Event.Opening -> report("Yayına bağlanıyor…", false)
                MediaPlayer.Event.Buffering -> if (!playing && e.buffering < 100f) report("Yayın yükleniyor… %${e.buffering.toInt()}", false)
                MediaPlayer.Event.Playing -> { playing = true; report("Oynatılıyor", true) }
                MediaPlayer.Event.Paused -> { playing = false; report("Duraklatıldı", false) }
                MediaPlayer.Event.EndReached, MediaPlayer.Event.Stopped -> if (active) {
                    finish("Yayın durdu. Yeniden bağlanabilirsiniz.")
                }
                MediaPlayer.Event.EncounteredError ->
                    finish("Yayın açılamadı. Kanal çevrimdışı veya bağlantı sınırınız dolu olabilir.")
            }
        }
    }

    private fun report(status: String, isPlaying: Boolean) = onStatus(status, isPlaying)

    private fun finish(status: String) {
        active = false; playing = false
        main.removeCallbacks(stallCheck)
        report(status, false)
    }

    fun attach(view: VLCVideoLayout) {
        player.attachViews(view, null, false, false)
        player.videoScale = MediaPlayer.ScaleType.SURFACE_BEST_FIT
    }

    fun detach() = player.detachViews()

    fun play(url: String, agent: String, referrer: String) {
        active = true; playing = false
        val token = ++desired
        report("Yayına bağlanıyor…", false)
        main.removeCallbacks(stallCheck)
        main.postDelayed(stallCheck, 20_000)
        queue.execute {
            if (token != desired) return@execute
            player.stop()
            if (token != desired) return@execute
            val media = Media(libVLC, Uri.parse(url))
            media.setHWDecoderEnabled(true, false)
            media.addOption(":network-caching=1500")
            media.addOption(":live-caching=1500")
            media.addOption(":http-reconnect")
            if (agent.isNotEmpty()) media.addOption(":http-user-agent=$agent")
            if (referrer.isNotEmpty()) media.addOption(":http-referrer=$referrer")
            main.post { armed = token }
            player.media = media
            media.release()
            player.play()
        }
    }

    fun togglePause() {
        if (!active) return
        queue.execute { if (player.isPlaying) player.pause() else player.play() }
    }

    fun stop() {
        desired++
        active = false; playing = false
        main.removeCallbacks(stallCheck)
        queue.execute { player.stop() }
        report("Durduruldu", false)
    }

    fun release() {
        desired++
        active = false
        main.removeCallbacks(stallCheck)
        player.setEventListener(null)
        queue.execute {
            player.stop()
            player.release()
            libVLC.release()
        }
        queue.shutdown()
    }
}
