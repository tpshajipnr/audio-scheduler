package com.audioscheduler.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Saves scheduled items (items.json) and their audio files (audio/<id>) in the app's private storage. */
object Store {
    private val lock = Any()

    private fun itemsFile(ctx: Context) = File(ctx.filesDir, "items.json")

    fun audioFile(ctx: Context, id: String): File {
        val dir = File(ctx.filesDir, "audio")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, id.replace(Regex("[^A-Za-z0-9_-]"), "_"))
    }

    private fun read(ctx: Context): JSONArray {
        return try {
            val f = itemsFile(ctx)
            if (f.exists()) JSONArray(f.readText()) else JSONArray()
        } catch (e: Exception) {
            JSONArray()
        }
    }

    private fun write(ctx: Context, arr: JSONArray) {
        val tmp = File(ctx.filesDir, "items.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(itemsFile(ctx))) {
            itemsFile(ctx).writeText(arr.toString())
            tmp.delete()
        }
    }

    fun load(ctx: Context): JSONArray {
        synchronized(lock) { return read(ctx) }
    }

    fun get(ctx: Context, id: String): JSONObject? {
        synchronized(lock) {
            val a = read(ctx)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                if (o.optString("id") == id) return o
            }
            return null
        }
    }

    fun upsert(ctx: Context, item: JSONObject) {
        synchronized(lock) {
            val a = read(ctx)
            val out = JSONArray()
            var done = false
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                if (o.optString("id") == item.optString("id")) { out.put(item); done = true } else out.put(o)
            }
            if (!done) out.put(item)
            write(ctx, out)
        }
    }

    fun update(ctx: Context, id: String, change: (JSONObject) -> Unit): JSONObject? {
        synchronized(lock) {
            val a = read(ctx)
            var found: JSONObject? = null
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                if (o.optString("id") == id) { change(o); found = o }
            }
            if (found != null) write(ctx, a)
            return found
        }
    }

    fun delete(ctx: Context, id: String) {
        synchronized(lock) {
            val a = read(ctx)
            val out = JSONArray()
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                if (o.optString("id") != id) out.put(o)
            }
            write(ctx, out)
            audioFile(ctx, id).delete()
        }
    }
}
