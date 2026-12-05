package eu.kanade.tachiyomi.data.comments.model

import android.net.Uri
import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Immutable
@Serializable
data class DantotsuUser(
    @SerialName("user_id") val userId: String,
    val username: String,
    @SerialName("profile_picture_url") val profilePictureUrl: String? = null,
    @SerialName("is_banned") val isBanned: Int = 0,
    @SerialName("is_mod") val isMod: Int = 0,
    @SerialName("is_admin") val isAdmin: Int = 0,
    @SerialName("total_votes") val totalVotes: Int = 0,
    val warnings: Int = 0,
) {
    val banned: Boolean get() = isBanned == 1
    val moderator: Boolean get() = isMod == 1
    val admin: Boolean get() = isAdmin == 1
}

@Serializable
data class DantotsuAuthResponse(
    val authToken: String,
    val user: DantotsuUser,
)

@Serializable
data class DantotsuUserResponse(
    val user: DantotsuUser,
)

@Serializable
data class DantotsuCommentUserSummary(
    val username: String? = null,
    @SerialName("profile_picture_url") val profilePictureUrl: String? = null,
)

@Immutable
@Serializable
data class DantotsuComment(
    @SerialName("comment_id") val commentId: Long,
    @SerialName("user_id") val userId: String = "",
    @SerialName("media_id") val mediaId: Long = 0L,
    @SerialName("parent_comment_id") val parentCommentId: Long? = null,
    val content: String = "",
    val timestamp: String = "",
    val deleted: Int = 0,
    val tag: Int? = null,
    val upvotes: Int = 0,
    val downvotes: Int = 0,
    @SerialName("user_vote_type") val userVoteType: Int? = null,
    val username: String? = null,
    @SerialName("profile_picture_url") val profilePictureUrl: String? = null,
    val user: DantotsuCommentUserSummary? = null,
    @SerialName("is_mod") val isMod: Int = 0,
    @SerialName("is_admin") val isAdmin: Int = 0,
    @SerialName("reply_count") val replyCount: Int = 0,
    @SerialName("total_votes") val totalVotes: Int = 0,
) {
    val resolvedUsername: String
        get() = username?.takeIf { it.isNotBlank() }
            ?: user?.username?.takeIf { it.isNotBlank() }
            ?: "User"

    val resolvedAvatarUrl: String?
        get() = profilePictureUrl?.takeIf { it.isNotBlank() }
            ?: user?.profilePictureUrl?.takeIf { it.isNotBlank() }

    val isDeleted: Boolean get() = deleted == 1 || content == DELETED_PLACEHOLDER
    val moderator: Boolean get() = isMod == 1
    val admin: Boolean get() = isAdmin == 1

    companion object {
        const val DELETED_PLACEHOLDER = "[deleted]"
        const val VOTE_UP = 1
        const val VOTE_DOWN = -1
        const val VOTE_NONE = 0
    }
}

@Serializable
data class DantotsuCommentsPage(
    val comments: List<DantotsuComment> = emptyList(),
    val totalPages: Int = 1,
)

@Serializable
data class DantotsuPostCommentResponse(
    val comment: DantotsuComment? = null,
    @SerialName("comment_id") val commentId: Long? = null,
    val message: String? = null,
)

enum class CommentSort(val apiValue: String) {
    TOP("highest_rated"),
    NEWEST("newest"),
    OLDEST("oldest"),
    LOWEST_RATED("lowest_rated"),
}

@Immutable
data class ResolvedCommentMedia(
    val mediaId: Long,
    val title: String,
    val format: String? = null,
    val episodes: Int? = null,
    val matchConfidence: Double = 1.0,
    val isManualOverride: Boolean = false,
)

@Immutable
data class CommentThreadUi(
    val comment: DantotsuComment,
    val replies: ImmutableList<DantotsuComment> = persistentListOf(),
    val repliesExpanded: Boolean = false,
    val isLoadingReplies: Boolean = false,
    val repliesPage: Int = 0,
    val repliesTotalPages: Int = 1,
    val repliesError: String? = null,
) {
    val hasMoreReplies: Boolean
        get() = comment.replyCount > replies.size || (repliesExpanded && repliesPage < repliesTotalPages)
}

@Immutable
data class CommentAttachment(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val previewUri: Uri?,
    val uploadedUrl: String? = null,
    val isUploading: Boolean = true,
    val errorMessage: String? = null,
)

@Immutable
data class CommentEpisodeOption(
    val episodeNumber: Int,
    val title: String,
    val seen: Boolean,
    val episodeId: Long,
)

@Immutable
data class CommentMentionSuggestion(
    val id: String,
    val insertText: String,
    val primaryLabel: String,
    val secondaryLabel: String? = null,
    val isCurrentEpisode: Boolean = false,
    val isEpisode: Boolean = false,
)

@Immutable
data class CommentFilterState(
    val sort: CommentSort = CommentSort.TOP,
    val selectedEpisodes: ImmutableList<Int> = persistentListOf(),
    val searchQuery: String = "",
    val blurProfanity: Boolean = true,
) {
    val isDefault: Boolean
        get() = sort == CommentSort.TOP && selectedEpisodes.isEmpty() && searchQuery.isBlank()
}
