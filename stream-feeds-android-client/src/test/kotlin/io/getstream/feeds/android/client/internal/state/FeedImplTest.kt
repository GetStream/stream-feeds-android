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

import io.getstream.android.core.api.filter.equal
import io.getstream.android.core.api.model.exceptions.StreamEndpointErrorData
import io.getstream.android.core.api.model.exceptions.StreamEndpointException
import io.getstream.feeds.android.client.api.file.FeedUploadPayload
import io.getstream.feeds.android.client.api.model.ActivityData
import io.getstream.feeds.android.client.api.model.FeedAddActivityRequest
import io.getstream.feeds.android.client.api.model.FeedData
import io.getstream.feeds.android.client.api.model.FeedId
import io.getstream.feeds.android.client.api.model.FeedMemberData
import io.getstream.feeds.android.client.api.model.FollowData
import io.getstream.feeds.android.client.api.model.FollowStatus
import io.getstream.feeds.android.client.api.model.ModelUpdates
import io.getstream.feeds.android.client.api.model.PaginationData
import io.getstream.feeds.android.client.api.model.request.ActivityAddCommentRequest
import io.getstream.feeds.android.client.api.state.query.ActivitiesFilterField
import io.getstream.feeds.android.client.api.state.query.FeedQuery
import io.getstream.feeds.android.client.internal.client.reconnect.FeedWatchHandler
import io.getstream.feeds.android.client.internal.client.reconnect.ReconnectionRefetchHandler
import io.getstream.feeds.android.client.internal.model.PaginationResult
import io.getstream.feeds.android.client.internal.repository.ActivitiesRepository
import io.getstream.feeds.android.client.internal.repository.BookmarksRepository
import io.getstream.feeds.android.client.internal.repository.CommentsRepository
import io.getstream.feeds.android.client.internal.repository.FeedOwnValuesRepository
import io.getstream.feeds.android.client.internal.repository.FeedsRepository
import io.getstream.feeds.android.client.internal.repository.GetOrCreateInfo
import io.getstream.feeds.android.client.internal.repository.PollsRepository
import io.getstream.feeds.android.client.internal.state.event.FidScope
import io.getstream.feeds.android.client.internal.state.event.StateUpdateEvent
import io.getstream.feeds.android.client.internal.state.event.StateUpdateEvent.ActivityAdded
import io.getstream.feeds.android.client.internal.state.event.StateUpdateEvent.ActivityDeleted
import io.getstream.feeds.android.client.internal.state.event.StateUpdateEvent.ActivityReactionUpserted
import io.getstream.feeds.android.client.internal.state.event.StateUpdateEvent.CommentAdded
import io.getstream.feeds.android.client.internal.state.event.handler.defaultOnNewActivity
import io.getstream.feeds.android.client.internal.subscribe.StateUpdateEventListener
import io.getstream.feeds.android.client.internal.test.TestData.activityData
import io.getstream.feeds.android.client.internal.test.TestData.aggregatedActivityData
import io.getstream.feeds.android.client.internal.test.TestData.bookmarkData
import io.getstream.feeds.android.client.internal.test.TestData.commentData
import io.getstream.feeds.android.client.internal.test.TestData.feedData
import io.getstream.feeds.android.client.internal.test.TestData.feedMemberData
import io.getstream.feeds.android.client.internal.test.TestData.feedSuggestionData
import io.getstream.feeds.android.client.internal.test.TestData.feedsReactionData
import io.getstream.feeds.android.client.internal.test.TestData.followData
import io.getstream.feeds.android.client.internal.test.TestData.pollData
import io.getstream.feeds.android.client.internal.test.TestData.reactionGroupData
import io.getstream.feeds.android.client.internal.test.TestSubscriptionManager
import io.getstream.feeds.android.network.models.AddBookmarkRequest
import io.getstream.feeds.android.network.models.AddCommentReactionRequest
import io.getstream.feeds.android.network.models.AddReactionRequest
import io.getstream.feeds.android.network.models.CreatePollRequest
import io.getstream.feeds.android.network.models.EnrichmentOptions
import io.getstream.feeds.android.network.models.FeedMemberRequest
import io.getstream.feeds.android.network.models.FollowPushPreference
import io.getstream.feeds.android.network.models.FollowRequest
import io.getstream.feeds.android.network.models.FriendReactionsOptions
import io.getstream.feeds.android.network.models.Location
import io.getstream.feeds.android.network.models.MarkActivityRequest
import io.getstream.feeds.android.network.models.QueryFollowsRequest
import io.getstream.feeds.android.network.models.UpdateActivityPartialRequest
import io.getstream.feeds.android.network.models.UpdateActivityRequest
import io.getstream.feeds.android.network.models.UpdateBookmarkRequest
import io.getstream.feeds.android.network.models.UpdateCommentRequest
import io.getstream.feeds.android.network.models.UpdateFeedMembersRequest
import io.getstream.feeds.android.network.models.UpdateFeedRequest
import io.mockk.called
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class FeedImplTest {
    private val activitiesRepository: ActivitiesRepository = mockk(relaxed = true)
    private val bookmarksRepository: BookmarksRepository = mockk(relaxed = true)
    private val commentsRepository: CommentsRepository = mockk(relaxed = true)
    private val feedsRepository: FeedsRepository = mockk(relaxed = true)
    private val pollsRepository: PollsRepository = mockk(relaxed = true)
    private val feedOwnValuesRepository: FeedOwnValuesRepository = mockk(relaxed = true)
    private val feedWatchHandler: FeedWatchHandler = mockk(relaxed = true)
    private val reconnectionRefetchHandler: ReconnectionRefetchHandler = mockk(relaxed = true)
    private val stateEventListener: StateUpdateEventListener = mockk(relaxed = true)
    private val fid = FeedId("group:id")

    init {
        // A watched feed, whose rewatch runs the request it is given
        every { feedWatchHandler.isWatching(any()) } returns true
        coEvery { feedWatchHandler.rewatch(any(), any()) } coAnswers
            {
                val fetch = secondArg<suspend () -> GetOrCreateInfo>()
                runCatching { fetch() }
            }
    }

    @Test
    fun `on getOrCreate with watch enabled, then record the watch before the request`() = runTest {
        every { feedWatchHandler.isWatching(fid) } returns false
        val feed = createFeed(FeedQuery(fid, watch = true))
        val testFeedData = feedData()
        val feedInfo = getOrCreateInfo(testFeedData)
        coEvery { feedsRepository.getOrCreateFeed(any()) } returns Result.success(feedInfo)

        val result = feed.getOrCreate()

        assertEquals(feedInfo.feed, result.getOrNull())
        assertEquals(feedInfo.feed, feed.state.feed.value)
        coVerifyOrder {
            feedWatchHandler.onStartWatching(fid)
            feedsRepository.getOrCreateFeed(any())
        }
        verify(exactly = 0) { feedWatchHandler.onStopWatching(any()) }
    }

    @Test
    fun `on getOrCreate failing for a feed it started watching, then remove the watch`() = runTest {
        every { feedWatchHandler.isWatching(fid) } returns false
        val feed = createFeed(FeedQuery(fid, watch = true))
        coEvery { feedsRepository.getOrCreateFeed(any()) } returns Result.failure(Exception())

        val result = feed.getOrCreate()

        assertTrue(result.isFailure)
        verifyOrder {
            feedWatchHandler.onStartWatching(fid)
            feedWatchHandler.onStopWatching(fid)
        }
    }

    @Test
    fun `on getOrCreate failing for a feed already watched, then keep the watch`() = runTest {
        every { feedWatchHandler.isWatching(fid) } returns true
        val feed = createFeed(FeedQuery(fid, watch = true))
        coEvery { feedsRepository.getOrCreateFeed(any()) } returns Result.failure(Exception())

        val result = feed.getOrCreate()

        assertTrue(result.isFailure)
        verify(exactly = 0) { feedWatchHandler.onStartWatching(any()) }
        verify(exactly = 0) { feedWatchHandler.onStopWatching(any()) }
    }

    @Test
    fun `on getOrCreate with watch disabled, then do not call feedWatchHandler`() = runTest {
        val feed = createFeed(FeedQuery(fid, watch = false))
        val testFeedData = feedData()
        val feedInfo = getOrCreateInfo(testFeedData)
        coEvery { feedsRepository.getOrCreateFeed(any()) } returns Result.success(feedInfo)

        val result = feed.getOrCreate()

        assertEquals(feedInfo.feed, result.getOrNull())
        assertEquals(feedInfo.feed, feed.state.feed.value)
        verify { feedWatchHandler wasNot called }
    }

    @Test
    fun `on stopWatching, then call feedWatchHandler`() = runTest {
        val feed = createFeed()
        val feedId = FeedId("group:id")
        coEvery { feedsRepository.stopWatching(any(), any()) } returns Result.success(Unit)

        feed.stopWatching()

        coVerify {
            feedWatchHandler.onStopWatching(feedId)
            feedsRepository.stopWatching("group", "id")
        }
    }

    @Test
    fun `on addActivity, delegate to repository and fire event on success`() = runTest {
        val feed = createFeed()
        val request = FeedAddActivityRequest(type = "post", text = "Nice post")
        val attachmentUploadProgress: (FeedUploadPayload, Double) -> Unit = { _, _ -> }
        val activityData = mockk<ActivityData>(relaxed = true)
        coEvery { activitiesRepository.addActivity(any(), any()) } returns
            Result.success(activityData)

        feed.addActivity(request, attachmentUploadProgress)

        val expectedRequest =
            FeedAddActivityRequest(type = "post", text = "Nice post", feeds = listOf(fid.rawValue))
        coVerify {
            activitiesRepository.addActivity(expectedRequest, attachmentUploadProgress)
            stateEventListener.onEvent(ActivityAdded(FidScope.unknown, activityData))
        }
    }

    @Test
    fun `on addActivity with feeds, send the given feeds unchanged`() = runTest {
        val feed = createFeed()
        val request = FeedAddActivityRequest(type = "post", feeds = listOf("user:1", "stock:apple"))
        val activityData = mockk<ActivityData>(relaxed = true)
        coEvery { activitiesRepository.addActivity(any(), any()) } returns
            Result.success(activityData)

        feed.addActivity(request)

        coVerify {
            activitiesRepository.addActivity(request, null)
            stateEventListener.onEvent(ActivityAdded(FidScope.unknown, activityData))
        }
    }

    @Test
    fun `on addComment, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val activityId = "activityId"
        val request = ActivityAddCommentRequest(activityId = activityId, comment = "Comment")
        val progress = { _: FeedUploadPayload, _: Double -> }
        val initialActivity = activityData(activityId)
        setupInitialState(feed, activities = listOf(initialActivity))

        val addedComment = commentData(id = "comment-1", objectId = activityId)
        coEvery { commentsRepository.addComment(any(), any()) } returns Result.success(addedComment)

        val result = feed.addComment(request, progress)

        val updated = initialActivity.copy(comments = listOf(addedComment), commentCount = 1)
        assertEquals(addedComment, result.getOrNull())
        assertEquals(listOf(updated), feed.state.activities.value)
        coVerify {
            commentsRepository.addComment(request, progress)
            stateEventListener.onEvent(CommentAdded(FidScope.unknown, addedComment))
        }
    }

    @Test
    fun `on updateFeed, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val request = UpdateFeedRequest(custom = mapOf("key" to "value"))
        val updatedFeedData = feedData("id", "group", "Updated Feed")
        coEvery { feedsRepository.updateFeed("group", "id", request) } returns
            Result.success(updatedFeedData)

        val result = feed.updateFeed(request)

        assertEquals(updatedFeedData, result.getOrNull())
        assertEquals(updatedFeedData, feed.state.feed.value)
        verify { stateEventListener.onEvent(StateUpdateEvent.FeedUpdated(updatedFeedData)) }
    }

    @Test
    fun `on deleteFeed, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val hardDelete = true
        // Set up initial state with some data
        val initialFeedData = feedData()
        val initialActivity = activityData("activity-1")
        setupInitialState(feed, initialFeedData, listOf(initialActivity))

        coEvery { feedsRepository.deleteFeed("group", "id", hardDelete, true) } returns
            Result.success(Unit)

        val result = feed.deleteFeed(hardDelete, purgeUserActivities = true)

        assertEquals(Unit, result.getOrNull())
        assertNull(feed.state.feed.value)
        assertEquals(emptyList<ActivityData>(), feed.state.activities.value)
        verify { stateEventListener.onEvent(StateUpdateEvent.FeedDeleted("group:id")) }
    }

    @Test
    fun `on updateActivity, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val activityId = "activity-1"
        val request = UpdateActivityRequest(text = "Updated activity")
        val originalActivity = activityData(activityId, "Original activity")
        val updatedActivity = activityData(activityId, "Updated activity")

        // Set up initial state with activity
        setupInitialState(feed, activities = listOf(originalActivity))

        coEvery { activitiesRepository.updateActivity(activityId, request) } returns
            Result.success(updatedActivity)

        val result = feed.updateActivity(activityId, request)

        val updated = originalActivity.copy(text = updatedActivity.text)
        assertEquals(updatedActivity, result.getOrNull())
        assertEquals(listOf(updated), feed.state.activities.value)
        verify {
            stateEventListener.onEvent(
                StateUpdateEvent.ActivityUpdated(FidScope.unknown, updatedActivity)
            )
        }
    }

    @Test
    fun `on updateActivityPartial, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val activityId = "activity-1"
        val request = UpdateActivityPartialRequest(set = mapOf("text" to "Partially updated"))
        val originalActivity = activityData(activityId, "Original activity")
        val updatedActivity = activityData(activityId, "Partially updated")

        // Set up initial state with activity
        setupInitialState(feed, activities = listOf(originalActivity))

        coEvery { activitiesRepository.updateActivityPartial(activityId, request) } returns
            Result.success(updatedActivity)

        val result = feed.updateActivityPartial(activityId, request)

        val updated = originalActivity.copy(text = updatedActivity.text)
        assertEquals(updatedActivity, result.getOrNull())
        assertEquals(listOf(updated), feed.state.activities.value)
        verify {
            stateEventListener.onEvent(
                StateUpdateEvent.ActivityUpdated(FidScope.unknown, updatedActivity)
            )
        }
    }

    @Test
    fun `on deleteActivity, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val activityId = "activity-1"
        val hardDelete = false
        val activity = activityData(activityId)

        // Set up initial state with activity
        setupInitialState(feed, activities = listOf(activity))

        coEvery { activitiesRepository.deleteActivity(activityId, hardDelete, null) } returns
            Result.success(Unit)

        val result = feed.deleteActivity(activityId, hardDelete)

        assertEquals(Unit, result.getOrNull())
        assertEquals(emptyList<ActivityData>(), feed.state.activities.value)
        verify { stateEventListener.onEvent(ActivityDeleted(FidScope.unknown, activityId)) }
    }

    @Test
    fun `on restoreActivity, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val activityId = "activity-1"
        val restoredActivity = activityData(activityId)

        coEvery { activitiesRepository.restoreActivity(activityId) } returns
            Result.success(restoredActivity)

        val result = feed.restoreActivity(activityId)

        assertEquals(restoredActivity, result.getOrNull())
        verify {
            stateEventListener.onEvent(
                StateUpdateEvent.ActivityAdded(FidScope.unknown, restoredActivity, restored = true)
            )
        }
    }

    @Test
    fun `on repost, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val parentActivityId = "parent-activity"
        val text = "Repost text"
        val repostActivity = activityData("repost-1", text, "post")

        coEvery { activitiesRepository.addActivity(any<FeedAddActivityRequest>()) } returns
            Result.success(repostActivity)

        val result = feed.repost(parentActivityId, text)

        assertEquals(repostActivity, result.getOrNull())
        verify { stateEventListener.onEvent(ActivityAdded(FidScope.unknown, repostActivity)) }
    }

    @Test
    fun `on addBookmark, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val activityId = "activity-1"
        val request = AddBookmarkRequest(folderId = "folder-1")
        val activity = activityData(activityId).copy(feeds = listOf(FeedId("group:id")))
        val bookmark = bookmarkData(activityId, userId = "user").copy(activity = activity)

        // Set up initial state with activity
        setupInitialState(feed, activities = listOf(activity))

        coEvery { bookmarksRepository.addBookmark(activityId, request) } returns
            Result.success(bookmark)

        val result = feed.addBookmark(activityId, request)

        val updated = bookmark.activity.copy(ownBookmarks = listOf(bookmark))
        assertEquals(bookmark, result.getOrNull())
        assertEquals(listOf(updated), feed.state.activities.value)
        verify { stateEventListener.onEvent(StateUpdateEvent.BookmarkAdded(bookmark)) }
    }

    @Test
    fun `on deleteBookmark, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val activityId = "activity-1"
        val folderId = "folder-1"
        val activity = activityData(activityId)
        val bookmark = bookmarkData(activityId)

        // Set up initial state with activity
        setupInitialState(feed, activities = listOf(activity))

        coEvery { bookmarksRepository.deleteBookmark(activityId, folderId) } returns
            Result.success(bookmark)

        val result = feed.deleteBookmark(activityId, folderId)

        val updated =
            activity.copy(
                ownBookmarks = activity.ownBookmarks.filter { it.id != bookmark.id },
                bookmarkCount = 0,
            )
        assertEquals(bookmark, result.getOrNull())
        assertEquals(listOf(updated), feed.state.activities.value)
        verify { stateEventListener.onEvent(StateUpdateEvent.BookmarkDeleted(bookmark)) }
    }

    @Test
    fun `on follow, delegate to repository and update following state`() = runTest {
        val feed = createFeed()
        val targetFid = FeedId("user:target")
        val createNotificationActivity = true
        val custom = mapOf("key" to "value")
        val pushPreference = FollowPushPreference.All
        val follow = followData(sourceFid = "group:id", targetFid = "user:target")

        // Set up initial feed state
        setupInitialState(feed)

        val request =
            FollowRequest(
                source = "group:id",
                target = "user:target",
                activityCopyLimit = 10,
                createNotificationActivity = createNotificationActivity,
                custom = custom,
                enrichOwnFields = true,
                pushPreference = pushPreference,
                skipPush = true,
            )
        coEvery { feedsRepository.follow(request) } returns Result.success(follow)

        val result =
            feed.follow(
                targetFid = targetFid,
                createNotificationActivity = createNotificationActivity,
                custom = custom,
                pushPreference = pushPreference,
                activityCopyLimit = 10,
                enrichOwnFields = true,
                skipPush = true,
            )

        assertEquals(follow, result.getOrNull())
        assertEquals(listOf(follow), feed.state.following.value)
    }

    @Test
    fun `on deleteFeed without options, send no purge argument`() = runTest {
        val feed = createFeed()
        coEvery { feedsRepository.deleteFeed("group", "id", false, null) } returns
            Result.success(Unit)

        val result = feed.deleteFeed()

        assertEquals(Unit, result.getOrNull())
    }

    @Test
    fun `on follow without options, send only source and target`() = runTest {
        val feed = createFeed()
        val follow = followData(sourceFid = "group:id", targetFid = "user:target")
        val request = FollowRequest(source = "group:id", target = "user:target")
        coEvery { feedsRepository.follow(request) } returns Result.success(follow)

        val result = feed.follow(FeedId("user:target"))

        assertEquals(follow, result.getOrNull())
    }

    @Test
    fun `on unfollow without options, send no optional arguments`() = runTest {
        val feed = createFeed()
        val targetFid = FeedId("user:target")
        val follow = followData("group:id", "user:target")
        coEvery { feedsRepository.unfollow(FeedId("group:id"), targetFid, null, null) } returns
            Result.success(follow)

        val result = feed.unfollow(targetFid)

        assertEquals(Unit, result.getOrNull())
    }

    @Test
    fun `on unfollow, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val targetFid = FeedId("user:target")
        val follow = followData("group:id", "user:target")

        // Set up initial state with follow
        setupInitialState(feed, following = listOf(follow))

        coEvery {
            feedsRepository.unfollow(
                source = FeedId("group:id"),
                target = targetFid,
                deleteNotificationActivity = true,
                keepHistory = true,
            )
        } returns Result.success(follow)

        val result = feed.unfollow(targetFid, deleteNotificationActivity = true, keepHistory = true)

        assertEquals(Unit, result.getOrNull())
        assertTrue("Following should be removed from state", feed.state.following.value.isEmpty())
        verify { stateEventListener.onEvent(StateUpdateEvent.FollowDeleted(follow)) }
    }

    @Test
    fun `on acceptFollow, move the request to the followers and fire an update event`() = runTest {
        val feed = createFeed()
        val request = pendingRequest("user:source")
        setupFollowRequests(feed, listOf(request))
        val accepted = request.copy(status = FollowStatus.Accepted)
        coEvery { feedsRepository.acceptFollow(any()) } returns Result.success(accepted)

        val result = feed.acceptFollow(FeedId("user:source"), "member")

        assertEquals(accepted, result.getOrNull())
        assertEquals(listOf(accepted), feed.state.followers.value)
        assertEquals(emptyList<FollowData>(), feed.state.followRequests.value)
        verify { stateEventListener.onEvent(StateUpdateEvent.FollowUpdated(accepted)) }
    }

    @Test
    fun `on updateFollow, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val targetFid = FeedId("user:target")
        val custom = mapOf("key" to "value")
        val pushPreference = FollowPushPreference.All
        val follow = followData(sourceFid = "group:id", targetFid = "user:target")

        // Set up initial state with existing follow
        setupInitialState(feed, following = listOf(follow))

        coEvery { feedsRepository.updateFollow(any()) } returns Result.success(follow)

        val result = feed.updateFollow(targetFid, custom, pushPreference)

        assertEquals(follow, result.getOrNull())
        verify { stateEventListener.onEvent(StateUpdateEvent.FollowUpdated(follow)) }
    }

    @Test
    fun `on rejectFollow, remove the request and fire an update event`() = runTest {
        val feed = createFeed()
        val request = pendingRequest("user:source")
        setupFollowRequests(feed, listOf(request))
        val rejected = request.copy(status = FollowStatus.Rejected)
        coEvery { feedsRepository.rejectFollow(any()) } returns Result.success(rejected)

        val result = feed.rejectFollow(FeedId("user:source"))

        assertEquals(rejected, result.getOrNull())
        assertEquals(emptyList<FollowData>(), feed.state.followRequests.value)
        assertEquals(emptyList<FollowData>(), feed.state.followers.value)
        verify { stateEventListener.onEvent(StateUpdateEvent.FollowUpdated(rejected)) }
    }

    @Test
    fun `on queryFollowRequests, query the pending follows of this feed`() = runTest {
        val feed = createFeed()
        val requests = listOf(pendingRequest("user:source"))
        val expectedRequest =
            QueryFollowsRequest(
                filter =
                    mapOf(
                        "\$and" to
                            listOf(
                                mapOf("status" to mapOf("\$eq" to "pending")),
                                mapOf("target_feed" to mapOf("\$eq" to "group:id")),
                            )
                    )
            )
        coEvery { feedsRepository.queryFollows(expectedRequest) } returns
            Result.success(PaginationResult(requests, PaginationData(next = "next")))

        val result = feed.queryFollowRequests()

        assertEquals(requests, result.getOrNull())
        assertEquals(requests, feed.state.followRequests.value)
    }

    @Test
    fun `on queryMoreFollowRequests, query the next page with the limit`() = runTest {
        val feed = createFeed()
        val first = pendingRequest("user:source-2", createdAt = 2000)
        val second = pendingRequest("user:source-1", createdAt = 1000)
        setupFollowRequests(feed, listOf(first), next = "next")
        val request = slot<QueryFollowsRequest>()
        coEvery { feedsRepository.queryFollows(capture(request)) } returns
            Result.success(PaginationResult(listOf(second), PaginationData()))

        val result = feed.queryMoreFollowRequests(limit = 5)

        assertEquals(listOf(second), result.getOrNull())
        assertEquals(listOf(first, second), feed.state.followRequests.value)
        assertEquals("next", request.captured.next)
        assertEquals(5, request.captured.limit)
        assertEquals(emptyList<FollowData>(), feed.queryMoreFollowRequests().getOrNull())
    }

    @Test
    fun `on queryMoreFollowRequests before the first page, return an empty list`() = runTest {
        val feed = createFeed()

        val result = feed.queryMoreFollowRequests()

        assertEquals(emptyList<FollowData>(), result.getOrNull())
        coVerify(exactly = 0) { feedsRepository.queryFollows(any()) }
    }

    @Test
    fun `on queryActivitiesAround, replace the activities with the page around the activity`() =
        runTest {
            val initialQuery =
                FeedQuery(fid = fid, activityLimit = 20, language = "fr", view = "custom")
            val feed = createFeed(initialQuery)
            setupInitialState(feed, activities = listOf(activityData("activity-9")))
            val page = listOf(activityData("activity-5"), activityData("activity-4"))
            val expectedQuery =
                initialQuery.copy(
                    activityLimit = 5,
                    activityIdAround = "activity-5",
                    followerLimit = 0,
                    followingLimit = 0,
                    memberLimit = 0,
                )
            coEvery { feedsRepository.getOrCreateFeed(expectedQuery) } returns
                Result.success(
                    getOrCreateInfo(feedData(), activities = page)
                        .copy(pagination = PaginationData(next = "next", previous = "previous"))
                )

            val result = feed.queryActivitiesAround("activity-5", limit = 5)

            assertEquals(page, result.getOrNull())
            assertEquals(page, feed.state.activities.value)
            assertEquals(true, feed.state.canLoadPreviousActivities)
            assertEquals(true, feed.state.canLoadMoreActivities)
        }

    @Test
    fun `on queryPreviousActivities, load the page before the loaded activities`() = runTest {
        val initialQuery =
            FeedQuery(
                fid = fid,
                activityLimit = 20,
                view = "custom",
                activityIdAround = "activity-5",
            )
        val feed = createFeed(initialQuery)
        val loaded = listOf(activityData("activity-5"))
        coEvery { feedsRepository.getOrCreateFeed(initialQuery) } returns
            Result.success(
                getOrCreateInfo(feedData(), activities = loaded)
                    .copy(pagination = PaginationData(next = "next", previous = "previous"))
            )
        feed.getOrCreate()
        val previousPage = listOf(activityData("activity-7"), activityData("activity-6"))
        // The page query carries the cursor and drops the around id
        val expectedQuery =
            FeedQuery(
                fid = fid,
                activityLimit = 20,
                activityPrevious = "previous",
                followerLimit = 0,
                followingLimit = 0,
                memberLimit = 0,
                view = "custom",
            )
        coEvery { feedsRepository.getOrCreateFeed(expectedQuery) } returns
            Result.success(
                getOrCreateInfo(feedData(), activities = previousPage)
                    .copy(pagination = PaginationData(next = "back", previous = null))
            )

        val result = feed.queryPreviousActivities()

        assertEquals(previousPage, result.getOrNull())
        assertEquals(previousPage + loaded, feed.state.activities.value)
        assertEquals(
            PaginationData(next = "next", previous = null),
            feed.state.activitiesPagination,
        )
        assertEquals(emptyList<ActivityData>(), feed.queryPreviousActivities().getOrNull())
        coVerify(exactly = 1) { feedsRepository.getOrCreateFeed(expectedQuery) }
    }

    @Test
    fun `on queryPreviousActivities with no previous page, return an empty list`() = runTest {
        val feed = createFeed()
        setupInitialState(feed, activities = listOf(activityData("activity-1")))

        val result = feed.queryPreviousActivities()

        assertEquals(emptyList<ActivityData>(), result.getOrNull())
        coVerify(exactly = 1) { feedsRepository.getOrCreateFeed(any()) }
    }

    @Test
    fun `on queryMoreActivities, delegate to repository`() = runTest {
        val initialQuery =
            FeedQuery(
                fid = fid,
                activityFilter = ActivitiesFilterField.id.equal("id"),
                enrichmentOptions = EnrichmentOptions(includeReasons = true),
                externalRanking = mapOf("score" to 0.8),
                interestWeights = mapOf("tech" to 1.0),
                language = "fr",
                view = "custom",
                friendReactionsOptions = FriendReactionsOptions(enabled = true),
                overwriteInterestWeights = true,
                viewerLocation = Location(lat = 1.0, lng = 2.0),
            )
        val feed = createFeed(initialQuery)
        val limit = 10
        val newActivity = activityData("activity-2")
        val initialActivities = listOf(activityData("activity-1"))
        val expectedQuery =
            initialQuery.copy(
                activityLimit = limit,
                activityNext = "cursor",
                followerLimit = 0,
                followingLimit = 0,
                memberLimit = 0,
            )

        setupInitialState(feed, activities = initialActivities)

        // Mock the next query
        val nextFeedInfo = getOrCreateInfo(feedData(), activities = listOf(newActivity))
        coEvery { feedsRepository.getOrCreateFeed(any()) } returns Result.success(nextFeedInfo)

        val result = feed.queryMoreActivities(limit)

        assertEquals(listOf(newActivity), result.getOrNull())
        assertEquals(initialActivities + newActivity, feed.state.activities.value)
        coVerify { feedsRepository.getOrCreateFeed(expectedQuery) }
    }

    @Test
    fun `on markActivity, delegate to repository`() = runTest {
        val feed = createFeed()
        val request = MarkActivityRequest(markSeen = listOf("activity-1"))

        coEvery { activitiesRepository.markActivity("group", "id", request) } returns
            Result.success(Unit)

        val result = feed.markActivity(request)

        assertEquals(Unit, result.getOrNull())
    }

    @Test
    fun `on stopWatching, delegate to repository and feedWatchHandler`() = runTest {
        val feed = createFeed()

        coEvery { feedsRepository.stopWatching("group", "id") } returns Result.success(Unit)

        val result = feed.stopWatching()

        assertEquals(Unit, result.getOrNull())
        verify { feedWatchHandler.onStopWatching(any()) }
    }

    @Test
    fun `on updateBookmark, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val activityId = "activity-1"
        val request = UpdateBookmarkRequest(folderId = "new-folder")
        val bookmark = bookmarkData(activityId)

        coEvery { bookmarksRepository.updateBookmark(activityId, request) } returns
            Result.success(bookmark)

        val result = feed.updateBookmark(activityId, request)

        assertEquals(bookmark, result.getOrNull())
        verify { stateEventListener.onEvent(StateUpdateEvent.BookmarkUpdated(bookmark)) }
    }

    @Test
    fun `on getComment, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val commentId = "comment-1"
        val comment = commentData(commentId)

        coEvery { commentsRepository.getComment(commentId, null) } returns Result.success(comment)

        val result = feed.getComment(commentId)

        assertEquals(comment, result.getOrNull())
        verify {
            stateEventListener.onEvent(StateUpdateEvent.CommentUpdated(FidScope.unknown, comment))
        }
    }

    @Test
    fun `on getComment of a comment in an activity, then replace its own reactions`() = runTest {
        val feed = createFeed()
        val loaded =
            commentData(
                "comment-1",
                objectId = "activity-1",
                ownReactions = listOf(feedsReactionData("comment-1")),
            )
        val loadedActivity = activityData("activity-1", comments = listOf(loaded))
        val feedInfo = getOrCreateInfo(feedData(), activities = listOf(loadedActivity))
        coEvery { feedsRepository.getOrCreateFeed(any()) } returns Result.success(feedInfo)
        feed.getOrCreate()
        val fetched = commentData("comment-1", text = "Fetched", objectId = "activity-1")
        coEvery { commentsRepository.getComment("comment-1", null) } returns Result.success(fetched)

        feed.getComment("comment-1")

        assertEquals(listOf(fetched), feed.state.activities.value.single().comments)
    }

    @Test
    fun `on translateActivity, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val activity = activityData("activity-1").copy(translations = mapOf("fr" to "Bonjour"))

        coEvery { activitiesRepository.translateActivity("activity-1", "fr") } returns
            Result.success(activity)

        val result = feed.translateActivity("activity-1", "fr")

        assertEquals(activity, result.getOrNull())
        verify {
            stateEventListener.onEvent(StateUpdateEvent.ActivityUpdated(FidScope.unknown, activity))
        }
    }

    @Test
    fun `on translateComment, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val comment = commentData("comment-1").copy(translations = mapOf("fr" to "Bonjour"))

        coEvery { commentsRepository.translateComment("comment-1", "fr") } returns
            Result.success(comment)

        val result = feed.translateComment("comment-1", "fr")

        assertEquals(comment, result.getOrNull())
        verify {
            stateEventListener.onEvent(StateUpdateEvent.CommentUpdated(FidScope.unknown, comment))
        }
    }

    @Test
    fun `on updateComment, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val commentId = "comment-1"
        val request = UpdateCommentRequest(comment = "Updated comment")
        val comment = commentData(commentId, "Updated comment")

        coEvery { commentsRepository.updateComment(commentId, request) } returns
            Result.success(comment)

        val result = feed.updateComment(commentId, request)

        assertEquals(comment, result.getOrNull())
        verify {
            stateEventListener.onEvent(StateUpdateEvent.CommentUpdated(FidScope.unknown, comment))
        }
    }

    @Test
    fun `on deleteComment, delegate to repository and fire events`() = runTest {
        val feed = createFeed()
        val commentId = "comment-1"
        val hardDelete = true
        val activityId = "activity-1"
        val originalActivity = activityData(activityId, "Original activity")
        val updatedActivity = activityData(activityId, "Updated activity after comment deletion")
        val comment = commentData(commentId)
        val deleteData = comment to updatedActivity

        // Set up initial state with the original activity
        setupInitialState(feed, activities = listOf(originalActivity))

        coEvery { commentsRepository.deleteComment(commentId, hardDelete, any()) } returns
            Result.success(deleteData)

        val result = feed.deleteComment(commentId, hardDelete)

        val updated = originalActivity.copy(text = updatedActivity.text)
        assertEquals(Unit, result.getOrNull())
        assertEquals(listOf(updated), feed.state.activities.value)
        verify {
            stateEventListener.onEvent(StateUpdateEvent.CommentDeleted(FidScope.unknown, comment))
            stateEventListener.onEvent(
                StateUpdateEvent.ActivityUpdated(FidScope.unknown, updatedActivity)
            )
        }
    }

    @Test
    fun `on queryFollowSuggestions, delegate to repository`() = runTest {
        val feed = createFeed()
        val limit = 10
        val suggestions =
            listOf(feedSuggestionData("suggested-1"), feedSuggestionData("suggested-2"))

        coEvery { feedsRepository.queryFollowSuggestions("group", limit) } returns
            Result.success(suggestions)

        val result = feed.queryFollowSuggestions(limit)

        assertEquals(suggestions, result.getOrNull())
    }

    @Test
    fun `on queryFeedMembers, delegate to memberList`() = runTest {
        val feed = createFeed()
        val members = listOf(feedMemberData())

        coEvery { feedsRepository.queryFeedMembers(any(), any(), any()) } returns
            Result.success(PaginationResult(members, PaginationData.EMPTY))

        val result = feed.queryFeedMembers()

        assertEquals(members, result.getOrNull())
        assertEquals(members, feed.state.members.value)
    }

    @Test
    fun `on queryMoreFeedMembers with no pagination, then return empty list`() = runTest {
        val feed = createFeed()
        val limit = 5
        val moreMembers = listOf(feedMemberData())

        coEvery { feedsRepository.queryFeedMembers(any(), any(), any()) } returnsMany
            listOf(
                Result.success(PaginationResult(emptyList(), PaginationData(next = "next"))),
                Result.success(PaginationResult(moreMembers, PaginationData.EMPTY)),
            )

        feed.queryFeedMembers()
        val result = feed.queryMoreFeedMembers(limit)

        assertEquals(moreMembers, result.getOrNull())
        assertEquals(moreMembers, feed.state.members.value)
    }

    @Test
    fun `on updateFeedMembers, delegate to repository and update memberList state`() = runTest {
        val feed = createFeed()
        val request =
            UpdateFeedMembersRequest(
                operation = UpdateFeedMembersRequest.Operation.Upsert,
                members =
                    listOf(
                        FeedMemberRequest(userId = "user1", role = "member"),
                        FeedMemberRequest(userId = "user2", role = "admin"),
                        FeedMemberRequest(userId = "user3"),
                    ),
            )
        val memberUpdates =
            ModelUpdates(
                added = listOf(feedMemberData("user2", role = "admin")),
                removedIds = setOf("user3"),
                updated = listOf(feedMemberData("user1", role = "member")),
            )

        // Set up initial state so members can be updated
        setupInitialState(feed, members = listOf(feedMemberData("user1", role = "admin")))

        coEvery { feedsRepository.updateFeedMembers("group", "id", request) } returns
            Result.success(memberUpdates)

        val result = feed.updateFeedMembers(request)

        val expected =
            listOf(
                feedMemberData(userId = "user1", role = "member"),
                feedMemberData(userId = "user2", role = "admin"),
            )
        assertEquals(memberUpdates, result.getOrNull())
        assertEquals(expected, feed.state.members.value)
    }

    @Test
    fun `on acceptFeedMember, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val member = feedMemberData()

        coEvery { feedsRepository.acceptFeedMember("group", "id") } returns Result.success(member)

        val result = feed.acceptFeedMember()

        assertEquals(member, result.getOrNull())
        verify {
            stateEventListener.onEvent(StateUpdateEvent.FeedMemberUpdated("group:id", member))
        }
    }

    @Test
    fun `on rejectFeedMember, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val member = feedMemberData()

        coEvery { feedsRepository.rejectFeedMember("group", "id") } returns Result.success(member)

        val result = feed.rejectFeedMember()

        assertEquals(member, result.getOrNull())
        verify {
            stateEventListener.onEvent(StateUpdateEvent.FeedMemberUpdated("group:id", member))
        }
    }

    @Test
    fun `on addActivityReaction, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val activityId = "activity-1"
        val request = AddReactionRequest(type = "like")
        val reaction = feedsReactionData(activityId = activityId, type = "like", userId = "user")
        val activity = activityData(activityId)

        // Set up initial state with activity
        setupInitialState(feed, activities = listOf(activity))

        val updatedActivity = activity.copy(text = "Updated activity")
        coEvery { activitiesRepository.addActivityReaction(activityId, request) } returns
            Result.success(reaction to updatedActivity)

        val result = feed.addActivityReaction(activityId, request)

        val expected = updatedActivity.copy(ownReactions = listOf(reaction))
        assertEquals(reaction, result.getOrNull())
        assertEquals(listOf(expected), feed.state.activities.value)
        verify {
            stateEventListener.onEvent(
                ActivityReactionUpserted(FidScope.unknown, updatedActivity, reaction, false)
            )
        }
    }

    @Test
    fun `on deleteActivityReaction, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val activityId = "activity-1"
        val type = "like"
        val reaction = feedsReactionData(activityId = activityId, type = type, userId = "user")

        // Set up initial state with activity that has a reaction
        val activityWithReaction =
            activityData(activityId)
                .copy(
                    ownReactions = listOf(reaction),
                    reactionCount = 1,
                    reactionGroups = mapOf("like" to reactionGroupData(count = 1)),
                )
        setupInitialState(feed, activities = listOf(activityWithReaction))

        val updatedActivity = activityData(activityId, text = "Updated activity")
        coEvery { activitiesRepository.deleteActivityReaction(activityId, type, any()) } returns
            Result.success(reaction to updatedActivity)

        val result = feed.deleteActivityReaction(activityId, type)

        val expected = updatedActivity.copy(ownReactions = emptyList())
        assertEquals(reaction, result.getOrNull())
        assertEquals(listOf(expected), feed.state.activities.value)
        verify {
            stateEventListener.onEvent(
                StateUpdateEvent.ActivityReactionDeleted(
                    FidScope.unknown,
                    updatedActivity,
                    reaction,
                )
            )
        }
    }

    @Test
    fun `on addCommentReaction, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val commentId = "comment-1"
        val request = AddCommentReactionRequest(type = "like")
        val reaction = feedsReactionData()
        val comment = commentData(commentId)

        coEvery { commentsRepository.addCommentReaction(commentId, request) } returns
            Result.success(Pair(reaction, comment))

        val result = feed.addCommentReaction(commentId, request)

        assertEquals(reaction, result.getOrNull())
        verify {
            stateEventListener.onEvent(
                StateUpdateEvent.CommentReactionUpserted(FidScope.unknown, comment, reaction, false)
            )
        }
    }

    @Test
    fun `on deleteCommentReaction, delegate to repository and fire event`() = runTest {
        val feed = createFeed()
        val commentId = "comment-1"
        val type = "like"
        val reaction = feedsReactionData()
        val comment = commentData(commentId)

        coEvery { commentsRepository.deleteCommentReaction(commentId, type, any()) } returns
            Result.success(Pair(reaction, comment))

        val result = feed.deleteCommentReaction(commentId, type)

        assertEquals(reaction, result.getOrNull())
        verify {
            stateEventListener.onEvent(
                StateUpdateEvent.CommentReactionDeleted(FidScope.unknown, comment, reaction)
            )
        }
    }

    @Test
    fun `on createPoll, create poll then add activity with poll`() = runTest {
        val feed = createFeed()
        val pollRequest = CreatePollRequest(name = "Test Poll")
        val activityType = "poll"
        val poll = pollData("poll-1")
        val activity = activityData("activity-1", type = activityType)

        coEvery { pollsRepository.createPoll(pollRequest) } returns Result.success(poll)
        coEvery { activitiesRepository.addActivity(any<FeedAddActivityRequest>()) } returns
            Result.success(activity)

        val result = feed.createPoll(pollRequest, activityType)

        assertEquals(activity, result.getOrNull())
        coVerify { pollsRepository.createPoll(pollRequest) }
        coVerify {
            activitiesRepository.addActivity(
                match<FeedAddActivityRequest> { request ->
                    request.request.pollId == poll.id &&
                        request.request.type == activityType &&
                        request.request.feeds.contains("group:id")
                }
            )
        }
        verify { stateEventListener.onEvent(ActivityAdded(FidScope.unknown, activity)) }
    }

    @Test
    fun `on creation, then register the feed and its member list for a refetch`() {
        val feed = createFeed()

        verify(exactly = 1) { reconnectionRefetchHandler.register(feed) }
        verify(exactly = 1) { reconnectionRefetchHandler.register(ofType<MemberListImpl>()) }
    }

    @Test
    fun `on refetch with nothing loaded, then do nothing`() = runTest {
        val feed = createFeed()

        feed.refetch()

        coVerify(exactly = 0) { feedsRepository.getOrCreateFeed(any()) }
    }

    @Test
    fun `on refetch, then load pages until they cover the loaded activities`() = runTest {
        val query =
            FeedQuery(
                fid = fid,
                activityLimit = 2,
                memberLimit = 5,
                activityIdAround = "activity-1",
            )
        val feed = createFeed(query)
        val member = feedMemberData()
        setupInitialState(
            feed,
            // More than a page of the query's limit, as after loading more
            activities = (1..3).map { activityData("activity-$it") },
            members = listOf(member),
        )
        val firstPage = listOf(activityData("activity-0"), activityData("activity-1"))
        val secondPage = listOf(activityData("activity-2"))
        val refreshedFeed = feedData(name = "Refreshed")
        // The first page starts at the top of the feed and leaves the members out
        val firstQuery = query.copy(activityIdAround = null, memberLimit = 0)
        val secondQuery =
            FeedQuery(
                fid = fid,
                activityLimit = 2,
                activityNext = "cursor",
                followerLimit = 0,
                followingLimit = 0,
                memberLimit = 0,
                // Only the first page watches the feed
                watch = false,
            )
        coEvery { feedsRepository.getOrCreateFeed(firstQuery) } returns
            Result.success(getOrCreateInfo(refreshedFeed, activities = firstPage))
        coEvery { feedsRepository.getOrCreateFeed(secondQuery) } returns
            Result.success(
                getOrCreateInfo(feedData(), activities = secondPage)
                    .copy(pagination = PaginationData(next = "next-cursor"))
            )

        feed.refetch()

        assertEquals(firstPage + secondPage, feed.state.activities.value)
        assertEquals(PaginationData(next = "next-cursor"), feed.state.activitiesPagination)
        assertEquals(refreshedFeed, feed.state.feed.value)
        assertEquals(listOf(member), feed.state.members.value)
    }

    @Test
    fun `on refetch of an aggregated feed, then replace the aggregated activities`() = runTest {
        val feed = createFeed()
        val loaded = aggregatedActivityData(group = "group-1")
        coEvery { feedsRepository.getOrCreateFeed(any()) } returns
            Result.success(
                getOrCreateInfo(feedData()).copy(aggregatedActivities = listOf(loaded, loaded))
            )
        feed.getOrCreate()
        val firstPage = listOf(aggregatedActivityData(group = "group-2"))
        val secondPage = listOf(aggregatedActivityData(group = "group-1"))
        coEvery { feedsRepository.getOrCreateFeed(any()) } returnsMany
            listOf(
                Result.success(getOrCreateInfo(feedData()).copy(aggregatedActivities = firstPage)),
                Result.success(
                    getOrCreateInfo(feedData())
                        .copy(aggregatedActivities = secondPage, pagination = PaginationData())
                ),
            )

        feed.refetch()

        assertEquals(firstPage + secondPage, feed.state.aggregatedActivities.value)
        assertEquals(PaginationData(), feed.state.activitiesPagination)
    }

    @Test
    fun `on refetch with follow requests loaded, then refetch them`() = runTest {
        val feed = createFeed()
        setupInitialState(feed)
        coEvery { feedsRepository.queryFollows(any()) } returns
            Result.success(PaginationResult(listOf(pendingRequest("user:1")), PaginationData()))
        feed.queryFollowRequests()
        val refreshed = listOf(pendingRequest("user:2"))
        coEvery { feedsRepository.queryFollows(any()) } returns
            Result.success(PaginationResult(refreshed, PaginationData()))

        feed.refetch()

        assertEquals(refreshed, feed.state.followRequests.value)
    }

    @Test
    fun `on refetch without follow requests loaded, then do not query them`() = runTest {
        val feed = createFeed()
        setupInitialState(feed)

        feed.refetch()

        coVerify(exactly = 0) { feedsRepository.queryFollows(any()) }
    }

    @Test
    fun `on refetch of a watched feed, then fetch the first page as a rewatch`() = runTest {
        val feed = createFeed(FeedQuery(fid, watch = true))
        setupInitialState(feed, activities = listOf(activityData("activity-1")))

        feed.refetch()

        coVerify(exactly = 1) { feedWatchHandler.rewatch(fid, any()) }
        coVerify { feedsRepository.getOrCreateFeed(FeedQuery(fid, watch = true, memberLimit = 0)) }
    }

    @Test
    fun `on page queries while the feed is watched, then keep watching it`() = runTest {
        val queries = queryPages(createFeed(FeedQuery(fid, watch = true)))

        assertEquals(listOf(true, true, true), queries.map(FeedQuery::watch))
    }

    @Test
    fun `on page queries after the feed stopped being watched, then do not watch it again`() =
        runTest {
            every { feedWatchHandler.isWatching(fid) } returns false

            val queries = queryPages(createFeed(FeedQuery(fid, watch = true)))

            assertEquals(listOf(false, false, false), queries.map(FeedQuery::watch))
        }

    @Test
    fun `on page queries, then send what the first page was ranked with`() = runTest {
        val query =
            FeedQuery(
                fid = fid,
                externalRanking = mapOf("score" to 0.8),
                interestWeights = mapOf("tech" to 1.0),
                overwriteInterestWeights = true,
            )

        val queries = queryPages(createFeed(query))

        assertEquals(List(3) { query.externalRanking }, queries.map(FeedQuery::externalRanking))
        assertEquals(List(3) { query.interestWeights }, queries.map(FeedQuery::interestWeights))
        assertEquals(List(3) { true }, queries.map(FeedQuery::overwriteInterestWeights))
    }

    @Test
    fun `on page queries with watch disabled, then do not watch the feed`() = runTest {
        val queries = queryPages(createFeed(FeedQuery(fid, watch = false)))

        assertEquals(listOf(false, false, false), queries.map(FeedQuery::watch))
    }

    @Test
    fun `on refetch after the feed stopped being watched, then do not watch it again`() = runTest {
        val feed = createFeed(FeedQuery(fid, watch = true, activityLimit = 1))
        // Two pages of the query's limit
        setupInitialState(feed, activities = listOf(activityData("1"), activityData("2")))
        every { feedWatchHandler.isWatching(fid) } returns false
        val queries = mutableListOf<FeedQuery>()
        coEvery { feedsRepository.getOrCreateFeed(capture(queries)) } answers
            {
                val firstPage = queries.last().activityNext == null
                val activity = activityData(if (firstPage) "1" else "2")
                Result.success(
                    getOrCreateInfo(feedData(), activities = listOf(activity))
                        .copy(pagination = PaginationData(next = "cursor".takeIf { firstPage }))
                )
            }

        feed.refetch()

        coVerify(exactly = 0) { feedWatchHandler.rewatch(any(), any()) }
        assertEquals(listOf(null, "cursor"), queries.map(FeedQuery::activityNext))
        assertEquals(listOf(false, false), queries.map(FeedQuery::watch))
    }

    @Test
    fun `on rewatchedFeed, then return the feed only when it is watched and loaded`() = runTest {
        val notLoaded = createFeed(FeedQuery(fid, watch = true))
        val notWatched = createFeed(FeedQuery(fid, watch = false))
        val watched = createFeed(FeedQuery(fid, watch = true))
        setupInitialState(notWatched)
        setupInitialState(watched)

        assertNull(notLoaded.rewatchedFeed)
        assertNull(notWatched.rewatchedFeed)
        assertEquals(fid, watched.rewatchedFeed)
    }

    @Test
    fun `on refetch when a page fails, then throw and keep the loaded activities`() = runTest {
        val feed = createFeed()
        val loaded = listOf(activityData("activity-1"))
        setupInitialState(feed, activities = loaded)
        val error = IllegalStateException("failed")
        coEvery { feedsRepository.getOrCreateFeed(any()) } returns Result.failure(error)

        val result = runCatching { feed.refetch() }

        assertEquals(error, result.exceptionOrNull())
        assertEquals(loaded, feed.state.activities.value)
    }

    @Test
    fun `on refetch after loading around an activity, then refetch around it on both sides`() =
        runTest {
            val query = FeedQuery(fid, activityLimit = 3, memberLimit = 5, watch = true)
            val feed = createFeed(query)
            loadAroundActivity5(feed)
            val refreshedFeed = feedData(name = "Refreshed")
            // The first page stays around the activity and leaves the members out
            val aroundQuery = query.copy(activityIdAround = "5", memberLimit = 0)
            // Only the first page watches the feed
            val pageQuery =
                FeedQuery(
                    fid = fid,
                    activityLimit = 3,
                    followerLimit = 0,
                    followingLimit = 0,
                    memberLimit = 0,
                    watch = false,
                )
            coEvery { feedsRepository.getOrCreateFeed(any()) } returns
                Result.failure(IllegalStateException("unexpected query"))
            coEvery { feedsRepository.getOrCreateFeed(aroundQuery) } returns
                activitiesPage("6", "5", "4", next = "n1", previous = "p1", feed = refreshedFeed)
            coEvery {
                feedsRepository.getOrCreateFeed(pageQuery.copy(activityPrevious = "p1"))
            } returns activitiesPage("9", "8", previous = "p2")
            coEvery { feedsRepository.getOrCreateFeed(pageQuery.copy(activityNext = "n1")) } returns
                activitiesPage("3", "2", next = "n2")

            feed.refetch()

            assertEquals(listOf("9", "8", "6", "5", "4", "3", "2"), loadedIds(feed))
            assertEquals(
                PaginationData(next = "n2", previous = "p2"),
                feed.state.activitiesPagination,
            )
            assertEquals(refreshedFeed, feed.state.feed.value)
            coVerify(exactly = 1) { feedWatchHandler.rewatch(fid, any()) }
        }

    @Test
    fun `on refetch around an activity with one side running out, then stop that side`() = runTest {
        val feed = createFeed(FeedQuery(fid, activityLimit = 3))
        loadAroundActivity5(feed)
        val queries = mutableListOf<FeedQuery>()
        coEvery { feedsRepository.getOrCreateFeed(capture(queries)) } answers
            {
                val query = queries.last()
                when {
                    query.activityIdAround != null ->
                        activitiesPage("6", "5", "4", next = "n1", previous = "p1")
                    // The top of the feed, with fewer activities than were loaded
                    query.activityPrevious != null -> activitiesPage("7")
                    else -> activitiesPage("3", next = "n2")
                }
            }

        feed.refetch()

        assertEquals(listOf("7", "6", "5", "4", "3"), loadedIds(feed))
        assertEquals(PaginationData(next = "n2"), feed.state.activitiesPagination)
        assertEquals(listOf("5", null, null), queries.map(FeedQuery::activityIdAround))
        assertEquals(listOf(null, "p1", null), queries.map(FeedQuery::activityPrevious))
        assertEquals(listOf(null, null, "n1"), queries.map(FeedQuery::activityNext))
    }

    @Test
    fun `on refetch around an activity that is gone, then refetch from the top of the feed`() =
        runTest {
            val query = FeedQuery(fid, activityLimit = 3, watch = true)
            val feed = createFeed(query)
            loadAroundActivity5(feed)
            val notFound =
                StreamEndpointException(
                    apiError = StreamEndpointErrorData(code = 16, statusCode = 404)
                )
            val aroundQuery = query.copy(activityIdAround = "5", memberLimit = 0)
            coEvery { feedsRepository.getOrCreateFeed(any()) } returns
                Result.failure(IllegalStateException("unexpected query"))
            coEvery { feedsRepository.getOrCreateFeed(aroundQuery) } returns
                Result.failure(notFound)
            coEvery { feedsRepository.getOrCreateFeed(query.copy(memberLimit = 0)) } returns
                activitiesPage("9", "8")

            feed.refetch()
            // The activity is not remembered anymore
            feed.refetch()

            assertEquals(listOf("9", "8"), loadedIds(feed))
            assertEquals(false, feed.state.canLoadPreviousActivities)
            coVerify(exactly = 1) { feedsRepository.getOrCreateFeed(aroundQuery) }
            // The fallback is part of the same rewatch
            coVerify(exactly = 2) { feedWatchHandler.rewatch(fid, any()) }
        }

    @Test
    fun `on refetch around an activity when the request fails, then throw and keep the state`() =
        runTest {
            val feed = createFeed(FeedQuery(fid, activityLimit = 3))
            loadAroundActivity5(feed)
            val loaded = loadedIds(feed)
            val error = IllegalStateException("failed")
            val queries = mutableListOf<FeedQuery>()
            coEvery { feedsRepository.getOrCreateFeed(capture(queries)) } returns
                Result.failure(error)

            val result = runCatching { feed.refetch() }

            assertEquals(error, result.exceptionOrNull())
            assertEquals(loaded, loadedIds(feed))
            // No fallback to the top of the feed
            assertEquals(listOf<String?>("5"), queries.map(FeedQuery::activityIdAround))
        }

    @Test
    fun `on refetch after getOrCreate follows loading around, then refetch from the top`() =
        runTest {
            val feed = createFeed(FeedQuery(fid, activityLimit = 3))
            loadAroundActivity5(feed)
            // Loaded from the top again, with the activity still loaded
            coEvery { feedsRepository.getOrCreateFeed(any()) } returns
                activitiesPage("6", "5", next = "next", previous = "previous")
            feed.getOrCreate()
            val queries = mutableListOf<FeedQuery>()
            coEvery { feedsRepository.getOrCreateFeed(capture(queries)) } returns
                activitiesPage("7", "6")

            feed.refetch()

            assertEquals(listOf("7", "6"), loadedIds(feed))
            assertEquals(listOf<String?>(null), queries.map(FeedQuery::activityIdAround))
        }

    @Test
    fun `on refetch with the page around an activity at the top, then refetch from the top`() =
        runTest {
            val feed = createFeed(FeedQuery(fid, activityLimit = 3))
            setupInitialState(feed)
            // The activity is close to the top: there is no previous page
            coEvery { feedsRepository.getOrCreateFeed(any()) } returns
                activitiesPage("6", "5", next = "next")
            feed.queryActivitiesAround("5")
            val queries = mutableListOf<FeedQuery>()
            coEvery { feedsRepository.getOrCreateFeed(capture(queries)) } returns
                activitiesPage("7", "6")

            feed.refetch()

            assertEquals(listOf("7", "6"), loadedIds(feed))
            assertEquals(listOf<String?>(null), queries.map(FeedQuery::activityIdAround))
        }

    /** Loads `8, 7, 6, 5, 4, 3` around the activity `5`, with a page on both ends. */
    private suspend fun loadAroundActivity5(feed: FeedImpl) {
        setupInitialState(feed)
        coEvery { feedsRepository.getOrCreateFeed(any()) } returns
            activitiesPage("6", "5", "4", "3", next = "next", previous = "previous")
        feed.queryActivitiesAround("5")
        coEvery { feedsRepository.getOrCreateFeed(any()) } returns
            activitiesPage("8", "7", previous = "previous-2")
        feed.queryPreviousActivities()
        assertEquals(listOf("8", "7", "6", "5", "4", "3"), loadedIds(feed))
    }

    private fun loadedIds(feed: FeedImpl) = feed.state.activities.value.map(ActivityData::id)

    /** Loads the next page, the previous page and a page around an activity. */
    private suspend fun queryPages(feed: FeedImpl): List<FeedQuery> {
        setupInitialState(feed, activities = listOf(activityData("1")))
        val queries = mutableListOf<FeedQuery>()
        coEvery { feedsRepository.getOrCreateFeed(capture(queries)) } returns
            activitiesPage("2", next = "next", previous = "previous")

        feed.queryActivitiesAround("2")
        feed.queryMoreActivities()
        feed.queryPreviousActivities()

        return queries
    }

    private fun activitiesPage(
        vararg ids: String,
        next: String? = null,
        previous: String? = null,
        feed: FeedData = feedData(),
    ): Result<GetOrCreateInfo> =
        Result.success(
            getOrCreateInfo(feed, activities = ids.map { activityData(it) })
                .copy(pagination = PaginationData(next = next, previous = previous))
        )

    private fun createFeed(query: FeedQuery = FeedQuery(fid)) =
        FeedImpl(
            query = query,
            currentUserId = "user",
            onNewActivity = ::defaultOnNewActivity,
            activitiesRepository = activitiesRepository,
            bookmarksRepository = bookmarksRepository,
            commentsRepository = commentsRepository,
            feedsRepository = feedsRepository,
            pollsRepository = pollsRepository,
            feedOwnValuesRepository = feedOwnValuesRepository,
            subscriptionManager = TestSubscriptionManager(stateEventListener),
            feedWatchHandler = feedWatchHandler,
            reconnectionRefetchHandler = reconnectionRefetchHandler,
        )

    private fun pendingRequest(source: String, createdAt: Long = 1000) =
        followData(
            sourceFid = source,
            targetFid = "group:id",
            createdAt = createdAt,
            status = FollowStatus.Pending,
        )

    private suspend fun setupFollowRequests(
        feed: FeedImpl,
        requests: List<FollowData>,
        next: String? = null,
    ) {
        coEvery { feedsRepository.queryFollows(any()) } returns
            Result.success(PaginationResult(requests, PaginationData(next = next)))
        feed.queryFollowRequests()
    }

    private fun getOrCreateInfo(
        testFeedData: FeedData,
        activities: List<ActivityData> = emptyList(),
        followers: List<FollowData> = emptyList(),
        following: List<FollowData> = emptyList(),
        members: List<FeedMemberData> = emptyList(),
    ): GetOrCreateInfo {
        val paginationData = PaginationData(next = "cursor")

        return GetOrCreateInfo(
            pagination = paginationData,
            activities = activities,
            aggregatedActivities = emptyList(),
            feed = testFeedData,
            followers = followers,
            following = following,
            members = PaginationResult(models = members, pagination = paginationData),
            pinnedActivities = emptyList(),
            notificationStatus = null,
        )
    }

    private suspend fun setupInitialState(
        feed: FeedImpl,
        feedData: FeedData = feedData(),
        activities: List<ActivityData> = emptyList(),
        members: List<FeedMemberData> = emptyList(),
        followers: List<FollowData> = emptyList(),
        following: List<FollowData> = emptyList(),
    ) {
        val feedInfo = getOrCreateInfo(feedData, activities, followers, following, members)
        coEvery { feedsRepository.getOrCreateFeed(any()) } returns Result.success(feedInfo)
        feed.getOrCreate()
    }
}
