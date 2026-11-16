package com.nexoriego.iot.ui.views;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.color.MaterialColors;
import com.nexoriego.iot.R;

/**
 * Gauge radial custom integrado con tokens de color Material Design 3 (Dynamic Color compatible).
 */
public class MoistureArcGaugeView extends View {

    private static final float START_ANGLE = 150f;
    private static final float SWEEP_ANGLE = 240f;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcBounds = new RectF();

    private float animatedPct = 0f;
    private int targetPct = 0;
    private int thresholdPct = 40;
    private ValueAnimator animator;

    public MoistureArcGaugeView(Context context) {
        super(context);
        init(context);
    }

    public MoistureArcGaugeView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public MoistureArcGaugeView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(@NonNull Context ctx) {
        float density = getResources().getDisplayMetrics().density;
        float scaled = getResources().getDisplayMetrics().scaledDensity;

        int trackColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHighest,
                ContextCompat.getColor(ctx, R.color.md_theme_surfaceContainerHighest));
        int primaryColor = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary,
                ContextCompat.getColor(ctx, R.color.md_theme_primary));
        int onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface,
                ContextCompat.getColor(ctx, R.color.md_theme_onSurface));
        int onSurfaceVar = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant,
                ContextCompat.getColor(ctx, R.color.md_theme_onSurfaceVariant));

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setStrokeWidth(12f * density);
        trackPaint.setColor(trackColor);

        progressPaint.setStyle(Paint.Style.STROKE);
        progressPaint.setStrokeCap(Paint.Cap.ROUND);
        progressPaint.setStrokeWidth(12f * density);
        progressPaint.setColor(primaryColor);

        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setStrokeCap(Paint.Cap.ROUND);
        tickPaint.setStrokeWidth(2.5f * density);
        tickPaint.setColor(onSurfaceVar);

        valuePaint.setTextAlign(Paint.Align.CENTER);
        valuePaint.setTextSize(26f * scaled);
        valuePaint.setFakeBoldText(true);
        valuePaint.setColor(onSurface);

        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setTextSize(11f * scaled);
        labelPaint.setColor(onSurfaceVar);
    }

    public void setMoisture(int pct, int criticalThresholdPct) {
        int clampedPct = Math.max(0, Math.min(100, pct));
        this.thresholdPct = Math.max(10, Math.min(90, criticalThresholdPct));

        if (clampedPct == targetPct && animator == null) {
            updateArcColor();
            invalidate();
            return;
        }
        targetPct = clampedPct;
        updateArcColor();

        if (animator != null) {
            animator.cancel();
        }
        animator = ValueAnimator.ofFloat(animatedPct, clampedPct);
        animator.setDuration(420L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            animatedPct = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    private void updateArcColor() {
        int color;
        if (targetPct < thresholdPct) {
            color = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorError,
                    ContextCompat.getColor(getContext(), R.color.md_theme_error));
        } else if (targetPct < thresholdPct + 10) {
            color = ContextCompat.getColor(getContext(), R.color.state_monitoreo_fg);
        } else {
            color = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary,
                    ContextCompat.getColor(getContext(), R.color.md_theme_primary));
        }
        progressPaint.setColor(color);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float pad = trackPaint.getStrokeWidth() / 2f + (8f * getResources().getDisplayMetrics().density);
        float size = Math.min(w, h) - 2f * pad;
        float left = (w - size) / 2f;
        float top = (h - size) / 2f;
        arcBounds.set(left, top, left + size, top + size);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (arcBounds.width() <= 0f) return;

        canvas.drawArc(arcBounds, START_ANGLE, SWEEP_ANGLE, false, trackPaint);

        float activeSweep = SWEEP_ANGLE * (Math.max(0f, Math.min(100f, animatedPct)) / 100f);
        if (activeSweep > 0.5f) {
            canvas.drawArc(arcBounds, START_ANGLE, activeSweep, false, progressPaint);
        }

        double rad = Math.toRadians(START_ANGLE + SWEEP_ANGLE * (thresholdPct / 100f));
        float cx = arcBounds.centerX();
        float cy = arcBounds.centerY();
        float radius = arcBounds.width() / 2f;
        float halfStroke = trackPaint.getStrokeWidth() * 0.72f;
        float x1 = (float) (cx + (radius - halfStroke) * Math.cos(rad));
        float y1 = (float) (cy + (radius - halfStroke) * Math.sin(rad));
        float x2 = (float) (cx + (radius + halfStroke) * Math.cos(rad));
        float y2 = (float) (cy + (radius + halfStroke) * Math.sin(rad));
        canvas.drawLine(x1, y1, x2, y2, tickPaint);

        float centerY = cy + (valuePaint.getTextSize() * 0.25f);
        canvas.drawText(Math.round(animatedPct) + "%", cx, centerY, valuePaint);
        canvas.drawText("HUMEDAD", cx, centerY + labelPaint.getTextSize() * 1.45f, labelPaint);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        super.onDetachedFromWindow();
    }
}
