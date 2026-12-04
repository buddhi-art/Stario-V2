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

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.os.UserHandle;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.stario.launcher.R;
import com.stario.launcher.apps.LauncherApplication;
import com.stario.launcher.ui.Measurements;
import com.stario.launcher.utils.Utils;

public class AdaptiveIconView extends View implements IconRenderCache.AppearanceObserver {
    public static final String CORNER_RADIUS_ENTRY = "com.stario.CORNER_RADIUS";
    public static final float DEFAULT_CORNER_RADIUS = 1f;
    public static final float MAX_SCALE = 1.12f;

    private static final int MAX_SHADOW_SIZE = 5;
    private static final float BADGE_SIZE = 0.4f;

    private IconRenderCache renderCache;
    private PathCornerTreatmentAlgorithm pathAlgorithm;
    private float radius;

    private LauncherApplication boundApplication;
    private String appCacheKey;
    private UserHandle boundProfile;
    private int iconVersion;
    private Drawable iconDrawable;
    private Bitmap bakedBitmap;

    private boolean applyBadge;
    private boolean sizeRestricted;
    private boolean looseClipping;
    private boolean observerRegistered;
    private Boolean grayscale;
    private boolean paused;

    private Rect clipRect;
    private int lastClipSize = -1;
    private int customMaxIconSizePx = -1;

    // Fallback drawing primitives used only for uncached raw Drawables (e.g., picker previews)
    private Paint fallbackShadowPaint;
    private ColorMatrixColorFilter fallbackGrayscaleFilter;
    private Path fallbackPath;

    public AdaptiveIconView(Context context) {
        super(context);
        init(context, null);
    }

    public AdaptiveIconView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context, attrs);
    }

    public AdaptiveIconView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context, attrs);
    }

    private void init(Context context, @Nullable AttributeSet attrs) {
        this.renderCache = IconRenderCache.getInstance(context);
        this.pathAlgorithm = renderCache.getPathAlgorithm();
        this.radius = renderCache.getCornerRadius();

        if (attrs != null) {
            TypedArray attributes = context.getApplicationContext()
                    .obtainStyledAttributes(attrs, R.styleable.AdaptiveIconView);

            sizeRestricted = attributes.getBoolean(R.styleable.AdaptiveIconView_sizeRestricted, true);
            looseClipping = attributes.getBoolean(R.styleable.AdaptiveIconView_looseClipping, true);

            attributes.recycle();
        } else {
            sizeRestricted = true;
            looseClipping = true;
        }

        this.clipRect = new Rect();
        this.observerRegistered = false;
        this.paused = false;
        this.applyBadge = false;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();

        if (!observerRegistered) {
            renderCache.registerObserver(this, boundProfile);
            observerRegistered = true;
        }

        if (boundProfile != null) {
            paused = renderCache.isProfilePaused(boundProfile);
            applyBadge = !Utils.isMainProfile(boundProfile);
        }

        float currentRadius = renderCache.getCornerRadius();
        PathCornerTreatmentAlgorithm currentAlgo = renderCache.getPathAlgorithm();
        boolean appearanceChanged = Float.compare(radius, currentRadius) != 0 || pathAlgorithm != currentAlgo;

        this.radius = currentRadius;
        this.pathAlgorithm = currentAlgo;

        if (appearanceChanged || (appCacheKey != null && (bakedBitmap == null || bakedBitmap.isRecycled()))) {
            refreshVisualState(true);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();

        if (observerRegistered) {
            renderCache.unregisterObserver(this);
            observerRegistered = false;
        }
    }

    @Override
    public void onIconAppearanceChanged(float cornerRadius, @NonNull PathCornerTreatmentAlgorithm algorithm) {
        if (Float.compare(this.radius, cornerRadius) == 0 && this.pathAlgorithm == algorithm) {
            return;
        }

        this.radius = cornerRadius;
        this.pathAlgorithm = algorithm;
        refreshVisualState(false);
        invalidate();
    }

    @Override
    public void onProfileAvailabilityChanged(@NonNull UserHandle handle, boolean available) {
        if (handle.equals(boundProfile)) {
            boolean newPaused = !available;
            if (this.paused != newPaused) {
                this.paused = newPaused;
                refreshVisualState(false);
                invalidate();
            }
        }
    }

    public static int getMaxIconSize() {
        return Measurements.dpToPx(60);
    }

    public int getEffectiveMaxIconSize() {
        return customMaxIconSizePx > 0 ? customMaxIconSizePx : getMaxIconSize();
    }

    public void setMaxIconSizePx(int maxSizePx) {
        if (this.customMaxIconSizePx != maxSizePx) {
            this.customMaxIconSizePx = maxSizePx;
            this.lastClipSize = -1;
            this.bakedBitmap = null;
            requestLayout();
            invalidate();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int maxIconSize = getEffectiveMaxIconSize();
        int measuredWidth = MeasureSpec.getSize(widthMeasureSpec);
        int measuredHeight = MeasureSpec.getSize(heightMeasureSpec);

        if (measuredHeight > 0 && measuredWidth > 0) {
            if (measuredWidth != measuredHeight ||
                    (sizeRestricted && measuredHeight > maxIconSize)) {
                int size = Math.min(measuredWidth, measuredHeight);

                if (sizeRestricted) {
                    size = Math.min(maxIconSize, size);
                }

                widthMeasureSpec = heightMeasureSpec =
                        MeasureSpec.makeMeasureSpec(size, MeasureSpec.getMode(widthMeasureSpec));
                measuredWidth = size;
            }

            if (measuredWidth != lastClipSize) {
                //noinspection SuspiciousNameCombination
                clipRect.set(0, 0, measuredWidth, measuredWidth);
                setClipBounds(clipRect);
            }
        }

        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    private void refreshVisualState(boolean forcePathRebuild) {
        int size = lastClipSize > 0 ? lastClipSize : getMeasuredWidth();
        if (size <= MAX_SHADOW_SIZE * 2 || iconDrawable == null) {
            bakedBitmap = null;
            return;
        }

        boolean useGrayscale = paused || (grayscale != null && grayscale);
        if (appCacheKey != null) {
            bakedBitmap = renderCache.getOrBakeBitmap(
                    appCacheKey,
                    iconVersion,
                    iconDrawable,
                    size,
                    pathAlgorithm,
                    radius,
                    useGrayscale,
                    applyBadge,
                    looseClipping
            );
            if (bakedBitmap != null) {
                return;
            }
        }

        // Fallback for non-application drawables (e.g. icon pack previews)
        bakedBitmap = null;
        int inset = size - MAX_SHADOW_SIZE * 2;
        iconDrawable.setBounds(0, 0, inset, inset);
        if (fallbackPath == null) {
            fallbackPath = new Path();
        }
        IconRenderCache.buildClipPath(fallbackPath, inset, inset, pathAlgorithm, radius);

        if (fallbackShadowPaint == null) {
            fallbackShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            fallbackShadowPaint.setColor(Color.TRANSPARENT);
        }
        fallbackShadowPaint.setShadowLayer(
                ((float) size / Math.max(1, getMaxIconSize())) * MAX_SHADOW_SIZE * 0.75f,
                0f, 0f, Color.argb(100, 0, 0, 0)
        );
    }

    public Drawable getIcon() {
        return iconDrawable;
    }

    @Nullable
    public LauncherApplication getApplication() {
        return boundApplication;
    }

    public void setApplication(@Nullable LauncherApplication application) {
        if (application != null) {
            UserHandle profile = application.getProfile();
            String nextKey = application.getInfo().packageName + ":" + profile.hashCode();
            int nextVersion = application.getIconVersion();
            Drawable nextDrawable = application.getIcon();

            boolean sameBinding = nextKey.equals(this.appCacheKey)
                    && this.iconVersion == nextVersion
                    && this.iconDrawable == nextDrawable
                    && this.boundApplication == application;

            this.boundApplication = application;
            this.appCacheKey = nextKey;
            this.boundProfile = profile;
            this.iconVersion = nextVersion;
            this.iconDrawable = nextDrawable;
            this.paused = renderCache.isProfilePaused(profile);
            this.applyBadge = !Utils.isMainProfile(profile);

            if (observerRegistered) {
                renderCache.ensureProfileReceiver(profile);
            }

            if (!sameBinding || bakedBitmap == null || bakedBitmap.isRecycled()) {
                refreshVisualState(true);
                if (getMeasuredWidth() <= 0 || getMeasuredHeight() <= 0) {
                    requestLayout();
                } else {
                    invalidate();
                }
            }
        } else {
            setIcon(null);
        }
    }

    public void setIcon(@Nullable Drawable icon) {
        this.boundApplication = null;
        this.appCacheKey = null;
        this.boundProfile = null;
        this.iconVersion = 0;
        this.paused = false;
        this.applyBadge = false;

        if (icon != null && icon.getConstantState() != null) {
            this.iconDrawable = icon.getConstantState().newDrawable();
        } else {
            this.iconDrawable = icon;
        }

        this.bakedBitmap = null;
        refreshVisualState(true);

        if (getMeasuredWidth() <= 0 || getMeasuredHeight() <= 0) {
            requestLayout();
        } else {
            invalidate();
        }
    }

    @Override
    public void setClipBounds(Rect clipBounds) {
        if (clipBounds == null) {
            lastClipSize = -1;
            bakedBitmap = null;
            super.setClipBounds(null);
            invalidate();
            return;
        }

        int size = clipBounds.width();
        lastClipSize = size;
        refreshVisualState(true);

        super.setClipBounds(clipBounds);
        invalidate();
    }

    public void setLooseClipping(boolean value) {
        if (this.looseClipping != value) {
            this.looseClipping = value;
            refreshVisualState(true);
            invalidate();
        }
    }

    public void setSizeRestricted(boolean value) {
        if (this.sizeRestricted != value) {
            this.sizeRestricted = value;
            lastClipSize = -1;
            requestLayout();
        }
    }

    /**
     * If set, will override default application paused grayscale state.
     */
    public void setGrayscale(boolean value) {
        if (this.grayscale == null || this.grayscale != value) {
            this.grayscale = value;
            refreshVisualState(false);
            invalidate();
        }
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Bitmap cached = this.bakedBitmap;
        if (cached != null && !cached.isRecycled()) {
            super.draw(canvas);
            return;
        }

        if (iconDrawable == null || fallbackPath == null) {
            super.draw(canvas);
            return;
        }

        int saveCount = canvas.save();
        canvas.translate(MAX_SHADOW_SIZE, MAX_SHADOW_SIZE);

        if (!looseClipping || (iconDrawable instanceof AdaptiveIconDrawable)) {
            if (fallbackShadowPaint != null) {
                canvas.drawPath(fallbackPath, fallbackShadowPaint);
            }

            int clipSave = canvas.save();
            canvas.clipPath(fallbackPath);
            super.draw(canvas);
            canvas.restoreToCount(clipSave);
        } else {
            super.draw(canvas);
        }

        Drawable badge = applyBadge ? renderCache.getManagedBadgeDrawable() : null;
        if (badge != null) {
            Rect iconBounds = iconDrawable.getBounds();
            int intrinsicW = badge.getIntrinsicWidth();
            if (intrinsicW > 0) {
                float targetSize = iconBounds.width() * BADGE_SIZE;
                float scale = targetSize / intrinsicW;
                int save = canvas.save();
                canvas.translate(iconBounds.right - targetSize, iconBounds.bottom - targetSize);
                canvas.scale(scale, scale);
                badge.draw(canvas);
                canvas.restoreToCount(save);
            }
        }

        canvas.restoreToCount(saveCount);
    }

    @Override
    public void onDraw(@NonNull Canvas canvas) {
        Bitmap cached = this.bakedBitmap;
        if (cached != null && !cached.isRecycled()) {
            canvas.drawBitmap(cached, 0f, 0f, renderCache.getBitmapPaint());
            return;
        }

        if (iconDrawable != null) {
            boolean useGrayscale = paused || (grayscale != null && grayscale);
            ColorMatrixColorFilter filter = useGrayscale ? getFallbackGrayscaleFilter() : null;

            if (iconDrawable instanceof AdaptiveIconDrawable) {
                AdaptiveIconDrawable adaptiveIconDrawable = (AdaptiveIconDrawable) iconDrawable;

                Drawable background = adaptiveIconDrawable.getBackground();
                Drawable foreground = adaptiveIconDrawable.getForeground();
                Rect bounds = iconDrawable.getBounds();

                if (background != null) {
                    background.setBounds(bounds);
                    drawWithFilter(canvas, background, filter);
                }
                if (foreground != null) {
                    foreground.setBounds(bounds);
                    drawWithFilter(canvas, foreground, filter);
                }
            } else {
                drawWithFilter(canvas, iconDrawable, filter);
            }
        }
    }

    private ColorMatrixColorFilter getFallbackGrayscaleFilter() {
        if (fallbackGrayscaleFilter == null) {
            ColorMatrix matrix = new ColorMatrix();
            matrix.setSaturation(0f);
            fallbackGrayscaleFilter = new ColorMatrixColorFilter(matrix);
        }
        return fallbackGrayscaleFilter;
    }

    private static void drawWithFilter(@NonNull Canvas canvas, @NonNull Drawable drawable,
                                       @Nullable ColorMatrixColorFilter filter) {
        if (filter != null) {
            drawable.setColorFilter(filter);
            drawable.draw(canvas);
            drawable.setColorFilter(null);
        } else {
            drawable.draw(canvas);
        }
    }
}
