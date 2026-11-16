#include <Arduino.h>
#include <WiFi.h>
#include <DHT.h>
#include <PubSubClient.h>
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#include <freertos/queue.h>
#include <freertos/semphr.h>
#include <freertos/timers.h>

#include "Config.h"
#include "Types.h"

// ============================================================================
// INSTANCIAS GLOBALES Y PRIMITIVAS FREERTOS
// ============================================================================
DHT dht(PIN_DHT, DHT22);
WiFiClient wifiClient;
PubSubClient mqttClient(wifiClient);

QueueHandle_t     eventQueue    = nullptr;
SemaphoreHandle_t stateMutex    = nullptr;
TimerHandle_t     riegoTimer    = nullptr;
TimerHandle_t     absorcionTimer = nullptr;

volatile SystemState currentState          = SystemState::MONITOREO;
volatile int         ciclosRegados         = 0;
volatile int         luzRemotaApp          = -1; // -1 = LDR local | >= 0 = sensor Android
volatile float       ultimaTempC           = 25.0f;
volatile int         ultimaHumedadPct      = 0;
volatile int         ultimaLuzLocal        = 0;
volatile int         umbralHumedadCritPct  = HUMEDAD_CRITICA_PCT_DEFAULT;
volatile int         umbralHumedadMediaPct = HUMEDAD_CRITICA_PCT_DEFAULT + HUMEDAD_MEDIA_DELTA_PCT;

char     ultimoMotivo[48] = "Sistema iniciado";
uint32_t telemetrySeq     = 0;

// ============================================================================
// CAPA DE ABSTRACCION DE HARDWARE (HAL) Y UTILIDADES
// ============================================================================
int readAdcAvg(int pin, uint8_t samples = ADC_AVG_SAMPLES) {
  int32_t acc = 0;
  for (uint8_t i = 0; i < samples; i++) {
    acc += analogRead(pin);
  }
  return static_cast<int>(acc / samples);
}

uint32_t getRemainingTimerMs(TimerHandle_t timer) {
  if (timer == nullptr || xTimerIsTimerActive(timer) == pdFALSE) {
    return 0;
  }
  TickType_t now = xTaskGetTickCount();
  TickType_t expiry = xTimerGetExpiryTime(timer);
  int32_t diffTicks = static_cast<int32_t>(expiry - now);
  if (diffTicks <= 0) {
    return 0;
  }
  return static_cast<uint32_t>((static_cast<uint64_t>(diffTicks) * 1000ULL) / configTICK_RATE_HZ);
}
void setRgbColor(bool r, bool g, bool b) {
  digitalWrite(PIN_RED,   r ? HIGH : LOW);
  digitalWrite(PIN_GREEN, g ? HIGH : LOW);
  digitalWrite(PIN_BLUE,  b ? HIGH : LOW);
}

void setBomba(bool active) {
  digitalWrite(PIN_BOMBA, active ? HIGH : LOW);
}

void setBuzzer(bool active) {
  // Buzzer activo en bajo segun conexion del circuito
  digitalWrite(PIN_BUZZER, active ? LOW : HIGH);
}

const char* stateToString(SystemState st) {
  switch (st) {
    case SystemState::MONITOREO:  return "Monitoreo";
    case SystemState::RIEGO:      return "Riego";
    case SystemState::ABSORCION:  return "Absorcion";
    case SystemState::FALTA_AGUA: return "Falta de agua";
    default:                      return "Desconocido";
  }
}

void postEvent(EventType type, const char* origin, int param = 0) {
  if (eventQueue == nullptr) return;
  EventMessage msg{};
  msg.type = type;
  msg.param = param;
  strncpy(msg.origin, origin, sizeof(msg.origin) - 1);
  msg.origin[sizeof(msg.origin) - 1] = '\0';
  xQueueSend(eventQueue, &msg, pdMS_TO_TICKS(20));
}

// ============================================================================
// CALLBACKS DE TIMERS SOFTWARE FREERTOS (Zero-Stack overhead vs Tasks)
// ============================================================================
void onRiegoTimerCallback(TimerHandle_t xTimer) {
  postEvent(EventType::EV_FIN_RIEGO, "TIMER_RIEGO_10S");
}

void onAbsorcionTimerCallback(TimerHandle_t xTimer) {
  postEvent(EventType::EV_FIN_ABSORCION, "TIMER_ABSORCION_10S");
}

// ============================================================================
// MAQUINA DE ESTADOS FINITA (FSM) DETERMINISTA CON TRAZABILIDAD
// ============================================================================
void processEvent(const EventMessage& ev) {
  // Eventos transversales de configuracion y delegacion sensorial
  if (ev.type == EventType::EV_OVERRIDE_LUZ) {
    xSemaphoreTake(stateMutex, portMAX_DELAY);
    luzRemotaApp = ev.param;
    xSemaphoreGive(stateMutex);
    if (ev.param < 0) {
      Serial.println("[SENSOR-MUX] Luz restaurada a LDR fisico (GPIO 35).");
    } else {
      Serial.printf("[SENSOR-MUX] Luz delegada a Android: %d lx\n", ev.param);
    }
    return;
  }

  if (ev.type == EventType::EV_CONFIG_UMBRAL) {
    int critPct  = constrain(ev.param, HUMEDAD_CFG_MIN_PCT, HUMEDAD_CFG_MAX_PCT);
    int mediaPct = critPct + HUMEDAD_MEDIA_DELTA_PCT;
    xSemaphoreTake(stateMutex, portMAX_DELAY);
    umbralHumedadCritPct  = critPct;
    umbralHumedadMediaPct = mediaPct;
    xSemaphoreGive(stateMutex);
    Serial.printf("[CFG] Umbral humedad critico actualizado: %d%% (medio: %d%%)\n",
                  critPct, mediaPct);
    return;
  }

  xSemaphoreTake(stateMutex, portMAX_DELAY);

  switch (currentState) {
    case SystemState::MONITOREO:
      if (ev.type == EventType::EV_TANQUE_VACIO) {
        currentState = SystemState::FALTA_AGUA;
        strncpy(ultimoMotivo, ev.origin, sizeof(ultimoMotivo) - 1);
        ultimoMotivo[sizeof(ultimoMotivo) - 1] = '\0';
        setRgbColor(true, false, false); // Rojo
        setBuzzer(true);
        Serial.printf("[FSM] MONITOREO -> FALTA_AGUA | Origen: %s\n", ev.origin);
      }
      else if (ev.type == EventType::EV_RIEGO_AUTOMATICO || ev.type == EventType::EV_RIEGO_MANUAL_APP) {
        if (ciclosRegados >= MAX_CICLOS_AGUA) {
          currentState = SystemState::FALTA_AGUA;
          strncpy(ultimoMotivo, "TANQUE_AGOTADO", sizeof(ultimoMotivo) - 1);
          ultimoMotivo[sizeof(ultimoMotivo) - 1] = '\0';
          setRgbColor(true, false, false);
          setBuzzer(true);
          Serial.println("[FSM] Bloqueo de seguridad: Tanque sin agua antes de regar.");
        } else {
          currentState = SystemState::RIEGO;
          strncpy(ultimoMotivo, ev.origin, sizeof(ultimoMotivo) - 1);
          ultimoMotivo[sizeof(ultimoMotivo) - 1] = '\0';
          setBomba(true);
          setRgbColor(false, false, true); // Azul
          xTimerStart(riegoTimer, 0);
          Serial.printf("[FSM] MONITOREO -> RIEGO | Origen: %s\n", ev.origin);
        }
      }
      break;

    case SystemState::RIEGO:
      if (ev.type == EventType::EV_FIN_RIEGO || ev.type == EventType::EV_PARADA_SEGURA) {
        setBomba(false);
        if (ev.type == EventType::EV_PARADA_SEGURA) {
          xTimerStop(riegoTimer, 0);
        }
        ciclosRegados++;
        currentState = SystemState::ABSORCION;
        strncpy(ultimoMotivo, ev.origin, sizeof(ultimoMotivo) - 1);
        ultimoMotivo[sizeof(ultimoMotivo) - 1] = '\0';
        setRgbColor(false, true, false); // Verde
        xTimerStart(absorcionTimer, 0);
        Serial.printf("[FSM] RIEGO -> ABSORCION (Ciclo %d/%d) | Origen: %s\n",
                      ciclosRegados, MAX_CICLOS_AGUA, ev.origin);
      }
      break;

    case SystemState::ABSORCION:
      if (ev.type == EventType::EV_FIN_ABSORCION) {
        currentState = SystemState::MONITOREO;
        strncpy(ultimoMotivo, "CICLO_COMPLETADO", sizeof(ultimoMotivo) - 1);
        ultimoMotivo[sizeof(ultimoMotivo) - 1] = '\0';
        setRgbColor(true, true, false); // Amarillo
        Serial.println("[FSM] ABSORCION -> MONITOREO | Listo para nueva evaluacion.");
      }
      break;

    case SystemState::FALTA_AGUA:
      if (ev.type == EventType::EV_RESET_SISTEMA) {
        ciclosRegados = 0;
        setBuzzer(false);
        currentState = SystemState::MONITOREO;
        strncpy(ultimoMotivo, ev.origin, sizeof(ultimoMotivo) - 1);
        ultimoMotivo[sizeof(ultimoMotivo) - 1] = '\0';
        setRgbColor(true, true, false); // Amarillo
        Serial.printf("[FSM] FALTA_AGUA -> MONITOREO | Origen: %s\n", ev.origin);
      }
      break;
  }

  xSemaphoreGive(stateMutex);
}

// ============================================================================
// TAREAS FREERTOS
// ============================================================================
void taskStateMachine(void* pvParameters) {
  EventMessage incoming{};
  while (true) {
    if (xQueueReceive(eventQueue, &incoming, portMAX_DELAY) == pdTRUE) {
      processEvent(incoming);
    }
  }
}

void taskSensorMonitor(void* pvParameters) {
  while (true) {
    // 1. Lectura hardware determinista en una sola tarea (promedio 5 muestras)
    int humedadAdc = readAdcAvg(PIN_HUMEDAD);
    int humedadPct = map(constrain(humedadAdc, 0, 4095), 0, 4095, 0, 100);
    int luzLocal   = readAdcAvg(PIN_LUZ);
    float tempRead = dht.readTemperature();

    SystemState stateSnap;
    int ciclosSnap;
    int luzRemotaSnap;
    int critPctSnap;
    int mediaPctSnap;
    float tempSnap;

    xSemaphoreTake(stateMutex, portMAX_DELAY);
    if (!isnan(tempRead)) {
      ultimaTempC = tempRead;
    }
    tempSnap         = ultimaTempC;
    ultimaHumedadPct = humedadPct;
    ultimaLuzLocal   = luzLocal;

    stateSnap     = currentState;
    ciclosSnap    = ciclosRegados;
    luzRemotaSnap = luzRemotaApp;
    critPctSnap   = umbralHumedadCritPct;
    mediaPctSnap  = umbralHumedadMediaPct;
    xSemaphoreGive(stateMutex);

    // 2. Chequeo de pulsador fisico de Reset
    if (digitalRead(PIN_RESET) == HIGH && stateSnap == SystemState::FALTA_AGUA) {
      postEvent(EventType::EV_RESET_SISTEMA, "BOTON_FISICO_RESET");
      vTaskDelay(pdMS_TO_TICKS(600)); // Antirrebote
      continue;
    }

    // 3. Evaluacion agronomica solo en estado MONITOREO
    if (stateSnap == SystemState::MONITOREO) {
      int luzActual = (luzRemotaSnap >= 0) ? luzRemotaSnap : luzLocal;
      const char* fuente = (luzRemotaSnap >= 0) ? "ANDROID" : "LDR";

      int critAdc  = (critPctSnap * 4095) / 100;
      int mediaAdc = (mediaPctSnap * 4095) / 100;

      Serial.printf("[SENSORES] Hum:%d (%d%%) | Temp:%.1fC | Luz(%s):%d | Estado:%s\n",
                    humedadAdc, humedadPct, tempSnap, fuente, luzActual, stateToString(stateSnap));

      if (ciclosSnap >= MAX_CICLOS_AGUA) {
        postEvent(EventType::EV_TANQUE_VACIO, "LIMITE_CICLOS_AGUA");
      } else if (humedadAdc < critAdc) {
        postEvent(EventType::EV_RIEGO_AUTOMATICO, "SUELO_SECO_CRITICO");
      } else if (humedadAdc < mediaAdc && tempSnap > TEMPERATURA_ALTA_C && luzActual > LUZ_ALTA_UMBRAL) {
        postEvent(EventType::EV_RIEGO_AUTOMATICO,
                  (luzRemotaSnap >= 0) ? "CLIMA_Y_LUZ_ANDROID" : "CLIMA_Y_LUZ_LDR");
      }
    }

    vTaskDelay(pdMS_TO_TICKS(POLLING_SENSORES_MS));
  }
}

// ============================================================================
// CONECTIVIDAD WIFI Y MQTT
// ============================================================================
void setupWiFi() {
  WiFi.mode(WIFI_STA);
  WiFi.setAutoReconnect(true);
  WiFi.disconnect(true);
  delay(100);
  Serial.printf("Conectando a WiFi [%s]", WIFI_SSID);
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);

  uint8_t attempts = 0;
  while (WiFi.status() != WL_CONNECTED && attempts < 25) {
    delay(400);
    Serial.print(".");
    attempts++;
  }
  if (WiFi.status() == WL_CONNECTED) {
    Serial.println("\nWiFi conectado! IP: " + WiFi.localIP().toString());
  } else {
    Serial.println("\n[WIFI] Sin conexion inicial, reintento en segundo plano.");
  }
}

void ensureWiFiConnected() {
  if (WiFi.status() == WL_CONNECTED) {
    return;
  }
  static uint32_t lastWifiAttempt = 0;
  uint32_t now = millis();
  if (now - lastWifiAttempt >= WIFI_RECONNECT_MS) {
    lastWifiAttempt = now;
    Serial.println("[WIFI] Desconectado. Reintentando conexion...");
    WiFi.reconnect();
  }
}

void onMqttMessage(char* topic, byte* payload, unsigned int length) {
  String cmd;
  cmd.reserve(length + 1);
  for (unsigned int i = 0; i < length; i++) {
    cmd += static_cast<char>(payload[i]);
  }
  cmd.trim();

  Serial.printf("[MQTT RX] %s -> %s\n", topic, cmd.c_str());

  if (cmd == "regar") {
    postEvent(EventType::EV_RIEGO_MANUAL_APP, "APP_BOTON_MANUAL");
  } else if (cmd == "parar") {
    postEvent(EventType::EV_PARADA_SEGURA, "APP_PARADA_SEGURA");
  } else if (cmd == "reset") {
    postEvent(EventType::EV_RESET_SISTEMA, "APP_RESET_REMOTO");
  } else if (cmd.startsWith("luz:")) {
    int lux = cmd.substring(4).toInt();
    postEvent(EventType::EV_OVERRIDE_LUZ, "APP_SENSOR_LUZ", lux);
  } else if (cmd.startsWith("cfg:hum=")) {
    String valStr = cmd.substring(8);
    valStr.trim();
    if (valStr.length() > 0) {
      char* endPtr = nullptr;
      long parsed = strtol(valStr.c_str(), &endPtr, 10);
      if (endPtr != valStr.c_str() && *endPtr == '\0') {
        int clamped = constrain(static_cast<int>(parsed), HUMEDAD_CFG_MIN_PCT, HUMEDAD_CFG_MAX_PCT);
        postEvent(EventType::EV_CONFIG_UMBRAL, "APP_CFG_UMBRAL", clamped);
      } else {
        Serial.printf("[CFG] Valor invalido para cfg:hum=: %s\n", valStr.c_str());
      }
    }
  }
}

void ensureMqttConnected() {
  if (WiFi.status() != WL_CONNECTED || mqttClient.connected()) {
    return;
  }

  static uint32_t lastReconnectAttempt = 0;
  static bool hasAttempted = false;
  uint32_t now = millis();

  if (hasAttempted && (now - lastReconnectAttempt < MQTT_RECONNECT_MS)) {
    return;
  }

  lastReconnectAttempt = now;
  hasAttempted = true;

  char clientId[40];
  snprintf(clientId, sizeof(clientId), "ESP32-NexoRiego-Vibe-%04x",
           static_cast<unsigned int>(esp_random() & 0xFFFFU));

  Serial.print("Conectando a Broker MQTT...");
  if (mqttClient.connect(clientId, TOPIC_ESTADO_NODO, 0, true, "offline")) {
    Serial.println(" OK!");
    mqttClient.publish(TOPIC_ESTADO_NODO, "online", true);
    mqttClient.subscribe(TOPIC_COMANDOS);
  } else {
    Serial.printf(" Error rc=%d. Reintentando en 3s...\n", mqttClient.state());
  }
}

void publishTelemetry() {
  if (!mqttClient.connected()) {
    return;
  }

  SystemState stateSnap;
  char motivoSnap[48];
  int humPctSnap;
  float tempSnap;
  int luzLocalSnap;
  int luzRemotaSnap;
  int ciclosSnap;
  int umbralCritSnap;
  uint32_t faseRestanteMs = 0;
  uint32_t faseTotalMs    = 0;

  xSemaphoreTake(stateMutex, portMAX_DELAY);
  stateSnap      = currentState;
  strncpy(motivoSnap, ultimoMotivo, sizeof(motivoSnap) - 1);
  motivoSnap[sizeof(motivoSnap) - 1] = '\0';
  humPctSnap     = ultimaHumedadPct;
  tempSnap       = ultimaTempC;
  luzLocalSnap   = ultimaLuzLocal;
  luzRemotaSnap  = luzRemotaApp;
  ciclosSnap     = ciclosRegados;
  umbralCritSnap = umbralHumedadCritPct;

  if (stateSnap == SystemState::RIEGO) {
    faseRestanteMs = getRemainingTimerMs(riegoTimer);
    faseTotalMs    = RIEGO_MS;
  } else if (stateSnap == SystemState::ABSORCION) {
    faseRestanteMs = getRemainingTimerMs(absorcionTimer);
    faseTotalMs    = ABSORCION_MS;
  }
  xSemaphoreGive(stateMutex);

  int luzActiva         = (luzRemotaSnap >= 0) ? luzRemotaSnap : luzLocalSnap;
  const char* fuenteLuz = (luzRemotaSnap >= 0) ? "ANDROID" : "ESP32";
  bool bombaActiva      = (stateSnap == SystemState::RIEGO);
  int rssi              = (WiFi.status() == WL_CONNECTED) ? WiFi.RSSI() : 0;
  uint32_t uptimeS      = millis() / 1000UL;
  uint32_t seq          = telemetrySeq++;

  char jsonBuffer[448];
  int written = snprintf(
      jsonBuffer, sizeof(jsonBuffer),
      "{\"estado\":\"%s\",\"motivo\":\"%s\",\"humedad\":%d,"
      "\"temperatura\":%.1f,\"luz\":%d,\"fuente_luz\":\"%s\","
      "\"regadas\":%d,\"max_regadas\":%d,\"bomba\":%s,"
      "\"fase_restante_ms\":%lu,\"fase_total_ms\":%lu,"
      "\"rssi\":%d,\"uptime_s\":%lu,\"umbral_hum_crit\":%d,"
      "\"umbral_luz\":%d,\"umbral_temp\":%.1f,\"seq\":%lu}",
      stateToString(stateSnap),
      motivoSnap,
      humPctSnap,
      tempSnap,
      luzActiva,
      fuenteLuz,
      ciclosSnap,
      MAX_CICLOS_AGUA,
      bombaActiva ? "true" : "false",
      static_cast<unsigned long>(faseRestanteMs),
      static_cast<unsigned long>(faseTotalMs),
      rssi,
      static_cast<unsigned long>(uptimeS),
      umbralCritSnap,
      LUZ_ALTA_UMBRAL,
      TEMPERATURA_ALTA_C,
      static_cast<unsigned long>(seq));

  if (written < 0 || static_cast<size_t>(written) >= sizeof(jsonBuffer)) {
    Serial.printf("[MQTT TX] ERROR: JSON truncado (%d bytes)\n", written);
    return;
  }

  bool ok = mqttClient.publish(TOPIC_SENSORES, jsonBuffer);
  Serial.printf("[MQTT TX] %s -> %s\n", ok ? "OK" : "FAIL", jsonBuffer);
}

// ============================================================================
// PUNTO DE ENTRADA
// ============================================================================
void setup() {
  Serial.begin(115200);
  dht.begin();

  pinMode(PIN_BOMBA,  OUTPUT);
  pinMode(PIN_RESET,  INPUT_PULLDOWN);
  pinMode(PIN_RED,    OUTPUT);
  pinMode(PIN_GREEN,  OUTPUT);
  pinMode(PIN_BLUE,   OUTPUT);
  pinMode(PIN_BUZZER, OUTPUT);

  setBomba(false);
  setBuzzer(false);
  setRgbColor(true, true, false); // Inicia en Monitoreo (Amarillo)

  int initHumAdc   = readAdcAvg(PIN_HUMEDAD);
  ultimaHumedadPct = map(constrain(initHumAdc, 0, 4095), 0, 4095, 0, 100);
  ultimaLuzLocal   = readAdcAvg(PIN_LUZ);

  setupWiFi();
  mqttClient.setServer(MQTT_BROKER, MQTT_PORT);
  mqttClient.setBufferSize(512);
  mqttClient.setCallback(onMqttMessage);

  eventQueue     = xQueueCreate(EVENT_QUEUE_LEN, sizeof(EventMessage));
  stateMutex     = xSemaphoreCreateMutex();
  riegoTimer     = xTimerCreate("RiegoTimer", pdMS_TO_TICKS(RIEGO_MS), pdFALSE, nullptr, onRiegoTimerCallback);
  absorcionTimer = xTimerCreate("AbsorcionTimer", pdMS_TO_TICKS(ABSORCION_MS), pdFALSE, nullptr, onAbsorcionTimerCallback);

  xTaskCreate(taskStateMachine,  "FSM_Task",     3072, nullptr, 2, nullptr);
  xTaskCreate(taskSensorMonitor, "Sensor_Task",  3072, nullptr, 1, nullptr);
}

void loop() {
  ensureWiFiConnected();
  ensureMqttConnected();
  if (mqttClient.connected()) {
    mqttClient.loop();
  }

  static uint32_t lastTelemetry = 0;
  if (millis() - lastTelemetry >= TELEMETRIA_MS) {
    lastTelemetry = millis();
    publishTelemetry();
  }

  vTaskDelay(pdMS_TO_TICKS(25));
}
