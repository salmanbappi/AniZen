package tachiyomi.data.anime

import eu.kanade.tachiyomi.animesource.model.FetchType
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import kotlinx.serialization.json.JsonObject
import tachiyomi.domain.anime.model.Anime
import tachiyomi.domain.anime.model.SeasonAnime
import tachiyomi.domain.library.model.LibraryAnime

object AnimeMapper {
    fun mapAnime(
        id: Long,
        source: Long,
        url: String,
        artist: String?,
        author: String?,
        description: String?,
        genre: List<String>?,
        title: String,
        status: Long,
        thumbnailUrl: String?,
        favorite: Boolean,
        lastUpdate: Long?,
        nextUpdate: Long?,
        initialized: Boolean,
        viewerFlags: Long,
        episodeFlags: Long,
        coverLastModified: Long,
        dateAdded: Long,
        filteredScanlators: String?,
        updateStrategy: UpdateStrategy,
        calculateInterval: Long,
        lastModifiedAt: Long,
        favoriteModifiedAt: Long?,
        version: Long,
        isSyncing: Long,
        fetchType: FetchType,
        parentId: Long?,
        seasonFlags: Long,
        seasonNumber: Double?,
        seasonOrder: Long?,
        backgroundUrl: String?,
        backgroundLastModified: Long,
        castMembers: String?,
        // ANZ -->
        memo: JsonObject,
        // ANZ <--
    ): Anime = Anime(
        id = id,
        source = source,
        url = url,
        ogArtist = artist,
        ogAuthor = author,
        ogDescription = description,
        ogGenre = genre,
        ogTitle = title,
        ogStatus = status,
        ogThumbnailUrl = thumbnailUrl,
        favorite = favorite,
        lastUpdate = lastUpdate ?: 0L,
        nextUpdate = nextUpdate ?: 0L,
        initialized = initialized,
        viewerFlags = viewerFlags,
        episodeFlags = episodeFlags,
        coverLastModified = coverLastModified,
        dateAdded = dateAdded,
        updateStrategy = updateStrategy,
        fetchInterval = calculateInterval.toInt(),
        lastModifiedAt = lastModifiedAt,
        favoriteModifiedAt = favoriteModifiedAt,
        version = version,
        fetchType = fetchType,
        parentId = parentId,
        seasonFlags = seasonFlags,
        seasonNumber = seasonNumber,
        seasonOrder = seasonOrder,
        backgroundUrl = backgroundUrl,
        backgroundLastModified = backgroundLastModified,
        cast = castMembers?.let(tachiyomi.data.CreditListColumnAdapter::decode),
        // ANZ -->
        memo = memo,
        // ANZ <--
    )

    fun mapLibraryAnime(
        id: Long,
        source: Long,
        url: String,
        artist: String?,
        author: String?,
        description: String?,
        genre: List<String>?,
        title: String,
        status: Long,
        thumbnailUrl: String?,
        favorite: Boolean,
        lastUpdate: Long?,
        nextUpdate: Long?,
        initialized: Boolean,
        viewerFlags: Long,
        episodeFlags: Long,
        coverLastModified: Long,
        dateAdded: Long,
        filteredScanlators: String?,
        updateStrategy: UpdateStrategy,
        calculateInterval: Long,
        lastModifiedAt: Long,
        favoriteModifiedAt: Long?,
        version: Long,
        isSyncing: Long,
        fetchType: FetchType,
        parentId: Long?,
        seasonFlags: Long,
        seasonNumber: Double?,
        seasonOrder: Long?,
        backgroundUrl: String?,
        backgroundLastModified: Long,
        castMembers: String?,
        // ANZ -->
        memo: JsonObject,
        // ANZ <--
        totalCount: Long,
        seenCount: Double,
        latestUpload: Long,
        episodeFetchedAt: Long,
        lastSeen: Long,
        bookmarkCount: Double,
        fillermarkCount: Double,
        // ANZ -->
        categories: String,
        // ANZ <--
    ): LibraryAnime {
        val anime = mapAnime(
            id,
            source,
            url,
            artist,
            author,
            description,
            genre,
            title,
            status,
            thumbnailUrl,
            favorite,
            lastUpdate,
            nextUpdate,
            initialized,
            viewerFlags,
            episodeFlags,
            coverLastModified,
            dateAdded,
            filteredScanlators,
            updateStrategy,
            calculateInterval,
            lastModifiedAt,
            favoriteModifiedAt,
            version,
            isSyncing,
            fetchType,
            parentId,
            seasonFlags,
            seasonNumber,
            seasonOrder,
            backgroundUrl,
            backgroundLastModified,
            castMembers,
            // ANZ -->
            memo,
            // ANZ <--
        )
        // ANZ -->
        val categoryIds = if (categories.isBlank()) {
            listOf(0L)
        } else {
            categories.split(',').mapNotNull { it.trim().toLongOrNull() }.ifEmpty { listOf(0L) }
        }
        return LibraryAnime(
            anime = anime,
            category = categoryIds.first(),
            categories = categoryIds,
            totalEpisodes = totalCount,
            seenCount = seenCount.toLong(),
            latestUpload = latestUpload,
            episodeFetchedAt = episodeFetchedAt,
            lastSeen = lastSeen,
            bookmarkCount = bookmarkCount.toLong(),
            fillermarkCount = fillermarkCount.toLong(),
        )
        // ANZ <--
    }

    fun mapSeasonAnime(
        id: Long,
        source: Long,
        url: String,
        artist: String?,
        author: String?,
        description: String?,
        genre: List<String>?,
        title: String,
        status: Long,
        thumbnailUrl: String?,
        favorite: Boolean,
        lastUpdate: Long?,
        nextUpdate: Long?,
        initialized: Boolean,
        viewerFlags: Long,
        episodeFlags: Long,
        coverLastModified: Long,
        dateAdded: Long,
        filteredScanlators: String?,
        updateStrategy: UpdateStrategy,
        calculateInterval: Long,
        lastModifiedAt: Long,
        favoriteModifiedAt: Long?,
        version: Long,
        isSyncing: Long,
        fetchType: FetchType,
        parentId: Long?,
        seasonFlags: Long,
        seasonNumber: Double?,
        seasonOrder: Long?,
        backgroundUrl: String?,
        backgroundLastModified: Long,
        castMembers: String?,
        // ANZ -->
        memo: JsonObject,
        // ANZ <--
        totalCount: Long,
        seenCount: Double,
        latestUpload: Long,
        episodeFetchedAt: Long,
        lastSeen: Long,
        bookmarkCount: Double,
        fillermarkCount: Double,
    ): SeasonAnime = SeasonAnime(
        anime = mapAnime(
            id,
            source,
            url,
            artist,
            author,
            description,
            genre,
            title,
            status,
            thumbnailUrl,
            favorite,
            lastUpdate,
            nextUpdate,
            initialized,
            viewerFlags,
            episodeFlags,
            coverLastModified,
            dateAdded,
            filteredScanlators,
            updateStrategy,
            calculateInterval,
            lastModifiedAt,
            favoriteModifiedAt,
            version,
            isSyncing,
            fetchType,
            parentId,
            seasonFlags,
            seasonNumber,
            seasonOrder,
            backgroundUrl,
            backgroundLastModified,
            castMembers,
            // ANZ -->
            memo,
            // ANZ <--
        ),
        totalCount = totalCount,
        seenCount = seenCount.toLong(),
        bookmarkCount = bookmarkCount.toLong(),
        fillermarkCount = fillermarkCount.toLong(),
        latestUpload = latestUpload,
        fetchedAt = episodeFetchedAt,
        lastSeen = lastSeen,
    )
}

fun Anime.toSAnime(): eu.kanade.tachiyomi.source.model.SAnime = eu.kanade.tachiyomi.source.model.SAnime.create().also {
    it.url = url
    it.title = title
    it.artist = artist
    it.author = author
    it.description = description
    it.genre = genre?.joinToString(", ")
    it.status = status.toInt()
    it.thumbnail_url = thumbnailUrl
    it.background_url = backgroundUrl
    it.initialized = initialized
    // ANZ -->
    it.memo = memo
    // ANZ <--
}

fun eu.kanade.tachiyomi.source.model.SAnime.toDomainAnime(sourceId: Long): Anime {
    return Anime.create().copy(
        url = url,
        ogTitle = title,
        ogArtist = artist,
        ogAuthor = author,
        ogDescription = description,
        ogGenre = genre?.split(", ")?.map { it.trim() }?.filter { it.isNotBlank() },
        ogStatus = status.toLong(),
        ogThumbnailUrl = thumbnail_url,
        backgroundUrl = background_url,
        initialized = initialized,
        source = sourceId,
        fetchType = fetch_type,
        seasonNumber = season_number,
        // ANZ -->
        memo = memo,
        // ANZ <--
    )
}
