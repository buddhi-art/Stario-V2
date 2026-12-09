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
import android.os.UserHandle;

import androidx.annotation.NonNull;

import com.stario.launcher.R;
import com.stario.launcher.Stario;
import com.stario.launcher.apps.interfaces.LauncherApplicationListener;
import com.stario.launcher.apps.interfaces.LauncherProfileListener;
import com.stario.launcher.preferences.Entry;
import com.stario.launcher.ui.utils.UiUtils;
import com.stario.launcher.utils.Utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CategoryManager {
    private static final HashMap<Integer, Integer> DEFAULT_CATEGORIES = new HashMap<>() {{
        putIfAbsent(MANAGED_CATEGORY, R.string.managed);
        putIfAbsent(NO_CATEGORY, R.string.unsorted);
        putIfAbsent(0, R.string.games);
        putIfAbsent(1, R.string.audio);
        putIfAbsent(2, R.string.video);
        putIfAbsent(3, R.string.images);
        putIfAbsent(4, R.string.social);
        putIfAbsent(5, R.string.news);
        putIfAbsent(6, R.string.maps);
        putIfAbsent(7, R.string.productivity);
        putIfAbsent(8, R.string.accessibility);
        putIfAbsent(9, R.string.finance);
        putIfAbsent(10, R.string.health);
        putIfAbsent(11, R.string.personalization);
        putIfAbsent(12, R.string.sports);
    }};
    private static final int NO_CATEGORY = -1;
    private static final int MANAGED_CATEGORY = -2;
    private static CategoryManager instance = null;

    private final Map<UserHandle, LauncherApplicationListener> profileListeners;
    private final HashMap<String, String> resolvedCategoryResources;
    private final CategoryMappings.Comparator<Category> comparator;
    private final List<CategoryListener> categoryListeners;
    private final SharedPreferences customCategoryNames;
    private final SharedPreferences remappedCategories;
    private final List<Category> categories;

    private CategoryManager(@NonNull Stario stario) {
        this.categories = Collections.synchronizedList(new ArrayList<>());
        this.remappedCategories = stario.getSharedPreferences(Entry.CATEGORIES);
        this.customCategoryNames = stario.getSharedPreferences(Entry.CATEGORY_NAMES);
        this.resolvedCategoryResources = new HashMap<>();
        this.profileListeners = new HashMap<>();
        this.categoryListeners = new CopyOnWriteArrayList<>();

        CategoryMappings.from(stario);
        comparator = CategoryMappings.getCategoryComparator();

        for (ProfileApplicationManager manager : ProfileManager.getInstance().getProfiles()) {
            registerProfile(manager);
        }

        ProfileManager.getInstance()
                .addLauncherProfileListener(new LauncherProfileListener() {
                    @Override
                    public void onInserted(UserHandle handle) {
                        ProfileApplicationManager manager = ProfileManager
                                .getInstance().getProfile(handle);

                        if (manager != null) {
                            registerProfile(manager);
                        }
                    }

                    @Override
                    public void onRemoved(UserHandle handle) {
                        unregisterProfile(handle);
                    }
                });
    }

    public static CategoryManager from(Stario stario) {
        if (instance == null) {
            instance = new CategoryManager(stario);
        }

        DEFAULT_CATEGORIES.forEach((id, resource) ->
                instance.resolvedCategoryResources.put(Utils.intToUUID(id).toString(),
                        stario.getResources().getString(resource))
        );

        return instance;
    }

    public static CategoryManager getInstance() {
        if (instance == null) {
            throw new RuntimeException("Applications not initialized.");
        }

        return instance;
    }

    private void registerProfile(ProfileApplicationManager manager) {
        LauncherApplicationListener listener = new LauncherApplicationListener() {
            @Override
            public void onUpdated(LauncherApplication application) {
                for (Category category : getAll()) {
                    if (category.applications.contains(application)) {
                        for (Category.CategoryItemListener itemListener : category.listeners) {
                            itemListener.onUpdated(application);
                        }
                    }
                }
            }
        };

        manager.addApplicationListener(listener);
        profileListeners.put(manager.handle, listener);
    }

    private void unregisterProfile(UserHandle handle) {
        LauncherApplicationListener listener = profileListeners.remove(handle);
        ProfileApplicationManager manager = ProfileManager.getInstance().getProfile(handle);

        if (manager != null && listener != null) {
            manager.removeApplicationListener(listener);
        }
    }

    public void addOnReadyListener(CategoryManager.OnLoadReadyListener readyListener) {
        if (readyListener == null) {
            return;
        }

        if (isReady()) {
            readyListener.onReady();

            return;
        }

        AtomicBoolean notified = new AtomicBoolean(false);
        for (ProfileApplicationManager manager : ProfileManager.getInstance().getProfiles()) {
            manager.addOnReadyListener(m -> {
                if (isReady() && notified.compareAndSet(false, true)) {
                    readyListener.onReady();
                }
            });
        }
    }

    public boolean isReady() {
        for (ProfileApplicationManager manager : ProfileManager.getInstance().getProfiles()) {
            if (!manager.isReady()) {
                return false;
            }
        }

        return true;
    }

    public synchronized Category get(int index) {
        return categories.get(index);
    }

    public synchronized Category get(UUID identifier) {
        for (Category category : categories) {
            if (category.identifier.equals(identifier)) {
                return category;
            }
        }

        return null;
    }

    public UUID getIdentifier(String name) {
        return getIdentifier(name, false);
    }

    public synchronized UUID getIdentifier(String name, boolean includeDefaults) {
        if (name == null) {
            return null;
        }

        ArrayList<UUID> testedDefaults = new ArrayList<>();

        for (Category category : categories) {
            String categoryName = getCategoryName(category.identifier);

            if (categoryName != null && categoryName.equalsIgnoreCase(name)) {
                return category.identifier;
            }

            if (resolvedCategoryResources.containsKey(category.identifier.toString())) {
                testedDefaults.add(category.identifier);
            }
        }

        if (includeDefaults) {
            for (Map.Entry<String, String> tester : resolvedCategoryResources.entrySet()) {
                if (tester.getValue().equalsIgnoreCase(name) &&
                        !testedDefaults.contains(UUID.fromString(tester.getKey()))) {

                    return UUID.fromString(tester.getKey());
                }
            }
        }

        return null;
    }

    public String getCategoryName(UUID identifier) {
        String name = customCategoryNames.getString(identifier.toString(), null);

        if (name == null) {
            name = resolvedCategoryResources.get(identifier.toString());
        }

        return name;
    }

    private synchronized int indexOf(UUID identifier) {
        for (int index = 0; index < categories.size(); index++) {
            if (categories.get(index).identifier.equals(identifier)) {
                return index;
            }
        }

        return NO_CATEGORY;
    }

    public synchronized int indexOf(Category category) {
        return categories.indexOf(category);
    }

    public synchronized List<Category> getAll() {
        return Collections.unmodifiableList(new ArrayList<>(categories));
    }

    public synchronized String getSuggestion(String input) {
        if (input == null) {
            return null;
        }

        for (String tester : resolvedCategoryResources.values()) {
            if (tester.toLowerCase(Locale.ROOT).startsWith(input.toLowerCase(Locale.ROOT))) {
                return tester;
            }
        }

        for (Category category : categories) {
            String name = getCategoryName(category.identifier);

            if (name != null && name.toLowerCase(Locale.ROOT).startsWith(input.toLowerCase(Locale.ROOT))) {
                return name;
            }
        }

        return null;
    }

    private String getRemappedCategoryKey(@NonNull ApplicationInfo info, @NonNull UserHandle handle) {
        return handle.equals(ProfileManager.getOwner()) ?
                info.packageName : info.packageName + ":" + handle.hashCode();
    }

    public @NonNull UUID getCategoryIdentifier(@NonNull ApplicationInfo applicationInfo, @NonNull UserHandle handle) {
        String key = getRemappedCategoryKey(applicationInfo, handle);

        if (remappedCategories.contains(key)) {
            String identifier = remappedCategories.getString(key, null);

            if (identifier != null) {
                try {
                    return UUID.fromString(identifier);
                } catch (IllegalArgumentException exception) {
                    remappedCategories.edit()
                            .remove(key)
                            .apply();
                }
            } else {
                remappedCategories.edit()
                        .remove(key)
                        .apply();
            }
        }

        if (!handle.equals(ProfileManager.getOwner())) {
            return Utils.intToUUID(MANAGED_CATEGORY);
        }

        return Utils.intToUUID(applicationInfo.category);
    }

    public synchronized int size() {
        return categories.size();
    }

    private synchronized int addCategory(UUID identifier) {
        Category categoryToAdd = new Category(identifier);

        int left = 0;
        int right = size() - 1;

        while (left <= right) {
            int middle = (left + right) >>> 1;

            Category categoryAtMiddle = get(middle);
            int compareValue = comparator.compare(categoryAtMiddle, categoryToAdd);

            if (compareValue < 0) {
                left = middle + 1;
            } else if (compareValue > 0) {
                right = middle - 1;
            } else {
                return middle;
            }
        }

        categories.add(left, categoryToAdd);

        for (CategoryListener listener : categoryListeners) {
            listener.onCreated(categoryToAdd);
        }

        return left;
    }

    public UUID addCustomCategory(String name) {
        UUID identifier = getIdentifier(name, true);
        if (identifier == null) {
            identifier = UUID.randomUUID();

            customCategoryNames.edit()
                    .putString(identifier.toString(), name).apply();
        } else {
            if (indexOf(identifier) == NO_CATEGORY) {
                addCategory(identifier);
            }
        }

        return identifier;
    }

    public void updateCategory(LauncherApplication application, UUID uuid) {
        if (uuid == null || application.getCategory().equals(uuid)) {
            return;
        }

        remappedCategories.edit()
                .putString(getRemappedCategoryKey(application.info, application.handle), uuid.toString())
                .apply();

        UUID category = getCategoryIdentifier(application.info, application.handle);

        if (!application.category.equals(category)) {
            removeApplication(application);
            application.category = category;
            addApplication(application);
        }
    }

    public void updateCategory(UUID categoryIdentifier, String text) {
        if (categoryIdentifier == null || text == null || text.isEmpty() ||
                getIdentifier(text, true) != null) {
            return;
        }

        customCategoryNames.edit()
                .putString(categoryIdentifier.toString(), text)
                .apply();

        Category updated = get(categoryIdentifier);
        if (updated != null) {
            for (CategoryListener listener : categoryListeners) {
                listener.onChanged(updated);
            }
        }
    }

    public synchronized void addApplication(LauncherApplication application) {
        if (application == null) {
            return;
        }

        ProfileApplicationManager manager =
                ProfileManager.getInstance()
                        .getProfile(application.getProfile());

        if (manager != null && manager.isVisibleToUser(application)) {
            final UUID categoryId = application.getCategory();
            UiUtils.post(() -> {
                synchronized (CategoryManager.this) {
                    int index = indexOf(categoryId);

                    if (index == NO_CATEGORY) {
                        index = addCategory(categoryId);
                    }

                    Category category = get(index);
                    category.addApplication(application);
                }
            });
        }
    }

    public synchronized void removeApplication(LauncherApplication application) {
        if (application == null) {
            return;
        }

        final UUID categoryId = application.getCategory();
        if (indexOf(categoryId) != NO_CATEGORY) {
            UiUtils.post(() -> {
                synchronized (CategoryManager.this) {
                    int index = indexOf(categoryId);
                    if (index == NO_CATEGORY) {
                        return;
                    }

                    Category category = get(index);
                    category.removeApplication(application);

                    if (category.getSize() == 0) {
                        for (CategoryListener listener : categoryListeners) {
                            listener.onPrepareRemoval(category);
                        }

                        category.clearListeners();
                        categories.remove(index);

                        for (CategoryListener listener : categoryListeners) {
                            listener.onRemoved(category);
                        }
                    }
                }
            });
        }
    }

    public synchronized void swap(int index1, int index2) {
        if (index1 < 0 || index1 >= categories.size() ||
                index2 < 0 || index2 >= categories.size() || index1 == index2) {
            return;
        }

        Collections.swap(categories, index1, index2);

        comparator.updatePermutation();
    }

    public void addOnCategoryUpdateListener(CategoryListener updateListener) {
        if (updateListener != null) {
            categoryListeners.add(updateListener);
        }
    }

    public void removeOnCategoryUpdateListener(CategoryListener updateListener) {
        if (updateListener != null) {
            categoryListeners.remove(updateListener);
        }
    }

    /**
     * These callbacks do not guarantee that will be run on the UI thread
     */
    public interface CategoryListener {
        default void onCreated(Category category) {
        }

        default void onChanged(Category category) {
        }

        /**
         * This will always be called before {@link #onRemoved(Category)}
         */
        default void onPrepareRemoval(Category category) {
        }

        /**
         * This will always be called after {@link #onPrepareRemoval(Category)}
         */
        default void onRemoved(Category category) {
        }
    }

    public interface OnLoadReadyListener {
        void onReady();
    }
}