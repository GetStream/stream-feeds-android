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

import android.content.Context
import android.os.Build
import io.getstream.android.core.api.StreamClient
import io.getstream.android.core.api.authentication.StreamTokenManager
import io.getstream.android.core.api.authentication.StreamTokenProvider
import io.getstream.android.core.api.log.StreamLoggerProvider
import io.getstream.android.core.api.model.StreamUser
import io.getstream.android.core.api.model.config.StreamClientSerializationConfig
import io.getstream.android.core.api.model.config.StreamComponentProvider
import io.getstream.android.core.api.model.config.StreamHttpConfig
import io.getstream.android.core.api.model.config.StreamSocketConfig
import io.getstream.android.core.api.model.exceptions.StreamClientException
import io.getstream.android.core.api.model.value.StreamApiKey
import io.getstream.android.core.api.model.value.StreamHttpClientInfoHeader
import io.getstream.android.core.api.model.value.StreamUserId
import io.getstream.android.core.api.model.value.StreamWsUrl
import io.getstream.android.core.api.processing.StreamRetryProcessor
import io.getstream.android.core.api.processing.StreamSerialProcessingQueue
import io.getstream.android.core.api.processing.StreamSingleFlightProcessor
import io.getstream.android.core.api.serialization.StreamEventSerialization
import io.getstream.android.core.api.socket.StreamConnectionIdHolder
import io.getstream.android.core.api.socket.StreamWebSocketFactory
import io.getstream.android.core.api.socket.monitor.StreamHealthMonitor
import io.getstream.android.core.api.subscribe.StreamSubscriptionManager
import io.getstream.feeds.android.client.BuildConfig
import io.getstream.feeds.android.client.api.FeedsClient
import io.getstream.feeds.android.client.api.file.FeedUploader
import io.getstream.feeds.android.client.api.model.FeedsConfig
import io.getstream.feeds.android.client.api.model.User
import io.getstream.feeds.android.client.internal.client.reconnect.FeedWatchHandler
import io.getstream.feeds.android.client.internal.client.reconnect.ReconnectionRefetchHandler
import io.getstream.feeds.android.client.internal.file.StreamFeedUploader
import io.getstream.feeds.android.client.internal.http.FeedsSingleFlightApi
import io.getstream.feeds.android.client.internal.http.createHttpConfig
import io.getstream.feeds.android.client.internal.http.createRetrofit
import io.getstream.feeds.android.client.internal.logging.createLoggerProvider
import io.getstream.feeds.android.client.internal.repository.ActivitiesRepositoryImpl
import io.getstream.feeds.android.client.internal.repository.BookmarksRepositoryImpl
import io.getstream.feeds.android.client.internal.repository.CollectionsRepositoryImpl
import io.getstream.feeds.android.client.internal.repository.CommentsRepositoryImpl
import io.getstream.feeds.android.client.internal.repository.CommonRepositoryImpl
import io.getstream.feeds.android.client.internal.repository.DevicesRepositoryImpl
import io.getstream.feeds.android.client.internal.repository.FeedOwnValuesRepositoryImpl
import io.getstream.feeds.android.client.internal.repository.FeedsRepositoryImpl
import io.getstream.feeds.android.client.internal.repository.FilesRepositoryImpl
import io.getstream.feeds.android.client.internal.repository.ModerationRepositoryImpl
import io.getstream.feeds.android.client.internal.repository.PollsRepositoryImpl
import io.getstream.feeds.android.client.internal.serialization.FeedsMoshiJsonParser
import io.getstream.feeds.android.client.internal.state.event.StateEventEnricher
import io.getstream.feeds.android.client.internal.subscribe.StateUpdateEventListener
import io.getstream.feeds.android.network.apis.FeedsApi
import io.getstream.feeds.android.network.infrastructure.Serializer
import io.getstream.feeds.android.network.models.WSEvent
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.plus
import okhttp3.OkHttpClient
import retrofit2.create

/** Creates a [StreamClient] instance with the given configuration and dependencies. */
internal fun createStreamCoreClient(
    scope: CoroutineScope,
    context: Context,
    apiKey: StreamApiKey,
    user: StreamUser,
    wsUrl: StreamWsUrl,
    clientInfoHeader: StreamHttpClientInfoHeader,
    tokenProvider: StreamTokenProvider,
    httpConfig: StreamHttpConfig,
    feedsMoshiJsonParser: FeedsMoshiJsonParser,
    logProvider: StreamLoggerProvider,
): StreamClient {
    val singleFlight = StreamSingleFlightProcessor(scope)

    val socketConfig =
        StreamSocketConfig.jwt(url = wsUrl, apiKey = apiKey, clientInfoHeader = clientInfoHeader)

    val components =
        StreamComponentProvider(
            logProvider = logProvider,
            clientSubscriptionManager =
                StreamSubscriptionManager(
                    logger = logProvider.taggedLogger("SCClientSubscriptions"),
                    maxStrongSubscriptions = 250,
                    maxWeakSubscriptions = 250,
                ),
            tokenManager = StreamTokenManager(user.id, tokenProvider, singleFlight),
            singleFlight = singleFlight,
            serialQueue =
                StreamSerialProcessingQueue(
                    logger = logProvider.taggedLogger("SCSerialProcessing"),
                    scope = scope,
                ),
            connectionIdHolder = StreamConnectionIdHolder(),
            socketFactory =
                StreamWebSocketFactory(logger = logProvider.taggedLogger("SCWebSocketFactory")),
            healthMonitor =
                StreamHealthMonitor(
                    logger = logProvider.taggedLogger("SCHealthMonitor"),
                    scope = scope,
                ),
            // eventAggregator is left unset: core builds one from the event parser it already
            // holds, at the aggregation defaults on socketConfig.
        )

    return StreamClient(
        scope = scope,
        context = context,
        user = user,
        tokenProvider = tokenProvider,
        products = listOf("feeds"),
        socketConfig = socketConfig,
        serializationConfig =
            StreamClientSerializationConfig.json(
                serialization = feedsMoshiJsonParser,
                productEvents =
                    object : StreamEventSerialization<WSEvent> {
                        override fun serialize(data: WSEvent): Result<String> =
                            feedsMoshiJsonParser.toJson(data)

                        override fun deserialize(raw: String): Result<WSEvent> =
                            feedsMoshiJsonParser.fromJson(raw, WSEvent::class.java)
                    },
            ),
        httpConfig = httpConfig,
        components = components,
    )
}

/** Creates a [FeedsClient] instance with the given configuration and dependencies. */
internal fun createFeedsClient(
    context: Context,
    apiKey: StreamApiKey,
    user: User,
    tokenProvider: StreamTokenProvider,
    config: FeedsConfig,
): FeedsClient {
    val logProvider = createLoggerProvider(config.loggingConfig.customLogger)
    val logger = logProvider.taggedLogger("FeedsClient")

    // Setup coroutine scope for the client
    val clientScope =
        CoroutineScope(Dispatchers.Default) +
            SupervisorJob() +
            CoroutineExceptionHandler { coroutineContext, throwable ->
                logger.e(throwable) {
                    "[clientScope] Uncaught exception in coroutine $coroutineContext: $throwable"
                }
            }

    // Processing
    val singleFlight = StreamSingleFlightProcessor(clientScope)

    // User
    val userId = StreamUserId.fromString(user.id)
    val streamUser =
        StreamUser(
            id = userId,
            name = user.name,
            imageURL = user.imageURL,
            customData = user.customData,
        )

    // Setup network
    val endpointConfig = EndpointConfig.PRODUCTION // TODO: Make this configurable
    val clientInfoHeader =
        StreamHttpClientInfoHeader.create(
            product = BuildConfig.PRODUCT_NAME,
            productVersion = BuildConfig.PRODUCT_VERSION,
            os = "Android",
            apiLevel = Build.VERSION.SDK_INT,
            deviceModel = Build.MODEL,
        )
    // HTTP Configuration
    val okHttpBuilder = OkHttpClient.Builder()
    val httpConfig = createHttpConfig(okHttpBuilder, logProvider, config)

    val client =
        createStreamCoreClient(
            clientScope,
            context,
            apiKey,
            streamUser,
            StreamWsUrl.fromString(endpointConfig.wsUrl),
            clientInfoHeader,
            tokenProvider,
            httpConfig,
            FeedsMoshiJsonParser(Serializer.moshi),
            logProvider,
        )
    val okHttpClient = okHttpBuilder.build()
    val retrofit = createRetrofit(endpointConfig, okHttpClient)
    val feedsApi: FeedsApi = FeedsSingleFlightApi(retrofit.create(), singleFlight)
    val uploader: FeedUploader = config.customUploader ?: StreamFeedUploader(retrofit.create())

    val stateEventsSubscriptionManager =
        StreamSubscriptionManager<StateUpdateEventListener>(
            logProvider.taggedLogger("StateEventSubscriptions"),
            maxStrongSubscriptions = Integer.MAX_VALUE,
            maxWeakSubscriptions = Integer.MAX_VALUE,
        )

    val activitiesRepository = ActivitiesRepositoryImpl(feedsApi, uploader)
    val commonRepository = CommonRepositoryImpl(feedsApi)
    val bookmarksRepository = BookmarksRepositoryImpl(feedsApi)
    val commentsRepository = CommentsRepositoryImpl(feedsApi, uploader)
    val devicesRepository = DevicesRepositoryImpl(feedsApi)
    val feedsRepository = FeedsRepositoryImpl(feedsApi)
    val filesRepository = FilesRepositoryImpl(feedsApi)
    val moderationRepository = ModerationRepositoryImpl(feedsApi)
    val pollsRepository = PollsRepositoryImpl(feedsApi)
    val collectionsRepository = CollectionsRepositoryImpl(feedsApi)
    val feedOwnValuesRepository =
        FeedOwnValuesRepositoryImpl(
            batcher = FeedOwnValuesRepositoryImpl.createBatcher(clientScope),
            retryProcessor = StreamRetryProcessor(logProvider.taggedLogger("FeedOwnValues")),
            api = feedsApi,
            subscriptionManager = stateEventsSubscriptionManager,
        )
    val stateEventEnricher = StateEventEnricher(feedOwnValuesRepository)

    val moderation = ModerationImpl(moderationRepository)
    val errorBus = MutableSharedFlow<StreamClientException>(extraBufferCapacity = 100)

    val reconnectionRefetchHandler =
        ReconnectionRefetchHandler(
            connectionState = client.connectionState,
            // Like the state event listeners, there is one per state object in use
            refetchables =
                StreamSubscriptionManager(
                    logProvider.taggedLogger("RefetchSubscriptions"),
                    maxStrongSubscriptions = Integer.MAX_VALUE,
                    maxWeakSubscriptions = Integer.MAX_VALUE,
                ),
            logger = logProvider.taggedLogger("RefetchHandler"),
            scope = clientScope,
            enabled = config.refetchOnReconnect,
        )

    val feedWatchHandler =
        FeedWatchHandler(
            connectionState = client.connectionState,
            feedsRepository = feedsRepository,
            retryProcessor = StreamRetryProcessor(logProvider.taggedLogger("WatchHandler")),
            errorBus = errorBus,
            scope = clientScope,
            rewatchedByRefetch = reconnectionRefetchHandler::rewatchedFeeds,
        )

    // Build client
    return FeedsClientImpl(
        apiKey = apiKey,
        user = user,
        activitiesRepository = activitiesRepository,
        commonRepository = commonRepository,
        bookmarksRepository = bookmarksRepository,
        commentsRepository = commentsRepository,
        devicesRepository = devicesRepository,
        feedsRepository = feedsRepository,
        filesRepository = filesRepository,
        moderationRepository = moderationRepository,
        pollsRepository = pollsRepository,
        collectionsRepository = collectionsRepository,
        feedOwnValuesRepository = feedOwnValuesRepository,
        uploader = uploader,
        moderation = moderation,
        coreClient = client,
        feedsEventsSubscriptionManager =
            StreamSubscriptionManager(
                logProvider.taggedLogger("FeedEventSubscriptions"),
                maxStrongSubscriptions = Integer.MAX_VALUE,
                maxWeakSubscriptions = Integer.MAX_VALUE,
            ),
        stateEventsSubscriptionManager = stateEventsSubscriptionManager,
        stateEventEnricher = stateEventEnricher,
        feedWatchHandler = feedWatchHandler,
        reconnectionRefetchHandler = reconnectionRefetchHandler,
        errorBus = errorBus,
        scope = clientScope,
        logger = logger,
    )
}
