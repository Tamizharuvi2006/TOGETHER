package com.together.music

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.together.music.data.SessionInvite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class DuoInviteJobService : JobService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runningJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        if (!BuildConfig.FIREBASE_CONFIGURED) return false
        runningJob?.cancel()
        runningJob = serviceScope.launch {
            try {
                checkPendingDuoInvite(applicationContext)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        runningJob?.cancel()
        return true
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val JOB_ID = 42071
        private const val PERIODIC_INTERVAL_MS = 15 * 60 * 1000L
        private val http = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()

        fun schedule(context: Context) {
            if (!BuildConfig.FIREBASE_CONFIGURED) return
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            if (scheduler.getPendingJob(JOB_ID) != null) return
            val component = ComponentName(context.applicationContext, DuoInviteJobService::class.java)
            val info = JobInfo.Builder(JOB_ID, component)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(PERIODIC_INTERVAL_MS)
                .setPersisted(true)
                .build()
            runCatching { scheduler.schedule(info) }
        }

        fun cancel(context: Context) {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            runCatching { scheduler.cancel(JOB_ID) }
        }

        private fun checkPendingDuoInvite(context: Context) {
            val user = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull() ?: return
            val token = runCatching { Tasks.await(user.getIdToken(false), 10, TimeUnit.SECONDS).token }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: return
            val dbBase = runCatching { FirebaseDatabase.getInstance().reference.toString().trimEnd('/') }.getOrNull()
                ?.takeIf { it.startsWith("https://") } ?: return

            val pairId = runCatching {
                val cached = context.getSharedPreferences("together_session_cache", Context.MODE_PRIVATE)
                    .getString("pair_${user.uid}", null)?.takeIf { it.isNotBlank() }
                if (cached != null) cached else {
                    val req = Request.Builder().url("$dbBase/users/${user.uid}/pairId.json?auth=$token").build()
                    http.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        resp.body.string().trim().trim('"').takeIf { it.isNotBlank() && it != "null" }
                    }
                }
            }.getOrNull() ?: return

            val inviteJson = runCatching {
                val req = Request.Builder().url("$dbBase/pairs/$pairId/invite.json?auth=$token").build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val raw = resp.body.string().trim()
                    if (raw == "null" || !raw.startsWith("{")) null else JSONObject(raw)
                }
            }.getOrNull() ?: return

            val status = inviteJson.optString("status")
            val fromUid = inviteJson.optString("fromUid")
            val inviteId = inviteJson.optString("inviteId")
            if (status == "pending" && inviteId.isNotBlank() && fromUid != user.uid) {
                InviteNotifier.showInviteNotification(
                    context,
                    SessionInvite(
                        inviteId = inviteId,
                        fromUid = fromUid,
                        fromName = inviteJson.optString("fromName").ifBlank { "Partner" },
                        status = status,
                        trackTitle = inviteJson.optString("trackTitle"),
                        updatedAt = inviteJson.optLong("updatedAt", 0L)
                    )
                )
            }
        }
    }
}
