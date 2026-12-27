package com.wavesync.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.wavesync.app.MainActivity
import com.wavesync.app.audio.PlaybackState

class WaveSyncPlaybackService : Service() {

    companion object {
        private const val TAG = "WaveSyncPlaybackSvc"
        const val CHANNEL_ID = "wavesync_playback"
        const val NOTIFICATION_ID = 4001

        const val ACTION_UPDATE = "com.wavesync.app.action.UPDATE"
        const val ACTION_PLAY = "com.wavesync.app.action.PLAY"
        const val ACTION_PAUSE = "com.wavesync.app.action.PAUSE"
        const val ACTION_STOP = "com.wavesync.app.action.STOP"

        fun notifyStateChanged(context: Context) {
            val intent = Intent(context, WaveSyncPlaybackService::class.java).apply {
                action = ACTION_UPDATE
            }
            if (WaveSyncDeckManager.isAnyDeckPlaying() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var audioManager: AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var isForeground = false

    // Remember which decks were paused by global/focus pause so Resume restores them cleanly.
    private var deckAPausedBySession = false
    private var deckBPausedBySession = false
    private var resumeOnFocusGain = false
    private var isDucked = false
    private var preDuckVolume = 0.8f

    private val routeHandler = Handler(Looper.getMainLooper())
    private var pendingRouteRecovery: Runnable? = null

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            val hasOutput = addedDevices?.any { it.isSink } == true
            if (!hasOutput) return
            val names = addedDevices?.filter { it.isSink }
                ?.joinToString { "${it.productName} (type=${it.type})" } ?: ""
            Log.i(TAG, "Audio output device connected: $names")
            if (WaveSyncDeckManager.isAnyDeckPlaying()) {
                scheduleRouteRecovery("device_added")
            } else {
                Log.i(TAG, "Playback paused/idle on device connect; keeping current state")
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            val hasOutput = removedDevices?.any { it.isSink } == true
            if (!hasOutput) return
            val names = removedDevices?.filter { it.isSink }
                ?.joinToString { "${it.productName} (type=${it.type})" } ?: ""
            Log.i(TAG, "Audio output device disconnected: $names")
            if (WaveSyncDeckManager.isAnyDeckPlaying()) {
                scheduleRouteRecovery("device_removed")
            } else {
                Log.i(TAG, "Playback paused/idle on device disconnect; keeping current state")
            }
        }
    }

    private fun scheduleRouteRecovery(reason: String) {
        pendingRouteRecovery?.let { routeHandler.removeCallbacks(it) }
        val task = Runnable {
            if (!WaveSyncDeckManager.isAnyDeckPlaying()) return@Runnable
            Log.i(TAG, "Triggering Oboe stream recovery for route change: $reason")
            val ok = WaveSyncDeckManager.recoverOutputStream()
            Log.i(TAG, "Stream recovery result ($reason): $ok")
            syncSessionAndNotification()
        }
        pendingRouteRecovery = task
        // Debounce rapid BT connect/disconnect bursts.
        routeHandler.postDelayed(task, 250L)
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                Log.w(TAG, "ACTION_AUDIO_BECOMING_NOISY received; recovering output route if playing")
                if (WaveSyncDeckManager.isAnyDeckPlaying()) {
                    scheduleRouteRecovery("becoming_noisy")
                }
            }
        }
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                restoreDuckIfNeeded()
                pauseActiveDecks(fromFocus = true)
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocusGain = WaveSyncDeckManager.isAnyDeckPlaying()
                pauseActiveDecks(fromFocus = true)
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (!isDucked) {
                    preDuckVolume = WaveSyncDeckManager.masterVolume
                    WaveSyncDeckManager.deckA.setMasterVolume(preDuckVolume * 0.25f)
                    isDucked = true
                }
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                restoreDuckIfNeeded()
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    resumeDecks()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        WaveSyncDeckManager.ensureInitialized(applicationContext)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        createNotificationChannel()

        mediaSession = MediaSessionCompat(this, "WaveSyncMixerSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    resumeDecks()
                }

                override fun onPause() {
                    pauseActiveDecks(fromFocus = false)
                }

                override fun onStop() {
                    stopAllAndSelf()
                }
            })
            isActive = true
        }

        val noisyFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(noisyReceiver, noisyFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(noisyReceiver, noisyFilter)
        }
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, routeHandler)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> resumeDecks()
            ACTION_PAUSE -> pauseActiveDecks(fromFocus = false)
            ACTION_STOP -> {
                stopAllAndSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE, null -> {
                if (WaveSyncDeckManager.isAnyDeckPlaying()) {
                    requestAudioFocus()
                }
                syncSessionAndNotification()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        pendingRouteRecovery?.let { routeHandler.removeCallbacks(it) }
        try {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        } catch (_: Exception) {
        }
        try {
            unregisterReceiver(noisyReceiver)
        } catch (_: IllegalArgumentException) {
        }
        abandonAudioFocus()
        restoreDuckIfNeeded()
        mediaSession.isActive = false
        mediaSession.release()
        super.onDestroy()
    }

    private fun pauseActiveDecks(fromFocus: Boolean) {
        WaveSyncDeckManager.ensureInitialized()
        val aPlaying = WaveSyncDeckManager.deckA.playbackState == PlaybackState.PLAYING
        val bPlaying = WaveSyncDeckManager.deckB.playbackState == PlaybackState.PLAYING
        if (aPlaying) {
            deckAPausedBySession = true
            WaveSyncDeckManager.deckA.pause()
        }
        if (bPlaying) {
            deckBPausedBySession = true
            WaveSyncDeckManager.deckB.pause()
        }
        if (!fromFocus) {
            resumeOnFocusGain = false
        }
        syncSessionAndNotification()
    }

    private fun resumeDecks() {
        WaveSyncDeckManager.ensureInitialized()
        if (!requestAudioFocus()) return

        var resumedAny = false
        if (deckAPausedBySession && WaveSyncDeckManager.deckA.playbackState == PlaybackState.PAUSED) {
            WaveSyncDeckManager.deckA.resume()
            deckAPausedBySession = false
            resumedAny = true
        }
        if (deckBPausedBySession && WaveSyncDeckManager.deckB.playbackState == PlaybackState.PAUSED) {
            WaveSyncDeckManager.deckB.resume()
            deckBPausedBySession = false
            resumedAny = true
        }

        if (!resumedAny) {
            if (WaveSyncDeckManager.deckA.playbackState == PlaybackState.PAUSED) {
                WaveSyncDeckManager.deckA.resume()
            }
            if (WaveSyncDeckManager.deckB.playbackState == PlaybackState.PAUSED) {
                WaveSyncDeckManager.deckB.resume()
            }
        }
        syncSessionAndNotification()
    }

    private fun stopAllAndSelf() {
        WaveSyncDeckManager.ensureInitialized()
        deckAPausedBySession = false
        deckBPausedBySession = false
        resumeOnFocusGain = false
        restoreDuckIfNeeded()
        WaveSyncDeckManager.deckA.stop()
        WaveSyncDeckManager.deckB.stop()
        abandonAudioFocus()
        updateMediaSessionState(PlaybackStateCompat.STATE_STOPPED)
        stopForegroundCompat()
        stopSelf()
    }

    private fun syncSessionAndNotification() {
        val playing = WaveSyncDeckManager.isAnyDeckPlaying()
        val paused = WaveSyncDeckManager.isAnyDeckPaused()

        val metadata = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, WaveSyncDeckManager.buildSessionTitle())
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, WaveSyncDeckManager.buildSessionSubtitle())
            .build()
        mediaSession.setMetadata(metadata)

        val pbState = when {
            playing -> PlaybackStateCompat.STATE_PLAYING
            paused -> PlaybackStateCompat.STATE_PAUSED
            else -> PlaybackStateCompat.STATE_STOPPED
        }
        updateMediaSessionState(pbState)

        val notification = buildNotification(playing)
        if (playing) {
            if (!isForeground) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                isForeground = true
            } else {
                notificationManager().notify(NOTIFICATION_ID, notification)
            }
        } else if (paused && isForeground) {
            notificationManager().notify(NOTIFICATION_ID, notification)
        } else if (!playing && !paused) {
            abandonAudioFocus()
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun updateMediaSessionState(state: Int) {
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_STOP

        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                .build()
        )
    }

    private fun buildNotification(isPlaying: Boolean): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val toggleAction = if (isPlaying) ACTION_PAUSE else ACTION_PLAY
        val toggleLabel = if (isPlaying) "Pause" else "Play"
        val toggleIcon = if (isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }

        val togglePendingIntent = serviceActionIntent(1, toggleAction)
        val stopPendingIntent = serviceActionIntent(2, ACTION_STOP)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(WaveSyncDeckManager.buildSessionTitle())
            .setContentText(WaveSyncDeckManager.buildSessionSubtitle())
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openAppIntent)
            .setOngoing(isPlaying)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(toggleIcon, toggleLabel, togglePendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPendingIntent)
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1)
            )
            .build()
    }

    private fun serviceActionIntent(requestCode: Int, action: String): PendingIntent {
        val intent = Intent(this, WaveSyncPlaybackService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun requestAudioFocus(): Boolean {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setOnAudioFocusChangeListener(focusChangeListener)
            .build()
        focusRequest = req
        return audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        focusRequest?.let {
            audioManager.abandonAudioFocusRequest(it)
            focusRequest = null
        }
    }

    private fun restoreDuckIfNeeded() {
        if (isDucked) {
            WaveSyncDeckManager.deckA.setMasterVolume(preDuckVolume)
            isDucked = false
        }
    }

    private fun stopForegroundCompat() {
        if (isForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
    }

    private fun notificationManager(): NotificationManager =
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "WaveSync Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Controls active WaveSync mixer playback"
            }
            notificationManager().createNotificationChannel(channel)
        }
    }
}
