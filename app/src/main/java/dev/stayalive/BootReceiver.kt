package dev.stayalive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences(Keys.PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(Keys.ENABLED, false)) {
            context.startForegroundService(Intent(context, KeepAliveService::class.java))
        }
    }
}
