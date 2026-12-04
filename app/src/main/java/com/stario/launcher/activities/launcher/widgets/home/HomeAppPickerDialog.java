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
import android.content.DialogInterface;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.stario.launcher.R;
import com.stario.launcher.apps.LauncherApplication;
import com.stario.launcher.apps.ProfileApplicationManager;
import com.stario.launcher.apps.ProfileManager;
import com.stario.launcher.apps.home.HomeWorkspaceManager;
import com.stario.launcher.themes.ThemedActivity;
import com.stario.launcher.ui.dialogs.ActionDialog;
import com.stario.launcher.ui.icons.AdaptiveIconView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Rounded sheet picker allowing users to add installed apps to the home screen,
 * create home folders, or add apps into an existing home folder.
 */
public final class HomeAppPickerDialog extends ActionDialog {
    public interface SelectionCallback {
        void onSelected(@NonNull String folderName, @NonNull List<LauncherApplication> apps);
    }

    private final String dialogTitle;
    private final boolean askFolderName;
    private final String defaultFolderName;
    private final List<LauncherApplication> preselected;
    private final SelectionCallback callback;

    private PickerAdapter adapter;
    private EditText folderNameInput;
    private EditText filterInput;

    public HomeAppPickerDialog(@NonNull ThemedActivity activity,
                               @NonNull String dialogTitle,
                               boolean askFolderName,
                               @Nullable String defaultFolderName,
                               @Nullable List<LauncherApplication> preselected,
                               @NonNull SelectionCallback callback) {
        super(activity);
        this.dialogTitle = dialogTitle;
        this.askFolderName = askFolderName;
        this.defaultFolderName = defaultFolderName != null ? defaultFolderName : "";
        this.preselected = preselected != null ? preselected : Collections.emptyList();
        this.callback = callback;
    }

    @NonNull
    @Override
    protected View inflateContent(LayoutInflater inflater) {
        View root = inflater.inflate(R.layout.home_app_picker_dialog, null);
        TextView titleView = root.findViewById(R.id.picker_title);
        folderNameInput = root.findViewById(R.id.picker_folder_name);
        filterInput = root.findViewById(R.id.picker_filter_input);
        RecyclerView recycler = root.findViewById(R.id.picker_recycler);

        titleView.setText(dialogTitle);
        if (askFolderName) {
            folderNameInput.setVisibility(View.VISIBLE);
            folderNameInput.setText(defaultFolderName);
            folderNameInput.setSelection(defaultFolderName.length());
        } else {
            folderNameInput.setVisibility(View.GONE);
        }

        List<LauncherApplication> allApps = collectAllApps();
        adapter = new PickerAdapter(allApps, preselected);
        recycler.setLayoutManager(new LinearLayoutManager(activity));
        recycler.setAdapter(adapter);

        filterInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.filter(s != null ? s.toString() : "");
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        root.findViewById(R.id.picker_cancel).setOnClickListener(v -> dismiss());
        root.findViewById(R.id.picker_confirm).setOnClickListener(v -> {
            String folderName = askFolderName && folderNameInput.getText() != null
                    ? folderNameInput.getText().toString().trim()
                    : defaultFolderName;
            if (askFolderName && folderName.isEmpty()) {
                folderName = activity.getString(R.string.default_folder_name);
            }
            callback.onSelected(folderName, adapter.getSelectedApps());
            dismiss();
        });

        return root;
    }

    @Override
    protected boolean blurBehind() {
        return true;
    }

    @Override
    protected int getDesiredInitialState() {
        return BottomSheetBehavior.STATE_EXPANDED;
    }

    @NonNull
    private static List<LauncherApplication> collectAllApps() {
        List<LauncherApplication> all = new ArrayList<>();
        for (ProfileApplicationManager profile : ProfileManager.getInstance().getProfiles()) {
            int count = profile.getActualSize();
            for (int i = 0; i < count; i++) {
                LauncherApplication app = profile.get(i, true);
                if (app != null && app != LauncherApplication.FALLBACK_APP) {
                    all.add(app);
                }
            }
        }
        return all;
    }

    public static void showAddAppsToHome(@NonNull ThemedActivity activity) {
        HomeWorkspaceManager manager = HomeWorkspaceManager.getInstance(activity);
        new HomeAppPickerDialog(
                activity,
                activity.getString(R.string.add_apps_to_home),
                false,
                "",
                null,
                (name, apps) -> {
                    for (LauncherApplication app : apps) {
                        manager.addApp(app);
                    }
                }
        ).show();
    }

    public static void showCreateFolder(@NonNull ThemedActivity activity,
                                        @Nullable LauncherApplication initialApp) {
        HomeWorkspaceManager manager = HomeWorkspaceManager.getInstance(activity);
        List<LauncherApplication> pre = initialApp != null
                ? Collections.singletonList(initialApp)
                : null;
        new HomeAppPickerDialog(
                activity,
                activity.getString(R.string.create_folder),
                true,
                activity.getString(R.string.default_folder_name),
                pre,
                (name, apps) -> {
                    if (!apps.isEmpty()) {
                        manager.createFolder(name, apps);
                    }
                }
        ).show();
    }

    public static void showAddAppsToFolder(@NonNull ThemedActivity activity,
                                           @NonNull String folderId) {
        HomeWorkspaceManager manager = HomeWorkspaceManager.getInstance(activity);
        new HomeAppPickerDialog(
                activity,
                activity.getString(R.string.folder_add_apps),
                false,
                "",
                null,
                (name, apps) -> manager.addAppsToFolder(folderId, apps)
        ).show();
    }

    public static void showFolderChooserForApp(@NonNull ThemedActivity activity,
                                               @NonNull LauncherApplication app) {
        HomeWorkspaceManager manager = HomeWorkspaceManager.getInstance(activity);
        List<HomeWorkspaceManager.HomeItem> folders = manager.getFolders();
        if (folders.isEmpty()) {
            showCreateFolder(activity, app);
            return;
        }
        CharSequence[] items = new CharSequence[folders.size() + 1];
        items[0] = "+ " + activity.getString(R.string.create_folder);
        for (int i = 0; i < folders.size(); i++) {
            items[i + 1] = folders.get(i).title;
        }
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.add_to_folder)
                .setItems(items, (DialogInterface dialog, int which) -> {
                    if (which == 0) {
                        showCreateFolder(activity, app);
                    } else {
                        manager.addAppToFolder(folders.get(which - 1).id, app);
                    }
                })
                .show();
    }

    private static final class PickerAdapter extends RecyclerView.Adapter<PickerAdapter.VH> {
        private final List<LauncherApplication> allApps;
        private final List<LauncherApplication> visibleApps;
        private final Set<String> selectedKeys = new LinkedHashSet<>();

        PickerAdapter(@NonNull List<LauncherApplication> allApps,
                      @NonNull List<LauncherApplication> preselected) {
            this.allApps = allApps;
            this.visibleApps = new ArrayList<>(allApps);
            for (LauncherApplication app : preselected) {
                selectedKeys.add(keyFor(app));
            }
        }

        private static String keyFor(@NonNull LauncherApplication app) {
            return app.getInfo().packageName + ":" + app.getProfile().hashCode();
        }

        @SuppressLint("NotifyDataSetChanged")
        void filter(@NonNull String query) {
            String trimmed = query.trim().toLowerCase(Locale.getDefault());
            visibleApps.clear();
            if (trimmed.isEmpty()) {
                visibleApps.addAll(allApps);
            } else {
                for (LauncherApplication app : allApps) {
                    if (app.getLabel().toLowerCase(Locale.getDefault()).contains(trimmed)) {
                        visibleApps.add(app);
                    }
                }
            }
            notifyDataSetChanged();
        }

        @NonNull
        List<LauncherApplication> getSelectedApps() {
            List<LauncherApplication> out = new ArrayList<>();
            for (LauncherApplication app : allApps) {
                if (selectedKeys.contains(keyFor(app))) {
                    out.add(app);
                }
            }
            return out;
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.home_app_picker_item, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH holder, int position) {
            LauncherApplication app = visibleApps.get(position);
            String key = keyFor(app);
            boolean checked = selectedKeys.contains(key);

            holder.icon.setMaxIconSizePx(holder.icon.getResources().getDimensionPixelSize(
                    android.R.dimen.app_icon_size));
            holder.icon.setApplication(app);
            holder.label.setText(app.getLabel());
            holder.checkBox.setChecked(checked);

            holder.itemView.setOnClickListener(v -> {
                if (selectedKeys.contains(key)) {
                    selectedKeys.remove(key);
                    holder.checkBox.setChecked(false);
                } else {
                    selectedKeys.add(key);
                    holder.checkBox.setChecked(true);
                }
            });
        }

        @Override
        public int getItemCount() {
            return visibleApps.size();
        }

        static final class VH extends RecyclerView.ViewHolder {
            final AdaptiveIconView icon;
            final TextView label;
            final MaterialCheckBox checkBox;

            VH(@NonNull View itemView) {
                super(itemView);
                icon = itemView.findViewById(R.id.picker_item_icon);
                label = itemView.findViewById(R.id.picker_item_label);
                checkBox = itemView.findViewById(R.id.picker_item_check);
            }
        }
    }
}
