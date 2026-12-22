package com.example.fucknotes.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.example.fucknotes.ServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Asks the system to let a sync finish after the user has left the app. */
internal interface SyncFinisher {
    fun ask()
    /** Nothing is left to do, or the open app does it itself. */
    fun drop()
}

/**
 * Finishes what was still on its way when the app was left: the pages of a long PDF, or a recording
 * going up. It runs once there is a network, survives a restart of the device, and is gone when the
 * work is done. Nothing is scheduled while there is nothing to do, so it costs no battery.
 *
 * The system's own scheduler is all this needs. WorkManager wraps the same one in a database and a
 * start-up step that every launch of the app would pay for.
 */
class FinishSyncJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            val again = ServiceLocator.sync(this@FinishSyncJob).finishInBackground()
            jobFinished(params, again)
        }
        return true
    }

    /** Time is up or the network went. What has arrived stays, and the rest comes at the next try. */
    override fun onStopJob(params: JobParameters): Boolean {
        scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    internal class Scheduler(private val context: Context) : SyncFinisher {
        private val jobs = context.getSystemService(JobScheduler::class.java)

        override fun ask() {
            val job = JobInfo.Builder(ID, ComponentName(context, FinishSyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setPersisted(true)
                .build()
            jobs.schedule(job)
        }

        override fun drop() = jobs.cancel(ID)

        private companion object { const val ID = 0x51AC }
    }
}
