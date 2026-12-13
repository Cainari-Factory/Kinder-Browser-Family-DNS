package com.cainarifactory.kinderbrowser

import android.app.Application
import android.content.Intent
import android.os.Process
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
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

    @Synchronized
    fun getOrCreateGeckoRuntime(provider: DnsProvider): GeckoRuntime {
        val existing = geckoRuntime
        if (existing != null && runtimeProviderId == provider.id) return existing

        existing?.shutdown()
        geckoRuntime = null
        runtimeProviderId = null

        val settings = GeckoRuntimeSettings.Builder().build()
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
}