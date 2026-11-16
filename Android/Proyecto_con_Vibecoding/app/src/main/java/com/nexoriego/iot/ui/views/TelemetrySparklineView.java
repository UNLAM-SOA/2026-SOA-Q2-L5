package com.nexoriego.iot.ui.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.color.MaterialColors;
import com.nexoriego.iot.R;
import com.nexoriego.iot.model.TelemetrySample;

import java.util.ArrayList;
import java.util.List;

/**
 * Sparkline doble serie (Humedad % + Temperatura °C) integrado con tokens M3 y Dynamic Color.
 */
public class TelemetrySparklineView extends View {

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thresholdPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint humLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint humFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tempLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emptyTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path humPath = new Path();
    private final Path humFillPath = new Path();
    private final Path tempPath = new Path();

    private final List<TelemetrySample> samples = new ArrayList<>();
    private int thresholdPct = 40;
    private int primaryColor;
    private float lastHumX = -1f;
    private float lastHumY = -1f;

    public TelemetrySparklineView(Context context) {
        super(context);
        init(context);
    }

    public TelemetrySparklineView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public TelemetrySparklineView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(@NonNull Context ctx) {
        float density = getResources().getDisplayMetrics().density;
        float scaled = getResources().getDisplayMetrics().scaledDensity;

        int outlineColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutlineVariant,
                ContextCompat.getColor(ctx, R.color.md_theme_outlineVariant));
        int errorColor = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorError,
                ContextCompat.getColor(ctx, R.color.md_theme_error));
        primaryColor = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary,
                ContextCompat.getColor(ctx, R.color.md_theme_primary));
        int onSurfaceVar = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant,
                ContextCompat.getColor(ctx, R.color.md_theme_onSurfaceVariant));

        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1f * density);
        gridPaint.setColor(outlineColor);

        thresholdPaint.setStyle(Paint.Style.STROKE);
        thresholdPaint.setStrokeWidth(1.3f * density);
        thresholdPaint.setPathEffect(new DashPathEffect(new float[]{6f * density, 5f * density}, 0f));
        thresholdPaint.setColor(errorColor);
        thresholdPaint.setAlpha(155);

        humLinePaint.setStyle(Paint.Style.STROKE);
        humLinePaint.setStrokeWidth(2.6f * density);
        humLinePaint.setStrokeCap(Paint.Cap.ROUND);
        humLinePaint.setStrokeJoin(Paint.Join.ROUND);
        humLinePaint.setColor(primaryColor);

        humFillPaint.setStyle(Paint.Style.FILL);

        tempLinePaint.setStyle(Paint.Style.STROKE);
        tempLinePaint.setStrokeWidth(2f * density);
        tempLinePaint.setStrokeCap(Paint.Cap.ROUND);
        tempLinePaint.setStrokeJoin(Paint.Join.ROUND);
        tempLinePaint.setColor(ContextCompat.getColor(ctx, R.color.temp_accent));

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(primaryColor);

        emptyTextPaint.setTextAlign(Paint.Align.CENTER);
        emptyTextPaint.setTextSize(12f * scaled);
        emptyTextPaint.setColor(onSurfaceVar);
    }

    public void setData(@Nullable List<TelemetrySample> newSamples, int criticalThresholdPct) {
        samples.clear();
        if (newSamples != null) {
            samples.addAll(newSamples);
        }
        this.thresholdPct = Math.max(10, Math.min(90, criticalThresholdPct));
        rebuildPaths(getWidth(), getHeight());
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            int topAlpha = (primaryColor & 0x00FFFFFF) | 0x44000000;
            int botAlpha = (primaryColor & 0x00FFFFFF);
            humFillPaint.setShader(new LinearGradient(0f, 0f, 0f, h, topAlpha, botAlpha, Shader.TileMode.CLAMP));
            rebuildPaths(w, h);
        }
    }

    private void rebuildPaths(int w, int h) {
        humPath.reset();
        humFillPath.reset();
        tempPath.reset();
        lastHumX = -1f;
        lastHumY = -1f;

        if (w <= 0 || h <= 0 || samples.isEmpty()) {
            return;
        }

        float padX = 8f * getResources().getDisplayMetrics().density;
        float padY = 10f * getResources().getDisplayMetrics().density;
        float chartW = Math.max(1f, w - 2f * padX);
        float chartH = Math.max(1f, h - 2f * padY);

        int count = samples.size();
        for (int i = 0; i < count; i++) {
            TelemetrySample s = samples.get(i);
            float x = count == 1 ? padX + chartW / 2f : padX + (chartW * i) / (count - 1);
            float humNorm = Math.max(0f, Math.min(100f, s.humedadPct)) / 100f;
            float tempNorm = Math.max(0f, Math.min(50f, (float) s.temperaturaC)) / 50f;

            float hy = padY + chartH * (1f - humNorm);
            float ty = padY + chartH * (1f - tempNorm);

            if (i == 0) {
                humPath.moveTo(x, hy);
                humFillPath.moveTo(x, padY + chartH);
                humFillPath.lineTo(x, hy);
                tempPath.moveTo(x, ty);
            } else {
                humPath.lineTo(x, hy);
                humFillPath.lineTo(x, hy);
                tempPath.lineTo(x, ty);
            }
            if (i == count - 1) {
                lastHumX = x;
                lastHumY = hy;
                humFillPath.lineTo(x, padY + chartH);
                humFillPath.close();
            }
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float padX = 8f * getResources().getDisplayMetrics().density;
        float padY = 10f * getResources().getDisplayMetrics().density;
        float chartH = Math.max(1f, h - 2f * padY);

        canvas.drawLine(padX, padY, w - padX, padY, gridPaint);
        canvas.drawLine(padX, padY + chartH * 0.5f, w - padX, padY + chartH * 0.5f, gridPaint);
        canvas.drawLine(padX, padY + chartH, w - padX, padY + chartH, gridPaint);

        float threshY = padY + chartH * (1f - (thresholdPct / 100f));
        canvas.drawLine(padX, threshY, w - padX, threshY, thresholdPaint);

        if (samples.isEmpty()) {
            canvas.drawText("Esperando muestras de telemetria...", w / 2f, h / 2f + 4f, emptyTextPaint);
            return;
        }

        if (samples.size() > 1) {
            canvas.drawPath(humFillPath, humFillPaint);
            canvas.drawPath(tempPath, tempLinePaint);
            canvas.drawPath(humPath, humLinePaint);
        }
        if (lastHumX >= 0f && lastHumY >= 0f) {
            canvas.drawCircle(lastHumX, lastHumY, 4.5f * getResources().getDisplayMetrics().density, dotPaint);
        }
    }
}
