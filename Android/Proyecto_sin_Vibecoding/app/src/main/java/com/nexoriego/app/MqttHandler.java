package com.nexoriego.app;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MqttHandler implements MqttCallbackExtended {

    private static final String TAG = "MqttHandler";
    public static final String ACTION_DATA_RECEIVE = "com.nexoriego.app.intent.action.DATA_RECEIVE";
    public static final String ACTION_CONNECTION_LOST = "com.nexoriego.app.intent.action.CONNECTION_LOST";

    private static volatile MqttHandler instance;

    private final Context mContext;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile MqttClient client;
    private volatile String lastSubscribedTopic;

    public static MqttHandler getInstance(Context context) {
        if (instance == null) {
            synchronized (MqttHandler.class) {
                if (instance == null) {
                    instance = new MqttHandler(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private MqttHandler(Context mContext) {
        this.mContext = mContext;
    }

    public boolean isConnected() {
        MqttClient current = client;
        return current != null && current.isConnected();
    }

    private void closeQuietly() {
        MqttClient current = client;
        client = null;
        if (current != null) {
            try {
                if (current.isConnected()) {
                    current.disconnect();
                }
            } catch (MqttException e) {
                Log.w(TAG, "Error al desconectar cliente MQTT", e);
            }
            try {
                current.close();
            } catch (MqttException e) {
                Log.w(TAG, "Error al cerrar cliente MQTT", e);
            }
        }
    }

    public void connect(String brokerUrl, String clientId) {
        executor.execute(() -> {
            if (isConnected()) {
                return;
            }
            closeQuietly();
            try {
                MqttConnectOptions options = new MqttConnectOptions();
                options.setCleanSession(true);
                options.setAutomaticReconnect(true);
                options.setConnectionTimeout(10);
                options.setKeepAliveInterval(30);

                MqttClient newClient = new MqttClient(brokerUrl, clientId, new MemoryPersistence());
                newClient.setCallback(this);
                newClient.connect(options);
                client = newClient;
            } catch (MqttException e) {
                Log.e(TAG, "Error al conectar al broker MQTT: " + e.getMessage(), e);
            }
        });
    }

    public void disconnect() {
        executor.execute(this::closeQuietly);
    }

    public void publish(String topic, String message) {
        executor.execute(() -> {
            MqttClient current = client;
            if (current != null && current.isConnected()) {
                try {
                    MqttMessage mqttMessage = new MqttMessage(message.getBytes(StandardCharsets.UTF_8));
                    mqttMessage.setQos(1);
                    current.publish(topic, mqttMessage);
                } catch (MqttException e) {
                    Log.e(TAG, "Error al publicar en " + topic, e);
                }
            }
        });
    }

    public void subscribe(String topic) {
        lastSubscribedTopic = topic;
        executor.execute(() -> {
            MqttClient current = client;
            if (current != null && current.isConnected()) {
                try {
                    current.subscribe(topic);
                } catch (MqttException e) {
                    Log.e(TAG, "Error al suscribir al tópico: " + topic, e);
                }
            }
        });
    }

    @Override
    public void connectComplete(boolean reconnect, String serverURI) {
        Log.i(TAG, "Conexión MQTT establecida (reconnect=" + reconnect + "): " + serverURI);
        if (reconnect && lastSubscribedTopic != null) {
            subscribe(lastSubscribedTopic);
        }
    }

    @Override
    public void connectionLost(Throwable cause) {
        Log.d(TAG, "Conexión perdida " + (cause != null ? cause.getMessage() : ""));
        Intent i = new Intent(ACTION_CONNECTION_LOST);
        i.setPackage(mContext.getPackageName());
        mContext.sendBroadcast(i);
    }

    @Override
    public void messageArrived(String topic, MqttMessage message) {
        String msgJson = message.toString();

        Intent i = new Intent(ACTION_DATA_RECEIVE);
        i.putExtra("msgJson", msgJson);
        i.putExtra("topic", topic);
        i.setPackage(mContext.getPackageName());
        mContext.sendBroadcast(i);
    }

    @Override
    public void deliveryComplete(IMqttDeliveryToken token) {

    }
}
