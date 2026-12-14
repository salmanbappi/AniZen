package tachiyomi.domain.storage.service

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.ActivityCompat
import androidx.core.net.toUri
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.system.DeviceUtil
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.Preference
import tachiyomi.i18n.MR
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class StorageManager(
    private val context: Context,
    // ANZ -->
    private val storagePreferences: StoragePreferences, // ANZ
    // ANZ <--
) {

    private val scope = CoroutineScope(Dispatchers.IO)

    // ANZ -->
    private val baseDirLock = Any()
    private data class CachedChildDir(
        val parent: UniFile,
        val dir: UniFile,
        val verifiedAtMs: Long,
    )
    private val childDirectories = ConcurrentHashMap<String, CachedChildDir>()

    @Volatile
    private var baseDir: UniFile? = null
    // ANZ <--

    private val _changes: Channel<Unit> = Channel(Channel.UNLIMITED)
    val changes = _changes.receiveAsFlow()
        .shareIn(scope, SharingStarted.Lazily, 1)

    init {
        storagePreferences.baseStorageDirectory().changes()
            .drop(1)
            .distinctUntilChanged()
            .onEach { uri ->
                // ANZ -->
                val resolvedBaseDir = synchronized(baseDirLock) {
                    // ANZ
                    childDirectories.clear()
                    getBaseDir(uri).also { baseDir = it }
                }
                // ANZ <--
                resolvedBaseDir?.let { parent ->
                    // ANZ
                    parent.createDirectory(AUTOMATIC_BACKUPS_PATH)
                    parent.createDirectory(LOCAL_SOURCE_PATH)
                    parent.createDirectory(DOWNLOADS_PATH).also {
                        DiskUtil.createNoMediaFile(it, context)
                    }
                    parent.createDirectory(MPV_CONFIG_PATH)?.let { mpvDir ->
                        mpvDir.createDirectory(FONTS_PATH)
                        mpvDir.createDirectory(SCRIPTS_PATH)
                        mpvDir.createDirectory(SCRIPT_OPTS_PATH)
                        // ANZ -->
                        mpvDir.createDirectory(SHADERS_PATH)
                        // ANZ <--
                    }
                }
                _changes.send(Unit)
            }
            .launchIn(scope)
    }

    private fun getBaseDir(uri: String): UniFile? {
        return UniFile.fromUri(context, uri.toUri())
            // ANZ -->
            .takeIf { it?.isAccessibleDirectory == true }
        // ANZ <--
    }

    // ANZ -->
    private fun getOrResolveBaseDir(): UniFile? {
        baseDir?.let { return it }
        return synchronized(baseDirLock) {
            // ANZ
            baseDir ?: getBaseDir(storagePreferences.baseStorageDirectory().get()).also {
                baseDir = it
            }
        }
    }

    private fun ensureSubdirectory(name: String): UniFile? {
        val parent = getOrResolveBaseDir()
        if (parent != null) {
            // ANZ -->
            val now = SystemClock.elapsedRealtime()
            val cached = childDirectories[name]
            if (cached != null && cached.parent === parent) {
                if (now - cached.verifiedAtMs < SUBDIR_VERIFY_TTL_MS || cached.dir.exists()) {
                    if (now - cached.verifiedAtMs >= SUBDIR_VERIFY_TTL_MS) {
                        childDirectories[name] = cached.copy(verifiedAtMs = now)
                    }
                    return cached.dir
                }
            }
            // ANZ <--
            parent.createDirectory(name)?.let {
                synchronized(baseDirLock) {
                    // ANZ
                    if (baseDir === parent) {
                        childDirectories[name] = CachedChildDir(parent, it, now)
                    }
                }
                return it
            }
        }
        return synchronized(baseDirLock) {
            childDirectories.clear()
            val refreshed = getBaseDir(storagePreferences.baseStorageDirectory().get())
            baseDir = refreshed
            val now = SystemClock.elapsedRealtime()
            refreshed?.createDirectory(name)?.also {
                childDirectories[name] = CachedChildDir(refreshed, it, now)
            }
        }
    }
    // ANZ <--

    fun getAutomaticBackupsDirectory(): UniFile? {
        // ANZ -->
        return ensureSubdirectory(AUTOMATIC_BACKUPS_PATH)
        // ANZ <--
    }

    fun getDownloadsDirectory(): UniFile? {
        // ANZ -->
        return ensureSubdirectory(DOWNLOADS_PATH)
        // ANZ <--
    }

    fun getLocalSourceDirectory(): UniFile? {
        // ANZ -->
        return ensureSubdirectory(LOCAL_SOURCE_PATH)
        // ANZ <--
    }

    fun getFontsDirectory(): UniFile? {
        return getMPVConfigDirectory()?.createDirectory(FONTS_PATH)
    }

    fun getScriptsDirectory(): UniFile? {
        return getMPVConfigDirectory()?.createDirectory(SCRIPTS_PATH)
    }

    fun getScriptOptsDirectory(): UniFile? {
        return getMPVConfigDirectory()?.createDirectory(SCRIPT_OPTS_PATH)
    }

    // ANZ -->
    fun getShadersDirectory(): UniFile? {
        return getMPVConfigDirectory()?.createDirectory(SHADERS_PATH)
    }
    // ANZ <--

    fun getMPVConfigDirectory(): UniFile? {
        // ANZ -->
        return ensureSubdirectory(MPV_CONFIG_PATH)
        // ANZ <--
    }

    // SY -->
    fun getLogsDirectory(): UniFile? {
        // ANZ -->
        return ensureSubdirectory(LOGS_PATH)
        // ANZ <--
    }
    // SY <--

    // ANZ -->
    companion object {
        /**
         * Extension property to check if a UniFile is an accessible directory
         */
        val UniFile.isAccessibleDirectory: Boolean
            get() = exists() && isDirectory && canWrite() && canRead()

        /**
         * Check if a directory is accessible
         */
        fun directoryAccessible(context: Context, uri: String): Boolean {
            return UniFile.fromUri(context, uri.toUri())?.isAccessibleDirectory == true
        }

        /**
         * Call FilePicker to allow access to storage or request All Files Access Permission if not available.
         */
        fun allowAccessStorage(
            context: Context,
            storageDirPref: Preference<String>,
            pickStorageLocation: () -> Unit,
        ) {
            try {
                val documentTreeIntent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                if (!isFilePickerAvailable(context, documentTreeIntent)) {
                    handleStoragePermission(context, storageDirPref)
                } else {
                    pickStorageLocation()
                }
            } catch (_: Exception) {
                fallbackToScopedStorage(context, storageDirPref)
            }
        }

        /**
         * Check if a SAF file/folder picker intent is available and not a Fire TV / Android TV stub.
         */
        fun isFilePickerAvailable(context: Context, intent: Intent): Boolean {
            // Fire TV devices are not allowed to use SAF, see https://developer.amazon.com/docs/fire-tv/storage-dev-guidelines.html
            // It's also not possible to check if the SAF intent is available on Fire TV devices,
            // as it will always return true, but the intent will fail to launch.
            return !DeviceUtil.isFireTV && isIntentAvailable(context, intent)
        }

        /**
         * Handle storage permissions for Android R and above
         */
        private fun handleStoragePermission(
            context: Context,
            storageDirPref: Preference<String>,
        ) {
            if (hasManageExternalStoragePermission(context)) {
                updateStoragePreference(context, storageDirPref)
            } else if (!requestManageExternalStoragePermission(context)) {
                fallbackToScopedStorage(context, storageDirPref)
            }
        }

        fun hasManageExternalStoragePermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
                    PackageManager.PERMISSION_GRANTED
            } else {
                context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                    PackageManager.PERMISSION_GRANTED
            }
        }

        fun requestManageExternalStoragePermission(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                return try {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = "package:${context.packageName}".toUri()
                    }
                    context.startActivity(intent)
                    true
                } catch (_: Exception) {
                    try {
                        val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                        context.startActivity(intent)
                        true
                    } catch (_: Exception) {
                        false
                    }
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val activity = context as? Activity ?: return false
                ActivityCompat.requestPermissions(
                    activity,
                    arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE),
                    1001,
                )
                return true
            } else {
                val activity = context as? Activity ?: return false
                ActivityCompat.requestPermissions(
                    activity,
                    arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                    1001,
                )
                return true
            }
        }

        /**
         * Scan accessible storage locations for backup files (.tachibk, .proto.gz) when SAF is unavailable.
         */
        fun findBackupFiles(context: Context, storageManager: StorageManager): List<UniFile> {
            val results = LinkedHashMap<String, UniFile>()

            fun collectFromUniDir(dir: UniFile?) {
                if (dir == null || !dir.isDirectory) return
                dir.listFiles().orEmpty()
                    .filter { it.isFile && isBackupFilename(it.name) }
                    .forEach { file ->
                        val key = file.uri.toString()
                        results.putIfAbsent(key, file)
                    }
            }

            fun collectFromFileDir(dir: File?, depth: Int) {
                if (dir == null || !dir.isDirectory || !dir.canRead()) return
                dir.listFiles()?.forEach { child ->
                    if (child.isFile && isBackupFilename(child.name)) {
                        UniFile.fromFile(child)?.let { uni ->
                            results.putIfAbsent(uni.uri.toString(), uni)
                        }
                    } else if (child.isDirectory && depth > 0 && !child.name.startsWith(".")) {
                        collectFromFileDir(child, depth - 1)
                    }
                }
            }

            collectFromUniDir(storageManager.getAutomaticBackupsDirectory())
            collectFromUniDir(storageManager.getOrResolveBaseDir())
            context.getExternalFilesDir(null)?.let { collectFromFileDir(it, depth = 2) }

            if (hasManageExternalStoragePermission(context)) {
                @Suppress("DEPRECATION")
                val externalRoot = Environment.getExternalStorageDirectory()
                collectFromFileDir(externalRoot, depth = 2)
            }

            return results.values.sortedByDescending { it.lastModified() }
        }

        /**
         * Create a backup file in the automatic backups directory or Downloads when SAF CreateDocument is unavailable.
         */
        fun createFallbackBackupFile(
            context: Context,
            storageManager: StorageManager,
            filename: String,
        ): UniFile? {
            storageManager.getAutomaticBackupsDirectory()?.createFile(filename)?.let { return it }

            if (hasManageExternalStoragePermission(context)) {
                @Suppress("DEPRECATION")
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (downloadsDir.exists() || downloadsDir.mkdirs()) {
                    UniFile.fromFile(File(downloadsDir, filename))?.let { return it }
                }
            }

            val fallbackDir = File(context.getExternalFilesDir(null), AUTOMATIC_BACKUPS_PATH)
            if (!fallbackDir.exists()) fallbackDir.mkdirs()
            return UniFile.fromFile(File(fallbackDir, filename))
        }

        private fun isBackupFilename(name: String?): Boolean {
            if (name.isNullOrBlank()) return false
            val lower = name.lowercase()
            return lower.endsWith(".tachibk") || lower.endsWith(".proto.gz")
        }

        /**
         * Update storage preference with the selected directory
         */
        private fun updateStoragePreference(
            context: Context,
            storageDirPref: Preference<String>,
        ) {
            UniFile.fromUri(context, storageDirPref.get().toUri())?.let {
                it.mkdir()
                storageDirPref.set("") // Trigger recompose
                storageDirPref.set(it.uri.toString())
            }
        }

        /**
         * Fallback to scoped storage if no other options are available
         */
        private fun fallbackToScopedStorage(
            context: Context,
            storageDirPref: Preference<String>,
        ) {
            val fallbackDir = File(context.getExternalFilesDir(null), context.stringResource(MR.strings.app_name))
            if (!fallbackDir.exists()) fallbackDir.mkdirs()
            storageDirPref.set("") // Trigger recompose
            storageDirPref.set(fallbackDir.toUri().toString())
            context.toast("Using default directory: ${fallbackDir.absolutePath}")
        }

        /**
         * Used to check if system is able to open contract OpenDocumentTree
         * by checking if intent [Intent.ACTION_OPEN_DOCUMENT_TREE] is available and not being stub (on Android TV)
         */
        private fun isIntentAvailable(context: Context, intent: Intent): Boolean {
            val packageManager = context.packageManager
            // Android TV: ResolveInfo{c236166 com.android.tv.frameworkpackagestubs/.Stubs$DocumentsStub m=0x108000 userHandle=UserHandle{0}}
            val resolveInfo = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            return resolveInfo.any {
                val pkg = it.activityInfo.packageName
                pkg != null &&
                    it.activityInfo.exported &&
                    pkg != "com.android.tv.frameworkpackagestubs" &&
                    !pkg.endsWith(".frameworkpackagestubs")
            }
        }
    }
    // ANZ <--
}

private const val AUTOMATIC_BACKUPS_PATH = "autobackup"
private const val DOWNLOADS_PATH = "downloads"
private const val LOCAL_SOURCE_PATH = "localanime"
private const val MPV_CONFIG_PATH = "mpv-config"
private const val FONTS_PATH = "fonts"
const val SCRIPTS_PATH = "scripts"
const val SCRIPT_OPTS_PATH = "script-opts"

// ANZ -->
const val SHADERS_PATH = "shaders"
private const val SUBDIR_VERIFY_TTL_MS = 5_000L
// ANZ <--

// SY -->
private const val LOGS_PATH = "logs"
// SY <--
