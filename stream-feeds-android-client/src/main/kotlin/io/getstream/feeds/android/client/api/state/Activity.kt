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

package io.getstream.feeds.android.client.api.state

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
import io.getstream.feeds.android.network.models.ActivityFeedbackRequest
import io.getstream.feeds.android.network.models.AddCommentReactionRequest
import io.getstream.feeds.android.network.models.CastPollVoteRequest
import io.getstream.feeds.android.network.models.CreatePollOptionRequest
import io.getstream.feeds.android.network.models.UpdateCommentRequest
import io.getstream.feeds.android.network.models.UpdatePollOptionRequest
import io.getstream.feeds.android.network.models.UpdatePollPartialRequest
import io.getstream.feeds.android.network.models.UpdatePollRequest

/**
 * A class representing a single activity in a feed.
 *
 * This class provides methods to interact with an activity including fetching its data, managing
 * comments, handling reactions, and working with polls. It maintains an observable state that
 * automatically updates when WebSocket events are received.
 */
public interface Activity {

    /** The unique identifier of this activity. */
    public val activityId: String

    /** The feed id for the activity. */
    public val fid: FeedId

    /** An observable object representing the current state of the activity. */
    public val state: ActivityState

    /**
     * Fetches the current state of the activity. This method retrieves the latest activity data
     * from the server and updates the local state.
     *
     * By default, this also loads the first page of the activity's comments into
     * [ActivityState.comments], requested at the same time as the activity. Pass `includeComments =
     * false` to fetch only the activity; the comments can still be loaded later with
     * [queryComments]. Until then, [ActivityState.comments] is incomplete: it holds only the
     * comments delivered through state update events (real-time events or mutations on this
     * activity), and [queryMoreComments] returns an empty list without making a request.
     *
     * @param includeComments Whether to also load the first page of comments. Defaults to `true`.
     * @return A [Result] containing the current [ActivityData] if successful, or an error if the
     *   activity request fails. Failing to load the comments does not fail the result.
     */
    public suspend fun get(includeComments: Boolean = true): Result<ActivityData>

    /**
     * Queries comments for this activity.
     *
     * @return A [Result] containing a list of [ThreadedCommentData] if successful, or an error if
     *   the operation fails.
     */
    public suspend fun queryComments(): Result<List<ThreadedCommentData>>

    /**
     * Loads the next page of comments if more are available.
     *
     * This method fetches additional comments using the pagination information from the previous
     * request. If no more comments are available, an empty array is returned.
     *
     * @param limit Optional limit for the number of comments to fetch. If not specified, uses the
     *   limit from the original query.
     * @return A [Result] containing a list of [ThreadedCommentData] if successful, or an error if
     *   the operation fails. If no more comments are available, an empty list is returned.
     */
    public suspend fun queryMoreComments(limit: Int? = null): Result<List<ThreadedCommentData>>

    /**
     * Retrieves a specific comment by its identifier.
     *
     * @param commentId The unique identifier of the comment to retrieve.
     * @return A [Result] containing the [CommentData] if successful, or an error if the operation
     *   fails.
     */
    public suspend fun getComment(commentId: String): Result<CommentData>

    /**
     * Adds a new comment to the activity.
     *
     * @param request The request object containing the details of the comment to be added.
     * @return A [Result] containing the newly created [CommentData] if successful, or an error if
     *   the operation fails.
     */
    public suspend fun addComment(
        request: ActivityAddCommentRequest,
        attachmentUploadProgress: ((FeedUploadPayload, Double) -> Unit)? = null,
    ): Result<CommentData>

    /**
     * Adds multiple comments to the activity in a single batch operation.
     *
     * @param requests A list of [ActivityAddCommentRequest] objects, each representing a comment to
     *   be added.
     * @return A [Result] containing a list of [CommentData] for each successfully added comment, or
     *   an error if the operation fails.
     */
    public suspend fun addCommentsBatch(
        requests: List<ActivityAddCommentRequest>,
        attachmentUploadProgress: ((FeedUploadPayload, Double) -> Unit)? = null,
    ): Result<List<CommentData>>

    /**
     * Deletes a comment from the activity.
     *
     * @param commentId The unique identifier of the comment to be deleted.
     * @param hardDelete If true, the comment will be permanently deleted. Otherwise, it will be
     *   soft-deleted.
     * @param deleteNotificationActivity If `true`, removes the corresponding notification activity.
     * @return A [Result] indicating success or failure of the deletion operation.
     */
    public suspend fun deleteComment(
        commentId: String,
        hardDelete: Boolean? = null,
        deleteNotificationActivity: Boolean? = null,
    ): Result<Unit>

    /**
     * Updates an existing comment in the activity.
     *
     * @param commentId The unique identifier of the comment to be updated.
     * @param request The request object containing the updated details of the comment.
     * @return A [Result] containing the updated [CommentData] if successful, or an error if the
     *   operation fails.
     */
    public suspend fun updateComment(
        commentId: String,
        request: UpdateCommentRequest,
    ): Result<CommentData>

    /**
     * Adds a reaction to a comment.
     *
     * @param commentId The unique identifier of the comment to which the reaction is added.
     * @param request The request object containing the details of the reaction to be added.
     * @return A [Result] containing the [FeedsReactionData] if successful, or an error if the
     *   operation fails.
     */
    public suspend fun addCommentReaction(
        commentId: String,
        request: AddCommentReactionRequest,
    ): Result<FeedsReactionData>

    /**
     * Removes a reaction from a comment.
     *
     * @param commentId The unique identifier of the comment from which the reaction is removed.
     * @param type The type of the reaction to be removed.
     * @param deleteNotificationActivity If `true`, removes the corresponding notification activity.
     * @return A [Result] containing the updated [FeedsReactionData] if successful, or an error if
     *   the operation fails.
     */
    public suspend fun deleteCommentReaction(
        commentId: String,
        type: String,
        deleteNotificationActivity: Boolean? = null,
    ): Result<FeedsReactionData>

    /**
     * Submits feedback for this activity.
     *
     * Example:
     * ```
     * // Hide an activity
     * activity.activityFeedback(ActivityFeedbackRequest(hide = true))
     *
     * // Unhide an activity
     * activity.activityFeedback(ActivityFeedbackRequest(hide = false))
     * ```
     *
     * @param request The feedback request to be submitted.
     * @return A [Result] indicating success or failure of the operation.
     */
    public suspend fun activityFeedback(request: ActivityFeedbackRequest): Result<Unit>

    /**
     * Translates the text of the activity and stores the translation.
     *
     * @param language The language code to translate to, for example `fr`.
     * @return A [Result] containing the [ActivityData] with the translation in
     *   [ActivityData.translations] if successful, or an error if the operation fails.
     */
    public suspend fun translate(language: String): Result<ActivityData>

    /**
     * Translates the text of a comment and stores the translation.
     *
     * @param commentId The unique identifier of the comment to translate.
     * @param language The language code to translate to, for example `fr`.
     * @return A [Result] containing the [CommentData] with the translation in
     *   [CommentData.translations] if successful, or an error if the operation fails.
     */
    public suspend fun translateComment(commentId: String, language: String): Result<CommentData>

    /**
     * Pins an activity in the feed.
     *
     * @return A [Result] indicating success or failure of the pinning operation.
     */
    public suspend fun pin(): Result<Unit>

    /**
     * Unpins an activity from the feed.
     *
     * @return A [Result] indicating success or failure of the unpinning operation.
     */
    public suspend fun unpin(): Result<Unit>

    /**
     * Closes a poll, preventing further votes.
     *
     * @return A [Result] containing the updated [PollData] if successful, or an error if the
     *   operation fails.
     */
    public suspend fun closePoll(): Result<PollData>

    /**
     * Deletes the activity from the feed.
     *
     * @return A [Result] indicating success or failure of the deletion operation.
     */
    public suspend fun deletePoll(): Result<Unit>

    /**
     * Gets a specific poll by its identifier.
     *
     * @return A [Result] containing the [PollData] if successful, or an error if the operation
     *   fails.
     */
    public suspend fun getPoll(): Result<PollData>

    /**
     * Updates a poll with partial data.
     *
     * @param request The request containing the partial update data.
     * @return A [Result] containing the updated [PollData] if successful, or an error if the
     *   operation fails.
     */
    public suspend fun updatePollPartial(request: UpdatePollPartialRequest): Result<PollData>

    /**
     * Updates a poll.
     *
     * @param request The request containing the update data.
     * @return A [Result] containing the updated [PollData] if successful, or an error if the
     *   operation fails.
     */
    public suspend fun updatePoll(request: UpdatePollRequest): Result<PollData>

    /**
     * Creates a new option for a poll.
     *
     * @param request The request containing the details of the poll option to be created.
     * @return A [Result] containing the newly created [PollOptionData] if successful, or an error
     *   if the operation fails.
     */
    public suspend fun createPollOption(request: CreatePollOptionRequest): Result<PollOptionData>

    /**
     * Removes a poll option.
     *
     * @param optionId The unique identifier of the poll option to be removed.
     * @return A [Result] indicating success or failure of the deletion operation.
     */
    public suspend fun deletePollOption(optionId: String): Result<Unit>

    /**
     * Retrieves a specific poll option by its identifier.
     *
     * @param optionId The unique identifier of the poll option to retrieve.
     * @return A [Result] containing the [PollOptionData] if successful, or an error if the
     *   operation fails.
     */
    public suspend fun getPollOption(optionId: String): Result<PollOptionData>

    /**
     * Updates a poll option.
     *
     * @param request The request containing the updated details of the poll option.
     * @return A [Result] containing the updated [PollOptionData] if successful, or an error if the
     *   operation fails.
     */
    public suspend fun updatePollOption(request: UpdatePollOptionRequest): Result<PollOptionData>

    /**
     * Casts a vote in a poll.
     *
     * @param request The request containing the vote data.
     * @return A [Result] containing the updated [PollVoteData] if successful, 'null' if the vote
     *   was not created, or an error if the operation fails.
     */
    public suspend fun castPollVote(request: CastPollVoteRequest): Result<PollVoteData?>

    /**
     * Removes a vote from a poll.
     *
     * @param voteId The unique identifier of the vote to be removed.
     * @return A [Result] containing the deleted [PollVoteData] if successful, 'null' if the vote
     *   was not found, or an error if the operation fails.
     */
    public suspend fun deletePollVote(voteId: String): Result<PollVoteData?>
}
