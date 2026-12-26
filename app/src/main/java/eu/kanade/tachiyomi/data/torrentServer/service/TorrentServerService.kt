package eu.kanade.tachiyomi.data.torrentServer.service

import android.app.Application
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.torrentServer.TorrentServerApi
import eu.kanade.tachiyomi.torrentServer.TorrentServerPreferences
import eu.kanade.tachiyomi.torrentServer.TorrentServerUtils
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notificationBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.i18n.ank.AMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.EmptyCoroutineContext

class TorrentServerService : Service() {
    private val serviceScope = CoroutineScope(EmptyCoroutineContext)
    private val applicationContext = Injekt.get<Application>()

    override fun onBind(intent: Intent?): IBinder? = null

    // ANZ -->
    override fun onTimeout(startId: Int, fgsType: Int) {
        // Detach foreground state and stop immediately so Android 15+ does not kill the process
        // while waiting on TorrServer network shutdown calls.
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        applicationContext.cancelNotification(Notifications.ID_TORRENT_SERVER)
        stopSelf()
        serviceScope.launch {
            if (isRunning.compareAndSet(true, false) || TorrentServerApi.echo() != "") {
                runCatching { torrServer.TorrServer.stopTorrentServer() }
                runCatching { TorrentServerApi.shutdown() }
            }
            isRunning.set(false)
        }
    }
    // ANZ <--

    @Suppress("ReturnCount")
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        intent?.let {
            if (it.action != null) {
                when (it.action) {
                    ACTION_START -> {
                        // ANZ -->
                        if (!Injekt.get<TorrentServerPreferences>().enabled().get()) {
                            stopSelf()
                            return START_NOT_STICKY
                        }
                        // ANZ <--
                        startServer()
                        notification(applicationContext)
                        return START_STICKY
                    }
                    ACTION_STOP -> {
                        stopServer()
                        return START_NOT_STICKY
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    // ANZ -->
    @Suppress("MagicNumber", "TooGenericExceptionCaught")
    private fun startServer() {
        serviceScope.launch {
            if (TorrentServerApi.echo() == "" && isRunning.compareAndSet(false, true)) {
                try {
                    torrServer.TorrServer.startTorrentServer(filesDir.absolutePath)
                    if (wait(10)) {
                        TorrentServerUtils.setTrackersList()
                    } else {
                        isRunning.set(false)
                    }
                } catch (_: Exception) {
                    isRunning.set(false)
                }
            }
        }
    }

    private fun stopServer() {
        serviceScope.launch {
            try {
                if (isRunning.compareAndSet(true, false) || TorrentServerApi.echo() != "") {
                    runCatching { torrServer.TorrServer.stopTorrentServer() }
                    runCatching { TorrentServerApi.shutdown() }
                }
            } finally {
                isRunning.set(false)
                ServiceCompat.stopForeground(this@TorrentServerService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                applicationContext.cancelNotification(Notifications.ID_TORRENT_SERVER)
                stopSelf()
            }
        }
    }
    // ANZ <--

    private fun notification(context: Context) {
        val startAgainIntent = PendingIntent.getService(
            applicationContext,
            0,
            Intent(applicationContext, TorrentServerService::class.java).apply {
                action = ACTION_START
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val exitPendingIntent =
            PendingIntent.getService(
                applicationContext,
                0,
                Intent(applicationContext, TorrentServerService::class.java).apply {
                    action = ACTION_STOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val builder = context.notificationBuilder(Notifications.CHANNEL_TORRENT_SERVER) {
            setSmallIcon(R.drawable.ic_splash_logo)
            setContentText(stringResource(AMR.strings.torrentserver_is_running))
            setContentTitle(stringResource(MR.strings.app_name))
            setAutoCancel(false)
            setOngoing(true)
            setDeleteIntent(startAgainIntent)
            setUsesChronometer(true)
            addAction(
                R.drawable.ic_close_24dp,
                "Stop",
                exitPendingIntent,
            )
        }

        // ANZ -->
        ServiceCompat.startForeground(
            this,
            Notifications.ID_TORRENT_SERVER,
            builder.build(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            },
        )
        // ANZ <--
    }

    companion object {
        const val ACTION_START = "start_torrent_server"
        const val ACTION_STOP = "stop_torrent_server"
        val applicationContext = Injekt.get<Application>()

        // ANZ -->
        private val isRunning = AtomicBoolean(false)

        fun isRunning(): Boolean = isRunning.get()
        // ANZ <--

        @Suppress("TooGenericExceptionCaught")
        fun start() {
            // ANZ -->
            if (!Injekt.get<TorrentServerPreferences>().enabled().get()) return
            // ANZ <--
            try {
                val intent =
                    Intent(applicationContext, TorrentServerService::class.java).apply {
                        action = ACTION_START
                    }
                applicationContext.startService(intent)
            } catch (e: Exception) {
                println(e.stackTrace)
            }
        }

        @Suppress("TooGenericExceptionCaught")
        fun stop() {
            try {
                val intent =
                    Intent(applicationContext, TorrentServerService::class.java).apply {
                        action = ACTION_STOP
                    }
                applicationContext.startService(intent)
            } catch (e: Exception) {
                println(e.stackTrace)
            }
        }

        @Suppress("MagicNumber")
        fun wait(timeout: Int = -1): Boolean {
            var count = 0
            if (timeout < 0) {
                count = -20
            }
            while (TorrentServerApi.echo() == "") {
                Thread.sleep(1000)
                count++
                if (count > timeout) {
                    return false
                }
            }
            return true
        }
    }
}
