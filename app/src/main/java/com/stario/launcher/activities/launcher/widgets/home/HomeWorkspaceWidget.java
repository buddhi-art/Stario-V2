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

package com.stario.launcher.activities.launcher.widgets.home;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.ShortcutInfo;
import android.content.res.Resources;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.UserHandle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.stario.launcher.R;
import com.stario.launcher.apps.LauncherApplication;
import com.stario.launcher.apps.ProfileApplicationManager;
import com.stario.launcher.apps.ProfileManager;
import com.stario.launcher.apps.home.HomeWorkspaceManager;
import com.stario.launcher.apps.interfaces.LauncherProfileListener;
import com.stario.launcher.apps.popup.ApplicationCustomizationDialog;
import com.stario.launcher.preferences.Vibrations;
import com.stario.launcher.services.NotificationDotManager;
import com.stario.launcher.themes.ThemedActivity;
import com.stario.launcher.ui.Measurements;
import com.stario.launcher.ui.common.grid.DraggableGridItem;
import com.stario.launcher.ui.common.grid.DynamicGridLayout;
import com.stario.launcher.ui.icons.AdaptiveIconView;
import com.stario.launcher.ui.popup.PopupMenu;
import com.stario.launcher.ui.utils.LayoutSizeObserver;
import com.stario.launcher.ui.utils.UiUtils;
import com.stario.launcher.utils.Utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Home screen grid widget hosting user-pinned apps and interactive folders inside
 * {@link DynamicGridLayout}, with support for live notification dots, resizing, and label toggling.
 */
public final class HomeWorkspaceWidget {
    private static final String TAG = "HomeWorkspaceWidget";
    private static final String WORKSPACE_TAG = "HomeWorkspaceGlance";

    private final ThemedActivity activity;
    private final HomeWorkspaceManager workspaceManager;
    private final NotificationDotManager dotManager;
    private final SharedPreferences prefs;
    private final List<HomeWorkspaceManager.HomeItem> currentItems = new ArrayList<>();

    private DynamicGridLayout container;
    private DraggableGridItem gridItem;
    private DynamicGridLayout.ItemLayoutData layoutData;
    private RecyclerView recycler;
    private GridLayoutManager layoutManager;
    private WorkspaceAdapter adapter;
    private ItemTouchHelper itemTouchHelper;
    private boolean isAttached;
    private int lastMeasuredWidth;

    private final HomeWorkspaceManager.Listener workspaceListener = this::refreshFromManager;
    private final NotificationDotManager.Listener dotListener = () -> UiUtils.post(() -> {
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    });
    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener = (p, key) -> {
        if (HomeWorkspaceManager.PREF_WORKSPACE_VISIBLE.equals(key)
                || HomeWorkspaceManager.PREF_HOME_SHOW_LABELS.equals(key)
                || HomeWorkspaceManager.PREF_HOME_ICON_SIZE_DP.equals(key)) {
            refreshFromManager();
        }
    };
    private final LauncherProfileListener profileListener = new LauncherProfileListener() {
        @Override
        public void onInserted(UserHandle handle) {
            ProfileApplicationManager pam = ProfileManager.getInstance().getProfile(handle);
            if (pam != null) {
                pam.addOnReadyListener(m -> refreshFromManager());
            }
            refreshFromManager();
        }

        @Override
        public void onRemoved(UserHandle handle) {
            refreshFromManager();
        }
    };

    public HomeWorkspaceWidget(@NonNull ThemedActivity activity) {
        this.activity = activity;
        this.workspaceManager = HomeWorkspaceManager.getInstance(activity);
        this.dotManager = NotificationDotManager.getInstance(activity);
        this.prefs = workspaceManager.getPreferences();
    }

    public void attach(@NonNull DynamicGridLayout container) {
        if (gridItem != null) {
            return;
        }
        this.container = container;

        gridItem = new DraggableGridItem(activity);
        gridItem.itemId = WORKSPACE_TAG;

        layoutData = new DynamicGridLayout.ItemLayoutData(WORKSPACE_TAG, 0, 4, 4, 2);
        layoutData.minColSpan = 2;
        layoutData.minRowSpan = 1;

        View root = activity.getLayoutInflater().inflate(R.layout.home_workspace_widget, gridItem, false);
        recycler = root.findViewById(R.id.home_workspace_recycler);
        layoutManager = new GridLayoutManager(activity, 4);
        recycler.setLayoutManager(layoutManager);
        recycler.setItemAnimator(null);

        adapter = new WorkspaceAdapter();
        recycler.setAdapter(adapter);

        itemTouchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP | ItemTouchHelper.DOWN | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT,
                0) {
            @Override
            public boolean onMove(@NonNull RecyclerView rv,
                                  @NonNull RecyclerView.ViewHolder viewHolder,
                                  @NonNull RecyclerView.ViewHolder target) {
                int from = viewHolder.getBindingAdapterPosition();
                int to = target.getBindingAdapterPosition();
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION || from == to) {
                    return false;
                }
                Collections.swap(currentItems, from, to);
                adapter.notifyItemMoved(from, to);
                workspaceManager.moveItem(from, to);
                return true;
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            }

            @Override
            public boolean isLongPressDragEnabled() {
                return false;
            }
        });
        itemTouchHelper.attachToRecyclerView(recycler);

        LayoutSizeObserver.attach(root, LayoutSizeObserver.WIDTH, new LayoutSizeObserver.OnChange() {
            @Override
            public void onChange(View view, int watchFlags, Rect rect) {
                lastMeasuredWidth = rect.width();
                updateSpanCount(rect.width());
            }
        });

        gridItem.addView(root);

        workspaceManager.addListener(workspaceListener);
        dotManager.addListener(dotListener);
        prefs.registerOnSharedPreferenceChangeListener(prefsListener);
        ProfileManager profileManager = ProfileManager.getInstance();
        profileManager.addLauncherProfileListener(profileListener);
        for (ProfileApplicationManager pam : profileManager.getProfiles()) {
            pam.addOnReadyListener(m -> refreshFromManager());
        }

        refreshFromManager();
    }

    private void updateSpanCount(int widthPx) {
        if (layoutManager == null || widthPx <= 0) {
            return;
        }
        int cellDp = Math.max(66, workspaceManager.getHomeIconSizeDp() + 24);
        int cols = Math.max(2, Math.min(6, widthPx / Math.max(1, Measurements.dpToPx(cellDp))));
        if (layoutManager.getSpanCount() != cols) {
            layoutManager.setSpanCount(cols);
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    public void refreshFromManager() {
        UiUtils.post(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            List<HomeWorkspaceManager.HomeItem> latest = workspaceManager.getItems();
            currentItems.clear();
            for (HomeWorkspaceManager.HomeItem item : latest) {
                if (item.type == HomeWorkspaceManager.TYPE_APP && item.app != null) {
                    if (workspaceManager.resolveApplication(item.app) != LauncherApplication.FALLBACK_APP) {
                        currentItems.add(item);
                    }
                } else if (item.type == HomeWorkspaceManager.TYPE_FOLDER) {
                    currentItems.add(item);
                }
            }

            boolean shouldBeVisible = workspaceManager.isWorkspaceVisible() && !currentItems.isEmpty();
            if (shouldBeVisible && !isAttached && container != null) {
                container.addItem(gridItem, layoutData);
                isAttached = true;
            } else if (!shouldBeVisible && isAttached && container != null) {
                container.removeItem(gridItem);
                isAttached = false;
            }

            updateSpanCount(lastMeasuredWidth);
            if (adapter != null) {
                adapter.notifyDataSetChanged();
            }
        });
    }

    public void detach() {
        if (recycler != null) {
            recycler.setAdapter(null);
        }
        workspaceManager.removeListener(workspaceListener);
        dotManager.removeListener(dotListener);
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener);
        ProfileManager.getInstance().removeLauncherProfileListener(profileListener);
    }

    private void showAppPopup(@NonNull View anchorIcon,
                              @NonNull LauncherApplication application,
                              @NonNull HomeWorkspaceManager.HomeItem item,
                              @NonNull RecyclerView.ViewHolder holder) {
        Resources resources = activity.getResources();
        LauncherApps launcherApps = (LauncherApps) activity.getSystemService(Context.LAUNCHER_APPS_SERVICE);
        PopupMenu menu = new PopupMenu(activity);

        if (launcherApps != null && Utils.isProfileAvailable(activity, application.getProfile())) {
            try {
                LauncherApps.ShortcutQuery q = new LauncherApps.ShortcutQuery();
                q.setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                        | LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
                        | LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED);
                q.setPackage(application.getInfo().packageName);
                List<ShortcutInfo> shortcuts = launcherApps.getShortcuts(q, application.getProfile());
                menu.addShortcuts(launcherApps, shortcuts);
            } catch (SecurityException swallowed) {
                Log.w(TAG, "showAppPopup: non-fatal failure", swallowed);
            }
        }

        menu.add(new PopupMenu.Item(resources.getString(R.string.reorder),
                ResourcesCompat.getDrawable(resources, R.drawable.ic_move, activity.getTheme()),
                v -> itemTouchHelper.startDrag(holder)));

        menu.add(new PopupMenu.Item(resources.getString(R.string.add_to_folder),
                ResourcesCompat.getDrawable(resources, R.drawable.ic_add, activity.getTheme()),
                v -> HomeAppPickerDialog.showFolderChooserForApp(activity, application)));

        menu.add(new PopupMenu.Item(resources.getString(R.string.remove_from_home),
                ResourcesCompat.getDrawable(resources, R.drawable.ic_close, activity.getTheme()),
                v -> workspaceManager.removeItem(item.id)));

        menu.add(new PopupMenu.Item(resources.getString(R.string.app_info),
                ResourcesCompat.getDrawable(resources, R.drawable.ic_info, activity.getTheme()),
                v -> {
                    if (launcherApps == null) {
                        return;
                    }
                    List<LauncherActivityInfo> acts = launcherApps.getActivityList(
                            application.getInfo().packageName, application.getProfile());
                    if (!acts.isEmpty()) {
                        try {
                            launcherApps.startAppDetailsActivity(acts.get(0).getComponentName(),
                                    application.getProfile(), null, null);
                        } catch (Exception e) {
                            Log.e(TAG, "Unable to launch app info", e);
                        }
                    }
                }));

        menu.add(new PopupMenu.Item(resources.getString(R.string.customize),
                ResourcesCompat.getDrawable(resources, R.drawable.ic_edit, activity.getTheme()),
                v -> new ApplicationCustomizationDialog(activity, application).show()));

        if (!application.systemPackage) {
            menu.add(new PopupMenu.Item(resources.getString(R.string.uninstall),
                    ResourcesCompat.getDrawable(resources, R.drawable.ic_delete, activity.getTheme()),
                    v -> {
                        try {
                            ApplicationInfo info = application.getInfo();
                            Intent intent = Intent.parseUri("#Intent;action=android.intent.action.DELETE;launchFlags=0x10800000;end", 0)
                                    .setData(Uri.fromParts("package", info.packageName, info.name))
                                    .putExtra(Intent.EXTRA_USER, application.getProfile());
                            activity.startActivity(intent);
                        } catch (Exception e) {
                            Log.e(TAG, "Unable to uninstall", e);
                        }
                    }));
        }

        menu.show(activity, anchorIcon, new Rect(0, Measurements.dpToPx(8), 0, 0),
                PopupMenu.PIVOT_DEFAULT, true);
    }

    private void showFolderPopup(@NonNull View anchorPreview,
                                 @NonNull HomeWorkspaceManager.HomeItem folder,
                                 @NonNull RecyclerView.ViewHolder holder) {
        Resources resources = activity.getResources();
        PopupMenu menu = new PopupMenu(activity);

        menu.add(new PopupMenu.Item(resources.getString(R.string.reorder),
                ResourcesCompat.getDrawable(resources, R.drawable.ic_move, activity.getTheme()),
                v -> itemTouchHelper.startDrag(holder)));

        menu.add(new PopupMenu.Item(resources.getString(R.string.rename_folder),
                ResourcesCompat.getDrawable(resources, R.drawable.ic_edit, activity.getTheme()),
                v -> showRenameFolderDialog(folder)));

        menu.add(new PopupMenu.Item(resources.getString(R.string.folder_add_apps),
                ResourcesCompat.getDrawable(resources, R.drawable.ic_add, activity.getTheme()),
                v -> HomeAppPickerDialog.showAddAppsToFolder(activity, folder.id)));

        menu.add(new PopupMenu.Item(resources.getString(R.string.delete_folder),
                ResourcesCompat.getDrawable(resources, R.drawable.ic_delete, activity.getTheme()),
                v -> workspaceManager.removeItem(folder.id)));

        menu.show(activity, anchorPreview, new Rect(0, Measurements.dpToPx(8), 0, 0),
                PopupMenu.PIVOT_DEFAULT, true);
    }

    private void showRenameFolderDialog(@NonNull HomeWorkspaceManager.HomeItem folder) {
        EditText input = new EditText(activity);
        input.setText(folder.title);
        input.setSelection(folder.title.length());
        int pad = Measurements.dpToPx(18);
        input.setPadding(pad, pad, pad, pad);

        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.rename_folder)
                .setView(input)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.done, (DialogInterface dialog, int which) -> {
                    String name = input.getText() != null ? input.getText().toString().trim() : "";
                    if (!name.isEmpty()) {
                        workspaceManager.renameFolder(folder.id, name);
                    }
                })
                .show();
    }

    private final class WorkspaceAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        WorkspaceAdapter() {
            setHasStableIds(true);
        }

        @Override
        public long getItemId(int position) {
            return currentItems.get(position).id.hashCode();
        }

        @Override
        public int getItemViewType(int position) {
            return currentItems.get(position).type;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == HomeWorkspaceManager.TYPE_FOLDER) {
                return new FolderHolder(inflater.inflate(R.layout.home_workspace_folder_item, parent, false));
            }
            return new AppHolder(inflater.inflate(R.layout.home_workspace_app_item, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            HomeWorkspaceManager.HomeItem item = currentItems.get(position);
            int sizePx = Measurements.dpToPx(workspaceManager.getHomeIconSizeDp());
            boolean showLabels = workspaceManager.isShowLabelsEnabled();

            if (holder instanceof AppHolder) {
                AppHolder appHolder = (AppHolder) holder;
                LauncherApplication app = item.app != null
                        ? workspaceManager.resolveApplication(item.app)
                        : LauncherApplication.FALLBACK_APP;
                appHolder.icon.setMaxIconSizePx(sizePx);
                setSquareSize(appHolder.icon, sizePx);
                appHolder.icon.setApplication(app);

                appHolder.label.setText(app.getLabel());
                appHolder.label.setVisibility(showLabels ? View.VISIBLE : View.GONE);

                int count = app != LauncherApplication.FALLBACK_APP
                        ? dotManager.getNotificationCount(app.getInfo().packageName)
                        : 0;
                appHolder.notificationDot.setVisibility(count > 0 ? View.VISIBLE : View.GONE);

                appHolder.itemView.setOnClickListener(v -> {
                    Vibrations.tryVibrate();
                    if (app != LauncherApplication.FALLBACK_APP) {
                        app.launch(activity, appHolder.icon);
                    }
                });
                appHolder.itemView.setOnLongClickListener(v -> {
                    Vibrations.tryVibrate();
                    if (app != LauncherApplication.FALLBACK_APP) {
                        showAppPopup(appHolder.icon, app, item, appHolder);
                    }
                    return true;
                });
            } else if (holder instanceof FolderHolder) {
                FolderHolder folderHolder = (FolderHolder) holder;
                setSquareSize(folderHolder.previewContainer, sizePx);

                int surface = activity.getAttributeData(com.google.android.material.R.attr.colorSurfaceContainer);
                int stroke = activity.getAttributeData(com.google.android.material.R.attr.colorOutlineVariant);
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(sizePx * 0.34f);
                bg.setColor(ColorUtils.setAlphaComponent(surface, 195));
                bg.setStroke(Measurements.dpToPx(1), ColorUtils.setAlphaComponent(stroke, 100));
                folderHolder.previewContainer.setBackground(bg);

                boolean anyNotif = false;
                for (int i = 0; i < folderHolder.minis.length; i++) {
                    AdaptiveIconView mini = folderHolder.minis[i];
                    if (i < item.folderApps.size()) {
                        LauncherApplication sub = workspaceManager.resolveApplication(item.folderApps.get(i));
                        if (sub != LauncherApplication.FALLBACK_APP) {
                            mini.setMaxIconSizePx(Math.max(12, sizePx / 2));
                            mini.setVisibility(View.VISIBLE);
                            mini.setApplication(sub);
                            if (dotManager.getNotificationCount(sub.getInfo().packageName) > 0) {
                                anyNotif = true;
                            }
                        } else {
                            mini.setVisibility(View.INVISIBLE);
                            mini.setIcon(null);
                        }
                    } else {
                        mini.setVisibility(View.INVISIBLE);
                        mini.setIcon(null);
                    }
                }
                for (int i = folderHolder.minis.length; i < item.folderApps.size() && !anyNotif; i++) {
                    LauncherApplication sub = workspaceManager.resolveApplication(item.folderApps.get(i));
                    if (sub != LauncherApplication.FALLBACK_APP
                            && dotManager.getNotificationCount(sub.getInfo().packageName) > 0) {
                        anyNotif = true;
                    }
                }

                folderHolder.notificationDot.setVisibility(anyNotif ? View.VISIBLE : View.GONE);
                folderHolder.label.setText(item.title);
                folderHolder.label.setVisibility(showLabels ? View.VISIBLE : View.GONE);

                folderHolder.itemView.setOnClickListener(v -> {
                    Vibrations.tryVibrate();
                    new HomeFolderDialog(activity, item.id).show();
                });
                folderHolder.itemView.setOnLongClickListener(v -> {
                    Vibrations.tryVibrate();
                    showFolderPopup(folderHolder.previewContainer, item, folderHolder);
                    return true;
                });
            }
        }

        private void setSquareSize(@NonNull View view, int sizePx) {
            ViewGroup.LayoutParams lp = view.getLayoutParams();
            if (lp != null && (lp.width != sizePx || lp.height != sizePx)) {
                lp.width = sizePx;
                lp.height = sizePx;
                view.setLayoutParams(lp);
            }
        }

        @Override
        public int getItemCount() {
            return currentItems.size();
        }

        final class AppHolder extends RecyclerView.ViewHolder {
            final AdaptiveIconView icon;
            final View notificationDot;
            final TextView label;

            AppHolder(@NonNull View itemView) {
                super(itemView);
                icon = itemView.findViewById(R.id.icon);
                notificationDot = itemView.findViewById(R.id.notification_dot);
                label = itemView.findViewById(R.id.label);
            }
        }

        final class FolderHolder extends RecyclerView.ViewHolder {
            final View previewContainer;
            final AdaptiveIconView[] minis;
            final View notificationDot;
            final TextView label;

            FolderHolder(@NonNull View itemView) {
                super(itemView);
                previewContainer = itemView.findViewById(R.id.folder_preview_container);
                minis = new AdaptiveIconView[]{
                        itemView.findViewById(R.id.folder_mini_1),
                        itemView.findViewById(R.id.folder_mini_2),
                        itemView.findViewById(R.id.folder_mini_3),
                        itemView.findViewById(R.id.folder_mini_4)
                };
                notificationDot = itemView.findViewById(R.id.notification_dot);
                label = itemView.findViewById(R.id.label);
            }
        }
    }
}
