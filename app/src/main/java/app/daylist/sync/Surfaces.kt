package app.daylist.sync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.updateAll
import app.daylist.MainActivity
import app.daylist.R
import app.daylist.data.TaskDates
import app.daylist.daylist
import app.daylist.widget.ChecklistWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate

object Surfaces {
    private val mutableRevision = MutableStateFlow(0L)
    val revision = mutableRevision.asStateFlow()
    suspend fun update(context: Context) {
        mutableRevision.update { it + 1 }
        val widgets = AppWidgetManager.getInstance(context)
        if (context.daylist.settings.notifications ||
            widgets.getAppWidgetIds(ComponentName(context, app.daylist.widget.ChecklistReceiver::class.java)).isNotEmpty()) {
            SyncScheduler.midnight(context)
        }
        // A failed surface must never roll back a committed local edit or an acknowledged upload.
        for (widget in listOf(ChecklistWidget())) {
            try { widget.updateAll(context) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
        try { notification(context) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }
    private suspend fun notification(context: Context) {
        val app = context.daylist
        val manager = NotificationManagerCompat.from(context)
        if (!app.settings.notifications) { manager.cancel(100); return }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        manager.createNotificationChannel(NotificationChannel("today", "오늘의 할 일", NotificationManager.IMPORTANCE_LOW).apply {
            description = "잠금화면에서 확인하는 조용한 체크리스트"; setShowBadge(false)
        })
        val all = app.database.tasks().allTasks().filter { TaskDates.inToday(it, LocalDate.now()) }
        val remaining = all.filterNot { it.completed }.sortedWith(TaskDates.ordering)
        val pending = app.database.tasks().edits().size
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val refresh = PendingIntent.getBroadcast(context, 1, Intent(context, RefreshReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val title = if (remaining.isEmpty()) "오늘의 할 일을 모두 마쳤어요" else "오늘, ${remaining.size}개의 할 일"
        val style = NotificationCompat.InboxStyle()
        remaining.take(6).forEachIndexed { index, task ->
            if (index > 0 && remaining[index - 1].pinned && !task.pinned) style.addLine("────────")
            style.addLine("${if (task.hasPriority) "[${task.priority ?: "미지정"}]" else if (task.important) "★" else "□"}  ${task.title}")
        }
        style.setSummaryText(if (pending > 0) "$pending 개 변경 전송 대기" else "Daylist · 오늘의 흐름")
        val privateVersion = NotificationCompat.Builder(context, "today").setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Daylist").setContentText("오늘의 할 일 ${remaining.size}개").build()
        val notification = NotificationCompat.Builder(context, "today").setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title).setContentText(remaining.firstOrNull()?.title ?: "여유로운 하루를 보내세요.")
            .setStyle(style).setOngoing(true).setSilent(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setContentIntent(open).addAction(R.drawable.ic_notification, "새로고침", refresh)
            .setVisibility(if (app.settings.publicNotification) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(privateVersion).build()
        manager.notify(100, notification)
    }
}
