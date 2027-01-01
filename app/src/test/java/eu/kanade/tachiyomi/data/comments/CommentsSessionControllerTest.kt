package eu.kanade.tachiyomi.data.comments

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import eu.kanade.tachiyomi.data.comments.model.CommentEpisodeOption
import eu.kanade.tachiyomi.data.comments.model.CommentSort
import eu.kanade.tachiyomi.data.comments.model.DantotsuAuthResponse
import eu.kanade.tachiyomi.data.comments.model.DantotsuComment
import eu.kanade.tachiyomi.data.comments.model.DantotsuCommentsPage
import eu.kanade.tachiyomi.data.comments.model.DantotsuReplyNotification
import eu.kanade.tachiyomi.data.comments.model.DantotsuUser
import eu.kanade.tachiyomi.data.comments.model.ResolvedCommentMedia
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.anilist.dto.ALOAuth
import eu.kanade.tachiyomi.network.NetworkHelper
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.anime.model.Anime
import java.io.ByteArrayInputStream

// ANZ -->
class CommentsSessionControllerTest {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
        isLenient = true
    }

    private class TestPreferenceStore : PreferenceStore {
        private val prefs = mutableMapOf<String, InMemoryPreferenceStore.InMemoryPreference<*>>()

        @Suppress("UNCHECKED_CAST")
        private fun <T> getOrCreate(key: String, defaultValue: T): Preference<T> {
            return prefs.getOrPut(key) {
                InMemoryPreferenceStore.InMemoryPreference(key, null, defaultValue)
            } as Preference<T>
        }

        override fun getString(key: String, defaultValue: String): Preference<String> = getOrCreate(key, defaultValue)
        override fun getLong(key: String, defaultValue: Long): Preference<Long> = getOrCreate(key, defaultValue)
        override fun getInt(key: String, defaultValue: Int): Preference<Int> = getOrCreate(key, defaultValue)
        override fun getFloat(key: String, defaultValue: Float): Preference<Float> = getOrCreate(key, defaultValue)
        override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> =
            getOrCreate(key, defaultValue)
        override fun getStringSet(key: String, defaultValue: Set<String>): Preference<Set<String>> =
            getOrCreate(key, defaultValue)

        override fun <T> getObject(
            key: String,
            defaultValue: T,
            serializer: (T) -> String,
            deserializer: (String) -> T,
        ): Preference<T> = getOrCreate(key, defaultValue)

        override fun getAll(): Map<String, *> = prefs.toMap()
    }

    private data class Harness(
        val controller: CommentsSessionController,
        val api: DantotsuCommentsApi,
        val prefs: CommentsPreferences,
        val mediaResolver: CommentMediaResolver,
        val anilist: Anilist,
        val user: DantotsuUser,
        val media: ResolvedCommentMedia,
        val anime: Anime,
        var uploadResponder: () -> Pair<Int, String>,
    )

    private fun createHarness(scope: CoroutineScope): Harness {
        val prefs = CommentsPreferences(TestPreferenceStore(), json)
        val user = DantotsuUser(userId = "u-1", username = "Tester")
        prefs.saveSession("jwt-token", user)
        prefs.markRulesAccepted()
        prefs.imageUploadEndpoint().set("https://upload.example.test/upload")

        var currentResponder: () -> Pair<Int, String> = { 200 to "https://files.catbox.moe/img.gif" }
        val uploadClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val (code, body) = currentResponder()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("HTTP $code")
                    .body(body.toResponseBody("text/plain".toMediaType()))
                    .build()
            }
            .build()
        val uploadNetworkHelper = mockk<NetworkHelper> {
            every { client } returns uploadClient
        }
        val resolver = mockk<ContentResolver> {
            every { openInputStream(any()) } answers {
                ByteArrayInputStream("GIF89a\u0001\u0000".encodeToByteArray())
            }
            every { getType(any()) } returns "image/gif"
            every { query(any(), any(), any(), any(), any()) } returns null
        }
        val context = mockk<Context> {
            every { contentResolver } returns resolver
        }

        val api = mockk<DantotsuCommentsApi>()
        val mediaResolver = mockk<CommentMediaResolver>(relaxed = true)
        val imageUploader = CommentImageUploader(context, uploadNetworkHelper, json, prefs)
        val klipy = mockk<KlipyGifClient>(relaxed = true)
        val anilist = mockk<Anilist> {
            every { isLoggedIn } returns true
            every { loadOAuth() } returns ALOAuth(accessToken = "anilist-token")
        }
        val trackerManager = mockk<TrackerManager>(relaxed = true) {
            every { aniList } returns anilist
        }

        val media = ResolvedCommentMedia(mediaId = 20L, title = "Naruto")
        val anime = Anime.create().copy(id = 1L, ogTitle = "Naruto", favorite = false)

        coEvery { api.getCurrentUser("jwt-token") } returns user
        coEvery { api.getReplyNotifications(any()) } returns emptyList()
        coEvery { mediaResolver.resolve(anime, any()) } returns media

        val controller = CommentsSessionController(
            scope = scope,
            api = api,
            prefs = prefs,
            mediaResolver = mediaResolver,
            imageUploader = imageUploader,
            klipyGifClient = klipy,
            trackerManager = trackerManager,
        )
        return Harness(
            controller = controller,
            api = api,
            prefs = prefs,
            mediaResolver = mediaResolver,
            anilist = anilist,
            user = user,
            media = media,
            anime = anime,
            uploadResponder = currentResponder,
        ).also { harness ->
            currentResponder = { harness.uploadResponder() }
        }
    }

    private fun TestScope.openSession(h: Harness) {
        h.controller.open(
            anime = h.anime,
            trackItems = emptyList(),
            episodeOptions = listOf(
                CommentEpisodeOption(1, "Ep 1", seen = true, episodeId = 1L),
                CommentEpisodeOption(5, "Ep 5", seen = false, episodeId = 5L),
            ),
            currentEpisode = 5,
        )
        advanceUntilIdle()
    }

    @Test
    fun `404 on page 1 resolves to empty feed with exact count and no error`() = runTest {
        val h = createHarness(this)
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } throws DantotsuApiException(404, "No comments found")

        openSession(h)

        val s = h.controller.state.value
        assertEquals(CommentAuthStep.READY, s.authStep)
        assertTrue(s.threads.isEmpty())
        assertNull(s.feedError)
        assertNull(s.loadMoreError)
        assertNull(s.statusMessage)
        assertFalse(s.hasMorePages)
        assertTrue(s.isCountExact)
        assertEquals(1, s.scrollToTopNonce)
    }

    @Test
    fun `loadNextPage handles 404 end-of-feed cleanly without statusMessage`() = runTest {
        val h = createHarness(this)
        val c1 = DantotsuComment(commentId = 101L, content = "First")
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = listOf(c1), totalPages = 2)
        coEvery {
            h.api.getComments("jwt-token", 20L, 2, tag = null, sort = CommentSort.NEWEST)
        } throws DantotsuApiException(404, "No comments found")

        openSession(h)
        assertTrue(h.controller.state.value.hasMorePages)
        assertFalse(h.controller.state.value.isCountExact)

        h.controller.loadNextPage()
        advanceUntilIdle()

        val s = h.controller.state.value
        assertFalse(s.isLoadingMore)
        assertFalse(s.hasMorePages)
        assertTrue(s.isCountExact)
        assertEquals(1, s.page)
        assertEquals(1, s.totalPages)
        assertNull(s.loadMoreError)
        assertNull(s.statusMessage)
    }

    @Test
    fun `loadNextPage failure sets loadMoreError instead of statusMessage and retryLoadMore recovers`() = runTest {
        val h = createHarness(this)
        val c1 = DantotsuComment(commentId = 101L, content = "Page 1")
        val c2 = DantotsuComment(commentId = 102L, content = "Page 2")
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = listOf(c1), totalPages = 2)
        coEvery {
            h.api.getComments("jwt-token", 20L, 2, tag = null, sort = CommentSort.NEWEST)
        } throws DantotsuApiException(500, "Backend timeout") andThen
            DantotsuCommentsPage(comments = listOf(c2), totalPages = 2)

        openSession(h)
        h.controller.loadNextPage()
        advanceUntilIdle()

        val failed = h.controller.state.value
        assertFalse(failed.isLoadingMore)
        assertEquals("Backend timeout", failed.loadMoreError)
        assertNull(failed.statusMessage)

        // Repeated scroll prefetch must not re-fire while loadMoreError is active
        h.controller.loadNextPage()
        advanceUntilIdle()
        coVerify(exactly = 1) { h.api.getComments("jwt-token", 20L, 2, tag = null, sort = CommentSort.NEWEST) }

        h.controller.retryLoadMore()
        advanceUntilIdle()

        val recovered = h.controller.state.value
        assertNull(recovered.loadMoreError)
        assertEquals(listOf(101L, 102L), recovered.threads.map { it.comment.commentId })
        assertEquals(2, recovered.page)
        assertFalse(recovered.hasMorePages)
        assertTrue(recovered.isCountExact)
    }

    @Test
    fun `isCountExact remains false when greater than 5 episodes are selected`() = runTest {
        val h = createHarness(this)
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = listOf(DantotsuComment(commentId = 1L, tag = 2)), totalPages = 1)

        openSession(h)
        h.controller.applyFilter(CommentSort.NEWEST, listOf(1, 2, 3, 4, 5, 6), blurProfanity = true)
        advanceUntilIdle()

        val s = h.controller.state.value
        assertFalse(s.hasMorePages)
        assertFalse(s.isCountExact)
    }

    @Test
    fun `retryReplies retries page 1 when empty and page plus 1 when replies exist and handles 404`() = runTest {
        val h = createHarness(this)
        val parent = DantotsuComment(commentId = 10L, content = "Parent", replyCount = 3)
        val r1 = DantotsuComment(commentId = 11L, parentCommentId = 10L, content = "Reply 1")

        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = listOf(parent), totalPages = 1)

        openSession(h)

        coEvery { h.api.getReplies("jwt-token", 10L, 1) } throws
            DantotsuApiException(500, "Replies unavailable") andThen
            DantotsuCommentsPage(comments = listOf(r1), totalPages = 2)

        h.controller.loadReplies(10L, loadNextPage = false)
        advanceUntilIdle()
        assertEquals("Replies unavailable", h.controller.state.value.threads.single().repliesError)

        h.controller.retryReplies(10L)
        advanceUntilIdle()
        val afterPage1 = h.controller.state.value.threads.single()
        assertNull(afterPage1.repliesError)
        assertEquals(1, afterPage1.repliesPage)
        assertEquals(listOf(11L), afterPage1.replies.map { it.commentId })
        assertTrue(afterPage1.hasMoreReplies)

        coEvery { h.api.getReplies("jwt-token", 10L, 2) } throws
            DantotsuApiException(502, "Bad gateway") andThenThrows
            DantotsuApiException(404, "No comments found")

        h.controller.loadReplies(10L, loadNextPage = true)
        advanceUntilIdle()
        assertEquals("Bad gateway", h.controller.state.value.threads.single().repliesError)

        h.controller.retryReplies(10L)
        advanceUntilIdle()
        val after404 = h.controller.state.value.threads.single()
        assertFalse(after404.isLoadingReplies)
        assertNull(after404.repliesError)
        assertEquals(2, after404.repliesTotalPages)
        assertFalse(after404.hasMoreReplies)
    }

    @Test
    fun `applyFilter auto-syncs composerEpisodeTag for single episode and preserves explicit tag`() = runTest {
        val h = createHarness(this)
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = any(), sort = any())
        } returns DantotsuCommentsPage(comments = emptyList(), totalPages = 1)

        openSession(h)
        val initialNonce = h.controller.state.value.scrollToTopNonce

        h.controller.applyFilter(CommentSort.NEWEST, listOf(5), blurProfanity = true)
        advanceUntilIdle()
        assertEquals(5, h.controller.state.value.composerEpisodeTag)
        assertEquals(initialNonce + 1, h.controller.state.value.scrollToTopNonce)

        // Changing sort preserves auto-synced single episode tag
        h.controller.applyFilter(CommentSort.TOP, listOf(5), blurProfanity = true)
        advanceUntilIdle()
        assertEquals(5, h.controller.state.value.composerEpisodeTag)
        assertEquals(initialNonce + 2, h.controller.state.value.scrollToTopNonce)

        // Clearing episodes clears auto-synced tag
        h.controller.applyFilter(CommentSort.TOP, emptyList(), blurProfanity = true)
        advanceUntilIdle()
        assertNull(h.controller.state.value.composerEpisodeTag)

        // Explicit composer tag survives filter changes until cleared
        h.controller.setComposerEpisodeTag(9)
        h.controller.applyFilter(CommentSort.NEWEST, listOf(5), blurProfanity = true)
        advanceUntilIdle()
        assertEquals(9, h.controller.state.value.composerEpisodeTag)

        h.controller.setComposerEpisodeTag(null)
        assertNull(h.controller.state.value.composerEpisodeTag)
    }

    @Test
    fun `submit keeps composerEpisodeTag synced when single-episode filter is active`() = runTest {
        val h = createHarness(this)
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = any(), sort = any())
        } returns DantotsuCommentsPage(comments = emptyList(), totalPages = 1)
        coEvery {
            h.api.postComment(
                authToken = "jwt-token",
                userId = "u-1",
                mediaId = 20L,
                content = "Nice ep 5!",
                tag = 5,
                parentCommentId = null,
            )
        } returns DantotsuComment(commentId = 88L, content = "Nice ep 5!", tag = 5)

        openSession(h)
        h.controller.applyFilter(CommentSort.NEWEST, listOf(5), blurProfanity = true)
        advanceUntilIdle()
        assertEquals(5, h.controller.state.value.composerEpisodeTag)

        h.controller.submit("Nice ep 5!")
        advanceUntilIdle()

        assertEquals(5, h.controller.state.value.composerEpisodeTag)
        assertEquals(1, h.controller.state.value.composerClearNonce)
    }

    @Test
    fun `submit keeps draft on warning and restores draft, attachments, reply, and tag on post failure`() = runTest {
        val h = createHarness(this)
        val parent = DantotsuComment(commentId = 40L, userId = "u-2", username = "Mikasa", content = "Parent")
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = listOf(parent), totalPages = 1)

        val uri = mockk<Uri>()
        h.uploadResponder = { 200 to "https://files.catbox.moe/img.gif" }

        openSession(h)
        h.controller.attachImageUri(uri)
        advanceUntilIdle()
        h.controller.setComposerContext(replyingTo = parent)
        h.controller.setComposerEpisodeTag(7)

        // Warning must NOT clear draft or increment composerClearNonce
        h.controller.submit("This shit is wild", bypassWarning = false)
        val warned = h.controller.state.value
        assertNotNull(warned.pendingWarning)
        assertEquals("This shit is wild", warned.pendingSubmitText)
        assertEquals(0, warned.composerClearNonce)
        assertEquals(1, warned.attachments.size)
        assertEquals(parent, warned.replyingTo)
        assertEquals(7, warned.composerEpisodeTag)

        // clearStatusMessage must leave pendingWarning intact
        h.controller.clearStatusMessage()
        assertNotNull(h.controller.state.value.pendingWarning)
        h.controller.clearTransientAlerts()
        assertNull(h.controller.state.value.pendingWarning)

        val postGate = CompletableDeferred<DantotsuComment?>()
        coEvery {
            h.api.postComment(
                authToken = "jwt-token",
                userId = "u-1",
                mediaId = 20L,
                content = any(),
                tag = 7,
                parentCommentId = 40L,
            )
        } coAnswers { postGate.await() }

        h.controller.submit("This shit is wild", bypassWarning = true)

        // Optimistic insert clears UI composer right away
        val optimistic = h.controller.state.value
        assertEquals(1, optimistic.composerClearNonce)
        assertNull(optimistic.replyingTo)
        assertNull(optimistic.composerEpisodeTag)
        assertTrue(optimistic.attachments.isEmpty())
        assertEquals(1, optimistic.threads.single().replies.size)

        postGate.completeExceptionally(DantotsuApiException(500, "Failed to save comment"))
        advanceUntilIdle()

        val restored = h.controller.state.value
        assertTrue(restored.threads.single().replies.isEmpty())
        assertEquals("This shit is wild", restored.composerRestoreText)
        assertEquals(1, restored.composerRestoreNonce)
        assertEquals(1, restored.attachments.size)
        assertEquals(parent, restored.replyingTo)
        assertEquals(7, restored.composerEpisodeTag)
        assertEquals("Failed to save comment", restored.statusMessage)
    }

    @Test
    fun `retryAttachmentUpload re-uploads failed attachment using previewUri`() = runTest {
        val h = createHarness(this)
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = emptyList(), totalPages = 1)

        val uri = mockk<Uri>()
        h.uploadResponder = { 500 to "error" }

        openSession(h)
        h.controller.attachImageUri(uri)
        advanceUntilIdle()

        val failedAttachment = h.controller.state.value.attachments.single()
        assertNotNull(failedAttachment.errorMessage)
        assertNull(failedAttachment.uploadedUrl)

        // Submitting with a failed attachment is blocked and preserves draft
        h.controller.submit("Attached image")
        assertEquals(0, h.controller.state.value.composerClearNonce)
        assertNotNull(h.controller.state.value.statusMessage)

        h.uploadResponder = { 200 to "https://files.catbox.moe/retried.gif" }
        h.controller.retryAttachmentUpload(failedAttachment.id)
        advanceUntilIdle()

        val retriedAttachment = h.controller.state.value.attachments.single()
        assertNull(retriedAttachment.errorMessage)
        assertFalse(retriedAttachment.isUploading)
        assertEquals("https://files.catbox.moe/retried.gif", retriedAttachment.uploadedUrl)
    }

    @Test
    fun `edit failure keeps composer draft and edit success increments composerClearNonce`() = runTest {
        val h = createHarness(this)
        val mine = DantotsuComment(commentId = 77L, userId = "u-1", content = "Original")
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = listOf(mine), totalPages = 1)
        coEvery { h.api.editComment("jwt-token", 77L, "Updated") } throws
            DantotsuApiException(500, "Edit rejected") andThen "{}"

        openSession(h)
        h.controller.setComposerContext(editingComment = mine)
        h.controller.submit("Updated")
        advanceUntilIdle()

        assertEquals(0, h.controller.state.value.composerClearNonce)
        assertEquals(mine, h.controller.state.value.editingComment)
        assertEquals("Edit rejected", h.controller.state.value.statusMessage)

        h.controller.submit("Updated")
        advanceUntilIdle()

        assertEquals(1, h.controller.state.value.composerClearNonce)
        assertNull(h.controller.state.value.editingComment)
        assertEquals("Updated", h.controller.state.value.threads.single().comment.content)
    }

    @Test
    fun `loadNextPage stops pagination when page returns duplicate-only comments`() = runTest {
        val h = createHarness(this)
        val c1 = DantotsuComment(commentId = 101L, content = "First")
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = listOf(c1), totalPages = 3)
        coEvery {
            h.api.getComments("jwt-token", 20L, 2, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = listOf(c1), totalPages = 3)

        openSession(h)
        h.controller.loadNextPage()
        advanceUntilIdle()

        val s = h.controller.state.value
        assertFalse(s.hasMorePages)
        assertTrue(s.isCountExact)
        assertEquals(1, s.page)
        assertEquals(1, s.totalPages)
        assertNull(s.loadMoreError)
    }

    @Test
    fun `403 on concurrent user and feed calls triggers single re-auth and retries seamlessly`() = runTest {
        val h = createHarness(this)
        val comment = DantotsuComment(commentId = 201L, content = "Loaded after refresh")
        val authGate = CompletableDeferred<DantotsuAuthResponse>()
        coEvery { h.api.getCurrentUser("jwt-token") } throws DantotsuApiException(403, "Forbidden")
        coEvery { h.api.getCurrentUser("fresh-jwt") } returns h.user
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } throws DantotsuApiException(403, "Forbidden")
        coEvery {
            h.api.getComments("fresh-jwt", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = listOf(comment), totalPages = 1)
        coEvery { h.api.authenticate("anilist-token") } coAnswers { authGate.await() }

        h.controller.open(
            anime = h.anime,
            trackItems = emptyList(),
            episodeOptions = emptyList(),
            currentEpisode = null,
        )
        testScheduler.runCurrent()
        authGate.complete(DantotsuAuthResponse(authToken = "fresh-jwt", user = h.user))
        advanceUntilIdle()

        val s = h.controller.state.value
        assertEquals(CommentAuthStep.READY, s.authStep)
        assertNull(s.feedError)
        assertEquals("fresh-jwt", h.prefs.authToken().get())
        assertEquals(listOf(201L), s.threads.map { it.comment.commentId })
        coVerify(exactly = 1) { h.api.authenticate("anilist-token") }
    }

    @Test
    fun `repeated 403 after token refresh stops without looping and keeps fresh session`() = runTest {
        val h = createHarness(this)
        coEvery { h.api.getCurrentUser("jwt-token") } returns h.user
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } throws DantotsuApiException(403, "Forbidden")
        coEvery {
            h.api.getComments("fresh-jwt", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } throws DantotsuApiException(403, "Forbidden")
        coEvery { h.api.authenticate("anilist-token") } returns DantotsuAuthResponse("fresh-jwt", h.user)

        openSession(h)

        val s = h.controller.state.value
        assertEquals(CommentAuthStep.READY, s.authStep)
        assertEquals("Forbidden", s.feedError)
        assertEquals("fresh-jwt", h.prefs.authToken().get())
        coVerify(exactly = 1) { h.api.authenticate("anilist-token") }
    }

    @Test
    fun `403 on vote refreshes token and retries once`() = runTest {
        val h = createHarness(this)
        val c1 = DantotsuComment(commentId = 301L, content = "Voteable", upvotes = 1)
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = listOf(c1), totalPages = 1)
        coEvery { h.api.vote("jwt-token", 301L, DantotsuComment.VOTE_UP) } throws
            DantotsuApiException(403, "Forbidden")
        coEvery { h.api.vote("fresh-jwt", 301L, DantotsuComment.VOTE_UP) } returns "{}"
        coEvery { h.api.authenticate("anilist-token") } returns DantotsuAuthResponse("fresh-jwt", h.user)

        openSession(h)
        h.controller.vote(301L, DantotsuComment.VOTE_UP)
        advanceUntilIdle()

        val s = h.controller.state.value
        assertNull(s.statusMessage)
        assertEquals("fresh-jwt", h.prefs.authToken().get())
        assertEquals(DantotsuComment.VOTE_UP, s.threads.single().comment.userVoteType)
        coVerify(exactly = 1) { h.api.authenticate("anilist-token") }
        coVerify(exactly = 1) { h.api.vote("fresh-jwt", 301L, DantotsuComment.VOTE_UP) }
    }

    @Test
    fun `403 with missing AniList token clears session and prompts AniList login`() = runTest {
        val h = createHarness(this)
        every { h.anilist.loadOAuth() } returns null
        coEvery { h.api.getCurrentUser("jwt-token") } throws DantotsuApiException(403, "Forbidden")
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } throws DantotsuApiException(403, "Forbidden")

        openSession(h)

        val s = h.controller.state.value
        assertEquals(CommentAuthStep.NEEDS_ANILIST_LOGIN, s.authStep)
        assertEquals("", h.prefs.authToken().get())
        assertNull(s.currentUser)
        assertNull(s.feedError)
    }

    @Test
    fun `403 during post refreshes token and transitions to BANNED when refreshed user is banned`() = runTest {
        val h = createHarness(this)
        val bannedUser = h.user.copy(isBanned = 1)
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = emptyList(), totalPages = 1)
        coEvery {
            h.api.postComment(
                authToken = "jwt-token",
                userId = "u-1",
                mediaId = 20L,
                content = "Hello",
                tag = 5,
                parentCommentId = null,
            )
        } throws DantotsuApiException(403, "Forbidden")
        coEvery { h.api.authenticate("anilist-token") } returns DantotsuAuthResponse("fresh-jwt", bannedUser)

        openSession(h)
        h.controller.submit("Hello")
        advanceUntilIdle()

        val s = h.controller.state.value
        assertEquals(CommentAuthStep.BANNED, s.authStep)
        assertTrue(s.threads.isEmpty())
        assertEquals("Hello", s.composerRestoreText)
        assertNull(s.statusMessage)
    }

    @Test
    fun `403 when authenticate fails with 401 clears session and shows READY_TO_EXCHANGE once`() = runTest {
        val h = createHarness(this)
        coEvery { h.api.getCurrentUser("jwt-token") } throws DantotsuApiException(403, "Forbidden")
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } throws DantotsuApiException(403, "Forbidden")
        coEvery { h.api.authenticate("anilist-token") } throws DantotsuUnauthorizedException("Invalid AniList token")

        openSession(h)

        val s = h.controller.state.value
        assertEquals(CommentAuthStep.READY_TO_EXCHANGE, s.authStep)
        assertEquals("Invalid AniList token", s.authError)
        assertEquals("", h.prefs.authToken().get())
        assertNull(s.feedError)
        coVerify(exactly = 1) { h.api.authenticate("anilist-token") }
    }

    @Test
    fun `403 when authenticate fails transiently preserves session and surfaces error`() = runTest {
        val h = createHarness(this)
        coEvery { h.api.getCurrentUser("jwt-token") } returns h.user
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } throws DantotsuApiException(403, "Forbidden")
        coEvery { h.api.authenticate("anilist-token") } throws DantotsuApiException(502, "Bad gateway")

        openSession(h)

        val s = h.controller.state.value
        assertEquals(CommentAuthStep.READY, s.authStep)
        assertEquals("Bad gateway", s.feedError)
        assertEquals("jwt-token", h.prefs.authToken().get())
    }

    @Test
    fun `notifications track unread badge and mark seen when opened`() = runTest {
        val h = createHarness(this)
        val notif = DantotsuReplyNotification(
            commentId = 900L,
            parentCommentId = 800L,
            mediaId = 20L,
            username = "Levi",
            content = "Reply body",
        )
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = emptyList(), totalPages = 1)
        coEvery { h.api.getReplyNotifications("jwt-token") } returns listOf(notif)

        openSession(h)
        assertTrue(h.controller.state.value.hasUnreadNotifications)
        assertEquals(listOf(900L), h.controller.state.value.notifications.map { it.commentId })

        h.controller.loadNotifications(markSeen = true)
        advanceUntilIdle()
        assertFalse(h.controller.state.value.hasUnreadNotifications)
        assertEquals(900L, h.prefs.lastSeenNotificationCommentId().get())
    }

    @Test
    fun `openNotification loads focused thread and handles 404 cleanly`() = runTest {
        val h = createHarness(this)
        val notif = DantotsuReplyNotification(
            commentId = 900L,
            parentCommentId = 800L,
            mediaId = 99L,
            username = "Armin",
            content = "Reply body",
        )
        val root = DantotsuComment(commentId = 800L, mediaId = 99L, content = "Root comment", replyCount = 1)
        val reply = DantotsuComment(commentId = 900L, parentCommentId = 800L, mediaId = 99L, content = "Reply body")
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = emptyList(), totalPages = 1)
        coEvery { h.api.getCommentById("jwt-token", 800L) } returns root andThen null
        coEvery { h.api.getReplies("jwt-token", 800L, 1) } returns
            DantotsuCommentsPage(comments = listOf(reply), totalPages = 1)

        openSession(h)
        h.controller.openNotification(notif)
        advanceUntilIdle()

        val loaded = h.controller.state.value.focusedThread
        assertNotNull(loaded)
        assertEquals(800L, loaded?.comment?.commentId)
        assertEquals(listOf(900L), loaded?.replies?.map { it.commentId })
        assertNull(h.controller.state.value.focusedThreadError)

        h.controller.retryFocusedThread()
        advanceUntilIdle()
        assertNull(h.controller.state.value.focusedThread)
        assertNotNull(h.controller.state.value.focusedThreadError)

        h.controller.closeFocusedThread()
        assertNull(h.controller.state.value.focusedThreadError)
    }

    @Test
    fun `onEpisodeMentionAdded clears auto tag but keeps explicit tag pinned`() = runTest {
        val h = createHarness(this)
        coEvery {
            h.api.getComments("jwt-token", 20L, 1, tag = null, sort = CommentSort.NEWEST)
        } returns DantotsuCommentsPage(comments = emptyList(), totalPages = 1)
        coEvery {
            h.api.postComment(
                authToken = "jwt-token",
                userId = "u-1",
                mediaId = 20L,
                content = "@Ep 3 great fight",
                tag = 3,
                parentCommentId = null,
            )
        } returns DantotsuComment(commentId = 950L, content = "@Ep 3 great fight", tag = 3)

        openSession(h)
        assertEquals(5, h.controller.state.value.composerEpisodeTag)

        // Auto-set tag clears when @Ep mention is added, so submit uses @Ep 3
        h.controller.onEpisodeMentionAdded()
        assertNull(h.controller.state.value.composerEpisodeTag)

        h.controller.submit("@Ep 3 great fight")
        advanceUntilIdle()
        coVerify(exactly = 1) {
            h.api.postComment("jwt-token", "u-1", 20L, "@Ep 3 great fight", tag = 3, parentCommentId = null)
        }

        // Explicitly re-tapping Tag Ep 5 pins it even if @Ep mention is added again
        h.controller.setComposerEpisodeTag(5)
        h.controller.onEpisodeMentionAdded()
        assertEquals(5, h.controller.state.value.composerEpisodeTag)
    }
}
// ANZ <--
