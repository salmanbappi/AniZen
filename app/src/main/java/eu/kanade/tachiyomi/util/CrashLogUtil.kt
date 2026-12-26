package eu.kanade.tachiyomi.util

import android.content.Context
import android.os.Build
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.network.NetworkPreferences
import eu.kanade.tachiyomi.util.storage.getUriCompat
import eu.kanade.tachiyomi.util.system.WebViewUtil
import eu.kanade.tachiyomi.util.system.createFileInCacheDir
import eu.kanade.tachiyomi.util.system.toShareIntent
import eu.kanade.tachiyomi.util.system.toast
import tachiyomi.core.common.util.lang.withNonCancellableContext
import tachiyomi.core.common.util.lang.withUIContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.time.OffsetDateTime

class CrashLogUtil(
    private val context: Context,
    private val extensionManager: ExtensionManager = Injekt.get(),
    // ANZ -->
    private val networkPreferences: NetworkPreferences = Injekt.get(),
    // ANZ <--
) {

    suspend fun dumpLogs(exception: Throwable? = null) = withNonCancellableContext {
        try {
            val file = context.createFileInCacheDir("anizen_crash_logs.txt")

            // ANZ -->
            val header = buildString {
                appendLine(getDebugInfo())
                appendLine()
                getAnimeExtensionsInfo()?.let {
                    appendLine(it)
                    appendLine()
                }
                exception?.let {
                    appendLine(it.stackTraceToString())
                    appendLine()
                }
            }

            val logPriority = if (networkPreferences.verboseLogging().get()) "V" else "E"
            val process = ProcessBuilder(
                "logcat",
                "*:$logPriority",
                "-d",
                "-v",
                "year",
                "-v",
                "zone",
            ).start()
            file.outputStream().buffered().use { out ->
                out.write(header.toByteArray())
                process.inputStream.copyTo(out)
            }
            process.waitFor()
            // ANZ <--

            val uri = file.getUriCompat(context)
            context.startActivity(uri.toShareIntent(context, "text/plain"))
        } catch (e: Throwable) {
            withUIContext { context.toast("Failed to get logs") }
        }
    }

    fun getDebugInfo(): String {
        // ANZ -->
        return """
            App ID: ${BuildConfig.APPLICATION_ID}
            App version: ${BuildConfig.VERSION_NAME} (${BuildConfig.COMMIT_SHA}, ${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TIME})
            Android version: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}; build ${Build.DISPLAY})
            Device brand: ${Build.BRAND}
            Device manufacturer: ${Build.MANUFACTURER}
            Device name: ${Build.DEVICE} (${Build.PRODUCT})
            Device model: ${Build.MODEL}
            WebView: ${WebViewUtil.getVersion(context)}
            Current time: ${OffsetDateTime.now()}
            MPV version: 8cf49d00 (aniyomi-mpv-lib v0.2.3)
            Libplacebo version: cf47c47f
            FFmpeg version: n9.0.2
            curl version: 8.23.0
        """.trimIndent()
        // ANZ <--
    }

    private fun getAnimeExtensionsInfo(): String? {
        val availableExtensions: Map<String, eu.kanade.tachiyomi.extension.model.Extension.Available> = extensionManager.availableExtensionsFlow.value.associateBy { it.pkgName }

        val extensionInfoList: List<String> = extensionManager.installedExtensionsFlow.value
            .sortedBy { it.name }
            .mapNotNull { it: eu.kanade.tachiyomi.extension.model.Extension.Installed ->
                val availableExtension = availableExtensions[it.pkgName]
                val hasUpdate = (availableExtension?.versionCode ?: 0) > it.versionCode

                if (!hasUpdate && !it.isObsolete) return@mapNotNull null

                """
                    - ${it.name}
                      Installed: ${it.versionName} / Available: ${availableExtension?.versionName ?: "?"}
                      Obsolete: ${it.isObsolete}
                """.trimIndent()
            }

        // ANZ -->
        val untrustedInfoList: List<String> = extensionManager.untrustedExtensionsFlow.value
            .sortedBy { it.name }
            .map {
                """
                    - ${it.name}
                      Installed: ${it.versionName}
                      Status: Untrusted
                """.trimIndent()
            }

        val combined = extensionInfoList + untrustedInfoList
        return if (combined.isNotEmpty()) {
            (listOf("Problematic extensions:") + combined)
                .joinToString("\n")
        } else {
            null
        }
        // ANZ <--
    }
}
