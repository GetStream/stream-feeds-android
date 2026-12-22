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

import io.getstream.android.core.api.model.location.LocationCoordinate
import io.getstream.feeds.android.client.api.model.ActivityData
import io.getstream.feeds.android.client.api.model.ActivityDataVisibility
import io.getstream.feeds.android.client.api.model.BookmarkData
import io.getstream.feeds.android.client.api.model.CommentData
import io.getstream.feeds.android.client.api.model.FeedId
import io.getstream.feeds.android.client.api.model.FeedsReactionData
import io.getstream.feeds.android.client.api.model.RestrictReplies
import io.getstream.feeds.android.client.internal.utils.updateIf
import io.getstream.feeds.android.client.internal.utils.upsert
import io.getstream.feeds.android.network.models.ActivityResponse
import io.getstream.feeds.android.network.models.ActivityVisibility
import io.getstream.feeds.android.network.models.Location
import io.getstream.feeds.android.network.models.RestrictReplies as NetworkRestrictReplies
import kotlin.math.max

/** Converts an [ActivityResponse] to an [ActivityData] model. */
internal fun ActivityResponse.toModel(): ActivityData =
    ActivityData(
        attachments = attachments,
        bookmarkCount = bookmarkCount,
        collections = collections.mapValues { it.value.toModel() },
        commentCount = commentCount,
        comments = comments.map { it.toModel() },
        createdAt = createdAt,
        currentFeed = currentFeed?.toModel(),
        custom = custom,
        deletedAt = deletedAt,
        editedAt = editedAt,
        expiresAt = expiresAt,
        feeds = feeds.map(::FeedId),
        filterTags = filterTags,
        friendReactionCount = friendReactionCount,
        friendReactions = friendReactions?.map { it.toModel() }.orEmpty(),
        hidden = hidden,
        id = id,
        interestTags = interestTags,
        isRead = isRead,
        isSeen = isSeen,
        isWatched = isWatched,
        latestReactions = latestReactions.map { it.toModel() },
        latestShares = latestShares?.map { it.toModel() }.orEmpty(),
        location = location,
        mentionedUsers = mentionedUsers.map { it.toModel() },
        metrics = metrics.orEmpty(),
        moderation = moderation?.toModel(),
        moderationAction = moderationAction,
        notificationContext = notificationContext,
        ownBookmarks = ownBookmarks.map { it.toModel() },
        originalLanguage = i18n.originalLanguage(),
        ownReactions = ownReactions.map { it.toModel() },
        parent = parent?.toModel(),
        poll = poll?.toModel(),
        popularity = popularity,
        position = position,
        preview = preview,
        reactionCount = reactionCount,
        reactionGroups = reactionGroups.mapValues { it.value.toModel() },
        reasons = reasons.orEmpty(),
        restrictReplies = restrictReplies.toModel(),
        score = score,
        scoreVars = scoreVars.orEmpty(),
        searchData = searchData,
        selectorSource = selectorSource,
        shareCount = shareCount,
        text = text,
        topLevelCommentCount = topLevelCommentCount,
        translations = i18n.translations(),
        type = type,
        updatedAt = updatedAt,
        user = user.toModel(),
        visibility = visibility.toModel(),
        visibilityTag = visibilityTag,
    )

/** Converts a [NetworkRestrictReplies] to a [RestrictReplies]. */
internal fun NetworkRestrictReplies.toModel(): RestrictReplies =
    when (this) {
        NetworkRestrictReplies.Everyone -> RestrictReplies.Everyone
        NetworkRestrictReplies.Nobody -> RestrictReplies.Nobody
        NetworkRestrictReplies.PeopleIFollow -> RestrictReplies.PeopleIFollow
        is NetworkRestrictReplies.Unknown -> RestrictReplies.Unknown(unknownValue)
    }

/** Converts a [ActivityVisibility] to a [ActivityDataVisibility]. */
internal fun ActivityVisibility.toModel(): ActivityDataVisibility =
    when (this) {
        ActivityVisibility.Private -> ActivityDataVisibility.Private
        ActivityVisibility.Public -> ActivityDataVisibility.Public
        ActivityVisibility.Tag -> ActivityDataVisibility.Tag
        is ActivityVisibility.Unknown -> ActivityDataVisibility.Unknown(unknownValue)
    }

/**
 * Extension function to update the activity while preserving own bookmarks, reactions, poll votes,
 * and feed own data because "own" data from WS events is not reliable. Optionally, different
 * instances can be provided to be used instead of the current ones. Translations are preserved
 * while the text is unchanged, because WS events never carry them. [ActivityData.hidden] is always
 * preserved, because it is per viewer and only feed and activity queries return it; events and
 * single-activity responses always carry `false`. The fields only some reads return (read, seen and
 * watched state, position, reasons, score variables, selector source and the top-level comment
 * count) are preserved when the update does not carry them. [ActivityData.preview] is taken from
 * the update, because the backend sets it per recipient. The comments are taken from the update,
 * but one that is already loaded keeps what [CommentData.update] keeps, such as the current user's
 * reactions. The parent, the activity a repost embeds, is updated in the same way when the update
 * carries the same one, so it keeps the current user's data too. A parent that is loaded as a
 * preview is kept when the update carries the full one, as in [updateParentIf].
 */
internal fun ActivityData.update(
    updated: ActivityData,
    ownBookmarks: List<BookmarkData> = this.ownBookmarks,
    ownReactions: List<FeedsReactionData> = this.ownReactions,
): ActivityData {
    // currentFeed is missing in WS events when an activity is added to multiple feeds
    val updatedCurrentFeed =
        if (updated.currentFeed == null && updated.feeds.size > 1) {
            this.currentFeed
        } else {
            updated.currentFeed?.let { this.currentFeed?.update(it) ?: it }
        }

    val commentsById = comments.associateBy(CommentData::id)
    val currentParent = parent
    val updatedParent =
        updated.parent?.let { newParent ->
            when {
                currentParent == null || currentParent.id != newParent.id -> newParent
                // A loaded preview is kept, as in updateParentIf
                currentParent.preview && !newParent.preview -> currentParent
                else -> currentParent.update(newParent)
            }
        }

    return refreshWith(updated)
        .copy(
            comments = updated.comments.map { commentsById[it.id]?.update(it) ?: it },
            ownBookmarks = ownBookmarks,
            ownReactions = ownReactions,
            parent = updatedParent,
            friendReactions = friendReactions,
            friendReactionCount = friendReactionCount,
            isRead = updated.isRead ?: isRead,
            isSeen = updated.isSeen ?: isSeen,
            isWatched = updated.isWatched ?: isWatched,
            position = updated.position ?: position,
            reasons = updated.reasons.ifEmpty { reasons },
            scoreVars = updated.scoreVars.ifEmpty { scoreVars },
            selectorSource = updated.selectorSource ?: selectorSource,
            topLevelCommentCount = updated.topLevelCommentCount ?: topLevelCommentCount,
            poll = updated.poll?.let { poll?.update(it) ?: it },
            currentFeed = updatedCurrentFeed,
        )
}

/**
 * Applies [update] to this activity if it matches [filter], and to its parent, the activity a
 * repost embeds, if the parent matches. A change to an activity is then also shown where a repost
 * embeds it.
 */
internal inline fun ActivityData.updateWithParentIf(
    filter: (ActivityData) -> Boolean,
    update: (ActivityData) -> ActivityData,
): ActivityData = (if (filter(this)) update(this) else this).updateParentIf(filter, update)

/**
 * Applies [update] to the parent, the activity a repost embeds, if it matches [filter]. A parent
 * that is a preview stays as it is when [update] would turn it into the full activity, as an event
 * carrying the full activity does: reads embed the preview, so the full one would be replaced by it
 * again on the next read, and it would show none of the current user's reactions and bookmarks.
 */
internal inline fun ActivityData.updateParentIf(
    filter: (ActivityData) -> Boolean,
    update: (ActivityData) -> ActivityData,
): ActivityData {
    val parent = parent
    if (parent == null || !filter(parent)) return this
    val updated = update(parent)
    return if (parent.preview && !updated.preview) this else copy(parent = updated)
}

/** Updates the parent, the activity a repost embeds, with [updated] if it is the same activity. */
internal fun ActivityData.updateParentWith(updated: ActivityData): ActivityData =
    updateParentIf({ it.id == updated.id }) { it.update(updated) }

/**
 * Returns [fetched], a complete single-activity response, with the two things such a response does
 * not carry taken from this activity: [ActivityData.hidden], which it always returns as `false`,
 * and the loaded translations, which are kept while the text is unchanged.
 */
internal fun ActivityData.refreshWith(fetched: ActivityData): ActivityData {
    val keepTranslations =
        keepsTranslations(text, fetched.text, fetched.translations, fetched.originalLanguage)

    return fetched.copy(
        hidden = hidden,
        originalLanguage = if (keepTranslations) originalLanguage else fetched.originalLanguage,
        translations = if (keepTranslations) translations else fetched.translations,
    )
}

/**
 * Adds a comment to the activity, updating the comment count and the list of comments. A comment
 * that is already in the list is updated instead, keeping what [CommentData.update] keeps, such as
 * the current user's reactions.
 *
 * @param comment The comment to be added.
 * @return A new [ActivityData] instance with the updated comments and comment count.
 */
internal fun ActivityData.upsertComment(comment: CommentData): ActivityData {
    val updatedComments =
        this.comments.upsert(comment, CommentData::id, update = { it.update(comment) })
    val updatedCommentCount =
        if (updatedComments.size > this.comments.size) {
            this.commentCount + 1
        } else {
            this.commentCount
        }
    return this.copy(comments = updatedComments, commentCount = updatedCommentCount)
}

/**
 * Updates a comment of the activity with [comment], keeping what [CommentData.update] keeps, such
 * as the current user's reactions. A comment that is not in the list is left out and the comment
 * count stays as it is: an updated comment is not a new one, it may just not be loaded.
 */
internal fun ActivityData.updateComment(comment: CommentData): ActivityData =
    copy(comments = comments.updateIf({ it.id == comment.id }) { it.update(comment) })

/**
 * Refreshes a comment of the activity with [comment], a complete response from the API. Unlike
 * [upsertComment], it takes the current user's reactions from [comment]. A comment that is not in
 * the list is left out.
 */
internal fun ActivityData.refreshComment(comment: CommentData): ActivityData =
    copy(
        comments =
            comments.updateIf({ it.id == comment.id }) {
                it.update(comment, ownReactions = comment.ownReactions)
            }
    )

/**
 * Removes a comment from the activity, updating the comment count and the list of comments.
 *
 * @param commentId The ID of the comment to be removed.
 * @return A new [ActivityData] instance with the updated comments and comment count.
 */
internal fun ActivityData.removeComment(commentId: String): ActivityData {
    val updatedComments = this.comments.filter { it.id != commentId }
    return this.copy(comments = updatedComments, commentCount = max(0, this.commentCount - 1))
}

/**
 * Removes the own bookmarks that belong to the folder and lowers the bookmark count by the same
 * number. Deleting a folder deletes its bookmarks, and the event only carries the folder.
 *
 * @param folderId The ID of the deleted folder.
 * @return The updated [ActivityData], or the same instance if no own bookmark is in the folder.
 */
internal fun ActivityData.removeOwnBookmarksInFolder(folderId: String): ActivityData {
    if (!hasOwnBookmarkInFolder(folderId)) return this
    val remaining = ownBookmarks.filter { it.folder?.id != folderId }
    val removed = ownBookmarks.size - remaining.size
    return copy(ownBookmarks = remaining, bookmarkCount = max(0, bookmarkCount - removed))
}

/** Whether any of the current user's bookmarks of this activity is in the folder. */
internal fun ActivityData.hasOwnBookmarkInFolder(folderId: String): Boolean =
    ownBookmarks.any { it.folder?.id == folderId }

/**
 * Calls [changeBookmarks] with a [filter] operation to remove the bookmark.
 *
 * @see changeBookmarks
 */
internal fun ActivityData.deleteBookmark(bookmark: BookmarkData, currentUserId: String) =
    changeBookmarks(bookmark, currentUserId) { filter { it.id != bookmark.id } }

/**
 * Calls [changeBookmarks] with an [upsert] operation.
 *
 * @see changeBookmarks
 */
internal fun ActivityData.upsertBookmark(
    bookmark: BookmarkData,
    currentUserId: String,
): ActivityData = changeBookmarks(bookmark, currentUserId) { upsert(bookmark, BookmarkData::id) }

/**
 * Merges the receiver activity with [bookmark]'s [BookmarkData.activity] and updates own bookmarks
 * using the provided [updateOwnBookmarks] function if the bookmark belongs to the current user.
 *
 * @param bookmark The bookmark that was added or removed.
 * @param currentUserId The ID of the current user, used to determine if the bookmark belongs to
 *   them.
 * @param updateOwnBookmarks A function that takes the current list of own bookmarks and returns the
 *   updated list of own bookmarks.
 * @return The updated [ActivityData] instance.
 */
internal inline fun ActivityData.changeBookmarks(
    bookmark: BookmarkData,
    currentUserId: String,
    updateOwnBookmarks: List<BookmarkData>.() -> List<BookmarkData>,
): ActivityData {
    val updatedOwnBookmarks =
        if (bookmark.user.id == currentUserId) {
            this.ownBookmarks.updateOwnBookmarks()
        } else {
            this.ownBookmarks
        }

    return update(updated = bookmark.activity, ownBookmarks = updatedOwnBookmarks)
}

/**
 * Calls [changeReactions] with a [filter] operation to remove the reaction.
 *
 * @see changeReactions
 */
internal fun ActivityData.removeReaction(
    updated: ActivityData,
    reaction: FeedsReactionData,
    currentUserId: String,
): ActivityData =
    changeReactions(updated, reaction, currentUserId) { filter { it.id != reaction.id } }

/**
 * Calls [changeReactions] with an [upsert] operation.
 *
 * @see changeReactions
 */
internal fun ActivityData.upsertReaction(
    updated: ActivityData,
    reaction: FeedsReactionData,
    currentUserId: String,
    enforceUnique: Boolean,
): ActivityData =
    changeReactions(updated, reaction, currentUserId) { upsertReaction(reaction, enforceUnique) }

/**
 * Merges the receiver activity with [updated] and updates own reactions using the provided
 * [updateOwnReactions] function if the reaction belongs to the current user.
 *
 * @param updated The updated activity data to merge with the current activity.
 * @param reaction The reaction that was added or removed.
 * @param currentUserId The ID of the current user, used to determine if the reaction belongs to
 *   them.
 * @param updateOwnReactions A function that takes the current list of own reactions and returns the
 *   updated list of own reactions.
 * @return The updated [ActivityData] instance.
 */
internal inline fun ActivityData.changeReactions(
    updated: ActivityData,
    reaction: FeedsReactionData,
    currentUserId: String,
    updateOwnReactions: List<FeedsReactionData>.() -> List<FeedsReactionData>,
): ActivityData {
    val updatedOwnReactions =
        if (reaction.user.id == currentUserId) {
            this.ownReactions.updateOwnReactions()
        } else {
            this.ownReactions
        }

    return update(updated, ownReactions = updatedOwnReactions)
}

internal fun ActivityData.removeCommentReaction(
    updated: CommentData,
    reaction: FeedsReactionData,
    currentUserId: String,
): ActivityData =
    copy(
        comments =
            comments.updateIf({ it.id == updated.id }) { comment ->
                comment.removeReaction(updated, reaction, currentUserId)
            }
    )

internal fun ActivityData.upsertCommentReaction(
    updated: CommentData,
    reaction: FeedsReactionData,
    currentUserId: String,
    enforceUnique: Boolean,
): ActivityData =
    copy(
        comments =
            comments.updateIf({ it.id == updated.id }) { comment ->
                comment.upsertReaction(updated, reaction, currentUserId, enforceUnique)
            }
    )

/** Updates the feed's own values in the [ActivityData]. */
internal fun ActivityData.updateFeedOwnValues(values: FeedOwnValues): ActivityData =
    copy(
        currentFeed =
            currentFeed?.copy(
                ownCapabilities = values.capabilities,
                ownFollowings = values.followings,
                ownFollows = values.follows,
                ownMembership = values.membership,
            )
    )

internal fun Location.toCoordinate() = LocationCoordinate(lat, lng)
