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

package com.stario.launcher.ui.utils;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.util.Log;

import androidx.annotation.Nullable;

import com.stario.launcher.utils.Utils;

/**
 * Legacy broadcast receiver watcher for {@link Intent#ACTION_CLOSE_SYSTEM_DIALOGS}.
 *
 * <p>This is the only way to observe a home/recent press on Android 10–11 (API 29–30). From
 * Android 12 (API 31) the broadcast is no longer delivered to third-party launchers, so
 * {@link #startWatch()} becomes a no-op there and home detection is handled by
 * {@code Launcher#onNewIntent()}. The class is kept because dropping it would regress API 29–30
 * behaviour.</p>
 *
 * <p>Registration intentionally uses the application context so no {@code Activity} is retained by
 * the process-wide receiver registry.</p>
 */
@Deprecated
public class HomeWatcher {
    private static final String TAG = "HomeWatcher";

    private final IntentFilter filter;
    private final Context context;

    private InnerReceiver receiver;
    private OnHomePressedListener listener;
    private boolean registered;

    public HomeWatcher(@Nullable Context context) {
        this.context = context != null ? context.getApplicationContext() : null;
        this.filter = new IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
    }

    public void setOnHomePressedListener(OnHomePressedListener listener) {
        this.listener = listener;
        this.receiver = new InnerReceiver();
    }

    /**
     * Whether this device can still deliver the legacy broadcast at all.
     */
    public static boolean isSupported() {
        return !Utils.isMinimumSDK(Build.VERSION_CODES.S);
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    public void startWatch() {
        if (receiver == null || context == null || registered) {
            return;
        }

        // Android 12+ restricts ACTION_CLOSE_SYSTEM_DIALOGS; onNewIntent in Launcher handles home detection.
        if (!isSupported()) {
            return;
        }

        try {
            if (Utils.isMinimumSDK(Build.VERSION_CODES.TIRAMISU)) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter);
            }
            registered = true;
        } catch (Exception exception) {
            Log.w(TAG, "startWatch: could not register home watcher", exception);
        }
    }

    public void stopWatch() {
        if (receiver == null || context == null || !registered) {
            return;
        }

        registered = false;

        try {
            context.unregisterReceiver(receiver);
        } catch (IllegalArgumentException exception) {
            Log.w(TAG, "stopWatch: receiver was not registered", exception);
        }
    }

    class InnerReceiver extends BroadcastReceiver {
        private static final String SYSTEM_DIALOG_REASON_RECENT_APPS = "recentapps";
        private static final String SYSTEM_DIALOG_REASON_HOME_KEY = "homekey";

        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) {
                return;
            }

            String action = intent.getAction();

            if (action != null &&
                    action.equals(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)) {
                String reason = intent.getStringExtra("reason");

                if (reason != null && listener != null) {
                    if (reason.equals(SYSTEM_DIALOG_REASON_HOME_KEY) ||
                            reason.equals(SYSTEM_DIALOG_REASON_RECENT_APPS)) {
                        listener.onHomePressed();
                    }
                }
            }
        }
    }

    public interface OnHomePressedListener {
        void onHomePressed();
    }
}
