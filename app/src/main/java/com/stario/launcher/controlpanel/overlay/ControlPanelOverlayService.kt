package com.stario.launcher.controlpanel.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.stario.launcher.R
import com.stario.launcher.controlpanel.data.ControlPanelConfig
import com.stario.launcher.controlpanel.data.ControlPanelDataStore
import com.stario.launcher.controlpanel.data.PanelPullDownStyle
import com.stario.launcher.controlpanel.data.SystemControlStateRepository
import com.stario.launcher.controlpanel.data.TriggerSide
import com.stario.launcher.controlpanel.ui.panel.OneUi9ControlPanel
import com.stario.launcher.controlpanel.ui.setup.ControlPanelSetupActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Foreground WindowManager host service for the One UI 9 Control Panel overlay.
 *
 * Hosts:
 * 1. Dual Shade swipe trigger strips, anchored directly below the system status bar (the status
 *    bar window owns the very top edge on AOSP/Pixel OS): the Control Panel side tracks the
 *    finger 1:1, while the Notification side (in [PanelPullDownStyle.SEPARATE]) expands the
 *    system Notification Shade.
 * 2. A 100% opaque, GPU-translated Compose panel. The composition is built once while the main
 *    thread is idle and kept alive; showing the panel only attaches a window and animates it, so
 *    no composition or system reads ever happen inside the pull gesture.
 */
class ControlPanelOverlayService : Service(), ControlPanelHost.HostDelegate {

    companion object {
        private const val TAG = "ControlPanelOverlay"
        const val ACTION_START_TRIGGER = "com.stario.launcher.controlpanel.START_TRIGGER"
        const val ACTION_OPEN_PANEL = "com.stario.launcher.controlpanel.OPEN_PANEL"
        const val ACTION_DISMISS_PANEL = "com.stario.launcher.controlpanel.DISMISS_PANEL"

        private const val CHANNEL_ID = "stario_control_panel_host"
        private const val NOTIFICATION_ID = 9042
        /** How long the inert warm-up window stays attached while Compose builds its first frame. */
        private const val WARM_SETTLE_DELAY_MS = 350L

        /** Cached animator-scale reads (accessibility "remove animations"). */
        private const val ANIMATOR_SCALE_CACHE_MS = 1500L

        private const val MIN_TRIGGER_HEIGHT_DP = 24
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var activeWindowManager: WindowManager
    private lateinit var dataStore: ControlPanelDataStore
    private lateinit var stateRepo: SystemControlStateRepository
    private lateinit var lifecycleOwner: ControlPanelOverlayLifecycleOwner

    private var triggerView: EdgeTriggerView? = null
    private var triggerParams: WindowManager.LayoutParams? = null
    private var triggerWindowManager: WindowManager? = null

    private var notificationTriggerView: NotificationEdgeTriggerView? = null
    private var notificationTriggerParams: WindowManager.LayoutParams? = null
    private var notificationTriggerWindowManager: WindowManager? = null

    private var panelContainer: PanelOverlayRoot? = null
    private var panelWindowManager: WindowManager? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelWarm = false
    private var panelWindowAttached = false
    private var panelVisible = false

    /** Bumped on every show/hide so delayed callbacks can tell they belong to an older panel. */
    private var panelGeneration = 0
    private var warmUpScheduled = false

    @Volatile
    private var overlayPermissionGranted = false

    @Volatile
    private var serviceDestroyed = false

    private val revealProgress = mutableFloatStateOf(0f)
    private val topInsetPx = mutableIntStateOf(0)
    private var settleAnimator: SpringAnimation? = null
    private var currentConfig = ControlPanelConfig()

    private val systemDialogReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF,
                Intent.ACTION_CLOSE_SYSTEM_DIALOGS -> if (panelVisible) dismissPanelImmediate()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        refreshOverlayPermission()
        activeWindowManager = resolveWindowManager()
        dataStore = ControlPanelDataStore.getInstance(applicationContext)
        stateRepo = SystemControlStateRepository.getInstance(applicationContext)
        lifecycleOwner = ControlPanelOverlayLifecycleOwner()

        ControlPanelHost.attachDelegate(this)
        ControlPanelHost.syncThemeFromContext(this)
        registerSystemDialogReceiver()
        startAsForeground()

        // Compose the panel once, off the gesture path, so the first pull-down is already warm.
        scheduleWarmUp()

        serviceScope.launch {
            dataStore.configFlow.collectLatest { cfg ->
                currentConfig = cfg
                topInsetPx.intValue = resolveStatusBarHeightPx()
                if (cfg.overlayEnabled) {
                    ensureTriggerAttached()
                    updateTriggerGeometry(cfg)
                    scheduleWarmUp()
                } else {
                    dismissPanelImmediate()
                    detachPanelWindow()
                    detachTrigger()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        refreshOverlayPermission()
        activeWindowManager = resolveWindowManager()
        if (!canAttachOverlay()) {
            detachPanelWindow()
            detachTrigger()
            // Nothing can be drawn without a permission source; don't keep a foreground service
            // alive in a permanently unusable state.
            if (ControlPanelHost.getAccessibilityService() == null) {
                stopSelf()
            }
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_OPEN_PANEL -> openPanelAnimated()
            ACTION_DISMISS_PANEL -> dismissPanelAnimated()
            else -> {
                if (currentConfig.overlayEnabled) {
                    ensureTriggerAttached()
                    scheduleWarmUp()
                }
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshOverlayPermission()
        ControlPanelHost.syncThemeFromContext(this)
        topInsetPx.intValue = resolveStatusBarHeightPx()
        updateTriggerGeometry(currentConfig)
    }

    override fun onDestroy() {
        serviceDestroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        cancelAnimations()
        unregisterSystemDialogReceiver()
        detachPanelWindow()
        detachTrigger()
        lifecycleOwner.onDestroy()
        ControlPanelHost.attachDelegate(null)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ── HostDelegate ───────────────────────────────────────────────────────────

    override fun openPanelAnimated() {
        refreshOverlayPermission()
        if (!canAttachOverlay()) return
        cancelAnimations()
        showPanelWindow()
        if (!panelVisible) return
        animateProgressTo(target = 1f, initialVelocityPerSec = 0f)
    }

    override fun dismissPanelAnimated() {
        if (!panelVisible) return
        cancelAnimations()
        animateProgressTo(target = 0f, initialVelocityPerSec = 0f) {
            hidePanelWindow()
        }
    }

    override fun beginInteractiveDrag() {
        refreshOverlayPermission()
        if (!canAttachOverlay()) return
        cancelAnimations()
        showPanelWindow()
    }

    override fun updateInteractiveDrag(progress: Float) {
        revealProgress.floatValue = progress.coerceIn(0f, 1f)
    }

    override fun endInteractiveDrag(velocityYPx: Float) {
        if (!panelVisible) return
        val density = resources.displayMetrics.density
        val flingThresholdPxPerSec = 650f * density
        val openDistancePx = openDistancePx()
        val shouldOpen = velocityYPx > flingThresholdPxPerSec ||
            (velocityYPx >= -flingThresholdPxPerSec && revealProgress.floatValue >= 0.30f)

        val velocityProgressPerSec = (velocityYPx / openDistancePx).coerceIn(-6f, 6f)
        if (shouldOpen) {
            animateProgressTo(target = 1f, initialVelocityPerSec = velocityProgressPerSec)
        } else {
            animateProgressTo(target = 0f, initialVelocityPerSec = velocityProgressPerSec) {
                hidePanelWindow()
            }
        }
    }

    override fun onAccessibilityStateChanged() {
        serviceScope.launch {
            refreshOverlayPermission()
            activeWindowManager = resolveWindowManager()
            detachTrigger()
            if (currentConfig.overlayEnabled && canAttachOverlay()) {
                ensureTriggerAttached()
            }

            if (!canAttachOverlay() && ControlPanelHost.getAccessibilityService() == null) {
                detachPanelWindow()
                detachTrigger()
                stopSelf()
                return@launch
            }

            if (!panelWindowAttached) {
                scheduleWarmUp()
                return@launch
            }

            // A window's type cannot be updated in place, so only rebuild it if the resolved type
            // actually changed (e.g. the overlay permission was granted). Accessibility merely
            // connecting/disconnecting must not disturb an open panel or its inline sheet.
            if (panelParams?.type == resolveWindowType()) {
                return@launch
            }

            val wasVisible = panelVisible
            detachPanelWindow()
            scheduleWarmUp()
            if (wasVisible) {
                showPanelWindow()
                animateProgressTo(1f, 0f)
            }
        }
    }

    // ── Overlay Window Management ──────────────────────────────────────────────

    private fun resolveWindowType(): Int {
        // A normal application overlay takes input focus (so BACK works) and behaves
        // consistently across AOSP / Pixel OS builds. The accessibility overlay is only used as a
        // fallback when the "display over other apps" permission is not granted.
        // Uses the cached permission so the gate (canAttachOverlay) and the window type can never
        // disagree and strand the panel in a "opens nothing" state.
        return if (overlayPermissionGranted) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        }
    }

    private fun resolveWindowManager(): WindowManager {
        // Application overlays are added through the service's own window manager; only the
        // accessibility overlay type needs the accessibility service's window manager instance.
        val a11y = ControlPanelHost.getAccessibilityService()
        val useA11yWindowManager =
            a11y != null && resolveWindowType() == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        return if (useA11yWindowManager) {
            a11y.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        } else {
            getSystemService(Context.WINDOW_SERVICE) as WindowManager
        }
    }

    private fun refreshOverlayPermission() {
        overlayPermissionGranted = try {
            Settings.canDrawOverlays(this)
        } catch (t: Throwable) {
            Log.w(TAG, "refreshOverlayPermission: non-fatal failure", t)
            false
        }
    }

    private fun canAttachOverlay(): Boolean {
        return ControlPanelHost.getAccessibilityService() != null || overlayPermissionGranted
    }

    /**
     * Distance the finger must travel for a full reveal. Using the display height keeps the panel
     * locked 1:1 to the finger, exactly like the stock shade, instead of out-running it.
     */
    private fun openDistancePx(): Float =
        resources.displayMetrics.heightPixels.coerceAtLeast(1).toFloat()

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureTriggerAttached() {
        if (!canAttachOverlay()) return

        val wm = resolveWindowManager()
        activeWindowManager = wm
        if (triggerView == null) {
            val view = EdgeTriggerView(this)
            val params = buildTriggerLayoutParams(currentConfig)
            try {
                wm.addView(view, params)
                triggerView = view
                triggerParams = params
                triggerWindowManager = wm
                view.visibility = View.VISIBLE
            } catch (t: Throwable) {
                Log.w(TAG, "ensureTriggerAttached: non-fatal failure", t)
                triggerView = null
                triggerParams = null
                triggerWindowManager = null
            }
        }

        ensureNotificationTriggerState(currentConfig, wm)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureNotificationTriggerState(config: ControlPanelConfig, wm: WindowManager) {
        val wantsDualShadeTrigger = config.overlayEnabled &&
            config.pullDownStyle == PanelPullDownStyle.SEPARATE &&
            config.triggerSide != TriggerSide.FULL_TOP

        if (!wantsDualShadeTrigger) {
            detachNotificationTrigger()
            return
        }

        val existing = notificationTriggerView
        val params = buildNotificationTriggerLayoutParams(config)
        if (existing == null) {
            val view = NotificationEdgeTriggerView(this)
            try {
                wm.addView(view, params)
                notificationTriggerView = view
                notificationTriggerParams = params
                notificationTriggerWindowManager = wm
                view.visibility = View.VISIBLE
            } catch (t: Throwable) {
                Log.w(TAG, "ensureNotificationTriggerState: non-fatal failure", t)
                notificationTriggerView = null
                notificationTriggerParams = null
                notificationTriggerWindowManager = null
            }
        } else {
            notificationTriggerParams = params
            safeUpdateViewLayout(notificationTriggerWindowManager ?: wm, existing, params)
        }
    }

    private fun detachTrigger() {
        val view = triggerView
        if (view != null) {
            val wm = triggerWindowManager ?: activeWindowManager
            try {
                wm.removeViewImmediate(view)
            } catch (t: Throwable) {
                Log.w(TAG, "detachTrigger: non-fatal failure", t)
            }
            triggerView = null
            triggerParams = null
            triggerWindowManager = null
        }
        detachNotificationTrigger()
    }

    private fun detachNotificationTrigger() {
        val view = notificationTriggerView ?: return
        val wm = notificationTriggerWindowManager ?: activeWindowManager
        try {
            wm.removeViewImmediate(view)
        } catch (t: Throwable) {
            Log.w(TAG, "detachNotificationTrigger: non-fatal failure", t)
        }
        notificationTriggerView = null
        notificationTriggerParams = null
        notificationTriggerWindowManager = null
    }

    private fun updateTriggerGeometry(config: ControlPanelConfig) {
        val wm = triggerWindowManager ?: activeWindowManager
        val view = triggerView
        if (view != null) {
            val params = buildTriggerLayoutParams(config)
            triggerParams = params
            safeUpdateViewLayout(wm, view, params)
        }
        ensureNotificationTriggerState(config, wm)
    }

    private fun buildNotificationTriggerLayoutParams(config: ControlPanelConfig): WindowManager.LayoutParams {
        val metrics = resources.displayMetrics
        val stripWidth = (metrics.widthPixels * config.triggerWidthFraction)
            .roundToInt()
            .coerceIn((72 * metrics.density).roundToInt(), metrics.widthPixels)
        val stripHeight = maxOf(
            (config.triggerHeightDp * metrics.density).roundToInt(),
            (MIN_TRIGGER_HEIGHT_DP * metrics.density).roundToInt()
        )
        val oppositeGravity = if (config.triggerSide == TriggerSide.LEFT) Gravity.END else Gravity.START

        return WindowManager.LayoutParams(
            stripWidth,
            stripHeight,
            resolveWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or oppositeGravity
            // The status bar window always sits above app-level overlays and owns the very top
            // edge of the display. Anchoring the strip directly below it is the only placement
            // that reliably receives the swipe on AOSP / Pixel OS.
            y = resolveStatusBarHeightPx()
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun resolveStatusBarHeightPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val metrics = getSystemService(WindowManager::class.java).currentWindowMetrics
                return metrics.windowInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.statusBars()
                ).top
            } catch (t: Throwable) {
                Log.w(TAG, "resolveStatusBarHeightPx: falling back to platform dimension", t)
            }
        }

        // API 29 has no supported way to query the status bar height without a View; the platform
        // dimension is the only option left there.
        @Suppress("DiscouragedApi", "InternalInsetResource")
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) {
            resources.getDimensionPixelSize(resId)
        } else {
            (36 * resources.displayMetrics.density).roundToInt()
        }
    }

    private fun buildTriggerLayoutParams(config: ControlPanelConfig): WindowManager.LayoutParams {
        val metrics = resources.displayMetrics
        val effectiveSide = if (config.pullDownStyle == PanelPullDownStyle.TOGETHER) {
            TriggerSide.FULL_TOP
        } else {
            config.triggerSide
        }
        val stripWidth = (metrics.widthPixels * config.triggerWidthFraction)
            .roundToInt()
            .coerceIn((72 * metrics.density).roundToInt(), metrics.widthPixels)
        val stripHeight = maxOf(
            (config.triggerHeightDp * metrics.density).roundToInt(),
            (MIN_TRIGGER_HEIGHT_DP * metrics.density).roundToInt()
        )
        val gravityHorizontal = when (effectiveSide) {
            TriggerSide.LEFT -> Gravity.START
            TriggerSide.RIGHT -> Gravity.END
            TriggerSide.FULL_TOP -> Gravity.FILL_HORIZONTAL
        }

        return WindowManager.LayoutParams(
            if (effectiveSide == TriggerSide.FULL_TOP) WindowManager.LayoutParams.MATCH_PARENT else stripWidth,
            stripHeight,
            resolveWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or gravityHorizontal
            y = resolveStatusBarHeightPx()
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun buildPanelWindowParams(visible: Boolean): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (!visible) {
            // Hidden windows must be completely inert: no touches, no focus, no pixels.
            flags = flags or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            resolveWindowType(),
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            alpha = if (visible) 1f else 0f
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Edge-to-edge: system bar insets must never resize the overlay window.
                setFitInsetsTypes(0)
                setFitInsetsSides(0)
                setFitInsetsIgnoringVisibility(true)
            }
        }
    }

    /**
     * Warms the panel on the main thread's next idle slot. Doing it while the message queue is
     * empty means the one-time composition cost cannot land inside a frame the user is watching
     * (launcher animation, scroll, app transition). The touch-down path remains as a fallback.
     */
    private fun scheduleWarmUp() {
        if (warmUpScheduled || panelWarm) return
        warmUpScheduled = true
        Looper.myQueue().addIdleHandler {
            warmUpScheduled = false
            if (!serviceDestroyed && !panelWarm && !panelVisible) {
                ensurePanelWarm()
            }
            false
        }
    }

    /**
     * Composes the panel once. Compose only builds its tree while the view is attached, so this
     * briefly attaches an inert (alpha 0, non-touchable) window and removes it again once the
     * first frame has been composed. The composition survives detachment, which is what makes the
     * next pull-down cheap: window add + measure + layout only, never a 1,450-line re-inflation.
     */
    private fun ensurePanelWarm() {
        if (serviceDestroyed || panelWarm || !canAttachOverlay()) return

        topInsetPx.intValue = resolveStatusBarHeightPx()
        val root = panelContainer ?: createPanelRoot().also { panelContainer = it }
        if (!attachPanelWindow(root)) return

        panelWarm = true
        mainHandler.postDelayed({ releasePanelWindowIfIdle() }, WARM_SETTLE_DELAY_MS)
    }

    /**
     * Attaches the overlay window in its inert state (used by the warm-up pass and by the
     * touch-down preparation of a pull gesture).
     */
    private fun attachPanelWindow(root: PanelOverlayRoot): Boolean {
        if (panelWindowAttached) return true
        val wm = resolveWindowManager()
        activeWindowManager = wm
        val params = buildPanelWindowParams(visible = false)
        return try {
            wm.addView(root, params)
            panelWindowManager = wm
            panelParams = params
            panelWindowAttached = true
            true
        } catch (t: Throwable) {
            Log.w(TAG, "attachPanelWindow: non-fatal failure", t)
            panelWindowManager = null
            panelParams = null
            panelWindowAttached = false
            false
        }
    }

    /** Touch-down preparation: composition and window are ready before the finger travels. */
    private fun preparePanelForGesture() {
        refreshOverlayPermission()
        if (!canAttachOverlay()) return
        ensurePanelWarm()
        val root = panelContainer ?: return
        attachPanelWindow(root)
    }

    private fun releasePanelWindowIfIdle() {
        if (panelVisible) return
        removePanelWindow()
    }

    private fun removePanelWindow() {
        if (!panelWindowAttached) return
        val root = panelContainer
        val wm = panelWindowManager ?: activeWindowManager
        if (root != null) {
            try {
                wm.removeViewImmediate(root)
            } catch (t: Throwable) {
                Log.w(TAG, "removePanelWindow: non-fatal failure", t)
            }
        }
        panelWindowAttached = false
        panelWindowManager = null
        panelParams = null
    }

    private fun showPanelWindow() {
        if (!canAttachOverlay()) return
        ensurePanelWarm()
        val root = panelContainer ?: return
        if (!attachPanelWindow(root)) return
        if (panelVisible) return

        panelVisible = true
        panelGeneration++
        applyPanelWindowState()
        root.isFocusable = true
        root.isFocusableInTouchMode = true
        root.requestFocus()
        // Focusability was changed through a relayout, so re-request on the next frame once the
        // window manager has re-evaluated input focus.
        root.post { if (panelVisible) root.requestFocus() }
        stateRepo.acquireObserver()
        applyStatusBarAppearance(stateRepo.uiState.value.darkMode)
        ControlPanelHost.setOverlayVisible(true)
    }

    private fun hidePanelWindow() {
        if (!panelVisible) return
        panelVisible = false
        panelGeneration++
        revealProgress.floatValue = 0f
        releasePanelWindowIfIdle()
        stateRepo.releaseObserver()
        ControlPanelHost.closeSheet()
        ControlPanelHost.setOverlayVisible(false)
    }

    private fun dismissPanelImmediate() {
        cancelAnimations()
        hidePanelWindow()
    }

    /**
     * Keeps the live status bar icons legible against the panel's opaque palette. Without this the
     * bar keeps whatever appearance the app behind it asked for, which reads as broken contrast on
     * Pixel OS when the panel theme and that app disagree.
     */
    private fun applyStatusBarAppearance(darkPanel: Boolean) {
        val root = panelContainer ?: return
        if (!panelWindowAttached) return
        try {
            @Suppress("DEPRECATION")
            val controller = ViewCompat.getWindowInsetsController(root) ?: return
            controller.isAppearanceLightStatusBars = !darkPanel
            controller.isAppearanceLightNavigationBars = !darkPanel
        } catch (t: Throwable) {
            Log.w(TAG, "applyStatusBarAppearance: non-fatal failure", t)
        }
    }

    private fun applyPanelWindowState() {
        val root = panelContainer ?: return
        val wm = panelWindowManager ?: return
        val params = buildPanelWindowParams(panelVisible)
        panelParams = params
        try {
            wm.updateViewLayout(root, params)
        } catch (t: Throwable) {
            Log.w(TAG, "applyPanelWindowState: non-fatal failure", t)
        }
    }

    /**
     * Removes the overlay window but keeps the composition alive. Used when the window type has to
     * change (accessibility overlay <-> application overlay) and when the feature is turned off.
     */
    private fun detachPanelWindow() {
        cancelAnimations()
        if (panelVisible) {
            panelVisible = false
            stateRepo.releaseObserver()
            ControlPanelHost.setOverlayVisible(false)
        }
        revealProgress.floatValue = 0f
        removePanelWindow()
        ControlPanelHost.closeSheet()
    }

    private fun createPanelRoot(): PanelOverlayRoot {
        val root = PanelOverlayRoot(this)
        lifecycleOwner.attachToView(root)
        lifecycleOwner.onShow()

        val composeView = ComposeView(this).apply {
            // The composition must survive the window being detached (accessibility overlay type
            // changes) and outlive individual open/close cycles. Only the service destroys it.
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val state by stateRepo.uiState.collectAsState()
                val activeSheet by ControlPanelHost.activeSheet.collectAsState()
                val topInset = topInsetPx.intValue
                val actions = remember { ControlPanelHost.createActions(this@ControlPanelOverlayService) }

                LaunchedEffect(state.darkMode) {
                    if (panelVisible) {
                        applyStatusBarAppearance(state.darkMode)
                    }
                }

                OneUi9ControlPanel(
                    state = state,
                    actions = actions,
                    progressProvider = { revealProgress.floatValue },
                    translateWithProgress = true,
                    activeSheet = activeSheet,
                    coversSystemStatusBar = true,
                    statusBarInsetPx = topInset,
                    mediaProgressFlow = ControlPanelHost.mediaProgressFlow(this@ControlPanelOverlayService),
                    onCloseSheet = { ControlPanelHost.closeSheet() },
                    onDismissPanelImmediate = {
                        ControlPanelHost.closeSheet()
                        dismissPanelAnimated()
                    },
                    onDragDismissDelta = { dy ->
                        val next = (revealProgress.floatValue + dy / openDistancePx()).coerceIn(0f, 1f)
                        updateInteractiveDrag(next)
                    },
                    onDragDismissEnd = { totalDy ->
                        if (totalDy < -48f || revealProgress.floatValue < 0.72f) {
                            animateProgressTo(0f, -1.5f) { hidePanelWindow() }
                        } else {
                            animateProgressTo(1f, 1.5f)
                        }
                    },
                    onSwitchToNotifications = {
                        if (currentConfig.pullDownStyle == PanelPullDownStyle.SEPARATE) {
                            // Hand off to the real shade in one motion: start the system expansion
                            // and drop our window behind it instead of running two closing springs.
                            val handoffGeneration = panelGeneration
                            ControlPanelHost.expandNotificationShade(this@ControlPanelOverlayService)
                            mainHandler.postDelayed({
                                if (panelVisible && panelGeneration == handoffGeneration) {
                                    dismissPanelImmediate()
                                }
                            }, 280L)
                        }
                    }
                )
            }
        }
        root.addView(
            composeView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        return root
    }

    private fun animateProgressTo(
        target: Float,
        initialVelocityPerSec: Float,
        onComplete: (() -> Unit)? = null
    ) {
        cancelAnimations()

        // Respect the system "remove animations" accessibility setting, exactly like SystemUI.
        if (!systemAnimationsEnabled()) {
            revealProgress.floatValue = target.coerceIn(0f, 1f)
            onComplete?.invoke()
            return
        }

        val holder = androidx.dynamicanimation.animation.FloatValueHolder(revealProgress.floatValue * 1000f)
        val spring = SpringAnimation(holder).apply {
            spring = SpringForce(target * 1000f).apply {
                dampingRatio = SpringForce.DAMPING_RATIO_NO_BOUNCY
                stiffness = 480f
            }
            setStartVelocity(initialVelocityPerSec * 1000f)
            setMinimumVisibleChange(1f)
            addUpdateListener { _, value, _ ->
                revealProgress.floatValue = (value / 1000f).coerceIn(0f, 1f)
            }
            addEndListener { _, canceled, _, _ ->
                if (!canceled) {
                    revealProgress.floatValue = target
                    onComplete?.invoke()
                }
            }
        }
        settleAnimator = spring
        spring.start()
    }

    private var animationsEnabledCache = true
    private var animationsEnabledCachedAtMs = 0L

    private fun systemAnimationsEnabled(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - animationsEnabledCachedAtMs < ANIMATOR_SCALE_CACHE_MS) {
            return animationsEnabledCache
        }
        animationsEnabledCachedAtMs = now
        animationsEnabledCache = try {
            @Suppress("DEPRECATION")
            Settings.Global.getFloat(
                contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) != 0f
        } catch (t: Throwable) {
            Log.w(TAG, "systemAnimationsEnabled: non-fatal failure", t)
            true
        }
        return animationsEnabledCache
    }

    private fun cancelAnimations() {
        settleAnimator?.cancel()
        settleAnimator = null
    }

    private fun safeUpdateViewLayout(
        wm: WindowManager,
        view: View?,
        params: WindowManager.LayoutParams?
    ) {
        if (view == null || params == null || !view.isAttachedToWindow) return
        try {
            wm.updateViewLayout(view, params)
        } catch (t: Throwable) {
            Log.w(TAG, "safeUpdateViewLayout: non-fatal failure", t)
        }
    }

    private fun registerSystemDialogReceiver() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        }
        try {
            ContextCompat.registerReceiver(
                this,
                systemDialogReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (t: Throwable) {
            Log.w(TAG, "registerSystemDialogReceiver: non-fatal failure", t)
        }
    }

    private fun unregisterSystemDialogReceiver() {
        try {
            unregisterReceiver(systemDialogReceiver)
        } catch (t: Throwable) {
            Log.w(TAG, "unregisterSystemDialogReceiver: non-fatal failure", t)
        }
    }

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "One UI 9 Control Panel",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            setShowBadge(false)
            description = "Keeps the top-edge swipe Control Panel gesture responsive"
        }
        nm.createNotificationChannel(channel)

        val setupIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, ControlPanelSetupActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_control_panel)
            .setContentTitle("Control Panel ready")
            .setContentText("Swipe down from top-right edge to open")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(setupIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ── Edge Trigger & Panel Root Views ────────────────────────────────────────

    private inner class PanelOverlayRoot(context: Context) : FrameLayout(context) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                if (!ControlPanelHost.closeSheet()) {
                    dismissPanelAnimated()
                }
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }

    @SuppressLint("ViewConstructor")
    private inner class EdgeTriggerView(context: Context) : View(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var downRawX = 0f
        private var downRawY = 0f
        private var trackingDownSwipe = false
        private var velocityTracker: VelocityTracker? = null

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (panelVisible && !trackingDownSwipe) {
                return false
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Composition and window are ready before the finger travels past slop.
                    preparePanelForGesture()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    trackingDownSwipe = false
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(event)
                    val dy = event.rawY - downRawY
                    val dx = abs(event.rawX - downRawX)
                    if (!trackingDownSwipe && dy > touchSlop && dy > dx) {
                        trackingDownSwipe = true
                        beginInteractiveDrag()
                    }
                    if (trackingDownSwipe) {
                        val progress = (dy / openDistancePx()).coerceIn(0f, 1f)
                        updateInteractiveDrag(progress)
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    var velocityY = 0f
                    velocityTracker?.let { vt ->
                        vt.addMovement(event)
                        vt.computeCurrentVelocity(1000)
                        velocityY = vt.yVelocity
                        vt.recycle()
                    }
                    velocityTracker = null

                    if (trackingDownSwipe) {
                        endInteractiveDrag(velocityY)
                    } else {
                        releasePanelWindowIfIdle()
                    }
                    trackingDownSwipe = false
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    @SuppressLint("ViewConstructor")
    private inner class NotificationEdgeTriggerView(context: Context) : View(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var downRawX = 0f
        private var downRawY = 0f
        private var triggered = false

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (panelVisible) {
                return false
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    triggered = false
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!triggered) {
                        val dy = event.rawY - downRawY
                        val dx = abs(event.rawX - downRawX)
                        if (dy > touchSlop && dy > dx) {
                            triggered = true
                            ControlPanelHost.expandNotificationShade(this@ControlPanelOverlayService)
                        }
                    }
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    triggered = false
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
