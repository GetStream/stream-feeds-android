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

import io.getstream.android.core.api.sort.CompositeComparator
import io.getstream.feeds.android.client.api.model.ActivityData
import io.getstream.feeds.android.client.api.model.ActivityPinData
import io.getstream.feeds.android.client.api.model.AggregatedActivityData
import io.getstream.feeds.android.client.api.model.BookmarkData
import io.getstream.feeds.android.client.api.model.CommentData
import io.getstream.feeds.android.client.api.model.FeedData
import io.getstream.feeds.android.client.api.model.FeedId
import io.getstream.feeds.android.client.api.model.FeedMemberData
import io.getstream.feeds.android.client.api.model.FeedsReactionData
import io.getstream.feeds.android.client.api.model.FollowData
import io.getstream.feeds.android.client.api.model.ModelUpdates
import io.getstream.feeds.android.client.api.model.PaginationData
import io.getstream.feeds.android.client.api.model.PollData
import io.getstream.feeds.android.client.api.model.PollVoteData
import io.getstream.feeds.android.client.api.state.FeedState
import io.getstream.feeds.android.client.api.state.InsertionAction
import io.getstream.feeds.android.client.api.state.query.FeedQuery
import io.getstream.feeds.android.client.api.state.query.FollowsSort
import io.getstream.feeds.android.client.internal.model.FeedOwnValues
import io.getstream.feeds.android.client.internal.model.PaginationResult
import io.getstream.feeds.android.client.internal.model.QueryConfiguration
import io.getstream.feeds.android.client.internal.model.deleteBookmark
import io.getstream.feeds.android.client.internal.model.hasOwnBookmarkInFolder
import io.getstream.feeds.android.client.internal.model.isFollowRequest
import io.getstream.feeds.android.client.internal.model.isFollowerOf
import io.getstream.feeds.android.client.internal.model.isFollowing
import io.getstream.feeds.android.client.internal.model.refreshComment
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
import io.getstream.feeds.android.client.internal.repository.GetOrCreateInfo
import io.getstream.feeds.android.client.internal.utils.applyUpdates
import io.getstream.feeds.android.client.internal.utils.mergeSorted
import io.getstream.feeds.android.client.internal.utils.prependAll
import io.getstream.feeds.android.client.internal.utils.updateIf
import io.getstream.feeds.android.client.internal.utils.upsert
import io.getstream.feeds.android.client.internal.utils.upsertAll
import io.getstream.feeds.android.client.internal.utils.upsertSorted
import io.getstream.feeds.android.network.models.NotificationStatusResponse
import java.util.Date
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Default implementation of [FeedState].
 *
 * This class manages the state of a feed including activities, followers, members, and pagination
 * information. It automatically updates when WebSocket events are received and provides change
 * handlers for state modifications.
 *
 * @property feedQuery The query used to fetch the feed.
 * @property currentUserId The ID of the current user.
 */
internal class FeedStateImpl(
    override val feedQuery: FeedQuery,
    private val currentUserId: String,
    private val memberListState: MemberListMutableState,
) : FeedMutableState {

    private val _activities: MutableStateFlow<List<ActivityData>> = MutableStateFlow(emptyList())
    private val _aggregatedActivities: MutableStateFlow<List<AggregatedActivityData>> =
        MutableStateFlow(emptyList())
    private val _feed: MutableStateFlow<FeedData?> = MutableStateFlow(null)
    private val _followers: MutableStateFlow<List<FollowData>> = MutableStateFlow(emptyList())
    private val _following: MutableStateFlow<List<FollowData>> = MutableStateFlow(emptyList())
    private val _followRequests: MutableStateFlow<List<FollowData>> = MutableStateFlow(emptyList())

    internal var followRequestsPagination: PaginationData? = null
        private set

    // Follow requests are paginated newest first
    private val followRequestsComparator = CompositeComparator(FollowsSort.Default)

    private val _pinnedActivities: MutableStateFlow<List<ActivityPinData>> =
        MutableStateFlow(emptyList())
    private val _notificationStatus: MutableStateFlow<NotificationStatusResponse?> =
        MutableStateFlow(null)

    private var _activitiesPagination: PaginationData? = null

    override val fid: FeedId
        get() = feedQuery.fid

    override val activities: StateFlow<List<ActivityData>>
        get() = _activities.asStateFlow()

    override val aggregatedActivities: StateFlow<List<AggregatedActivityData>>
        get() = _aggregatedActivities.asStateFlow()

    override val feed: StateFlow<FeedData?>
        get() = _feed.asStateFlow()

    override val followers: StateFlow<List<FollowData>>
        get() = _followers.asStateFlow()

    override val following: StateFlow<List<FollowData>>
        get() = _following.asStateFlow()

    override val followRequests: StateFlow<List<FollowData>>
        get() = _followRequests.asStateFlow()

    override val members: StateFlow<List<FeedMemberData>>
        get() = memberListState.members

    override val pinnedActivities: StateFlow<List<ActivityPinData>>
        get() = _pinnedActivities.asStateFlow()

    override val notificationStatus: StateFlow<NotificationStatusResponse?>
        get() = _notificationStatus.asStateFlow()

    override val activitiesPagination: PaginationData?
        get() = _activitiesPagination

    override fun onQueryFeed(result: GetOrCreateInfo) {
        _activities.update { result.activities }
        _aggregatedActivities.update { result.aggregatedActivities }
        _activitiesPagination = result.pagination
        _feed.update { result.feed }
        _followers.update { result.followers }
        _following.update { result.following }
        // Follow requests are not part of the result: they are loaded with their own query
        _pinnedActivities.update { result.pinnedActivities }
        _notificationStatus.update { result.notificationStatus }

        // Members are managed by the paginated list
        memberListState.onQueryMembers(result.members, QueryConfiguration(null, null))
    }

    override fun onQueryMoreActivities(
        activities: List<ActivityData>,
        aggregatedActivities: List<AggregatedActivityData>,
        pagination: PaginationData,
    ) {
        // A next page can't change where the loaded activities start
        _activitiesPagination =
            PaginationData(next = pagination.next, previous = _activitiesPagination?.previous)
        _activities.update { current -> current.upsertAll(activities, ActivityData::id) }
        _aggregatedActivities.update { current ->
            current.upsertAll(aggregatedActivities, AggregatedActivityData::group)
        }
    }

    override fun onQueryPreviousActivities(
        activities: List<ActivityData>,
        aggregatedActivities: List<AggregatedActivityData>,
        pagination: PaginationData,
    ) {
        // A previous page can't change where the loaded activities end
        _activitiesPagination =
            PaginationData(next = _activitiesPagination?.next, previous = pagination.previous)
        _activities.update { current -> current.prependAll(activities, ActivityData::id) }
        _aggregatedActivities.update { current ->
            current.prependAll(aggregatedActivities, AggregatedActivityData::group)
        }
    }

    override fun onQueryActivitiesAround(
        activities: List<ActivityData>,
        aggregatedActivities: List<AggregatedActivityData>,
        pagination: PaginationData,
    ) {
        _activitiesPagination = pagination
        _activities.update { activities }
        _aggregatedActivities.update { aggregatedActivities }
    }

    override fun onRefetchFeed(result: GetOrCreateInfo) {
        _feed.update { result.feed }
        _followers.update { result.followers }
        _following.update { result.following }
        _pinnedActivities.update { result.pinnedActivities }
        _notificationStatus.update { result.notificationStatus }
    }

    override fun onRefetchActivities(
        activities: List<ActivityData>,
        aggregatedActivities: List<AggregatedActivityData>,
        pagination: PaginationData,
    ) {
        onQueryActivitiesAround(activities, aggregatedActivities, pagination)
    }

    override fun onActivityAdded(activity: ActivityData, action: InsertionAction) {
        when (action) {
            InsertionAction.AddToStart -> {
                if (canLoadPreviousActivities) {
                    // The loaded activities don't start at the top of the feed: the new activity
                    // comes with a previous page
                    onActivityUpdated(activity)
                } else {
                    _activities.update { current ->
                        current.upsert(
                            element = activity,
                            idSelector = ActivityData::id,
                            update = { old -> old.update(activity) },
                            prepend = true,
                        )
                    }
                }
            }

            InsertionAction.AddToEnd -> {
                _activities.update { current ->
                    current.upsert(
                        element = activity,
                        idSelector = ActivityData::id,
                        update = { old -> old.update(activity) },
                        prepend = false,
                    )
                }
            }

            InsertionAction.Ignore -> Unit // Nothing to execute
        }
    }

    override fun onActivityRestored(activity: ActivityData) {
        _activities.update { current ->
            val existing = current.indexOfFirst { it.id == activity.id }
            // A tie with a loaded activity counts as loaded: a later page can't be relied on for it
            val firstNotNewer = current.indexOfFirst { it.createdAt <= activity.createdAt }
            val newerThanAllLoaded =
                current.firstOrNull()?.let { it.createdAt < activity.createdAt } == true
            when {
                existing >= 0 -> current.updateIf({ it.id == activity.id }) { it.update(activity) }
                // Newer than everything loaded: it comes with a previous page
                newerThanAllLoaded && canLoadPreviousActivities -> current
                firstNotNewer >= 0 -> current.toMutableList().apply { add(firstNotNewer, activity) }
                // Older than everything loaded: it comes with a later page
                canLoadMoreActivities -> current
                else -> current + activity
            }
        }
    }

    override fun onActivityUpdated(activity: ActivityData) {
        updateActivitiesWhere({ it.id == activity.id }) { existingActivity ->
            existingActivity.update(activity)
        }
    }

    override fun onParentUpdated(activity: ActivityData) {
        val update = { loaded: ActivityData ->
            loaded.updateParentIf({ it.id == activity.id }) { it.update(activity) }
        }
        _activities.update { current -> current.map(update) }
        _pinnedActivities.update { current ->
            current.map { pin -> pin.copy(activity = update(pin.activity)) }
        }
    }

    override fun onActivityRemoved(activityId: String) {
        _activities.update { current -> current.filter { it.id != activityId } }
        // Also remove the activity from pinned activities if it exists
        _pinnedActivities.update { current -> current.filter { it.activity.id != activityId } }
    }

    override fun onActivityPinned(activityPin: ActivityPinData) {
        _pinnedActivities.update { current -> current.upsert(activityPin, ActivityPinData::id) }
    }

    override fun onActivityUnpinned(activityId: String) {
        _pinnedActivities.update { current -> current.filter { it.activity.id != activityId } }
    }

    override fun onActivityHidden(activityId: String, hidden: Boolean) {
        // Not applied to a parent that a repost embeds: the backend never marks one as hidden
        updateLoadedActivitiesWhere({ it.id == activityId }) { it.copy(hidden = hidden) }
    }

    override fun onBookmarkRemoved(bookmark: BookmarkData) {
        updateActivitiesWhere({ it.id == bookmark.activity.id }) { activity ->
            activity.deleteBookmark(bookmark, currentUserId)
        }
    }

    override fun onBookmarkFolderRemoved(folderId: String) {
        updateActivitiesWhere({ it.hasOwnBookmarkInFolder(folderId) }) { activity ->
            activity.removeOwnBookmarksInFolder(folderId)
        }
    }

    override fun onBookmarkUpserted(bookmark: BookmarkData) {
        updateActivitiesWhere({ it.id == bookmark.activity.id }) { activity ->
            activity.upsertBookmark(bookmark, currentUserId)
        }
    }

    /**
     * Refreshes a comment of a loaded activity with [comment], a complete response from the API.
     * Unlike [onCommentUpserted], it takes the current user's reactions from [comment].
     */
    fun setComment(comment: CommentData) {
        updateActivitiesWhere({ it.id == comment.objectId }) { activity ->
            activity.refreshComment(comment)
        }
    }

    override fun onCommentUpserted(comment: CommentData) {
        updateActivitiesWhere({ it.id == comment.objectId }) { activity ->
            activity.upsertComment(comment)
        }
    }

    override fun onCommentUpdated(comment: CommentData) {
        updateActivitiesWhere({ it.id == comment.objectId }) { activity ->
            activity.updateComment(comment)
        }
    }

    override fun onCommentRemoved(comment: CommentData) {
        updateActivitiesWhere({ it.id == comment.objectId }) { activity ->
            activity.removeComment(comment.id)
        }
    }

    override fun onCommentReactionRemoved(comment: CommentData, reaction: FeedsReactionData) {
        updateActivitiesWhere({ it.id == comment.objectId }) { activity ->
            activity.removeCommentReaction(comment, reaction, currentUserId)
        }
    }

    override fun onCommentReactionUpserted(
        comment: CommentData,
        reaction: FeedsReactionData,
        enforceUnique: Boolean,
    ) {
        updateActivitiesWhere({ it.id == comment.objectId }) { activity ->
            activity.upsertCommentReaction(comment, reaction, currentUserId, enforceUnique)
        }
    }

    override fun onFeedDeleted() {
        _activities.update { emptyList() }
        _aggregatedActivities.update { emptyList() }
        _feed.update { null }
        _followers.update { emptyList() }
        _following.update { emptyList() }
        _followRequests.update { emptyList() }
        _pinnedActivities.update { emptyList() }
        _notificationStatus.update { null }
        _activitiesPagination = null
        followRequestsPagination = null
        // Clear the member list state
        memberListState.clear()
    }

    override fun onFeedUpdated(feed: FeedData) {
        _feed.update { feed }
    }

    override fun onFeedOwnValuesUpdated(map: Map<FeedId, FeedOwnValues>) {
        updateActivitiesWhere({ it.currentFeed?.fid in map }) { activityData ->
            // The null path should never be hit because of the filter above
            activityData.currentFeed?.fid?.let(map::get)?.let(activityData::updateFeedOwnValues)
                ?: activityData
        }
    }

    override fun onFollowAdded(follow: FollowData) {
        addFollow(follow)
    }

    override fun onFollowRemoved(follow: FollowData) {
        removeFollow(follow)
    }

    override fun onFollowUpdated(follow: FollowData) {
        updateFollow(follow)
    }

    override fun onFollowsUpdated(updates: ModelUpdates<FollowData>) {
        val newFollowing = mutableListOf<FollowData>()
        val newFollowers = mutableListOf<FollowData>()
        val newRequests = mutableListOf<FollowData>()

        updates.added.forEach {
            when {
                it.isFollowRequest && it.targetFeed.fid == fid -> {
                    newRequests += it
                }

                it.isFollowing(fid) -> {
                    newFollowing += it
                }

                it.isFollowerOf(fid) -> {
                    newFollowers += it
                }
            }
        }

        _following.update { it.applyUpdates(updates.copy(added = newFollowing), FollowData::id) }
        _followers.update { it.applyUpdates(updates.copy(added = newFollowers), FollowData::id) }
        _followRequests.update {
            // New accepted followings shouldn't count as follow requests anymore
            val removedIds = newFollowers.mapTo(updates.removedIds.toMutableSet(), FollowData::id)
            val requestUpdates = updates.copy(added = newRequests, removedIds = removedIds)
            it.applyUpdates(requestUpdates, FollowData::id, followRequestsComparator)
        }
    }

    override fun onUnfollow(sourceFid: FeedId, targetFid: FeedId) {
        _following.update { current ->
            current.filterNot {
                it.sourceFeed.id == sourceFid.id && it.targetFeed.id == targetFid.id
            }
        }
    }

    override fun onQueryFollowRequests(result: PaginationResult<FollowData>, replace: Boolean) {
        followRequestsPagination = result.pagination
        _followRequests.update { current ->
            if (replace) {
                result.models
            } else {
                current.mergeSorted(result.models, FollowData::id, followRequestsComparator)
            }
        }
    }

    override fun onFollowRequestRemoved(id: String) {
        _followRequests.update { current -> current.filter { it.id != id } }
    }

    override fun onReactionUpserted(
        reaction: FeedsReactionData,
        activity: ActivityData,
        enforceUnique: Boolean,
    ) {
        updateActivitiesWhere({ it.id == reaction.activityId }) { currentActivity ->
            currentActivity.upsertReaction(activity, reaction, currentUserId, enforceUnique)
        }
    }

    override fun onReactionRemoved(reaction: FeedsReactionData, activity: ActivityData) {
        updateActivitiesWhere({ it.id == reaction.activityId }) { currentActivity ->
            currentActivity.removeReaction(activity, reaction, currentUserId)
        }
    }

    override fun onPollDeleted(id: String) {
        updateActivitiesWhere({ it.poll?.id == id }) { activity -> activity.copy(poll = null) }
    }

    override fun onPollUpdated(poll: PollData) {
        updateActivitiesWhere({ it.poll?.id == poll.id }) { activity ->
            activity.copy(poll = activity.poll?.update(poll))
        }
    }

    override fun onPollVoteRemoved(poll: PollData, vote: PollVoteData) {
        updateActivitiesWhere({ it.poll?.id == poll.id }) { activity ->
            activity.copy(poll = activity.poll?.removeVote(poll, vote, currentUserId))
        }
    }

    override fun onPollVoteUpserted(poll: PollData, vote: PollVoteData) {
        updateActivitiesWhere({ it.poll?.id == poll.id }) { activity ->
            activity.copy(poll = activity.poll?.upsertVote(poll, vote, currentUserId))
        }
    }

    override fun onNotificationFeedUpdated(
        aggregatedActivities: List<AggregatedActivityData>,
        notificationStatus: NotificationStatusResponse?,
    ) {
        notificationStatus?.let(::updateReadSeenStatus)
        updateAggregatedActivities(aggregatedActivities, prependNew = true)
        _notificationStatus.update { notificationStatus }
    }

    private fun updateReadSeenStatus(notificationStatus: NotificationStatusResponse) {
        val lastReadAt = notificationStatus.lastReadAt
        val lastSeenAt = notificationStatus.lastSeenAt
        val readIds = notificationStatus.readActivities.orEmpty()
        val seenIds = notificationStatus.seenActivities.orEmpty()

        // The status is about the items of this feed, not about the parents they embed
        updateLoadedActivitiesWhere({ true }) { activity ->
            val isRead = activity.id.isMarked(activity.updatedAt, lastReadAt, readIds)
            val isSeen = activity.id.isMarked(activity.updatedAt, lastSeenAt, seenIds)

            if (activity.isRead != isRead || activity.isSeen != isSeen) {
                activity.copy(isRead = isRead, isSeen = isSeen)
            } else {
                activity
            }
        }
        _aggregatedActivities.update { current ->
            current.map { group ->
                val isRead = group.group.isMarked(group.updatedAt, lastReadAt, readIds)
                val isSeen = group.group.isMarked(group.updatedAt, lastSeenAt, seenIds)

                if (group.isRead != isRead || group.isSeen != isSeen) {
                    group.copy(isRead = isRead, isSeen = isSeen)
                } else {
                    group
                }
            }
        }
    }

    private fun String.isMarked(updated: Date, lastMarked: Date?, markedIds: List<String>) =
        (lastMarked != null && updated.before(lastMarked)) || this in markedIds

    override fun onStoriesFeedUpdated(
        activities: List<ActivityData>,
        aggregatedActivities: List<AggregatedActivityData>,
    ) {
        updateActivities(activities)
        updateAggregatedActivities(aggregatedActivities)
    }

    private fun updateActivities(activities: List<ActivityData>) {
        val updatedMap = activities.associateBy(ActivityData::id)

        updateActivitiesWhere({ it.id in updatedMap }) { activity ->
            updatedMap[activity.id]?.let(activity::update) ?: activity
        }
    }

    private fun updateAggregatedActivities(
        aggregatedActivities: List<AggregatedActivityData>,
        prependNew: Boolean = false,
    ) {
        val updatedMap =
            aggregatedActivities.associateByTo(mutableMapOf(), AggregatedActivityData::group)

        _aggregatedActivities.update { current ->
            current
                .mapTo(mutableListOf()) { updatedMap.remove(it.group) ?: it }
                .apply {
                    val addIndex = if (prependNew) 0 else size
                    addAll(addIndex, updatedMap.values)
                }
        }
    }

    private fun addFollow(follow: FollowData) {
        if (follow.isFollowRequest) {
            // A pending follow this feed sent is a request for the target feed, not for this one
            if (follow.targetFeed.fid == fid) {
                _followRequests.update {
                    it.upsertSorted(follow, FollowData::id, followRequestsComparator)
                }
            }
        } else if (follow.isFollowing(fid)) {
            _following.update { it.upsert(follow, FollowData::id) }
        } else if (follow.isFollowerOf(fid)) {
            _followers.update { it.upsert(follow, FollowData::id) }
            _followRequests.update { current -> current.filter { it.id != follow.id } }
        }

        updateFeedOnFollowChanged(follow)
    }

    private fun removeFollow(follow: FollowData) {
        _following.update { current -> current.filter { it.id != follow.id } }
        _followers.update { current -> current.filter { it.id != follow.id } }
        _followRequests.update { current -> current.filter { it.id != follow.id } }

        updateFeedOnFollowChanged(follow)
    }

    private fun updateFeedOnFollowChanged(follow: FollowData) {
        val updated =
            when (fid) {
                follow.targetFeed.fid -> follow.targetFeed
                follow.sourceFeed.fid -> follow.sourceFeed
                else -> null
            }
        if (updated != null) {
            _feed.update { current -> current?.update(updated) ?: updated }
        }
    }

    private fun updateFollow(follow: FollowData) {
        removeFollow(follow)
        addFollow(follow)
    }

    /** Updates the loaded and pinned activities that match [filter], not the parents they embed. */
    private inline fun updateLoadedActivitiesWhere(
        filter: (ActivityData) -> Boolean,
        update: (ActivityData) -> ActivityData,
    ) {
        _activities.update { current -> current.updateIf(filter, update) }
        _pinnedActivities.update { current ->
            current.updateIf({ filter(it.activity) }) { pin ->
                pin.copy(activity = update(pin.activity))
            }
        }
    }

    /**
     * Updates the loaded and pinned activities that match [filter], and the parents they embed that
     * match it, so that a repost shows the change to the activity it embeds.
     */
    private inline fun updateActivitiesWhere(
        filter: (ActivityData) -> Boolean,
        update: (ActivityData) -> ActivityData,
    ) {
        _activities.update { current -> current.map { it.updateWithParentIf(filter, update) } }
        _pinnedActivities.update { current ->
            current.map { pin ->
                pin.copy(activity = pin.activity.updateWithParentIf(filter, update))
            }
        }
    }
}

/**
 * A mutable state interface for managing feed state updates.
 *
 * This interface combines the [FeedState] for read access and [FeedStateUpdates] for write access
 * to the feed state.
 */
internal interface FeedMutableState : FeedState, FeedStateUpdates

/**
 * An interface for handling updates to the feed state.
 *
 * This interface defines methods for updating the feed state when new activities are queried,
 * activities are added, updated, or removed, and when other feed-related events occur.
 */
internal interface FeedStateUpdates {

    /** Handles the result of a query for the feed. */
    fun onQueryFeed(result: GetOrCreateInfo)

    /** Handles the result of a query for more activities. */
    fun onQueryMoreActivities(
        activities: List<ActivityData>,
        aggregatedActivities: List<AggregatedActivityData>,
        pagination: PaginationData,
    )

    /** Handles the result of a query for the previous activities. */
    fun onQueryPreviousActivities(
        activities: List<ActivityData>,
        aggregatedActivities: List<AggregatedActivityData>,
        pagination: PaginationData,
    )

    /** Handles the result of a query for the activities around an activity. */
    fun onQueryActivitiesAround(
        activities: List<ActivityData>,
        aggregatedActivities: List<AggregatedActivityData>,
        pagination: PaginationData,
    )

    /**
     * Handles the feed data loaded again after a reconnection. The activities are replaced once all
     * their pages are loaded, and the members are left to the member list.
     */
    fun onRefetchFeed(result: GetOrCreateInfo)

    /** Handles the activities loaded again after a reconnection, replacing the loaded ones. */
    fun onRefetchActivities(
        activities: List<ActivityData>,
        aggregatedActivities: List<AggregatedActivityData>,
        pagination: PaginationData,
    )

    /** Handles updates to the feed state when activity is added. */
    fun onActivityAdded(activity: ActivityData, action: InsertionAction)

    /**
     * Handles updates to the feed state when a deleted activity is restored. The activity goes back
     * to its place by creation date, newest first. It is left out when it is older than every
     * loaded activity and more pages can be loaded.
     */
    fun onActivityRestored(activity: ActivityData)

    /** Handles updates to the feed state when activity is updated. */
    fun onActivityUpdated(activity: ActivityData)

    /**
     * Handles an update to an activity that is not shown in the feed on its own. It is applied to
     * the copies that loaded reposts embed as their parent.
     */
    fun onParentUpdated(activity: ActivityData)

    /** Handles updates to the feed state when an activity is removed. */
    fun onActivityRemoved(activityId: String)

    /** Handles updates to the feed state when an activity is pinned. */
    fun onActivityPinned(activityPin: ActivityPinData)

    /** Handles updates to the feed state when an activity is unpinned. */
    fun onActivityUnpinned(activityId: String)

    /** Handles updates to the feed state when an activity is hidden or unhidden. */
    fun onActivityHidden(activityId: String, hidden: Boolean)

    /** Handles updates to the feed state when a bookmark is removed. */
    fun onBookmarkRemoved(bookmark: BookmarkData)

    /** Handles updates to the feed state when a bookmark folder, and its bookmarks, is deleted. */
    fun onBookmarkFolderRemoved(folderId: String)

    /** Handles updates to the feed state when a bookmark is added or updated. */
    fun onBookmarkUpserted(bookmark: BookmarkData)

    /**
     * Handles updates to the feed state when a comment is added. It is counted as a new comment of
     * its activity, unless it is already loaded.
     */
    fun onCommentUpserted(comment: CommentData)

    /**
     * Handles updates to the feed state when a comment is updated. Only a loaded comment changes:
     * the comment is not added to its activity and the comment count stays as it is.
     */
    fun onCommentUpdated(comment: CommentData)

    /** Handles updates to the feed state when a comment is removed. */
    fun onCommentRemoved(comment: CommentData)

    /** Handles updates to the feed state when a comment reaction is removed. */
    fun onCommentReactionRemoved(comment: CommentData, reaction: FeedsReactionData)

    /** Handles updates to the feed state when a comment reaction is added or updated. */
    fun onCommentReactionUpserted(
        comment: CommentData,
        reaction: FeedsReactionData,
        enforceUnique: Boolean,
    )

    /** Handles updates to the feed state when the feed is deleted. */
    fun onFeedDeleted()

    /** Handles updates to the feed state when the feed is updated. */
    fun onFeedUpdated(feed: FeedData)

    /** Handles updates to feed own values. */
    fun onFeedOwnValuesUpdated(map: Map<FeedId, FeedOwnValues>)

    /** Handles updates to the feed state when a follow is added. */
    fun onFollowAdded(follow: FollowData)

    /** Handles updates to the feed state when a follow is removed. */
    fun onFollowRemoved(follow: FollowData)

    /** Handles updates to the feed state when a follow is updated. */
    fun onFollowUpdated(follow: FollowData)

    /** Handles update to the feed state on batch follow updates */
    fun onFollowsUpdated(updates: ModelUpdates<FollowData>)

    /** Handles updates to the feed state when feed is unfollowed. */
    fun onUnfollow(sourceFid: FeedId, targetFid: FeedId)

    /**
     * Handles a page of follow requests.
     *
     * @param result The follow requests and the pagination data.
     * @param replace If true, replaces the current follow requests; otherwise, merges with them.
     */
    fun onQueryFollowRequests(result: PaginationResult<FollowData>, replace: Boolean)

    /** Handles updates to the feed state when a follow request is removed. */
    fun onFollowRequestRemoved(id: String)

    /** Handles updates to the feed state when a reaction is added or updated. */
    fun onReactionUpserted(
        reaction: FeedsReactionData,
        activity: ActivityData,
        enforceUnique: Boolean,
    )

    /** Handles updates to the feed state when a reaction is removed. */
    fun onReactionRemoved(reaction: FeedsReactionData, activity: ActivityData)

    /** Handles updates to the feed state when a poll is deleted. */
    fun onPollDeleted(id: String)

    /** Handles updates to the feed state when a poll is updated. */
    fun onPollUpdated(poll: PollData)

    /** Handles updates to the feed state when a poll vote is removed. */
    fun onPollVoteRemoved(poll: PollData, vote: PollVoteData)

    /** Handles updates to the feed state when a poll vote is casted or changed. */
    fun onPollVoteUpserted(poll: PollData, vote: PollVoteData)

    /**
     * Handles updates to a notification feed.
     *
     * @param aggregatedActivities The list of aggregated activities that were updated in the
     *   notification feed.
     * @param notificationStatus The current notification status.
     */
    fun onNotificationFeedUpdated(
        aggregatedActivities: List<AggregatedActivityData>,
        notificationStatus: NotificationStatusResponse?,
    )

    /**
     * Handles updates to a stories feed.
     *
     * @param activities The list of activities that were updated in the stories feed.
     * @param aggregatedActivities The list of aggregated activities that were updated in the
     *   stories feed.
     */
    fun onStoriesFeedUpdated(
        activities: List<ActivityData>,
        aggregatedActivities: List<AggregatedActivityData>,
    )
}
