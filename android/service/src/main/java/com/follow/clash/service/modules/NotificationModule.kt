package com.lonnnnnng.flclash.service.modules

import android.app.Notification.FOREGROUND_SERVICE_IMMEDIATE
import android.app.Service
import android.app.Service.STOP_FOREGROUND_REMOVE
import android.content.Intent
import android.os.Build
import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import com.lonnnnnng.flclash.common.Components
import com.lonnnnnng.flclash.common.GlobalState
import com.lonnnnnng.flclash.common.QuickAction
import com.lonnnnnng.flclash.common.ensureNotificationChannel
import com.lonnnnnng.flclash.common.quickIntent
import com.lonnnnnng.flclash.common.receiveBroadcastFlow
import com.lonnnnnng.flclash.common.startForeground
import com.lonnnnnng.flclash.common.toPendingIntent
import com.lonnnnnng.flclash.core.Core
import com.lonnnnnng.flclash.service.R
import com.lonnnnnng.flclash.service.ServiceConfig
import com.lonnnnnng.flclash.service.models.NotificationParams
import com.lonnnnnng.flclash.service.models.getSpeedTrafficText
import com.lonnnnnng.flclash.service.models.Traffic
import com.lonnnnnng.flclash.service.models.speedText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

private data class ExtendedNotificationParams(
    val title: String,
    val stopText: String,
    val showStopAction: Boolean,
    val contentText: String,
)

internal class NotificationSpeedReader(
    private val uidBytes: () -> Long = {
        val rx = TrafficStats.getUidRxBytes(Process.myUid())
        val tx = TrafficStats.getUidTxBytes(Process.myUid())
        if (rx < 0 || tx < 0) -1L else rx + tx
    },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val speed: (Boolean) -> String = { Core.getSpeedTrafficText(it) },
) {
    private var lastBytes = -1L
    private var movedAt = 0L
    private var lastMode: Boolean? = null
    private var lastText = ""
    private val zero = Traffic(0, 0).speedText

    fun read(onlyProxy: Boolean): String {
        val bytes = uidBytes()
        val now = clock()
        // 作者 long：内核按秒计算速率，UID 停止收发后再观察两秒，避免错过最后一笔流量。
        if (bytes < 0 || bytes != lastBytes || onlyProxy != lastMode) movedAt = now
        lastBytes = bytes
        lastMode = onlyProxy
        if (bytes >= 0 && now - movedAt >= 2_000 && lastText == zero) return zero
        return speed(onlyProxy).also { lastText = it }
    }
}

internal class NotificationModule(
    private val service: Service,
    private val scope: CoroutineScope,
) : ServiceModule {
    private val speedReader = NotificationSpeedReader()
    private val NotificationParams.extended: ExtendedNotificationParams
        get() = ExtendedNotificationParams(title,
            if (stopText == "STOP") com.lonnnnnng.flclash.common.AppText.text("停止核心") else stopText,
            showStopAction, speedReader.read(onlyStatisticsProxy))
    override fun start() {
        service.ensureNotificationChannel()
        update(ServiceConfig.notificationParams.value.extended)
        scope.launch {
            // Some ROMs, vivo's among them, drop updates posted behind the
            // keyguard, so unlocking restarts the loop to post once more.
            // SystemUI, an app, sends USER_PRESENT, which a receiver that is
            // not exported never gets; all three actions are protected.
            service.receiveBroadcastFlow(exported = true) {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }.map { intent ->
                intent.action != Intent.ACTION_SCREEN_OFF
            }.onStart {
                emit(isScreenOn())
            }.collectLatest { screenOn ->
                if (!screenOn) return@collectLatest
                combine(
                    flow {
                        while (true) {
                            delay(1_000)
                            emit(Unit)
                        }
                    },
                    ServiceConfig.notificationParams,
                ) { _, params ->
                    params.extended
                }.distinctUntilChanged()
                    .collect(::update)
            }
        }
    }

    private fun isScreenOn() =
        service.getSystemService<PowerManager>()?.isInteractive ?: true

    private val notificationBuilder: NotificationCompat.Builder by lazy {
        val intent = Intent().setComponent(Components.mainActivity)

        NotificationCompat.Builder(
            service,
            GlobalState.NOTIFICATION_CHANNEL,
        ).apply {
            setSmallIcon(R.drawable.ic_service)
            setContentTitle("KClash")
            setContentIntent(intent.toPendingIntent)
            setPriority(NotificationCompat.PRIORITY_LOW)
            setCategory(NotificationCompat.CATEGORY_SERVICE)
            setOngoing(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                foregroundServiceBehavior = FOREGROUND_SERVICE_IMMEDIATE
            }
            setShowWhen(true)
            setOnlyAlertOnce(true)
        }
    }

    private val stopIntent by lazy { QuickAction.STOP.quickIntent.toPendingIntent }

    private fun update(params: ExtendedNotificationParams) {
        service.startForeground(
            with(notificationBuilder) {
                setContentTitle(params.title)
                setContentText(params.contentText)
                clearActions()
                if (params.showStopAction) {
                    addAction(0, params.stopText, stopIntent)
                }
                build()
            },
        )
    }

    @Suppress("DEPRECATION")
    override fun stop() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            service.stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            service.stopForeground(true)
        }
    }
}
