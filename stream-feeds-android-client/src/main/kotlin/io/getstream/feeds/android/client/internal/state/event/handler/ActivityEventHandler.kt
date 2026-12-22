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

package io.getstream.feeds.android.client.internal.state.event.handler

import io.getstream.feeds.android.client.internal.state.ActivityStateUpdates
import io.getstream.feeds.android.client.internal.state.event.StateUpdateEvent
import io.getstream.feeds.android.client.internal.subscribe.StateUpdateEventListener

/**
 * This class handles activity-related WebSocket events and updates the activity state accordingly.
 * It is responsible for processing incoming events related to activities, including reactions,
 * comments, bookmarks, polls (such as poll updates, poll votes, and poll closures), and other
 * activity updates or deletions.
 *
 * @param activityId The ID of the activity this handler is associated with.
 * @param currentUserId The ID of the current user, used to filter user-specific events.
 * @property state The instance that manages updates to the activity state.
 */
internal class ActivityEventHandler(
    private val activityId: String,
    private val currentUserId: String,
    private val state: ActivityStateUpdates,
) : StateUpdateEventListener {

    /**
     * Processes a state update event and updates the activity state.
     *
     * @param event The state update event to process.
     */
    override fun onEvent(event: StateUpdateEvent) {
        when (event) {
            is StateUpdateEvent.ActivityDeleted -> {
                if (event.activityId != activityId) return
                state.onActivityRemoved()
            }

            is StateUpdateEvent.ActivityUpdated -> {
                if (event.activity.id == activityId) {
                    state.onActivityUpdated(event.activity)
                } else {
                    state.onParentUpdated(event.activity)
                }
            }

            is StateUpdateEvent.ActivityHidden -> {
                if (event.activityId != activityId || event.userId != currentUserId) return
                state.onActivityHidden(event.activityId, event.hidden)
            }

            // The events below are not filtered by activity here: the state applies them to the
            // activity or to the parent it embeds as a repost, whichever they are about

            is StateUpdateEvent.ActivityReactionDeleted ->
                state.onReactionRemoved(event.reaction, event.activity)

            is StateUpdateEvent.ActivityReactionUpserted ->
                state.onReactionUpserted(event.reaction, event.activity, event.enforceUnique)

            is StateUpdateEvent.BookmarkAdded -> state.onBookmarkUpserted(event.bookmark)

            is StateUpdateEvent.BookmarkDeleted -> state.onBookmarkRemoved(event.bookmark)

            is StateUpdateEvent.BookmarkFolderDeleted ->
                state.onBookmarkFolderRemoved(event.folderId)

            is StateUpdateEvent.BookmarkUpdated -> state.onBookmarkUpserted(event.bookmark)

            is StateUpdateEvent.CommentAdded -> state.onCommentUpserted(event.comment)

            is StateUpdateEvent.CommentDeleted -> state.onCommentRemoved(event.comment)

            is StateUpdateEvent.CommentUpdated -> state.onCommentUpserted(event.comment)

            is StateUpdateEvent.CommentReactionDeleted ->
                state.onCommentReactionRemoved(event.comment, event.reaction)

            is StateUpdateEvent.CommentReactionUpserted ->
                state.onCommentReactionUpserted(event.comment, event.reaction, event.enforceUnique)

            is StateUpdateEvent.FeedOwnValuesUpdated -> state.onFeedOwnValuesUpdated(event.data)

            // The fid in poll events doesn't necessarily match all the feeds that contain the poll
            // so we can't early return here based on that.
            is StateUpdateEvent.PollDeleted -> state.onPollDeleted(event.pollId)

            is StateUpdateEvent.PollUpdated -> state.onPollUpdated(event.poll)

            is StateUpdateEvent.PollVoteCasted -> state.onPollVoteUpserted(event.poll, event.vote)

            is StateUpdateEvent.PollVoteChanged -> state.onPollVoteUpserted(event.poll, event.vote)

            is StateUpdateEvent.PollVoteRemoved -> state.onPollVoteRemoved(event.poll, event.vote)

            else -> {}
        }
    }
}
