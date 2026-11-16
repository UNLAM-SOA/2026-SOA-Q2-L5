package com.nexoriego.iot.core;

import java.util.UUID;

/**
 * Contrato de topicos, broker, comandos y URL por defecto de Edge-Cloud.
 */
public final class MqttContract {
    private MqttContract() {}

    public static final String BROKER_URI = "tcp://broker.emqx.io:1883";

    public static final String TOPIC_SENSORES = "soa/grupo05/nexoriego/sensores";
    public static final String TOPIC_COMANDOS = "soa/grupo05/nexoriego/comandos";
    public static final String TOPIC_ESTADO_NODO = "soa/grupo05/nexoriego/estado_nodo";
    public static final String TOPIC_ALERTAS = "soa/grupo05/nexoriego/alertas";

    public static final String CMD_REGAR = "regar";
    public static final String CMD_PARAR = "parar";
    public static final String CMD_RESET = "reset";
    public static final String PREFIX_LUZ = "luz:";
    public static final String CMD_LUZ_LOCAL = "luz:-1";
    public static final String PREFIX_CFG_HUM = "cfg:hum=";

    // 10.0.2.2 apunta al localhost del host desde el emulador Android; configurable en runtime.
    public static final String DEFAULT_EDGE_CLOUD_URL = "http://10.0.2.2:1880";

    public static String generateClientId() {
        return "Android_NexoRiego_" + UUID.randomUUID().toString().substring(0, 8);
    }
}
