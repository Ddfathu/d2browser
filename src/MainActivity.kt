package com.dfathu.webmini

import android.app.Activity
import android.app.AlertDialog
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
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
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
    @Volatile private var desktopFetchStatus = "belum jalan"
    private val defaultRelay = ""
    private val registerUrl = "https://worker-kamu.workers.dev"
    private val cloudDefault = "https://server-cloud-kamu.up.railway.app/?token=TOKEN_KAMU"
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
        }
        web.setOnTouchListener { v, ev -> handlePull(v as WebView, ev); false }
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
