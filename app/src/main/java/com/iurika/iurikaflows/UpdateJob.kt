package com.iurika.iurikaflows

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import kotlin.concurrent.thread

// Periodic background check: installs every update it finds, if auto-update is on for that app
class UpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            runCatching {
                val apps = Store.fetch(this)
                val auto = apps.filter { it.hasUpdate && Store.autoUpdates(this, it) }
                announce(apps - auto.toSet())
                // The store itself last: updating it kills this process
                auto.sortedBy { it.isSelf }.forEach { Store.install(this, it) }
            }
            jobFinished(params, false)
        }
        return true
    }

    // Apps not auto-updated (auto-update off, or not installed): one notification per new release tag, once.
    // First sighting of a repo only records its tag, so the first run doesn't notify every app at once.
    private fun announce(apps: List<App>) {
        val seen = getSharedPreferences("seen", MODE_PRIVATE)
        for (app in apps) {
            val last = seen.getString(app.repo, null)
            seen.edit().putString(app.repo, app.tag).apply()
            if (last == null || !isNewer(app.tag, last) || (app.installed != null && !app.hasUpdate)) continue
            val what = if (app.installed != null) "Mise à jour ${app.installed} → ${app.tag}" else "Nouvelle version ${app.tag} (pas installée)"
            Store.notify(this, app.repo.hashCode(), "${app.repo} : ${app.tag} disponible", what,
                Intent(this, DetailActivity::class.java).putExtra("repo", app.repo))
        }
    }

    override fun onStopJob(params: JobParameters) = true

    companion object {
        // force = settings changed (frequency, Wi-Fi only), replace the scheduled job
        fun schedule(ctx: Context, force: Boolean = false) {
            val js = ctx.getSystemService(JobScheduler::class.java)
            if (!force && js.getPendingJob(1) != null) return
            val s = Store.settings(ctx)
            js.schedule(JobInfo.Builder(1, ComponentName(ctx, UpdateJob::class.java))
                // flex: run in the last quarter hour of each period; without it Android may run it anywhere in the period,
                // so the checks looked random rather than every 1 / 6 / 24 h
                .setPeriodic(Store.freqMs(ctx), 15 * 60 * 1000L)
                .setRequiredNetworkType(if (s.getBoolean("wifi", true)) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build())
        }
    }
}
