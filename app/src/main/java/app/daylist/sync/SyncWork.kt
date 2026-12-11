package app.daylist.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.*
import app.daylist.daylist
import java.util.concurrent.TimeUnit
import java.time.ZonedDateTime
import java.time.Duration
import kotlinx.coroutines.launch

object SyncScheduler {
    fun midnight(context: Context) {
        val now = ZonedDateTime.now()
        val next = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        val request = OneTimeWorkRequestBuilder<LocalDayWorker>()
            .setInitialDelay(Duration.between(now, next).toMillis().coerceAtLeast(1000), TimeUnit.MILLISECONDS).build()
        WorkManager.getInstance(context).enqueueUniqueWork("daylist.day.${next.toLocalDate()}", ExistingWorkPolicy.KEEP, request)
    }
    fun periodic(context: Context) {
        if (!context.daylist.settings.hasConnection) return
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("daylist.periodic", ExistingPeriodicWorkPolicy.KEEP, request)
    }
    fun now(context: Context) {
        if (!context.daylist.settings.hasConnection) return
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        // Appending avoids dropping an edit queued while the current worker is finishing.
        WorkManager.getInstance(context).enqueueUniqueWork("daylist.sync", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}
class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val tasksSynced = applicationContext.daylist.repository.sync()
        val pagesSynced = app.daylist.data.TaskPageStore(applicationContext).flush()
        return if (tasksSynced && pagesSynced) Result.success() else Result.retry()
    }
}
class LocalDayWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result { Surfaces.update(applicationContext); return Result.success() }
}
class RefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        SyncScheduler.now(context)
        val pending = goAsync()
        context.daylist.scope.launch { try { Surfaces.update(context) } finally { pending.finish() } }
    }
}
class RestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_DATE_CHANGED)) return
        SyncScheduler.periodic(context)
        SyncScheduler.now(context)
        val pending = goAsync()
        context.daylist.scope.launch { try { Surfaces.update(context) } finally { pending.finish() } }
    }
}
