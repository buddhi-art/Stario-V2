package com.stario.launcher.controlpanel.ui.panel

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Adb
import androidx.compose.material.icons.rounded.AirplanemodeActive
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Battery0Bar
import androidx.compose.material.icons.rounded.Battery2Bar
import androidx.compose.material.icons.rounded.Battery4Bar
import androidx.compose.material.icons.rounded.Battery6Bar
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryFull
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BrightnessLow
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.InvertColors
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.ScreenLockPortrait
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import com.stario.launcher.controlpanel.data.QuickTileId
import com.stario.launcher.controlpanel.model.ControlPanelActions
import com.stario.launcher.controlpanel.model.ControlPanelUiState
import com.stario.launcher.controlpanel.model.MediaUiState
import com.stario.launcher.controlpanel.model.QuickTileUiState
import com.stario.launcher.controlpanel.model.SoundMode
import com.stario.launcher.controlpanel.ui.edit.ControlPanelEditModeOverlay
import com.stario.launcher.controlpanel.ui.sheets.ControlPanelSheetType
import com.stario.launcher.controlpanel.ui.sheets.InlineDetailSheetOverlay
import com.stario.launcher.controlpanel.ui.theme.LocalOneUi9Palette
import com.stario.launcher.controlpanel.ui.theme.OneUi9Themes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@Composable
fun OneUi9ControlPanel(
    state: ControlPanelUiState,
    actions: ControlPanelActions,
    progressProvider: () -> Float = { 1f },
    translateWithProgress: Boolean = true,
    activeSheet: ControlPanelSheetType = ControlPanelSheetType.None,
    useDarkTheme: Boolean = state.darkMode,
    coversSystemStatusBar: Boolean = false,
    statusBarInsetPx: Int = 0,
    mediaProgressFlow: StateFlow<Float>? = null,
    onCloseSheet: () -> Unit = {},
    onDismissPanelImmediate: () -> Unit = actions::onDismiss,
    onDragDismissDelta: (Float) -> Unit = {},
    onDragDismissEnd: (Float) -> Unit = {},
    onSwitchToNotifications: (() -> Unit)? = null
) {
    val palette = remember(useDarkTheme) { OneUi9Themes.forTheme(useDarkTheme) }
    val density = LocalDensity.current
    val statusBarInset = with(density) { statusBarInsetPx.toDp() }
    var tilesExpanded by remember { mutableStateOf(false) }

    CompositionLocalProvider(LocalOneUi9Palette provides palette) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    if (translateWithProgress) {
                        val p = progressProvider().coerceIn(0f, 1f)
                        translationY = -size.height * (1f - p)
                    }
                }
                .background(palette.scrimColor)
                .pointerInput(activeSheet) {
                    if (activeSheet != ControlPanelSheetType.None) return@pointerInput
                    var totalDy = 0f
                    detectVerticalDragGestures(
                        onDragStart = { totalDy = 0f },
                        onVerticalDrag = { _, dragAmount ->
                            totalDy += dragAmount
                            if (dragAmount < 0f || totalDy < 0f) {
                                onDragDismissDelta(dragAmount)
                            }
                        },
                        onDragEnd = {
                            onDragDismissEnd(totalDy)
                        },
                        onDragCancel = {
                            onDragDismissEnd(0f)
                        }
                    )
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (coversSystemStatusBar) {
                            // The overlay window draws behind the (transparent) system status bar;
                            // its live icons stay on top, so content starts just below them.
                            Modifier.padding(top = if (statusBarInsetPx > 0) statusBarInset + 6.dp else 26.dp)
                        } else {
                            Modifier.statusBarsPadding()
                        }
                    )
                    .navigationBarsPadding()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = actions::onDismiss
                    ),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 8.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {} // Consume touches inside panel
                        ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Header + Status Bar zone supports Dual-Shade horizontal swipe to Notification Shade
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (onSwitchToNotifications != null) {
                                    Modifier.pointerInput(onSwitchToNotifications) {
                                        var totalDx = 0f
                                        var switched = false
                                        detectHorizontalDragGestures(
                                            onDragStart = {
                                                totalDx = 0f
                                                switched = false
                                            },
                                            onHorizontalDrag = { _, dragAmount ->
                                                totalDx += dragAmount
                                                if (!switched && abs(totalDx) > 48.dp.toPx()) {
                                                    switched = true
                                                    onSwitchToNotifications()
                                                }
                                            }
                                        )
                                    }
                                } else {
                                    Modifier
                                }
                            ),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        StatusBarRow(state = state)

                        HeaderActionRow(
                            onEditClick = actions::onEditClick,
                            onPowerMenuClick = actions::onPowerMenuClick,
                            onSettingsClick = actions::onSettingsClick
                        )
                    }

                    PrimaryConnectivityRow(
                        state = state,
                        onWifiToggle = actions::onWifiToggle,
                        onWifiOpenDetail = actions::onWifiOpenDetail,
                        onBluetoothToggle = actions::onBluetoothToggle,
                        onBluetoothOpenDetail = actions::onBluetoothOpenDetail
                    )

                    QuickToggleGridCard(
                        tiles = state.tiles,
                        expanded = tilesExpanded,
                        onExpandedChange = { tilesExpanded = it },
                        onTileClick = actions::onTileClick,
                        onTileLongClick = actions::onTileLongClick
                    )

                    BrightnessRow(
                        brightness = state.brightness,
                        darkMode = state.darkMode,
                        onBrightnessChange = actions::onBrightnessChange,
                        onBrightnessCommit = actions::onBrightnessCommit,
                        onDarkModeToggle = actions::onDarkModeToggle
                    )

                    MediaVolumeRow(
                        volume = state.mediaVolume,
                        soundMode = state.soundMode,
                        onVolumeChange = actions::onVolumeChange,
                        onVolumeCommit = actions::onVolumeCommit,
                        onVolumeLongPress = actions::onVolumeLongPress,
                        onSoundModeCycle = actions::onSoundModeCycle
                    )

                    MediaControlPill(
                        media = state.media,
                        progressFlow = mediaProgressFlow,
                        onPlayPause = actions::onMediaPlayPause,
                        onNext = actions::onMediaNext,
                        onPrevious = actions::onMediaPrevious,
                        onSeek = actions::onMediaSeek,
                        onMediaOutputClick = actions::onMediaOutputClick,
                        onOpenApp = actions::onMediaOpenApp
                    )

                    BottomUtilityPillsGrid(
                        state = state,
                        onPrivacyDisplayToggle = actions::onPrivacyDisplayToggle,
                        onPrivacyDisplayLongClick = actions::onPrivacyDisplayLongClick,
                        onSmartViewClick = actions::onSmartViewClick,
                        onNearbyDevicesClick = actions::onNearbyDevicesClick,
                        onSmartThingsClick = actions::onSmartThingsClick
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                }
            }

            InlineDetailSheetOverlay(
                sheetType = activeSheet,
                uiState = state,
                onClose = onCloseSheet,
                onDismissPanel = onDismissPanelImmediate
            )

            ControlPanelEditModeOverlay(
                visible = activeSheet == ControlPanelSheetType.EditMode,
                onDone = onCloseSheet
            )
        }
    }
}

@Composable
private fun StatusBarRow(state: ControlPanelUiState) {
    val palette = LocalOneUi9Palette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = state.carrierLabel,
            color = palette.statusBarText,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (state.soundMode == SoundMode.MUTE) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.VolumeOff,
                    contentDescription = "Silent",
                    tint = palette.statusBarText,
                    modifier = Modifier.size(15.dp)
                )
            } else if (state.soundMode == SoundMode.VIBRATE) {
                Icon(
                    imageVector = Icons.Rounded.Vibration,
                    contentDescription = "Vibrate",
                    tint = palette.statusBarText,
                    modifier = Modifier.size(15.dp)
                )
            }
            if (state.isAlarmSet) {
                Icon(
                    imageVector = Icons.Rounded.Alarm,
                    contentDescription = "Alarm",
                    tint = palette.statusBarText,
                    modifier = Modifier.size(15.dp)
                )
            }
            if (state.isAirplaneMode) {
                Icon(
                    imageVector = Icons.Rounded.AirplanemodeActive,
                    contentDescription = "Flight mode",
                    tint = palette.statusBarText,
                    modifier = Modifier.size(15.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.SignalCellularAlt,
                    contentDescription = "Signal",
                    tint = palette.statusBarText,
                    modifier = Modifier.size(15.dp)
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "${state.batteryPercent}%",
                    color = palette.statusBarText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                Icon(
                    imageVector = batteryIconFor(state.batteryPercent, state.isCharging),
                    contentDescription = "Battery",
                    tint = palette.statusBarText,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun HeaderActionRow(
    onEditClick: () -> Unit,
    onPowerMenuClick: () -> Unit,
    onSettingsClick: () -> Unit
) {
    val palette = LocalOneUi9Palette.current
    var minuteBucket by remember { mutableLongStateOf(System.currentTimeMillis() / 60_000L) }

    LaunchedEffect(Unit) {
        while (true) {
            val now = System.currentTimeMillis()
            minuteBucket = now / 60_000L
            val waitMs = (60_000L - (now % 60_000L)).coerceIn(1_000L, 60_000L)
            delay(waitMs)
        }
    }

    val timeStr = remember(minuteBucket) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(minuteBucket * 60_000L))
    }
    val dateStr = remember(minuteBucket) {
        SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date(minuteBucket * 60_000L))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = timeStr,
                color = palette.primaryTextOnGlass,
                fontSize = 31.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
                modifier = Modifier.alignByBaseline()
            )
            Text(
                text = dateStr,
                color = palette.secondaryTextOnGlass,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.alignByBaseline()
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            HeaderIconButton(
                icon = Icons.Rounded.Edit,
                contentDescription = "Edit panel",
                onClick = onEditClick
            )
            HeaderIconButton(
                icon = Icons.Rounded.PowerSettingsNew,
                contentDescription = "Power menu",
                onClick = onPowerMenuClick
            )
            HeaderIconButton(
                icon = Icons.Rounded.Settings,
                contentDescription = "Settings",
                onClick = onSettingsClick
            )
        }
    }
}

@Composable
private fun HeaderIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    val palette = LocalOneUi9Palette.current
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = palette.primaryTextOnGlass,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun PrimaryConnectivityRow(
    state: ControlPanelUiState,
    onWifiToggle: () -> Unit,
    onWifiOpenDetail: () -> Unit,
    onBluetoothToggle: () -> Unit,
    onBluetoothOpenDetail: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ConnectivityStadiumPill(
            modifier = Modifier.weight(1f),
            icon = Icons.Rounded.Wifi,
            title = "Wi-Fi",
            subtitle = state.wifiSsid,
            active = state.wifiEnabled,
            onIconWellClick = onWifiToggle,
            onBodyOrLongClick = onWifiOpenDetail
        )
        ConnectivityStadiumPill(
            modifier = Modifier.weight(1f),
            icon = Icons.Rounded.Bluetooth,
            title = "Bluetooth",
            subtitle = state.bluetoothDeviceName,
            active = state.bluetoothEnabled,
            onIconWellClick = onBluetoothToggle,
            onBodyOrLongClick = onBluetoothOpenDetail
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConnectivityStadiumPill(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    title: String,
    subtitle: String?,
    active: Boolean,
    onIconWellClick: () -> Unit,
    onBodyOrLongClick: () -> Unit
) {
    val palette = LocalOneUi9Palette.current
    val shape = RoundedCornerShape(50)
    val wellColor = if (active) palette.activeSurface else palette.iconWellInactive
    val iconTint = if (active) palette.activeGlyph else palette.primaryTextOnGlass

    Row(
        modifier = modifier
            .height(64.dp)
            .clip(shape)
            .background(palette.cardFill)
            .border(1.dp, palette.borderColor, shape)
            .combinedClickable(
                onClick = onBodyOrLongClick,
                onLongClick = onBodyOrLongClick
            )
            .padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(wellColor)
                .clickable(onClick = onIconWellClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = iconTint,
                modifier = Modifier.size(21.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = palette.primaryTextOnGlass,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = palette.secondaryTextOnGlass,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickToggleGridCard(
    tiles: List<QuickTileUiState>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onTileClick: (QuickTileId) -> Unit,
    onTileLongClick: (QuickTileId) -> Unit
) {
    val palette = LocalOneUi9Palette.current
    val shape = RoundedCornerShape(28.dp)
    val collapsedTiles = remember(tiles) { tiles.take(8) }
    val pages = remember(tiles) {
        val list = if (tiles.isEmpty()) emptyList() else tiles.chunked(12)
        list.ifEmpty { listOf(emptyList()) }
    }
    val pagerState = rememberPagerState(pageCount = { pages.size })

    val collapsedGridHeight = 122.dp
    val expandedGridHeight = 286.dp
    val targetGridHeight: Dp by animateDpAsState(
        targetValue = if (expanded) expandedGridHeight else collapsedGridHeight,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "quickGridHeight"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.cardFill)
            .border(1.dp, palette.borderColor, shape)
            .pointerInput(expanded) {
                var dyAccum = 0f
                detectVerticalDragGestures(
                    onDragStart = { dyAccum = 0f },
                    onVerticalDrag = { change, dragAmount ->
                        dyAccum += dragAmount
                        if (!expanded && dyAccum > 28f) {
                            change.consume()
                            onExpandedChange(true)
                        } else if (expanded && dyAccum < -28f) {
                            change.consume()
                            onExpandedChange(false)
                        }
                    }
                )
            }
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(targetGridHeight)
        ) {
            if (!expanded) {
                // Collapsed 4 x 2 icon-only circle grid
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    val row1 = collapsedTiles.take(4)
                    val row2 = collapsedTiles.drop(4).take(4)
                    QuickTileRowIconOnly(row1, onTileClick, onTileLongClick)
                    QuickTileRowIconOnly(row2, onTileClick, onTileLongClick)
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) { pageIndex ->
                        val pageTiles = pages[pageIndex]
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            for (rowIndex in 0 until 3) {
                                val rowTiles = pageTiles.drop(rowIndex * 4).take(4)
                                QuickTileRowLabeled(rowTiles, onTileClick, onTileLongClick)
                            }
                        }
                    }

                    if (pages.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            repeat(pages.size) { index ->
                                val selected = pagerState.currentPage == index
                                Box(
                                    modifier = Modifier
                                        .padding(horizontal = 3.dp)
                                        .size(if (selected) 6.dp else 5.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (selected) palette.activeSurface
                                            else palette.dragHandleColor
                                        )
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Bottom-center thin horizontal pill drag handle
        Box(
            modifier = Modifier
                .width(52.dp)
                .height(16.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onExpandedChange(!expanded) },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .width(34.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(palette.dragHandleColor)
            )
        }
    }
}

@Composable
private fun QuickTileRowIconOnly(
    rowTiles: List<QuickTileUiState>,
    onTileClick: (QuickTileId) -> Unit,
    onTileLongClick: (QuickTileId) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (col in 0 until 4) {
            val tile = rowTiles.getOrNull(col)
            if (tile != null) {
                QuickTileCircle(
                    tile = tile,
                    size = 52.dp,
                    onClick = { onTileClick(tile.id) },
                    onLongClick = { onTileLongClick(tile.id) }
                )
            } else {
                Spacer(modifier = Modifier.size(52.dp))
            }
        }
    }
}

@Composable
private fun QuickTileRowLabeled(
    rowTiles: List<QuickTileUiState>,
    onTileClick: (QuickTileId) -> Unit,
    onTileLongClick: (QuickTileId) -> Unit
) {
    val palette = LocalOneUi9Palette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        for (col in 0 until 4) {
            val tile = rowTiles.getOrNull(col)
            if (tile != null) {
                Column(
                    modifier = Modifier.width(68.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    QuickTileCircle(
                        tile = tile,
                        size = 48.dp,
                        onClick = { onTileClick(tile.id) },
                        onLongClick = { onTileLongClick(tile.id) }
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = tile.label,
                        color = palette.primaryTextOnGlass,
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Spacer(modifier = Modifier.width(68.dp))
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickTileCircle(
    tile: QuickTileUiState,
    size: Dp,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val palette = LocalOneUi9Palette.current
    val bg by animateColorAsState(
        targetValue = if (tile.active) palette.activeSurface else palette.tileCircleInactive,
        animationSpec = tween(durationMillis = 160),
        label = "quickTileBackground"
    )
    val fg by animateColorAsState(
        targetValue = if (tile.active) palette.activeGlyph else palette.primaryTextOnGlass,
        animationSpec = tween(durationMillis = 160),
        label = "quickTileGlyph"
    )

    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bg)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = tileIconFor(tile.id, tile.active),
            contentDescription = tile.label,
            tint = fg,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
private fun BrightnessRow(
    brightness: Float,
    darkMode: Boolean,
    onBrightnessChange: (Float) -> Unit,
    onBrightnessCommit: (Float) -> Unit,
    onDarkModeToggle: () -> Unit
) {
    val palette = LocalOneUi9Palette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PillInPillSlider(
            modifier = Modifier.weight(1f),
            value = brightness,
            icon = Icons.Rounded.WbSunny,
            contentDescription = "Brightness",
            onValueChange = onBrightnessChange,
            onValueCommit = onBrightnessCommit
        )

        StandaloneCircleToggle(
            size = 58.dp,
            active = darkMode,
            icon = Icons.Rounded.DarkMode,
            contentDescription = "Dark mode",
            onClick = onDarkModeToggle
        )
    }
}

@Composable
private fun MediaVolumeRow(
    volume: Float,
    soundMode: SoundMode,
    onVolumeChange: (Float) -> Unit,
    onVolumeCommit: (Float) -> Unit,
    onVolumeLongPress: () -> Unit,
    onSoundModeCycle: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        PillInPillSlider(
            modifier = Modifier.weight(1f),
            value = volume,
            icon = Icons.Rounded.MusicNote,
            contentDescription = "Media volume",
            onValueChange = onVolumeChange,
            onValueCommit = onVolumeCommit,
            onLongPress = onVolumeLongPress
        )

        StandaloneCircleToggle(
            size = 58.dp,
            active = soundMode == SoundMode.SOUND,
            icon = when (soundMode) {
                SoundMode.SOUND -> Icons.AutoMirrored.Rounded.VolumeUp
                SoundMode.VIBRATE -> Icons.Rounded.Vibration
                SoundMode.MUTE -> Icons.AutoMirrored.Rounded.VolumeOff
            },
            contentDescription = "Sound mode",
            onClick = onSoundModeCycle
        )
    }
}

@Composable
private fun PillInPillSlider(
    modifier: Modifier = Modifier,
    value: Float,
    icon: ImageVector,
    contentDescription: String,
    onValueChange: (Float) -> Unit,
    onValueCommit: (Float) -> Unit,
    onLongPress: (() -> Unit)? = null
) {
    val palette = LocalOneUi9Palette.current
    val haptic = LocalHapticFeedback.current
    val viewConfig = LocalViewConfiguration.current
    val sliderHeight = 58.dp
    val shape = RoundedCornerShape(50)

    var isDragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(value.coerceIn(0f, 1f)) }
    val localValue = if (isDragging) dragValue else value.coerceIn(0f, 1f)
    // The pointerInput lambda below is keyed on a bound reference and therefore starts once; it
    // must read the latest value through rememberUpdatedState or detents/long-press use stale data.
    val currentValue by rememberUpdatedState(localValue)

    fun maybeTriggerDetentHaptic(prev: Float, next: Float) {
        val hitZero = prev > 0.01f && next <= 0.01f
        val hitFull = prev < 0.99f && next >= 0.99f
        val crossedMid = (prev < 0.5f && next >= 0.5f) || (prev > 0.5f && next <= 0.5f)
        if (hitZero || hitFull || crossedMid) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .height(sliderHeight)
            .clip(shape)
            .background(palette.sliderTrackFill)
            .border(1.dp, palette.borderColor, shape)
            .pointerInput(onLongPress) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val minCap = size.height.toFloat()
                    val usable = (size.width - minCap).coerceAtLeast(1f)
                    val downTime = System.currentTimeMillis()
                    val startX = down.position.x
                    val startY = down.position.y
                    val priorValue = currentValue
                    var movedBeyondSlop = false
                    var didTapJump = false
                    var longPressTriggered = false

                    fun fractionAt(x: Float): Float =
                        ((x - minCap * 0.5f) / usable).coerceIn(0f, 1f)

                    if (onLongPress == null) {
                        isDragging = true
                        val initialFrac = fractionAt(startX)
                        maybeTriggerDetentHaptic(currentValue, initialFrac)
                        dragValue = initialFrac
                        onValueChange(initialFrac)
                    }

                    while (true) {
                        val elapsed = System.currentTimeMillis() - downTime
                        val remaining = (viewConfig.longPressTimeoutMillis - elapsed).coerceAtLeast(1L)
                        val event = if (!movedBeyondSlop && onLongPress != null) {
                            withTimeoutOrNull(remaining) { awaitPointerEvent() }
                        } else {
                            awaitPointerEvent()
                        }
                        if (event == null) {
                            longPressTriggered = true
                            dragValue = priorValue
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongPress?.invoke()
                            break
                        }
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            if (!movedBeyondSlop && onLongPress != null) {
                                didTapJump = true
                                val tapFrac = fractionAt(change.position.x)
                                maybeTriggerDetentHaptic(currentValue, tapFrac)
                                dragValue = tapFrac
                                onValueChange(tapFrac)
                            }
                            break
                        }
                        val dxTotal = kotlin.math.abs(change.position.x - startX)
                        val dyTotal = kotlin.math.abs(change.position.y - startY)
                        if (!movedBeyondSlop && (dxTotal > viewConfig.touchSlop || dyTotal > viewConfig.touchSlop)) {
                            if (dyTotal > dxTotal * 1.5f) {
                                break
                            }
                            movedBeyondSlop = true
                            isDragging = true
                        }
                        if (movedBeyondSlop && change.positionChange() != androidx.compose.ui.geometry.Offset.Zero) {
                            change.consume()
                            val next = fractionAt(change.position.x)
                            maybeTriggerDetentHaptic(currentValue, next)
                            dragValue = next
                            onValueChange(next)
                        }
                    }
                    isDragging = false
                    if (!longPressTriggered && (movedBeyondSlop || didTapJump || onLongPress == null)) {
                        onValueCommit(dragValue)
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val fillWidth = sliderHeight + (maxWidth - sliderHeight) * localValue.coerceIn(0f, 1f)

        Box(
            modifier = Modifier
                .width(fillWidth)
                .fillMaxHeight()
                .clip(shape)
                .background(palette.sliderCapsuleColor),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier.size(sliderHeight),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = palette.sliderGlyph,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun StandaloneCircleToggle(
    size: Dp,
    active: Boolean,
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    val palette = LocalOneUi9Palette.current
    val bg by animateColorAsState(
        targetValue = if (active) palette.activeSurface else palette.cardFill,
        animationSpec = tween(durationMillis = 160),
        label = "circleToggleBackground"
    )
    val fg by animateColorAsState(
        targetValue = if (active) palette.activeGlyph else palette.primaryTextOnGlass,
        animationSpec = tween(durationMillis = 160),
        label = "circleToggleGlyph"
    )

    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, palette.borderColor, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = fg,
            modifier = Modifier.size(23.dp)
        )
    }
}

@Composable
private fun MediaControlPill(
    media: MediaUiState,
    progressFlow: StateFlow<Float>?,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Float) -> Unit,
    onMediaOutputClick: () -> Unit,
    onOpenApp: () -> Unit
) {
    val palette = LocalOneUi9Palette.current
    var expandedSeek by remember { mutableStateOf(false) }
    val cornerRadius = if (expandedSeek && media.hasActiveSession) 28.dp else 31.dp
    val shape = RoundedCornerShape(cornerRadius)

    val cardColor = remember(media.accentColorArgb, palette.cardFill) {
        val accent = media.accentColorArgb
        if (accent != null) {
            Color(ColorUtils.blendARGB(palette.cardFill.toArgb(), accent, 0.22f))
        } else {
            palette.cardFill
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(cardColor)
            .border(1.dp, palette.borderColor, shape)
            .clickable {
                if (media.hasActiveSession) {
                    expandedSeek = !expandedSeek
                } else {
                    onPlayPause()
                }
            }
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        if (!media.hasActiveSession) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Play last song",
                        tint = palette.primaryTextOnGlass,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = "Play last song",
                        color = palette.primaryTextOnGlass,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onMediaOutputClick),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Podcasts,
                        contentDescription = "Media output",
                        tint = palette.primaryTextOnGlass,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(palette.iconWellInactive)
                        .clickable(onClick = onOpenApp),
                    contentAlignment = Alignment.Center
                ) {
                    val art = media.albumArt
                    if (art != null && !art.isRecycled) {
                        Image(
                            bitmap = art.asImageBitmap(),
                            contentDescription = media.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = palette.primaryTextOnGlass,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = media.title.orEmpty(),
                        color = palette.primaryTextOnGlass,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!media.artist.isNullOrBlank()) {
                        Text(
                            text = media.artist,
                            color = palette.secondaryTextOnGlass,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous",
                        tint = palette.primaryTextOnGlass,
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onPrevious)
                            .padding(4.dp)
                    )
                    Icon(
                        imageVector = if (media.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (media.isPlaying) "Pause" else "Play",
                        tint = palette.primaryTextOnGlass,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onPlayPause)
                            .padding(4.dp)
                    )
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next",
                        tint = palette.primaryTextOnGlass,
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onNext)
                            .padding(4.dp)
                    )
                    Icon(
                        imageVector = Icons.Rounded.Podcasts,
                        contentDescription = "Media output",
                        tint = palette.primaryTextOnGlass,
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onMediaOutputClick)
                            .padding(4.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = expandedSeek,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                // While the seek bar is open the position ticks at 1 Hz, but only this composable
                // is invalidated — never the whole panel.
                val liveProgress = if (progressFlow != null) {
                    val ticked by progressFlow.collectAsState()
                    ticked
                } else {
                    media.progress
                }
                var userSeek by remember { mutableStateOf<Float?>(null) }
                val sliderPos = userSeek ?: liveProgress.coerceIn(0f, 1f)
                Slider(
                    value = sliderPos,
                    onValueChange = { userSeek = it },
                    onValueChangeFinished = {
                        onSeek(sliderPos)
                        userSeek = null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = palette.activeSurface,
                        activeTrackColor = palette.activeSurface,
                        inactiveTrackColor = palette.iconWellInactive
                    )
                )
            }
        }
    }
}

@Composable
private fun BottomUtilityPillsGrid(
    state: ControlPanelUiState,
    onPrivacyDisplayToggle: () -> Unit,
    onPrivacyDisplayLongClick: () -> Unit,
    onSmartViewClick: () -> Unit,
    onNearbyDevicesClick: () -> Unit,
    onSmartThingsClick: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            UtilityFeaturePill(
                icon = Icons.Rounded.PrivacyTip,
                title = "Privacy display",
                subtitle = null,
                active = state.privacyDisplayEnabled,
                onClick = onPrivacyDisplayToggle,
                onLongClick = onPrivacyDisplayLongClick
            )
            UtilityFeaturePill(
                icon = Icons.Rounded.Cast,
                title = "Smart View",
                subtitle = state.smartViewSubtitle,
                active = state.smartViewActive,
                onClick = onSmartViewClick
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            UtilityFeaturePill(
                icon = Icons.Rounded.Devices,
                title = "Nearby devices",
                subtitle = null,
                active = state.nearbyDevicesActive,
                onClick = onNearbyDevicesClick
            )
            UtilityFeaturePill(
                icon = Icons.Rounded.Hub,
                title = "SmartThings",
                subtitle = state.smartThingsSubtitle,
                active = false,
                onClick = onSmartThingsClick
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.UtilityFeaturePill(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    active: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    val palette = LocalOneUi9Palette.current
    val shape = RoundedCornerShape(50)
    val wellBg = if (active) palette.activeSurface else palette.iconWellInactive
    val iconFg = if (active) palette.activeGlyph else palette.primaryTextOnGlass

    Row(
        modifier = Modifier
            .weight(1f)
            .height(62.dp)
            .clip(shape)
            .background(palette.cardFill)
            .border(1.dp, palette.borderColor, shape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(start = 10.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(wellBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = iconFg,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = palette.primaryTextOnGlass,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = palette.secondaryTextOnGlass,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun batteryIconFor(percent: Int, charging: Boolean): ImageVector {
    if (charging) return Icons.Rounded.BatteryChargingFull
    return when {
        percent >= 92 -> Icons.Rounded.BatteryFull
        percent >= 70 -> Icons.Rounded.Battery6Bar
        percent >= 45 -> Icons.Rounded.Battery4Bar
        percent >= 20 -> Icons.Rounded.Battery2Bar
        else -> Icons.Rounded.Battery0Bar
    }
}

internal fun tileIconFor(id: QuickTileId, active: Boolean): ImageVector = when (id) {
    QuickTileId.AUTO_ROTATE -> if (active) Icons.Rounded.ScreenRotation else Icons.Rounded.ScreenLockPortrait
    QuickTileId.AIRPLANE_MODE -> Icons.Rounded.AirplanemodeActive
    QuickTileId.FLASHLIGHT -> Icons.Rounded.FlashlightOn
    QuickTileId.MOBILE_DATA -> Icons.Rounded.SwapVert
    QuickTileId.HOTSPOT -> Icons.Rounded.WifiTethering
    QuickTileId.POWER_SAVING -> Icons.Rounded.BatterySaver
    QuickTileId.LOCATION -> Icons.Rounded.LocationOn
    QuickTileId.SCREEN_RECORDER -> Icons.Rounded.Videocam
    QuickTileId.NFC -> Icons.Rounded.Nfc
    QuickTileId.DND -> Icons.Rounded.DoNotDisturbOn
    QuickTileId.EXTRA_DIM -> Icons.Rounded.BrightnessLow
    QuickTileId.AUTO_SYNC -> Icons.Rounded.Sync
    QuickTileId.INVERT_COLORS -> Icons.Rounded.InvertColors
    QuickTileId.CAFFEINE -> Icons.Rounded.Coffee
    QuickTileId.ADB_WIRELESS -> Icons.Rounded.Adb
    QuickTileId.USB_TETHERING -> Icons.Rounded.Usb
    QuickTileId.SCREEN_LOCK -> Icons.Rounded.Lock
    QuickTileId.VPN -> Icons.Rounded.VpnKey
}
