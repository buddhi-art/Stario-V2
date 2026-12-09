/*
 * Copyright (C) 2026 Răzvan Albu
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>
 */

package com.stario.launcher.ui.utils.animation;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.os.UserHandle;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.window.SplashScreen;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import com.stario.launcher.activities.launcher.Launcher;
import com.stario.launcher.apps.LauncherApplication;
import com.stario.launcher.hidden.RemoteTransitionHelper;
import com.stario.launcher.themes.ThemedActivity;
import com.stario.launcher.ui.Measurements;
import com.stario.launcher.ui.icons.AdaptiveIconView;
import com.stario.launcher.ui.icons.IconRenderCache;
import com.stario.launcher.ui.utils.UiUtils;
import com.stario.launcher.utils.ImageUtils;
import com.stario.launcher.utils.RootManager;
import com.stario.launcher.utils.Utils;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;
import android.util.Log;

public class AppTransitionManager {
    private static final String TAG = "AppTransitionManager";
    private static final long RETURN_TIMEOUT_MS = 60_000L; // 60 seconds
    private static final long REMOTE_RETURN_GRACE_MS = 5_000L; // Grace window for async Binder return callback

    public static final float HOME_RECESS_SCALE = 0.935f;
    public static final float HOME_RECESS_ALPHA = 0.82f;

    private static final AppTransitionManager INSTANCE = new AppTransitionManager();

    private final WeakHashMap<View, SpringAnimation[]> activeViewSprings = new WeakHashMap<>();

    private FloatingIconOverlay activeOverlay;
    private ComponentName lastLaunchedComponent;
    private UserHandle lastLaunchedProfile;
    private String lastLaunchedTransitionName;
    private Rect lastLaunchedBounds;
    private WeakReference<View> lastLaunchedViewRef;
    private ComponentName recentReturnComponent;
    private String recentReturnTransitionName;
    private Rect recentReturnBounds;
    private WeakReference<View> recentReturnViewRef;
    private long recentReturnTimeMs;
    private WeakReference<ViewGroup> homeContainerRef;
    private WeakReference<View> homeControllerRef;
    private long lastLaunchTimeMs;
    private boolean pendingReturnFromHome;
    private boolean remoteReturnRegistered;

    public static AppTransitionManager getInstance() {
        return INSTANCE;
    }

    private AppTransitionManager() {
    }

    @VisibleForTesting
    public static float computeHomeRecessScale(float progress) {
        float clamped = Math.max(0f, Math.min(1f, progress));
        return 1f - (1f - HOME_RECESS_SCALE) * clamped;
    }

    @VisibleForTesting
    public static float computeHomeRecessAlpha(float progress) {
        float clamped = Math.max(0f, Math.min(1f, progress));
        return 1f - (1f - HOME_RECESS_ALPHA) * clamped;
    }

    /**
     * Prepares launch options (scale up / clip reveal / privileged remote transition,
     * source bounds, splash screen style) and records launched app metadata for return transitions.
     */
    @Nullable
    public Bundle prepareAppLaunch(@NonNull ThemedActivity activity,
                                   @NonNull ComponentName component,
                                   @Nullable View sourceView,
                                   @Nullable Rect[] outSourceBounds) {
        return prepareAppLaunch(activity, component, null, sourceView, outSourceBounds, null, Color.TRANSPARENT);
    }

    @Nullable
    public Bundle prepareAppLaunch(@NonNull ThemedActivity activity,
                                   @NonNull ComponentName component,
                                   @Nullable UserHandle profile,
                                   @Nullable View sourceView,
                                   @Nullable Rect[] outSourceBounds) {
        return prepareAppLaunch(activity, component, profile, sourceView, outSourceBounds, null, Color.TRANSPARENT);
    }

    @Nullable
    public Bundle prepareAppLaunch(@NonNull ThemedActivity activity,
                                   @NonNull ComponentName component,
                                   @Nullable UserHandle profile,
                                   @Nullable View sourceView,
                                   @Nullable Rect[] outSourceBounds,
                                   @Nullable LauncherApplication application,
                                   @ColorInt int adaptiveBgColor) {
        cancelActiveLaunchOverlay();

        Rect bounds = extractScreenBounds(sourceView);
        ActivityOptions options = null;

        boolean usePrivilegedTransitions = RootManager.getInstance(activity).isRemoteTransitionsEnabled()
                && !activity.getPackageName().equals(component.getPackageName());

        Bitmap iconBitmap = extractSourceIconBitmap(activity, sourceView, application);
        int resolvedBgColor = resolveAdaptiveBgColor(activity, application, adaptiveBgColor);

        if (sourceView != null && bounds != null) {
            float cornerRadiusPx = estimateSourceCornerRadius(sourceView, bounds);

            if (usePrivilegedTransitions) {
                playTactilePressAnimation(sourceView);
                options = RemoteTransitionHelper.createLaunchOptions(
                        activity,
                        bounds,
                        cornerRadiusPx,
                        createWallpaperSyncListener(activity),
                        component,
                        iconBitmap,
                        resolvedBgColor
                );
            }

            if (options == null) {
                Bitmap thumbnail = createAdaptiveLaunchThumbnail(sourceView, iconBitmap, resolvedBgColor, cornerRadiusPx);
                if (thumbnail != null) {
                    try {
                        options = ActivityOptions.makeThumbnailScaleUpAnimation(
                                sourceView, thumbnail, 0, 0);
                    } catch (Throwable swallowed) {
                        Log.w(TAG, "prepareAppLaunch: non-fatal failure", swallowed);
                    }
                }
                if (options == null) {
                    try {
                        options = ActivityOptions.makeClipRevealAnimation(
                                sourceView,
                                0,
                                0,
                                sourceView.getWidth(),
                                sourceView.getHeight()
                        );
                    } catch (Throwable swallowed) {
                        Log.w(TAG, "prepareAppLaunch: non-fatal failure", swallowed);
                        options = ActivityOptions.makeScaleUpAnimation(
                                sourceView,
                                0,
                                0,
                                sourceView.getWidth(),
                                sourceView.getHeight()
                        );
                    }
                }

                if (UiUtils.areAnimationsOn()) {
                    View recessTarget = (activity instanceof Launcher)
                            ? ((Launcher) activity).getTransitionController()
                            : (homeControllerRef != null ? homeControllerRef.get() : null);
                    activeOverlay = FloatingIconOverlay.launch(
                            sourceView,
                            recessTarget,
                            iconBitmap,
                            resolvedBgColor,
                            cornerRadiusPx,
                            () -> activeOverlay = null
                    );
                }
            }
        } else {
            options = ActivityOptions.makeBasic();
        }

        if (options != null && Utils.isMinimumSDK(Build.VERSION_CODES.TIRAMISU)) {
            options.setSplashScreenStyle(SplashScreen.SPLASH_SCREEN_STYLE_ICON);
        }

        // Synchronize wallpaper zoom out immediately on launch
        if (!usePrivilegedTransitions || options == null) {
            WallpaperAnimator.updateZoom(activity, 1.0f);
        }

        // Cache last launched app state
        lastLaunchedComponent = component;
        lastLaunchedProfile = profile;
        lastLaunchedTransitionName = (profile != null)
                ? (component.getPackageName() + profile)
                : null;
        lastLaunchedBounds = bounds;
        lastLaunchedViewRef = sourceView != null ? new WeakReference<>(sourceView) : null;
        lastLaunchTimeMs = SystemClock.elapsedRealtime();
        pendingReturnFromHome = false;
        clearRecentReturn();

        if (outSourceBounds != null && outSourceBounds.length > 0) {
            outSourceBounds[0] = bounds;
        }

        return options != null ? options.toBundle() : null;
    }

    public void cancelActiveLaunchOverlay() {
        if (activeOverlay != null) {
            activeOverlay.dismiss();
            activeOverlay = null;
        }
    }

    @ColorInt
    private int resolveAdaptiveBgColor(@NonNull ThemedActivity activity,
                                       @Nullable LauncherApplication application,
                                       @ColorInt int explicitColor) {
        if (explicitColor != Color.TRANSPARENT) {
            return explicitColor;
        }
        if (application != null) {
            int extracted = IconRenderCache.getInstance(activity)
                    .getOrExtractDominantColor(application, Color.TRANSPARENT);
            if (extracted != Color.TRANSPARENT) {
                return extracted;
            }
        }
        return activity.getAttributeData(com.google.android.material.R.attr.colorSurfaceContainer);
    }

    @Nullable
    private Bitmap extractSourceIconBitmap(@NonNull ThemedActivity activity,
                                           @Nullable View sourceView,
                                           @Nullable LauncherApplication application) {
        LauncherApplication resolvedApp = application;
        if (resolvedApp == null && sourceView instanceof AdaptiveIconView) {
            resolvedApp = ((AdaptiveIconView) sourceView).getApplication();
        }
        if (resolvedApp != null && resolvedApp.getIcon() != null) {
            IconRenderCache cache = IconRenderCache.getInstance(activity);
            int size = Math.max(48, sourceView != null && sourceView.getWidth() > 0
                    ? sourceView.getWidth() : AdaptiveIconView.getMaxIconSize());
            boolean badged = !Utils.isMainProfile(resolvedApp.getProfile());
            boolean paused = cache.isProfilePaused(resolvedApp.getProfile());
            Bitmap cached = cache.getOrBakeBitmap(
                    resolvedApp.getInfo().packageName + ":" + resolvedApp.getProfile().hashCode(),
                    resolvedApp.getIconVersion(),
                    resolvedApp.getIcon(),
                    size,
                    cache.getPathAlgorithm(),
                    cache.getCornerRadius(),
                    paused,
                    badged,
                    true
            );
            if (cached != null) {
                return cached;
            }
        }
        if (sourceView != null && sourceView.getWidth() > 0 && sourceView.getHeight() > 0) {
            try {
                return ImageUtils.toBitmap(sourceView);
            } catch (Throwable swallowed) {
                Log.w(TAG, "extractSourceIconBitmap: non-fatal failure", swallowed);
            }
        }
        return null;
    }

    @Nullable
    private Bitmap createAdaptiveLaunchThumbnail(@NonNull View sourceView,
                                                 @Nullable Bitmap iconBitmap,
                                                 @ColorInt int bgColor,
                                                 float cornerRadiusPx) {
        int w = Math.max(1, sourceView.getWidth());
        int h = Math.max(1, sourceView.getHeight());
        try {
            Bitmap thumbnail = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(thumbnail);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(0xFF000000 | bgColor);
            RectF rect = new RectF(0f, 0f, w, h);
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, paint);

            if (iconBitmap != null && !iconBitmap.isRecycled()) {
                float iconSize = Math.min(w, h) * 0.72f;
                float left = (w - iconSize) * 0.5f;
                float top = (h - iconSize) * 0.5f;
                Rect src = new Rect(0, 0, iconBitmap.getWidth(), iconBitmap.getHeight());
                RectF dst = new RectF(left, top, left + iconSize, top + iconSize);
                Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                canvas.drawBitmap(iconBitmap, src, dst, bmpPaint);
            }
            return thumbnail;
        } catch (Throwable swallowed) {
            Log.w(TAG, "createAdaptiveLaunchThumbnail: non-fatal failure", swallowed);
            return null;
        }
    }

    @Nullable
    public Bundle prepareIntentLaunch(@NonNull ThemedActivity activity,
                                      @NonNull Intent intent,
                                      @Nullable View sourceView) {
        ComponentName component = intent.getComponent();
        if (component == null) {
            component = intent.resolveActivity(activity.getPackageManager());
        }
        if (component == null) {
            component = new ComponentName(activity.getPackageName(), "external");
        }
        return prepareAppLaunch(activity, component, null, sourceView, null);
    }

    /**
     * Marks that Launcher received a Home intent (onNewIntent) so onResume executes
     * the return morph once the Launcher surface & controller are visible.
     */
    public void markPendingReturnFromHome() {
        pendingReturnFromHome = true;
    }

    public boolean isPendingReturnFromHome() {
        return pendingReturnFromHome;
    }

    public boolean isRemoteReturnAnimating() {
        return RemoteTransitionHelper.isRemoteReturnAnimating();
    }

    public void syncRemoteReturnRegistration(@NonNull Launcher launcher, @Nullable ViewGroup homeContainer) {
        this.homeContainerRef = homeContainer != null ? new WeakReference<>(homeContainer) : null;
        View controllerView = launcher.getTransitionController();
        this.homeControllerRef = controllerView != null ? new WeakReference<>(controllerView) : null;
        boolean shouldEnable = RootManager.getInstance(launcher).isRemoteTransitionsEnabled();

        if (shouldEnable && !remoteReturnRegistered) {
            remoteReturnRegistered = RemoteTransitionHelper.registerLauncherReturnAnimations(
                    launcher,
                    new RemoteTransitionHelper.ReturnTargetResolver() {
                        @Override
                        public Rect resolveReturnBounds(ComponentName closingComponent, Rect screenFallback) {
                            ViewGroup container = homeContainerRef != null ? homeContainerRef.get() : null;
                            View target = resolveReturnTargetView(launcher, container, closingComponent, true);
                            if (target != null && target != container) {
                                Rect r = extractScreenBounds(target);
                                if (r != null) {
                                    return r;
                                }
                            }
                            if (lastLaunchedBounds != null && lastLaunchedBounds.width() > 0) {
                                return new Rect(lastLaunchedBounds);
                            }
                            if (hasValidRecentReturn() && recentReturnBounds != null && recentReturnBounds.width() > 0) {
                                return new Rect(recentReturnBounds);
                            }
                            if (screenFallback != null) {
                                int iconSize = AdaptiveIconView.getMaxIconSize();
                                int cx = screenFallback.centerX();
                                int cy = (int) (screenFallback.height() * 0.78f);
                                return new Rect(cx - iconSize / 2, cy - iconSize / 2,
                                        cx + iconSize / 2, cy + iconSize / 2);
                            }
                            return null;
                        }

                        @Override
                        public ComponentName getLastLaunchedComponent() {
                            if (lastLaunchedComponent != null) {
                                return lastLaunchedComponent;
                            }
                            return hasValidRecentReturn() ? recentReturnComponent : null;
                        }
                    },
                    createWallpaperSyncListener(launcher)
            );
        } else if (!shouldEnable && remoteReturnRegistered) {
            unregisterRemoteReturnTransitions(launcher);
        }
    }

    public void unregisterRemoteReturnTransitions(@NonNull Launcher launcher) {
        if (remoteReturnRegistered) {
            RemoteTransitionHelper.unregisterLauncherReturnAnimations(launcher);
            remoteReturnRegistered = false;
        }
    }

    /**
     * Legacy signature preserved; delegates to coordinated return handler.
     */
    public void onReturnToHome(@NonNull Launcher launcher) {
        onReturnToHome(launcher, null, homeContainerRef != null ? homeContainerRef.get() : null);
    }

    /**
     * Called when Launcher becomes visible and resumed so the returning morph
     * and wallpaper zoom restoration play smoothly while controller is visible.
     */
    public void onReturnToHome(@NonNull Launcher launcher,
                               @Nullable View controller,
                               @Nullable ViewGroup homeContainer) {
        cancelActiveLaunchOverlay();

        if (homeContainer != null) {
            this.homeContainerRef = new WeakReference<>(homeContainer);
        }
        if (controller != null) {
            this.homeControllerRef = new WeakReference<>(controller);
        }

        long now = SystemClock.elapsedRealtime();
        boolean isRecentLaunch = lastLaunchTimeMs > 0 && (now - lastLaunchTimeMs) < RETURN_TIMEOUT_MS;

        // Preserve launch metadata briefly for async RemoteTransitionHelper return callbacks
        if (isRecentLaunch) {
            recentReturnComponent = lastLaunchedComponent;
            recentReturnTransitionName = lastLaunchedTransitionName;
            recentReturnBounds = lastLaunchedBounds != null ? new Rect(lastLaunchedBounds) : null;
            recentReturnViewRef = lastLaunchedViewRef;
            recentReturnTimeMs = now;
        }

        // Smoothly restore wallpaper zoom
        WallpaperAnimator.updateZoom(launcher, 0.0f);

        if (isRecentLaunch && !isRemoteReturnAnimating()) {
            ViewGroup container = homeContainer != null
                    ? homeContainer
                    : (homeContainerRef != null ? homeContainerRef.get() : null);
            View targetView = resolveReturnTargetView(launcher, container, lastLaunchedComponent, false);

            if (targetView != null) {
                if (targetView == container) {
                    if (controller == null || (controller.getScaleX() == 1f && controller.getScaleY() == 1f)) {
                        playHomeContainerSettle(container);
                    }
                } else {
                    playLandmarkReturnAnimation(targetView);
                }
            } else if (controller != null && controller.isAttachedToWindow()
                    && controller.getScaleX() == 1f && controller.getScaleY() == 1f) {
                playHomeContainerSettle(controller);
            }
        }

        clearCachedLaunch();
    }

    private void clearCachedLaunch() {
        lastLaunchedViewRef = null;
        lastLaunchedComponent = null;
        lastLaunchedProfile = null;
        lastLaunchedTransitionName = null;
        lastLaunchedBounds = null;
        lastLaunchTimeMs = 0;
        pendingReturnFromHome = false;
    }

    private void clearRecentReturn() {
        recentReturnViewRef = null;
        recentReturnComponent = null;
        recentReturnTransitionName = null;
        recentReturnBounds = null;
        recentReturnTimeMs = 0L;
    }

    private boolean hasValidRecentReturn() {
        return recentReturnTimeMs > 0L
                && (SystemClock.elapsedRealtime() - recentReturnTimeMs) < REMOTE_RETURN_GRACE_MS;
    }

    @Nullable
    private View resolveReturnTargetView(@NonNull Launcher launcher,
                                         @Nullable ViewGroup homeContainer,
                                         @Nullable ComponentName component,
                                         boolean allowRecentFallback) {
        Window launcherWindow = launcher.getWindow();
        IBinder launcherToken = launcherWindow != null ? launcherWindow.getDecorView().getWindowToken() : null;

        // 1. Direct source view if still attached and visible (including drawer/folder/pinned dialog windows)
        WeakReference<View> viewRef = lastLaunchedViewRef != null
                ? lastLaunchedViewRef
                : (allowRecentFallback && hasValidRecentReturn() ? recentReturnViewRef : null);
        if (viewRef != null) {
            View cached = viewRef.get();
            if (cached != null && cached.isAttachedToWindow() && cached.isShown()) {
                return cached;
            }
        }

        // 2. If launched from Drawer / Search / Folder, try resolving a matching pinned icon on home screen
        if (homeContainer != null && homeContainer.isAttachedToWindow()) {
            String targetTransition = lastLaunchedTransitionName != null
                    ? lastLaunchedTransitionName
                    : (allowRecentFallback && hasValidRecentReturn() ? recentReturnTransitionName : null);
            ComponentName effectiveComp = component != null
                    ? component
                    : (allowRecentFallback && hasValidRecentReturn() ? recentReturnComponent : null);
            String pkgPrefix = effectiveComp != null ? effectiveComp.getPackageName() : null;
            if (targetTransition != null || pkgPrefix != null) {
                View pinnedMatch = findMatchingIconInHierarchy(
                        homeContainer, launcherToken, targetTransition, pkgPrefix);
                if (pinnedMatch != null) {
                    return pinnedMatch;
                }
            }
            return homeContainer;
        }

        return null;
    }

    @Nullable
    private View findMatchingIconInHierarchy(@NonNull View root,
                                             @Nullable IBinder launcherToken,
                                             @Nullable String exactTransitionName,
                                             @Nullable String packagePrefix) {
        if (root instanceof AdaptiveIconView && root.isAttachedToWindow() && root.isShown()
                && (launcherToken == null || root.getWindowToken() == launcherToken)) {
            String name = root.getTransitionName();
            if (name != null) {
                if (exactTransitionName != null && exactTransitionName.equals(name)) {
                    return root;
                }
                if (packagePrefix != null && (name.equals(packagePrefix)
                        || name.startsWith(packagePrefix + "UserHandle{"))) {
                    return root;
                }
            }
        }

        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View match = findMatchingIconInHierarchy(
                        group.getChildAt(i), launcherToken, exactTransitionName, packagePrefix);
                if (match != null) {
                    return match;
                }
            }
        }
        return null;
    }

    private void playTactilePressAnimation(@NonNull View sourceView) {
        cancelActiveSprings(sourceView);
        sourceView.animate().cancel();

        boolean isCompact = isCompactIconView(sourceView);
        float pressedScale = isCompact ? 0.90f : 0.95f;

        sourceView.animate()
                .scaleX(pressedScale)
                .scaleY(pressedScale)
                .setDuration(55L)
                .setInterpolator(new DecelerateInterpolator(1.5f))
                .withEndAction(() -> startSpringSettle(sourceView, pressedScale, 1.0f, 500f, 0.72f))
                .start();
    }

    /**
     * Landmark Return Morph:
     * Smoothly settles a returning icon/widget back into its resting home slot with spring overshoot.
     */
    private void playLandmarkReturnAnimation(@NonNull View view) {
        cancelActiveSprings(view);
        view.animate().cancel();

        boolean isCompact = isCompactIconView(view);
        float startScale = isCompact ? 1.24f : 1.07f;
        float stiffness = isCompact ? 340f : 360f;
        float damping = isCompact ? 0.68f : 0.78f;

        view.setVisibility(View.VISIBLE);
        view.setAlpha(1.0f);
        startSpringSettle(view, startScale, 1.0f, stiffness, damping);
    }

    private void playHomeContainerSettle(@NonNull View container) {
        cancelActiveSprings(container);
        container.animate().cancel();

        startSpringSettle(container, 0.955f, 1.0f, 340f, 0.78f);
    }

    private void startSpringSettle(@NonNull View view,
                                   float startScale,
                                   float targetScale,
                                   float stiffness,
                                   float dampingRatio) {
        cancelActiveSprings(view);
        view.setScaleX(startScale);
        view.setScaleY(startScale);

        SpringAnimation springX = new SpringAnimation(view, DynamicAnimation.SCALE_X, targetScale);
        springX.getSpring().setStiffness(stiffness);
        springX.getSpring().setDampingRatio(dampingRatio);

        SpringAnimation springY = new SpringAnimation(view, DynamicAnimation.SCALE_Y, targetScale);
        springY.getSpring().setStiffness(stiffness);
        springY.getSpring().setDampingRatio(dampingRatio);

        activeViewSprings.put(view, new SpringAnimation[]{springX, springY});
        springX.start();
        springY.start();
    }

    private void cancelActiveSprings(@NonNull View view) {
        SpringAnimation[] pair = activeViewSprings.remove(view);
        if (pair != null) {
            for (SpringAnimation anim : pair) {
                if (anim != null && anim.isRunning()) {
                    anim.cancel();
                }
            }
        }
    }

    private boolean isCompactIconView(@NonNull View view) {
        if (view instanceof AdaptiveIconView) {
            return true;
        }
        int threshold = Math.max(1, Measurements.dpToPx(96));
        return view.getWidth() <= threshold && view.getHeight() <= threshold;
    }

    private float estimateSourceCornerRadius(@NonNull View sourceView, @NonNull Rect bounds) {
        if (sourceView instanceof AdaptiveIconView) {
            return Math.min(bounds.width(), bounds.height()) * 0.28f;
        }
        return Measurements.dpToPx(20);
    }

    @Nullable
    private Rect extractScreenBounds(@Nullable View sourceView) {
        if (sourceView == null || !sourceView.isAttachedToWindow()
                || sourceView.getWidth() <= 0 || sourceView.getHeight() <= 0) {
            return null;
        }
        int[] loc = new int[2];
        sourceView.getLocationOnScreen(loc);
        return new Rect(loc[0], loc[1], loc[0] + sourceView.getWidth(), loc[1] + sourceView.getHeight());
    }

    private RemoteTransitionHelper.TransitionProgressListener createWallpaperSyncListener(@NonNull ThemedActivity activity) {
        return new RemoteTransitionHelper.TransitionProgressListener() {
            @Override
            public void onTransitionStart(boolean isOpening) {
                WallpaperAnimator.updateZoomImmediate(activity, isOpening ? 0.0f : 1.0f);
            }

            @Override
            public void onTransitionProgress(float progress, boolean isOpening) {
                WallpaperAnimator.updateZoomImmediate(activity, progress);
            }

            @Override
            public void onTransitionEnd(boolean isOpening) {
                WallpaperAnimator.updateZoom(activity, isOpening ? 1.0f : 0.0f);
                if (!isOpening && activity instanceof Launcher && hasValidRecentReturn()) {
                    Launcher launcher = (Launcher) activity;
                    ViewGroup container = homeContainerRef != null ? homeContainerRef.get() : null;
                    View target = resolveReturnTargetView(launcher, container, recentReturnComponent, true);
                    if (target != null && target != container) {
                        playLandmarkReturnAnimation(target);
                    } else if (container != null && container.isAttachedToWindow()) {
                        playHomeContainerSettle(container);
                    }
                    clearRecentReturn();
                }
            }
        };
    }

    @Nullable
    public ComponentName getLastLaunchedComponent() {
        return lastLaunchedComponent;
    }

    @Nullable
    public Rect getLastLaunchedBounds() {
        return lastLaunchedBounds;
    }
}
