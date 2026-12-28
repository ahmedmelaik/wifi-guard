package com.melaik.wifiguard.info

import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Process
import android.os.RemoteException
import java.util.Calendar

data class AppUsage(val name: String, val wifiBytes: Long, val mobileBytes: Long) {
    val total get() = wifiBytes + mobileBytes
}

/** How much data each app on this phone used. Needs the "usage access" setting. */
class AppTraffic(private val context: Context) {
    @Suppress("DEPRECATION")
    fun isAllowed(): Boolean = context.getSystemService(AppOpsManager::class.java)
        .checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED

    fun read(days: Int): List<AppUsage> {
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            add(Calendar.DAY_OF_YEAR, 1 - days)
        }.timeInMillis
        val wifi = bytes(ConnectivityManager.TYPE_WIFI, start)
        val mobile = bytes(ConnectivityManager.TYPE_MOBILE, start)
        return (wifi.keys + mobile.keys).groupBy(::nameOf).mapNotNull { (name, uids) ->
            if (name == null) return@mapNotNull null
            AppUsage(name, uids.sumOf { wifi[it] ?: 0 }, uids.sumOf { mobile[it] ?: 0 })
        }.filter { it.total > 0 }.sortedByDescending { it.total }
    }

    @Suppress("DEPRECATION")
    private fun bytes(type: Int, start: Long): Map<Int, Long> {
        val result = mutableMapOf<Int, Long>()
        try {
            context.getSystemService(NetworkStatsManager::class.java)
                .querySummary(type, null, start, System.currentTimeMillis())?.use { stats ->
                    val bucket = NetworkStats.Bucket()
                    while (stats.hasNextBucket()) {
                        stats.getNextBucket(bucket)
                        result.merge(bucket.uid, bucket.rxBytes + bucket.txBytes, Long::plus)
                    }
                }
        } catch (_: SecurityException) {
            // Android 9 and older keep mobile data behind a phone permission; Wi-Fi still works.
        } catch (_: RemoteException) {
            // Statistics are not available right now.
        }
        return result
    }

    private fun nameOf(uid: Int): String? {
        val packages = context.packageManager
        return packages.getPackagesForUid(uid)?.firstNotNullOfOrNull {
            try {
                packages.getApplicationLabel(packages.getApplicationInfo(it, 0)).toString()
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
    }

    private inline fun NetworkStats.use(action: (NetworkStats) -> Unit) = try {
        action(this)
    } finally {
        close()
    }
}
