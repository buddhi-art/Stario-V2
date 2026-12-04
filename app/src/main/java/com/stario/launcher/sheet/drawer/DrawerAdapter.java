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

package com.stario.launcher.sheet.drawer;

import android.os.UserHandle;

import androidx.annotation.IntRange;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentPagerAdapter;
import androidx.fragment.app.FragmentTransaction;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;

import com.stario.launcher.apps.ProfileApplicationManager;
import com.stario.launcher.apps.ProfileManager;
import com.stario.launcher.apps.interfaces.LauncherProfileListener;
import com.stario.launcher.sheet.drawer.list.List;

import java.util.ArrayList;

/**
 * @noinspection deprecation
 */
public class DrawerAdapter extends FragmentPagerAdapter {
    private static final int WRAP_PAGES = 2;
    private static final long ID_DUMMY_START = 1L;
    private static final long ID_DUMMY_END = 2L;
    private static final long ID_PROFILE_BASE = 100L;

    private final FragmentManager fragmentManager;
    private final ArrayList<Fragment> fragments;

    private FragmentTransaction transaction;

    public DrawerAdapter(FragmentManager fragmentManager) {
        super(fragmentManager);

        this.fragmentManager = fragmentManager;
        this.fragments = new ArrayList<>();

        LauncherProfileListener listener = new LauncherProfileListener() {
            @Override
            public void onInserted(UserHandle handle) {
                clearAllFragments();
                notifyDataSetChanged();
            }

            @Override
            public void onRemoved(UserHandle handle) {
                clearAllFragments();
                notifyDataSetChanged();
            }

            @Override
            public int hashCode() {
                return -1;
            }

            /** @noinspection EqualsWhichDoesntCheckParameterClass*/
            @Override
            public boolean equals(@Nullable Object object) {
                return object != null &&
                        hashCode() == object.hashCode();
            }
        };

        ProfileManager manager = ProfileManager.getInstance();

        // Will have the same hash, therefore remove then add the updated one
        manager.removeLauncherProfileListener(listener);
        manager.addLauncherProfileListener(listener);
    }

    public boolean hasMultiplePages() {
        return ProfileManager.getInstance().size() > 1;
    }

    @NonNull
    @Override
    public Fragment getItem(int position) {
        while (position >= fragments.size()) {
            fragments.add(null);
        }

        if (fragments.get(position) == null) {
            if (hasMultiplePages()) {
                if (position == 0 || position == getCount() - 1) {
                    fragments.set(position, new Fragment());
                } else {
                    ProfileApplicationManager manager =
                            ProfileManager.getInstance().getProfile(position - 1);

                    fragments.set(position, manager == null ? new Fragment() : new List(manager));
                }
            } else {
                ProfileApplicationManager manager =
                        ProfileManager.getInstance().getProfile(0);

                fragments.set(position, manager == null ? new Fragment() : new List(manager));
            }
        }

        return fragments.get(position);
    }

    @Override
    public long getItemId(int position) {
        if (hasMultiplePages()) {
            if (position == 0) {
                return ID_DUMMY_START;
            }
            if (position == getCount() - 1) {
                return ID_DUMMY_END;
            }
            ProfileApplicationManager manager = ProfileManager.getInstance().getProfile(position - 1);
            return ID_PROFILE_BASE + (manager != null ? Integer.toUnsignedLong(manager.handle.hashCode()) : position);
        }

        ProfileApplicationManager manager = ProfileManager.getInstance().getProfile(0);
        return ID_PROFILE_BASE + (manager != null ? Integer.toUnsignedLong(manager.handle.hashCode()) : 0L);
    }

    private void clearAllFragments() {
        for (int index = 0; index < fragments.size(); index++) {
            removeFragment(index);
        }
        fragments.clear();
    }

    private void removeFragment(int position) {
        Fragment fragment = fragments.get(position);

        if (fragment != null) {
            Object host = fragment.getHost();

            if (host instanceof FragmentActivity) {
                Lifecycle lifecycle = ((FragmentActivity) host).getLifecycle();

                if (lifecycle.getCurrentState() == Lifecycle.State.RESUMED) {
                    //noinspection DataFlowIssue
                    destroyItem(null, position, fragment);
                    fragmentManager.beginTransaction()
                            .remove(fragment)
                            .commitNow();
                } else {
                    if (transaction == null) {
                        transaction = fragmentManager.beginTransaction();
                    }

                    transaction.remove(fragment);

                    lifecycle.addObserver(new DefaultLifecycleObserver() {
                        @Override
                        public void onDestroy(@NonNull LifecycleOwner owner) {
                            transaction = null;

                            lifecycle.removeObserver(this);
                        }

                        @Override
                        public void onResume(@NonNull LifecycleOwner owner) {
                            if (transaction != null) {
                                transaction.commitNow();
                                transaction = null;
                            }

                            lifecycle.removeObserver(this);
                        }
                    });
                }
            }
        }
    }

    public Fragment getFragment(int position) {
        if (position < 0 || position >= fragments.size()) {
            return null;
        }

        return fragments.get(position);
    }

    @Override
    public int getItemPosition(@NonNull Object object) {
        //noinspection SuspiciousMethodCalls
        int index = fragments.indexOf(object);

        return (index >= 0 && index < getCount()) ? index : POSITION_NONE;
    }

    @Override
    @IntRange(from = 1)
    public int getCount() {
        int profileCount = ProfileManager.getInstance().size();
        if (profileCount <= 1) {
            return Math.max(1, profileCount);
        }
        return WRAP_PAGES + profileCount;
    }

    public void reset() {
        if (!fragmentManager.isDestroyed()) {
            for (Fragment fragment : fragmentManager.getFragments()) {
                if (fragment instanceof ScrollToTop) {
                    ((ScrollToTop) fragment).scrollToTop();
                }
            }
        }
    }
}
