package com.alexatv.controller.updater

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.alexatv.controller.model.UpdateConfig
import com.alexatv.controller.services.UpdateCheckWorker
import java.util.concurrent.TimeUnit

/**
 * Programa o cancela la comprobación periódica automática de actualizaciones mediante WorkManager.
 */
class UpdateScheduler(context: Context) {

    private val workManager = WorkManager.getInstance(context.applicationContext)

    fun applySchedule(config: UpdateConfig) {
        if (!config.autoCheckEnabled) {
            workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(
            repeatInterval = config.interval.hours,
            repeatIntervalTimeUnit = TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .build()

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    companion object {
        const val UNIQUE_WORK_NAME = "alexa_tv_periodic_update_check"
    }
}
