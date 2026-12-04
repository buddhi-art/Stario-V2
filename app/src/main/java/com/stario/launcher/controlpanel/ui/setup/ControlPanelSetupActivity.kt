package com.stario.launcher.controlpanel.ui.setup

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.stario.launcher.controlpanel.data.ControlPanelDataStore
import com.stario.launcher.controlpanel.overlay.ControlPanelHost
import com.stario.launcher.controlpanel.permissions.ControlPanelPermissions
import com.stario.launcher.controlpanel.permissions.PermissionChecklistState
import com.stario.launcher.controlpanel.permissions.PermissionId
import com.stario.launcher.controlpanel.permissions.PermissionStatusItem
import com.stario.launcher.controlpanel.root.PersistentRootShell
import kotlinx.coroutines.launch

class ControlPanelSetupActivity : ComponentActivity() {

    private lateinit var permissions: ControlPanelPermissions
    private lateinit var dataStore: ControlPanelDataStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        permissions = ControlPanelPermissions(applicationContext)
        dataStore = ControlPanelDataStore.getInstance(applicationContext)

        setContent {
            val dark = isSystemInDarkTheme()
            val colorScheme = if (dark) {
                darkColorScheme(
                    background = Color(0xFF111317),
                    surface = Color(0xFF1C2026),
                    onBackground = Color.White,
                    onSurface = Color.White,
                    primary = Color.White,
                    onPrimary = Color(0xFF1C1C1E)
                )
            } else {
                lightColorScheme(
                    background = Color(0xFFECEFF4),
                    surface = Color(0xFFDCE2EA),
                    onBackground = Color(0xFF1C1C1E),
                    onSurface = Color(0xFF1C1C1E),
                    primary = Color(0xFF1C1C1E),
                    onPrimary = Color.White
                )
            }

            MaterialTheme(colorScheme = colorScheme) {
                ControlPanelSetupScreen(
                    permissions = permissions,
                    dataStore = dataStore,
                    isDark = dark,
                    onBack = { finish() }
                )
            }
        }
    }
}

@Composable
private fun ControlPanelSetupScreen(
    permissions: ControlPanelPermissions,
    dataStore: ControlPanelDataStore,
    isDark: Boolean,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rootState by PersistentRootShell.state.collectAsState()
    val checklist by permissions.state.collectAsState()
    var busyMessage by remember { mutableStateOf<String?>(null) }

    val runtimeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissions.refresh()
    }

    LaunchedEffect(Unit) {
        if (rootState.status == PersistentRootShell.Status.UNKNOWN) {
            PersistentRootShell.warmUp()
        }
        permissions.refresh()
    }

    LaunchedEffect(rootState) {
        permissions.refresh()
    }

    LaunchedEffect(checklist.allRequiredGranted) {
        if (checklist.allRequiredGranted) {
            dataStore.setOnboardingCompleted(true)
            ControlPanelHost.ensureServiceRunning(context)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        permissions.refresh()
    }

    val bgColor = if (isDark) Color(0xFF0E1014) else Color(0xFFE5EAF0)
    val cardFill = if (isDark) Color(0xFF1C2027) else Color(0xFFFFFFFF)
    val cardBorder = if (isDark) Color(0xFF2E3540) else Color(0xFFD0D7E2)
    val primaryText = if (isDark) Color.White else Color(0xFF1C1C1E)
    val secondaryText = if (isDark) Color(0xFFB3BAC6) else Color(0xFF545B66)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = primaryText
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "One UI 9 Control Panel",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = primaryText
                        )
                        Text(
                            text = "Root shell & permission verification",
                            fontSize = 13.sp,
                            color = secondaryText
                        )
                    }
                    IconButton(
                        onClick = {
                            scope.launch {
                                busyMessage = "Verifying persistent root shell…"
                                PersistentRootShell.reverify()
                                permissions.refresh()
                                busyMessage = null
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Re-verify",
                            tint = primaryText
                        )
                    }
                }
            }

            item {
                RootSummaryCard(
                    checklist = checklist,
                    rootState = rootState,
                    isDark = isDark,
                    cardFill = cardFill,
                    cardBorder = cardBorder,
                    primaryText = primaryText,
                    secondaryText = secondaryText,
                    busyMessage = busyMessage,
                    onReverifyRoot = {
                        scope.launch {
                            busyMessage = "Checking libsu persistent shell…"
                            PersistentRootShell.reverify()
                            permissions.refresh()
                            busyMessage = null
                        }
                    },
                    onAutoGrantAllViaRoot = {
                        scope.launch {
                            busyMessage = "Granting all Control Panel permissions via root…"
                            PersistentRootShell.grantAllControlPanelPermissions(context)
                            permissions.refresh()
                            busyMessage = null
                        }
                    },
                    onRequestRuntimeAll = {
                        val missing = permissions.missingRuntimePermissions()
                        if (missing.isNotEmpty()) {
                            runtimeLauncher.launch(missing)
                        } else {
                            permissions.refresh()
                        }
                    }
                )
            }

            items(checklist.items, key = { it.id.name }) { item ->
                PermissionVerificationRow(
                    item = item,
                    rootGranted = rootState.isGranted,
                    isDark = isDark,
                    cardFill = cardFill,
                    cardBorder = cardBorder,
                    primaryText = primaryText,
                    secondaryText = secondaryText,
                    onActionClick = {
                        handlePermissionAction(
                            context = context,
                            id = item.id,
                            rootGranted = rootState.isGranted,
                            permissions = permissions,
                            onRunSuspend = { message, block ->
                                scope.launch {
                                    busyMessage = message
                                    block()
                                    permissions.refresh()
                                    busyMessage = null
                                }
                            },
                            onLaunchRuntime = { perms ->
                                if (perms.isNotEmpty()) {
                                    runtimeLauncher.launch(perms)
                                }
                            },
                            onLaunchSettings = { intent ->
                                context.startActivity(intent)
                            }
                        )
                    },
                    onOpenSettings = {
                        permissions.settingsIntentFor(item.id)?.let { context.startActivity(it) }
                    }
                )
            }

            item {
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun RootSummaryCard(
    checklist: PermissionChecklistState,
    rootState: PersistentRootShell.RootShellState,
    isDark: Boolean,
    cardFill: Color,
    cardBorder: Color,
    primaryText: Color,
    secondaryText: Color,
    busyMessage: String?,
    onReverifyRoot: () -> Unit,
    onAutoGrantAllViaRoot: () -> Unit,
    onRequestRuntimeAll: () -> Unit
) {
    val progress = if (checklist.totalCount == 0) 0f
    else checklist.grantedCount.toFloat() / checklist.totalCount.toFloat()

    val badgeGreen = Color(0xFF22C55E)
    val badgeRed = Color(0xFFEF4444)
    val statusColor = if (checklist.allRequiredGranted) badgeGreen else badgeRed

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(cardFill)
            .border(1.dp, cardBorder, RoundedCornerShape(26.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (checklist.allRequiredGranted) {
                        "Ready for Control Panel"
                    } else {
                        "${checklist.grantedCount} of ${checklist.totalCount} verified"
                    },
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = primaryText
                )
                Text(
                    text = when (rootState.status) {
                        PersistentRootShell.Status.GRANTED ->
                            "Persistent libsu active (${rootState.provider}, ${rootState.lastLatencyMs}ms)"
                        PersistentRootShell.Status.CHECKING -> "Connecting persistent root shell…"
                        else -> "Root shell not granted — tap Verify Root"
                    },
                    fontSize = 13.sp,
                    color = secondaryText
                )
            }

            VerificationBadge(granted = checklist.allRequiredGranted, accentColor = statusColor)
        }

        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(50)),
            color = if (checklist.allRequiredGranted) badgeGreen else primaryText,
            trackColor = if (isDark) Color(0x33FFFFFF) else Color(0x22000000)
        )

        if (busyMessage != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = primaryText
                )
                Text(text = busyMessage, fontSize = 12.sp, color = secondaryText)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (rootState.isGranted) {
                Button(
                    onClick = onAutoGrantAllViaRoot,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isDark) Color.White else Color(0xFF1C1C1E),
                        contentColor = if (isDark) Color(0xFF1C1C1E) else Color.White
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoFixHigh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Auto-Grant via Root", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                Button(
                    onClick = onReverifyRoot,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isDark) Color.White else Color(0xFF1C1C1E),
                        contentColor = if (isDark) Color(0xFF1C1C1E) else Color.White
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Terminal,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Grant / Verify Root", maxLines = 1)
                }
            }

            OutlinedButton(
                onClick = onRequestRuntimeAll,
                shape = RoundedCornerShape(50)
            ) {
                Text("Runtime", color = primaryText, maxLines = 1)
            }
        }

        val canPreviewOverlay = checklist.items.any {
            (it.id == PermissionId.OVERLAY || it.id == PermissionId.ACCESSIBILITY_SERVICE) && it.granted
        }
        if (canPreviewOverlay) {
            val ctx = LocalContext.current
            OutlinedButton(
                onClick = {
                    ControlPanelHost.ensureServiceRunning(ctx)
                    ControlPanelHost.open(ctx)
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(50)
            ) {
                Text("Open Control Panel Overlay", color = primaryText)
            }
        }
    }
}

@Composable
private fun PermissionVerificationRow(
    item: PermissionStatusItem,
    rootGranted: Boolean,
    isDark: Boolean,
    cardFill: Color,
    cardBorder: Color,
    primaryText: Color,
    secondaryText: Color,
    onActionClick: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val green = Color(0xFF22C55E)
    val red = Color(0xFFEF4444)
    val badgeColor = if (item.granted) green else red
    val iconWellColor = if (item.granted) {
        if (isDark) Color.White else Color(0xFF1C1C1E)
    } else {
        if (isDark) Color(0xFF2C333E) else Color(0xFFE4E9F0)
    }
    val iconTint = if (item.granted) {
        if (isDark) Color(0xFF1C1C1E) else Color.White
    } else {
        primaryText
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(cardFill)
            .border(1.dp, cardBorder, RoundedCornerShape(24.dp))
            .clickable(onClick = onActionClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(iconWellColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = iconFor(item.id),
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = item.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (!item.required) {
                    Surface(
                        color = if (isDark) Color(0xFF2C333E) else Color(0xFFE8EDF3),
                        shape = RoundedCornerShape(50)
                    ) {
                        Text(
                            text = "Optional",
                            fontSize = 10.sp,
                            color = secondaryText,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Text(
                text = if (item.statusDetail.isNotEmpty()) item.statusDetail else item.description,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = secondaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.width(10.dp))

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            VerificationBadge(granted = item.granted, accentColor = badgeColor)
            if (!item.granted) {
                Text(
                    text = if (item.id == PermissionId.ROOT_SHELL) {
                        "Verify"
                    } else if (rootGranted) {
                        "Grant"
                    } else {
                        "Settings"
                    },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = primaryText,
                    modifier = Modifier.clickable {
                        if (item.id != PermissionId.ROOT_SHELL && !rootGranted) {
                            onOpenSettings()
                        } else {
                            onActionClick()
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun VerificationBadge(granted: Boolean, accentColor: Color) {
    val badgeBg = if (granted) Color(0xFF1A3A27) else Color(0xFF3E1D21)
    val textFg = if (granted) Color(0xFF4ADE80) else Color(0xFFF87171)
    Surface(
        color = badgeBg,
        shape = RoundedCornerShape(50)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.Close,
                contentDescription = if (granted) "Granted" else "Missing",
                tint = textFg,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = if (granted) "OK" else "Needed",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = textFg
            )
        }
    }
}

private fun iconFor(id: PermissionId): ImageVector = when (id) {
    PermissionId.ROOT_SHELL -> Icons.Rounded.Terminal
    PermissionId.OVERLAY -> Icons.Rounded.Layers
    PermissionId.WRITE_SETTINGS -> Icons.Rounded.Tune
    PermissionId.NOTIFICATION_LISTENER -> Icons.Rounded.NotificationsActive
    PermissionId.ACCESSIBILITY_SERVICE -> Icons.Rounded.AccessibilityNew
    PermissionId.DND_POLICY -> Icons.Rounded.DoNotDisturbOn
    PermissionId.CAMERA -> Icons.Rounded.CameraAlt
    PermissionId.BLUETOOTH -> Icons.Rounded.Bluetooth
    PermissionId.LOCATION -> Icons.Rounded.LocationOn
    PermissionId.POST_NOTIFICATIONS -> Icons.Rounded.Notifications
}

private fun handlePermissionAction(
    context: android.content.Context,
    id: PermissionId,
    rootGranted: Boolean,
    permissions: ControlPanelPermissions,
    onRunSuspend: (String, suspend () -> Unit) -> Unit,
    onLaunchRuntime: (Array<String>) -> Unit,
    onLaunchSettings: (Intent) -> Unit
) {
    when (id) {
        PermissionId.ROOT_SHELL -> {
            onRunSuspend("Verifying persistent root shell…") {
                PersistentRootShell.reverify()
            }
        }
        PermissionId.OVERLAY -> {
            if (rootGranted) {
                onRunSuspend("Granting overlay permission via root…") {
                    PersistentRootShell.grantOverlayPermission(context)
                }
            } else {
                permissions.settingsIntentFor(id)?.let(onLaunchSettings)
            }
        }
        PermissionId.WRITE_SETTINGS -> {
            if (rootGranted) {
                onRunSuspend("Granting write settings permission via root…") {
                    PersistentRootShell.grantWriteSettingsPermission(context)
                }
            } else {
                permissions.settingsIntentFor(id)?.let(onLaunchSettings)
            }
        }
        PermissionId.NOTIFICATION_LISTENER -> {
            if (rootGranted) {
                onRunSuspend("Enabling notification listener via root…") {
                    PersistentRootShell.grantNotificationListener(context)
                }
            } else {
                permissions.settingsIntentFor(id)?.let(onLaunchSettings)
            }
        }
        PermissionId.ACCESSIBILITY_SERVICE -> {
            if (rootGranted) {
                onRunSuspend("Enabling accessibility service via root…") {
                    PersistentRootShell.grantAccessibilityService(context)
                }
            } else {
                permissions.settingsIntentFor(id)?.let(onLaunchSettings)
            }
        }
        PermissionId.DND_POLICY -> {
            if (rootGranted) {
                onRunSuspend("Granting DND policy access via root…") {
                    PersistentRootShell.grantDndPolicyAccess(context)
                }
            } else {
                permissions.settingsIntentFor(id)?.let(onLaunchSettings)
            }
        }
        PermissionId.CAMERA,
        PermissionId.BLUETOOTH,
        PermissionId.LOCATION,
        PermissionId.POST_NOTIFICATIONS -> {
            if (rootGranted) {
                onRunSuspend("Granting runtime permissions via root…") {
                    PersistentRootShell.grantRuntimePermissions(context)
                }
            } else {
                val perms = permissions.runtimePermissionsFor(id)
                if (perms.isNotEmpty()) {
                    onLaunchRuntime(perms)
                } else {
                    permissions.settingsIntentFor(id)?.let(onLaunchSettings)
                }
            }
        }
    }
}
