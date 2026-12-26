package com.renukai.emilock;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class EmiOverlayLock {

    private static View overlayView;
    private static WindowManager windowManager;

    private EmiOverlayLock() {
    }

    public static void show(Context context) {
        Context appContext = context.getApplicationContext();

        if (!android.provider.Settings.canDrawOverlays(appContext)) {
            return;
        }

        if (overlayView != null) {
            return;
        }

        windowManager = (WindowManager)
                appContext.getSystemService(Context.WINDOW_SERVICE);

        if (windowManager == null) {
            return;
        }

        LinearLayout layout = new LinearLayout(appContext);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        layout.setPadding(48, 48, 48, 48);
        layout.setBackgroundColor(0xEE202020);

        TextView title = new TextView(appContext);
        title.setText("EMI PAYMENT PENDING");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(23);
        title.setGravity(Gravity.CENTER);

        TextView message = new TextView(appContext);
        message.setText(
                "Please check your EMI payment status in EMIGuard."
        );
        message.setTextColor(0xFFFFFFFF);
        message.setTextSize(16);
        message.setGravity(Gravity.CENTER);
        message.setPadding(0, 24, 0, 24);

        Button openButton = new Button(appContext);
        openButton.setText("Open EMI Guard");
        openButton.setOnClickListener(v -> {
            android.content.Intent intent =
                    new android.content.Intent(appContext, LockActivity.class);
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            appContext.startActivity(intent);
        });

        Button closeButton = new Button(appContext);
        closeButton.setText("Dismiss");
        closeButton.setOnClickListener(v -> hide());

        layout.addView(title);
        layout.addView(message);
        layout.addView(openButton);
        layout.addView(closeButton);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams params =
                new WindowManager.LayoutParams(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        type,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT
                );

        params.gravity = Gravity.CENTER;

        try {
            windowManager.addView(layout, params);
            overlayView = layout;
        } catch (RuntimeException e) {
            overlayView = null;
            android.util.Log.e("EmiOverlayLock", "Overlay addView failed", e);
        }
    }

    public static void hide() {
        if (windowManager != null && overlayView != null) {
            try {
                windowManager.removeView(overlayView);
            } catch (RuntimeException ignored) {
            }
        }

        overlayView = null;
        windowManager = null;
    }
}