package com.audioscheduler.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Re-arms every alarm after a reboot, app update, or clock / time-zone change. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Scheduler.rescheduleAll(ctx)
    }
}
