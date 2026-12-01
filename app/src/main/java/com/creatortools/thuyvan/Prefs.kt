package com.creatortools.thuyvan

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** Cài đặt của app (SharedPreferences). Trang HTML đọc/ghi qua NativeBridge.getSettings()/setSetting(). */
object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(c: Context) {
        if (!::sp.isInitialized) sp = c.applicationContext.getSharedPreferences("ctwm", Context.MODE_PRIVATE)
    }

    var useReal: Boolean
        get() = sp.getBoolean("useReal", true)
        set(v) = sp.edit().putBoolean("useReal", v).apply()
    var realFrac: Int
        get() = sp.getInt("realFrac", 85)
        set(v) = sp.edit().putInt("realFrac", v.coerceIn(0, 100)).apply()
    /** Thoát app lúc đang huấn luyện thì tự chuyển sang chạy ngầm. */
    var autoBg: Boolean
        get() = sp.getBoolean("autoBg", true)
        set(v) = sp.edit().putBoolean("autoBg", v).apply()
    var onlyCharging: Boolean
        get() = sp.getBoolean("onlyCharging", false)
        set(v) = sp.edit().putBoolean("onlyCharging", v).apply()
    var autoCharge: Boolean
        get() = sp.getBoolean("autoCharge", false)
        set(v) = sp.edit().putBoolean("autoCharge", v).apply()
    var autoStart: Boolean
        get() = sp.getBoolean("autoStart", false)
        set(v) = sp.edit().putBoolean("autoStart", v).apply()
    /** Dịch vụ chạy ngầm đang được người dùng muốn bật (để hệ thống khởi động lại dịch vụ thì biết có nên tiếp tục). */
    var bgWanted: Boolean
        get() = sp.getBoolean("bgWanted", false)
        set(v) = sp.edit().putBoolean("bgWanted", v).apply()
    var lastManualStop: Long
        get() = sp.getLong("lastManualStop", 0L)
        set(v) = sp.edit().putLong("lastManualStop", v).apply()
    /** Tập album (BUCKET_ID) được chọn; rỗng = tất cả. */
    var albums: Set<String>
        get() = sp.getStringSet("albums", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("albums", HashSet(v)).apply()

    fun settingsJson(): String = JSONObject()
        .put("useReal", useReal).put("realFrac", realFrac).put("autoBg", autoBg)
        .put("onlyCharging", onlyCharging).put("autoCharge", autoCharge).put("autoStart", autoStart)
        .toString()

    /** @return true nếu key hợp lệ. */
    fun set(key: String, value: String): Boolean {
        val b = value == "true"
        when (key) {
            "useReal" -> useReal = b
            "realFrac" -> realFrac = value.toIntOrNull() ?: return false
            "autoBg" -> autoBg = b
            "onlyCharging" -> onlyCharging = b
            "autoCharge" -> autoCharge = b
            "autoStart" -> autoStart = b
            else -> return false
        }
        return true
    }
}
