/*
 * Copyright (C) 2025 Răzvan Albu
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

package com.stario.launcher.ui;

import android.app.Activity;
import android.content.ComponentCallbacks;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.stario.launcher.utils.Utils;
import com.stario.launcher.utils.objects.ObservableObject;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

public class Measurements {
    private static final String TAG = "Measurements";
    public static final int HEADER_SIZE_DP = 250;
    private static final ObservableObject<Integer> NAV_HEIGHT = new ObservableObject<>(0);
    private static final ObservableObject<Integer> SYS_UI_HEIGHT = new ObservableObject<>(0);
    private static final ObservableObject<Float> WINDOW_ANIMATION_SCALE = new ObservableObject<>(1f);
    private static final ObservableObject<Float> ANIMATOR_DURATION_SCALE = new ObservableObject<>(1f);
    private static final ObservableObject<Float> TRANSITION_ANIMATION_SCALE = new ObservableObject<>(1f);
    private static final WeakHashMap<View, OnMeasureRoot> LISTENERS = new WeakHashMap<>();
    private static final Set<Context> OBSERVER_CONTEXTS =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final Object OBSERVER_LOCK = new Object();

    private static ContentObserver contentObserver = null;
    private static Context appContext = null;
    private static boolean configCallbacksRegistered = false;

    private static volatile boolean measured = false;
    private static volatile int defaultPadding;
    private static volatile int width;
    private static volatile int height;
    private static volatile float dp;
    private static volatile int dpi;
    private static volatile float sp;

    /**
     * Activities that declare {@code android:configChanges="orientation|screenSize"} are not
     * recreated on rotation or fold/unfold, so the static metrics must be refreshed explicitly.
     * Registering on the application keeps that independent of any single Activity lifecycle.
     */
    private static final ComponentCallbacks CONFIG_CALLBACKS = new ComponentCallbacks() {
        @Override
        public void onConfigurationChanged(@NonNull Configuration newConfig) {
            refreshDisplayMetrics();
        }

        @Override
        public void onLowMemory() {
        }
    };

    public static void measure(@NonNull View root, OnMeasureRoot onMeasureListener) {
        LISTENERS.put(root, onMeasureListener);
        measure(root);
    }

    /**
     * Re-reads the shared metrics for {@code root}.
     *
     * <p>Previously this threw when called before {@link #measure(View, OnMeasureRoot)}. That turned
     * a recoverable ordering issue into a crash, so it now logs and measures instead.</p>
     */
    public static void remeasure(@Nullable View root) {
        if (root == null) {
            return;
        }

        if (!measured) {
            Log.w(TAG, "remeasure() called before an initial measure(); measuring now.");
        }

        measure(root);
    }

    private static void refreshDisplayMetrics() {
        Context context = appContext;

        if (context == null) {
            return;
        }

        try {
            DisplayMetrics displayMetrics = context.getResources().getDisplayMetrics();

            dp = displayMetrics.density;
            dpi = displayMetrics.densityDpi;
            sp = displayMetrics.scaledDensity;
            width = displayMetrics.widthPixels;
            height = displayMetrics.heightPixels;
            defaultPadding = dpToPx(20);
        } catch (Exception exception) {
            Log.w(TAG, "refreshDisplayMetrics: could not refresh display metrics", exception);
        }
    }

    private static void measure(View root) {
        Activity activity = null;
        Context context = root.getContext();
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) {
                activity = (Activity) context;
                break;
            }
            context = ((ContextWrapper) context).getBaseContext();
        }

        Context rootContext = root.getContext();
        if (rootContext != null) {
            appContext = rootContext.getApplicationContext() != null
                    ? rootContext.getApplicationContext()
                    : rootContext;
        }

        registerContentObservers(root.getContext());
        registerConfigCallbacks();
        DisplayMetrics displayMetrics = root.getResources().getDisplayMetrics();

        dp = displayMetrics.density;
        dpi = displayMetrics.densityDpi;
        sp = displayMetrics.scaledDensity;

        width = displayMetrics.widthPixels;
        height = displayMetrics.heightPixels;

        defaultPadding = dpToPx(20);

        final Activity finalActivity = activity;
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Utils.isMinimumSDK(Build.VERSION_CODES.R)) {
                SYS_UI_HEIGHT.updateObject(insets
                        .getInsetsIgnoringVisibility(WindowInsets.Type.systemBars()).top);

                boolean isKeyboardVisible = insets.isVisible(WindowInsets.Type.ime());

                if (isKeyboardVisible && finalActivity != null && ((finalActivity.getWindow().getAttributes().softInputMode &
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
                        != WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)) {

                    NAV_HEIGHT.updateObject(insets
                            .getInsets(WindowInsets.Type.ime()).bottom);
                } else {
                    NAV_HEIGHT.updateObject(insets
                            .getInsetsIgnoringVisibility(WindowInsets.Type.systemBars()).bottom);
                }
            } else {
                SYS_UI_HEIGHT.updateObject(insets.getSystemWindowInsetTop());
                NAV_HEIGHT.updateObject(insets.getSystemWindowInsetBottom());
            }

            OnMeasureRoot listener = LISTENERS.get(root);
            if (listener != null) {
                return listener.onMeasure(insets);
            }

            return insets;
        });

        root.requestApplyInsets();

        measured = true;
    }

    private static void registerConfigCallbacks() {
        if (configCallbacksRegistered || appContext == null) {
            return;
        }

        try {
            appContext.registerComponentCallbacks(CONFIG_CALLBACKS);
            configCallbacksRegistered = true;
        } catch (Exception exception) {
            Log.w(TAG, "registerConfigCallbacks: could not register configuration callbacks", exception);
        }
    }

    private static Context unwrapObserverContext(@NonNull Context context) {
        Context current = context;
        while (current instanceof ContextWrapper) {
            if (current instanceof Activity) {
                return current;
            }
            current = ((ContextWrapper) current).getBaseContext();
        }
        return context;
    }

    public static void registerContentObservers(Context context) {
        if (context == null) {
            return;
        }

        synchronized (OBSERVER_LOCK) {
            Context appContext = context.getApplicationContext();
            if (appContext == null) {
                appContext = context;
            }

            OBSERVER_CONTEXTS.add(unwrapObserverContext(context));

            if (contentObserver == null) {
                ContentResolver resolver = appContext.getContentResolver();
                updateAnimationScales(resolver);

                contentObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
                    @Override
                    public void onChange(boolean selfChange) {
                        onChange(selfChange, null);
                    }

                    @Override
                    public void onChange(boolean selfChange, @Nullable Uri uri) {
                        updateAnimationScales(resolver);
                    }
                };

                resolver.registerContentObserver(
                        Settings.Global.getUriFor(Settings.Global.WINDOW_ANIMATION_SCALE),
                        true, contentObserver
                );
                resolver.registerContentObserver(
                        Settings.Global.getUriFor(Settings.Global.TRANSITION_ANIMATION_SCALE),
                        true, contentObserver
                );
                resolver.registerContentObserver(
                        Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                        true, contentObserver
                );
            }
        }
    }

    private static void updateAnimationScales(ContentResolver resolver) {
        WINDOW_ANIMATION_SCALE.updateObject(Settings.Global.getFloat(
                resolver, Settings.Global.WINDOW_ANIMATION_SCALE,
                1.0f
        ));
        TRANSITION_ANIMATION_SCALE.updateObject(Settings.Global.getFloat(
                resolver, Settings.Global.TRANSITION_ANIMATION_SCALE,
                1.0f
        ));
        ANIMATOR_DURATION_SCALE.updateObject(Settings.Global.getFloat(
                resolver, Settings.Global.ANIMATOR_DURATION_SCALE,
                1.0f
        ));
    }

    public static void unregisterContentObservers(Context context) {
        if (context == null) {
            return;
        }

        synchronized (OBSERVER_LOCK) {
            OBSERVER_CONTEXTS.remove(unwrapObserverContext(context));

            if (contentObserver != null && OBSERVER_CONTEXTS.isEmpty()) {
                Context appContext = context.getApplicationContext();
                if (appContext == null) {
                    appContext = context;
                }

                try {
                    appContext.getContentResolver().unregisterContentObserver(contentObserver);
                } catch (Exception swallowed) {
                    Log.w(TAG, "unregisterContentObservers: non-fatal failure", swallowed);
                }
                contentObserver = null;
            }
        }
    }

    public static int dpToPx(float value) {
        return (int) (dp * value);
    }

    public static float getDensity() {
        return dp;
    }

    public static int spToPx(float value) {
        return (int) (sp * value);
    }

    public static float getScaledDensity() {
        return sp;
    }

    public static int getDotsPerInch() {
        return dpi;
    }

    public static int getWidth() {
        return width;
    }

    public static int getHeight() {
        return height;
    }

    public static int getDefaultPadding() {
        return defaultPadding;
    }

    public static int getNavHeight() {
        return NAV_HEIGHT.getObject();
    }

    public static int getSysUIHeight() {
        return SYS_UI_HEIGHT.getObject();
    }

    public static float getWindowAnimationScale() {
        return WINDOW_ANIMATION_SCALE.getObject();
    }

    public static float getTransitionAnimationScale() {
        return TRANSITION_ANIMATION_SCALE.getObject();
    }

    public static float getAnimatorDurationScale() {
        return ANIMATOR_DURATION_SCALE.getObject();
    }

    public static void addStatusBarListener(ObservableObject.OnSet<Integer> listener) {
        if (listener != null) {
            SYS_UI_HEIGHT.addListener(listener);

            listener.onSet(SYS_UI_HEIGHT.getObject());
        }
    }

    public static void removeStatusBarListener(ObservableObject.OnSet<Integer> listener) {
        if (listener != null) {
            SYS_UI_HEIGHT.removeListener(listener);
        }
    }

    public static void addNavListener(ObservableObject.OnSet<Integer> listener) {
        if (listener != null) {
            NAV_HEIGHT.addListener(listener);

            listener.onSet(NAV_HEIGHT.getObject());
        }
    }

    public static void removeNavListener(ObservableObject.OnSet<Integer> listener) {
        if (listener != null) {
            NAV_HEIGHT.removeListener(listener);
        }
    }

    public static boolean wereTaken() {
        return measured;
    }

    public static boolean isLandscape() {
        return width > height;
    }

    public interface OnMeasureRoot {
        WindowInsets onMeasure(WindowInsets insets);
    }
}
