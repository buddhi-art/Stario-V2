package com.stario.launcher.controlpanel.data

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.service.controls.ControlsProviderService
import androidx.core.content.ContextCompat
import com.stario.launcher.controlpanel.root.PersistentRootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import android.util.Log

private const val TAG = "DetailSheetsRepository"

data class WifiNetworkItem(
    val ssid: String,
    val signalPercent: Int,
    val secured: Boolean,
    val connected: Boolean
)

data class BluetoothDeviceItem(
    val name: String,
    val address: String,
    val connected: Boolean
)

data class AudioRouteItem(
    val id: String,
    val name: String,
    val typeLabel: String,
    val selected: Boolean,
    val routeInfo: MediaRoute2Info? = null
)

data class SmartHomeProviderItem(
    val label: String,
    val packageName: String,
    val componentName: ComponentName
)

class DetailSheetsRepository private constructor(private val appContext: Context) {

    private val wifiManager =
        appContext.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val bluetoothManager =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val audioManager =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    @Suppress("DEPRECATION")
    suspend fun loadWifiNetworks(connectedSsid: String?): List<WifiNetworkItem> = withContext(Dispatchers.IO) {
        val bySsid = LinkedHashMap<String, WifiNetworkItem>()

        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED && wifiManager != null
        ) {
            try {
                wifiManager.startScan()
                for (sr in wifiManager.scanResults) {
                    val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        sr.wifiSsid?.toString()?.trim('"')
                    } else {
                        sr.SSID
                    }
                    if (ssid.isNullOrBlank()) continue
                    val pct = WifiManager.calculateSignalLevel(sr.level, 100).coerceIn(0, 100)
                    val secured = sr.capabilities.contains("WPA", ignoreCase = true) ||
                        sr.capabilities.contains("WEP", ignoreCase = true) ||
                        sr.capabilities.contains("SAE", ignoreCase = true)
                    val existing = bySsid[ssid]
                    if (existing == null || pct > existing.signalPercent) {
                        bySsid[ssid] = WifiNetworkItem(
                            ssid = ssid,
                            signalPercent = pct,
                            secured = secured,
                            connected = ssid == connectedSsid
                        )
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "loadWifiNetworks: non-fatal failure", t)
            }
        }

        // Root scan fallback when Location permission is not granted or scanResults empty
        if (bySsid.isEmpty() && PersistentRootShell.state.value.isGranted) {
            val res = PersistentRootShell.exec("cmd wifi list-scan-results")
            for (line in res.stdout.drop(1)) {
                val trimmedLine = line.trim()
                if (trimmedLine.isBlank()) continue
                val parts = trimmedLine.split(Regex("\\s{2,}"))
                if (parts.size >= 5) {
                    val lastCol = parts.lastOrNull()?.trim().orEmpty()
                    val hasFlagsCol = lastCol.startsWith("[") && parts.size >= 6
                    val flags = if (hasFlagsCol) lastCol else ""
                    val ssidParts = if (hasFlagsCol) parts.subList(4, parts.size - 1) else parts.subList(4, parts.size)
                    val ssid = ssidParts.joinToString(" ").trim()
                    if (ssid.isBlank() || ssid == "<hidden>" || ssid == "<unknown ssid>" || ssid.startsWith("[")) {
                        continue
                    }
                    val rssiRaw = parts.getOrNull(2).orEmpty()
                    val rssi = Regex("-?\\d+").find(rssiRaw)?.value?.toIntOrNull() ?: -70
                    val pct = ((rssi + 100) * 2).coerceIn(10, 100)
                    val existing = bySsid[ssid]
                    if (existing == null || pct > existing.signalPercent) {
                        bySsid[ssid] = WifiNetworkItem(
                            ssid = ssid,
                            signalPercent = pct,
                            secured = flags.contains("WPA") || flags.contains("SAE") || flags.contains("WEP"),
                            connected = ssid == connectedSsid
                        )
                    }
                }
            }
        }

        if (!connectedSsid.isNullOrBlank() && !bySsid.containsKey(connectedSsid)) {
            bySsid[connectedSsid] = WifiNetworkItem(
                ssid = connectedSsid,
                signalPercent = 100,
                secured = true,
                connected = true
            )
        }

        bySsid.values.sortedWith(
            compareByDescending<WifiNetworkItem> { it.connected }
                .thenByDescending { it.signalPercent }
        ).take(12)
    }

    fun connectWifi(item: WifiNetworkItem) {
        if (PersistentRootShell.state.value.isGranted) {
            val safe = item.ssid.replace("'", "'\\''")
            if (!item.secured) {
                PersistentRootShell.execAsync(
                    "cmd wifi connect-network '$safe' open || am start -a android.settings.WIFI_SETTINGS"
                )
            } else {
                PersistentRootShell.execAsync(
                    "NET_ID=\$(cmd wifi list-networks | awk -v s=\"$safe\" '\$2==s {print \$1; exit}'); " +
                        "if [ -n \"\$NET_ID\" ]; then cmd wifi enable-network \"\$NET_ID\" && cmd wifi reconnect; " +
                        "else am start -a android.settings.WIFI_SETTINGS; fi"
                )
            }
        } else {
            openIntent(Intent(Settings.ACTION_WIFI_SETTINGS))
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun toggleBluetoothDeviceConnection(item: BluetoothDeviceItem): Boolean = withContext(Dispatchers.IO) {
        val adapter = bluetoothManager?.adapter ?: return@withContext false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return@withContext false
        }
        val device = try {
            adapter.bondedDevices?.firstOrNull { it.address == item.address }
        } catch (t: Throwable) {
            Log.w(TAG, "toggleBluetoothDeviceConnection: non-fatal failure", t)
            null
        } ?: return@withContext false

        val methodName = if (item.connected) "disconnect" else "connect"
        var invoked = false
        for (profile in listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)) {
            withTimeoutOrNull(500L) {
                suspendCancellableCoroutine<Unit> { cont ->
                    adapter.getProfileProxy(appContext, object : BluetoothProfile.ServiceListener {
                        override fun onServiceConnected(profileId: Int, proxy: BluetoothProfile?) {
                            if (proxy != null) {
                                try {
                                    val method = proxy.javaClass.getMethod(methodName, BluetoothDevice::class.java)
                                    val ok = (method.invoke(proxy, device) as? Boolean) == true
                                    if (ok) invoked = true
                                } catch (t: Throwable) {
                                    Log.w(TAG, "onServiceConnected: non-fatal failure", t)
                                }
                                adapter.closeProfileProxy(profileId, proxy)
                            }
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onServiceDisconnected(profileId: Int) {
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }, profile)
                }
            }
        }
        invoked
    }

    @SuppressLint("MissingPermission")
    suspend fun loadBluetoothDevices(): List<BluetoothDeviceItem> = withContext(Dispatchers.IO) {
        val adapter = bluetoothManager?.adapter ?: return@withContext emptyList()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return@withContext emptyList()
        }

        val connectedAddrs = HashSet<String>()
        val profiles = listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)
        for (profile in profiles) {
            withTimeoutOrNull(450L) {
                suspendCancellableCoroutine<Unit> { cont ->
                    adapter.getProfileProxy(appContext, object : BluetoothProfile.ServiceListener {
                        override fun onServiceConnected(profileId: Int, proxy: BluetoothProfile?) {
                            proxy?.connectedDevices?.forEach { dev ->
                                dev.address?.let { connectedAddrs.add(it) }
                            }
                            adapter.closeProfileProxy(profileId, proxy)
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onServiceDisconnected(profileId: Int) {
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }, profile)
                }
            }
        }

        val bonded: Set<BluetoothDevice> = try {
            adapter.bondedDevices ?: emptySet()
        } catch (_: SecurityException) {
            emptySet()
        }

        bonded.map { dev ->
            BluetoothDeviceItem(
                name = dev.name?.takeIf { it.isNotBlank() } ?: dev.address,
                address = dev.address,
                connected = dev.address in connectedAddrs
            )
        }.sortedWith(compareByDescending<BluetoothDeviceItem> { it.connected }.thenBy { it.name })
    }

    suspend fun loadAudioOutputRoutes(): List<AudioRouteItem> = withContext(Dispatchers.IO) {
        val list = mutableListOf<AudioRouteItem>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val mr2 = MediaRouter2.getInstance(appContext)
                val selectedIds = mr2.systemController.selectedRoutes.map { it.id }.toSet()
                val routes = mr2.routes
                for (route in routes) {
                    val label = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        when (route.type) {
                            MediaRoute2Info.TYPE_BUILTIN_SPEAKER -> "This phone"
                            MediaRoute2Info.TYPE_BLUETOOTH_A2DP -> "Bluetooth audio"
                            MediaRoute2Info.TYPE_WIRED_HEADSET,
                            MediaRoute2Info.TYPE_WIRED_HEADPHONES -> "Wired audio"
                            MediaRoute2Info.TYPE_REMOTE_TV,
                            MediaRoute2Info.TYPE_REMOTE_SPEAKER -> "Cast / Remote"
                            else -> "Audio device"
                        }
                    } else {
                        "Audio device"
                    }
                    list.add(
                        AudioRouteItem(
                            id = route.id,
                            name = route.name.toString(),
                            typeLabel = label,
                            selected = route.id in selectedIds,
                            routeInfo = route
                        )
                    )
                }
            } catch (t: Throwable) {
                Log.w(TAG, "loadAudioOutputRoutes: non-fatal failure", t)
            }
        }

        if (list.isEmpty() && audioManager != null) {
            val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            devices.distinctBy { "${it.type}:${it.productName}" }.forEach { dev ->
                val typeLabel = when (dev.type) {
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone speaker"
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired"
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_USB_DEVICE -> "USB Audio"
                    else -> "Output"
                }
                val displayName = dev.productName?.toString()?.takeIf { it.isNotBlank() } ?: typeLabel
                list.add(
                    AudioRouteItem(
                        id = "${dev.id}",
                        name = displayName,
                        typeLabel = typeLabel,
                        selected = dev.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    )
                )
            }
        }
        list.distinctBy { it.name }
    }

    fun selectAudioRoute(item: AudioRouteItem) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && item.routeInfo != null) {
            try {
                MediaRouter2.getInstance(appContext).transferTo(item.routeInfo)
                return
            } catch (t: Throwable) {
                Log.w(TAG, "selectAudioRoute: non-fatal failure", t)
            }
        }
        openIntent(Intent(Settings.ACTION_CAST_SETTINGS))
    }

    @Suppress("DEPRECATION")
    suspend fun loadSmartHomeProviders(): List<SmartHomeProviderItem> = withContext(Dispatchers.IO) {
        // ControlsProviderService (and its SERVICE_CONTROLS action) only exists from API 30.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return@withContext emptyList()
        }

        val intent = Intent(ControlsProviderService.SERVICE_CONTROLS)
        val services = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.packageManager.queryIntentServices(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
                )
            } else {
                appContext.packageManager.queryIntentServices(intent, 0)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "loadSmartHomeProviders: non-fatal failure", t)
            emptyList()
        }

        services.mapNotNull { ri ->
            val si = ri.serviceInfo ?: return@mapNotNull null
            val label = ri.loadLabel(appContext.packageManager)?.toString()?.takeIf { it.isNotBlank() }
                ?: si.packageName
            SmartHomeProviderItem(
                label = label,
                packageName = si.packageName,
                componentName = ComponentName(si.packageName, si.name)
            )
        }.distinctBy { it.packageName }
    }

    fun launchSmartHomeProvider(provider: SmartHomeProviderItem?) {
        val sysControls = Intent().apply {
            setClassName("com.android.systemui", "com.android.systemui.controls.ui.ControlsActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            appContext.startActivity(sysControls)
            return
        } catch (t: Throwable) {
            Log.w(TAG, "launchSmartHomeProvider: non-fatal failure", t)
        }
        if (provider != null) {
            val appIntent = appContext.packageManager.getLaunchIntentForPackage(provider.packageName)
            if (appIntent != null) {
                openIntent(appIntent)
            }
        }
    }

    fun openIntent(intent: Intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
        } catch (t: Throwable) {
            Log.w(TAG, "openIntent: non-fatal failure", t)
        }
    }

    companion object {
        @Volatile
        private var instance: DetailSheetsRepository? = null

        fun getInstance(context: Context): DetailSheetsRepository {
            return instance ?: synchronized(this) {
                instance ?: DetailSheetsRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
