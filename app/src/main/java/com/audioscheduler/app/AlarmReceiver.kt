package com.audioscheduler.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        if (Store.get(ctx, id) == null) return
        Scheduler.markFired(ctx, id)
        try {
            ctx.startForegroundService(Intent(ctx, PlayerService::class.java).putExtra("id", id))
        } catch (e: Exception) {
            android.util.Log.e("AudioScheduler", "Could not start playback service", e)
        }
    }
}
