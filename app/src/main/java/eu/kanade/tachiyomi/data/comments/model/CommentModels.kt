package eu.kanade.tachiyomi.data.comments.model

import android.net.Uri
import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

object LenientIntSerializer : KSerializer<Int> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("LenientInt", PrimitiveKind.INT)

    override fun deserialize(decoder: Decoder): Int {
        val jsonDecoder = decoder as? JsonDecoder ?: return decoder.decodeInt()
        val element = jsonDecoder.decodeJsonElement()
        if (element is JsonNull) return 0
        val primitive = element as? JsonPrimitive ?: return 0
        primitive.intOrNull?.let { return it }
        primitive.booleanOrNull?.let { return if (it) 1 else 0 }
        return primitive.content.toIntOrNull() ?: 0
    }

    override fun serialize(encoder: Encoder, value: Int) {
        encoder.encodeInt(value)
    }
}

@Immutable
@Serializable
data class DantotsuUser(
    @SerialName("user_id") val userId: String = "",
    val username: String = "",
    @SerialName("profile_picture_url") val profilePictureUrl: String? = null,
    @Serializable(with = LenientIntSerializer::class)
    @SerialName("is_banned") val isBanned: Int = 0,
    @Serializable(with = LenientIntSerializer::class)
    @SerialName("is_mod") val isMod: Int = 0,
    @Serializable(with = LenientIntSerializer::class)
    @SerialName("is_admin") val isAdmin: Int = 0,
    @Serializable(with = LenientIntSerializer::class)
    @SerialName("total_votes") val totalVotes: Int = 0,
    @Serializable(with = LenientIntSerializer::class)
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
    @Serializable(with = LenientIntSerializer::class)
    val deleted: Int = 0,
    val tag: Int? = null,
    @Serializable(with = LenientIntSerializer::class)
    val upvotes: Int = 0,
    @Serializable(with = LenientIntSerializer::class)
    val downvotes: Int = 0,
    @SerialName("user_vote_type") val userVoteType: Int? = null,
    val username: String? = null,
    @SerialName("profile_picture_url") val profilePictureUrl: String? = null,
    val user: DantotsuCommentUserSummary? = null,
    @Serializable(with = LenientIntSerializer::class)
    @SerialName("is_mod") val isMod: Int = 0,
    @Serializable(with = LenientIntSerializer::class)
    @SerialName("is_admin") val isAdmin: Int = 0,
    @Serializable(with = LenientIntSerializer::class)
    @SerialName("reply_count") val replyCount: Int = 0,
    @Serializable(with = LenientIntSerializer::class)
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
    @Serializable(with = LenientIntSerializer::class)
    val totalPages: Int = 1,
)

@Serializable
data class DantotsuPostCommentResponse(
    val comment: DantotsuComment? = null,
    val id: Long? = null,
    @SerialName("comment_id") val commentId: Long? = null,
    @SerialName("user_id") val userId: String? = null,
    @SerialName("media_id") val mediaId: Long? = null,
    @SerialName("parent_comment_id") val parentCommentId: Long? = null,
    val content: String? = null,
    val timestamp: String? = null,
    @Serializable(with = LenientIntSerializer::class)
    val deleted: Int = 0,
    val tag: Int? = null,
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
    // ANZ -->
    val repliesExhausted: Boolean = false,
    // ANZ <--
) {
    // ANZ -->
    private val hasPendingReplyPages: Boolean
        get() = repliesExpanded && repliesPage < repliesTotalPages

    val hasMoreReplies: Boolean
        get() = !repliesExhausted && (comment.replyCount > replies.size || hasPendingReplyPages)
    // ANZ <--
}

// ANZ -->
@Immutable
data class DantotsuReplyNotification(
    val commentId: Long,
    val parentCommentId: Long? = null,
    val mediaId: Long? = null,
    val mediaTitle: String? = null,
    val username: String = "User",
    val profilePictureUrl: String? = null,
    val content: String = "",
    val timestamp: String = "",
    val tag: Int? = null,
)
// ANZ <--

@Immutable
data class CommentAttachment(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val previewUri: Uri?,
    val uploadedUrl: String? = null,
    val markdownAlt: String = "image",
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
    val sort: CommentSort = CommentSort.NEWEST,
    val selectedEpisodes: ImmutableList<Int> = persistentListOf(),
    val searchQuery: String = "",
    val blurProfanity: Boolean = true,
) {
    val isDefault: Boolean
        get() = sort == CommentSort.NEWEST && selectedEpisodes.isEmpty() && searchQuery.isBlank()
}
