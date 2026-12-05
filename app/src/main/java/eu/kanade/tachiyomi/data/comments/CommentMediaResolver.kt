package eu.kanade.tachiyomi.data.comments

import eu.kanade.tachiyomi.data.comments.model.ResolvedCommentMedia
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.jsonMime
import eu.kanade.tachiyomi.ui.anime.track.TrackItem
import eu.kanade.tachiyomi.util.lang.StringSimilarity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import mihon.feature.airingschedule.util.ScheduleTitleMatcher
import okhttp3.RequestBody.Companion.toRequestBody
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.anime.model.Anime
import java.util.concurrent.ConcurrentHashMap

class CommentMediaResolver(
    networkHelper: NetworkHelper,
    private val json: Json,
    private val commentsPreferences: CommentsPreferences,
) {

    private val client = networkHelper.client
    private val sessionCache = ConcurrentHashMap<Long, ResolvedCommentMedia>()

    suspend fun resolve(anime: Anime, trackItems: List<TrackItem>): ResolvedCommentMedia? = withIOContext {
        parseOverride(anime.id)?.let { return@withIOContext it }
        sessionCache[anime.id]?.let { return@withIOContext it }

        val anilistTrack = trackItems.firstOrNull { it.tracker is Anilist && it.track != null }?.track
        if (anilistTrack != null && anilistTrack.remoteId > 0L) {
            val resolved = ResolvedCommentMedia(
                mediaId = anilistTrack.remoteId,
                title = anilistTrack.title.ifBlank { anime.title },
                matchConfidence = 1.0,
            )
            sessionCache[anime.id] = resolved
            return@withIOContext resolved
        }

        val malTrack = trackItems.firstOrNull { it.tracker is MyAnimeList && it.track != null }?.track
        if (malTrack != null && malTrack.remoteId > 0L) {
            resolveByMalId(malTrack.remoteId)?.let { resolved ->
                sessionCache[anime.id] = resolved
                return@withIOContext resolved
            }
        }

        val queryTitles = listOf(anime.title, anime.ogTitle)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        for (rawTitle in queryTitles) {
            val candidates = fetchCandidatesWithFallbacks(rawTitle)
            val best = pickBestMatch(queryTitle = rawTitle, candidates = candidates)
            if (best != null) {
                sessionCache[anime.id] = best
                return@withIOContext best
            }
        }
        null
    }

    suspend fun searchCandidates(query: String): List<ResolvedCommentMedia> = withIOContext {
        if (query.isBlank()) return@withIOContext emptyList()
        fetchCandidatesWithFallbacks(query.trim()).map { candidate ->
            ResolvedCommentMedia(
                mediaId = candidate.id,
                title = candidate.preferredTitle,
                format = candidate.format,
                episodes = candidate.episodes,
                matchConfidence = scoreCandidate(query, candidate),
            )
        }.sortedByDescending { it.matchConfidence }
    }

    fun saveManualOverride(animeId: Long, media: ResolvedCommentMedia) {
        val updated = media.copy(isManualOverride = true, matchConfidence = 1.0)
        sessionCache[animeId] = updated
        commentsPreferences.mediaOverride(animeId).set("${updated.mediaId}|${updated.title}")
    }

    fun clearManualOverride(animeId: Long) {
        sessionCache.remove(animeId)
        commentsPreferences.mediaOverride(animeId).delete()
    }

    private fun parseOverride(animeId: Long): ResolvedCommentMedia? {
        val raw = commentsPreferences.mediaOverride(animeId).get()
        if (raw.isBlank()) return null
        val sep = raw.indexOf('|')
        if (sep <= 0) return null
        val id = raw.substring(0, sep).toLongOrNull() ?: return null
        val title = raw.substring(sep + 1).ifBlank { "AniList #$id" }
        return ResolvedCommentMedia(
            mediaId = id,
            title = title,
            matchConfidence = 1.0,
            isManualOverride = true,
        )
    }

    private suspend fun resolveByMalId(idMal: Long): ResolvedCommentMedia? {
        val query = """
            query (${'$'}idMal: Int) {
              Media(idMal: ${'$'}idMal, type: ANIME) {
                id
                format
                episodes
                title { userPreferred }
              }
            }
        """.trimIndent()
        val payload = buildJsonObject {
            put("query", query)
            putJsonObject("variables") { put("idMal", idMal) }
        }
        return runCatching {
            val body = client.newCall(
                POST(ANILIST_GRAPHQL_URL, body = payload.toString().toRequestBody(jsonMime)),
            ).awaitSuccess().body.string()
            val media = json.parseToJsonElement(body).jsonObject["data"]?.jsonObject
                ?.get("Media")?.jsonObject ?: return null
            val id = media["id"]?.jsonPrimitive?.longOrNull ?: return null
            val title = media["title"]?.jsonObject?.get("userPreferred")?.jsonPrimitive?.contentOrNull ?: ""
            ResolvedCommentMedia(
                mediaId = id,
                title = title,
                format = media["format"]?.jsonPrimitive?.contentOrNull,
                episodes = media["episodes"]?.jsonPrimitive?.intOrNull,
                matchConfidence = 1.0,
            )
        }.getOrNull()
    }

    private suspend fun fetchCandidatesWithFallbacks(rawTitle: String): List<AnilistCandidate> {
        val queriesToTry = buildSearchQueries(rawTitle)
        for (searchQuery in queriesToTry) {
            val candidates = queryAnilistSearch(searchQuery)
            if (candidates.isNotEmpty()) {
                return candidates
            }
        }
        return emptyList()
    }

    private suspend fun queryAnilistSearch(search: String): List<AnilistCandidate> {
        val query = """
            query (${'$'}search: String) {
              Page(perPage: $SEARCH_PAGE_SIZE) {
                media(search: ${'$'}search, type: ANIME) {
                  id
                  format
                  episodes
                  title {
                    userPreferred
                    romaji
                    english
                    native
                  }
                  synonyms
                }
              }
            }
        """.trimIndent()
        val payload = buildJsonObject {
            put("query", query)
            putJsonObject("variables") { put("search", search) }
        }
        return runCatching {
            val body = client.newCall(
                POST(ANILIST_GRAPHQL_URL, body = payload.toString().toRequestBody(jsonMime)),
            ).awaitSuccess().body.string()
            val mediaArray = json.parseToJsonElement(body).jsonObject["data"]?.jsonObject
                ?.get("Page")?.jsonObject?.get("media")?.jsonArray ?: return emptyList()
            mediaArray.mapNotNull { element ->
                val obj = element.jsonObject
                val id = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                val titleObj = obj["title"]?.jsonObject
                val preferred = titleObj?.get("userPreferred")?.jsonPrimitive?.contentOrNull.orEmpty()
                val variants = buildList {
                    preferred.takeIf { it.isNotBlank() }?.let(::add)
                    titleObj?.get("romaji")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let(::add)
                    titleObj?.get("english")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let(::add)
                    titleObj?.get("native")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let(::add)
                    obj["synonyms"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }
                        ?.filter { it.isNotBlank() }
                        ?.let(::addAll)
                }.distinct()
                AnilistCandidate(
                    id = id,
                    preferredTitle = preferred.ifBlank { variants.firstOrNull().orEmpty() },
                    format = obj["format"]?.jsonPrimitive?.contentOrNull,
                    episodes = obj["episodes"]?.jsonPrimitive?.intOrNull,
                    titles = variants,
                )
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val ANILIST_GRAPHQL_URL = "https://graphql.anilist.co/"
        private const val SEARCH_PAGE_SIZE = 15
        private const val MIN_MATCH_SCORE = 0.52
        private const val WEIGHT_LEVENSHTEIN = 0.45
        private const val WEIGHT_TOKEN_SORT = 0.35
        private const val WEIGHT_DICE = 0.20
        private const val PENALTY_SEASON_CONFLICT = 0.45
        private const val PENALTY_MISSING_TARGET_SEASON = 0.60
        private const val PENALTY_UNREQUESTED_SEASON = 0.65
        private const val PENALTY_PART_CONFLICT = 0.50
        private const val PENALTY_MOVIE_MISMATCH = 0.90
        private const val MAX_VARIANTS_PER_SIDE = 6

        private val LEADING_GROUP_REGEX = Regex("""^\[[^\]]+]\s*""")
        private val RELEASE_NOISE_REGEX = Regex(
            """(?i)\s*[\[(](?:1080p|720p|480p|bd|remux|dual[\s.-]?audio|multi[\s.-]?sub|dub|sub|uncensored|censored)[])]""",
        )
        private val PAREN_MEDIA_REGEX = Regex("""(?i)\s*[\[(](?:tv|ona|ova|special|specials|movie|web)[])]""")
        private val SHORT_SEASON_REGEX = Regex("""(?i)\bs0*(\d+)\b""")
        private val NON_WORD_REGEX = Regex("""[^\p{L}\p{N}\s]""")
        private val SEASON_NUM_REGEX = Regex("""\bseason\s+(\d+)\b""")
        private val PART_NUM_REGEX = Regex("""\bpart\s+(\d+)\b""")

        /**
         * Builds fallback search queries for AniList without mutating the unstripped title
         * used later during candidate scoring.
         */
        internal fun buildSearchQueries(rawTitle: String): List<String> {
            val cleaned = rawTitle.trim()
                .replace(LEADING_GROUP_REGEX, "")
                .replace(RELEASE_NOISE_REGEX, "")
                .replace(PAREN_MEDIA_REGEX, "")
                .trim()
            val expanded = SHORT_SEASON_REGEX.replace(cleaned) { match ->
                val num = match.groupValues[1].toIntOrNull() ?: return@replace match.value
                "Season $num"
            }
            val words = expanded.replace(NON_WORD_REGEX, " ")
                .trim()
                .split(Regex("""\s+"""))
                .filter { it.isNotBlank() }

            return buildList {
                if (cleaned.isNotBlank()) add(cleaned)
                if (expanded.isNotBlank()) add(expanded)
                if (words.size > 2) {
                    add(words.take(2).joinToString(" "))
                }
            }.distinct()
        }

        internal fun pickBestMatch(
            queryTitle: String,
            candidates: List<AnilistCandidate>,
        ): ResolvedCommentMedia? {
            if (candidates.isEmpty()) return null
            val scored = candidates.map { candidate ->
                candidate to scoreCandidate(queryTitle, candidate)
            }.sortedByDescending { it.second }

            val (best, score) = scored.firstOrNull() ?: return null
            if (score < MIN_MATCH_SCORE) return null

            return ResolvedCommentMedia(
                mediaId = best.id,
                title = best.preferredTitle,
                format = best.format,
                episodes = best.episodes,
                matchConfidence = score,
            )
        }

        internal fun scoreCandidate(queryTitle: String, candidate: AnilistCandidate): Double {
            val qClean = queryTitle.replace(LEADING_GROUP_REGEX, "")
                .replace(RELEASE_NOISE_REGEX, "")
                .trim()
            val qKeys = ScheduleTitleMatcher.normalizedKeys(qClean).take(MAX_VARIANTS_PER_SIDE)
            val (qSeasons, qParts) = extractSeasonAndPart(qClean)
            val qLower = queryTitle.lowercase()
            var bestScore = 0.0

            for (candTitle in candidate.titles) {
                val cKeys = ScheduleTitleMatcher.normalizedKeys(candTitle).take(MAX_VARIANTS_PER_SIDE)
                val (cSeasons, cParts) = extractSeasonAndPart(candTitle)

                var score = if (qKeys.any { it in cKeys }) {
                    1.0
                } else {
                    bestPairwiseScore(qKeys.ifEmpty { listOf(qClean.lowercase()) }, cKeys.ifEmpty { listOf(candTitle.lowercase()) })
                }

                score *= seasonPenalty(qSeasons, cSeasons)
                if (qParts.isNotEmpty() && cParts.isNotEmpty() && qParts != cParts) {
                    score *= PENALTY_PART_CONFLICT
                }
                if (candidate.format == "MOVIE" && "movie" !in qLower && "film" !in qLower) {
                    score *= PENALTY_MOVIE_MISMATCH
                }

                if (score > bestScore) {
                    bestScore = score
                }
            }
            return bestScore
        }

        private fun bestPairwiseScore(qVariants: List<String>, cVariants: List<String>): Double {
            var best = 0.0
            for (qk in qVariants) {
                for (ck in cVariants) {
                    val lev = StringSimilarity.levenshteinSimilarity(qk, ck)
                    val tsr = StringSimilarity.tokenSortRatio(qk, ck)
                    val dice = StringSimilarity.diceCoefficient(qk, ck)
                    val combined = WEIGHT_LEVENSHTEIN * lev + WEIGHT_TOKEN_SORT * tsr + WEIGHT_DICE * dice
                    if (combined > best) {
                        best = combined
                    }
                }
            }
            return best
        }

        private fun extractSeasonAndPart(title: String): Pair<Set<Int>, Set<Int>> {
            val keys = ScheduleTitleMatcher.normalizedKeys(title)
            val seasons = mutableSetOf<Int>()
            val parts = mutableSetOf<Int>()
            for (key in keys) {
                SEASON_NUM_REGEX.findAll(key).forEach { match ->
                    match.groupValues[1].toIntOrNull()?.let(seasons::add)
                }
                PART_NUM_REGEX.findAll(key).forEach { match ->
                    match.groupValues[1].toIntOrNull()?.let(parts::add)
                }
            }
            return seasons to parts
        }

        private fun seasonPenalty(qSeasons: Set<Int>, cSeasons: Set<Int>): Double = when {
            qSeasons.isNotEmpty() && cSeasons.isNotEmpty() && qSeasons != cSeasons -> PENALTY_SEASON_CONFLICT
            qSeasons.isNotEmpty() && cSeasons.isEmpty() && 1 !in qSeasons -> PENALTY_MISSING_TARGET_SEASON
            qSeasons.isEmpty() && cSeasons.isNotEmpty() && 1 !in cSeasons -> PENALTY_UNREQUESTED_SEASON
            else -> 1.0
        }
    }

    internal data class AnilistCandidate(
        val id: Long,
        val preferredTitle: String,
        val format: String?,
        val episodes: Int?,
        val titles: List<String>,
    )
}
