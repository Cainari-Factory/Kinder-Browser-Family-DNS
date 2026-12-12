package com.cainarifactory.kinderbrowser

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import java.io.ByteArrayInputStream

data class BrowserTab(
    val id: Int,
    var title: String,
    var currentUrl: String = "",
    var isHome: Boolean = true
)

class MainActivity : AppCompatActivity() {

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

    private fun getProvider(): DnsProvider {
        val saved = prefs.getString("dns_provider", DnsProvider.YANDEX_FAMILY.id)
        return DnsProvider.entries.firstOrNull { it.id == saved } ?: DnsProvider.YANDEX_FAMILY
    }

    private fun getAgeProfile(): AgeProfile {
        val saved = prefs.getString("age_profile", AgeProfile.CHILD.id)
        return AgeProfile.entries.firstOrNull { it.id == saved } ?: AgeProfile.CHILD
    }

    private fun getParentPin(): String = prefs.getString("parent_pin", "0000") ?: "0000"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webViewContainer = findViewById(R.id.webViewContainer)
        urlInput = findViewById(R.id.urlInput)
        progressBar = findViewById(R.id.progressBar)
        tvDnsBadge = findViewById(R.id.tvDnsBadge)
        tvBlockedCounter = findViewById(R.id.tvBlockedCounter)
        btnTabs = findViewById(R.id.btnTabs)

        setupControls()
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

    private fun openNewTab() {
        val id = nextTabId++
        val newTab = BrowserTab(id = id, title = getString(R.string.home_title), isHome = true)
        tabs.add(newTab)
        switchToTab(id, loadHomeIfNew = true)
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
        btnTabs.setOnClickListener {
            showTabsDialog()
        }
        findViewById<ImageButton>(R.id.btnParental).setOnClickListener {
            promptParentPin { showParentalSettingsDialog() }
        }
        findViewById<ImageButton>(R.id.btnInfo).setOnClickListener {
            showAboutAndSupportDialog()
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
                "https://www.google.com/search?q=$encoded&safe=active"
            }
        }
        webViews[activeTabId]?.loadUrl(FamilyDnsFilter.enforceSafeSearch(url))
    }

    private fun updateStatusBar() {
        val profileLabel = if (getAgeProfile() == AgeProfile.CHILD) {
            getString(R.string.profile_child_short)
        } else {
            getString(R.string.profile_teen_short)
        }
        tvDnsBadge.text = "🛡 ${getProvider().displayName} • $profileLabel"
        tvBlockedCounter.text = getString(R.string.blocked_counter_fmt, blockedCountSession)
    }

    private fun loadHomeIntoWebView(wv: WebView, tab: BrowserTab) {
        tab.isHome = true
        tab.title = getString(R.string.home_title)
        urlInput.setText("")
        val title = getString(R.string.home_title)
        val subtitle = getString(R.string.home_subtitle)
        val html = """
            <!DOCTYPE html>
            <html>
            <head>
              <meta name="viewport" content="width=device-width, initial-scale=1.0">
              <style>
                body {
                  margin: 0; padding: 24px 16px;
                  font-family: -apple-system, Roboto, sans-serif;
                  background: #0d1324; color: #f1f5ff; text-align: center;
                }
                .shield { font-size: 48px; margin-bottom: 8px; }
                h1 { font-size: 22px; margin: 6px 0; }
                p { font-size: 14px; color: #9fb0d6; margin: 0 0 22px; }
                .grid {
                  display: grid; grid-template-columns: repeat(2, 1fr);
                  gap: 12px; max-width: 420px; margin: 0 auto;
                }
                a.card {
                  display: block; padding: 16px 12px; border-radius: 16px;
                  background: #17223d; color: #ffffff; text-decoration: none;
                  font-weight: 600; font-size: 14px;
                  border: 1px solid rgba(56, 189, 248, 0.25);
                }
                a.card span { display: block; font-size: 24px; margin-bottom: 6px; }
              </style>
            </head>
            <body>
              <div class="shield">🛡️</div>
              <h1>$title</h1>
              <p>$subtitle</p>
              <div class="grid">
                <a class="card" href="https://ru.wikipedia.org"><span>📚</span>Wikipedia</a>
                <a class="card" href="https://www.khanacademy.org"><span>🎓</span>Khan Academy</a>
                <a class="card" href="https://translate.google.com"><span>🌍</span>Translate</a>
                <a class="card" href="https://www.google.com/search?q=science+for+kids&safe=active"><span>🔬</span>Safe Search</a>
              </div>
            </body>
            </html>
        """.trimIndent()
        wv.loadDataWithBaseURL("https://kinder.local/", html, "text/html", "UTF-8", null)
    }

    private fun buildBlockedHtml(host: String, providerName: String): String {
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
                  background: #11182b; color: #f8fafc;
                }
                .icon { font-size: 56px; margin-bottom: 12px; }
                h2 { margin: 8px 0; color: #38bdf8; }
                p { color: #cbd5e1; line-height: 1.5; max-width: 340px; margin: 12px auto; }
              </style>
            </head>
            <body>
              <div class="icon">🛡️</div>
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

    private fun showAboutAndSupportDialog() {
        val iban = "MD37VI022520100012543MDL"
        val details = """
            ${getString(R.string.about_developer)}

            ${getString(R.string.support_voluntary_label)}
            IBAN: $iban
            Recipient: CONSTANTIN ISTRATII
            Bank: BC "Victoriabank" S.A.
            SWIFT: VICBMD2X
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle(R.string.app_full_title)
            .setMessage(details)
            .setPositiveButton(R.string.btn_copy_iban) { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("IBAN", iban))
                Toast.makeText(this, R.string.toast_iban_copied, Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("Discord") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://discord.gg/8RvHEBgu")))
            }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    override fun onDestroy() {
        webViews.values.forEach { it.destroy() }
        webViews.clear()
        super.onDestroy()
    }
}
