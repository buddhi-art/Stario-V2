package com.stario.launcher.controlpanel.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.stario.launcher.controlpanel.data.ControlPanelDataStore
import com.stario.launcher.controlpanel.data.ControlPanelMediaRepository
import com.stario.launcher.controlpanel.data.PanelPullDownStyle
import com.stario.launcher.controlpanel.data.QuickTileId
import com.stario.launcher.controlpanel.data.SystemControlStateRepository
import com.stario.launcher.controlpanel.data.TriggerSide
import com.stario.launcher.controlpanel.model.ControlPanelActions
import com.stario.launcher.controlpanel.model.ControlPanelUiState
import com.stario.launcher.controlpanel.root.PersistentRootShell
import com.stario.launcher.controlpanel.ui.sheets.ControlPanelSheetType
import com.stario.launcher.ui.utils.UiUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import android.util.Log

private const val TAG = "ControlPanelHost"

/**
 * Process-wide host bridge for the One UI 9 Control Panel overlay.
 * Connects [ControlPanelOverlayService], [QuickSettingsDialog], and [ControlPanelQsTileService]
 * to [SystemControlStateRepository] and [ControlPanelMediaRepository].
 */
object ControlPanelHost {

    interface HostDelegate {
        fun openPanelAnimated()
        fun dismissPanelAnimated()
        fun beginInteractiveDrag()
        fun updateInteractiveDrag(progress: Float)
        fun endInteractiveDrag(velocityYPx: Float)
        fun onAccessibilityStateChanged()
    }

    @Volatile
    private var delegate: HostDelegate? = null

    @Volatile
    private var accessibilityRef: WeakReference<AccessibilityService>? = null

    private val _isOverlayVisible = MutableStateFlow(false)
    val isOverlayVisible: StateFlow<Boolean> = _isOverlayVisible.asStateFlow()

    private val _activeSheet = MutableStateFlow<ControlPanelSheetType>(ControlPanelSheetType.None)
    val activeSheet: StateFlow<ControlPanelSheetType> = _activeSheet.asStateFlow()

    fun openSheet(sheet: ControlPanelSheetType) {
        _activeSheet.value = sheet
    }

    fun closeSheet(): Boolean {
        if (_activeSheet.value != ControlPanelSheetType.None) {
            _activeSheet.value = ControlPanelSheetType.None
            return true
        }
        return false
    }

    fun uiStateFlow(context: Context): StateFlow<ControlPanelUiState> =
        SystemControlStateRepository.getInstance(context).uiState

    fun mediaProgressFlow(context: Context): StateFlow<Float> =
        ControlPanelMediaRepository.getInstance(context).playbackProgress

    fun registerAccessibilityService(service: AccessibilityService?) {
        accessibilityRef = if (service != null) WeakReference(service) else null
        delegate?.onAccessibilityStateChanged()
    }

    fun getAccessibilityService(): AccessibilityService? = accessibilityRef?.get()

    internal fun attachDelegate(hostDelegate: HostDelegate?) {
        delegate = hostDelegate
    }

    internal fun setOverlayVisible(visible: Boolean) {
        _isOverlayVisible.value = visible
    }

    fun syncThemeFromContext(context: Context) {
        SystemControlStateRepository.getInstance(context).refreshAllStates()
    }

    fun ensureServiceRunning(context: Context) {
        val canUseOverlay = Settings.canDrawOverlays(context) || getAccessibilityService() != null
        if (!canUseOverlay) return
        val intent = Intent(context, ControlPanelOverlayService::class.java).apply {
            action = ControlPanelOverlayService.ACTION_START_TRIGGER
        }
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (t: Throwable) {
            Log.w(TAG, "ensureServiceRunning: non-fatal failure", t)
        }
    }

    fun stopService(context: Context) {
        try {
            context.stopService(Intent(context, ControlPanelOverlayService::class.java))
        } catch (t: Throwable) {
            Log.w(TAG, "stopService: non-fatal failure", t)
        }
    }

    fun open(context: Context) {
        val d = delegate
        if (d != null) {
            d.openPanelAnimated()
            return
        }
        if (Settings.canDrawOverlays(context) || getAccessibilityService() != null) {
            val intent = Intent(context, ControlPanelOverlayService::class.java).apply {
                action = ControlPanelOverlayService.ACTION_OPEN_PANEL
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (t: Throwable) {
                Log.w(TAG, "open: non-fatal failure", t)
            }
        }
    }

    fun dismiss() {
        delegate?.dismissPanelAnimated()
    }

    fun toggle(context: Context) {
        if (_isOverlayVisible.value) {
            dismiss()
        } else {
            open(context)
        }
    }

    @JvmStatic
    fun expandNotificationShade(context: Context) {
        val a11y = getAccessibilityService()
        if (a11y != null) {
            try {
                if (a11y.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)) {
                    return
                }
            } catch (t: Throwable) {
                Log.w(TAG, "expandNotificationShade: non-fatal failure", t)
            }
        }
        try {
            UiUtils.expandStatusBar(context)
            return
        } catch (t: Throwable) {
            Log.w(TAG, "expandNotificationShade: non-fatal failure", t)
        }
        if (PersistentRootShell.state.value.isGranted) {
            PersistentRootShell.execAsync("cmd statusbar expand-notifications")
        }
    }

    @JvmStatic
    fun shouldHandleHomePullDownAsNotification(
        context: Context,
        downRawX: Float,
        screenWidth: Int
    ): Boolean {
        if (screenWidth <= 0) return false
        val config = ControlPanelDataStore.getInstance(context).currentConfig
        if (config.pullDownStyle != PanelPullDownStyle.SEPARATE ||
            config.triggerSide == TriggerSide.FULL_TOP
        ) {
            return false
        }
        val isLeftHalf = downRawX < screenWidth * 0.5f
        return when (config.triggerSide) {
            TriggerSide.RIGHT -> isLeftHalf
            TriggerSide.LEFT -> !isLeftHalf
            TriggerSide.FULL_TOP -> false
        }
    }

    fun createActions(
        context: Context,
        onDismissOverride: (() -> Unit)? = null
    ): ControlPanelActions {
        val repo = SystemControlStateRepository.getInstance(context)
        val mediaRepo = ControlPanelMediaRepository.getInstance(context)
        val dismissFn: () -> Unit = {
            if (onDismissOverride != null) {
                onDismissOverride()
            } else {
                dismiss()
            }
        }

        return object : ControlPanelActions {
            override fun onWifiToggle() = repo.toggleWifi()
            override fun onWifiOpenDetail() = openSheet(ControlPanelSheetType.Wifi)

            override fun onBluetoothToggle() = repo.toggleBluetooth()
            override fun onBluetoothOpenDetail() = openSheet(ControlPanelSheetType.Bluetooth)

            override fun onTileClick(id: QuickTileId) {
                if (id == QuickTileId.SCREEN_LOCK) {
                    dismissFn()
                }
                repo.toggleTile(id)
            }

            override fun onTileLongClick(id: QuickTileId) {
                if (id == QuickTileId.FLASHLIGHT) {
                    openSheet(ControlPanelSheetType.TorchLevel)
                    return
                }
                dismissFn()
                repo.openTileSettings(id)
            }

            override fun onBrightnessChange(fraction: Float) = repo.setBrightnessScrub(fraction, commit = false)
            override fun onBrightnessCommit(fraction: Float) = repo.setBrightnessScrub(fraction, commit = true)
            override fun onDarkModeToggle() = repo.toggleDarkMode()

            override fun onVolumeChange(fraction: Float) = repo.setVolumeScrub(fraction, commit = false)
            override fun onVolumeCommit(fraction: Float) = repo.setVolumeScrub(fraction, commit = true)
            override fun onVolumeLongPress() = openSheet(ControlPanelSheetType.VolumeStreams)

            override fun onSoundModeCycle() = repo.cycleSoundMode()

            override fun onMediaPlayPause() = mediaRepo.playPause()
            override fun onMediaNext() = mediaRepo.next()
            override fun onMediaPrevious() = mediaRepo.previous()
            override fun onMediaSeek(fraction: Float) = mediaRepo.seekTo(fraction)
            override fun onMediaOutputClick() = openSheet(ControlPanelSheetType.MediaOutput)

            override fun onMediaOpenApp() {
                dismissFn()
                mediaRepo.openMediaApp()
            }

            override fun onPrivacyDisplayToggle() = repo.togglePrivacyDisplay()
            override fun onPrivacyDisplayLongClick() = openSheet(ControlPanelSheetType.PrivacySettings)

            override fun onSmartViewClick() = openSheet(ControlPanelSheetType.SmartView)

            override fun onNearbyDevicesClick() = openSheet(ControlPanelSheetType.NearbyDevices)

            override fun onSmartThingsClick() = openSheet(ControlPanelSheetType.SmartThings)

            override fun onEditClick() = openSheet(ControlPanelSheetType.EditMode)

            override fun onPowerMenuClick() = openSheet(ControlPanelSheetType.PowerMenu)

            override fun onSettingsClick() {
                dismissFn()
                startActivitySafe(context, Intent(Settings.ACTION_SETTINGS))
            }

            override fun onDismiss() {
                if (!closeSheet()) {
                    dismissFn()
                }
            }
        }
    }

    private fun startActivitySafe(context: Context, intent: Intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (t: Throwable) {
            Log.w(TAG, "startActivitySafe: non-fatal failure", t)
        }
    }
}
