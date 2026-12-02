package com.creatortools.thuyvan

import android.content.Context
import android.content.SharedPreferences

/** Cài đặt của app (SharedPreferences). Đọc trực tiếp từ giao diện Compose và từ engine. */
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
    var onlyCharging: Boolean
        get() = sp.getBoolean("onlyCharging", false)
        set(v) = sp.edit().putBoolean("onlyCharging", v).apply()
    var autoCharge: Boolean
        get() = sp.getBoolean("autoCharge", false)
        set(v) = sp.edit().putBoolean("autoCharge", v).apply()
    var autoStart: Boolean
        get() = sp.getBoolean("autoStart", false)
        set(v) = sp.edit().putBoolean("autoStart", v).apply()
    /** Dịch vụ chạy ngầm đang được người dùng muốn bật (hệ thống khởi động lại dịch vụ thì biết có nên tiếp tục). */
    var bgWanted: Boolean
        get() = sp.getBoolean("bgWanted", false)
        set(v) = sp.edit().putBoolean("bgWanted", v).apply()
    var lastManualStop: Long
        get() = sp.getLong("lastManualStop", 0L)
        set(v) = sp.edit().putLong("lastManualStop", v).apply()
    var albums: Set<String>
        get() = sp.getStringSet("albums", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("albums", HashSet(v)).apply()

    /** Ngưỡng z dò (×0,1): đầu dò thường / nhánh mờ chuyển động. */
    var zDet: Int
        get() = sp.getInt("zDet", 55)
        set(v) = sp.edit().putInt("zDet", v.coerceIn(30, 150)).apply()
    var zDetM: Int
        get() = sp.getInt("zDetM", 65)
        set(v) = sp.edit().putInt("zDetM", v.coerceIn(30, 200)).apply()

    /** Số luồng tính toán (mặc định: số lõi − 2, tối đa 4, tối thiểu 1). */
    var threads: Int
        get() = sp.getInt("threads", (Runtime.getRuntime().availableProcessors() - 2).coerceIn(1, 4))
        set(v) = sp.edit().putInt("threads", v.coerceIn(1, 8)).apply()
    /** Số mẫu mỗi luồng trong một bước (batch = luồng × số này). */
    var perWorker: Int
        get() = sp.getInt("perWorker", 8)
        set(v) = sp.edit().putInt("perWorker", v.coerceIn(2, 32)).apply()
    /** Tốc độ học nền (×0,001). */
    var lrMilli: Int
        get() = sp.getInt("lrMilli", 4)
        set(v) = sp.edit().putInt("lrMilli", v.coerceIn(1, 12)).apply()
}
