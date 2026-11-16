package com.nexoriego.iot;

import com.nexoriego.iot.model.EdgeAlert;
import com.nexoriego.iot.model.EdgeStats;
import com.nexoriego.iot.model.TelemetrySample;
import com.nexoriego.iot.model.TelemetryState;

import org.json.JSONException;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TelemetryModelsTest {

    @Test
    public void telemetryState_parsesLegacyMinimalPayloadWithSafeDefaults() throws JSONException {
        String legacy = "{\"estado\":\"Riego\",\"motivo\":\"SUELO_SECO_CRITICO\","
                + "\"humedad\":32,\"temperatura\":28.4,\"luz\":850,"
                + "\"fuente_luz\":\"ESP32\",\"regadas\":1,\"max_regadas\":2}";

        TelemetryState state = TelemetryState.fromJson(legacy, 1000L, 1700000000000L);

        assertEquals("Riego", state.estado);
        assertEquals("SUELO_SECO_CRITICO", state.motivo);
        assertEquals(32, state.humedadPct);
        assertEquals(28.4, state.temperaturaC, 0.01);
        assertEquals(850, state.luzActiva);
        assertEquals("ESP32", state.fuenteLuz);
        assertEquals(1, state.regadas);
        assertEquals(2, state.maxRegadas);
        assertTrue(state.isWatering());
        assertTrue(state.bombaActiva);
        assertEquals(10000L, state.faseTotalMs);
        assertEquals(40, state.umbralHumCrit);
    }

    @Test
    public void telemetryState_parsesEnrichedPayloadAndComputesRemainingPhase() throws JSONException {
        String enriched = "{\"estado\":\"Absorcion\",\"motivo\":\"TIMER_RIEGO_10S\","
                + "\"humedad\":55,\"temperatura\":31.2,\"luz\":1200,"
                + "\"fuente_luz\":\"ANDROID\",\"regadas\":2,\"max_regadas\":2,"
                + "\"bomba\":false,\"fase_restante_ms\":6500,\"fase_total_ms\":10000,"
                + "\"rssi\":-58,\"uptime_s\":142,\"umbral_hum_crit\":35,\"umbral_luz\":715,"
                + "\"umbral_temp\":30.0,\"seq\":42}";

        TelemetryState state = TelemetryState.fromJson(enriched, 5000L, 1700000005000L);

        assertTrue(state.isAbsorbing());
        assertFalse(state.bombaActiva);
        assertEquals(-58, state.rssiDbm);
        assertEquals(142L, state.uptimeSeg);
        assertEquals(35, state.umbralHumCrit);
        assertEquals(42L, state.seq);

        assertEquals(6500L, state.computeRemainingPhaseMs(5000L));
        assertEquals(4000L, state.computeRemainingPhaseMs(7500L));
        assertEquals(0L, state.computeRemainingPhaseMs(15000L));
    }

    @Test
    public void edgeAlert_and_edgeStats_parseCorrectly() throws JSONException {
        String alertJson = "{\"ts\":\"2026-11-16T13:30:00Z\",\"severity\":\"critical\","
                + "\"code\":\"CRITICA_TANQUE\",\"message\":\"Tanque agotado\"}";
        EdgeAlert alert = EdgeAlert.fromJson(alertJson);
        assertTrue(alert.isCritical());
        assertEquals("CRITICA_TANQUE", alert.code);
        assertEquals("Tanque agotado", alert.message);

        String statsJson = "{\"count\":25,\"nodePresence\":\"online\",\"avgHumedad\":46.5,"
                + "\"minHumedad\":28,\"maxHumedad\":72,\"avgTemperatura\":27.3,\"maxTemperatura\":33.1}";
        EdgeStats stats = EdgeStats.fromJson(statsJson);
        assertEquals(25, stats.count);
        assertEquals("online", stats.nodePresence);
        assertEquals(46.5, stats.avgHumedad, 0.01);
        assertEquals(28, stats.minHumedad);
        assertEquals(72, stats.maxHumedad);
        assertEquals(33.1, stats.maxTemperatura, 0.01);

        TelemetrySample sample = new TelemetrySample(100L, 120, 24.0, -5);
        assertEquals(100, sample.humedadPct);
        assertEquals(0, sample.luzActiva);
    }
}
