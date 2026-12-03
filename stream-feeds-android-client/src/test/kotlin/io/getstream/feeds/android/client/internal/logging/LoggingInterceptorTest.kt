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

package io.getstream.feeds.android.client.internal.logging

import io.getstream.android.core.api.log.StreamLogger
import io.getstream.android.core.api.log.StreamLoggerProvider
import io.getstream.feeds.android.client.api.logging.HttpLoggingLevel
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
internal class LoggingInterceptorTest(private val level: HttpLoggingLevel) {

    @Test
    fun `on a request with a user token, then log the headers without the token`() {
        val logger = RecordingLogger()
        val client =
            OkHttpClient.Builder()
                .addInterceptor(createLoggingInterceptor(logger.asProvider(), level))
                // Answers in place of the network, so the test makes no connection.
                .addInterceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("{}".toResponseBody())
                        .build()
                }
                .build()
        val request =
            Request.Builder()
                .url("https://example.com/api/v2/feeds")
                .header("Authorization", "the-user-jwt")
                .header("Stream-Auth-Type", "jwt")
                .build()

        client.newCall(request).execute().close()

        val log = logger.lines.joinToString("\n")
        assertFalse(log.contains("the-user-jwt"))
        assertTrue(log.contains("Authorization: ██"))
        assertTrue(log.contains("Stream-Auth-Type: jwt"))
    }

    private class RecordingLogger : StreamLogger {
        val lines = mutableListOf<String>()

        override fun log(
            level: StreamLogger.LogLevel,
            throwable: Throwable?,
            message: () -> String,
        ) {
            lines += message()
        }

        fun asProvider() =
            object : StreamLoggerProvider {
                override fun taggedLogger(tag: String): StreamLogger = this@RecordingLogger
            }
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun data(): Collection<Array<Any>> =
            listOf(arrayOf(HttpLoggingLevel.Headers), arrayOf(HttpLoggingLevel.Body))
    }
}
