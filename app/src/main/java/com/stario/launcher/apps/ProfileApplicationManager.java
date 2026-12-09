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

package com.stario.launcher.apps;

import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.os.UserHandle;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.stario.launcher.BuildConfig;
import com.stario.launcher.Stario;
import com.stario.launcher.apps.interfaces.LauncherApplicationListener;
import com.stario.launcher.preferences.Entry;
import com.stario.launcher.ui.utils.UiUtils;
import com.stario.launcher.utils.Utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public final class ProfileApplicationManager {
    private static final String TAG = "ProfileApplicationManager";

    private final List<LauncherApplication> visibleApplicationList;
    private final Map<String, LauncherApplication> applicationMap;
    private final List<LauncherApplicationListener> listeners;
    private final List<LauncherApplication> applicationList;
    private final List<OnLoadReadyListener> readyListeners;
    private final SharedPreferences hiddenApplications;
    private final SharedPreferences applicationLabels;
    private final PackageManager packageManager;
    private final IconPackManager iconPacks;
    private final LauncherApps launcherApps;
    private final LauncherApps.Callback callback;
    public final UserHandle handle;

    private final Object readyLock = new Object();
    private volatile boolean loaded;

    ProfileApplicationManager(Stario stario, UserHandle handle) {
        this.visibleApplicationList = Collections.synchronizedList(new ArrayList<>());
        this.applicationList = Collections.synchronizedList(new ArrayList<>());
        this.applicationMap = new ConcurrentHashMap<>();
        this.listeners = new CopyOnWriteArrayList<>();
        this.applicationLabels = stario.getSharedPreferences(Entry.APPLICATION_LABELS);
        this.hiddenApplications = stario.getSharedPreferences(Entry.HIDDEN_APPS,
                Integer.toString(handle.hashCode()));
        this.packageManager = stario.getPackageManager();
        this.readyListeners = new ArrayList<>();
        this.loaded = false;
        this.handle = handle;

        this.launcherApps = stario.getSystemService(LauncherApps.class);
        this.callback = getReceiver(this.launcherApps);
        if (this.launcherApps != null) {
            this.launcherApps.registerCallback(this.callback);
        }

        this.iconPacks = IconPackManager.from(stario);
        Utils.submitTask(() -> loadApplications(stario));
    }

    private LauncherApps.Callback getReceiver(LauncherApps launcherApps) {
        return new LauncherApps.Callback() {
            @Override
            public void onPackageRemoved(String packageName, UserHandle user) {
                if (!handle.equals(user) || BuildConfig.APPLICATION_ID.equals(packageName)) {
                    return;
                }

                removeApplication(packageName);
            }

            @Override
            public void onPackageAdded(String packageName, UserHandle user) {
                if (!handle.equals(user) || BuildConfig.APPLICATION_ID.equals(packageName)) {
                    return;
                }

                List<LauncherActivityInfo> activities = launcherApps != null
                        ? launcherApps.getActivityList(packageName, handle) : Collections.emptyList();
                ApplicationInfo applicationInfo = getApplicationInfo(packageName);

                if (applicationInfo != null && applicationInfo.enabled) {
                    LauncherApplication app = createApplication(applicationInfo);
                    if (!activities.isEmpty()) {
                        app.componentName = activities.get(0).getComponentName();
                    }
                    addApplication(app);
                }
            }

            @Override
            public void onPackageChanged(String packageName, UserHandle user) {
                if (!handle.equals(user) || BuildConfig.APPLICATION_ID.equals(packageName)) {
                    return;
                }

                List<LauncherActivityInfo> activities = launcherApps != null
                        ? launcherApps.getActivityList(packageName, handle) : Collections.emptyList();
                ApplicationInfo applicationInfo = getApplicationInfo(packageName);

                if (applicationInfo != null) {
                    LauncherApplication application = get(packageName);

                    if (application != null) {
                        if (!applicationInfo.enabled) {
                            removeApplication(packageName);
                        } else {
                            application.info = applicationInfo;
                            if (!activities.isEmpty()) {
                                application.componentName = activities.get(0).getComponentName();
                            }
                            updateApplication(application);
                        }
                    } else {
                        LauncherApplication app = createApplication(applicationInfo);
                        if (!activities.isEmpty()) {
                            app.componentName = activities.get(0).getComponentName();
                        }
                        addApplication(app);
                    }
                } else {
                    removeApplication(packageName);
                }
            }

            @Override
            public void onPackagesAvailable(String[] packageNames, UserHandle user, boolean replacing) {
                for (String packageName : packageNames) {
                    if (replacing) {
                        onPackageChanged(packageName, user);
                    } else {
                        onPackageAdded(packageName, user);
                    }
                }
            }

            @Override
            public void onPackagesUnavailable(String[] packageNames, UserHandle user, boolean replacing) {
                for (String packageName : packageNames) {
                    if (!replacing) {
                        onPackageRemoved(packageName, user);
                    }
                }
            }

            private ApplicationInfo getApplicationInfo(String packageName) {
                boolean containsPackage = applicationMap.containsKey(packageName);
                if (launcherApps.getActivityList(packageName, handle).isEmpty()) {
                    return null;
                }

                ApplicationInfo applicationInfo;
                try {
                    applicationInfo = launcherApps.getApplicationInfo(packageName, 0, handle);

                    if (launcherApps.getActivityList(packageName,
                            handle).isEmpty()) {
                        // Doesn't have any activity that specifies
                        // Intent.ACTION_MAIN and Intent.CATEGORY_LAUNCHER

                        if (containsPackage) {
                            removeApplication(packageName);
                        }

                        return null;
                    }
                } catch (PackageManager.NameNotFoundException exception) {
                    Log.e(TAG, "Package " + packageName + " does not exist.");

                    return null;
                }

                return applicationInfo;
            }
        };
    }

    private void loadApplications(Stario stario) {
        LauncherApps launcherApps = stario.getSystemService(LauncherApps.class);
        if (launcherApps != null) {
            List<LauncherActivityInfo> activityInfoList =
                    launcherApps.getActivityList(null, handle);

            Map<String, android.content.ComponentName> componentNames = new HashMap<>();
            List<ApplicationInfo> iconPackApps = new ArrayList<>();
            List<ApplicationInfo> otherApps = new ArrayList<>();

            for (LauncherActivityInfo activityInfo : activityInfoList) {
                ApplicationInfo applicationInfo = activityInfo.getApplicationInfo();
                if (applicationInfo == null ||
                        BuildConfig.APPLICATION_ID.equals(applicationInfo.packageName)) {
                    continue;
                }

                componentNames.putIfAbsent(applicationInfo.packageName, activityInfo.getComponentName());

                if (iconPacks.checkPackValidity(applicationInfo.packageName)) {
                    iconPackApps.add(applicationInfo);
                } else {
                    otherApps.add(applicationInfo);
                }
            }

            for (ApplicationInfo appInfo : iconPackApps) {
                if (!applicationMap.containsKey(appInfo.packageName)) {
                    LauncherApplication app = createApplication(appInfo);
                    app.componentName = componentNames.get(appInfo.packageName);
                    addApplication(app);
                }
            }

            List<LauncherApplication> snapshot;
            synchronized (this) {
                snapshot = new ArrayList<>(applicationList);
            }
            for (LauncherApplication application : snapshot) {
                iconPacks.updateIcon(application.info.packageName);
            }

            for (ApplicationInfo appInfo : otherApps) {
                if (!applicationMap.containsKey(appInfo.packageName)) {
                    LauncherApplication app = createApplication(appInfo);
                    app.componentName = componentNames.get(appInfo.packageName);
                    addApplication(app);
                }
            }
        }

        List<OnLoadReadyListener> listenersToNotify;
        synchronized (readyLock) {
            loaded = true;
            listenersToNotify = new ArrayList<>(readyListeners);
            readyListeners.clear();
        }

        if (!listenersToNotify.isEmpty()) {
            UiUtils.post(() -> {
                for (OnLoadReadyListener listener : listenersToNotify) {
                    listener.onReady(this);
                }
            });
        }
    }

    public boolean isReady() {
        return loaded;
    }

    public void addOnReadyListener(OnLoadReadyListener listener) {
        if (listener == null) {
            return;
        }

        boolean alreadyLoaded;
        synchronized (readyLock) {
            alreadyLoaded = loaded;
            if (!alreadyLoaded) {
                readyListeners.add(listener);
            }
        }

        if (alreadyLoaded) {
            listener.onReady(this);
        }
    }

    public void updateApplication(LauncherApplication application) {
        iconPacks.updateIcon(application.info.packageName);

        // might double update, which is fine if loading the icon takes a while
        notifyUpdate(application);
    }

    void update() {
        List<LauncherApplication> snapshot;
        synchronized (this) {
            snapshot = new ArrayList<>(applicationList);
        }
        for (LauncherApplication application : snapshot) {
            updateApplication(application);
        }
    }

    public void updateLabel(LauncherApplication application, String label) {
        if (application == null) {
            return;
        }

        String oldLabel = application.label;

        if (label != null) {
            if (!label.isEmpty() && !application.label.equals(label)) {
                application.label = label;
            }
        } else {
            application.label = application.info.loadLabel(packageManager).toString();
        }

        if (!oldLabel.equals(application.label)) {
            synchronized (this) {
                if (applicationList.remove(application)) {
                    addApplicationToList(application, applicationList);
                }
                if (visibleApplicationList.remove(application)) {
                    addApplicationToList(application, visibleApplicationList);
                }
            }

            applicationLabels.edit()
                    .putString(application.info.packageName, label)
                    .apply();

            if (isVisibleToUser(application.info.packageName)) {
                notifyUpdate(application);
            }
        }
    }

    void notifyUpdate(LauncherApplication application) {
        for (LauncherApplicationListener listener : listeners) {
            if (listener != null) {
                listener.onUpdated(application);
            }
        }
    }

    private LauncherApplication createApplication(ApplicationInfo applicationInfo) {
        LauncherApplication application = new LauncherApplication(applicationInfo,
                handle, getLabel(applicationInfo));

        application.category = CategoryManager.getInstance()
                .getCategoryIdentifier(applicationInfo, handle);

        return application;
    }

    private String getLabel(ApplicationInfo applicationInfo) {
        String label = applicationLabels.getString(applicationInfo.packageName, null);

        if (label == null) {
            label = applicationInfo.loadLabel(packageManager).toString();
        }

        return label;
    }

    /**
     * Method to get the {@link LauncherApplication} object at index
     *
     * @param index The index of the application
     * @return {@link LauncherApplication} at index
     */
    @Nullable
    public synchronized LauncherApplication get(int index) {
        if (index >= 0 && index < visibleApplicationList.size()) {
            return visibleApplicationList.get(index);
        } else {
            return LauncherApplication.FALLBACK_APP;
        }
    }

    /**
     * Method to get the {@link LauncherApplication} object at index
     *
     * @param index  The index of the application
     * @param hidden If true, account for hidden items
     * @return {@link LauncherApplication} at index
     */
    @Nullable
    public synchronized LauncherApplication get(int index, boolean hidden) {
        if (hidden) {
            if (index >= 0 && index < applicationList.size()) {
                return applicationList.get(index);
            } else {
                return LauncherApplication.FALLBACK_APP;
            }
        } else {
            return get(index);
        }
    }

    /**
     * Method to get the {@link LauncherApplication} object by package name
     *
     * @param packageName The package name of the application
     * @return {@link LauncherApplication} at index
     */
    @Nullable
    public LauncherApplication get(@NonNull String packageName) {
        return applicationMap.getOrDefault(packageName, LauncherApplication.FALLBACK_APP);
    }

    public synchronized int getActualSize() {
        return applicationList.size();
    }

    public synchronized int getSize() {
        return visibleApplicationList.size();
    }

    private synchronized void addApplication(LauncherApplication application) {
        applicationMap.put(application.info.packageName, application);

        addApplicationToList(application, applicationList);
        if (isVisibleToUser(application.info.packageName)) {
            addApplicationToList(application, visibleApplicationList);

            for (LauncherApplicationListener listener : listeners) {
                if (listener != null) {
                    listener.onInserted(application);
                }
            }
        }

        iconPacks.add(application);
        iconPacks.updateIcon(application.info.packageName);

        CategoryManager.getInstance()
                .addApplication(application);
    }

    private synchronized void addApplicationToList(LauncherApplication applicationToAdd, List<LauncherApplication> list) {
        int left = 0;
        int right = list.size() - 1;

        while (left <= right) {
            int middle = (left + right) >>> 1;

            LauncherApplication application = list.get(middle);
            int compareValue = application.label
                    .compareToIgnoreCase(applicationToAdd.label);

            if (compareValue < 0) {
                left = middle + 1;
            } else if (compareValue > 0) {
                right = middle - 1;
            } else {
                for (int i = middle; i < list.size() &&
                        list.get(i).label.compareToIgnoreCase(applicationToAdd.label) == 0; i++) {
                    if (list.get(i).info.packageName.equals(applicationToAdd.info.packageName)) {
                        return;
                    }
                }
                for (int i = middle - 1; i >= 0 &&
                        list.get(i).label.compareToIgnoreCase(applicationToAdd.label) == 0; i--) {
                    if (list.get(i).info.packageName.equals(applicationToAdd.info.packageName)) {
                        return;
                    }
                }
                list.add(middle, applicationToAdd);

                return;
            }
        }

        list.add(left, applicationToAdd);
    }

    private synchronized void removeApplication(String packageName) {
        LauncherApplication application = applicationMap.getOrDefault(packageName, LauncherApplication.FALLBACK_APP);

        if (application != LauncherApplication.FALLBACK_APP) {
            for (LauncherApplicationListener listener : listeners) {
                if (listener != null) {
                    listener.onPrepareRemoval();
                }
            }

            applicationMap.remove(packageName);
            visibleApplicationList.remove(application);
            applicationList.remove(application);

            iconPacks.remove(application);
            CategoryManager.getInstance()
                    .removeApplication(application);

            for (LauncherApplicationListener listener : listeners) {
                if (listener != null) {
                    listener.onRemoved(application);
                }
            }
        }
    }

    public synchronized void showApplication(LauncherApplication application) {
        hiddenApplications.edit()
                .remove(application.info.packageName)
                .apply();

        if (!visibleApplicationList.contains(application)) {
            addApplicationToList(application, visibleApplicationList);
            CategoryManager.getInstance()
                    .addApplication(application);

            for (LauncherApplicationListener listener : listeners) {
                if (listener != null) {
                    listener.onShowed(application);
                }
            }
        }
    }

    public synchronized void hideApplication(LauncherApplication application) {
        hiddenApplications.edit()
                .putBoolean(application.info.packageName, true)
                .apply();

        for (LauncherApplicationListener listener : listeners) {
            if (listener != null) {
                listener.onPrepareHiding();
            }
        }

        visibleApplicationList.remove(application);
        CategoryManager.getInstance()
                .removeApplication(application);

        for (LauncherApplicationListener listener : listeners) {
            if (listener != null) {
                listener.onHidden(application);
            }
        }
    }

    public void addApplicationListener(LauncherApplicationListener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public void removeApplicationListener(LauncherApplicationListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public void destroy() {
        if (launcherApps != null && callback != null) {
            try {
                launcherApps.unregisterCallback(callback);
            } catch (Exception swallowed) {
                Log.w(TAG, "destroy: non-fatal failure", swallowed);
            }
        }
        listeners.clear();
    }

    public boolean isVisibleToUser(LauncherApplication application) {
        return application != null && isVisibleToUser(application.info.packageName);
    }

    public boolean isVisibleToUser(String packageName) {
        return !hiddenApplications.contains(packageName);
    }

    /**
     * @return Index of application in the hidden list
     **/
    public synchronized int indexOf(LauncherApplication application) {
        return applicationList.indexOf(application);
    }

    public interface OnLoadReadyListener {
        void onReady(ProfileApplicationManager manager);
    }
}
