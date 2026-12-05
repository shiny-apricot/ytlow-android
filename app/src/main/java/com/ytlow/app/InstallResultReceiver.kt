package com.ytlow.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        val confirmIntent: Intent? = if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
        } else {
            null
        }

        // Always forward install status and any confirmation Intent to MainActivity so
        // confirmation launches from a foreground Activity (avoiding Android 10-14 BAL drops).
        val feedbackIntent = Intent(ACTION_INSTALL_FEEDBACK).apply {
            setPackage(context.packageName)
            putExtra(PackageInstaller.EXTRA_STATUS, status)
            putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, statusMessage)
            if (confirmIntent != null) {
                putExtra(Intent.EXTRA_INTENT, confirmIntent)
            }
        }
        context.sendBroadcast(feedbackIntent)
    }

    companion object {
        const val ACTION_INSTALL_FEEDBACK = "com.ytlow.app.ACTION_INSTALL_FEEDBACK"
    }
}
