package com.example.data.youtube

import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException

/**
 * Pure-JVM OkHttp Downloader adapter for NewPipeExtractor with YouTube consent cookie support.
 */
class OkHttpNewPipeDownloader(
    private val client: OkHttpClient
) : Downloader() {

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val httpMethod = request.httpMethod()
        val url = request.url()
        val headers = request.headers()
        val dataToSend = request.dataToSend()

        val requestBody = if (dataToSend != null) {
            dataToSend.toRequestBody(null)
        } else if (httpMethod.equals("POST", ignoreCase = true) ||
            httpMethod.equals("PUT", ignoreCase = true)
        ) {
            ByteArray(0).toRequestBody(null)
        } else {
            null
        }

        val builder = okhttp3.Request.Builder()
            .method(httpMethod, requestBody)
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "en-US,en;q=0.9")

        if (url.contains("youtube.com", ignoreCase = true)) {
            builder.header("Cookie", YOUTUBE_CONSENT_COOKIE)
        }

        for ((headerName, headerValues) in headers) {
            if (headerValues.size > 1) {
                builder.removeHeader(headerName)
                for (value in headerValues) {
                    builder.addHeader(headerName, value)
                }
            } else if (headerValues.size == 1) {
                builder.header(headerName, headerValues[0])
            }
        }

        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested by YouTube", url)
            }
            val bodyString = response.body?.string()
            val latestUrl = response.request.url.toString()
            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                bodyString,
                latestUrl
            )
        }
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"
        private const val YOUTUBE_CONSENT_COOKIE =
            "SOCS=CAESEwgDEgk2NDg4MTY3NjAaAmVuIAEaBgiA_LyaBg"
    }
}
