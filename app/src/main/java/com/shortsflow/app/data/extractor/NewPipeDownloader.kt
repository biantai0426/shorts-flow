package com.shortsflow.app.data.extractor

import com.shortsflow.app.data.auth.AuthCookieStore
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException

class NewPipeDownloader(
    private val client: OkHttpClient,
    private val authCookieStore: AuthCookieStore
) : Downloader() {

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val YOUTUBE_CONSENT_COOKIE = "SOCS=CAI"
    }

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val httpMethod = request.httpMethod()
        val url = request.url()
        val headers = request.headers()
        val dataToSend = request.dataToSend()

        val requestBody = when {
            dataToSend != null -> dataToSend.toRequestBody(null)
            httpMethod.equals("POST", ignoreCase = true) ||
                httpMethod.equals("PUT", ignoreCase = true) ->
                ByteArray(0).toRequestBody("application/octet-stream".toMediaTypeOrNull())
            else -> null
        }

        val builder = okhttp3.Request.Builder()
            .method(httpMethod, requestBody)
            .url(url)
            .header("User-Agent", USER_AGENT)

        var hasCookie = false
        for ((headerName, headerValues) in headers) {
            if (headerName.equals("Cookie", ignoreCase = true)) {
                hasCookie = true
            }
            if (headerValues.size > 1) {
                builder.removeHeader(headerName)
                for (value in headerValues) {
                    builder.addHeader(headerName, value)
                }
            } else if (headerValues.size == 1) {
                builder.header(headerName, headerValues[0])
            }
        }

        if (url.contains("youtube.com")) {
            val authCookie = authCookieStore.getCookieHeader()
            if (!authCookie.isNullOrBlank()) {
                builder.header("Cookie", "$authCookie; $YOUTUBE_CONSENT_COOKIE")
                authCookieStore.buildAuthorizationHeader()?.let { authHeader ->
                    builder.header("Authorization", authHeader)
                    builder.header("X-Origin", AuthCookieStore.YOUTUBE_ORIGIN)
                    builder.header("Origin", AuthCookieStore.YOUTUBE_ORIGIN)
                    builder.header("X-Goog-AuthUser", "0")
                }
            } else if (!hasCookie) {
                builder.header("Cookie", YOUTUBE_CONSENT_COOKIE)
            }
        }

        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested", url)
            }
            val bodyString = response.body?.string() ?: ""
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
}
