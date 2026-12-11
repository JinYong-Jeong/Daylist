package app.daylist

import android.app.Application
import android.content.Context
import androidx.room.Room
import app.daylist.data.*
import app.daylist.sync.SyncScheduler
import kotlinx.coroutines.*

class DaylistApp : Application(), androidx.work.Configuration.Provider {
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder().setMinimumLoggingLevel(android.util.Log.ERROR).build()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val settings by lazy { SecureSettings(this) }
    val database by lazy { Room.databaseBuilder(this, DaylistDatabase::class.java, "daylist.db").addMigrations(DaylistDatabase.MIGRATION_1_2, DaylistDatabase.MIGRATION_2_3, DaylistDatabase.MIGRATION_3_4).build() }
    val api by lazy { NotionApi() }
    val repository by lazy { TaskRepository(this, database, settings, api) }
    override fun onCreate() {
        super.onCreate()
        SyncScheduler.periodic(this)
    }
}
val Context.daylist: DaylistApp get() = applicationContext as DaylistApp
