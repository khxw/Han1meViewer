package com.yenaly.han1meviewer.logic.network.interceptor

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.yenaly.han1meviewer.logic.log.HLumberjack
import okhttp3.Interceptor
import okhttp3.Response

class CloudflareInterceptor(
    private val context: Context
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val response = chain.proceed(request)

        // Cloudflare 可能只返回挑战 HTML，也可能使用 429/503；旧实现只识别
        // 403 + "Just a moment"，新版挑战页会被漏掉。
        val body = if (CloudflareChallengeDetector.mayContainChallengeBody(response.code)) {
            runCatching { response.peekBody(64 * 1024).string() }.getOrDefault("")
        } else {
            ""
        }
        val challengeReason = CloudflareChallengeDetector.detect(
            code = response.code,
            cfMitigated = response.header("cf-mitigated"),
            body = body,
        )

        if (challengeReason != null) {
            HLumberjack.w(
                "CF",
                "challenge detected: status=${response.code}, reason=$challengeReason, host=${request.url.host}",
            )
            response.close()
            val url = request.url.toString()

            val result = CloudflareChallengeCoordinator.awaitVerification(context, url)
            if (result.launchFailed) {
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(
                        context.applicationContext,
                        "Cloudflare 验证页启动失败",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            HLumberjack.i(
                "CF",
                "verification finished: completed=${result.completed}, verified=${result.verified}, launchFailed=${result.launchFailed}",
            )
            return chain.proceed(request)
        }
        return response
    }
}

