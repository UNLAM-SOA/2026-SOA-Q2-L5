package com.nexoriego.iot.model;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Resumen estadistico agregado devuelto por GET /api/stats en Node-RED.
 */
public final class EdgeStats {
    public final int count;
    public final String nodePresence;
    public final double avgHumedad;
    public final int minHumedad;
    public final int maxHumedad;
    public final double avgTemperatura;
    public final double maxTemperatura;

    public EdgeStats(int count, String nodePresence, double avgHumedad, int minHumedad,
                     int maxHumedad, double avgTemperatura, double maxTemperatura) {
        this.count = count;
        this.nodePresence = nodePresence;
        this.avgHumedad = avgHumedad;
        this.minHumedad = minHumedad;
        this.maxHumedad = maxHumedad;
        this.avgTemperatura = avgTemperatura;
        this.maxTemperatura = maxTemperatura;
    }

    public static EdgeStats fromJson(String payload) throws JSONException {
        JSONObject obj = new JSONObject(payload);
        return new EdgeStats(
                obj.optInt("count", 0),
                obj.optString("nodePresence", "unknown"),
                obj.optDouble("avgHumedad", 0.0),
                obj.optInt("minHumedad", 0),
                obj.optInt("maxHumedad", 0),
                obj.optDouble("avgTemperatura", 0.0),
                obj.optDouble("maxTemperatura", 0.0)
        );
    }
}
