package com.jittube.app.data

import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.util.concurrent.TimeUnit

class OkHttpDownloader private constructor(
    val client: OkHttpClient
) : Downloader() {

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val httpMethod = request.httpMethod()
        val url = request.url()
        val headers = request.headers()
        val dataToSend = request.dataToSend()

        val requestBuilder = okhttp3.Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)

        for ((headerName, headerValues) in headers) {
            if (headerValues.size > 1) {
                requestBuilder.removeHeader(headerName)
                for (value in headerValues) {
                    requestBuilder.addHeader(headerName, value)
                }
            } else if (headerValues.size == 1) {
                requestBuilder.header(headerName, headerValues[0])
            }
        }

        val body = dataToSend?.toRequestBody(null)
        when (httpMethod) {
            "POST" -> requestBuilder.post(body ?: ByteArray(0).toRequestBody(null))
            "PUT" -> requestBuilder.put(body ?: ByteArray(0).toRequestBody(null))
            "HEAD" -> requestBuilder.head()
            "DELETE" -> requestBuilder.delete(body)
            else -> requestBuilder.get()
        }

        client.newCall(requestBuilder.build()).execute().use { response ->
            if (response.code == 429) {
                throw ReCaptchaException("Too many requests — retrying shortly", url)
            }
            val responseBody = response.body?.string() ?: ""
            val latestUrl = response.request.url.toString()
            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                responseBody,
                latestUrl
            )
        }
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        @Volatile
        private var instance: OkHttpDownloader? = null

        private val retryInterceptor = Interceptor { chain ->
            val req = chain.request()
            var lastErr: IOException? = null
            var attempt = 0
            while (attempt < 3) {
                try {
                    val res = chain.proceed(req)
                    if (res.code == 502 || res.code == 503 || res.code == 504) {
                        res.close()
                        attempt++
                        if (attempt < 3) {
                            try { Thread.sleep(300L * attempt) } catch (_: InterruptedException) {}
                            continue
                        }
                    }
                    return@Interceptor res
                } catch (e: IOException) {
                    lastErr = e
                    attempt++
                    if (attempt < 3) {
                        try { Thread.sleep(300L * attempt) } catch (_: InterruptedException) {}
                    }
                }
            }
            throw lastErr ?: IOException("Network error")
        }

        fun getInstance(): OkHttpDownloader {
            return instance ?: synchronized(this) {
                instance ?: OkHttpDownloader(
                    OkHttpClient.Builder()
                        .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
                        .connectTimeout(8, TimeUnit.SECONDS)
                        .readTimeout(16, TimeUnit.SECONDS)
                        .writeTimeout(12, TimeUnit.SECONDS)
                        .retryOnConnectionFailure(true)
                        .followRedirects(true)
                        .followSslRedirects(true)
                        .addInterceptor(retryInterceptor)
                        .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
                        .build()
                ).also { instance = it }
            }
        }
    }
}
