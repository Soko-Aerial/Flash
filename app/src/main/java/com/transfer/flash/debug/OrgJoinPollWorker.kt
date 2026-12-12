@file:OptIn(com.transfer.flash.core.common.annotation.FlashInternalApi::class)

package com.transfer.flash.debug

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.transfer.flash.core.enterprise.orgs.AndroidPendingOrgJoinStore
import java.util.concurrent.TimeUnit

/**
 * Asks the organisation's hub about this device's waiting join request while Flash is in the background
 * (MASTER-MULTITENANT-PLAN M7 decision 5): WorkManager `org-join-poll`, every 15 minutes, network required. It is enqueued
 * while a request is stored and cancelled when the request ends ([DiscoveryEngineHolder] follows the flow's `pending`).
 *
 * An acceptance enrols through `EnterpriseHub.enroll`, which needs the engine, so a run with no engine starts it, polls once
 * and stops it again unless the service or the UI took it over meanwhile (the keep-alive worker's rule).
 */
class OrgJoinPollWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!AndroidPendingOrgJoinStore(applicationContext).hasRecord()) {
            cancel(applicationContext)
            return Result.success()
        }
        val startedHere = !DiscoveryEngineHolder.isRunning()
        val lease = DiscoveryEngineHolder.acquireWakeLockLease("org-join-poll", WINDOW_MS)
        try {
            if (startedHere) {
                val started = runCatching { DiscoveryEngineHolder.ensureStarted(applicationContext) }
                if (started.isFailure) {
                    Log.w(TAG, "org join poll: engine start failed", started.exceptionOrNull())
                    return Result.retry()
                }
            }
            val onboarding = DiscoveryEngineHolder.currentOrgOnboarding()
            if (onboarding == null) {
                // This build (or this start's override) has no organisation list: nothing can ever be polled.
                cancel(applicationContext)
                return Result.success()
            }
            onboarding.flow.poll()
            return Result.success()
        } finally {
            lease.release()
            if (startedHere && !FlashBackgroundService.isActive() && !isFlashAppInForeground()) {
                runCatching { DiscoveryEngineHolder.stopAll() }.onFailure { Log.w(TAG, "org join poll: engine stop failed", it) }
            }
        }
    }

    companion object {
        private const val TAG = "OrgJoinPoll"
        const val WORK_NAME = "org-join-poll"
        private const val INTERVAL_MINUTES = 15L

        /** Engine start, one poll and an enrolment fit well inside this. */
        private const val WINDOW_MS = 60_000L

        /** Enqueues the periodic poll, keeping a copy already scheduled so the interval is not restarted. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<OrgJoinPollWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            runCatching {
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
            }.onFailure { Log.w(TAG, "org join poll: could not schedule", it) }
        }

        /** Stops the periodic poll: no request is waiting any more. */
        fun cancel(context: Context) {
            runCatching { WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME) }
                .onFailure { Log.w(TAG, "org join poll: could not cancel", it) }
        }
    }
}
