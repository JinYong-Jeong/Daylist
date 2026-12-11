package app.daylist.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Connection(
    val token: String, val databaseId: String, val sourceId: String,
    val titleProperty: String, val dateProperty: String, val completedProperty: String,
    val sourceName: String,
)

class SecureSettings(context: Context) {
    private val prefs = context.getSharedPreferences("daylist_settings", Context.MODE_PRIVATE)
    private val completedVisibility = kotlinx.coroutines.flow.MutableStateFlow(prefs.getBoolean("show_completed", false))
    val showCompletedFlow = completedVisibility.asStateFlow()
    var showCompleted: Boolean
        get() = completedVisibility.value
        set(value) { prefs.edit().putBoolean("show_completed", value).apply(); completedVisibility.value = value }
    private val keyAlias = "daylist.notion.aes.v1"
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    @Synchronized fun connection(): Connection? {
        val blob = prefs.getString("connection", null) ?: return null
        val pieces = blob.split(":")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(pieces[0], Base64.NO_WRAP)))
        val json = JSONObject(String(cipher.doFinal(Base64.decode(pieces[1], Base64.NO_WRAP)), Charsets.UTF_8))
        return Connection(json.getString("token"), json.getString("database"), json.getString("source"),
            json.getString("title"), json.getString("date"), json.getString("completed"), json.getString("name"))
    }
    @Synchronized fun save(connection: Connection) {
        val json = JSONObject().put("token", connection.token).put("database", connection.databaseId)
            .put("source", connection.sourceId).put("title", connection.titleProperty).put("date", connection.dateProperty)
            .put("completed", connection.completedProperty).put("name", connection.sourceName)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encrypted = cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        val blob = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(encrypted, Base64.NO_WRAP)
        check(prefs.edit().putString("connection", blob).putBoolean("demo", false).commit()) { "연결 정보를 저장하지 못했습니다." }
    }
    val hasConnection get() = prefs.contains("connection")
    var demo: Boolean
        get() = prefs.getBoolean("demo", false)
        set(value) { check(prefs.edit().putBoolean("demo", value).commit()) }
    var notifications: Boolean
        get() = prefs.getBoolean("notifications", false)
        set(value) { prefs.edit().putBoolean("notifications", value).apply() }
    var publicNotification: Boolean
        get() = prefs.getBoolean("public_notification", false)
        set(value) { prefs.edit().putBoolean("public_notification", value).apply() }
    var theme: String
        get() = prefs.getString("theme", "system") ?: "system"
        set(value) { prefs.edit().putString("theme", value).apply() }
    var widgetTextSize: Int
        get() = prefs.getInt("widget_text_size", 1).coerceIn(0, 2)
        set(value) { prefs.edit().putInt("widget_text_size", value.coerceIn(0, 2)).apply() }
}
