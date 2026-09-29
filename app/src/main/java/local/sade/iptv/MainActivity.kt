package local.sade.iptv

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import org.videolan.libvlc.util.VLCVideoLayout
import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var store: Store
    private var player: Player? = null
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val io = Executors.newSingleThreadExecutor()
    private val tr = Locale("tr", "TR")
    private val collator = Collator.getInstance(tr)

    private lateinit var browse: LinearLayout
    private lateinit var sidebar: View
    private lateinit var channelPanel: View
    private lateinit var playerPanel: LinearLayout
    private lateinit var videoBox: FrameLayout
    private lateinit var video: VLCVideoLayout
    private lateinit var info: View
    private lateinit var empty: TextView
    private lateinit var overlay: View
    private lateinit var overlayTitle: TextView
    private lateinit var overlaySubtitle: TextView
    private lateinit var countryList: ListView
    private lateinit var channelList: ListView
    private lateinit var search: EditText
    private lateinit var groupsButton: Button
    private lateinit var listCount: TextView
    private lateinit var sourceTitle: TextView
    private lateinit var sourceSubtitle: TextView
    private lateinit var progress: ProgressBar
    private lateinit var nowTitle: TextView
    private lateinit var nowSubtitle: TextView
    private lateinit var statusText: TextView
    private lateinit var starButton: Button
    private lateinit var sourceButton: Button

    private class CountryRow(val code: String, val title: String, val count: Int)

    private var state: State? = null
    private var channels: List<Channel> = emptyList()
    private var visible: List<Channel> = emptyList()
    private var countryRows: List<CountryRow> = emptyList()
    private var groupNames: List<String> = emptyList()
    private val favorites = HashSet<String>()
    private val overrides = HashMap<String, String>()
    private val countryNames = HashMap<String, String>()
    private var countryFilter = "ALL"
    private var groupFilter = ""
    private var current: Channel? = null
    private var isPlaying = false
    private var busy = false
    private var restoring = false
    private var loader: Loader? = null
    private var filterGeneration = 0
    private var importGeneration = 0
    private var fullscreen = false
    private var pendingCountry: Runnable? = null
    private var sourceDialog: AlertDialog? = null
    private var sourceError: TextView? = null

    // ---- Lifecycle -------------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = Store(this)
        favorites.addAll(store.favorites)
        overrides.putAll(store.overrides)
        bindViews()
        rebuildCountries()
        rebuildGroups()
        restore()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(ImportActivity.EXTRA_IMPORTED, false)) {
            favorites.clear(); favorites.addAll(store.favorites)
            overrides.clear(); overrides.putAll(store.overrides)
            player?.stop(); current = null
            restore()
        }
    }

    override fun onStart() {
        super.onStart()
        player = Player(this) { status, playing -> onPlayerStatus(status, playing) }.also { it.attach(video) }
    }

    override fun onStop() {
        player?.let { it.detach(); it.release() }
        player = null
        isPlaying = false
        if (current != null) statusText.text = "Durduruldu"
        if (fullscreen) setFullscreen(false)
        super.onStop()
    }

    override fun onDestroy() {
        loader?.cancel()
        worker.shutdown()
        io.shutdown()
        super.onDestroy()
    }

    private fun bindViews() {
        browse = findViewById(R.id.browse)
        sidebar = findViewById(R.id.sidebar)
        channelPanel = findViewById(R.id.channelPanel)
        playerPanel = findViewById(R.id.playerPanel)
        videoBox = findViewById(R.id.videoBox)
        video = findViewById(R.id.video)
        info = findViewById(R.id.info)
        empty = findViewById(R.id.empty)
        overlay = findViewById(R.id.overlay)
        overlayTitle = findViewById(R.id.overlayTitle)
        overlaySubtitle = findViewById(R.id.overlaySubtitle)
        countryList = findViewById(R.id.countries)
        channelList = findViewById(R.id.channels)
        search = findViewById(R.id.search)
        groupsButton = findViewById(R.id.groups)
        listCount = findViewById(R.id.listCount)
        sourceTitle = findViewById(R.id.sourceTitle)
        sourceSubtitle = findViewById(R.id.sourceSubtitle)
        progress = findViewById(R.id.progress)
        nowTitle = findViewById(R.id.nowTitle)
        nowSubtitle = findViewById(R.id.nowSubtitle)
        statusText = findViewById(R.id.status)
        starButton = findViewById(R.id.star)
        sourceButton = findViewById(R.id.source)

        videoBox.isFocusable = true
        playerPanel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> sizeVideo() }

        countryList.adapter = countryAdapter
        countryList.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                pendingCountry?.let { main.removeCallbacks(it) }
                pendingCountry = Runnable { selectCountry(position) }.also { main.postDelayed(it, 250) }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        countryList.setOnItemClickListener { _, _, position, _ ->
            pendingCountry?.let { main.removeCallbacks(it) }
            selectCountry(position)
            channelList.requestFocus()
        }

        channelList.adapter = channelAdapter
        channelList.setOnItemClickListener { _, _, position, _ ->
            val c = visible.getOrNull(position) ?: return@setOnItemClickListener
            if (c.id == current?.id && player?.active == true) setFullscreen(true) else playChannel(c)
        }
        channelList.setOnItemLongClickListener { _, _, position, _ ->
            visible.getOrNull(position)?.let { channelOptions(it) }; true
        }

        search.addTextChangedListener(object : TextWatcher {
            private val run = Runnable { filterChannels() }
            override fun afterTextChanged(s: Editable?) { main.removeCallbacks(run); main.postDelayed(run, 200) }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        search.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
                filterChannels()
                channelList.requestFocus()
                true
            } else false
        }

        groupsButton.setOnClickListener { chooseGroup() }
        findViewById<Button>(R.id.fullscreen).setOnClickListener { if (current != null) setFullscreen(true) }
        starButton.setOnClickListener { current?.let { toggleFavorite(it) } }
        findViewById<Button>(R.id.retry).setOnClickListener { current?.let { playChannel(it, force = true) } }
        sourceButton.setOnClickListener { showSourceDialog() }
        findViewById<Button>(R.id.refresh).setOnClickListener { refresh() }
    }

    private fun sizeVideo() {
        if (fullscreen) return
        val h = playerPanel.width * 9 / 16
        val lp = videoBox.layoutParams
        if (h > 0 && lp.height != h) main.post { lp.height = h; videoBox.layoutParams = lp }
    }

    // ---- State -----------------------------------------------------------------------------

    private fun restore() {
        restoring = true; updateBusy()
        io.execute {
            val started = System.currentTimeMillis()
            val result = try { Result.success(store.read()) } catch (e: Exception) { Result.failure(e) }
            android.util.Log.i("SadeIPTV", "Önbellek: ${result.getOrNull()?.channels?.size ?: 0} kanal, ${System.currentTimeMillis() - started} ms")
            main.post {
                restoring = false; updateBusy()
                result.onSuccess { s ->
                    if (s != null) {
                        applyState(s)
                        if (s.channels.isEmpty()) refresh()
                    }
                }.onFailure { showError(it.message) }
            }
        }
    }

    private fun countryFor(c: Channel) = overrides[c.id] ?: c.country
    private fun countryName(code: String) = countryNames.getOrPut(code) { Core.countryName(code) }

    private fun applyState(s: State) {
        state = s
        channels = s.channels
        countryFilter = "ALL"; groupFilter = ""
        search.setText("")
        sourceTitle.text = s.source.name.ifEmpty { "Sade IPTV" }
        sourceSubtitle.text = if (s.updated > 0)
            "${s.channels.size} kanal · ${SimpleDateFormat("d.MM.yyyy HH:mm", tr).format(Date(s.updated))}" else "Kanallar yükleniyor…"
        sourceButton.text = "Kaynak değiştir"
        if (current == null) empty.text = "Soldan ülke seç veya arama yap.\nİzlemek için kanala OK ile bas."
        rebuildCountries()
        rebuildGroups()
    }

    private fun rebuildCountries() {
        val counts = HashMap<String, Int>()
        var favs = 0
        for (c in channels) {
            val code = countryFor(c)
            counts[code] = (counts[code] ?: 0) + 1
            if (c.id in favorites) favs++
        }
        val codes = counts.keys.sortedWith { a, b ->
            when {
                a == "ZZ" -> 1
                b == "ZZ" -> -1
                else -> collator.compare(countryName(a), countryName(b))
            }
        }
        countryRows = listOf(CountryRow("ALL", "Tüm Kanallar", channels.size), CountryRow("FAV", "★  Favoriler", favs)) +
            codes.map { CountryRow(it, "${Core.flag(it)}  ${countryName(it)}", counts[it]!!) }
        countryAdapter.notifyDataSetChanged()
        val index = countryRows.indexOfFirst { it.code == countryFilter }.coerceAtLeast(0)
        countryFilter = countryRows[index].code
        countryList.setItemChecked(index, true)
    }

    private fun inCountry(c: Channel) = when (countryFilter) {
        "ALL" -> true
        "FAV" -> c.id in favorites
        else -> countryFor(c) == countryFilter
    }

    private fun rebuildGroups() {
        val set = HashSet<String>()
        for (c in channels) if (c.group.isNotEmpty() && inCountry(c)) set.add(c.group)
        groupNames = set.sortedWith(collator)
        if (groupFilter !in set) groupFilter = ""
        groupsButton.text = "${groupFilter.ifEmpty { "Tüm kategoriler" }}  ▾"
        search.hint = when (countryFilter) {
            "ALL" -> "Tüm kanallarda ara"
            "FAV" -> "Favoriler içinde ara"
            else -> "${countryName(countryFilter)} içinde ara"
        }
        filterChannels()
    }

    private fun selectCountry(position: Int) {
        val row = countryRows.getOrNull(position) ?: return
        countryList.setItemChecked(position, true)
        if (row.code == countryFilter) return
        countryFilter = row.code
        groupFilter = ""
        rebuildGroups()
    }

    private fun chooseGroup() {
        val items = arrayOf("Tüm kategoriler") + groupNames.toTypedArray()
        val checked = if (groupFilter.isEmpty()) 0 else groupNames.indexOf(groupFilter) + 1
        AlertDialog.Builder(this).setTitle("Kategori")
            .setSingleChoiceItems(items, checked) { d, which ->
                groupFilter = if (which == 0) "" else groupNames[which - 1]
                groupsButton.text = "${items[which]}  ▾"
                d.dismiss()
                filterChannels()
                channelList.requestFocus()
            }.show()
    }

    private fun filterChannels() {
        val token = ++filterGeneration
        val all = channels
        val favs = HashSet(favorites)
        val ovr = HashMap(overrides)
        val country = countryFilter
        val group = groupFilter
        val terms = Core.fold(search.text.toString()).split(Regex("\\s+")).filter { it.isNotEmpty() }
        worker.execute {
            val out = ArrayList<Channel>()
            val groupFold = HashMap<String, String>()
            val countryFold = HashMap<String, String>()
            for (c in all) {
                val code = ovr[c.id] ?: c.country
                if (country != "ALL" && !(if (country == "FAV") c.id in favs else code == country)) continue
                if (group.isNotEmpty() && group != c.group) continue
                if (terms.isNotEmpty()) {
                    val g = groupFold.getOrPut(c.group) { Core.fold(c.group) }
                    val cn = countryFold.getOrPut(code) { "${Core.fold(Core.countryName(code))} $code" }
                    if (!terms.all { c.fold.contains(it) || g.contains(it) || cn.contains(it) }) continue
                }
                out.add(c)
            }
            main.post {
                if (token != filterGeneration) return@post
                visible = out
                channelAdapter.notifyDataSetChanged()
                listCount.text = if (out.isEmpty()) "Sonuç yok · aramayı veya ülkeyi değiştir" else "${out.size} kanal"
                val target = current?.id ?: store.lastChannel
                val index = if (target == null) -1 else out.indexOfFirst { it.id == target }
                if (index >= 0) {
                    if (current != null) channelList.setItemChecked(index, true) else channelList.clearChoices()
                    channelList.setSelection(index)
                } else {
                    channelList.clearChoices()
                    channelList.setSelection(0)
                }
            }
        }
    }

    // ---- Playback --------------------------------------------------------------------------

    private fun subtitleFor(c: Channel): String {
        val code = countryFor(c)
        return "${Core.flag(code)}  ${countryName(code)}${if (c.group.isNotEmpty()) " · ${c.group}" else ""}"
    }

    private fun playChannel(c: Channel, force: Boolean = false) {
        val s = state ?: return
        val p = player ?: return
        if (!force && c.id == current?.id && p.active) return
        val url = Core.playUrl(s.source, s.format, c) ?: return showError("Yayın adresi açılamadı.")
        current = c
        store.lastChannel = c.id
        empty.visibility = View.GONE
        nowTitle.text = c.name
        nowSubtitle.text = subtitleFor(c)
        starButton.text = if (c.id in favorites) "★  Favori" else "☆  Favori"
        val index = visible.indexOf(c)
        if (index >= 0) channelList.setItemChecked(index, true)
        p.play(url, c.agent, c.referrer)
        if (fullscreen) showOverlay()
    }

    private fun onPlayerStatus(status: String, playing: Boolean) {
        statusText.text = status
        isPlaying = playing
        if (fullscreen && (overlay.visibility == View.VISIBLE || !playing && status.startsWith("Yayın"))) showOverlay()
    }

    private fun changeChannelBy(direction: Int) {
        val list = visible
        val currentIndex = current?.let { c -> list.indexOfFirst { it.id == c.id } } ?: -1
        val row = Core.adjacentIndex(list.size, currentIndex, channelList.selectedItemPosition, direction)
        if (row < 0) return
        channelList.setSelection(row)
        playChannel(list[row])
    }

    private val hideOverlay = Runnable { overlay.visibility = View.GONE }

    private fun showOverlay() {
        val c = current ?: return
        overlayTitle.text = c.name
        overlaySubtitle.text = "${subtitleFor(c)}   ·   ${statusText.text}"
        overlay.visibility = View.VISIBLE
        main.removeCallbacks(hideOverlay)
        main.postDelayed(hideOverlay, 4000)
    }

    private fun setFullscreen(on: Boolean) {
        if (fullscreen == on) return
        fullscreen = on
        val g = if (on) View.GONE else View.VISIBLE
        sidebar.visibility = g; channelPanel.visibility = g; info.visibility = g
        val pad = if (on) 0 else (22 * resources.displayMetrics.density).toInt()
        browse.setPadding(if (on) 0 else (28 * resources.displayMetrics.density).toInt(), if (on) 0 else pad,
            if (on) 0 else (28 * resources.displayMetrics.density).toInt(), if (on) 0 else (18 * resources.displayMetrics.density).toInt())
        (playerPanel.layoutParams as ViewGroup.MarginLayoutParams).marginStart = pad
        playerPanel.requestLayout()
        val lp = videoBox.layoutParams
        lp.height = if (on) ViewGroup.LayoutParams.MATCH_PARENT else playerPanel.width * 9 / 16
        videoBox.layoutParams = lp
        if (on) {
            videoBox.requestFocus()
            showOverlay()
        } else {
            main.removeCallbacks(hideOverlay)
            overlay.visibility = View.GONE
            channelList.requestFocus()
            val index = current?.let { c -> visible.indexOfFirst { it.id == c.id } } ?: -1
            if (index >= 0) channelList.setSelection(index)
            sizeVideo()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (fullscreen) {
            val handled = when (code) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> true
                else -> false
            }
            if (!handled) return super.dispatchKeyEvent(event)
            if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return true
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_CHANNEL_UP -> changeChannelBy(-1)
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_CHANNEL_DOWN -> changeChannelBy(1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> showOverlay()
                KeyEvent.KEYCODE_BACK -> setFullscreen(false)
                else -> player?.togglePause()
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            when (code) {
                KeyEvent.KEYCODE_CHANNEL_UP -> { changeChannelBy(-1); return true }
                KeyEvent.KEYCODE_CHANNEL_DOWN -> { changeChannelBy(1); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { player?.togglePause(); return true }
                KeyEvent.KEYCODE_MENU -> if (channelList.hasFocus()) {
                    visible.getOrNull(channelList.selectedItemPosition)?.let { channelOptions(it) }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    // ---- Favorites & countries -------------------------------------------------------------

    private fun toggleFavorite(c: Channel) {
        if (!favorites.remove(c.id)) favorites.add(c.id)
        store.favorites = favorites
        if (current?.id == c.id) starButton.text = if (c.id in favorites) "★  Favori" else "☆  Favori"
        rebuildCountries()
        if (countryFilter == "FAV") rebuildGroups() else channelAdapter.notifyDataSetChanged()
    }

    private fun channelOptions(c: Channel) {
        val fav = if (c.id in favorites) "Favoriden çıkar" else "Favoriye ekle"
        AlertDialog.Builder(this).setTitle(c.name)
            .setItems(arrayOf(fav, "Ülkeyi değiştir…")) { _, which ->
                if (which == 0) toggleFavorite(c) else changeCountry(c)
            }.show()
    }

    private fun changeCountry(c: Channel) {
        val codes = listOf("", "ZZ") + Core.countryCodes.sortedWith { a, b -> collator.compare(countryName(a), countryName(b)) }
        val labels = codes.map {
            when (it) { "" -> "Otomatik"; "ZZ" -> "Diğer"; else -> "${Core.flag(it)}  ${countryName(it)}" }
        }.toTypedArray()
        val checked = codes.indexOf(overrides[c.id] ?: "").coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle("Kanalın ülkesi")
            .setSingleChoiceItems(labels, checked) { d, which ->
                if (which == 0) overrides.remove(c.id) else overrides[c.id] = codes[which]
                store.overrides = overrides
                d.dismiss()
                if (current?.id == c.id) nowSubtitle.text = subtitleFor(c)
                rebuildCountries(); rebuildGroups()
            }.show()
    }

    // ---- Sources ---------------------------------------------------------------------------

    private fun updateBusy() {
        progress.visibility = if (busy || restoring) View.VISIBLE else View.GONE
        sourceDialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = !busy
    }

    private fun refresh() {
        val s = state ?: return
        if (!busy && !restoring) loadSource(s.source)
    }

    private fun field(hint: String, type: Int, value: String = "") = EditText(this).apply {
        this.hint = hint; inputType = type; setSingleLine(); setText(value)
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NEXT
    }

    private fun showSourceDialog() {
        if (busy || restoring) return
        val d = resources.displayMetrics.density
        val old = state?.source
        val name = field("Liste adı (isteğe bağlı)", InputType.TYPE_CLASS_TEXT, old?.name ?: "")
        val server = field("Sunucu adresi (http://sunucu:8080)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            if (old?.type == "xtream") old.server else "")
        val user = field("Kullanıcı adı", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            if (old?.type == "xtream") old.username else "")
        val pass = field("Şifre", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val url = field("M3U bağlantısı (https://…)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val xtream = RadioButton(this).apply { text = "Xtream"; id = View.generateViewId() }
        val m3u = RadioButton(this).apply { text = "M3U bağlantısı"; id = View.generateViewId() }
        val type = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL; addView(xtream); addView(m3u) }
        val error = TextView(this).apply {
            text = "Bilgilerin bu cihazda şifreli saklanır. Mac'teki kaynağı aktarmak için mac-aktar.py kullanılabilir."
            setPadding(0, (8 * d).toInt(), 0, 0)
        }
        sourceError = error
        fun sync() {
            val x = type.checkedRadioButtonId == xtream.id
            server.visibility = if (x) View.VISIBLE else View.GONE
            user.visibility = server.visibility; pass.visibility = server.visibility
            url.visibility = if (x) View.GONE else View.VISIBLE
        }
        type.check(if (old?.type == "url") m3u.id else xtream.id)
        type.setOnCheckedChangeListener { _, _ -> sync() }
        sync()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * d).toInt(), (8 * d).toInt(), (24 * d).toInt(), 0)
            listOf(type, name, server, user, pass, url, error).forEach { addView(it) }
        }
        val builder = AlertDialog.Builder(this).setTitle(if (state == null) "Kaynak ekle" else "Kaynak değiştir")
            .setView(content)
            .setPositiveButton("Kanalları yükle", null)
            .setNegativeButton("Vazgeç") { _, _ -> cancelLoad() }
        if (state != null) builder.setNeutralButton("Kaydı sil") { _, _ -> confirmRemove() }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val label = name.text.toString().trim().ifEmpty { "Kanallarım" }
                val source = if (type.checkedRadioButtonId == xtream.id) {
                    val base = Core.server(server.text.toString())
                    val u = user.text.toString().trim()
                    val p = pass.text.toString().ifEmpty { if (old?.type == "xtream" && old.username == u) old.password else "" }
                    if (base == null || u.isEmpty() || p.isEmpty()) return@setOnClickListener sourceFail("Sunucu adresi, kullanıcı adı ve şifreyi doldurun.")
                    Source("xtream", label, server = base, username = u, password = p)
                } else {
                    val raw = url.text.toString().trim()
                    val ok = try { java.net.URI(raw).let { !it.host.isNullOrEmpty() && it.scheme?.lowercase() in setOf("http", "https") } } catch (_: Exception) { false }
                    if (!ok) return@setOnClickListener sourceFail("Geçerli bir http:// veya https:// M3U bağlantısı yazın.")
                    Source("url", label, url = raw)
                }
                error.text = "Kanallar yükleniyor…"
                loadSource(source)
            }
        }
        dialog.setOnDismissListener { if (sourceDialog === dialog) { sourceDialog = null; sourceError = null } }
        sourceDialog = dialog
        dialog.show()
    }

    private fun sourceFail(message: String) { sourceError?.text = message }

    private fun cancelLoad() {
        if (!busy) return
        loader?.cancel(); loader = null
        importGeneration++
        busy = false; updateBusy()
    }

    private fun loadSource(source: Source) {
        if (busy || restoring) return
        busy = true; updateBusy()
        val token = ++importGeneration
        val l = Loader().also { loader = it }
        if (sourceDialog == null) sourceSubtitle.text = "Kanallar yükleniyor…"
        Thread {
            val started = System.currentTimeMillis()
            val result = try { Result.success(l.load(source)) } catch (e: Throwable) { Result.failure(e) }
            android.util.Log.i("SadeIPTV", "Yükleme: ${result.getOrNull()?.channels?.size ?: 0} kanal, ${System.currentTimeMillis() - started} ms")
            main.post {
                if (token != importGeneration) return@post
                loader = null; busy = false; updateBusy()
                result.onSuccess { s ->
                    sourceDialog?.dismiss()
                    if (current != null) player?.stop()
                    current = null
                    nowTitle.text = "İzlemek için bir kanal seç"; nowSubtitle.text = ""; statusText.text = "Hazır"
                    empty.visibility = View.VISIBLE
                    applyState(s)
                    io.execute {
                        try { store.write(s) } catch (e: Exception) { main.post { showError(e.message) } }
                    }
                }.onFailure { e ->
                    val message = if (e is SipException) e.message else if (e is OutOfMemoryError)
                        "Liste bu cihaz için çok büyük." else "Liste yüklenemedi."
                    if (sourceDialog != null) sourceFail(message ?: "Liste yüklenemedi.")
                    else { state?.let { applyState(it) }; showError(message) }
                }
            }
        }.start()
    }

    private fun confirmRemove() {
        AlertDialog.Builder(this).setTitle("Kayıtlı kaynak silinsin mi?")
            .setMessage("Kanal listesi ve bu uygulamanın kaydettiği giriş bilgileri silinir.")
            .setPositiveButton("Sil") { _, _ ->
                io.execute {
                    store.remove()
                    main.post {
                        player?.stop()
                        state = null; current = null; channels = emptyList()
                        countryFilter = "ALL"; groupFilter = ""
                        sourceTitle.text = "Sade IPTV"; sourceSubtitle.text = "Kanalların. Tek bir yerde."
                        sourceButton.text = "Kaynak ekle"
                        nowTitle.text = "Henüz kanal seçilmedi"; nowSubtitle.text = ""
                        empty.visibility = View.VISIBLE; empty.text = "Bir kanal seç, izlemeye başla."
                        rebuildCountries(); rebuildGroups()
                    }
                }
            }.setNegativeButton("Vazgeç", null).show()
    }

    private fun showError(message: String?) {
        if (isFinishing) return
        AlertDialog.Builder(this).setTitle("Sade IPTV").setMessage(message ?: "İşlem tamamlanamadı.")
            .setPositiveButton("Tamam", null).show()
    }

    // ---- Adapters --------------------------------------------------------------------------

    private class Holder(v: View) {
        val title: TextView = v.findViewById(R.id.title)
        val subtitle: TextView = v.findViewById(R.id.subtitle)
        val badge: TextView = v.findViewById(R.id.badge)
    }

    private fun row(convert: View?, parent: ViewGroup): Pair<View, Holder> {
        val v = convert ?: layoutInflater.inflate(R.layout.item_row, parent, false).also { it.tag = Holder(it) }
        return v to (v.tag as Holder)
    }

    private val countryAdapter = object : BaseAdapter() {
        override fun getCount() = countryRows.size
        override fun getItem(position: Int) = countryRows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val (v, h) = row(convertView, parent)
            val r = countryRows[position]
            h.title.text = r.title
            h.title.textSize = 14f
            h.subtitle.visibility = View.GONE
            h.badge.text = r.count.toString()
            h.badge.setTextColor(0xFF8E989E.toInt())
            h.badge.textSize = 12f
            return v
        }
    }

    private val channelAdapter = object : BaseAdapter() {
        override fun getCount() = visible.size
        override fun getItem(position: Int) = visible[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val (v, h) = row(convertView, parent)
            val c = visible[position]
            h.title.text = c.name
            val code = countryFor(c)
            h.subtitle.text = "${countryName(code)}${if (c.group.isNotEmpty()) " · ${c.group}" else ""}"
            h.badge.text = if (c.id in favorites) "★" else ""
            return v
        }
    }
}
