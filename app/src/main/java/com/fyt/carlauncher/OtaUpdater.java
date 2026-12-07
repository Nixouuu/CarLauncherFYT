package com.fyt.carlauncher;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;

public class OtaUpdater {

    private static final String LATEST_RELEASE_API =
            "https://api.github.com/repos/Nixouuu/CarLauncherFYT/releases/latest";

    private static final String RELEASES_PAGE = "https://github.com/Nixouuu/CarLauncherFYT/releases";

    public interface UpdateCallback {
        void onUpdateAvailable(String latestTag, String downloadUrl);

        /** Vérification impossible (pas d'Internet, GitHub indisponible) : à réessayer bientôt. */
        default void onCheckFailed() {}

        /** GitHub a répondu : la version installée est la plus récente. */
        default void onUpToDate() {}
    }

    /** Un seul téléchargement à la fois (plusieurs appuis sur « MÀJ » ouvraient plusieurs installations). */
    private static volatile boolean downloading;

    public static void checkForUpdate(final Context context, ExecutorService executor, final UpdateCallback callback) {
        executor.execute(() -> {
            final Handler main = new Handler(Looper.getMainLooper());
            // L'API GitHub sans compte est limitée à 60 requêtes/h par adresse IP, et une adresse de réseau
            // cellulaire est partagée entre beaucoup de gens : en cas de refus, on passe par la page du site.
            String[] latest = latestFromApi();
            if (latest == null) latest = latestFromWebsite();
            if (latest == null) {
                main.post(callback::onCheckFailed);
                return;
            }
            final String tag = latest[0], apkUrl = latest[1];
            if (parseBuildNumber(tag) > BuildConfig.VERSION_CODE) {
                main.post(() -> callback.onUpdateAvailable(tag, apkUrl));
            } else {
                main.post(callback::onUpToDate);
            }
        });
    }

    /** @return {version, adresse de l'APK}, ou null si GitHub ne répond pas ou si l'APK n'est pas en ligne. */
    private static String[] latestFromApi() {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(LATEST_RELEASE_API).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            if (conn.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
            }
            JSONObject json = new JSONObject(sb.toString());
            JSONArray assets = json.getJSONArray("assets");
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                if (asset.optString("name", "").endsWith(".apk")) {
                    return new String[]{json.getString("tag_name"), asset.getString("browser_download_url")};
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    /** github.com/…/releases/latest redirige vers …/releases/tag/v2.NN : la version se lit dans l'adresse. */
    private static String[] latestFromWebsite() {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(RELEASES_PAGE + "/latest").openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(false);
            conn.getResponseCode();
            String location = conn.getHeaderField("Location");
            int at = location != null ? location.lastIndexOf("/tag/") : -1;
            if (at < 0) return null;
            String tag = location.substring(at + 5);
            if (!tag.matches("v[0-9.]+")) return null;
            return new String[]{tag, RELEASES_PAGE + "/download/" + tag + "/CarLauncherFYT.apk"};
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static void downloadAndInstall(Context activityContext, ExecutorService executor, final String apkUrl) {
        final Context context = activityContext.getApplicationContext();

        // Android 8+ : l'utilisateur doit autoriser CarLauncher à installer des applications.
        if (Build.VERSION.SDK_INT >= 26 && !context.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(context, R.string.update_allow_install, Toast.LENGTH_LONG).show();
            try {
                context.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + context.getPackageName()))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                // Écran « sources inconnues » absent de certains autoradios : réglages de sécurité à la place.
                try {
                    context.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception ignored) {
                }
            }
            return;
        }

        if (downloading) {
            Toast.makeText(context, R.string.update_downloading, Toast.LENGTH_SHORT).show();
            return;
        }
        downloading = true;
        Toast.makeText(context, R.string.update_downloading, Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            final Handler main = new Handler(Looper.getMainLooper());
            File outFile = new File(context.getCacheDir(), "update.apk");
            File partFile = new File(context.getCacheDir(), "update.apk.part");
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(20000);
                conn.setInstanceFollowRedirects(true);
                if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) {
                    throw new java.io.IOException("HTTP " + conn.getResponseCode());
                }
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(partFile)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                if (outFile.exists() && !outFile.delete()) throw new java.io.IOException("delete");
                if (!partFile.renameTo(outFile)) throw new java.io.IOException("rename");

                main.post(() -> {
                    Intent install = new Intent(Intent.ACTION_VIEW);
                    install.setDataAndType(ApkFileProvider.UPDATE_APK_URI,
                            "application/vnd.android.package-archive");
                    install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(install);
                });
            } catch (Exception e) {
                partFile.delete();
                main.post(() -> Toast.makeText(context, R.string.update_failed, Toast.LENGTH_SHORT).show());
            } finally {
                if (conn != null) conn.disconnect();
                downloading = false;
            }
        });
    }

    private static int parseBuildNumber(String tag) {
        try {
            int dot = tag.lastIndexOf('.');
            if (dot >= 0 && dot + 1 < tag.length()) {
                return Integer.parseInt(tag.substring(dot + 1).replaceAll("[^0-9]", ""));
            }
        } catch (Exception ignored) {}
        return 0;
    }
}
