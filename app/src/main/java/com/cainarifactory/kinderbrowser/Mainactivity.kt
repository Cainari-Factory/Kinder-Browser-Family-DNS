package com.cainarifactory.kinderbrowser

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.util.Base64
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import java.text.DateFormat
import java.util.Date
import java.util.Locale

data class BrowserTab(
    val id: Int,
    var title: String,
    var currentUrl: String = "",
    var isHome: Boolean = true,
    var canGoBack: Boolean = false,
    var canGoForward: Boolean = false
)

data class BookmarkItem(
    val title: String,
    val url: String
)

data class HistoryItem(
    val title: String,
    val url: String,
    val visitedAt: Long
)

enum class SearchEngine(
    val displayName: String,
    val buttonLabel: String,
    val searchUrl: String,
    val queryParameter: String,
    val homeUrl: String
) {
    GOOGLE("Google", "G", "https://www.google.com/search", "q", "https://www.google.com"),
    YANDEX("Yandex", "Y", "https://yandex.ru/search/", "text", "https://yandex.ru"),
    STARTPAGE("Startpage", "S", "https://www.startpage.com/sp/search", "query", "https://www.startpage.com")
}

data class DarkPalette(
    val toolbarBg: String,
    val pageBg: String,
    val cardBg: String,
    val textPrimary: String,
    val textSecondary: String,
    val accent: String
)

class MainActivity : AppCompatActivity() {

    private lateinit var topBar: View
    private lateinit var statusBar: View
    private lateinit var bottomBar: View
    private lateinit var webViewContainer: FrameLayout
    private lateinit var urlInput: EditText
    private lateinit var progressBar: ProgressBar
    private lateinit var tvDnsBadge: TextView
    private lateinit var tvBlockedCounter: TextView
    private lateinit var btnTabs: ImageButton
    private lateinit var tvLockIcon: TextView

    private val tabs = mutableListOf<BrowserTab>()
    private val sessions = mutableMapOf<Int, GeckoSession>()
    private val geckoViews = mutableMapOf<Int, GeckoView>()
    private var activeTabId: Int = 1
    private var nextTabId: Int = 2
    private var blockedCountSession: Int = 0
    private var geckoRuntimeReady: Boolean = false
    private var isFullScreen: Boolean = false

    private val prefs by lazy { getSharedPreferences("kinder_browser_prefs", Context.MODE_PRIVATE) }

    private val darkPalette = DarkPalette(
        toolbarBg = "#131A2B",
        pageBg = "#0B0F19",
        cardBg = "#172033",
        textPrimary = "#F8FAFC",
        textSecondary = "#94A3B8",
        accent = "#38BDF8"
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun dialogWidthPx(): Int = minOf((resources.displayMetrics.widthPixels * 0.92).toInt(), dp(520))

    private fun roundedBg(fillHex: String, radiusDp: Int, strokeHex: String? = null, strokeDp: Int = 1): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) {
                setStroke(dp(strokeDp), Color.parseColor(strokeHex))
            }
        }
    }

    private fun getProvider(): DnsProvider {
        val saved = prefs.getString("dns_provider", DnsProvider.YANDEX_FAMILY.id)
        return DnsProvider.entries.firstOrNull { it.id == saved } ?: DnsProvider.YANDEX_FAMILY
    }

    private fun getSearchEngine(): SearchEngine {
        val saved = prefs.getString("search_engine", SearchEngine.GOOGLE.name)
        return SearchEngine.entries.firstOrNull { it.name == saved } ?: SearchEngine.GOOGLE
    }

    private fun applyDeviceLocale() {
        val deviceLocale = Locale.getDefault()
        Locale.setDefault(deviceLocale)
        val config = resources.configuration
        config.setLocale(deviceLocale)
        @Suppress("DEPRECATION")
        resources.updateConfiguration(config, resources.displayMetrics)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyDeviceLocale()
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        val rootLayout = findViewById<View>(R.id.rootLayout)
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            if (isFullScreen) {
                v.setPadding(0, 0, 0, 0)
            } else {
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            }
            insets
        }

        topBar = findViewById(R.id.topBar)
        statusBar = findViewById(R.id.statusBar)
        bottomBar = findViewById(R.id.bottomBar)
        webViewContainer = findViewById(R.id.webViewContainer)
        urlInput = findViewById(R.id.urlInput)
        progressBar = findViewById(R.id.progressBar)
        tvDnsBadge = findViewById(R.id.tvDnsBadge)
        tvBlockedCounter = findViewById(R.id.tvBlockedCounter)
        btnTabs = findViewById(R.id.btnTabs)

        setupControls()
        applyThemeToUi(darkPalette)

        val initialTab = BrowserTab(id = 1, title = getString(R.string.home_title), isHome = true)
        tabs.add(initialTab)
        switchToTab(initialTab.id, loadHomeIfNew = true)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val tab = tabs.firstOrNull { it.id == activeTabId }
                val session = sessions[activeTabId]
                if (isFullScreen) {
                    session?.exitFullScreen()
                    setFullScreenMode(false)
                    return
                }
                if (session != null && tab?.canGoBack == true) {
                    session.goBack()
                } else if (tabs.size > 1) {
                    closeTab(activeTabId)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun setFullScreenMode(fullScreen: Boolean) {
        isFullScreen = fullScreen
        val barVisibility = if (fullScreen) View.GONE else View.VISIBLE
        statusBar.visibility = barVisibility
        topBar.visibility = barVisibility
        bottomBar.visibility = barVisibility
        if (fullScreen) {
            progressBar.visibility = View.GONE
        }

        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        if (fullScreen) {
            insetsController.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        }
        ViewCompat.requestApplyInsets(findViewById(R.id.rootLayout))
    }

    private fun createTabSession(tab: BrowserTab): GeckoSession {
        val runtime = try {
            (application as KinderBrowserApplication).getOrCreateGeckoRuntime(getProvider())
                .also { geckoRuntimeReady = true }
        } catch (_: Exception) {
            geckoRuntimeReady = false
            updateStatusBar()
            Toast.makeText(this, R.string.toast_dns_unavailable, Toast.LENGTH_LONG).show()
            throw IllegalStateException("Could not initialize the browser engine")
        }

        val sessionSettings = GeckoSessionSettings.Builder()
            .suspendMediaWhenInactive(true)
            .useTrackingProtection(true)
            .build()
        val session = GeckoSession(sessionSettings)
        session.open(runtime)
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                tab.canGoBack = canGoBack
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                tab.canGoForward = canGoForward
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny>? {
                val uri = Uri.parse(request.uri)
                if (uri.scheme == "kinder" && uri.host == "history") {
                    runOnUiThread { showHistoryDialog() }
                    return GeckoResult.deny()
                }

                val scheme = uri.scheme?.lowercase()
                if (scheme != "http" && scheme != "https" && scheme != "data" && scheme != "about") {
                    return GeckoResult.deny()
                }

                if (scheme == "http" || scheme == "https") {
                    val safeUrl = FamilyDnsFilter.enforceSafeSearch(request.uri)
                    if (request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW || safeUrl != request.uri) {
                        session.loadUri(safeUrl)
                        return GeckoResult.deny()
                    }
                }
                return null
            }
        }

        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                if (!title.isNullOrBlank() && !tab.currentUrl.startsWith("data:")) {
                    tab.title = title
                    tab.isHome = false
                }
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                runOnUiThread {
                    if (tab.id == activeTabId) {
                        setFullScreenMode(fullScreen)
                    }
                }
            }

            override fun onExternalResponse(session: GeckoSession, response: org.mozilla.geckoview.WebResponse) {
                response.body?.let { runCatching { it.close() } }
                val message = if (FamilyDnsFilter.isDangerousDownload(response.uri)) {
                    R.string.toast_download_blocked
                } else {
                    R.string.toast_downloads_restricted
                }
                runOnUiThread { Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show() }
            }
        }

        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                if (!url.startsWith("data:") && !url.startsWith("about:")) {
                    tab.currentUrl = url
                    tab.isHome = false
                    if (tab.id == activeTabId) {
                        urlInput.setText(url)
                        updateLockIcon(url, isHome = false)
                    }
                }
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                progressBar.visibility = View.GONE
                val url = tab.currentUrl
                if (success && (url.startsWith("https://") || url.startsWith("http://"))) {
                    recordHistory(url, tab.title)
                }
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                if (tab.id == activeTabId) {
                    progressBar.visibility = if (progress < 100) View.VISIBLE else View.GONE
                    progressBar.progress = progress
                }
            }
        }
        return session
    }

    private fun switchToTab(tabId: Int, loadHomeIfNew: Boolean = false) {
        val tab = tabs.firstOrNull { it.id == tabId } ?: return
        if (isFullScreen) {
            setFullScreenMode(false)
        }
        activeTabId = tabId
        webViewContainer.removeAllViews()

        try {
            val existingSession = sessions[tabId]
            val session = existingSession ?: createTabSession(tab).also { sessions[tabId] = it }
            val view = geckoViews[tabId] ?: GeckoView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                setSession(session)
            }.also { geckoViews[tabId] = it }

            webViewContainer.addView(view)
            urlInput.setText(if (tab.isHome) "" else tab.currentUrl)
            updateLockIcon(tab.currentUrl, tab.isHome)

            if (existingSession == null) {
                if (tab.isHome || tab.currentUrl.isBlank()) {
                    loadHomeIntoSession(session, tab)
                } else {
                    session.loadUri(FamilyDnsFilter.enforceSafeSearch(tab.currentUrl))
                }
            }
            sessions.forEach { (id, s) ->
                s.setActive(id == tabId)
            }
            geckoRuntimeReady = true
        } catch (_: Exception) {
            geckoRuntimeReady = false
            updateStatusBar()
            Toast.makeText(this, R.string.toast_dns_unavailable, Toast.LENGTH_LONG).show()
        }
        updateStatusBar()
    }

    private fun closeTab(tabId: Int) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx == -1) return
        geckoViews.remove(tabId)?.let { webViewContainer.removeView(it) }
        sessions.remove(tabId)?.let { runCatching { it.close() } }
        tabs.removeAt(idx)
        if (tabs.isEmpty()) {
            val fallback = BrowserTab(id = nextTabId++, title = getString(R.string.home_title), isHome = true)
            tabs.add(fallback)
            switchToTab(fallback.id, loadHomeIfNew = true)
        } else {
            val nextIdx = idx.coerceAtMost(tabs.lastIndex)
            switchToTab(tabs[nextIdx].id, loadHomeIfNew = false)
        }
    }

    private fun showTabsDialog() {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(darkPalette.pageBg))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val header = TextView(this).apply {
            text = getString(R.string.tabs_dialog_title, tabs.size)
            setTextColor(Color.parseColor(darkPalette.textPrimary))
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(18), dp(16), dp(18), dp(12))
        }
        root.addView(header)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setPadding(dp(12), dp(4), dp(12), dp(12))
        }

        val grid = GridLayout(this).apply {
            columnCount = if (resources.configuration.screenWidthDp >= 600) 3 else 2
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        fun rebuildGrid() {
            grid.removeAllViews()
            header.text = getString(R.string.tabs_dialog_title, tabs.size)

            tabs.forEach { tab ->
                val isActive = tab.id == activeTabId
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = roundedBg(
                        darkPalette.cardBg,
                        18,
                        if (isActive) darkPalette.accent else "#26324B",
                        if (isActive) 2 else 1
                    )
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    layoutParams = GridLayout.LayoutParams().apply {
                        width = 0
                        height = ViewGroup.LayoutParams.WRAP_CONTENT
                        columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                        setMargins(dp(6), dp(6), dp(6), dp(6))
                    }
                    setOnClickListener {
                        dialog.dismiss()
                        switchToTab(tab.id, loadHomeIfNew = false)
                    }
                }

                val previewBox = FrameLayout(this).apply {
                    background = roundedBg("#0F1626", 12, "#1E293B", 1)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(135)
                    )
                }

                val hostLabel = if (tab.isHome || tab.currentUrl.isBlank()) {
                    "kinderbrowser"
                } else {
                    Uri.parse(tab.currentUrl).host?.removePrefix("www.") ?: tab.currentUrl
                }

                val centerPreview = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(10), dp(16), dp(10), dp(10))
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }

                val badgeText = TextView(this).apply {
                    text = if (tab.isHome) "🏠" else hostLabel.take(1).uppercase(Locale.getDefault())
                    gravity = Gravity.CENTER
                    textSize = if (tab.isHome) 24f else 18f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(Color.parseColor(darkPalette.textPrimary))
                    background = roundedBg(if (isActive) "#1D4ED8" else "#1E293B", 14)
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                }
                centerPreview.addView(badgeText)

                val previewDomain = TextView(this).apply {
                    text = hostLabel
                    setTextColor(Color.parseColor(darkPalette.textSecondary))
                    textSize = 11f
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(8), 0, 0)
                }
                centerPreview.addView(previewDomain)
                previewBox.addView(centerPreview)

                val closeBtn = TextView(this).apply {
                    text = "✕"
                    gravity = Gravity.CENTER
                    textSize = 13f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(Color.parseColor(darkPalette.textPrimary))
                    background = roundedBg("#334155", 14)
                    layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP or Gravity.END).apply {
                        setMargins(0, dp(6), dp(6), 0)
                    }
                    setOnClickListener {
                        closeTab(tab.id)
                        rebuildGrid()
                    }
                }
                previewBox.addView(closeBtn)
                card.addView(previewBox)

                val titleView = TextView(this).apply {
                    text = tab.title.ifBlank { getString(R.string.home_title) }
                    setTextColor(Color.parseColor(darkPalette.textPrimary))
                    textSize = 13f
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(2), dp(8), dp(2), 0)
                }
                card.addView(titleView)

                val subView = TextView(this).apply {
                    text = hostLabel
                    setTextColor(Color.parseColor(darkPalette.textSecondary))
                    textSize = 11f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(2), dp(2), dp(2), 0)
                }
                card.addView(subView)

                grid.addView(card)
            }
        }

        rebuildGrid()
        scroll.addView(grid)
        root.addView(scroll)

        val bottomPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor(darkPalette.toolbarBg))
            setPadding(dp(18), dp(10), dp(18), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val addBtn = TextView(this).apply {
            text = "+"
            gravity = Gravity.CENTER
            textSize = 24f
            setTextColor(Color.parseColor(darkPalette.textPrimary))
            background = roundedBg("#1E293B", 22, "#2B3856", 1)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setOnClickListener {
                dialog.dismiss()
                openNewTab()
            }
        }

        val countPill = TextView(this).apply {
            text = getString(R.string.tabs_count_fmt, tabs.size)
            gravity = Gravity.CENTER
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor(darkPalette.textPrimary))
            background = roundedBg("#1E293B", 20, "#2B3856", 1)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(16), 0, dp(16), 0)
            }
        }

        val doneBtn = TextView(this).apply {
            text = "✓"
            gravity = Gravity.CENTER
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#0B0F19"))
            background = roundedBg(darkPalette.accent, 22)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setOnClickListener { dialog.dismiss() }
        }

        bottomPanel.addView(addBtn)
        bottomPanel.addView(countPill)
        bottomPanel.addView(doneBtn)
        root.addView(bottomPanel)

        dialog.setContentView(root)
        dialog.show()
    }

    private fun openNewTab() {
        val id = nextTabId++
        val newTab = BrowserTab(id = id, title = getString(R.string.home_title), isHome = true)
        tabs.add(newTab)
        switchToTab(id, loadHomeIfNew = true)
    }

    private fun setupControls() {
        tvLockIcon = TextView(this).apply {
            text = "🔒"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(2), 0)
            visibility = View.GONE
        }
        val topBarLayout = topBar as LinearLayout
        val urlIndex = topBarLayout.indexOfChild(urlInput).coerceAtLeast(0)
        topBarLayout.addView(tvLockIcon, urlIndex)

        urlInput.setSelectAllOnFocus(true)
        urlInput.setOnClickListener {
            if (urlInput.hasFocus()) urlInput.selectAll()
        }

        urlInput.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                navigateToInput(urlInput.text.toString())
                true
            } else {
                false
            }
        }

        findViewById<ImageButton>(R.id.btnRefresh).setOnClickListener {
            val tab = tabs.firstOrNull { it.id == activeTabId }
            val session = sessions[activeTabId]
            if (tab != null && session != null) {
                if (tab.isHome) {
                    loadHomeIntoSession(session, tab)
                } else {
                    session.reload()
                }
            }
        }
        findViewById<ImageButton>(R.id.btnGo).setOnClickListener {
            navigateToInput(urlInput.text.toString())
        }
        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            if (tabs.firstOrNull { it.id == activeTabId }?.canGoBack == true) sessions[activeTabId]?.goBack()
        }
        findViewById<ImageButton>(R.id.btnForward).setOnClickListener {
            if (tabs.firstOrNull { it.id == activeTabId }?.canGoForward == true) sessions[activeTabId]?.goForward()
        }
        findViewById<ImageButton>(R.id.btnHome).setOnClickListener {
            val tab = tabs.firstOrNull { it.id == activeTabId }
            val session = sessions[activeTabId]
            if (tab != null && session != null) loadHomeIntoSession(session, tab)
        }
        findViewById<ImageButton>(R.id.btnAbout).setOnClickListener { showAboutDialog() }
        findViewById<ImageButton>(R.id.btnBookmarkAdd).setOnClickListener { addCurrentPageToBookmarks() }
        btnTabs.setOnClickListener { showTabsDialog() }
        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener { showSettingsDialog() }
    }

    private fun showSettingsDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(darkPalette.toolbarBg, 22, "#26324B", 1)
            setPadding(dp(18), dp(18), dp(18), dp(14))
        }

        val titleView = TextView(this).apply {
            text = getString(R.string.settings_title)
            setTextColor(Color.parseColor(darkPalette.textPrimary))
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(4), 0, dp(4), dp(12))
        }
        container.addView(titleView)

        fun addSettingRow(icon: String, title: String, subtitle: String, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(darkPalette.cardBg, 14, "#243047", 1)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(8)
                }
                setOnClickListener {
                    dialog.dismiss()
                    onClick()
                }
            }

            val iconView = TextView(this).apply {
                text = icon
                textSize = 18f
                setPadding(0, 0, dp(12), 0)
            }
            row.addView(iconView)

            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(this).apply {
                text = title
                setTextColor(Color.parseColor(darkPalette.textPrimary))
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
            })
            textCol.addView(TextView(this).apply {
                text = subtitle
                setTextColor(Color.parseColor(darkPalette.textSecondary))
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(textCol)

            row.addView(TextView(this).apply {
                text = "›"
                setTextColor(Color.parseColor(darkPalette.accent))
                textSize = 18f
                setTypeface(typeface, Typeface.BOLD)
            })

            container.addView(row)
        }

        val bookmarksCount = loadBookmarks().size
        addSettingRow(
            "⭐",
            getString(R.string.btn_bookmarks),
            getString(R.string.settings_bookmarks_count, bookmarksCount)
        ) { showBookmarksDialog() }

        addSettingRow(
            "🔍",
            getString(R.string.settings_search_engine),
            searchEngineDisplayName(getSearchEngine())
        ) { showSearchEngineDialog() }

        addSettingRow(
            "🛡️",
            getString(R.string.cd_parental),
            providerDisplayName(getProvider())
        ) { showDnsDialog() }

        addSettingRow(
            "🕒",
            getString(R.string.history_title),
            getString(R.string.settings_history_sub)
        ) { showHistoryDialog() }

        addSettingRow(
            "🍪",
            getString(R.string.settings_cookies),
            cookieBehaviorDisplayName(getCookieBehavior())
        ) { showCookiesDialog() }

        addSettingRow(
            "🎮",
            getString(R.string.settings_game_mode),
            getString(R.string.settings_game_mode_sub)
        ) { setFullScreenMode(!isFullScreen) }

        addSettingRow(
            "ℹ️",
            getString(R.string.about_support_title),
            "Kinder Browser v1.2"
        ) { showAboutDialog() }

        val closeBtn = TextView(this).apply {
            text = getString(android.R.string.cancel)
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(darkPalette.accent))
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(4))
            setOnClickListener { dialog.dismiss() }
        }
        container.addView(closeBtn)

        dialog.setContentView(container)
        dialog.window?.setLayout(dialogWidthPx(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun providerDisplayName(provider: DnsProvider): String = when (provider) {
        DnsProvider.YANDEX_FAMILY -> getString(R.string.dns_yandex_family)
        DnsProvider.ADGUARD_FAMILY -> getString(R.string.dns_adguard_family)
        DnsProvider.OPENDNS_FAMILY -> getString(R.string.dns_opendns_family)
        DnsProvider.NONE -> getString(R.string.dns_none)
    }

    private fun searchEngineDisplayName(engine: SearchEngine): String = when (engine) {
        SearchEngine.GOOGLE -> getString(R.string.engine_google)
        SearchEngine.YANDEX -> getString(R.string.engine_yandex)
        SearchEngine.STARTPAGE -> getString(R.string.engine_startpage)
    }

    private fun showDnsDialog() {
        val providers = DnsProvider.entries
        val current = getProvider()
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(darkPalette.toolbarBg, 22, "#26324B", 1)
            setPadding(dp(18), dp(18), dp(18), dp(14))
        }

        container.addView(TextView(this).apply {
            text = getString(R.string.dns_select_title)
            setTextColor(Color.parseColor(darkPalette.textPrimary))
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(4), 0, dp(4), dp(12))
        })

        providers.forEach { provider ->
            val selected = provider == current
            val label = if (provider == DnsProvider.NONE) {
                providerDisplayName(provider)
            } else {
                getString(R.string.dns_provider_choice, providerDisplayName(provider))
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(
                    darkPalette.cardBg,
                    14,
                    if (selected) darkPalette.accent else "#243047",
                    if (selected) 2 else 1
                )
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    dialog.dismiss()
                    if (provider == getProvider()) return@setOnClickListener
                    prefs.edit().putString("dns_provider", provider.id).apply()
                    try {
                        (application as KinderBrowserApplication).updateDnsProvider(provider)
                        geckoRuntimeReady = true
                        updateStatusBar()
                        Toast.makeText(this@MainActivity, R.string.toast_dns_updated, Toast.LENGTH_SHORT).show()
                        val activeTab = tabs.firstOrNull { it.id == activeTabId }
                        if (activeTab != null && !activeTab.isHome) {
                            sessions[activeTabId]?.reload()
                        }
                    } catch (_: Exception) {
                        updateStatusBar()
                        Toast.makeText(this@MainActivity, R.string.toast_dns_unavailable, Toast.LENGTH_LONG).show()
                    }
                }
            }
            row.addView(TextView(this).apply {
                text = label
                setTextColor(Color.parseColor(darkPalette.textPrimary))
                textSize = 14f
                setTypeface(typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (selected) {
                row.addView(TextView(this).apply {
                    text = "✓"
                    setTextColor(Color.parseColor(darkPalette.accent))
                    textSize = 16f
                    setTypeface(typeface, Typeface.BOLD)
                })
            }
            container.addView(row)
        }

        container.addView(TextView(this).apply {
            text = getString(android.R.string.cancel)
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(darkPalette.textSecondary))
            textSize = 14f
            setPadding(dp(12), dp(10), dp(12), dp(4))
            setOnClickListener { dialog.dismiss() }
        })

        dialog.setContentView(container)
        dialog.window?.setLayout(dialogWidthPx(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun navigateToInput(rawInput: String) {
        val text = rawInput.trim()
        if (text.isEmpty()) return
        if (!geckoRuntimeReady) {
            Toast.makeText(this, R.string.toast_dns_unavailable, Toast.LENGTH_LONG).show()
            return
        }

        val url = if (text.startsWith("http://") || text.startsWith("https://")) {
            text
        } else if (text.contains(".") && !text.contains(" ")) {
            "https://$text"
        } else {
            val encoded = Uri.encode(text)
            val engine = getSearchEngine()
            "${engine.searchUrl}?${engine.queryParameter}=$encoded"
        }
        sessions[activeTabId]?.loadUri(FamilyDnsFilter.enforceSafeSearch(url))
    }

    private fun loadBookmarks(): MutableList<BookmarkItem> {
        val raw = prefs.getString("bookmarks_json", null) ?: return mutableListOf()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<BookmarkItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("title").trim()
                val url = obj.optString("url").trim()
                if (url.isNotEmpty()) {
                    list.add(BookmarkItem(title = title.ifEmpty { url }, url = url))
                }
            }
            list
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    private fun saveBookmarks(items: List<BookmarkItem>) {
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(JSONObject().apply {
                put("title", item.title)
                put("url", item.url)
            })
        }
        prefs.edit().putString("bookmarks_json", arr.toString()).apply()
    }

    private fun addCurrentPageToBookmarks() {
        val tab = tabs.firstOrNull { it.id == activeTabId }
        val currentUrl = tab?.currentUrl?.trim().orEmpty()
        if (tab == null || tab.isHome || currentUrl.isEmpty() || currentUrl.startsWith("data:")) {
            Toast.makeText(this, R.string.toast_bookmark_no_page, Toast.LENGTH_SHORT).show()
            return
        }
        val items = loadBookmarks()
        if (items.none { it.url.equals(currentUrl, ignoreCase = true) }) {
            val cleanTitle = tab.title.trim().ifEmpty { currentUrl }
            items.add(0, BookmarkItem(title = cleanTitle, url = currentUrl))
            saveBookmarks(items)
        }
        Toast.makeText(this, R.string.toast_bookmark_saved, Toast.LENGTH_SHORT).show()
    }

    private fun showBookmarksDialog() {
        val items = loadBookmarks()
        if (items.isEmpty()) {
            Toast.makeText(this, R.string.toast_bookmarks_empty, Toast.LENGTH_SHORT).show()
            return
        }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(darkPalette.toolbarBg, 22, "#26324B", 1)
            setPadding(dp(16), dp(16), dp(16), dp(12))
        }

        container.addView(TextView(this).apply {
            text = getString(R.string.bookmarks_dialog_title)
            setTextColor(Color.parseColor(darkPalette.textPrimary))
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(4), 0, dp(4), dp(10))
        })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(320)
            )
        }
        val listLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        items.forEach { b ->
            val host = Uri.parse(b.url).host?.removePrefix("www.") ?: b.url
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(darkPalette.cardBg, 14, "#243047", 1)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    dialog.dismiss()
                    sessions[activeTabId]?.loadUri(FamilyDnsFilter.enforceSafeSearch(b.url))
                }
            }
            row.addView(TextView(this).apply {
                text = b.title
                setTextColor(Color.parseColor(darkPalette.textPrimary))
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(TextView(this).apply {
                text = host
                setTextColor(Color.parseColor(darkPalette.textSecondary))
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            listLayout.addView(row)
        }

        scroll.addView(listLayout)
        container.addView(scroll)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(10), 0, 0)
        }
        actions.addView(TextView(this).apply {
            text = getString(R.string.btn_clear_bookmarks)
            setTextColor(Color.parseColor("#F87171"))
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(12), dp(8), dp(16), dp(8))
            setOnClickListener {
                saveBookmarks(emptyList())
                Toast.makeText(this@MainActivity, R.string.toast_bookmarks_cleared, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        })
        actions.addView(TextView(this).apply {
            text = getString(android.R.string.cancel)
            setTextColor(Color.parseColor(darkPalette.accent))
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(12), dp(8), dp(8), dp(8))
            setOnClickListener { dialog.dismiss() }
        })
        container.addView(actions)

        dialog.setContentView(container)
        dialog.window?.setLayout(dialogWidthPx(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun loadHistory(): MutableList<HistoryItem> {
        val raw = prefs.getString("history_json", null) ?: return mutableListOf()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<HistoryItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val url = obj.optString("url").trim()
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    list.add(
                        HistoryItem(
                            title = obj.optString("title").trim().ifEmpty { url },
                            url = url,
                            visitedAt = obj.optLong("visitedAt", 0L)
                        )
                    )
                }
            }
            list
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    private fun saveHistory(items: List<HistoryItem>) {
        val arr = JSONArray()
        items.take(100).forEach { item ->
            arr.put(JSONObject().apply {
                put("title", item.title)
                put("url", item.url)
                put("visitedAt", item.visitedAt)
            })
        }
        prefs.edit().putString("history_json", arr.toString()).apply()
    }

    private fun recordHistory(url: String, title: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        val uri = Uri.parse(url)
        if (uri.host?.contains("google.") == true && uri.path == "/url") return
        val items = loadHistory()
        items.removeAll { it.url.equals(url, ignoreCase = true) }
        items.add(0, HistoryItem(title = title.trim().ifEmpty { uri.host ?: url }, url = url, visitedAt = System.currentTimeMillis()))
        saveHistory(items)
    }

    private fun showHistoryDialog() {
        val items = loadHistory()
        if (items.isEmpty()) {
            Toast.makeText(this, R.string.history_empty, Toast.LENGTH_SHORT).show()
            return
        }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(darkPalette.toolbarBg, 22, "#26324B", 1)
            setPadding(dp(16), dp(16), dp(16), dp(14))
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(2), dp(12))
        }
        headerRow.addView(TextView(this).apply {
            text = getString(R.string.history_title)
            setTextColor(Color.parseColor(darkPalette.textPrimary))
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        headerRow.addView(TextView(this).apply {
            text = getString(R.string.history_clear)
            setTextColor(Color.parseColor("#F87171"))
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            background = roundedBg("#2B1B24", 12, "#4C1D2B", 1)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                saveHistory(emptyList())
                Toast.makeText(this@MainActivity, R.string.history_cleared, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        })
        headerRow.addView(TextView(this).apply {
            text = "✕"
            gravity = Gravity.CENTER
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor(darkPalette.textSecondary))
            background = roundedBg("#1E293B", 14)
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                marginStart = dp(8)
            }
            setOnClickListener { dialog.dismiss() }
        })
        container.addView(headerRow)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.58).toInt()
            )
        }
        val listLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val timeFmt = DateFormat.getTimeInstance(DateFormat.SHORT)
        items.forEach { item ->
            val host = Uri.parse(item.url).host?.removePrefix("www.") ?: item.url
            val timeStr = if (item.visitedAt > 0L) timeFmt.format(Date(item.visitedAt)) else ""

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(darkPalette.cardBg, 14, "#243047", 1)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    dialog.dismiss()
                    sessions[activeTabId]?.loadUri(FamilyDnsFilter.enforceSafeSearch(item.url))
                }
            }

            row.addView(TextView(this).apply {
                text = host.take(1).uppercase(Locale.getDefault())
                gravity = Gravity.CENTER
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.parseColor(darkPalette.textPrimary))
                background = roundedBg("#1E3A5F", 18)
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                    marginEnd = dp(12)
                }
            })

            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(this).apply {
                text = item.title
                setTextColor(Color.parseColor(darkPalette.textPrimary))
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            textCol.addView(TextView(this).apply {
                text = host
                setTextColor(Color.parseColor(darkPalette.textSecondary))
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(textCol)

            if (timeStr.isNotEmpty()) {
                row.addView(TextView(this).apply {
                    text = timeStr
                    setTextColor(Color.parseColor(darkPalette.textSecondary))
                    textSize = 11f
                    setPadding(dp(8), 0, 0, 0)
                })
            }

            listLayout.addView(row)
        }

        scroll.addView(listLayout)
        container.addView(scroll)

        dialog.setContentView(container)
        dialog.window?.setLayout(dialogWidthPx(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun showAboutDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(darkPalette.toolbarBg, 22, "#26324B", 1)
            setPadding(dp(18), dp(18), dp(18), dp(14))
        }

        val titleView = TextView(this).apply {
            text = getString(R.string.about_support_title)
            setTextColor(Color.parseColor(darkPalette.textPrimary))
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
        }
        container.addView(titleView)

        val copyrightView = TextView(this).apply {
            text = getString(R.string.about_copyright)
            setTextColor(Color.parseColor(darkPalette.accent))
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(6), 0, dp(10))
        }
        container.addView(copyrightView)

        val scroll = ScrollView(this)
        val bodyView = TextView(this).apply {
            text = getString(R.string.about_support_message)
            setTextColor(Color.parseColor(darkPalette.textSecondary))
            textSize = 13f
            setLineSpacing(dp(2).toFloat(), 1.0f)
        }
        scroll.addView(bodyView)
        container.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(220)
        ))

        fun addActionButton(label: String, textColorHex: String = darkPalette.textPrimary, onClick: () -> Unit) {
            val btn = TextView(this).apply {
                text = label
                setTextColor(Color.parseColor(textColorHex))
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = roundedBg(darkPalette.cardBg, 14, "#26324B", 1)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                setOnClickListener {
                    dialog.dismiss()
                    onClick()
                }
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
            container.addView(btn, lp)
        }

        addActionButton(getString(R.string.about_license), darkPalette.accent) {
            openExternalLink("https://github.com/Cainari-Factory/Kinder-Browser-Family-DNS/blob/main/LICENSE")
        }
        addActionButton(getString(R.string.about_privacy)) {
            openExternalLink("https://github.com/Cainari-Factory/Kinder-Browser-Family-DNS/blob/main/PRIVACY_POLICY.md")
        }
        addActionButton(getString(R.string.about_star_github)) {
            openExternalLink("https://github.com/Cainari-Factory/Kinder-Browser-Family-DNS")
        }
        addActionButton(getString(R.string.about_report_bug)) {
            openExternalLink("https://github.com/Cainari-Factory/Kinder-Browser-Family-DNS/issues/new")
        }

        val closeBtn = TextView(this).apply {
            text = getString(android.R.string.cancel)
            setTextColor(Color.parseColor(darkPalette.textSecondary))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(4))
            setOnClickListener { dialog.dismiss() }
        }
        container.addView(closeBtn)

        dialog.setContentView(container)
        dialog.window?.setLayout(
            dialogWidthPx(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    private fun openExternalLink(url: String) {
        val session = sessions[activeTabId]
        if (session != null) {
            session.loadUri(FamilyDnsFilter.enforceSafeSearch(url))
        } else {
            Toast.makeText(this, R.string.about_link_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun getCookieBehavior(): Int {
        return prefs.getInt(
            "cookie_behavior",
            ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
        )
    }

    private fun cookieBehaviorDisplayName(behavior: Int): String = when (behavior) {
        ContentBlocking.CookieBehavior.ACCEPT_ALL -> getString(R.string.cookies_accept_all)
        ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY -> getString(R.string.cookies_first_party)
        ContentBlocking.CookieBehavior.ACCEPT_NONE -> getString(R.string.cookies_none)
        else -> getString(R.string.cookies_isolate)
    }

    private fun showCookiesDialog() {
        val options = listOf(
            ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS,
            ContentBlocking.CookieBehavior.ACCEPT_ALL,
            ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY,
            ContentBlocking.CookieBehavior.ACCEPT_NONE
        )
        val current = getCookieBehavior()
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(darkPalette.toolbarBg, 22, "#26324B", 1)
            setPadding(dp(18), dp(18), dp(18), dp(14))
        }

        container.addView(TextView(this).apply {
            text = getString(R.string.cookies_title)
            setTextColor(Color.parseColor(darkPalette.textPrimary))
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(4), 0, dp(4), dp(12))
        })

        options.forEach { behavior ->
            val selected = behavior == current
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(
                    darkPalette.cardBg,
                    14,
                    if (selected) darkPalette.accent else "#243047",
                    if (selected) 2 else 1
                )
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    dialog.dismiss()
                    prefs.edit().putInt("cookie_behavior", behavior).apply()
                    (application as KinderBrowserApplication).updateCookieBehavior(behavior)
                    Toast.makeText(this@MainActivity, R.string.toast_cookies_updated, Toast.LENGTH_SHORT).show()
                }
            }
            row.addView(TextView(this).apply {
                text = cookieBehaviorDisplayName(behavior)
                setTextColor(Color.parseColor(darkPalette.textPrimary))
                textSize = 14f
                setTypeface(typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (selected) {
                row.addView(TextView(this).apply {
                    text = "✓"
                    setTextColor(Color.parseColor(darkPalette.accent))
                    textSize = 16f
                    setTypeface(typeface, Typeface.BOLD)
                })
            }
            container.addView(row)
        }

        val clearBtn = TextView(this).apply {
            text = getString(R.string.cookies_clear)
            setTextColor(Color.parseColor("#F87171"))
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedBg("#2B1B24", 14, "#4C1D2B", 1)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
            setOnClickListener {
                dialog.dismiss()
                (application as KinderBrowserApplication).clearCookiesAndCache()
                Toast.makeText(this@MainActivity, R.string.toast_cookies_cleared, Toast.LENGTH_SHORT).show()
            }
        }
        container.addView(clearBtn)

        container.addView(TextView(this).apply {
            text = getString(android.R.string.cancel)
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(darkPalette.textSecondary))
            textSize = 14f
            setPadding(dp(12), dp(10), dp(12), dp(4))
            setOnClickListener { dialog.dismiss() }
        })

        dialog.setContentView(container)
        dialog.window?.setLayout(dialogWidthPx(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun showSearchEngineDialog() {
        val engines = SearchEngine.entries
        val current = getSearchEngine()
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(darkPalette.toolbarBg, 22, "#26324B", 1)
            setPadding(dp(18), dp(18), dp(18), dp(14))
        }

        container.addView(TextView(this).apply {
            text = getString(R.string.search_engine_title)
            setTextColor(Color.parseColor(darkPalette.textPrimary))
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(4), 0, dp(4), dp(12))
        })

        engines.forEach { engine ->
            val selected = engine == current
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(
                    darkPalette.cardBg,
                    14,
                    if (selected) darkPalette.accent else "#243047",
                    if (selected) 2 else 1
                )
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    dialog.dismiss()
                    prefs.edit().putString("search_engine", engine.name).apply()
                    val tab = tabs.firstOrNull { it.id == activeTabId }
                    val session = sessions[activeTabId]
                    if (tab != null && tab.isHome && session != null) {
                        loadHomeIntoSession(session, tab)
                    }
                }
            }
            row.addView(TextView(this).apply {
                text = searchEngineDisplayName(engine)
                setTextColor(Color.parseColor(darkPalette.textPrimary))
                textSize = 14f
                setTypeface(typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (selected) {
                row.addView(TextView(this).apply {
                    text = "✓"
                    setTextColor(Color.parseColor(darkPalette.accent))
                    textSize = 16f
                    setTypeface(typeface, Typeface.BOLD)
                })
            }
            container.addView(row)
        }

        container.addView(TextView(this).apply {
            text = getString(android.R.string.cancel)
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(darkPalette.textSecondary))
            textSize = 14f
            setPadding(dp(12), dp(10), dp(12), dp(4))
            setOnClickListener { dialog.dismiss() }
        })

        dialog.setContentView(container)
        dialog.window?.setLayout(dialogWidthPx(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun applyThemeToUi(theme: DarkPalette) {
        val barColor = Color.parseColor(theme.toolbarBg)
        val pageColor = Color.parseColor(theme.pageBg)
        val textColor = Color.parseColor(theme.textPrimary)
        val subTextColor = Color.parseColor(theme.textSecondary)

        topBar.setBackgroundColor(barColor)
        statusBar.setBackgroundColor(barColor)
        bottomBar.setBackgroundColor(barColor)
        webViewContainer.setBackgroundColor(pageColor)

        urlInput.setTextColor(textColor)
        urlInput.setHintTextColor(subTextColor)
        tvDnsBadge.setTextColor(Color.parseColor(theme.accent))
        tvBlockedCounter.setTextColor(subTextColor)
        btnTabs.setColorFilter(Color.parseColor(theme.accent))
    }

    private fun updateLockIcon(url: String, isHome: Boolean) {
        if (isHome || url.isBlank()) {
            tvLockIcon.visibility = View.GONE
        } else if (url.startsWith("https://", ignoreCase = true)) {
            tvLockIcon.text = "🔒"
            tvLockIcon.setTextColor(Color.parseColor("#22C55E"))
            tvLockIcon.visibility = View.VISIBLE
        } else if (url.startsWith("http://", ignoreCase = true)) {
            tvLockIcon.text = "⚠️"
            tvLockIcon.setTextColor(Color.parseColor("#FBBF24"))
            tvLockIcon.visibility = View.VISIBLE
        } else {
            tvLockIcon.visibility = View.GONE
        }
    }

    private fun updateStatusBar() {
        tvDnsBadge.text = if (geckoRuntimeReady) {
            getString(R.string.dns_status, providerDisplayName(getProvider()))
        } else {
            getString(R.string.dns_status_unavailable)
        }
        tvBlockedCounter.text = getString(R.string.blocked_counter_fmt, blockedCountSession)
    }

    private fun loadHomeIntoSession(session: GeckoSession, tab: BrowserTab) {
        tab.isHome = true
        tab.title = getString(R.string.home_title)
        tab.currentUrl = ""
        urlInput.setText("")
        updateLockIcon("", isHome = true)

        val theme = darkPalette
        val engine = getSearchEngine()
        val title = getString(R.string.home_title)
        val subtitle = getString(R.string.home_subtitle)
        val wikipediaLabel = getString(R.string.site_wikipedia)
        val youtubeLabel = getString(R.string.site_youtube)
        val cartoonGamesLabel = getString(R.string.site_cartoon_games)
        val searchHint = getString(R.string.home_search_hint)
        val searchButtonLabel = getString(R.string.home_search_button)

        val html = """
            <!DOCTYPE html>
            <html>
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1.0">
              <style>
                * { box-sizing: border-box; }
                body {
                  margin: 0; min-height: 100vh; padding: 24px 16px;
                  display: flex; align-items: center; justify-content: center;
                  font-family: -apple-system, Roboto, sans-serif;
                  background: radial-gradient(circle at top, #172038 0%, ${theme.pageBg} 72%);
                  color: ${theme.textPrimary}; text-align: center;
                }
                main { width: 100%; max-width: 600px; }
                h1 { font-size: 24px; margin: 0 0 8px; font-weight: 800; letter-spacing: -0.3px; }
                p { font-size: 14px; color: ${theme.textSecondary}; margin: 0 0 22px; }
                form { display: flex; gap: 8px; width: 100%; margin: 0 auto 22px; }
                input[type=search] {
                  flex: 1; min-width: 0; padding: 13px 16px; border-radius: 16px;
                  border: 1px solid #2B3856; background: ${theme.cardBg};
                  color: ${theme.textPrimary}; font-size: 15px;
                }
                input[type=search]::placeholder { color: ${theme.textSecondary}; }
                button[type=submit] {
                  padding: 0 18px; border: 0; border-radius: 16px;
                  background: ${theme.accent}; color: #0B0F19; font-size: 14px; font-weight: 700;
                }
                .grid {
                  display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
                  gap: 12px; width: 100%; margin: 0 auto;
                }
                a.card {
                  display: flex; min-height: 98px; padding: 16px 10px; border-radius: 18px;
                  align-items: center; justify-content: center; flex-direction: column;
                  background: ${theme.cardBg}; color: ${theme.textPrimary}; text-decoration: none;
                  font-weight: 600; font-size: 14px; border: 1px solid #26324B;
                }
                a.card .brand-icon { display: flex; width: 48px; height: 36px; margin-bottom: 8px; align-items: center; justify-content: center; }
                a.wikipedia-card { background: #F8FAFC; color: #1E293B; border-color: #CBD5E1; }
                .wiki-icon {
                  width: 46px !important; height: 46px !important; border-radius: 50%;
                  background: #FFFFFF; border: 1px solid #CBD5E1; color: #1E293B;
                  font-family: Georgia, serif; font-size: 32px; font-weight: 400;
                }
                a.youtube-card { background: #141418; color: #FFFFFF; border-color: #EF4444; }
                .youtube-icon { position: relative; width: 44px !important; height: 30px !important; border-radius: 8px; background: #FF0033; }
                .youtube-icon::after {
                  content: ""; position: absolute; left: 18px; top: 7px;
                  border-top: 8px solid transparent; border-bottom: 8px solid transparent;
                  border-left: 12px solid #FFFFFF;
                }
                a.cartoon-games-card { border-color: #38BDF8; background: #131E33; grid-column: span 2; }
                .cn-icon { display: inline-flex !important; width: auto !important; height: 34px !important; gap: 3px; }
                .cn-c, .cn-n {
                  display: inline-flex; width: 28px; height: 28px; align-items: center; justify-content: center;
                  font-family: 'Arial Black', Impact, sans-serif; font-size: 18px; font-weight: 900; border-radius: 5px;
                }
                .cn-c { background: #000000; color: #FFFFFF; border: 1.5px solid #FFFFFF; }
                .cn-n { background: #FFFFFF; color: #000000; border: 1.5px solid #000000; }
              </style>
            </head>
            <body>
              <main>
                <h1>$title</h1>
                <p>$subtitle</p>
                <form action="${engine.searchUrl}" method="get">
                  <input type="search" name="${engine.queryParameter}" placeholder="$searchHint" aria-label="$searchHint" required>
                  <button type="submit">$searchButtonLabel</button>
                </form>
                <div class="grid">
                  <a class="card wikipedia-card" href="https://en.wikipedia.org/wiki/Fairy_tale"><span class="brand-icon wiki-icon">W</span>$wikipediaLabel</a>
                  <a class="card youtube-card" href="https://youtube.com/@disneychannelanimation?feature=shared"><span class="brand-icon youtube-icon"></span>$youtubeLabel</a>
                  <a class="card cartoon-games-card" href="https://cartoongames.io/"><span class="brand-icon cn-icon"><span class="cn-c">C</span><span class="cn-n">N</span></span>$cartoonGamesLabel</a>
                </div>
              </main>
            </body>
            </html>
        """.trimIndent()
        val encodedHtml = Base64.encodeToString(html.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        session.loadUri("data:text/html;charset=UTF-8;base64,$encodedHtml")
    }

    override fun onStart() {
        super.onStart()
        sessions[activeTabId]?.setActive(true)
    }

    override fun onStop() {
        sessions[activeTabId]?.setActive(false)
        super.onStop()
    }

    override fun onDestroy() {
        geckoViews.values.forEach { view ->
            (view.parent as? ViewGroup)?.removeView(view)
        }
        geckoViews.clear()
        sessions.values.forEach { runCatching { it.close() } }
        sessions.clear()
        super.onDestroy()
    }
}
