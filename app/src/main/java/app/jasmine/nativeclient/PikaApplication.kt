package app.jasmine.nativeclient

import android.app.Application
import java.io.File

class PikaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = getSharedPreferences("pika_reader", MODE_PRIVATE)
        idFile = filesDir.resolve("pica-ids.json")
    }

    internal companion object {
        lateinit var instance: PikaApplication
            private set
        private lateinit var prefs: android.content.SharedPreferences

        fun listPreference(key: String): String? = prefs.getString(key, null)

        fun saveListPreference(key: String, value: String) {
            prefs.edit().putString(key, value).apply()
        }

        fun quality(): String = prefs.getString("quality", "original") ?: "original"

        fun setQuality(value: String) {
            prefs.edit().putString("quality", value).apply()
        }

        fun shelf(account: Long, kind: String) =
            org.json.JSONObject(prefs.getString("$account:$kind", "{}") ?: "{}")

        fun saveShelf(account: Long, kind: String, data: org.json.JSONObject) {
            prefs.edit().putString("$account:$kind", data.toString()).apply()
        }

        lateinit var idFile: File
            private set
    }
}
