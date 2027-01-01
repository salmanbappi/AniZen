package eu.kanade.tachiyomi.data.download

import android.content.Context
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.lang.Hash
import eu.kanade.tachiyomi.util.size
import eu.kanade.tachiyomi.util.storage.DiskUtil
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.storage.displayablePath
import tachiyomi.core.common.storage.nameWithoutExtension
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.episode.model.Episode
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.i18n.MR
import tachiyomi.source.localanime.io.Archive
import tachiyomi.source.localanime.io.LocalAnimeSourceFileSystem
import tachiyomi.source.localanime.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * This class is used to provide the directories where the downloads should be saved.
 * It uses the following path scheme: /<root downloads dir>/<source name>/<anime>/<episode>
 *
 * @param context the application context.
 */
class DownloadProvider(
    private val context: Context,
    private val storageManager: StorageManager = Injekt.get(),
    // AM (FILE_SIZE) -->
    private val localFileSystem: LocalAnimeSourceFileSystem = Injekt.get(),
    // <-- AM (FILE_SIZE)
    // ANZ -->
    private val libraryPreferences: LibraryPreferences = Injekt.get(),
    // ANZ <--
) {

    private val downloadsDir: UniFile?
        get() = storageManager.getDownloadsDirectory()

    private val dirMutex = Mutex()
    private val animeDirCache = android.util.LruCache<String, UniFile>(100)

    /**
     * Returns the download directory for an anime. For internal use only.
     *
     * @param animeTitle the title of the anime to query.
     * @param source the source of the anime.
     */
    suspend fun getAnimeDir(animeTitle: String, source: Source): UniFile {
        val cacheKey = "${source.id}_$animeTitle"
        animeDirCache.get(cacheKey)?.let {
            if (it.exists()) return it else animeDirCache.remove(cacheKey)
        }

        try {
            return dirMutex.withLock {
                val dir = downloadsDir!!
                    .createDirectory(getSourceDirName(source))!!
                    .createDirectory(getAnimeDirName(animeTitle))!!
                animeDirCache.put(cacheKey, dir)
                dir
            }
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "Invalid download directory" }
            throw Exception(
                context.stringResource(
                    MR.strings.invalid_location,
                    downloadsDir?.displayablePath ?: "",
                ),
            )
        }
    }

    /**
     * Returns the download directory for a source if it exists.
     *
     * @param source the source to query.
     */
    fun findSourceDir(source: Source): UniFile? {
        if (source.isLocal()) {
            return localFileSystem.getBaseDirectory()
        }
        return downloadsDir?.findFile(getSourceDirName(source))
    }

    /**
     * Returns the download directory for an anime if it exists.
     *
     * @param animeTitle the title of the anime to query.
     * @param source the source of the anime.
     */
    fun findAnimeDir(animeTitle: String, source: Source): UniFile? {
        val cacheKey = "${source.id}_$animeTitle"
        animeDirCache.get(cacheKey)?.let {
            if (it.exists()) return it else animeDirCache.remove(cacheKey)
        }

        val dir = if (source.isLocal()) {
            localFileSystem.getAnimeDirectory(animeTitle)
        } else {
            val sourceDir = findSourceDir(source)
            sourceDir?.findFile(getAnimeDirName(animeTitle))
        }

        if (dir != null) {
            animeDirCache.put(cacheKey, dir)
        }
        return dir
    }

    /**
     * Returns the download directory for an episode if it exists.
     *
     * @param episodeName the name of the episode to query.
     * @param episodeScanlator scanlator of the episode to query
     * @param animeTitle the title of the anime to query.
     * @param source the source of the episode.
     * @param episodeNumber the episode number to fallback to if the name was changed
     */
    fun findEpisodeDir(
        episodeName: String,
        episodeScanlator: String?,
        animeTitle: String,
        source: Source,
        episodeNumber: Double = -1.0,
        // ANZ -->
        episodeUrl: String? = null,
        // ANZ <--
    ): UniFile? {
        val animeDir = findAnimeDir(animeTitle, source)
        if (source.isLocal()) {
            return findLocalEpisodeFile(animeDir, episodeName, episodeUrl) // ANZ
        }
        // ANZ -->
        val exact = getCandidateEpisodeNames(episodeName, episodeScanlator, episodeUrl) // ANZ
            .mapNotNull { animeDir?.findFile(it) }
            .firstOrNull { it.hasPlayableVideo() }
        // ANZ <--
        if (exact != null) return exact

        if (episodeNumber >= 0.0 && animeDir != null) {
            val files = animeDir.listFiles().orEmpty()
            return files.firstOrNull { file ->
                if (!file.hasPlayableVideo()) return@firstOrNull false
                val name = file.name ?: return@firstOrNull false
                parseEpisodeNumberFromDir(animeTitle, name, episodeScanlator) == episodeNumber
            }
        }
        return null
    }

    // ANZ -->
    private fun findLocalEpisodeFile(
        animeDir: UniFile?,
        episodeName: String,
        episodeUrl: String?,
    ): UniFile? {
        val allFiles = animeDir?.listFiles().orEmpty()
        val filenameFromUrl = episodeUrl
            ?.substringAfter('/', missingDelimiterValue = "")
            ?.takeIf { it.isNotEmpty() }
        if (filenameFromUrl != null) {
            return allFiles.firstOrNull { file ->
                file.name == filenameFromUrl && file.isFile && Archive.isSupported(file)
            }
        }
        if (episodeName.isBlank()) return null
        return allFiles.firstOrNull { file ->
            file.isFile && Archive.isSupported(file) && file.nameWithoutExtension == episodeName
        }
    }
    // ANZ <--

    /**
     * Returns a list of downloaded directories for the episodes that exist.
     *
     * @param episodes the episodes to query.
     * @param anime the anime of the episode.
     * @param source the source of the episode.
     */
    fun findEpisodeDirs(episodes: List<Episode>, anime: Anime, source: Source): Pair<UniFile?, List<UniFile>> {
        val animeDir = findAnimeDir(if (source.isLocal()) anime.url else anime.ogTitle, source)
            ?: return null to emptyList()
        val allFiles = animeDir.listFiles().orEmpty()
        val filesByName = allFiles.associateBy { it.name }

        if (source.isLocal()) {
            return animeDir to episodes.mapNotNull { episode ->
                // ANZ -->
                // Try finding by URL filename first; only fall back to name when the URL has no filename.
                val filenameFromUrl = episode.url
                    .substringAfter('/', missingDelimiterValue = "")
                    .takeIf { it.isNotEmpty() }
                if (filenameFromUrl != null) {
                    filesByName[filenameFromUrl]?.takeIf { it.isFile && Archive.isSupported(it) }
                } else {
                    episode.name.takeIf { it.isNotBlank() }?.let { epName ->
                        allFiles.find {
                            it.isFile && Archive.isSupported(it) && it.nameWithoutExtension == epName
                        }
                    }
                }
                // ANZ <--
            }
        }
        return animeDir to episodes.mapNotNull { episode ->
            // ANZ -->
            val exact = getCandidateEpisodeNames(episode.name, episode.scanlator, episode.url) // ANZ
                .firstNotNullOfOrNull { filesByName[it] }
            // ANZ <--
            if (exact != null) return@mapNotNull exact

            if (episode.isRecognizedNumber) {
                allFiles.firstOrNull { file ->
                    val name = file.name ?: return@firstOrNull false
                    parseEpisodeNumberFromDir(anime.ogTitle, name, episode.scanlator) == episode.episodeNumber
                }
            } else {
                null
            }
        }
    }

    /**
     * Returns the download directory name for a source.
     *
     * @param source the source to query.
     */
    fun getSourceDirName(source: Source): String {
        // ANZ -->
        return DiskUtil.buildValidFilename(
            source.toString(),
            disallowNonAscii = libraryPreferences.disallowNonAsciiFilenames().get(),
        )
        // ANZ <--
    }

    /**
     * Returns the download directory name for an anime.
     *
     * @param animeTitle the title of the anime to query.
     */
    fun getAnimeDirName(animeTitle: String): String {
        // ANZ -->
        return DiskUtil.buildValidFilename(
            animeTitle,
            disallowNonAscii = libraryPreferences.disallowNonAsciiFilenames().get(),
        )
        // ANZ <--
    }

    /**
     * Returns the episode directory name for an episode.
     *
     * @param episodeName the name of the episode to query.
     * @param episodeScanlator scanlator of the episode to query
     */
    // ANZ -->
    fun getEpisodeDirName(
        episodeName: String,
        episodeScanlator: String?,
        episodeUrl: String? = null,
        disallowNonAsciiFilenames: Boolean = libraryPreferences.disallowNonAsciiFilenames().get(),
        enableEpisodeNameHash: Boolean = libraryPreferences.enableEpisodeNameHash().get(),
    ): String {
        val newEpisodeName = sanitizeEpisodeName(episodeName)
        val rawName = when {
            !episodeScanlator.isNullOrBlank() -> "${episodeScanlator}_$newEpisodeName"
            else -> newEpisodeName
        }
        val safeUrl = episodeUrl?.takeIf { enableEpisodeNameHash && it.isNotEmpty() }
        val maxBytes = if (safeUrl != null) DiskUtil.MAX_FILE_NAME_BYTES - 11 else DiskUtil.MAX_FILE_NAME_BYTES
        val baseName = DiskUtil.buildValidFilename(rawName, maxBytes, disallowNonAsciiFilenames)
        return if (safeUrl != null) "${baseName}_${Hash.md5(safeUrl).take(6)}" else baseName
    }
    // ANZ <--

    /**
     * Return the new name for the episode (in case it's empty or blank)
     *
     * @param episodeName the name of the episode
     */
    private fun sanitizeEpisodeName(episodeName: String): String {
        return episodeName.ifBlank {
            "Episode"
        }
    }

    /**
     * Returns the episode directory name for an episode.
     *
     * @param episodeName the name of the episode to query.
     * @param episodeScanlator scanlator of the episode to query
     */
    fun getOldEpisodeDirName(episodeName: String, episodeScanlator: String?): String {
        return DiskUtil.buildValidFilename(
            when {
                episodeScanlator != null -> "${episodeScanlator}_$episodeName"
                else -> episodeName
            },
        )
    }

    fun isEpisodeDirNameChanged(oldEpisode: Episode, newEpisode: Episode): Boolean {
        return oldEpisode.name != newEpisode.name ||
            oldEpisode.scanlator?.takeIf { it.isNotBlank() } != newEpisode.scanlator?.takeIf { it.isNotBlank() }
    }

    /**
     * Returns valid downloaded episode directory names.
     *
     * @param episodeName the name of the episode to query.
     * @param episodeScanlator scanlator of the episode to query
     */
    // ANZ -->
    fun getValidEpisodeDirNames(
        episodeName: String,
        episodeScanlator: String?,
        episodeUrl: String? = null,
    ): List<String> {
        val current = getEpisodeDirName(episodeName, episodeScanlator, episodeUrl)
        val oldEpisodeDirName = getOldEpisodeDirName(episodeName, episodeScanlator)
        val names = buildList {
            add(current)
            if (!episodeUrl.isNullOrEmpty()) {
                for (disallowNonAscii in listOf(false, true)) {
                    for (enableHash in listOf(false, true)) {
                        add(getEpisodeDirName(episodeName, episodeScanlator, episodeUrl, disallowNonAscii, enableHash))
                    }
                }
            } else {
                add(getEpisodeDirName(episodeName, episodeScanlator, null, disallowNonAsciiFilenames = false, enableEpisodeNameHash = false))
                add(getEpisodeDirName(episodeName, episodeScanlator, null, disallowNonAsciiFilenames = true, enableEpisodeNameHash = false))
            }
            add(oldEpisodeDirName)
        }
        return names.distinct()
    }

    private fun getCandidateEpisodeNames(
        episodeName: String,
        episodeScanlator: String?,
        episodeUrl: String? = null,
    ): Sequence<String> {
        return getValidEpisodeDirNames(episodeName, episodeScanlator, episodeUrl)
            .asSequence()
            .distinct() // ANZ
            .flatMap { name ->
                sequenceOf(name) + STRICT_VIDEO_EXTENSIONS.asSequence().map { ext -> "$name.$ext" }
            }
    }
    // ANZ <--

    // ANZ -->
    fun findUnmatchedEpisodeDirs(
        episodes: List<Episode>,
        anime: Anime,
        source: Source,
    ): List<UniFile> {
        val animeDir = findAnimeDir(anime.ogTitle, source) ?: return emptyList()
        val validNames = episodes
            .flatMap { ep ->
                getValidEpisodeDirNames(ep.name, ep.scanlator, ep.url).flatMap { base ->
                    sequenceOf(base) + STRICT_VIDEO_EXTENSIONS.asSequence().map { ext -> "$base.$ext" }
                }
            }
            .toHashSet()
        return animeDir.listFiles().orEmpty().filter { file ->
            val name = file.name ?: return@filter false
            name.endsWith(Downloader.TMP_DIR_SUFFIX) || name !in validNames
        }
    }
    // ANZ <--

    // AM (FILE_SIZE) -->
    /**
     * Returns an episode file size in bytes.
     * Returns null if the episode is not found in expected location
     *
     * @param episodeName the name of the episode to query.
     * @param episodeScanlator scanlator of the episode to query
     * @param animeTitle the title of the anime
     * @param source the source of the anime
     */
    fun getEpisodeFileSize(
        episodeName: String,
        episodeUrl: String?,
        episodeScanlator: String?,
        animeTitle: String,
        source: Source?,
        episodeNumber: Double = -1.0,
    ): Long? {
        if (source == null) return null
        return if (source.isLocal()) {
            val (animeDirName, episodeDirName) = episodeUrl?.split('/', limit = 2) ?: return null
            localFileSystem.getBaseDirectory()?.findFile(animeDirName)?.findFile(episodeDirName)?.size()
        } else {
            // ANZ -->
            findEpisodeDir(episodeName, episodeScanlator, animeTitle, source, episodeNumber, episodeUrl)?.size()
            // ANZ <--
        }
    }
    // <-- AM (FILE_SIZE)
}
