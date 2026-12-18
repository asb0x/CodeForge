package io.codeforge.android.core.ai.network

import android.util.Log
import io.codeforge.android.core.ai.security.SecretRedactor
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.TimeUnit

/**
 * Interceptor that logs minimal request metadata while strictly redacting credentials, headers,
 * and query keys, and never logging prompt or completion bodies.
 */
class SafeHttpLoggingInterceptor(
    private val logger: (String) -> Unit = { msg -> runCatching { Log.d("CodeForgeAiHttp", msg) } },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val safeUrl = SecretRedactor.redactUrl(request.url.toString())
        val safeHeaders = (0 until request.headers.size).joinToString(", ") { i ->
            val name = request.headers.name(i)
            val value = SecretRedactor.redactHeaderValue(name, request.headers.value(i))
            "$name=$value"
        }
        val startNs = System.nanoTime()
        logger("--> ${request.method} $safeUrl headers=[$safeHeaders]")
        val response = chain.proceed(request)
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
        logger("<-- ${response.code} $safeUrl (${elapsedMs}ms)")
        return response
    }
}

object AiHttpClientFactory {
    /**
     * Builds an [OkHttpClient] using platform default TLS certificate & hostname verification.
     * Certificate-check bypasses are strictly prohibited.
     */
    fun create(
        connectTimeoutSeconds: Long = 20L,
        readTimeoutSeconds: Long = 120L,
        writeTimeoutSeconds: Long = 30L,
        loggingInterceptor: Interceptor = SafeHttpLoggingInterceptor(),
    ): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(connectTimeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(readTimeoutSeconds, TimeUnit.SECONDS)
        .writeTimeout(writeTimeoutSeconds, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .addInterceptor(loggingInterceptor)
        .build()
}
