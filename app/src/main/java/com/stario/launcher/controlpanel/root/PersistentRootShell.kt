package com.stario.launcher.controlpanel.root

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import com.stario.launcher.services.AccessibilityService
import com.stario.launcher.services.NotificationService
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.util.Log

private const val TAG = "PersistentRootShell"

/**
 * Persistent root shell manager backed by [com.topjohnwu.superuser.Shell].
 *
 * Uses a single persistent root shell session ([Shell.getShell]) across the app lifecycle
 * so control panel toggles execute in <50ms without spawning a new `su` process per tap.
 */
object PersistentRootShell {

    enum class Status {
        UNKNOWN,
        CHECKING,
        GRANTED,
        DENIED,
        UNAVAILABLE
    }

    enum class RebootMode {
        LOCK_SCREEN,
        POWER_OFF,
        REBOOT,
        RECOVERY,
        BOOTLOADER,
        RESTART_SYSTEMUI
    }

    data class RootShellState(
        val status: Status = Status.UNKNOWN,
        val provider: String = "Checking…",
        val seLinuxMode: String = "Unknown",
        val lastLatencyMs: Long = -1L,
        val uidSummary: String = ""
    ) {
        val isGranted: Boolean get() = status == Status.GRANTED
    }

    data class ShellResult(
        val success: Boolean,
        val exitCode: Int,
        val stdout: List<String>,
        val stderr: List<String>,
        val latencyMs: Long
    ) {
        val outputText: String get() = stdout.joinToString("\n").trim()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(RootShellState())
    val state: StateFlow<RootShellState> = _state.asStateFlow()

    @Volatile
    private var initialized = false

    fun warmUpAsync() {
        scope.launch {
            warmUp()
        }
    }

    suspend fun warmUp(): RootShellState = withContext(Dispatchers.IO) {
        _state.value = _state.value.copy(status = Status.CHECKING)
        val start = SystemClock.elapsedRealtime()
        val shell = try {
            Shell.getShell()
        } catch (t: Throwable) {
            val failed = RootShellState(
                status = Status.UNAVAILABLE,
                provider = "Unavailable",
                seLinuxMode = "Unknown",
                lastLatencyMs = SystemClock.elapsedRealtime() - start,
                uidSummary = t.message ?: "su not found"
            )
            _state.value = failed
            return@withContext failed
        }

        val elapsed = SystemClock.elapsedRealtime() - start
        if (!shell.isRoot) {
            val denied = RootShellState(
                status = Status.DENIED,
                provider = "Non-root shell",
                seLinuxMode = "Unknown",
                lastLatencyMs = elapsed,
                uidSummary = "uid!=0"
            )
            _state.value = denied
            return@withContext denied
        }

        initialized = true
        val probeStart = SystemClock.elapsedRealtime()
        val probe = Shell.cmd(
            "id -u",
            "if [ -d /data/adb/ksu ]; then echo PROVIDER=KernelSU; " +
                "elif [ -d /data/adb/ap ]; then echo PROVIDER=APatch; " +
                "elif command -v magisk >/dev/null 2>&1 || [ -d /data/adb/magisk ]; then echo PROVIDER=Magisk; " +
                "else echo PROVIDER=su; fi",
            "echo SELINUX=$(getenforce 2>/dev/null || echo Unknown)"
        ).exec()
        val probeLatency = SystemClock.elapsedRealtime() - probeStart

        var uid = "0"
        var provider = "Root (su)"
        var seLinux = "Unknown"
        probe.out.forEach { line ->
            val trimmed = line.trim()
            when {
                trimmed == "0" -> uid = "uid=0(root)"
                trimmed.startsWith("PROVIDER=") -> provider = trimmed.removePrefix("PROVIDER=")
                trimmed.startsWith("SELINUX=") -> seLinux = trimmed.removePrefix("SELINUX=")
            }
        }

        val granted = RootShellState(
            status = Status.GRANTED,
            provider = provider,
            seLinuxMode = seLinux,
            lastLatencyMs = probeLatency,
            uidSummary = uid
        )
        _state.value = granted
        granted
    }

    suspend fun reverify(): RootShellState = withContext(Dispatchers.IO) {
        try {
            val cached = Shell.getCachedShell()
            if (cached != null && !cached.isRoot) {
                cached.close()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "reverify: non-fatal failure", t)
        }
        warmUp()
    }

    suspend fun exec(vararg commands: String): ShellResult = withContext(Dispatchers.IO) {
        val start = SystemClock.elapsedRealtime()
        val shell = try {
            Shell.getShell()
        } catch (t: Throwable) {
            return@withContext ShellResult(
                success = false,
                exitCode = -1,
                stdout = emptyList(),
                stderr = listOf(t.message ?: "Shell unavailable"),
                latencyMs = SystemClock.elapsedRealtime() - start
            )
        }

        if (!shell.isRoot) {
            return@withContext ShellResult(
                success = false,
                exitCode = -1,
                stdout = emptyList(),
                stderr = listOf("Root permission not granted"),
                latencyMs = SystemClock.elapsedRealtime() - start
            )
        }

        val result = Shell.cmd(*commands).exec()
        val latency = SystemClock.elapsedRealtime() - start
        if (_state.value.status == Status.GRANTED) {
            _state.value = _state.value.copy(lastLatencyMs = latency)
        }
        ShellResult(
            success = result.isSuccess,
            exitCode = result.code,
            stdout = result.out,
            stderr = result.err,
            latencyMs = latency
        )
    }

    fun execAsync(vararg commands: String, onComplete: ((ShellResult) -> Unit)? = null) {
        scope.launch {
            val res = exec(*commands)
            if (onComplete != null) {
                withContext(Dispatchers.Main) {
                    onComplete(res)
                }
            }
        }
    }

    // ── Fast System & Toggle Commands ──────────────────────────────────────────

    fun setWifiEnabled(enabled: Boolean, onComplete: ((ShellResult) -> Unit)? = null) {
        val cmd = if (enabled) {
            "cmd wifi set-wifi-enabled enabled || svc wifi enable"
        } else {
            "cmd wifi set-wifi-enabled disabled || svc wifi disable"
        }
        execAsync(cmd, onComplete = onComplete)
    }

    fun setMobileDataEnabled(enabled: Boolean, onComplete: ((ShellResult) -> Unit)? = null) {
        val cmd = if (enabled) "svc data enable || cmd phone data enable" else "svc data disable || cmd phone data disable"
        execAsync(cmd, onComplete = onComplete)
    }

    fun setBluetoothEnabled(enabled: Boolean, onComplete: ((ShellResult) -> Unit)? = null) {
        val cmd = if (enabled) {
            "svc bluetooth enable || cmd bluetooth_manager enable"
        } else {
            "svc bluetooth disable || cmd bluetooth_manager disable"
        }
        execAsync(cmd, onComplete = onComplete)
    }

    fun setAirplaneModeEnabled(enabled: Boolean, onComplete: ((ShellResult) -> Unit)? = null) {
        val cmd = "cmd connectivity airplane-mode ${if (enabled) "enable" else "disable"} " +
            "|| (settings put global airplane_mode_on ${if (enabled) 1 else 0} " +
            "&& am broadcast -a android.intent.action.AIRPLANE_MODE --ez state $enabled)"
        execAsync(cmd, onComplete = onComplete)
    }

    fun setNfcEnabled(enabled: Boolean, onComplete: ((ShellResult) -> Unit)? = null) {
        execAsync(if (enabled) "svc nfc enable" else "svc nfc disable", onComplete = onComplete)
    }

    fun setLocationEnabled(enabled: Boolean, onComplete: ((ShellResult) -> Unit)? = null) {
        execAsync("settings put secure location_mode ${if (enabled) 3 else 0}", onComplete = onComplete)
    }

    fun setDarkModeEnabled(enabled: Boolean, onComplete: ((ShellResult) -> Unit)? = null) {
        execAsync("cmd uimode night ${if (enabled) "yes" else "no"}", onComplete = onComplete)
    }

    fun setBatterySaverEnabled(enabled: Boolean, onComplete: ((ShellResult) -> Unit)? = null) {
        val v = if (enabled) 1 else 0
        execAsync("cmd power set-mode $v || settings put global low_power $v", onComplete = onComplete)
    }

    fun setAutoRotateEnabled(enabled: Boolean, onComplete: ((ShellResult) -> Unit)? = null) {
        execAsync("settings put system accelerometer_rotation ${if (enabled) 1 else 0}", onComplete = onComplete)
    }

    fun setExtraDimEnabled(enabled: Boolean, intensityPercent: Int? = null, onComplete: ((ShellResult) -> Unit)? = null) {
        val cmds = buildList {
            add("settings put secure reduce_bright_colors_activated ${if (enabled) 1 else 0}")
            if (intensityPercent != null) {
                val clamped = intensityPercent.coerceIn(0, 100)
                add("settings put secure reduce_bright_colors_level $clamped")
            }
        }.toTypedArray()
        execAsync(*cmds, onComplete = onComplete)
    }

    fun setPrivateNotificationsAllowed(allow: Boolean, onComplete: ((ShellResult) -> Unit)? = null) {
        execAsync("settings put secure lock_screen_allow_private_notifications ${if (allow) 1 else 0}", onComplete = onComplete)
    }

    fun setColorInversionEnabled(enabled: Boolean, onComplete: ((ShellResult) -> Unit)? = null) {
        execAsync("settings put secure accessibility_display_inversion_enabled ${if (enabled) 1 else 0}", onComplete = onComplete)
    }

    fun setAdbWirelessEnabled(enabled: Boolean, onComplete: ((ShellResult) -> Unit)? = null) {
        val cmd = if (enabled) {
            "settings put global adb_wifi_enabled 1 || (setprop service.adb.tcp.port 5555 && stop adbd && start adbd)"
        } else {
            "settings put global adb_wifi_enabled 0 || (setprop service.adb.tcp.port -1 && stop adbd && start adbd)"
        }
        execAsync(cmd, onComplete = onComplete)
    }

    fun setUsbTetheringEnabled(enabled: Boolean, onComplete: ((ShellResult) -> Unit)? = null) {
        execAsync("svc usb setFunctions ${if (enabled) "rndis" else "none"}", onComplete = onComplete)
    }

    fun setScreenBrightness(brightness: Int, floatValue: Float? = null, onComplete: ((ShellResult) -> Unit)? = null) {
        val clamped = brightness.coerceIn(1, 255)
        val cmds = buildList {
            add("settings put system screen_brightness_mode 0")
            add("settings put system screen_brightness $clamped")
            if (floatValue != null) {
                val clampedFloat = floatValue.coerceIn(0.01f, 1.0f)
                add("settings put system screen_brightness_float $clampedFloat")
            }
        }.toTypedArray()
        execAsync(*cmds, onComplete = onComplete)
    }

    fun reboot(mode: RebootMode, onComplete: ((ShellResult) -> Unit)? = null) {
        val cmd = when (mode) {
            RebootMode.LOCK_SCREEN -> "input keyevent 223 || input keyevent 26"
            RebootMode.POWER_OFF -> "svc power shutdown || reboot -p"
            RebootMode.REBOOT -> "svc power reboot || reboot"
            RebootMode.RECOVERY -> "svc power reboot recovery || reboot recovery"
            RebootMode.BOOTLOADER -> "svc power reboot bootloader || reboot bootloader"
            RebootMode.RESTART_SYSTEMUI -> "pkill -f com.android.systemui || killall com.android.systemui"
        }
        execAsync(cmd, onComplete = onComplete)
    }

    // ── Permission Auto-Grant via Root ─────────────────────────────────────────

    suspend fun grantAllControlPanelPermissions(context: Context): ShellResult {
        val pkg = context.packageName
        val notifListener = ComponentName(pkg, NotificationService::class.java.name).flattenToString()
        val a11yService = ComponentName(pkg, AccessibilityService::class.java.name).flattenToString()
        val cmds = buildList {
            add("appops set $pkg SYSTEM_ALERT_WINDOW allow")
            add("appops set $pkg WRITE_SETTINGS allow")
            add("cmd notification allow_listener $notifListener")
            add("cmd notification allow_dnd $pkg")
            add("pm grant $pkg android.permission.CAMERA 2>/dev/null || true")
            add("pm grant $pkg android.permission.ACCESS_FINE_LOCATION 2>/dev/null || true")
            add("pm grant $pkg android.permission.ACCESS_COARSE_LOCATION 2>/dev/null || true")
            add("pm grant $pkg android.permission.POST_NOTIFICATIONS 2>/dev/null || true")
            add("pm grant $pkg android.permission.BLUETOOTH_CONNECT 2>/dev/null || true")
            add("pm grant $pkg android.permission.BLUETOOTH_SCAN 2>/dev/null || true")
            add(
                "CUR=\$(settings get secure enabled_accessibility_services); " +
                    "if [ -z \"\$CUR\" ] || [ \"\$CUR\" = \"null\" ]; then " +
                    "settings put secure enabled_accessibility_services $a11yService; " +
                    "elif ! echo \"\$CUR\" | grep -q \"$a11yService\"; then " +
                    "settings put secure enabled_accessibility_services \"\$CUR:$a11yService\"; fi; " +
                    "settings put secure accessibility_enabled 1"
            )
        }.toTypedArray()
        return exec(*cmds)
    }

    suspend fun grantOverlayPermission(context: Context): ShellResult =
        exec("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")

    suspend fun grantWriteSettingsPermission(context: Context): ShellResult =
        exec("appops set ${context.packageName} WRITE_SETTINGS allow")

    suspend fun grantNotificationListener(context: Context): ShellResult {
        val comp = ComponentName(context.packageName, NotificationService::class.java.name).flattenToString()
        return exec("cmd notification allow_listener $comp")
    }

    suspend fun grantDndPolicyAccess(context: Context): ShellResult =
        exec("cmd notification allow_dnd ${context.packageName}")

    suspend fun grantAccessibilityService(context: Context): ShellResult {
        val comp = ComponentName(context.packageName, AccessibilityService::class.java.name).flattenToString()
        return exec(
            "CUR=\$(settings get secure enabled_accessibility_services); " +
                "if [ -z \"\$CUR\" ] || [ \"\$CUR\" = \"null\" ]; then " +
                "settings put secure enabled_accessibility_services $comp; " +
                "elif ! echo \"\$CUR\" | grep -q \"$comp\"; then " +
                "settings put secure enabled_accessibility_services \"\$CUR:$comp\"; fi; " +
                "settings put secure accessibility_enabled 1"
        )
    }

    suspend fun grantRuntimePermissions(context: Context): ShellResult {
        val pkg = context.packageName
        return exec(
            "pm grant $pkg android.permission.CAMERA 2>/dev/null || true",
            "pm grant $pkg android.permission.ACCESS_FINE_LOCATION 2>/dev/null || true",
            "pm grant $pkg android.permission.ACCESS_COARSE_LOCATION 2>/dev/null || true",
            "pm grant $pkg android.permission.POST_NOTIFICATIONS 2>/dev/null || true",
            "pm grant $pkg android.permission.BLUETOOTH_CONNECT 2>/dev/null || true",
            "pm grant $pkg android.permission.BLUETOOTH_SCAN 2>/dev/null || true"
        )
    }
}
