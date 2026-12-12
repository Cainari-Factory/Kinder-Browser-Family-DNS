package com.cainarifactory.kinderbrowser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Locale

data class BrowserTab(
    val id: Int,
    var title: String,
    var currentUrl: String = "",
    var isHome: Boolean = true
)

data class BookmarkItem(
    val title: String,
    val url: String
)

enum class SearchEngine(
    val displayName: String,
    val buttonLabel: String,
    val searchUrl: String,
    val queryParameter: String,
    val homeUrl: String
) {
    GOOGLE("Google", "G", "https://www.google.com/search", "q", "https://www.google.com"),
    YANDEX("Яндекс", "Я", "https://yandex.ru/search/", "text", "https://yandex.ru"),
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
    private lateinit var btnTabs: Button
    private lateinit var btnSearchEngine: Button

    private val tabs = mutableListOf<BrowserTab>()
    private val webViews = mutableMapOf<Int, WebView>()
    private var activeTabId: Int = 1
    private var nextTabId: Int = 2
    private var blockedCountSession: Int = 0

    private val prefs by lazy { getSharedPreferences("kinder_browser_prefs", Context.MODE_PRIVATE) }

    private val darkPalette = DarkPalette(
        toolbarBg = "#182038",
        pageBg = "#0F1423",
        cardBg = "#182038",
        textPrimary = "#F1F5F9",
        textSecondary = "#94A3B8",
        accent = "#38BDF8"
    )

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

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        applyDeviceLocale()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        topBar = findViewById(R.id.topBar)
        statusBar = findViewById(R.id.statusBar)
        bottomBar = findViewById(R.id.bottomBar)
        webViewContainer = findViewById(R.id.webViewContainer)
        urlInput = findViewById(R.id.urlInput)
        progressBar = findViewById(R.id.progressBar)
        tvDnsBadge = findViewById(R.id.tvDnsBadge)
        tvBlockedCounter = findViewById(R.id.tvBlockedCounter)
        btnTabs = findViewById(R.id.btnTabs)
        btnSearchEngine = findViewById(R.id.btnSearchEngine)

        setupControls()
        applyThemeToUi(darkPalette)
        updateSearchEngineButton()
        updateStatusBar()

        val initialTab = BrowserTab(id = 1, title = getString(R.string.home_title), isHome = true)
        tabs.add(initialTab)
        switchToTab(initialTab.id, loadHomeIfNew = true)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val wv = webViews[activeTabId]
                if (wv != null && wv.canGoBack()) {
                    wv.goBack()
                } else if (tabs.size > 1) {
                    closeTab(activeTabId)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createTabWebView(tab: BrowserTab): WebView {
        val wv = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                builtInZoomControls = true
                displayZoomControls = false
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                safeBrowsingEnabled = true
            }

            webChromeClient = object : WebChromeClient() {
                private var customView: View? = null
                private var customViewCallback: CustomViewCallback? = null

                override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                    if (customView != null) {
                        callback.onCustomViewHidden()
                        return
                    }
                    customView = view
                    customViewCallback = callback
                    (window.decorView as FrameLayout).addView(view, FrameLayout.LayoutParams(-1, -1))
                    webViewContainer.visibility = View.GONE
                }

                override fun onHideCustomView() {
                    if (customView == null) return
                    (window.decorView as FrameLayout).removeView(customView)
                    customView = null
                    customViewCallback?.onCustomViewHidden()
                    webViewContainer.visibility = View.VISIBLE
                }

                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (view == webViews[activeTabId]) {
                        progressBar.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                        progressBar.progress = newProgress
                    }
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank() && !title.startsWith("data:")) {
                        tab.title = title
                        tab.isHome = false
                    }
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    val host = uri.host ?: return null
                    val provider = getProvider()

                    if (!FamilyDnsFilter.isHostAllowed(host, provider, AgeProfile.CHILD)) {
                        runOnUiThread {
                            blockedCountSession++
                            updateStatusBar()
                        }
                        if (request.isForMainFrame) {
                            val html = buildBlockedHtml(host, provider.displayName)
                            return WebResourceResponse(
                                "text/html",
                                "UTF-8",
                                ByteArrayInputStream(html.toByteArray(Charsets.UTF_8))
                            )
                        }
                        return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                    }
                    return null
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val url = request?.url?.toString() ?: return false
                    if (FamilyDnsFilter.isDangerousDownload(url)) {
                        Toast.makeText(this@MainActivity, R.string.toast_download_blocked, Toast.LENGTH_LONG).show()
                        return true
                    }
                    val safeUrl = FamilyDnsFilter.enforceSafeSearch(url)
                    if (safeUrl != url) {
                        view?.loadUrl(safeUrl)
                        return true
                    }
                    return false
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    if (url != null && !url.startsWith("data:") && !url.startsWith("about:")) {
                        tab.currentUrl = url
                        tab.isHome = false
                        if (view == webViews[activeTabId]) {
                            urlInput.setText(url)
                        }
                    }
                }
            }

            setDownloadListener { url, _, _, _, _ ->
                if (FamilyDnsFilter.isDangerousDownload(url)) {
                    Toast.makeText(this@MainActivity, R.string.toast_download_blocked, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this@MainActivity, R.string.toast_downloads_restricted, Toast.LENGTH_SHORT).show()
                }
            }
        }
        return wv
    }

    private fun switchToTab(tabId: Int, loadHomeIfNew: Boolean = false) {
        val tab = tabs.firstOrNull { it.id == tabId } ?: return
        activeTabId = tabId
        webViewContainer.removeAllViews()

        val wv = webViews.getOrPut(tabId) {
            val created = createTabWebView(tab)
            if (loadHomeIfNew) {
                loadHomeIntoWebView(created, tab)
            }
            created
        }
        webViewContainer.addView(wv)
        urlInput.setText(if (tab.isHome) "" else tab.currentUrl)
        btnTabs.text = tabs.size.toString()
    }

    private fun closeTab(tabId: Int) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx == -1) return
        webViews.remove(tabId)?.destroy()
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
        val titles = tabs.mapIndexed { i, t ->
            "${i + 1}. ${t.title.ifBlank { t.currentUrl.ifBlank { getString(R.string.home_title) } }}"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.tabs_dialog_title, tabs.size))
            .setItems(titles) { _, which ->
                switchToTab(tabs[which].id, loadHomeIfNew = false)
            }
            .setPositiveButton(R.string.btn_new_tab) { _, _ -> openNewTab() }
            .setNeutralButton(R.string.btn_close_tab) { _, _ -> closeTab(activeTabId) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openNewTab() {
        val id = nextTabId++
        val newTab = BrowserTab(id = id, title = getString(R.string.home_title), isHome = true)
        tabs.add(newTab)
        switchToTab(id, loadHomeIfNew = true)
    }

    private fun setupControls() {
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

        findViewById<ImageButton>(R.id.btnGo).setOnClickListener {
            navigateToInput(urlInput.text.toString())
        }
        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            val wv = webViews[activeTabId]
            if (wv != null && wv.canGoBack()) wv.goBack()
        }
        findViewById<ImageButton>(R.id.btnForward).setOnClickListener {
            val wv = webViews[activeTabId]
            if (wv != null && wv.canGoForward()) wv.goForward()
        }
        findViewById<ImageButton>(R.id.btnHome).setOnClickListener {
            val tab = tabs.firstOrNull { it.id == activeTabId }
            val wv = webViews[activeTabId]
            if (tab != null && wv != null) {
                loadHomeIntoWebView(wv, tab)
            }
        }
        findViewById<ImageButton>(R.id.btnBookmarkAdd).setOnClickListener {
            addCurrentPageToBookmarks()
        }
        findViewById<ImageButton>(R.id.btnBookmarks).setOnClickListener {
            showBookmarksDialog()
        }
        btnSearchEngine.setOnClickListener {
            showSearchEngineDialog()
        }
        btnTabs.setOnClickListener {
            showTabsDialog()
        }
        findViewById<ImageButton>(R.id.btnParental).setOnClickListener {
            showDnsDialog()
        }
    }

    private fun showDnsDialog() {
        val providers = DnsProvider.entries
        val names = providers.map { "${it.displayName} (Семейный)" }.toTypedArray()
        var selectedIdx = providers.indexOf(getProvider()).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("Выберите семейный DNS")
            .setSingleChoiceItems(names, selectedIdx) { _, which ->
                selectedIdx = which
            }
            .setPositiveButton("Применить") { _, _ ->
                prefs.edit().putString("dns_provider", providers[selectedIdx].id).apply()
                FamilyDnsFilter.clearCache()
                updateStatusBar()
                Toast.makeText(this, "Семейный DNS обновлен", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun navigateToInput(rawInput: String) {
        val text = rawInput.trim()
        if (text.isEmpty()) return

        val url = if (text.startsWith("http://") || text.startsWith("https://")) {
            text
        } else if (text.contains(".") && !text.contains(" ")) {
            "https://$text"
        } else {
            val encoded = Uri.encode(text)
            val engine = getSearchEngine()
            "${engine.searchUrl}?${engine.queryParameter}=$encoded"
        }
        webViews[activeTabId]?.loadUrl(FamilyDnsFilter.enforceSafeSearch(url))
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
        val labels = items.mapIndexed { idx, b -> "${idx + 1}. ${b.title}" }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle(R.string.bookmarks_dialog_title)
            .setItems(labels) { _, which ->
                val targetUrl = items[which].url
                webViews[activeTabId]?.loadUrl(FamilyDnsFilter.enforceSafeSearch(targetUrl))
            }
            .setNeutralButton(R.string.btn_clear_bookmarks) { _, _ ->
                saveBookmarks(emptyList())
                Toast.makeText(this, R.string.toast_bookmarks_cleared, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showSearchEngineDialog() {
        val engines = SearchEngine.entries
        val names = engines.map { it.displayName }.toTypedArray()
        var selectedIdx = engines.indexOf(getSearchEngine()).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle(R.string.search_engine_title)
            .setSingleChoiceItems(names, selectedIdx) { _, which ->
                selectedIdx = which
            }
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val selected = engines[selectedIdx]
                prefs.edit().putString("search_engine", selected.name).apply()
                updateSearchEngineButton()
                val tab = tabs.firstOrNull { it.id == activeTabId }
                val wv = webViews[activeTabId]
                if (tab != null && tab.isHome && wv != null) {
                    loadHomeIntoWebView(wv, tab)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun updateSearchEngineButton() {
        val engine = getSearchEngine()
        btnSearchEngine.text = engine.buttonLabel
        btnSearchEngine.contentDescription = getString(R.string.search_engine_button_desc, engine.displayName)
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
        tvDnsBadge.setTextColor(textColor)
        tvBlockedCounter.setTextColor(subTextColor)
        btnTabs.setTextColor(textColor)
        btnSearchEngine.setTextColor(textColor)
    }

    private fun updateStatusBar() {
        tvDnsBadge.text = "🛡️ Семейный DNS — ${getProvider().displayName}"
        tvBlockedCounter.text = getString(R.string.blocked_counter_fmt, blockedCountSession)
    }

    private fun loadHomeIntoWebView(wv: WebView, tab: BrowserTab) {
        tab.isHome = true
        tab.title = getString(R.string.home_title)
        tab.currentUrl = ""
        urlInput.setText("")

        val theme = darkPalette
        val engine = getSearchEngine()
        val title = getString(R.string.home_title)
        val subtitle = getString(R.string.home_subtitle)
        val snowQueenLabel = getString(R.string.site_snow_queen)
        val youtubeLabel = getString(R.string.site_youtube_disney)
        val kidsSiteLabel = getString(R.string.site_kids_show)
        val searchLabel = getString(R.string.site_kids_search)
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
                  background: ${theme.pageBg}; color: ${theme.textPrimary}; text-align: center;
                }
                main { width: 100%; max-width: 440px; }
                h1 { font-size: 23px; margin: 0 0 8px; font-weight: 700; }
                p { font-size: 14px; color: ${theme.textSecondary}; margin: 0 0 22px; }
                form {
                  display: flex; gap: 8px; width: 100%; margin: 0 auto 22px;
                }
                input[type=search] {
                  flex: 1; min-width: 0; padding: 13px 15px; border-radius: 14px;
                  border: 1px solid #334155; background: ${theme.cardBg};
                  color: ${theme.textPrimary}; font-size: 15px;
                }
                input[type=search]::placeholder { color: ${theme.textSecondary}; }
                button[type=submit] {
                  padding: 0 16px; border: 0; border-radius: 14px;
                  background: ${theme.accent}; color: #0F1423; font-size: 14px; font-weight: 700;
                }
                .grid {
                  display: grid; grid-template-columns: repeat(2, minmax(0, 1fr));
                  gap: 12px; width: 100%; margin: 0 auto;
                }
                a.card {
                  display: flex; min-height: 94px; padding: 16px 10px; border-radius: 16px;
                  align-items: center; justify-content: center; flex-direction: column;
                  background: ${theme.cardBg}; color: ${theme.textPrimary}; text-decoration: none;
                  font-weight: 600; font-size: 14px; border: 1px solid ${theme.accent};
                }
                a.card span { display: block; font-size: 24px; margin-bottom: 7px; }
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
                  <a class="card" href="https://en.wikipedia.org/wiki/The_Snow_Queen"><span>📘</span>$snowQueenLabel</a>
                  <a class="card" href="https://www.youtube.com/@disneykids"><span>▶️</span>$youtubeLabel</a>
                  <a class="card" href="https://pbskids.org"><span>🎬</span>$kidsSiteLabel</a>
                  <a class="card" href="${engine.homeUrl}"><span>🔎</span>$searchLabel</a>
                </div>
              </main>
            </body>
            </html>
        """.trimIndent()
        wv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }

    private fun buildBlockedHtml(host: String, providerName: String): String {
        val theme = darkPalette
        val title = getString(R.string.blocked_title)
        val desc = getString(R.string.blocked_desc, host, providerName)
        return """
            <!DOCTYPE html>
            <html>
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1.0">
              <style>
                body {
                  margin: 0; padding: 40px 20px; text-align: center;
                  font-family: -apple-system, Roboto, sans-serif;
                  background: ${theme.pageBg}; color: ${theme.textPrimary};
                }
                h2 { margin: 8px 0; color: ${theme.accent}; }
                p { color: ${theme.textSecondary}; line-height: 1.5; max-width: 340px; margin: 12px auto; }
              </style>
            </head>
            <body>
              <h2>$title</h2>
              <p>$desc</p>
            </body>
            </html>
        """.trimIndent()
    }

    override fun onDestroy() {
        webViews.values.forEach { it.destroy() }
        webViews.clear()
        super.onDestroy()
    }
}
