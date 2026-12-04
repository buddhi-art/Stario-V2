package com.stario.launcher.controlpanel.ui.panel

import android.app.Dialog
import android.content.Context
import android.view.ViewGroup
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
                    activeSheet = activeSheet,
                    coversSystemStatusBar = true,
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

    @JvmStatic
    fun setDialogSystemStatusBarVisible(dialog: Dialog?, visible: Boolean) {
        val window = dialog?.window ?: return
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) {
            controller.show(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.statusBars())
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
