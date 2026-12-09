package com.stario.launcher.controlpanel.data

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.palette.graphics.Palette
import com.stario.launcher.controlpanel.model.MediaUiState
import com.stario.launcher.services.NotificationService
import com.stario.launcher.utils.Utils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.FileInputStream
import android.util.Log

private const val TAG = "ControlPanelMediaRepository"

/**
 * Reactive media session mirror backed by [MediaSessionManager] and [NotificationService].
 */
class ControlPanelMediaRepository private constructor(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mediaSessionManager =
        appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val listenerComponent = ComponentName(appContext, NotificationService::class.java)

    private val _mediaState = MutableStateFlow(MediaUiState())
    val mediaState: StateFlow<MediaUiState> = _mediaState.asStateFlow()

    /**
     * Playback position ticks on their own flow. Keeping them out of [MediaUiState] means a
     * playing song does not invalidate the whole Control Panel every second.
     */
    private val _playbackProgress = MutableStateFlow(0f)
    val playbackProgress: StateFlow<Float> = _playbackProgress.asStateFlow()

    private val controllerCallbacks = HashMap<MediaController, MediaController.Callback>()
    private var activeController: MediaController? = null
    private var sessionsRegistered = false
    private var receiverRegistered = false
    private var tickerJob: Job? = null
    private var observerRefs = 0

    private var lastArtKey: String? = null
    private var lastArtBitmap: Bitmap? = null
    private var lastAccentColor: Int? = null

    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener {
        refreshSessions()
    }

    private val notificationReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshSessions()
        }
    }

    fun startObserving() {
        observerRefs++
        if (observerRefs == 1) {
            registerListeners()
        }
        refreshSessions()
    }

    fun stopObserving() {
        observerRefs = (observerRefs - 1).coerceAtLeast(0)
        if (observerRefs == 0) {
            unregisterListeners()
        }
    }

    fun refreshSessions() {
        val listenerEnabled = NotificationService.getInstance() != null ||
            Utils.isNotificationServiceEnabled(appContext)
        if (mediaSessionManager == null || !listenerEnabled) {
            clearActiveSession()
            return
        }
        if (!sessionsRegistered) {
            try {
                mediaSessionManager.addOnActiveSessionsChangedListener(
                    sessionsChangedListener,
                    listenerComponent,
                    mainHandler
                )
                sessionsRegistered = true
            } catch (_: SecurityException) {
                clearActiveSession()
                return
            }
        }

        val controllers = try {
            mediaSessionManager.getActiveSessions(listenerComponent)
        } catch (_: SecurityException) {
            emptyList()
        }

        syncControllerCallbacks(controllers)
        val picked = pickBestController(controllers)
        if (picked == null) {
            clearActiveSession()
        } else {
            activeController = picked
            publishControllerState(picked)
        }
    }

    fun playPause() {
        val ctrl = activeController
        if (ctrl == null) {
            playLastSongFallback()
            return
        }
        val state = ctrl.playbackState?.state
        if (state == PlaybackState.STATE_PLAYING) {
            ctrl.transportControls.pause()
        } else {
            ctrl.transportControls.play()
        }
    }

    fun next() {
        activeController?.transportControls?.skipToNext()
    }

    fun previous() {
        activeController?.transportControls?.skipToPrevious()
    }

    fun seekTo(fraction: Float) {
        val ctrl = activeController ?: return
        val duration = ctrl.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        if (duration > 0L) {
            val pos = (duration * fraction.coerceIn(0f, 1f)).toLong()
            ctrl.transportControls.seekTo(pos)
            publishControllerState(ctrl)
        }
    }

    fun openMediaApp() {
        val pkg = activeController?.packageName ?: return
        val launchIntent = try {
            appContext.packageManager.getLaunchIntentForPackage(pkg)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } ?: return
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            appContext.startActivity(launchIntent)
        } catch (t: Throwable) {
            Log.w(TAG, "openMediaApp: non-fatal failure", t)
        }
    }

    private fun playLastSongFallback() {
        val am = audioManager ?: return
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY, 0))
    }

    private fun registerListeners() {
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(NotificationService.UPDATE_NOTIFICATIONS)
                addAction(NotificationService.NOTIFICATIONS_EVENT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(notificationReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                ContextCompat.registerReceiver(
                    appContext,
                    notificationReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
            }
            receiverRegistered = true
        }
        if (mediaSessionManager != null && Utils.isNotificationServiceEnabled(appContext) && !sessionsRegistered) {
            try {
                mediaSessionManager.addOnActiveSessionsChangedListener(
                    sessionsChangedListener,
                    listenerComponent,
                    mainHandler
                )
                sessionsRegistered = true
            } catch (_: SecurityException) {
            }
        }
    }

    private fun unregisterListeners() {
        tickerJob?.cancel()
        tickerJob = null
        if (receiverRegistered) {
            try {
                appContext.unregisterReceiver(notificationReceiver)
            } catch (t: Throwable) {
                Log.w(TAG, "unregisterListeners: non-fatal failure", t)
            }
            receiverRegistered = false
        }
        if (sessionsRegistered && mediaSessionManager != null) {
            try {
                mediaSessionManager.removeOnActiveSessionsChangedListener(sessionsChangedListener)
            } catch (t: Throwable) {
                Log.w(TAG, "unregisterListeners: non-fatal failure", t)
            }
            sessionsRegistered = false
        }
        controllerCallbacks.forEach { (controller, callback) ->
            try {
                controller.unregisterCallback(callback)
            } catch (t: Throwable) {
                Log.w(TAG, "unregisterListeners: non-fatal failure", t)
            }
        }
        controllerCallbacks.clear()
    }

    private fun syncControllerCallbacks(controllers: List<MediaController>) {
        val activeTokens = controllers.map { it.sessionToken }.toHashSet()
        val stale = controllerCallbacks.keys.filter { it.sessionToken !in activeTokens }
        stale.forEach { old ->
            controllerCallbacks.remove(old)?.let { cb ->
                try {
                    old.unregisterCallback(cb)
                } catch (t: Throwable) {
                    Log.w(TAG, "syncControllerCallbacks: non-fatal failure", t)
                }
            }
        }
        controllers.forEach { controller ->
            val alreadyTracked = controllerCallbacks.keys.any { it.sessionToken == controller.sessionToken }
            if (!alreadyTracked) {
                val cb = object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        if (activeController?.sessionToken == controller.sessionToken) {
                            publishControllerState(controller)
                        } else {
                            refreshSessions()
                        }
                    }

                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        if (activeController?.sessionToken == controller.sessionToken) {
                            publishControllerState(controller)
                        } else {
                            refreshSessions()
                        }
                    }

                    override fun onSessionDestroyed() {
                        refreshSessions()
                    }
                }
                controller.registerCallback(cb, mainHandler)
                controllerCallbacks[controller] = cb
            }
        }
    }

    private fun pickBestController(controllers: List<MediaController>): MediaController? {
        if (controllers.isEmpty()) return null
        val playing = controllers.firstOrNull { c ->
            val attrs = c.playbackInfo?.audioAttributes
            val state = c.playbackState?.state
            (attrs == null || attrs.usage == AudioAttributes.USAGE_MEDIA) &&
                state == PlaybackState.STATE_PLAYING &&
                !c.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()
        }
        if (playing != null) return playing

        val currentToken = activeController?.sessionToken
        if (currentToken != null) {
            val retained = controllers.firstOrNull {
                it.sessionToken == currentToken &&
                    !it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()
            }
            if (retained != null) return retained
        }

        return controllers.firstOrNull {
            !it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()
        }
    }

    private fun publishControllerState(controller: MediaController) {
        val metadata = controller.metadata
        val playbackState = controller.playbackState
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim()
        if (title.isNullOrEmpty()) {
            clearActiveSession()
            return
        }

        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim()
        val duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
        val isPlaying = playbackState?.state == PlaybackState.STATE_PLAYING
        val position = computePositionMs(playbackState, duration)
        val progress = if (duration > 0L) (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f

        val artKey = "${controller.packageName}:$title:$artist"
        if (artKey != lastArtKey) {
            lastArtKey = artKey
            resolveAlbumArtAsync(metadata, artKey)
        }

        _mediaState.value = MediaUiState(
            title = title,
            artist = artist,
            packageName = controller.packageName,
            isPlaying = isPlaying,
            progress = progress,
            durationMs = duration,
            positionMs = position,
            albumArt = lastArtBitmap,
            accentColorArgb = lastAccentColor
        )

        _playbackProgress.value = progress
        if (isPlaying) {
            startTicker(controller)
        } else {
            tickerJob?.cancel()
            tickerJob = null
        }
    }

    private fun computePositionMs(state: PlaybackState?, duration: Long): Long {
        if (state == null) return 0L
        var pos = state.position
        if (state.state == PlaybackState.STATE_PLAYING && state.lastPositionUpdateTime > 0L) {
            val delta = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
            pos += (delta * state.playbackSpeed).toLong()
        }
        return if (duration > 0L) pos.coerceIn(0L, duration) else pos.coerceAtLeast(0L)
    }

    private fun startTicker(controller: MediaController) {
        if (tickerJob?.isActive == true) return
        _playbackProgress.value = _mediaState.value.progress
        tickerJob = scope.launch {
            while (isActive) {
                delay(1000L)
                val active = activeController ?: break
                if (active.sessionToken != controller.sessionToken) break
                val pb = active.playbackState ?: break
                if (pb.state != PlaybackState.STATE_PLAYING) break
                val duration = active.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
                val pos = computePositionMs(pb, duration)
                val prog = if (duration > 0L) (pos.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else 0f
                _playbackProgress.value = prog
            }
        }
    }

    private fun resolveAlbumArtAsync(metadata: MediaMetadata, expectedKey: String) {
        scope.launch(Dispatchers.IO) {
            val bmp = extractAlbumArt(metadata)
            val accent = if (bmp != null && !bmp.isRecycled) {
                try {
                    Palette.from(bmp).generate().let { pal ->
                        pal.getVibrantColor(pal.getMutedColor(0))
                    }.takeIf { it != 0 }
                } catch (t: Throwable) {
                    Log.w(TAG, "resolveAlbumArtAsync: non-fatal failure", t)
                    null
                }
            } else {
                null
            }
            launch(Dispatchers.Main.immediate) {
                if (lastArtKey == expectedKey) {
                    lastArtBitmap = bmp
                    lastAccentColor = accent
                    _mediaState.value = _mediaState.value.copy(
                        albumArt = bmp,
                        accentColorArgb = accent
                    )
                }
            }
        }
    }

    private fun extractAlbumArt(metadata: MediaMetadata): Bitmap? {
        val uriStr = metadata.getString(MediaMetadata.METADATA_KEY_ART_URI)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)

        if (!uriStr.isNullOrBlank()) {
            try {
                val uri = Uri.parse(uriStr)
                val stream = when (uri.scheme) {
                    "content", "file" -> appContext.contentResolver.openInputStream(uri)
                    null -> FileInputStream(uriStr)
                    else -> null
                }
                stream?.use {
                    BitmapFactory.decodeStream(it)?.let { decoded -> return decoded }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "extractAlbumArt: non-fatal failure", t)
            }
        }

        return metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
    }

    private fun clearActiveSession() {
        tickerJob?.cancel()
        tickerJob = null
        activeController = null
        lastArtKey = null
        lastArtBitmap = null
        lastAccentColor = null
        _mediaState.value = MediaUiState()
        _playbackProgress.value = 0f
    }

    companion object {
        @Volatile
        private var instance: ControlPanelMediaRepository? = null

        fun getInstance(context: Context): ControlPanelMediaRepository {
            return instance ?: synchronized(this) {
                instance ?: ControlPanelMediaRepository(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }
}
