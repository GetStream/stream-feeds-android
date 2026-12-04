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

import io.getstream.android.core.api.subscribe.StreamSubscriptionManager
import io.getstream.feeds.android.client.api.model.CommentData
import io.getstream.feeds.android.client.api.model.ThreadedCommentData
import io.getstream.feeds.android.client.api.state.ActivityCommentList
import io.getstream.feeds.android.client.api.state.ActivityCommentListState
import io.getstream.feeds.android.client.api.state.query.ActivityCommentsQuery
import io.getstream.feeds.android.client.internal.client.reconnect.PaginatedRefetchable
import io.getstream.feeds.android.client.internal.client.reconnect.ReconnectionRefetchHandler
import io.getstream.feeds.android.client.internal.model.PaginationResult
import io.getstream.feeds.android.client.internal.repository.CommentsRepository
import io.getstream.feeds.android.client.internal.state.event.handler.ActivityCommentListEventHandler
import io.getstream.feeds.android.client.internal.subscribe.StateUpdateEventListener

/**
 * A paginated list of activities that supports real-time updates and filtering.
 *
 * `ActivityList` provides a convenient way to fetch, paginate, and observe activities with
 * automatic real-time updates via WebSocket events. It manages the state of activities and provides
 * methods for loading more activities as needed.
 *
 * @property query The query configuration used for fetching comments.
 * @property currentUserId The ID of the current user.
 * @property commentsRepository The repository used to fetch comments.
 */
internal class ActivityCommentListImpl(
    override val query: ActivityCommentsQuery,
    private val currentUserId: String,
    private val commentsRepository: CommentsRepository,
    subscriptionManager: StreamSubscriptionManager<StateUpdateEventListener>,
    reconnectionRefetchHandler: ReconnectionRefetchHandler,
) : ActivityCommentList, PaginatedRefetchable<ThreadedCommentData> {

    private val _state: ActivityCommentListStateImpl =
        ActivityCommentListStateImpl(query, currentUserId)

    private val eventHandler =
        ActivityCommentListEventHandler(
            objectId = query.objectId,
            objectType = query.objectType,
            state = _state,
        )

    init {
        subscriptionManager.subscribe(eventHandler)
        reconnectionRefetchHandler.register(this)
    }

    override val state: ActivityCommentListState
        get() = _state

    /** Refreshes a loaded comment with [comment], a complete response from the API. */
    fun setComment(comment: CommentData) {
        _state.setComment(comment)
    }

    override suspend fun get(): Result<List<ThreadedCommentData>> {
        return queryComments(query, replace = true)
    }

    override suspend fun queryMoreComments(limit: Int?): Result<List<ThreadedCommentData>> {
        val next = _state.pagination?.next
        if (next == null) {
            // If there is no next cursor, return an empty list.
            return Result.success(emptyList())
        }
        val nextQuery = query.copy(limit = limit, next = next, previous = null)
        return queryComments(nextQuery)
    }

    override fun loadedCount(): Int? = _state.pagination?.let { _state.comments.value.size }

    override fun idOf(model: ThreadedCommentData): Any = model.id

    override suspend fun fetchPage(next: String?): PaginationResult<ThreadedCommentData> {
        val page = if (next == null) query else query.copy(next = next, previous = null)
        return commentsRepository.getComments(page).getOrThrow()
    }

    override fun onRefetched(result: PaginationResult<ThreadedCommentData>) {
        _state.onQueryComments(result, replace = true)
    }

    private suspend fun queryComments(
        query: ActivityCommentsQuery,
        replace: Boolean = false,
    ): Result<List<ThreadedCommentData>> {
        return commentsRepository
            .getComments(query)
            .onSuccess { _state.onQueryComments(it, replace) }
            .map { it.models }
    }
}
