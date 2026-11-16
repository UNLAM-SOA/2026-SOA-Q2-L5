package com.nexoriego.iot.model;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Alerta estructurada emitida por Edge-Cloud (soa/grupo05/nexoriego/alertas) o sintetizada localmente.
 */
public final class EdgeAlert {
    public final String timestamp;
    public final String severity;
    public final String code;
    public final String message;
    public final long receivedAtMs;

    public EdgeAlert(String timestamp, String severity, String code, String message, long receivedAtMs) {
        this.timestamp = timestamp;
        this.severity = severity;
        this.code = code;
        this.message = message;
        this.receivedAtMs = receivedAtMs;
    }

    public boolean isCritical() {
        return "critical".equalsIgnoreCase(severity);
    }

    public boolean isWarning() {
        return "warning".equalsIgnoreCase(severity);
    }

    public static EdgeAlert fromJson(String payload) throws JSONException {
        JSONObject obj = new JSONObject(payload);
        return new EdgeAlert(
                obj.optString("ts", ""),
                obj.optString("severity", "info"),
                obj.optString("code", "EDGE_ALERT"),
                obj.optString("message", "Alerta recibida del nodo Edge"),
                System.currentTimeMillis()
        );
    }
}
