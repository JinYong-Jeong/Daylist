package app.daylist

import android.app.Notification
import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.daylist.sync.Surfaces
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotificationFlowTest {
    @Test fun ongoingNotificationRespectsPrivacyAndCanBeDisabled() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val app = context.daylist
        app.repository.startDemo()
        android.os.ParcelFileDescriptor.AutoCloseInputStream(
            instrument.uiAutomation.executeShellCommand("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        ).use { it.readBytes() }
        assertEquals(android.content.pm.PackageManager.PERMISSION_GRANTED,
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS))
        val manager = context.getSystemService(NotificationManager::class.java)
        try {
            app.settings.notifications = true
            app.settings.publicNotification = false
            Surfaces.update(context)
            repeat(40) { if (manager.activeNotifications.none { it.id == 100 }) delay(100) }
            val notification = manager.activeNotifications.single { it.id == 100 }.notification
            assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
            assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
            assertNotNull(notification.publicVersion)
            assertFalse(notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0)
            app.settings.publicNotification = true
            Surfaces.update(context)
            repeat(40) { if (manager.activeNotifications.firstOrNull { it.id == 100 }?.notification?.visibility != Notification.VISIBILITY_PUBLIC) delay(100) }
            assertEquals(Notification.VISIBILITY_PUBLIC, manager.activeNotifications.single { it.id == 100 }.notification.visibility)
        } finally {
            app.settings.notifications = false
            app.settings.publicNotification = false
            Surfaces.update(context)
        }
        repeat(40) { if (manager.activeNotifications.any { it.id == 100 }) delay(100) }
        assertTrue(manager.activeNotifications.none { it.id == 100 })
    }
    @Test fun titleEditingDoesNotOverwriteDatesChangedWhileEditorWasOpen() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.daylist
        app.repository.startDemo()
        val original = app.database.tasks().task("demo-2")!!
        val remoteStart = "2026-10-07"
        app.database.tasks().putTask(original.copy(start = remoteStart, end = null))
        app.repository.editTask(original, "사용자가 수정한 제목", original.start, original.end)
        val updated = app.database.tasks().task("demo-2")!!
        assertEquals("사용자가 수정한 제목", updated.title)
        assertEquals(remoteStart, updated.start)
        assertNull(updated.end)
    }
}
