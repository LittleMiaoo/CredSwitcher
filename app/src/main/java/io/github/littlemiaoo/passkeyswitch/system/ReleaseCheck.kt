package io.github.littlemiaoo.passkeyswitch.system

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URISyntaxException
import kotlin.coroutines.EmptyCoroutineContext

sealed interface UpdateResult {
    data object Current : UpdateResult
    data class Available(val tag: String, val url: String) : UpdateResult
    data object Offline : UpdateResult
    data object NotFound : UpdateResult
    data object RateLimited : UpdateResult
    data class HttpError(val code: Int) : UpdateResult
    data object InvalidResponse : UpdateResult
    data object InvalidVersion : UpdateResult
}

class ReleaseCheck(private val versionName: String) {
    suspend fun check(): UpdateResult = coroutineScope {
        val connection = (URI(ProjectLinks.latestReleaseApi).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "CredSwitcher/$versionName")
        }
        val request = async(Dispatchers.IO) {
            try {
                interpretReleaseResponse(versionName) {
                    val status = connection.responseCode
                    ReleaseResponse(
                        status = status,
                        remaining = connection.getHeaderField("x-ratelimit-remaining"),
                        retryAfter = connection.getHeaderField("retry-after"),
                        release = if (status == HttpURLConnection.HTTP_OK) {
                            connection.inputStream.bufferedReader().use { readRelease(it.readText()) }
                        } else {
                            null
                        },
                    )
                }
            } finally {
                connection.disconnect()
            }
        }
        try {
            request.await()
        } finally {
            // HttpURLConnection 的读操作不响应协程取消，只能关闭连接；放到 IO 线程，避免阻塞界面
            if (!isActive) Dispatchers.IO.dispatch(EmptyCoroutineContext) { connection.disconnect() }
        }
    }
}

internal data class ReleaseFields(val tag: String?, val url: String?)

internal data class ReleaseResponse(
    val status: Int,
    val remaining: String? = null,
    val retryAfter: String? = null,
    val release: ReleaseFields? = null,
)

private fun readRelease(body: String): ReleaseFields? = try {
    val json = JSONObject(body)
    ReleaseFields(json.opt("tag_name") as? String, json.opt("html_url") as? String)
} catch (_: JSONException) {
    null
}

internal fun interpretReleaseResponse(versionName: String, fetch: () -> ReleaseResponse): UpdateResult {
    val response = try {
        fetch()
    } catch (_: IOException) {
        return UpdateResult.Offline
    } catch (_: SecurityException) {
        // 系统或防火墙禁止联网时，DNS 查询可能抛这个异常
        return UpdateResult.Offline
    }
    return when (response.status) {
        200 -> releaseResult(versionName, response.release)
        404 -> UpdateResult.NotFound
        429 -> UpdateResult.RateLimited
        403 -> if (response.remaining?.trim() == "0" || response.retryAfter != null) {
            UpdateResult.RateLimited
        } else {
            UpdateResult.HttpError(response.status)
        }
        else -> UpdateResult.HttpError(response.status)
    }
}

private fun releaseResult(versionName: String, release: ReleaseFields?): UpdateResult {
    val tag = release?.tag?.takeIf(String::isNotBlank) ?: return UpdateResult.InvalidResponse
    val url = release.url?.takeIf(::isGitHubUrl) ?: return UpdateResult.InvalidResponse
    val comparison = compareReleaseVersion(tag, versionName) ?: return UpdateResult.InvalidVersion
    return if (comparison > 0) UpdateResult.Available(tag, url) else UpdateResult.Current
}

private fun isGitHubUrl(value: String): Boolean = try {
    val uri = URI(value)
    uri.scheme == "https" && uri.host.equals("github.com", ignoreCase = true) && uri.userInfo == null
} catch (_: URISyntaxException) {
    false
}

private val versionPattern = Regex("[0-9]+(?:\\.[0-9]+)*")

internal fun compareReleaseVersion(tag: String, currentVersion: String): Int? {
    val latest = tag.removePrefix("v")
    if (!versionPattern.matches(latest) || !versionPattern.matches(currentVersion)) return null
    val available = latest.split('.')
    val current = currentVersion.split('.')
    for (index in 0 until maxOf(available.size, current.size)) {
        val left = available.getOrNull(index).orEmpty().trimStart('0')
        val right = current.getOrNull(index).orEmpty().trimStart('0')
        val lengthOrder = left.length.compareTo(right.length)
        if (lengthOrder != 0) return lengthOrder
        val digitOrder = left.compareTo(right)
        if (digitOrder != 0) return digitOrder
    }
    return 0
}
