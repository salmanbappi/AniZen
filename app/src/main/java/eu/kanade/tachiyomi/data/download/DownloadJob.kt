package eu.kanade.tachiyomi.data.download

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.lifecycle.asFlow
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.NetworkState
import eu.kanade.tachiyomi.util.system.activeNetworkState
import eu.kanade.tachiyomi.util.system.networkStateFlow
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.takeWhile
import tachiyomi.domain.download.service.DownloadPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * This worker is used to manage the downloader. The system can decide to stop the worker, in
 * which case the downloader is also stopped. It's also stopped while there's no network available.
 */
class DownloadJob(context: Context, workerParams: WorkerParameters) : CoroutineWorker(context, workerParams) {

    private val downloadManager: DownloadManager = Injekt.get()
    private val downloadPreferences: DownloadPreferences = Injekt.get()

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = applicationContext.notificationBuilder(Notifications.CHANNEL_DOWNLOADER_PROGRESS) {
            setContentTitle(applicationContext.getString(R.string.download_notifier_downloader_title))
            setSmallIcon(R.drawable.ic_splash_logo)
        }.build()
        return ForegroundInfo(
            Notifications.ID_DOWNLOAD_EPISODE_PROGRESS,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            },
        )
    }

    override suspend fun doWork(): Result {
        // ANZ -->
        val initialNetworkOk = checkNetworkState(
            applicationContext.activeNetworkState(),
            downloadPreferences.downloadOnlyOverWifi().get(),
        )
        if (!initialNetworkOk && !downloadManager.isLocalPhase) {
            return if (downloadManager.queueState.value.isNotEmpty()) Result.retry() else Result.failure()
        }

        val active = downloadManager.downloaderStart() || downloadManager.isRunning
        if (!active) {
            return Result.failure()
        }

        setForegroundSafely()

        var lastNetworkOk = initialNetworkOk
        val networkCheckFlow = combine(
            applicationContext.networkStateFlow()
                .onStart { emit(applicationContext.activeNetworkState()) },
            downloadPreferences.downloadOnlyOverWifi().changes(),
        ) { state, requireWifi ->
            checkNetworkState(state, requireWifi).also { lastNetworkOk = it }
        }

        val localPhaseSignalFlow = merge(
            downloadManager.statusFlow().map { Unit },
            downloadManager.queueState.map { Unit },
        ).onStart { emit(Unit) }

        combine(
            downloadManager.isDownloaderRunning,
            networkCheckFlow,
            localPhaseSignalFlow,
        ) { isRunning, networkOk, _ ->
            val localPhase = downloadManager.isLocalPhase
            if (isRunning && !networkOk && !localPhase) {
                checkNetworkState(
                    applicationContext.activeNetworkState(),
                    downloadPreferences.downloadOnlyOverWifi().get(),
                )
            }
            !isStopped && isRunning && (networkOk || localPhase)
        }
            .takeWhile { it }
            .collect()

        return if (!lastNetworkOk && downloadManager.queueState.value.isNotEmpty()) {
            Result.retry()
        } else {
            Result.success()
        }
        // ANZ <--
    }

    private fun checkNetworkState(state: NetworkState, requireWifi: Boolean): Boolean {
        return if (state.isOnline) {
            val noWifi = requireWifi && !state.isWifi
            if (noWifi && !downloadManager.isLocalPhase) {
                downloadManager.downloaderStop(
                    applicationContext.getString(R.string.download_notifier_text_only_wifi),
                )
            }
            !noWifi
        } else {
            if (!downloadManager.isLocalPhase) {
                downloadManager.downloaderStop(applicationContext.getString(R.string.download_notifier_no_network))
            }
            false
        }
    }

    companion object {
        private const val TAG = "Downloader"

        // ANZ -->
        fun buildConstraints(downloadOnlyOverWifi: Boolean): Constraints {
            val networkType = if (downloadOnlyOverWifi) {
                NetworkType.UNMETERED
            } else {
                NetworkType.CONNECTED
            }
            return Constraints.Builder()
                .setRequiredNetworkType(networkType)
                .build()
        }

        fun start(context: Context) {
            val downloadOnlyOverWifi = Injekt.get<DownloadPreferences>().downloadOnlyOverWifi().get()
            val request = OneTimeWorkRequestBuilder<DownloadJob>()
                .setConstraints(buildConstraints(downloadOnlyOverWifi))
                .addTag(TAG)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(TAG, ExistingWorkPolicy.KEEP, request)
        }
        // ANZ <--

        fun stop(context: Context) {
            WorkManager.getInstance(context)
                .cancelUniqueWork(TAG)
        }

        fun isRunning(context: Context): Boolean {
            return WorkManager.getInstance(context)
                .getWorkInfosForUniqueWork(TAG)
                .get()
                .let { list -> list.count { it.state == WorkInfo.State.RUNNING } == 1 }
        }

        fun isRunningFlow(context: Context): Flow<Boolean> {
            return WorkManager.getInstance(context)
                .getWorkInfosForUniqueWorkLiveData(TAG)
                .asFlow()
                .map { list -> list.count { it.state == WorkInfo.State.RUNNING } == 1 }
        }
    }
}
