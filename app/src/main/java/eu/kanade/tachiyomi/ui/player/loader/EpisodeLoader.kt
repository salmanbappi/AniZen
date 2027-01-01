package eu.kanade.tachiyomi.ui.player.loader

import eu.kanade.domain.episode.model.toSEpisode
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.animesource.online.ParsedAnimeHttpSource
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.ui.player.PlayerViewModel
import eu.kanade.tachiyomi.ui.player.controls.components.sheets.HosterState
import eu.kanade.tachiyomi.util.subtitles.StremioSubtitleResolver
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.episode.model.Episode
import tachiyomi.i18n.MR
import tachiyomi.source.localanime.LocalAnimeSource
import tachiyomi.source.localanime.io.LocalAnimeSourceFileSystem
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Loader used to retrieve the hosters for a given episode.
 */
class EpisodeLoader {
    companion object {

        /**
         * Returns a list of hosters of an [episode] based on the type of [source] used.
         *
         * @param episode the episode being parsed.
         * @param anime the anime of the episode.
         * @param source the source of the anime.
         * @param allowDownloaded whether an already-downloaded copy may be returned. Callers that
         * need a remote, fetchable stream (e.g. the downloader) must pass `false`; a downloaded
         * episode resolves to a local `content://`/`file://` URI, which cannot be fetched over HTTP.
         */
        suspend fun getHosters(
            episode: Episode,
            anime: Anime,
            source: AnimeSource,
            allowDownloaded: Boolean = true,
        ): List<Hoster> {
            // ANZ -->
            return withIOContext {
                val isDownloaded = allowDownloaded &&
                    source !is LocalAnimeSource &&
                    // ANZ
                    isDownload(episode, anime, skipCache = true)
                when {
                    isDownloaded -> getHostersOnDownloaded(episode, anime, source)
                    source is AnimeHttpSource -> getHostersOnHttp(episode, source)
                    source is LocalAnimeSource -> getHostersOnLocal(episode)
                    else -> throw PlayerViewModel.ExceptionWithStringResource(
                        "Source not supported: ${source.name}",
                        MR.strings.source_unsupported,
                    )
                }
            }
            // ANZ <--
        }

        /**
         * Returns true if the given [episode] is downloaded.
         *
         * @param episode the episode being parsed.
         * @param anime the anime of the episode.
         */
        // ANZ -->
        fun isDownload(episode: Episode, anime: Anime, skipCache: Boolean = false): Boolean {
            val downloadManager: DownloadManager = Injekt.get()
            return downloadManager.isEpisodeDownloaded(
                episode.name,
                episode.scanlator,
                anime.ogTitle, // ANZ
                anime.source,
                skipCache = skipCache,
                episodeNumber = episode.episodeNumber,
                // ANZ -->
                episodeUrl = episode.url,
                // ANZ <--
            )
        }
        // ANZ <--

        private val HAS_HOSTERS_CACHE = java.util.concurrent.ConcurrentHashMap<Class<*>, Boolean>()
        private val HOSTER_METHOD_NAMES = setOf("getHosterList", "hosterListRequest", "hosterListParse")

        private fun checkHasHosters(source: AnimeHttpSource): Boolean {
            return HAS_HOSTERS_CACHE.getOrPut(source.javaClass) {
                var current: Class<in AnimeHttpSource> = source.javaClass
                while (true) {
                    if (current == ParsedAnimeHttpSource::class.java ||
                        current == AnimeHttpSource::class.java ||
                        current == AnimeSource::class.java
                    ) {
                        return@getOrPut false
                    }
                    if (current.declaredMethods.any { it.name in HOSTER_METHOD_NAMES }) {
                        return@getOrPut true
                    }
                    current = current.superclass ?: return@getOrPut false
                }
                false
            }
        }

        /**
         * Returns a list of hosters when the [episode] is online.
         *
         * @param episode the episode being parsed.
         * @param source the online source of the episode.
         */
        // ANZ -->
        private suspend fun getHostersOnHttp(episode: Episode, source: AnimeHttpSource): List<Hoster> {
            return withIOContext {
                if (checkHasHosters(source)) {
                    source.getHosterList(episode.toSEpisode())
                        .let { source.run { it.sortHosters() } }
                } else {
                    source.getVideoList(episode.toSEpisode())
                        .let { source.run { it.sortVideos() } }
                        .toHosterList()
                }
            }
        }
        // ANZ <--

        /**
         * Returns the hoster when the [episode] is downloaded.
         *
         * @param episode the episode being parsed.
         * @param anime the anime of the episode.
         * @param source the source of the anime.
         */
        private fun getHostersOnDownloaded(
            episode: Episode,
            anime: Anime,
            source: AnimeSource,
        ): List<Hoster> {
            val downloadManager: DownloadManager = Injekt.get()
            return try {
                val video = downloadManager.buildVideo(source, anime, episode)
                listOf(video).toHosterList()
            } catch (e: Throwable) {
                // ANZ -->
                if (e is CancellationException) throw e // ANZ
                logcat(LogPriority.ERROR, e) { "Failed to load downloaded episode: ${episode.name}" }
                // ANZ <--
                emptyList()
            }
        }

        /**
         * Returns the hoster when the [episode] is from local source.
         *
         * @param episode the episode being parsed.
         */
        private fun getHostersOnLocal(
            episode: Episode,
        ): List<Hoster> {
            return try {
                val (animeDirName, episodeName) = episode.url.split('/', limit = 2)
                val fileSystem: LocalAnimeSourceFileSystem = Injekt.get()
                val videoFile = fileSystem.getBaseDirectory()
                    ?.findFile(animeDirName)
                    ?.findFile(episodeName)
                val videoUri = videoFile!!.uri

                val video = Video(
                    videoUri.toString(),
                    "Local source: ${episode.url}",
                )
                listOf(video).toHosterList()
            } catch (e: Exception) {
                emptyList()
            }
        }

        /**
         * Returns a list of videos of a [hoster] based on the type of [source] used.
         * Note that for every type of episode except non-downloaded online, `videoList`
         * will be set to null.
         *
         * @param source the source of the anime.
         * @param hoster the hoster.
         */
        private suspend fun getVideos(source: AnimeSource, hoster: Hoster): List<Video> {
            val videos = when {
                hoster.videoList != null && source is AnimeHttpSource -> hoster.videoList!!.parseVideoUrls(source)
                hoster.videoList != null -> hoster.videoList!!
                source is AnimeHttpSource -> getVideosOnHttp(source, hoster)
                // ANZ -->
                else -> throw PlayerViewModel.ExceptionWithStringResource(
                    "Source not supported: ${source.name}",
                    MR.strings.source_unsupported,
                )
                // ANZ <--
            }

            val sortedVideos = if (source is AnimeHttpSource) {
                source.run { videos.sortVideos() }
            } else {
                videos
            }

            return sortedVideos.resolveSubtitles()
        }

        private suspend fun List<Video>.resolveSubtitles(): List<Video> {
            return this.map { video ->
                if (video.subtitleTracks.isEmpty()) return@map video

                val resolvedTracks = video.subtitleTracks.flatMap { StremioSubtitleResolver.resolve(it) }
                if (resolvedTracks == video.subtitleTracks) return@map video

                video.copy(subtitleTracks = resolvedTracks)
            }
        }

        /**
         * Returns a list of hosters when the [episode] is online.
         *
         * @param source the online source of the episode.
         * @param hoster the hoster.
         */
        // ANZ -->
        private suspend fun getVideosOnHttp(source: AnimeHttpSource, hoster: Hoster): List<Video> {
            return withIOContext {
                source.getVideoList(hoster)
                    .parseVideoUrls(source)
            }
        }
        // ANZ <--

        // TODO(1.6): Remove after ext lib bump
        private suspend fun List<Video>.parseVideoUrls(source: AnimeHttpSource): List<Video> {
            return this.map { video ->
                if (video.videoUrl != "null") return@map video

                val newVideoUrl = source.getVideoUrl(video)
                video.copy(videoUrl = newVideoUrl)
            }
        }

        // ANZ -->
        suspend fun loadHosterVideos(source: AnimeSource, hoster: Hoster, force: Boolean = false): HosterState { // ANZ
            if (!force && hoster.lazy) {
                return HosterState.Idle(hoster.hosterName)
            }

            return try {
                val videos = getVideos(source, hoster)
                HosterState.Ready(hoster.hosterName, videos, List(videos.size) { Video.State.QUEUE })
            } catch (e: Exception) {
                if (e is CancellationException) {
                    throw e
                }

                HosterState.Error(hoster.hosterName)
            }
        }
        // ANZ <--
    }
}
