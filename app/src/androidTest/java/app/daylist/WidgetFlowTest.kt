package app.daylist

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.CompoundButton
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.daylist.widget.ChecklistReceiver
import app.daylist.sync.Surfaces
import app.daylist.data.TaskDates
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WidgetFlowTest {
    @Test fun checklistWidgetRendersAndCheckboxWritesWithoutNavigation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.daylist
        runBlocking { app.repository.startDemo() }; app.settings.showCompleted = true
        val manager = AppWidgetManager.getInstance(context)
        assertFalse(manager.installedProviders.any { it.provider.className == "app.daylist.widget.TimelineReceiver" })
        val host = AppWidgetHost(context, 812)
        val ids = mutableListOf<Int>()
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        try {
            val scenario = ActivityScenario.launch(MainActivity::class.java)
            scenario.use {
                for (provider in listOf(ChecklistReceiver::class.java)) {
                    val id = host.allocateAppWidgetId(); ids += id
                    val options = Bundle().apply {
                        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 340)
                        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 340)
                        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 440)
                        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 440)
                    }
                    assertTrue("Widget must bind", manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, provider), options))
                    var root: View? = null
                    scenario.onActivity { activity ->
                        host.startListening()
                        val view = host.createView(activity, id, manager.getAppWidgetInfo(id))
                        val frame = FrameLayout(activity).apply {
                            setPadding(24,100,24,40)
                            setBackgroundColor(android.graphics.Color.rgb(250,247,242))
                            addView(view, FrameLayout.LayoutParams(-1, (440 * resources.displayMetrics.density).toInt()))
                        }
                        activity.setContentView(frame)
                        root = view
                    }
                    runBlocking { Surfaces.update(context) }
                    waitUntil {
                        var ready = false
                        instrumentation.runOnMainSync { ready = root?.let { findText(it, "새 프로젝트 아이디어 정리") } != null }
                        ready
                    }
                    instrumentation.runOnMainSync { clickDescription(root!!, "완료 항목 숨기기") }
                    waitUntil { !app.settings.showCompleted }
                    waitUntil {
                        var hidden = false
                        instrumentation.runOnMainSync { hidden = findDescription(root!!, "완료 항목 보이기") != null && findText(root!!, "천천히, 오늘의 우선순위 정하기") == null }
                        hidden
                    }
                    instrumentation.runOnMainSync { clickDescription(root!!, "완료 항목 보이기") }
                    waitUntil { app.settings.showCompleted }
                    if (provider == ChecklistReceiver::class.java) {
                        for ((size, sp) in listOf(12f, 14f, 17f).withIndex()) {
                            app.settings.widgetTextSize = size
                            runBlocking { Surfaces.update(context) }
                            waitUntil {
                                var matches = false
                                instrumentation.runOnMainSync {
                                    val label = findText(root!!, "새 프로젝트 아이디어 정리") as? TextView
                                    val expected = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, sp, context.resources.displayMetrics)
                                    matches = label != null && kotlin.math.abs(label.textSize - expected) < .5f
                                }
                                matches
                            }
                        }
                        instrumentation.runOnMainSync { clickWidgetText(root!!, "새 프로젝트 아이디어 정리") }
                        waitUntil {
                            var opened = false
                            instrumentation.runOnMainSync {
                                val detail = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                                    .filterIsInstance<TaskDetailActivity>().firstOrNull()
                                if (detail != null) {
                                    assertEquals("demo-2", detail.intent.getStringExtra("taskId"))
                                    detail.finish()
                                    opened = true
                                }
                            }
                            opened
                        }
                        assertFalse(runBlocking { app.database.tasks().task("demo-2")!!.completed })
                        instrumentation.runOnMainSync { rowCheckbox(findText(root!!, "새 프로젝트 아이디어 정리")!!).performClick() }
                        waitUntil { runBlocking { app.database.tasks().task("demo-2")!!.completed } }
                        waitUntil {
                            var checked = false
                            instrumentation.runOnMainSync { checked = rowCheckbox(findText(root!!, "새 프로젝트 아이디어 정리")!!).isChecked }
                            checked
                        }
                        instrumentation.runOnMainSync { rowCheckbox(findText(root!!, "새 프로젝트 아이디어 정리")!!).performClick() }
                        waitUntil { runBlocking { !app.database.tasks().task("demo-2")!!.completed } }
                        waitUntil {
                            var unchecked = false
                            instrumentation.runOnMainSync { unchecked = !rowCheckbox(findText(root!!, "새 프로젝트 아이디어 정리")!!).isChecked }
                            unchecked
                        }
                        val original = runBlocking { app.database.tasks().task("demo-2")!! }
                        instrumentation.runOnMainSync { clickDescription(root!!, "새 프로젝트 아이디어 정리 일정 변경") }
                        waitForWidgetText(root!!, "내일")
                        instrumentation.runOnMainSync { clickWidgetText(root!!, "내일") }
                        waitUntil {
                            runBlocking {
                                app.database.tasks().task("demo-2")?.let {
                                    TaskDates.date(it.scheduleStart) == java.time.LocalDate.now().plusDays(1) && it.start == original.start
                                } == true
                            }
                        }
                        waitForWidgetText(root!!, "되돌리기")
                        instrumentation.runOnMainSync { clickWidgetText(root!!, "되돌리기") }
                        waitUntil { runBlocking { app.database.tasks().task("demo-2")?.plannedStart == null } }
                        waitForWidgetText(root!!, original.title)
                        instrumentation.runOnMainSync { clickWidgetText(root!!, "기한 지남 1건 ›") }
                        waitForWidgetText(root!!, "이번 주 읽을 책 고르기")
                        instrumentation.runOnMainSync { clickDescription(root!!, "이번 주 읽을 책 고르기 일정 변경") }
                        waitForWidgetText(root!!, "다음 주 월요일")
                        instrumentation.runOnMainSync { clickWidgetText(root!!, "다음 주 월요일") }
                        val monday = java.time.LocalDate.now().with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY))
                        waitUntil { runBlocking { TaskDates.date(app.database.tasks().task("demo-5")?.plannedStart) == monday } }
                        waitForWidgetText(root!!, "되돌리기")
                        instrumentation.runOnMainSync { clickWidgetText(root!!, "되돌리기") }
                        waitUntil { runBlocking { app.database.tasks().task("demo-5")?.plannedStart == null } }
                        instrumentation.runOnMainSync { clickWidgetText(root!!, "‹ 오늘 목록") }
                        waitForWidgetText(root!!, original.title)
                        runBlocking { app.repository.editTask(original, "위젯에도 바로 반영되는 변경", original.start, original.end) }
                        waitUntil {
                            var refreshed = false
                            instrumentation.runOnMainSync { refreshed = findText(root!!, "위젯에도 바로 반영되는 변경") != null }
                            refreshed
                        }
                        runBlocking {
                            val edited = app.database.tasks().task("demo-2")!!
                            app.repository.editTask(edited, original.title, edited.start, edited.end)
                        }
                        waitUntil {
                            var restored = false
                            instrumentation.runOnMainSync { restored = findText(root!!, original.title) != null }
                            restored
                        }
                        assertTrue(runBlocking { app.database.tasks().edits().isEmpty() })
                        runBlocking { app.repository.setImportant("demo-2", true) }
                        waitUntil {
                            var starred = false
                            instrumentation.runOnMainSync { starred = findText(root!!, "★ 새 프로젝트 아이디어 정리") != null }
                            starred
                        }
                    }
                    instrumentation.waitForIdleSync()
                    Thread.sleep(350)
                    val screenshot = instrumentation.uiAutomation.takeScreenshot()
                    val folder = java.io.File(context.getExternalFilesDir(null), "screenshots").apply { mkdirs() }
                    java.io.FileOutputStream(java.io.File(folder, "widget-checklist.png")).use { stream ->
                        screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)
                    }
                    screenshot.recycle()
                    if (provider == ChecklistReceiver::class.java) runBlocking { app.repository.setImportant("demo-2", false) }
                }
            }
        } finally {
            ids.forEach { host.deleteAppWidgetId(it) }
            host.stopListening()
            instrumentation.uiAutomation.dropShellPermissionIdentity()
            app.settings.widgetTextSize = 1
        }
    }
    private fun clickDescription(root: View, description: String) {
        clickTarget(findDescription(root, description) ?: error("Missing icon: $description"))
    }
    private fun clickWidgetText(root: View, text: String) {
        clickTarget(findText(root, text) ?: error("Missing text: $text"))
    }
    private fun waitForWidgetText(root: View, text: String) {
        waitUntil {
            var shown = false
            InstrumentationRegistry.getInstrumentation().runOnMainSync { shown = findText(root, text) != null }
            shown
        }
    }
    private fun clickTarget(view: View) {
        var target: View? = view
        while (target != null && !target.hasOnClickListeners()) target = target.parent as? View
        check(target?.performClick() == true) { "No click handler for $view" }
    }
    private fun findDescription(view: View, description: String): View? {
        if (view.contentDescription?.toString() == description) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) findDescription(view.getChildAt(index), description)?.let { return it }
        return null
    }
    private fun findText(view: View, text: String): View? {
        if (view is TextView && view.text.toString() == text) return view
        if (view is ViewGroup) for (index in 0 until view.childCount) findText(view.getChildAt(index), text)?.let { return it }
        return null
    }
    private fun rowCheckbox(text: View): CompoundButton {
        fun checkable(view: View): CompoundButton? {
            if (view is CompoundButton) return view
            if (view is ViewGroup) for (index in 0 until view.childCount) checkable(view.getChildAt(index))?.let { return it }
            return null
        }
        var candidate: View? = text
        while (candidate != null) {
            checkable(candidate)?.let { return it }
            candidate = candidate.parent as? View
        }
        error("Rendered widget row has no Checkable view")
    }
    private fun waitUntil(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 25_000
        while (System.currentTimeMillis() < end) { if (condition()) return; Thread.sleep(150) }
        fail("Widget did not reach expected state within 25 seconds")
    }
}
