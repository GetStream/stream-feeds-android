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
import io.getstream.feeds.android.client.api.state.CommentListState
import io.getstream.feeds.android.client.api.state.query.CommentsQuery
import io.getstream.feeds.android.client.internal.model.PaginationResult
import io.getstream.feeds.android.client.internal.model.removeReaction
import io.getstream.feeds.android.client.internal.model.update
import io.getstream.feeds.android.client.internal.model.upsertReaction
import io.getstream.feeds.android.client.internal.state.query.matches
import io.getstream.feeds.android.client.internal.state.query.toComparator
import io.getstream.feeds.android.client.internal.utils.updateIf
import io.getstream.feeds.android.client.internal.utils.upsertSorted
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * An observable state object that manages the current state of a comment list.
 *
 * This interface maintains the current list of comments, pagination information, and provides
 * real-time updates. It automatically handles WebSocket events to keep the comment list
 * synchronized.
 *
 * ## Features
 * - **Observable State**: Uses flow properties for reactive UI updates
 * - **Real-time Updates**: Automatically receives WebSocket events for comment changes
 * - **Pagination Support**: Tracks pagination state for loading more comments
 * - **Change Handlers**: Internal handlers for processing WebSocket events
 *
 * @property query The query used to fetch the comments.
 */
internal class CommentListStateImpl(
    override val query: CommentsQuery,
    private val currentUserId: String,
) : CommentListMutableState {

    private val _comments: MutableStateFlow<List<CommentData>> = MutableStateFlow(emptyList())

    private var _pagination: PaginationData? = null

    override val comments: StateFlow<List<CommentData>>
        get() = _comments.asStateFlow()

    override val pagination: PaginationData?
        get() = _pagination

    private val comparator = query.sort.toComparator()

    override fun onQueryComments(result: PaginationResult<CommentData>, replace: Boolean) {
        _pagination = result.pagination
        if (replace) {
            // Replace the current comments with the new ones
            _comments.update { result.models }
        } else {
            // The loaded comments may be out of order by now, as a reaction changes the score of a
            // comment without moving it, so the whole list is sorted, not only merged with the page
            _comments.update { current ->
                val pageIds = result.models.mapTo(mutableSetOf(), CommentData::id)
                (current.filterNot { it.id in pageIds } + result.models).sortedWith(comparator)
            }
        }
    }

    override fun onCommentUpserted(comment: CommentData) {
        _comments.update { current ->
            current.upsertSorted(
                element = comment,
                idSelector = CommentData::id,
                comparator = comparator,
                update = { it.update(comment) },
            )
        }
    }

    override fun onCommentUpdated(comment: CommentData) {
        _comments.update { current ->
            // Events miss per-user fields such as `hidden`, so the filter is checked against the
            // comment merged with the one already in the list.
            val merged = current.firstOrNull { it.id == comment.id }?.update(comment) ?: comment
            if (merged matches query.filter) {
                current.upsertSorted(merged, CommentData::id, comparator)
            } else {
                current.filter { it.id != comment.id }
            }
        }
    }

    override fun onCommentRemoved(commentId: String) {
        _comments.update { current -> current.filter { it.id != commentId } }
    }

    override fun onCommentReactionRemoved(comment: CommentData, reaction: FeedsReactionData) {
        _comments.update { current ->
            current.updateIf({ it.id == comment.id }) {
                it.removeReaction(comment, reaction, currentUserId)
            }
        }
    }

    override fun onCommentReactionUpserted(
        comment: CommentData,
        reaction: FeedsReactionData,
        enforceUnique: Boolean,
    ) {
        _comments.update { current ->
            current.updateIf({ it.id == comment.id }) {
                it.upsertReaction(comment, reaction, currentUserId, enforceUnique)
            }
        }
    }
}

internal interface CommentListMutableState : CommentListState, CommentListStateUpdates

/** Interface defining the methods for updating the comment list state. */
internal interface CommentListStateUpdates {

    /**
     * Handles the result of querying comments.
     *
     * @param result The pagination result containing the comments.
     * @param replace Whether to replace the current comments or merge with them.
     */
    fun onQueryComments(result: PaginationResult<CommentData>, replace: Boolean = false)

    /**
     * Handles the addition or update of a comment in the list.
     *
     * @param comment The comment data.
     */
    fun onCommentUpserted(comment: CommentData)

    /**
     * Handles an update to a comment. The comment is merged with the one in the list, then kept or
     * added if it matches the query filter, and removed otherwise.
     *
     * @param comment The updated comment data.
     */
    fun onCommentUpdated(comment: CommentData)

    /**
     * Handles the removal of a comment from the list.
     *
     * @param commentId The ID of the removed comment.
     */
    fun onCommentRemoved(commentId: String)

    /**
     * Handles the removal of a reaction from a comment.
     *
     * @param comment The comment from which the reaction was removed.
     * @param reaction The reaction that was removed.
     */
    fun onCommentReactionRemoved(comment: CommentData, reaction: FeedsReactionData)

    /**
     * Handles the addition or update of a reaction in a comment.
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
}
