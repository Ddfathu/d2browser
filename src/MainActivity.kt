package com.dfathu.webmini

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.os.IBinder
import android.content.SharedPreferences
import android.util.Base64
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.ActivityNotFoundException
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns

class MainActivity : Activity() {
    private lateinit var urlBar: EditText
    private lateinit var progress: ProgressBar
    private lateinit var tabStrip: LinearLayout
    private lateinit var tabScroll: HorizontalScrollView
    private lateinit var container: FrameLayout
    private lateinit var topBar: LinearLayout
    private lateinit var stripRow: LinearLayout
    private lateinit var exitFsBtn: Button
    private var fullscreen = false
    private lateinit var pullIndicator: TextView
    private var pullStartY = -1f
    private var pullStartX = -1f
    private var pullTriggered = false
    private var devMode = false
    // Upload berkas dari halaman web (<input type=file>): callback WebView
    // yang sedang menunggu hasil pemilih berkas + URI jepretan kamera.
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var pendingCaptureUri: Uri? = null
    // Penghitung pemanggilan pemilih berkas (diagnostik v1.60): naik tiap
    // openFileChooser dipanggil, disebut di toast DBG supaya pemanggilan
    // ganda (yang membatalkan callback pertama) kelihatan di layar.
    private var upDbgSeq = 0
    @Volatile private var desktopFetchStatus = "belum jalan"
    private val defaultRelay = ""
    private val registerUrl = "https://worker-kamu.workers.dev"
    private val cloudDefault = "https://server-cloud-kamu.up.railway.app/?token=<redacted>"
    private fun cloudBase(): String {
        val v = if (::prefs.isInitialized) (prefs.getString("cloud_base", "") ?: "").trim() else ""
        return if (v.isNotEmpty()) v else cloudDefault
    }
    private fun cloudSid(): String {
        var s = if (::prefs.isInitialized) (prefs.getString("cloud_sid", "") ?: "") else ""
        if (s.isEmpty()) {
            s = "hp" + Integer.toHexString((Math.random() * 0xFFFFFF).toInt()).padStart(6, '0')
            if (::prefs.isInitialized) prefs.edit().putString("cloud_sid", s).apply()
        }
        return s
    }
    private fun cloudUrl(): String {
        val b = cloudBase()
        if (b.contains("&s=") || b.contains("?s=")) return b
        val sep = if (b.contains("?")) "&" else "?"
        return b + sep + "s=" + cloudSid()
    }
    private fun relayBase(): String {
        val v = if (::prefs.isInitialized) (prefs.getString("remote_base", "") ?: "").trim().trimEnd('/') else ""
        return if (v.isNotEmpty()) v else defaultRelay
    }
    @Volatile private var remoteOn = false
    @Volatile private var remoteStatus = "off"
    @Volatile private var remoteLastId = ""
    private val remoteSeen = mutableSetOf<String>()
    private lateinit var prefs: SharedPreferences

    companion object {
        @Volatile var liveInstance: MainActivity? = null
        const val REQ_FILE_CHOOSER = 1001
    }

    private inner class Tab(var web: WebView, val box: LinearLayout, val titleBtn: Button) {
        var title: String = "Tab"
        var pendingUrl: String = ""
        var thumb: Bitmap? = null
        var keepAlive: Boolean = false
        var loaded: Boolean = false
        var desktop: Boolean = false
        var lastUsed: Long = 0
        var opener: Tab? = null
    }
    private val tabs = mutableListOf<Tab>()
    private var restoring = false
    private var active = -1
    private var tabClock = 0L

    private val chromeUA = "Mozilla/5.0 (Linux; Android 14; POCO C75) AppleWebKit/537.36 (KHTML, like Gecko) d2browser/141.0.7390.122 Mobile Safari/537.36"
    private val desktopUA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) d2browser/141.0.0.0 Safari/537.36"
    private var lightTheme = false
    private var urlAllSelected = false
    private lateinit var suggestBox: ScrollView
    private lateinit var suggestList: LinearLayout
    private data class HistEntry(val url: String, var title: String, var visits: Int, var last: Long)
    private val histList = mutableListOf<HistEntry>()
    private val searchList = mutableListOf<String>()
    private lateinit var topNewBtn: Button
    private lateinit var topReloadBtn: Button
    private lateinit var topMenuBtn: Button
    private lateinit var topGridBtn: Button
    private var gridOverlay: FrameLayout? = null
    private var cloudOverlay: FrameLayout? = null
    private var cloudWeb: WebView? = null
    private var cloudUrlBar: EditText? = null
    private var cloudStatusTv: TextView? = null
    private var cloudOn = false
    private var cloudKeys: EditText? = null
    private var cloudDirect = false
    private var cloudShadow = ""
    private val colBar: Int get() = if (lightTheme) Color.rgb(255, 255, 255) else Color.rgb(32, 33, 36)
    private val colPill: Int get() = if (lightTheme) Color.rgb(241, 243, 244) else Color.rgb(48, 49, 52)
    private val colTabOn: Int get() = if (lightTheme) Color.rgb(232, 234, 237) else Color.rgb(60, 64, 67)
    private val colTextDim: Int get() = if (lightTheme) Color.rgb(95, 99, 104) else Color.rgb(154, 160, 166)
    private val colTextMain: Int get() = if (lightTheme) Color.rgb(32, 33, 36) else Color.WHITE
    private val colBlue: Int get() = if (lightTheme) Color.rgb(26, 115, 232) else Color.rgb(138, 180, 248)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun pillBg(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(24).toFloat()
        setColor(colPill)
    }
    private fun tabBg(on: Boolean): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadii = floatArrayOf(dp(12).toFloat(), dp(12).toFloat(), dp(12).toFloat(), dp(12).toFloat(), 0f, 0f, 0f, 0f)
        setColor(if (on) colTabOn else colBar)
    }
    private fun gridBtnBg(): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(9).toFloat()
        setColor(Color.TRANSPARENT)
        setStroke(dp(2), colTextMain)
    }
    private fun barBtn(txt: String): Button = Button(this).apply {
        text = txt
        setTextColor(colTextMain)
        setBackgroundColor(Color.TRANSPARENT)
        textSize = 24f
        setPadding(dp(10), dp(4), dp(10), dp(4))
        minWidth = dp(48)
        minimumWidth = dp(48)
        minHeight = dp(48)
        minimumHeight = dp(48)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("webmini", Context.MODE_PRIVATE)
        lightTheme = prefs.getBoolean("light_theme", false)
        if (lightTheme) setTheme(android.R.style.Theme_Material_Light_NoActionBar)
        window.statusBarColor = colBar
        window.navigationBarColor = colBar
        applyBarIconColors()

        val outer = FrameLayout(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        outer.addView(root)

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(colBar)
            setPadding(dp(8), dp(6), dp(4), dp(6))
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        urlBar = EditText(this).apply {
            hint = "Telusuri atau ketik alamat web"
            setHintTextColor(colTextDim)
            setTextColor(colTextMain)
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            background = pillBg()
            setPadding(dp(16), dp(8), dp(16), dp(8))
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val reloadBtn = barBtn("⟳")
        val menuBtn = barBtn("⋮")
        val gridBtn = barBtn("1").apply {
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            background = gridBtnBg()
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { setMargins(dp(6), 0, 0, 0) }
        }
        topGridBtn = gridBtn
        gridBtn.setOnClickListener {
            if (gridOverlay?.visibility == View.VISIBLE) hideTabGrid() else showTabGrid()
        }
        val newBtn = barBtn("+")
        newBtn.textSize = 28f
        topNewBtn = newBtn; topReloadBtn = reloadBtn; topMenuBtn = menuBtn
        topBar.addView(urlBar); topBar.addView(gridBtn); topBar.addView(newBtn); topBar.addView(reloadBtn); topBar.addView(menuBtn)
        root.addView(topBar)

        stripRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(colBar)
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tabStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        scroll.addView(tabStrip)
        tabScroll = scroll
        stripRow.addView(scroll)
        root.addView(stripRow)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(colBlue)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(3))
            visibility = View.GONE
        }
        root.addView(progress)

        suggestList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        suggestBox = ScrollView(this).apply {
            setBackgroundColor(colBar)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(300))
            visibility = View.GONE
            addView(suggestList)
        }
        root.addView(suggestBox)

        container = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(container)

        exitFsBtn = Button(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            alpha = 0.55f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.BLACK)
            }
            visibility = View.GONE
            val lp = FrameLayout.LayoutParams(dp(44), dp(44))
            lp.gravity = android.view.Gravity.TOP or android.view.Gravity.END
            lp.setMargins(0, dp(10), dp(10), 0)
            layoutParams = lp
        }
        outer.addView(exitFsBtn)
        pullIndicator = TextView(this).apply {
            text = "↓ Tarik buat muat ulang"
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(Color.rgb(60, 64, 67))
            }
            visibility = View.GONE
            val lp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
            lp.gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
            lp.setMargins(0, dp(12), 0, 0)
            layoutParams = lp
        }
        outer.addView(pullIndicator)
        setContentView(outer)

        CookieManager.getInstance().setAcceptCookie(true)
        prefs = getSharedPreferences("webmini", Context.MODE_PRIVATE)
        devMode = prefs.getBoolean("dev_mode", false)
        liveInstance = this
        remoteOn = prefs.getBoolean("remote_on", false)
        if (remoteOn) remoteStatus = "jalan (layanan latar)"
        if (prefs.getBoolean("remote_on", false)) startRemote()
        loadHistory()
        try { DownloadHub.restore(this) } catch (e: Exception) { }

        val go = { submitUrlBar() }
        goBtnSetup(go)
        urlBar.setOnClickListener {
            if (!urlAllSelected) {
                urlBar.selectAll()
                urlAllSelected = true
            } else {
                urlAllSelected = false
            }
        }
        urlBar.onFocusChangeListener = View.OnFocusChangeListener { _, hasFocus ->
            if (hasFocus) urlBar.post {
                if (!urlAllSelected) {
                    urlBar.selectAll()
                    urlAllSelected = true
                }
            }
            if (!hasFocus) hideSuggest()
            val vis = if (hasFocus) View.GONE else View.VISIBLE
            gridBtn.visibility = vis
            newBtn.visibility = vis
            reloadBtn.visibility = vis
            menuBtn.visibility = vis
        }
        urlBar.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!(urlBar.selectionStart == 0 && urlBar.selectionEnd == (s?.length ?: 0))) urlAllSelected = false
                refreshSuggestions()
            }
        })
        reloadBtn.setOnClickListener { if (active >= 0) tabs[active].web.reload() }
        newBtn.setOnClickListener { createTab("https://www.google.com") }
        exitFsBtn.setOnClickListener { setFullscreen(false) }
        menuBtn.setOnClickListener { showMenu(it) }

        val incoming = incomingUrl(intent)
        val savedRaw = prefs.getString("tabs_urls", "") ?: ""
        val savedUrls = if (savedRaw.isBlank()) emptyList() else savedRaw.split("\n").filter { it.isNotBlank() }
        if (savedUrls.isNotEmpty()) {
            val ka = (prefs.getString("tabs_keepalive", "") ?: "").split("\n")
            val dk = (prefs.getString("tabs_desktop", "") ?: "").split("\n")
            val actIdx = prefs.getInt("tabs_active", 0).coerceIn(0, savedUrls.size - 1)
            restoring = true
            savedUrls.forEachIndexed { idx, u ->
                val wantLoad = idx == actIdx || ka.getOrNull(idx) == "1"
                createTab(u, wantLoad, dk.getOrNull(idx) == "1")
                if (ka.getOrNull(idx) == "1") {
                    val t = tabs[tabs.size - 1]
                    t.keepAlive = true
                    t.titleBtn.text = chipLabel(t)
                    t.web.onResume()
                }
            }
            restoring = false
            switchTab(actIdx.coerceIn(0, tabs.size - 1))
            if (incoming != null) createTab(incoming)
        } else {
            createTab(incoming ?: "https://railway.com/login")
        }
    }

    private fun goBtnSetup(go: () -> Unit) {
        urlBar.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) { go(); urlBar.clearFocus(); true } else false
        }
    }

    private fun incomingUrl(i: Intent?): String? {
        if (i?.action == Intent.ACTION_VIEW) {
            val d: Uri? = i.data
            if (d != null && (d.scheme == "http" || d.scheme == "https")) return d.toString()
        }
        return null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val u = incomingUrl(intent)
        if (u != null) createTab(u)
    }

    private fun showMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, "Tab baru")
        menu.menu.add(0, 2, 0, "Muat ulang")
        menu.menu.add(0, 22, 0, "Download")
        menu.menu.add(0, 3, 0, "Maju →")
        menu.menu.add(0, 4, 0, if (fullscreen) "Keluar layar penuh" else "Layar penuh")
        menu.menu.add(0, 5, 0, "Jadikan browser default")
        menu.menu.add(0, 6, 0, "Beranda (Railway)")
        menu.menu.add(0, 7, 0, "Mode Developer (Eruda): " + if (devMode) "ON" else "OFF")
        menu.menu.add(0, 8, 0, "Jalankan JS / Console")
        menu.menu.add(0, 9, 0, "UserScript")
        menu.menu.add(0, 10, 0, "Mode Desktop (tab ini): " + if (tabs.getOrNull(active)?.desktop == true) "ON" else "OFF")
        menu.menu.add(0, 11, 0, "Lihat Sumber Halaman")
        menu.menu.add(0, 12, 0, "Tema: " + if (lightTheme) "Terang" else "Gelap")
        menu.menu.add(0, 13, 0, "Debug desktop: " + desktopFetchStatus)
        menu.menu.add(0, 14, 0, "Remote Muse: " + if (remoteOn) "ON" else "OFF")
        menu.menu.add(0, 15, 0, "Status remote: " + remoteStatus)
        menu.menu.add(0, 16, 0, "Masukan URL Server Remot")
        menu.menu.add(0, 17, 0, "Buat URL Server Remot")
        menu.menu.add(0, 18, 0, "Interval cek relay: " + pollSeconds() + " detik")
        menu.menu.add(0, 19, 0, "\u2601 Mode Cloud: " + if (cloudOn) "ON" else "OFF")
        menu.menu.add(0, 21, 0, "\u21bb Restart Remote")
        menu.menu.add(0, 20, 0, "Server Cloud (URL Railway)\u2026")
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> createTab("https://www.google.com")
                2 -> if (active >= 0) tabs[active].web.reload()
                3 -> if (active >= 0 && tabs[active].web.canGoForward()) tabs[active].web.goForward()
                4 -> setFullscreen(!fullscreen)
                5 -> requestDefaultBrowser()
                6 -> if (active >= 0) tabs[active].web.loadUrl("https://railway.com/login")
                7 -> {
                    devMode = !devMode
                    prefs.edit().putBoolean("dev_mode", devMode).apply()
                    if (active >= 0) tabs[active].web.reload()
                    Toast.makeText(this, "Mode Developer " + if (devMode) "ON — muat ulang halaman" else "OFF", Toast.LENGTH_SHORT).show()
                }
                8 -> runJsDialog()
                9 -> userScriptDialog()
                13 -> {
                    Toast.makeText(this, desktopFetchStatus, Toast.LENGTH_LONG).show()
                }
                14 -> {
                    if (remoteOn) {
                        stopRemote()
                        prefs.edit().putBoolean("remote_on", false).apply()
                        Toast.makeText(this, "Remote Muse OFF", Toast.LENGTH_SHORT).show()
                    } else {
                        prefs.edit().putBoolean("remote_on", true).apply()
                        startRemote()
                        if (remoteOn) {
                            Toast.makeText(this, "Remote Muse ON", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "Alamat relay masih kosong — daftar dulu lewat menu Buat URL Server Remot, lalu tempel alamatmu di Masukan URL Server Remot", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                15 -> {
                    val beat = prefs.getLong("svc_beat", 0)
                    val okT = prefs.getLong("svc_ok", 0)
                    val nowT = System.currentTimeMillis()
                    val beatTxt = if (beat > 0) ((nowT - beat) / 1000).toString() + " detik lalu" else "belum ada"
                    val okTxt = if (okT > 0) ((nowT - okT) / 1000).toString() + " detik lalu" else "belum pernah"
                    val errT = prefs.getString("svc_err", "") ?: ""
                    val msg = "Detak layanan: " + beatTxt + "\nFetch relay sukses: " + okTxt + "\nDiselamatkan pengawas: " + prefs.getInt("svc_rst", 0) + "x" + (if (errT.isNotEmpty()) "\nError terakhir: " + errT else "") + "\nStatus: " + remoteStatus
                    AlertDialog.Builder(this).setTitle("Status Remote").setMessage(msg).setPositiveButton("OK", null).show()
                }
                21 -> {
                    restartRemote()
                    Toast.makeText(this, "Remote di-restart", Toast.LENGTH_SHORT).show()
                }
                16 -> {
                    showRemoteServerDialog()
                }
                18 -> {
                    showPollIntervalDialog()
                }
                19 -> {
                    if (cloudOn) closeCloud() else openCloud()
                }
                22 -> {
                    showDownloadsPanel()
                }
                20 -> {
                    showCloudServerDialog()
                }
                17 -> {
                    createTab(registerUrl)
                    Toast.makeText(this, "Isi nama -> buat kunci -> salin alamat relay-mu, tempel di Masukan URL Server Remot", Toast.LENGTH_LONG).show()
                }
                10 -> {
                    val t = tabs.getOrNull(active)
                    if (t != null) {
                        t.desktop = !t.desktop
                        if (t.desktop) t.web.clearCache(true)
                        applyUA(t)
                        saveTabs()
                        Toast.makeText(this, "Mode Desktop tab ini " + if (t.desktop) "ON" else "OFF", Toast.LENGTH_SHORT).show()
                    }
                }
                11 -> {
                    val u = if (active >= 0) tabs[active].web.url else null
                    if (u != null && !u.startsWith("view-source:")) createTab("view-source:$u")
                }
                12 -> {
                    lightTheme = !lightTheme
                    prefs.edit().putBoolean("light_theme", lightTheme).apply()
                    applyTheme()
                    Toast.makeText(this, "Tema " + if (lightTheme) "Terang" else "Gelap", Toast.LENGTH_SHORT).show()
                    saveTabs()
                    recreate()
                }
            }
            true
        }
        menu.show()
    }

    // ===== Download: tangkapan dari WebView + panel unduhan =====

    private fun onDownloadStart(tab: Tab, url: String?, userAgent: String?, contentDisposition: String?, mimetype: String?, contentLength: Long) {
        if (url.isNullOrBlank()) return
        val lower = url.lowercase()
        if (lower.startsWith("blob:") || lower.startsWith("data:")) {
            Toast.makeText(this, "Download tipe blob:/data: belum didukung", Toast.LENGTH_LONG).show()
            return
        }
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return
        val guess = try { android.webkit.URLUtil.guessFileName(url, contentDisposition, mimetype) } catch (e: Exception) { null } ?: "download"
        val name = cleanDlFileName(guess, mimetype)
        val cookie = try { CookieManager.getInstance().getCookie(url) } catch (e: Exception) { null }
        val req = DlRequest(url, name, userAgent, cookie, tab.web.url, mimetype, if (contentLength > 0) contentLength else -1)
        // Cek duplikat ala Chrome: nama yang sama sudah ada (atau sedang
        // diunduh) -> tanya dulu, jangan langsung mulai diam-diam.
        val dupMsg = duplicateDlMessage(name)
        if (dupMsg == null) {
            startDlNow(req, name)
        } else {
            AlertDialog.Builder(this)
                .setTitle("File sudah ada")
                .setMessage(dupMsg)
                .setPositiveButton("Download ulang") { _, _ -> startDlNow(req, name) }
                .setNegativeButton("Batal") { _, _ ->
                    Toast.makeText(this, "Download dibatalkan", Toast.LENGTH_SHORT).show()
                }
                .show()
        }
    }

    private fun startDlNow(req: DlRequest, name: String) {
        DownloadHub.enqueue(this, req)
        ensureDownloadService()
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try { requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 7702) } catch (e: Exception) { }
        }
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try { requestPermissions(arrayOf("android.permission.WRITE_EXTERNAL_STORAGE"), 7703) } catch (e: Exception) { }
        }
        Toast.makeText(this, "Download dimulai: " + name, Toast.LENGTH_SHORT).show()
    }

    // Pesan konfirmasi kalau nama berkas sudah dipakai: oleh unduhan yang
    // sedang aktif, atau oleh berkas selesai di folder Download (riwayat
    // aplikasi + MediaStore). null = tidak ada duplikat.
    private fun duplicateDlMessage(name: String): String? {
        val active = synchronized(DownloadHub.entries) {
            DownloadHub.entries.any {
                it.task.fileName == name &&
                    (it.task.state == DlState.QUEUED || it.task.state == DlState.RUNNING || it.task.state == DlState.PAUSED)
            }
        }
        if (active) {
            return "File \"" + name + "\" sedang diunduh. Download ulang? " +
                "Hasilnya akan disimpan sebagai file baru dengan nama bernomor."
        }
        val finished = DownloadHub.history(this).any { it.name == name } ||
            mediaDownloadExists(name) || publicDownloadExists(name)
        if (finished) {
            return "File \"" + name + "\" sudah ada di folder Download. Download ulang? " +
                "Hasilnya akan disimpan sebagai file baru dengan nama bernomor."
        }
        return null
    }

    private fun mediaDownloadExists(name: String): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        return try {
            contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                MediaStore.Downloads.DISPLAY_NAME + " = ?",
                arrayOf(name), null
            )?.use { it.moveToFirst() } ?: false
        } catch (e: Exception) { false }
    }

    private fun publicDownloadExists(name: String): Boolean {
        return try {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            dir != null && java.io.File(dir, name).exists()
        } catch (e: Exception) { false }
    }

    private fun ensureDownloadService() {
        try {
            val i = Intent(this, DownloadService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (e: Exception) { }
    }

    private fun dlBtn(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 12f
        setTextColor(colTextMain)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(colTabOn)
        }
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        setPadding(dp(14), dp(6), dp(14), dp(6))
        setOnClickListener { onClick() }
    }

    private fun LinearLayout.addDlBtn(label: String, onClick: () -> Unit) {
        val b = dlBtn(label, onClick)
        b.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(8) }
        addView(b)
    }

    // Lencana tipe berkas ala halaman unduhan Chrome: kotak rounded berisi
    // label ekstensi, warna per kategori.
    private fun dlIconFor(name: String, mime: String?): Pair<String, Int> {
        val ext = name.substringAfterLast('.', "").lowercase()
        val m = (mime ?: "").lowercase()
        return when {
            ext == "apk" || m == "application/vnd.android.package-archive" ->
                "APK" to Color.rgb(52, 168, 83)
            ext == "pdf" || m == "application/pdf" ->
                "PDF" to Color.rgb(234, 67, 53)
            ext in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp") || m.startsWith("image/") ->
                "IMG" to Color.rgb(161, 66, 244)
            ext in setOf("mp4", "mkv", "avi", "mov", "webm", "3gp") || m.startsWith("video/") ->
                "VID" to Color.rgb(217, 48, 37)
            ext in setOf("mp3", "wav", "ogg", "flac", "m4a", "aac") || m.startsWith("audio/") ->
                "AUD" to Color.rgb(230, 126, 34)
            ext in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz") ->
                "ZIP" to Color.rgb(121, 85, 72)
            ext.isNotEmpty() -> ext.uppercase().take(4) to Color.rgb(128, 134, 139)
            else -> "FILE" to Color.rgb(128, 134, 139)
        }
    }

    private fun dlIconChip(name: String, mime: String?): TextView {
        val (label, color) = dlIconFor(name, mime)
        return TextView(this).apply {
            text = label
            textSize = 10f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(color)
            }
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
        }
    }

    // Kartu unduhan: permukaan rounded mengikuti tema terang/gelap aplikasi.
    private fun dlCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(colPill)
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(12), dp(6), dp(12), dp(6)) }
    }

    // Kolom teks kartu: nama berkas tebal satu baris + baris status redup.
    private fun dlCardTexts(name: String, status: String): LinearLayout {
        val mid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(12) }
        }
        mid.addView(TextView(this).apply {
            text = name
            setTextColor(colTextMain)
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        mid.addView(TextView(this).apply {
            text = status
            setTextColor(colTextDim)
            textSize = 12f
        })
        return mid
    }

    private fun dlInfoText(t: DownloadTask): String {
        val dl = fmtDlBytes(t.downloadedBytes())
        val tot = if (t.totalBytes > 0) fmtDlBytes(t.totalBytes) else "?"
        return when (t.state) {
            DlState.QUEUED -> "Menunggu antrean…"
            DlState.RUNNING -> {
                val thr = if (t.singleMode) "1 thread (mode tunggal)"
                    else t.threadLimit.toString() + " thread" + (if (t.fellBack) " (fallback)" else "")
                dl + " / " + tot + " • " + fmtDlBytes(t.speedBps()) + "/dtk • " + thr
            }
            DlState.PAUSED -> "Jeda • " + dl + " / " + tot
            DlState.DONE -> tot + " • Selesai"
            DlState.FAILED -> "Gagal: " + (t.error ?: "")
            DlState.CANCELLED -> "Dibatalkan"
        }
    }

    // Panel unduhan layar penuh ala halaman unduhan Chrome: header judul +
    // tombol tutup, daftar kartu di bawahnya, tetap segar tiap 700 ms.
    private fun showDownloadsPanel() {
        DownloadHub.restore(this)
        val dlg = Dialog(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colBar)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(8), dp(14))
        }
        header.addView(TextView(this).apply {
            text = "Download"
            setTextColor(colTextMain)
            textSize = 19f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        })
        header.addView(Button(this).apply {
            text = "✕"
            textSize = 16f
            setTextColor(colTextMain)
            setBackgroundColor(Color.TRANSPARENT)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { dlg.dismiss() }
        })
        root.addView(header)
        root.addView(View(this).apply {
            setBackgroundColor(colPill)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1
            )
        })
        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(12))
        }
        val scroll = ScrollView(this).apply {
            addView(listBox)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(scroll)
        dlg.setContentView(root)
        dlg.window?.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT
        )
        dlg.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(colBar))
        val handler = Handler(Looper.getMainLooper())
        val render = object : Runnable {
            override fun run() {
                renderDlRows(listBox)
                if (dlg.isShowing) handler.postDelayed(this, 700)
            }
        }
        dlg.setOnShowListener { handler.post(render) }
        dlg.setOnDismissListener { handler.removeCallbacks(render) }
        dlg.show()
    }

    private fun renderDlRows(root: LinearLayout) {
        root.removeAllViews()
        val list = synchronized(DownloadHub.entries) { DownloadHub.entries.toList() }
        val liveUris = list.mapNotNull { it.publishedUri }.filter { it.isNotBlank() }.toSet()
        val hist = DownloadHub.history(this).filter { it.uri.isBlank() || it.uri !in liveUris }
        if (list.isEmpty() && hist.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(24), dp(56), dp(24), 0)
            }
            empty.addView(TextView(this).apply {
                text = "⇩"
                textSize = 40f
                setTextColor(colTextDim)
                gravity = Gravity.CENTER
            })
            empty.addView(TextView(this).apply {
                text = "Belum ada download"
                textSize = 14f
                setTextColor(colTextDim)
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, 0)
            })
            root.addView(empty)
            return
        }
        // Unduhan aktif di atas; yang sudah selesai di bawahnya, terbaru dulu.
        val active = list.filter { it.task.state != DlState.DONE && it.task.state != DlState.CANCELLED }
        val finished = list.filter { it.task.state == DlState.DONE || it.task.state == DlState.CANCELLED }
        for (e in active) addDlRow(root, e)
        for (e in finished) addDlRow(root, e)
        for (h in hist) addDlHistoryRow(root, h)
    }

    private fun addDlRow(root: LinearLayout, e: DlEntry) {
        val t = e.task
        var infoTxt = dlInfoText(t)
        if (t.state == DlState.DONE && !e.savedLabel.isNullOrBlank()) infoTxt += "\n" + e.savedLabel
        if (!e.note.isNullOrBlank()) infoTxt += "\n" + e.note
        val card = dlCard()
        card.addView(dlIconChip(t.fileName, t.contentType ?: t.request.mimeType))
        val mid = dlCardTexts(t.fileName, infoTxt)
        if (t.state == DlState.RUNNING || t.state == DlState.PAUSED || t.state == DlState.QUEUED) {
            val pct = t.progressPct()
            mid.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = if (pct >= 0) pct else 0
                isIndeterminate = pct < 0 && t.state == DlState.RUNNING
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(6)
                ).apply { topMargin = dp(8) }
            })
        }
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        when (t.state) {
            DlState.RUNNING -> {
                btnRow.addDlBtn("Jeda") { t.pause() }
                btnRow.addDlBtn("Batal") { t.cancel() }
            }
            DlState.QUEUED -> {
                btnRow.addDlBtn("Batal") { t.cancel() }
            }
            DlState.PAUSED, DlState.FAILED -> {
                btnRow.addDlBtn("Lanjut") {
                    try { t.request.cookie = CookieManager.getInstance().getCookie(t.request.url) } catch (ex: Exception) { }
                    t.requeue()
                    DownloadHub.pump(this)
                    ensureDownloadService()
                }
                btnRow.addDlBtn("Hapus") { t.deleteFilesOnly(); DownloadHub.removeEntry(e) }
            }
            DlState.DONE -> {
                btnRow.addDlBtn("Buka") { openDlEntry(e) }
                btnRow.addDlBtn("Hapus") { deleteDlEntry(e) }
            }
            DlState.CANCELLED -> {
                btnRow.addDlBtn("Hapus") { DownloadHub.removeEntry(e) }
            }
        }
        if (btnRow.childCount > 0) mid.addView(btnRow)
        card.addView(mid)
        root.addView(card)
    }

    private fun addDlHistoryRow(root: LinearLayout, h: DlHistoryItem) {
        val card = dlCard()
        card.addView(dlIconChip(h.name, null))
        val mid = dlCardTexts(h.name, fmtDlBytes(h.size) + " • Selesai" + "\n" + h.label)
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        btnRow.addDlBtn("Buka") { openDlHistory(h) }
        btnRow.addDlBtn("Hapus") { deleteDlHistory(h) }
        mid.addView(btnRow)
        card.addView(mid)
        root.addView(card)
    }

    private fun openDlEntry(e: DlEntry) {
        val uriStr = e.publishedUri
        if (!uriStr.isNullOrBlank()) {
            try {
                val mime = e.task.contentType
                    ?: e.task.request.mimeType
                    ?: android.webkit.MimeTypeMap.getSingleton()
                        .getMimeTypeFromExtension(e.task.fileName.substringAfterLast('.', "").lowercase())
                    ?: "*/*"
                val i = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(uriStr), mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(i)
                return
            } catch (ex: Exception) { }
        }
        Toast.makeText(this, "Tersimpan di: " + (e.savedFilePath ?: e.savedLabel ?: "folder Download"), Toast.LENGTH_LONG).show()
    }

    private fun deleteDlEntry(e: DlEntry) {
        try {
            if (!e.publishedUri.isNullOrBlank()) contentResolver.delete(Uri.parse(e.publishedUri), null, null)
        } catch (ex: Exception) { }
        try {
            if (!e.savedFilePath.isNullOrBlank()) java.io.File(e.savedFilePath!!).delete()
        } catch (ex: Exception) { }
        for (item in DownloadHub.history(this)) {
            if ((e.publishedUri != null && item.uri == e.publishedUri) ||
                (e.savedFilePath != null && item.path == e.savedFilePath)
            ) DownloadHub.removeHistory(this, item)
        }
        DownloadHub.removeEntry(e)
    }

    private fun openDlHistory(h: DlHistoryItem) {
        if (h.uri.isNotBlank()) {
            try {
                val mime = android.webkit.MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(h.name.substringAfterLast('.', "").lowercase()) ?: "*/*"
                val i = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(h.uri), mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(i)
                return
            } catch (ex: Exception) { }
        }
        Toast.makeText(this, "Tersimpan di: " + h.label, Toast.LENGTH_LONG).show()
    }

    private fun deleteDlHistory(h: DlHistoryItem) {
        try { if (h.uri.isNotBlank()) contentResolver.delete(Uri.parse(h.uri), null, null) } catch (ex: Exception) { }
        try { if (h.path.isNotBlank()) java.io.File(h.path).delete() } catch (ex: Exception) { }
        DownloadHub.removeHistory(this, h)
    }

    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        val vis = if (on) View.GONE else View.VISIBLE
        topBar.visibility = vis
        stripRow.visibility = vis
        exitFsBtn.visibility = if (on) View.VISIBLE else View.GONE
        window.decorView.systemUiVisibility = if (on)
            (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        else View.SYSTEM_UI_FLAG_VISIBLE
        if (!on) applyBarIconColors()
    }

    private fun requestDefaultBrowser() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = getSystemService(Context.ROLE_SERVICE) as RoleManager
                if (rm.isRoleAvailable(RoleManager.ROLE_BROWSER) && !rm.isRoleHeld(RoleManager.ROLE_BROWSER)) {
                    @Suppress("DEPRECATION")
                    startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER), 77)
                    return
                }
            }
            startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        } catch (e: Exception) {
            Toast.makeText(this, "Buka Setelan HP → Aplikasi default → Browser", Toast.LENGTH_LONG).show()
        }
    }

    // Link skema aplikasi (whatsapp://, tg://, tel:, intent://, dst.) dilempar
    // ke aplikasi pemiliknya. Return true = sudah ditangani, WebView jangan load.
    private fun openExternalUrl(web: WebView?, url: String): Boolean {
        val lower = url.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://") ||
            lower.startsWith("about:") || lower.startsWith("data:") ||
            lower.startsWith("blob:") || lower.startsWith("javascript:") ||
            lower.startsWith("file:")
        ) return false
        try {
            if (lower.startsWith("intent://") || lower.startsWith("intent:")) {
                val intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                intent.addCategory(Intent.CATEGORY_BROWSABLE)
                intent.component = null
                intent.selector = null
                try {
                    startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    val fallback = intent.getStringExtra("browser_fallback_url")
                    if (!fallback.isNullOrEmpty()) web?.loadUrl(fallback)
                    else Toast.makeText(this, "Nggak ada aplikasi buat buka link ini", Toast.LENGTH_SHORT).show()
                }
                return true
            }
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            intent.addCategory(Intent.CATEGORY_BROWSABLE)
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Nggak ada aplikasi buat buka link ini", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Link gagal dibuka: " + (e.message ?: "").take(40), Toast.LENGTH_SHORT).show()
        }
        return true
    }

    private fun wireWeb(tab: Tab) {
        val web = tab.web
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.settings.apply {
            javaScriptEnabled = true
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            domStorageEnabled = true
            databaseEnabled = true
            // Upload berkas: hasil pemilih disalin ke berkas temp lokal dan
            // diserahkan sebagai file:// — renderer WebView wajib boleh
            // membaca berkas & konten lokal supaya berkasnya benar-benar
            // terkirim (default-nya tidak dijamin di targetSdk 34).
            allowFileAccess = true
            allowContentAccess = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = if (tab.desktop) desktopUA else chromeUA
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString() ?: return false
                if (request.isForMainFrame == false) return false
                return openExternalUrl(view, u)
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (url == null) return false
                return openExternalUrl(view, url)
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (!tab.desktop || request == null || !request.isForMainFrame) return null
                if (request.method != "GET") return null
                val u = request.url?.toString() ?: return null
                if (!u.startsWith("http")) return null
                return try {
                    fetchDesktopHtml(u, request.requestHeaders)
                } catch (e: Exception) {
                    desktopFetchStatus = "fetch: error " + e.javaClass.simpleName + " " + (e.message ?: "").take(40)
                    null
                }
            }

            override fun onPageStarted(view: WebView?, u: String?, favicon: Bitmap?) {
                if (u != null && u != "about:blank") { tab.pendingUrl = u; saveTabs() }
                if (tabs.getOrNull(active)?.web == view) {
                    if (u != null) urlBar.setText(u)
                    progress.visibility = View.VISIBLE
                }
            }
            override fun onPageFinished(view: WebView?, u: String?) {
                if (tabs.getOrNull(active)?.web == view) progress.visibility = View.GONE
                if (u != null) recordHistory(u, view?.title ?: tab.title)
                if (view != null && u != null) injectHelpers(view, u)
                if (view != null && tab.desktop) forceDesktopViewport(view)
                captureThumb(tab)
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                if (resultMsg == null) return false
                // WebView popup diserahkan POLOS ke Chromium: jangan loadUrl
                // apa pun dulu \u2014 loadUrl("about:blank") membatalkan navigasi
                // popup sehingga tab nyangkut kosong. Chromium yang
                // menavigasikan WebView ini ke URL yang diklik.
                val hitUrl = try { view?.hitTestResult?.extra } catch (e: Exception) { null }
                val srcIdx = tabs.indexOfFirst { it.web == view }
                val newTab = createTab("", loadNow = false,
                    insertAt = if (srcIdx >= 0) srcIdx + 1 else -1,
                    openerTab = tabs.getOrNull(srcIdx))
                newTab.loaded = true
                val transport = resultMsg.obj as WebView.WebViewTransport
                transport.webView = newTab.web
                resultMsg.sendToTarget()
                // Anjing penjaga: makin banyak tab, makin lama kerjaan sebelum
                // serah-terima, dan navigasi popup bisa kalah balapan lalu
                // nyangkut di about:blank. Kalau 1,5 detik tab masih kosong
                // dan URL kliknya ketahuan, muat paksa URL itu.
                if (!hitUrl.isNullOrBlank() && (hitUrl.startsWith("http://") || hitUrl.startsWith("https://"))) {
                    Handler(Looper.getMainLooper()).postDelayed({
                        val cur = newTab.web.url
                        if (cur.isNullOrBlank() || cur == "about:blank") newTab.web.loadUrl(hitUrl)
                    }, 1500)
                }
                return true
            }
            override fun onCloseWindow(window: WebView?) {
                val idx = tabs.indexOfFirst { it.web == window }
                if (idx >= 0) closeTab(idx)
            }
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (tabs.getOrNull(active)?.web == view) progress.progress = newProgress
            }
            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) {
                    tab.title = title
                    tab.titleBtn.text = chipLabel(tab)
                }
            }
            override fun onShowFileChooser(webView: WebView?, filePathCallback: ValueCallback<Array<Uri>>?, fileChooserParams: WebChromeClient.FileChooserParams?): Boolean {
                if (filePathCallback == null || fileChooserParams == null) return false
                openFileChooser(filePathCallback, fileChooserParams)
                return true
            }
        }
        web.setDownloadListener { dlUrl, dlUa, dlDisp, dlMime, dlLen ->
            onDownloadStart(tab, dlUrl, dlUa, dlDisp, dlMime, dlLen)
        }
        web.setOnTouchListener { v, ev -> handlePull(v as WebView, ev); false }
    }

    // ================= UPLOAD BERKAS (<input type=file>) =================
    // WebView tidak menyediakan pemilih berkas bawaan: tanpa
    // onShowFileChooser, tombol upload di SEMUA situs mati total (bug
    // v1.57 ke bawah). Di sini callback halaman disimpan, pemilih berkas
    // sistem (SAF — tanpa izin penyimpanan) diluncurkan lewat
    // startActivityForResult (proyek ini tanpa androidx, jadi bukan
    // ActivityResultLauncher), dan hasilnya diserahkan balik ke halaman.
    // Bonus kamera: ACTION_IMAGE_CAPTURE dengan output ke entri MediaStore
    // — tanpa FileProvider dan tanpa izin CAMERA, aplikasi kameralah yang
    // menulis berkasnya (berlaku API 26+).
    // v1.59: URI hasil pemilih TIDAK diserahkan mentah-mentah lagi. Izin
    // baca SAF menempel ke proses aplikasi, sedangkan renderer WebView
    // proses terpisah — di HyperOS URI content:// itu tidak bisa dibuka
    // renderer, jadi halaman menerima berkas kosong dan upload diam-diam
    // gagal (bug v1.58: "filenya gk ke kirim"). Sekarang aplikasi menyalin
    // byte-nya ke cacheDir/d2b-uploads/ dan menyerahkan file:// -nya.
    // v1.60 (DIAGNOSTIK sementara): di HP pengguna (v1.59) pemilih kebuka,
    // foto dipilih, tapi TIDAK terjadi apa-apa — toast "Berkas dipilih"
    // pun tidak pernah muncul, jadi hasil mati SEBELUM penyerahan. Semua
    // cabang mati di jalur lama diam seribu bahasa (callback null -> return
    // tanpa jejak; parseResult kosong -> dianggap batal). v1.60 memasang
    // toast + Log.d("D2BUP") di SETIAP cabang dan ekstraksi manual cadangan
    // (clipData / data.data / EXTRA_STREAM) di onActivityResult.
    private fun dbgUp(msg: String) {
        try { android.util.Log.d("D2BUP", msg) } catch (e: Exception) { }
        try { Toast.makeText(this, "DBG UP: " + msg, Toast.LENGTH_LONG).show() } catch (e: Exception) { }
    }

    private fun openFileChooser(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams) {
        upDbgSeq++
        val dbgAccepts = try { params.acceptTypes?.joinToString(",") ?: "" } catch (e: Exception) { "?" }
        dbgUp("chooser dibuka ke-" + upDbgSeq + ", accept=" + dbgAccepts +
            " mode=" + params.mode +
            " pending=" + (if (fileChooserCallback != null) "YA" else "tidak"))
        // Callback lama yang belum terjawab dibatalkan dulu supaya halaman
        // tidak menggantung menunggu selamanya.
        try { fileChooserCallback?.onReceiveValue(null) } catch (e: Exception) { }
        fileChooserCallback = callback
        pendingCaptureUri = null
        cleanupStaleUploads()

        val picker: Intent = try {
            params.createIntent()
        } catch (e: Exception) {
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
        }
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
            picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        // Opsi kamera ditawarkan saat situs memang meminta capture, atau
        // tipe yang diterima memang gambar / bebas.
        val accepts = try { params.acceptTypes?.toList() ?: emptyList() } catch (e: Exception) { emptyList() }
        val wantsImage = params.isCaptureEnabled || accepts.isEmpty() ||
            accepts.any { it.contains("image") || it == "*/*" || it.isBlank() }
        var cameraIntent: Intent? = null
        if (wantsImage) {
            try {
                val uri = makeCaptureUri()
                if (uri != null) {
                    val ci = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                    ci.putExtra(MediaStore.EXTRA_OUTPUT, uri)
                    ci.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (ci.resolveActivity(packageManager) != null) {
                        cameraIntent = ci
                        pendingCaptureUri = uri
                    } else {
                        try { contentResolver.delete(uri, null, null) } catch (e: Exception) { }
                    }
                }
            } catch (e: Exception) { cameraIntent = null; pendingCaptureUri = null }
        }

        try {
            val chooser = Intent.createChooser(picker, "Pilih berkas")
            if (cameraIntent != null) {
                chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cameraIntent))
            }
            @Suppress("DEPRECATION")
            startActivityForResult(chooser, REQ_FILE_CHOOSER)
        } catch (e: Exception) {
            // Tidak ada aplikasi pemilih/kamera sama sekali: jawab null
            // supaya halaman tahu upload dibatalkan, jangan menggantung.
            try { callback.onReceiveValue(null) } catch (e2: Exception) { }
            if (fileChooserCallback === callback) fileChooserCallback = null
            pendingCaptureUri = null
            Toast.makeText(this, "Tidak ada aplikasi pemilih berkas", Toast.LENGTH_LONG).show()
        }
    }

    private fun makeCaptureUri(): Uri? {
        val values = ContentValues()
        values.put(MediaStore.Images.Media.DISPLAY_NAME, "d2b-" + System.currentTimeMillis() + ".jpg")
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES)
        }
        return try {
            contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        } catch (e: Exception) { null }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_FILE_CHOOSER) return
        // Diagnostik v1.60: potret isi hasil MENTAH dulu, sebelum cabang
        // mana pun — versi lama mati diam-diam di tiga tempat (callback
        // null, parseResult kosong, dianggap batal) tanpa jejak sama sekali.
        val clipCount = try { data?.clipData?.itemCount ?: 0 } catch (e: Exception) { -1 }
        val hasDataUri = data?.data != null
        val cb = fileChooserCallback
        if (cb == null) {
            dbgUp("cb null! code=" + resultCode +
                " data=" + (if (data != null) "ada" else "null") +
                " clip=" + clipCount + " dataUri=" + (if (hasDataUri) "ada" else "null") +
                " buka ke-" + upDbgSeq)
            return
        }
        fileChooserCallback = null
        val captureUri = pendingCaptureUri
        pendingCaptureUri = null
        var results: Array<Uri>? = null
        var parseCount = -1
        var manualCount = -1
        if (resultCode == RESULT_OK) {
            // parseResult menangani pilihan tunggal (data.data) maupun
            // banyak berkas (data.clipData) dari pemilih SAF.
            results = try {
                WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            } catch (e: Exception) { null }
            parseCount = results?.size ?: 0
            if ((results == null || results.isEmpty()) && data != null) {
                // parseResult CUMA membaca data.data + clipData. Sebagian
                // pemilih (galeri OEM, Google Photos mode picker) menyerahkan
                // hasil lewat EXTRA_STREAM — ekstrak manual dulu sebelum
                // berani bilang ini batal (tambahan v1.60).
                val manual = extractResultUrisManual(data)
                manualCount = manual.size
                if (manual.isNotEmpty()) results = manual
            }
            if (results == null && captureUri != null && data?.data == null && data?.clipData == null) {
                // Kamera menulis langsung ke EXTRA_OUTPUT: data kosong,
                // hasilnya adalah URI capture yang disiapkan sebelumnya.
                results = arrayOf(captureUri)
            }
        }
        val picked = results
        if (picked == null || picked.isEmpty()) {
            dbgUp("hasil kosong (dianggap batal) code=" + resultCode +
                " data=" + (if (data != null) "ada" else "null") +
                " clip=" + clipCount + " dataUri=" + (if (hasDataUri) "ada" else "null") +
                " parse=" + parseCount + " manual=" + manualCount + " cb=ok")
            if (captureUri != null) {
                // Dibatalkan: buang entri MediaStore kosong supaya galeri
                // tidak kotor.
                try { contentResolver.delete(captureUri, null, null) } catch (e: Exception) { }
            }
            try { cb.onReceiveValue(null) } catch (e: Exception) { }
            return
        }
        dbgUp("code=" + resultCode +
            " data=" + (if (data != null) "ada" else "null") +
            " clip=" + clipCount +
            " dataUri=" + (if (hasDataUri) "ada" else "null") +
            " parse=" + parseCount + " manual=" + manualCount +
            " final=" + picked.size + " cb=ok")
        if (captureUri != null && !picked.contains(captureUri)) {
            // Yang dipilih berkas lain, bukan jepretan kamera: buang entri
            // MediaStore kosong yang sempat disiapkan.
            try { contentResolver.delete(captureUri, null, null) } catch (e: Exception) { }
        }
        // Jangan serahkan URI SAF mentah — salin dulu ke berkas temp yang
        // pasti bisa dibaca renderer WebView (lihat deliverUploadResults).
        deliverUploadResults(cb, picked)
    }

    // Ekstraksi manual URI dari Intent hasil pemilih (cadangan parseResult,
    // v1.60). Urutan: (a) semua item clipData, (b) data.data,
    // (c) EXTRA_STREAM tunggal, (d) EXTRA_STREAM daftar. Array kosong
    // berarti memang tidak ada URI di Intent itu dengan cara apa pun.
    private fun extractResultUrisManual(data: Intent): Array<Uri> {
        val out = ArrayList<Uri>()
        try {
            val cd = data.clipData
            if (cd != null) {
                for (i in 0 until cd.itemCount) {
                    val u = try { cd.getItemAt(i).uri } catch (e: Exception) { null }
                    if (u != null) out.add(u)
                }
            }
        } catch (e: Exception) { }
        if (out.isNotEmpty()) return out.toTypedArray()
        val single = data.data
        if (single != null) {
            out.add(single)
            return out.toTypedArray()
        }
        try {
            @Suppress("DEPRECATION")
            val s = data.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            if (s != null) out.add(s)
        } catch (e: Exception) { }
        if (out.isNotEmpty()) return out.toTypedArray()
        try {
            @Suppress("DEPRECATION")
            val list = data.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
            if (list != null) {
                for (u in list) {
                    @Suppress("UNCHECKED_CAST")
                    val uu = u as? Uri
                    if (uu != null) out.add(uu)
                }
            }
        } catch (e: Exception) { }
        return out.toTypedArray()
    }

    private data class UploadInfo(val name: String, val size: Long, val mime: String?)

    // Nama tampil + ukuran + MIME dari metadata penyedia konten. Untuk
    // file:// dibaca langsung dari berkasnya.
    private fun queryUploadInfo(uri: Uri): UploadInfo {
        if (uri.scheme == "file") {
            val f = java.io.File(uri.path ?: "")
            return UploadInfo(f.name, if (f.exists()) f.length() else -1L, null)
        }
        var name = ""
        var size = -1L
        try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni) ?: ""
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                }
            }
        } catch (e: Exception) { }
        if (name.isBlank()) name = uri.lastPathSegment ?: ""
        val mime = try { contentResolver.getType(uri) } catch (e: Exception) { null }
        return UploadInfo(name, size, mime)
    }

    // Salin satu URI ke cacheDir/d2b-uploads/<unik>-<nama bersih>.
    // Mengembalikan (URI file://, byte tersalin), atau null kalau berkas
    // terlalu besar untuk disalin / aliran tidak bisa dibuka / salinan
    // janggal — pemanggil lalu menyerahkan URI aslinya apa adanya.
    private fun copyUploadToTemp(uri: Uri, info: UploadInfo, idx: Int): Pair<Uri, Long>? {
        if (uri.scheme == "file") {
            val f = java.io.File(uri.path ?: "")
            return if (f.exists()) Pair(uri, f.length()) else null
        }
        if (info.size > UPLOAD_COPY_MAX_BYTES) return null
        return try {
            val dir = java.io.File(cacheDir, "d2b-uploads")
            if (!dir.exists()) dir.mkdirs()
            val safeName = sanitizeUploadName(info.name, info.mime)
            val outFile = java.io.File(dir, System.currentTimeMillis().toString() + "-" + idx + "-" + safeName)
            val ins = contentResolver.openInputStream(uri) ?: return null
            val copied = ins.use { input ->
                java.io.FileOutputStream(outFile).use { out -> copyStreamBytes(input, out) }
            }
            if (copied <= 0L && info.size > 0L) {
                try { outFile.delete() } catch (e: Exception) { }
                return null
            }
            Pair(Uri.fromFile(outFile), copied)
        } catch (e: Exception) { null }
    }

    // Serahkan hasil pemilih ke halaman: setiap content:// disalin dulu ke
    // berkas temp (di benang latar, callback dijawab tepat sekali lewat
    // runOnUiThread), file:// diserahkan langsung. Sesudah penyerahan,
    // Toast menegaskan berkas yang dipilih BESERTA ukurannya — bukti di
    // layar bahwa aplikasi benar-benar memegang berkasnya; kalau situs
    // tetap menolak sesudah ini, masalahnya di sisi situs.
    private fun deliverUploadResults(cb: ValueCallback<Array<Uri>>, picked: Array<Uri>) {
        val infos = picked.map { queryUploadInfo(it) }
        if (picked.all { it.scheme == "file" }) {
            try { cb.onReceiveValue(picked) } catch (e: Exception) { }
            toastUploadPicked(infos.map { Pair(it.name, it.size) })
            return
        }
        val delivered = java.util.concurrent.atomic.AtomicBoolean(false)
        Thread {
            val finalUris = arrayOfNulls<Uri>(picked.size)
            val shown = arrayOfNulls<Pair<String, Long>>(picked.size)
            for (i in picked.indices) {
                val cp = copyUploadToTemp(picked[i], infos[i], i)
                if (cp != null) {
                    finalUris[i] = cp.first
                    shown[i] = Pair(infos[i].name, cp.second)
                } else {
                    // Salinan gagal / terlalu besar: serahkan URI asli.
                    finalUris[i] = picked[i]
                    shown[i] = Pair(infos[i].name, infos[i].size)
                }
            }
            if (delivered.compareAndSet(false, true)) {
                runOnUiThread {
                    @Suppress("UNCHECKED_CAST")
                    try { cb.onReceiveValue(finalUris as Array<Uri>) } catch (e: Exception) { }
                    val entries = shown.filterNotNull()
                    toastUploadPicked(entries)
                }
            }
        }.start()
    }

    private fun toastUploadPicked(entries: List<Pair<String, Long>>) {
        if (entries.isEmpty()) return
        val msg = if (entries.size == 1) {
            "Berkas dipilih: " + entries[0].first + " (" + fmtDlBytes(entries[0].second) + ")"
        } else {
            entries.size.toString() + " berkas dipilih"
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    // Berkas temp upload yang umurnya lewat 24 jam dibersihkan (dipanggil
    // tiap pemilih berkas dibuka) supaya cache tidak membengkak.
    private fun cleanupStaleUploads() {
        try {
            val dir = java.io.File(cacheDir, "d2b-uploads")
            val files = dir.listFiles() ?: return
            val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
            for (f in files) {
                if (f.isFile && f.lastModified() < cutoff) {
                    try { f.delete() } catch (e: Exception) { }
                }
            }
        } catch (e: Exception) { }
    }

    private fun submitUrlBar() {
        var u = urlBar.text.toString().trim()
        if (u.isEmpty() || active < 0) return
        hideSuggest()
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            u = if (u.contains(".") && !u.contains(" ")) "https://$u"
                else { recordSearch(u); "https://www.google.com/search?q=" + java.net.URLEncoder.encode(u, "UTF-8") }
        }
        tabs[active].web.loadUrl(u)
    }

    private fun recordSearch(q: String) {
        val t = q.trim()
        if (t.isEmpty() || !::prefs.isInitialized) return
        searchList.removeAll { it.equals(t, true) }
        searchList.add(0, t)
        while (searchList.size > 100) searchList.removeAt(searchList.size - 1)
        prefs.edit().putString("searches_v1", searchList.joinToString("\n")).apply()
    }

    private fun recordHistory(url: String, title: String) {
        if (!url.startsWith("http") || !::prefs.isInitialized) return
        if (url.contains("google.com/search")) {
            try {
                val q = Uri.parse(url).getQueryParameter("q")
                if (!q.isNullOrBlank()) recordSearch(q)
            } catch (e: Exception) { }
            return
        }
        val cleanTitle = title.replace(Regex("[\n\u0001]"), " ").trim()
        val now = System.currentTimeMillis()
        val ex = histList.firstOrNull { it.url == url }
        if (ex != null) {
            ex.visits++
            ex.last = now
            if (cleanTitle.isNotBlank()) ex.title = cleanTitle
            histList.remove(ex)
            histList.add(0, ex)
        } else {
            histList.add(0, HistEntry(url, cleanTitle, 1, now))
        }
        while (histList.size > 300) histList.removeAt(histList.size - 1)
        saveHistory()
    }

    private fun saveHistory() {
        val sb = StringBuilder()
        for (h in histList) sb.append(h.url).append('\u0001').append(h.title).append('\u0001').append(h.visits).append('\u0001').append(h.last).append('\n')
        prefs.edit().putString("history_v1", sb.toString()).apply()
    }

    private fun loadHistory() {
        val raw = prefs.getString("history_v1", "") ?: ""
        histList.clear()
        for (ln in raw.split("\n")) {
            val p = ln.split('\u0001')
            if (p.size == 4) histList.add(HistEntry(p[0], p[1], p[2].toIntOrNull() ?: 1, p[3].toLongOrNull() ?: 0))
        }
        val rawS = prefs.getString("searches_v1", "") ?: ""
        searchList.clear()
        searchList.addAll(rawS.split("\n").filter { it.isNotBlank() })
    }

    private fun hideSuggest() {
        if (::suggestBox.isInitialized) suggestBox.visibility = View.GONE
    }

    private fun suggestRow(main: String, sub: String, longAct: (() -> Unit)? = null, act: () -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.VERTICAL
        row.setPadding(dp(16), dp(9), dp(16), dp(9))
        row.isClickable = true
        val t1 = TextView(this)
        t1.text = main
        t1.setTextColor(colTextMain)
        t1.textSize = 14f
        t1.setSingleLine(true)
        t1.ellipsize = android.text.TextUtils.TruncateAt.END
        val t2 = TextView(this)
        t2.text = sub
        t2.setTextColor(colTextDim)
        t2.textSize = 12f
        t2.setSingleLine(true)
        t2.ellipsize = android.text.TextUtils.TruncateAt.END
        row.addView(t1)
        row.addView(t2)
        row.setOnClickListener { act() }
        if (longAct != null) row.setOnLongClickListener { longAct(); true }
        return row
    }

    private fun refreshSuggestions() {
        if (!::suggestBox.isInitialized) return
        if (!urlBar.hasFocus()) { hideSuggest(); return }
        val q = urlBar.text.toString().trim()
        if (q.isEmpty()) { hideSuggest(); return }
        val ql = q.lowercase()
        suggestList.removeAllViews()
        var count = 0
        if (!q.startsWith("http")) {
            suggestList.addView(suggestRow("\uD83D\uDD0D " + q, "Telusuri di Google") {
                urlBar.setText(q)
                submitUrlBar()
                urlBar.clearFocus()
            })
            count++
        }
        val matches = histList
            .filter { it.url.lowercase().contains(ql) || it.title.lowercase().contains(ql) }
            .sortedByDescending { it.visits }
        for (h in matches) {
            if (count >= 300) break
            val u = h.url
            suggestList.addView(suggestRow(if (h.title.isNotBlank()) h.title else u, u, { confirmDeleteHistory(h) }) {
                hideSuggest()
                urlBar.clearFocus()
                if (active >= 0) tabs[active].web.loadUrl(u)
            })
            count++
        }
        for (s in searchList) {
            if (count >= 300) break
            if (s.equals(q, true)) continue
            if (!s.lowercase().contains(ql)) continue
            val sq = s
            suggestList.addView(suggestRow("\uD83D\uDD0D " + sq, "Penelusuran sebelumnya", { confirmDeleteSearch(sq) }) {
                urlBar.setText(sq)
                submitUrlBar()
                urlBar.clearFocus()
            })
            count++
        }
        suggestBox.visibility = if (count > 0) View.VISIBLE else View.GONE
    }

    private fun confirmDeleteHistory(h: HistEntry) {
        AlertDialog.Builder(this)
            .setTitle(if (h.title.isNotBlank()) h.title else h.url)
            .setItems(arrayOf("Hapus dari riwayat", "Hapus SEMUA riwayat")) { _, which ->
                if (which == 0) {
                    histList.remove(h)
                    saveHistory()
                    refreshSuggestions()
                    Toast.makeText(this, "Dihapus dari riwayat", Toast.LENGTH_SHORT).show()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Hapus semua riwayat?")
                        .setMessage("Semua riwayat kunjungan dan pencarian bakal dibersihkan.")
                        .setPositiveButton("Hapus semua") { _, _ ->
                            histList.clear()
                            searchList.clear()
                            saveHistory()
                            prefs.edit().putString("searches_v1", "").apply()
                            refreshSuggestions()
                        }
                        .setNegativeButton("Batal", null)
                        .show()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmDeleteSearch(s: String) {
        AlertDialog.Builder(this)
            .setTitle(s)
            .setItems(arrayOf("Hapus dari riwayat pencarian")) { _, _ ->
                searchList.removeAll { it.equals(s, true) }
                prefs.edit().putString("searches_v1", searchList.joinToString("\n")).apply()
                refreshSuggestions()
                Toast.makeText(this, "Dihapus dari riwayat", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun createTab(url: String, loadNow: Boolean = true, desktop: Boolean = false, insertAt: Int = -1, openerTab: Tab? = null): Tab {
        val web = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            visibility = View.GONE
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(1), dp(1), dp(1))
        }
        val titleBtn = Button(this).apply {
            text = "Tab baru"
            setTextColor(colTextMain)
            setBackgroundColor(Color.TRANSPARENT)
            textSize = 11f
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(2), dp(3), dp(2), dp(3))
        }
        val closeBtn = Button(this).apply {
            text = "✕"
            setTextColor(colTextDim)
            setBackgroundColor(Color.TRANSPARENT)
            textSize = 11f
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(4), dp(3), dp(4), dp(3))
        }
        box.addView(titleBtn); box.addView(closeBtn)
        val tab = Tab(web, box, titleBtn)
        tab.desktop = desktop
        tab.pendingUrl = url
        tab.opener = openerTab
        val pos = if (insertAt >= 0 && insertAt <= tabs.size) insertAt else tabs.size
        tabs.add(pos, tab)
        container.addView(web, minOf(pos, container.childCount))
        tabStrip.addView(box, minOf(pos, tabStrip.childCount))

        wireWeb(tab)
        titleBtn.setOnClickListener { switchTab(tabs.indexOf(tab)) }
        titleBtn.setOnLongClickListener { setKeepAlive(tab, !tab.keepAlive); true }
        closeBtn.setOnClickListener { closeTab(tabs.indexOf(tab)) }
        if (loadNow) {
            tab.loaded = true
            web.loadUrl(url)
        } else {
            tab.title = hostOf(url)
            titleBtn.text = chipLabel(tab)
        }
        switchTab(pos)
        return tab
    }

    private fun unloadTab(t: Tab) {
        val u = t.web.url
        if (u != null && u != "about:blank") t.pendingUrl = u
        try { t.web.stopLoading() } catch (e: Exception) { }
        container.removeView(t.web)
        try { t.web.destroy() } catch (e: Exception) { }
        val fresh = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            visibility = View.GONE
        }
        t.web = fresh
        container.addView(fresh)
        t.loaded = false
        wireWeb(t)
    }

    private fun trimLoadedTabs(target: Int = 5) {
        if (restoring) return
        var live = tabs.count { it.loaded && !it.keepAlive }
        while (live > target) {
            val victim = tabs.withIndex()
                .filter { it.index != active && it.value.loaded && !it.value.keepAlive }
                .minByOrNull { it.value.lastUsed }?.value ?: return
            unloadTab(victim)
            live--
        }
    }

    private fun switchTab(i: Int) {
        if (i < 0 || i >= tabs.size) return
        if (active >= 0 && active != i && active < tabs.size) captureThumb(tabs[active])
        if (!restoring && !tabs[i].loaded && tabs[i].pendingUrl.isNotBlank()) {
            tabs[i].loaded = true
            tabs[i].web.loadUrl(tabs[i].pendingUrl)
        }
        active = i
        tabs[i].lastUsed = ++tabClock
        tabs.forEachIndexed { j, t ->
            t.web.visibility = if (j == i) View.VISIBLE else View.GONE
            if (j == i) t.web.onResume() else if (!t.keepAlive) t.web.onPause()
            t.box.background = tabBg(j == i)
            t.titleBtn.setTextColor(if (j == i) colTextMain else colTextDim)
        }
        if (::topGridBtn.isInitialized) topGridBtn.text = tabs.size.toString()
        val u = tabs[i].web.url
        if (u != null && u != "about:blank") urlBar.setText(u) else if (tabs[i].pendingUrl.isNotBlank()) urlBar.setText(tabs[i].pendingUrl)
        saveTabs()
        trimLoadedTabs()
        hideSuggest()
        scrollStripToActive()
    }

    private fun scrollStripToActive() {
        if (active < 0 || active >= tabs.size) return
        val chip = tabs[active].box
        tabScroll.post {
            val target = chip.left - (tabScroll.width - chip.width) / 2
            tabScroll.smoothScrollTo(maxOf(0, target), 0)
        }
    }

    private fun closeTab(i: Int) {
        if (i < 0 || i >= tabs.size) return
        if (tabs.size <= 1) {
            Toast.makeText(this, "Minimal 1 tab", Toast.LENGTH_SHORT).show()
            return
        }
        val t = tabs.removeAt(i)
        container.removeView(t.web)
        tabStrip.removeView(t.box)
        t.web.destroy()
        switchTab(minOf(i, tabs.size - 1))
        saveTabs()
    }


    private fun injectHelpers(web: WebView, url: String) {
        if (devMode) {
            try {
                val eruda = assets.open("eruda.js").bufferedReader().use { it.readText() }
                web.evaluateJavascript(eruda + "\n;if(window.eruda){eruda.init();}", null)
            } catch (e: Exception) { }
        }
        for (s in getUserScripts()) {
            val parts = s.split("|", limit = 3)
            if (parts.size == 3 && url.contains(parts[1])) {
                try {
                    val code = String(Base64.decode(parts[2], Base64.DEFAULT), Charsets.UTF_8)
                    web.evaluateJavascript(code, null)
                } catch (e: Exception) { }
            }
        }
    }

    private fun copyCookies(conn: java.net.HttpURLConnection, url: String) {
        try {
            val cm = CookieManager.getInstance()
            for ((k, vs) in conn.headerFields) {
                if (k != null && k.equals("Set-Cookie", ignoreCase = true)) {
                    for (v in vs) cm.setCookie(url, v)
                }
            }
            cm.flush()
        } catch (e: Exception) { }
    }

    private fun fetchDesktopHtml(url: String, headers: Map<String, String>): WebResourceResponse? {
        val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15000
            readTimeout = 20000
            requestMethod = "GET"
            for ((k, v) in headers) {
                if (!k.equals("Host", true) && !k.equals("Content-Length", true)) setRequestProperty(k, v)
            }
            setRequestProperty("Accept-Encoding", "identity")
        }
        val code = conn.responseCode
        copyCookies(conn, url)
        if (code in 300..399) desktopFetchStatus = "fetch: redirect $code"
        if (code in 300..399) {
            val loc = conn.getHeaderField("Location") ?: return null
            val rh = HashMap<String, String>()
            rh["Location"] = loc
            val resp = WebResourceResponse("text/html", "utf-8", null)
            resp.responseHeaders = rh
            resp.setStatusCodeAndReasonPhrase(code, "Redirect")
            return resp
        }
        if (code != 200) {
            desktopFetchStatus = "fetch: HTTP $code — ditolak server, fallback biasa"
            return null
        }
        val ctype = conn.contentType ?: return null
        if (!ctype.contains("text/html", ignoreCase = true)) {
            desktopFetchStatus = "fetch: bukan HTML"
            return null
        }
        val charsetName = ctype.substringAfter("charset=", "").trim().ifEmpty { "utf-8" }
        val cs = try { java.nio.charset.Charset.forName(charsetName) } catch (e: Exception) { Charsets.UTF_8 }
        val raw = conn.inputStream.readBytes()
        var html = String(raw, cs)
        val metaRegex = Regex("<meta[^>]*name\\s*=\\s*[\"'`]?viewport[\"'`]?[^>]*>", RegexOption.IGNORE_CASE)
        val replaced: String = if (metaRegex.containsMatchIn(html)) {
            metaRegex.replace(html, "<meta name=\"viewport\" content=\"width=980\">")
        } else {
            html.replaceFirst(Regex("<head[^>]*>", RegexOption.IGNORE_CASE), "$0<meta name=\"viewport\" content=\"width=980\">")
        }
        if (replaced == html) {
            desktopFetchStatus = "fetch: meta viewport tidak ketemu"
            return null
        }
        desktopFetchStatus = "fetch: OK — lebar 980 + watchdog"
        html = replaced
        val metaTag = "<meta name=\"viewport\" content=\"width=980\">"
        val watchdog = "<script>(function(){var W='width=980';function fix(){var ms=document.querySelectorAll('meta[name=viewport]');for(var i=0;i<ms.length;i++){if(ms[i].getAttribute('content')!==W)ms[i].setAttribute('content',W);}}fix();function start(){try{new MutationObserver(fix).observe(document.head,{childList:true,attributes:true,subtree:true});}catch(e){}}if(document.head)start();else document.addEventListener('DOMContentLoaded',start);var n=0;var iv=setInterval(function(){fix();if(++n>40)clearInterval(iv);},250);})();</script>"
        if (html.contains(metaTag)) html = html.replace(metaTag, metaTag + watchdog)
        val outHeaders = HashMap<String, String>()
        for ((k, vs) in conn.headerFields) {
            if (k == null) continue
            if (k.equals("Content-Length", true) || k.equals("Content-Encoding", true) ||
                k.equals("Set-Cookie", true) || k.equals("Transfer-Encoding", true)) continue
            outHeaders[k] = vs.joinToString(", ")
        }
        val resp = WebResourceResponse("text/html", cs.name(), java.io.ByteArrayInputStream(html.toByteArray(cs)))
        resp.responseHeaders = outHeaders
        resp.setStatusCodeAndReasonPhrase(200, "OK")
        return resp
    }

    private fun forceDesktopViewport(web: WebView) {
        web.evaluateJavascript(
            "(function(){var ms=document.querySelectorAll('meta[name=viewport]');if(ms.length===0){var m=document.createElement('meta');m.name='viewport';if(document.head)document.head.appendChild(m);ms=[m];}for(var i=0;i<ms.length;i++){ms[i].setAttribute('content','width=980');}})()",
            null
        )
    }

    private fun applyUA(t: Tab) {
        t.web.settings.userAgentString = if (t.desktop) desktopUA else chromeUA
        t.web.reload()
    }

    private fun getUserScripts(): List<String> {
        val raw = prefs.getString("userscripts", "") ?: ""
        return if (raw.isBlank()) emptyList() else raw.split("\n").filter { it.isNotBlank() }
    }

    private fun saveUserScripts(list: List<String>) {
        prefs.edit().putString("userscripts", list.joinToString("\n")).apply()
    }

    private fun runJsDialog() {
        if (active < 0) return
        val input = EditText(this).apply {
            hint = "Kode JavaScript, mis: document.title"
            setText(prefs.getString("last_js", ""))
            minLines = 3
        }
        val resultView = TextView(this).apply {
            setPadding(dp(16), dp(8), dp(16), 0)
            textSize = 13f
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(input); box.addView(resultView)
        AlertDialog.Builder(this)
            .setTitle("Jalankan JS di halaman ini")
            .setView(box)
            .setPositiveButton("Jalankan") { _, _ ->
                val code = input.text.toString()
                prefs.edit().putString("last_js", code).apply()
                tabs[active].web.evaluateJavascript(code) { res ->
                    Toast.makeText(this, "Hasil: " + (res ?: "null"), Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun userScriptDialog() {
        val scripts = getUserScripts()
        val names = scripts.map { it.split("|", limit = 3)[0] }.toTypedArray()
        val b = AlertDialog.Builder(this).setTitle("UserScript (" + scripts.size + ") — tap buat hapus")
        if (names.isEmpty()) b.setMessage("Belum ada. UserScript = kode JS yang otomatis jalan di situs tertentu, kayak ekstensi mini.")
        else b.setItems(names) { _, which ->
            val gone = scripts[which].split("|", limit = 3)[0]
            saveUserScripts(scripts.filterIndexed { i, _ -> i != which })
            Toast.makeText(this, "UserScript '$gone' dihapus", Toast.LENGTH_SHORT).show()
        }
        b.setPositiveButton("Tambah Baru") { _, _ -> addUserScriptDialog() }
        b.setNegativeButton("Tutup", null)
        b.show()
    }

    private fun addUserScriptDialog() {
        val name = EditText(this).apply { hint = "Nama script" }
        val match = EditText(this).apply { hint = "Cocokkan URL (sebagian teks), mis: railway.com" }
        val code = EditText(this).apply { hint = "Kode JavaScript"; minLines = 4 }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(name); box.addView(match); box.addView(code)
        AlertDialog.Builder(this)
            .setTitle("Tambah UserScript")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                val n = name.text.toString().trim()
                val m = match.text.toString().trim()
                val c = code.text.toString()
                if (n.isNotEmpty() && m.isNotEmpty() && c.isNotBlank()) {
                    val enc = Base64.encodeToString(c.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                    saveUserScripts(getUserScripts() + (n.replace("|", " ") + "|" + m.replace("|", " ") + "|" + enc))
                    Toast.makeText(this, "UserScript '$n' kesimpen", Toast.LENGTH_SHORT).show()
                } else Toast.makeText(this, "Isi semua kolomnya dulu", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }


    private var pullCheckInFlight = false
    private var pullPendingY = -1f
    private var pullPendingX = -1f

    private fun requestTopCheck(web: WebView, x: Float, y: Float) {
        if (pullCheckInFlight) return
        pullCheckInFlight = true
        pullPendingY = y
        pullPendingX = x
        val scale = if (web.scale > 0) web.scale else 1f
        val cx = (x / scale).toInt()
        val cy = (y / scale).toInt()
        val js = "(function(x,y){var el=document.elementFromPoint(x,y);var n=el;while(n&&n!==document.documentElement){if(n.scrollTop>0)return 'not-top';n=n.parentElement;}if((document.scrollingElement&&document.scrollingElement.scrollTop>0)||window.scrollY>0)return 'not-top';return 'top';})(" + cx + "," + cy + ")"
        web.evaluateJavascript(js) { v ->
            pullCheckInFlight = false
            if (pullStartY < 0f && v == "\"top\"") {
                pullStartY = pullPendingY
                pullStartX = pullPendingX
            }
        }
    }

    private fun handlePull(web: WebView, ev: android.view.MotionEvent) {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                pullStartY = -1f
                pullTriggered = false
                pullCheckInFlight = false
                requestTopCheck(web, ev.x, ev.y)
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (pullStartY >= 0f && web.scrollY > 0) {
                    pullStartY = -1f
                    pullTriggered = false
                    pullIndicator.visibility = View.GONE
                }
                if (pullStartY >= 0f) {
                    val dy = ev.y - pullStartY
                    val dx = kotlin.math.abs(ev.x - pullStartX)
                    if (dy > dp(30) && dy > dx * 1.5f) {
                        pullIndicator.visibility = View.VISIBLE
                        pullTriggered = dy > dp(200)
                        pullIndicator.text = if (pullTriggered) "↑ Lepas buat muat ulang" else "↓ Tarik lebih jauh lagi…"
                    } else {
                        pullTriggered = false
                        if (dy <= dp(30)) pullIndicator.visibility = View.GONE
                    }
                } else if (ev.y > pullPendingY) {
                    requestTopCheck(web, ev.x, ev.y)
                }
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                if (pullTriggered && ev.actionMasked == android.view.MotionEvent.ACTION_UP) {
                    pullIndicator.visibility = View.VISIBLE
                    pullIndicator.text = "⟳ Memuat ulang…"
                    web.reload()
                    pullIndicator.postDelayed({ pullIndicator.visibility = View.GONE }, 900)
                } else {
                    pullIndicator.visibility = View.GONE
                }
                pullStartY = -1f
                pullTriggered = false
            }
        }
    }

    private fun saveTabs() {
        if (!::prefs.isInitialized || tabs.isEmpty()) return
        val urls = tabs.map { if (it.loaded) (it.web.url ?: it.pendingUrl) else it.pendingUrl }
        val kas = tabs.map { if (it.keepAlive) "1" else "0" }
        val dks = tabs.map { if (it.desktop) "1" else "0" }
        prefs.edit().putString("tabs_urls", urls.joinToString("\n")).putInt("tabs_active", active).putString("tabs_keepalive", kas.joinToString("\n")).putString("tabs_desktop", dks.joinToString("\n")).apply()
    }

    override fun onPause() {
        super.onPause()
        saveTabs()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) trimLoadedTabs(2)
    }


    private fun jsonStr(json: String, key: String): String? {
        val pat = "\"" + key + "\":\""
        val i = json.indexOf(pat)
        if (i < 0) return null
        var j = i + pat.length
        val sb = StringBuilder()
        while (j < json.length) {
            val c = json[j]
            if (c == '\\' && j + 1 < json.length) {
                val n = json[j + 1]
                when (n) {
                    'n' -> sb.append('\n')
                    't' -> sb.append('\t')
                    'r' -> sb.append('\r')
                    'u' -> {
                        if (j + 5 < json.length) {
                            val hex = json.substring(j + 2, j + 6)
                            val cp = hex.toIntOrNull(16)
                            if (cp != null) sb.append(cp.toChar())
                            j += 4
                        }
                    }
                    else -> sb.append(n)
                }
                j += 2
            } else if (c == '"') {
                break
            } else {
                sb.append(c)
                j++
            }
        }
        return sb.toString()
    }

    private fun decodeJs(v: String?): String {
        if (v == null || v == "null") return ""
        if (v.length >= 2 && v.startsWith("\"")) return jsonStr("{\"m\":" + v + "}", "m") ?: ""
        return v
    }

    private fun jsQuote(s: String): String =
        "'" + s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ") + "'"

    private fun pollCmdRaw(): String {
        val conn = (java.net.URL(relayBase() + "/cmd").openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            requestMethod = "GET"
        }
        return conn.inputStream.bufferedReader().readText()
    }

    private fun sendResult(lines: List<String>) {
        Thread {
            for (ln in lines) {
                try {
                    val conn = (java.net.URL(relayBase() + "/res").openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 10000
                        readTimeout = 10000
                        setRequestProperty("Content-Type", "text/plain; charset=utf-8")
                    }
                    conn.outputStream.write(ln.toByteArray(Charsets.UTF_8))
                    conn.outputStream.flush()
                    conn.responseCode
                    conn.disconnect()
                } catch (e: Exception) { }
                try { Thread.sleep(200) } catch (e: Exception) { }
            }
        }.start()
    }

    private fun sendResult(text: String) = sendResult(listOf(text))


    inner class CloudCtl {
        @android.webkit.JavascriptInterface
        fun onStatus(s: String) {
            runOnUiThread { cloudStatusTv?.text = s }
        }

        @android.webkit.JavascriptInterface
        fun onUrl(u: String) {
            runOnUiThread {
                val b = cloudUrlBar
                if (b != null && !b.hasFocus()) b.setText(u)
            }
        }
    }

    private fun buildCloudOverlay() {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(colBar)
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            visibility = View.GONE
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        val backB = Button(this).apply {
            text = "←"
            setTextColor(colTextMain)
            background = tabBg(false)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            setPadding(dp(4), dp(6), dp(4), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(40), LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener { cloudWeb?.evaluateJavascript("CB.back()", null) }
        }
        val urlEt = EditText(this).apply {
            hint = "Ketik alamat situs, lalu pencet Go"
            setHintTextColor(colTextDim)
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setTextColor(colTextMain)
            background = pillBg()
            setPadding(dp(14), dp(8), dp(14), dp(8))
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) { cloudGo(); clearFocus(); true } else false
            }
        }
        val goB = Button(this).apply {
            text = "Go"
            setTextColor(colTextMain)
            background = tabBg(false)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            setPadding(dp(4), dp(6), dp(4), dp(6))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { cloudGo() }
        }
        val kbB = Button(this).apply {
            text = "⌨"
            setTextColor(colTextMain)
            background = tabBg(false)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            setPadding(dp(4), dp(6), dp(4), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(44), LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener { toggleDirectKeyboard() }
            setOnLongClickListener { showCloudTypeDialog(); true }
        }
        val xB = Button(this).apply {
            text = "✕"
            setTextColor(colTextMain)
            background = tabBg(false)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            setPadding(dp(4), dp(6), dp(4), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(40), LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener { closeCloud() }
        }
        bar.addView(backB); bar.addView(urlEt); bar.addView(goB)
        val rB = Button(this).apply {
            text = "\u21bb"
            setTextColor(colTextMain)
            background = tabBg(false)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            setPadding(dp(4), dp(6), dp(4), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(40), LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener {
                cloudStatusTv?.text = "menyambung ulang\u2026"
                cloudWeb?.evaluateJavascript("if (window.__cloudReconnect) { window.__cloudReconnect(); }", null)
            }
        }
        bar.addView(rB); bar.addView(kbB); bar.addView(xB)
        val catcher = EditText(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(1))
            setTextColor(Color.TRANSPARENT)
            setBackgroundColor(Color.TRANSPARENT)
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO
            alpha = 0f
        }
        bar.addView(catcher)
        cloudKeys = catcher
        catcher.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) { }
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!cloudDirect) return
                val nt = s?.toString() ?: ""
                var pp = 0
                val maxP = minOf(cloudShadow.length, nt.length)
                while (pp < maxP && cloudShadow[pp] == nt[pp]) pp++
                var bs = cloudShadow.length - pp
                while (bs > 0) { cloudWeb?.evaluateJavascript("CB.key('Backspace')", null); bs-- }
                if (nt.length > pp) cloudWeb?.evaluateJavascript("CB.typeText(" + org.json.JSONObject.quote(nt.substring(pp)) + ")", null)
                cloudShadow = nt
            }
        })
        catcher.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_SEARCH) {
                cloudWeb?.evaluateJavascript("CB.key('Enter')", null)
                true
            } else false
        }
        col.addView(bar)
        val st = TextView(this).apply {
            text = "Mode Cloud"
            setTextColor(colTextDim)
            textSize = 12f
            setPadding(dp(10), 0, dp(10), dp(4))
        }
        col.addView(st)
        val wv = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.javaScriptEnabled = true
            addJavascriptInterface(CloudCtl(), "CloudCtl")
            webViewClient = WebViewClient()
        }
        col.addView(wv)
        overlay.addView(col)
        var hostV: View? = container.parent as? View
        while (hostV != null && hostV !is FrameLayout) hostV = hostV.parent as? View
        if (hostV != null) (hostV as FrameLayout).addView(overlay) else container.addView(overlay)
        cloudOverlay = overlay
        cloudWeb = wv
        cloudUrlBar = urlEt
        cloudStatusTv = st
    }

    private fun openCloud() {
        if (cloudOverlay == null) buildCloudOverlay()
        cloudOn = true
        cloudOverlay?.visibility = View.VISIBLE
        cloudOverlay?.bringToFront()
        val w = cloudWeb
        if (w != null) {
            if (w.url == null) w.loadUrl(cloudUrl()) else w.evaluateJavascript("CB.connect()", null)
        }
        Toast.makeText(this, "Mode Cloud ON — browser jalan di server Railway", Toast.LENGTH_SHORT).show()
    }

    private fun closeCloud() {
        cloudOn = false
        if (cloudDirect) {
            cloudDirect = false
            try {
                val imm2 = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm2.hideSoftInputFromWindow(cloudKeys?.windowToken, 0)
            } catch (e: Exception) { }
        }
        cloudWeb?.evaluateJavascript("CB.disconnect()", null)
        cloudOverlay?.visibility = View.GONE
        Toast.makeText(this, "Mode Cloud OFF", Toast.LENGTH_SHORT).show()
    }

    private fun toggleDirectKeyboard() {
        val k = cloudKeys
        if (k == null) { showCloudTypeDialog(); return }
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        if (!cloudDirect) {
            cloudDirect = true
            cloudShadow = ""
            k.setText("")
            k.requestFocus()
            imm.showSoftInput(k, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            Toast.makeText(this, "Keyboard langsung ON \u2014 ketik kayak biasa, teks masuk live ke halaman cloud. Tap \u2328 lagi buat matiin, tahan \u2328 buat cara lama.", Toast.LENGTH_LONG).show()
        } else {
            cloudDirect = false
            imm.hideSoftInputFromWindow(k.windowToken, 0)
            Toast.makeText(this, "Keyboard langsung OFF", Toast.LENGTH_SHORT).show()
        }
    }

    private fun cloudGo() {
        var u = (cloudUrlBar?.text?.toString() ?: "").trim()
        if (u.isEmpty()) return
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            u = if (u.contains(".") && !u.contains(" ")) "https://" + u else "https://www.google.com/search?q=" + Uri.encode(u)
        }
        cloudWeb?.evaluateJavascript("CB.nav(" + org.json.JSONObject.quote(u) + ")", null)
    }

    private fun showCloudTypeDialog() {
        val et = EditText(this).apply {
            hint = "teks buat diketik di halaman cloud…"
        }
        AlertDialog.Builder(this)
            .setTitle("Ketik di Browser Cloud")
            .setView(et)
            .setPositiveButton("Kirim teks") { _, _ ->
                val s = et.text.toString()
                if (s.isNotEmpty()) cloudWeb?.evaluateJavascript("CB.typeText(" + org.json.JSONObject.quote(s) + ")", null)
            }
            .setNeutralButton("Enter ⏎") { _, _ ->
                cloudWeb?.evaluateJavascript("CB.key('Enter')", null)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showCloudServerDialog() {
        val et = EditText(this).apply {
            setText(cloudBase())
            hint = "https://proyek.up.railway.app/?token=..."
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Server Cloud (URL Railway)")
            .setMessage("Alamat server browser cloud kamu di Railway, lengkap dengan token-nya. Siapa pun yang tahu alamat lengkap ini bisa memakai browser cloud-mu — jaga seperti password. Reset mengembalikan alamat bawaan.")
            .setView(et)
            .setPositiveButton("Simpan") { _, _ ->
                var v = et.text.toString().trim()
                if (v.isNotEmpty() && !v.startsWith("http://") && !v.startsWith("https://")) v = "https://" + v
                prefs.edit().putString("cloud_base", v).apply()
                if (cloudOn) {
                    cloudWeb?.evaluateJavascript("CB.disconnect()", null)
                    cloudWeb?.loadUrl(cloudUrl())
                }
                Toast.makeText(this, "Server cloud disimpan", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Reset") { _, _ ->
                prefs.edit().remove("cloud_base").apply()
                if (cloudOn) {
                    cloudWeb?.evaluateJavascript("CB.disconnect()", null)
                    cloudWeb?.loadUrl(cloudUrl())
                }
                Toast.makeText(this, "Server cloud balik ke bawaan", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showRemoteServerDialog() {
        val et = EditText(this).apply {
            setText(relayBase())
            hint = "http://server:port/wm/<kode-rahasia>"
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Server Remote")
            .setMessage("Alamat relay pribadi kamu (dari halaman Buat URL Server Remot). Siapa pun yang tahu alamat lengkap ini bisa menyetir d2browser selama Remote Muse ON — jaga seperti password. Kosong = remote tidak bisa jalan.")
            .setView(et)
            .setPositiveButton("Simpan") { _, _ ->
                var v = et.text.toString().trim().trimEnd('/')
                if (v.isNotEmpty() && !v.startsWith("http://") && !v.startsWith("https://")) v = "http://" + v
                prefs.edit().putString("remote_base", v).apply()
                if (remoteOn) {
                    stopRemote()
                    startRemote()
                }
                Toast.makeText(this, "Server remote disimpan", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Reset") { _, _ ->
                prefs.edit().remove("remote_base").apply()
                if (remoteOn) {
                    stopRemote()
                    startRemote()
                }
                Toast.makeText(this, "Alamat relay dikosongkan", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showPollIntervalDialog() {
        val et = EditText(this).apply {
            setText(pollSeconds().toString())
            hint = "2 - 120"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Interval Cek Relay")
            .setMessage("Berapa detik sekali aplikasi mengecek kotak surat relay. Kecil = perintah cepat sampai tapi boros kuota Worker & baterai. Besar = hemat kuota (penting kalau satu Worker dipakai bareng-bareng). Berlaku langsung, tidak perlu restart remote.")
            .setView(et)
            .setPositiveButton("Simpan") { _, _ ->
                val v = et.text.toString().toIntOrNull()?.coerceIn(2, 120) ?: 2
                prefs.edit().putInt("remote_poll_s", v).apply()
                Toast.makeText(this, "Interval cek relay: " + v + " detik", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun pollSeconds(): Int {
        if (!::prefs.isInitialized) return 2
        return prefs.getInt("remote_poll_s", 2).coerceIn(2, 120)
    }

    private fun restartRemote() {
        try { stopService(Intent(this, RemoteService::class.java)) } catch (e: Exception) { }
        remoteStatus = "restart\u2026"
        Handler(Looper.getMainLooper()).postDelayed({
            if (prefs.getBoolean("remote_on", false)) startRemote()
        }, 700)
    }

    override fun onResume() {
        super.onResume()
        try {
            if (prefs.getBoolean("remote_on", false)) {
                val beat = prefs.getLong("svc_beat", 0)
                if (beat > 0 && System.currentTimeMillis() - beat > 60000) restartRemote()
            }
        } catch (e: Exception) { }
    }

    private fun startRemote() {
        if (relayBase().isBlank()) {
            remoteOn = false
            remoteStatus = "alamat relay kosong \u2014 daftar dulu lewat menu Buat URL Server Remot"
            return
        }
        remoteOn = true
        remoteStatus = "jalan (layanan latar)"
        if (Build.VERSION.SDK_INT >= 33) {
            try { requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 7701) } catch (e: Exception) { }
        }
        try {
            val i = Intent(this, RemoteService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (e: Exception) {
            remoteStatus = "gagal start layanan: " + e.javaClass.simpleName
        }
        // Biar loop relay nggak dibekukan Doze pas layar mati: minta izin
        // abaikan optimasi baterai (sekali saja, sistem yang menampilkan).
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + packageName)))
            }
        } catch (e: Exception) { }
    }

    private fun stopRemote() {
        remoteOn = false
        remoteStatus = "off"
        try { stopService(Intent(this, RemoteService::class.java)) } catch (e: Exception) { }
    }

    fun handleRemoteCmd(msg: String) {
        val parts = msg.split(" ", limit = 4)
        if (parts.size < 3) return
        val id = parts[1]
        val action = parts[2]
        val rest = if (parts.size > 3) parts[3] else ""
        val ts = id.toLongOrNull()
        if (ts != null && System.currentTimeMillis() - ts > 120000) return
        synchronized(remoteSeen) {
            if (remoteSeen.contains(id)) return
            remoteSeen.add(id)
            if (remoteSeen.size > 200) remoteSeen.clear()
        }
        remoteStatus = "cmd: " + action
        Handler(Looper.getMainLooper()).post {
            try {
                executeRemote(id, action, rest)
            } catch (e: Exception) {
                sendResult("ERR " + id + " " + (e.message ?: "gagal"))
            }
        }
    }

    private fun executeRemote(id: String, action: String, rest: String) {
        val web = if (active >= 0) tabs[active].web else null
        when (action) {
            "open" -> {
                if (web != null) {
                    web.loadUrl(rest)
                    tabs.getOrNull(active)?.loaded = true
                    tabs.getOrNull(active)?.pendingUrl = rest
                } else createTab(rest)
                sendResult("OK " + id + " opened " + rest)
            }
            "opennew" -> {
                createTab(rest)
                sendResult("OK " + id + " new tab " + rest)
            }
            "reload" -> {
                web?.reload()
                sendResult("OK " + id + " reload")
            }
            "back" -> {
                if (web != null && web.canGoBack()) web.goBack()
                sendResult("OK " + id + " back")
            }
            "switch" -> {
                val n = rest.trim().toIntOrNull()
                if (n != null && n >= 0 && n < tabs.size) {
                    switchTab(n)
                    sendResult("OK " + id + " switch " + n)
                } else sendResult("ERR " + id + " tab tidak ada")
            }
            "info" -> {
                val sb = StringBuilder()
                sb.append("aktif: ").append(active).append(" | ")
                sb.append("judul: ").append(web?.title ?: "-").append(" | ")
                sb.append("url: ").append(web?.url ?: "-").append(" | tabs: ")
                tabs.forEachIndexed { idx, t -> sb.append("[").append(idx).append("] ").append(t.title.take(30)).append(" ; ") }
                sendResult("OK " + id + " " + sb.toString().take(3500))
            }
            "text" -> {
                if (web == null) {
                    sendResult("ERR " + id + " tidak ada tab")
                    return
                }
                web.evaluateJavascript("(document.body?document.body.innerText:'').substring(0,12000)") { v ->
                    val t = decodeJs(v)
                    if (t.isBlank()) {
                        sendResult("OK " + id + " (teks kosong)")
                    } else {
                        val chunks = t.chunked(3000)
                        val lines = chunks.mapIndexed { idx, ch -> "RES " + id + " " + (idx + 1) + "/" + chunks.size + " " + ch }
                        sendResult(lines)
                    }
                }
            }
            "taplist" -> {
                if (web == null) {
                    sendResult("ERR " + id + " tidak ada tab")
                    return
                }
                web.evaluateJavascript("(function(){var out=[];var els=document.querySelectorAll('a,button,input,[role=button]');for(var i=0;i<els.length&&out.length<50;i++){var e=els[i];var s=((e.innerText||e.value||'')+'').trim();if(s)out.push(s.substring(0,40));}return out.join(' | ');})()") { v ->
                    sendResult("OK " + id + " " + decodeJs(v).take(3500))
                }
            }
            "tap" -> {
                if (web == null) {
                    sendResult("ERR " + id + " tidak ada tab")
                    return
                }
                val js = "(function(t){t=t.toLowerCase();var els=document.querySelectorAll('a,button,input,[role=button]');for(var i=0;i<els.length;i++){var e=els[i];var s=((e.innerText||e.value||'')+'').trim().toLowerCase();if(s&&s.indexOf(t)>=0){e.click();return 'clicked: '+s.substring(0,40);}}return 'not found';})(" + jsQuote(rest) + ")"
                web.evaluateJavascript(js) { v ->
                    sendResult("OK " + id + " " + decodeJs(v))
                }
            }
            "input" -> {
                if (web == null) {
                    sendResult("ERR " + id + " tidak ada tab")
                    return
                }
                val sp = rest.indexOf(' ')
                val idx = if (sp > 0) rest.substring(0, sp).toIntOrNull() else null
                val value = if (sp > 0) rest.substring(sp + 1) else ""
                if (idx == null) {
                    sendResult("ERR " + id + " format: input <nomor> <nilai>")
                    return
                }
                val js = "(function(n,v){var els=[];var all=document.querySelectorAll('input,textarea');for(var i=0;i<all.length;i++){var e=all[i];if(e.type!=='hidden')els.push(e);}var e=els[n];if(!e)return 'input ke-'+n+' tidak ada (total '+els.length+')';var proto=e.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;var st=Object.getOwnPropertyDescriptor(proto,'value').set;st.call(e,v);e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));return 'terisi input '+n+' type='+(e.type||'text');})(" + idx + "," + jsQuote(value) + ")"
                web.evaluateJavascript(js) { v ->
                    sendResult("OK " + id + " " + decodeJs(v))
                }
            }
            "enter" -> {
                if (web == null) {
                    sendResult("ERR " + id + " tidak ada tab")
                    return
                }
                web.evaluateJavascript("(function(){var a=document.activeElement;if(!a)return 'tidak ada fokus';a.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',code:'Enter',keyCode:13,bubbles:true}));var f=a.closest?a.closest('form'):null;if(f){if(f.requestSubmit)f.requestSubmit();else f.submit();return 'enter + submit form';}return 'enter terkirim';})()") { v ->
                    sendResult("OK " + id + " " + decodeJs(v))
                }
            }
            else -> sendResult("ERR " + id + " perintah tidak dikenal: " + action)
        }
    }



    private fun hostOf(u: String): String {
        return try {
            java.net.URI(u).host ?: u
        } catch (e: Exception) {
            u
        }
    }

    private fun chipLabel(t: Tab): String {
        val s = if (t.title.length > 16) t.title.substring(0, 16) + "…" else t.title
        return if (t.keepAlive) "📌 " + s else s
    }

    private fun setKeepAlive(t: Tab, on: Boolean) {
        t.keepAlive = on
        t.titleBtn.text = chipLabel(t)
        if (on) {
            if (!t.loaded && t.pendingUrl.isNotBlank()) {
                t.loaded = true
                t.web.loadUrl(t.pendingUrl)
            }
            t.web.onResume()
        } else if (tabs.getOrNull(active) != t) t.web.onPause()
        saveTabs()
        Toast.makeText(this, if (on) "Tab ini selalu hidup 📌" else "Tab ini boleh tidur lagi", Toast.LENGTH_SHORT).show()
    }

    private fun captureThumb(t: Tab) {
        try {
            val w = t.web.width
            val h = t.web.height
            if (w <= 0 || h <= 0) return
            val tw = 288
            val th = (tw.toFloat() * h / w).toInt().coerceIn(120, 400)
            val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
            val cv = android.graphics.Canvas(bmp)
            cv.scale(tw.toFloat() / w, th.toFloat() / h)
            t.web.draw(cv)
            t.thumb = bmp
        } catch (e: Exception) { }
    }

    private fun hideTabGrid() {
        gridOverlay?.visibility = View.GONE
    }

    private fun showTabGrid() {
        if (active >= 0 && active < tabs.size) captureThumb(tabs[active])
        val old = gridOverlay
        if (old != null) container.removeView(old)
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(colBar)
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(8), dp(10))
        }
        val title = TextView(this).apply {
            text = "Tab terbuka (" + tabs.size + ")"
            setTextColor(colTextMain)
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val addBtn = Button(this).apply {
            text = "+ Tab baru"
            setTextColor(colTextMain)
            background = tabBg(false)
            setOnClickListener {
                hideTabGrid()
                createTab("https://www.google.com")
            }
        }
        val closeGrid = Button(this).apply {
            text = "✕"
            setTextColor(colTextMain)
            background = tabBg(false)
            setOnClickListener { hideTabGrid() }
        }
        head.addView(title); head.addView(addBtn); head.addView(closeGrid)
        col.addView(head)
        val scroll = android.widget.ScrollView(this)
        val grid = android.widget.GridLayout(this).apply {
            columnCount = 2
            setPadding(dp(8), dp(4), dp(8), dp(12))
        }
        val order = mutableListOf<Int>()
        if (active >= 0 && active < tabs.size) order.add(active)
        tabs.indices.forEach { if (it != active) order.add(it) }
        order.forEachIndexed { pos, idx ->
            val t = tabs[idx]
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = tabBg(idx == active)
                setPadding(dp(6), dp(6), dp(6), dp(8))
            }
            val lp = android.widget.GridLayout.LayoutParams().apply {
                width = 0
                height = LinearLayout.LayoutParams.WRAP_CONTENT
                columnSpec = android.widget.GridLayout.spec(pos % 2, 1f)
                rowSpec = android.widget.GridLayout.spec(pos / 2)
                setMargins(dp(5), dp(5), dp(5), dp(5))
            }
            card.layoutParams = lp
            val img = android.widget.ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(150))
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                if (t.thumb != null) setImageBitmap(t.thumb) else setBackgroundColor(colPill)
            }
            val ttl = TextView(this).apply {
                text = t.title
                setTextColor(colTextMain)
                textSize = 12f
                maxLines = 1
                setPadding(0, dp(6), 0, 0)
            }
            val urlT = TextView(this).apply {
                text = (if (t.loaded) (t.web.url ?: t.pendingUrl) else t.pendingUrl) + if (!t.loaded) " • belum dimuat" else ""
                setTextColor(colTextDim)
                textSize = 10f
                maxLines = 1
            }
            val kaBtn = Button(this).apply {
                text = if (t.keepAlive) "📌 Selalu hidup: ON" else "📌 Selalu hidup: OFF"
                textSize = 10f
                setTextColor(if (t.keepAlive) colBlue else colTextDim)
                background = tabBg(false)
                setOnClickListener {
                    setKeepAlive(t, !t.keepAlive)
                    showTabGrid()
                }
            }
            val xBtn = Button(this).apply {
                text = "✕ Tutup tab"
                textSize = 10f
                setTextColor(colTextDim)
                background = tabBg(false)
                setOnClickListener {
                    closeTab(idx)
                    showTabGrid()
                }
            }
            card.addView(img); card.addView(ttl); card.addView(urlT); card.addView(kaBtn); card.addView(xBtn)
            card.setOnClickListener {
                switchTab(idx)
                hideTabGrid()
            }
            grid.addView(card)
        }
        scroll.addView(grid)
        col.addView(scroll)
        overlay.addView(col)
        container.addView(overlay)
        overlay.bringToFront()
        gridOverlay = overlay
    }

    private fun applyBarIconColors() {
        val dv = window.decorView
        dv.systemUiVisibility = if (lightTheme)
            dv.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        else
            dv.systemUiVisibility and (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR).inv()
    }

    private fun applyTheme() {
        window.statusBarColor = colBar
        window.navigationBarColor = colBar
        applyBarIconColors()
        topBar.setBackgroundColor(colBar)
        stripRow.setBackgroundColor(colBar)
        urlBar.background = pillBg()
        urlBar.setTextColor(colTextMain)
        urlBar.setHintTextColor(colTextDim)
        topNewBtn.setTextColor(colTextMain)
        topReloadBtn.setTextColor(colTextMain)
        topMenuBtn.setTextColor(colTextMain)
        if (::topGridBtn.isInitialized) {
            topGridBtn.setTextColor(colTextMain)
            topGridBtn.background = gridBtnBg()
        }
        progress.progressTintList = ColorStateList.valueOf(colBlue)
        pullIndicator.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(colTabOn)
        }
        pullIndicator.setTextColor(colTextMain)
        if (active >= 0) switchTab(active)
    }

    private fun exitUrlEditing() {
        hideSuggest()
        val t = tabs.getOrNull(active)
        val u = t?.web?.url ?: t?.pendingUrl ?: ""
        urlBar.setText(if (u == "about:blank") "" else u)
        urlAllSelected = false
        urlBar.clearFocus()
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.hideSoftInputFromWindow(urlBar.windowToken, 0)
        } catch (e: Exception) { }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && ::urlBar.isInitialized && urlBar.hasFocus()) {
            // Lagi ngedit URL / menu saran kebuka: Back cuma nutup mode edit
            // (keyboard turun, bilah balik normal) \u2014 BUKAN mundur halaman,
            // apalagi keluar aplikasi.
            exitUrlEditing()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && gridOverlay?.visibility == View.VISIBLE) {
            hideTabGrid()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && cloudOverlay?.visibility == View.VISIBLE) {
            closeCloud()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && active >= 0) {
            val t = tabs[active]
            if (t.web.canGoBack()) {
                t.web.goBack()
                return true
            }
            // Gaya Chrome: tab yang lahir dari tab lain (klik link / popup
            // iklan) dan belum punya riwayat \u2014 Back menutup tab ini dan
            // kembali ke tab asalnya.
            val op = t.opener
            if (op != null && tabs.size > 1 && tabs.contains(op)) {
                closeTab(active)
                switchTab(tabs.indexOf(op))
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        if (liveInstance === this) liveInstance = null
        tabs.forEach { it.web.destroy() }
        super.onDestroy()
    }
}



// ================= MESIN DOWNLOAD (JVM murni, tanpa impor Android) =================
// Download multi-thread ala 1DM+: satu berkas dipecah jadi sampai 64 segmen
// paralel (HTTP Range), dengan tangga fallback otomatis 64 -> 32 -> 16 -> 8 -> 1
// kalau server menolak/mencekik koneksi paralel (HTTP 403/429/503 atau
// koneksi gagal berulang). Kalau Range tidak didukung sama sekali: mode
// tunggal satu koneksi. Berkas .part + sidecar JSON menyimpan progres per
// segmen supaya unduhan bisa dilanjutkan (resume) setelah jeda / aplikasi
// ditutup. Kelas-kelas di bagian ini sengaja hanya memakai java.* supaya
// bisa diuji di JVM biasa.

enum class DlState { QUEUED, RUNNING, PAUSED, DONE, FAILED, CANCELLED }

data class DlRequest(
    val url: String,
    val fileName: String,
    val userAgent: String? = null,
    @Volatile var cookie: String? = null,
    val referer: String? = null,
    val mimeType: String? = null,
    val knownSize: Long = -1
)

interface DlListener {
    fun onDlState(t: DownloadTask) {}
    fun onDlProgress(t: DownloadTask) {}
}

// Ekstensi yang dikenal: kalau masih ada sampah URL sesudahnya (mis.
// "file.apk&k=41853f..."), nama dipotong tepat di akhir ekstensi pertama.
val DL_KNOWN_EXTS = listOf(
    "apk", "zip", "rar", "7z", "tar", "gz", "pdf", "mp4", "mkv", "mp3",
    "jpg", "jpeg", "png", "gif", "webp", "txt", "json", "bin", "exe",
    "dmg", "iso", "doc", "docx", "xls", "xlsx"
)

// MIME -> ekstensi baku, untuk nama yang belum punya ekstensi sama sekali.
val DL_MIME_EXT = mapOf(
    "application/vnd.android.package-archive" to "apk",
    "application/zip" to "zip",
    "application/x-7z-compressed" to "7z",
    "application/x-rar-compressed" to "rar",
    "application/vnd.rar" to "rar",
    "application/pdf" to "pdf",
    "image/jpeg" to "jpg",
    "image/png" to "png",
    "image/gif" to "gif",
    "image/webp" to "webp",
    "video/mp4" to "mp4",
    "video/x-matroska" to "mkv",
    "audio/mpeg" to "mp3",
    "text/plain" to "txt",
    "application/json" to "json"
)

// Dekode persen (%XX, UTF-8) tanpa menyentuh '+' — nama berkas berasal dari
// path URL / Content-Disposition, bukan form, jadi '+' memang literal.
fun dlPercentDecode(s: String): String {
    if (!s.contains('%')) return s
    val bytes = java.io.ByteArrayOutputStream()
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '%' && i + 2 < s.length) {
            val v = s.substring(i + 1, i + 3).toIntOrNull(16)
            if (v != null) {
                bytes.write(v)
                i += 3
                continue
            }
        }
        val b = c.toString().toByteArray(Charsets.UTF_8)
        bytes.write(b, 0, b.size)
        i++
    }
    return String(bytes.toByteArray(), Charsets.UTF_8)
}

fun dlHasExtension(n: String): Boolean {
    val d = n.lastIndexOf('.')
    if (d <= 0 || d >= n.length - 1) return false
    val suf = n.substring(d + 1)
    return suf.length <= 10 && suf.all { it.isLetterOrDigit() }
}

// Indeks akhir ekstensi dikenal yang mulai tepat sesudah titik di dotIdx,
// atau -1. Ekstensi hanya sah kalau sesudahnya bukan huruf/angka (jadi
// ".apk2" tidak dihitung sebagai ".apk", ".docx" tidak berhenti di ".doc").
private fun dlExtEndAt(lower: String, dotIdx: Int): Int {
    for (ext in DL_KNOWN_EXTS) {
        val e = dotIdx + 1 + ext.length
        if (e > lower.length) continue
        if (lower.substring(dotIdx + 1, e) != ext) continue
        if (e < lower.length && lower[e].isLetterOrDigit()) continue
        return e
    }
    return -1
}

// Satu-satunya pembersih nama berkas unduhan — dipakai di mana pun nama
// diturunkan (tebakan WebView, Content-Disposition server, sidecar).
// Membuang sampah query yang bocor ke nama ("...apk&k=...", "?dl=1"),
// membersihkan karakter ilegal, dan menegakkan ekstensi dari MIME asli.
fun cleanDlFileName(raw: String?, mimeType: String? = null): String {
    var n = (raw ?: "").substringAfterLast('/').substringAfterLast('\\')
    n = dlPercentDecode(n)
    val q = n.indexOf('?')
    if (q >= 0) n = n.substring(0, q)
    n = n.trim()
    // Potong tepat sesudah ekstensi dikenal pertama kalau masih ada sampah
    // di belakangnya (".tar.gz" dihitung satu ekstensi majemuk).
    val lower = n.lowercase()
    var i = 0
    while (i < n.length) {
        if (n[i] == '.') {
            var end = dlExtEndAt(lower, i)
            if (end >= 0) {
                while (end < n.length && n[end] == '.') {
                    val m = dlExtEndAt(lower, end)
                    if (m < 0) break
                    end = m
                }
                if (end < n.length) n = n.substring(0, end)
                break
            }
        }
        i++
    }
    n = n.replace(Regex("[\\\\/:*?\"<>|&\\p{Cntrl}]"), "_")
    n = n.replace(Regex("\\.{2,}"), ".")
    n = n.replace(Regex(" {2,}"), " ")
    n = n.trim(' ', '.')
    if (n.isBlank()) n = "download"
    // Tegakkan ekstensi dari MIME asli.
    val mime = (mimeType ?: "").substringBefore(';').trim().lowercase()
    if (mime == "application/vnd.android.package-archive") {
        if (!n.lowercase().endsWith(".apk")) {
            val idx = n.lowercase().indexOf(".apk")
            n = if (idx >= 0) n.substring(0, idx + 4) else n + ".apk"
        }
    } else {
        val extForMime = DL_MIME_EXT[mime]
        if (extForMime != null && !dlHasExtension(n)) n = n + "." + extForMime
    }
    if (n.length > 120) {
        val ext = if (dlHasExtension(n)) "." + n.substringAfterLast('.') else ""
        n = n.take(120 - ext.length) + ext
    }
    return n
}

// Ambil nama berkas dari header Content-Disposition (bentuk filename*=
// RFC 5987 didahulukan, lalu filename="..." / filename=...). Hasilnya
// mentah — selalu lewatkan cleanDlFileName sebelum dipakai.
fun dlFileNameFromDisposition(header: String?): String? {
    if (header.isNullOrBlank()) return null
    val star = Regex("filename\\*\\s*=\\s*([^;]+)", RegexOption.IGNORE_CASE).find(header)
    if (star != null) {
        var v = star.groupValues[1].trim().trim('"')
        val q1 = v.indexOf('\'')
        val q2 = if (q1 >= 0) v.indexOf('\'', q1 + 1) else -1
        if (q2 >= 0) v = v.substring(q2 + 1)
        val dec = dlPercentDecode(v)
        if (dec.isNotBlank()) return dec
    }
    val plain = Regex("filename\\s*=\\s*\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(header)
        ?: Regex("filename\\s*=\\s*([^;]+)", RegexOption.IGNORE_CASE).find(header)
    if (plain != null) {
        val v = plain.groupValues[1].trim()
        if (v.isNotBlank()) return v
    }
    return null
}

// ================= SALINAN UPLOAD (JVM murni) =================
// Inti perbaikan upload v1.59: URI content:// hasil pemilih SAF diberi
// izin baca ke PROSES APLIKASI, bukan ke proses renderer WebView — di
// banyak perangkat (terutama HyperOS) renderer tidak bisa membuka URI
// itu, halaman menerima berkas kosong, dan upload diam-diam tidak
// mengirim apa pun. Jadi aplikasi menyalin sendiri byte-nya ke berkas
// temp lokal dan menyerahkan file:// yang pasti bisa dibaca WebView.
// Dua fungsi di bawah ini murni java.* supaya bisa diuji di JVM biasa.

// Nama berkas temp upload: pembersih yang sama dengan nama unduhan.
fun sanitizeUploadName(raw: String?, mimeType: String? = null): String =
    cleanDlFileName(raw, mimeType)

// Salin seluruh aliran byte; mengembalikan jumlah byte yang tersalin.
fun copyStreamBytes(ins: java.io.InputStream, out: java.io.OutputStream): Long {
    val buf = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val n = ins.read(buf)
        if (n < 0) break
        if (n > 0) {
            out.write(buf, 0, n)
            total += n.toLong()
        }
    }
    out.flush()
    return total
}

// Di atas batas ini berkas TIDAK disalin (URI asli diserahkan apa adanya)
// supaya penyalinan tidak membekukan UI / menghabiskan cache demi satu
// berkas raksasa; foto dan berkas wajar jauh di bawah angka ini.
const val UPLOAD_COPY_MAX_BYTES = 50L * 1024 * 1024

class DlSegment(val start: Long, val end: Long, @Volatile var done: Long = 0) {
    val length: Long get() = if (end >= start) end - start + 1 else 0
    val complete: Boolean get() = done >= length
}

// Gerbang konkurensi dinamis: jumlah segmen yang boleh jalan bersamaan bisa
// diturunkan di tengah jalan (tangga fallback) tanpa membunuh segmen yang
// sedang mengalir.
class DynGate(initial: Int) {
    @Volatile var limit: Int = initial
    private var active = 0
    fun acquire(stop: () -> Boolean): Boolean {
        synchronized(this) {
            while (active >= limit) {
                if (stop()) return false
                try { (this as Object).wait(120) } catch (e: InterruptedException) { return false }
            }
            if (stop()) return false
            active++
            return true
        }
    }
    fun release() {
        synchronized(this) {
            if (active > 0) active--
            (this as Object).notifyAll()
        }
    }
    fun poke() {
        synchronized(this) { (this as Object).notifyAll() }
    }
    fun activeCount(): Int = synchronized(this) { active }
}

fun dlJsonEscape(s: String): String =
    s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "")

fun dlJsonStr(json: String, key: String): String? {
    val k = "\"" + key + "\":\""
    val i = json.indexOf(k)
    if (i < 0) return null
    val sb = StringBuilder()
    var j = i + k.length
    while (j < json.length) {
        val c = json[j]
        if (c == '\\' && j + 1 < json.length) { sb.append(json[j + 1]); j += 2; continue }
        if (c == '"') break
        sb.append(c); j++
    }
    return sb.toString()
}

fun dlJsonLong(json: String, key: String): Long {
    val k = "\"" + key + "\":"
    val i = json.indexOf(k)
    if (i < 0) return -1
    var j = i + k.length
    val sb = StringBuilder()
    if (j < json.length && json[j] == '-') { sb.append('-'); j++ }
    while (j < json.length && json[j].isDigit()) { sb.append(json[j]); j++ }
    return sb.toString().toLongOrNull() ?: -1
}

class DlSidecarData(
    val url: String, val fileName: String, val total: Long,
    val etag: String?, val lastModified: String?, val mode: String,
    val ua: String?, val referer: String?,
    val segments: List<DlSegment>, val singleDone: Long
)

fun readDlSidecar(f: java.io.File): DlSidecarData? {
    return try {
        if (!f.exists()) return null
        val json = f.readText(Charsets.UTF_8)
        val url = dlJsonStr(json, "url") ?: return null
        val segs = mutableListOf<DlSegment>()
        val segArr = json.substringAfter("\"segments\":", "")
        for (mm in Regex("\\[(\\d+),(\\d+),(\\d+)]").findAll(segArr)) {
            segs.add(DlSegment(mm.groupValues[1].toLong(), mm.groupValues[2].toLong(), mm.groupValues[3].toLong()))
        }
        DlSidecarData(
            url, dlJsonStr(json, "fileName") ?: "download", dlJsonLong(json, "total"),
            dlJsonStr(json, "etag")?.ifEmpty { null }, dlJsonStr(json, "lastModified")?.ifEmpty { null },
            dlJsonStr(json, "mode") ?: "multi",
            dlJsonStr(json, "ua")?.ifEmpty { null }, dlJsonStr(json, "referer")?.ifEmpty { null },
            segs, dlJsonLong(json, "singleDone")
        )
    } catch (e: Exception) { null }
}

class DownloadTask(
    val id: String,
    val request: DlRequest,
    val workDir: java.io.File,
    val maxSegments: Int = 64
) {
    @Volatile var state: DlState = DlState.QUEUED; private set
    @Volatile var totalBytes: Long = if (request.knownSize > 0) request.knownSize else -1; private set
    @Volatile var error: String? = null; private set
    @Volatile var threadLimit: Int = 0; private set
    @Volatile var fellBack: Boolean = false; private set
    @Volatile var singleMode: Boolean = false; private set
    @Volatile var listener: DlListener? = null

    @Volatile var fileName: String = cleanDlFileName(request.fileName, request.mimeType)
        private set
    // Content-Type asli dari respons final (diisi probe) — menang atas
    // tebakan MIME dari nama berkas.
    @Volatile var contentType: String? = null
        private set
    val partFile: java.io.File get() = java.io.File(workDir, fileName + ".part")
    val sidecarFile: java.io.File get() = java.io.File(workDir, fileName + ".part.json")

    // Dipanggil sesudah probe, sebelum segmen mulai menulis: nama dari
    // Content-Disposition server (kalau ada) menang atas tebakan awal, dan
    // ekstensi ditegakkan ulang dari Content-Type asli. Berkas .part +
    // sidecar yang sudah ada (kasus resume) ikut berganti nama.
    fun adoptFileName(serverName: String?, mime: String?) {
        val m = mime?.takeIf { it.isNotBlank() } ?: request.mimeType
        val cleaned = cleanDlFileName(serverName?.takeIf { it.isNotBlank() } ?: fileName, m)
        if (cleaned == fileName) return
        val oldPart = partFile
        val oldSide = sidecarFile
        fileName = cleaned
        try { if (oldPart.exists() && oldPart.absolutePath != partFile.absolutePath) oldPart.renameTo(partFile) } catch (e: Exception) { }
        try { if (oldSide.exists() && oldSide.absolutePath != sidecarFile.absolutePath) oldSide.renameTo(sidecarFile) } catch (e: Exception) { }
    }

    private val downloaded = java.util.concurrent.atomic.AtomicLong(0)
    private val pauseReq = java.util.concurrent.atomic.AtomicBoolean(false)
    private val cancelReq = java.util.concurrent.atomic.AtomicBoolean(false)
    private val rangeBroken = java.util.concurrent.atomic.AtomicBoolean(false)
    private val strikes = java.util.concurrent.atomic.AtomicInteger(0)
    private val runningFlag = java.util.concurrent.atomic.AtomicBoolean(false)
    private val activeConns = java.util.Collections.synchronizedSet(mutableSetOf<java.net.HttpURLConnection>())
    private val sidecarLock = Object()
    private var segments: MutableList<DlSegment> = mutableListOf()
    private var gate: DynGate? = null
    @Volatile private var segFailedMsg: String? = null
    @Volatile private var speed: Long = 0
    @Volatile private var lastEtag: String? = null
    @Volatile private var lastLastMod: String? = null
    private var sampleT = 0L
    private var sampleB = 0L
    private var lastProgressAt = 0L
    private var lastSidecarAt = 0L
    private var coordThread: Thread? = null

    fun downloadedBytes(): Long = downloaded.get()
    fun speedBps(): Long = speed
    fun activeThreads(): Int = gate?.activeCount() ?: 0
    fun segmentCount(): Int = segments.size
    fun progressPct(): Int {
        val t = totalBytes
        if (t <= 0) return -1
        return ((downloaded.get() * 100) / t).toInt().coerceIn(0, 100)
    }
    private fun stopRequested(): Boolean = pauseReq.get() || cancelReq.get()

    fun start() {
        if (!runningFlag.compareAndSet(false, true)) return
        pauseReq.set(false); cancelReq.set(false); rangeBroken.set(false)
        segFailedMsg = null; error = null
        setState(DlState.RUNNING)
        val th = Thread { runDownload() }
        th.isDaemon = true
        coordThread = th
        th.start()
    }

    fun pause() {
        if (state != DlState.RUNNING) return
        pauseReq.set(true)
        disconnectAll()
        gate?.poke()
    }

    fun cancel() {
        cancelReq.set(true)
        disconnectAll()
        gate?.poke()
        if (!runningFlag.get()) {
            deletePartFiles()
            setState(DlState.CANCELLED)
        }
    }

    fun requeue() {
        if (state == DlState.PAUSED || state == DlState.FAILED) setState(DlState.QUEUED)
    }

    fun deleteFilesOnly() {
        if (!runningFlag.get()) deletePartFiles()
    }

    // Dipakai DownloadHub.restore: isi ulang progres dari sidecar tanpa jalan.
    fun primeRestored(segs: List<DlSegment>, total: Long, singleDone: Long, mode: String) {
        segments = segs.toMutableList()
        if (total > 0) totalBytes = total
        if (mode == "single") {
            singleMode = true
            downloaded.set(singleDone)
        } else {
            downloaded.set(segs.sumOf { it.done })
        }
        state = DlState.PAUSED
    }

    private fun setState(s: DlState) {
        state = s
        try { listener?.onDlState(this) } catch (e: Exception) { }
    }

    private fun disconnectAll() {
        val snap = synchronized(activeConns) { activeConns.toList() }
        for (c in snap) try { c.disconnect() } catch (e: Exception) { }
    }

    private fun deletePartFiles() {
        try { partFile.delete() } catch (e: Exception) { }
        try { sidecarFile.delete() } catch (e: Exception) { }
    }

    private fun sleepQuiet(ms: Long) {
        try { Thread.sleep(ms) } catch (e: InterruptedException) { }
    }

    private fun isThrottle(code: Int): Boolean = code == 403 || code == 429 || code == 503

    private fun openConn(urlStr: String, range: String?): java.net.HttpURLConnection {
        val conn = java.net.URL(urlStr).openConnection() as java.net.HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        if (!request.userAgent.isNullOrBlank()) conn.setRequestProperty("User-Agent", request.userAgent)
        if (!request.cookie.isNullOrBlank()) conn.setRequestProperty("Cookie", request.cookie)
        if (!request.referer.isNullOrBlank()) conn.setRequestProperty("Referer", request.referer)
        if (range != null) conn.setRequestProperty("Range", range)
        activeConns.add(conn)
        return conn
    }

    private class Probe(
        val total: Long, val ranges: Boolean, val etag: String?, val lastModified: String?,
        val dispName: String? = null, val contentType: String? = null
    )

    private fun probeWithRetry(): Probe {
        var attempt = 0
        while (true) {
            attempt++
            val conn = openConn(request.url, "bytes=0-0")
            try {
                val code = conn.responseCode
                val etag = conn.getHeaderField("ETag")?.ifEmpty { null }
                val lastMod = conn.getHeaderField("Last-Modified")?.ifEmpty { null }
                val disp = dlFileNameFromDisposition(conn.getHeaderField("Content-Disposition"))
                val ctype = conn.getHeaderField("Content-Type")
                    ?.substringBefore(';')?.trim()?.lowercase()?.ifEmpty { null }
                when {
                    code == 206 -> {
                        val cr = conn.getHeaderField("Content-Range") ?: ""
                        val total = cr.substringAfter('/', "").trim().toLongOrNull() ?: -1
                        return if (total > 0) Probe(total, true, etag, lastMod, disp, ctype)
                        else Probe(-1, false, etag, lastMod, disp, ctype)
                    }
                    code == 200 -> return Probe(conn.contentLengthLong, false, etag, lastMod, disp, ctype)
                    isThrottle(code) && attempt < 4 -> {
                        sleepQuiet(700)
                        continue
                    }
                    else -> throw java.io.IOException("Server menjawab HTTP " + code)
                }
            } finally {
                activeConns.remove(conn)
                try { conn.disconnect() } catch (e: Exception) { }
            }
        }
    }

    private fun runDownload() {
        try {
            workDir.mkdirs()
            val probe = probeWithRetry()
            lastEtag = probe.etag
            lastLastMod = probe.lastModified
            contentType = probe.contentType
            adoptFileName(probe.dispName, probe.contentType)
            if (cancelReq.get()) { deletePartFiles(); setState(DlState.CANCELLED); return }
            if (pauseReq.get()) { setState(DlState.PAUSED); return }
            if (probe.total > 0) totalBytes = probe.total
            if (probe.ranges && probe.total > 0) runSegmented(probe) else runSingle(probe)
        } catch (e: Exception) {
            when {
                cancelReq.get() -> { deletePartFiles(); setState(DlState.CANCELLED) }
                pauseReq.get() -> { saveSidecarQuiet(); setState(DlState.PAUSED) }
                else -> {
                    error = (e.message ?: e.javaClass.simpleName).take(120)
                    saveSidecarQuiet()
                    setState(DlState.FAILED)
                }
            }
        } finally {
            runningFlag.set(false)
            speed = 0
        }
    }

    private fun runSegmented(probe: Probe) {
        val total = probe.total
        val saved = readDlSidecar(sidecarFile)
        val canResume = saved != null && saved.mode == "multi" && saved.url == request.url &&
            saved.total == total && saved.segments.isNotEmpty() &&
            (saved.etag ?: "") == (probe.etag ?: "") &&
            (saved.lastModified ?: "") == (probe.lastModified ?: "") &&
            saved.segments.all { it.start >= 0 && it.end < total && it.done in 0..it.length } &&
            partFile.exists()
        segments = if (canResume) {
            saved!!.segments.toMutableList()
        } else {
            val n = minOf(maxSegments, maxOf(1, ((total + SEG_MIN_BYTES - 1) / SEG_MIN_BYTES).toInt()))
            val list = mutableListOf<DlSegment>()
            var i = 0
            while (i < n) {
                val s = total * i / n
                val e = total * (i + 1) / n - 1
                if (e >= s) list.add(DlSegment(s, e, 0))
                i++
            }
            // Berkas .part dialokasikan penuh di muka; tiap segmen menulis
            // di offset-nya sendiri lewat RandomAccessFile.
            java.io.RandomAccessFile(partFile, "rw").use { it.setLength(total) }
            list
        }
        downloaded.set(segments.sumOf { it.done })
        val par = minOf(maxSegments, maxOf(1, segments.size))
        threadLimit = par
        val g = DynGate(par)
        gate = g
        saveSidecar("multi")
        notifyProgress(force = true)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(par)
        try {
            val futs = segments.filter { !it.complete }.map { seg ->
                pool.submit(Runnable { segmentWorker(seg) })
            }
            pool.shutdown()
            while (!pool.awaitTermination(150, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                if (stopRequested()) disconnectAll()
            }
            for (f in futs) { try { f.get() } catch (e: Exception) { } }
        } finally {
            try { pool.shutdownNow() } catch (e: Exception) { }
        }
        when {
            cancelReq.get() -> { deletePartFiles(); setState(DlState.CANCELLED) }
            pauseReq.get() -> { saveSidecar("multi"); setState(DlState.PAUSED) }
            rangeBroken.get() -> {
                // Server ternyata menolak Range di tengah jalan: mulai ulang
                // bersih sebagai unduhan satu koneksi.
                segments = mutableListOf()
                try { partFile.delete() } catch (e: Exception) { }
                try { sidecarFile.delete() } catch (e: Exception) { }
                runSingle(probe)
            }
            segFailedMsg != null -> { error = segFailedMsg; saveSidecar("multi"); setState(DlState.FAILED) }
            segments.all { it.complete } -> {
                if (partFile.length() == total) {
                    try { sidecarFile.delete() } catch (e: Exception) { }
                    setState(DlState.DONE)
                } else {
                    error = "Ukuran berkas tidak cocok dengan server"
                    setState(DlState.FAILED)
                }
            }
            else -> { error = "Download berhenti di tengah jalan"; saveSidecar("multi"); setState(DlState.FAILED) }
        }
    }

    private fun segmentWorker(seg: DlSegment) {
        var hardFails = 0
        while (!seg.complete && !stopRequested() && !rangeBroken.get()) {
            val g = gate ?: return
            if (!g.acquire { stopRequested() }) return
            val before = seg.done
            try {
                val conn = openConn(request.url, "bytes=" + (seg.start + seg.done) + "-" + seg.end)
                try {
                    when (val code = conn.responseCode) {
                        206 -> {
                            // Sukses: kurangi tekanan penghitung cekik (bukan
                            // reset keras — kalau tidak, di bawah cekik
                            // berkelanjutan penghitung tidak pernah mencapai
                            // ambang karena selalu ada segmen yang berhasil).
                            strikes.updateAndGet { s -> if (s > 0) s - 1 else 0 }
                            streamSegment(conn, seg)
                        }
                        200 -> rangeBroken.set(true)
                        else -> {
                            if (isThrottle(code)) {
                                onThrottleStrike()
                                sleepQuiet(700)
                            } else {
                                hardFails++
                                sleepQuiet(450)
                            }
                        }
                    }
                } finally {
                    activeConns.remove(conn)
                    try { conn.disconnect() } catch (e: Exception) { }
                }
            } catch (e: Exception) {
                if (stopRequested()) return
                onConnFailure()
                hardFails++
                sleepQuiet(450)
            } finally {
                g.release()
            }
            if (seg.done > before) {
                hardFails = 0
            } else if (hardFails >= 5 && !stopRequested() && !rangeBroken.get()) {
                segFailedMsg = "Satu segmen gagal berulang kali (jaringan/server)"
                return
            }
        }
    }

    private fun streamSegment(conn: java.net.HttpURLConnection, seg: DlSegment) {
        val raf = java.io.RandomAccessFile(partFile, "rw")
        try {
            raf.seek(seg.start + seg.done)
            val ins = conn.inputStream
            val buf = ByteArray(64 * 1024)
            var remaining = seg.length - seg.done
            while (remaining > 0 && !stopRequested()) {
                val want = minOf(buf.size.toLong(), remaining).toInt()
                val n = ins.read(buf, 0, want)
                if (n < 0) break
                if (n == 0) { sleepQuiet(10); continue }
                raf.write(buf, 0, n)
                seg.done += n
                remaining -= n
                downloaded.addAndGet(n.toLong())
                notifyProgress()
            }
        } finally {
            try { raf.close() } catch (e: Exception) { }
        }
    }

    // Tangga fallback: kena cekik (403/429/503) atau koneksi gagal berulang
    // -> turunkan jumlah thread yang boleh jalan bersamaan. Ada masa tenggang
    // setelah tiap penurunan: segmen yang sudah terlanjur jalan harus sempat
    // surut dulu, kalau tidak tangga akan anjlok sekaligus ke 1 hanya karena
    // sisa antrean lama (terbukti di uji JVM era 32 thread: 12x 429 dari
    // server membuat tangga jatuh 32 -> 16 -> 1 dalam 200 ms padahal server
    // cuma sanggup 8; masa tenggang + hitungan strike menjaga tangga 64
    // turun selangkah demi selangkah: 64 -> 32 -> 16 -> 8 -> 1).
    @Volatile private var lastStepDownAt = 0L

    private fun onThrottleStrike() {
        if (System.currentTimeMillis() - lastStepDownAt < STEP_GRACE_MS) return
        if (strikes.incrementAndGet() >= 5) { strikes.set(0); stepDown() }
    }

    private fun onConnFailure() {
        if (System.currentTimeMillis() - lastStepDownAt < STEP_GRACE_MS) return
        if (strikes.incrementAndGet() >= 6) { strikes.set(0); stepDown() }
    }

    private fun stepDown() {
        val g = gate ?: return
        val cur = g.limit
        val next = when {
            cur > 32 -> 32
            cur > 16 -> 16
            cur > 8 -> 8
            cur > 1 -> 1
            else -> -1
        }
        if (next > 0) {
            g.limit = next
            threadLimit = next
            fellBack = true
            lastStepDownAt = System.currentTimeMillis()
            strikes.set(0)
            g.poke()
            notifyProgress(force = true)
        } else {
            // Sudah 1 thread pun masih dicekik: serahkan ke mode tunggal.
            rangeBroken.set(true)
        }
    }

    private fun runSingle(probe: Probe) {
        singleMode = true
        threadLimit = 1
        var attempt = 0
        var finished = false
        while (!finished) {
            attempt++
            if (stopRequested()) break
            val conn = openConn(request.url, null)
            try {
                val code = conn.responseCode
                if (isThrottle(code) && attempt < 6) {
                    sleepQuiet(800)
                    continue
                }
                if (code != 200 && code != 206) throw java.io.IOException("Server menjawab HTTP " + code)
                val declaredTotal = if (probe.total > 0) probe.total else conn.contentLengthLong
                if (declaredTotal > 0) totalBytes = declaredTotal
                downloaded.set(0)
                val out = java.io.BufferedOutputStream(java.io.FileOutputStream(partFile, false), 64 * 1024)
                try {
                    val ins = conn.inputStream
                    val buf = ByteArray(64 * 1024)
                    while (!stopRequested()) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        if (n == 0) { sleepQuiet(10); continue }
                        out.write(buf, 0, n)
                        downloaded.addAndGet(n.toLong())
                        notifyProgress()
                    }
                    out.flush()
                } finally {
                    try { out.close() } catch (e: Exception) { }
                }
                finished = true
            } catch (e: Exception) {
                if (stopRequested()) break
                if (attempt >= 3) throw e
                sleepQuiet(700)
            } finally {
                activeConns.remove(conn)
                try { conn.disconnect() } catch (e: Exception) { }
            }
        }
        when {
            cancelReq.get() -> { deletePartFiles(); setState(DlState.CANCELLED) }
            pauseReq.get() -> { saveSidecar("single"); setState(DlState.PAUSED) }
            totalBytes > 0 && downloaded.get() != totalBytes -> {
                error = "Download terputus (" + downloaded.get() + "/" + totalBytes + " byte)"
                saveSidecar("single")
                setState(DlState.FAILED)
            }
            else -> {
                try { sidecarFile.delete() } catch (e: Exception) { }
                setState(DlState.DONE)
            }
        }
    }

    private fun notifyProgress(force: Boolean = false) {
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (!force && now - lastProgressAt < 200) return
            if (sampleT == 0L) {
                sampleT = now; sampleB = downloaded.get()
            } else {
                val dt = now - sampleT
                if (dt >= 300) {
                    val inst = (downloaded.get() - sampleB) * 1000 / dt
                    speed = if (speed == 0L) inst else (speed * 3 + inst) / 4
                    sampleT = now; sampleB = downloaded.get()
                }
            }
            lastProgressAt = now
        }
        if ((force || now - lastSidecarAt >= 2000) && state == DlState.RUNNING && segments.isNotEmpty() && !singleMode) {
            lastSidecarAt = now
            saveSidecar("multi")
        }
        try { listener?.onDlProgress(this) } catch (e: Exception) { }
    }

    private fun saveSidecarQuiet() {
        saveSidecar(if (singleMode) "single" else "multi")
    }

    private fun saveSidecar(mode: String) {
        synchronized(sidecarLock) {
            try {
                workDir.mkdirs()
                val sb = StringBuilder()
                sb.append("{\"url\":\"").append(dlJsonEscape(request.url)).append("\"")
                sb.append(",\"fileName\":\"").append(dlJsonEscape(fileName)).append("\"")
                sb.append(",\"total\":").append(totalBytes)
                sb.append(",\"etag\":\"").append(dlJsonEscape(lastEtag ?: "")).append("\"")
                sb.append(",\"lastModified\":\"").append(dlJsonEscape(lastLastMod ?: "")).append("\"")
                sb.append(",\"mode\":\"").append(mode).append("\"")
                sb.append(",\"ua\":\"").append(dlJsonEscape(request.userAgent ?: "")).append("\"")
                sb.append(",\"referer\":\"").append(dlJsonEscape(request.referer ?: "")).append("\"")
                sb.append(",\"singleDone\":").append(if (mode == "single") downloaded.get() else 0)
                sb.append(",\"segments\":[")
                val snap = segments.toList()
                for ((idx, s) in snap.withIndex()) {
                    if (idx > 0) sb.append(",")
                    sb.append("[").append(s.start).append(",").append(s.end).append(",").append(s.done).append("]")
                }
                sb.append("]}")
                val tmp = java.io.File(workDir, fileName + ".part.json.tmp")
                tmp.writeText(sb.toString(), Charsets.UTF_8)
                if (!tmp.renameTo(sidecarFile)) {
                    sidecarFile.writeText(sb.toString(), Charsets.UTF_8)
                    tmp.delete()
                }
            } catch (e: Exception) { }
        }
    }

    companion object {
        const val SEG_MIN_BYTES: Long = 256L * 1024L
        const val STEP_GRACE_MS: Long = 1500L

        fun fromSidecar(workDir: java.io.File, sidecar: java.io.File): DownloadTask? {
            val d = readDlSidecar(sidecar) ?: return null
            val req = DlRequest(
                d.url, d.fileName, d.ua, null, d.referer, null,
                if (d.total > 0) d.total else -1
            )
            val t = DownloadTask("dl" + Math.abs(sidecar.absolutePath.hashCode()), req, workDir)
            t.primeRestored(d.segments, d.total, d.singleDone, d.mode)
            return t
        }
    }
}

// ================= LEM ANDROID UNTUK DOWNLOAD =================

class DlEntry(val task: DownloadTask) {
    @Volatile var publishedUri: String? = null
    @Volatile var savedLabel: String? = null
    @Volatile var savedFilePath: String? = null
    @Volatile var note: String? = null
}

data class DlHistoryItem(
    val name: String, val uri: String, val label: String,
    val path: String, val size: Long, val time: Long
)

fun fmtDlBytes(b: Long): String {
    if (b < 0) return "?"
    if (b < 1024) return b.toString() + " B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = b.toDouble()
    var u = -1
    while (v >= 1024 && u < units.size - 1) { v /= 1024; u++ }
    return String.format(java.util.Locale.US, "%.1f %s", v, units[maxOf(u, 0)])
}

fun dedupeDlName(base: String, exists: (String) -> Boolean): String {
    if (!exists(base)) return base
    val dot = base.lastIndexOf('.')
    val stem = if (dot > 0) base.substring(0, dot) else base
    val ext = if (dot > 0) base.substring(dot) else ""
    var i = 1
    while (true) {
        val cand = stem + " (" + i + ")" + ext
        if (!exists(cand)) return cand
        i++
    }
}

fun uniqueMediaDownloadName(ctx: Context, base: String): String {
    val existing = mutableSetOf<String>()
    try {
        ctx.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null
        )?.use { c ->
            val idx = c.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME)
            while (c.moveToNext()) {
                if (idx >= 0) existing.add(c.getString(idx) ?: "")
            }
        }
    } catch (e: Exception) { }
    return dedupeDlName(base) { it in existing }
}

// Pindahkan .part yang sudah selesai ke folder Download publik:
// API 29+ lewat MediaStore, API 26-28 tulis langsung (perlu izin storage;
// tanpa izin berkas final tetap disimpan di folder aplikasi).
fun publishDownload(ctx: Context, entry: DlEntry) {
    val task = entry.task
    val part = task.partFile
    if (!part.exists()) {
        entry.note = "Berkas .part tidak ditemukan"
        return
    }
    val mime = task.contentType?.takeIf { it.isNotBlank() }
        ?: task.request.mimeType?.takeIf { it.isNotBlank() }
        ?: android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(task.fileName.substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"
    try {
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = ctx.contentResolver
            val name = uniqueMediaDownloadName(ctx, task.fileName)
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw java.io.IOException("MediaStore menolak berkas baru")
            val ok = resolver.openOutputStream(uri)?.use { out ->
                java.io.FileInputStream(part).use { ins -> ins.copyTo(out, 64 * 1024) }
                true
            } ?: false
            if (!ok) throw java.io.IOException("Gagal menulis ke MediaStore")
            val doneVals = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, doneVals, null, null)
            entry.publishedUri = uri.toString()
            entry.savedLabel = "Download/" + name
            try { part.delete() } catch (e: Exception) { }
            DownloadHub.addHistory(ctx, DlHistoryItem(name, uri.toString(), entry.savedLabel ?: name, "", task.totalBytes, System.currentTimeMillis()))
        } else {
            val granted = ctx.checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE") ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            val pubDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (granted && pubDir != null) {
                val name = dedupeDlName(task.fileName) { java.io.File(pubDir, it).exists() }
                val dest = java.io.File(pubDir, name)
                java.io.FileInputStream(part).use { ins ->
                    java.io.FileOutputStream(dest).use { out -> ins.copyTo(out, 64 * 1024) }
                }
                try { part.delete() } catch (e: Exception) { }
                entry.savedLabel = "Download/" + name
                entry.savedFilePath = dest.absolutePath
                DownloadHub.addHistory(ctx, DlHistoryItem(name, "", entry.savedLabel ?: name, dest.absolutePath, task.totalBytes, System.currentTimeMillis()))
            } else {
                val dir = DownloadHub.workDir(ctx).parentFile ?: DownloadHub.workDir(ctx)
                val name = dedupeDlName(task.fileName) { java.io.File(dir, it).exists() }
                val dest = java.io.File(dir, name)
                if (!part.renameTo(dest)) {
                    java.io.FileInputStream(part).use { ins ->
                        java.io.FileOutputStream(dest).use { out -> ins.copyTo(out, 64 * 1024) }
                    }
                    try { part.delete() } catch (e: Exception) { }
                }
                entry.savedLabel = dest.absolutePath
                entry.savedFilePath = dest.absolutePath
                entry.note = "Izin penyimpanan belum ada — berkas disimpan di folder aplikasi"
                DownloadHub.addHistory(ctx, DlHistoryItem(name, "", dest.absolutePath, dest.absolutePath, task.totalBytes, System.currentTimeMillis()))
            }
        }
    } catch (e: Exception) {
        entry.note = "Gagal memindah ke folder Download: " + (e.message ?: "").take(60)
    }
}

object DlNotify {
    fun ensureChannel(ctx: Context) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel("downloads") == null) {
                nm.createNotificationChannel(NotificationChannel("downloads", "Download", NotificationManager.IMPORTANCE_LOW))
            }
        } catch (e: Exception) { }
    }

    fun done(ctx: Context, entry: DlEntry) {
        post(ctx, entry, "Download selesai", entry.task.fileName + (if (!entry.savedLabel.isNullOrBlank()) " — " + entry.savedLabel else ""))
    }

    fun failed(ctx: Context, entry: DlEntry) {
        post(ctx, entry, "Download gagal", entry.task.fileName + " — " + (entry.task.error ?: ""))
    }

    private fun post(ctx: Context, entry: DlEntry, title: String, text: String) {
        try {
            ensureChannel(ctx)
            val pi = PendingIntent.getActivity(
                ctx, entry.task.id.hashCode(),
                Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = Notification.Builder(ctx, "downloads")
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(2000 + (entry.task.id.hashCode() and 0x3FF), n)
        } catch (e: Exception) { }
    }
}

object DownloadHub {
    val entries = java.util.Collections.synchronizedList(mutableListOf<DlEntry>())
    private val idCounter = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile var appCtx: Context? = null
        private set
    @Volatile private var restored = false

    fun init(ctx: Context) {
        if (appCtx == null) appCtx = ctx.applicationContext
    }

    fun workDir(ctx: Context): java.io.File {
        val base = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: java.io.File(ctx.filesDir, "downloads")
        val d = java.io.File(base, "parts")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun enqueue(ctx: Context, req: DlRequest): DlEntry {
        init(ctx)
        val id = "dl" + System.currentTimeMillis() + "_" + idCounter.incrementAndGet()
        val task = DownloadTask(id, req, workDir(ctx))
        val entry = DlEntry(task)
        wireTask(ctx, entry)
        synchronized(entries) { entries.add(0, entry) }
        pump(ctx)
        return entry
    }

    private fun wireTask(ctx: Context, entry: DlEntry) {
        entry.task.listener = object : DlListener {
            override fun onDlState(t: DownloadTask) {
                val c = ctx.applicationContext
                if (t.state == DlState.DONE) {
                    publishDownload(c, entry)
                    DlNotify.done(c, entry)
                } else if (t.state == DlState.FAILED) {
                    DlNotify.failed(c, entry)
                }
                pump(c)
            }
        }
    }

    // Maksimal 3 berkas jalan bersamaan; sisanya mengantre sebagai QUEUED.
    fun pump(ctx: Context) {
        val snapshot = synchronized(entries) { entries.toList() }
        var running = snapshot.count { it.task.state == DlState.RUNNING }
        for (e in snapshot) {
            if (running >= 3) break
            if (e.task.state == DlState.QUEUED) {
                e.task.start()
                running++
            }
        }
    }

    fun restore(ctx: Context) {
        init(ctx)
        if (restored) return
        restored = true
        try {
            val dir = workDir(ctx)
            val files = dir.listFiles { f -> f.name.endsWith(".part.json") } ?: return
            for (f in files) {
                val t = DownloadTask.fromSidecar(dir, f) ?: continue
                val dup = synchronized(entries) { entries.any { it.task.fileName == t.fileName } }
                if (dup) continue
                try { t.request.cookie = CookieManager.getInstance().getCookie(t.request.url) } catch (e: Exception) { }
                val entry = DlEntry(t)
                wireTask(ctx, entry)
                synchronized(entries) { entries.add(entry) }
            }
        } catch (e: Exception) { }
    }

    fun removeEntry(entry: DlEntry) {
        synchronized(entries) { entries.remove(entry) }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("webmini", Context.MODE_PRIVATE)

    fun history(ctx: Context): List<DlHistoryItem> {
        return try {
            val raw = prefs(ctx).getString("dl_history", "") ?: ""
            if (raw.isBlank()) return emptyList()
            val arr = org.json.JSONArray(raw)
            val out = mutableListOf<DlHistoryItem>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    DlHistoryItem(
                        o.optString("name"), o.optString("uri"), o.optString("label"),
                        o.optString("path"), o.optLong("size"), o.optLong("time")
                    )
                )
            }
            out
        } catch (e: Exception) { emptyList() }
    }

    private fun saveHistory(ctx: Context, items: List<DlHistoryItem>) {
        try {
            val arr = org.json.JSONArray()
            for (h in items) {
                val o = org.json.JSONObject()
                o.put("name", h.name); o.put("uri", h.uri); o.put("label", h.label)
                o.put("path", h.path); o.put("size", h.size); o.put("time", h.time)
                arr.put(o)
            }
            prefs(ctx).edit().putString("dl_history", arr.toString()).apply()
        } catch (e: Exception) { }
    }

    fun addHistory(ctx: Context, item: DlHistoryItem) {
        val l = history(ctx).toMutableList()
        l.add(0, item)
        while (l.size > 50) l.removeAt(l.size - 1)
        saveHistory(ctx, l)
    }

    fun removeHistory(ctx: Context, item: DlHistoryItem) {
        saveHistory(ctx, history(ctx).filter { !(it.uri == item.uri && it.path == item.path && it.time == item.time) })
    }
}

// Layanan latar depan untuk download: unduhan 38 MB+ tetap jalan walau
// pengguna pindah tab / aplikasi atau layar mati. Notifikasi progres punya
// aksi Jeda / Batal untuk unduhan aktif pertama.
class DownloadService : Service() {
    @Volatile private var upRunning = false
    private var upThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DlNotify.ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        DownloadHub.init(this)
        when (intent?.action) {
            ACT_PAUSE -> findEntry(intent.getStringExtra(EXTRA_ID))?.task?.pause()
            ACT_RESUME -> findEntry(intent.getStringExtra(EXTRA_ID))?.let {
                it.task.requeue()
                DownloadHub.pump(this)
            }
            ACT_CANCEL -> findEntry(intent.getStringExtra(EXTRA_ID))?.task?.cancel()
        }
        startForeground(NOTIF_ID, buildNotification())
        startUpdater()
        return START_STICKY
    }

    private fun findEntry(id: String?): DlEntry? {
        if (id == null) return null
        return synchronized(DownloadHub.entries) { DownloadHub.entries.firstOrNull { it.task.id == id } }
    }

    private fun startUpdater() {
        if (upThread?.isAlive == true) return
        upRunning = true
        val th = Thread {
            while (upRunning) {
                try { Thread.sleep(1000) } catch (e: Exception) { }
                if (!upRunning) break
                try {
                    DownloadHub.pump(this)
                    val anyActive = synchronized(DownloadHub.entries) {
                        DownloadHub.entries.any { it.task.state == DlState.RUNNING || it.task.state == DlState.QUEUED }
                    }
                    if (!anyActive) {
                        upRunning = false
                        try { stopForeground(true) } catch (e: Exception) { }
                        stopSelf()
                        break
                    }
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIF_ID, buildNotification())
                } catch (e: Exception) { }
            }
        }
        th.isDaemon = true
        upThread = th
        th.start()
    }

    private fun buildNotification(): Notification {
        val list = synchronized(DownloadHub.entries) { DownloadHub.entries.toList() }
        val running = list.filter { it.task.state == DlState.RUNNING }
        val queued = list.count { it.task.state == DlState.QUEUED }
        val first = running.firstOrNull()
        val text: String
        val pct: Int
        if (first != null) {
            pct = first.task.progressPct()
            val more = running.size + queued - 1
            text = first.task.fileName + " • " + fmtDlBytes(first.task.downloadedBytes()) +
                (if (first.task.totalBytes > 0) " / " + fmtDlBytes(first.task.totalBytes) else "") +
                (if (more > 0) " • +" + more + " lain" else "")
        } else {
            text = "Menyiapkan download…"
            pct = -1
        }
        val openPi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, "downloads")
            .setContentTitle("d2browser — Download")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(openPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (pct >= 0) b.setProgress(100, pct, false) else b.setProgress(0, 0, true)
        if (first != null) {
            val pausePi = PendingIntent.getService(
                this, 11,
                Intent(this, DownloadService::class.java).apply { action = ACT_PAUSE; putExtra(EXTRA_ID, first.task.id) },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val cancelPi = PendingIntent.getService(
                this, 12,
                Intent(this, DownloadService::class.java).apply { action = ACT_CANCEL; putExtra(EXTRA_ID, first.task.id) },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            b.addAction(android.R.drawable.ic_media_pause, "Jeda", pausePi)
            b.addAction(android.R.drawable.ic_delete, "Batal", cancelPi)
        }
        return b.build()
    }

    override fun onDestroy() {
        upRunning = false
        upThread?.interrupt()
        super.onDestroy()
    }

    companion object {
        const val NOTIF_ID = 8
        const val ACT_PAUSE = "com.dfathu.webmini.DL_PAUSE"
        const val ACT_RESUME = "com.dfathu.webmini.DL_RESUME"
        const val ACT_CANCEL = "com.dfathu.webmini.DL_CANCEL"
        const val EXTRA_ID = "dl_id"
    }
}


// Layanan latar depan: tukang cek relay tinggal di sini supaya tetap hidup
// walau pengguna pindah aplikasi. Eksekusi perintah tetap di MainActivity
// (yang punya WebView); layanan ini cuma mengantar perintahnya.
class RemoteService : Service() {
    @Volatile private var running = false
    private var loopThread: Thread? = null
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private val noUiSeen = mutableSetOf<String>()
    @Volatile private var lastLoopBeat = 0L
    @Volatile private var loopRestarts = 0
    @Volatile private var lastLoopError = ""
    @Volatile private var loopGen = 0
    private var watchdogThread: Thread? = null
    @Volatile private var lastOkFetch = 0L
    private val netExec = java.util.concurrent.Executors.newCachedThreadPool()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("remote", "Remote Muse", NotificationManager.IMPORTANCE_LOW))
    }

    private fun buildNotification(): Notification {
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "remote")
            .setContentTitle("d2browser \u2014 Remote Muse aktif")
            .setContentText("Relay tersambung di latar belakang. Ketuk untuk membuka aplikasi.")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(7, buildNotification())
        // Jaga CPU tetap melek selama Remote ON: tanpa WakeLock, Doze
        // menidurkan loop polling walau notifikasi layanan tetap tampil.
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (wakeLock?.isHeld != true) {
                wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "d2browser:remote")
                wakeLock?.acquire()
            }
        } catch (e: Exception) { }
        if (loopThread?.isAlive == true) return START_STICKY
        running = true
        lastLoopBeat = System.currentTimeMillis()
        val g0 = ++loopGen
        loopThread = Thread { pollLoop(g0) }
        loopThread?.start()
        if (watchdogThread?.isAlive != true) {
            watchdogThread = Thread { watchdogLoop() }
            watchdogThread?.start()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        loopThread?.interrupt()
        watchdogThread?.interrupt()
        // Kalau layanan dimatikan sistem padahal user masih mau Remote ON:
        // jadwalkan bangun lagi sendiri lewat alarm.
        try {
            if (svcPrefs().getBoolean("remote_on", false)) {
                val am = getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
                val pi = PendingIntent.getService(this, 99, Intent(this, RemoteService::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                try {
                    am.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 15000, pi)
                } catch (e: Exception) {
                    am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 60000, pi)
                }
            }
        } catch (e: Exception) { }
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (e: Exception) { }
        wakeLock = null
        super.onDestroy()
    }

    private fun svcPrefs() = getSharedPreferences("webmini", Context.MODE_PRIVATE)
    private fun svcBase(): String = (svcPrefs().getString("remote_base", "") ?: "").trim().trimEnd('/')
    private fun svcPollSeconds(): Int = svcPrefs().getInt("remote_poll_s", 2).coerceIn(2, 120)

    private fun httpGetSafe(url: String): String {
        return try {
            netExec.submit(java.util.concurrent.Callable<String> { httpGet(url) }).get(12, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: Exception) {
            throw java.net.ConnectException("stuck/gagal: " + e.javaClass.simpleName)
        }
    }

    private fun httpGet(url: String): String {
        val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 10000
            requestMethod = "GET"
        }
        return conn.inputStream.bufferedReader().readText()
    }

    private fun postRes(line: String) {
        try {
            netExec.submit(Runnable { postResRaw(line) }).get(12, java.util.concurrent.TimeUnit.SECONDS)
        } catch (e: Exception) { }
    }

    private fun postResRaw(line: String) {
        try {
            val base = svcBase()
            if (base.isBlank()) return
            val conn = (java.net.URL(base + "/res").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 10000
                readTimeout = 10000
                setRequestProperty("Content-Type", "text/plain; charset=utf-8")
            }
            conn.outputStream.write(line.toByteArray(Charsets.UTF_8))
            conn.outputStream.flush()
            conn.responseCode
            conn.disconnect()
        } catch (e: Exception) { }
    }

    private fun watchdogLoop() {
        while (running) {
            try { Thread.sleep(20000) } catch (e: Exception) { }
            if (!running) break
            try {
                if (System.currentTimeMillis() - lastLoopBeat > 45000) {
                    loopRestarts++
                    try { loopThread?.interrupt() } catch (e: Exception) { }
                    lastLoopBeat = System.currentTimeMillis()
                    val g = ++loopGen
                    loopThread = Thread { pollLoop(g) }
                    loopThread?.start()
                }
            } catch (t: Throwable) { }
        }
    }

    private fun pollLoop(gen: Int) {
        postRes("OK hello d2browser remote ON (layanan latar)")
        var lastHb = 0L
        var lastCmdId = "-"
        var pollCount = 0
        while (running && gen == loopGen) {
            lastLoopBeat = System.currentTimeMillis()
            try {
                val base = svcBase()
                if (base.isNotBlank()) {
                    val raw = httpGetSafe(base + "/cmd")
                    lastOkFetch = System.currentTimeMillis()
                    val msg = try { org.json.JSONObject(raw).optString("cmd", "") } catch (e: Exception) { "" }
                    pollCount++
                    if (msg.isNotBlank()) {
                        lastCmdId = msg.split(" ").getOrNull(1) ?: "-"
                    }
                    val nowHb = System.currentTimeMillis()
                    if (nowHb - lastHb >= 15000) {
                        lastHb = nowHb
                        postRes("HB " + nowHb + " poll=" + pollCount + " ui=" + (if (MainActivity.liveInstance != null) "1" else "0") + " last=" + lastCmdId + " rst=" + loopRestarts + (if (lastLoopError.isNotEmpty()) " err=" + lastLoopError else "") + " ok=" + (if (lastOkFetch > 0) ((nowHb - lastOkFetch) / 1000).toString() else "-"))
                    }
                    if (msg.isNotBlank()) {
                        val act = MainActivity.liveInstance
                        if (act != null) {
                            act.handleRemoteCmd(msg)
                        } else {
                            val id = msg.split(" ").getOrNull(1) ?: ""
                            synchronized(noUiSeen) {
                                if (id.isNotBlank() && !noUiSeen.contains(id)) {
                                    noUiSeen.add(id)
                                    if (noUiSeen.size > 200) noUiSeen.clear()
                                    postRes("ERR " + id + " aplikasi sedang tidak terbuka \u2014 buka d2browser dulu")
                                }
                            }
                        }
                    }
                    try {
                        svcPrefs().edit().putLong("svc_beat", System.currentTimeMillis()).putString("svc_err", lastLoopError).putInt("svc_rst", loopRestarts).putLong("svc_ok", lastOkFetch).apply()
                    } catch (e: Exception) { }
                }
            } catch (t: Throwable) { lastLoopError = t.javaClass.simpleName }
            try { Thread.sleep(svcPollSeconds() * 1000L) } catch (e: Exception) { }
        }
    }
}
