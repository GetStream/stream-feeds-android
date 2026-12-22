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

package io.getstream.feeds.android.client.internal.state

import io.getstream.feeds.android.client.api.model.ActivityData
import io.getstream.feeds.android.client.api.model.BookmarkData
import io.getstream.feeds.android.client.api.model.CommentData
import io.getstream.feeds.android.client.api.model.FeedId
import io.getstream.feeds.android.client.api.model.FeedsReactionData
import io.getstream.feeds.android.client.api.model.PollData
import io.getstream.feeds.android.client.api.model.PollVoteData
import io.getstream.feeds.android.client.api.model.ThreadedCommentData
import io.getstream.feeds.android.client.api.state.ActivityCommentListState
import io.getstream.feeds.android.client.api.state.ActivityState
import io.getstream.feeds.android.client.internal.model.FeedOwnValues
import io.getstream.feeds.android.client.internal.model.deleteBookmark
import io.getstream.feeds.android.client.internal.model.hasOwnBookmarkInFolder
import io.getstream.feeds.android.client.internal.model.refreshComment
import io.getstream.feeds.android.client.internal.model.refreshWith
import io.getstream.feeds.android.client.internal.model.removeComment
import io.getstream.feeds.android.client.internal.model.removeCommentReaction
import io.getstream.feeds.android.client.internal.model.removeOwnBookmarksInFolder
import io.getstream.feeds.android.client.internal.model.removeReaction
import io.getstream.feeds.android.client.internal.model.removeVote
import io.getstream.feeds.android.client.internal.model.update
import io.getstream.feeds.android.client.internal.model.updateComment
import io.getstream.feeds.android.client.internal.model.updateFeedOwnValues
import io.getstream.feeds.android.client.internal.model.updateParentIf
import io.getstream.feeds.android.client.internal.model.updateWithParentIf
import io.getstream.feeds.android.client.internal.model.upsertBookmark
import io.getstream.feeds.android.client.internal.model.upsertComment
import io.getstream.feeds.android.client.internal.model.upsertCommentReaction
import io.getstream.feeds.android.client.internal.model.upsertReaction
import io.getstream.feeds.android.client.internal.model.upsertVote
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * An observable object representing the current state of an activity.
 *
 * This class manages the state of a single activity including its comments, poll data, and
 * real-time updates. It automatically updates when WebSocket events are received and provides
 * change handlers for state modifications.
 *
 * @property activityCommentListState The mutable state for the list of comments associated with the
 *   activity.
 */
internal class ActivityStateImpl(
    private val currentUserId: String,
    private val activityCommentListState: ActivityCommentListState,
) : ActivityMutableState {

    private val _activity: MutableStateFlow<ActivityData?> = MutableStateFlow(null)
    private val _poll: MutableStateFlow<PollData?> = MutableStateFlow(null)

    override val activity: StateFlow<ActivityData?>
        get() = _activity.asStateFlow()

    override val comments: StateFlow<List<ThreadedCommentData>>
        get() = activityCommentListState.comments

    override val poll: StateFlow<PollData?>
        get() = _poll.asStateFlow()

    /**
     * Replaces the activity and its poll with [activity], a complete response from the API. Unlike
     * [onActivityUpdated], it takes the current user's reactions, bookmarks and poll votes from
     * [activity]. It keeps what a single-activity response does not carry: [ActivityData.hidden],
     * and the loaded translations while the text is unchanged.
     */
    fun setActivity(activity: ActivityData) {
        _activity.update { current -> current?.refreshWith(activity) ?: activity }
        _poll.update { activity.poll }
    }

    /**
     * Refreshes a comment of the loaded activity with [comment], a complete response from the API.
     * Unlike [onCommentUpserted], it takes the current user's reactions from [comment].
     */
    fun setComment(comment: CommentData) {
        _activity.update { current -> current?.refreshComment(comment) }
    }

    /**
     * Replaces the loaded poll with [poll], a complete response from the API. Unlike
     * [onPollUpdated], it takes the current user's votes from [poll].
     */
    fun setPoll(poll: PollData) {
        updatePoll(poll.id) { poll }
    }

    override fun onActivityRemoved() {
        _activity.update { null }
        _poll.update { null }
    }

    override fun onActivityUpdated(activity: ActivityData) {
        _activity.update { current -> current?.update(activity) ?: activity }
        _poll.update { current ->
            if (activity.poll == null) {
                null
            } else {
                current?.update(activity.poll) ?: activity.poll
            }
        }
    }

    override fun onParentUpdated(activity: ActivityData) {
        _activity.update { current ->
            current?.updateParentIf({ it.id == activity.id }) { it.update(activity) }
        }
    }

    override fun onActivityHidden(activityId: String, hidden: Boolean) {
        _activity.update { current ->
            if (current?.id == activityId) {
                current.copy(hidden = hidden)
            } else {
                current
            }
        }
    }

    override fun onReactionUpserted(
        reaction: FeedsReactionData,
        activity: ActivityData,
        enforceUnique: Boolean,
    ) {
        updateActivityWhere({ it.id == reaction.activityId }) {
            it.upsertReaction(activity, reaction, currentUserId, enforceUnique)
        }
    }

    override fun onReactionRemoved(reaction: FeedsReactionData, activity: ActivityData) {
        updateActivityWhere({ it.id == reaction.activityId }) {
            it.removeReaction(activity, reaction, currentUserId)
        }
    }

    override fun onBookmarkRemoved(bookmark: BookmarkData) {
        updateActivityWhere({ it.id == bookmark.activity.id }) {
            it.deleteBookmark(bookmark, currentUserId)
        }
    }

    override fun onBookmarkFolderRemoved(folderId: String) {
        updateActivityWhere({ it.hasOwnBookmarkInFolder(folderId) }) {
            it.removeOwnBookmarksInFolder(folderId)
        }
    }

    override fun onBookmarkUpserted(bookmark: BookmarkData) {
        updateActivityWhere({ it.id == bookmark.activity.id }) {
            it.upsertBookmark(bookmark, currentUserId)
        }
    }

    override fun onCommentRemoved(comment: CommentData) {
        updateActivityWhere({ it.id == comment.objectId }) { it.removeComment(comment.id) }
    }

    override fun onCommentUpserted(comment: CommentData) {
        updateActivityWhere({ it.id == comment.objectId }) { it.upsertComment(comment) }
    }

    override fun onCommentUpdated(comment: CommentData) {
        updateActivityWhere({ it.id == comment.objectId }) { it.updateComment(comment) }
    }

    override fun onCommentReactionRemoved(comment: CommentData, reaction: FeedsReactionData) {
        updateActivityWhere({ it.id == comment.objectId }) {
            it.removeCommentReaction(comment, reaction, currentUserId)
        }
    }

    override fun onCommentReactionUpserted(
        comment: CommentData,
        reaction: FeedsReactionData,
        enforceUnique: Boolean,
    ) {
        updateActivityWhere({ it.id == comment.objectId }) {
            it.upsertCommentReaction(comment, reaction, currentUserId, enforceUnique)
        }
    }

    override fun onPollDeleted(pollId: String) {
        updatePoll(pollId) { null }
    }

    override fun onPollUpdated(poll: PollData) {
        updatePoll(poll.id) { update(poll) }
    }

    override fun onPollVoteRemoved(poll: PollData, vote: PollVoteData) {
        updatePoll(poll.id) { removeVote(poll, vote, currentUserId) }
    }

    override fun onPollVoteUpserted(poll: PollData, vote: PollVoteData) {
        updatePoll(poll.id) { upsertVote(poll, vote, currentUserId) }
    }

    override fun onFeedOwnValuesUpdated(map: Map<FeedId, FeedOwnValues>) {
        updateActivityWhere({ it.currentFeed?.fid in map }) { activity ->
            // The null path should never be hit because of the filter above
            activity.currentFeed?.fid?.let(map::get)?.let(activity::updateFeedOwnValues) ?: activity
        }
    }

    private fun updatePoll(pollId: String, update: PollData.() -> PollData?) {
        // The poll of the parent, the activity a repost embeds
        _activity.update { current ->
            current?.updateParentIf({ it.poll?.id == pollId }) { parent ->
                parent.copy(poll = parent.poll?.let(update))
            }
        }
        if (_poll.value?.id != pollId) return

        var updated: PollData? = null
        _poll.update { current -> current?.let(update).also { updated = it } }
        _activity.update { current -> current?.copy(poll = updated) }
    }

    /**
     * Updates the activity if it matches [filter], and the parent it embeds if that matches, so
     * that a repost shows the change to the activity it embeds.
     */
    private inline fun updateActivityWhere(
        filter: (ActivityData) -> Boolean,
        update: (ActivityData) -> ActivityData,
    ) {
        _activity.update { current -> current?.updateWithParentIf(filter, update) }
    }
}

/**
 * Mutable state interface for activity state management.
 *
 * This interface extends the [ActivityState] and [ActivityStateUpdates] interfaces to provide a
 * mutable state representation of an activity, allowing updates to the activity and its associated
 * poll data.
 */
internal interface ActivityMutableState : ActivityState, ActivityStateUpdates

/**
 * Interface for handling updates to the activity state.
 *
 * This interface defines methods that are called when the activity or its associated poll is
 * updated, closed, deleted, or when votes are casted, changed, or removed.
 */
internal interface ActivityStateUpdates {
    /** Called when the activity is removed. */
    fun onActivityRemoved()

    /**
     * Called when the activity is updated.
     *
     * @param activity The updated activity data.
     */
    fun onActivityUpdated(activity: ActivityData)

    /**
     * Called when another activity is updated. It is applied if it is the parent, the activity that
     * this one embeds as a repost.
     *
     * @param activity The updated activity data.
     */
    fun onParentUpdated(activity: ActivityData)

    /**
     * Called when the activity is hidden or unhidden.
     *
     * @param activityId The ID of the activity that was hidden or unhidden.
     * @param hidden Whether the activity is hidden (true) or unhidden (false).
     */
    fun onActivityHidden(activityId: String, hidden: Boolean)

    /**
     * Called when a reaction is added to or updated in the activity.
     *
     * @param reaction The reaction that was added or updated.
     * @param activity The activity the reaction belongs to.
     * @param enforceUnique Whether to replace existing reactions by the same user.
     */
    fun onReactionUpserted(
        reaction: FeedsReactionData,
        activity: ActivityData,
        enforceUnique: Boolean,
    )

    /**
     * Called when a reaction is removed from the activity.
     *
     * @param reaction The reaction that was removed.
     * @param activity The activity from which the reaction was removed.
     */
    fun onReactionRemoved(reaction: FeedsReactionData, activity: ActivityData)

    /**
     * Called when a bookmark is removed from the activity.
     *
     * @param bookmark The bookmark that was deleted.
     */
    fun onBookmarkRemoved(bookmark: BookmarkData)

    /**
     * Called when a bookmark folder, and its bookmarks, was deleted.
     *
     * @param folderId The ID of the deleted folder.
     */
    fun onBookmarkFolderRemoved(folderId: String)

    /**
     * Called when a bookmark is added to or updated in an activity.
     *
     * @param bookmark The bookmark that was added or updated.
     */
    fun onBookmarkUpserted(bookmark: BookmarkData)

    /**
     * Called when a comment is removed from the activity.
     *
     * @param comment The comment that was removed.
     */
    fun onCommentRemoved(comment: CommentData)

    /**
     * Called when a comment is added to the activity. It is counted as a new comment, unless it is
     * already loaded.
     *
     * @param comment The comment that was added.
     */
    fun onCommentUpserted(comment: CommentData)

    /**
     * Called when a comment of the activity is updated. Only a loaded comment changes: the comment
     * is not added to the activity and the comment count stays as it is.
     *
     * @param comment The comment that was updated.
     */
    fun onCommentUpdated(comment: CommentData)

    /**
     * Called when a reaction is removed from a comment.
     *
     * @param comment The comment from which the reaction was removed.
     * @param reaction The reaction that was removed.
     */
    fun onCommentReactionRemoved(comment: CommentData, reaction: FeedsReactionData)

    /**
     * Called when a reaction is added to or updated in a comment.
     *
     * @param comment The comment to which the reaction was added or updated.
     * @param reaction The reaction that was added or updated.
     * @param enforceUnique Whether to replace existing reactions by the same user.
     */
    fun onCommentReactionUpserted(
        comment: CommentData,
        reaction: FeedsReactionData,
        enforceUnique: Boolean,
    )

    /**
     * Called when feed own values are updated.
     *
     * @param map A map of feed IDs to their updated own values.
     */
    fun onFeedOwnValuesUpdated(map: Map<FeedId, FeedOwnValues>)

    /**
     * Called when the associated poll is deleted.
     *
     * @param pollId The ID of the deleted poll.
     */
    fun onPollDeleted(pollId: String)

    /**
     * Called when the associated poll is updated.
     *
     * @param poll The updated poll data.
     */
    fun onPollUpdated(poll: PollData)

    /**
     * Called when a vote is removed from the poll.
     *
     * @param poll The poll associated with the removed vote.
     * @param vote The vote that was removed.
     */
    fun onPollVoteRemoved(poll: PollData, vote: PollVoteData)

    /**
     * Called when a vote is casted or changed in the poll.
     *
     * @param poll The poll associated with the vote.
     * @param vote The vote.
     */
    fun onPollVoteUpserted(poll: PollData, vote: PollVoteData)
}
