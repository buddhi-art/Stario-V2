package com.stario.launcher.controlpanel.ui.sheets

import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeveloperMode
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.RingVolume
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiLock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stario.launcher.controlpanel.data.AudioRouteItem
import com.stario.launcher.controlpanel.data.BluetoothDeviceItem
import com.stario.launcher.controlpanel.data.ControlPanelConfig
import com.stario.launcher.controlpanel.data.ControlPanelDataStore
import com.stario.launcher.controlpanel.data.DetailSheetsRepository
import com.stario.launcher.controlpanel.data.QuickTileId
import com.stario.launcher.controlpanel.data.SmartHomeProviderItem
import com.stario.launcher.controlpanel.data.SystemControlStateRepository
import com.stario.launcher.controlpanel.data.WifiNetworkItem
import com.stario.launcher.controlpanel.model.ControlPanelUiState
import com.stario.launcher.controlpanel.model.SoundMode
import com.stario.launcher.controlpanel.root.PersistentRootShell
import com.stario.launcher.controlpanel.ui.theme.LocalOneUi9Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

sealed interface ControlPanelSheetType {
    data object None : ControlPanelSheetType
    data object Wifi : ControlPanelSheetType
    data object Bluetooth : ControlPanelSheetType
    data object VolumeStreams : ControlPanelSheetType
    data object MediaOutput : ControlPanelSheetType
    data object PowerMenu : ControlPanelSheetType
    data object TorchLevel : ControlPanelSheetType
    data object PrivacySettings : ControlPanelSheetType
    data object SmartView : ControlPanelSheetType
    data object NearbyDevices : ControlPanelSheetType
    data object SmartThings : ControlPanelSheetType
    data object EditMode : ControlPanelSheetType
}

@Composable
fun InlineDetailSheetOverlay(
    sheetType: ControlPanelSheetType,
    uiState: ControlPanelUiState,
    onClose: () -> Unit,
    onDismissPanel: () -> Unit
) {
    val visible = sheetType !is ControlPanelSheetType.None && sheetType !is ControlPanelSheetType.EditMode
    val palette = LocalOneUi9Palette.current

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        ) { fullHeight -> fullHeight / 10 },
        exit = slideOutVertically(
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium
            )
        ) { fullHeight -> fullHeight / 10 }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.scrimColor)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClose
                )
                .padding(horizontal = 20.dp, vertical = 32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(palette.cardFillElevated)
                    .border(1.dp, palette.borderColor, RoundedCornerShape(28.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (sheetType) {
                    ControlPanelSheetType.Wifi -> WifiDetailSheet(uiState, onClose, onDismissPanel)
                    ControlPanelSheetType.Bluetooth -> BluetoothDetailSheet(uiState, onClose, onDismissPanel)
                    ControlPanelSheetType.VolumeStreams -> VolumeStreamsDetailSheet(onClose)
                    ControlPanelSheetType.MediaOutput -> MediaOutputDetailSheet(onClose, onDismissPanel)
                    ControlPanelSheetType.PowerMenu -> PowerMenuDetailSheet(onClose, onDismissPanel)
                    ControlPanelSheetType.TorchLevel -> TorchLevelDetailSheet(uiState, onClose)
                    ControlPanelSheetType.PrivacySettings -> PrivacyDisplayDetailSheet(onClose)
                    ControlPanelSheetType.SmartView -> SmartViewDetailSheet(onClose, onDismissPanel)
                    ControlPanelSheetType.NearbyDevices -> NearbyDevicesDetailSheet(onClose, onDismissPanel)
                    ControlPanelSheetType.SmartThings -> SmartThingsDetailSheet(onClose, onDismissPanel)
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun SheetHeader(
    title: String,
    subtitle: String? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    onClose: () -> Unit
) {
    val palette = LocalOneUi9Palette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = palette.primaryTextOnGlass,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = palette.secondaryTextOnGlass,
                    fontSize = 12.sp
                )
            }
        }
        if (trailingAction != null) {
            trailingAction()
            Spacer(modifier = Modifier.width(6.dp))
        }
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(palette.iconWellInactive)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Close",
                tint = palette.primaryTextOnGlass,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun SheetFooterButton(
    label: String,
    onClick: () -> Unit
) {
    val palette = LocalOneUi9Palette.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(50))
            .background(palette.iconWellInactive)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = palette.primaryTextOnGlass,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun ColumnScope.WifiDetailSheet(
    uiState: ControlPanelUiState,
    onClose: () -> Unit,
    onDismissPanel: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalOneUi9Palette.current
    val stateRepo = remember { SystemControlStateRepository.getInstance(context) }
    val detailRepo = remember { DetailSheetsRepository.getInstance(context) }
    var networks by remember { mutableStateOf<List<WifiNetworkItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(uiState.wifiEnabled, uiState.wifiSsid) {
        loading = true
        networks = if (uiState.wifiEnabled) {
            detailRepo.loadWifiNetworks(uiState.wifiSsid)
        } else {
            emptyList()
        }
        loading = false
    }

    SheetHeader(
        title = "Wi-Fi",
        subtitle = uiState.wifiSsid ?: if (uiState.wifiEnabled) "Scanning networks…" else "Off",
        trailingAction = {
            Switch(
                checked = uiState.wifiEnabled,
                onCheckedChange = { stateRepo.toggleWifi() },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = palette.activeGlyph,
                    checkedTrackColor = palette.activeSurface
                )
            )
        },
        onClose = onClose
    )

    if (loading) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = palette.activeSurface, modifier = Modifier.size(28.dp))
        }
    } else if (!uiState.wifiEnabled) {
        Text(
            text = "Turn on Wi-Fi to view nearby networks.",
            color = palette.secondaryTextOnGlass,
            fontSize = 13.sp,
            modifier = Modifier.padding(vertical = 12.dp)
        )
    } else if (networks.isEmpty()) {
        Text(
            text = "No nearby Wi-Fi networks returned. Tap More settings to manage saved networks.",
            color = palette.secondaryTextOnGlass,
            fontSize = 13.sp,
            modifier = Modifier.padding(vertical = 12.dp)
        )
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(networks, key = { it.ssid }) { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (item.connected) palette.cardFillSelected else palette.iconWellInactive)
                        .clickable {
                            detailRepo.connectWifi(item)
                            onClose()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (item.secured) Icons.Rounded.WifiLock else Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = palette.primaryTextOnGlass,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.ssid,
                            color = palette.primaryTextOnGlass,
                            fontSize = 14.sp,
                            fontWeight = if (item.connected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (item.connected) "Connected" else "${item.signalPercent}% signal",
                            color = palette.secondaryTextOnGlass,
                            fontSize = 11.sp
                        )
                    }
                    if (item.connected) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Connected",
                            tint = palette.activeSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }

    SheetFooterButton("More Wi-Fi settings") {
        onDismissPanel()
        detailRepo.openIntent(Intent(Settings.ACTION_WIFI_SETTINGS))
    }
}

@Composable
private fun ColumnScope.BluetoothDetailSheet(
    uiState: ControlPanelUiState,
    onClose: () -> Unit,
    onDismissPanel: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalOneUi9Palette.current
    val stateRepo = remember { SystemControlStateRepository.getInstance(context) }
    val detailRepo = remember { DetailSheetsRepository.getInstance(context) }
    var devices by remember { mutableStateOf<List<BluetoothDeviceItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(uiState.bluetoothEnabled, uiState.bluetoothDeviceName) {
        loading = true
        devices = if (uiState.bluetoothEnabled) {
            detailRepo.loadBluetoothDevices()
        } else {
            emptyList()
        }
        loading = false
    }

    SheetHeader(
        title = "Bluetooth",
        subtitle = uiState.bluetoothDeviceName ?: if (uiState.bluetoothEnabled) "Paired devices" else "Off",
        trailingAction = {
            Switch(
                checked = uiState.bluetoothEnabled,
                onCheckedChange = { stateRepo.toggleBluetooth() },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = palette.activeGlyph,
                    checkedTrackColor = palette.activeSurface
                )
            )
        },
        onClose = onClose
    )

    if (loading) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(100.dp),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = palette.activeSurface, modifier = Modifier.size(28.dp))
        }
    } else if (!uiState.bluetoothEnabled) {
        Text(
            text = "Turn on Bluetooth to connect to paired audio and accessories.",
            color = palette.secondaryTextOnGlass,
            fontSize = 13.sp,
            modifier = Modifier.padding(vertical = 12.dp)
        )
    } else if (devices.isEmpty()) {
        Text(
            text = "No paired Bluetooth devices found.",
            color = palette.secondaryTextOnGlass,
            fontSize = 13.sp,
            modifier = Modifier.padding(vertical = 12.dp)
        )
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(devices, key = { it.address }) { dev ->
                val scope = rememberCoroutineScope()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (dev.connected) palette.cardFillSelected else palette.iconWellInactive)
                        .clickable {
                            scope.launch {
                                val ok = detailRepo.toggleBluetoothDeviceConnection(dev)
                                if (ok) {
                                    delay(350L)
                                    devices = detailRepo.loadBluetoothDevices()
                                    stateRepo.acquireObserver()
                                    stateRepo.releaseObserver()
                                } else {
                                    onDismissPanel()
                                    detailRepo.openIntent(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                                }
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (dev.connected) Icons.Rounded.BluetoothConnected else Icons.Rounded.Bluetooth,
                        contentDescription = null,
                        tint = palette.primaryTextOnGlass,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = dev.name,
                            color = palette.primaryTextOnGlass,
                            fontSize = 14.sp,
                            fontWeight = if (dev.connected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (dev.connected) "Connected" else "Paired",
                            color = palette.secondaryTextOnGlass,
                            fontSize = 11.sp
                        )
                    }
                    if (dev.connected) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Connected",
                            tint = palette.activeSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }

    SheetFooterButton("Bluetooth settings") {
        onDismissPanel()
        detailRepo.openIntent(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }
}

@Composable
private fun ColumnScope.VolumeStreamsDetailSheet(onClose: () -> Unit) {
    val context = LocalContext.current
    val stateRepo = remember { SystemControlStateRepository.getInstance(context) }
    val streams by stateRepo.volumeStreams.collectAsState()

    SheetHeader(title = "Volume streams", subtitle = "Adjust individual audio channels", onClose = onClose)

    StreamSliderRow(
        label = "Media",
        icon = Icons.Rounded.MusicNote,
        current = streams.music,
        max = streams.musicMax,
        onChange = { stateRepo.setStreamVolume(AudioManager.STREAM_MUSIC, it) }
    )
    StreamSliderRow(
        label = "Ringtone",
        icon = Icons.Rounded.RingVolume,
        current = streams.ring,
        max = streams.ringMax,
        onChange = { stateRepo.setStreamVolume(AudioManager.STREAM_RING, it) }
    )
    StreamSliderRow(
        label = "Notifications",
        icon = Icons.Rounded.Notifications,
        current = streams.notification,
        max = streams.notificationMax,
        onChange = { stateRepo.setStreamVolume(AudioManager.STREAM_NOTIFICATION, it) }
    )
    StreamSliderRow(
        label = "Alarm",
        icon = Icons.Rounded.Alarm,
        current = streams.alarm,
        max = streams.alarmMax,
        onChange = { stateRepo.setStreamVolume(AudioManager.STREAM_ALARM, it) }
    )
    StreamSliderRow(
        label = "In-call",
        icon = Icons.Rounded.Call,
        current = streams.voiceCall,
        max = streams.voiceCallMax,
        onChange = { stateRepo.setStreamVolume(AudioManager.STREAM_VOICE_CALL, it) }
    )
    val uiState by stateRepo.uiState.collectAsState()
    val palette = LocalOneUi9Palette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val modes = listOf(
            SoundMode.SOUND to "Sound",
            SoundMode.VIBRATE to "Vibrate",
            SoundMode.MUTE to "Mute"
        )
        modes.forEach { (mode, label) ->
            val selected = uiState.soundMode == mode
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) palette.activeSurface else palette.iconWellInactive)
                    .clickable {
                        stateRepo.setSoundMode(mode)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (selected) palette.activeGlyph else palette.primaryTextOnGlass,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun StreamSliderRow(
    label: String,
    icon: ImageVector,
    current: Int,
    max: Int,
    onChange: (Int) -> Unit
) {
    val palette = LocalOneUi9Palette.current
    val safeMax = max.coerceAtLeast(1)
    var pos by remember(current, safeMax) { mutableFloatStateOf(current.toFloat() / safeMax) }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = palette.primaryTextOnGlass,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = label, color = palette.primaryTextOnGlass, fontSize = 13.sp)
            }
            Text(
                text = "${(pos * 100).roundToInt()}%",
                color = palette.secondaryTextOnGlass,
                fontSize = 12.sp
            )
        }
        Slider(
            value = pos,
            onValueChange = { next ->
                pos = next
                onChange((next * safeMax).roundToInt().coerceIn(0, safeMax))
            },
            colors = SliderDefaults.colors(
                thumbColor = palette.activeSurface,
                activeTrackColor = palette.activeSurface,
                inactiveTrackColor = palette.iconWellInactive
            )
        )
    }
}

@Composable
private fun ColumnScope.MediaOutputDetailSheet(
    onClose: () -> Unit,
    onDismissPanel: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalOneUi9Palette.current
    val detailRepo = remember { DetailSheetsRepository.getInstance(context) }
    var routes by remember { mutableStateOf<List<AudioRouteItem>>(emptyList()) }

    LaunchedEffect(Unit) {
        routes = detailRepo.loadAudioOutputRoutes()
    }

    SheetHeader(title = "Media output", subtitle = "Audio & Cast routes", onClose = onClose)

    if (routes.isEmpty()) {
        Text(
            text = "Phone speaker active. Connect Bluetooth audio or a Cast receiver to switch output.",
            color = palette.secondaryTextOnGlass,
            fontSize = 13.sp,
            modifier = Modifier.padding(vertical = 8.dp)
        )
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(routes, key = { it.id }) { route ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (route.selected) palette.cardFillSelected else palette.iconWellInactive)
                        .clickable {
                            detailRepo.selectAudioRoute(route)
                            onClose()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speaker,
                        contentDescription = null,
                        tint = palette.primaryTextOnGlass,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = route.name,
                            color = palette.primaryTextOnGlass,
                            fontSize = 14.sp,
                            fontWeight = if (route.selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                        Text(
                            text = route.typeLabel,
                            color = palette.secondaryTextOnGlass,
                            fontSize = 11.sp
                        )
                    }
                    if (route.selected) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Selected",
                            tint = palette.activeSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }

    SheetFooterButton("Cast & audio settings") {
        onDismissPanel()
        detailRepo.openIntent(Intent(Settings.ACTION_CAST_SETTINGS))
    }
}

@Composable
private fun ColumnScope.PowerMenuDetailSheet(
    onClose: () -> Unit,
    onDismissPanel: () -> Unit
) {
    val palette = LocalOneUi9Palette.current
    val rootState by PersistentRootShell.state.collectAsState()
    var armedMode by remember { mutableStateOf<PersistentRootShell.RebootMode?>(null) }

    LaunchedEffect(armedMode) {
        if (armedMode != null) {
            delay(3000L)
            armedMode = null
        }
    }

    SheetHeader(
        title = "Power options",
        subtitle = if (rootState.isGranted) {
            "Tap destructive actions twice to confirm"
        } else {
            "Root access required for reboot actions"
        },
        onClose = onClose
    )

    val items = listOf(
        Triple(PersistentRootShell.RebootMode.POWER_OFF, "Power off", Icons.Rounded.PowerSettingsNew),
        Triple(PersistentRootShell.RebootMode.REBOOT, "Restart", Icons.Rounded.RestartAlt),
        Triple(PersistentRootShell.RebootMode.RECOVERY, "Recovery", Icons.Rounded.Build),
        Triple(PersistentRootShell.RebootMode.BOOTLOADER, "Bootloader", Icons.Rounded.DeveloperMode),
        Triple(PersistentRootShell.RebootMode.RESTART_SYSTEMUI, "Restart SystemUI", Icons.Rounded.Refresh),
        Triple(PersistentRootShell.RebootMode.LOCK_SCREEN, "Lock screen", Icons.Rounded.Lock)
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (rowIdx in items.indices step 2) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (col in 0..1) {
                    val item = items.getOrNull(rowIdx + col)
                    if (item != null) {
                        val (mode, label, icon) = item
                        val isArmed = armedMode == mode
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(
                                    if (isArmed) Color(0xFFDC2626)
                                    else palette.iconWellInactive
                                )
                                .clickable {
                                    if (mode == PersistentRootShell.RebootMode.LOCK_SCREEN) {
                                        onDismissPanel()
                                        PersistentRootShell.reboot(mode)
                                    } else if (armedMode == mode) {
                                        armedMode = null
                                        onDismissPanel()
                                        PersistentRootShell.reboot(mode)
                                    } else {
                                        armedMode = mode
                                    }
                                }
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = label,
                                tint = palette.primaryTextOnGlass,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isArmed) "Tap to confirm" else label,
                                color = palette.primaryTextOnGlass,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.TorchLevelDetailSheet(
    uiState: ControlPanelUiState,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalOneUi9Palette.current
    val stateRepo = remember { SystemControlStateRepository.getInstance(context) }
    val strength by stateRepo.torchStrengthLevel.collectAsState()
    val maxStrength by stateRepo.torchMaxStrengthLevel.collectAsState()
    val isTorchOn = uiState.tiles.firstOrNull { it.id == QuickTileId.FLASHLIGHT }?.active == true

    SheetHeader(
        title = "Flashlight",
        subtitle = if (maxStrength > 1) "Level $strength of $maxStrength" else if (isTorchOn) "On" else "Off",
        trailingAction = {
            Switch(
                checked = isTorchOn,
                onCheckedChange = { stateRepo.toggleTile(QuickTileId.FLASHLIGHT) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = palette.activeGlyph,
                    checkedTrackColor = palette.activeSurface
                )
            )
        },
        onClose = onClose
    )

    if (maxStrength > 1) {
        var sliderLevel by remember(strength) { mutableIntStateOf(strength) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.FlashlightOn,
                contentDescription = null,
                tint = palette.primaryTextOnGlass,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Slider(
                value = sliderLevel.toFloat(),
                onValueChange = {
                    val lvl = it.roundToInt().coerceIn(1, maxStrength)
                    sliderLevel = lvl
                    stateRepo.setTorchStrength(lvl)
                },
                valueRange = 1f..maxStrength.toFloat(),
                steps = (maxStrength - 2).coerceAtLeast(0),
                modifier = Modifier.weight(1f),
                colors = SliderDefaults.colors(
                    thumbColor = palette.activeSurface,
                    activeTrackColor = palette.activeSurface,
                    inactiveTrackColor = palette.iconWellInactive
                )
            )
        }
    } else {
        Text(
            text = "Multi-level torch brightness requires Android 13+ camera flash strength support.",
            color = palette.secondaryTextOnGlass,
            fontSize = 13.sp
        )
    }
}

@Composable
private fun ColumnScope.PrivacyDisplayDetailSheet(onClose: () -> Unit) {
    val context = LocalContext.current
    val palette = LocalOneUi9Palette.current
    val scope = rememberCoroutineScope()
    val dataStore = remember { ControlPanelDataStore.getInstance(context) }
    val stateRepo = remember { SystemControlStateRepository.getInstance(context) }
    val config by dataStore.configFlow.collectAsState(initial = ControlPanelConfig())
    var intensity by remember(config.extraDimIntensity) { mutableFloatStateOf(config.extraDimIntensity.toFloat()) }

    SheetHeader(
        title = "Privacy display",
        subtitle = "Extra dim & lockscreen redaction",
        onClose = onClose
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.PrivacyTip,
                contentDescription = null,
                tint = palette.primaryTextOnGlass,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("Dimming intensity", color = palette.primaryTextOnGlass, fontSize = 14.sp)
        }
        Text("${intensity.roundToInt()}%", color = palette.secondaryTextOnGlass, fontSize = 13.sp)
    }

    Slider(
        value = intensity,
        onValueChange = { intensity = it },
        onValueChangeFinished = {
            val pct = intensity.roundToInt().coerceIn(10, 95)
            scope.launch {
                dataStore.setExtraDimIntensity(pct)
                if (PersistentRootShell.state.value.isGranted) {
                    PersistentRootShell.setExtraDimEnabled(
                        enabled = stateRepo.uiState.value.privacyDisplayEnabled,
                        intensityPercent = pct
                    )
                }
            }
        },
        valueRange = 10f..95f,
        colors = SliderDefaults.colors(
            thumbColor = palette.activeSurface,
            activeTrackColor = palette.activeSurface,
            inactiveTrackColor = palette.iconWellInactive
        )
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Hide sensitive lockscreen notifications",
                color = palette.primaryTextOnGlass,
                fontSize = 14.sp
            )
            Text(
                text = "Sets lock_screen_allow_private_notifications = 0 when active",
                color = palette.secondaryTextOnGlass,
                fontSize = 11.sp
            )
        }
        Switch(
            checked = config.redactLockscreenNotificationsWithPrivacy,
            onCheckedChange = { checked ->
                scope.launch {
                    dataStore.update { it.copy(redactLockscreenNotificationsWithPrivacy = checked) }
                }
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.activeGlyph,
                checkedTrackColor = palette.activeSurface
            )
        )
    }
}

@Composable
private fun ColumnScope.SmartViewDetailSheet(
    onClose: () -> Unit,
    onDismissPanel: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalOneUi9Palette.current
    val detailRepo = remember { DetailSheetsRepository.getInstance(context) }
    var routes by remember { mutableStateOf<List<AudioRouteItem>>(emptyList()) }

    LaunchedEffect(Unit) {
        routes = detailRepo.loadAudioOutputRoutes().filter {
            it.typeLabel.contains("Cast", ignoreCase = true) || !it.selected
        }
    }

    SheetHeader(title = "Smart View", subtitle = "Mirror screen & wireless display", onClose = onClose)

    if (routes.isEmpty()) {
        Text(
            text = "No active wireless displays discovered yet. Open Cast settings to scan.",
            color = palette.secondaryTextOnGlass,
            fontSize = 13.sp,
            modifier = Modifier.padding(vertical = 8.dp)
        )
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 200.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(routes, key = { it.id }) { route ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.iconWellInactive)
                        .clickable {
                            detailRepo.selectAudioRoute(route)
                            onClose()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Cast,
                        contentDescription = null,
                        tint = palette.primaryTextOnGlass,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(route.name, color = palette.primaryTextOnGlass, fontSize = 14.sp)
                        Text(route.typeLabel, color = palette.secondaryTextOnGlass, fontSize = 11.sp)
                    }
                }
            }
        }
    }

    SheetFooterButton("Open Cast / Wireless Display") {
        onDismissPanel()
        detailRepo.openIntent(Intent(Settings.ACTION_CAST_SETTINGS))
    }
}

@Composable
private fun ColumnScope.NearbyDevicesDetailSheet(
    onClose: () -> Unit,
    onDismissPanel: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalOneUi9Palette.current
    val detailRepo = remember { DetailSheetsRepository.getInstance(context) }
    val stateRepo = remember { SystemControlStateRepository.getInstance(context) }
    var devices by remember { mutableStateOf<List<BluetoothDeviceItem>>(emptyList()) }

    LaunchedEffect(Unit) {
        devices = detailRepo.loadBluetoothDevices()
    }

    SheetHeader(title = "Nearby devices", subtitle = "Quick Share & Bluetooth discovery", onClose = onClose)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(palette.iconWellInactive)
            .clickable {
                onDismissPanel()
                stateRepo.openNearbyDevices()
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Share,
            contentDescription = null,
            tint = palette.primaryTextOnGlass,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("Quick Share", color = palette.primaryTextOnGlass, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text("Manage visibility & share with nearby devices", color = palette.secondaryTextOnGlass, fontSize = 11.sp)
        }
    }

    if (devices.isNotEmpty()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 180.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(devices, key = { it.address }) { dev ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.iconWellInactive)
                        .clickable {
                            onDismissPanel()
                            detailRepo.openIntent(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Devices,
                        contentDescription = null,
                        tint = palette.primaryTextOnGlass,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(dev.name, color = palette.primaryTextOnGlass, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(
                        if (dev.connected) "Connected" else "Paired",
                        color = palette.secondaryTextOnGlass,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.SmartThingsDetailSheet(
    onClose: () -> Unit,
    onDismissPanel: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalOneUi9Palette.current
    val detailRepo = remember { DetailSheetsRepository.getInstance(context) }
    var providers by remember { mutableStateOf<List<SmartHomeProviderItem>>(emptyList()) }

    LaunchedEffect(Unit) {
        providers = detailRepo.loadSmartHomeProviders()
    }

    SheetHeader(title = "Device control", subtitle = "ControlsProviderService smart home providers", onClose = onClose)

    if (providers.isEmpty()) {
        Text(
            text = "No ControlsProviderService apps installed (e.g. Google Home, SmartThings, Home Assistant).",
            color = palette.secondaryTextOnGlass,
            fontSize = 13.sp,
            modifier = Modifier.padding(vertical = 8.dp)
        )
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(providers, key = { it.componentName.flattenToString() }) { provider ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.iconWellInactive)
                        .clickable {
                            onDismissPanel()
                            detailRepo.launchSmartHomeProvider(provider)
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Hub,
                        contentDescription = null,
                        tint = palette.primaryTextOnGlass,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(provider.label, color = palette.primaryTextOnGlass, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(provider.packageName, color = palette.secondaryTextOnGlass, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    SheetFooterButton("Open System Device Controls") {
        onDismissPanel()
        detailRepo.launchSmartHomeProvider(providers.firstOrNull())
    }
}
