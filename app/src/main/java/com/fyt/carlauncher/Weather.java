package com.fyt.carlauncher;

import android.app.Activity;
import android.content.SharedPreferences;
import android.location.Location;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Météo de l'accueil (Open-Meteo, sans clé) : température, temps qu'il fait, alerte neige ou verglas.
 *
 * Ce sont des prévisions, pas un capteur de route. La position envoyée est arrondie à environ 10 km, et des
 * données trop vieilles sont cachées plutôt qu'affichées comme actuelles.
 */
final class Weather {

    static final String KEY_ENABLED = "weather";

    private static final long REFRESH_MS = 20 * 60_000, MOVED_MS = 5 * 60_000, RETRY_MS = 60_000;
    private static final long MAX_AGE_MS = 90 * 60_000;
    /** Alerte seulement pour les 3 prochaines heures, et si la pluie ou la neige est assez probable. */
    private static final int HORIZON_H = 3, MIN_PROBABILITY = 30;
    private static final int COLOR_NORMAL = 0xD9FFFFFF, COLOR_ALERT = 0xFFFFD60A;

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();

    private static final class Data {
        double temp, feels;
        int code;
        boolean day;
        /** null si rien à signaler. */
        String alert;
        boolean ice;
    }

    private final Activity activity;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final View group, card;
    private final ImageView icon;
    private final TextView tvTemp, tvText, tvDay;
    private int[] shownSky;

    private Data data;
    private long loadedAt, triedAt;
    private double cellLat = Double.NaN, cellLon = Double.NaN;
    private boolean loading;
    private String lastError;

    Weather(Activity activity, SharedPreferences prefs) {
        this.activity = activity;
        this.prefs = prefs;
        card = activity.findViewById(R.id.cardInfo);
        group = activity.findViewById(R.id.weatherGroup);
        icon = activity.findViewById(R.id.imgWeather);
        tvTemp = activity.findViewById(R.id.tvTemp);
        tvText = activity.findViewById(R.id.tvWeatherText);
        tvDay = activity.findViewById(R.id.tvDay);
        render();
    }

    /** Appelé chaque minute et au retour à l'accueil : recharge seulement si c'est nécessaire. */
    void update(Location here) {
        render();
        if (here == null || loading || !prefs.getBoolean(KEY_ENABLED, true)) return;
        final double lat = Math.round(here.getLatitude() * 10) / 10.0;
        final double lon = Math.round(here.getLongitude() * 10) / 10.0;
        long now = SystemClock.elapsedRealtime();
        if (triedAt != 0 && now - triedAt < RETRY_MS) return;
        boolean moved = lat != cellLat || lon != cellLon;
        long age = now - loadedAt;
        if (loadedAt != 0 && age < (moved ? MOVED_MS : REFRESH_MS)) return;
        triedAt = now;
        loading = true;
        EXEC.execute(() -> {
            Data d = null;
            String error = null;
            try {
                d = parse(new JSONObject(get(String.format(Locale.US,
                        "https://api.open-meteo.com/v1/forecast?latitude=%.1f&longitude=%.1f"
                                + "&current=temperature_2m,apparent_temperature,weather_code,is_day"
                                + "&hourly=temperature_2m,weather_code,precipitation_probability"
                                + "&past_hours=3&forecast_hours=5&timeformat=unixtime", lat, lon))));
            } catch (Exception e) {
                error = e.getClass().getSimpleName();
            }
            final Data result = d;
            final String err = error;
            main.post(() -> {
                loading = false;
                lastError = err;
                if (activity.isDestroyed()) return;
                if (result != null) {
                    data = result;
                    loadedAt = SystemClock.elapsedRealtime();
                    cellLat = lat;
                    cellLon = lon;
                }
                render();
            });
        });
    }

    /** Sortie de veille : ne pas attendre le prochain délai. */
    void onWake() {
        triedAt = 0;
        render();
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(12_000);
            if (c.getResponseCode() != 200) throw new java.io.IOException("HTTP " + c.getResponseCode());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    // ---------------------------------------------------------------- lecture

    private static final int NONE = 0, SNOW = 1, HEAVY_SNOW = 2, BLACK_ICE = 3, FREEZING_RAIN = 4;

    static boolean isSnow(int c) {
        return (c >= 71 && c <= 77) || c == 85 || c == 86;
    }

    static boolean isFreezing(int c) {
        return c == 56 || c == 57 || c == 66 || c == 67;
    }

    static boolean isRain(int c) {
        return (c >= 51 && c <= 55) || (c >= 61 && c <= 65) || (c >= 80 && c <= 82) || c >= 95;
    }

    private static int danger(int code, double temp) {
        if (isFreezing(code) || (isRain(code) && temp <= 0)) return FREEZING_RAIN;
        if (code == 75 || code == 86) return HEAVY_SNOW;
        return isSnow(code) ? SNOW : NONE;
    }

    /** Pire danger d'ici HORIZON_H heures : {danger, heure de début en secondes, 0 = maintenant}. */
    static long[] assess(long now, int code, double temp, long[] times, int[] codes, double[] temps, int[] probs) {
        int worst = danger(code, temp);
        long when = 0;
        boolean wet = isRain(code), wetNow = wet;
        for (int i = 0; i < times.length; i++) {
            if (times[i] <= now) {
                wet |= isRain(codes[i]);
                wetNow = wet;
                continue;
            }
            if (times[i] > now + HORIZON_H * 3600L) break;
            boolean likely = probs[i] >= MIN_PROBABILITY;
            int k = likely ? danger(codes[i], temps[i]) : NONE;
            // Route mouillée puis gel : glace noire possible, même sans précipitation.
            if (k == NONE && wet && temps[i] <= 0) k = BLACK_ICE;
            if (k > worst) {
                worst = k;
                when = times[i];
            }
            if (likely) wet |= isRain(codes[i]);
        }
        if (worst <= BLACK_ICE && wetNow && temp <= 0) return new long[]{BLACK_ICE, 0};
        return new long[]{worst, when};
    }

    private static Data parse(JSONObject json) throws Exception {
        JSONObject cur = json.getJSONObject("current");
        Data d = new Data();
        d.temp = cur.getDouble("temperature_2m");
        d.feels = cur.getDouble("apparent_temperature");
        d.code = cur.getInt("weather_code");
        d.day = cur.getInt("is_day") == 1;
        long now = cur.getLong("time");

        JSONObject h = json.getJSONObject("hourly");
        JSONArray time = h.getJSONArray("time"), temp = h.getJSONArray("temperature_2m"),
                code = h.getJSONArray("weather_code"), prob = h.getJSONArray("precipitation_probability");

        int n = time.length();
        long[] times = new long[n];
        int[] codes = new int[n], probs = new int[n];
        double[] temps = new double[n];
        for (int i = 0; i < n; i++) {
            times[i] = time.getLong(i);
            codes[i] = code.optInt(i, 0);
            temps[i] = temp.optDouble(i, 99);           // donnée absente : jamais d'alerte
            probs[i] = prob.isNull(i) ? 100 : prob.getInt(i);
        }
        long[] danger = assess(now, d.code, d.temp, times, codes, temps, probs);
        int worst = (int) danger[0];
        long when = danger[1];
        if (worst != NONE) {
            String what = worst == FREEZING_RAIN ? "Verglas possible"
                    : worst == BLACK_ICE ? "Route glacée possible"
                    : worst == HEAVY_SNOW ? "Forte neige" : "Neige";
            d.alert = when == 0 ? what + (worst <= HEAVY_SNOW ? " en ce moment" : "")
                    : what + " vers " + new SimpleDateFormat("H 'h'", Locale.FRENCH).format(new Date(when * 1000));
            d.ice = worst >= BLACK_ICE;
        }
        return d;
    }

    // ---------------------------------------------------------------- affichage

    private void render() {
        boolean fresh = data != null && prefs.getBoolean(KEY_ENABLED, true)
                && SystemClock.elapsedRealtime() - loadedAt < MAX_AGE_MS;
        group.setVisibility(fresh ? View.VISIBLE : View.GONE);
        tvText.setVisibility(fresh ? View.VISIBLE : View.GONE);
        int[] sky = !fresh ? SKY_NONE : data.ice ? SKY_ICE : skyOf(data.code, data.day);
        if (sky != shownSky) {
            shownSky = sky;
            card.setBackground(sky == SKY_NONE ? Glass.card(activity)
                    : Glass.tinted(activity, sky[0], sky[1], 20));
        }
        tvDay.setTextColor(fresh ? COLOR_NORMAL : 0xFFFF453A);
        if (!fresh) return;
        tvTemp.setText(degrees(data.temp));
        icon.setImageResource(iconOf(data.code, data.day));
        if (data.alert != null) {
            tvText.setText(data.alert);
            tvText.setTextColor(COLOR_ALERT);
        } else {
            String text = label(data.code, data.day);
            if (Math.abs(data.feels - data.temp) >= 3) text += " · ressenti " + degrees(data.feels);
            tvText.setText(text);
            tvText.setTextColor(COLOR_NORMAL);
        }
    }

    private static String degrees(double v) {
        long r = Math.round(v);
        return (r < 0 ? "−" : "") + Math.abs(r) + "°";
    }

    // Teintes du verre : {haut, bas}, assez sombres pour du texte blanc.
    private static final int[] SKY_NONE = {0xC82C2C2E, 0xC81C1C1E}, SKY_ICE = {0xC87A5600, 0xC82E2200},
            SKY_SUN = {0xC81F74D6, 0xC80D3C80}, SKY_NIGHT = {0xC82F2C6E, 0xC810122E},
            SKY_CLOUD = {0xC84E5D73, 0xC8252C38}, SKY_CLOUD_NIGHT = {0xC8343B52, 0xC8171A26},
            SKY_RAIN = {0xC82C5878, 0xC813222E}, SKY_SNOW = {0xC83F5F82, 0xC81D2C3F};

    private static int[] skyOf(int c, boolean day) {
        if (isSnow(c) || isFreezing(c)) return SKY_SNOW;
        if (isRain(c)) return SKY_RAIN;
        if (c == 3 || c == 45 || c == 48) return day ? SKY_CLOUD : SKY_CLOUD_NIGHT;
        return day ? SKY_SUN : SKY_NIGHT;
    }

    private static int iconOf(int c, boolean day) {
        if (isFreezing(c)) return R.drawable.ic_w_ice;
        if (isSnow(c)) return R.drawable.ic_w_snow;
        if (c >= 95) return R.drawable.ic_w_storm;
        if (isRain(c)) return R.drawable.ic_w_rain;
        if (c == 45 || c == 48) return R.drawable.ic_w_fog;
        if (c == 3) return R.drawable.ic_w_cloud;
        if (c == 2) return day ? R.drawable.ic_w_partly : R.drawable.ic_w_cloud;
        return day ? R.drawable.ic_w_sun : R.drawable.ic_w_moon;
    }

    private static String label(int c, boolean day) {
        if (isFreezing(c)) return "Pluie verglaçante";
        if (c == 75 || c == 86) return "Forte neige";
        if (isSnow(c)) return "Neige";
        if (c >= 95) return "Orage";
        if (c >= 51 && c <= 55) return "Bruine";
        if (c == 65 || c == 82) return "Forte pluie";
        if (isRain(c)) return "Pluie";
        if (c == 45 || c == 48) return "Brouillard";
        if (c == 3) return "Couvert";
        if (c == 2) return "Nuageux";
        if (c == 1) return "Peu nuageux";
        return day ? "Ensoleillé" : "Ciel dégagé";
    }

    /** Pour le diagnostic : aucune position. */
    String status() {
        return "Météo : " + (prefs.getBoolean(KEY_ENABLED, true) ? "activée" : "désactivée")
                + (loadedAt != 0 ? ", données de " + (SystemClock.elapsedRealtime() - loadedAt) / 60_000 + " min" : ", aucune donnée")
                + (lastError != null ? ", erreur " + lastError : "");
    }
}
