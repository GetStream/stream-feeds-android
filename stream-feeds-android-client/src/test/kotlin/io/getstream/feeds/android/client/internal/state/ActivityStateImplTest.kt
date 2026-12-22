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
import io.getstream.feeds.android.client.api.model.FeedId
import io.getstream.feeds.android.client.api.model.PollData
import io.getstream.feeds.android.client.api.state.ActivityCommentListState
import io.getstream.feeds.android.client.internal.model.FeedOwnValues
import io.getstream.feeds.android.client.internal.test.TestData.activityData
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
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class ActivityStateImplTest {
    private val currentUserId = "user-1"
    private val mockActivityCommentListState: ActivityCommentListState = mockk()
    private val activityState = ActivityStateImpl(currentUserId, mockActivityCommentListState)

    @Test
    fun `on initial state, then return null activity and poll`() = runTest {
        assertNull(activityState.activity.value)
        assertNull(activityState.poll.value)
    }

    @Test
    fun `on onActivityUpdated, then update activity and poll`() = runTest {
        val poll = pollData()
        val activityWithPoll = activityData(poll = poll)

        activityState.onActivityUpdated(activityWithPoll)

        assertEquals(activityWithPoll, activityState.activity.value)
        assertEquals(poll, activityState.poll.value)
    }

    @Test
    fun `on onActivityUpdated, then preserve ownBookmarks when updating activity`() = runTest {
        val initialBookmark = bookmarkData("activity-1", currentUserId)
        val initialActivity =
            activityData("activity-1", text = "Original", ownBookmarks = listOf(initialBookmark))
        val updatedActivity =
            activityData("activity-1", text = "Updated", ownBookmarks = emptyList())
        setupAndUpdateActivity(initialActivity, updatedActivity)

        val expectedActivity = updatedActivity.copy(ownBookmarks = listOf(initialBookmark))
        assertEquals(expectedActivity, activityState.activity.value)
    }

    @Test
    fun `on onActivityUpdated, then preserve ownReactions when updating activity`() = runTest {
        val initialReaction = feedsReactionData("activity-1", "like", currentUserId)
        val initialActivity =
            activityData("activity-1", text = "Original", ownReactions = listOf(initialReaction))
        val updatedActivity =
            activityData("activity-1", text = "Updated", ownReactions = emptyList())
        setupAndUpdateActivity(initialActivity, updatedActivity)

        val expectedActivity = updatedActivity.copy(ownReactions = listOf(initialReaction))
        assertEquals(expectedActivity, activityState.activity.value)
    }

    @Test
    fun `on onActivityUpdated, then preserve poll ownVotes when updating activity`() = runTest {
        val ownVote = pollVoteData("vote-1", "poll-1", "option-1", currentUserId)
        val initialPoll = pollData("poll-1", "Test Poll", ownVotes = listOf(ownVote))
        val initialActivity = activityData("activity-1", text = "Original", poll = initialPoll)
        val updatedPoll = pollData("poll-1", "Updated Poll", ownVotes = emptyList())
        val updatedActivity = activityData("activity-1", text = "Updated", poll = updatedPoll)
        setupAndUpdateActivity(initialActivity, updatedActivity)

        val expectedPoll = updatedPoll.copy(ownVotes = listOf(ownVote))
        val expectedActivity = updatedActivity.copy(poll = expectedPoll)
        expectActivityAndPoll(expectedActivity, expectedPoll)
    }

    @Test
    fun `on onActivityUpdated with poll removed, then clear poll state`() = runTest {
        val initialPoll = pollData("poll-1", "Test Poll")
        val initialActivity = activityData("activity-1", text = "Original", poll = initialPoll)
        val updatedActivity = activityData("activity-1", text = "Updated", poll = null)
        setupAndUpdateActivity(initialActivity, updatedActivity)

        assertEquals(updatedActivity, activityState.activity.value)
        assertNull(activityState.poll.value)
    }

    @Test
    fun `on onActivityRemoved, then clear activity and poll state`() = runTest {
        setupInitialPoll(pollData())

        activityState.onActivityRemoved()

        assertNull(activityState.activity.value)
        assertNull(activityState.poll.value)
    }

    @Test
    fun `on onActivityUpdated with new poll, then set new poll`() = runTest {
        val initialActivity = activityData("activity-1", text = "Original", poll = null)
        val newPoll = pollData("poll-1", "New Poll")
        val updatedActivity = activityData("activity-1", text = "Updated", poll = newPoll)
        setupAndUpdateActivity(initialActivity, updatedActivity)

        expectActivityAndPoll(updatedActivity, newPoll)
    }

    @Test
    fun `on onActivityUpdated, then preserve all own properties together`() = runTest {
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
        setupAndUpdateActivity(initialActivity, updatedActivity)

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
        expectActivityAndPoll(expectedActivity, expectedPoll)
    }

    @Test
    fun `on onActivityUpdated with multiple feeds and no currentFeed, then preserve currentFeed`() =
        runTest {
            val initialFeed = feedData(id = "1", groupId = "user")
            val initialActivity =
                activityData(
                    "activity-1",
                    text = "Original",
                    currentFeed = initialFeed,
                    feeds = listOf(FeedId("user:1"), FeedId("custom:2")),
                )
            val updatedActivity =
                activityData(
                    "activity-1",
                    text = "Updated",
                    currentFeed = null,
                    feeds = listOf(FeedId("user:1"), FeedId("custom:2")),
                )
            setupAndUpdateActivity(initialActivity, updatedActivity)

            val expectedActivity = updatedActivity.copy(currentFeed = initialFeed)
            assertEquals(expectedActivity, activityState.activity.value)
        }

    @Test
    fun `on onReactionUpserted from current user, then update activity and own reactions`() =
        runTest {
            val initialActivity = activityData("activity-1")
            setupInitialActivity(initialActivity)

            val reaction = feedsReactionData("activity-1", "like", currentUserId)
            val updatedActivity = activityData("activity-1", text = "Updated activity")
            activityState.onReactionUpserted(reaction, updatedActivity, enforceUnique = false)

            val expected = updatedActivity.copy(ownReactions = listOf(reaction))
            assertEquals(expected, activityState.activity.value)
        }

    @Test
    fun `on onReactionUpserted from other user, then update activity and keep ownReactions`() =
        runTest {
            val initialActivity = activityData("activity-1")
            activityState.onActivityUpdated(initialActivity)

            val reaction = feedsReactionData("activity-1", "like", "other-user")
            val updatedActivity = activityData("activity-1", text = "Updated activity")
            activityState.onReactionUpserted(reaction, updatedActivity, enforceUnique = false)

            val expected = updatedActivity.copy(ownReactions = emptyList())
            assertEquals(expected, activityState.activity.value)
        }

    @Test
    fun `on onReactionRemoved, then remove reaction from activity`() = runTest {
        val reaction = feedsReactionData("activity-1", "like", currentUserId)
        val initialActivity =
            activityData("activity-1", text = "With reaction", ownReactions = listOf(reaction))
        setupInitialActivity(initialActivity)

        val updatedActivity = activityData("activity-1", text = "Updated activity")
        activityState.onReactionRemoved(reaction, updatedActivity)

        val expected = updatedActivity.copy(ownReactions = emptyList())
        assertEquals(expected, activityState.activity.value)
    }

    @Test
    fun `on onBookmarkUpserted, then add bookmark to activity`() = runTest {
        val initialActivity = activityData("activity-1")
        setupInitialActivity(initialActivity)

        val bookmark = bookmarkData("activity-1", currentUserId)
        activityState.onBookmarkUpserted(bookmark)

        val expectedActivity = bookmark.activity.copy(ownBookmarks = listOf(bookmark))
        assertEquals(expectedActivity, activityState.activity.value)
    }

    @Test
    fun `on onBookmarkRemoved, then remove bookmark from activity`() = runTest {
        val initialActivity = activityData("activity-1")
        setupInitialActivity(initialActivity)

        val bookmark = bookmarkData("activity-1", currentUserId)
        activityState.onBookmarkUpserted(bookmark)
        activityState.onBookmarkRemoved(bookmark)

        val expectedActivity = initialActivity.copy(bookmarkCount = 0, ownBookmarks = emptyList())
        assertEquals(expectedActivity, activityState.activity.value)
    }

    @Test
    fun `on onBookmarkFolderRemoved, then remove the folder's own bookmarks`() = runTest {
        val inFolder = bookmarkData("activity-1", currentUserId, bookmarkFolderData("folder-1"))
        val initialActivity =
            activityData("activity-1", ownBookmarks = listOf(inFolder)).copy(bookmarkCount = 1)
        setupInitialActivity(initialActivity)

        activityState.onBookmarkFolderRemoved("folder-1")

        val expectedActivity = initialActivity.copy(bookmarkCount = 0, ownBookmarks = emptyList())
        assertEquals(expectedActivity, activityState.activity.value)
    }

    @Test
    fun `on onBookmarkUpserted from other user, then update count but not ownBookmarks`() =
        runTest {
            val initialActivity = activityData("activity-1")
            setupInitialActivity(initialActivity)

            val bookmark = bookmarkData("activity-1", "other-user")
            activityState.onBookmarkUpserted(bookmark)

            val expectedActivity = bookmark.activity.copy(ownBookmarks = emptyList())
            assertEquals(expectedActivity, activityState.activity.value)
        }

    @Test
    fun `on onPollDeleted, then remove poll`() = runTest {
        val initialPoll = pollData("poll-1", "Test Poll")
        setupInitialPoll(initialPoll)

        activityState.onPollDeleted("poll-1")

        assertNull(activityState.poll.value)
    }

    @Test
    fun `on onPollDeleted with different poll id, then keep existing poll`() = runTest {
        val initialPoll = pollData("poll-1", "Test Poll")
        setupInitialPoll(initialPoll)

        activityState.onPollDeleted("poll-2")

        assertEquals(initialPoll, activityState.poll.value)
    }

    @Test
    fun `on onPollUpdated, then update poll`() = runTest {
        val initialPoll = pollData("poll-1", "Test Poll")
        setupInitialPoll(initialPoll)

        val updatedPoll = pollData("poll-1", name = "Updated Poll")
        activityState.onPollUpdated(updatedPoll)

        assertEquals(updatedPoll, activityState.poll.value)
    }

    @Test
    fun `on onPollUpdated with different poll id, then keep existing poll`() = runTest {
        val initialPoll = pollData("poll-1", "Test Poll")
        setupInitialPoll(initialPoll)

        val differentPoll = pollData("poll-2", name = "Different Poll")
        activityState.onPollUpdated(differentPoll)

        assertEquals(initialPoll, activityState.poll.value)
    }

    @Test
    fun `onPollVoteUpserted with current user vote, update poll and add to ownVotes`() = runTest {
        val initialPoll = pollData("poll-1", "Test Poll")
        setupInitialPoll(initialPoll)

        val vote = pollVoteData("vote-1", "poll-1", "option-1", currentUserId)
        val updatedPoll = pollData("poll-1", "Updated Poll")
        activityState.onPollVoteUpserted(updatedPoll, vote)

        assertEquals(updatedPoll.copy(ownVotes = listOf(vote)), activityState.poll.value)
    }

    @Test
    fun `onPollVoteUpserted with different user vote, update poll and keep ownVotes`() = runTest {
        val existingVote = pollVoteData("existing-vote", "poll-1", "option-1", currentUserId)
        val initialPoll = pollData("poll-1", "Test Poll", ownVotes = listOf(existingVote))
        setupInitialPoll(initialPoll)

        val vote = pollVoteData("vote-1", "poll-1", "option-1", "other-user")
        val updatedPoll = pollData("poll-1", "Updated Poll")
        activityState.onPollVoteUpserted(updatedPoll, vote)

        val expectedPoll = updatedPoll.copy(ownVotes = initialPoll.ownVotes)
        assertEquals(expectedPoll, activityState.poll.value)
    }

    @Test
    fun `onPollVoteUpserted with non-matching poll, keep existing poll`() = runTest {
        val initialPoll = pollData("poll-1", "Test Poll")
        setupInitialPoll(initialPoll)

        val vote = pollVoteData("vote-1", "poll-2", "option-1", currentUserId)
        val nonMatchingPoll = pollData("poll-2", "Non-matching Poll")
        activityState.onPollVoteUpserted(nonMatchingPoll, vote)

        assertEquals(initialPoll, activityState.poll.value)
    }

    @Test
    fun `onPollVoteRemoved with current user vote, update poll and remove from ownVotes`() =
        runTest {
            val vote = pollVoteData("vote-1", "poll-1", "option-1", currentUserId)
            val initialPoll = pollData("poll-1", "Test Poll", ownVotes = listOf(vote))
            setupInitialPoll(initialPoll)

            val updatedPoll = pollData("poll-1", "Updated Poll")
            activityState.onPollVoteRemoved(updatedPoll, vote)

            val expectedPoll = updatedPoll.copy(ownVotes = emptyList())
            assertEquals(expectedPoll, activityState.poll.value)
        }

    @Test
    fun `onPollVoteRemoved with different user vote, update poll and keep ownVotes`() = runTest {
        val existingVote = pollVoteData("existing-vote", "poll-1", "option-1", currentUserId)
        val initialPoll = pollData("poll-1", "Test Poll", ownVotes = listOf(existingVote))
        setupInitialPoll(initialPoll)

        val vote = pollVoteData("vote-1", "poll-1", "option-1", "other-user")
        val updatedPoll = pollData("poll-1", "Updated Poll")
        activityState.onPollVoteRemoved(updatedPoll, vote)

        val expectedPoll = updatedPoll.copy(ownVotes = initialPoll.ownVotes)
        assertEquals(expectedPoll, activityState.poll.value)
    }

    @Test
    fun `onPollVoteRemoved with non-matching poll, keep existing poll`() = runTest {
        val initialPoll = pollData("poll-1", "Test Poll")
        setupInitialPoll(initialPoll)

        val vote = pollVoteData("vote-1", "poll-2", "option-1", currentUserId)
        val nonMatchingPoll = pollData("poll-2", "Non-matching Poll")
        activityState.onPollVoteRemoved(nonMatchingPoll, vote)

        assertEquals(initialPoll, activityState.poll.value)
    }

    @Test
    fun `on onPollUpdated, then preserve own votes when updating`() = runTest {
        val ownVote = pollVoteData("vote-1", "poll-1", "option-1", currentUserId)
        val initialPoll = pollData("poll-1", "Test Poll", ownVotes = listOf(ownVote))
        setupInitialPoll(initialPoll)

        val updatedPollFromBackend = pollData("poll-1", "Updated Poll", ownVotes = emptyList())
        activityState.onPollUpdated(updatedPollFromBackend)

        val expectedPoll = updatedPollFromBackend.copy(ownVotes = listOf(ownVote))
        assertEquals(expectedPoll, activityState.poll.value)
    }

    @Test
    fun `on onCommentUpserted, add comment to activity`() = runTest {
        val initialActivity = activityData("activity-1", comments = emptyList())
        setupInitialActivity(initialActivity)

        val comment = commentData("comment-1", objectId = "activity-1")
        activityState.onCommentUpserted(comment)

        val expectedActivity = initialActivity.copy(commentCount = 1, comments = listOf(comment))
        assertEquals(expectedActivity, activityState.activity.value)
    }

    @Test
    fun `on onCommentUpserted, update existing comment in activity`() = runTest {
        val originalComment = commentData("comment-1", text = "Original", objectId = "activity-1")
        val initialActivity = activityData("activity-1", comments = listOf(originalComment))
        setupInitialActivity(initialActivity)

        val updatedComment = commentData("comment-1", text = "Updated", objectId = "activity-1")
        activityState.onCommentUpserted(updatedComment)

        val expectedActivity = initialActivity.copy(comments = listOf(updatedComment))
        assertEquals(expectedActivity, activityState.activity.value)
    }

    @Test
    fun `on onCommentUpdated, update a loaded comment and keep the count`() = runTest {
        val loaded = commentData("comment-1", objectId = "activity-1")
        val activity = activityData("activity-1", comments = listOf(loaded)).copy(commentCount = 5)
        setupInitialActivity(activity)

        val updated = commentData("comment-1", text = "Updated", objectId = "activity-1")
        activityState.onCommentUpdated(updated)

        assertEquals(activity.copy(comments = listOf(updated)), activityState.activity.value)
    }

    @Test
    fun `on onCommentUpdated for a comment that is not loaded, leave the activity as is`() =
        runTest {
            val activity = activityData("activity-1").copy(commentCount = 5)
            setupInitialActivity(activity)

            activityState.onCommentUpdated(commentData("comment-1", objectId = "activity-1"))

            assertEquals(activity, activityState.activity.value)
        }

    @Test
    fun `on onCommentUpserted, keep the own reactions of the existing comment`() = runTest {
        val reaction = feedsReactionData("comment-1")
        val originalComment =
            commentData("comment-1", objectId = "activity-1", ownReactions = listOf(reaction))
        setupInitialActivity(activityData("activity-1", comments = listOf(originalComment)))

        val updatedComment = commentData("comment-1", text = "Updated", objectId = "activity-1")
        activityState.onCommentUpserted(updatedComment)

        val expected = updatedComment.copy(ownReactions = listOf(reaction))
        assertEquals(listOf(expected), activityState.activity.value?.comments)
    }

    @Test
    fun `on setComment, replace the own reactions of the existing comment`() = runTest {
        val originalComment =
            commentData(
                "comment-1",
                objectId = "activity-1",
                ownReactions = listOf(feedsReactionData("comment-1")),
            )
        setupInitialActivity(activityData("activity-1", comments = listOf(originalComment)))

        val fetched = commentData("comment-1", text = "Fetched", objectId = "activity-1")
        activityState.setComment(fetched)

        assertEquals(listOf(fetched), activityState.activity.value?.comments)
    }

    @Test
    fun `on setComment when the comment is not loaded, keep the activity as it is`() = runTest {
        val initialActivity = activityData("activity-1")
        setupInitialActivity(initialActivity)

        activityState.setComment(commentData("comment-1", objectId = "activity-1"))

        assertEquals(initialActivity, activityState.activity.value)
    }

    @Test
    fun `on onCommentRemoved, remove comment from activity`() = runTest {
        val comment = commentData("comment-1", objectId = "activity-1")
        val initialActivity = activityData("activity-1", comments = listOf(comment))
        setupInitialActivity(initialActivity)

        activityState.onCommentRemoved(comment)

        val expectedActivity = initialActivity.copy(commentCount = 0, comments = emptyList())
        assertEquals(expectedActivity, activityState.activity.value)
    }

    @Test
    fun `on onCommentReactionUpserted, add reaction to comment in activity`() = runTest {
        val comment = commentData("comment-1", objectId = "activity-1", ownReactions = emptyList())
        val initialActivity = activityData("activity-1", comments = listOf(comment))
        setupInitialActivity(initialActivity)

        val reaction = feedsReactionData("comment-1", "like", currentUserId)
        activityState.onCommentReactionUpserted(comment, reaction, enforceUnique = false)

        val expectedComment = comment.copy(ownReactions = listOf(reaction))
        val expectedActivity = initialActivity.copy(comments = listOf(expectedComment))
        assertEquals(expectedActivity, activityState.activity.value)
    }

    @Test
    fun `on onCommentReactionRemoved, remove reaction from comment in activity`() = runTest {
        val reaction = feedsReactionData("comment-1", "like", currentUserId)
        val comment =
            commentData("comment-1", objectId = "activity-1", ownReactions = listOf(reaction))
        val initialActivity = activityData("activity-1", comments = listOf(comment))
        setupInitialActivity(initialActivity)

        activityState.onCommentReactionRemoved(comment, reaction)

        val expectedComment = comment.copy(ownReactions = emptyList())
        val expectedActivity = initialActivity.copy(comments = listOf(expectedComment))
        assertEquals(expectedActivity, activityState.activity.value)
    }

    @Test
    fun `on onCommentReactionUpserted with enforceUnique true, replace existing user reactions with new one`() =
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
            val initialActivity = activityData("activity-1", comments = listOf(comment))
            setupInitialActivity(initialActivity)

            val newReaction =
                feedsReactionData(commentId = "comment-1", type = "smile", userId = currentUserId)

            activityState.onCommentReactionUpserted(comment, newReaction, enforceUnique = true)

            val expectedComment = comment.copy(ownReactions = listOf(newReaction))
            val expectedActivity = initialActivity.copy(comments = listOf(expectedComment))
            assertEquals(expectedActivity, activityState.activity.value)
        }

    @Test
    fun `onFeedOwnValuesUpdated, update matching activity`() = runTest {
        val feedId1 = FeedId("user:1")
        val feed1 = feedData(id = "1", groupId = "user", ownCapabilities = emptySet())
        val activity1 = activityData("activity-1", currentFeed = feed1)
        setupInitialActivity(activity1)
        val newOwnValues =
            FeedOwnValues(
                followings = emptyList(),
                capabilities = setOf(FeedOwnCapability.ReadFeed, FeedOwnCapability.AddActivity),
                follows = listOf(followData()),
                membership = feedMemberData(),
            )

        activityState.onFeedOwnValuesUpdated(mapOf(feedId1 to newOwnValues))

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
        assertEquals(expectedActivity1, activityState.activity.value)
    }

    @Test
    fun `onFeedOwnValuesUpdated with non-matching feed, keep activity unchanged`() = runTest {
        val feedId2 = FeedId("user:2")
        val feed1 = feedData(id = "1", groupId = "user", ownCapabilities = emptySet())
        val activity1 = activityData("activity-1", currentFeed = feed1)
        setupInitialActivity(activity1)
        val newOwnValues =
            FeedOwnValues(
                followings = emptyList(),
                capabilities = setOf(FeedOwnCapability.ReadFeed, FeedOwnCapability.AddActivity),
                follows = listOf(followData()),
                membership = feedMemberData(),
            )

        activityState.onFeedOwnValuesUpdated(mapOf(feedId2 to newOwnValues))

        assertEquals(activity1, activityState.activity.value)
    }

    @Test
    fun `onFeedOwnValuesUpdated with activity without feed, keep activity unchanged`() = runTest {
        val feedId1 = FeedId("user:1")
        val activity1 = activityData("activity-1", currentFeed = null)
        setupInitialActivity(activity1)
        val newOwnValues =
            FeedOwnValues(
                followings = emptyList(),
                capabilities = setOf(FeedOwnCapability.ReadFeed, FeedOwnCapability.AddActivity),
                follows = listOf(followData()),
                membership = feedMemberData(),
            )

        activityState.onFeedOwnValuesUpdated(mapOf(feedId1 to newOwnValues))

        assertEquals(activity1, activityState.activity.value)
    }

    @Test
    fun `on onReactionUpserted for the parent, then update the embedded copy`() = runTest {
        val repost = activityData("repost").copy(parent = activityData("parent"))
        setupInitialActivity(repost)

        val reaction = feedsReactionData("parent", userId = currentUserId)
        val updated = activityData("parent", text = "Updated")
        activityState.onReactionUpserted(reaction, updated, enforceUnique = false)

        val expected = repost.copy(parent = updated.copy(ownReactions = listOf(reaction)))
        assertEquals(expected, activityState.activity.value)
    }

    @Test
    fun `on events about another activity, then keep the activity as it is`() = runTest {
        val comment = commentData("comment-1", objectId = "activity-1")
        val activity =
            activityData("activity-1", comments = listOf(comment))
                .copy(parent = activityData("parent"))
        setupInitialActivity(activity)

        val other = activityData("other", text = "Other")
        val otherComment = commentData("comment-2", objectId = "other")
        val reaction = feedsReactionData("other", userId = currentUserId)
        activityState.onParentUpdated(other)
        activityState.onReactionUpserted(reaction, other, enforceUnique = false)
        activityState.onReactionRemoved(reaction, other)
        activityState.onBookmarkUpserted(bookmarkData(other))
        activityState.onBookmarkRemoved(bookmarkData(other))
        activityState.onCommentUpserted(otherComment)
        activityState.onCommentRemoved(otherComment)
        activityState.onCommentReactionUpserted(otherComment, reaction, enforceUnique = false)
        activityState.onCommentReactionRemoved(otherComment, reaction)

        assertEquals(activity, activityState.activity.value)
    }

    @Test
    fun `on onParentUpdated for the parent, then update it and keep the current user's data`() =
        runTest {
            val ownReaction = feedsReactionData("parent", userId = currentUserId)
            val parent = activityData("parent", ownReactions = listOf(ownReaction))
            val repost = activityData("repost").copy(parent = parent)
            setupInitialActivity(repost)

            val updated = activityData("parent", text = "Updated")
            activityState.onParentUpdated(updated)

            val expected = repost.copy(parent = updated.copy(ownReactions = listOf(ownReaction)))
            assertEquals(expected, activityState.activity.value)
        }

    @Test
    fun `on onParentUpdated with the full activity for a preview, then keep the preview`() =
        runTest {
            val repost =
                activityData("repost").copy(parent = activityData("parent").copy(preview = true))
            setupInitialActivity(repost)

            activityState.onParentUpdated(activityData("parent", text = "Full text"))

            assertEquals(repost, activityState.activity.value)
        }

    @Test
    fun `on onActivityHidden for the parent, then hide the embedded copy only`() = runTest {
        val parent = activityData("parent")
        val repost = activityData("repost").copy(parent = parent)
        setupInitialActivity(repost)

        activityState.onActivityHidden("parent", hidden = true)

        assertEquals(repost.copy(parent = parent.copy(hidden = true)), activityState.activity.value)
    }

    @Test
    fun `on setComment for a comment of the parent, then take its own reactions`() = runTest {
        val comment = commentData("comment-1", objectId = "parent")
        val parent = activityData("parent", comments = listOf(comment))
        val repost = activityData("repost").copy(parent = parent)
        setupInitialActivity(repost)

        val ownReaction = feedsReactionData("comment-1", userId = currentUserId)
        activityState.setComment(comment.copy(ownReactions = listOf(ownReaction)))

        val refreshed = activityState.activity.value?.parent?.comments?.single()
        assertEquals(listOf(ownReaction), refreshed?.ownReactions)
    }

    @Test
    fun `on onPollUpdated for the poll of the parent, then update the embedded copy only`() =
        runTest {
            val poll = pollData("poll-1")
            val parentPoll = pollData("poll-2")
            val repost =
                activityData("repost", poll = poll)
                    .copy(parent = activityData("parent", poll = parentPoll))
            setupInitialActivity(repost)

            val updatedParentPoll = pollData("poll-2", name = "Updated poll")
            activityState.onPollUpdated(updatedParentPoll)

            assertEquals(updatedParentPoll, activityState.activity.value?.parent?.poll)
            assertEquals(poll, activityState.activity.value?.poll)
            assertEquals(poll, activityState.poll.value)
        }

    private fun setupInitialActivity(activity: ActivityData) {
        activityState.onActivityUpdated(activity)
    }

    private fun setupInitialPoll(poll: PollData) {
        val activity = activityData(poll = poll)
        activityState.onActivityUpdated(activity)
    }

    private fun setupAndUpdateActivity(initial: ActivityData, updated: ActivityData) {
        activityState.onActivityUpdated(initial)
        activityState.onActivityUpdated(updated)
    }

    private fun expectActivityAndPoll(expectedActivity: ActivityData, expectedPoll: PollData) {
        assertEquals(expectedActivity, activityState.activity.value)
        assertEquals(expectedPoll, activityState.poll.value)
    }
}
