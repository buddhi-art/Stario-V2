package com.stario.launcher.controlpanel.ui.panel

import android.app.Dialog
import android.content.Context
import android.os.Build
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.util.Log
import androidx.core.view.WindowCompat
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.stario.launcher.controlpanel.data.ControlPanelDataStore
import com.stario.launcher.controlpanel.data.PanelPullDownStyle
import com.stario.launcher.controlpanel.data.SystemControlStateRepository
import com.stario.launcher.controlpanel.overlay.ControlPanelHost

private const val TAG = "QuickSettingsComposeBridge"

/**
 * Hosts the One UI 9 Compose Control Panel inside Stario's TOP_SHEET dialog
 * when pulling down on the home screen, backed by the live [SystemControlStateRepository].
 */
object QuickSettingsComposeBridge {

    @JvmStatic
    fun createSheetComposeView(
        context: Context,
        onDismissRequest: Runnable
    ): SheetControlPanelHolder {
        val progressState = mutableFloatStateOf(1f)
        val repo = SystemControlStateRepository.getInstance(context)
        val actions = ControlPanelHost.createActions(context) {
            onDismissRequest.run()
        }
        val composeView = ComposeView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                DisposableEffect(repo) {
                    repo.acquireObserver()
                    onDispose {
                        repo.releaseObserver()
                    }
                }
                val uiState by repo.uiState.collectAsState()
                val activeSheet by ControlPanelHost.activeSheet.collectAsState()
                OneUi9ControlPanel(
                    state = uiState,
                    actions = actions,
                    progressProvider = { progressState.floatValue },
                    translateWithProgress = false,
                    mediaProgressFlow = ControlPanelHost.mediaProgressFlow(context),
                    activeSheet = activeSheet,
                    coversSystemStatusBar = true,
                    statusBarInsetPx = resolveStatusBarInsetPx(context),
                    onCloseSheet = { ControlPanelHost.closeSheet() },
                    onDismissPanelImmediate = {
                        ControlPanelHost.closeSheet()
                        onDismissRequest.run()
                    },
                    onDragDismissEnd = { totalDy ->
                        if (totalDy < -48f) {
                            onDismissRequest.run()
                        }
                    },
                    onSwitchToNotifications = {
                        if (ControlPanelDataStore.getInstance(context).currentConfig.pullDownStyle == PanelPullDownStyle.SEPARATE) {
                            ControlPanelHost.closeSheet()
                            onDismissRequest.run()
                            ControlPanelHost.expandNotificationShade(context)
                        }
                    }
                )
            }
        }
        return SheetControlPanelHolder(composeView, progressState)
    }

    /**
     * Height of the system status bar in pixels, resolved from the platform resources so the
     * panel content starts below the live status bar icons (Pixel OS keeps the bar visible).
     */
    @JvmStatic
    fun resolveStatusBarInsetPx(context: Context): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val windowManager = context.getSystemService(WindowManager::class.java)
                return windowManager.currentWindowMetrics.windowInsets
                    .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
                    .top
            } catch (_: Throwable) {
                // Fall through to the platform dimension below.
            }
        }

        // API 29 has no supported status-bar height query without a View.
        @Suppress("DiscouragedApi", "InternalInsetResource")
        val resources = context.resources
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) {
            resources.getDimensionPixelSize(resId)
        } else {
            (26 * resources.displayMetrics.density).toInt()
        }
    }

    @JvmStatic
    fun applyStatusBarAppearance(dialog: Dialog?, darkPanel: Boolean) {
        val window = dialog?.window ?: return
        try {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = !darkPanel
            controller.isAppearanceLightNavigationBars = !darkPanel
        } catch (t: Throwable) {
            Log.w(TAG, "applyStatusBarAppearance: non-fatal failure", t)
        }
    }

    class SheetControlPanelHolder(
        @JvmField val view: ComposeView,
        private val progressState: MutableFloatState
    ) {
        fun updateSlideProgress(fraction: Float) {
            progressState.floatValue = fraction.coerceIn(0f, 1f)
        }
    }
}
