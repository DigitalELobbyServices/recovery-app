
package com.renukai.emilock;

import android.content.Context;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Locale;

public final class EmiUpdateDownloader {

    private static final String TAG = "EmiUpdateDownloader";

    private static final String RELEASE_HOST = "github.com";
    private static final String RELEASE_CDN_HOST =
            "release-assets.githubusercontent.com";

    private static final int CONNECT_TIMEOUT = 20000;
    private static final int READ_TIMEOUT = 30000;

    private static final long MAX_APK_SIZE =
            200L * 1024L * 1024L;

    private static final int MAX_REDIRECTS = 5;

    private EmiUpdateDownloader() {
    }

    public static File download(
            Context context,
            EmiUpdateServer.UpdateInfo updateInfo
    ) throws Exception {

        if (context == null || updateInfo == null) {
            throw new IllegalArgumentException(
                    "Invalid download request"
            );
        }

        if (updateInfo.apkUrl == null
                || updateInfo.sha256 == null
                || !updateInfo.sha256.matches("(?i)[0-9a-f]{64}")) {

            throw new IOException(
                    "Invalid APK URL or SHA-256 checksum"
            );
        }

        URL currentUrl = new URL(updateInfo.apkUrl);

        validateHttpsUrl(currentUrl);

        Context appContext = context.getApplicationContext();

        if (appContext == null) {
            appContext = context;
        }

        HttpURLConnection connection = null;
        File apkFile = null;

        try {

            int redirectCount = 0;

            while (true) {

                validateHttpsUrl(currentUrl);

                connection = (HttpURLConnection)
                        currentUrl.openConnection();

                connection.setRequestMethod("GET");
                connection.setConnectTimeout(CONNECT_TIMEOUT);
                connection.setReadTimeout(READ_TIMEOUT);
                connection.setInstanceFollowRedirects(false);
                connection.setUseCaches(false);

                connection.setRequestProperty(
                        "Accept",
                        "application/vnd.android.package-archive"
                );

                connection.setRequestProperty(
                        "Accept-Encoding",
                        "identity"
                );

                int responseCode = connection.getResponseCode();

                if (isRedirect(responseCode)) {

                    if (redirectCount >= MAX_REDIRECTS) {
                        throw new IOException(
                                "Too many APK download redirects"
                        );
                    }

                    String location =
                            connection.getHeaderField("Location");

                    if (location == null
                            || location.trim().isEmpty()) {

                        throw new IOException(
                                "Redirect location is missing"
                        );
                    }

                    URL redirectedUrl =
                            new URL(currentUrl, location);

                    validateHttpsUrl(redirectedUrl);

                    connection.disconnect();
                    connection = null;

                    currentUrl = redirectedUrl;
                    redirectCount++;

                    continue;
                }

                if (responseCode != HttpURLConnection.HTTP_OK) {
                    throw new IOException(
                            "APK download failed. HTTP: "
                                    + responseCode
                    );
                }

                break;
            }

            long contentLength =
                    connection.getContentLengthLong();

            if (contentLength > MAX_APK_SIZE) {
                throw new IOException("APK file is too large");
            }

            File updateDirectory = new File(
                    appContext.getCacheDir(),
                    "app_updates"
            );

            if (!updateDirectory.exists()
                    && !updateDirectory.mkdirs()) {

                throw new IOException(
                        "Cannot create update directory"
                );
            }

            if (!updateDirectory.isDirectory()) {
                throw new IOException(
                        "Invalid update directory"
                );
            }

            apkFile = File.createTempFile(
                    "emilock_update_",
                    ".apk",
                    updateDirectory
            );

            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            long totalBytes = 0;

            try (
                    InputStream input = connection.getInputStream();
                    FileOutputStream output =
                            new FileOutputStream(apkFile)
            ) {

                byte[] buffer = new byte[8192];
                int bytesRead;

                while ((bytesRead = input.read(buffer)) != -1) {

                    totalBytes += bytesRead;

                    if (totalBytes > MAX_APK_SIZE) {
                        throw new IOException(
                                "APK exceeds size limit"
                        );
                    }

                    digest.update(buffer, 0, bytesRead);
                    output.write(buffer, 0, bytesRead);
                }

                output.flush();
                output.getFD().sync();
            }

            if (totalBytes <= 0) {
                throw new IOException(
                        "Downloaded APK is empty"
                );
            }

            if (contentLength >= 0
                    && totalBytes != contentLength) {

                throw new IOException(
                        "Incomplete APK download"
                );
            }

            String actualSha256 =
                    toHex(digest.digest());

            String expectedSha256 =
                    updateInfo.sha256.toLowerCase(Locale.ROOT);

            if (!actualSha256.equals(expectedSha256)) {
                throw new IOException(
                        "APK SHA-256 verification failed"
                );
            }

            Log.i(TAG, "APK download successful");
            Log.i(TAG, "SHA-256 verification successful");
            Log.i(TAG, "Downloaded bytes: " + totalBytes);

            return apkFile;

        } catch (Exception e) {

            if (apkFile != null && apkFile.exists()) {

                if (!apkFile.delete()) {
                    Log.w(TAG, "Could not delete incomplete APK");
                }
            }

            Log.e(TAG, "APK download failed", e);

            throw e;

        } finally {

            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static void validateHttpsUrl(URL url)
            throws IOException {

        if (url == null
                || !"https".equalsIgnoreCase(url.getProtocol())
                || url.getHost() == null
                || !isAllowedReleaseHost(url.getHost())
                || url.getUserInfo() != null) {

            throw new IOException(
                    "Only approved GitHub release HTTPS URLs are allowed"
            );
        }
    }

    private static boolean isAllowedReleaseHost(String host) {
        return RELEASE_HOST.equalsIgnoreCase(host)
                || RELEASE_CDN_HOST.equalsIgnoreCase(host);
    }

    private static boolean isRedirect(int responseCode) {

        return responseCode == HttpURLConnection.HTTP_MOVED_PERM
                || responseCode == HttpURLConnection.HTTP_MOVED_TEMP
                || responseCode == HttpURLConnection.HTTP_SEE_OTHER
                || responseCode == 307
                || responseCode == 308;
    }

    private static String toHex(byte[] bytes) {

        StringBuilder result = new StringBuilder();

        for (byte b : bytes) {
            result.append(
                    String.format(
                            Locale.ROOT,
                            "%02x",
                            b & 0xff
                    )
            );
        }

        return result.toString();
    }
}
