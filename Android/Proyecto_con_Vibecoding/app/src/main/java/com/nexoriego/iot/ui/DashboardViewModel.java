package com.nexoriego.iot.ui;

import android.app.Application;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;

import com.nexoriego.iot.core.IoTRepository;
import com.nexoriego.iot.core.MqttContract;
import com.nexoriego.iot.model.EdgeAlert;
import com.nexoriego.iot.model.EdgeStats;
import com.nexoriego.iot.model.TelemetrySample;
import com.nexoriego.iot.model.TelemetryState;

import java.util.List;

/**
 * ViewModel de Dashboard que sobrevive cambios de configuracion (rotacion Portrait <-> Landscape)
 * y desacopla la vista de los detalles de red y almacenamiento.
 */
public class DashboardViewModel extends AndroidViewModel {

    private final IoTRepository repository;

    public DashboardViewModel(@NonNull Application application) {
        super(application);
        this.repository = IoTRepository.getInstance();
        this.repository.init(application);
    }

    public LiveData<Boolean> getConnectionState() {
        return repository.getConnectionState();
    }

    public LiveData<IoTRepository.ConnectionStatus> getConnectionStatus() {
        return repository.getConnectionStatus();
    }

    public LiveData<Boolean> getNetworkAvailable() {
        return repository.getNetworkAvailable();
    }

    public LiveData<TelemetryState> getTelemetry() {
        return repository.getTelemetry();
    }

    public LiveData<List<TelemetrySample>> getHistorySamples() {
        return repository.getHistorySamples();
    }

    public LiveData<IoTRepository.NodePresence> getNodePresence() {
        return repository.getNodePresence();
    }

    public LiveData<EdgeAlert> getActiveAlert() {
        return repository.getActiveAlert();
    }

    public LiveData<EdgeStats> getEdgeStats() {
        return repository.getEdgeStats();
    }

    public LiveData<Boolean> getEdgeReachable() {
        return repository.getEdgeReachable();
    }

    public LiveData<Boolean> getStaleTelemetry() {
        return repository.getStaleTelemetry();
    }

    public LiveData<String> getEdgeUrl() {
        return repository.getEdgeUrl();
    }

    public void onResumeDashboard() {
        repository.connectIfNeeded();
        repository.syncEdgeCloud();
    }

    public void refreshEdge() {
        repository.connectIfNeeded();
        repository.syncEdgeCloud();
    }

    public boolean triggerIrrigate() {
        return repository.sendCommand(MqttContract.CMD_REGAR);
    }

    public boolean triggerSafeStop() {
        return repository.sendCommand(MqttContract.CMD_PARAR);
    }

    public boolean triggerReset() {
        return repository.sendCommand(MqttContract.CMD_RESET);
    }

    public boolean updateHumidityThreshold(int pct) {
        int clamped = Math.max(20, Math.min(70, pct));
        return repository.sendCommand(MqttContract.PREFIX_CFG_HUM + clamped);
    }

    public boolean sendRawCommand(@NonNull String cmd) {
        return repository.sendCommand(cmd);
    }

    public void dismissAlert() {
        repository.clearActiveAlert();
    }

    public void setEdgeCloudUrl(@NonNull String url) {
        repository.setEdgeCloudUrl(url);
    }
}
