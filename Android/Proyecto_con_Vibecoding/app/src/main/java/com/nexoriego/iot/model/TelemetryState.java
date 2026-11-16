package com.nexoriego.iot.model;

import android.os.SystemClock;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Instantanea inmutable de telemetria del ESP32 con retrocompatibilidad completa.
 */
public final class TelemetryState {
    public final String estado;
    public final String motivo;
    public final int humedadPct;
    public final double temperaturaC;
    public final int luzActiva;
    public final String fuenteLuz;
    public final int regadas;
    public final int maxRegadas;
    public final boolean bombaActiva;
    public final long faseRestanteMs;
    public final long faseTotalMs;
    public final int rssiDbm;
    public final long uptimeSeg;
    public final int umbralHumCrit;
    public final int umbralLuz;
    public final double umbralTemp;
    public final long seq;
    public final long receivedAtElapsedMs;
    public final long receivedAtWallMs;
    public final String rawJson;

    public TelemetryState(
            String estado,
            String motivo,
            int humedadPct,
            double temperaturaC,
            int luzActiva,
            String fuenteLuz,
            int regadas,
            int maxRegadas,
            boolean bombaActiva,
            long faseRestanteMs,
            long faseTotalMs,
            int rssiDbm,
            long uptimeSeg,
            int umbralHumCrit,
            int umbralLuz,
            double umbralTemp,
            long seq,
            long receivedAtElapsedMs,
            long receivedAtWallMs,
            String rawJson
    ) {
        this.estado = estado;
        this.motivo = motivo;
        this.humedadPct = Math.max(0, Math.min(100, humedadPct));
        this.temperaturaC = temperaturaC;
        this.luzActiva = Math.max(0, luzActiva);
        this.fuenteLuz = fuenteLuz;
        this.regadas = Math.max(0, regadas);
        this.maxRegadas = Math.max(1, maxRegadas);
        this.bombaActiva = bombaActiva;
        this.faseRestanteMs = Math.max(0L, faseRestanteMs);
        this.faseTotalMs = Math.max(0L, faseTotalMs);
        this.rssiDbm = rssiDbm;
        this.uptimeSeg = Math.max(0L, uptimeSeg);
        this.umbralHumCrit = umbralHumCrit;
        this.umbralLuz = umbralLuz;
        this.umbralTemp = umbralTemp;
        this.seq = seq;
        this.receivedAtElapsedMs = receivedAtElapsedMs;
        this.receivedAtWallMs = receivedAtWallMs;
        this.rawJson = rawJson;
    }

    public boolean isMonitoring() {
        return "Monitoreo".equalsIgnoreCase(estado);
    }

    public boolean isWatering() {
        return "Riego".equalsIgnoreCase(estado);
    }

    public boolean isAbsorbing() {
        return "Absorcion".equalsIgnoreCase(estado);
    }

    public boolean isTankEmpty() {
        return "Falta de agua".equalsIgnoreCase(estado);
    }

    public long computeRemainingPhaseMs(long nowElapsedMs) {
        if (faseRestanteMs <= 0 || (!isWatering() && !isAbsorbing())) {
            return 0L;
        }
        long dt = Math.max(0L, nowElapsedMs - receivedAtElapsedMs);
        return Math.max(0L, faseRestanteMs - dt);
    }

    public TelemetrySample toSample() {
        return new TelemetrySample(receivedAtWallMs, humedadPct, temperaturaC, luzActiva);
    }

    public static TelemetryState fromJson(String payload) throws JSONException {
        return fromJson(payload, SystemClock.elapsedRealtime(), System.currentTimeMillis());
    }

    public static TelemetryState fromJson(String payload, long elapsedMs, long wallMs) throws JSONException {
        JSONObject obj = new JSONObject(payload);
        String estado = obj.optString("estado", "Desconocido");
        boolean inferredPump = "Riego".equalsIgnoreCase(estado);
        long defaultTotal = ("Riego".equalsIgnoreCase(estado) || "Absorcion".equalsIgnoreCase(estado)) ? 10000L : 0L;
        return new TelemetryState(
                estado,
                obj.optString("motivo", "Sin registro"),
                obj.optInt("humedad", 0),
                obj.optDouble("temperatura", 0.0),
                obj.optInt("luz", 0),
                obj.optString("fuente_luz", "ESP32"),
                obj.optInt("regadas", 0),
                obj.optInt("max_regadas", 2),
                obj.optBoolean("bomba", inferredPump),
                obj.optLong("fase_restante_ms", 0L),
                obj.optLong("fase_total_ms", defaultTotal),
                obj.optInt("rssi", 0),
                obj.optLong("uptime_s", 0L),
                obj.optInt("umbral_hum_crit", 40),
                obj.optInt("umbral_luz", 715),
                obj.optDouble("umbral_temp", 30.0),
                obj.optLong("seq", 0L),
                elapsedMs,
                wallMs,
                payload
        );
    }
}
