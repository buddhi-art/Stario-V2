package com.stario.launcher.controlpanel.permissions

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.stario.launcher.BuildConfig
import com.stario.launcher.controlpanel.overlay.ControlPanelHost
import com.stario.launcher.controlpanel.root.PersistentRootShell
import com.stario.launcher.services.AccessibilityService
import com.stario.launcher.services.NotificationService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PermissionId {
    ROOT_SHELL,
    OVERLAY,
    WRITE_SETTINGS,
    NOTIFICATION_LISTENER,
    ACCESSIBILITY_SERVICE,
    DND_POLICY,
    CAMERA,
    BLUETOOTH,
    LOCATION,
    POST_NOTIFICATIONS
}

data class PermissionStatusItem(
    val id: PermissionId,
    val title: String,
    val description: String,
    val granted: Boolean,
    val required: Boolean = true,
    val statusDetail: String = ""
)

data class PermissionChecklistState(
    val items: List<PermissionStatusItem> = emptyList(),
    val rootState: PersistentRootShell.RootShellState = PersistentRootShell.RootShellState()
) {
    val grantedCount: Int get() = items.count { it.granted }
    val totalCount: Int get() = items.size
    val allRequiredGranted: Boolean get() = items.filter { it.required }.all { it.granted }
    val allGranted: Boolean get() = items.all { it.granted }
}

class ControlPanelPermissions(private val appContext: Context) {

    private val _state = MutableStateFlow(PermissionChecklistState())
    val state: StateFlow<PermissionChecklistState> = _state.asStateFlow()

    fun refresh(): PermissionChecklistState {
        val rootState = PersistentRootShell.state.value
        val notificationManager =
            appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

        val hasOverlay = Settings.canDrawOverlays(appContext)
        val hasWriteSettings = Settings.System.canWrite(appContext)
        val hasNotifListener = isNotificationServiceActive()
        val hasAccessibility = isAccessibilityServiceActive()
        val hasDnd = notificationManager?.isNotificationPolicyAccessGranted == true
        val hasCamera = hasRuntimePermission(Manifest.permission.CAMERA)
        val hasLocation = hasRuntimePermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val hasBluetooth = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            hasRuntimePermission(Manifest.permission.BLUETOOTH_CONNECT) &&
                hasRuntimePermission(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            true
        }
        val hasPostNotifs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasRuntimePermission(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }

        val items = listOf(
            PermissionStatusItem(
                id = PermissionId.ROOT_SHELL,
                title = "Persistent Root Shell (libsu)",
                description = "Sub-50ms toggles for Wi-Fi, Mobile Data, Airplane Mode, NFC, Dark Mode, Power Menu & Privacy Filter",
                granted = rootState.isGranted,
                required = true,
                statusDetail = when (rootState.status) {
                    PersistentRootShell.Status.GRANTED ->
                        "${rootState.provider} • SELinux ${rootState.seLinuxMode} • ${rootState.lastLatencyMs}ms"
                    PersistentRootShell.Status.CHECKING -> "Probing su session…"
                    PersistentRootShell.Status.DENIED -> "Root denied by superuser manager"
                    PersistentRootShell.Status.UNAVAILABLE -> "su binary unavailable"
                    PersistentRootShell.Status.UNKNOWN -> "Not checked yet"
                }
            ),
            PermissionStatusItem(
                id = PermissionId.OVERLAY,
                title = "Display Over Other Apps",
                description = "Renders the glassmorphic One UI 9 Control Panel overlay above any app",
                granted = hasOverlay,
                required = true
            ),
            PermissionStatusItem(
                id = PermissionId.WRITE_SETTINGS,
                title = "Modify System Settings",
                description = "Direct 60/120fps brightness scrubbing and auto-rotate updates",
                granted = hasWriteSettings,
                required = true
            ),
            PermissionStatusItem(
                id = PermissionId.NOTIFICATION_LISTENER,
                title = "Notification Listener",
                description = "Reads active media playback sessions, album art & audio state",
                granted = hasNotifListener,
                required = true
            ),
            PermissionStatusItem(
                id = PermissionId.ACCESSIBILITY_SERVICE,
                title = "Accessibility Service",
                description = "Top-edge swipe trigger overlay above status bar & instant screen lock",
                granted = hasAccessibility,
                required = true
            ),
            PermissionStatusItem(
                id = PermissionId.DND_POLICY,
                title = "Do Not Disturb Policy Access",
                description = "Controls DND state and Sound / Vibrate / Silent ringer modes",
                granted = hasDnd,
                required = true
            ),
            PermissionStatusItem(
                id = PermissionId.CAMERA,
                title = "Camera (Torch Control)",
                description = "Flashlight toggle and API 33+ multi-level torch brightness",
                granted = hasCamera,
                required = true
            ),
            PermissionStatusItem(
                id = PermissionId.BLUETOOTH,
                title = "Bluetooth & Nearby Devices",
                description = "Displays connected device names, paired devices & audio output routing",
                granted = hasBluetooth,
                required = true
            ),
            PermissionStatusItem(
                id = PermissionId.LOCATION,
                title = "Precise Location",
                description = "Reads live Wi-Fi SSID subtitle and nearby Wi-Fi scan results",
                granted = hasLocation,
                required = true
            ),
            PermissionStatusItem(
                id = PermissionId.POST_NOTIFICATIONS,
                title = "Notifications (Foreground Host)",
                description = "Keeps the Control Panel edge trigger service alive reliably",
                granted = hasPostNotifs,
                required = false
            )
        )

        val updated = PermissionChecklistState(items = items, rootState = rootState)
        _state.value = updated
        return updated
    }

    fun missingRuntimePermissions(): Array<String> {
        val list = mutableListOf<String>()
        if (!hasRuntimePermission(Manifest.permission.CAMERA)) {
            list.add(Manifest.permission.CAMERA)
        }
        if (!hasRuntimePermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            list.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (!hasRuntimePermission(Manifest.permission.BLUETOOTH_CONNECT)) {
                list.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (!hasRuntimePermission(Manifest.permission.BLUETOOTH_SCAN)) {
                list.add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasRuntimePermission(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return list.toTypedArray()
    }

    fun runtimePermissionsFor(id: PermissionId): Array<String> = when (id) {
        PermissionId.CAMERA -> arrayOf(Manifest.permission.CAMERA)
        PermissionId.LOCATION -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        PermissionId.BLUETOOTH -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            emptyArray()
        }
        PermissionId.POST_NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyArray()
        }
        else -> emptyArray()
    }

    fun settingsIntentFor(id: PermissionId): Intent? {
        val pkgUri = Uri.parse("package:${appContext.packageName}")
        return when (id) {
            PermissionId.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri)
            PermissionId.WRITE_SETTINGS -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkgUri)
            PermissionId.NOTIFICATION_LISTENER -> {
                val showArgs = "${BuildConfig.APPLICATION_ID}/${NotificationService::class.java.name}"
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                    putExtra(":settings:fragment_args_key", showArgs)
                    putExtra(
                        ":settings:show_fragment_args",
                        Bundle().apply { putString(":settings:fragment_args_key", showArgs) }
                    )
                }
            }
            PermissionId.ACCESSIBILITY_SERVICE -> {
                val showArgs = "${BuildConfig.APPLICATION_ID}/${AccessibilityService::class.java.name}"
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    putExtra(":settings:fragment_args_key", showArgs)
                    putExtra(
                        ":settings:show_fragment_args",
                        Bundle().apply { putString(":settings:fragment_args_key", showArgs) }
                    )
                }
            }
            PermissionId.DND_POLICY -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            PermissionId.CAMERA,
            PermissionId.BLUETOOTH,
            PermissionId.LOCATION,
            PermissionId.POST_NOTIFICATIONS -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)
            PermissionId.ROOT_SHELL -> null
        }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun hasRuntimePermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(appContext, permission) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun isNotificationServiceActive(): Boolean {
        if (NotificationService.getInstance() != null) return true
        val flat = Settings.Secure.getString(
            appContext.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val target = ComponentName(appContext.packageName, NotificationService::class.java.name)
        return flat.split(':').any { token ->
            val comp = ComponentName.unflattenFromString(token.trim())
            comp != null && comp.packageName == target.packageName && comp.className == target.className
        }
    }

    private fun isAccessibilityServiceActive(): Boolean {
        if (ControlPanelHost.getAccessibilityService() != null) return true
        val enabled = Settings.Secure.getInt(
            appContext.contentResolver,
            Settings.Secure.ACCESSIBILITY_ENABLED,
            0
        ) == 1
        if (!enabled) return false
        val flat = Settings.Secure.getString(
            appContext.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val target = ComponentName(appContext.packageName, AccessibilityService::class.java.name)
        return flat.split(':').any { token ->
            val comp = ComponentName.unflattenFromString(token.trim())
            comp != null && comp.packageName == target.packageName && comp.className == target.className
        }
    }
}
