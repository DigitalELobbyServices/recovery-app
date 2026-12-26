
package com.renukai.emilock;

import android.content.Intent;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebChromeClient;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONObject;

import java.util.Locale;

public class EmiGuardUiActivity extends AppCompatActivity {

    private WebView webView;
    private ActivityResultLauncher<Intent> scanLauncher;
    private String currentScanMode = "device";

    private static final String ASSET_ROOT =
            "file:///android_asset/stitch_emiguard_mobile_fintech_ui/";

    private static final String SPLASH_PAGE =
            ASSET_ROOT + "01._splash_screen/code.html";

    private static final String WELCOME_PAGE =
            ASSET_ROOT + "02._welcome_landing/code.html";

    private static final String SCANNER_PAGE =
            ASSET_ROOT + "05._qr_code_scanner/code.html";

    private static final String REGISTRATION_PAGE =
            ASSET_ROOT + "04_registration/code.html";

    private static final String CONSUMER_DASHBOARD_PAGE =
            ASSET_ROOT + "08_consumer_dashboard/code.html";

    private static final String CUSTOMER_PAGE =
            ASSET_ROOT + "07._customer_management/code.html";

    private static final String FUTURE_EMI_PAGE =
            ASSET_ROOT + "09._future_emi_schedule/code.html";

    private static final String PAST_EMI_PAGE =
            ASSET_ROOT + "10._past_emi_history/code.html";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        scanLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == RESULT_OK
                            && result.getData() != null) {

                        String scannedCode = result.getData()
                                .getStringExtra("vendor_key");

                        if (scannedCode != null
                                && !scannedCode.trim().isEmpty()) {

                            sendScanResultToWeb(scannedCode);
                        }
                    }
                }
        );

        webView = new WebView(this);
        setContentView(webView);

        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.getSettings().setAllowFileAccess(true);
        webView.getSettings().setAllowContentAccess(false);
        webView.getSettings().setSupportZoom(false);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsAlert(WebView view, String url, String message,
                                     android.webkit.JsResult result) {
                new androidx.appcompat.app.AlertDialog.Builder(EmiGuardUiActivity.this)
                        .setMessage(message)
                        .setPositiveButton(android.R.string.ok,
                                (dialog, which) -> result.confirm())
                        .setOnCancelListener(dialog -> result.cancel())
                        .show();
                return true;
            }
        });

        webView.addJavascriptInterface(
                new AndroidBridge(),
                "AndroidBridge"
        );

        webView.setWebViewClient(new WebViewClient() {

            @Override
            public boolean shouldOverrideUrlLoading(
                    WebView view,
                    WebResourceRequest request) {

                if (!request.isForMainFrame()) {
                    return false;
                }

                return handleNavigation(
                        request.getUrl().toString()
                );
            }

            @Override
            public boolean shouldOverrideUrlLoading(
                    WebView view,
                    String url) {

                return handleNavigation(url);
            }
        });

        webView.loadUrl(SPLASH_PAGE);
    }

    private boolean handleNavigation(String url) {

        String path = url.toLowerCase(Locale.ROOT);

        if (path.contains("02-welcome")
                || path.contains("welcomelanding")) {

            loadPage(WELCOME_PAGE);
            return true;
        }

        if (path.contains("03-login")
                || path.contains("05-qr-scanner")
                || path.contains("qrcodescanner")
                || path.contains("qr_code_scanner")) {

            loadPage(SCANNER_PAGE);
            return true;
        }

        if (path.contains("08_consumer_dashboard")
                || path.contains("08-consumer-dashboard")) {

            loadPage(CONSUMER_DASHBOARD_PAGE);
            return true;
        }

        if (path.contains("07-customer-management")
                || path.contains("customermanagement")
                || path.contains("08-customer-details")
                || path.contains("12-overdue-review")) {

            loadPage(CUSTOMER_PAGE);
            return true;
        }

        if (path.contains("09-future-emi")
                || path.contains("futureemischedule")) {

            loadPage(FUTURE_EMI_PAGE);
            return true;
        }

        if (path.contains("10-past-emi")
                || path.contains("pastemihistory")) {

            loadPage(PAST_EMI_PAGE);
            return true;
        }

        if (path.contains("06-home-dashboard")) {
            loadPage(WELCOME_PAGE);
            return true;
        }

        if (path.contains("04_registration")
                || path.contains("04-registration")) {

            loadPage(REGISTRATION_PAGE);
            return true;
        }

        if (path.contains("15-support")
                || path.contains("customersupport")
                || path.contains("17-profile-settings")
                || path.contains("profilesettings")
                || path.contains("16-notifications")
                || path.contains("11-device-status")
                || path.contains("14-payment")) {

            showUnavailableMessage();
            return true;
        }

        return false;
    }

    private void loadPage(String page) {
        if (webView != null) {
            webView.loadUrl(page);
        }
    }

    private void showUnavailableMessage() {
        Toast.makeText(
                this,
                "This screen is not included in the current UI.",
                Toast.LENGTH_SHORT
        ).show();
    }

    private void sendScanResultToWeb(String scannedCode) {

        if (webView == null) {
            return;
        }

        String safeCode = JSONObject.quote(scannedCode);
        String safeMode = JSONObject.quote(currentScanMode);

        String javascript =
                "if (window.onNativeScanResult) {" +
                        "window.onNativeScanResult(" +
                        safeCode + "," + safeMode +
                        ");}";

        webView.evaluateJavascript(javascript, null);
    }

    private class AndroidBridge {

        @JavascriptInterface
        public void startScan(String mode) {

            currentScanMode = "loan".equalsIgnoreCase(mode)
                    ? "loan"
                    : "device";

            runOnUiThread(() -> {

                Intent intent = new Intent(
                        EmiGuardUiActivity.this,
                        VendorScanActivity.class
                );

                scanLauncher.launch(intent);
            });
        }
    }

    @Override
    public void onBackPressed() {

        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {

        if (webView != null) {
            webView.removeJavascriptInterface("AndroidBridge");
            webView.destroy();
            webView = null;
        }

        super.onDestroy();
    }
}
