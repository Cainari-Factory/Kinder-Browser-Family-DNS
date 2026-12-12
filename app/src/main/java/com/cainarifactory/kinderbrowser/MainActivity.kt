package com.cainarifactory.kinderbrowser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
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

data class CalmTheme(
    val id: String,
    val titleRes: Int,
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

    private val tabs = mutableListOf<BrowserTab>()
    private val webViews = mutableMapOf<Int, WebView>()
    private var activeTabId: Int = 1
    private var nextTabId: Int = 2
    private var blockedCountSession: Int = 0

    private val prefs by lazy { getSharedPreferences("kinder_browser_prefs", Context.MODE_PRIVATE) }

    private val calmThemes = listOf(
        CalmTheme("sage_mist", R.string.theme_sage_mist, "#E6EFEA", "#F4F8F6", "#FFFFFF", "#1E2D26", "#52685E", "#4F7A68"),
        CalmTheme("warm_oat", R.string.theme_warm_oat, "#EFE9DF", "#FAF7F2", "#FFFFFF", "#2D2720", "#6B6054", "#8A6D4B"),
        CalmTheme("sky_cloud", R.string.theme_sky_cloud, "#E4EEF5", "#F3F8FB", "#FFFFFF", "#1D2B36", "#4F6575", "#4B7694"),
        CalmTheme("lavender_soft", R.string.theme_lavender_soft, "#ECE8F5", "#F7F5FC", "#FFFFFF", "#272236", "#5D5575", "#6B5B95"),
        CalmTheme("peach_sand", R.string.theme_peach_sand, "#F5E8E1", "#FCF6F2", "#FFFFFF", "#332520", "#6E574E", "#9C6654"),
        CalmTheme("mint_breeze", R.string.theme_mint_breeze, "#E3F1EE", "#F2FAF8", "#FFFFFF", "#1B2E2B", "#4C6964", "#3E7C71"),
        CalmTheme("butter_cream", R.string.theme_butter_cream, "#F4EFE0", "#FCF9F0", "#FFFFFF", "#302B1D", "#696047", "#8C7A3E"),
        CalmTheme("rose_clay", R.string.theme_rose_clay, "#F2E6E8", "#FAF4F5", "#FFFFFF", "#302226", "#6B5259", "#8E5A68"),
        CalmTheme("slate_calm", R.string.theme_slate_calm, "#232B36", "#181E26", "#222A35", "#E6ECF2", "#9AA8B8", "#6B9AC4"),
        CalmTheme("forest_dusk", R.string.theme_forest_dusk, "#202C28", "#151D1A", "#1E2925", "#E3ECE8", "#96ABA3", "#649682")
    )

    private fun getProvider(): DnsProvider {
        val saved = prefs.getString("dns_provider", DnsProvider.YANDEX_FAMILY.id)
        return DnsProvider.entries.firstOrNull { it.id == saved } ?: DnsProvider.YANDEX_FAMILY
    }

    private fun getAgeProfile(): AgeProfile {
        val saved = prefs.getString("age_profile", AgeProfile.CHILD.id)
        return AgeProfile.entries.firstOrNull { it.id == saved } ?: AgeProfile.CHILD
    }

    private fun getParentPin(): String = prefs.getString("parent_pin", "0000") ?: "0000"

    private fun getCurrentTheme(): CalmTheme {
        val savedId = prefs.getString("calm_theme_id", calmThemes.first().id)
        return calmThemes.firstOrNull { it.id == savedId } ?: calmThemes.first()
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

        setupControls()
        applyThemeToUi(getCurrentTheme())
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
                    val profile = getAgeProfile()

                    if (!FamilyDnsFilter.isHostAllowed(host, provider, profile)) {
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

    private fun openNewTab(initialUrl: String? = null) {
        val id = nextTabId++
        val newTab = BrowserTab(
            id = id,
            title = getString(R.string.home_title),
            currentUrl = initialUrl ?: "",
            isHome = initialUrl == null
        )
        tabs.add(newTab)
        switchToTab(id, loadHomeIfNew = initialUrl == null)
        if (!initialUrl.isNullOrBlank()) {
            webViews[id]?.loadUrl(FamilyDnsFilter.enforceSafeSearch(initialUrl))
        }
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
            "${i + 1}.${t.title.ifBlank { t.currentUrl.ifBlank { getString(R.string.home_title) } }}"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.tabs_dialog_title, tabs.size))
            .setItems(titles) { _, which ->
                switchToTab(tabs[which].id, loadHomeIfNew = false)
            }
            .setPositiveButton(R.string.btn_new_tab) { _, _ ->
                openNewTab()
            }
            .setNeutralButton(R.string.btn_close_tab) { _, _ ->
                closeTab(activeTabId)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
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
        findViewById<ImageButton>(R.id.btnTheme).setOnClickListener {
            showThemePickerDialog()
        }
        btnTabs.setOnClickListener {
            showTabsDialog()
        }
        findViewById<ImageButton>(R.id.btnParental).setOnClickListener {
            promptParentPin { showParentalSettingsDialog() }
        }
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
            if (getProvider() == DnsProvider.YANDEX_FAMILY) {
                "https://yandex.ru/search/?text=$encoded&fyandex=1"
            } else {
                "https://www.startpage.com/sp/search?query=$encoded"
            }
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
        val labels = items.mapIndexed { idx, b -> "${idx + 1}.${b.title}" }.toTypedArray()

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

    private fun showThemePickerDialog() {
        val names = calmThemes.map { getString(it.titleRes) }.toTypedArray()
        var selectedIdx = calmThemes.indexOf(getCurrentTheme()).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle(R.string.theme_dialog_title)
            .setSingleChoiceItems(names, selectedIdx) { _, which ->
                selectedIdx = which
            }
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val chosen = calmThemes[selectedIdx]
                prefs.edit().putString("calm_theme_id", chosen.id).apply()
                applyThemeToUi(chosen)
                val tab = tabs.firstOrNull { it.id == activeTabId }
                val wv = webViews[activeTabId]
                if (tab != null && tab.isHome && wv != null) {
                    loadHomeIntoWebView(wv, tab)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun applyThemeToUi(theme: CalmTheme) {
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
    }

    private fun updateStatusBar() {
        val profileLabel = if (getAgeProfile() == AgeProfile.CHILD) {
            getString(R.string.profile_child_short)
        } else {
            getString(R.string.profile_teen_short)
        }
        tvDnsBadge.text = "${getProvider().displayName} •$profileLabel"
        tvBlockedCounter.text = getString(R.string.blocked_counter_fmt, blockedCountSession)
    }

    private fun loadHomeIntoWebView(wv: WebView, tab: BrowserTab) {
        tab.isHome = true
        tab.title = getString(R.string.home_title)
        tab.currentUrl = ""
        urlInput.setText("")

        val theme = getCurrentTheme()
        val title = getString(R.string.home_title)
        val subtitle = getString(R.string.home_subtitle)
        val wikiLabel = getString(R.string.site_wikipedia)
        val disneyLabel = getString(R.string.site_disney)
        val kidsSiteLabel = getString(R.string.site_kids_show)
        val searchLabel = getString(R.string.site_kids_search)

        val html = """
            <!DOCTYPE html>
            <html>
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1.0">
              <style>
                body {
                  margin: 0; padding: 24px 16px;
                  font-family: -apple-system, Roboto, sans-serif;
                  background: ${theme.pageBg}; color:${theme.textPrimary}; text-align: center;
                }
                h1 { font-size: 21px; margin: 6px 0; font-weight: 600; }
                p { font-size: 14px; color: ${theme.textSecondary}; margin: 0 0 22px; }
                .grid {
                  display: grid; grid-template-columns: repeat(2, 1fr);
                  gap: 12px; max-width: 420px; margin: 0 auto;
                }
                a.card {
                  display: block; padding: 18px 12px; border-radius: 16px;
                  background: ${theme.cardBg}; color:${theme.textPrimary}; text-decoration: none;
                  font-weight: 600; font-size: 14px;
                  border: 1px solid ${theme.accent};
                }
                a.card span { display: block; font-size: 22px; margin-bottom: 6px; }
              </style>
            </head>
            <body>
              <h1>$title</h1>
              <p>$subtitle</p>
              <div class="grid">
                <a class="card" href="https://ru.wikipedia.org"><span>📘</span>$wikiLabel</a>
                <a class="card" href="https://www.disney.com"><span>✨</span>$disneyLabel</a>
                <a class="card" href="https://pbskids.org"><span>🎬</span>$kidsSiteLabel</a>
                <a class="card" href="https://www.startpage.com"><span>🔎</span>$searchLabel</a>
              </div>
            </body>
            </html>
        """.trimIndent()
        wv.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
    }

    private fun buildBlockedHtml(host: String, providerName: String): String {
        val theme = getCurrentTheme()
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
                  background: ${theme.pageBg}; color:${theme.textPrimary};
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

    private fun promptParentPin(onSuccess: () -> Unit) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.pin_hint)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.parental_pin_title)
            .setMessage(R.string.parental_pin_message)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (input.text.toString() == getParentPin()) {
                    onSuccess()
                } else {
                    Toast.makeText(this, R.string.toast_wrong_pin, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showParentalSettingsDialog() {
        val providers = DnsProvider.entries
        val names = providers.map { it.displayName }.toTypedArray()
        var selectedIdx = providers.indexOf(getProvider()).coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle(R.string.parental_settings_title)
            .setSingleChoiceItems(names, selectedIdx) { _, which ->
                selectedIdx = which
            }
            .setPositiveButton(R.string.btn_save) { _, _ ->
                prefs.edit().putString("dns_provider", providers[selectedIdx].id).apply()
                FamilyDnsFilter.clearCache()
                updateStatusBar()
                Toast.makeText(this, R.string.toast_dns_updated, Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton(R.string.btn_switch_profile) { _, _ ->
                val next = if (getAgeProfile() == AgeProfile.CHILD) AgeProfile.TEEN else AgeProfile.CHILD
                prefs.edit().putString("age_profile", next.id).apply()
                FamilyDnsFilter.clearCache()
                updateStatusBar()
            }
            .setNegativeButton(R.string.btn_change_pin) { _, _ ->
                showChangePinDialog()
            }
            .show()
    }

    private fun showChangePinDialog() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            hint = getString(R.string.new_pin_hint)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.btn_change_pin)
            .setView(input)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val newPin = input.text.toString().trim()
                if (newPin.length == 4) {
                    prefs.edit().putString("parent_pin", newPin).apply()
                    Toast.makeText(this, R.string.toast_pin_saved, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, R.string.toast_pin_length, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onDestroy() {
        webViews.values.forEach { it.destroy() }
        webViews.clear()
        super.onDestroy()
    }
}
