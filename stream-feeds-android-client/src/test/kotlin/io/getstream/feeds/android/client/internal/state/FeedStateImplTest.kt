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
import io.getstream.feeds.android.client.api.model.ActivityPinData
import io.getstream.feeds.android.client.api.model.AggregatedActivityData
import io.getstream.feeds.android.client.api.model.FeedData
import io.getstream.feeds.android.client.api.model.FeedId
import io.getstream.feeds.android.client.api.model.FollowData
import io.getstream.feeds.android.client.api.model.FollowStatus
import io.getstream.feeds.android.client.api.model.ModelUpdates
import io.getstream.feeds.android.client.api.model.PaginationData
import io.getstream.feeds.android.client.api.model.PollData
import io.getstream.feeds.android.client.api.model.PollVoteData
import io.getstream.feeds.android.client.api.state.InsertionAction
import io.getstream.feeds.android.client.api.state.query.FeedQuery
import io.getstream.feeds.android.client.internal.model.FeedOwnValues
import io.getstream.feeds.android.client.internal.model.PaginationResult
import io.getstream.feeds.android.client.internal.repository.GetOrCreateInfo
import io.getstream.feeds.android.client.internal.test.TestData.activityData
import io.getstream.feeds.android.client.internal.test.TestData.activityPin
import io.getstream.feeds.android.client.internal.test.TestData.aggregatedActivityData
import io.getstream.feeds.android.client.internal.test.TestData.bookmarkData
import io.getstream.feeds.android.client.internal.test.TestData.bookmarkFolderData
import io.getstream.feeds.android.client.internal.test.TestData.commentData
import io.getstream.feeds.android.client.internal.test.TestData.feedData
import io.getstream.feeds.android.client.internal.test.TestData.feedMemberData
import io.getstream.feeds.android.client.internal.test.TestData.feedsReactionData
import io.getstream.feeds.android.client.internal.test.TestData.followData
import io.getstream.feeds.android.client.internal.test.TestData.pollData
import io.getstream.feeds.android.client.internal.test.TestData.pollVoteData
import io.getstream.feeds.android.network.models.FeedOwnCapability
import io.getstream.feeds.android.network.models.NotificationStatusResponse
import io.mockk.mockk
import java.util.Date
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class FeedStateImplTest {
    private val currentUserId = "user-1"
    private val feedId = FeedId("user:test")
    private val feedQuery = FeedQuery(fid = feedId)
    private val mockMemberListState: MemberListMutableState = mockk(relaxed = true)
    private val feedState = FeedStateImpl(feedQuery, currentUserId, mockMemberListState)

    @Test
    fun `on initial state, then return empty state`() = runTest {
        assertEquals(emptyList<ActivityData>(), feedState.activities.value)
        assertEquals(emptyList<FollowData>(), feedState.followers.value)
        assertEquals(emptyList<FollowData>(), feedState.following.value)
        assertEquals(emptyList<FollowData>(), feedState.followRequests.value)
        assertNull(feedState.feed.value)
        assertNull(feedState.activitiesPagination)
    }

    @Test
    fun `on queryFeed, then update all state`() = runTest {
        val activities = listOf(activityData(), activityData("activity-2"))
        val feed = feedData()
        val followers = listOf(followData())
        val following = listOf(followData("user-2", "user-3"))

        val result =
            createGetOrCreateInfo(
                activities = activities,
                feed = feed,
                followers = followers,
                following = following,
            )

        feedState.onQueryFeed(result)

        assertEquals(activities, feedState.activities.value)
        assertEquals(feed, feedState.feed.value)
        assertEquals(followers, feedState.followers.value)
        assertEquals(following, feedState.following.value)
        assertEquals("next-cursor", feedState.activitiesPagination?.next)
    }

    @Test
    fun `on queryMoreActivities, merge with new activities and aggregated activities`() = runTest {
        val initialActivities = listOf(activityData("activity-1"))
        val initialAggregated =
            listOf(
                aggregatedActivityData(
                    group = "group-1",
                    activities = listOf(activityData("activity-1")),
                    activityCount = 1,
                )
            )
        setupInitialState(activities = initialActivities, aggregatedActivities = initialAggregated)

        val newActivities = listOf(activityData("activity-2"), activityData("activity-3"))
        val newAggregated =
            listOf(
                aggregatedActivityData(
                    group = "group-2",
                    activities = listOf(activityData("activity-2")),
                ),
                aggregatedActivityData(
                    group = "group-3",
                    activities = listOf(activityData("activity-3")),
                ),
            )
        val newPagination = PaginationData(next = "next-cursor-2", previous = null)

        feedState.onQueryMoreActivities(
            activities = newActivities,
            aggregatedActivities = newAggregated,
            pagination = newPagination,
        )

        assertEquals(newPagination, feedState.activitiesPagination)
        assertEquals(initialActivities + newActivities, feedState.activities.value)
        assertEquals((initialAggregated + newAggregated), feedState.aggregatedActivities.value)
    }

    @Test
    fun `on onQueryMoreActivities, then keep the previous cursor`() = runTest {
        setupInitialState()
        feedState.onQueryActivitiesAround(
            activities = listOf(activityData("activity-5")),
            aggregatedActivities = emptyList(),
            pagination = PaginationData(next = "next-1", previous = "previous-1"),
        )

        feedState.onQueryMoreActivities(
            activities = listOf(activityData("activity-4")),
            aggregatedActivities = emptyList(),
            pagination = PaginationData(next = "next-2", previous = "back-to-loaded"),
        )

        assertEquals(
            PaginationData(next = "next-2", previous = "previous-1"),
            feedState.activitiesPagination,
        )
    }

    @Test
    fun `on onQueryPreviousActivities, then prepend the page and keep the next cursor`() = runTest {
        val loaded = listOf(activityData("activity-5"), activityData("activity-4"))
        feedState.onQueryActivitiesAround(
            activities = loaded,
            aggregatedActivities = emptyList(),
            pagination = PaginationData(next = "next-1", previous = "previous-1"),
        )
        val overlap = activityData("activity-5", text = "Fresher copy")
        val previousPage = listOf(activityData("activity-7"), activityData("activity-6"), overlap)

        feedState.onQueryPreviousActivities(
            activities = previousPage,
            aggregatedActivities = emptyList(),
            pagination = PaginationData(next = "forward-to-loaded", previous = null),
        )

        assertEquals(previousPage + activityData("activity-4"), feedState.activities.value)
        assertEquals(
            PaginationData(next = "next-1", previous = null),
            feedState.activitiesPagination,
        )
        assertFalse(feedState.canLoadPreviousActivities)
    }

    @Test
    fun `on onQueryActivitiesAround, then replace the activities and the pagination`() = runTest {
        setupInitialState(activities = listOf(activityData("activity-9")))
        val page = listOf(activityData("activity-5"), activityData("activity-4"))
        val pagination = PaginationData(next = "next-1", previous = "previous-1")

        feedState.onQueryActivitiesAround(page, emptyList(), pagination)

        assertEquals(page, feedState.activities.value)
        assertEquals(pagination, feedState.activitiesPagination)
        assertTrue(feedState.canLoadPreviousActivities)
        assertTrue(feedState.canLoadMoreActivities)
    }

    @Test
    fun `on onActivityAdded to the start with previous pages left, then leave it out`() = runTest {
        val loaded = activityData("activity-5")
        feedState.onQueryActivitiesAround(
            activities = listOf(loaded),
            aggregatedActivities = emptyList(),
            pagination = PaginationData(next = null, previous = "previous-1"),
        )

        feedState.onActivityAdded(activityData("activity-9"), InsertionAction.AddToStart)
        assertEquals(listOf(loaded), feedState.activities.value)

        // An activity that is already loaded is still updated
        val updated = activityData("activity-5", text = "Updated")
        feedState.onActivityAdded(updated, InsertionAction.AddToStart)
        assertEquals("Updated", feedState.activities.value.single().text)
    }

    @Test
    fun `on onActivityRestored newer than the loaded page with previous pages left, then leave it out`() =
        runTest {
            val loaded = activityData("activity-5", createdAt = 5000)
            feedState.onQueryActivitiesAround(
                activities = listOf(loaded),
                aggregatedActivities = emptyList(),
                pagination = PaginationData(next = null, previous = "previous-1"),
            )

            feedState.onActivityRestored(activityData("activity-9", createdAt = 9000))
            assertEquals(listOf(loaded), feedState.activities.value)

            // One that belongs inside the loaded range is still inserted
            val older = activityData("activity-1", createdAt = 1000)
            feedState.onActivityRestored(older)
            assertEquals(listOf(loaded, older), feedState.activities.value)
        }

    @Test
    fun `on onActivityAdded with Ignore action, then ignore activity`() = runTest {
        val initialActivity = activityData()
        setupInitialState(listOf(initialActivity))

        val newActivity = activityData("activity-2")
        feedState.onActivityAdded(newActivity, InsertionAction.Ignore)

        assertEquals(listOf(initialActivity), feedState.activities.value)
    }

    @Test
    fun `on onActivityAdded with AddToStart action, then prepend activity`() = runTest {
        val initialActivity = activityData()
        setupInitialState(listOf(initialActivity))

        val newActivity = activityData("activity-2")
        feedState.onActivityAdded(newActivity, InsertionAction.AddToStart)

        assertEquals(listOf(newActivity, initialActivity), feedState.activities.value)
    }

    @Test
    fun `on onActivityAdded with AddToEnd action, then append activity`() = runTest {
        val initialActivity = activityData()
        setupInitialState(listOf(initialActivity))

        val newActivity = activityData("activity-2")
        feedState.onActivityAdded(newActivity, InsertionAction.AddToEnd)

        assertEquals(listOf(initialActivity, newActivity), feedState.activities.value)
    }

    @Test
    fun `on onActivityAdded for existing activity, then update activity`() = runTest {
        val initialActivity = activityData("activity-1", currentFeed = feedData("feed-1"))
        setupInitialState(listOf(initialActivity))

        val updatedActivity =
            activityData(
                "activity-1",
                text = "Updated activity",
                currentFeed = null,
                feeds = listOf(FeedId("feed-1"), FeedId("feed-2")),
            )
        feedState.onActivityAdded(updatedActivity, InsertionAction.AddToStart)

        val expected = updatedActivity.copy(currentFeed = initialActivity.currentFeed)
        assertEquals(listOf(expected), feedState.activities.value)
    }

    @Test
    fun `on onActivityUpdated, then update activity`() = runTest {
        val initialActivity = activityData("activity-1")
        val activityPin = activityPin(initialActivity)
        setupInitialState(listOf(initialActivity), listOf(activityPin))

        val updatedActivity = activityData("activity-1", text = "Updated activity")
        feedState.onActivityUpdated(updatedActivity)

        assertEquals(listOf(updatedActivity), feedState.activities.value)
        val expectedPinnedActivity = activityPin.copy(activity = updatedActivity)
        assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
    }

    @Test
    fun `on onActivityUpdated, then preserve own properties in activity`() = runTest {
        val initialBookmark = bookmarkData("activity-1", currentUserId)
        val initialReaction = feedsReactionData("activity-1", "like", currentUserId)
        val ownVote = pollVoteData("vote-1", "poll-1", "option-1", currentUserId)
        val initialPoll = pollData("poll-1", "Test Poll", ownVotes = listOf(ownVote))
        val initialCapabilities = setOf(FeedOwnCapability.ReadFeed, FeedOwnCapability.AddActivity)
        val initialFeed =
            feedData(id = "1", groupId = "user", ownCapabilities = initialCapabilities)
        val initialActivity =
            activityData(
                "activity-1",
                text = "Original",
                poll = initialPoll,
                ownBookmarks = listOf(initialBookmark),
                ownReactions = listOf(initialReaction),
                currentFeed = initialFeed,
            )
        setupInitialState(listOf(initialActivity))

        // Backend sends update with empty "own" properties
        val updatedPoll = pollData("poll-1", "Updated Poll", ownVotes = emptyList())
        val updatedFeed = feedData(id = "1", groupId = "user", ownCapabilities = emptySet())
        val updatedActivity =
            activityData(
                "activity-1",
                text = "Updated",
                poll = updatedPoll,
                ownBookmarks = emptyList(),
                ownReactions = emptyList(),
                currentFeed = updatedFeed,
            )
        feedState.onActivityUpdated(updatedActivity)

        // Verify all "own" properties are preserved
        val expectedPoll = updatedPoll.copy(ownVotes = listOf(ownVote))
        val expectedFeed = updatedFeed.copy(ownCapabilities = initialCapabilities)
        val expectedActivity =
            updatedActivity.copy(
                poll = expectedPoll,
                ownBookmarks = listOf(initialBookmark),
                ownReactions = listOf(initialReaction),
                currentFeed = expectedFeed,
            )
        assertEquals(listOf(expectedActivity), feedState.activities.value)
    }

    @Test
    fun `on onActivityUpdated with new poll in feed, then set new poll`() = runTest {
        val initialActivity = activityData("activity-1", text = "Original", poll = null)
        setupInitialState(listOf(initialActivity))

        val newPoll = pollData("poll-1", "New Poll")
        val updatedActivity = activityData("activity-1", text = "Updated", poll = newPoll)
        feedState.onActivityUpdated(updatedActivity)

        assertEquals(listOf(updatedActivity), feedState.activities.value)
    }

    @Test
    fun `on onActivityRemoved, then remove activity`() = runTest {
        val initialActivities = listOf(activityData("activity-1"), activityData("activity-2"))
        setupInitialState(initialActivities)

        feedState.onActivityRemoved("activity-1")

        val activities = feedState.activities.value
        assertEquals(initialActivities.drop(1), activities)
    }

    @Test
    fun `on onBookmarkUpserted, then add bookmark to activity`() = runTest {
        val initialActivity = activityData("activity-1")
        val activityPin = activityPin(initialActivity)
        setupInitialState(listOf(initialActivity), listOf(activityPin))

        val bookmark = bookmarkData("activity-1", currentUserId)
        feedState.onBookmarkUpserted(bookmark)

        val expected = bookmark.activity.copy(ownBookmarks = listOf(bookmark))
        assertEquals(listOf(expected), feedState.activities.value)
        val expectedPinnedActivity = activityPin.copy(activity = expected)
        assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
    }

    @Test
    fun `on onBookmarkRemoved, then remove bookmark from activity`() = runTest {
        val initialActivity = activityData("activity-1")
        val activityPin = activityPin(initialActivity)
        setupInitialState(listOf(initialActivity), listOf(activityPin))

        val bookmark = bookmarkData("activity-1", currentUserId)
        feedState.onBookmarkUpserted(bookmark)
        feedState.onBookmarkRemoved(bookmark)

        val activityWithoutBookmark = feedState.activities.value.find { it.id == "activity-1" }
        assertEquals(0, activityWithoutBookmark?.bookmarkCount)
        val pinnedActivityWithoutBookmark =
            feedState.pinnedActivities.value.find { it.activity.id == "activity-1" }
        assertEquals(0, pinnedActivityWithoutBookmark?.activity?.bookmarkCount)
    }

    @Test
    fun `on onActivityRestored, then insert the activity by creation date`() = runTest {
        val newest = activityData("activity-3", createdAt = 3000)
        val oldest = activityData("activity-1", createdAt = 1000)
        setupInitialState(listOf(newest, oldest))
        val restored = activityData("activity-2", createdAt = 2000)

        feedState.onActivityRestored(restored)

        assertEquals(listOf(newest, restored, oldest), feedState.activities.value)
    }

    @Test
    fun `on onActivityRestored as old as the oldest loaded activity, then insert it`() = runTest {
        val newest = activityData("activity-3", createdAt = 3000)
        val oldest = activityData("activity-2", createdAt = 2000)
        setupInitialState(listOf(newest, oldest))
        val restored = activityData("activity-1", createdAt = 2000)

        feedState.onActivityRestored(restored)

        assertEquals(listOf(newest, restored, oldest), feedState.activities.value)
    }

    @Test
    fun `on onActivityRestored older than the loaded page, then append only on the last page`() =
        runTest {
            val loaded = activityData("activity-2", createdAt = 2000)
            val restored = activityData("activity-1", createdAt = 1000)

            setupInitialState(listOf(loaded))
            feedState.onActivityRestored(restored)
            assertEquals(listOf(loaded), feedState.activities.value)

            feedState.onQueryMoreActivities(emptyList(), emptyList(), PaginationData())
            feedState.onActivityRestored(restored)
            assertEquals(listOf(loaded, restored), feedState.activities.value)
        }

    @Test
    fun `on onActivityRestored for a loaded activity, then update it in place`() = runTest {
        val first = activityData("activity-2", createdAt = 2000)
        val second = activityData("activity-1", createdAt = 1000)
        setupInitialState(listOf(first, second))

        feedState.onActivityRestored(second.copy(text = "Restored"))

        assertEquals(listOf(first, second.copy(text = "Restored")), feedState.activities.value)
    }

    @Test
    fun `on onBookmarkFolderRemoved, then remove the folder's own bookmarks`() = runTest {
        val inFolder = bookmarkData("activity-1", currentUserId, bookmarkFolderData("folder-1"))
        val inOtherFolder =
            bookmarkData("activity-1", currentUserId, bookmarkFolderData("folder-2"))
        val activity =
            activityData("activity-1", ownBookmarks = listOf(inFolder, inOtherFolder))
                .copy(bookmarkCount = 3)
        val untouched = activityData("activity-2")
        setupInitialState(listOf(activity, untouched), listOf(activityPin(activity)))

        feedState.onBookmarkFolderRemoved("folder-1")

        val expected = activity.copy(ownBookmarks = listOf(inOtherFolder), bookmarkCount = 2)
        assertEquals(listOf(expected, untouched), feedState.activities.value)
        assertEquals(expected, feedState.pinnedActivities.value.single().activity)
    }

    @Test
    fun `on onCommentAdded, then add comment to activity`() = runTest {
        val initialActivity = activityData("activity-1")
        val activityPin = activityPin(initialActivity)
        setupInitialState(listOf(initialActivity), listOf(activityPin))

        val comment = commentData("comment-1", objectId = "activity-1")
        feedState.onCommentUpserted(comment)

        val activityWithComment = feedState.activities.value.find { it.id == "activity-1" }
        assertEquals(1, activityWithComment?.commentCount)
        val pinnedActivityWithComment =
            feedState.pinnedActivities.value.find { it.activity.id == "activity-1" }
        assertEquals(1, pinnedActivityWithComment?.activity?.commentCount)
    }

    @Test
    fun `on onCommentUpserted, then keep the own reactions of the existing comment`() = runTest {
        val reaction = feedsReactionData("comment-1")
        val original =
            commentData("comment-1", objectId = "activity-1", ownReactions = listOf(reaction))
        val initialActivity = activityData("activity-1", comments = listOf(original))
        setupInitialState(listOf(initialActivity), listOf(activityPin(initialActivity)))

        val updated = commentData("comment-1", text = "Updated", objectId = "activity-1")
        feedState.onCommentUpserted(updated)

        val expected = listOf(updated.copy(ownReactions = listOf(reaction)))
        assertEquals(expected, feedState.activities.value.single().comments)
        assertEquals(expected, feedState.pinnedActivities.value.single().activity.comments)
    }

    @Test
    fun `on setComment, then replace the own reactions of the existing comment`() = runTest {
        val original =
            commentData(
                "comment-1",
                objectId = "activity-1",
                ownReactions = listOf(feedsReactionData("comment-1")),
            )
        val initialActivity = activityData("activity-1", comments = listOf(original))
        setupInitialState(listOf(initialActivity), listOf(activityPin(initialActivity)))

        val fetched = commentData("comment-1", text = "Fetched", objectId = "activity-1")
        feedState.setComment(fetched)

        assertEquals(listOf(fetched), feedState.activities.value.single().comments)
        assertEquals(listOf(fetched), feedState.pinnedActivities.value.single().activity.comments)
    }

    @Test
    fun `on onCommentRemoved, then remove comment from activity`() = runTest {
        val initialActivity = activityData("activity-1")
        val activityPin = activityPin(initialActivity)
        setupInitialState(listOf(initialActivity), listOf(activityPin))

        val comment = commentData("comment-1", objectId = "activity-1")
        feedState.onCommentUpserted(comment)
        feedState.onCommentRemoved(comment)

        val activityWithoutComment = feedState.activities.value.find { it.id == "activity-1" }
        assertEquals(0, activityWithoutComment?.commentCount)
        val pinnedActivityWithoutComment =
            feedState.pinnedActivities.value.find { it.activity.id == "activity-1" }
        assertEquals(0, pinnedActivityWithoutComment?.activity?.commentCount)
    }

    @Test
    fun `on onCommentReactionRemoved, then remove comment reaction from activity`() = runTest {
        val reaction = feedsReactionData(commentId = "comment-1")
        val comment =
            commentData("comment-1", objectId = "activity-1", ownReactions = listOf(reaction))
        val activity = activityData("activity-1").copy(comments = listOf(comment))
        val activityPin = activityPin(activity)
        setupInitialState(listOf(activity), listOf(activityPin))

        val updatedComment = commentData("comment-1", objectId = "activity-1", text = "Updated")
        feedState.onCommentReactionUpserted(updatedComment, reaction, enforceUnique = false)
        feedState.onCommentReactionRemoved(updatedComment, reaction)

        val expectedActivity =
            activity.copy(comments = listOf(updatedComment.copy(ownReactions = emptyList())))
        assertEquals(listOf(expectedActivity), feedState.activities.value)
        val expectedPinnedActivity = activityPin.copy(activity = expectedActivity)
        assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
    }

    @Test
    fun `on onCommentReactionUpserted, then upsert comment reaction in activity`() = runTest {
        val comment = commentData("comment-1", objectId = "activity-1")
        val activity = activityData("activity-1").copy(comments = listOf(comment))
        val activityPin = activityPin(activity)
        setupInitialState(listOf(activity), listOf(activityPin))

        val reaction = feedsReactionData(commentId = "comment-1")
        val updatedComment = commentData("comment-1", objectId = "activity-1", text = "Updated")
        feedState.onCommentReactionUpserted(updatedComment, reaction, enforceUnique = false)

        val expectedActivity =
            activity.copy(comments = listOf(updatedComment.copy(ownReactions = listOf(reaction))))
        assertEquals(listOf(expectedActivity), feedState.activities.value)
        val expectedPinnedActivity = activityPin.copy(activity = expectedActivity)
        assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
    }

    @Test
    fun `on onCommentReactionUpserted with enforceUnique true, then replace all existing user reactions with single new one`() =
        runTest {
            val existingReactions =
                listOf(
                    feedsReactionData(
                        commentId = "comment-1",
                        type = "like",
                        userId = currentUserId,
                    ),
                    feedsReactionData(
                        commentId = "comment-1",
                        type = "heart",
                        userId = currentUserId,
                    ),
                )

            val comment =
                commentData("comment-1", objectId = "activity-1", ownReactions = existingReactions)
            val activity = activityData("activity-1").copy(comments = listOf(comment))
            val activityPin = activityPin(activity)
            setupInitialState(listOf(activity), listOf(activityPin))

            val newReaction =
                feedsReactionData(commentId = "comment-1", type = "smile", userId = currentUserId)
            val updatedComment =
                commentData("comment-1", objectId = "activity-1", ownReactions = existingReactions)

            feedState.onCommentReactionUpserted(updatedComment, newReaction, enforceUnique = true)

            val expectedActivity =
                activity.copy(
                    comments = listOf(updatedComment.copy(ownReactions = listOf(newReaction)))
                )
            assertEquals(listOf(expectedActivity), feedState.activities.value)
            val expectedPinnedActivity = activityPin.copy(activity = expectedActivity)
            assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
        }

    @Test
    fun `on onReactionUpserted, then add reaction to activity`() = runTest {
        val activity = activityData("activity-1")
        val activityPin = activityPin(activity)
        setupInitialState(listOf(activity), listOf(activityPin))

        val reaction = feedsReactionData("activity-1", currentUserId)
        val updatedActivity = activityData("activity-1", text = "Updated activity")
        feedState.onReactionUpserted(reaction, updatedActivity, enforceUnique = false)

        val expected = updatedActivity.copy(ownReactions = listOf(reaction))
        assertEquals(listOf(expected), feedState.activities.value)
        val expectedPinnedActivity = activityPin.copy(activity = expected)
        assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
    }

    @Test
    fun `on onReactionRemoved, then remove reaction from activity`() = runTest {
        val reaction = feedsReactionData("activity-1", currentUserId)
        val activity = activityData("activity-1", ownReactions = listOf(reaction))
        val activityPin = activityPin(activity)
        setupInitialState(listOf(activity), listOf(activityPin))

        val updatedActivity = activityData("activity-1", text = "Updated activity")
        feedState.onReactionRemoved(reaction, updatedActivity)

        val expected = updatedActivity.copy(ownReactions = emptyList())
        assertEquals(listOf(expected), feedState.activities.value)
        val expectedPinnedActivity = activityPin.copy(activity = expected)
        assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
    }

    @Test
    fun `on onFeedUpdated, then update feed`() = runTest {
        val initialFeed = feedData()
        setupInitialState(emptyList(), feed = initialFeed)

        val updatedFeed = feedData("feed-1", "user", "Updated Feed")
        feedState.onFeedUpdated(updatedFeed)

        assertEquals(updatedFeed, feedState.feed.value)
    }

    @Test
    fun `on onFeedDeleted, then clear all state`() = runTest {
        val activity = activityData()
        val notificationStatus = NotificationStatusResponse(unread = 5, unseen = 3)
        setupInitialState(
            activities = listOf(activity),
            aggregatedActivities = listOf(aggregatedActivityData()),
            pinnedActivities = listOf(activityPin(activity)),
            followers = listOf(followData()),
            following = listOf(followData()),
            followRequests = listOf(followData()),
        )
        feedState.onNotificationFeedUpdated(emptyList(), notificationStatus)

        feedState.onFeedDeleted()

        assertTrue(feedState.activities.value.isEmpty())
        assertTrue(feedState.aggregatedActivities.value.isEmpty())
        assertTrue(feedState.pinnedActivities.value.isEmpty())
        assertNull(feedState.feed.value)
        assertTrue(feedState.followers.value.isEmpty())
        assertTrue(feedState.following.value.isEmpty())
        assertTrue(feedState.followRequests.value.isEmpty())
        assertNull(feedState.notificationStatus.value)
        assertNull(feedState.activitiesPagination)
        assertNull(feedState.followRequestsPagination)
    }

    @Test
    fun `on onPollDeleted, then remove poll from activities`() = runTest {
        val poll = pollData("poll-1", "Test Poll")
        val activity = activityData("activity-1", poll = poll)
        val activityPin = activityPin(activity)
        setupInitialState(listOf(activity), listOf(activityPin))

        feedState.onPollDeleted("poll-1")

        val expectedActivity = activity.copy(poll = null)
        assertEquals(listOf(expectedActivity), feedState.activities.value)
        val expectedPinnedActivity = activityPin.copy(activity = expectedActivity)
        assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
    }

    @Test
    fun `on onPollUpdated, then preserve own votes when updating poll in activities`() = runTest {
        val ownVote = pollVoteData("vote-1", "poll-1", "option-1", currentUserId)
        val poll = pollData("poll-1", "Test Poll", ownVotes = listOf(ownVote))
        val activity = activityData("activity-1", poll = poll)
        val activityPin = activityPin(activity)
        setupInitialState(listOf(activity), listOf(activityPin))

        val updatedPoll = pollData("poll-1", "Updated Poll", ownVotes = emptyList())
        feedState.onPollUpdated(updatedPoll)

        val expectedPoll = updatedPoll.copy(ownVotes = listOf(ownVote))
        val expectedActivity = activity.copy(poll = expectedPoll)
        assertEquals(listOf(expectedActivity), feedState.activities.value)
        val expectedPinnedActivity = activityPin.copy(activity = expectedActivity)
        assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
    }

    @Test
    fun `onPollVoteUpserted with current user vote, update poll and add to ownVotes`() = runTest {
        val poll = pollData("poll-1", "Test Poll")
        val activity = activityData("activity-1", poll = poll)
        val activityPin = activityPin(activity)
        setupInitialState(listOf(activity), listOf(activityPin))
        val vote = pollVoteData("vote-1", "poll-1", "option-1", currentUserId)

        val updatedPoll = pollData("poll-1", "Updated Poll")
        feedState.onPollVoteUpserted(updatedPoll, vote)

        val expectedActivity = activity.copy(poll = updatedPoll.copy(ownVotes = listOf(vote)))
        val expectedPinnedActivity = activityPin.copy(activity = expectedActivity)
        assertEquals(listOf(expectedActivity), feedState.activities.value)
        assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
    }

    @Test
    fun `onPollVoteUpserted with different user vote, update poll and keep ownVotes`() = runTest {
        val existingVote = pollVoteData("existing-vote", "poll-1", "option-1", currentUserId)
        val poll = pollData("poll-1", "Test Poll", ownVotes = listOf(existingVote))
        val activity = activityData("activity-1", poll = poll)
        val activityPin = activityPin(activity)
        setupInitialState(listOf(activity), listOf(activityPin))
        val vote = pollVoteData("vote-1", "poll-1", "option-1", "other-user")

        val updatedPoll = pollData("poll-1", "Updated Poll")
        feedState.onPollVoteUpserted(updatedPoll, vote)

        val expectedActivity = activity.copy(poll = updatedPoll.copy(ownVotes = poll.ownVotes))
        val expectedPinnedActivity = activityPin.copy(activity = expectedActivity)
        assertEquals(listOf(expectedActivity), feedState.activities.value)
        assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
    }

    @Test
    fun `onPollVoteRemoved with current user vote, update poll and remove from ownVotes`() =
        runTest {
            val vote = pollVoteData("vote-1", "poll-1", "option-1", currentUserId)
            val poll = pollData("poll-1", "Test Poll", ownVotes = listOf(vote))
            val activity = activityData("activity-1", poll = poll)
            val activityPin = activityPin(activity)
            setupInitialState(listOf(activity), listOf(activityPin))

            val updatedPoll = pollData("poll-1", "Updated Poll")
            feedState.onPollVoteRemoved(updatedPoll, vote)

            val expectedActivity = activity.copy(poll = updatedPoll.copy(ownVotes = emptyList()))
            val expectedPinnedActivity = activityPin.copy(activity = expectedActivity)
            assertEquals(listOf(expectedActivity), feedState.activities.value)
            assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
        }

    @Test
    fun `on onPollVoteRemoved with different user vote, then update poll and keep ownVotes`() =
        runTest {
            val existingVote = pollVoteData("existing-vote", "poll-1", "option-1", currentUserId)
            val poll = pollData("poll-1", "Test Poll", ownVotes = listOf(existingVote))
            val activity = activityData("activity-1", poll = poll)
            val activityPin = activityPin(activity)
            setupInitialState(listOf(activity), listOf(activityPin))
            val vote = pollVoteData("vote-1", "poll-1", "option-1", "other-user")

            val updatedPoll = pollData("poll-1", "Updated Poll")
            feedState.onPollVoteRemoved(updatedPoll, vote)

            val expectedActivity =
                activity.copy(poll = updatedPoll.copy(ownVotes = listOf(existingVote)))
            val expectedPinnedActivity = activityPin.copy(activity = expectedActivity)
            assertEquals(listOf(expectedActivity), feedState.activities.value)
            assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
        }

    @Test
    fun `on poll events with different poll id, then keep existing polls unchanged`() = runTest {
        val poll = pollData("poll-1", "Test Poll")
        val activity = setupActivityWithPoll(poll)
        val vote = pollVoteData("vote-1", "poll-2", "option-1", currentUserId)
        val differentPoll = pollData("poll-2", "Different Poll")

        feedState.onPollVoteUpserted(differentPoll, vote)

        expectActivityWithPoll(activity, poll)
    }

    @Test
    fun `on onNotificationFeedUpdated, upsert groups and update notification status`() = runTest {
        val initial =
            List(3) {
                aggregatedActivityData(
                    activities = listOf(activityData("activity-$it")),
                    activityCount = it,
                    group = "group-$it",
                    userCount = it,
                    isRead = false,
                    isSeen = false,
                )
            }

        setupInitialState(aggregatedActivities = initial)

        val updated =
            aggregatedActivityData(
                activities = listOf(activityData("activity-1-updated")),
                activityCount = 5,
                group = "group-1",
                userCount = 5,
            )
        val new =
            aggregatedActivityData(
                activities = listOf(activityData("activity-new")),
                activityCount = 10,
                group = "group-new",
                userCount = 10,
            )
        val notificationStatus = NotificationStatusResponse(unread = 5, unseen = 3)

        feedState.onNotificationFeedUpdated(listOf(updated, new), notificationStatus)

        assertEquals(
            listOf(new, initial[0], updated, initial[2]),
            feedState.aggregatedActivities.value,
        )
        assertEquals(notificationStatus, feedState.notificationStatus.value)
    }

    @Test
    fun `onNotificationFeedUpdated, update isRead and isSeen from notification status`() = runTest {
        val old = activityData("old", updatedAt = 1000)
        val recent = activityData("recent", updatedAt = 3000)
        val markedById = activityData("marked-by-id", updatedAt = 5000)
        setupInitialState(activities = listOf(old, recent, markedById))

        val notificationStatus =
            NotificationStatusResponse(
                unread = 0,
                unseen = 1,
                lastReadAt = Date(2000),
                lastSeenAt = Date(4000),
                readActivities = listOf("marked-by-id"),
                seenActivities = listOf("marked-by-id"),
            )

        feedState.onNotificationFeedUpdated(emptyList(), notificationStatus)

        val expected =
            listOf(
                activityData("old", updatedAt = 1000, isRead = true, isSeen = true),
                activityData("recent", updatedAt = 3000, isRead = false, isSeen = true),
                activityData("marked-by-id", updatedAt = 5000, isRead = true, isSeen = true),
            )
        assertEquals(expected, feedState.activities.value)
    }

    @Test
    fun `onNotificationFeedUpdated, update isRead and isSeen on aggregated activities`() = runTest {
        val oldGroup = aggregatedActivityData(group = "group-old", updatedAt = Date(1000))
        val recentGroup = aggregatedActivityData(group = "group-recent", updatedAt = Date(3000))
        val markedByGroup = aggregatedActivityData(group = "group-marked", updatedAt = Date(5000))
        setupInitialState(aggregatedActivities = listOf(oldGroup, recentGroup, markedByGroup))

        val notificationStatus =
            NotificationStatusResponse(
                unread = 0,
                unseen = 1,
                lastReadAt = Date(2000),
                lastSeenAt = Date(4000),
                readActivities = listOf("group-marked"),
                seenActivities = listOf("group-marked"),
            )

        feedState.onNotificationFeedUpdated(emptyList(), notificationStatus)

        val expected =
            listOf(
                aggregatedActivityData(
                    group = "group-old",
                    updatedAt = Date(1000),
                    isRead = true,
                    isSeen = true,
                ),
                aggregatedActivityData(
                    group = "group-recent",
                    updatedAt = Date(3000),
                    isRead = false,
                    isSeen = true,
                ),
                aggregatedActivityData(
                    group = "group-marked",
                    updatedAt = Date(5000),
                    isRead = true,
                    isSeen = true,
                ),
            )
        assertEquals(expected, feedState.aggregatedActivities.value)
    }

    @Test
    fun `on onStoriesFeedUpdated, update matching activities and upsert groups`() = runTest {
        val initialActivities = List(3) { activityData("story-$it") }
        val initialAggregated =
            List(3) {
                aggregatedActivityData(
                    activities = listOf(activityData("story-$it")),
                    activityCount = it,
                    group = "story-group-$it",
                    userCount = it,
                )
            }
        setupInitialState(activities = initialActivities, aggregatedActivities = initialAggregated)

        val updatedActivity = activityData("story-1", text = "Updated 1")
        val updatedAggregated =
            aggregatedActivityData(
                activities = listOf(activityData("story-1-updated")),
                activityCount = 20,
                group = "story-group-1",
                userCount = 20,
            )
        val newAggregated =
            aggregatedActivityData(
                activities = listOf(activityData("story-new")),
                activityCount = 5,
                group = "story-group-new",
                userCount = 5,
            )

        feedState.onStoriesFeedUpdated(
            listOf(updatedActivity),
            listOf(updatedAggregated, newAggregated),
        )

        assertEquals(
            listOf(initialActivities[0], updatedActivity, initialActivities[2]),
            feedState.activities.value,
        )
        assertEquals(
            listOf(initialAggregated[0], updatedAggregated, initialAggregated[2], newAggregated),
            feedState.aggregatedActivities.value,
        )
    }

    @Test
    fun `on onFollowAdded when targetFeed matches, update feed with it`() = runTest {
        val initialFeed =
            feedData(
                id = "test",
                groupId = "user",
                ownCapabilities = setOf(FeedOwnCapability.UpdateFeed),
            )
        setupInitialState(feed = initialFeed)

        val updatedTargetFeed = feedData(id = "test", groupId = "user").copy(followerCount = 10)
        val follow = followData().copy(targetFeed = updatedTargetFeed)

        feedState.onFollowAdded(follow)

        val expected = updatedTargetFeed.copy(ownCapabilities = initialFeed.ownCapabilities)
        assertEquals(expected, feedState.feed.value)
    }

    @Test
    fun `on onFollowAdded when sourceFeed matches, update feed with it`() = runTest {
        val initialFeed =
            feedData(
                id = "test",
                groupId = "user",
                ownCapabilities = setOf(FeedOwnCapability.UpdateFeed),
            )
        setupInitialState(feed = initialFeed)

        val updatedSourceFeed = feedData(id = "test", groupId = "user").copy(followingCount = 15)
        val follow = followData().copy(sourceFeed = updatedSourceFeed)

        feedState.onFollowAdded(follow)

        val expected = updatedSourceFeed.copy(ownCapabilities = initialFeed.ownCapabilities)
        assertEquals(expected, feedState.feed.value)
    }

    @Test
    fun `on onFollowRemoved when targetFeed matches, update feed with it`() = runTest {
        val initialFeed =
            feedData(
                id = "test",
                groupId = "user",
                ownCapabilities = setOf(FeedOwnCapability.UpdateFeed),
            )
        setupInitialState(feed = initialFeed)

        val updatedTargetFeed = feedData(id = "test", groupId = "user").copy(followerCount = 5)
        val follow = followData().copy(targetFeed = updatedTargetFeed)

        feedState.onFollowRemoved(follow)

        val expected = updatedTargetFeed.copy(ownCapabilities = initialFeed.ownCapabilities)
        assertEquals(expected, feedState.feed.value)
    }

    @Test
    fun `on onFollowRemoved when sourceFeed matches, update feed with it`() = runTest {
        val initialFeed =
            feedData(
                id = "test",
                groupId = "user",
                ownCapabilities = setOf(FeedOwnCapability.UpdateFeed),
            )
        setupInitialState(feed = initialFeed)

        val updatedSourceFeed = feedData(id = "test", groupId = "user").copy(followingCount = 8)
        val follow = followData().copy(sourceFeed = updatedSourceFeed)

        feedState.onFollowRemoved(follow)

        val expected = updatedSourceFeed.copy(ownCapabilities = initialFeed.ownCapabilities)
        assertEquals(expected, feedState.feed.value)
    }

    @Test
    fun `onFollowsUpdated, update following, followers, and follow requests`() = runTest {
        val following1 = followData(sourceFid = "user:test", targetFid = "user:target-1")
        val following2 = followData(sourceFid = "user:test", targetFid = "user:target-2")
        val follower1 = followData(sourceFid = "user:source-1", targetFid = "user:test")
        val follower2 = followData(sourceFid = "user:source-2", targetFid = "user:test")
        val pendingRequest =
            followData(
                sourceFid = "user:source-3",
                targetFid = "user:test",
                status = FollowStatus.Pending,
            )
        setupInitialState(
            following = listOf(following1, following2),
            followers = listOf(follower1, follower2),
            followRequests = listOf(pendingRequest),
        )

        val newFollowing = followData(sourceFid = "user:test", targetFid = "user:target-3")
        val newFollower = followData(sourceFid = "user:source-3", targetFid = "user:test")
        val newPendingRequest =
            followData(
                sourceFid = "user:source-4",
                targetFid = "user:test",
                status = FollowStatus.Pending,
            )
        val newSentRequest =
            followData(
                sourceFid = "user:test",
                targetFid = "user:target-4",
                status = FollowStatus.Pending,
            )
        val nonMatchingFollow = followData(sourceFid = "user:other-1", targetFid = "user:other-2")
        val updatedFollowing2 = following2.copy(pushPreference = "disabled")
        val updatedFollower2 = follower2.copy(pushPreference = "disabled")

        val updates =
            ModelUpdates(
                added =
                    listOf(
                        newFollowing,
                        newFollower,
                        newPendingRequest,
                        newSentRequest,
                        nonMatchingFollow,
                    ),
                updated = listOf(updatedFollowing2, updatedFollower2, nonMatchingFollow),
                removedIds = setOf(following1.id, follower1.id, pendingRequest.id),
            )

        feedState.onFollowsUpdated(updates)

        assertEquals(listOf(updatedFollowing2, newFollowing), feedState.following.value)
        assertEquals(listOf(updatedFollower2, newFollower), feedState.followers.value)
        assertEquals(listOf(newPendingRequest), feedState.followRequests.value)
    }

    @Test
    fun `on onQueryFeed, then keep the loaded follow requests`() = runTest {
        val request = pendingRequest("user:source-1")
        setupInitialState(followRequests = listOf(request))

        feedState.onQueryFeed(createGetOrCreateInfo(activities = emptyList()))

        assertEquals(listOf(request), feedState.followRequests.value)
    }

    @Test
    fun `on onQueryFollowRequests, then merge the page and update pagination`() = runTest {
        val newer = pendingRequest("user:source-2", createdAt = 2000)
        val older = pendingRequest("user:source-1", createdAt = 1000)

        feedState.onQueryFollowRequests(followRequestsPage(listOf(newer), "next"), replace = true)
        assertEquals("next", feedState.followRequestsPagination?.next)

        feedState.onQueryFollowRequests(followRequestsPage(listOf(older)), replace = false)

        assertEquals(listOf(newer, older), feedState.followRequests.value)
        assertNull(feedState.followRequestsPagination?.next)
    }

    @Test
    fun `on onQueryFollowRequests with replace, then replace the follow requests`() = runTest {
        val first = pendingRequest("user:source-1")
        val second = pendingRequest("user:source-2")
        feedState.onQueryFollowRequests(followRequestsPage(listOf(first)), replace = true)

        feedState.onQueryFollowRequests(followRequestsPage(listOf(second)), replace = true)

        assertEquals(listOf(second), feedState.followRequests.value)
    }

    @Test
    fun `on onFollowAdded with a request for this feed, then add it newest first`() = runTest {
        val older = pendingRequest("user:source-1", createdAt = 1000)
        setupInitialState(followRequests = listOf(older))
        val newer = pendingRequest("user:source-2", createdAt = 2000)

        feedState.onFollowAdded(newer)

        assertEquals(listOf(newer, older), feedState.followRequests.value)
    }

    @Test
    fun `on onFollowsUpdated with a new request, then add it newest first`() = runTest {
        val older = pendingRequest("user:source-1", createdAt = 1000)
        setupInitialState(followRequests = listOf(older))
        val newer = pendingRequest("user:source-2", createdAt = 2000)

        feedState.onFollowsUpdated(
            ModelUpdates(added = listOf(newer), removedIds = emptySet(), updated = emptyList())
        )

        assertEquals(listOf(newer, older), feedState.followRequests.value)
    }

    @Test
    fun `on onFollowAdded with a request this feed sent, then leave the follow requests`() =
        runTest {
            setupInitialState()
            val sent =
                followData(
                    sourceFid = "user:test",
                    targetFid = "user:target-1",
                    status = FollowStatus.Pending,
                )

            feedState.onFollowAdded(sent)

            assertTrue(feedState.followRequests.value.isEmpty())
            assertTrue(feedState.following.value.isEmpty())
        }

    @Test
    fun `on onFollowUpdated with an accepted request, then move it to the followers`() = runTest {
        val request = pendingRequest("user:source-1")
        setupInitialState(followRequests = listOf(request))
        val accepted = request.copy(status = FollowStatus.Accepted)

        feedState.onFollowUpdated(accepted)

        assertTrue(feedState.followRequests.value.isEmpty())
        assertEquals(listOf(accepted), feedState.followers.value)
    }

    @Test
    fun `on onFollowUpdated with a rejected request, then remove it`() = runTest {
        val request = pendingRequest("user:source-1")
        setupInitialState(followRequests = listOf(request))

        feedState.onFollowUpdated(request.copy(status = FollowStatus.Rejected))

        assertTrue(feedState.followRequests.value.isEmpty())
        assertTrue(feedState.followers.value.isEmpty())
    }

    @Test
    fun `on onFeedOwnValuesUpdated, update matching activities`() = runTest {
        val feedId1 = FeedId("user:1")
        val feed1 = feedData(id = "1", groupId = "user", ownCapabilities = emptySet())
        val feed2 = feedData(id = "2", groupId = "user", ownCapabilities = emptySet())
        val activity1 = activityData("activity-1", currentFeed = feed1)
        val activity2 = activityData("activity-2", currentFeed = feed2)
        val activityPin = activityPin(activity1)
        setupInitialState(listOf(activity1, activity2), listOf(activityPin))

        val newOwnValues =
            FeedOwnValues(
                followings = emptyList(),
                capabilities = setOf(FeedOwnCapability.ReadFeed, FeedOwnCapability.AddActivity),
                follows = listOf(followData()),
                membership = feedMemberData(),
            )
        feedState.onFeedOwnValuesUpdated(mapOf(feedId1 to newOwnValues))

        val expectedActivity1 =
            activity1.copy(
                currentFeed =
                    feed1.copy(
                        ownCapabilities = newOwnValues.capabilities,
                        ownFollowings = newOwnValues.followings,
                        ownFollows = newOwnValues.follows,
                        ownMembership = newOwnValues.membership,
                    )
            )
        val expectedPinnedActivity = activityPin.copy(activity = expectedActivity1)
        assertEquals(listOf(expectedActivity1, activity2), feedState.activities.value)
        assertEquals(listOf(expectedPinnedActivity), feedState.pinnedActivities.value)
    }

    // Helper functions
    @Test
    fun `on onReactionUpserted for a loaded activity, then update the copy a repost embeds`() =
        runTest {
            val parent = activityData("parent")
            val repost = activityData("repost").copy(parent = parent)
            setupInitialState(listOf(repost, parent))

            val reaction = feedsReactionData("parent", userId = currentUserId)
            val updated = activityData("parent", text = "Updated")
            feedState.onReactionUpserted(reaction, updated, enforceUnique = false)

            val expectedParent = updated.copy(ownReactions = listOf(reaction))
            val expected = listOf(repost.copy(parent = expectedParent), expectedParent)
            assertEquals(expected, feedState.activities.value)
        }

    @Test
    fun `on onReactionUpserted for an activity that is only embedded, then update the copy`() =
        runTest {
            val repost = activityData("repost").copy(parent = activityData("parent"))
            val pin = activityPin(repost)
            setupInitialState(listOf(repost), listOf(pin))

            val reaction = feedsReactionData("parent", userId = currentUserId)
            val updated = activityData("parent", text = "Updated")
            feedState.onReactionUpserted(reaction, updated, enforceUnique = false)

            val expected = repost.copy(parent = updated.copy(ownReactions = listOf(reaction)))
            assertEquals(listOf(expected), feedState.activities.value)
            assertEquals(listOf(pin.copy(activity = expected)), feedState.pinnedActivities.value)
        }

    @Test
    fun `on onActivityUpdated for an embedded activity, then keep the current user's data`() =
        runTest {
            val ownReaction = feedsReactionData("parent", userId = currentUserId)
            val parent = activityData("parent", ownReactions = listOf(ownReaction))
            val repost = activityData("repost").copy(parent = parent)
            setupInitialState(listOf(repost))

            val updated = activityData("parent", text = "Updated")
            feedState.onActivityUpdated(updated)

            val expected = repost.copy(parent = updated.copy(ownReactions = listOf(ownReaction)))
            assertEquals(listOf(expected), feedState.activities.value)
        }

    @Test
    fun `on onCommentUpserted for an embedded activity, then add the comment to the copy`() =
        runTest {
            val repost = activityData("repost").copy(parent = activityData("parent"))
            setupInitialState(listOf(repost))

            val comment = commentData("comment-1", objectId = "parent")
            feedState.onCommentUpserted(comment)

            val embedded = feedState.activities.value.single().parent
            assertEquals(listOf(comment), embedded?.comments)
            assertEquals(1, embedded?.commentCount)
            assertEquals(emptyList<Any>(), feedState.activities.value.single().comments)
        }

    @Test
    fun `on onCommentUpdated, then update a loaded comment and keep the count`() = runTest {
        val reaction = feedsReactionData("comment-1", userId = currentUserId)
        val loaded =
            commentData("comment-1", objectId = "activity", ownReactions = listOf(reaction))
        val activity = activityData("activity", comments = listOf(loaded)).copy(commentCount = 5)
        setupInitialState(listOf(activity))

        val updated = commentData("comment-1", text = "Updated", objectId = "activity")
        feedState.onCommentUpdated(updated)

        val expected =
            activity.copy(comments = listOf(updated.copy(ownReactions = listOf(reaction))))
        assertEquals(listOf(expected), feedState.activities.value)
    }

    @Test
    fun `on onCommentUpdated for a comment that is not loaded, then leave the activity as is`() =
        runTest {
            val activity = activityData("activity").copy(commentCount = 5)
            val repost = activityData("repost").copy(parent = activity)
            setupInitialState(listOf(activity, repost))

            feedState.onCommentUpdated(commentData("comment-1", objectId = "activity"))

            assertEquals(listOf(activity, repost), feedState.activities.value)
        }

    @Test
    fun `on onPollUpdated for the poll of an embedded activity, then update the copy`() = runTest {
        val repost = activityData("repost").copy(parent = activityData("parent", poll = pollData()))
        setupInitialState(listOf(repost))

        val updatedPoll = pollData(name = "Updated poll")
        feedState.onPollUpdated(updatedPoll)

        assertEquals(updatedPoll, feedState.activities.value.single().parent?.poll)
    }

    @Test
    fun `on onActivityHidden for an embedded activity, then hide the copy too`() = runTest {
        val parent = activityData("parent")
        val repost = activityData("repost").copy(parent = parent)
        setupInitialState(listOf(repost))

        feedState.onActivityHidden("parent", hidden = true)

        assertEquals(
            listOf(repost.copy(parent = parent.copy(hidden = true))),
            feedState.activities.value,
        )
    }

    @Test
    fun `on onParentUpdated with the full activity for a preview, then keep the preview`() =
        runTest {
            val repost =
                activityData("repost").copy(parent = activityData("parent").copy(preview = true))
            setupInitialState(listOf(repost))

            feedState.onParentUpdated(activityData("parent", text = "Full text"))

            assertEquals(listOf(repost), feedState.activities.value)
        }

    @Test
    fun `on events with the full activity for an embedded preview, then keep the preview`() =
        runTest {
            val repost =
                activityData("repost").copy(parent = activityData("parent").copy(preview = true))
            setupInitialState(listOf(repost))

            val full = activityData("parent", text = "Full text")
            val reaction = feedsReactionData("parent", userId = currentUserId)
            feedState.onActivityUpdated(full)
            feedState.onReactionUpserted(reaction, full, enforceUnique = false)
            feedState.onBookmarkUpserted(bookmarkData(full))

            assertEquals(listOf(repost), feedState.activities.value)
        }

    @Test
    fun `on onActivityRestored for an embedded activity, then update the copy too`() = runTest {
        val repost = activityData("repost").copy(parent = activityData("parent", text = "Old"))
        setupInitialState(listOf(repost))

        feedState.onActivityRestored(activityData("parent", text = "Restored"))

        val embedded = feedState.activities.value.first { it.id == "repost" }.parent
        assertEquals("Restored", embedded?.text)
    }

    @Test
    fun `on onParentUpdated, then update only the copies that reposts embed`() = runTest {
        val ownReaction = feedsReactionData("parent", userId = currentUserId)
        val parent = activityData("parent", ownReactions = listOf(ownReaction))
        val repost = activityData("repost").copy(parent = parent)
        val pin = activityPin(repost)
        val other = activityData("other")
        setupInitialState(listOf(repost, other), listOf(pin))

        val updated = activityData("parent", text = "Updated")
        feedState.onParentUpdated(updated)

        val expected = repost.copy(parent = updated.copy(ownReactions = listOf(ownReaction)))
        assertEquals(listOf(expected, other), feedState.activities.value)
        assertEquals(listOf(pin.copy(activity = expected)), feedState.pinnedActivities.value)
    }

    @Test
    fun `on onNotificationFeedUpdated, then leave the read state of embedded activities`() =
        runTest {
            val repost = activityData("repost").copy(parent = activityData("parent"))
            setupInitialState(listOf(repost))
            val notificationStatus =
                NotificationStatusResponse(unread = 0, unseen = 0, lastReadAt = Date(5000))

            feedState.onNotificationFeedUpdated(emptyList(), notificationStatus)

            val loaded = feedState.activities.value.single()
            assertEquals(true, loaded.isRead)
            assertNull(loaded.parent?.isRead)
            assertNull(loaded.parent?.isSeen)
        }

    private fun setupInitialState(
        activities: List<ActivityData> = listOf(activityData("activity-1")),
        pinnedActivities: List<ActivityPinData> = emptyList(),
        feed: FeedData = feedData(),
        followers: List<FollowData> = emptyList(),
        following: List<FollowData> = emptyList(),
        followRequests: List<FollowData> = emptyList(),
        aggregatedActivities: List<AggregatedActivityData> = emptyList(),
    ) {
        val result =
            createGetOrCreateInfo(
                activities = activities,
                pinnedActivities = pinnedActivities,
                feed = feed,
                followers = followers,
                following = following,
                aggregatedActivities = aggregatedActivities,
            )
        feedState.onQueryFeed(result)
        feedState.onQueryFollowRequests(followRequestsPage(followRequests), replace = true)
    }

    private fun followRequestsPage(requests: List<FollowData>, next: String? = null) =
        PaginationResult(
            models = requests,
            pagination = PaginationData(next = next, previous = null),
        )

    private fun pendingRequest(source: String, createdAt: Long = 1000) =
        followData(
            sourceFid = source,
            targetFid = "user:test",
            createdAt = createdAt,
            status = FollowStatus.Pending,
        )

    private fun createGetOrCreateInfo(
        activities: List<ActivityData>,
        feed: FeedData = feedData(),
        followers: List<FollowData> = emptyList(),
        following: List<FollowData> = emptyList(),
        pinnedActivities: List<ActivityPinData> = emptyList(),
        aggregatedActivities: List<AggregatedActivityData> = emptyList(),
    ): GetOrCreateInfo {
        val pagination = PaginationData(next = "next-cursor", previous = null)

        return GetOrCreateInfo(
            pagination = pagination,
            activities = activities,
            aggregatedActivities = aggregatedActivities,
            feed = feed,
            followers = followers,
            following = following,
            pinnedActivities = pinnedActivities,
            notificationStatus = null,
            members =
                PaginationResult(
                    models = emptyList(),
                    pagination = PaginationData(next = null, previous = null),
                ),
        )
    }

    private fun setupActivityWithPoll(poll: PollData): ActivityData {
        val activity = activityData("activity-1", poll = poll)
        setupInitialState(listOf(activity))
        return activity
    }

    private fun expectActivityWithPoll(activity: ActivityData, expectedPoll: PollData?) {
        val expectedActivity = activity.copy(poll = expectedPoll)
        assertEquals(listOf(expectedActivity), feedState.activities.value)
    }

    private fun pollWithVote(pollId: String, vote: PollVoteData): PollData =
        pollData(
            pollId,
            "Test Poll",
            voteCount = 1,
            ownVotes = listOf(vote),
            latestVotesByOption = mapOf(vote.optionId to listOf(vote)),
            voteCountsByOption = mapOf(vote.optionId to 1),
        )
}
