package com.garulf.lightstream.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.garulf.lightstream.BuildConfig
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UpdateState(
    val beta: Boolean,
    val automatic: Boolean,
    val status: String = "Version ${BuildConfig.VERSION_NAME}",
    val action: String = "Check for updates",
    val busy: Boolean = false,
)

internal fun canAutoInstall(sdk: Int, interactive: Boolean, granted: Boolean, declined: Boolean) =
    sdk >= 31 && !interactive && granted && !declined

class AppUpdates private constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val feed = ReleaseFeed()
    private val current = MutableStateFlow(
        UpdateState(
            beta = prefs.getBoolean("beta", false),
            automatic = prefs.getBoolean("automatic", true),
        )
    )
    val state: StateFlow<UpdateState> = current
    private var available: Release? = null
    private var requester = WeakReference<Activity>(null)
    private var timeout: Job? = null

    init {
        Release.from(prefs.getString("name", "").orEmpty(), prefs.getLong("size", 0))
            ?.takeIf { it.code > BuildConfig.VERSION_CODE && (!it.preview || current.value.beta) }
            ?.let { showRelease(it) }
        if (current.value.automatic) schedule()
    }

    fun setAutomatic(enabled: Boolean) {
        if (current.value.busy) return
        current.value = current.value.copy(automatic = enabled)
        prefs.edit().putBoolean("automatic", enabled).apply()
        if (enabled) schedule() else WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    fun setBeta(enabled: Boolean) {
        if (current.value.busy || current.value.beta == enabled) return
        current.value = current.value.copy(beta = enabled)
        prefs.edit().putBoolean("beta", enabled).apply()
        clearRelease()
        scope.launch { check(automatic = false) }
    }

    fun performAction(activity: Activity) {
        if (current.value.busy) return
        val release = available
        when {
            release == null -> scope.launch { check(automatic = false) }
            !context.packageManager.canRequestPackageInstalls() -> {
                showRelease(release, "Allow installs from Light Stream, then select Install")
                val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                runCatching { activity.startActivity(settings) }.onFailure {
                    showRelease(release, "Allow installs from Light Stream in TV settings")
                }
            }
            else -> {
                requester = WeakReference(activity)
                scope.launch { runUpdate { install(release, manual = true) } }
            }
        }
    }

    internal suspend fun check(automatic: Boolean) = withContext(Dispatchers.Main.immediate) {
        if (automatic && !current.value.automatic) return@withContext
        runUpdate {
            working("Checking for updates")
            val latest = withContext(Dispatchers.IO) { feed.latest(current.value.beta) }
            if (latest == null || latest.code <= BuildConfig.VERSION_CODE) {
                clearRelease(if (latest == null) "No public release available" else "Up to date")
            } else {
                prefs.edit().putString("name", latest.name).putLong("size", latest.size).apply()
                available = latest
                if (automatic && canInstall(latest)) install(latest, manual = false) else showRelease(latest)
            }
        }
    }

    private suspend fun runUpdate(action: suspend () -> Unit) {
        if (current.value.busy) return
        try {
            action()
        } catch (cancelled: CancellationException) {
            idle()
            throw cancelled
        } catch (failure: Exception) {
            clearRelease((failure as? UpdateFailure)?.message ?: "Update failed. Check your connection and storage.")
        }
    }

    private fun canInstall(release: Release) = current.value.automatic && canAutoInstall(
        Build.VERSION.SDK_INT,
        context.getSystemService(PowerManager::class.java)?.isInteractive != false,
        context.packageManager.canRequestPackageInstalls(),
        prefs.getInt("declined", -1) == release.code,
    )

    private suspend fun install(release: Release, manual: Boolean) {
        working("Downloading ${release.name}")
        val committed = withContext(Dispatchers.IO) {
            val apk = File(context.cacheDir, "update.apk")
            try {
                feed.download(release, apk) { percent ->
                    ensureActive()
                    working("Downloading ${release.name}   $percent%")
                }
                ensureActive()
                verifyArchive(context, apk, release)
                working("Installing ${release.name}")
                submitUpdate(context, apk, manual) {
                    ensureActive()
                    manual || canInstall(release)
                }
            } finally {
                apk.delete()
            }
        }
        if (!committed) showRelease(release)
        else if (current.value.busy) {
            timeout = scope.launch {
                delay(TimeUnit.MINUTES.toMillis(5))
                finishInstall(PackageInstaller.STATUS_FAILURE)
            }
        }
    }

    internal fun confirm(intent: Intent): Boolean {
        val activity = requester.get()?.takeIf { it.hasWindowFocus() } ?: return false
        return runCatching { activity.startActivity(intent) }.isSuccess
    }

    internal fun finishInstall(status: Int) {
        timeout?.cancel()
        requester.clear()
        val release = available
        if (status == PackageInstaller.STATUS_SUCCESS) {
            clearRelease("Updated")
        } else if (release != null) {
            prefs.edit().putInt("declined", release.code).apply()
            val message = when (status) {
                PackageInstaller.STATUS_FAILURE_ABORTED -> "Installation canceled"
                PackageInstaller.STATUS_PENDING_USER_ACTION -> "Confirm this update on the TV"
                PackageInstaller.STATUS_FAILURE_STORAGE -> "Free up storage and try again"
                else -> "Android couldn't install this update"
            }
            showRelease(release, message)
        }
    }

    private fun working(status: String) {
        current.update { it.copy(status = status, action = "Please wait", busy = true) }
    }

    private fun showRelease(release: Release, status: String = "Version ${release.name} available") {
        available = release
        current.value = current.value.copy(status = status, action = "Install ${release.name}", busy = false)
    }

    private fun idle() {
        val state = current.value
        current.value = UpdateState(state.beta, state.automatic)
        available?.let { showRelease(it) }
    }

    private fun clearRelease(status: String = "Version ${BuildConfig.VERSION_NAME}") {
        available = null
        prefs.edit().remove("name").remove("size").apply()
        current.value = UpdateState(current.value.beta, current.value.automatic, status)
    }

    private fun schedule() {
        val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val request = PeriodicWorkRequestBuilder<UpdateWorker>(6, TimeUnit.HOURS).setConstraints(online).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    companion object {
        private const val WORK = "light-stream-updates"
        private var instance: AppUpdates? = null

        @Synchronized
        fun get(context: Context): AppUpdates =
            instance ?: AppUpdates(context.applicationContext).also { instance = it }
    }
}

class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        AppUpdates.get(applicationContext).check(automatic = true)
        return Result.success()
    }
}
