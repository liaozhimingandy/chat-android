package com.aim.core.common

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.SystemClock
import android.util.Log

/**
 * Central audio player for the two shipped WAV assets:
 * - raw/message.wav: short incoming-message chime (never looping)
 * - raw/live.wav: incoming call ringtone (looping while the call is ringing only)
 *
 * All playback is gated by real resources; when an asset is missing nothing is mocked or faked.
 */
object AimSoundPlayer {
    private const val TAG = "AimSoundPlayer"
    private const val MESSAGE_DEBOUNCE_MS = 700L

    @Volatile
    private var appContext: Context? = null
    private var messagePlayer: MediaPlayer? = null
    private var lastMessagePlayedAt = 0L

    private var ringPlayer: MediaPlayer? = null
    private var ringCallID: String? = null
    private var ringPreparing = false
    private var focusRequest: AudioFocusRequest? = null
    private var hasAudioFocus = false
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        synchronized(this@AimSoundPlayer) {
            val player = ringPlayer ?: return@OnAudioFocusChangeListener
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    runCatching { if (player.isPlaying) player.pause() }
                }
                AudioManager.AUDIOFOCUS_GAIN, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT -> {
                    if (ringCallID != null) runCatching { if (!player.isPlaying) player.start() }
                }
            }
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun contextOrNull(): Context? {
        return appContext
    }

    private fun rawId(context: Context, name: String): Int =
        context.resources.getIdentifier(name, "raw", context.packageName)

    fun hasMessageSound(context: Context): Boolean = rawId(context.applicationContext, "message") != 0
    fun hasLiveSound(context: Context): Boolean = rawId(context.applicationContext, "live") != 0

    /** Plays message.wav once. Caller decides whether foreground/current-chat/DND permits a sound. */
    @Synchronized
    fun playMessage() {
        val context = contextOrNull() ?: return
        val resId = rawId(context, "message")
        if (resId == 0) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastMessagePlayedAt < MESSAGE_DEBOUNCE_MS) return
        lastMessagePlayedAt = now
        releaseMessagePlayer()
        val player = runCatching { MediaPlayer.create(context, resId) }.getOrNull() ?: return
        runCatching {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            player.setVolume(1f, 1f)
            player.setOnCompletionListener { mp ->
                synchronized(this@AimSoundPlayer) {
                    if (messagePlayer === mp) messagePlayer = null
                }
                runCatching { mp.release() }
            }
            player.setOnErrorListener { mp, _, _ ->
                synchronized(this@AimSoundPlayer) {
                    if (messagePlayer === mp) messagePlayer = null
                }
                runCatching { mp.release() }
                true
            }
            messagePlayer = player
            player.start()
        }.onFailure { runCatching { player.release() } }
    }

    private fun releaseMessagePlayer() {
        runCatching { messagePlayer?.stop() }
        runCatching { messagePlayer?.release() }
        messagePlayer = null
    }

    /**
     * Whether the device currently suppresses audible ringtones: silent / vibrate mode, ring
     * volume at zero, or system Do-Not-Disturb (interruption filter) active.
     */
    fun isRingSuppressed(context: Context): Boolean {
        val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        val ringerMode = runCatching { am.ringerMode }.getOrDefault(AudioManager.RINGER_MODE_NORMAL)
        if (ringerMode != AudioManager.RINGER_MODE_NORMAL) return true
        val ringVolume = runCatching { am.getStreamVolume(AudioManager.STREAM_RING) }.getOrDefault(1)
        if (ringVolume <= 0) return true
        val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
        val filter = runCatching { nm?.currentInterruptionFilter }.getOrNull()
        if (filter != null && filter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        ) {
            return true
        }
        return false
    }

    /**
     * Starts the outgoing-call ringback tone (same live.wav as the incoming ringtone) for the
     * caller while waiting for the callee to answer. Device silent / vibrate mode, zero ring
     * volume and Do-Not-Disturb suppress it ("除非静音了"). Duplicate calls are ignored.
     * @return true when playback is active (or already active) for this call.
     */
    @Synchronized
    fun startOutgoingRing(callID: String): Boolean {
        if (callID.isBlank()) return false
        val context = contextOrNull() ?: return false
        if (isRingSuppressed(context)) {
            if (ringCallID == callID) stopIncomingRingInternal()
            return false
        }
        startIncomingRing(callID)
        return ringCallID == callID && (ringPlayer != null || ringPreparing)
    }

    /**
     * Starts live.wav looping for an incoming call. Duplicate events for the same call_id are ignored.
     * @return true when playback was started or already active for this call.
     */
    @Synchronized
    fun startIncomingRing(callID: String) {
        if (callID.isBlank()) return
        if (ringCallID == callID && (ringPlayer != null || ringPreparing)) return
        stopIncomingRingInternal()
        val context = contextOrNull() ?: return
        val resId = rawId(context, "live")
        if (resId == 0) return

        ringCallID = callID
        requestRingAudioFocus(context)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        // 在 create 时注入 AudioAttributes，避免 prepare 之后再设置导致部分机型抛 IllegalStateException。
        val player = runCatching {
            MediaPlayer.create(context, resId, attrs, AudioManager.AUDIO_SESSION_ID_GENERATE)
        }.getOrNull()
        if (player == null) {
            Log.w(TAG, "ring create failed call=$callID res=$resId")
            ringCallID = null
            abandonRingAudioFocus(context)
            return
        }
        runCatching {
            player.isLooping = true
            player.setVolume(1f, 1f)
            player.setOnErrorListener { mp, what, extra ->
                Log.w(TAG, "ring player error call=$callID what=$what extra=$extra")
                synchronized(this@AimSoundPlayer) {
                    if (ringPlayer === mp) {
                        ringPlayer = null
                        ringCallID = null
                        ringPreparing = false
                    }
                }
                runCatching { mp.release() }
                true
            }
            ringPlayer = player
            ringPreparing = false
            player.start()
            Log.i(TAG, "ring started call=$callID playing=${runCatching { player.isPlaying }.getOrDefault(false)} focus=$hasAudioFocus")
        }.onFailure {
            Log.w(TAG, "ring start failed call=$callID", it)
            ringPlayer = null
            ringCallID = null
            ringPreparing = false
            runCatching { player.release() }
            abandonRingAudioFocus(context)
        }
    }

    /** Stops ringing. When callID is provided, a stale call cannot stop a newer call's ringtone. */
    @Synchronized
    fun stopIncomingRing(callID: String? = null) {
        if (callID != null && !callID.isNullOrBlank() && ringCallID != null && ringCallID != callID) return
        stopIncomingRingInternal()
    }

    private fun stopIncomingRingInternal() {
        ringCallID = null
        ringPreparing = false
        runCatching { ringPlayer?.stop() }
        runCatching { ringPlayer?.release() }
        ringPlayer = null
        contextOrNull()?.let { abandonRingAudioFocus(it) }
    }

    fun releaseAll() {
        synchronized(this) {
            stopIncomingRingInternal()
            releaseMessagePlayer()
        }
    }

    private fun requestRingAudioFocus(context: Context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (hasAudioFocus) return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        hasAudioFocus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(focusListener, mainHandler)
                .build()
            focusRequest = request
            runCatching { am.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }.getOrDefault(false)
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                am.requestAudioFocus(
                    focusListener,
                    AudioManager.STREAM_RING,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }.getOrDefault(false)
        }
    }

    private fun abandonRingAudioFocus(context: Context) {
        if (!hasAudioFocus) return
        hasAudioFocus = false
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { req -> runCatching { am.abandonAudioFocusRequest(req) } }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(focusListener) }
        }
    }
}