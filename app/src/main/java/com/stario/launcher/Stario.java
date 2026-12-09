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

package com.stario.launcher;

import android.app.Application;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ProcessLifecycleOwner;

import com.stario.launcher.apps.ProfileManager;
import com.stario.launcher.controlpanel.overlay.ControlPanelHost;
import com.stario.launcher.controlpanel.root.PersistentRootShell;
import com.stario.launcher.preferences.Entry;
import com.stario.launcher.preferences.Vibrations;
import com.stario.launcher.ui.Measurements;
import com.stario.launcher.ui.dialogs.DialogBackgroundDimmingController;
import com.stario.launcher.ui.icons.IconRenderCache;
import com.stario.launcher.utils.RootManager;
import com.topjohnwu.superuser.Shell;

import org.chickenhook.restrictionbypass.Unseal;

import java.util.ArrayList;
import java.util.List;

public class Stario extends Application {
    static {
        Shell.enableVerboseLogging = BuildConfig.DEBUG;
        Shell.setDefaultBuilder(Shell.Builder.create().setTimeout(10));
    }

    private static final String TAG = "Stario";
    private static final String CRASH_TIMESTAMPS_KEY = "com.stario.STARTUP_CRASH_TIMESTAMPS";
    private static final long CRASH_WINDOW_MS = 15_000L;
    private static final int CRASH_THRESHOLD = 3;
    private static final long HEALTHY_UPTIME_CLEAR_MS = 12_000L;

    public static final class CrashLoopResult {
        public final boolean enterSafeMode;
        public final String nextSerializedTimestamps;

        public CrashLoopResult(boolean enterSafeMode, String nextSerializedTimestamps) {
            this.enterSafeMode = enterSafeMode;
            this.nextSerializedTimestamps = nextSerializedTimestamps;
        }
    }

    @VisibleForTesting
    public static CrashLoopResult recordAndEvaluateCrashLoop(@Nullable String serializedTimestamps,
                                                             long nowMs,
                                                             long windowMs,
                                                             int threshold) {
        List<Long> kept = new ArrayList<>();
        if (serializedTimestamps != null && !serializedTimestamps.isEmpty()) {
            String[] parts = serializedTimestamps.split(",");
            for (String part : parts) {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                try {
                    long ts = Long.parseLong(trimmed);
                    if (nowMs >= ts && (nowMs - ts) <= windowMs) {
                        kept.add(ts);
                    }
                } catch (NumberFormatException swallowed) {
                    Log.w(TAG, "recordAndEvaluateCrashLoop: non-fatal failure", swallowed);
                }
            }
        }
        kept.add(nowMs);

        if (kept.size() >= threshold) {
            return new CrashLoopResult(true, "");
        }

        StringBuilder next = new StringBuilder();
        for (int i = 0; i < kept.size(); i++) {
            if (i > 0) {
                next.append(',');
            }
            next.append(kept.get(i));
        }
        return new CrashLoopResult(false, next.toString());
    }

    @Override
    public void onCreate() {
        super.onCreate();

        installCrashLoopGuard();

        try {
            Unseal.unseal();
        } catch (Exception exception) {
            Log.e("Stario", "Could not unseal the process.", exception);
        }

        Vibrations.from(this);
        IconRenderCache.getInstance(this);
        ProfileManager.from(this);
        if (RootManager.getInstance(this).isRootModeEnabled()) {
            PersistentRootShell.INSTANCE.warmUpAsync();
        }
        ControlPanelHost.INSTANCE.syncThemeFromContext(this);
        ControlPanelHost.INSTANCE.ensureServiceRunning(this);

        ProcessLifecycleOwner.get()
                .getLifecycle()
                .addObserver(new DefaultLifecycleObserver() {
                    @Override
                    public void onStart(@NonNull LifecycleOwner owner) {
                        if (!Measurements.wereTaken()) {
                            Log.w("Stario", "Measurements were not taken yet.");
                        }
                    }
                });
    }

    private void installCrashLoopGuard() {
        final SharedPreferences settings = getSettings();
        final Handler handler = new Handler(Looper.getMainLooper());
        handler.postDelayed(() -> {
            if (settings.contains(CRASH_TIMESTAMPS_KEY)) {
                settings.edit().remove(CRASH_TIMESTAMPS_KEY).apply();
            }
        }, HEALTHY_UPTIME_CLEAR_MS);

        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                long now = System.currentTimeMillis();
                String existing = settings.getString(CRASH_TIMESTAMPS_KEY, "");
                CrashLoopResult eval = recordAndEvaluateCrashLoop(
                        existing, now, CRASH_WINDOW_MS, CRASH_THRESHOLD);
                SharedPreferences.Editor editor = settings.edit()
                        .putString(CRASH_TIMESTAMPS_KEY, eval.nextSerializedTimestamps);
                if (eval.enterSafeMode) {
                    editor.putBoolean(DialogBackgroundDimmingController.LOW_SPEC_KEY, true);
                    // The process is about to be killed, so an asynchronous apply() would be lost;
                    // commit() is intentional here despite the lint warning.
                    //noinspection ApplySharedPref
                    boolean rootReset = getSharedPreferences(Entry.ROOT).edit()
                            .putBoolean(RootManager.PREF_ROOT_REMOTE_TRANSITIONS, false)
                            .commit();
                    if (!rootReset) {
                        Log.e(TAG, "Could not persist root remote-transition reset during crash handling.");
                    }
                }
                //noinspection ApplySharedPref
                if (!editor.commit()) {
                    Log.e(TAG, "Could not persist crash-loop timestamps; safe mode may not engage.");
                }
            } catch (Throwable exception) {
                // Never mask the original crash: log and fall through to the previous handler.
                Log.e(TAG, "Crash-loop guard failed.", exception);
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable);
            }
        });
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);

        IconRenderCache.getInstance(this).onTrimMemory(level);
    }

    //warn the usage of malformed preference stores
    @Override
    public SharedPreferences getSharedPreferences(String name, int mode) {
        if (!Entry.isValid(name)) {
            Log.w("Stario", "getSharedPreferences: " + name +
                    " should be part of " + Entry.class.getCanonicalName());
        }

        return super.getSharedPreferences(name, mode);
    }

    public SharedPreferences getSharedPreferences(Entry entry) {
        return super.getSharedPreferences(entry.toString(), MODE_PRIVATE);
    }

    public SharedPreferences getSharedPreferences(Entry entry, String subPreference) {
        return super.getSharedPreferences(entry.toSubPreference(subPreference), MODE_PRIVATE);
    }

    public SharedPreferences getSettings() {
        return getSharedPreferences(Entry.STARIO);
    }
}
