package io.github.h4ndbask3t.healthconnectbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** After an app update: re-apply the periodic schedule (and drop a legacy job name) without opening the app. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) SyncWorker.schedule(context.applicationContext)
    }
}
