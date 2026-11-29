package com.usages.app.core.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

object AppUpdateInstaller {

    private const val UPDATES_SUBDIR = "updates"

    fun prepareTargetApkFile(context: Context, apkName: String?): File {
        val dir = File(context.cacheDir, UPDATES_SUBDIR)
        if (!dir.exists()) {
            dir.mkdirs()
        } else {
            // Remove older cached APKs to keep storage clean
            dir.listFiles()?.forEach { old ->
                if (old.isFile && old.name.endsWith(".apk")) {
                    runCatching { old.delete() }
                }
            }
        }
        val safeName = (apkName ?: "usages-update.apk")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .let { if (it.endsWith(".apk")) it else "$it.apk" }
        return File(dir, safeName)
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun buildInstallSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun buildInstallApkIntent(context: Context, apkFile: File): Intent {
        val authority = "${context.packageName}.fileprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, apkFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
