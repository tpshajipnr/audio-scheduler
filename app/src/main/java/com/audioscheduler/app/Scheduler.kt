package com.audioscheduler.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * One exact alarm per scheduled item (AlarmManager.setAlarmClock). These alarms are
 * exempt from Doze and battery saver, and wake the device when they fire.
 */
object Scheduler {
    private const val ACTION = "com.audioscheduler.app.ALARM"

    private fun pending(ctx: Context, id: String): PendingIntent {
        val i = Intent(ctx, AlarmReceiver::class.java)
            .setAction(ACTION)
            .setData(Uri.parse("alarm://item/$id"))
            .putExtra("id", id)
        return PendingIntent.getBroadcast(
            ctx, id.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /** Days use the same numbering as the web page: 0 = Sunday ... 6 = Saturday. */
    private fun daysOf(o: JSONObject): Set<Int> {
        val a = o.optJSONArray("days") ?: return (0..6).toSet()
        val s = HashSet<Int>()
        for (i in 0 until a.length()) s.add(a.getInt(i))
        return s
    }

    fun nextTrigger(o: JSONObject, from: ZonedDateTime): ZonedDateTime? {
        val time = try { LocalTime.parse(o.getString("time")) } catch (e: Exception) { return null }
        val zone = from.zone
        val played = o.optBoolean("played")
        val lastPlayed = o.optString("lastPlayed")
        val date = o.optString("date")

        if (!o.optBoolean("repeat")) {
            if (played) return null
            if (date.isNotEmpty()) {
                val dt = ZonedDateTime.of(LocalDate.parse(date), time, zone)
                return if (dt.isAfter(from)) dt else null
            }
            var dt = ZonedDateTime.of(from.toLocalDate(), time, zone)
            if (!dt.isAfter(from)) dt = dt.plusDays(1)
            return dt
        }

        val days = daysOf(o)
        if (days.isEmpty()) return null
        for (n in 0..7) {
            val d = from.toLocalDate().plusDays(n.toLong())
            if ((d.dayOfWeek.value % 7) !in days) continue
            val dt = ZonedDateTime.of(d, time, zone)
            if (!dt.isAfter(from)) continue
            if (d.toString() == lastPlayed) continue
            return dt
        }
        return null
    }

    fun cancel(ctx: Context, id: String) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.cancel(pending(ctx, id))
    }

    fun schedule(ctx: Context, o: JSONObject) {
        val id = o.optString("id")
        if (id.isEmpty()) return
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.cancel(pending(ctx, id))
        val next = nextTrigger(o, ZonedDateTime.now()) ?: return
        val show = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        am.setAlarmClock(AlarmManager.AlarmClockInfo(next.toInstant().toEpochMilli(), show), pending(ctx, id))
    }

    fun rescheduleAll(ctx: Context) {
        val a = Store.load(ctx)
        for (i in 0 until a.length()) schedule(ctx, a.getJSONObject(i))
    }

    /** Called when an alarm fires: remember that it played, then arm the next occurrence. */
    fun markFired(ctx: Context, id: String) {
        val o = Store.update(ctx, id) {
            it.put("played", true)
            it.put("lastPlayed", LocalDate.now().toString())
        } ?: return
        schedule(ctx, o)
    }
}
