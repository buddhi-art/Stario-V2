/*
 * Copyright (C) 2026 Buddhi Raj Gautam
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

package com.stario.launcher.services;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.stario.launcher.Stario;
import com.stario.launcher.preferences.Entry;
import com.stario.launcher.utils.Utils;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Tracks active notification counts per package from {@link NotificationService}
 * so drawer, search, home screen icons, and folders can display live notification dots.
 */
public final class NotificationDotManager {
    private static final String TAG = "NotificationDotManager";
    public interface Listener {
        void onNotificationDotsChanged();
    }

    private static volatile NotificationDotManager instance;

    private final Context appContext;
    private final SharedPreferences settingsPrefs;
    private final ConcurrentHashMap<String, Integer> packageCounts = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private volatile BroadcastReceiver notificationReceiver;
    private volatile SharedPreferences.OnSharedPreferenceChangeListener preferenceChangeListener;

    private NotificationDotManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        if (this.appContext instanceof Stario) {
            this.settingsPrefs = ((Stario) this.appContext).getSettings();
        } else {
            this.settingsPrefs = this.appContext.getSharedPreferences(Entry.STARIO.toString(), Context.MODE_PRIVATE);
        }

        seedFromRunningService();
        registerReceiver();
    }

    public static NotificationDotManager getInstance(@NonNull Context context) {
        NotificationDotManager current = instance;
        if (current == null) {
            synchronized (NotificationDotManager.class) {
                current = instance;
                if (current == null) {
                    current = new NotificationDotManager(context);
                    instance = current;
                }
            }
        }
        return current;
    }

    public boolean isDotsEnabled() {
        return settingsPrefs.getBoolean(NotificationService.NOTIFICATION_DOTS, true)
                && Utils.isNotificationServiceEnabled(appContext);
    }

    public void setDotsPrefEnabled(boolean enabled) {
        settingsPrefs.edit().putBoolean(NotificationService.NOTIFICATION_DOTS, enabled).apply();
        notifyListeners();
    }

    public boolean getDotsPrefEnabled() {
        return settingsPrefs.getBoolean(NotificationService.NOTIFICATION_DOTS, true);
    }

    public int getNotificationCount(@Nullable String packageName) {
        if (packageName == null || !isDotsEnabled()) {
            return 0;
        }
        Integer count = packageCounts.get(packageName);
        return count != null ? Math.max(0, count) : 0;
    }

    public void addListener(@NonNull Listener listener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(@NonNull Listener listener) {
        listeners.remove(listener);
    }

    private void seedFromRunningService() {
        NotificationService service = NotificationService.getInstance();
        if (service != null) {
            try {
                StatusBarNotification[] active = service.getActiveNotifications();
                Map<String, Integer> map = NotificationService.convertToNotificationMap(active);
                packageCounts.clear();
                packageCounts.putAll(map);
            } catch (Throwable swallowed) {
                Log.w(TAG, "seedFromRunningService: non-fatal failure", swallowed);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void registerReceiver() {
        if (notificationReceiver != null) {
            // registerReceiver is not idempotent; guard against a second registration.
            return;
        }

        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null) {
                    return;
                }
                String action = intent.getAction();
                if (NotificationService.NOTIFICATIONS_EVENT.equals(action)) {
                    Object extra = intent.getSerializableExtra(NotificationService.TARGET_NOTIFICATION);
                    if (extra instanceof Map) {
                        packageCounts.clear();
                        Map<?, ?> map = (Map<?, ?>) extra;
                        for (Map.Entry<?, ?> entry : map.entrySet()) {
                            if (entry.getKey() instanceof String && entry.getValue() instanceof Integer) {
                                int c = (Integer) entry.getValue();
                                if (c > 0) {
                                    packageCounts.put((String) entry.getKey(), c);
                                }
                            }
                        }
                        notifyListeners();
                    }
                } else if (NotificationService.UPDATE_NOTIFICATIONS.equals(action)) {
                    String pkg = intent.getStringExtra(NotificationService.TARGET_NOTIFICATION);
                    int count = intent.getIntExtra(NotificationService.NOTIFICATION_COUNT, 0);
                    if (pkg != null) {
                        if (count > 0) {
                            packageCounts.put(pkg, count);
                        } else {
                            packageCounts.remove(pkg);
                        }
                        notifyListeners();
                    }
                }
            }
        };

        IntentFilter filter = new IntentFilter();
        filter.addAction(NotificationService.NOTIFICATIONS_EVENT);
        filter.addAction(NotificationService.UPDATE_NOTIFICATIONS);
        try {
            if (Utils.isMinimumSDK(Build.VERSION_CODES.TIRAMISU)) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                //noinspection UnspecifiedRegisterReceiverFlag
                appContext.registerReceiver(receiver, filter);
            }
            notificationReceiver = receiver;
        } catch (Exception exception) {
            Log.w(TAG, "registerReceiver: could not register notification receiver", exception);
            return;
        }

        if (preferenceChangeListener == null) {
            preferenceChangeListener = (prefs, key) -> {
                if (NotificationService.NOTIFICATION_DOTS.equals(key)) {
                    notifyListeners();
                }
            };
            settingsPrefs.registerOnSharedPreferenceChangeListener(preferenceChangeListener);
        }
    }

    /**
     * Detaches the process-wide listeners.
     *
     * <p>The manager is an application-scoped singleton, so this is not needed for correctness at
     * runtime, but it keeps {@link #registerReceiver()} idempotent and lets owners (and tests)
     * release the receiver explicitly.</p>
     */
    public void release() {
        BroadcastReceiver receiver = notificationReceiver;
        notificationReceiver = null;

        if (receiver != null) {
            try {
                appContext.unregisterReceiver(receiver);
            } catch (IllegalArgumentException exception) {
                Log.w(TAG, "release: notification receiver was not registered", exception);
            }
        }

        SharedPreferences.OnSharedPreferenceChangeListener listener = preferenceChangeListener;
        preferenceChangeListener = null;

        if (listener != null) {
            settingsPrefs.unregisterOnSharedPreferenceChangeListener(listener);
        }
    }

    private void notifyListeners() {
        for (Listener listener : listeners) {
            listener.onNotificationDotsChanged();
        }
    }
}
