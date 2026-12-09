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

package com.stario.launcher.apps.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.UserHandle;
import android.os.UserManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.stario.launcher.Stario;
import com.stario.launcher.apps.LauncherApplication;
import com.stario.launcher.apps.ProfileApplicationManager;
import com.stario.launcher.apps.ProfileManager;
import com.stario.launcher.preferences.Entry;
import com.stario.launcher.utils.Utils;

import java.lang.reflect.Type;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import android.util.Log;

/**
 * Persistent store for pinned apps and folders placed directly on the home screen,
 * plus home screen icon label and size preferences.
 */
public final class HomeWorkspaceManager {
    private static final String TAG = "HomeWorkspaceManager";
    public static final String PREF_WORKSPACE_ITEMS = "com.stario.HOME_WORKSPACE_ITEMS";
    public static final String PREF_WORKSPACE_VISIBLE = "com.stario.HOME_WORKSPACE_VISIBLE";
    public static final String PREF_HOME_SHOW_LABELS = "com.stario.HOME_SHOW_LABELS";
    public static final String PREF_HOME_ICON_SIZE_DP = "com.stario.HOME_ICON_SIZE_DP";

    public static final int DEFAULT_HOME_ICON_SIZE_DP = 56;
    public static final int MIN_HOME_ICON_SIZE_DP = 44;
    public static final int MAX_HOME_ICON_SIZE_DP = 72;

    public static final int TYPE_APP = 0;
    public static final int TYPE_FOLDER = 1;

    public interface Listener {
        void onWorkspaceChanged();
    }

    public static final class AppRef {
        @NonNull
        public final String packageName;
        public final long profileSerial;

        public AppRef(@NonNull String packageName, long profileSerial) {
            this.packageName = packageName;
            this.profileSerial = profileSerial;
        }

        public boolean matches(@NonNull AppRef other) {
            return packageName.equals(other.packageName) && profileSerial == other.profileSerial;
        }
    }

    public static final class HomeItem {
        @NonNull
        public final String id;
        public final int type;
        @Nullable
        public final AppRef app;
        @NonNull
        public String title;
        @NonNull
        public final List<AppRef> folderApps;

        public HomeItem(@NonNull String id,
                        int type,
                        @Nullable AppRef app,
                        @NonNull String title,
                        @NonNull List<AppRef> folderApps) {
            this.id = id;
            this.type = type;
            this.app = app;
            this.title = title;
            this.folderApps = new ArrayList<>(folderApps);
        }

        public static HomeItem forApp(@NonNull AppRef ref) {
            return new HomeItem(UUID.randomUUID().toString(), TYPE_APP, ref, "", Collections.emptyList());
        }

        public static HomeItem forFolder(@NonNull String title, @NonNull List<AppRef> apps) {
            return new HomeItem(UUID.randomUUID().toString(), TYPE_FOLDER, null,
                    title.trim().isEmpty() ? "Folder" : title.trim(), apps);
        }

        @NonNull
        public HomeItem copy() {
            List<AppRef> appsCopy = new ArrayList<>(folderApps.size());
            for (AppRef ref : folderApps) {
                appsCopy.add(new AppRef(ref.packageName, ref.profileSerial));
            }
            return new HomeItem(id, type,
                    app != null ? new AppRef(app.packageName, app.profileSerial) : null,
                    title, appsCopy);
        }
    }

    private static volatile HomeWorkspaceManager instance;

    private final Context appContext;
    private final SharedPreferences prefs;
    private final UserManager userManager;
    private final List<HomeItem> items = new ArrayList<>();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private HomeWorkspaceManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.userManager = (UserManager) appContext.getSystemService(Context.USER_SERVICE);
        if (this.appContext instanceof Stario) {
            this.prefs = ((Stario) this.appContext).getSharedPreferences(Entry.HOME_WORKSPACE);
        } else {
            this.prefs = this.appContext.getSharedPreferences(Entry.HOME_WORKSPACE.toString(), Context.MODE_PRIVATE);
        }
        synchronized (items) {
            items.addAll(parseItemsJson(prefs.getString(PREF_WORKSPACE_ITEMS, "[]")));
        }
    }

    public static HomeWorkspaceManager getInstance(@NonNull Context context) {
        HomeWorkspaceManager current = instance;
        if (current == null) {
            synchronized (HomeWorkspaceManager.class) {
                current = instance;
                if (current == null) {
                    current = new HomeWorkspaceManager(context);
                    instance = current;
                }
            }
        }
        return current;
    }

    @NonNull
    public SharedPreferences getPreferences() {
        return prefs;
    }

    public boolean isWorkspaceVisible() {
        return prefs.getBoolean(PREF_WORKSPACE_VISIBLE, true);
    }

    public void setWorkspaceVisible(boolean visible) {
        prefs.edit().putBoolean(PREF_WORKSPACE_VISIBLE, visible).apply();
    }

    public boolean isShowLabelsEnabled() {
        return prefs.getBoolean(PREF_HOME_SHOW_LABELS, true);
    }

    public void setShowLabelsEnabled(boolean show) {
        prefs.edit().putBoolean(PREF_HOME_SHOW_LABELS, show).apply();
    }

    public int getHomeIconSizeDp() {
        int val = prefs.getInt(PREF_HOME_ICON_SIZE_DP, DEFAULT_HOME_ICON_SIZE_DP);
        return Math.max(MIN_HOME_ICON_SIZE_DP, Math.min(MAX_HOME_ICON_SIZE_DP, val));
    }

    public void setHomeIconSizeDp(int dp) {
        int clamped = Math.max(MIN_HOME_ICON_SIZE_DP, Math.min(MAX_HOME_ICON_SIZE_DP, dp));
        prefs.edit().putInt(PREF_HOME_ICON_SIZE_DP, clamped).apply();
    }

    public void addListener(@NonNull Listener listener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(@NonNull Listener listener) {
        listeners.remove(listener);
    }

    private void notifyWorkspaceChanged() {
        for (Listener listener : listeners) {
            listener.onWorkspaceChanged();
        }
    }

    private void saveLocked() {
        prefs.edit().putString(PREF_WORKSPACE_ITEMS, serializeItems(items)).apply();
    }

    @NonNull
    public List<HomeItem> getItems() {
        synchronized (items) {
            List<HomeItem> copy = new ArrayList<>(items.size());
            for (HomeItem item : items) {
                copy.add(item.copy());
            }
            return copy;
        }
    }

    @Nullable
    public HomeItem getItem(@NonNull String itemId) {
        synchronized (items) {
            for (HomeItem item : items) {
                if (item.id.equals(itemId)) {
                    return item.copy();
                }
            }
            return null;
        }
    }

    @NonNull
    public List<HomeItem> getFolders() {
        synchronized (items) {
            List<HomeItem> folders = new ArrayList<>();
            for (HomeItem item : items) {
                if (item.type == TYPE_FOLDER) {
                    folders.add(item.copy());
                }
            }
            return folders;
        }
    }

    public AppRef toAppRef(@NonNull LauncherApplication app) {
        long serial = 0L;
        if (userManager != null) {
            long resolved = userManager.getSerialNumberForUser(app.getProfile());
            if (resolved >= 0) {
                serial = resolved;
            }
        }
        return new AppRef(app.getInfo().packageName, serial);
    }

    @NonNull
    public LauncherApplication resolveApplication(@NonNull AppRef ref) {
        ProfileManager profileManager = ProfileManager.getInstance();
        UserHandle targetHandle = userManager != null
                ? userManager.getUserForSerialNumber(ref.profileSerial)
                : null;
        if (targetHandle != null) {
            ProfileApplicationManager pam = profileManager.getProfile(targetHandle);
            if (pam != null) {
                LauncherApplication found = pam.get(ref.packageName);
                if (found != null && found != LauncherApplication.FALLBACK_APP) {
                    return found;
                }
            }
        }
        LauncherApplication fallback = profileManager.getApplication(ref.packageName);
        return fallback != null ? fallback : LauncherApplication.FALLBACK_APP;
    }

    public boolean isAppOnHomeRoot(@NonNull LauncherApplication app) {
        AppRef target = toAppRef(app);
        synchronized (items) {
            for (HomeItem item : items) {
                if (item.type == TYPE_APP && item.app != null && item.app.matches(target)) {
                    return true;
                }
            }
            return false;
        }
    }

    public void addApp(@NonNull LauncherApplication app) {
        AppRef ref = toAppRef(app);
        boolean changed = false;
        synchronized (items) {
            boolean exists = false;
            for (HomeItem item : items) {
                if (item.type == TYPE_APP && item.app != null && item.app.matches(ref)) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                items.add(HomeItem.forApp(ref));
                saveLocked();
                changed = true;
            }
        }
        if (changed) {
            notifyWorkspaceChanged();
        }
    }

    public void removeAppFromHomeRoot(@NonNull LauncherApplication app) {
        AppRef ref = toAppRef(app);
        boolean changed = false;
        synchronized (items) {
            for (int i = items.size() - 1; i >= 0; i--) {
                HomeItem item = items.get(i);
                if (item.type == TYPE_APP && item.app != null && item.app.matches(ref)) {
                    items.remove(i);
                    changed = true;
                }
            }
            if (changed) {
                saveLocked();
            }
        }
        if (changed) {
            notifyWorkspaceChanged();
        }
    }

    public void removeItem(@NonNull String itemId) {
        boolean changed = false;
        synchronized (items) {
            for (int i = items.size() - 1; i >= 0; i--) {
                if (items.get(i).id.equals(itemId)) {
                    items.remove(i);
                    changed = true;
                    break;
                }
            }
            if (changed) {
                saveLocked();
            }
        }
        if (changed) {
            notifyWorkspaceChanged();
        }
    }

    @NonNull
    public String createFolder(@NonNull String name, @NonNull List<LauncherApplication> apps) {
        List<AppRef> refs = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (LauncherApplication app : apps) {
            if (app == null || app == LauncherApplication.FALLBACK_APP) {
                continue;
            }
            AppRef ref = toAppRef(app);
            String k = ref.packageName + ":" + ref.profileSerial;
            if (seen.add(k)) {
                refs.add(ref);
            }
        }
        HomeItem folder = HomeItem.forFolder(name, refs);
        synchronized (items) {
            items.add(folder);
            saveLocked();
        }
        notifyWorkspaceChanged();
        return folder.id;
    }

    public void renameFolder(@NonNull String folderId, @NonNull String newName) {
        String trimmed = newName.trim();
        if (trimmed.isEmpty()) {
            trimmed = "Folder";
        }
        boolean changed = false;
        synchronized (items) {
            for (HomeItem item : items) {
                if (item.id.equals(folderId) && item.type == TYPE_FOLDER) {
                    if (!trimmed.equals(item.title)) {
                        item.title = trimmed;
                        saveLocked();
                        changed = true;
                    }
                    break;
                }
            }
        }
        if (changed) {
            notifyWorkspaceChanged();
        }
    }

    public void addAppToFolder(@NonNull String folderId, @NonNull LauncherApplication app) {
        addAppsToFolder(folderId, Collections.singletonList(app));
    }

    public void addAppsToFolder(@NonNull String folderId, @NonNull List<LauncherApplication> apps) {
        boolean changed = false;
        synchronized (items) {
            for (HomeItem item : items) {
                if (item.id.equals(folderId) && item.type == TYPE_FOLDER) {
                    for (LauncherApplication app : apps) {
                        if (app == null || app == LauncherApplication.FALLBACK_APP) {
                            continue;
                        }
                        AppRef ref = toAppRef(app);
                        if (!containsApp(item.folderApps, ref)) {
                            item.folderApps.add(ref);
                            changed = true;
                        }
                    }
                    if (changed) {
                        saveLocked();
                    }
                    break;
                }
            }
        }
        if (changed) {
            notifyWorkspaceChanged();
        }
    }

    public void removeAppFromFolder(@NonNull String folderId, @NonNull LauncherApplication app) {
        AppRef ref = toAppRef(app);
        boolean changed = false;
        synchronized (items) {
            for (int i = 0; i < items.size(); i++) {
                HomeItem item = items.get(i);
                if (item.id.equals(folderId) && item.type == TYPE_FOLDER) {
                    for (int j = item.folderApps.size() - 1; j >= 0; j--) {
                        if (item.folderApps.get(j).matches(ref)) {
                            item.folderApps.remove(j);
                            changed = true;
                        }
                    }
                    if (item.folderApps.isEmpty()) {
                        items.remove(i);
                        changed = true;
                    }
                    if (changed) {
                        saveLocked();
                    }
                    break;
                }
            }
        }
        if (changed) {
            notifyWorkspaceChanged();
        }
    }

    public void moveItem(int fromIndex, int toIndex) {
        boolean changed = false;
        synchronized (items) {
            if (fromIndex >= 0 && fromIndex < items.size()
                    && toIndex >= 0 && toIndex < items.size()
                    && fromIndex != toIndex) {
                HomeItem moved = items.remove(fromIndex);
                items.add(toIndex, moved);
                saveLocked();
                changed = true;
            }
        }
        if (changed) {
            notifyWorkspaceChanged();
        }
    }

    public void moveAppInFolder(@NonNull String folderId, int fromIndex, int toIndex) {
        boolean changed = false;
        synchronized (items) {
            for (HomeItem item : items) {
                if (item.id.equals(folderId) && item.type == TYPE_FOLDER) {
                    if (fromIndex >= 0 && fromIndex < item.folderApps.size()
                            && toIndex >= 0 && toIndex < item.folderApps.size()
                            && fromIndex != toIndex) {
                        AppRef moved = item.folderApps.remove(fromIndex);
                        item.folderApps.add(toIndex, moved);
                        saveLocked();
                        changed = true;
                    }
                    break;
                }
            }
        }
        if (changed) {
            notifyWorkspaceChanged();
        }
    }

    public boolean mergeItemIntoTarget(int sourceIndex, int targetIndex, @NonNull String defaultFolderName) {
        boolean changed = false;
        synchronized (items) {
            changed = mergeLocked(items, sourceIndex, targetIndex, defaultFolderName);
            if (changed) {
                saveLocked();
            }
        }
        if (changed) {
            notifyWorkspaceChanged();
        }
        return changed;
    }

    @VisibleForTesting
    public static boolean mergeLocked(@NonNull List<HomeItem> list,
                                      int sourceIndex,
                                      int targetIndex,
                                      @NonNull String defaultFolderName) {
        if (sourceIndex < 0 || sourceIndex >= list.size()
                || targetIndex < 0 || targetIndex >= list.size()
                || sourceIndex == targetIndex) {
            return false;
        }
        HomeItem source = list.get(sourceIndex);
        HomeItem target = list.get(targetIndex);
        if (source.type != TYPE_APP || source.app == null) {
            return false;
        }
        if (target.type == TYPE_FOLDER) {
            if (!containsApp(target.folderApps, source.app)) {
                target.folderApps.add(source.app);
            }
            list.remove(sourceIndex);
            return true;
        }
        if (target.type == TYPE_APP && target.app != null) {
            List<AppRef> mergedApps = new ArrayList<>(2);
            mergedApps.add(target.app);
            if (!target.app.matches(source.app)) {
                mergedApps.add(source.app);
            }
            HomeItem folder = HomeItem.forFolder(defaultFolderName, mergedApps);
            list.set(targetIndex, folder);
            list.remove(sourceIndex);
            return true;
        }
        return false;
    }

    private static boolean containsApp(@NonNull List<AppRef> list, @NonNull AppRef target) {
        for (AppRef ref : list) {
            if (ref.matches(target)) {
                return true;
            }
        }
        return false;
    }

    private static final Gson GSON = new Gson();
    private static final Type LIST_TYPE = new TypeToken<List<HomeItem>>() { }.getType();

    @VisibleForTesting
    @NonNull
    public static String serializeItems(@NonNull List<HomeItem> list) {
        return GSON.toJson(list, LIST_TYPE);
    }

    @VisibleForTesting
    @NonNull
    public static List<HomeItem> parseItemsJson(@Nullable String json) {
        List<HomeItem> result = new ArrayList<>();
        if (json == null || json.isEmpty()) {
            return result;
        }
        try {
            List<HomeItem> raw = GSON.fromJson(json, LIST_TYPE);
            if (raw == null) {
                return result;
            }
            for (HomeItem item : raw) {
                if (item == null) {
                    continue;
                }
                String safeId = item.id != null && !item.id.isEmpty()
                        ? item.id
                        : UUID.randomUUID().toString();
                if (item.type == TYPE_APP && item.app != null
                        && item.app.packageName != null && !item.app.packageName.isEmpty()) {
                    result.add(new HomeItem(safeId, TYPE_APP,
                            new AppRef(item.app.packageName, item.app.profileSerial),
                            "", Collections.emptyList()));
                } else if (item.type == TYPE_FOLDER) {
                    List<AppRef> apps = new ArrayList<>();
                    if (item.folderApps != null) {
                        for (AppRef ref : item.folderApps) {
                            if (ref != null && ref.packageName != null && !ref.packageName.isEmpty()) {
                                apps.add(new AppRef(ref.packageName, ref.profileSerial));
                            }
                        }
                    }
                    String safeTitle = item.title != null && !item.title.trim().isEmpty()
                            ? item.title.trim() : "Folder";
                    result.add(new HomeItem(safeId, TYPE_FOLDER, null, safeTitle, apps));
                }
            }
        } catch (Exception swallowed) {
            Log.w(TAG, "parseItemsJson: non-fatal failure", swallowed);
        }
        return result;
    }
}
