/*
 * Copyright (C) 2026 Răzvan Albu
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

package com.stario.launcher.ui.utils.animation;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.Choreographer;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

/**
 * 120 Hz Choreographer-driven floating adaptive icon morph overlay used in Non-Root launches
 * so app opens expand directly out of the tapped icon while the home surface smoothly recedes.
 */
public final class FloatingIconOverlay extends View implements Choreographer.FrameCallback {
    private static final float STIFFNESS = 380f;
    private static final float DAMPING_RATIO = 0.88f;
    private static final float MAX_STEP_DT = 0.032f;
    private static final float SUB_STEP_DT = 0.002f;
    private static final long MAX_LIFETIME_MS = 380L;

    private final WeakReference<ViewGroup> hostRootRef;
    private final WeakReference<View> sourceViewRef;
    private final WeakReference<View> recessViewRef;
    private final WeakReference<View> secondaryRecessViewRef;
    private final Bitmap iconBitmap;
    private final RectF startRect;
    private final RectF targetRect;
    private final RectF currentRect = new RectF();
    private final Rect bitmapSrcRect = new Rect();
    private final RectF bitmapDstRect = new RectF();
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final float startCornerRadiusPx;
    private final float endCornerRadiusPx;
    private final Runnable onFinishCallback;

    private float position = 0f;
    private float velocity = 0f;
    private long lastFrameNanos = -1L;
    private long startTimeMs = -1L;
    private boolean finished = false;
    private boolean hidSourceView = false;

    private FloatingIconOverlay(@NonNull Context context,
                                @NonNull ViewGroup hostRoot,
                                @NonNull View sourceView,
                                @Nullable View recessView,
                                @Nullable View secondaryRecessView,
                                @Nullable Bitmap iconBitmap,
                                @ColorInt int adaptiveBgColor,
                                @NonNull RectF startRect,
                                @NonNull RectF targetRect,
                                float startCornerRadiusPx,
                                float endCornerRadiusPx,
                                @Nullable Runnable onFinishCallback) {
        super(context);
        this.hostRootRef = new WeakReference<>(hostRoot);
        this.sourceViewRef = new WeakReference<>(sourceView);
        this.recessViewRef = recessView != null ? new WeakReference<>(recessView) : null;
        this.secondaryRecessViewRef = secondaryRecessView != null ? new WeakReference<>(secondaryRecessView) : null;
        this.iconBitmap = iconBitmap;
        this.startRect = startRect;
        this.targetRect = targetRect;
        this.startCornerRadiusPx = startCornerRadiusPx;
        this.endCornerRadiusPx = endCornerRadiusPx;
        this.onFinishCallback = onFinishCallback;

        int fillColor = adaptiveBgColor != Color.TRANSPARENT ? adaptiveBgColor : Color.WHITE;
        this.cardPaint.setColor(0xFF000000 | fillColor);
        this.shadowPaint.setColor(Color.argb(38, 0, 0, 0));

        if (iconBitmap != null && !iconBitmap.isRecycled()) {
            bitmapSrcRect.set(0, 0, iconBitmap.getWidth(), iconBitmap.getHeight());
        }

        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Nullable
    public static FloatingIconOverlay launch(@NonNull View sourceView,
                                             @Nullable View recessView,
                                             @Nullable Bitmap iconBitmap,
                                             @ColorInt int adaptiveBgColor,
                                             float startCornerRadiusPx,
                                             @Nullable Runnable onFinishCallback) {
        if (!sourceView.isAttachedToWindow() || sourceView.getWidth() <= 0 || sourceView.getHeight() <= 0) {
            return null;
        }

        View candidateRoot = sourceView.getRootView();
        if (!(candidateRoot instanceof ViewGroup)) {
            return null;
        }
        ViewGroup hostRoot = (ViewGroup) candidateRoot;
        if (hostRoot.getWidth() <= 0 || hostRoot.getHeight() <= 0) {
            return null;
        }

        int[] sourceLoc = new int[2];
        int[] rootLoc = new int[2];
        sourceView.getLocationInWindow(sourceLoc);
        hostRoot.getLocationInWindow(rootLoc);

        float left = sourceLoc[0] - rootLoc[0];
        float top = sourceLoc[1] - rootLoc[1];
        float width = sourceView.getWidth() * sourceView.getScaleX();
        float height = sourceView.getHeight() * sourceView.getScaleY();
        if (width <= 0f || height <= 0f) {
            return null;
        }

        RectF start = new RectF(left, top, left + width, top + height);
        RectF target = new RectF(0f, 0f, hostRoot.getWidth(), hostRoot.getHeight());
        float density = sourceView.getResources().getDisplayMetrics().density;
        float endCorner = 28f * density;

        View secondaryRecess = null;
        if (recessView == null || recessView.getRootView() != hostRoot) {
            if (hostRoot.getChildCount() > 0) {
                secondaryRecess = hostRoot.getChildAt(0);
            }
        }

        FloatingIconOverlay overlay = new FloatingIconOverlay(
                sourceView.getContext(),
                hostRoot,
                sourceView,
                recessView,
                secondaryRecess,
                iconBitmap,
                adaptiveBgColor,
                start,
                target,
                startCornerRadiusPx,
                endCorner,
                onFinishCallback
        );

        ViewGroup.LayoutParams params = new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        );
        hostRoot.addView(overlay, params);
        overlay.start();
        return overlay;
    }

    private void start() {
        View source = sourceViewRef.get();
        if (source != null && source.getVisibility() == View.VISIBLE) {
            source.setVisibility(View.INVISIBLE);
            hidSourceView = true;
        }
        startTimeMs = System.currentTimeMillis();
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (finished) {
            return;
        }

        long nowMs = System.currentTimeMillis();
        if (startTimeMs > 0 && (nowMs - startTimeMs) >= MAX_LIFETIME_MS) {
            dismiss();
            return;
        }

        if (lastFrameNanos < 0L) {
            lastFrameNanos = frameTimeNanos;
            invalidate();
            Choreographer.getInstance().postFrameCallback(this);
            return;
        }

        float dt = (frameTimeNanos - lastFrameNanos) / 1_000_000_000f;
        lastFrameNanos = frameTimeNanos;
        dt = Math.max(0.001f, Math.min(MAX_STEP_DT, dt));

        float damping = 2f * DAMPING_RATIO * (float) Math.sqrt(STIFFNESS);
        int steps = Math.max(1, (int) Math.ceil(dt / SUB_STEP_DT));
        float subDt = dt / steps;
        for (int i = 0; i < steps; i++) {
            float accel = -STIFFNESS * (position - 1f) - damping * velocity;
            velocity += accel * subDt;
            position += velocity * subDt;
        }

        float clamped = Math.max(0f, Math.min(1f, position));
        View recessView = recessViewRef != null ? recessViewRef.get() : null;
        if (recessView != null && recessView.isAttachedToWindow()) {
            float homeScale = 1f - 0.065f * clamped;
            float homeAlpha = 1f - 0.18f * clamped;
            recessView.setScaleX(homeScale);
            recessView.setScaleY(homeScale);
            recessView.setAlpha(homeAlpha);
        }
        View secondaryRecess = secondaryRecessViewRef != null ? secondaryRecessViewRef.get() : null;
        if (secondaryRecess != null && secondaryRecess.isAttachedToWindow() && secondaryRecess != this) {
            float dialogScale = 1f - 0.045f * clamped;
            float dialogAlpha = 1f - 0.15f * clamped;
            secondaryRecess.setScaleX(dialogScale);
            secondaryRecess.setScaleY(dialogScale);
            secondaryRecess.setAlpha(dialogAlpha);
        }

        invalidate();

        if (Math.abs(1f - position) < 0.004f && Math.abs(velocity) < 0.02f) {
            dismiss();
        } else {
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        float t = Math.max(0f, Math.min(1f, position));

        // Expand slightly faster vertically after initial pop so card matches opening app silhouette
        float expandT = Math.min(1f, (float) Math.pow(t, 0.85));
        currentRect.set(
                startRect.left + (targetRect.left - startRect.left) * expandT,
                startRect.top + (targetRect.top - startRect.top) * expandT,
                startRect.right + (targetRect.right - startRect.right) * expandT,
                startRect.bottom + (targetRect.bottom - startRect.bottom) * expandT
        );

        float radius = startCornerRadiusPx + (endCornerRadiusPx - startCornerRadiusPx) * expandT;

        // Card holds solid adaptive fill while app activity window fades in, then dissolves cleanly
        float cardAlpha = t < 0.72f ? 1f : Math.max(0f, 1f - (t - 0.72f) / 0.28f);
        cardPaint.setAlpha((int) (255 * cardAlpha));

        if (t < 0.45f) {
            shadowPaint.setAlpha((int) (38 * (1f - t / 0.45f)));
            canvas.drawRoundRect(currentRect, radius, radius, shadowPaint);
        }
        canvas.drawRoundRect(currentRect, radius, radius, cardPaint);

        if (iconBitmap != null && !iconBitmap.isRecycled()) {
            float iconAlpha = t < 0.18f ? 1f : Math.max(0f, 1f - (t - 0.18f) / 0.34f);
            if (iconAlpha > 0.01f) {
                float iconSize = Math.min(startRect.width(), startRect.height()) * (1f + 0.35f * t);
                float cx = currentRect.centerX();
                float cy = currentRect.centerY();
                bitmapDstRect.set(
                        cx - iconSize * 0.5f,
                        cy - iconSize * 0.5f,
                        cx + iconSize * 0.5f,
                        cy + iconSize * 0.5f
                );
                iconPaint.setAlpha((int) (255 * iconAlpha));
                canvas.drawBitmap(iconBitmap, bitmapSrcRect, bitmapDstRect, iconPaint);
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        restoreSourceVisibility();
        Choreographer.getInstance().removeFrameCallback(this);
        finished = true;
        super.onDetachedFromWindow();
    }

    public void dismiss() {
        if (finished) {
            return;
        }
        finished = true;
        Choreographer.getInstance().removeFrameCallback(this);
        restoreSourceVisibility();

        ViewGroup hostRoot = hostRootRef.get();
        if (hostRoot != null) {
            hostRoot.removeView(this);
        }
        if (onFinishCallback != null) {
            onFinishCallback.run();
        }
    }

    private void restoreSourceVisibility() {
        if (hidSourceView) {
            hidSourceView = false;
            View source = sourceViewRef.get();
            if (source != null) {
                source.setVisibility(View.VISIBLE);
            }
        }
        View secondaryRecess = secondaryRecessViewRef != null ? secondaryRecessViewRef.get() : null;
        if (secondaryRecess != null && secondaryRecess.isAttachedToWindow()
                && (secondaryRecess.getScaleX() != 1f || secondaryRecess.getAlpha() < 1f)) {
            secondaryRecess.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(180L)
                    .start();
        }
    }
}
