package com.nexoriego.iot.model;

/**
 * Muestra inmutable de telemetria para graficos de tendencia en tiempo real.
 */
public final class TelemetrySample {
    public final long timestampMs;
    public final int humedadPct;
    public final double temperaturaC;
    public final int luzActiva;

    public TelemetrySample(long timestampMs, int humedadPct, double temperaturaC, int luzActiva) {
        this.timestampMs = timestampMs;
        this.humedadPct = Math.max(0, Math.min(100, humedadPct));
        this.temperaturaC = temperaturaC;
        this.luzActiva = Math.max(0, luzActiva);
    }
}
