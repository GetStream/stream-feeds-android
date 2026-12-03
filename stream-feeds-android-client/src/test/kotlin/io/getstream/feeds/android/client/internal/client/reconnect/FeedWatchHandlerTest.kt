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

package io.getstream.feeds.android.client.internal.client.reconnect

import app.cash.turbine.test
import io.getstream.android.core.api.model.connection.StreamConnectionState
import io.getstream.android.core.api.model.exceptions.StreamClientException
import io.getstream.android.core.api.model.retry.StreamRetryAttemptInfo
import io.getstream.android.core.api.model.retry.StreamRetryPolicy
import io.getstream.android.core.api.processing.StreamRetryProcessor
import io.getstream.android.core.result.runSafely
import io.getstream.feeds.android.client.api.model.FeedId
import io.getstream.feeds.android.client.api.state.query.FeedQuery
import io.getstream.feeds.android.client.internal.repository.FeedsRepository
import io.getstream.feeds.android.client.internal.repository.GetOrCreateInfo
import io.mockk.called
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal class FeedWatchHandlerTest {
    private val connectionEvents = MutableSharedFlow<StreamConnectionState>()
    private val feedsRepository: FeedsRepository = mockk()
    private val retryProcessor: StreamRetryProcessor = TestRetryProcessor()
    private val errorBus = MutableSharedFlow<StreamClientException>()
    private val scope = TestScope(UnconfinedTestDispatcher())

    private var rewatchedByRefetch = emptySet<FeedId>()

    private val handler =
        FeedWatchHandler(
            connectionState = connectionEvents,
            feedsRepository = feedsRepository,
            retryProcessor = retryProcessor,
            errorBus = errorBus,
            scope = scope,
            rewatchedByRefetch = { rewatchedByRefetch },
        )

    @Test
    fun `on connected event, query feeds that are still being watched`() = runTest {
        coEvery { feedsRepository.getOrCreateFeed(any()) } returns Result.success(mockk())
        val id1 = FeedId("group", "id1")
        val id2 = FeedId("group", "id2")
        val id3 = FeedId("group", "id3")

        handler.onStartWatching(id1)
        handler.onStartWatching(id2)
        handler.onStartWatching(id3)
        handler.onStopWatching(id2)

        connectionEvents.emit(StreamConnectionState.Connected(mockk(), "connection-id"))

        coVerify {
            feedsRepository.getOrCreateFeed(rewatchQuery(id1))
            feedsRepository.getOrCreateFeed(rewatchQuery(id3))
        }
    }

    @Test
    fun `on connected event when query fails, post error`() = runTest {
        coEvery { feedsRepository.queryFeeds(any()) } returns Result.failure(Exception())
        val id1 = FeedId("group", "id1")
        val id2 = FeedId("group", "id2")
        handler.onStartWatching(id1)
        handler.onStartWatching(id2)

        errorBus.test {
            connectionEvents.emit(StreamConnectionState.Connected(mockk(), "connection-id"))

            val erroredIds =
                setOf(
                    (awaitItem() as? StreamFeedRewatchException)?.id,
                    (awaitItem() as? StreamFeedRewatchException)?.id,
                )
            assertEquals(setOf(id1, id2), erroredIds)
        }
    }

    @Test
    fun `on reconnection, skip the feeds that the refetch watches again`() = runTest {
        coEvery { feedsRepository.getOrCreateFeed(any()) } returns Result.success(mockk())
        val id1 = FeedId("group", "id1")
        val id2 = FeedId("group", "id2")
        handler.onStartWatching(id1)
        handler.onStartWatching(id2)
        rewatchedByRefetch = setOf(id1)

        connectionEvents.emit(StreamConnectionState.Connected(mockk(), "connection-1"))
        connectionEvents.emit(StreamConnectionState.Connected(mockk(), "connection-2"))

        // No refetch runs on the first connection, so both are watched there
        coVerify(exactly = 1) { feedsRepository.getOrCreateFeed(rewatchQuery(id1)) }
        coVerify(exactly = 2) { feedsRepository.getOrCreateFeed(rewatchQuery(id2)) }
    }

    @Test
    fun `on rewatch with a request, return its result`() = runTest {
        val id = FeedId("group", "id1")
        val info: GetOrCreateInfo = mockk()

        val result = handler.rewatch(id) { info }

        assertEquals(Result.success(info), result)
    }

    @Test
    fun `on rewatch with a request that fails, post error`() = runTest {
        val id = FeedId("group", "id1")

        errorBus.test {
            val result = handler.rewatch(id) { error("failed") }

            assertEquals(id, (awaitItem() as? StreamFeedRewatchException)?.id)
            assertEquals(true, result.isFailure)
        }
    }

    @Test
    fun `on isWatching, return whether the feed is being watched`() {
        val id = FeedId("group", "id1")
        handler.onStartWatching(id)

        assertEquals(true, handler.isWatching(id))
        handler.onStopWatching(id)
        assertEquals(false, handler.isWatching(id))
    }

    @Test
    fun `on non-connected event, do nothing`() = runTest {
        val id1 = FeedId("group", "id1")
        handler.onStartWatching(id1)

        listOf(
                StreamConnectionState.Idle,
                StreamConnectionState.Connecting.Opening("user-id"),
                StreamConnectionState.Connecting.Authenticating("user-id"),
                StreamConnectionState.Disconnected(),
            )
            .forEach { connectionEvents.emit(it) }

        verify { feedsRepository wasNot called }
    }

    private class TestRetryProcessor : StreamRetryProcessor {
        override suspend fun <T> retry(
            policy: StreamRetryPolicy,
            block: suspend (attempt: StreamRetryAttemptInfo) -> T,
        ): Result<T> = runSafely {
            block(StreamRetryAttemptInfo(attempt = 1, currentDelay = 0, policy = policy))
        }
    }

    private fun rewatchQuery(id: FeedId) = FeedQuery(id, followerLimit = 0, followingLimit = 0)
}
