package com.example.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists exact clear/force-stop timestamps per package in SharedPreferences
 * so UsageStatsManager historical events never make cleared apps reappear until
 * the user genuinely launches them AFTER the recorded timestamp.
 */
object ClearedAppsStore {

    private const val PREFS_NAME = "tv_switcher_cleared_apps"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadAll(context: Context): Map<String, Long> {
        val out = HashMap<String, Long>()
        prefs(context).all.forEach { (key, value) ->
            if (value is Long && value > 0L) {
                out[key] = value
            }
        }
        return out
    }

    fun recordCleared(context: Context, packageName: String, timestampMs: Long = System.currentTimeMillis()) {
        if (packageName.isBlank()) return
        prefs(context).edit().putLong(packageName, timestampMs).apply()
    }

    fun recordClearedBatch(context: Context, packageNames: Collection<String>, timestampMs: Long = System.currentTimeMillis()) {
        if (packageNames.isEmpty()) return
        val editor = prefs(context).edit()
        packageNames.forEach { pkg ->
            if (pkg.isNotBlank()) {
                editor.putLong(pkg, timestampMs)
            }
        }
        editor.apply()
    }

    fun shouldExclude(packageName: String, lastEventMs: Long, clearedTimestamps: Map<String, Long>): Boolean {
        val clearedAt = clearedTimestamps[packageName] ?: return false
        return lastEventMs <= clearedAt
    }

    fun pruneRelaunched(context: Context, relaunchedPackages: Collection<String>) {
        if (relaunchedPackages.isEmpty()) return
        val editor = prefs(context).edit()
        relaunchedPackages.forEach { pkg -> editor.remove(pkg) }
        editor.apply()
    }
}
