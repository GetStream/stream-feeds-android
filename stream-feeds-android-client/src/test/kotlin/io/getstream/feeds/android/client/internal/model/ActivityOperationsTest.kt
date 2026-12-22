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

package io.getstream.feeds.android.client.internal.model

import io.getstream.feeds.android.client.api.model.FeedId
import io.getstream.feeds.android.client.api.model.ShareData
import io.getstream.feeds.android.client.internal.test.TestData.activityData
import io.getstream.feeds.android.client.internal.test.TestData.activityResponse
import io.getstream.feeds.android.client.internal.test.TestData.bookmarkData
import io.getstream.feeds.android.client.internal.test.TestData.bookmarkFolderData
import io.getstream.feeds.android.client.internal.test.TestData.commentData
import io.getstream.feeds.android.client.internal.test.TestData.feedData
import io.getstream.feeds.android.client.internal.test.TestData.feedsReactionData
import io.getstream.feeds.android.client.internal.test.TestData.userResponse
import io.getstream.feeds.android.network.models.ShareResponse
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

internal class ActivityOperationsTest {

    @Test
    fun `update preserves data missing from WS events`() {
        val original =
            activityData(
                id = "a1",
                ownBookmarks = listOf(bookmarkData(activityId = "a1")),
                ownReactions = listOf(feedsReactionData(type = "like", userId = "me")),
                friendReactions = listOf(feedsReactionData(type = "love")),
                friendReactionCount = 2,
                currentFeed = feedData(),
            )
        val wsUpdate =
            activityData(id = "a1", feeds = listOf(FeedId("user", "u1"), FeedId("timeline", "u2")))

        val result = original.update(wsUpdate)

        assertEquals(original.ownBookmarks, result.ownBookmarks)
        assertEquals(original.ownReactions, result.ownReactions)
        assertEquals(original.friendReactions, result.friendReactions)
        assertEquals(original.friendReactionCount, result.friendReactionCount)
        assertEquals(original.currentFeed, result.currentFeed)
    }

    @Test
    fun `toModel maps position, reasons, shares and top-level comment count`() {
        val user = userResponse()
        val response =
            activityResponse()
                .copy(
                    position = 3,
                    reasons = listOf("following"),
                    topLevelCommentCount = 2,
                    latestShares = listOf(ShareResponse("a2", Date(1), user)),
                )

        val result = response.toModel()

        assertEquals(3, result.position)
        assertEquals(listOf("following"), result.reasons)
        assertEquals(2, result.topLevelCommentCount)
        assertEquals(listOf(ShareData("a2", Date(1), user.toModel())), result.latestShares)
    }

    @Test
    fun `toModel maps missing reasons and shares to empty lists`() {
        val result = activityResponse().toModel()

        assertEquals(null, result.position)
        assertEquals(emptyList<String>(), result.reasons)
        assertEquals(null, result.topLevelCommentCount)
        assertEquals(emptyList<ShareData>(), result.latestShares)
    }

    @Test
    fun `update keeps read-only fields the update does not carry`() {
        val original =
            activityData(id = "a1")
                .copy(position = 3, reasons = listOf("following"), topLevelCommentCount = 2)

        val result = original.update(activityData(id = "a1"))

        assertEquals(3, result.position)
        assertEquals(listOf("following"), result.reasons)
        assertEquals(2, result.topLevelCommentCount)
    }

    @Test
    fun `update takes read-only fields the update carries`() {
        val original =
            activityData(id = "a1")
                .copy(position = 3, reasons = listOf("following"), topLevelCommentCount = 2)
        val updated =
            activityData(id = "a1")
                .copy(position = 1, reasons = listOf("popular"), topLevelCommentCount = 5)

        val result = original.update(updated)

        assertEquals(1, result.position)
        assertEquals(listOf("popular"), result.reasons)
        assertEquals(5, result.topLevelCommentCount)
    }

    @Test
    fun `removeOwnBookmarksInFolder never lowers the bookmark count below zero`() {
        val inFolder = bookmarkData(activityId = "a1", folder = bookmarkFolderData("folder-1"))
        val activity = activityData(id = "a1", ownBookmarks = listOf(inFolder))

        val result = activity.removeOwnBookmarksInFolder("folder-1")

        assertEquals(emptyList<Any>(), result.ownBookmarks)
        assertEquals(0, result.bookmarkCount)
    }

    @Test
    fun `removeOwnBookmarksInFolder keeps an activity with no bookmark in the folder`() {
        val activity = activityData(id = "a1", ownBookmarks = listOf(bookmarkData("a1")))

        assertEquals(activity, activity.removeOwnBookmarksInFolder("folder-1"))
    }

    @Test
    fun `update keeps hidden, because only queries return it`() {
        val original = activityData(id = "a1", hidden = true)

        val result = original.update(activityData(id = "a1", text = "Edited"))

        assertEquals(true, result.hidden)
        assertEquals("Edited", result.text)
    }

    @Test
    fun `update keeps the own reactions of the comments that are already loaded`() {
        val reaction = feedsReactionData("c1")
        val loaded = commentData("c1", ownReactions = listOf(reaction))
        val original = activityData(id = "a1", comments = listOf(loaded))
        val updatedLoaded =
            commentData("c1", text = "Edited", ownReactions = listOf(feedsReactionData("other")))
        val added = commentData("c2")

        val result =
            original.update(activityData(id = "a1", comments = listOf(added, updatedLoaded)))

        val expected = listOf(added, updatedLoaded.copy(ownReactions = listOf(reaction)))
        assertEquals(expected, result.comments)
    }

    @Test
    fun `update drops the comments the update does not carry`() {
        val original = activityData(id = "a1", comments = listOf(commentData("c1")))

        val result = original.update(activityData(id = "a1", comments = emptyList()))

        assertEquals(emptyList<Any>(), result.comments)
    }

    @Test
    fun `update keeps the own data of the parent that is already loaded`() {
        val reaction = feedsReactionData("p1")
        val bookmark = bookmarkData(activityId = "p1")
        val loadedParent =
            activityData(
                id = "p1",
                ownBookmarks = listOf(bookmark),
                ownReactions = listOf(reaction),
                hidden = true,
            )
        val original = activityData(id = "a1").copy(parent = loadedParent)
        val updatedParent =
            activityData(id = "p1", text = "Edited", ownReactions = listOf(feedsReactionData("x")))

        val result = original.update(activityData(id = "a1").copy(parent = updatedParent))

        val expected =
            updatedParent.copy(
                ownBookmarks = listOf(bookmark),
                ownReactions = listOf(reaction),
                hidden = true,
            )
        assertEquals(expected, result.parent)
    }

    @Test
    fun `update takes a different parent as the update carries it`() {
        val loadedParent = activityData(id = "p1", ownReactions = listOf(feedsReactionData("p1")))
        val original = activityData(id = "a1").copy(parent = loadedParent)
        val otherParent = activityData(id = "p2")

        val result = original.update(activityData(id = "a1").copy(parent = otherParent))

        assertEquals(otherParent, result.parent)
    }

    @Test
    fun `update drops the parent the update does not carry`() {
        val original = activityData(id = "a1").copy(parent = activityData(id = "p1"))

        val result = original.update(activityData(id = "a1"))

        assertEquals(null, result.parent)
    }

    @Test
    fun `refreshWith takes the parent as it is fetched`() {
        val loadedParent = activityData(id = "p1", ownReactions = listOf(feedsReactionData("p1")))
        val original = activityData(id = "a1").copy(parent = loadedParent)
        val fetchedParent = activityData(id = "p1")

        val result = original.refreshWith(activityData(id = "a1").copy(parent = fetchedParent))

        assertEquals(fetchedParent, result.parent)
    }

    @Test
    fun `refreshWith takes the comments as they are fetched`() {
        val loaded = commentData("c1", ownReactions = listOf(feedsReactionData("c1")))
        val original = activityData(id = "a1", comments = listOf(loaded))
        val fetched = commentData("c1")

        val result = original.refreshWith(activityData(id = "a1", comments = listOf(fetched)))

        assertEquals(listOf(fetched), result.comments)
    }

    @Test
    fun `update takes preview, because the backend sets it per recipient`() {
        val original = activityData(id = "a1").copy(preview = true)

        val result = original.update(activityData(id = "a1").copy(preview = false))

        assertEquals(false, result.preview)
    }

    @Test
    fun `update keeps a visible activity visible`() {
        val original = activityData(id = "a1", hidden = false)

        val result = original.update(activityData(id = "a1", hidden = true))

        assertEquals(false, result.hidden)
    }

    @Test
    fun `update keeps read-time state the update does not carry`() {
        val original =
            activityData(id = "a1", isRead = true, isSeen = true, isWatched = true)
                .copy(scoreVars = mapOf("decay" to 0.5), selectorSource = "following")

        val result = original.update(activityData(id = "a1"))

        assertEquals(true, result.isRead)
        assertEquals(true, result.isSeen)
        assertEquals(true, result.isWatched)
        assertEquals(mapOf("decay" to 0.5), result.scoreVars)
        assertEquals("following", result.selectorSource)
    }

    @Test
    fun `update takes read-time state the update carries`() {
        val original =
            activityData(id = "a1", isRead = true, isSeen = true, isWatched = true)
                .copy(scoreVars = mapOf("decay" to 0.5), selectorSource = "following")
        val updated =
            activityData(id = "a1", isRead = false, isSeen = false, isWatched = false)
                .copy(scoreVars = mapOf("decay" to 0.9), selectorSource = "popular")

        val result = original.update(updated)

        assertEquals(false, result.isRead)
        assertEquals(false, result.isSeen)
        assertEquals(false, result.isWatched)
        assertEquals(mapOf("decay" to 0.9), result.scoreVars)
        assertEquals("popular", result.selectorSource)
    }

    @Test
    fun `updateWithParentIf updates the activity that matches and leaves its parent`() {
        val repost = activityData("repost").copy(parent = activityData("parent"))

        val result = repost.updateWithParentIf({ it.id == "repost" }) { it.copy(text = "Updated") }

        assertEquals(repost.copy(text = "Updated"), result)
    }

    @Test
    fun `updateWithParentIf updates the parent that matches and leaves the activity`() {
        val parent = activityData("parent")
        val repost = activityData("repost").copy(parent = parent)

        val result = repost.updateWithParentIf({ it.id == "parent" }) { it.copy(text = "Updated") }

        assertEquals(repost.copy(parent = parent.copy(text = "Updated")), result)
    }

    @Test
    fun `updateWithParentIf updates both when both match`() {
        val parent = activityData("parent")
        val repost = activityData("repost").copy(parent = parent)

        val result = repost.updateWithParentIf({ true }) { it.copy(text = "Updated") }

        val expected = repost.copy(text = "Updated", parent = parent.copy(text = "Updated"))
        assertEquals(expected, result)
    }

    @Test
    fun `updateWithParentIf leaves an activity without a match as it is`() {
        val repost = activityData("repost").copy(parent = activityData("parent"))
        val plain = activityData("plain")

        assertSame(repost, repost.updateWithParentIf({ it.id == "other" }) { it.copy(text = "") })
        assertSame(plain, plain.updateWithParentIf({ it.id == "other" }) { it.copy(text = "") })
    }

    @Test
    fun `updateParentIf keeps a preview parent when the update makes it the full activity`() {
        val repost =
            activityData("repost").copy(parent = activityData("parent").copy(preview = true))

        val result = repost.updateParentIf({ true }) { it.copy(text = "Full", preview = false) }

        assertEquals(repost, result)
    }

    @Test
    fun `updateParentIf updates a preview parent when the update keeps it a preview`() {
        val parent = activityData("parent").copy(preview = true)
        val repost = activityData("repost").copy(parent = parent)

        val result = repost.updateParentIf({ true }) { it.copy(hidden = true) }

        assertEquals(repost.copy(parent = parent.copy(hidden = true)), result)
    }

    @Test
    fun `update keeps a preview parent when the update carries the full one`() {
        val preview = activityData("parent").copy(preview = true)
        val repost = activityData("repost").copy(parent = preview)
        val updated =
            activityData("repost", text = "Edited")
                .copy(parent = activityData("parent", text = "Full text"))

        val result = repost.update(updated)

        assertEquals("Edited", result.text)
        assertEquals(preview, result.parent)
    }
}
