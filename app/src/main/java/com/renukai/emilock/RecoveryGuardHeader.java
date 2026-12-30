package com.renukai.emilock;

import android.graphics.Color;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;

import androidx.annotation.LayoutRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

final class RecoveryGuardHeader {
    private RecoveryGuardHeader() {
    }

    static void setContentView(AppCompatActivity activity, @LayoutRes int layout) {
        Window window = activity.getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        if (Build.VERSION.SDK_INT < 35) {
            window.setStatusBarColor(Color.TRANSPARENT);
        }

        activity.setContentView(layout);
        FrameLayout content = activity.findViewById(android.R.id.content);
        View screen = content.getChildAt(0);
        WindowCompat.getInsetsController(window, content).setAppearanceLightStatusBars(true);

        View statusBarBackground = new View(activity);
        statusBarBackground.setBackgroundColor(activity.getColor(R.color.emiguard_primary_container));
        statusBarBackground.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams statusBarSize =
                new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0, Gravity.TOP);
        content.addView(statusBarBackground, statusBarSize);

        int leftPadding = screen.getPaddingLeft();
        int topPadding = screen.getPaddingTop();
        int rightPadding = screen.getPaddingRight();
        int bottomPadding = screen.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(content, (view, windowInsets) -> {
            Insets safeArea = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            screen.setPadding(leftPadding + safeArea.left, topPadding + safeArea.top,
                    rightPadding + safeArea.right, bottomPadding + safeArea.bottom);
            if (statusBarSize.height != safeArea.top) {
                statusBarSize.height = safeArea.top;
                statusBarBackground.setLayoutParams(statusBarSize);
            }
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(content);
    }
}
