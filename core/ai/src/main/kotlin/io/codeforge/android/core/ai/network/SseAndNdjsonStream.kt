package io.codeforge.android.core.ai.network

import io.codeforge.android.core.ai.model.AiError
import io.codeforge.android.core.ai.security.SecretRedactor
import io.codeforge.android.core.common.CodeForgeDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.BufferedSource
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class SseFrame(
    val event: String?,
    val data: String,
)

enum class StreamProtocol { SSE, NDJSON }

/**
 * Streams SSE or NDJSON frames from an OkHttp [Request] with bounded retry on 429/5xx
 * and immediate [Call.cancel] when the downstream coroutine is cancelled.
 */
object StreamingHttpExecutor {

    suspend fun executeUnary(
        client: OkHttpClient,
        request: Request,
        dispatchers: CodeForgeDispatchers,
        timeoutSeconds: Int,
        retryPolicy: RetryPolicy = RetryPolicy(),
    ): Result<String> = withContext(dispatchers.io) {
        val scopedClient = client.newBuilder()
            .callTimeout(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        var attempt = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val call = scopedClient.newCall(request)
            val coroutineCancelled = AtomicBoolean(false)
            val cancelHandle = currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion {
                if (it != null) {
                    coroutineCancelled.set(true)
                    call.cancel()
                }
            }
            try {
                call.execute().use { response ->
                    val bodyText = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        return@withContext Result.success(bodyText)
                    }
                    val error = mapHttpError(response.code, response.header("Retry-After"), bodyText)
                    if (retryPolicy.shouldRetry(error, attempt, hasEmittedContent = false)) {
                        attempt++
                        retryPolicy.waitBeforeRetry(error, attempt - 1)
                        continue
                    }
                    return@withContext Result.failure(AiErrorException(error))
                }
            } catch (ce: CancellationException) {
                call.cancel()
                throw ce
            } catch (te: SocketTimeoutException) {
                val err = AiError.Timeout(te.message ?: "Request timed out")
                if (retryPolicy.shouldRetry(err, attempt, hasEmittedContent = false)) {
                    attempt++
                    retryPolicy.waitBeforeRetry(err, attempt - 1)
                    continue
                }
                return@withContext Result.failure(AiErrorException(err))
            } catch (io: IOException) {
                if (coroutineCancelled.get()) {
                    throw CancellationException("Request cancelled", io)
                }
                val err = if (isTimeoutException(io)) {
                    AiError.Timeout(io.message ?: "Request timed out")
                } else {
                    AiError.Network(SecretRedactor.redactText(io.message ?: "Network error"), io)
                }
                if (retryPolicy.shouldRetry(err, attempt, hasEmittedContent = false)) {
                    attempt++
                    retryPolicy.waitBeforeRetry(err, attempt - 1)
                    continue
                }
                return@withContext Result.failure(AiErrorException(err))
            } finally {
                cancelHandle?.dispose()
            }
        }
        @Suppress("UNREACHABLE_CODE")
        Result.failure(AiErrorException(AiError.Network("Unknown error")))
    }

    fun streamFrames(
        client: OkHttpClient,
        request: Request,
        protocol: StreamProtocol,
        dispatchers: CodeForgeDispatchers,
        timeoutSeconds: Int,
        retryPolicy: RetryPolicy = RetryPolicy(),
        parseErrorBody: (Int, String) -> String = { _, body -> body.take(300) },
    ): Flow<SseFrame> = channelFlow {
        val scopedClient = client.newBuilder()
            .callTimeout(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        var activeCall: Call? = null
        val coroutineCancelled = AtomicBoolean(false)
        val cancelHandle = currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                coroutineCancelled.set(true)
                activeCall?.cancel()
            }
        }
        var attempt = 0
        var hasEmittedFrame = false

        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val call = scopedClient.newCall(request)
                activeCall = call
                try {
                    call.execute().use { response ->
                        if (!response.isSuccessful) {
                            val errBody = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                            val parsedMsg = parseErrorBody(response.code, errBody)
                            val aiError = mapHttpError(response.code, response.header("Retry-After"), parsedMsg)
                            if (retryPolicy.shouldRetry(aiError, attempt, hasEmittedFrame)) {
                                attempt++
                                retryPolicy.waitBeforeRetry(aiError, attempt - 1)
                                return@use
                            }
                            throw AiErrorException(aiError)
                        }

                        val source = response.body?.source()
                            ?: throw AiErrorException(AiError.Network("Empty response stream"))

                        when (protocol) {
                            StreamProtocol.SSE -> readSse(source) { frame ->
                                hasEmittedFrame = true
                                send(frame)
                            }
                            StreamProtocol.NDJSON -> readNdjson(source) { frame ->
                                hasEmittedFrame = true
                                send(frame)
                            }
                        }
                        return@channelFlow
                    }
                } catch (ce: CancellationException) {
                    call.cancel()
                    throw ce
                } catch (ae: AiErrorException) {
                    throw ae
                } catch (te: SocketTimeoutException) {
                    val err = AiError.Timeout(te.message ?: "Stream timed out")
                    if (retryPolicy.shouldRetry(err, attempt, hasEmittedFrame)) {
                        attempt++
                        retryPolicy.waitBeforeRetry(err, attempt - 1)
                        continue
                    }
                    throw AiErrorException(err)
                } catch (io: IOException) {
                    if (coroutineCancelled.get()) {
                        throw CancellationException("Stream cancelled", io)
                    }
                    val err = if (isTimeoutException(io)) {
                        AiError.Timeout(io.message ?: "Stream timed out")
                    } else {
                        AiError.Network(SecretRedactor.redactText(io.message ?: "Stream IO failure"), io)
                    }
                    if (retryPolicy.shouldRetry(err, attempt, hasEmittedFrame)) {
                        attempt++
                        retryPolicy.waitBeforeRetry(err, attempt - 1)
                        continue
                    }
                    throw AiErrorException(err)
                }
            }
        } finally {
            cancelHandle?.dispose()
            activeCall?.cancel()
        }
    }.flowOn(dispatchers.io)

    private suspend fun readSse(
        source: BufferedSource,
        onFrame: suspend (SseFrame) -> Unit,
    ) {
        var currentEvent: String? = null
        val dataLines = mutableListOf<String>()

        while (!source.exhausted()) {
            currentCoroutineContext().ensureActive()
            val line = source.readUtf8Line() ?: break
            if (line.isEmpty()) {
                if (dataLines.isNotEmpty()) {
                    val payload = dataLines.joinToString("\n")
                    dataLines.clear()
                    val ev = currentEvent
                    currentEvent = null
                    if (payload == "[DONE]") return
                    onFrame(SseFrame(ev, payload))
                } else {
                    currentEvent = null
                }
                continue
            }
            if (line.startsWith(":")) continue
            when {
                line.startsWith("event:") -> currentEvent = line.removePrefix("event:").trim()
                line.startsWith("data:") -> {
                    val d = line.removePrefix("data:").let { if (it.startsWith(" ")) it.drop(1) else it }
                    dataLines += d
                }
            }
        }
        if (dataLines.isNotEmpty()) {
            val payload = dataLines.joinToString("\n")
            if (payload != "[DONE]") {
                onFrame(SseFrame(currentEvent, payload))
            }
        }
    }

    private suspend fun readNdjson(
        source: BufferedSource,
        onFrame: suspend (SseFrame) -> Unit,
    ) {
        while (!source.exhausted()) {
            currentCoroutineContext().ensureActive()
            val line = source.readUtf8Line()?.trim() ?: break
            if (line.isNotEmpty()) {
                onFrame(SseFrame(event = null, data = line))
            }
        }
    }

    private fun isTimeoutException(io: IOException): Boolean =
        io is SocketTimeoutException ||
            (io is InterruptedIOException && io.message?.contains("timeout", ignoreCase = true) == true)

    fun mapHttpError(statusCode: Int, retryAfterHeader: String?, bodyMessage: String): AiError {
        val safeMsg = SecretRedactor.redactText(bodyMessage.trim()).take(300)
        return when (statusCode) {
            401, 403 -> AiError.Auth(safeMsg.ifEmpty { "Authentication failed ($statusCode)" }, statusCode)
            429 -> AiError.RateLimited(
                message = safeMsg.ifEmpty { "Rate limit exceeded (429)" },
                retryAfterMs = RetryPolicy.parseRetryAfterMs(retryAfterHeader),
            )
            in 500..599 -> AiError.ServerError(
                message = safeMsg.ifEmpty { "Provider server error ($statusCode)" },
                statusCode = statusCode,
            )
            else -> AiError.BadRequest(
                message = safeMsg.ifEmpty { "HTTP error ($statusCode)" },
                statusCode = statusCode,
            )
        }
    }
}

class AiErrorException(val aiError: AiError) : RuntimeException(aiError.message)
