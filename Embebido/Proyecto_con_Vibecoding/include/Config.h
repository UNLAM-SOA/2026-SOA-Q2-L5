#pragma once

// Cambiar a false al desplegar en hardware fisico con hotspot WiFi
#define MODO_WOKWI true

#if MODO_WOKWI
  constexpr const char* WIFI_SSID     = "Wokwi-GUEST";
  constexpr const char* WIFI_PASSWORD = "";
#else
  constexpr const char* WIFI_SSID     = "TU_WIFI_LAB";
  constexpr const char* WIFI_PASSWORD = "TU_CLAVE_WIFI";
#endif

// Broker MQTT y Contrato de Topicos
constexpr const char* MQTT_BROKER       = "broker.emqx.io";
constexpr int         MQTT_PORT         = 1883;
constexpr const char* TOPIC_SENSORES    = "soa/grupo05/nexoriego/sensores";
constexpr const char* TOPIC_COMANDOS    = "soa/grupo05/nexoriego/comandos";
constexpr const char* TOPIC_ESTADO_NODO = "soa/grupo05/nexoriego/estado_nodo";

// Mapeo de Pines GPIO (Identico a diagrama Wokwi)
constexpr int PIN_HUMEDAD = 34;
constexpr int PIN_LUZ     = 35;
constexpr int PIN_DHT     = 14;
constexpr int PIN_RESET   = 26;
constexpr int PIN_BOMBA   = 19;
constexpr int PIN_RED     = 2;
constexpr int PIN_GREEN   = 4;
constexpr int PIN_BLUE    = 5;
constexpr int PIN_BUZZER  = 15;

// Parametros de Control Agronomico y Temporizacion
constexpr int   HUMEDAD_CRITICA_ADC         = 1638;  // < 40%
constexpr int   HUMEDAD_MEDIA_ADC           = 2048;  // < 50%
constexpr int   HUMEDAD_CRITICA_PCT_DEFAULT = 40;
constexpr int   HUMEDAD_MEDIA_DELTA_PCT     = 10;
constexpr int   HUMEDAD_CFG_MIN_PCT         = 20;
constexpr int   HUMEDAD_CFG_MAX_PCT         = 70;
constexpr float TEMPERATURA_ALTA_C          = 30.0f;
constexpr int   LUZ_ALTA_UMBRAL             = 715;

constexpr uint32_t RIEGO_MS            = 10000; // 10 segundos
constexpr uint32_t ABSORCION_MS        = 10000; // 10 segundos
constexpr uint32_t TELEMETRIA_MS       = 3000;  // 3 segundos
constexpr uint32_t POLLING_SENSORES_MS = 500;   // 500 ms
constexpr uint32_t MQTT_RECONNECT_MS   = 3000;  // 3 segundos
constexpr uint32_t WIFI_RECONNECT_MS   = 5000;  // 5 segundos
constexpr uint8_t  ADC_AVG_SAMPLES     = 5;

constexpr int MAX_CICLOS_AGUA         = 2;
constexpr int EVENT_QUEUE_LEN         = 16;
