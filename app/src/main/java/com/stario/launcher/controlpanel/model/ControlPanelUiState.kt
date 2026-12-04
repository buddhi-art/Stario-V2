package com.stario.launcher.controlpanel.model

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import com.stario.launcher.controlpanel.data.QuickTileId

enum class SoundMode {
    SOUND,
    VIBRATE,
    MUTE
}

@Immutable
data class QuickTileUiState(
    val id: QuickTileId,
    val label: String,
    val active: Boolean
)

@Immutable
data class MediaUiState(
    val title: String? = null,
    val artist: String? = null,
    val packageName: String? = null,
    val isPlaying: Boolean = false,
    val progress: Float = 0f,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val albumArt: Bitmap? = null,
    val accentColorArgb: Int? = null
) {
    val hasActiveSession: Boolean get() = !title.isNullOrBlank()
}

@Immutable
data class ControlPanelUiState(
    val carrierLabel: String = "Flight mode",
    val isAlarmSet: Boolean = true,
    val isAirplaneMode: Boolean = true,
    val isWifiConnected: Boolean = false,
    val wifiEnabled: Boolean = false,
    val wifiSsid: String? = null,
    val bluetoothEnabled: Boolean = false,
    val bluetoothDeviceName: String? = null,
    val batteryPercent: Int = 51,
    val isCharging: Boolean = false,
    val signalBars: Int = 0,
    val tiles: List<QuickTileUiState> = defaultTiles(),
    val brightness: Float = 0.25f,
    val autoBrightness: Boolean = false,
    val darkMode: Boolean = false,
    val mediaVolume: Float = 0.22f,
    val soundMode: SoundMode = SoundMode.SOUND,
    val media: MediaUiState = MediaUiState(),
    val privacyDisplayEnabled: Boolean = false,
    val smartViewActive: Boolean = false,
    val smartViewSubtitle: String = "Mirror screen",
    val nearbyDevicesActive: Boolean = false,
    val smartThingsSubtitle: String = "Device control"
) {
    companion object {
        fun defaultTiles(): List<QuickTileUiState> =
            QuickTileId.defaultActiveTiles.map { id ->
                QuickTileUiState(
                    id = id,
                    label = id.defaultLabel,
                    active = id == QuickTileId.AIRPLANE_MODE || id == QuickTileId.LOCATION
                )
            }
    }
}

interface ControlPanelActions {
    fun onWifiToggle()
    fun onWifiOpenDetail()
    fun onBluetoothToggle()
    fun onBluetoothOpenDetail()
    fun onTileClick(id: QuickTileId)
    fun onTileLongClick(id: QuickTileId)
    fun onBrightnessChange(fraction: Float)
    fun onBrightnessCommit(fraction: Float)
    fun onDarkModeToggle()
    fun onVolumeChange(fraction: Float)
    fun onVolumeCommit(fraction: Float)
    fun onVolumeLongPress()
    fun onSoundModeCycle()
    fun onMediaPlayPause()
    fun onMediaNext()
    fun onMediaPrevious()
    fun onMediaSeek(fraction: Float)
    fun onMediaOutputClick()
    fun onMediaOpenApp()
    fun onPrivacyDisplayToggle()
    fun onPrivacyDisplayLongClick()
    fun onSmartViewClick()
    fun onNearbyDevicesClick()
    fun onSmartThingsClick()
    fun onEditClick()
    fun onPowerMenuClick()
    fun onSettingsClick()
    fun onDismiss()
}
