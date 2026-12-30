package com.renukai.emilock;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.util.Map;

// Firebase manages registration. This service displays messages delivered to this app.
@SuppressWarnings("MissingFirebaseInstanceTokenRefresh")
public final class EmiPushNotificationService extends FirebaseMessagingService {
    static final int NOTIFICATION_ID = 4102;

    static void createChannel(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    context.getString(R.string.emi_push_channel_id),
                    context.getString(R.string.emi_push_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT);
            channel.setLockscreenVisibility(NotificationCompat.VISIBILITY_PRIVATE);
            NotificationManagerCompat.from(context).createNotificationChannel(channel);
        }
    }

    @Override
    public void onMessageReceived(@NonNull RemoteMessage message) {
        display(this, message);
    }

    static void display(Context context, RemoteMessage message) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return;

        NotificationManagerCompat notifications = NotificationManagerCompat.from(context);
        if (!notifications.areNotificationsEnabled()) return;

        Map<String, String> data = message.getData();
        RemoteMessage.Notification notification = message.getNotification();
        String title = notification == null ? data.get("title") : notification.getTitle();
        String body = notification == null ? data.get("body") : notification.getBody();
        if (TextUtils.isEmpty(body)) body = data.get("message");
        if (notification == null && TextUtils.isEmpty(title) && TextUtils.isEmpty(body)
                && !"emi_reminder".equals(data.get("type"))) return;

        String displayTitle = TextUtils.isEmpty(title) ? context.getString(R.string.app_name) : title;
        String displayBody = TextUtils.isEmpty(body) ? context.getString(R.string.emi_push_default_body) : body;

        createChannel(context);
        Intent intent = new Intent(context, SplashActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openApp = PendingIntent.getActivity(context, NOTIFICATION_ID, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        try {
            notifications.notify(message.getMessageId(), NOTIFICATION_ID,
                    new NotificationCompat.Builder(context, context.getString(R.string.emi_push_channel_id))
                            .setSmallIcon(R.drawable.ic_shield_check)
                            .setContentTitle(displayTitle)
                            .setContentText(displayBody)
                            .setStyle(new NotificationCompat.BigTextStyle().bigText(displayBody))
                            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                            .setContentIntent(openApp)
                            .setAutoCancel(true)
                            .build());
        } catch (SecurityException ignored) {
            // Notification permission can change while a message is being handled.
        }
    }
}
