package com.yenaly.han1meviewer.logic.network.interceptor

import android.content.Context
import android.content.Intent
import com.yenaly.han1meviewer.logic.log.HLumberjack
import com.yenaly.han1meviewer.ui.activity.CloudflareActivity
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 让并发失败的请求共用同一次 Cloudflare 验证。
 *
 * CloudflareActivity 是 singleTask；如果每个请求都设置自己的回调，后一个请求会覆盖前一个，
 * 导致前一个 OkHttp 线程一直等待。这里用共享会话统一唤醒所有等待者。
 */
internal object CloudflareChallengeCoordinator {

    private const val MAX_WAIT_SECONDS = 10L * 60L

    data class Result(
        val completed: Boolean,
        val verified: Boolean,
        val launchFailed: Boolean,
    )

    private class Session {
        val latch = CountDownLatch(1)

        @Volatile
        var verified = false
    }

    private val lock = Any()
    private var activeSession: Session? = null

    fun awaitVerification(context: Context, url: String): Result {
        val session: Session
        val shouldLaunch: Boolean
        synchronized(lock) {
            val current = activeSession
            if (current == null) {
                session = Session()
                activeSession = session
                shouldLaunch = true
            } else {
                session = current
                shouldLaunch = false
            }
        }

        var launchFailed = false
        if (shouldLaunch) {
            try {
                context.startActivity(
                    Intent(context, CloudflareActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        putExtra(CloudflareActivity.EXTRA_URL, url)
                    },
                )
            } catch (e: Exception) {
                launchFailed = true
                HLumberjack.e(
                    "CF",
                    "unable to open verification page: ${e.javaClass.simpleName}: ${e.message}",
                )
                complete(false)
            }
        }

        val completed = try {
            session.latch.await(MAX_WAIT_SECONDS, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }

        if (!completed) {
            synchronized(lock) {
                if (activeSession === session) {
                    activeSession = null
                }
            }
        }
        return Result(
            completed = completed,
            verified = session.verified,
            launchFailed = launchFailed,
        )
    }

    fun complete(verified: Boolean) {
        val session = synchronized(lock) {
            val current = activeSession
            activeSession = null
            current?.also { it.verified = verified }
        }
        session?.latch?.countDown()
    }
}
