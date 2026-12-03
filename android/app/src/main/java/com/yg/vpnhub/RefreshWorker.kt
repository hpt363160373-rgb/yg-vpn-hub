package com.yg.vpnhub

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import kotlinx.coroutines.runBlocking
import java.util.concurrent.TimeUnit

/** 后台按设置的间隔刷新全部启用的订阅。 */
class RefreshWorker(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {
    override fun doWork(): Result {
        val ctx = applicationContext
        val list = SubStore.sources(ctx)
        val updated = runBlocking { SubStore.updateAll(ctx, list) }
        SubStore.saveSources(ctx, updated)
        return if (updated.any { it.count > 0 }) Result.success() else Result.retry()
    }

    companion object {
        private const val NAME = "sub-refresh"

        fun schedule(ctx: Context, on: Boolean, hours: Long = 6) {
            val wm = WorkManager.getInstance(ctx)
            wm.cancelUniqueWork(NAME)
            if (!on) return
            val h = hours.coerceIn(1, 24)
            val req = PeriodicWorkRequestBuilder<RefreshWorker>(h, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }
    }
}
