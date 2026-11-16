package com.nexoriego.iot;

import android.app.Application;

import com.google.android.material.color.DynamicColors;
import com.nexoriego.iot.core.IoTRepository;
import com.nexoriego.iot.notifications.AlertNotifier;

/**
 * Inicializa Material You (DynamicColors en Android 12+), canal de notificaciones,
 * NetworkCallback y cache local.
 */
public class NexoRiegoApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        DynamicColors.applyToActivitiesIfAvailable(this);
        AlertNotifier.ensureChannel(this);
        IoTRepository repo = IoTRepository.getInstance();
        repo.init(this);
        repo.connectIfNeeded();
        repo.syncEdgeCloud();
    }
}
