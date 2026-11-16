package com.nexoriego.iot.core;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.nexoriego.iot.model.EdgeStats;
import com.nexoriego.iot.model.TelemetrySample;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Cliente HTTP nativo (HttpURLConnection, sin dependencias extra) para hidratar historico y estadisticas desde Node-RED.
 */
public final class EdgeCloudClient {

    private static final String TAG = "EdgeCloudClient";
    private static final int CONNECT_TIMEOUT_MS = 2500;
    private static final int READ_TIMEOUT_MS = 3000;

    public static final class EdgeSyncResult {
        public final boolean reachable;
        public final List<TelemetrySample> samples;
        @Nullable
        public final EdgeStats stats;

        public EdgeSyncResult(boolean reachable, List<TelemetrySample> samples, @Nullable EdgeStats stats) {
            this.reachable = reachable;
            this.samples = samples;
            this.stats = stats;
        }
    }

    @NonNull
    public EdgeSyncResult fetchAll(@NonNull String baseUrl) {
        List<TelemetrySample> samples = new ArrayList<>();
        EdgeStats stats = null;
        boolean anyOk = false;

        try {
            String historyJson = getString(baseUrl + "/api/history");
            if (historyJson != null) {
                anyOk = true;
                JSONObject root = new JSONObject(historyJson);
                JSONArray items = root.optJSONArray("items");
                if (items != null) {
                    int start = Math.max(0, items.length() - 40);
                    for (int i = start; i < items.length(); i++) {
                        JSONObject item = items.getJSONObject(i);
                        long tsMs = parseIsoTimestamp(item.optString("timestamp", ""));
                        samples.add(new TelemetrySample(
                                tsMs,
                                item.optInt("humedad", 0),
                                item.optDouble("temperatura", 0.0),
                                item.optInt("luz", 0)
                        ));
                    }
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "Edge /api/history no disponible en " + baseUrl + ": " + e.getMessage());
        }

        try {
            String statsJson = getString(baseUrl + "/api/stats");
            if (statsJson != null) {
                anyOk = true;
                stats = EdgeStats.fromJson(statsJson);
            }
        } catch (Exception e) {
            Log.d(TAG, "Edge /api/stats no disponible en " + baseUrl + ": " + e.getMessage());
        }

        return new EdgeSyncResult(anyOk, samples, stats);
    }

    @Nullable
    private String getString(@NonNull String urlString) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlString);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/json");

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return null;
            }
            try (InputStream is = conn.getInputStream();
                 BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line);
                }
                return sb.toString();
            }
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private long parseIsoTimestamp(String iso) {
        if (iso == null || iso.isEmpty()) return System.currentTimeMillis();
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                return Instant.parse(iso).toEpochMilli();
            }
        } catch (Exception ignored) {
        }
        return System.currentTimeMillis();
    }
}
