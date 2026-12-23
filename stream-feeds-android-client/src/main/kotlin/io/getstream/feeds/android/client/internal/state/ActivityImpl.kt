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
import io.getstream.feeds.android.client.api.file.FeedUploadPayload
import io.getstream.feeds.android.client.api.model.ActivityData
import io.getstream.feeds.android.client.api.model.CommentData
import io.getstream.feeds.android.client.api.model.FeedId
import io.getstream.feeds.android.client.api.model.FeedsReactionData
import io.getstream.feeds.android.client.api.model.PollData
import io.getstream.feeds.android.client.api.model.PollOptionData
import io.getstream.feeds.android.client.api.model.PollVoteData
import io.getstream.feeds.android.client.api.model.ThreadedCommentData
import io.getstream.feeds.android.client.api.model.request.ActivityAddCommentRequest
import io.getstream.feeds.android.client.api.state.Activity
import io.getstream.feeds.android.client.api.state.ActivityState
import io.getstream.feeds.android.client.internal.client.reconnect.ReconnectionRefetchHandler
import io.getstream.feeds.android.client.internal.client.reconnect.Refetchable
import io.getstream.feeds.android.client.internal.model.addOption
import io.getstream.feeds.android.client.internal.model.removeOption
import io.getstream.feeds.android.client.internal.model.updateOption
import io.getstream.feeds.android.client.internal.repository.ActivitiesRepository
import io.getstream.feeds.android.client.internal.repository.CommentsRepository
import io.getstream.feeds.android.client.internal.repository.FeedOwnValuesRepository
import io.getstream.feeds.android.client.internal.repository.PollsRepository
import io.getstream.feeds.android.client.internal.repository.cache
import io.getstream.feeds.android.client.internal.state.event.FidScope
import io.getstream.feeds.android.client.internal.state.event.StateUpdateEvent
import io.getstream.feeds.android.client.internal.state.event.handler.ActivityEventHandler
import io.getstream.feeds.android.client.internal.subscribe.StateUpdateEventListener
import io.getstream.feeds.android.client.internal.subscribe.onEvent
import io.getstream.feeds.android.client.internal.utils.flatMap
import io.getstream.feeds.android.network.models.ActivityFeedbackRequest
import io.getstream.feeds.android.network.models.AddCommentReactionRequest
import io.getstream.feeds.android.network.models.CastPollVoteRequest
import io.getstream.feeds.android.network.models.CreatePollOptionRequest
import io.getstream.feeds.android.network.models.UpdateCommentRequest
import io.getstream.feeds.android.network.models.UpdatePollOptionRequest
import io.getstream.feeds.android.network.models.UpdatePollPartialRequest
import io.getstream.feeds.android.network.models.UpdatePollRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * A class representing a single activity in a feed.
 *
 * This class provides methods to interact with an activity including fetching its data, managing
 * comments, handling reactions, and working with polls. It maintains an observable state that
 * automatically updates when WebSocket events are received.
 *
 * Internal implementation of the [Activity] interface.
 *
 * @property activityId The unique identifier of the activity.
 * @property fid The feed ID to which this activity belongs.
 * @property language The language code of the translations to load, if any.
 * @property currentUserId The ID of the current user.
 * @property activitiesRepository The repository used to fetch and manage activities.
 * @property commentsRepository The repository used to fetch and manage comments.
 * @property pollsRepository The repository used to fetch and manage polls.
 * @property commentList The list of comments associated with this activity.
 * @property subscriptionManager The manager for state update subscriptions.
 * @property reconnectionRefetchHandler The handler that refetches the activity after a
 *   reconnection.
 */
internal class ActivityImpl(
    override val activityId: String,
    override val fid: FeedId,
    private val language: String?,
    private val currentUserId: String,
    private val activitiesRepository: ActivitiesRepository,
    private val commentsRepository: CommentsRepository,
    private val pollsRepository: PollsRepository,
    private val feedOwnValuesRepository: FeedOwnValuesRepository,
    private val commentList: ActivityCommentListImpl,
    private val subscriptionManager: StreamSubscriptionManager<StateUpdateEventListener>,
    private val reconnectionRefetchHandler: ReconnectionRefetchHandler,
) : Activity, Refetchable {

    private val _state: ActivityStateImpl = ActivityStateImpl(currentUserId, commentList.state)

    private val eventHandler =
        ActivityEventHandler(activityId = activityId, currentUserId = currentUserId, state = _state)

    init {
        subscriptionManager.subscribe(eventHandler)
        reconnectionRefetchHandler.register(this)
    }

    override val state: ActivityState
        get() = _state

    override suspend fun get(includeComments: Boolean): Result<ActivityData> = coroutineScope {
        // The comment list updates the state itself; only the activity result is returned.
        val comments = if (includeComments) async { queryComments() } else null
        val activity =
            activitiesRepository.getActivity(activityId, language).onSuccess {
                // The event keeps the current user's data of a loaded activity, as it is meant
                // for WebSocket updates, so the complete response is set here first
                _state.setActivity(it)
                subscriptionManager.onEvent(StateUpdateEvent.ActivityUpdated(FidScope.unknown, it))
                it.currentFeed?.let(feedOwnValuesRepository::cache)
            }
        comments?.await()
        activity
    }

    /**
     * Loads the activity again if it is loaded, and replaces the loaded one with it. The comments
     * are refetched by [commentList], which is registered for a refetch on its own.
     */
    override suspend fun refetch() {
        if (_state.activity.value == null) return
        val activity = activitiesRepository.getActivity(activityId, language).getOrThrow()
        _state.setActivity(activity)
        activity.currentFeed?.let(feedOwnValuesRepository::cache)
    }

    override suspend fun queryComments(): Result<List<ThreadedCommentData>> {
        return commentList.get()
    }

    override suspend fun queryMoreComments(limit: Int?): Result<List<ThreadedCommentData>> {
        return commentList.queryMoreComments(limit)
    }

    override suspend fun getComment(commentId: String): Result<CommentData> {
        return commentsRepository.getComment(commentId, language).onSuccess { comment ->
            // As in [get], the complete response is set before the event that keeps own data
            commentList.setComment(comment)
            _state.setComment(comment)
            subscriptionManager.onEvent(StateUpdateEvent.CommentUpdated(FidScope.unknown, comment))
        }
    }

    override suspend fun addComment(
        request: ActivityAddCommentRequest,
        attachmentUploadProgress: ((FeedUploadPayload, Double) -> Unit)?,
    ): Result<CommentData> {
        return commentsRepository
            .addComment(request = request, attachmentUploadProgress = attachmentUploadProgress)
            .onSuccess {
                subscriptionManager.onEvent(StateUpdateEvent.CommentAdded(FidScope.unknown, it))
            }
    }

    override suspend fun addCommentsBatch(
        requests: List<ActivityAddCommentRequest>,
        attachmentUploadProgress: ((FeedUploadPayload, Double) -> Unit)?,
    ): Result<List<CommentData>> {
        return commentsRepository.addCommentsBatch(requests, attachmentUploadProgress).onSuccess {
            comments ->
            comments.forEach {
                subscriptionManager.onEvent(StateUpdateEvent.CommentAdded(FidScope.unknown, it))
            }
        }
    }

    override suspend fun deleteComment(
        commentId: String,
        hardDelete: Boolean?,
        deleteNotificationActivity: Boolean?,
    ): Result<Unit> {
        return commentsRepository
            .deleteComment(
                commentId = commentId,
                hardDelete = hardDelete,
                deleteNotificationActivity = deleteNotificationActivity,
            )
            .onSuccess { (comment, activity) ->
                subscriptionManager.onEvent(
                    StateUpdateEvent.CommentDeleted(FidScope.unknown, comment)
                )
                subscriptionManager.onEvent(
                    StateUpdateEvent.ActivityUpdated(FidScope.unknown, activity)
                )
            }
            .map {}
    }

    override suspend fun updateComment(
        commentId: String,
        request: UpdateCommentRequest,
    ): Result<CommentData> {
        return commentsRepository.updateComment(commentId, request).onSuccess {
            subscriptionManager.onEvent(StateUpdateEvent.CommentUpdated(FidScope.unknown, it))
        }
    }

    override suspend fun addCommentReaction(
        commentId: String,
        request: AddCommentReactionRequest,
    ): Result<FeedsReactionData> {
        return commentsRepository
            .addCommentReaction(commentId, request)
            .onSuccess { (reaction, comment) ->
                subscriptionManager.onEvent(
                    StateUpdateEvent.CommentReactionUpserted(
                        scope = FidScope.unknown,
                        comment = comment,
                        reaction = reaction,
                        enforceUnique = request.enforceUnique == true,
                    )
                )
            }
            .map { it.first }
    }

    override suspend fun deleteCommentReaction(
        commentId: String,
        type: String,
        deleteNotificationActivity: Boolean?,
    ): Result<FeedsReactionData> {
        return commentsRepository
            .deleteCommentReaction(commentId, type, deleteNotificationActivity)
            .onSuccess { (reaction, comment) ->
                subscriptionManager.onEvent(
                    StateUpdateEvent.CommentReactionDeleted(FidScope.unknown, comment, reaction)
                )
            }
            .map { it.first }
    }

    override suspend fun activityFeedback(request: ActivityFeedbackRequest): Result<Unit> {
        return activitiesRepository.activityFeedback(activityId, request).onSuccess {
            request.hide?.let { hidden ->
                subscriptionManager.onEvent(
                    StateUpdateEvent.ActivityHidden(activityId, currentUserId, hidden)
                )
            }
        }
    }

    override suspend fun translate(language: String): Result<ActivityData> {
        return activitiesRepository.translateActivity(activityId, language).onSuccess {
            subscriptionManager.onEvent(StateUpdateEvent.ActivityUpdated(FidScope.unknown, it))
        }
    }

    override suspend fun translateComment(
        commentId: String,
        language: String,
    ): Result<CommentData> {
        return commentsRepository.translateComment(commentId, language).onSuccess {
            subscriptionManager.onEvent(StateUpdateEvent.CommentUpdated(FidScope.unknown, it))
        }
    }

    override suspend fun pin(): Result<Unit> {
        return activitiesRepository
            .pin(activityId, fid)
            .onSuccess {
                subscriptionManager.onEvent(StateUpdateEvent.ActivityUpdated(FidScope.unknown, it))
            }
            .map { Unit }
    }

    override suspend fun unpin(): Result<Unit> {
        return activitiesRepository
            .unpin(activityId, fid)
            .onSuccess {
                subscriptionManager.onEvent(StateUpdateEvent.ActivityUpdated(FidScope.unknown, it))
            }
            .map { Unit }
    }

    override suspend fun closePoll(): Result<PollData> {
        return poll().flatMap { poll ->
            pollsRepository.closePoll(pollId = poll.id).onSuccess {
                subscriptionManager.onEvent(StateUpdateEvent.PollUpdated(it))
            }
        }
    }

    override suspend fun deletePoll(): Result<Unit> {
        return poll().flatMap { poll ->
            pollsRepository.deletePoll(pollId = poll.id).onSuccess {
                subscriptionManager.onEvent(StateUpdateEvent.PollDeleted(poll.id))
            }
        }
    }

    override suspend fun getPoll(): Result<PollData> {
        return poll().flatMap { poll ->
            pollsRepository.getPoll(pollId = poll.id).onSuccess {
                // As in [get], the complete response is set before the event that keeps own data
                _state.setPoll(it)
                subscriptionManager.onEvent(StateUpdateEvent.PollUpdated(it))
            }
        }
    }

    override suspend fun updatePollPartial(request: UpdatePollPartialRequest): Result<PollData> {
        return poll().flatMap { poll ->
            pollsRepository.updatePollPartial(poll.id, request).onSuccess {
                subscriptionManager.onEvent(StateUpdateEvent.PollUpdated(it))
            }
        }
    }

    override suspend fun updatePoll(request: UpdatePollRequest): Result<PollData> {
        return pollsRepository.updatePoll(request).onSuccess {
            subscriptionManager.onEvent(StateUpdateEvent.PollUpdated(it))
        }
    }

    override suspend fun createPollOption(
        request: CreatePollOptionRequest
    ): Result<PollOptionData> {
        return poll().flatMap { poll ->
            pollsRepository.createPollOption(poll.id, request).onSuccess {
                val newPoll = poll.addOption(it)
                subscriptionManager.onEvent(StateUpdateEvent.PollUpdated(newPoll))
            }
        }
    }

    override suspend fun deletePollOption(optionId: String): Result<Unit> {
        return poll().flatMap { poll ->
            pollsRepository.deletePollOption(pollId = poll.id, optionId = optionId).onSuccess {
                val newPoll = poll.removeOption(optionId)
                subscriptionManager.onEvent(StateUpdateEvent.PollUpdated(newPoll))
            }
        }
    }

    override suspend fun getPollOption(optionId: String): Result<PollOptionData> {
        return poll().flatMap { poll ->
            pollsRepository.getPollOption(pollId = poll.id, optionId = optionId).onSuccess {
                val newPoll = poll.updateOption(it)
                subscriptionManager.onEvent(StateUpdateEvent.PollUpdated(newPoll))
            }
        }
    }

    override suspend fun updatePollOption(
        request: UpdatePollOptionRequest
    ): Result<PollOptionData> {
        return poll().flatMap { poll ->
            pollsRepository.updatePollOption(poll.id, request).onSuccess {
                val newPoll = poll.updateOption(it)
                subscriptionManager.onEvent(StateUpdateEvent.PollUpdated(newPoll))
            }
        }
    }

    override suspend fun castPollVote(request: CastPollVoteRequest): Result<PollVoteData?> {
        return poll().flatMap { currentPoll ->
            pollsRepository
                .castPollVote(activityId = activityId, pollId = currentPoll.id, request = request)
                .onSuccess { (vote, updatedPoll) ->
                    if (vote != null && updatedPoll != null) {
                        subscriptionManager.onEvent(
                            StateUpdateEvent.PollVoteCasted(updatedPoll, vote)
                        )
                    }
                }
                .map { it.first }
        }
    }

    override suspend fun deletePollVote(voteId: String): Result<PollVoteData?> {
        return poll().flatMap { currentPoll ->
            pollsRepository
                .deletePollVote(activityId = activityId, pollId = currentPoll.id, voteId = voteId)
                .onSuccess { (vote, updatedPoll) ->
                    if (vote != null && updatedPoll != null) {
                        subscriptionManager.onEvent(
                            StateUpdateEvent.PollVoteRemoved(updatedPoll, vote)
                        )
                    }
                }
                .map { it.first }
        }
    }

    private suspend fun ensureActivityLoaded(): Result<ActivityData> {
        val activity = _state.activity.value
        return if (activity != null) {
            Result.success(activity)
        } else {
            get()
        }
    }

    private suspend fun poll(): Result<PollData> {
        return ensureActivityLoaded().flatMap {
            val poll = it.poll
            if (poll != null) {
                Result.success(poll)
            } else {
                Result.failure(IllegalStateException("Activity does not have a poll"))
            }
        }
    }
}
