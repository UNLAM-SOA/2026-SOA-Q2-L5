package com.nexoriego.iot.core;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.nexoriego.iot.model.EdgeAlert;
import com.nexoriego.iot.model.EdgeStats;
import com.nexoriego.iot.model.TelemetrySample;
import com.nexoriego.iot.model.TelemetryState;
import com.nexoriego.iot.notifications.AlertNotifier;

import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Repositorio Singleton reactivo con concurrencia estructurada:
 * - mqttExecutor: serializa ciclo de vida Paho MQTT sin bloquear UI ni IO HTTP.
 * - ioExecutor: hidrata Edge-Cloud HTTP y persiste cache local fuera del hilo principal.
 * - scheduler: backoff exponencial con jitter para reconexion y watchdog de frescura.
 */
public final class IoTRepository implements MqttCallbackExtended {

    private static final String TAG = "IoTRepository";
    private static final int MAX_HISTORY_SAMPLES = 40;
    private static final long STALE_THRESHOLD_MS = 10_000L;
    private static final long MAX_BACKOFF_MS = 30_000L;

    public enum ConnectionStatus {
        CONNECTING,
        CONNECTED,
        RECONNECTING,
        OFFLINE_NETWORK,
        DISCONNECTED
    }

    public enum NodePresence {
        UNKNOWN,
        ONLINE,
        OFFLINE
    }

    private static volatile IoTRepository instance;

    private final ExecutorService mqttExecutor = Executors.newSingleThreadExecutor(namedFactory("nexoriego-mqtt"));
    private final ExecutorService ioExecutor = Executors.newFixedThreadPool(2, namedFactory("nexoriego-io"));
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(namedFactory("nexoriego-sched"));

    private final MutableLiveData<Boolean> connectionLiveData = new MutableLiveData<>(false);
    private final MutableLiveData<ConnectionStatus> connectionStatusLiveData = new MutableLiveData<>(ConnectionStatus.DISCONNECTED);
    private final MutableLiveData<TelemetryState> telemetryLiveData = new MutableLiveData<>();
    private final MutableLiveData<List<TelemetrySample>> historyLiveData = new MutableLiveData<>(Collections.emptyList());
    private final MutableLiveData<NodePresence> nodePresenceLiveData = new MutableLiveData<>(NodePresence.UNKNOWN);
    private final MutableLiveData<EdgeAlert> activeAlertLiveData = new MutableLiveData<>();
    private final MutableLiveData<EdgeStats> edgeStatsLiveData = new MutableLiveData<>();
    private final MutableLiveData<Boolean> edgeReachableLiveData = new MutableLiveData<>(false);
    private final MutableLiveData<Boolean> staleTelemetryLiveData = new MutableLiveData<>(false);
    private final MutableLiveData<String> edgeUrlLiveData = new MutableLiveData<>(MqttContract.DEFAULT_EDGE_CLOUD_URL);

    private final Deque<TelemetrySample> sampleRing = new ArrayDeque<>(MAX_HISTORY_SAMPLES + 2);
    private final AtomicBoolean initialized = new AtomicBoolean(false);
    private final AtomicBoolean connectingInProgress = new AtomicBoolean(false);
    private final AtomicInteger reconnectAttempt = new AtomicInteger(0);

    private volatile Context appContext;
    private volatile TelemetryCache cache;
    private volatile NetworkMonitor networkMonitor;
    private final EdgeCloudClient edgeCloudClient = new EdgeCloudClient();

    private volatile MqttClient client;
    private volatile ScheduledFuture<?> reconnectFuture;
    private volatile ScheduledFuture<?> watchdogFuture;
    private volatile String lastNotifiedState = "";

    private IoTRepository() {}

    public static IoTRepository getInstance() {
        if (instance == null) {
            synchronized (IoTRepository.class) {
                if (instance == null) {
                    instance = new IoTRepository();
                }
            }
        }
        return instance;
    }

    private static ThreadFactory namedFactory(final String prefix) {
        final AtomicInteger seq = new AtomicInteger(1);
        return runnable -> {
            Thread t = new Thread(runnable, prefix + "-" + seq.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
    }

    public void init(@NonNull Context context) {
        if (!initialized.compareAndSet(false, true)) {
            return;
        }
        this.appContext = context.getApplicationContext();
        this.cache = new TelemetryCache(this.appContext);
        this.edgeUrlLiveData.postValue(this.cache.getEdgeCloudUrl());

        this.networkMonitor = new NetworkMonitor(this.appContext, this::onNetworkRegained);
        this.networkMonitor.start();

        // Hidrata snapshot y sparkline cacheados en background para arranque instantaneo
        ioExecutor.execute(() -> {
            TelemetryState cached = cache.loadLastTelemetry();
            if (cached != null && telemetryLiveData.getValue() == null) {
                telemetryLiveData.postValue(cached);
                staleTelemetryLiveData.postValue(true);
            }
            List<TelemetrySample> cachedSamples = cache.loadSamples();
            if (!cachedSamples.isEmpty()) {
                synchronized (sampleRing) {
                    if (sampleRing.isEmpty()) {
                        sampleRing.addAll(cachedSamples);
                        historyLiveData.postValue(new ArrayList<>(sampleRing));
                    }
                }
            }
        });

        startWatchdog();
    }

    public LiveData<Boolean> getConnectionState() {
        return connectionLiveData;
    }

    public LiveData<ConnectionStatus> getConnectionStatus() {
        return connectionStatusLiveData;
    }

    public LiveData<Boolean> getNetworkAvailable() {
        return networkMonitor != null ? networkMonitor.getNetworkAvailable() : new MutableLiveData<>(true);
    }

    public LiveData<TelemetryState> getTelemetry() {
        return telemetryLiveData;
    }

    public LiveData<List<TelemetrySample>> getHistorySamples() {
        return historyLiveData;
    }

    public LiveData<NodePresence> getNodePresence() {
        return nodePresenceLiveData;
    }

    public LiveData<EdgeAlert> getActiveAlert() {
        return activeAlertLiveData;
    }

    public LiveData<EdgeStats> getEdgeStats() {
        return edgeStatsLiveData;
    }

    public LiveData<Boolean> getEdgeReachable() {
        return edgeReachableLiveData;
    }

    public LiveData<Boolean> getStaleTelemetry() {
        return staleTelemetryLiveData;
    }

    public LiveData<String> getEdgeUrl() {
        return edgeUrlLiveData;
    }

    public void clearActiveAlert() {
        activeAlertLiveData.postValue(null);
    }

    public void setEdgeCloudUrl(@NonNull String url) {
        if (cache != null) {
            cache.setEdgeCloudUrl(url);
            edgeUrlLiveData.postValue(cache.getEdgeCloudUrl());
            syncEdgeCloud();
        }
    }

    public void syncEdgeCloud() {
        if (cache == null) return;
        if (networkMonitor != null && !networkMonitor.isOnlineNow()) {
            edgeReachableLiveData.postValue(false);
            return;
        }
        final String url = cache.getEdgeCloudUrl();
        ioExecutor.execute(() -> {
            EdgeCloudClient.EdgeSyncResult res = edgeCloudClient.fetchAll(url);
            edgeReachableLiveData.postValue(res.reachable);
            if (res.stats != null) {
                edgeStatsLiveData.postValue(res.stats);
                if ("online".equalsIgnoreCase(res.stats.nodePresence) && nodePresenceLiveData.getValue() == NodePresence.UNKNOWN) {
                    nodePresenceLiveData.postValue(NodePresence.ONLINE);
                }
            }
            if (res.samples != null && !res.samples.isEmpty()) {
                synchronized (sampleRing) {
                    if (sampleRing.size() < res.samples.size()) {
                        sampleRing.clear();
                        for (TelemetrySample s : res.samples) {
                            appendSampleLocked(s);
                        }
                        List<TelemetrySample> snapshot = new ArrayList<>(sampleRing);
                        historyLiveData.postValue(snapshot);
                        cache.saveSamples(snapshot);
                    }
                }
            }
        });
    }

    private void onNetworkRegained() {
        Log.i(TAG, "Conectividad recuperada; disparando reconexion MQTT y sync Edge.");
        reconnectAttempt.set(0);
        cancelScheduledReconnect();
        connectIfNeeded();
        syncEdgeCloud();
    }

    public void connectIfNeeded() {
        if (networkMonitor != null && !networkMonitor.isOnlineNow()) {
            connectionLiveData.postValue(false);
            connectionStatusLiveData.postValue(ConnectionStatus.OFFLINE_NETWORK);
            return;
        }
        mqttExecutor.execute(() -> {
            if (client != null && client.isConnected()) {
                connectionLiveData.postValue(true);
                connectionStatusLiveData.postValue(ConnectionStatus.CONNECTED);
                return;
            }
            if (!connectingInProgress.compareAndSet(false, true)) {
                return;
            }
            try {
                connectionStatusLiveData.postValue(
                        reconnectAttempt.get() > 0 ? ConnectionStatus.RECONNECTING : ConnectionStatus.CONNECTING
                );

                if (client != null) {
                    try {
                        client.close(true);
                    } catch (Exception ignored) {
                    }
                }

                MqttConnectOptions options = new MqttConnectOptions();
                options.setCleanSession(true);
                options.setAutomaticReconnect(true);
                options.setConnectionTimeout(8);
                options.setKeepAliveInterval(25);

                MqttClient newClient = new MqttClient(
                        MqttContract.BROKER_URI,
                        MqttContract.generateClientId(),
                        new MemoryPersistence()
                );
                newClient.setCallback(this);
                newClient.connect(options);
                client = newClient;

                subscribeAll(newClient);
                reconnectAttempt.set(0);
                cancelScheduledReconnect();
                connectionLiveData.postValue(true);
                connectionStatusLiveData.postValue(ConnectionStatus.CONNECTED);
                Log.i(TAG, "Conectado a " + MqttContract.BROKER_URI);
            } catch (Exception e) {
                Log.w(TAG, "Fallo de conexion MQTT: " + e.getMessage());
                connectionLiveData.postValue(false);
                scheduleReconnectWithBackoff();
            } finally {
                connectingInProgress.set(false);
            }
        });
    }

    private void subscribeAll(@NonNull MqttClient mqttClient) throws MqttException {
        String[] topics = new String[]{
                MqttContract.TOPIC_SENSORES,
                MqttContract.TOPIC_ESTADO_NODO,
                MqttContract.TOPIC_ALERTAS
        };
        int[] qos = new int[]{0, 0, 0};
        mqttClient.subscribe(topics, qos);
    }

    private void scheduleReconnectWithBackoff() {
        if (networkMonitor != null && !networkMonitor.isOnlineNow()) {
            connectionStatusLiveData.postValue(ConnectionStatus.OFFLINE_NETWORK);
            return;
        }
        int attempt = reconnectAttempt.incrementAndGet();
        long expDelayMs = Math.min(MAX_BACKOFF_MS, 2000L * (1L << Math.min(attempt - 1, 4)));
        long jitterMs = (long) (Math.random() * 600L);
        long delayMs = expDelayMs + jitterMs;

        connectionStatusLiveData.postValue(ConnectionStatus.RECONNECTING);
        cancelScheduledReconnect();
        reconnectFuture = scheduler.schedule(this::connectIfNeeded, delayMs, TimeUnit.MILLISECONDS);
        Log.d(TAG, "Reconexion programada en " + delayMs + " ms (intento #" + attempt + ")");
    }

    private void cancelScheduledReconnect() {
        ScheduledFuture<?> current = reconnectFuture;
        if (current != null) {
            current.cancel(false);
            reconnectFuture = null;
        }
    }

    public boolean sendCommand(@NonNull String commandPayload) {
        MqttClient active = client;
        if (active == null || !active.isConnected()) {
            connectIfNeeded();
            return false;
        }
        mqttExecutor.execute(() -> {
            try {
                MqttClient current = client;
                if (current != null && current.isConnected()) {
                    MqttMessage msg = new MqttMessage(commandPayload.getBytes(StandardCharsets.UTF_8));
                    msg.setQos(0);
                    current.publish(MqttContract.TOPIC_COMANDOS, msg);
                    Log.d(TAG, "Comando publicado -> " + commandPayload);
                }
            } catch (MqttException e) {
                Log.e(TAG, "Error publicando comando: " + commandPayload, e);
            }
        });
        return true;
    }

    public void disconnect() {
        cancelScheduledReconnect();
        mqttExecutor.execute(() -> {
            try {
                if (client != null && client.isConnected()) {
                    client.disconnect();
                }
                connectionLiveData.postValue(false);
                connectionStatusLiveData.postValue(ConnectionStatus.DISCONNECTED);
            } catch (MqttException e) {
                Log.e(TAG, "Error al desconectar", e);
            }
        });
    }

    private void startWatchdog() {
        if (watchdogFuture != null) return;
        watchdogFuture = scheduler.scheduleAtFixedRate(() -> {
            TelemetryState latest = telemetryLiveData.getValue();
            if (latest == null) return;
            long ageMs = SystemClock.elapsedRealtime() - latest.receivedAtElapsedMs;
            boolean isStale = ageMs > STALE_THRESHOLD_MS;
            if (!Boolean.valueOf(isStale).equals(staleTelemetryLiveData.getValue())) {
                staleTelemetryLiveData.postValue(isStale);
            }
        }, 1, 1, TimeUnit.SECONDS);
    }

    @Override
    public void connectComplete(boolean reconnect, String serverURI) {
        Log.i(TAG, "connectComplete (reconnect=" + reconnect + ") -> " + serverURI);
        reconnectAttempt.set(0);
        cancelScheduledReconnect();
        connectionLiveData.postValue(true);
        connectionStatusLiveData.postValue(ConnectionStatus.CONNECTED);
        try {
            if (client != null && client.isConnected()) {
                subscribeAll(client);
            }
        } catch (MqttException e) {
            Log.e(TAG, "Error resuscribiendo topicos", e);
        }
    }

    @Override
    public void connectionLost(Throwable cause) {
        Log.w(TAG, "Conexion perdida con broker", cause);
        connectionLiveData.postValue(false);
        scheduleReconnectWithBackoff();
    }

    @Override
    public void messageArrived(String topic, MqttMessage message) {
        String raw = new String(message.getPayload(), StandardCharsets.UTF_8).trim();
        if (MqttContract.TOPIC_ESTADO_NODO.equals(topic)) {
            handlePresenceMessage(raw);
            return;
        }
        if (MqttContract.TOPIC_ALERTAS.equals(topic)) {
            handleAlertMessage(raw);
            return;
        }
        if (MqttContract.TOPIC_SENSORES.equals(topic)) {
            handleTelemetryMessage(raw);
        }
    }

    private void handlePresenceMessage(String raw) {
        if ("online".equalsIgnoreCase(raw)) {
            nodePresenceLiveData.postValue(NodePresence.ONLINE);
        } else if ("offline".equalsIgnoreCase(raw)) {
            nodePresenceLiveData.postValue(NodePresence.OFFLINE);
            EdgeAlert offlineAlert = new EdgeAlert(
                    "",
                    "critical",
                    "NODO_OFFLINE",
                    "El ESP32 se desconecto abruptamente (MQTT LWT).",
                    System.currentTimeMillis()
            );
            activeAlertLiveData.postValue(offlineAlert);
        }
    }

    private void handleAlertMessage(String raw) {
        try {
            EdgeAlert alert = EdgeAlert.fromJson(raw);
            activeAlertLiveData.postValue(alert);
            if (appContext != null && alert.isCritical()) {
                boolean tankAction = "CRITICA_TANQUE".equalsIgnoreCase(alert.code);
                AlertNotifier.notifyCritical(appContext, "NexoRiego: Alerta Edge", alert.message, tankAction);
            }
        } catch (Exception e) {
            Log.w(TAG, "Alerta JSON invalida: " + raw, e);
        }
    }

    private void handleTelemetryMessage(String raw) {
        try {
            TelemetryState parsed = TelemetryState.fromJson(raw);
            telemetryLiveData.postValue(parsed);
            staleTelemetryLiveData.postValue(false);
            if (nodePresenceLiveData.getValue() != NodePresence.ONLINE) {
                nodePresenceLiveData.postValue(NodePresence.ONLINE);
            }

            // Disparar notificacion local si el ESP32 transiciona a Falta de agua
            if (parsed.isTankEmpty() && !"Falta de agua".equalsIgnoreCase(lastNotifiedState) && appContext != null) {
                AlertNotifier.notifyCritical(
                        appContext,
                        "Tanque sin agua (" + parsed.regadas + "/" + parsed.maxRegadas + ")",
                        "El ESP32 detuvo el riego por seguridad (" + parsed.motivo + "). Toca Reset cuando recargues el tanque.",
                        true
                );
            } else if (!parsed.isTankEmpty() && "Falta de agua".equalsIgnoreCase(lastNotifiedState) && appContext != null) {
                AlertNotifier.cancelAlert(appContext);
            }
            lastNotifiedState = parsed.estado;

            List<TelemetrySample> snapshot;
            synchronized (sampleRing) {
                appendSampleLocked(parsed.toSample());
                snapshot = new ArrayList<>(sampleRing);
            }
            historyLiveData.postValue(snapshot);

            if (cache != null) {
                ioExecutor.execute(() -> {
                    cache.saveLastTelemetry(parsed);
                    cache.saveSamples(snapshot);
                });
            }
        } catch (Exception e) {
            Log.w(TAG, "Payload telemetria invalido: " + raw, e);
        }
    }

    private void appendSampleLocked(@NonNull TelemetrySample sample) {
        while (sampleRing.size() >= MAX_HISTORY_SAMPLES) {
            sampleRing.pollFirst();
        }
        sampleRing.addLast(sample);
    }

    @Override
    public void deliveryComplete(IMqttDeliveryToken token) {
    }
}
