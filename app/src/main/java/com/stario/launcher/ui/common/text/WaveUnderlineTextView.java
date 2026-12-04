package com.stario.launcher.ui.common.text;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.Gravity;

import androidx.appcompat.widget.AppCompatTextView;

import com.stario.launcher.R;

public class WaveUnderlineTextView extends AppCompatTextView {

    private static final int WAVE_STROKE_LENGTH_PIXELS = 6;
    private static final int WAVE_AMPLITUDE_PIXELS = 8;
    private static final int WAVE_LENGTH_PIXELS = 80;
    private static final int BOTTOM_OFFSET = 10;
    private static final int WAVE_STEP_PIXELS = 4;
    private static final int STATIC_ALPHA = 135;

    private int waveColor;
    private Paint paint;
    private Path path;

    private String cachedText;
    private int cachedWidth = -1;
    private int cachedHeight = -1;
    private int cachedGravity = -1;

    public WaveUnderlineTextView(Context context) {
        super(context);

        init(null);
    }

    public WaveUnderlineTextView(Context context, AttributeSet attrs) {
        super(context, attrs);

        init(attrs);
    }

    public WaveUnderlineTextView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        init(attrs);
    }

    private void init(AttributeSet attrs) {
        this.path = new Path();
        this.paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(WAVE_STROKE_LENGTH_PIXELS);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);

        waveColor = Color.WHITE;
        if (attrs != null) {
            //noinspection resource
            TypedArray a = getContext().obtainStyledAttributes(attrs,
                    R.styleable.WaveUnderlineTextView);

            try {
                waveColor = a.getColor(R.styleable.WaveUnderlineTextView_waveColor, Color.WHITE);
            } finally {
                a.recycle();
            }
        }

        paint.setColor(Color.argb(STATIC_ALPHA,
                Color.red(waveColor), Color.green(waveColor), Color.blue(waveColor)));
    }

    private void rebuildWavePathIfNeeded(String text) {
        int width = getWidth();
        int height = getHeight();
        int gravity = getGravity();

        if (width == cachedWidth && height == cachedHeight && gravity == cachedGravity
                && text.equals(cachedText)) {
            return;
        }

        cachedWidth = width;
        cachedHeight = height;
        cachedGravity = gravity;
        cachedText = text;

        path.reset();
        if (text.isEmpty() || width <= 0 || height <= 0) {
            return;
        }

        float textWidth = getPaint().measureText(text);
        float xStart;
        if ((gravity & Gravity.LEFT) == Gravity.LEFT ||
                (gravity & Gravity.START) == Gravity.START) {
            xStart = getPaddingLeft();
        } else if ((gravity & Gravity.RIGHT) == Gravity.RIGHT ||
                (gravity & Gravity.END) == Gravity.END) {
            xStart = width - getPaddingRight() - textWidth;
        } else if ((gravity & Gravity.CENTER_HORIZONTAL) == Gravity.CENTER_HORIZONTAL) {
            xStart = (width - textWidth) / 2f;
        } else {
            xStart = getPaddingLeft();
        }

        float xEnd = xStart + textWidth;
        float y = height - getPaddingBottom() + BOTTOM_OFFSET;

        if (xStart >= xEnd) {
            float angle = (xStart / WAVE_LENGTH_PIXELS) * (float) (2 * Math.PI);
            float yOffset = (float) Math.sin(angle) * WAVE_AMPLITUDE_PIXELS;
            path.moveTo(xStart, y + yOffset);
            path.lineTo(xStart + 1, y + yOffset);
            return;
        }

        boolean started = false;
        for (float currentX = xStart; currentX <= xEnd; currentX += WAVE_STEP_PIXELS) {
            float clampedX = Math.min(currentX, xEnd);
            float angle = (clampedX / WAVE_LENGTH_PIXELS) * (float) (2 * Math.PI);
            float yOffset = (float) Math.sin(angle) * WAVE_AMPLITUDE_PIXELS;

            if (!started) {
                path.moveTo(clampedX, y + yOffset);
                started = true;
            } else {
                path.lineTo(clampedX, y + yOffset);
            }
        }
        float endAngle = (xEnd / WAVE_LENGTH_PIXELS) * (float) (2 * Math.PI);
        path.lineTo(xEnd, y + (float) Math.sin(endAngle) * WAVE_AMPLITUDE_PIXELS);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        String text = getText().toString();
        if (text.isEmpty()) {
            return;
        }

        rebuildWavePathIfNeeded(text);
        canvas.drawPath(path, paint);
    }

    public void setWaveColor(int newColor) {
        waveColor = newColor;
        paint.setColor(Color.argb(STATIC_ALPHA,
                Color.red(waveColor), Color.green(waveColor), Color.blue(waveColor)));

        invalidate();
    }
}
