#include <Arduino.h>
#include <DHT.h>
#include <PubSubClient.h>
#include <WiFi.h>
#include <freertos/FreeRTOS.h>
#include <freertos/semphr.h>
#include <freertos/timers.h>

// Definición de pines
#define PIN_HUMEDAD 34 // Potenciómetro (Humedad del suelo)
#define PIN_LUZ 35     // LDR (Luz ambiental)
#define PIN_DHT 14     // Sensor DHT22 (Temperatura)
#define PIN_RESET 26   // Botón de Reset
#define PIN_BOMBA 19   // Salida/LED para la bomba de agua
#define PIN_RED 2
#define PIN_GREEN 4
#define PIN_BLUE 5
#define PIN_BUZZER 15
#define DHTTYPE DHT22

#define HUMEDAD_MIN (4095 * 0.4) // 40. El rango es de 0 a 4095.
#define HUMEDAD_MED (4095 * 0.5) // 50
#define TEMPERATURA_ALTA 30
#define LUZ_ALTA 715
#define TIEMPO_TIMER_RIEGO 2000
#define TIEMPO_TIMER_ABSORCION 3000
#define MAX_REGADAS 3
#define PRIORIDAD 1
#define SIZE_QUEUE 10

enum Estado { Monitoreo, Falta_agua, Riego, Absorcion };

enum Evento {
  Poca_agua,
  Reset_presionado,
  Necesita_riego,
  Fin_riego,
  Fin_absorcion
};

DHT dht(PIN_DHT, DHTTYPE);
Estado estadoActual = Monitoreo;

// Credenciales WiFi (Wokwi) y MQTT (EMQX)
const char *ssid = "ClaroSM";
const char *password = "48575443";
const char *mqtt_server = "broker.emqx.io";

WiFiClient espClient;
PubSubClient client(espClient);

// Nombres de los temas (topics)
const char *topic_sensores = "soa/grupo05/nexoriego/sensores";
const char *topic_comandos = "soa/grupo05/nexoriego/comandos";

// -1 = usar LDR fisico | >= 0 = usar sensor de Android
int luz_android = -1;
// usamos un contador para evitar que el sistema prenda la bomba infinidamente, para evitar quemar la bomba.
int contador_regadas = 0;

// Handles para luego apuntar a las tareas
TaskHandle_t handleLEDBuzzer = NULL;
QueueHandle_t colaEventos;
SemaphoreHandle_t mutexContador = NULL;
// Handles para los temporizadores
TimerHandle_t timerRiego = NULL;
TimerHandle_t timerAbsorcion = NULL;

// Prototipos de funciones
void FSM(Evento eventoActual);
String estadoToString(Estado estado);
void notificarEstadoVisual(Estado nuevoEstado);

void iniciarRiego();
void finalizarRiego();
bool verificarRegadas();
void sumarRegada();
void resetearRegadas();
bool verificarSensoresSueloTemp();

void encenderBomba();
void detenerBomba();
void setColor(int r, int g, int b);
void prenderBuzzer();
void apagarBuzzer();

void callback(char *topic, byte *payload, unsigned int length);
void reconnect();

// ============================================================================
// Sección MQTT
// ============================================================================

void callback(char *topic, byte *payload, unsigned int length) {
  String mensaje = "";
  for (int i = 0; i < length; i++) {
    mensaje += (char)payload[i];
  }
  Serial.print("Mensaje recibido [");
  Serial.print(topic);
  Serial.print("]: ");
  Serial.println(mensaje);

  // Si recibo la orden desde MyMQTT, disparamos el riego en la FSM
  if (mensaje == "regar") {
    Evento e = Necesita_riego;
    xQueueSend(colaEventos, &e, 0);
    Serial.println("Comando remoto: forzando riego.......");
  }
  if (mensaje.startsWith("luz:")) {
    luz_android = mensaje.substring(4).toInt();
  }
}

void reconnect() {
  while (!client.connected()) {
    Serial.print("Intentando conexión MQTT...");
    String clientId = "ESP32-Riego-";
    clientId += String(random(0xffff), HEX); // ID aleatorio

    if (client.connect(clientId.c_str())) {
      Serial.println("Conectado al broker!");
      // Nos suscribimos al tema de comandos
      client.subscribe(topic_comandos);
    } else {
      Serial.print("Fallo, rc=");
      Serial.print(client.state());
      Serial.println(" reintentando en 5 segundos");
      vTaskDelay(pdMS_TO_TICKS(5000));
    }
  }
}

// ============================================================================
// Sección de temporizadores y tareas FreeRTOS
// ============================================================================

void callbackTimerRiego(TimerHandle_t xTimer) {
  Evento e = Fin_riego;
  xQueueSend(colaEventos, &e, 0);
}

void callbackTimerAbsorcion(TimerHandle_t xTimer) {
  Evento e = Fin_absorcion;
  xQueueSend(colaEventos, &e, 0);
}

void tareaWifi(void *parameter) {
  for(;;) {
    if(WiFi.status() != WL_CONNECTED) {
        WiFi.begin(ssid, password);
        while (WiFi.status() != WL_CONNECTED) {
            vTaskDelay(pdMS_TO_TICKS(500));
        }
        Serial.println("Conectado a WiFi");
    }
    // Verificamos cada 10s si la conexión sigue activa
    vTaskDelay(pdMS_TO_TICKS(10000));
  }
}

void tareaFSM(void *parameter) {
  Evento evento_recibido;
  while (1) {
    xQueueReceive(colaEventos, &evento_recibido, portMAX_DELAY);
    FSM(evento_recibido);
  }
}

void tareaGetEvent(void *parameter) {
  Evento eventoActual;
  while (1) {
    bool enviarEvento = false;

    if (digitalRead(PIN_RESET) == HIGH) {
      eventoActual = Reset_presionado;
      enviarEvento = true;
    } else if (verificarRegadas()) {
      eventoActual = Poca_agua;
      enviarEvento = true;
    } else if (verificarSensoresSueloTemp()) {
      eventoActual = Necesita_riego;
      enviarEvento = true;
    }

    // Solo hacemos xQueueSend si hay un evento, evitamos saturar la cola.
    if (enviarEvento) xQueueSend(colaEventos, &eventoActual, pdMS_TO_TICKS(100));
    
    vTaskDelay(pdMS_TO_TICKS(500));
  }
}
//revisar
void tareaLEDBuzzer(void *parameter) {
  uint32_t valorRecibido = Monitoreo;
  xTaskNotifyWait(0, 0, &valorRecibido, portMAX_DELAY);

  for (;;) {
    switch ((Estado)valorRecibido) {
    case Monitoreo:
      apagarBuzzer();
      for (int i = 0; i <= 255; i += 5) {
        setColor(0, i, 0); // verde
        if (xTaskNotifyWait(0, 0, &valorRecibido, pdMS_TO_TICKS(15)) ==
            pdTRUE) {
          break;
        }
      }
      if ((Estado)valorRecibido != Monitoreo) {
        break;
      }
      for (int i = 255; i >= 0; i -= 5) {
        setColor(0, i, 0); // verde
        if (xTaskNotifyWait(0, 0, &valorRecibido, pdMS_TO_TICKS(15)) ==
            pdTRUE) {
          break;
        }
      }
      break;

    case Falta_agua:
      setColor(255, 0, 0); // rojo
      prenderBuzzer();
      if (xTaskNotifyWait(0, 0, &valorRecibido, pdMS_TO_TICKS(200)) == pdTRUE) {
        apagarBuzzer();
        break;
      }

      setColor(0, 0, 0); // apagado
      apagarBuzzer();
      xTaskNotifyWait(0, 0, &valorRecibido, pdMS_TO_TICKS(200));
      break;

    case Riego:
      apagarBuzzer();
      setColor(0, 0, 255); // azul
      xTaskNotifyWait(0, 0, &valorRecibido, portMAX_DELAY);
      break;

    case Absorcion:
      apagarBuzzer();
      setColor(255, 255, 0); // amarillo brillante
      if (xTaskNotifyWait(0, 0, &valorRecibido, pdMS_TO_TICKS(500)) == pdTRUE) {
        break;
      }
      setColor(50, 50, 0); // amarillo tenue
      xTaskNotifyWait(0, 0, &valorRecibido, pdMS_TO_TICKS(500));
      break;
    }
  }
}

// ============================================================================
// Helpers contador de regadas y sensores
// ============================================================================

bool verificarRegadas() {
  xSemaphoreTake(mutexContador, portMAX_DELAY);
  bool tanqueVacio = (contador_regadas >= MAX_REGADAS);
  xSemaphoreGive(mutexContador);
  return tanqueVacio;
}

void sumarRegada() {
  xSemaphoreTake(mutexContador, portMAX_DELAY);
  contador_regadas++;
  xSemaphoreGive(mutexContador);
}

void resetearRegadas() {
  xSemaphoreTake(mutexContador, portMAX_DELAY);
  contador_regadas = 0;
  xSemaphoreGive(mutexContador);
}

bool verificarSensoresSueloTemp() {
  int humedadSuelo = 4095 - analogRead(PIN_HUMEDAD);
  float temp = dht.readTemperature();
  int luz = (luz_android != -1) ? luz_android : analogRead(PIN_LUZ);

  // Imprimir por monitor serie para debug
  Serial.print("Humedad: ");
  Serial.print(humedadSuelo);
  Serial.print(" | Temp: ");
  Serial.print(temp);
  Serial.print("C | Luz: ");
  Serial.println(luz);

  if (humedadSuelo < HUMEDAD_MIN) {
    return true;
  }
  if (humedadSuelo < HUMEDAD_MED && temp > TEMPERATURA_ALTA && luz > LUZ_ALTA) {
    return true;
  }
  return false;
}

void encenderBomba() { digitalWrite(PIN_BOMBA, HIGH); }

void detenerBomba() { digitalWrite(PIN_BOMBA, LOW); }

void prenderBuzzer(){ digitalWrite(PIN_BUZZER, LOW); }

void apagarBuzzer(){ digitalWrite(PIN_BUZZER, HIGH); }

void setColor(int r, int g, int b) {
  analogWrite(PIN_RED, r);
  analogWrite(PIN_GREEN, g);
  analogWrite(PIN_BLUE, b);
}

void notificarEstadoVisual(Estado nuevoEstado) {
  if (handleLEDBuzzer != NULL) {
    xTaskNotify(
      handleLEDBuzzer, (uint32_t)nuevoEstado, eSetValueWithOverwrite
    );
  }
}

// ============================================================================
// Sección FSM y Helpers
// ============================================================================

void FSM(Evento eventoActual) {
  switch (estadoActual) {

    case Monitoreo:
      switch (eventoActual) {
        case Poca_agua:
          Serial.println(">>> TRANSICION: Se quedo sin agua. Presionar el boton de RESET");
          estadoActual = Falta_agua;
          notificarEstadoVisual(estadoActual);
          break;
        case Necesita_riego:
          iniciarRiego();
          estadoActual = Riego;
          notificarEstadoVisual(estadoActual);
          break;
        default:
          break;
      }
      break;

    case Falta_agua:
      switch (eventoActual) {
        case Reset_presionado:
          resetearRegadas();
          estadoActual = Monitoreo;
          notificarEstadoVisual(estadoActual);
          break;
        default:
          break;
      }
    break;

    case Riego:
      switch (eventoActual) {
        case Fin_riego:
          finalizarRiego();
          estadoActual = Absorcion;
          notificarEstadoVisual(estadoActual);
          break;
        default:
          break;
      }
    break;

    case Absorcion:
      switch (eventoActual) {
        case Fin_absorcion:
          estadoActual = Monitoreo;
          notificarEstadoVisual(estadoActual);
          break;
        default:
          break;
      }
      break;

    default:
      break;
  }
}

void iniciarRiego() {
  encenderBomba();
  Serial.println(">>> TRANSICION: Entrando a RIEGO. Bomba ENCENDIDA.");
  if (timerRiego != NULL) {
    xTimerStart(timerRiego, 0);
  }
}

void finalizarRiego() {
  detenerBomba();
  sumarRegada();
  Serial.println(">>> TRANSICION: Entrando a ABSORCION. Bomba APAGADA.");
  if (timerAbsorcion != NULL) {
    xTimerStart(timerAbsorcion, 0);
  }
}

String estadoToString(Estado estado) {
  switch (estado) {
  case Monitoreo:
    return "Monitoreo";
  case Falta_agua:
    return "Falta de agua";
  case Riego:
    return "Riego";
  case Absorcion:
    return "Absorcion";
  default:
    return "Desconocido";
  }
}

void setup() {
  Serial.begin(115200);
  dht.begin();

  pinMode(PIN_BOMBA, OUTPUT);
  pinMode(PIN_RESET, INPUT);
  pinMode(PIN_GREEN, OUTPUT);
  pinMode(PIN_RED, OUTPUT);
  pinMode(PIN_BLUE, OUTPUT);
  pinMode(PIN_BUZZER, OUTPUT);

  detenerBomba();
  analogWrite(PIN_RED, 0);
  analogWrite(PIN_GREEN, 0);
  analogWrite(PIN_BLUE, 0);
  apagarBuzzer();

  colaEventos = xQueueCreate(SIZE_QUEUE, sizeof(Evento));
  mutexContador = xSemaphoreCreateMutex();

  timerRiego = xTimerCreate(
    "TimerRiego", pdMS_TO_TICKS(TIEMPO_TIMER_RIEGO), pdFALSE, NULL, callbackTimerRiego
  );
  timerAbsorcion = xTimerCreate(
    "TimerAbsorcion", pdMS_TO_TICKS(TIEMPO_TIMER_ABSORCION), pdFALSE, NULL, callbackTimerAbsorcion
  );

  xTaskCreate(tareaWifi, "WiFi", 4096, NULL, PRIORIDAD, NULL);
  xTaskCreate(tareaGetEvent, "GetEvent", 2048, NULL, PRIORIDAD, NULL);
  xTaskCreate(tareaFSM, "FSM", 4096, NULL, PRIORIDAD, NULL);
  xTaskCreate(tareaLEDBuzzer, "LEDBuzzer", 4096, NULL, PRIORIDAD, &handleLEDBuzzer);

  notificarEstadoVisual(Monitoreo);

  client.setServer(mqtt_server, 1883);
  client.setCallback(callback);
}

void loop() {
  if (!client.connected()) {
    reconnect();
  }
  client.loop(); // Mantiene la conexión MQTT viva y revisa mensajes entrantes

  // Publicar el estado de los sensores cada 5 segundos
  static unsigned long lastMsg = 0;
  unsigned long now = millis();
  if (now - lastMsg > 5000) {
    lastMsg = now;

    // preparo el mensaje
    float temp = dht.readTemperature();
    String payload = "{\"temperatura\":\"" +
                     (isnan(temp) ? String("--") : String(temp)) + "\"," +
                     "\"humedad\":\"" +
                     String(4095 - analogRead(PIN_HUMEDAD)) + "\"," + "\"luz\":\"" +
                     String(analogRead(PIN_LUZ)) + "\"," + "\"estado\":\"" +
                     estadoToString(estadoActual) + "\"}";

    client.publish(topic_sensores, payload.c_str());
  }

  // Ceder tiempo a otras tareas
  vTaskDelay(pdMS_TO_TICKS(50));
}
