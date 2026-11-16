package com.nexoriego.iot.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;

import androidx.annotation.ColorRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.nexoriego.iot.R;
import com.nexoriego.iot.core.IoTRepository;
import com.nexoriego.iot.core.MqttContract;
import com.nexoriego.iot.databinding.ActivityLightOverrideBinding;

/**
 * Delegacion sensorial Material Design 3 con TopAppBar, LinearProgressIndicator,
 * filtro EMA + deadband MQTT y simulador manual integrado.
 */
public class LightOverrideActivity extends AppCompatActivity implements SensorEventListener {

    private static final long MIN_PUBLISH_INTERVAL_MS = 900L;
    private static final long MAX_SILENT_INTERVAL_MS = 2500L;
    private static final int DEADBAND_LUX = 15;
    private static final int AGRONOMIC_THRESHOLD_LUX = 715;
    private static final float EMA_ALPHA = 0.28f;

    private ActivityLightOverrideBinding binding;
    private IoTRepository repository;
    private SensorManager sensorManager;
    private Sensor lightSensor;

    private float smoothedLux = -1f;
    private int lastSentLux = -999;
    private long lastPublishTimestamp = 0L;
    private boolean manualMode = false;
    private boolean wasAboveThreshold = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        binding = ActivityLightOverrideBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        applySystemInsets();
        binding.topAppBarLight.setNavigationOnClickListener(v -> finish());

        repository = IoTRepository.getInstance();
        repository.init(getApplicationContext());
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
        }

        if (lightSensor == null) {
            manualMode = true;
            binding.switchModoManual.setChecked(true);
            binding.switchModoManual.setEnabled(false);
            binding.sliderLuxManual.setEnabled(true);
            binding.chipEstadoTransmision.setText("Sin sensor fisico: usando simulador manual MQTT.");
            updateAndPublishLux(Math.round(binding.sliderLuxManual.getValue()), true);
        }

        binding.switchModoManual.setOnCheckedChangeListener((buttonView, isChecked) -> {
            manualMode = isChecked;
            binding.sliderLuxManual.setEnabled(isChecked);
            if (isChecked) {
                binding.chipEstadoTransmision.setText("Simulador manual activo -> enviando valor al ESP32.");
                updateAndPublishLux(Math.round(binding.sliderLuxManual.getValue()), true);
            } else {
                smoothedLux = -1f;
                binding.chipEstadoTransmision.setText("Transmitiendo lectura fisica (EMA + Deadband) al ESP32...");
            }
        });

        binding.sliderLuxManual.addOnChangeListener((slider, value, fromUser) -> {
            if (manualMode) {
                updateAndPublishLux(Math.round(value), fromUser);
            }
        });

        binding.btnRestaurarYVolver.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
            finish();
        });
    }

    private void applySystemInsets() {
        boolean isNight = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), binding.getRoot());
        if (controller != null) {
            controller.setAppearanceLightStatusBars(!isNight);
            controller.setAppearanceLightNavigationBars(!isNight);
        }
        styleStatusChip(R.color.state_absorcion_bg, R.color.state_absorcion_fg);

        final int padL = binding.lightRootContainer.getPaddingLeft();
        final int padT = binding.lightRootContainer.getPaddingTop();
        final int padR = binding.lightRootContainer.getPaddingRight();
        final int padB = binding.lightRootContainer.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(binding.lightRootScroll, (v, insets) -> {
            Insets sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            binding.lightRootContainer.setPadding(
                    padL + sysBars.left,
                    padT,
                    padR + sysBars.right,
                    padB + sysBars.bottom
            );
            return insets;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        repository.connectIfNeeded();
        if (sensorManager != null && lightSensor != null) {
            sensorManager.registerListener(this, lightSensor, SensorManager.SENSOR_DELAY_UI);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        repository.sendCommand(MqttContract.CMD_LUZ_LOCAL);
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (manualMode) return;

        float raw = event.values[0];
        smoothedLux = (smoothedLux < 0f) ? raw : (EMA_ALPHA * raw + (1f - EMA_ALPHA) * smoothedLux);
        int lux = Math.round(smoothedLux);
        updateAndPublishLux(lux, false);
    }

    private void updateAndPublishLux(int lux, boolean forceImmediate) {
        binding.txtLuxActual.setText(lux + " lx");
        binding.progressLux.setProgress(Math.min(lux, 1500), true);

        boolean aboveThreshold = lux > AGRONOMIC_THRESHOLD_LUX;
        if (aboveThreshold != wasAboveThreshold) {
            wasAboveThreshold = aboveThreshold;
            binding.txtLuxActual.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        if (aboveThreshold) {
            styleStatusChip(R.color.state_monitoreo_bg, R.color.state_monitoreo_fg);
            binding.progressLux.setIndicatorColor(ContextCompat.getColor(this, R.color.state_monitoreo_fg));
        } else {
            styleStatusChip(R.color.state_absorcion_bg, R.color.state_absorcion_fg);
            binding.progressLux.setIndicatorColor(ContextCompat.getColor(this, R.color.emerald_primary));
        }

        long now = System.currentTimeMillis();
        long elapsed = now - lastPublishTimestamp;
        boolean changedEnough = Math.abs(lux - lastSentLux) >= DEADBAND_LUX;

        if (forceImmediate || (elapsed >= MIN_PUBLISH_INTERVAL_MS && changedEnough) || elapsed >= MAX_SILENT_INTERVAL_MS) {
            lastPublishTimestamp = now;
            lastSentLux = lux;
            repository.sendCommand(MqttContract.PREFIX_LUZ + lux);
        }
    }

    private void styleStatusChip(@ColorRes int bgRes, @ColorRes int fgRes) {
        binding.chipEstadoTransmision.setChipBackgroundColor(
                ColorStateList.valueOf(ContextCompat.getColor(this, bgRes))
        );
        binding.chipEstadoTransmision.setTextColor(ContextCompat.getColor(this, fgRes));
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }
}
