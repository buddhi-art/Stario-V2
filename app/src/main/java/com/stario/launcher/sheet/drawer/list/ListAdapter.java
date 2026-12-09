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

package com.stario.launcher.sheet.drawer.list;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.SharedPreferences;
import android.os.Parcelable;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.stario.launcher.apps.LauncherApplication;
import com.stario.launcher.apps.ProfileApplicationManager;
import com.stario.launcher.apps.interfaces.LauncherApplicationListener;
import com.stario.launcher.preferences.Entry;
import com.stario.launcher.preferences.Vibrations;
import com.stario.launcher.sheet.drawer.RecyclerApplicationAdapter;
import com.stario.launcher.themes.ThemedActivity;
import com.stario.launcher.ui.icons.AdaptiveIconView;
import com.stario.launcher.ui.recyclers.FastScroller;
import com.stario.launcher.ui.utils.animation.Animation;

import java.util.Locale;

public class ListAdapter extends RecyclerApplicationAdapter
        implements FastScroller.OnPopupViewUpdate,
        FastScroller.OnPopupViewReset {
    public static final String DRAWER_ICON_SIZE_DP = "com.stario.DRAWER_ICON_SIZE_DP";
    public static final String DRAWER_SHOW_LABELS = "com.stario.DRAWER_SHOW_LABELS";
    public static final int DEFAULT_ICON_SIZE_DP = 60;
    public static final int MIN_ICON_SIZE_DP = 44;
    public static final int MAX_ICON_SIZE_DP = 76;

    private final SharedPreferences drawerPrefs;
    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener;
    private final LauncherApplicationListener listener;
    private final ProfileApplicationManager applicationManager;
    private Runnable onDrawerStyleChangedListener;
    private RecyclerView recyclerView;
    private int oldScrollerPosition;

    public ListAdapter(ThemedActivity activity, ProfileApplicationManager applicationManager) {
        super(activity);

        this.applicationManager = applicationManager;
        this.oldScrollerPosition = -1;
        this.drawerPrefs = activity.getApplicationContext().getSharedPreferences(Entry.DRAWER);

        applyDrawerPreferences();
        this.prefsListener = (sharedPreferences, key) -> {
            if (DRAWER_ICON_SIZE_DP.equals(key) || DRAWER_SHOW_LABELS.equals(key)) {
                applyDrawerPreferences();
                resetHolderHeight();
                if (onDrawerStyleChangedListener != null) {
                    onDrawerStyleChangedListener.run();
                }
                if (recyclerView != null) {
                    recyclerView.post(() -> {
                        notifyDataSetChanged();
                        recyclerView.post(this::approximateRecyclerHeight);
                    });
                }
            }
        };

        listener = new LauncherApplicationListener() {
            @Override
            public void onHidden(LauncherApplication application) {
                recyclerView.post(() -> {
                    notifyItemRemovedInternal();
                    approximateRecyclerHeight();
                });
            }

            @Override
            public void onInserted(LauncherApplication application) {
                recyclerView.post(() -> {
                    notifyItemInsertedInternal(applicationManager.indexOf(application));
                    approximateRecyclerHeight();
                });
            }

            @Override
            public void onRemoved(LauncherApplication application) {
                recyclerView.post(() -> {
                    notifyItemRemovedInternal();
                    approximateRecyclerHeight();
                });
            }

            @Override
            public void onShowed(LauncherApplication application) {
                recyclerView.post(() -> {
                    notifyItemInsertedInternal(applicationManager.indexOf(application));
                    approximateRecyclerHeight();
                });
            }

            @Override
            public void onUpdated(LauncherApplication application) {
                recyclerView.post(() -> notifyItemChanged(applicationManager.indexOf(application)));
            }
        };
    }

    private void notifyItemRemovedInternal() {
        if (recyclerView != null) {
            RecyclerView.LayoutManager manager = recyclerView.getLayoutManager();

            if (manager != null) {
                Parcelable state = manager.onSaveInstanceState();
                notifyItemRangeRemoved(0, getItemCount());
                manager.onRestoreInstanceState(state);
            }
        }
    }

    private void notifyItemInsertedInternal(int position) {
        if (recyclerView != null) {
            RecyclerView.LayoutManager manager = recyclerView.getLayoutManager();

            if (manager != null) {
                Parcelable state = manager.onSaveInstanceState();
                notifyItemInserted(position);
                manager.onRestoreInstanceState(state);
            }
        }
    }

    @Override
    public void onUpdate(int index, @NonNull TextView textView) {
        removeLimit();

        int size = applicationManager.getSize() - 1;

        if (index > size) {
            index = size;
        }

        if (oldScrollerPosition != index) {
            Vibrations.tryVibrate();
            RecyclerView.LayoutManager layoutManager = recyclerView.getLayoutManager();

            if (layoutManager != null) {
                View lastView = layoutManager.findViewByPosition(oldScrollerPosition);
                View currentView = layoutManager.findViewByPosition(index);

                if (currentView != null) {
                    currentView.animate().scaleX(AdaptiveIconView.MAX_SCALE)
                            .scaleY(AdaptiveIconView.MAX_SCALE)
                            .setDuration(Animation.MEDIUM.getDuration());
                }

                if (lastView != null) {
                    lastView.animate().scaleX(1).scaleY(1)
                            .setDuration(Animation.MEDIUM.getDuration());
                }
            }
        }

        oldScrollerPosition = index;
        LauncherApplication application = applicationManager.get(index);

        if (application != LauncherApplication.FALLBACK_APP) {
            String label = application.getLabel();

            if (!label.isEmpty()) {
                textView.setText(String.valueOf(label.charAt(0)).toUpperCase(Locale.getDefault()));
            }
        }
    }

    @Override
    public void onReset(int index) {
        RecyclerView.LayoutManager layoutManager = recyclerView.getLayoutManager();

        if (layoutManager != null) {
            View currentView = layoutManager.findViewByPosition(oldScrollerPosition);
            oldScrollerPosition = -1;

            if (currentView != null) {
                currentView.animate().scaleX(1)
                        .scaleY(1)
                        .setDuration(Animation.MEDIUM.getDuration())
                        .setListener(new AnimatorListenerAdapter() {
                            @Override
                            public void onAnimationCancel(Animator animation) {
                                currentView.setScaleX(1);
                                currentView.setScaleY(1);
                            }
                        });
            }
        }
    }

    private void applyDrawerPreferences() {
        int sizeDp = Math.max(MIN_ICON_SIZE_DP, Math.min(MAX_ICON_SIZE_DP,
                drawerPrefs.getInt(DRAWER_ICON_SIZE_DP, DEFAULT_ICON_SIZE_DP)));
        boolean showLabels = drawerPrefs.getBoolean(DRAWER_SHOW_LABELS, true);
        setIconSizeDp(sizeDp);
        setLabelsVisible(showLabels);
    }

    public int getDrawerIconSizeDp() {
        return Math.max(MIN_ICON_SIZE_DP, Math.min(MAX_ICON_SIZE_DP,
                drawerPrefs.getInt(DRAWER_ICON_SIZE_DP, DEFAULT_ICON_SIZE_DP)));
    }

    public void setOnDrawerStyleChangedListener(Runnable listener) {
        this.onDrawerStyleChangedListener = listener;
    }

    @Override
    public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        super.onAttachedToRecyclerView(recyclerView);

        this.recyclerView = recyclerView;

        drawerPrefs.registerOnSharedPreferenceChangeListener(prefsListener);
        if (listener != null) {
            applicationManager.addApplicationListener(listener);
        }
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        super.onDetachedFromRecyclerView(recyclerView);

        drawerPrefs.unregisterOnSharedPreferenceChangeListener(prefsListener);
        if (listener != null) {
            applicationManager.removeApplicationListener(listener);
        }

        this.recyclerView = null;
    }

    @Override
    protected LauncherApplication getApplication(int index) {
        return applicationManager != null ?
                applicationManager.get(index) : LauncherApplication.FALLBACK_APP;
    }

    @Override
    protected boolean allowApplicationStateEditing() {
        return true;
    }

    @Override
    public long getItemId(int position) {
        LauncherApplication application = applicationManager.get(position);

        if (application != null) {
            return application.getInfo().packageName.hashCode();
        } else {
            return -1;
        }
    }

    @Override
    public int getTotalItemCount() {
        return applicationManager.getSize();
    }
}