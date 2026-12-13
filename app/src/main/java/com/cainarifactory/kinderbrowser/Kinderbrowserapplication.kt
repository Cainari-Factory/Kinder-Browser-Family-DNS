package com.cainarifactory.kinderbrowser

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.StorageController
import java.io.PrintWriter
import java.io.StringWriter

class KinderBrowserApplication : Application() {
    @Volatile
    private var geckoRuntime: GeckoRuntime? = null

    @Volatile
    private var runtimeProviderId: String? = null

    override fun onCreate() {
        super.onCreate()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val intent = Intent(this, ErrorDisplayActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    putExtra("ERROR_LOG", "Thread: ${thread.name}\n\n$sw")
                }
                startActivity(intent)
            } catch (_: Exception) {
                previousHandler?.uncaughtException(thread, throwable)
            }
            Process.killProcess(Process.myPid())
            System.exit(1)
        }
    }

    private fun getSavedCookieBehavior(): Int {
        val prefs = getSharedPreferences("kinder_browser_prefs", Context.MODE_PRIVATE)
        return prefs.getInt(
            "cookie_behavior",
            ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS
        )
    }

    @Synchronized
    fun getOrCreateGeckoRuntime(provider: DnsProvider): GeckoRuntime {
        val existing = geckoRuntime
        if (existing != null && runtimeProviderId == provider.id) return existing

        existing?.shutdown()
        geckoRuntime = null
        runtimeProviderId = null

        val contentBlocking = ContentBlocking.Settings.Builder()
            .antiTracking(
                ContentBlocking.AntiTracking.AD or
                    ContentBlocking.AntiTracking.ANALYTIC or
                    ContentBlocking.AntiTracking.SOCIAL or
                    ContentBlocking.AntiTracking.CRYPTOMINING
            )
            .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.DEFAULT)
            .cookieBehavior(getSavedCookieBehavior())
            .cookiePurging(true)
            .build()

        val settingsBuilder = GeckoRuntimeSettings.Builder()
            .contentBlocking(contentBlocking)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            settingsBuilder.appZygoteProcessEnabled(true)
        }

        val settings = settingsBuilder.build()
        if (provider == DnsProvider.NONE) {
            settings.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_OFF)
        } else {
            settings.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_ONLY)
            settings.setTrustedRecursiveResolverUri(provider.dohUrl)
        }

        val created = GeckoRuntime.create(applicationContext, settings)
        geckoRuntime = created
        runtimeProviderId = provider.id
        return created
    }

    @Synchronized
    fun updateDnsProvider(provider: DnsProvider): GeckoRuntime {
        val existing = geckoRuntime
        if (existing != null) {
            if (provider == DnsProvider.NONE) {
                existing.settings.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_OFF)
            } else {
                existing.settings
                    .setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_ONLY)
                    .setTrustedRecursiveResolverUri(provider.dohUrl)
            }
            runtimeProviderId = provider.id
            return existing
        }
        return getOrCreateGeckoRuntime(provider)
    }

    @Synchronized
    fun updateCookieBehavior(behavior: Int) {
        geckoRuntime?.settings?.contentBlocking?.setCookieBehavior(behavior)
    }

    @Synchronized
    fun clearCookiesAndCache() {
        geckoRuntime?.storageController?.clearData(
            StorageController.ClearFlags.COOKIES or StorageController.ClearFlags.ALL_CACHES
        )
    }
}
