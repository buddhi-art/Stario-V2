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

package com.stario.launcher.ui.icons;

import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.UserHandle;
import android.util.Log;
import android.util.LruCache;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.content.res.ResourcesCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.stario.launcher.R;
import com.stario.launcher.activities.settings.dialogs.icons.IconsDialog;
import com.stario.launcher.apps.LauncherApplication;
import com.stario.launcher.apps.ProfileManager;
import com.stario.launcher.preferences.Entry;
import com.stario.launcher.ui.Measurements;
import com.stario.launcher.utils.Utils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.Serializable;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Off-thread icon pre-compositor, adaptive background color extractor, and LRU/disk bitmap cache.
 * <p>
 * Renders expensive squircle/round-rect shadow, path clip, two-layer {@link AdaptiveIconDrawable},
 * work-profile badge, and grayscale filtering into a single cached {@link Bitmap} once instead of
 * allocating per-view {@code LAYER_TYPE_HARDWARE} buffers or invoking {@code clipPath} /
 * {@code setShadowLayer} at 120 Hz on Adreno 618.
 */
public final class IconRenderCache {
    private static final String TAG = "IconRenderCache";
    private static final String DISK_CACHE_DIR = "baked_icons_v2";
    private static final int SHADOW_PADDING = 5;
    private static final float BADGE_SIZE_FRACTION = 0.4f;
    private static final int SAMPLE_SIZE = 16;
    private static final int MAX_MEMORY_CACHE_BYTES = 16 * 1024 * 1024;
    private static final int MIN_MEMORY_CACHE_BYTES = 4 * 1024 * 1024;
    private static final long MAX_DISK_CACHE_BYTES = 64L * 1024L * 1024L;
    private static final float DISK_CACHE_TRIM_TARGET_FRACTION = 0.75f;
    private static final int DISK_PRUNE_CHECK_INTERVAL = 16;

    private static volatile IconRenderCache instance;

    private final Context appContext;
    private final SharedPreferences iconPreferences;
    private final LruCache<String, Bitmap> memoryCache;
    private final ConcurrentHashMap<String, Integer> dominantColors;
    private final Set<String> inflightPrebakes;
    private final CopyOnWriteArrayList<WeakReference<AppearanceObserver>> observers;
    private final ConcurrentHashMap<Integer, Boolean> pausedProfiles;
    private final Set<Integer> registeredProfileReceivers;
    private final ExecutorService bakeExecutor;
    private final ExecutorService diskIoExecutor;
    private final Paint grayscalePaint;
    private final Paint bitmapPaint;
    private final ColorMatrixColorFilter grayscaleFilter;
    private final AtomicInteger configVersion;
    private final AtomicInteger diskWritesSincePrune;
    private final AtomicLong diskCacheBytes;
    private final File diskCacheDir;
    private final Drawable managedBadgeDrawable;

    private volatile float cornerRadius;
    private volatile PathCornerTreatmentAlgorithm pathAlgorithm;
    private volatile boolean receiversInitialized;

    public interface AppearanceObserver {
        void onIconAppearanceChanged(float cornerRadius, @NonNull PathCornerTreatmentAlgorithm algorithm);

        void onProfileAvailabilityChanged(@NonNull UserHandle handle, boolean available);
    }

    private IconRenderCache(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.iconPreferences = appContext.getSharedPreferences(Entry.ICONS.toString(), Context.MODE_PRIVATE);

        int maxMemoryBytes = (int) Math.min(
                MAX_MEMORY_CACHE_BYTES,
                Math.max(MIN_MEMORY_CACHE_BYTES, Runtime.getRuntime().maxMemory() / 16L)
        );
        this.memoryCache = new LruCache<String, Bitmap>(maxMemoryBytes) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getAllocationByteCount();
            }
        };

        this.dominantColors = new ConcurrentHashMap<>();
        this.inflightPrebakes = ConcurrentHashMap.newKeySet();
        this.observers = new CopyOnWriteArrayList<>();
        this.pausedProfiles = new ConcurrentHashMap<>();
        this.registeredProfileReceivers = ConcurrentHashMap.newKeySet();

        this.bakeExecutor = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "Stario-IconBake");
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            return thread;
        });
        this.diskIoExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "Stario-IconDiskIO");
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        });

        ColorMatrix matrix = new ColorMatrix();
        matrix.setSaturation(0f);
        this.grayscaleFilter = new ColorMatrixColorFilter(matrix);
        this.grayscalePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        this.grayscalePaint.setColorFilter(grayscaleFilter);

        this.bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        this.configVersion = new AtomicInteger(1);
        this.diskWritesSincePrune = new AtomicInteger();
        this.diskCacheBytes = new AtomicLong(-1L);
        this.diskCacheDir = new File(appContext.getCacheDir(), DISK_CACHE_DIR);
        if (!diskCacheDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            diskCacheDir.mkdirs();
        }
        // Trim an oversized cache left behind by an earlier run without delaying startup.
        this.diskIoExecutor.execute(this::pruneDiskCache);

        Drawable badge = ResourcesCompat.getDrawable(
                appContext.getResources(),
                R.drawable.ic_alternate_badge,
                appContext.getTheme()
        );
        if (badge != null) {
            int w = badge.getIntrinsicWidth();
            int h = badge.getIntrinsicHeight();
            if (w > 0 && h > 0) {
                badge.setBounds(0, 0, w, h);
            }
        }
        this.managedBadgeDrawable = badge;

        this.cornerRadius = iconPreferences.getFloat(
                AdaptiveIconView.CORNER_RADIUS_ENTRY,
                AdaptiveIconView.DEFAULT_CORNER_RADIUS
        );
        this.pathAlgorithm = PathCornerTreatmentAlgorithm.fromIdentifier(
                iconPreferences.getInt(
                        PathCornerTreatmentAlgorithm.PATH_ALGORITHM_ENTRY,
                        PathCornerTreatmentAlgorithm.DEFAULT_PATH_ALGORITHM_ENTRY
                )
        );
        this.receiversInitialized = false;
        ensureGlobalReceivers();
    }

    public static IconRenderCache getInstance(@NonNull Context context) {
        IconRenderCache current = instance;
        if (current == null) {
            synchronized (IconRenderCache.class) {
                current = instance;
                if (current == null) {
                    current = new IconRenderCache(context);
                    instance = current;
                }
            }
        }
        return current;
    }

    @VisibleForTesting
    public static int quantizeRadiusPercent(float cornerRadius) {
        return Math.max(0, Math.min(100, Math.round(cornerRadius * 100f)));
    }

    @VisibleForTesting
    public static String buildCacheKey(@NonNull String appIdentifier,
                                       int sizePx,
                                       @NonNull PathCornerTreatmentAlgorithm algorithm,
                                       float cornerRadius,
                                       boolean grayscale,
                                       boolean badged,
                                       boolean looseClipping,
                                       int iconVersion) {
        return appIdentifier
                + "|s=" + sizePx
                + "|a=" + algorithm.ordinal()
                + "|r=" + quantizeRadiusPercent(cornerRadius)
                + "|g=" + (grayscale ? 1 : 0)
                + "|b=" + (badged ? 1 : 0)
                + "|l=" + (looseClipping ? 1 : 0)
                + "|v=" + iconVersion;
    }

    @VisibleForTesting
    public static int computeCacheBudgetBytes(long maxHeapBytes) {
        if (maxHeapBytes <= 0) {
            return MIN_MEMORY_CACHE_BYTES;
        }
        return (int) Math.min(
                MAX_MEMORY_CACHE_BYTES,
                Math.max(MIN_MEMORY_CACHE_BYTES, maxHeapBytes / 16L)
        );
    }

    private void ensureGlobalReceivers() {
        if (receiversInitialized) {
            return;
        }
        receiversInitialized = true;

        LocalBroadcastManager manager = LocalBroadcastManager.getInstance(appContext);
        manager.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                float updatedRadius = intent.getFloatExtra(
                        IconsDialog.EXTRA_CORNER_RADIUS,
                        AdaptiveIconView.DEFAULT_CORNER_RADIUS
                );
                if (quantizeRadiusPercent(updatedRadius) != quantizeRadiusPercent(cornerRadius)) {
                    cornerRadius = updatedRadius;
                    configVersion.incrementAndGet();
                    notifyAppearanceChanged();
                }
            }
        }, new IntentFilter(IconsDialog.INTENT_CHANGE_CORNER_RADIUS));

        manager.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                Serializable serializable = intent.getSerializableExtra(IconsDialog.EXTRA_PATH_ALGORITHM);
                PathCornerTreatmentAlgorithm updated = (serializable instanceof PathCornerTreatmentAlgorithm)
                        ? (PathCornerTreatmentAlgorithm) serializable
                        : PathCornerTreatmentAlgorithm.REGULAR;
                if (updated != pathAlgorithm) {
                    pathAlgorithm = updated;
                    configVersion.incrementAndGet();
                    notifyAppearanceChanged();
                }
            }
        }, new IntentFilter(IconsDialog.INTENT_CHANGE_PATH_ALGORITHM));
    }

    public void registerObserver(@NonNull AppearanceObserver observer, @Nullable UserHandle profileHandle) {
        for (WeakReference<AppearanceObserver> ref : observers) {
            if (ref.get() == observer) {
                if (profileHandle != null) {
                    ensureProfileReceiver(profileHandle);
                }
                return;
            }
        }
        observers.add(new WeakReference<>(observer));
        pruneDeadObservers();

        if (profileHandle != null) {
            ensureProfileReceiver(profileHandle);
        }
    }

    public void unregisterObserver(@NonNull AppearanceObserver observer) {
        for (WeakReference<AppearanceObserver> ref : observers) {
            AppearanceObserver target = ref.get();
            if (target == null || target == observer) {
                observers.remove(ref);
            }
        }
    }

    private void pruneDeadObservers() {
        for (WeakReference<AppearanceObserver> ref : observers) {
            if (ref.get() == null) {
                observers.remove(ref);
            }
        }
    }

    private void notifyAppearanceChanged() {
        float currentRadius = this.cornerRadius;
        PathCornerTreatmentAlgorithm currentAlgorithm = this.pathAlgorithm;
        for (WeakReference<AppearanceObserver> ref : observers) {
            AppearanceObserver observer = ref.get();
            if (observer != null) {
                observer.onIconAppearanceChanged(currentRadius, currentAlgorithm);
            } else {
                observers.remove(ref);
            }
        }
    }

    public void ensureProfileReceiver(@NonNull UserHandle handle) {
        int hash = handle.hashCode();
        pausedProfiles.computeIfAbsent(hash, h -> !Utils.isProfileAvailable(appContext, handle));

        if (registeredProfileReceivers.add(hash)) {
            IntentFilter filter = new IntentFilter(ProfileManager.getProfileAvailabilityIntentAction(handle));
            LocalBroadcastManager.getInstance(appContext).registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    boolean available = intent.getBooleanExtra(ProfileManager.PROFILE_AVAILABLE_EXTRA, true);
                    pausedProfiles.put(hash, !available);
                    for (WeakReference<AppearanceObserver> ref : observers) {
                        AppearanceObserver observer = ref.get();
                        if (observer != null) {
                            observer.onProfileAvailabilityChanged(handle, available);
                        } else {
                            observers.remove(ref);
                        }
                    }
                }
            }, filter);
        }
    }

    public boolean isProfilePaused(@Nullable UserHandle handle) {
        if (handle == null) {
            return false;
        }
        Boolean cached = pausedProfiles.get(handle.hashCode());
        if (cached != null) {
            return cached;
        }
        boolean paused = !Utils.isProfileAvailable(appContext, handle);
        pausedProfiles.put(handle.hashCode(), paused);
        return paused;
    }

    public float getCornerRadius() {
        return cornerRadius;
    }

    @NonNull
    public PathCornerTreatmentAlgorithm getPathAlgorithm() {
        return pathAlgorithm;
    }

    @NonNull
    public Paint getBitmapPaint(boolean grayscale) {
        return grayscale ? grayscalePaint : bitmapPaint;
    }

    @NonNull
    public Paint getBitmapPaint() {
        return bitmapPaint;
    }

    @Nullable
    public Drawable getManagedBadgeDrawable() {
        return managedBadgeDrawable;
    }

    public void onTrimMemory(int level) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
                || level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
            memoryCache.evictAll();
        } else if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            memoryCache.trimToSize(Math.max(1, memoryCache.maxSize() / 2));
        }
    }

    public void prebakeAsync(@Nullable LauncherApplication application) {
        if (application == null) {
            return;
        }

        final Drawable iconDrawable = application.getIcon();
        if (iconDrawable == null) {
            return;
        }

        final int targetSize = AdaptiveIconView.getMaxIconSize();
        if (targetSize <= SHADOW_PADDING * 2) {
            return;
        }

        final UserHandle profile = application.getProfile();
        final String appKey = application.getInfo().packageName + ":" + profile.hashCode();
        final int version = application.getIconVersion();
        final boolean badged = !Utils.isMainProfile(profile);
        final boolean paused = isProfilePaused(profile);
        final PathCornerTreatmentAlgorithm algo = this.pathAlgorithm;
        final float rad = this.cornerRadius;

        final String cacheKey = buildCacheKey(appKey, targetSize, algo, rad, paused, badged, true, version);
        if (memoryCache.get(cacheKey) != null || !inflightPrebakes.add(cacheKey)) {
            return;
        }

        bakeExecutor.execute(() -> {
            try {
                if (application.getAdaptiveBgColor() == Color.TRANSPARENT) {
                    int color = extractDominantColor(iconDrawable);
                    application.setAdaptiveBgColor(color);
                    dominantColors.put(appKey + ":" + version, color);
                }

                if (memoryCache.get(cacheKey) != null) {
                    return;
                }

                File diskFile = getDiskCacheFile(cacheKey);
                Bitmap bitmap = null;
                if (diskFile != null && diskFile.exists()) {
                    Bitmap decoded = BitmapFactory.decodeFile(diskFile.getAbsolutePath());
                    if (decoded != null && decoded.getWidth() == targetSize && decoded.getHeight() == targetSize) {
                        bitmap = decoded;
                    } else if (decoded != null) {
                        decoded.recycle();
                    }
                }

                if (bitmap == null) {
                    Drawable copy = iconDrawable.getConstantState() != null
                            ? iconDrawable.getConstantState().newDrawable()
                            : iconDrawable;
                    bitmap = renderIconToBitmap(copy, targetSize, algo, rad, paused, badged, true);
                    if (bitmap != null && diskFile != null) {
                        enqueueDiskWrite(diskFile, bitmap);
                    }
                }

                if (bitmap != null) {
                    memoryCache.put(cacheKey, bitmap);
                }
            } catch (Exception exception) {
                Log.w(TAG, "Failed prebake for " + appKey, exception);
            } finally {
                inflightPrebakes.remove(cacheKey);
            }
        });
    }

    @Nullable
    public Bitmap getOrBakeBitmap(@Nullable String appKey,
                                  int iconVersion,
                                  @Nullable Drawable iconDrawable,
                                  int sizePx,
                                  @NonNull PathCornerTreatmentAlgorithm algorithm,
                                  float cornerRadius,
                                  boolean grayscale,
                                  boolean badged,
                                  boolean looseClipping) {
        if (iconDrawable == null || sizePx <= SHADOW_PADDING * 2) {
            return null;
        }

        int maxCacheSize = Math.max(AdaptiveIconView.getMaxIconSize(), Measurements.dpToPx(96));
        if (appKey != null && sizePx <= maxCacheSize) {
            String key = buildCacheKey(appKey, sizePx, algorithm, cornerRadius, grayscale, badged, looseClipping, iconVersion);
            Bitmap cached = memoryCache.get(key);
            if (cached != null && !cached.isRecycled()) {
                return cached;
            }

            Drawable copy = iconDrawable.getConstantState() != null
                    ? iconDrawable.getConstantState().newDrawable()
                    : iconDrawable;
            Bitmap rendered = renderIconToBitmap(copy, sizePx, algorithm, cornerRadius, grayscale, badged, looseClipping);
            if (rendered != null) {
                memoryCache.put(key, rendered);
                if (sizePx == AdaptiveIconView.getMaxIconSize()) {
                    File diskFile = getDiskCacheFile(key);
                    if (diskFile != null && !diskFile.exists()) {
                        enqueueDiskWrite(diskFile, rendered);
                    }
                }
            }
            return rendered;
        }

        return null;
    }

    @ColorInt
    public int getOrExtractDominantColor(@Nullable LauncherApplication application, @ColorInt int fallbackColor) {
        if (application == null) {
            return fallbackColor;
        }

        int cachedOnApp = application.getAdaptiveBgColor();
        if (cachedOnApp != Color.TRANSPARENT) {
            return cachedOnApp;
        }

        String colorKey = application.getInfo().packageName + ":" + application.getProfile().hashCode()
                + ":" + application.getIconVersion();
        Integer cached = dominantColors.get(colorKey);
        if (cached != null) {
            application.setAdaptiveBgColor(cached);
            return cached;
        }

        Drawable iconDrawable = application.getIcon();
        if (iconDrawable == null) {
            return fallbackColor;
        }

        int extracted = extractDominantColor(iconDrawable);
        if (extracted != Color.TRANSPARENT) {
            dominantColors.put(colorKey, extracted);
            application.setAdaptiveBgColor(extracted);
            return extracted;
        }

        return fallbackColor;
    }

    @ColorInt
    public int extractDominantColor(@Nullable Drawable drawable) {
        if (drawable == null) {
            return Color.WHITE;
        }

        Drawable target = drawable;
        if (drawable instanceof AdaptiveIconDrawable) {
            Drawable bg = ((AdaptiveIconDrawable) drawable).getBackground();
            if (bg instanceof ColorDrawable) {
                return ((ColorDrawable) bg).getColor();
            }
            if (bg != null) {
                target = bg;
            }
        }

        Bitmap sample = Bitmap.createBitmap(SAMPLE_SIZE, SAMPLE_SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(sample);
        Rect oldBounds = new Rect(target.getBounds());
        target.setBounds(0, 0, SAMPLE_SIZE, SAMPLE_SIZE);
        target.draw(canvas);
        target.setBounds(oldBounds);

        long rSum = 0;
        long gSum = 0;
        long bSum = 0;
        long weightSum = 0;

        for (int y = 2; y < SAMPLE_SIZE - 2; y++) {
            for (int x = 2; x < SAMPLE_SIZE - 2; x++) {
                int pixel = sample.getPixel(x, y);
                int alpha = Color.alpha(pixel);
                if (alpha < 64) {
                    continue;
                }
                int weight = alpha;
                rSum += (long) Color.red(pixel) * weight;
                gSum += (long) Color.green(pixel) * weight;
                bSum += (long) Color.blue(pixel) * weight;
                weightSum += weight;
            }
        }
        sample.recycle();

        if (weightSum == 0) {
            return Color.WHITE;
        }

        int r = (int) (rSum / weightSum);
        int g = (int) (gSum / weightSum);
        int b = (int) (bSum / weightSum);
        return Color.rgb(r, g, b);
    }

    @Nullable
    public Bitmap renderIconToBitmap(@Nullable Drawable iconDrawable,
                                     int outerSizePx,
                                     @NonNull PathCornerTreatmentAlgorithm algorithm,
                                     float cornerRadius,
                                     boolean grayscale,
                                     boolean badged,
                                     boolean looseClipping) {
        if (iconDrawable == null || outerSizePx <= SHADOW_PADDING * 2) {
            return null;
        }

        int inset = outerSizePx - SHADOW_PADDING * 2;
        if (inset <= 0) {
            return null;
        }

        Bitmap bitmap = Bitmap.createBitmap(outerSizePx, outerSizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);

        Path clipPath = new Path();
        buildClipPath(clipPath, inset, inset, algorithm, cornerRadius);

        int maxIconSize = Math.max(1, AdaptiveIconView.getMaxIconSize());
        Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        shadowPaint.setColor(Color.TRANSPARENT);
        shadowPaint.setShadowLayer(
                ((float) outerSizePx / maxIconSize) * SHADOW_PADDING * 0.75f,
                0f, 0f, Color.argb(100, 0, 0, 0)
        );

        int saveCount = canvas.save();
        canvas.translate(SHADOW_PADDING, SHADOW_PADDING);

        iconDrawable.setBounds(0, 0, inset, inset);

        boolean shouldClip = !looseClipping || (iconDrawable instanceof AdaptiveIconDrawable);
        if (shouldClip) {
            canvas.drawPath(clipPath, shadowPaint);
            int clipSave = canvas.save();
            canvas.clipPath(clipPath);
            drawDrawableInternal(canvas, iconDrawable, grayscale);
            canvas.restoreToCount(clipSave);
        } else {
            drawDrawableInternal(canvas, iconDrawable, grayscale);
        }

        if (badged && managedBadgeDrawable != null) {
            int intrinsicW = managedBadgeDrawable.getIntrinsicWidth();
            if (intrinsicW > 0) {
                float targetBadgeSize = inset * BADGE_SIZE_FRACTION;
                float scale = targetBadgeSize / intrinsicW;
                int badgeSave = canvas.save();
                canvas.translate(inset - targetBadgeSize, inset - targetBadgeSize);
                canvas.scale(scale, scale);
                managedBadgeDrawable.draw(canvas);
                canvas.restoreToCount(badgeSave);
            }
        }

        canvas.restoreToCount(saveCount);
        return bitmap;
    }

    private void drawDrawableInternal(@NonNull Canvas canvas, @NonNull Drawable drawable, boolean useGrayscale) {
        if (drawable instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) drawable;
            Rect bounds = drawable.getBounds();

            Drawable background = adaptive.getBackground();
            if (background != null) {
                background.setBounds(bounds);
                drawSingleDrawable(canvas, background, useGrayscale);
            }

            Drawable foreground = adaptive.getForeground();
            if (foreground != null) {
                foreground.setBounds(bounds);
                drawSingleDrawable(canvas, foreground, useGrayscale);
            }
        } else {
            drawSingleDrawable(canvas, drawable, useGrayscale);
        }
    }

    private void drawSingleDrawable(@NonNull Canvas canvas, @NonNull Drawable drawable, boolean useGrayscale) {
        if (useGrayscale) {
            drawable.setColorFilter(grayscaleFilter);
            drawable.draw(canvas);
            drawable.setColorFilter(null);
        } else {
            drawable.draw(canvas);
        }
    }

    public static void buildClipPath(@NonNull Path outPath,
                                     int width,
                                     int height,
                                     @NonNull PathCornerTreatmentAlgorithm algorithm,
                                     float cornerRadius) {
        if (algorithm == PathCornerTreatmentAlgorithm.SQUIRCLE) {
            float halfWidth = width / 2f;
            float halfHeight = height / 2f;
            float clampedRadius = Math.max(0f, Math.min(1f, cornerRadius));
            // Samsung One UI continuous superellipse squircle control ratio (~12% from corner at 1.0f)
            float arc = Math.min(halfWidth, halfHeight) * (0.24f * clampedRadius);

            outPath.reset();
            outPath.moveTo(0f, halfHeight);
            outPath.cubicTo(0f, arc, arc, 0f, halfWidth, 0f);
            outPath.cubicTo(width - arc, 0f, width, arc, width, halfHeight);
            outPath.cubicTo(width, height - arc, width - arc, height, halfWidth, height);
            outPath.cubicTo(arc, height, 0f, height - arc, 0f, halfHeight);
            outPath.close();
        } else {
            float radiusPx = cornerRadius * width / 2f;
            outPath.reset();
            outPath.addRoundRect(0f, 0f, width, height, radiusPx, radiusPx, Path.Direction.CW);
            outPath.close();
        }
    }

    @Nullable
    private File getDiskCacheFile(@NonNull String cacheKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(cacheKey.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return new File(diskCacheDir, hex + ".png");
        } catch (Exception exception) {
            return null;
        }
    }

    /**
     * Bounds the on-disk icon cache.
     *
     * <p>Entries are keyed by a hash of the full render configuration (shape algorithm, corner
     * radius, target size, saturation, badge flag...), so changing any icon setting writes an
     * entirely new set of PNGs instead of reusing the old ones. Nothing else removes the stale
     * entries, so the directory would otherwise grow without limit across setting changes.</p>
     */
    private void pruneDiskCache() {
        try {
            File[] files = diskCacheDir.listFiles();
            if (files == null) {
                diskCacheBytes.set(0L);
                return;
            }

            // Oldest first: the least recently baked renders go first.
            Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));

            long total = 0L;
            for (File file : files) {
                total += file.length();
            }
            diskCacheBytes.set(total);

            if (total <= MAX_DISK_CACHE_BYTES) {
                return;
            }

            long budget = (long) (MAX_DISK_CACHE_BYTES * DISK_CACHE_TRIM_TARGET_FRACTION);
            for (File file : files) {
                if (total <= budget) {
                    break;
                }

                long length = file.length();
                if (file.delete()) {
                    total -= length;
                }
            }
            diskCacheBytes.set(total);
        } catch (Exception exception) {
            Log.w(TAG, "pruneDiskCache failed", exception);
        }
    }

    private void onDiskWriteCompleted(@NonNull File written) {
        diskCacheBytes.addAndGet(written.length());

        if (diskWritesSincePrune.incrementAndGet() >= DISK_PRUNE_CHECK_INTERVAL
                || diskCacheBytes.get() > MAX_DISK_CACHE_BYTES) {
            diskWritesSincePrune.set(0);
            pruneDiskCache();
        }
    }

    private void enqueueDiskWrite(@NonNull File targetFile, @NonNull Bitmap bitmap) {
        // Skip disk write during unit test stubs or if bitmap cannot be copied
        if (bitmap.isRecycled()) {
            return;
        }
        Bitmap.Config config = bitmap.getConfig();
        if (config == null) {
            config = Bitmap.Config.ARGB_8888;
        }
        final Bitmap snapshot = bitmap.copy(config, false);
        if (snapshot == null) {
            return;
        }
        diskIoExecutor.execute(() -> {
            File tmp = new File(targetFile.getParentFile(), targetFile.getName() + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                snapshot.compress(Bitmap.CompressFormat.PNG, 100, fos);
                fos.flush();
                if (tmp.renameTo(targetFile)) {
                    onDiskWriteCompleted(targetFile);
                } else {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
            } catch (Exception exception) {
                Log.w(TAG, "Failed to persist icon to disk cache", exception);
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            } finally {
                snapshot.recycle();
            }
        });
    }
}
