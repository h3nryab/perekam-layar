package com.perekamlayar.app

import android.content.Context

/** Pengaturan pengguna yang disimpan di SharedPreferences. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** 0 = 720p, 1 = 1080p, 2 = resolusi asli layar */
    var quality: Int
        get() = sp.getInt("quality", 1)
        set(value) = sp.edit().putInt("quality", value).apply()

    var fps: Int
        get() = sp.getInt("fps", 30)
        set(value) = sp.edit().putInt("fps", value).apply()

    var mic: Boolean
        get() = sp.getBoolean("mic", false)
        set(value) = sp.edit().putBoolean("mic", value).apply()

    var countdown: Boolean
        get() = sp.getBoolean("countdown", true)
        set(value) = sp.edit().putBoolean("countdown", value).apply()
}
