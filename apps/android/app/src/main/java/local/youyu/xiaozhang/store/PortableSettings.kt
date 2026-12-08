package local.youyu.xiaozhang.store

import android.content.Context
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONObject

enum class LightStyle(val title: String) { Paper("纸色"), White("纯白") }

data class PortableSettings(val appearance: String = "System", val reduceMotion: Boolean = false, val lightStyle: LightStyle = LightStyle.Paper) {
    init { require(appearance in setOf("System","Light","Dark")) { "外观设置无效" } }
    fun usesDark(systemDark: Boolean) = appearance == "Dark" || (appearance == "System" && systemDark)

    fun save(store: Ledger) {
        store.db.openHelper.writableDatabase.execSQL(
            "INSERT OR REPLACE INTO portable_settings(id,appearance,reduceMotion,lightStyle) VALUES(1,?,?,?)",
            arrayOf<Any>(appearance, if (reduceMotion) 1 else 0, lightStyle.name))
    }

    companion object {
        fun onOpen(context: Context): RoomDatabase.Callback {
            val old = context.applicationContext.getSharedPreferences("appearance",Context.MODE_PRIVATE)
            return object : RoomDatabase.Callback() {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    db.execSQL("INSERT OR IGNORE INTO portable_settings(id,appearance,reduceMotion) VALUES(1,?,0)",
                        arrayOf(old.getString("mode","System")!!))
                }
            }
        }

        fun read(store: Ledger): PortableSettings = store.db.openHelper.readableDatabase.query(
            "SELECT appearance,reduceMotion,lightStyle FROM portable_settings WHERE id=1").use {
            if (it.moveToFirst()) PortableSettings(it.getString(0), it.getInt(1) != 0, LightStyle.valueOf(it.getString(2))) else PortableSettings()
        }
    }
}

internal data class BackupSettings(val preferences: PortableSettings,val attachmentsEnabled: Boolean) {
    fun document() = JSONObject().put("appearance",preferences.appearance)
        .put("reduceMotion",preferences.reduceMotion).put("attachmentsEnabled",attachmentsEnabled)
        .also { if (preferences.lightStyle == LightStyle.White) it.put("lightStyle",preferences.lightStyle.name) }

    fun install(store: Ledger) {
        preferences.save(store)
        val profile = requireNotNull(store.dao.profile()) { "请先打开本机账本" }
        profile.attachments = attachmentsEnabled
        store.dao.updateProfile(profile)
    }

    companion object {
        fun capture(store: Ledger) = BackupSettings(PortableSettings.read(store),store.dao.profile().attachments)
        fun decode(doc: JSONObject, format: Int): BackupSettings {
            val fields = setOf("appearance","reduceMotion","attachmentsEnabled")
            val expected = if (format >= 11) fields + "lightStyle" else fields
            require(doc.keys().asSequence().toSet() == expected &&
                doc.get("appearance") is String && doc.get("reduceMotion") is Boolean && doc.get("attachmentsEnabled") is Boolean) {
                "备份中的设置无效"
            }
            val style = if(format >= 11) LightStyle.entries.firstOrNull { it.name == doc.get("lightStyle") }
                ?: throw IllegalArgumentException("浅色风格无效") else LightStyle.Paper
            return BackupSettings(PortableSettings(doc.getString("appearance"),doc.getBoolean("reduceMotion"),style),doc.getBoolean("attachmentsEnabled"))
        }
    }
}
