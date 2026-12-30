package com.yenaly.han1meviewer.logic.network

import android.util.Log
import com.yenaly.han1meviewer.BuildConfig
import com.yenaly.han1meviewer.HA1_GITHUB_API_URL
import com.yenaly.han1meviewer.HJson
import com.yenaly.han1meviewer.GITHUB_UPDATE_MIRROR
import com.yenaly.han1meviewer.GITHUB_UPDATE_MIRROR_COMPAT
import com.yenaly.han1meviewer.GITHUB_UPDATE_MIRROR_GHFAST
import com.yenaly.han1meviewer.GITHUB_UPDATE_MIRROR_GH_PROXY_CN
import com.yenaly.han1meviewer.GITHUB_UPDATE_MIRROR_GH_PROXY_NET
import com.yenaly.han1meviewer.GITHUB_UPDATE_MIRROR_GH_PROXY_NET_COMPAT
import com.yenaly.han1meviewer.Preferences
import com.yenaly.han1meviewer.logic.model.github.Latest
import com.yenaly.han1meviewer.logic.model.github.Release
import com.yenaly.han1meviewer.util.checkNeedUpdate
import com.yenaly.han1meviewer.util.copyTo
import com.yenaly.han1meviewer.util.await
import okhttp3.Request
import okhttp3.ResponseBody
import okio.use
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipInputStream

internal val GITHUB_UPDATE_MIRRORS = listOf(
    GITHUB_UPDATE_MIRROR,
    GITHUB_UPDATE_MIRROR_COMPAT,
    GITHUB_UPDATE_MIRROR_GH_PROXY_CN,
    GITHUB_UPDATE_MIRROR_GH_PROXY_NET,
    GITHUB_UPDATE_MIRROR_GHFAST,
    GITHUB_UPDATE_MIRROR_GH_PROXY_NET_COMPAT,
)

/**
 * @project Han1meViewer
 * @author Yenaly Liew
 * @time 2024/03/21 021 08:28
 */
object HUpdater {

    const val TAG = "HUpdater"
    private const val UPDATE_CHECK_TIMEOUT_MILLIS = 15_000L
    private const val GITHUB_LATEST_RELEASE_API =
        "${HA1_GITHUB_API_URL}releases/latest"

    /**
     * Check for update
     *
     * @param forceCheck force check
     */
    suspend fun checkForUpdate(forceCheck: Boolean = false): Latest? {
        if (forceCheck || Preferences.isUpdateDialogVisible) {
            val ver = requestLatestRelease()
            val isNeeded = checkNeedUpdate(ver.tagName)
            if (isNeeded) {
                val asset = ver.pickBestApkAsset() ?: return null
                val downloadUrl = if (Preferences.useUpdateMirror) {
                    asset.browserDownloadURL.toGitHubUpdateMirrorUrl()
                } else {
                    asset.browserDownloadURL
                }
                return Latest(
                    ver.tagName, ver.body,
                    downloadUrl,
                    asset.nodeID
                )
            }
        }
        return null
    }

    /**
     * 并发请求 GitHub 原接口和更新镜像，任一成功即返回。
     *
     * GitHub API 可能因限额、固定 IP 线路或代理配置失败；镜像回退只读取公开的
     * Release 元数据，不会携带 GitHub Token。
     */
    private suspend fun requestLatestRelease(): Release {
        val body = fetchGitHubApiText(
            apiUrl = GITHUB_LATEST_RELEASE_API,
            useMirror = Preferences.useUpdateMirror,
            accept = "application/vnd.github+json",
            timeoutMillis = UPDATE_CHECK_TIMEOUT_MILLIS,
        )
        return HJson.decodeFromString<Release>(body)
    }

    /**
     * 从 Release 资源里挑选最合适的 APK：
     * 优先匹配当前设备 ABI 的分架构包（体积更小、正确），
     * 找不到则用 universal 通用包，再不行退回第一个 .apk / 第一个资源。
     */
    private fun com.yenaly.han1meviewer.logic.model.github.Release.pickBestApkAsset():
            com.yenaly.han1meviewer.logic.model.github.Release.Asset? {
        if (assets.isEmpty()) return null
        val apkAssets = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apkAssets.isEmpty()) return assets.first()
        // 1) 按设备支持的 ABI 顺序匹配分架构包
        for (abi in android.os.Build.SUPPORTED_ABIS) {
            apkAssets.firstOrNull { it.name.contains("-$abi.apk", ignoreCase = true) }
                ?.let { return it }
        }
        // 2) universal 通用包
        apkAssets.firstOrNull { it.name.contains("universal", ignoreCase = true) }
            ?.let { return it }
        // 3) 兜底：第一个 apk
        return apkAssets.first()
    }

    /**
     * Inject update to file
     *
     * @param url update url
     */
    suspend fun File.injectUpdate(url: String, progress: (suspend (Int, Long, Long) -> Unit)? = null) {
        val candidates = buildUpdateDownloadCandidates(url, Preferences.useUpdateMirror)
        var lastError: Exception? = null
        for (candidate in candidates) {
            try {
                delete()
                downloadUpdateOnce(candidate, progress)
                if (length() > 0L) return
                throw IOException("Downloaded update is empty")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                delete()
                Log.w(TAG, "Update download failed: $candidate - ${e.message}")
            }
        }
        throw lastError ?: IOException("No usable update download URL")
    }

    private suspend fun File.downloadUpdateOnce(
        url: String,
        progress: (suspend (Int, Long, Long) -> Unit)?,
    ) {
        ServiceCreator.updateClient.newCall(
            Request.Builder().url(url).get().build()
        ).await().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            writeUpdateBody(url, response.body, progress)
        }
    }

    private suspend fun File.writeUpdateBody(
        url: String,
        body: ResponseBody,
        progress: (suspend (Int, Long, Long) -> Unit)?,
    ) {
        if (url.endsWith("zip")) {
            Log.d(TAG, "Injecting update from zip ($url)")
            body.use {
                body.byteStream().use { stream ->
                    ZipInputStream(stream).use { zip ->
                        zip.nextEntry
                        this.outputStream().use {
                            Log.i(TAG, "content length: ${body.contentLength()}")
                            // 估摸着压缩率为0.56左右，稍微估算解压后大小，防止进度卡在100%时间过长
                            zip.copyTo(it, (body.contentLength() * 1.79).toLong(), progress = progress)
                        }
                    }
                }
            }
        } else {
            Log.d(TAG, "Injecting update from release ($url)")
            this.outputStream().use { output ->
                body.use { response ->
                    Log.i(TAG, "content length: ${response.contentLength()}")
                    response.byteStream().copyTo(
                        output,
                        response.contentLength(),
                        progress = progress,
                    )
                }
            }
        }
    }

}

internal fun buildUpdateDownloadCandidates(url: String, useMirror: Boolean): List<String> {
    val directUrl = url.removeUpdateMirrorPrefix()
    return when {
        !useMirror -> listOf(directUrl)
        directUrl.startsWith("https://github.com/") ->
            GITHUB_UPDATE_MIRRORS.map { it + directUrl } + directUrl
        else -> listOf(url)
    }.distinct()
}

internal fun buildReleaseCheckCandidates(
    apiUrl: String,
    useMirror: Boolean,
): List<String> {
    if (!useMirror) return listOf(apiUrl)
    return listOf(
        apiUrl,
        GITHUB_UPDATE_MIRROR + apiUrl,
        GITHUB_UPDATE_MIRROR_COMPAT + apiUrl,
    ).distinct()
}

/**
 * 并发请求 GitHub API 与更新镜像，任一成功即返回响应原文。
 *
 * 镜像请求不会携带 GitHub Token；只有直连 api.github.com 时才附加认证头。
 */
internal suspend fun fetchGitHubApiText(
    apiUrl: String,
    useMirror: Boolean,
    accept: String,
    timeoutMillis: Long,
): String {
    return try {
        withTimeout(timeoutMillis) {
            coroutineScope {
                val candidates = buildReleaseCheckCandidates(apiUrl, useMirror)
                val result = CompletableDeferred<String>()
                val lastError = AtomicReference<Throwable?>()
                val remaining = AtomicInteger(candidates.size)
                candidates.forEach { url ->
                    launch(Dispatchers.IO) {
                        try {
                            result.complete(fetchGitHubApiCandidate(url, accept))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            lastError.set(e)
                            Log.w(HUpdater.TAG, "GitHub API failed for $url: ${e.message}")
                            if (remaining.decrementAndGet() == 0) {
                                result.completeExceptionally(e)
                            }
                        }
                    }
                }
                try {
                    result.await()
                } finally {
                    coroutineContext.cancelChildren()
                }
            }
        }
    } catch (e: TimeoutCancellationException) {
        throw IOException("GitHub API 请求超时", e)
    }
}

private suspend fun fetchGitHubApiCandidate(
    url: String,
    accept: String,
): String {
    val requestBuilder = Request.Builder()
        .url(url)
        .get()
        .header("Accept", accept)
        .header("X-GitHub-Api-Version", "2022-11-28")
    if (url.startsWith(HA1_GITHUB_API_URL) &&
        BuildConfig.HA_GITHUB_TOKEN.isNotBlank()
    ) {
        requestBuilder.header("Authorization", "Bearer ${BuildConfig.HA_GITHUB_TOKEN}")
    }
    ServiceCreator.updateClient.newCall(requestBuilder.build()).await().use { response ->
        if (!response.isSuccessful) {
            val detail = runCatching {
                response.body.string().take(300)
            }.getOrNull().orEmpty()
            throw IOException(
                buildString {
                    append("HTTP ${response.code}")
                    if (detail.isNotBlank()) append(": $detail")
                }
            )
        }
        return response.body.string()
            .takeIf(String::isNotBlank)
            ?: throw IOException("GitHub 返回了空响应体")
    }
}

private fun String.removeUpdateMirrorPrefix(): String {
    val prefix = GITHUB_UPDATE_MIRRORS.firstOrNull { startsWith(it) }
    return if (prefix == null) this else removePrefix(prefix)
}

internal fun String.toGitHubUpdateMirrorUrl(): String {
    return when {
        GITHUB_UPDATE_MIRRORS.any { startsWith(it) } -> this
        startsWith("https://github.com/") -> GITHUB_UPDATE_MIRROR + this
        else -> this
    }
}
