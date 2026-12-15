package com.garulf.lightstream.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import java.io.File

internal data class ApkIdentity(
    val packageName: String,
    val versionName: String?,
    val code: Long,
    val signers: Set<String>,
) {
    fun verifyAgainst(installed: ApkIdentity, release: Release) {
        if (packageName != installed.packageName || code <= installed.code ||
            code != release.code.toLong() || versionName != release.name
        ) throw UpdateFailure("The APK does not match this release")
        if (signers.isEmpty() || signers != installed.signers) {
            throw UpdateFailure("The APK was signed with a different key")
        }
    }
}

@Suppress("DEPRECATION")
private fun PackageInfo.identity(): ApkIdentity {
    val signers = if (Build.VERSION.SDK_INT >= 28) signingInfo?.apkContentsSigners else signatures
    val code = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()
    return ApkIdentity(packageName, versionName, code, signers.orEmpty().mapTo(mutableSetOf(), Signature::toCharsString))
}

@Suppress("DEPRECATION")
internal fun verifyArchive(context: Context, apk: File, release: Release) {
    val packages = context.packageManager
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val installed = packages.getPackageInfo(context.packageName, flags)
    val candidate = packages.getPackageArchiveInfo(apk.path, flags)
        ?: throw UpdateFailure("Invalid Android package")
    candidate.identity().verifyAgainst(installed.identity(), release)
}

internal fun submitUpdate(context: Context, apk: File, manual: Boolean, stillAllowed: () -> Boolean): Boolean {
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(context.packageName)
        setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) {
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
    }
    val id = installer.createSession(params)
    var committed = false
    try {
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { output ->
                apk.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            if (!stillAllowed()) return false
            val callback = Intent(context, UpdateResultReceiver::class.java).putExtra("manual", manual)
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val sender = PendingIntent.getBroadcast(context, id, callback, flags or PendingIntent.FLAG_UPDATE_CURRENT)
            session.commit(sender.intentSender)
            committed = true
        }
        return true
    } finally {
        if (!committed) runCatching { installer.abandonSession(id) }
    }
}

class UpdateResultReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        val updates = AppUpdates.get(context)
        val result = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (result == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmation = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            if (intent.getBooleanExtra("manual", false) && confirmation != null && updates.confirm(confirmation)) return
            val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
            runCatching { context.packageManager.packageInstaller.abandonSession(id) }
        }
        updates.finishInstall(result)
    }
}
