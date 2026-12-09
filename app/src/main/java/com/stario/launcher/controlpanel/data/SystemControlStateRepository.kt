package com.stario.launcher.controlpanel.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SyncStatusObserver
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import com.stario.launcher.controlpanel.model.ControlPanelUiState
import com.stario.launcher.controlpanel.model.QuickTileUiState
import com.stario.launcher.controlpanel.model.SoundMode
import com.stario.launcher.controlpanel.root.PersistentRootShell
import com.stario.launcher.preferences.Vibrations
import com.stario.launcher.services.AccessibilityService
import com.stario.launcher.utils.Utils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import android.util.Log

private const val TAG = "SystemControlStateRepository"

data class VolumeStreamsState(
    val music: Int = 0,
    val musicMax: Int = 15,
    val ring: Int = 0,
    val ringMax: Int = 7,
    val notification: Int = 0,
    val notificationMax: Int = 7,
    val alarm: Int = 0,
    val alarmMax: Int = 7,
    val voiceCall: Int = 0,
    val voiceCallMax: Int = 7
)

/**
 * Single source of truth for all system & root-backed Control Panel states.
 * Uses reactive observers (BroadcastReceiver, ContentObserver, NetworkCallback, TorchCallback)
 * and persistent `libsu` commands for <50ms toggles.
 */
class SystemControlStateRepository private constructor(private val appContext: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * All system reads (Settings, AudioManager, Connectivity, Telephony, battery...) happen on this
     * single background thread. The main thread only ever applies the finished snapshot, so
     * ContentObserver / broadcast storms can never stall a panel gesture or a launcher frame.
     */
    private val readExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "stario-panel-state").apply {
            priority = Thread.NORM_PRIORITY
            isDaemon = true
        }
    }

    private val refreshLock = Any()
    private var refreshInFlight = false
    private var refreshQueued = false
    private var lastRefreshStartedAtMs = 0L

    /**
     * When the panel itself writes a setting (brightness, volume, rotation...) the resulting
     * ContentObserver callback must not trigger a full refresh, otherwise scrubbing a slider
     * fights with the panel state it is driving.
     */
    @Volatile
    private var suppressOwnWatcherUntilMs = 0L

    @Volatile
    private var cachedBatteryPercent: Int = 100

    @Volatile
    private var cachedBatteryCharging: Boolean = false

    private val dataStore = ControlPanelDataStore.getInstance(appContext)
    private val mediaRepo = ControlPanelMediaRepository.getInstance(appContext)

    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val wifiManager = appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val connectivityManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val bluetoothManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val locationManager = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
    private val telephonyManager = appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

    private val _uiState = MutableStateFlow(ControlPanelUiState())
    val uiState: StateFlow<ControlPanelUiState> = _uiState.asStateFlow()

    private val _volumeStreams = MutableStateFlow(VolumeStreamsState())
    val volumeStreams: StateFlow<VolumeStreamsState> = _volumeStreams.asStateFlow()

    private val _torchStrengthLevel = MutableStateFlow(1)
    val torchStrengthLevel: StateFlow<Int> = _torchStrengthLevel.asStateFlow()

    private val _torchMaxStrengthLevel = MutableStateFlow(1)
    val torchMaxStrengthLevel: StateFlow<Int> = _torchMaxStrengthLevel.asStateFlow()

    @Volatile
    private var config = ControlPanelConfig()
    private var observerRefCount = 0
    private var observersRegistered = false

    /** Exact Settings keys rendered by the Control Panel; nothing else needs to wake us up. */
    private val observedSettingsUris: List<Uri> by lazy {
        val system = listOf(
            Settings.System.SCREEN_BRIGHTNESS,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.ACCELEROMETER_ROTATION,
            "screen_brightness_float"
        ).map { Settings.System.getUriFor(it) }

        val secure = listOf(
            Settings.Secure.ACCESSIBILITY_DISPLAY_INVERSION_ENABLED,
            "reduce_bright_colors_activated",
            "reduce_bright_colors_level",
            "lock_screen_allow_private_notifications"
        ).map { Settings.Secure.getUriFor(it) }

        val global = listOf(
            Settings.Global.AIRPLANE_MODE_ON,
            Settings.Global.BLUETOOTH_ON,
            Settings.Global.WIFI_ON,
            "mobile_data",
            "mobile_data1",
            "adb_wifi_enabled",
            "auto_sync"
        ).map { Settings.Global.getUriFor(it) }

        system + secure + global
    }

    @Volatile
    private var torchCameraId: String? = null
    @Volatile
    private var torchEnabled = false
    @Volatile
    private var screenRecording = false
    @Volatile
    private var hotspotBroadcastOn: Boolean? = null
    @Volatile
    private var a2dpDeviceName: String? = null
    @Volatile
    private var headsetDeviceName: String? = null
    @Volatile
    private var activeBtDeviceName: String? = null
    @Volatile
    private var activeWifiSsid: String? = null

    @Volatile
    private var caffeineWakeLock: PowerManager.WakeLock? = null
    private var syncObserverHandle: Any? = null

    // Throttle timestamps for 60fps smooth scrubbing
    private var lastBrightnessWriteMs = 0L
    private var pendingBrightnessJob: Job? = null
    private var lastVolumeWriteMs = 0L
    private var pendingVolumeJob: Job? = null

    private val componentCallbacks = object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) {
            refreshAllStates()
        }

        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_BATTERY_CHANGED -> updateBatteryCache(intent)
                BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED -> refreshBluetoothConnectedName()
                "android.net.wifi.WIFI_AP_STATE_CHANGED" -> {
                    val apState = intent.getIntExtra("wifi_state", -1)
                    if (apState == 13) hotspotBroadcastOn = true
                    else if (apState == 11 || apState == 10) hotspotBroadcastOn = false
                }
            }
            refreshAllStates()
        }
    }

    private val settingsObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            if (SystemClock.elapsedRealtime() < suppressOwnWatcherUntilMs) {
                // This change was produced by our own control writes. Reconcile shortly after
                // the write burst instead of reacting to every single notify.
                requestRefresh(minDelayMs = OWN_WRITE_SETTLE_MS)
                return
            }
            refreshAllStates()
        }
    }

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchCameraId) {
                torchEnabled = enabled
                refreshAllStates()
            }
        }

        override fun onTorchStrengthLevelChanged(cameraId: String, newStrengthLevel: Int) {
            if (cameraId == torchCameraId) {
                _torchStrengthLevel.value = newStrengthLevel
            }
        }
    }

    private val networkCallback: ConnectivityManager.NetworkCallback =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onAvailable(network: Network) {
                    refreshAllStates()
                }

                override fun onLost(network: Network) {
                    activeWifiSsid = null
                    refreshAllStates()
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    if (networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        val wifiInfo = networkCapabilities.transportInfo as? WifiInfo
                        val cleaned = cleanSsid(wifiInfo?.ssid)
                        if (cleaned != null) {
                            activeWifiSsid = cleaned
                        }
                    }
                    refreshAllStates()
                }
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    refreshAllStates()
                }

                override fun onLost(network: Network) {
                    activeWifiSsid = null
                    refreshAllStates()
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    refreshAllStates()
                }
            }
        }

    private val syncStatusObserver = SyncStatusObserver {
        mainHandler.post { refreshAllStates() }
    }

    init {
        try {
            updateBatteryCache(
                appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            )
        } catch (t: Throwable) {
            Log.w(TAG, "init: could not seed battery cache from sticky broadcast", t)
        }
        resolveTorchCameraAsync()

        scope.launch {
            dataStore.configFlow.collectLatest { cfg ->
                config = cfg
                refreshAllStates()
            }
        }

        scope.launch {
            mediaRepo.mediaState.collectLatest { media ->
                _uiState.update { it.copy(media = media) }
            }
        }
    }

    fun acquireObserver() {
        observerRefCount++
        mediaRepo.startObserving()
        if (observerRefCount == 1) {
            registerObservers()
        }
        // Bluetooth profile proxies and the first full read both resolve asynchronously, so opening
        // the panel never waits on a binder round trip.
        mainHandler.post { refreshBluetoothConnectedName() }
        refreshAllStates()
    }

    fun releaseObserver() {
        observerRefCount = (observerRefCount - 1).coerceAtLeast(0)
        mediaRepo.stopObserving()
        if (observerRefCount == 0) {
            unregisterObservers()
        }
    }

    fun refreshAllStates() {
        requestRefresh(minDelayMs = 0L)
    }

    /**
     * Coalesces refresh requests. Bursts of ContentObserver / broadcast callbacks collapse into at
     * most one background snapshot per [MIN_REFRESH_INTERVAL_MS], and only one snapshot is ever
     * read at a time.
     */
    private fun requestRefresh(minDelayMs: Long) {
        val now = SystemClock.elapsedRealtime()
        val delayMs = if (minDelayMs > 0L) {
            minDelayMs
        } else {
            (MIN_REFRESH_INTERVAL_MS - (now - lastRefreshStartedAtMs)).coerceAtLeast(0L)
        }

        synchronized(refreshLock) {
            if (refreshQueued) {
                return
            }
            refreshQueued = true
        }

        if (delayMs <= 0L) {
            mainHandler.post(refreshRunnable)
        } else {
            mainHandler.postDelayed(refreshRunnable, delayMs)
        }
    }

    private val refreshRunnable = Runnable {
        synchronized(refreshLock) {
            refreshQueued = false
        }
        startRefresh()
    }

    private fun startRefresh() {
        synchronized(refreshLock) {
            if (refreshInFlight) {
                refreshQueued = true
                return
            }
            refreshInFlight = true
            lastRefreshStartedAtMs = SystemClock.elapsedRealtime()
        }

        readExecutor.execute {
            val snapshot = try {
                readStateSnapshot()
            } catch (t: Throwable) {
                Log.w(TAG, "startRefresh: non-fatal failure", t)
                null
            }

            mainHandler.post {
                if (snapshot != null) {
                    // Media lives on its own reactive path; never let a slow settings read overwrite it.
                    _uiState.value = snapshot.copy(media = _uiState.value.media)
                }

                synchronized(refreshLock) {
                    refreshInFlight = false
                }

                val runAgain = synchronized(refreshLock) {
                    if (refreshQueued) {
                        refreshQueued = false
                        true
                    } else {
                        false
                    }
                }
                if (runAgain) {
                    startRefresh()
                }
            }
        }
    }

    /**
     * Runs on [readExecutor]. Collects every system value into a single immutable snapshot.
     */
    private fun readStateSnapshot(): ControlPanelUiState {
        val base = _uiState.value
        val cr = appContext.contentResolver
        val airplaneMode = Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) != 0

        val wifiEnabled = try {
            wifiManager?.isWifiEnabled ?: (Settings.Global.getInt(cr, Settings.Global.WIFI_ON, 0) != 0)
        } catch (t: Throwable) {
            Log.w(TAG, "readStateSnapshot: non-fatal failure", t)
            Settings.Global.getInt(cr, Settings.Global.WIFI_ON, 0) != 0
        }
        val wifiConnected = isWifiConnected()
        if (!wifiEnabled || !wifiConnected) {
            rootCachedWifiSsid = null
        }
        val ssid = if (wifiEnabled && wifiConnected) {
            activeWifiSsid?.also { rootCachedWifiSsid = it } ?: probeWifiSsidFallback()
        } else {
            null
        }

        val btEnabled = isBluetoothEnabled()
        val btSubtitle = if (btEnabled) activeBtDeviceName else null

        val carrier = if (airplaneMode) {
            "Flight mode"
        } else {
            val op = try {
                telephonyManager?.networkOperatorName?.trim()
            } catch (t: Throwable) {
                Log.w(TAG, "readStateSnapshot: non-fatal failure", t)
                null
            }
            if (op.isNullOrEmpty()) "Mobile network" else op
        }

        val batteryInfo = readBatteryStatus()
        val alarmSet = try {
            alarmManager?.nextAlarmClock != null
        } catch (t: Throwable) {
            Log.w(TAG, "readStateSnapshot: non-fatal failure", t)
            false
        }

        val brightnessFloat = try {
            Settings.System.getFloat(cr, "screen_brightness_float", -1f)
        } catch (t: Throwable) {
            Log.w(TAG, "readStateSnapshot: non-fatal failure", t)
            -1f
        }
        val brightnessFrac = if (brightnessFloat in 0f..1f) {
            brightnessFloat
        } else {
            val brightnessRaw = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128).coerceIn(1, 255)
            (brightnessRaw - 1) / 254f
        }
        val autoBrightness = Settings.System.getInt(
            cr,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC

        val darkMode = (appContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        val streams = readVolumeStreams()
        _volumeStreams.value = streams
        val mediaVolFrac = if (streams.musicMax > 0) {
            streams.music.toFloat() / streams.musicMax.toFloat()
        } else {
            0f
        }

        val soundMode = when (audioManager?.ringerMode) {
            AudioManager.RINGER_MODE_VIBRATE -> SoundMode.VIBRATE
            AudioManager.RINGER_MODE_SILENT -> SoundMode.MUTE
            else -> SoundMode.SOUND
        }

        val extraDimActive = Settings.Secure.getInt(cr, "reduce_bright_colors_activated", 0) != 0
        val privateNotifsBlocked =
            Settings.Secure.getInt(cr, "lock_screen_allow_private_notifications", 1) == 0
        val privacyDisplayActive = extraDimActive &&
            (!config.redactLockscreenNotificationsWithPrivacy || privateNotifsBlocked)

        val tileStates = config.activeTiles.map { id ->
            QuickTileUiState(
                id = id,
                label = id.defaultLabel,
                active = isTileActive(id, airplaneMode, extraDimActive)
            )
        }

        return base.copy(
            carrierLabel = carrier,
            isAlarmSet = alarmSet,
            isAirplaneMode = airplaneMode,
            isWifiConnected = wifiConnected,
            wifiEnabled = wifiEnabled,
            wifiSsid = ssid,
            bluetoothEnabled = btEnabled,
            bluetoothDeviceName = btSubtitle,
            batteryPercent = batteryInfo.first,
            isCharging = batteryInfo.second,
            signalBars = if (airplaneMode) 0 else 4,
            tiles = tileStates,
            brightness = brightnessFrac,
            autoBrightness = autoBrightness,
            darkMode = darkMode,
            mediaVolume = mediaVolFrac,
            soundMode = soundMode,
            privacyDisplayEnabled = privacyDisplayActive
        )
    }

    // ── Toggle & Control Actions ───────────────────────────────────────────────

    fun toggleWifi() {
        vibrateTap()
        val next = !_uiState.value.wifiEnabled
        _uiState.update { it.copy(wifiEnabled = next, wifiSsid = if (next) it.wifiSsid else null) }
        if (PersistentRootShell.state.value.isGranted) {
            PersistentRootShell.setWifiEnabled(next) { delayedRefresh() }
        } else {
            // Settings.Panel.ACTION_WIFI is available from API 29, which is this app's minSdk.
            launchSettingsIntent(Intent(Settings.Panel.ACTION_WIFI))
        }
    }

    fun toggleBluetooth() {
        vibrateTap()
        val next = !_uiState.value.bluetoothEnabled
        _uiState.update {
            it.copy(
                bluetoothEnabled = next,
                bluetoothDeviceName = if (next) it.bluetoothDeviceName else null
            )
        }
        if (PersistentRootShell.state.value.isGranted) {
            PersistentRootShell.setBluetoothEnabled(next) {
                refreshBluetoothConnectedName()
                delayedRefresh()
            }
        } else {
            launchSettingsIntent(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
    }

    fun toggleTile(id: QuickTileId) {
        vibrateTap()
        val cr = appContext.contentResolver
        val currentActive = _uiState.value.tiles.firstOrNull { it.id == id }?.active == true
        val next = !currentActive

        when (id) {
            QuickTileId.AUTO_ROTATE -> {
                if (Settings.System.canWrite(appContext)) {
                    Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, if (next) 1 else 0)
                    refreshAllStates()
                } else {
                    PersistentRootShell.setAutoRotateEnabled(next) { delayedRefresh() }
                }
            }

            QuickTileId.AIRPLANE_MODE -> {
                PersistentRootShell.setAirplaneModeEnabled(next) { delayedRefresh() }
            }

            QuickTileId.FLASHLIGHT -> toggleTorch()

            QuickTileId.MOBILE_DATA -> {
                PersistentRootShell.setMobileDataEnabled(next) { delayedRefresh() }
            }

            QuickTileId.HOTSPOT -> toggleHotspot(next)

            QuickTileId.POWER_SAVING -> {
                PersistentRootShell.setBatterySaverEnabled(next) { delayedRefresh() }
            }

            QuickTileId.LOCATION -> {
                PersistentRootShell.setLocationEnabled(next) { delayedRefresh() }
            }

            QuickTileId.SCREEN_RECORDER -> toggleScreenRecording()

            QuickTileId.NFC -> {
                PersistentRootShell.setNfcEnabled(next) { delayedRefresh() }
            }

            QuickTileId.DND -> toggleDnd(next)

            QuickTileId.EXTRA_DIM -> {
                PersistentRootShell.setExtraDimEnabled(next, config.extraDimIntensity) { delayedRefresh() }
            }

            QuickTileId.AUTO_SYNC -> {
                try {
                    ContentResolver.setMasterSyncAutomatically(next)
                    refreshAllStates()
                } catch (t: Throwable) {
                    Log.w(TAG, "toggleTile: non-fatal failure", t)
                    PersistentRootShell.execAsync("settings put global auto_sync ${if (next) 1 else 0}") {
                        delayedRefresh()
                    }
                }
            }

            QuickTileId.INVERT_COLORS -> {
                PersistentRootShell.setColorInversionEnabled(next) { delayedRefresh() }
            }

            QuickTileId.CAFFEINE -> toggleCaffeine()

            QuickTileId.ADB_WIRELESS -> {
                PersistentRootShell.setAdbWirelessEnabled(next) { delayedRefresh() }
            }

            QuickTileId.USB_TETHERING -> {
                PersistentRootShell.setUsbTetheringEnabled(next) { delayedRefresh() }
            }

            QuickTileId.SCREEN_LOCK -> lockScreen()

            QuickTileId.VPN -> launchSettingsIntent(Intent(Settings.ACTION_VPN_SETTINGS))
        }
    }

    fun openTileSettings(id: QuickTileId) {
        vibrateTap()
        val intent = when (id) {
            QuickTileId.AUTO_ROTATE, QuickTileId.EXTRA_DIM, QuickTileId.INVERT_COLORS ->
                Intent(Settings.ACTION_DISPLAY_SETTINGS)
            QuickTileId.AIRPLANE_MODE -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            QuickTileId.MOBILE_DATA -> Intent(Settings.ACTION_DATA_ROAMING_SETTINGS)
            QuickTileId.HOTSPOT, QuickTileId.USB_TETHERING -> Intent().apply {
                setClassName("com.android.settings", "com.android.settings.TetherSettings")
            }
            QuickTileId.POWER_SAVING -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            QuickTileId.LOCATION -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            QuickTileId.NFC -> Intent(Settings.ACTION_NFC_SETTINGS)
            QuickTileId.DND -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            QuickTileId.AUTO_SYNC -> Intent(Settings.ACTION_SYNC_SETTINGS)
            QuickTileId.ADB_WIRELESS -> Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            QuickTileId.VPN -> Intent(Settings.ACTION_VPN_SETTINGS)
            else -> Intent(Settings.ACTION_SETTINGS)
        }
        launchSettingsIntent(intent)
    }

    fun setBrightnessScrub(fraction: Float, commit: Boolean) {
        val clamped = fraction.coerceIn(0f, 1f)
        _uiState.update { it.copy(brightness = clamped, autoBrightness = false) }
        val targetInt = (1 + clamped * 254f).toInt().coerceIn(1, 255)
        val targetFloat = clamped.coerceIn(0.01f, 1.0f)
        val now = SystemClock.elapsedRealtime()

        if (commit || now - lastBrightnessWriteMs >= 16L) {
            lastBrightnessWriteMs = now
            pendingBrightnessJob?.cancel()
            writeBrightness(targetInt, targetFloat)
        } else {
            pendingBrightnessJob?.cancel()
            pendingBrightnessJob = scope.launch {
                delay(16L)
                lastBrightnessWriteMs = SystemClock.elapsedRealtime()
                writeBrightness(targetInt, targetFloat)
            }
        }
    }

    private fun writeBrightness(value: Int, floatValue: Float) {
        markOwnSettingsWrite()
        val cr = appContext.contentResolver
        if (Settings.System.canWrite(appContext)) {
            Settings.System.putInt(
                cr,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, value)
            try {
                Settings.System.putFloat(cr, "screen_brightness_float", floatValue)
            } catch (t: Throwable) {
                Log.w(TAG, "writeBrightness: non-fatal failure", t)
            }
        } else if (PersistentRootShell.state.value.isGranted) {
            PersistentRootShell.setScreenBrightness(value, floatValue)
        }
    }

    fun toggleDarkMode() {
        vibrateTap()
        val next = !_uiState.value.darkMode
        _uiState.update { it.copy(darkMode = next) }
        PersistentRootShell.setDarkModeEnabled(next) { delayedRefresh() }
    }

    fun setVolumeScrub(fraction: Float, commit: Boolean) {
        val clamped = fraction.coerceIn(0f, 1f)
        _uiState.update { it.copy(mediaVolume = clamped) }
        val am = audioManager ?: return
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val index = (clamped * max).toInt().coerceIn(0, max)
        val now = SystemClock.elapsedRealtime()

        if (commit || now - lastVolumeWriteMs >= 16L) {
            lastVolumeWriteMs = now
            pendingVolumeJob?.cancel()
            writeStreamVolume(AudioManager.STREAM_MUSIC, index)
        } else {
            pendingVolumeJob?.cancel()
            pendingVolumeJob = scope.launch {
                delay(16L)
                lastVolumeWriteMs = SystemClock.elapsedRealtime()
                writeStreamVolume(AudioManager.STREAM_MUSIC, index)
            }
        }
    }

    fun setStreamVolume(streamType: Int, value: Int) {
        writeStreamVolume(streamType, value)
        _volumeStreams.value = readVolumeStreams()
        if (streamType == AudioManager.STREAM_MUSIC) {
            val s = _volumeStreams.value
            val frac = if (s.musicMax > 0) s.music.toFloat() / s.musicMax else 0f
            _uiState.update { it.copy(mediaVolume = frac) }
        }
    }

    private fun writeStreamVolume(streamType: Int, index: Int) {
        markOwnSettingsWrite()
        val am = audioManager ?: return
        try {
            val max = am.getStreamMaxVolume(streamType)
            am.setStreamVolume(streamType, index.coerceIn(0, max), 0)
        } catch (_: SecurityException) {
        }
    }

    fun cycleSoundMode() {
        val next = when (_uiState.value.soundMode) {
            SoundMode.SOUND -> SoundMode.VIBRATE
            SoundMode.VIBRATE -> SoundMode.MUTE
            SoundMode.MUTE -> SoundMode.SOUND
        }
        setSoundMode(next)
    }

    fun setSoundMode(next: SoundMode) {
        vibrateTap()
        val am = audioManager ?: return
        val androidMode = when (next) {
            SoundMode.SOUND -> AudioManager.RINGER_MODE_NORMAL
            SoundMode.VIBRATE -> AudioManager.RINGER_MODE_VIBRATE
            SoundMode.MUTE -> AudioManager.RINGER_MODE_SILENT
        }

        if (next == SoundMode.MUTE &&
            notificationManager != null &&
            !notificationManager.isNotificationPolicyAccessGranted
        ) {
            if (PersistentRootShell.state.value.isGranted) {
                scope.launch {
                    PersistentRootShell.grantDndPolicyAccess(appContext)
                    try {
                        am.ringerMode = androidMode
                    } catch (_: SecurityException) {
                    }
                    refreshAllStates()
                }
            } else {
                launchSettingsIntent(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            }
            return
        }

        try {
            am.ringerMode = androidMode
            _uiState.update { it.copy(soundMode = next) }
        } catch (_: SecurityException) {
            launchSettingsIntent(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
    }

    fun togglePrivacyDisplay() {
        vibrateTap()
        val next = !_uiState.value.privacyDisplayEnabled
        _uiState.update { it.copy(privacyDisplayEnabled = next) }
        if (PersistentRootShell.state.value.isGranted) {
            PersistentRootShell.setExtraDimEnabled(next, config.extraDimIntensity)
            if (config.redactLockscreenNotificationsWithPrivacy) {
                PersistentRootShell.setPrivateNotificationsAllowed(!next)
            }
            delayedRefresh()
        } else {
            launchSettingsIntent(Intent(Settings.ACTION_DISPLAY_SETTINGS))
        }
    }

    fun setTorchStrength(level: Int) {
        val camId = torchCameraId ?: return
        val cm = cameraManager ?: return
        val max = _torchMaxStrengthLevel.value.coerceAtLeast(1)
        val clamped = level.coerceIn(1, max)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && max > 1) {
                cm.turnOnTorchWithStrengthLevel(camId, clamped)
            } else {
                cm.setTorchMode(camId, true)
            }
            torchEnabled = true
            _torchStrengthLevel.value = clamped
            refreshAllStates()
        } catch (t: Throwable) {
            Log.w(TAG, "setTorchStrength: non-fatal failure", t)
        }
    }

    fun openSmartView() {
        vibrateTap()
        val castIntent = Intent(Settings.ACTION_CAST_SETTINGS)
        launchSettingsIntent(castIntent)
    }

    fun openNearbyDevices() {
        vibrateTap()
        val nearby = Intent("com.google.android.gms.nearby.sharing.SETTINGS").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            appContext.startActivity(nearby)
        } catch (t: Throwable) {
            Log.w(TAG, "openNearbyDevices: non-fatal failure", t)
            launchSettingsIntent(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
    }

    fun openSmartThings() {
        vibrateTap()
        val controls = Intent().apply {
            setClassName("com.android.systemui", "com.android.systemui.controls.ui.ControlsActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            appContext.startActivity(controls)
        } catch (t: Throwable) {
            Log.w(TAG, "openSmartThings: non-fatal failure", t)
            val homeApp = appContext.packageManager.getLaunchIntentForPackage("com.google.android.apps.chromecast.app")
                ?: appContext.packageManager.getLaunchIntentForPackage("com.samsung.android.oneconnect")
                ?: appContext.packageManager.getLaunchIntentForPackage("io.homeassistant.companion.android")
            if (homeApp != null) {
                homeApp.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    appContext.startActivity(homeApp)
                } catch (t: Throwable) {
                    Log.w(TAG, "openSmartThings: non-fatal failure", t)
                }
            }
        }
    }

    // ── Private Helpers & Probes ───────────────────────────────────────────────

    private fun isTileActive(id: QuickTileId, airplaneMode: Boolean, extraDimActive: Boolean): Boolean {
        val cr = appContext.contentResolver
        return try {
            when (id) {
                QuickTileId.AUTO_ROTATE -> Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
                QuickTileId.AIRPLANE_MODE -> airplaneMode
                QuickTileId.FLASHLIGHT -> torchEnabled
                QuickTileId.MOBILE_DATA -> isMobileDataEnabled()
                QuickTileId.HOTSPOT -> isHotspotEnabled()
                QuickTileId.POWER_SAVING -> powerManager?.isPowerSaveMode == true
                QuickTileId.LOCATION -> locationManager?.isLocationEnabled == true
                QuickTileId.SCREEN_RECORDER -> screenRecording
                QuickTileId.NFC -> isNfcEnabled()
                QuickTileId.DND -> isDndActive()
                QuickTileId.EXTRA_DIM -> extraDimActive
                QuickTileId.AUTO_SYNC -> try {
                    ContentResolver.getMasterSyncAutomatically()
                } catch (_: SecurityException) {
                    Settings.Global.getInt(cr, "auto_sync", 0) == 1
                }
                QuickTileId.INVERT_COLORS ->
                    Settings.Secure.getInt(cr, Settings.Secure.ACCESSIBILITY_DISPLAY_INVERSION_ENABLED, 0) == 1
                QuickTileId.CAFFEINE -> caffeineWakeLock?.isHeld == true
                QuickTileId.ADB_WIRELESS -> Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1
                QuickTileId.USB_TETHERING -> isUsbTetheringActive()
                QuickTileId.SCREEN_LOCK -> false
                QuickTileId.VPN -> isVpnActive()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "isTileActive: non-fatal failure", t)
            false
        }
    }

    private fun isWifiConnected(): Boolean {
        val cm = connectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    @Volatile
    private var rootCachedWifiSsid: String? = null

    @Volatile
    private var rootSsidProbeInFlight: Boolean = false

    @Volatile
    private var lastRootSsidProbeMs: Long = 0L

    @Suppress("DEPRECATION")
    private fun probeWifiSsidFallback(): String? {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED
        ) {
            val apiSsid = try {
                cleanSsid(wifiManager?.connectionInfo?.ssid)
            } catch (t: Throwable) {
                Log.w(TAG, "probeWifiSsidFallback: non-fatal failure", t)
                null
            }
            if (apiSsid != null) {
                rootCachedWifiSsid = apiSsid
                return apiSsid
            }
        }
        triggerRootWifiSsidProbeIfNeeded()
        return rootCachedWifiSsid
    }

    private fun triggerRootWifiSsidProbeIfNeeded() {
        if (!PersistentRootShell.state.value.isGranted) return
        val now = android.os.SystemClock.elapsedRealtime()
        val minInterval = if (rootCachedWifiSsid == null) 1_500L else 5_000L
        if (rootSsidProbeInFlight || now - lastRootSsidProbeMs < minInterval) return
        rootSsidProbeInFlight = true
        lastRootSsidProbeMs = now
        PersistentRootShell.execAsync("cmd wifi status") { result ->
            rootSsidProbeInFlight = false
            if (result.success) {
                val parsed = parseSsidFromWifiStatus(result.outputText)
                if (parsed != null && parsed != rootCachedWifiSsid) {
                    rootCachedWifiSsid = parsed
                    refreshAllStates()
                }
            }
        }
    }

    private fun parseSsidFromWifiStatus(output: String): String? {
        val connectedMatch = WIFI_CONNECTED_SSID_REGEX.find(output)?.groupValues?.getOrNull(1)
        cleanSsid(connectedMatch)?.let { return it }
        val infoMatch = WIFI_INFO_SSID_REGEX.find(output)?.groupValues?.getOrNull(1)
        return cleanSsid(infoMatch)
    }

    private fun cleanSsid(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val stripped = raw.trim().removePrefix("\"").removeSuffix("\"")
        if (stripped.isBlank() || stripped.equals("<unknown ssid>", ignoreCase = true)) {
            return null
        }
        return stripped
    }

    private fun isBluetoothEnabled(): Boolean {
        val globalVal = Settings.Global.getInt(appContext.contentResolver, Settings.Global.BLUETOOTH_ON, -1)
        if (globalVal >= 0) return globalVal != 0
        return try {
            bluetoothManager?.adapter?.isEnabled == true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun refreshBluetoothConnectedName() {
        val adapter = bluetoothManager?.adapter ?: run {
            activeBtDeviceName = null
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) {
            activeBtDeviceName = null
            return
        }
        try {
            if (!adapter.isEnabled) {
                a2dpDeviceName = null
                headsetDeviceName = null
                activeBtDeviceName = null
                return
            }
            val profiles = listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)
            for (profile in profiles) {
                adapter.getProfileProxy(appContext, object : BluetoothProfile.ServiceListener {
                    @SuppressLint("MissingPermission")
                    override fun onServiceConnected(profileId: Int, proxy: BluetoothProfile?) {
                        val first = proxy?.connectedDevices?.firstOrNull()?.name
                        if (profileId == BluetoothProfile.A2DP) {
                            a2dpDeviceName = first
                        } else if (profileId == BluetoothProfile.HEADSET) {
                            headsetDeviceName = first
                        }
                        val merged = a2dpDeviceName ?: headsetDeviceName
                        activeBtDeviceName = merged
                        _uiState.update { it.copy(bluetoothDeviceName = if (it.bluetoothEnabled) merged else null) }
                        adapter.closeProfileProxy(profileId, proxy)
                    }

                    override fun onServiceDisconnected(profileId: Int) {
                        if (profileId == BluetoothProfile.A2DP) a2dpDeviceName = null
                        if (profileId == BluetoothProfile.HEADSET) headsetDeviceName = null
                        val merged = a2dpDeviceName ?: headsetDeviceName
                        activeBtDeviceName = merged
                        _uiState.update { it.copy(bluetoothDeviceName = if (it.bluetoothEnabled) merged else null) }
                    }
                }, profile)
            }
        } catch (_: SecurityException) {
            a2dpDeviceName = null
            headsetDeviceName = null
            activeBtDeviceName = null
        }
    }

    private fun isMobileDataEnabled(): Boolean {
        val cr = appContext.contentResolver
        val v = Settings.Global.getInt(cr, "mobile_data", -1)
        if (v >= 0) return v == 1
        val v1 = Settings.Global.getInt(cr, "mobile_data1", -1)
        if (v1 >= 0) return v1 == 1
        try {
            if (telephonyManager != null) {
                return telephonyManager.isDataEnabled
            }
        } catch (_: SecurityException) {
        }
        val cm = connectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }

    private fun isHotspotEnabled(): Boolean {
        hotspotBroadcastOn?.let { return it }
        return try {
            val method = wifiManager?.javaClass?.getDeclaredMethod("isWifiApEnabled")
            method?.isAccessible = true
            (method?.invoke(wifiManager) as? Boolean) == true
        } catch (t: Throwable) {
            Log.w(TAG, "isHotspotEnabled: non-fatal failure", t)
            false
        }
    }

    private fun toggleHotspot(enable: Boolean) {
        if (PersistentRootShell.state.value.isGranted) {
            val cmd = if (enable) {
                "cmd connectivity tether start wifi 2>/dev/null || cmd wifi start-softap StarioHotspot open"
            } else {
                "cmd connectivity tether stop wifi 2>/dev/null || cmd wifi stop-softap || true"
            }
            PersistentRootShell.execAsync(cmd) { res ->
                if (!res.success && enable) {
                    openTileSettings(QuickTileId.HOTSPOT)
                }
                delayedRefresh()
            }
        } else {
            openTileSettings(QuickTileId.HOTSPOT)
        }
    }

    private fun toggleScreenRecording() {
        if (!PersistentRootShell.state.value.isGranted) {
            val sysUi = Intent().apply {
                setClassName("com.android.systemui", "com.android.systemui.screenrecord.ScreenRecordDialogActivity")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                appContext.startActivity(sysUi)
            } catch (t: Throwable) {
                Log.w(TAG, "toggleScreenRecording: non-fatal failure", t)
            }
            return
        }

        if (!screenRecording) {
            screenRecording = true
            refreshAllStates()
            // /sdcard is the stable alias resolved inside the privileged shell, where the app's
            // own Environment paths are not guaranteed to be mounted the same way.
            @Suppress("SdCardPath")
            val outPath = "/sdcard/Movies/Stario_Rec_${System.currentTimeMillis()}.mp4"
            PersistentRootShell.execAsync(
                "mkdir -p /sdcard/Movies && nohup screenrecord '$outPath' </dev/null >/dev/null 2>&1 &"
            )
        } else {
            screenRecording = false
            refreshAllStates()
            PersistentRootShell.execAsync(
                "pkill -INT screenrecord || killall -2 screenrecord || true; " +
                    "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Movies >/dev/null 2>&1 || true"
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun toggleCaffeine() {
        val lock = caffeineWakeLock
        if (lock != null && lock.isHeld) {
            try {
                lock.release()
            } catch (t: Throwable) {
                Log.w(TAG, "toggleCaffeine: non-fatal failure", t)
            }
            caffeineWakeLock = null
        } else if (powerManager != null) {
            val wl = powerManager.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ON_AFTER_RELEASE,
                "Stario:ControlPanelCaffeine"
            )
            wl.acquire(30 * 60 * 1000L)
            caffeineWakeLock = wl
        }
        refreshAllStates()
    }

    private fun toggleDnd(enable: Boolean) {
        val nm = notificationManager ?: return
        if (nm.isNotificationPolicyAccessGranted) {
            nm.setInterruptionFilter(
                if (enable) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                else NotificationManager.INTERRUPTION_FILTER_ALL
            )
            refreshAllStates()
        } else if (PersistentRootShell.state.value.isGranted) {
            scope.launch {
                PersistentRootShell.grantDndPolicyAccess(appContext)
                if (nm.isNotificationPolicyAccessGranted) {
                    nm.setInterruptionFilter(
                        if (enable) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                        else NotificationManager.INTERRUPTION_FILTER_ALL
                    )
                }
                refreshAllStates()
            }
        } else {
            launchSettingsIntent(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
    }

    private fun isDndActive(): Boolean {
        val filter = notificationManager?.currentInterruptionFilter ?: return false
        return filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    private fun isNfcEnabled(): Boolean {
        return try {
            NfcAdapter.getDefaultAdapter(appContext)?.isEnabled == true
        } catch (t: Throwable) {
            Log.w(TAG, "isNfcEnabled: non-fatal failure", t)
            false
        }
    }

    private fun isVpnActive(): Boolean {
        val cm = connectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    private fun isUsbTetheringActive(): Boolean {
        val cm = connectivityManager ?: return false
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { net ->
            val caps = cm.getNetworkCapabilities(net)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        }
    }

    private fun toggleTorch() {
        val camId = torchCameraId ?: return
        val cm = cameraManager ?: return
        try {
            val next = !torchEnabled
            torchEnabled = next
            if (next && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                _torchMaxStrengthLevel.value > 1
            ) {
                cm.turnOnTorchWithStrengthLevel(camId, _torchStrengthLevel.value.coerceIn(1, _torchMaxStrengthLevel.value))
            } else {
                cm.setTorchMode(camId, next)
            }
            refreshAllStates()
        } catch (t: Throwable) {
            Log.w(TAG, "toggleTorch: non-fatal failure", t)
            torchEnabled = false
            refreshAllStates()
        }
    }

    private fun lockScreen() {
        if (Utils.isAccessibilityServiceEnabled(appContext)) {
            val am = appContext.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            if (am != null) {
                @Suppress("DEPRECATION")
                val event = AccessibilityEvent.obtain().apply {
                    eventType = AccessibilityEvent.TYPE_ANNOUNCEMENT
                    className = this@SystemControlStateRepository::class.java.name
                    action = AccessibilityService.LOCK
                }
                am.sendAccessibilityEvent(event)
                return
            }
        }
        PersistentRootShell.reboot(PersistentRootShell.RebootMode.LOCK_SCREEN)
    }

    private fun resolveTorchCameraAsync() {
        val cm = cameraManager ?: return
        scope.launch(Dispatchers.IO) {
            var resolved: String? = null
            var maxLevel = 1
            try {
                for (id in cm.cameraIdList) {
                    val chars = cm.getCameraCharacteristics(id)
                    val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                    val lensFacing = chars.get(CameraCharacteristics.LENS_FACING)
                    if (hasFlash && (lensFacing == CameraCharacteristics.LENS_FACING_BACK || resolved == null)) {
                        resolved = id
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            maxLevel = chars.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
                        }
                        if (lensFacing == CameraCharacteristics.LENS_FACING_BACK) break
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "resolveTorchCameraAsync: non-fatal failure", t)
            }
            if (resolved != null) {
                torchCameraId = resolved
                _torchMaxStrengthLevel.value = maxLevel.coerceAtLeast(1)
                _torchStrengthLevel.value = (maxLevel / 2).coerceAtLeast(1)
                mainHandler.post {
                    if (observersRegistered) {
                        try {
                            cm.registerTorchCallback(torchCallback, mainHandler)
                        } catch (t: Throwable) {
                            Log.w(TAG, "resolveTorchCameraAsync: non-fatal failure", t)
                        }
                    }
                }
            }
        }
    }

    private fun updateBatteryCache(intent: Intent?) {
        if (intent == null) return
        val raw = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        if (raw >= 0) {
            cachedBatteryPercent = ((raw * 100f) / scale).toInt().coerceIn(0, 100)
        }
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        cachedBatteryCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun readBatteryStatus(): Pair<Int, Boolean> {
        return cachedBatteryPercent to cachedBatteryCharging
    }

    private fun readVolumeStreams(): VolumeStreamsState {
        val am = audioManager ?: return VolumeStreamsState()
        return VolumeStreamsState(
            music = am.getStreamVolume(AudioManager.STREAM_MUSIC),
            musicMax = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1),
            ring = am.getStreamVolume(AudioManager.STREAM_RING),
            ringMax = am.getStreamMaxVolume(AudioManager.STREAM_RING).coerceAtLeast(1),
            notification = am.getStreamVolume(AudioManager.STREAM_NOTIFICATION),
            notificationMax = am.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION).coerceAtLeast(1),
            alarm = am.getStreamVolume(AudioManager.STREAM_ALARM),
            alarmMax = am.getStreamMaxVolume(AudioManager.STREAM_ALARM).coerceAtLeast(1),
            voiceCall = am.getStreamVolume(AudioManager.STREAM_VOICE_CALL),
            voiceCallMax = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(1)
        )
    }

    private fun registerObservers() {
        if (observersRegistered) return
        observersRegistered = true

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction("android.net.wifi.WIFI_AP_STATE_CHANGED")
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
            addAction(LocationManager.MODE_CHANGED_ACTION)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction("android.media.VOLUME_CHANGED_ACTION")
        }
        ContextCompat.registerReceiver(appContext, systemReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        appContext.registerComponentCallbacks(componentCallbacks)

        val cr = appContext.contentResolver
        // Only the handful of keys the panel actually renders. Registering on the whole
        // System/Secure/Global namespaces fired on every settings write made by any app on the
        // device (including our own brightness/volume writes) and forced a full state read each time.
        for (uri in observedSettingsUris) {
            try {
                cr.registerContentObserver(uri, false, settingsObserver)
            } catch (t: Throwable) {
                Log.w(TAG, "registerObservers: non-fatal failure", t)
            }
        }

        if (torchCameraId != null) {
            try {
                cameraManager?.registerTorchCallback(torchCallback, mainHandler)
            } catch (t: Throwable) {
                Log.w(TAG, "registerObservers: non-fatal failure", t)
            }
        }

        try {
            val req = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
            } else {
                NetworkRequest.Builder().build()
            }
            connectivityManager?.registerNetworkCallback(req, networkCallback)
        } catch (t: Throwable) {
            Log.w(TAG, "registerObservers: non-fatal failure", t)
        }

        try {
            syncObserverHandle = ContentResolver.addStatusChangeListener(
                ContentResolver.SYNC_OBSERVER_TYPE_SETTINGS,
                syncStatusObserver
            )
        } catch (t: Throwable) {
            Log.w(TAG, "registerObservers: non-fatal failure", t)
        }
    }

    private fun unregisterObservers() {
        if (!observersRegistered) return
        observersRegistered = false
        try {
            appContext.unregisterReceiver(systemReceiver)
        } catch (t: Throwable) {
            Log.w(TAG, "unregisterObservers: non-fatal failure", t)
        }
        try {
            appContext.unregisterComponentCallbacks(componentCallbacks)
        } catch (t: Throwable) {
            Log.w(TAG, "unregisterObservers: non-fatal failure", t)
        }
        for (uri in observedSettingsUris) {
            try {
                appContext.contentResolver.unregisterContentObserver(settingsObserver)
            } catch (t: Throwable) {
                Log.w(TAG, "unregisterObservers: non-fatal failure", t)
            }
        }
        try {
            cameraManager?.unregisterTorchCallback(torchCallback)
        } catch (t: Throwable) {
            Log.w(TAG, "unregisterObservers: non-fatal failure", t)
        }
        try {
            connectivityManager?.unregisterNetworkCallback(networkCallback)
        } catch (t: Throwable) {
            Log.w(TAG, "unregisterObservers: non-fatal failure", t)
        }
        syncObserverHandle?.let {
            try {
                ContentResolver.removeStatusChangeListener(it)
            } catch (t: Throwable) {
                Log.w(TAG, "unregisterObservers: non-fatal failure", t)
            }
        }
        syncObserverHandle = null
    }

    private fun delayedRefresh() {
        requestRefresh(minDelayMs = 280L)
    }

    private fun markOwnSettingsWrite() {
        suppressOwnWatcherUntilMs = SystemClock.elapsedRealtime() + OWN_WRITE_SETTLE_MS
    }

    private fun vibrateTap() {
        Vibrations.tryVibrate()
    }

    private fun launchSettingsIntent(intent: Intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }

    companion object {
        /** Hard ceiling on how often a coalesced panel snapshot may be read. */
        private const val MIN_REFRESH_INTERVAL_MS = 120L

        /** How long the ContentObserver ignores echoes of our own settings writes. */
        private const val OWN_WRITE_SETTLE_MS = 260L

        private val WIFI_CONNECTED_SSID_REGEX = Regex("""Wifi is connected to "([^"]+)"""")
        private val WIFI_INFO_SSID_REGEX = Regex("""SSID:\s*"([^"]+)"""")

        @Volatile
        private var instance: SystemControlStateRepository? = null

        fun getInstance(context: Context): SystemControlStateRepository {
            return instance ?: synchronized(this) {
                instance ?: SystemControlStateRepository(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }
}
