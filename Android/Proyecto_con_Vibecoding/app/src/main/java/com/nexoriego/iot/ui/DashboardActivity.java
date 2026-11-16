package com.nexoriego.iot.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.transition.TransitionManager;
import android.view.HapticFeedbackConstants;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.ColorInt;
import androidx.annotation.ColorRes;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.MenuItemCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.chip.Chip;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.slider.Slider;
import com.nexoriego.iot.R;
import com.nexoriego.iot.core.IoTRepository;
import com.nexoriego.iot.databinding.ActivityDashboardBinding;
import com.nexoriego.iot.model.EdgeAlert;
import com.nexoriego.iot.model.EdgeStats;
import com.nexoriego.iot.model.TelemetryState;

import java.util.Locale;

/**
 * Dashboard principal Material Design 3: TopAppBar con liftOnScroll, Chips M3,
 * LinearProgressIndicator, Surface Containers tonales y Dynamic Color compatible.
 */
public class DashboardActivity extends AppCompatActivity {

    private static final long UI_TICK_MS = 250L;

    private ActivityDashboardBinding binding;
    private DashboardViewModel viewModel;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private TelemetryState latestState;
    private boolean consoleExpanded = false;
    private boolean sliderDragging = false;
    private boolean thresholdInitialized = false;

    private final ActivityResultLauncher<String> notificationPermLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (!granted) {
                    Toast.makeText(this, "Alertas del sistema desactivadas (se mostraran en pantalla).", Toast.LENGTH_SHORT).show();
                }
            });

    private final Runnable uiTicker = new Runnable() {
        @Override
        public void run() {
            updateLiveTimings();
            mainHandler.postDelayed(this, UI_TICK_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);

        binding = ActivityDashboardBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        applySystemInsets();
        setupToolbar();

        viewModel = new ViewModelProvider(this).get(DashboardViewModel.class);
        setupObservers();
        setupListeners();
        requestNotificationPermissionIfNeeded();
    }

    private void setupToolbar() {
        int iconTint = MaterialColors.getColor(binding.topAppBar,
                com.google.android.material.R.attr.colorOnSurfaceVariant,
                ContextCompat.getColor(this, R.color.md_theme_onSurfaceVariant));
        for (int i = 0; i < binding.topAppBar.getMenu().size(); i++) {
            MenuItem item = binding.topAppBar.getMenu().getItem(i);
            MenuItemCompat.setIconTintList(item, ColorStateList.valueOf(iconTint));
        }

        binding.topAppBar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_sync_edge) {
                binding.topAppBar.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                viewModel.refreshEdge();
                Toast.makeText(this, "Sincronizando MQTT y Edge-Cloud...", Toast.LENGTH_SHORT).show();
                return true;
            } else if (id == R.id.action_config_edge) {
                showEdgeConfigDialog();
                return true;
            }
            return false;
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

        final int basePadLeft = binding.rootContainer.getPaddingLeft();
        final int basePadTop = binding.rootContainer.getPaddingTop();
        final int basePadRight = binding.rootContainer.getPaddingRight();
        final int basePadBottom = binding.rootContainer.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootScroll, (v, insets) -> {
            Insets sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            binding.rootContainer.setPadding(
                    basePadLeft + sysBars.left,
                    basePadTop,
                    basePadRight + sysBars.right,
                    basePadBottom + sysBars.bottom
            );
            return insets;
        });
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        viewModel.onResumeDashboard();
        mainHandler.removeCallbacks(uiTicker);
        mainHandler.post(uiTicker);
    }

    @Override
    protected void onPause() {
        mainHandler.removeCallbacks(uiTicker);
        super.onPause();
    }

    private void setupObservers() {
        viewModel.getConnectionStatus().observe(this, this::renderConnectionChip);
        viewModel.getNodePresence().observe(this, this::renderNodePresence);
        viewModel.getEdgeReachable().observe(this, this::renderEdgeChip);
        viewModel.getTelemetry().observe(this, this::renderTelemetry);
        viewModel.getHistorySamples().observe(this, samples -> {
            int crit = latestState != null ? latestState.umbralHumCrit : Math.round(binding.sliderUmbralHum.getValue());
            binding.sparklineView.setData(samples, crit);
        });
        viewModel.getEdgeStats().observe(this, this::renderEdgeStats);
        viewModel.getActiveAlert().observe(this, this::renderAlertBanner);
        viewModel.getStaleTelemetry().observe(this, stale -> updateLiveTimings());
    }

    private void renderConnectionChip(IoTRepository.ConnectionStatus status) {
        if (status == null) return;
        switch (status) {
            case CONNECTED:
                styleChipRes(binding.chipConexion, "MQTT Online", R.color.state_absorcion_bg, R.color.state_absorcion_fg);
                break;
            case CONNECTING:
            case RECONNECTING:
                styleChipRes(binding.chipConexion, "Reconectando...", R.color.state_monitoreo_bg, R.color.state_monitoreo_fg);
                break;
            case OFFLINE_NETWORK:
                styleChipRes(binding.chipConexion, "Sin Red", R.color.state_alerta_bg, R.color.state_alerta_fg);
                break;
            default:
                styleChipRes(binding.chipConexion, "Desconectado", R.color.state_alerta_bg, R.color.state_alerta_fg);
                break;
        }
    }

    private void renderNodePresence(IoTRepository.NodePresence presence) {
        if (presence == null) return;
        switch (presence) {
            case ONLINE:
                styleChipRes(binding.chipEsp32, "ESP32: Online", R.color.state_absorcion_bg, R.color.state_absorcion_fg);
                break;
            case OFFLINE:
                styleChipRes(binding.chipEsp32, "ESP32: Offline", R.color.state_alerta_bg, R.color.state_alerta_fg);
                break;
            default:
                styleChipTheme(binding.chipEsp32, "ESP32: --",
                        com.google.android.material.R.attr.colorSurfaceContainerHigh,
                        com.google.android.material.R.attr.colorOnSurfaceVariant);
                break;
        }
    }

    private void renderEdgeChip(Boolean reachable) {
        if (Boolean.TRUE.equals(reachable)) {
            styleChipTheme(binding.chipEdge, "Edge: Conectado",
                    com.google.android.material.R.attr.colorPrimaryContainer,
                    com.google.android.material.R.attr.colorOnPrimaryContainer);
        } else {
            styleChipTheme(binding.chipEdge, "Edge: Local",
                    com.google.android.material.R.attr.colorSurfaceContainerHigh,
                    com.google.android.material.R.attr.colorOnSurfaceVariant);
        }
    }

    private void renderEdgeStats(EdgeStats stats) {
        if (stats == null || stats.count <= 0) {
            return;
        }
        binding.txtEdgeStats.setText(String.format(
                Locale.US,
                "Edge (%d muestras): Prom %.0f%% | Min %d%% | Max %d%% | Tmax %.1f°C",
                stats.count, stats.avgHumedad, stats.minHumedad, stats.maxHumedad, stats.maxTemperatura
        ));
    }

    private void renderAlertBanner(EdgeAlert alert) {
        TransitionManager.beginDelayedTransition(binding.rootContainer);
        if (alert == null) {
            binding.cardAlertaEdge.setVisibility(View.GONE);
            return;
        }
        binding.cardAlertaEdge.setVisibility(View.VISIBLE);
        binding.txtAlertaTitulo.setText(alert.code + " (" + alert.severity.toUpperCase(Locale.US) + ")");
        binding.txtAlertaMensaje.setText(alert.message);
    }

    private void renderTelemetry(TelemetryState state) {
        if (state == null) return;
        this.latestState = state;

        TransitionManager.beginDelayedTransition(binding.rootContainer);

        binding.txtEstadoFsm.setText(state.estado);
        binding.txtMotivoTrazabilidad.setText("Ultimo evento: " + state.motivo);

        int surfaceLowest = MaterialColors.getColor(binding.chipBomba,
                com.google.android.material.R.attr.colorSurfaceContainerLowest,
                ContextCompat.getColor(this, R.color.md_theme_surfaceContainerLowest));
        int onSurfaceVar = MaterialColors.getColor(binding.chipBomba,
                com.google.android.material.R.attr.colorOnSurfaceVariant,
                ContextCompat.getColor(this, R.color.md_theme_onSurfaceVariant));
        styleChipColors(
                binding.chipBomba,
                state.bombaActiva ? "Bomba: ACTIVA" : "Bomba: OFF",
                surfaceLowest,
                state.bombaActiva ? ContextCompat.getColor(this, R.color.state_riego_fg) : onSurfaceVar
        );

        int remainingCycles = Math.max(0, state.maxRegadas - state.regadas);
        binding.txtCiclosTanque.setText(String.format(
                Locale.US,
                "Tanque: %d/%d ciclos usados (%d disponibles)",
                state.regadas, state.maxRegadas, remainingCycles
        ));
        int tankPct = Math.round((remainingCycles * 100f) / Math.max(1, state.maxRegadas));
        binding.progressTanque.setProgress(tankPct, true);

        binding.gaugeHumedad.setMoisture(state.humedadPct, state.umbralHumCrit);
        binding.txtTemperatura.setText(String.format(Locale.US, "%.1f °C", state.temperaturaC));
        binding.txtLuzActiva.setText(state.luzActiva + ("ANDROID".equalsIgnoreCase(state.fuenteLuz) ? " lx" : " adc"));

        boolean androidLight = "ANDROID".equalsIgnoreCase(state.fuenteLuz);
        if (androidLight) {
            styleChipTheme(binding.chipFuenteLuz, "ANDROID",
                    com.google.android.material.R.attr.colorTertiaryContainer,
                    com.google.android.material.R.attr.colorOnTertiaryContainer);
        } else {
            styleChipTheme(binding.chipFuenteLuz, "ESP32",
                    com.google.android.material.R.attr.colorSurfaceContainerHigh,
                    com.google.android.material.R.attr.colorOnSurfaceVariant);
        }

        String rssiText = state.rssiDbm != 0 ? (state.rssiDbm + " dBm") : "--";
        binding.txtRssiUptime.setText(String.format(Locale.US, "RSSI %s | Up %ds", rssiText, state.uptimeSeg));
        binding.txtRawJson.setText(state.rawJson);

        if (!sliderDragging && (!thresholdInitialized || state.umbralHumCrit != Math.round(binding.sliderUmbralHum.getValue()))) {
            int clamped = Math.max(20, Math.min(70, (state.umbralHumCrit / 5) * 5));
            binding.sliderUmbralHum.setValue(clamped);
            binding.txtUmbralLabel.setText("Umbral critico riego automatico: " + clamped + "%");
            thresholdInitialized = true;
        }

        boolean watering = state.isWatering();
        boolean tankEmpty = state.isTankEmpty();
        binding.btnRegar.setVisibility(watering ? View.GONE : View.VISIBLE);
        binding.btnRegar.setEnabled(!tankEmpty && !state.isAbsorbing());
        binding.btnParar.setVisibility(watering ? View.VISIBLE : View.GONE);
        binding.btnReset.setEnabled(tankEmpty);

        applyStateCardStyle(state);
        updateLiveTimings();
    }

    private void updateLiveTimings() {
        if (latestState == null) {
            binding.topAppBar.setSubtitle("Esperando telemetria MQTT...");
            binding.layoutFaseCountdown.setVisibility(View.GONE);
            return;
        }
        long nowElapsed = SystemClock.elapsedRealtime();
        long ageSec = Math.max(0L, (nowElapsed - latestState.receivedAtElapsedMs) / 1000L);
        if (ageSec >= 30L) {
            binding.topAppBar.setSubtitle("Ultima muestra hace " + ageSec + "s (sin paquetes nuevos)");
        } else {
            binding.topAppBar.setSubtitle("Actualizado hace " + ageSec + "s · seq #" + latestState.seq);
        }

        long remainingMs = latestState.computeRemainingPhaseMs(nowElapsed);
        if ((latestState.isWatering() || latestState.isAbsorbing()) && latestState.faseTotalMs > 0) {
            binding.layoutFaseCountdown.setVisibility(View.VISIBLE);
            String faseNombre = latestState.isWatering() ? "Riego activo" : "Absorcion en suelo";
            binding.txtFaseCountdown.setText(String.format(
                    Locale.US,
                    "%s: %.1fs restantes",
                    faseNombre, remainingMs / 1000.0
            ));
            int pct = (int) Math.round((remainingMs * 100.0) / latestState.faseTotalMs);
            binding.progressFaseCountdown.setProgress(Math.max(0, Math.min(100, pct)));
        } else {
            binding.layoutFaseCountdown.setVisibility(View.GONE);
        }
    }

    private void applyStateCardStyle(@NonNull TelemetryState state) {
        int bgColor;
        int fgColor;
        if (state.isWatering()) {
            bgColor = ContextCompat.getColor(this, R.color.state_riego_bg);
            fgColor = ContextCompat.getColor(this, R.color.state_riego_fg);
        } else if (state.isAbsorbing()) {
            bgColor = ContextCompat.getColor(this, R.color.state_absorcion_bg);
            fgColor = ContextCompat.getColor(this, R.color.state_absorcion_fg);
        } else if (state.isTankEmpty()) {
            bgColor = ContextCompat.getColor(this, R.color.state_alerta_bg);
            fgColor = ContextCompat.getColor(this, R.color.state_alerta_fg);
        } else {
            bgColor = ContextCompat.getColor(this, R.color.state_monitoreo_bg);
            fgColor = ContextCompat.getColor(this, R.color.state_monitoreo_fg);
        }
        binding.cardEstadoFsm.setCardBackgroundColor(bgColor);
        binding.txtEstadoFsm.setTextColor(fgColor);
        binding.progressFaseCountdown.setIndicatorColor(fgColor);
        binding.progressTanque.setIndicatorColor(fgColor);

        int surfaceLowest = MaterialColors.getColor(binding.cardEstadoFsm,
                com.google.android.material.R.attr.colorSurfaceContainerLowest,
                ContextCompat.getColor(this, R.color.md_theme_surfaceContainerLowest));
        int onSurfaceVar = MaterialColors.getColor(binding.cardEstadoFsm,
                com.google.android.material.R.attr.colorOnSurfaceVariant,
                ContextCompat.getColor(this, R.color.md_theme_onSurfaceVariant));

        styleChipColors(binding.chipStepMonitoreo, "Monit.",
                state.isMonitoring() ? fgColor : surfaceLowest,
                state.isMonitoring() ? surfaceLowest : onSurfaceVar);
        styleChipColors(binding.chipStepRiego, "Riego",
                state.isWatering() ? fgColor : surfaceLowest,
                state.isWatering() ? surfaceLowest : onSurfaceVar);
        styleChipColors(binding.chipStepAbsorcion, "Absor.",
                state.isAbsorbing() ? fgColor : surfaceLowest,
                state.isAbsorbing() ? surfaceLowest : onSurfaceVar);
        styleChipColors(binding.chipStepAlerta, "Tanque",
                state.isTankEmpty() ? fgColor : surfaceLowest,
                state.isTankEmpty() ? surfaceLowest : onSurfaceVar);
    }

    private void styleChipRes(@NonNull Chip chip, @NonNull String text, @ColorRes int bgRes, @ColorRes int fgRes) {
        styleChipColors(chip, text, ContextCompat.getColor(this, bgRes), ContextCompat.getColor(this, fgRes));
    }

    private void styleChipTheme(@NonNull Chip chip, @NonNull String text, int bgAttr, int fgAttr) {
        int bg = MaterialColors.getColor(chip, bgAttr, ContextCompat.getColor(this, R.color.md_theme_surfaceContainerHigh));
        int fg = MaterialColors.getColor(chip, fgAttr, ContextCompat.getColor(this, R.color.md_theme_onSurfaceVariant));
        styleChipColors(chip, text, bg, fg);
    }

    private void styleChipColors(@NonNull Chip chip, @NonNull String text, @ColorInt int bgColor, @ColorInt int fgColor) {
        chip.setText(text);
        chip.setChipBackgroundColor(ColorStateList.valueOf(bgColor));
        chip.setTextColor(fgColor);
        chip.setChipIconTint(ColorStateList.valueOf(fgColor));
        chip.requestLayout();
    }

    private void setupListeners() {
        binding.btnRegar.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
            if (viewModel.triggerIrrigate()) {
                Toast.makeText(this, "Orden de riego manual enviada", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Sin conexion MQTT; reintentando...", Toast.LENGTH_SHORT).show();
            }
        });

        binding.btnParar.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
            if (viewModel.triggerSafeStop()) {
                Toast.makeText(this, "Parada segura enviada -> Absorcion", Toast.LENGTH_SHORT).show();
            }
        });

        binding.btnReset.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
            if (viewModel.triggerReset()) {
                Toast.makeText(this, "Orden de restablecimiento enviada", Toast.LENGTH_SHORT).show();
            }
        });

        binding.sliderUmbralHum.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
            @Override
            public void onStartTrackingTouch(@NonNull Slider slider) {
                sliderDragging = true;
            }

            @Override
            public void onStopTrackingTouch(@NonNull Slider slider) {
                sliderDragging = false;
            }
        });

        binding.sliderUmbralHum.addOnChangeListener((slider, value, fromUser) -> {
            int pct = Math.round(value);
            binding.txtUmbralLabel.setText("Umbral critico riego automatico: " + pct + "%");
            if (fromUser) {
                slider.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
        });

        binding.btnAplicarUmbral.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
            int pct = Math.round(binding.sliderUmbralHum.getValue());
            if (viewModel.updateHumidityThreshold(pct)) {
                Toast.makeText(this, "Umbral actualizado en ESP32: " + pct + "%", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "No conectado al broker MQTT", Toast.LENGTH_SHORT).show();
            }
        });

        binding.btnAbrirSensorLuz.setOnClickListener(v -> {
            Intent intent = new Intent(DashboardActivity.this, LightOverrideActivity.class);
            startActivity(intent);
        });

        binding.btnCerrarAlerta.setOnClickListener(v -> viewModel.dismissAlert());

        binding.chipEdge.setOnClickListener(v -> showEdgeConfigDialog());

        binding.btnToggleConsola.setOnClickListener(v -> {
            TransitionManager.beginDelayedTransition(binding.rootContainer);
            consoleExpanded = !consoleExpanded;
            binding.layoutConsolaContenido.setVisibility(consoleExpanded ? View.VISIBLE : View.GONE);
            binding.btnToggleConsola.setText(consoleExpanded
                    ? "Inspector JSON y Comando Manual (Ocultar)"
                    : "Inspector JSON y Comando Manual (Mostrar)");
        });

        binding.btnEnviarComando.setOnClickListener(v -> {
            String customCmd = binding.inputComando.getText() != null
                    ? binding.inputComando.getText().toString().trim()
                    : "";
            if (!customCmd.isEmpty()) {
                if (viewModel.sendRawCommand(customCmd)) {
                    binding.inputComando.setText("");
                    Toast.makeText(this, "Publicado: " + customCmd, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "MQTT desconectado", Toast.LENGTH_SHORT).show();
                }
            } else {
                Toast.makeText(this, "Escribi un comando primero", Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void showEdgeConfigDialog() {
        String currentUrl = viewModel.getEdgeUrl().getValue();
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(currentUrl != null ? currentUrl : "");
        input.setHint("http://10.0.2.2:1880");

        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad / 2, pad, pad / 2);

        new MaterialAlertDialogBuilder(this)
                .setTitle("Servidor Edge-Cloud (Node-RED)")
                .setMessage("Usa http://10.0.2.2:1880 en emulador o la IP LAN de tu PC en telefono fisico:")
                .setView(input)
                .setPositiveButton("Guardar y Sincronizar", (d, which) -> {
                    viewModel.setEdgeCloudUrl(input.getText().toString());
                    Toast.makeText(this, "Sincronizando Edge-Cloud...", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }
}
