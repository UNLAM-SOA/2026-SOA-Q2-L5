package com.nexoriego.iot.notifications;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.nexoriego.iot.core.IoTRepository;
import com.nexoriego.iot.core.MqttContract;

/**
 * BroadcastReceiver nativo para ejecutar "Reset Tanque" desde una accion en la notificacion del sistema.
 */
public class NotificationActionReceiver extends BroadcastReceiver {

    private static final String TAG = "NotifActionReceiver";
    public static final String ACTION_RESET_TANK = "com.nexoriego.iot.ACTION_RESET_TANK";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_RESET_TANK.equals(intent.getAction())) {
            return;
        }
        Log.i(TAG, "Accion de notificacion recibida: Reset Tanque");
        IoTRepository repo = IoTRepository.getInstance();
        repo.init(context.getApplicationContext());
        repo.connectIfNeeded();
        repo.sendCommand(MqttContract.CMD_RESET);
        AlertNotifier.cancelAlert(context.getApplicationContext());
    }
}
