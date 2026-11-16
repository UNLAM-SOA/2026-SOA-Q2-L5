package com.nexoriego.iot.core;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nexoriego.iot.model.TelemetrySample;
import com.nexoriego.iot.model.TelemetryState;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Persistencia ligera en SharedPreferences para arranque instantaneo y cache de tendencia offline.
 */
public final class TelemetryCache {

    private static final String TAG = "TelemetryCache";
    private static final String PREFS_NAME = "nexoriego_cache_v2";
    private static final String KEY_LAST_TELEMETRY_JSON = "last_telemetry_json";
    private static final String KEY_LAST_TELEMETRY_WALL = "last_telemetry_wall_ms";
    private static final String KEY_SAMPLES_JSON = "samples_ring_json";
    private static final String KEY_EDGE_URL = "edge_cloud_url";
    private static final int MAX_SAMPLES = 40;

    private final SharedPreferences prefs;

    public TelemetryCache(@NonNull Context appContext) {
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public void saveLastTelemetry(@NonNull TelemetryState state) {
        prefs.edit()
                .putString(KEY_LAST_TELEMETRY_JSON, state.rawJson)
                .putLong(KEY_LAST_TELEMETRY_WALL, state.receivedAtWallMs)
                .apply();
    }

    @Nullable
    public TelemetryState loadLastTelemetry() {
        String raw = prefs.getString(KEY_LAST_TELEMETRY_JSON, null);
        if (raw == null || raw.isEmpty()) return null;
        long wallMs = prefs.getLong(KEY_LAST_TELEMETRY_WALL, System.currentTimeMillis());
        try {
            // Marcamos receivedAtElapsedMs antiguo para no fingir frescura de red tras reinicio
            return TelemetryState.fromJson(raw, SystemClock.elapsedRealtime() - 60_000L, wallMs);
        } catch (Exception e) {
            Log.w(TAG, "Cache de telemetria corrupto", e);
            return null;
        }
    }

    public void saveSamples(@NonNull List<TelemetrySample> samples) {
        int start = Math.max(0, samples.size() - MAX_SAMPLES);
        JSONArray arr = new JSONArray();
        try {
            for (int i = start; i < samples.size(); i++) {
                TelemetrySample s = samples.get(i);
                JSONObject o = new JSONObject();
                o.put("t", s.timestampMs);
                o.put("h", s.humedadPct);
                o.put("c", s.temperaturaC);
                o.put("l", s.luzActiva);
                arr.put(o);
            }
            prefs.edit().putString(KEY_SAMPLES_JSON, arr.toString()).apply();
        } catch (Exception e) {
            Log.w(TAG, "Error serializando muestras", e);
        }
    }

    @NonNull
    public List<TelemetrySample> loadSamples() {
        List<TelemetrySample> list = new ArrayList<>();
        String raw = prefs.getString(KEY_SAMPLES_JSON, null);
        if (raw == null || raw.isEmpty()) return list;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(new TelemetrySample(
                        o.optLong("t", System.currentTimeMillis()),
                        o.optInt("h", 0),
                        o.optDouble("c", 0.0),
                        o.optInt("l", 0)
                ));
            }
        } catch (Exception e) {
            Log.w(TAG, "Error leyendo muestras cacheadas", e);
        }
        return list;
    }

    @NonNull
    public String getEdgeCloudUrl() {
        String saved = prefs.getString(KEY_EDGE_URL, MqttContract.DEFAULT_EDGE_CLOUD_URL);
        return saved != null && !saved.trim().isEmpty() ? saved.trim() : MqttContract.DEFAULT_EDGE_CLOUD_URL;
    }

    public void setEdgeCloudUrl(@NonNull String url) {
        String normalized = url.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.isEmpty()) {
            normalized = MqttContract.DEFAULT_EDGE_CLOUD_URL;
        }
        prefs.edit().putString(KEY_EDGE_URL, normalized).apply();
    }
}
