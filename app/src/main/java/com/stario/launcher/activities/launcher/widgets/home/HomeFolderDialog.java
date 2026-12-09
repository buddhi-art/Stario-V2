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
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.ShortcutInfo;
import android.content.res.Resources;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.PopupWindow;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.stario.launcher.R;
import com.stario.launcher.apps.LauncherApplication;
import com.stario.launcher.apps.home.HomeWorkspaceManager;
import com.stario.launcher.apps.popup.ApplicationCustomizationDialog;
import com.stario.launcher.preferences.Vibrations;
import com.stario.launcher.services.NotificationDotManager;
import com.stario.launcher.themes.ThemedActivity;
import com.stario.launcher.ui.Measurements;
import com.stario.launcher.ui.dialogs.DialogBackgroundDimmingController;
import com.stario.launcher.ui.dialogs.PersistentFullscreenDialog;
import com.stario.launcher.ui.icons.AdaptiveIconView;
import com.stario.launcher.ui.popup.PopupMenu;
import com.stario.launcher.ui.utils.HomeWatcher;
import com.stario.launcher.utils.Utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Interactive One UI / Pixel-style folder popup for home screen folders:
 * supports inline title renaming, adding apps, drag-to-reorder, notification dots,
 * app shortcuts, and removing apps back out or deleting the folder.
 */
public final class HomeFolderDialog extends PersistentFullscreenDialog {
    private static final String TAG = "HomeFolderDialog";

    private final ThemedActivity activity;
    private final String folderId;
    private final HomeWorkspaceManager workspaceManager;
    private final NotificationDotManager dotManager;
    private final HomeWatcher homeWatcher;
    private final DialogBackgroundDimmingController.DimmingController dimmingController;
    private final List<LauncherApplication> resolvedApps = new ArrayList<>();

    private View folderCard;
    private EditText titleInput;
    private RecyclerView recycler;
    private FolderAppsAdapter adapter;
    private PopupWindow activePopup;

    private final HomeWorkspaceManager.Listener workspaceListener = this::reloadFolder;
    private final NotificationDotManager.Listener dotListener = () -> {
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    };

    public HomeFolderDialog(@NonNull ThemedActivity activity, @NonNull String folderId) {
        super(activity, activity.getThemeResourceId(), true);
        this.activity = activity;
        this.folderId = folderId;
        this.workspaceManager = HomeWorkspaceManager.getInstance(activity);
        this.dotManager = NotificationDotManager.getInstance(activity);
        this.homeWatcher = new HomeWatcher(activity);
        this.homeWatcher.setOnHomePressedListener(this::dismiss);
        this.dimmingController = DialogBackgroundDimmingController.attach(activity, this, true, 0.85f);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.home_folder_dialog);

        View backdrop = findViewById(R.id.folder_dialog_backdrop);
        folderCard = findViewById(R.id.folder_card);
        titleInput = findViewById(R.id.folder_title_input);
        recycler = findViewById(R.id.folder_apps_recycler);
        ImageButton addBtn = findViewById(R.id.folder_add_btn);

        int surface = activity.getAttributeData(com.google.android.material.R.attr.colorSurfaceContainer);
        int stroke = activity.getAttributeData(com.google.android.material.R.attr.colorOutlineVariant);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setShape(GradientDrawable.RECTANGLE);
        cardBg.setCornerRadius(Measurements.dpToPx(28));
        cardBg.setColor(ColorUtils.setAlphaComponent(surface, 240));
        cardBg.setStroke(Measurements.dpToPx(1), ColorUtils.setAlphaComponent(stroke, 110));
        folderCard.setBackground(cardBg);

        if (backdrop != null) {
            backdrop.setOnClickListener(v -> dismiss());
        }

        titleInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                commitTitle();
                titleInput.clearFocus();
                return true;
            }
            return false;
        });

        addBtn.setOnClickListener(v -> {
            Vibrations.tryVibrate();
            HomeAppPickerDialog.showAddAppsToFolder(activity, folderId);
        });

        adapter = new FolderAppsAdapter();
        recycler.setLayoutManager(new GridLayoutManager(activity, 3));
        recycler.setAdapter(adapter);

        ItemTouchHelper touchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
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
                Collections.swap(resolvedApps, from, to);
                adapter.notifyItemMoved(from, to);
                workspaceManager.moveAppInFolder(folderId, from, to);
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
        touchHelper.attachToRecyclerView(recycler);
        adapter.setTouchHelper(touchHelper);

        reloadFolder();
    }

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        homeWatcher.startWatch();
        workspaceManager.addListener(workspaceListener);
        dotManager.addListener(dotListener);

        if (dimmingController != null) {
            dimmingController.setFactor(1f);
        }
        if (folderCard != null) {
            folderCard.setAlpha(0f);
            folderCard.setScaleX(0.86f);
            folderCard.setScaleY(0.86f);
            folderCard.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(220L)
                    .setInterpolator(new OvershootInterpolator(1.25f))
                    .start();
        }
    }

    @Override
    public void dismiss() {
        commitTitle();
        if (activePopup != null) {
            activePopup.dismiss();
            activePopup = null;
        }
        if (folderCard == null) {
            super.dismiss();
            return;
        }
        folderCard.animate()
                .alpha(0f)
                .scaleX(0.88f)
                .scaleY(0.88f)
                .setDuration(150L)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    Window w = getWindow();
                    if (dimmingController != null && w != null) {
                        dimmingController.setFactor(0f);
                    }
                    super.dismiss();
                })
                .start();
    }

    @Override
    public void onDetachedFromWindow() {
        homeWatcher.stopWatch();
        workspaceManager.removeListener(workspaceListener);
        dotManager.removeListener(dotListener);
        super.onDetachedFromWindow();
    }

    private void commitTitle() {
        if (titleInput != null && titleInput.getText() != null) {
            workspaceManager.renameFolder(folderId, titleInput.getText().toString());
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    private void reloadFolder() {
        HomeWorkspaceManager.HomeItem folder = workspaceManager.getItem(folderId);
        if (folder == null || folder.type != HomeWorkspaceManager.TYPE_FOLDER) {
            super.dismiss();
            return;
        }
        if (titleInput != null && !titleInput.hasFocus()) {
            titleInput.setText(folder.title);
        }

        resolvedApps.clear();
        for (HomeWorkspaceManager.AppRef ref : folder.folderApps) {
            LauncherApplication app = workspaceManager.resolveApplication(ref);
            if (app != LauncherApplication.FALLBACK_APP) {
                resolvedApps.add(app);
            }
        }

        if (recycler != null && recycler.getLayoutManager() instanceof GridLayoutManager) {
            int cols = resolvedApps.size() <= 4 ? 3 : 4;
            ((GridLayoutManager) recycler.getLayoutManager()).setSpanCount(cols);
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    private void showFolderAppMenu(@NonNull View anchor,
                                   @NonNull View iconView,
                                   @NonNull LauncherApplication application,
                                   @NonNull RecyclerView.ViewHolder holder,
                                   @NonNull ItemTouchHelper touchHelper) {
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
                Log.w(TAG, "showFolderAppMenu: non-fatal failure", swallowed);
            }
        }

        menu.add(new PopupMenu.Item(resources.getString(R.string.reorder),
                ResourcesCompat.getDrawable(resources, R.drawable.ic_move, activity.getTheme()),
                v -> touchHelper.startDrag(holder)));

        menu.add(new PopupMenu.Item(resources.getString(R.string.remove_from_folder),
                ResourcesCompat.getDrawable(resources, R.drawable.ic_close, activity.getTheme()),
                v -> workspaceManager.removeAppFromFolder(folderId, application)));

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
                            dismiss();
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

        activePopup = menu.show(activity, iconView, new Rect(0, Measurements.dpToPx(8), 0, 0),
                PopupMenu.PIVOT_DEFAULT, true);
    }

    private final class FolderAppsAdapter extends RecyclerView.Adapter<FolderAppsAdapter.VH> {
        private ItemTouchHelper touchHelper;

        void setTouchHelper(ItemTouchHelper touchHelper) {
            this.touchHelper = touchHelper;
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.home_workspace_app_item, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            LauncherApplication app = resolvedApps.get(position);
            int iconSizePx = Measurements.dpToPx(workspaceManager.getHomeIconSizeDp());
            holder.icon.setMaxIconSizePx(iconSizePx);
            ViewGroup.LayoutParams lp = holder.icon.getLayoutParams();
            if (lp != null && (lp.width != iconSizePx || lp.height != iconSizePx)) {
                lp.width = iconSizePx;
                lp.height = iconSizePx;
                holder.icon.setLayoutParams(lp);
            }
            holder.icon.setApplication(app);

            holder.label.setText(app.getLabel());
            holder.label.setTextColor(activity.getAttributeData(com.google.android.material.R.attr.colorOnSurface));
            holder.label.setShadowLayer(0f, 0f, 0f, 0);
            holder.label.setVisibility(View.VISIBLE);

            int dotCount = dotManager.getNotificationCount(app.getInfo().packageName);
            holder.notificationDot.setVisibility(dotCount > 0 ? View.VISIBLE : View.GONE);

            holder.itemView.setOnClickListener(v -> {
                Vibrations.tryVibrate();
                app.launch(activity, holder.icon);
                HomeFolderDialog.super.dismiss();
            });
            holder.itemView.setOnLongClickListener(v -> {
                Vibrations.tryVibrate();
                if (touchHelper != null) {
                    showFolderAppMenu(holder.itemView, holder.icon, app, holder, touchHelper);
                }
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return resolvedApps.size();
        }

        final class VH extends RecyclerView.ViewHolder {
            final AdaptiveIconView icon;
            final View notificationDot;
            final TextView label;

            VH(@NonNull View itemView) {
                super(itemView);
                icon = itemView.findViewById(R.id.icon);
                notificationDot = itemView.findViewById(R.id.notification_dot);
                label = itemView.findViewById(R.id.label);
            }
        }
    }
}
