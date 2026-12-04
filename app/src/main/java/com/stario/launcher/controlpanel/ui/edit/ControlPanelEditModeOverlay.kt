package com.stario.launcher.controlpanel.ui.edit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.stario.launcher.controlpanel.data.ControlPanelConfig
import com.stario.launcher.controlpanel.data.ControlPanelDataStore
import com.stario.launcher.controlpanel.data.PanelPullDownStyle
import com.stario.launcher.controlpanel.data.QuickTileId
import com.stario.launcher.controlpanel.data.TriggerSide
import com.stario.launcher.controlpanel.ui.panel.tileIconFor
import com.stario.launcher.controlpanel.ui.theme.LocalOneUi9Palette
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlPanelEditModeOverlay(
    visible: Boolean,
    onDone: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalOneUi9Palette.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val dataStore = remember { ControlPanelDataStore.getInstance(context) }
    val persisted by dataStore.configFlow.collectAsState(initial = ControlPanelConfig())

    var activeTiles by remember { mutableStateOf(persisted.activeTiles) }
    var availableTiles by remember { mutableStateOf(persisted.availableTiles) }
    var pullDownStyle by remember { mutableStateOf(persisted.pullDownStyle) }
    var triggerSide by remember { mutableStateOf(persisted.triggerSide) }

    LaunchedEffect(visible, persisted) {
        if (visible) {
            activeTiles = persisted.activeTiles
            availableTiles = persisted.availableTiles
            pullDownStyle = persisted.pullDownStyle
            triggerSide = persisted.triggerSide
        }
    }

    var draggedTile by remember { mutableStateOf<QuickTileId?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    val tileBounds = remember { mutableStateMapOf<QuickTileId, Rect>() }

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
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 12.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp)
                    ) {
                        Text(
                            text = "Edit Control Panel",
                            color = palette.primaryTextOnGlass,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Drag active tiles to reorder • First 8 show collapsed",
                            color = palette.secondaryTextOnGlass,
                            fontSize = 12.sp,
                            maxLines = 2
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(label = "Reset") {
                            activeTiles = QuickTileId.defaultActiveTiles
                            availableTiles = QuickTileId.defaultAvailableTiles
                            pullDownStyle = PanelPullDownStyle.SEPARATE
                            triggerSide = TriggerSide.RIGHT
                        }
                        PillButton(label = "Done", primary = true) {
                            scope.launch {
                                dataStore.update { current ->
                                    current.copy(
                                        activeTiles = activeTiles,
                                        availableTiles = availableTiles,
                                        pullDownStyle = pullDownStyle,
                                        triggerSide = triggerSide
                                    )
                                }
                                onDone()
                            }
                        }
                    }
                }

                // Panel style ("Separate" vs "Together") + Trigger Zone
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(palette.cardFill)
                        .border(1.dp, palette.borderColor, RoundedCornerShape(24.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Panel style",
                        color = palette.primaryTextOnGlass,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (pullDownStyle == PanelPullDownStyle.SEPARATE && triggerSide != TriggerSide.FULL_TOP) {
                            val notifSide = if (triggerSide == TriggerSide.LEFT) "right" else "left"
                            val ctrlSide = if (triggerSide == TriggerSide.LEFT) "left" else "right"
                            "Dual shade: Top-$notifSide / Home = Notifications • Top-$ctrlSide = Control Panel"
                        } else {
                            "Unified: Full top & Home swipe open Control Panel"
                        },
                        color = palette.secondaryTextOnGlass,
                        fontSize = 11.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SegmentOption(
                            label = "Separate (Dual)",
                            selected = pullDownStyle == PanelPullDownStyle.SEPARATE,
                            modifier = Modifier.weight(1f)
                        ) {
                            pullDownStyle = PanelPullDownStyle.SEPARATE
                            if (triggerSide == TriggerSide.FULL_TOP) {
                                triggerSide = TriggerSide.RIGHT
                            }
                        }
                        SegmentOption(
                            label = "Together",
                            selected = pullDownStyle == PanelPullDownStyle.TOGETHER,
                            modifier = Modifier.weight(1f)
                        ) {
                            pullDownStyle = PanelPullDownStyle.TOGETHER
                            triggerSide = TriggerSide.FULL_TOP
                        }
                    }

                    Text(
                        text = "Control side",
                        color = palette.primaryTextOnGlass,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SegmentOption(
                            label = "Right",
                            selected = triggerSide == TriggerSide.RIGHT,
                            modifier = Modifier.weight(1f)
                        ) {
                            triggerSide = TriggerSide.RIGHT
                            pullDownStyle = PanelPullDownStyle.SEPARATE
                        }
                        SegmentOption(
                            label = "Left",
                            selected = triggerSide == TriggerSide.LEFT,
                            modifier = Modifier.weight(1f)
                        ) {
                            triggerSide = TriggerSide.LEFT
                            pullDownStyle = PanelPullDownStyle.SEPARATE
                        }
                        SegmentOption(
                            label = "Full top",
                            selected = triggerSide == TriggerSide.FULL_TOP,
                            modifier = Modifier.weight(1f)
                        ) {
                            triggerSide = TriggerSide.FULL_TOP
                            pullDownStyle = PanelPullDownStyle.TOGETHER
                        }
                    }
                }

                // Active Tiles (Drag-and-drop reorderable)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(28.dp))
                        .background(palette.cardFill)
                        .border(1.dp, palette.borderColor, RoundedCornerShape(28.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Active tiles (${activeTiles.size})",
                        color = palette.primaryTextOnGlass,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    val currentActiveTiles by rememberUpdatedState(activeTiles)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        maxItemsInEachRow = 4,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        activeTiles.forEachIndexed { index, id ->
                            val isDragging = draggedTile == id
                            DisposableEffect(id) {
                                onDispose { tileBounds.remove(id) }
                            }
                            Box(
                                modifier = Modifier
                                    .width(74.dp)
                                    .zIndex(if (isDragging) 10f else 0f)
                                    .onGloballyPositioned { coords ->
                                        tileBounds[id] = coords.boundsInParent()
                                    }
                                    .graphicsLayer {
                                        if (isDragging) {
                                            translationX = dragOffset.x
                                            translationY = dragOffset.y
                                            scaleX = 1.08f
                                            scaleY = 1.08f
                                        }
                                    }
                                    .pointerInput(id) {
                                        detectDragGestures(
                                            onDragStart = {
                                                draggedTile = id
                                                dragOffset = Offset.Zero
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragOffset += dragAmount
                                                val myBounds = tileBounds[id] ?: return@detectDragGestures
                                                val draggedCenter = myBounds.center + dragOffset
                                                val targetEntry = tileBounds.entries.firstOrNull { (otherId, rect) ->
                                                    otherId != id && rect.contains(draggedCenter)
                                                }
                                                if (targetEntry != null) {
                                                    val listSnapshot = currentActiveTiles
                                                    val fromIdx = listSnapshot.indexOf(id)
                                                    val toIdx = listSnapshot.indexOf(targetEntry.key)
                                                    if (fromIdx >= 0 && toIdx >= 0 && fromIdx != toIdx) {
                                                        val mutable = listSnapshot.toMutableList()
                                                        mutable.removeAt(fromIdx)
                                                        mutable.add(toIdx, id)
                                                        activeTiles = mutable
                                                        dragOffset -= (targetEntry.value.center - myBounds.center)
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                }
                                            },
                                            onDragEnd = {
                                                draggedTile = null
                                                dragOffset = Offset.Zero
                                            },
                                            onDragCancel = {
                                                draggedTile = null
                                                dragOffset = Offset.Zero
                                            }
                                        )
                                    }
                            ) {
                                EditableTileCell(
                                    id = id,
                                    badgeIcon = Icons.Rounded.Remove,
                                    badgeColor = Color(0xFFEF4444),
                                    isTopEight = index < 8,
                                    onBadgeClick = {
                                        if (activeTiles.size > 4) {
                                            activeTiles = activeTiles - id
                                            availableTiles = (availableTiles + id).distinct()
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                // Available Tiles Pool
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(28.dp))
                        .background(palette.cardFill)
                        .border(1.dp, palette.borderColor, RoundedCornerShape(28.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Available tiles (${availableTiles.size})",
                        color = palette.primaryTextOnGlass,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    if (availableTiles.isEmpty()) {
                        Text(
                            text = "All tiles are active above.",
                            color = palette.secondaryTextOnGlass,
                            fontSize = 12.sp
                        )
                    } else {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            maxItemsInEachRow = 4,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            availableTiles.forEach { id ->
                                Box(modifier = Modifier.width(74.dp)) {
                                    EditableTileCell(
                                        id = id,
                                        badgeIcon = Icons.Rounded.Add,
                                        badgeColor = Color(0xFF22C55E),
                                        isTopEight = false,
                                        onBadgeClick = {
                                            availableTiles = availableTiles - id
                                            activeTiles = (activeTiles + id).distinct()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))
            }
        }
    }
}

@Composable
private fun EditableTileCell(
    id: QuickTileId,
    badgeIcon: androidx.compose.ui.graphics.vector.ImageVector,
    badgeColor: Color,
    isTopEight: Boolean,
    onBadgeClick: () -> Unit
) {
    val palette = LocalOneUi9Palette.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.size(56.dp), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(if (isTopEight) palette.activeSurface else palette.tileCircleInactive),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = tileIconFor(id, isTopEight),
                    contentDescription = id.defaultLabel,
                    tint = if (isTopEight) palette.activeGlyph else palette.primaryTextOnGlass,
                    modifier = Modifier.size(21.dp)
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(badgeColor)
                    .clickable(onClick = onBadgeClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = badgeIcon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = id.defaultLabel,
            color = palette.primaryTextOnGlass,
            fontSize = 11.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SegmentOption(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val palette = LocalOneUi9Palette.current
    Box(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(50))
            .background(if (selected) palette.activeSurface else palette.iconWellInactive)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) palette.activeGlyph else palette.primaryTextOnGlass,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun PillButton(
    label: String,
    primary: Boolean = false,
    onClick: () -> Unit
) {
    val palette = LocalOneUi9Palette.current
    Box(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(50))
            .background(if (primary) palette.activeSurface else palette.iconWellInactive)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (primary) palette.activeGlyph else palette.primaryTextOnGlass,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
