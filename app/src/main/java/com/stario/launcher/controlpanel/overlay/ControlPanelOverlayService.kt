package com.stario.launcher.controlpanel.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.app.NotificationCompat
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
 * 1. Top-edge Dual Shade swipe trigger strips (`TYPE_ACCESSIBILITY_OVERLAY` when Accessibility
 *    is active, otherwise `TYPE_APPLICATION_OVERLAY`): Control Panel side tracks finger 1:1
 *    while Notification side (in [PanelPullDownStyle.SEPARATE]) expands the Notification Shade.
 * 2. A full-screen 100% opaque GPU-translated Compose overlay window with zero blur and zero alpha.
 */
class ControlPanelOverlayService : Service(), ControlPanelHost.HostDelegate {

    companion object {
        const val ACTION_START_TRIGGER = "com.stario.launcher.controlpanel.START_TRIGGER"
        const val ACTION_OPEN_PANEL = "com.stario.launcher.controlpanel.OPEN_PANEL"
        const val ACTION_DISMISS_PANEL = "com.stario.launcher.controlpanel.DISMISS_PANEL"

        private const val CHANNEL_ID = "stario_control_panel_host"
        private const val NOTIFICATION_ID = 9042
        private const val OPEN_DRAG_DISTANCE_DP = 320f
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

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
    private var panelAttached = false

    private val revealProgress = mutableFloatStateOf(0f)
    private val coversStatusBarState = mutableStateOf(false)
    private var settleAnimator: SpringAnimation? = null
    private var currentConfig = ControlPanelConfig()

    override fun onCreate() {
        super.onCreate()
        activeWindowManager = resolveWindowManager()
        dataStore = ControlPanelDataStore.getInstance(applicationContext)
        stateRepo = SystemControlStateRepository.getInstance(applicationContext)
        lifecycleOwner = ControlPanelOverlayLifecycleOwner()

        ControlPanelHost.attachDelegate(this)
        ControlPanelHost.syncThemeFromContext(this)
        startAsForeground()

        serviceScope.launch {
            dataStore.configFlow.collectLatest { cfg ->
                currentConfig = cfg
                if (cfg.overlayEnabled) {
                    ensureTriggerAttached()
                    updateTriggerGeometry(cfg)
                } else {
                    detachTrigger()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        activeWindowManager = resolveWindowManager()
        when (intent?.action) {
            ACTION_OPEN_PANEL -> openPanelAnimated()
            ACTION_DISMISS_PANEL -> dismissPanelAnimated()
            else -> {
                if (currentConfig.overlayEnabled) {
                    ensureTriggerAttached()
                }
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        ControlPanelHost.syncThemeFromContext(this)
        updateTriggerGeometry(currentConfig)
    }

    override fun onDestroy() {
        cancelAnimations()
        detachPanel()
        detachTrigger()
        lifecycleOwner.onDestroy()
        ControlPanelHost.attachDelegate(null)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ── HostDelegate ───────────────────────────────────────────────────────────

    override fun openPanelAnimated() {
        if (!canAttachOverlay()) return
        cancelAnimations()
        if (!panelAttached) {
            attachPanel(initialProgress = 0f)
        }
        animateProgressTo(target = 1f, initialVelocityPerSec = 0f)
    }

    override fun dismissPanelAnimated() {
        if (!panelAttached) return
        cancelAnimations()
        animateProgressTo(target = 0f, initialVelocityPerSec = 0f) {
            detachPanel()
        }
    }

    override fun beginInteractiveDrag() {
        if (!canAttachOverlay()) return
        cancelAnimations()
        if (!panelAttached) {
            attachPanel(initialProgress = 0f)
        }
    }

    override fun updateInteractiveDrag(progress: Float) {
        revealProgress.floatValue = progress.coerceIn(0f, 1f)
    }

    override fun endInteractiveDrag(velocityYPx: Float) {
        if (!panelAttached) return
        val density = resources.displayMetrics.density
        val flingThresholdPxPerSec = 650f * density
        val openDistancePx = OPEN_DRAG_DISTANCE_DP * density
        val shouldOpen = velocityYPx > flingThresholdPxPerSec ||
            (velocityYPx >= -flingThresholdPxPerSec && revealProgress.floatValue >= 0.30f)

        val velocityProgressPerSec = (velocityYPx / openDistancePx).coerceIn(-6f, 6f)
        if (shouldOpen) {
            animateProgressTo(target = 1f, initialVelocityPerSec = velocityProgressPerSec)
        } else {
            animateProgressTo(target = 0f, initialVelocityPerSec = velocityProgressPerSec) {
                detachPanel()
            }
        }
    }

    override fun onAccessibilityStateChanged() {
        serviceScope.launch {
            activeWindowManager = resolveWindowManager()
            coversStatusBarState.value = ControlPanelHost.getAccessibilityService() != null
            detachTrigger()
            if (currentConfig.overlayEnabled && canAttachOverlay()) {
                ensureTriggerAttached()
            }
        }
    }

    // ── Overlay Window Management ──────────────────────────────────────────────

    private fun resolveWindowType(): Int {
        return if (ControlPanelHost.getAccessibilityService() != null) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_SYSTEM_ERROR
            }
        }
    }

    private fun resolveWindowManager(): WindowManager {
        val a11y = ControlPanelHost.getAccessibilityService()
        return (a11y?.getSystemService(Context.WINDOW_SERVICE)
            ?: getSystemService(Context.WINDOW_SERVICE)) as WindowManager
    }

    private fun canAttachOverlay(): Boolean {
        return ControlPanelHost.getAccessibilityService() != null || Settings.canDrawOverlays(this)
    }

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
            } catch (_: Throwable) {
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
            } catch (_: Throwable) {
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
            } catch (_: Throwable) {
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
        } catch (_: Throwable) {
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
            resolveStatusBarHeightPx()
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun resolveStatusBarHeightPx(): Int {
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
            resolveStatusBarHeightPx()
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun attachPanel(initialProgress: Float) {
        if (panelAttached || !canAttachOverlay()) return

        val wm = resolveWindowManager()
        activeWindowManager = wm
        val hasA11yOverlay = ControlPanelHost.getAccessibilityService() != null
        coversStatusBarState.value = hasA11yOverlay
        revealProgress.floatValue = initialProgress

        val root = panelContainer ?: createPanelRoot().also { panelContainer = it }
        @Suppress("DEPRECATION")
        val extraFullScreenFlag = if (hasA11yOverlay) WindowManager.LayoutParams.FLAG_FULLSCREEN else 0
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            resolveWindowType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                extraFullScreenFlag,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            stateRepo.acquireObserver()
            lifecycleOwner.onShow()
            wm.addView(root, params)
            panelWindowManager = wm
            panelAttached = true
            ControlPanelHost.setOverlayVisible(true)
        } catch (_: Throwable) {
            stateRepo.releaseObserver()
            panelAttached = false
            panelWindowManager = null
            ControlPanelHost.setOverlayVisible(false)
        }
    }

    private fun detachPanel() {
        val root = panelContainer ?: return
        val wm = panelWindowManager ?: activeWindowManager
        if (panelAttached) {
            try {
                wm.removeViewImmediate(root)
            } catch (_: Throwable) {
            }
            panelAttached = false
            panelWindowManager = null
            stateRepo.releaseObserver()
        }
        lifecycleOwner.onHide()
        ControlPanelHost.closeSheet()
        ControlPanelHost.setOverlayVisible(false)
    }

    private fun createPanelRoot(): PanelOverlayRoot {
        val root = PanelOverlayRoot(this)
        lifecycleOwner.attachToView(root)

        val composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                val state by stateRepo.uiState.collectAsState()
                val activeSheet by ControlPanelHost.activeSheet.collectAsState()
                val coversStatusBar = coversStatusBarState.value
                val actions = rememberActions()

                OneUi9ControlPanel(
                    state = state,
                    actions = actions,
                    progressProvider = { revealProgress.floatValue },
                    translateWithProgress = true,
                    activeSheet = activeSheet,
                    coversSystemStatusBar = coversStatusBar,
                    onCloseSheet = { ControlPanelHost.closeSheet() },
                    onDismissPanelImmediate = {
                        ControlPanelHost.closeSheet()
                        dismissPanelAnimated()
                    },
                    onDragDismissDelta = { dy ->
                        val distancePx = OPEN_DRAG_DISTANCE_DP * resources.displayMetrics.density
                        val next = (revealProgress.floatValue + dy / distancePx).coerceIn(0f, 1f)
                        updateInteractiveDrag(next)
                    },
                    onDragDismissEnd = { totalDy ->
                        if (totalDy < -48f || revealProgress.floatValue < 0.72f) {
                            animateProgressTo(0f, -1.5f) { detachPanel() }
                        } else {
                            animateProgressTo(1f, 1.5f)
                        }
                    },
                    onSwitchToNotifications = {
                        if (currentConfig.pullDownStyle == PanelPullDownStyle.SEPARATE) {
                            dismissPanelAnimated()
                            ControlPanelHost.expandNotificationShade(this@ControlPanelOverlayService)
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

    private fun rememberActions() = ControlPanelHost.createActions(this)

    private fun animateProgressTo(
        target: Float,
        initialVelocityPerSec: Float,
        onComplete: (() -> Unit)? = null
    ) {
        cancelAnimations()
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
        } catch (_: Throwable) {
        }
    }

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "One UI 9 Control Panel",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                setShowBadge(false)
                description = "Keeps the top-edge swipe Control Panel gesture responsive"
            }
            nm.createNotificationChannel(channel)
        }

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
            if (panelAttached && !trackingDownSwipe) {
                return false
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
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
                        val openDistancePx = OPEN_DRAG_DISTANCE_DP * resources.displayMetrics.density
                        val progress = (dy / openDistancePx).coerceIn(0f, 1f)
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
            if (panelAttached) {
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
