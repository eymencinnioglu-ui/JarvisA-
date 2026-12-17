package com.jarvis.ai

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("jarvis", Context.MODE_PRIVATE)
    fun int(c: Context, k: String, d: Int) = sp(c).getInt(k, d)
    fun setInt(c: Context, k: String, v: Int) = sp(c).edit().putInt(k, v).apply()
}

object DeviceGuard {
    private fun info(c: Context): ActivityManager.MemoryInfo {
        val mi = ActivityManager.MemoryInfo()
        (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        return mi
    }
    fun availMb(c: Context): Long = info(c).availMem / 1048576
    fun lowMemory(c: Context): Boolean {
        val mi = info(c)
        return mi.lowMemory || mi.availMem < 200L * 1048576
    }
    fun hot(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val pm = c.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
    }
    /** Conservative estimate: mapped weights + runtime/context overhead.
     * GGUF architecture and KV-cache type vary, so this is a safety heuristic, not a guarantee.
     */
    fun estimateMb(fileBytes: Long, nCtx: Int): Long {
        val weights = fileBytes / 1048576.0 * 1.30
        val context = nCtx.coerceIn(512, 4096) * 0.12
        return (weights + context + 280).toLong()
    }

    fun recommendedThreads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 2)
}
