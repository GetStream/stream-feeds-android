/*
 * Copyright (c) 2014-2026 Stream.io Inc. All rights reserved.
 *
 * Licensed under the Stream License;
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    https://github.com/GetStream/stream-feeds-android/blob/main/LICENSE
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.getstream.feeds.android.client.internal.model

import io.getstream.feeds.android.client.api.model.CommentData
import io.getstream.feeds.android.client.api.model.FeedsReactionData
import io.getstream.feeds.android.client.api.model.ThreadedCommentData
import io.getstream.feeds.android.client.api.state.query.CommentsSortDataFields
import io.getstream.feeds.android.client.internal.utils.upsert
import io.getstream.feeds.android.client.internal.utils.upsertSorted
import io.getstream.feeds.android.network.models.ThreadedCommentResponse

/** Converts a [ThreadedCommentResponse] to a [ThreadedCommentData] model. */
internal fun ThreadedCommentResponse.toModel(): ThreadedCommentData =
    ThreadedCommentData(
        attachments = attachments,
        bookmarkCount = bookmarkCount,
        confidenceScore = confidenceScore,
        controversyScore = controversyScore,
        createdAt = createdAt,
        custom = custom,
        deletedAt = deletedAt,
        downvoteCount = downvoteCount,
        editedAt = editedAt,
        hidden = hidden,
        id = id,
        latestReactions = latestReactions?.map { it.toModel() }.orEmpty(),
        mentionedUsers = mentionedUsers.map { it.toModel() },
        meta = meta,
        moderation = moderation?.toModel(),
        objectId = objectId,
        objectType = objectType,
        originalLanguage = i18n.originalLanguage(),
        ownReactions = ownReactions.map { it.toModel() },
        parentId = parentId,
        reactionCount = reactionCount,
        reactionGroups = reactionGroups?.mapValues { (_, v) -> v.toModel() }.orEmpty(),
        replies = replies?.map { it.toModel() },
        replyCount = replyCount,
        score = score,
        status = status.toModel(),
        text = text,
        translations = i18n.translations(),
        updatedAt = updatedAt,
        upvoteCount = upvoteCount,
        user = user.toModel(),
    )

/**
 * Sets the comment data for this threaded comment, replacing its properties with those from the
 * provided [CommentData]. [ThreadedCommentData.ownReactions] is not overwritten because "own" data
 * coming from WS event is not reliable. Optionally, a different instance can be provided to be used
 * instead of the current one. Translations are preserved while the text is unchanged, because WS
 * events never carry them.
 *
 * @param comment The [CommentData] to set for this threaded comment.
 * @return A new [ThreadedCommentData] instance with the updated comment data.
 */
internal fun ThreadedCommentData.update(
    comment: CommentData,
    ownReactions: List<FeedsReactionData> = this.ownReactions,
): ThreadedCommentData {
    val keepTranslations =
        keepsTranslations(text, comment.text, comment.translations, comment.originalLanguage)
    return this.copy(
        attachments = comment.attachments,
        bookmarkCount = comment.bookmarkCount,
        confidenceScore = comment.confidenceScore,
        controversyScore = comment.controversyScore,
        createdAt = comment.createdAt,
        custom = comment.custom,
        deletedAt = comment.deletedAt,
        downvoteCount = comment.downvoteCount,
        editedAt = comment.editedAt,
        id = comment.id,
        latestReactions = comment.latestReactions,
        mentionedUsers = comment.mentionedUsers,
        meta = this.meta,
        moderation = comment.moderation,
        objectId = comment.objectId,
        objectType = comment.objectType,
        originalLanguage = if (keepTranslations) originalLanguage else comment.originalLanguage,
        ownReactions = ownReactions,
        parentId = comment.parentId,
        reactionCount = comment.reactionCount,
        reactionGroups = comment.reactionGroups,
        replies = this.replies,
        replyCount = comment.replyCount,
        score = comment.score,
        status = comment.status,
        text = comment.text,
        translations = if (keepTranslations) translations else comment.translations,
        updatedAt = comment.updatedAt,
        upvoteCount = comment.upvoteCount,
        user = comment.user,
    )
}

/**
 * Calls [changeReactions] with a [filter] operation to remove the reaction.
 *
 * @see changeReactions
 */
internal fun ThreadedCommentData.removeReaction(
    updated: CommentData,
    reaction: FeedsReactionData,
    currentUserId: String,
): ThreadedCommentData =
    changeReactions(updated, reaction, currentUserId) { filter { it.id != reaction.id } }

/**
 * Calls [changeReactions] with an [upsert] operation.
 *
 * @see changeReactions
 */
internal fun ThreadedCommentData.upsertReaction(
    updated: CommentData,
    reaction: FeedsReactionData,
    currentUserId: String,
    enforceUnique: Boolean,
): ThreadedCommentData =
    changeReactions(updated, reaction, currentUserId) { upsertReaction(reaction, enforceUnique) }

/**
 * Merges the receiver comment with [updated] and updates own reactions using the provided
 * [updateOwnReactions] function if the reaction belongs to the current user.
 *
 * @param updated The updated comment data to merge with the current one.
 * @param reaction The reaction that was added or removed.
 * @param currentUserId The ID of the current user, used to determine if the reaction belongs to
 *   them.
 * @param updateOwnReactions A function that takes the current list of own reactions and returns the
 *   updated list of own reactions.
 * @return The updated [ThreadedCommentData] instance.
 */
internal inline fun ThreadedCommentData.changeReactions(
    updated: CommentData,
    reaction: FeedsReactionData,
    currentUserId: String,
    updateOwnReactions: List<FeedsReactionData>.() -> List<FeedsReactionData>,
): ThreadedCommentData {
    val updatedOwnReactions =
        if (reaction.user.id == currentUserId) {
            this.ownReactions.updateOwnReactions()
        } else {
            this.ownReactions
        }

    return update(updated, ownReactions = updatedOwnReactions)
}

/**
 * Refreshes this comment, or the reply with the same id at any depth, with [comment], a complete
 * response from the API. Unlike [update] with its defaults, it takes the current user's reactions
 * from [comment]. A comment that is not loaded is left out.
 */
internal fun ThreadedCommentData.refreshNested(comment: CommentData): ThreadedCommentData =
    when {
        id == comment.id -> update(comment, ownReactions = comment.ownReactions)
        replies.isNullOrEmpty() -> this
        else -> copy(replies = replies.map { it.refreshNested(comment) })
    }

/** Whether this comment, or one of its loaded replies at any depth, has the given [commentId]. */
internal fun ThreadedCommentData.containsNested(commentId: String): Boolean =
    id == commentId || replies.orEmpty().any { it.containsNested(commentId) }

/**
 * Searches for the parent comment of the given [reply] and upserts it in the replies list.
 *
 * @param reply The reply comment to upsert.
 * @param comparator The comparator used to maintain the sort order of replies.
 * @return A new [ThreadedCommentData] instance with the updated replies.
 */
internal fun ThreadedCommentData.upsertNestedReply(
    reply: CommentData,
    comparator: Comparator<CommentsSortDataFields>,
): ThreadedCommentData =
    when {
        // If this comment is the parent, upsert the reply directly
        id == reply.parentId -> upsertReply(reply, comparator)
        // If this comment has no replies, return it unchanged
        replies.isNullOrEmpty() -> this
        // If this comment has replies, recursively search through them
        else -> {
            val updatedReplies =
                replies.map { replyComment -> replyComment.upsertNestedReply(reply, comparator) }
            copy(replies = updatedReplies)
        }
    }

/**
 * Adds or updates a reply in the replies list and updates the reply count accordingly.
 *
 * @param reply The reply comment to upsert.
 * @return A new [ThreadedCommentData] instance with the updated replies and reply count.
 */
private fun ThreadedCommentData.upsertReply(
    reply: CommentData,
    comparator: Comparator<CommentsSortDataFields>,
): ThreadedCommentData {
    val currentReplies = replies.orEmpty()
    val updatedReplies =
        currentReplies.upsertSorted(
            element = ThreadedCommentData(reply),
            idSelector = ThreadedCommentData::id,
            comparator = comparator,
            update = { it.update(reply) },
        )
    val updatedCount =
        if (updatedReplies.size > currentReplies.size) {
            replyCount + 1
        } else {
            replyCount
        }
    return copy(replies = updatedReplies, replyCount = updatedCount)
}

/**
 * Removes a comment with the given [commentId] from the list.
 *
 * @param commentId The ID of the comment to remove.
 * @return A new list of [ThreadedCommentData] with the specified comment removed.
 */
internal fun List<ThreadedCommentData>.removeComment(commentId: String): List<ThreadedCommentData> {
    val indexToRemove = indexOfFirst { it.id == commentId }
    return if (indexToRemove >= 0) {
        // A top-level comment was removed, update the state
        toMutableList().apply { removeAt(indexToRemove) }
    } else {
        // It might be a nested reply, search and remove recursively
        map { parent -> parent.removeReply(commentId) }
    }
}

private fun ThreadedCommentData.removeReply(commentIdToRemove: String): ThreadedCommentData {
    // If this comment has no replies, nothing to remove
    if (replies.isNullOrEmpty()) {
        return this
    }
    // Check if the comment to remove is a direct reply
    val indexToRemove = replies.indexOfFirst { it.id == commentIdToRemove }
    if (indexToRemove >= 0) {
        // Found and removed a direct child, update reply count
        return copy(
            replies = replies.toMutableList().apply { removeAt(indexToRemove) },
            replyCount = replyCount - 1,
        )
    }
    // If not found, recursively check each reply
    return copy(replies = replies.map { child -> child.removeReply(commentIdToRemove) })
}
