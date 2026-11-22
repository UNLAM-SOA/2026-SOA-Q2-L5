package com.nexoriego.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.json.JSONException;
import org.json.JSONObject;

public class MainActivity extends AppCompatActivity {

    private static final String KEY_ESTADO_ANTERIOR = "estado_anterior";

    private MqttHandler mqttHandler;

    private TextView temperatura;
    private TextView humedad;
    private TextView luz;
    private TextView estado;
    private ImageView ivPlanta;
    private String estadoAnterior = "Monitoreo";
    private MediaPlayer mediaPlayer;

    private final ReceptorOperacion receiver = new ReceptorOperacion();
    private final ConnectionLost connectionLost = new ConnectionLost();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);

        if (savedInstanceState != null) {
            estadoAnterior = savedInstanceState.getString(KEY_ESTADO_ANTERIOR, "Monitoreo");
        }

        temperatura = findViewById(R.id.tvTemperatura);
        humedad = findViewById(R.id.tvHumedad);
        luz = findViewById(R.id.tvLuz);
        estado = findViewById(R.id.tvEstado);
        ivPlanta = findViewById(R.id.ivPlanta);

        estado.setText(estadoAnterior);
        ivPlanta.setImageResource(obtenerImagenEstado(estadoAnterior));

        findViewById(R.id.cvLuz).setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, SensorActivity.class);
            startActivity(intent);
        });

        Button btnForzarRiego = findViewById(R.id.btnForzarRiego);
        btnForzarRiego.setOnClickListener(v -> enviarComandoRiego("regar"));

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        mqttHandler = MqttHandler.getInstance(this);
        connect();
        configurarBroadcastReceiver();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(KEY_ESTADO_ANTERIOR, estadoAnterior);
    }

    private void enviarComandoRiego(String payload) {
        if (mqttHandler != null && mqttHandler.isConnected()) {
            mqttHandler.publish(ConfigMQTT.TOPIC_COMANDOS, payload);
            Toast.makeText(this, "Comando de riego enviado", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "Sin conexión MQTT. Reintentando...", Toast.LENGTH_SHORT).show();
            connect();
        }
    }

    private void connect() {
        if (mqttHandler != null) {
            mqttHandler.connect(ConfigMQTT.MQTT_SERVER, ConfigMQTT.CLIENT_ID);
            mqttHandler.subscribe(ConfigMQTT.TOPIC_SENSORES);
        }
    }

    private void configurarBroadcastReceiver() {
        IntentFilter filterReceive = new IntentFilter(MqttHandler.ACTION_DATA_RECEIVE);
        IntentFilter filterConnectionLost = new IntentFilter(MqttHandler.ACTION_CONNECTION_LOST);

        ContextCompat.registerReceiver(this, receiver, filterReceive, ContextCompat.RECEIVER_NOT_EXPORTED);
        ContextCompat.registerReceiver(this, connectionLost, filterConnectionLost, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    private void liberarMediaPlayer() {
        if (mediaPlayer != null) {
            try {
                mediaPlayer.release();
            } catch (IllegalStateException ignored) {
            }
            mediaPlayer = null;
        }
    }

    @Override
    protected void onDestroy() {
        liberarMediaPlayer();
        if (isFinishing() && mqttHandler != null) {
            mqttHandler.disconnect();
        }
        super.onDestroy();
        try {
            unregisterReceiver(receiver);
            unregisterReceiver(connectionLost);
        } catch (IllegalArgumentException ignored) {
        }
    }

    public class ConnectionLost extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            Toast.makeText(getApplicationContext(), "Conexión perdida. Reconectando...", Toast.LENGTH_SHORT).show();
        }
    }

    public class ReceptorOperacion extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            String msgJson = intent.getStringExtra("msgJson");
            if (msgJson == null) {
                return;
            }
            try {
                JSONObject json = new JSONObject(msgJson);
                if (json.has("temperatura")) {
                    String tempStr = json.getString("temperatura").trim();
                    if (tempStr.isEmpty() || tempStr.equalsIgnoreCase("nan") || tempStr.equals("--")) {
                        temperatura.setText("-- °C");
                    } else {
                        temperatura.setText(tempStr + " °C");
                    }
                }
                if (json.has("humedad")) {
                    try {
                        double raw = Double.parseDouble(json.getString("humedad"));
                        if (!Double.isNaN(raw)) {
                            int humedadValue = (int) Math.round((raw / 4095.0) * 100.0);
                            humedadValue = Math.max(0, Math.min(100, humedadValue));
                            humedad.setText(humedadValue + " %");
                        }
                    } catch (NumberFormatException ignored) {
                        humedad.setText("-- %");
                    }
                }
                if (json.has("luz")) {
                    luz.setText(json.getString("luz") + " lx");
                }
                if (json.has("estado")) {
                    String estadoStr = json.getString("estado");
                    if (!estadoStr.equals(estadoAnterior)) {
                        estadoAnterior = estadoStr;
                        estado.setText(estadoStr);
                        actualizarImagenPlanta(estadoStr);
                    }
                }
            } catch (JSONException e) {
                e.printStackTrace();
            }
        }
    }

    private int obtenerImagenEstado(String estadoStr) {
        if (estadoStr == null) {
            return R.drawable.monitoreo;
        }
        switch (estadoStr) {
            case "Riego":
                return R.drawable.regar;
            case "Falta de agua":
                return R.drawable.falta_agua;
            case "Absorcion":
                return R.drawable.absorcion;
            default:
                return R.drawable.monitoreo;
        }
    }

    private void actualizarImagenPlanta(String estadoStr) {
        if (ivPlanta == null || estadoStr == null) {
            return;
        }

        final int imagenFinal = obtenerImagenEstado(estadoStr);

        liberarMediaPlayer();
        mediaPlayer = MediaPlayer.create(this, R.raw.sonido_cambio_estado);
        if (mediaPlayer != null) {
            mediaPlayer.setOnCompletionListener(mp -> {
                mp.release();
                if (mediaPlayer == mp) {
                    mediaPlayer = null;
                }
            });
            mediaPlayer.start();
        }

        ivPlanta.animate().alpha(0f).setDuration(300).withEndAction(() -> {
            ivPlanta.setImageResource(imagenFinal);
            ivPlanta.animate().alpha(1f).setDuration(300);
        });
    }
}
