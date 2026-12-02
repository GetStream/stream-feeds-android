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

package io.getstream.feeds.android.client.internal.client

import io.getstream.android.core.api.StreamClient
import io.getstream.android.core.api.log.StreamLogger
import io.getstream.android.core.api.model.connection.StreamConnectedUser
import io.getstream.android.core.api.model.connection.StreamConnectionState
import io.getstream.android.core.api.model.event.StreamClientWsEvent
import io.getstream.android.core.api.model.exceptions.StreamClientException
import io.getstream.android.core.api.model.value.StreamApiKey
import io.getstream.android.core.api.processing.StreamAggregatedEvent
import io.getstream.android.core.api.socket.listeners.StreamClientListener
import io.getstream.android.core.api.subscribe.StreamSubscriptionManager
import io.getstream.feeds.android.client.api.FeedsClient
import io.getstream.feeds.android.client.api.Moderation
import io.getstream.feeds.android.client.api.file.FeedUploader
import io.getstream.feeds.android.client.api.model.ActivityData
import io.getstream.feeds.android.client.api.model.BatchFollowData
import io.getstream.feeds.android.client.api.model.BookmarkFolderData
import io.getstream.feeds.android.client.api.model.CollectionData
import io.getstream.feeds.android.client.api.model.FeedId
import io.getstream.feeds.android.client.api.model.FollowData
import io.getstream.feeds.android.client.api.model.ModelUpdates
import io.getstream.feeds.android.client.api.model.User
import io.getstream.feeds.android.client.api.state.Activity
import io.getstream.feeds.android.client.api.state.ActivityCommentList
import io.getstream.feeds.android.client.api.state.ActivityList
import io.getstream.feeds.android.client.api.state.ActivityReactionList
import io.getstream.feeds.android.client.api.state.BookmarkFolderList
import io.getstream.feeds.android.client.api.state.BookmarkList
import io.getstream.feeds.android.client.api.state.CollectionList
import io.getstream.feeds.android.client.api.state.CommentList
import io.getstream.feeds.android.client.api.state.CommentReactionList
import io.getstream.feeds.android.client.api.state.CommentReplyList
import io.getstream.feeds.android.client.api.state.Feed
import io.getstream.feeds.android.client.api.state.FeedList
import io.getstream.feeds.android.client.api.state.FollowList
import io.getstream.feeds.android.client.api.state.MemberList
import io.getstream.feeds.android.client.api.state.ModerationConfigList
import io.getstream.feeds.android.client.api.state.PollList
import io.getstream.feeds.android.client.api.state.PollVoteList
import io.getstream.feeds.android.client.api.state.UserList
import io.getstream.feeds.android.client.api.state.query.ActivitiesQuery
import io.getstream.feeds.android.client.api.state.query.ActivityCommentsQuery
import io.getstream.feeds.android.client.api.state.query.ActivityReactionsQuery
import io.getstream.feeds.android.client.api.state.query.BookmarkFoldersQuery
import io.getstream.feeds.android.client.api.state.query.BookmarksQuery
import io.getstream.feeds.android.client.api.state.query.CollectionsQuery
import io.getstream.feeds.android.client.api.state.query.CommentReactionsQuery
import io.getstream.feeds.android.client.api.state.query.CommentRepliesQuery
import io.getstream.feeds.android.client.api.state.query.CommentsQuery
import io.getstream.feeds.android.client.api.state.query.FeedQuery
import io.getstream.feeds.android.client.api.state.query.FeedsQuery
import io.getstream.feeds.android.client.api.state.query.FollowsQuery
import io.getstream.feeds.android.client.api.state.query.MembersQuery
import io.getstream.feeds.android.client.api.state.query.ModerationConfigsQuery
import io.getstream.feeds.android.client.api.state.query.PollVotesQuery
import io.getstream.feeds.android.client.api.state.query.PollsQuery
import io.getstream.feeds.android.client.api.state.query.UsersQuery
import io.getstream.feeds.android.client.internal.client.reconnect.FeedWatchHandler
import io.getstream.feeds.android.client.internal.client.reconnect.ReconnectionRefetchHandler
import io.getstream.feeds.android.client.internal.repository.ActivitiesRepository
import io.getstream.feeds.android.client.internal.repository.BookmarksRepository
import io.getstream.feeds.android.client.internal.repository.CollectionsRepository
import io.getstream.feeds.android.client.internal.repository.CommentsRepository
import io.getstream.feeds.android.client.internal.repository.CommonRepository
import io.getstream.feeds.android.client.internal.repository.DevicesRepository
import io.getstream.feeds.android.client.internal.repository.FeedOwnValuesRepository
import io.getstream.feeds.android.client.internal.repository.FeedsRepository
import io.getstream.feeds.android.client.internal.repository.FilesRepository
import io.getstream.feeds.android.client.internal.repository.ModerationRepository
import io.getstream.feeds.android.client.internal.repository.PollsRepository
import io.getstream.feeds.android.client.internal.state.ActivityCommentListImpl
import io.getstream.feeds.android.client.internal.state.ActivityImpl
import io.getstream.feeds.android.client.internal.state.ActivityListImpl
import io.getstream.feeds.android.client.internal.state.ActivityReactionListImpl
import io.getstream.feeds.android.client.internal.state.BookmarkFolderListImpl
import io.getstream.feeds.android.client.internal.state.BookmarkListImpl
import io.getstream.feeds.android.client.internal.state.CollectionListImpl
import io.getstream.feeds.android.client.internal.state.CommentListImpl
import io.getstream.feeds.android.client.internal.state.CommentReactionListImpl
import io.getstream.feeds.android.client.internal.state.CommentReplyListImpl
import io.getstream.feeds.android.client.internal.state.FeedImpl
import io.getstream.feeds.android.client.internal.state.FeedListImpl
import io.getstream.feeds.android.client.internal.state.FollowListImpl
import io.getstream.feeds.android.client.internal.state.MemberListImpl
import io.getstream.feeds.android.client.internal.state.ModerationConfigListImpl
import io.getstream.feeds.android.client.internal.state.PollListImpl
import io.getstream.feeds.android.client.internal.state.PollVoteListImpl
import io.getstream.feeds.android.client.internal.state.UserListImpl
import io.getstream.feeds.android.client.internal.state.event.StateEventEnricher
import io.getstream.feeds.android.client.internal.state.event.StateUpdateEvent
import io.getstream.feeds.android.client.internal.state.event.StateUpdateEvent.FollowBatchUpdate
import io.getstream.feeds.android.client.internal.state.event.handler.OnNewActivity
import io.getstream.feeds.android.client.internal.state.event.toModel
import io.getstream.feeds.android.client.internal.subscribe.FeedsEventListener
import io.getstream.feeds.android.client.internal.subscribe.StateUpdateEventListener
import io.getstream.feeds.android.client.internal.subscribe.onEvent
import io.getstream.feeds.android.network.models.ActivityFeedbackRequest
import io.getstream.feeds.android.network.models.ActivityRequest
import io.getstream.feeds.android.network.models.AddActivityRequest
import io.getstream.feeds.android.network.models.CreateCollectionsRequest
import io.getstream.feeds.android.network.models.DeleteActivitiesRequest
import io.getstream.feeds.android.network.models.DeleteActivitiesResponse
import io.getstream.feeds.android.network.models.FollowBatchRequest
import io.getstream.feeds.android.network.models.UnfollowBatchRequest
import io.getstream.feeds.android.network.models.UpdateBookmarkFolderRequest
import io.getstream.feeds.android.network.models.UpdateCollectionsRequest
import io.getstream.feeds.android.network.models.WSEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

internal class FeedsClientImpl(
    private val coreClient: StreamClient,
    private val feedsEventsSubscriptionManager: StreamSubscriptionManager<FeedsEventListener>,
    private val stateEventsSubscriptionManager: StreamSubscriptionManager<StateUpdateEventListener>,
    private val stateEventEnricher: StateEventEnricher,
    override val apiKey: StreamApiKey,
    override val user: User,
    private val activitiesRepository: ActivitiesRepository,
    private val commonRepository: CommonRepository,
    private val bookmarksRepository: BookmarksRepository,
    private val commentsRepository: CommentsRepository,
    private val devicesRepository: DevicesRepository,
    private val feedsRepository: FeedsRepository,
    private val filesRepository: FilesRepository,
    private val moderationRepository: ModerationRepository,
    private val pollsRepository: PollsRepository,
    private val feedOwnValuesRepository: FeedOwnValuesRepository,
    private val collectionsRepository: CollectionsRepository,
    override val uploader: FeedUploader,
    override val moderation: Moderation,
    private val feedWatchHandler: FeedWatchHandler,
    private val reconnectionRefetchHandler: ReconnectionRefetchHandler,
    private val logger: StreamLogger,
    scope: CoroutineScope,
    errorBus: Flow<StreamClientException>,
) :
    FeedsClient,
    CommonRepository by commonRepository,
    CollectionsRepository by collectionsRepository,
    DevicesRepository by devicesRepository,
    FilesRepository by filesRepository {

    override val state: StateFlow<StreamConnectionState>
        get() = coreClient.connectionState

    private val _events =
        MutableSharedFlow<WSEvent>(
            1,
            extraBufferCapacity = 100,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val events: Flow<WSEvent>
        get() = _events.asSharedFlow()

    private val clientSubscription =
        object : StreamClientListener {

            override fun onEvent(event: Any) {
                when (event) {
                    // Core aggregates events into one dispatch when the socket spikes. Arrival
                    // order is preserved, so replaying them one by one matches normal traffic.
                    is StreamAggregatedEvent<*> -> {
                        logger.v { "[onEvent] Received ${event.events.size} aggregated events" }
                        event.events.forEach(::handleEvent)
                    }
                    else -> handleEvent(event)
                }
            }

            private fun handleEvent(event: Any?) {
                if (event is WSEvent) {
                    logger.v { "[onEvent] Received event from core: $event" }
                    _events.tryEmit(event)
                    feedsEventsSubscriptionManager.forEach { it.onEvent(event) }
                    event.toModel()?.let(stateEventEnricher::enrich)?.let { stateEvent ->
                        stateEventsSubscriptionManager.forEach { listener ->
                            listener.onEvent(stateEvent)
                        }
                    }
                } else if (event is StreamClientWsEvent) {
                    // Core forwards its own lifecycle events (e.g. connection.ok) to listeners.
                    // Connection state is exposed separately, so there is nothing to do here.
                    logger.v { "[onEvent] Ignoring core event: $event" }
                } else {
                    logger.e { "[onEvent] Received non-WSEvent: $event" }
                }
            }
        }

    init {
        scope.launch {
            errorBus.collect { logger.e(it) { "[FeedsClient] Received error from bus" } }
        }
    }

    override suspend fun connect(): Result<StreamConnectedUser> {
        coreClient.subscribe(clientSubscription)
        return coreClient.connect()
    }

    override suspend fun disconnect(): Result<Unit> {
        return coreClient.disconnect()
    }

    override fun feed(group: String, id: String, onNewActivity: OnNewActivity): Feed =
        feed(FeedId(group, id), onNewActivity)

    override fun feed(fid: FeedId, onNewActivity: OnNewActivity): Feed =
        feed(FeedQuery(fid), onNewActivity)

    override fun feed(query: FeedQuery, onNewActivity: OnNewActivity): Feed =
        FeedImpl(
            query = query,
            currentUserId = user.id,
            onNewActivity = onNewActivity,
            activitiesRepository = activitiesRepository,
            bookmarksRepository = bookmarksRepository,
            commentsRepository = commentsRepository,
            feedsRepository = feedsRepository,
            pollsRepository = pollsRepository,
            feedOwnValuesRepository = feedOwnValuesRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            feedWatchHandler = feedWatchHandler,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override fun feedList(query: FeedsQuery): FeedList =
        FeedListImpl(
            query = query,
            feedsRepository = feedsRepository,
            feedOwnValuesRepository = feedOwnValuesRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override fun followList(query: FollowsQuery): FollowList =
        FollowListImpl(
            query = query,
            feedsRepository = feedsRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override fun activity(activityId: String, fid: FeedId, language: String?): Activity =
        ActivityImpl(
            activityId = activityId,
            fid = fid,
            language = language,
            currentUserId = user.id,
            activitiesRepository = activitiesRepository,
            commentsRepository = commentsRepository,
            pollsRepository = pollsRepository,
            feedOwnValuesRepository = feedOwnValuesRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
            commentList =
                ActivityCommentListImpl(
                    query =
                        ActivityCommentsQuery(
                            objectId = activityId,
                            objectType = "activity",
                            depth = 3,
                            language = language,
                        ),
                    currentUserId = user.id,
                    commentsRepository = commentsRepository,
                    subscriptionManager = stateEventsSubscriptionManager,
                    reconnectionRefetchHandler = reconnectionRefetchHandler,
                ),
        )

    override fun activityList(query: ActivitiesQuery): ActivityList =
        ActivityListImpl(
            query = query,
            currentUserId = user.id,
            activitiesRepository = activitiesRepository,
            feedOwnValuesRepository = feedOwnValuesRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override fun activityReactionList(query: ActivityReactionsQuery): ActivityReactionList =
        ActivityReactionListImpl(
            query = query,
            activitiesRepository = activitiesRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override suspend fun addActivity(request: AddActivityRequest): Result<ActivityData> {
        return activitiesRepository.addActivity(request)
    }

    override suspend fun upsertActivities(
        activities: List<ActivityRequest>
    ): Result<List<ActivityData>> {
        return activitiesRepository.upsertActivities(activities)
    }

    override suspend fun deleteActivities(
        request: DeleteActivitiesRequest
    ): Result<DeleteActivitiesResponse> {
        return activitiesRepository.deleteActivities(request)
    }

    override suspend fun activityFeedback(
        activityId: String,
        request: ActivityFeedbackRequest,
    ): Result<Unit> {
        return activitiesRepository.activityFeedback(activityId, request)
    }

    override fun bookmarkList(query: BookmarksQuery): BookmarkList =
        BookmarkListImpl(
            query = query,
            bookmarksRepository = bookmarksRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override fun bookmarkFolderList(query: BookmarkFoldersQuery): BookmarkFolderList =
        BookmarkFolderListImpl(
            query = query,
            bookmarksRepository = bookmarksRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override suspend fun updateBookmarkFolder(
        folderId: String,
        request: UpdateBookmarkFolderRequest,
    ): Result<BookmarkFolderData> {
        return bookmarksRepository.updateBookmarkFolder(folderId, request).onSuccess {
            stateEventsSubscriptionManager.onEvent(StateUpdateEvent.BookmarkFolderUpdated(it))
        }
    }

    override suspend fun deleteBookmarkFolder(folderId: String): Result<Unit> {
        return bookmarksRepository.deleteBookmarkFolder(folderId).onSuccess {
            stateEventsSubscriptionManager.onEvent(StateUpdateEvent.BookmarkFolderDeleted(folderId))
        }
    }

    override fun collectionList(query: CollectionsQuery): CollectionList =
        CollectionListImpl(
            query = query,
            collectionsRepository = collectionsRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override suspend fun createCollections(
        request: CreateCollectionsRequest
    ): Result<List<CollectionData>> {
        return collectionsRepository.createCollections(request).onSuccess {
            stateEventsSubscriptionManager.onEvent(StateUpdateEvent.CollectionsAdded(it))
        }
    }

    override suspend fun updateCollections(
        request: UpdateCollectionsRequest
    ): Result<List<CollectionData>> {
        return collectionsRepository.updateCollections(request).onSuccess {
            stateEventsSubscriptionManager.onEvent(StateUpdateEvent.CollectionsUpdated(it))
        }
    }

    override suspend fun deleteCollections(refs: List<String>): Result<Unit> {
        return collectionsRepository.deleteCollections(refs).onSuccess {
            stateEventsSubscriptionManager.onEvent(StateUpdateEvent.CollectionsDeleted(refs))
        }
    }

    override fun commentList(query: CommentsQuery): CommentList =
        CommentListImpl(
            query = query,
            commentsRepository = commentsRepository,
            currentUserId = user.id,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override fun activityCommentList(query: ActivityCommentsQuery): ActivityCommentList =
        ActivityCommentListImpl(
            query = query,
            currentUserId = user.id,
            commentsRepository = commentsRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override fun commentReplyList(query: CommentRepliesQuery): CommentReplyList =
        CommentReplyListImpl(
            query = query,
            currentUserId = user.id,
            commentsRepository = commentsRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override fun commentReactionList(query: CommentReactionsQuery): CommentReactionList =
        CommentReactionListImpl(
            query = query,
            commentsRepository = commentsRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override fun memberList(query: MembersQuery): MemberList =
        MemberListImpl(
            query = query,
            feedsRepository = feedsRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override fun pollVoteList(query: PollVotesQuery): PollVoteList =
        PollVoteListImpl(
            query = query,
            repository = pollsRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override fun pollList(query: PollsQuery): PollList =
        PollListImpl(
            query = query,
            currentUserId = user.id,
            pollsRepository = pollsRepository,
            subscriptionManager = stateEventsSubscriptionManager,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override fun moderationConfigList(query: ModerationConfigsQuery): ModerationConfigList =
        ModerationConfigListImpl(
            query = query,
            moderationRepository = moderationRepository,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    override fun userList(query: UsersQuery): UserList =
        UserListImpl(query = query, commonRepository = commonRepository)

    override suspend fun getOrCreateFollows(request: FollowBatchRequest): Result<BatchFollowData> {
        return feedsRepository.getOrCreateFollows(request).onSuccess {
            val createdIds = it.created.mapTo(mutableSetOf(), FollowData::id)
            val updates =
                ModelUpdates(
                    added = it.created,
                    removedIds = emptySet(),
                    updated = it.follows.filterNot { it.id in createdIds },
                )
            stateEventsSubscriptionManager.onEvent(FollowBatchUpdate(updates))
        }
    }

    override suspend fun getOrCreateUnfollows(
        request: UnfollowBatchRequest
    ): Result<List<FollowData>> {
        return feedsRepository.getOrCreateUnfollows(request).onSuccess {
            val updates =
                ModelUpdates<FollowData>(
                    added = emptyList(),
                    removedIds = it.mapTo(mutableSetOf(), FollowData::id),
                    updated = emptyList(),
                )
            stateEventsSubscriptionManager.onEvent(FollowBatchUpdate(updates))
        }
    }
}
