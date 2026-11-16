package com.nexoriego.iot.notifications;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.nexoriego.iot.R;
import com.nexoriego.iot.ui.DashboardActivity;

/**
 * Gestor de notificaciones nativas con PendingIntent interactivo (Reset Tanque directo desde la barra).
 */
public final class AlertNotifier {

    private static final String TAG = "AlertNotifier";
    public static final String CHANNEL_ID = "nexoriego_alerts";
    public static final int NOTIF_ID_ALERT = 1001;

    private AlertNotifier() {}

    public static void ensureChannel(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Alertas de Riego y Tanque",
                    NotificationManager.IMPORTANCE_HIGH
            );
            channel.setDescription("Avisos criticos cuando el tanque queda sin agua o el nodo Edge reporta estres hidrico.");
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    public static boolean canPostNotifications(@NonNull Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled();
    }

    public static void notifyCritical(@NonNull Context appContext,
                                      @NonNull String title,
                                      @NonNull String body,
                                      boolean includeTankResetAction) {
        ensureChannel(appContext);
        if (!canPostNotifications(appContext)) {
            Log.d(TAG, "Permiso de notificaciones no otorgado; omitiendo notificacion del sistema.");
            return;
        }

        Intent openIntent = new Intent(appContext, DashboardActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                appContext,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_water_drop_24)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setAutoCancel(true)
                .setContentIntent(openPending);

        if (includeTankResetAction) {
            Intent resetIntent = new Intent(appContext, NotificationActionReceiver.class);
            resetIntent.setAction(NotificationActionReceiver.ACTION_RESET_TANK);
            PendingIntent resetPending = PendingIntent.getBroadcast(
                    appContext,
                    1,
                    resetIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );
            builder.addAction(R.drawable.ic_refresh_24, "Reset Tanque", resetPending);
        }

        try {
            NotificationManagerCompat.from(appContext).notify(NOTIF_ID_ALERT, builder.build());
        } catch (SecurityException e) {
            Log.w(TAG, "SecurityException al publicar notificacion", e);
        }
    }

    public static void cancelAlert(@NonNull Context appContext) {
        NotificationManagerCompat.from(appContext).cancel(NOTIF_ID_ALERT);
    }
}
