package com.audioscheduler.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject

/** Foreground service that plays one announcement (audio file or spoken text) and then stops itself. */
class PlayerService : Service() {

    companion object {
        const val ACTION_STOP = "com.audioscheduler.app.STOP"
        private const val CHANNEL = "announcements"
        private const val NOTIF_ID = 1

        @Volatile var nowId: String? = null
        @Volatile var nowName: String = ""
        @Volatile var player: MediaPlayer? = null

        fun position(): Pair<Int, Int> {
            val p = player ?: return Pair(0, 0)
            return try { Pair(p.currentPosition, p.duration) } catch (e: Exception) { Pair(0, 0) }
        }

        fun seekTo(ms: Int) {
            try { player?.seekTo(ms) } catch (e: Exception) { }
        }
    }

    private var tts: TextToSpeech? = null
    private var wake: PowerManager.WakeLock? = null
    private var focus: AudioFocusRequest? = null
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { finish() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            finish()
            return START_NOT_STICKY
        }
        val id = intent?.getStringExtra("id")
        val item: JSONObject? = if (id != null) Store.get(this, id) else null
        // Must always enter the foreground quickly, even if the item turns out to be missing.
        startForegroundCompat(item?.optString("name") ?: "")
        if (id == null || item == null) {
            finish()
            return START_NOT_STICKY
        }
        stopCurrent()
        nowId = id
        nowName = item.optString("name")
        acquireWake()
        requestFocus()
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, 10 * 60 * 1000L)
        if (item.optString("kind") == "tts") speak(item) else playFile(id)
        return START_NOT_STICKY
    }

    private fun volume(): Float =
        getSharedPreferences("prefs", Context.MODE_PRIVATE).getInt("vol", 80).coerceIn(0, 100) / 100f

    private fun playFile(id: String) {
        val f = Store.audioFile(this, id)
        if (!f.exists()) { finish(); return }
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(f.absolutePath)
            val v = volume()
            mp.setVolume(v, v)
            mp.setOnCompletionListener { finish() }
            mp.setOnErrorListener { _, _, _ -> finish(); true }
            mp.prepare()
            mp.start()
            player = mp
        } catch (e: Exception) {
            finish()
        }
    }

    private fun speak(item: JSONObject) {
        val text = item.optString("text")
        val voiceName = item.optString("voice")
        val rate = item.optDouble("rate", 1.0).toFloat()
        tts = TextToSpeech(applicationContext) { status -> onTtsReady(status, text, voiceName, rate) }
    }

    private fun onTtsReady(status: Int, text: String, voiceName: String, rate: Float) {
        val engine = tts
        if (status != TextToSpeech.SUCCESS || engine == null) { finish(); return }
        try {
            if (voiceName.isNotEmpty()) {
                engine.voices?.firstOrNull { it.name == voiceName }?.let { engine.voice = it }
            }
            engine.setSpeechRate(rate)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { handler.post { finish() } }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { handler.post { finish() } }
            })
            val params = Bundle()
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume())
            params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, "announcement")
        } catch (e: Exception) {
            finish()
        }
    }

    private fun stopCurrent() {
        try { player?.stop() } catch (e: Exception) { }
        try { player?.release() } catch (e: Exception) { }
        player = null
        try { tts?.stop() } catch (e: Exception) { }
        try { tts?.shutdown() } catch (e: Exception) { }
        tts = null
    }

    private fun finish() {
        stopCurrent()
        handler.removeCallbacks(timeout)
        releaseWake()
        abandonFocus()
        nowId = null
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (e: Exception) { }
        stopSelf()
    }

    private fun acquireWake() {
        releaseWake()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "audioscheduler:playback").also {
            it.acquire(10 * 60 * 1000L)
        }
    }

    private fun releaseWake() {
        try { if (wake?.isHeld == true) wake?.release() } catch (e: Exception) { }
        wake = null
    }

    private fun requestFocus() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            ).build()
        am.requestAudioFocus(req)
        focus = req
    }

    private fun abandonFocus() {
        val req = focus ?: return
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.abandonAudioFocusRequest(req)
        focus = null
    }

    private fun startForegroundCompat(name: String) {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Announcements", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stop = PendingIntent.getService(
            this, 1, Intent(this, PlayerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Playing announcement")
            .setContentText(name)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    override fun onDestroy() {
        stopCurrent()
        releaseWake()
        abandonFocus()
        nowId = null
        super.onDestroy()
    }
}
