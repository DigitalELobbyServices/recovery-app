
package com.renukai.emilock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class EmiUpdateServer {

    private static final String TAG = "EmiUpdateServer";

    private static final String UPDATE_URL =
            "https://api.github.com/repos/DigitalELobbyServices/recovery-app/releases/latest";

    private static final String API_HOST = "api.github.com";
    private static final String RELEASE_ASSET_HOST = "github.com";

    private static final int TIMEOUT_MS = 15000;
    private static final int MAX_RESPONSE_SIZE = 16384;

    private EmiUpdateServer() {
    }

    public static class UpdateInfo {

        public final int versionCode;
        public final String versionName;
        public final String apkUrl;
        public final String sha256;
        public final boolean mandatory;

        public UpdateInfo(
                int versionCode,
                String versionName,
                String apkUrl,
                String sha256,
                boolean mandatory
        ) {
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.apkUrl = apkUrl;
            this.sha256 = sha256;
            this.mandatory = mandatory;
        }
    }

    public static UpdateInfo fetchLatestUpdate() throws IOException {

        HttpURLConnection connection = null;

        try {
            URL url = new URL(UPDATE_URL);
            if (!"https".equalsIgnoreCase(url.getProtocol())
                    || !API_HOST.equalsIgnoreCase(url.getHost())
                    || url.getUserInfo() != null) {
                throw new IOException("Invalid GitHub release API URL");
            }

            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            connection.setRequestProperty("User-Agent", "RecoveryGuard-Android-Updater");
            connection.setRequestProperty("Cache-Control", "no-cache");

            int responseCode = connection.getResponseCode();
            if (responseCode != HttpURLConnection.HTTP_OK) {
                throw new IOException("GitHub release API HTTP error: " + responseCode);
            }

            JSONObject release = new JSONObject(readResponse(connection.getInputStream()));
            if (release.optBoolean("draft", false) || release.optBoolean("prerelease", false)) {
                throw new IOException("Latest GitHub release is not a stable published release");
            }

            String tagName = release.optString("tag_name", "").trim();
            String versionName = tagName.replaceFirst("^[vV]", "");
            if (tagName.isEmpty() || versionName.isEmpty()) {
                throw new IOException("GitHub release tag_name is missing");
            }

            String releaseNotes = release.optString("body", "");
            int versionCode = getVersionCode(releaseNotes);
            boolean mandatory = getMandatory(releaseNotes);

            JSONArray assets = release.optJSONArray("assets");
            if (assets == null) {
                throw new IOException("GitHub release assets are missing");
            }

            JSONObject apkAsset = null;
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) continue;

                String assetName = asset.optString("name", "").trim();
                if (assetName.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                    if (apkAsset != null) {
                        throw new IOException("Release has multiple APK assets; publish only one APK");
                    }
                    apkAsset = asset;
                }
            }

            if (apkAsset == null) {
                throw new IOException("GitHub release has no APK asset");
            }

            String apkUrl = apkAsset.optString("browser_download_url", "").trim();
            URL apkLocation = new URL(apkUrl);
            if (!"https".equalsIgnoreCase(apkLocation.getProtocol())
                    || !RELEASE_ASSET_HOST.equalsIgnoreCase(apkLocation.getHost())
                    || apkLocation.getUserInfo() != null) {
                throw new IOException("APK must be a GitHub release asset URL");
            }

            String digest = apkAsset.optString("digest", "").trim();
            if (!digest.regionMatches(true, 0, "sha256:", 0, 7)) {
                throw new IOException("GitHub release APK is missing its SHA-256 digest");
            }
            String sha256 = digest.substring(7);
            if (!sha256.matches("(?i)[0-9a-f]{64}")) {
                throw new IOException("GitHub release APK has an invalid SHA-256 digest");
            }

            return new UpdateInfo(
                    versionCode,
                    versionName,
                    apkUrl,
                    sha256.toLowerCase(Locale.ROOT),
                    mandatory
            );

        } catch (org.json.JSONException e) {
            throw new IOException("Invalid GitHub release JSON response", e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static int getVersionCode(String releaseNotes) throws IOException {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(?i)\\bversionCode\\s*[:=]?\\s*(\\d+)")
                .matcher(releaseNotes == null ? "" : releaseNotes);

        if (!matcher.find()) {
            throw new IOException("Release notes must include versionCode, for example: versionCode 104");
        }

        try {
            String versionCodeText = matcher.group(1);
            if (versionCodeText == null) {
                throw new NumberFormatException("missing capture group");
            }
            int versionCode = Integer.parseInt(versionCodeText);
            if (versionCode <= 0) throw new NumberFormatException("not positive");
            return versionCode;
        } catch (NumberFormatException e) {
            throw new IOException("Invalid release versionCode", e);
        }
    }

    private static boolean getMandatory(String releaseNotes) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(?im)^\\s*mandatory\\s*[:=]\\s*(true|false)\\s*$")
                .matcher(releaseNotes == null ? "" : releaseNotes);
        return matcher.find() && Boolean.parseBoolean(matcher.group(1));
    }

    private static String readResponse(InputStream input)
            throws IOException {

        StringBuilder result = new StringBuilder();

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(
                        input,
                        StandardCharsets.UTF_8
                ))) {

            String line;

            while ((line = reader.readLine()) != null) {
                result.append(line);

                if (result.length() > MAX_RESPONSE_SIZE) {
                    throw new IOException(
                            "Update response is too large"
                    );
                }
            }
        }

        return result.toString();
    }
}
