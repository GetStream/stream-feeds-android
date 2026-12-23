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

import io.getstream.feeds.android.client.api.model.CommentData
import io.getstream.feeds.android.client.api.model.FeedsReactionData
import io.getstream.feeds.android.client.api.model.PaginationData
import io.getstream.feeds.android.client.api.model.ThreadedCommentData
import io.getstream.feeds.android.client.api.state.CommentReplyListState
import io.getstream.feeds.android.client.api.state.query.CommentRepliesQuery
import io.getstream.feeds.android.client.internal.model.PaginationResult
import io.getstream.feeds.android.client.internal.model.containsNested
import io.getstream.feeds.android.client.internal.model.removeComment
import io.getstream.feeds.android.client.internal.model.removeReaction
import io.getstream.feeds.android.client.internal.model.update
import io.getstream.feeds.android.client.internal.model.upsertNestedReply
import io.getstream.feeds.android.client.internal.model.upsertReaction
import io.getstream.feeds.android.client.internal.state.query.toComparator
import io.getstream.feeds.android.client.internal.utils.upsertSorted
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * An observable object representing the current state of a comment's reply list.
 *
 * This class manages the state of replies for a specific comment, including the list of replies,
 * pagination information, and real-time updates from WebSocket events. It automatically handles
 * reply updates and reaction changes.
 *
 * @property query The query configuration used to fetch replies.
 * @property currentUserId The ID of the current user, used for reaction management.
 */
internal class CommentReplyListStateImpl(
    override val query: CommentRepliesQuery,
    private val currentUserId: String,
) : CommentReplyListMutableState {

    private val _replies: MutableStateFlow<List<ThreadedCommentData>> =
        MutableStateFlow(emptyList())

    private var _pagination: PaginationData? = null

    override val replies: StateFlow<List<ThreadedCommentData>>
        get() = _replies.asStateFlow()

    override val pagination: PaginationData?
        get() = _pagination

    private val comparator = query.sort.toComparator()

    override fun onQueryReplies(result: PaginationResult<ThreadedCommentData>, replace: Boolean) {
        _pagination = result.pagination
        if (replace) {
            _replies.update { result.models }
        } else {
            // Join the new page with the loaded replies and sort the result. A reply that an
            // event already added is replaced by the one from the page. The whole list is sorted
            // rather than merged, so it does not matter if the loaded replies are no longer in
            // order: events can add a reply that belongs to a later page, or change the score
            // of a loaded one
            _replies.update { current ->
                val pageIds = result.models.mapTo(mutableSetOf(), ThreadedCommentData::id)
                (current.filterNot { it.id in pageIds } + result.models).sortedWith(comparator)
            }
        }
    }

    override fun onCommentRemoved(commentId: String) {
        if (commentId == query.commentId) {
            // If the deleted comment is the parent comment, we clear the entire state
            _replies.update { emptyList() }
        } else {
            onReplyRemoved(commentId)
        }
    }

    private fun onReplyRemoved(commentId: String) {
        _replies.update { current -> current.removeComment(commentId) }
    }

    override fun onCommentUpserted(comment: CommentData) {
        if (comment.parentId == null) {
            // Comment is not a reply, ignore it
            return
        }
        _replies.update { current -> current.upsert(comment) }
    }

    override fun onCommentUpdated(comment: CommentData) {
        if (comment.parentId == null) return
        // An updated reply that is not loaded is not a new one: adding it would also count it as
        // a new reply of its parent
        _replies.update { current ->
            if (current.any { it.containsNested(comment.id) }) current.upsert(comment) else current
        }
    }

    private fun List<ThreadedCommentData>.upsert(reply: CommentData): List<ThreadedCommentData> =
        if (reply.parentId == query.commentId) {
            // A direct reply of the queried comment belongs to the list itself: its parent is not
            // one of the loaded replies
            upsertSorted(
                element = ThreadedCommentData(reply),
                idSelector = ThreadedCommentData::id,
                comparator = comparator,
                update = { it.update(reply) },
            )
        } else {
            // Otherwise, search for the parent in the loaded replies and add it to its replies
            map { parent -> parent.upsertNestedReply(reply, comparator) }
        }

    override fun onCommentReactionUpserted(
        comment: CommentData,
        reaction: FeedsReactionData,
        enforceUnique: Boolean,
    ) {
        _replies.update { current ->
            current.map { parent ->
                addNestedReplyReaction(parent, comment, reaction, enforceUnique)
            }
        }
    }

    override fun onCommentReactionRemoved(comment: CommentData, reaction: FeedsReactionData) {
        _replies.update { current ->
            current.map { parent -> removeNestedReplyReaction(parent, comment, reaction) }
        }
    }

    private fun addNestedReplyReaction(
        parent: ThreadedCommentData,
        comment: CommentData,
        reaction: FeedsReactionData,
        enforceUnique: Boolean,
    ): ThreadedCommentData {
        // If this comment is the parent, add the reaction directly
        if (parent.id == comment.id) {
            return parent.upsertReaction(comment, reaction, currentUserId, enforceUnique)
        }
        // If the parent has no replies, return it unchanged
        if (parent.replies.isNullOrEmpty()) {
            return parent
        }
        // Otherwise, recursively search for the comment in the replies
        return parent.copy(
            replies =
                parent.replies.map { child ->
                    addNestedReplyReaction(child, comment, reaction, enforceUnique)
                }
        )
    }

    private fun removeNestedReplyReaction(
        parent: ThreadedCommentData,
        comment: CommentData,
        reaction: FeedsReactionData,
    ): ThreadedCommentData {
        // If this comment is the parent, remove the reaction directly
        if (parent.id == comment.id) {
            return parent.removeReaction(comment, reaction, currentUserId)
        }
        // If the parent has no replies, return it unchanged
        if (parent.replies.isNullOrEmpty()) {
            return parent
        }
        // Otherwise, recursively search for the comment in the replies
        return parent.copy(
            replies =
                parent.replies.map { child -> removeNestedReplyReaction(child, comment, reaction) }
        )
    }
}

/** A mutable state interface for managing the state of a comment reply list. */
internal interface CommentReplyListMutableState :
    CommentReplyListState, CommentReplyListStateUpdates

/**
 * An interface that defines the methods for handling updates to the state of a comment reply list.
 */
internal interface CommentReplyListStateUpdates {

    /**
     * Handles the result of a query for replies to a comment. When [replace] is true, the current
     * state is replaced with the new results. When [replace] is false, the new results are appended
     * to the existing state.
     *
     * @param result The pagination result containing the replies to the comment.
     * @param replace Whether to replace the current state or append to it.
     */
    fun onQueryReplies(result: PaginationResult<ThreadedCommentData>, replace: Boolean = false)

    /**
     * Handles the removal of a comment reply.
     *
     * @param commentId The ID of the comment that was removed.
     */
    fun onCommentRemoved(commentId: String)

    /**
     * Handles the addition of a new comment reply. It is counted as a new reply of its parent,
     * unless it is already loaded.
     *
     * @param comment The comment data for the newly added reply.
     */
    fun onCommentUpserted(comment: CommentData)

    /**
     * Handles the update of a comment reply. Only a loaded reply changes: the reply is not added to
     * the list and no reply count changes.
     *
     * @param comment The comment data for the updated reply.
     */
    fun onCommentUpdated(comment: CommentData)

    /**
     * Handles the addition of a reaction to a comment reply.
     *
     * @param comment The comment that received the reaction.
     * @param reaction The reaction data that was added to the comment.
     * @param enforceUnique Whether to replace existing reactions by the same user.
     */
    fun onCommentReactionUpserted(
        comment: CommentData,
        reaction: FeedsReactionData,
        enforceUnique: Boolean,
    )

    /**
     * Handles the removal of a reaction from a comment reply.
     *
     * @param comment The comment that had the reaction removed.
     * @param reaction The reaction data that was removed from the comment.
     */
    fun onCommentReactionRemoved(comment: CommentData, reaction: FeedsReactionData)
}
