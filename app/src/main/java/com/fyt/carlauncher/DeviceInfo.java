package com.fyt.carlauncher;

import android.Manifest;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.location.LocationManager;
import android.net.Uri;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Debug;
import android.os.Environment;
import android.os.PowerManager;
import android.os.StatFs;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Fiche technique de l'autoradio pour le diagnostic : matériel, réglages, droits, composants FYT utilisables.
 *
 * Le rapport est PUBLIC : uniquement des informations techniques. Jamais de titre de musique, position, nom de
 * Wi-Fi, adresse IP ou MAC, numéro de série, compte, ni liste des applications personnelles.
 */
final class DeviceInfo {

    /** Applications non système citées dans le rapport (utiles au launcher). Les autres sont seulement comptées. */
    private static final List<String> KNOWN_APPS = Arrays.asList(
            "com.apple.android.music", "com.spotify.music", "com.google.android.apps.youtube.music",
            "deezer.android.app", "com.amazon.mp3", "com.waze", "com.google.android.apps.maps",
            "com.google.android.tts", "com.google.android.gms", "com.google.android.webview",
            "com.zjinnova.zlink", "com.fyt.carlauncher");

    private interface Section {
        void write(StringBuilder sb) throws Exception;
    }

    private DeviceInfo() {}

    static boolean isKnownApp(String pkg) {
        return KNOWN_APPS.contains(pkg);
    }

    // ---------------------------------------------------------------- possibilités

    /** Écrans d'origine de la radio : paquet, nom affiché. */
    private static final String[][] FYT_SCREENS = {
            {"com.syu.eq", "Égaliseur"}, {"com.syu.carradio", "Radio"}, {"com.syu.radio", "Radio (autre version)"},
            {"com.syu.bt", "Bluetooth"}, {"com.syu.music", "Musique"}, {"com.syu.video", "Vidéo"},
            {"com.syu.av", "Entrée AV"}, {"com.syu.steer", "Boutons du volant"}, {"com.syu.canbus", "Infos de l'auto"},
            {"com.syu.frontvideo", "Caméra avant"}, {"com.syu.settings", "Réglages de la radio"},
    };

    /**
     * Résumé de ce que le launcher peut faire sur cet appareil. Vérifie seulement ce qui est présent ou autorisé :
     * rien n'est ouvert ni modifié, donc « OUI » veut dire accessible, pas encore testé.
     */
    static String capabilities(Context app) {
        StringBuilder sb = new StringBuilder();
        try {
            PackageManager pm = app.getPackageManager();
            FytBt fyt = FytBt.get(app);
            sb.append("Contrôle de la radio\n");
            can(sb, "Appels et musique Bluetooth", fyt.isReady());
            can(sb, "Volume et son de la radio", fyt.hasModule(4));
            can(sb, "Radio AM/FM dans le launcher", fyt.hasModule(1));
            can(sb, "Module des infos de l'auto présent (vide si l'auto n'y est pas branchée)", fyt.hasModule(7));

            sb.append("\nÉcrans d'origine que le launcher peut ouvrir\n");
            for (String[] s : FYT_SCREENS) {
                if (isSystem(app, s[0])) can(sb, s[1], pm.getLaunchIntentForPackage(s[0]) != null);
            }

            sb.append("\nAndroid\n");
            can(sb, "Position et vitesse GPS", app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED);
            String listeners = Settings.Secure.getString(app.getContentResolver(), "enabled_notification_listeners");
            can(sb, "Contrôle des apps de musique et consignes Waze",
                    listeners != null && listeners.contains(app.getPackageName()));
            if (Build.VERSION.SDK_INT >= 26) can(sb, "Installer ses mises à jour", pm.canRequestPackageInstalls());
            ResolveInfo home = pm.resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    PackageManager.MATCH_DEFAULT_ONLY);
            can(sb, "Écran d'accueil par défaut", home != null && home.activityInfo != null
                    && app.getPackageName().equals(home.activityInfo.packageName));
            grantable(sb, app, "Régler la luminosité", Settings.System.canWrite(app), Settings.ACTION_MANAGE_WRITE_SETTINGS);
            grantable(sb, app, "Afficher un bouton par-dessus les autres apps", Settings.canDrawOverlays(app),
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
            can(sb, "Vidéo ou carte en petite fenêtre (PiP)", pm.hasSystemFeature("android.software.picture_in_picture"));
            can(sb, "Apps en fenêtres libres", pm.hasSystemFeature("android.software.freeform_window_management"));
            can(sb, "Débogage depuis un PC (ADB) activé",
                    Settings.Global.getInt(app.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1);
            can(sb, "Accès root (modifier le système)", hasSu());
        } catch (Throwable t) {
            sb.append("erreur : ").append(t.getClass().getSimpleName()).append('\n');
        }
        return sb.toString();
    }

    private static void can(StringBuilder sb, String what, boolean yes) {
        sb.append(yes ? "  OUI  " : "  NON  ").append(what).append('\n');
    }

    /** Droit que l'utilisateur peut accorder dans un écran Android, si cet écran existe sur l'appareil. */
    private static void grantable(StringBuilder sb, Context app, String what, boolean granted, String settingsAction) {
        boolean possible = granted || app.getPackageManager().resolveActivity(
                new Intent(settingsAction, Uri.parse("package:" + app.getPackageName())), 0) != null;
        can(sb, what + (possible && !granted ? " (autorisation à ajouter)" : ""), possible);
    }

    /** Présence du programme « su » seulement : il n'est jamais lancé. */
    private static boolean hasSu() {
        for (String dir : new String[]{"/system/bin/", "/system/xbin/", "/sbin/", "/vendor/bin/", "/su/bin/"}) {
            if (new File(dir + "su").exists()) return true;
        }
        return false;
    }

    /** Matériel, performances, réglages et droits. À appeler hors du thread principal. */
    static String technical(Context app) {
        StringBuilder out = new StringBuilder();
        section(out, "Écran", sb -> screen(app, sb));
        section(out, "Processeur et mémoire", sb -> cpuAndMemory(app, sb));
        section(out, "Stockage", DeviceInfo::storage);
        section(out, "Réseau", sb -> network(app, sb));
        section(out, "Réglages Android", sb -> settings(app, sb));
        section(out, "Droits de CarLauncher", sb -> rights(app, sb));
        section(out, "Lecteurs de musique actifs", sb -> mediaSessions(app, sb));
        section(out, "Capteurs et USB", sb -> sensors(app, sb));
        section(out, "Fonctions Android déclarées", sb -> features(app, sb));
        return out.toString();
    }

    /** Écrans, services et récepteurs que le launcher pourrait ouvrir ou appeler, et applications système. */
    static String components(Context app) {
        StringBuilder out = new StringBuilder();
        section(out, "Composants FYT accessibles", sb -> fytComponents(app, sb));
        section(out, "Applications", sb -> apps(app, sb));
        return out.toString();
    }

    /** Une section en erreur n'empêche pas les autres. */
    private static void section(StringBuilder out, String title, Section s) {
        out.append("## ").append(title).append("\n```\n");
        StringBuilder sb = new StringBuilder();
        try {
            s.write(sb);
        } catch (Throwable t) {
            sb.append("erreur : ").append(t.getClass().getSimpleName()).append('\n');
        }
        out.append(sb).append("```\n\n");
    }

    private static void line(StringBuilder sb, String name, Object value) {
        sb.append(name).append(" : ").append(value).append('\n');
    }

    // ---------------------------------------------------------------- matériel

    private static void screen(Context app, StringBuilder sb) {
        Display d = ((WindowManager) app.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay();
        DisplayMetrics real = new DisplayMetrics(), usable = new DisplayMetrics();
        d.getRealMetrics(real);
        d.getMetrics(usable);
        line(sb, "Taille", real.widthPixels + "x" + real.heightPixels);
        line(sb, "Taille sans les barres", usable.widthPixels + "x" + usable.heightPixels);
        line(sb, "Densité", real.densityDpi + " dpi (x" + real.density + ")");
        line(sb, "Taille du texte", "x" + app.getResources().getConfiguration().fontScale);
        line(sb, "Rafraîchissement", d.getRefreshRate() + " Hz");
    }

    private static void cpuAndMemory(Context app, StringBuilder sb) {
        line(sb, "Cœurs", Runtime.getRuntime().availableProcessors());
        line(sb, "Types de processeur", Arrays.toString(Build.SUPPORTED_ABIS));
        line(sb, "Fréquence max (kHz)", firstLine("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq"));
        line(sb, "Fréquence actuelle (kHz)", firstLine("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq"));
        line(sb, "Charge", firstLine("/proc/loadavg"));
        for (int i = 0; i < 6; i++) {
            String temp = firstLine("/sys/class/thermal/thermal_zone" + i + "/temp");
            if (!"?".equals(temp)) {
                line(sb, "Température " + firstLine("/sys/class/thermal/thermal_zone" + i + "/type"), temp);
            }
        }
        ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        line(sb, "RAM totale", mb(mi.totalMem));
        line(sb, "RAM libre", mb(mi.availMem) + (mi.lowMemory ? " (mémoire basse)" : ""));
        line(sb, "Appareil à petite mémoire", am.isLowRamDevice());
        line(sb, "Mémoire permise par app", am.getMemoryClass() + " Mo");
        Runtime rt = Runtime.getRuntime();
        line(sb, "Mémoire Java de CarLauncher", mb(rt.totalMemory() - rt.freeMemory()) + " / " + mb(rt.maxMemory()));
        line(sb, "Mémoire totale de CarLauncher", Debug.getPss() / 1024 + " Mo");
        line(sb, "OpenGL ES", am.getDeviceConfigurationInfo().getGlEsVersion());
    }

    private static void storage(StringBuilder sb) {
        StatFs data = new StatFs(Environment.getDataDirectory().getPath());
        line(sb, "Interne", mb(data.getAvailableBytes()) + " libres sur " + mb(data.getTotalBytes()));
        line(sb, "Carte / externe", Environment.getExternalStorageState());
    }

    private static void sensors(Context app, StringBuilder sb) {
        SensorManager sm = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
        List<Sensor> list = sm.getSensorList(Sensor.TYPE_ALL);
        if (list.isEmpty()) sb.append("Aucun capteur\n");
        for (Sensor s : list) {
            sb.append(s.getName()).append(" (").append(s.getStringType()).append(")\n");
        }
        UsbManager usb = (UsbManager) app.getSystemService(Context.USB_SERVICE);
        if (usb == null) return;
        for (UsbDevice d : usb.getDeviceList().values()) {
            // Type d'appareil seulement : ni nom ni numéro de série.
            sb.append(String.format(Locale.ROOT, "USB %04x:%04x classe %d\n",
                    d.getVendorId(), d.getProductId(), d.getDeviceClass()));
        }
    }

    private static void features(Context app, StringBuilder sb) {
        List<String> names = new ArrayList<>();
        for (FeatureInfo f : app.getPackageManager().getSystemAvailableFeatures()) {
            if (f.name != null) names.add(f.name);
        }
        Collections.sort(names);
        for (String n : names) sb.append(n).append('\n');
    }

    // ---------------------------------------------------------------- réseau, réglages, droits

    private static void network(Context app, StringBuilder sb) {
        ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network n = cm.getActiveNetwork();
        NetworkCapabilities c = n != null ? cm.getNetworkCapabilities(n) : null;
        if (c == null) {
            sb.append("Aucun réseau\n");
            return;
        }
        line(sb, "Type", c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "Wi-Fi"
                : c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "cellulaire"
                : c.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) ? "Bluetooth"
                : c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "câble" : "autre");
        line(sb, "Internet vérifié", c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
        line(sb, "Débit annoncé", c.getLinkDownstreamBandwidthKbps() + " / " + c.getLinkUpstreamBandwidthKbps() + " kbit/s");
        line(sb, "Données limitées", cm.isActiveNetworkMetered());
    }

    private static void settings(Context app, StringBuilder sb) {
        String[] global = {Settings.Global.ANIMATOR_DURATION_SCALE, Settings.Global.WINDOW_ANIMATION_SCALE,
                Settings.Global.TRANSITION_ANIMATION_SCALE, Settings.Global.AUTO_TIME, Settings.Global.ADB_ENABLED,
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, Settings.Global.STAY_ON_WHILE_PLUGGED_IN,
                Settings.Global.ALWAYS_FINISH_ACTIVITIES};
        for (String k : global) line(sb, k, Settings.Global.getString(app.getContentResolver(), k));
        String[] system = {Settings.System.SCREEN_BRIGHTNESS, Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_OFF_TIMEOUT, Settings.System.SOUND_EFFECTS_ENABLED};
        for (String k : system) line(sb, k, Settings.System.getString(app.getContentResolver(), k));
        line(sb, "Langue", Locale.getDefault());
        LocationManager lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        line(sb, "Sources de position", lm.getAllProviders() + " actives " + lm.getProviders(true));
    }

    private static void rights(Context app, StringBuilder sb) {
        PackageManager pm = app.getPackageManager();
        line(sb, "Position", app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED);
        String listeners = Settings.Secure.getString(app.getContentResolver(), "enabled_notification_listeners");
        line(sb, "Accès aux notifications", listeners != null && listeners.contains(app.getPackageName()));
        line(sb, "Affichage par-dessus les apps", Settings.canDrawOverlays(app));
        line(sb, "Modifier les réglages système", Settings.System.canWrite(app));
        if (Build.VERSION.SDK_INT >= 26) line(sb, "Installer des apps", pm.canRequestPackageInstalls());
        PowerManager power = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        line(sb, "Exclu de l'économie d'énergie", power.isIgnoringBatteryOptimizations(app.getPackageName()));
        ResolveInfo home = pm.resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY);
        line(sb, "App d'accueil par défaut", home != null && home.activityInfo != null ? home.activityInfo.packageName : "?");
    }

    /** État des lecteurs, sans titre ni artiste. */
    private static void mediaSessions(Context app, StringBuilder sb) {
        MediaSessionManager sm = (MediaSessionManager) app.getSystemService(Context.MEDIA_SESSION_SERVICE);
        List<MediaController> list = sm.getActiveSessions(new ComponentName(app, CarNotificationListenerService.class));
        if (list.isEmpty()) sb.append("Aucun\n");
        for (MediaController c : list) {
            String pkg = c.getPackageName();
            PlaybackState st = c.getPlaybackState();
            MediaMetadata md = c.getMetadata();
            sb.append(isSystem(app, pkg) || isKnownApp(pkg) ? pkg : "(autre app)")
                    .append(" état=").append(st != null ? st.getState() : "?")
                    .append(" actions=").append(st != null ? Long.toHexString(st.getActions()) : "?")
                    .append(" titre=").append(md != null && md.getString(MediaMetadata.METADATA_KEY_TITLE) != null)
                    .append(" pochette=").append(md != null && (md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) != null
                            || md.getBitmap(MediaMetadata.METADATA_KEY_ART) != null))
                    .append(" durée=").append(md != null && md.getLong(MediaMetadata.METADATA_KEY_DURATION) > 0)
                    .append('\n');
        }
    }

    // ---------------------------------------------------------------- applications

    private static boolean isSystem(Context app, String pkg) {
        try {
            return (app.getPackageManager().getApplicationInfo(pkg, 0).flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static void fytComponents(Context app, StringBuilder sb) {
        PackageManager pm = app.getPackageManager();
        for (PackageInfo p : pm.getInstalledPackages(0)) {
            String n = p.packageName;
            if (!(n.startsWith("com.syu") || n.startsWith("com.fyt")) || n.equals(app.getPackageName())) continue;
            sb.append(n).append('\n');
            // Une demande par type : tout demander d'un coup peut dépasser la taille permise par Android.
            try {
                ActivityInfo[] a = pm.getPackageInfo(n, PackageManager.GET_ACTIVITIES).activities;
                if (a != null) for (ActivityInfo i : a) component(sb, "écran", i.name, i.exported, i.permission);
                ServiceInfo[] s = pm.getPackageInfo(n, PackageManager.GET_SERVICES).services;
                if (s != null) for (ServiceInfo i : s) component(sb, "service", i.name, i.exported, i.permission);
                ActivityInfo[] r = pm.getPackageInfo(n, PackageManager.GET_RECEIVERS).receivers;
                if (r != null) for (ActivityInfo i : r) component(sb, "récepteur", i.name, i.exported, i.permission);
            } catch (Exception e) {
                sb.append("  erreur : ").append(e.getClass().getSimpleName()).append('\n');
            }
        }
    }

    private static void component(StringBuilder sb, String type, String name, boolean exported, String permission) {
        if (!exported) return;   // inaccessible pour le launcher
        sb.append("  ").append(type).append(' ').append(name);
        if (permission != null) sb.append(" [").append(permission).append(']');
        sb.append('\n');
    }

    private static void apps(Context app, StringBuilder sb) {
        List<String> shown = new ArrayList<>();
        int others = 0;
        for (PackageInfo p : app.getPackageManager().getInstalledPackages(0)) {
            boolean system = p.applicationInfo != null && (p.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            if (system || isKnownApp(p.packageName)) {
                boolean enabled = p.applicationInfo == null || p.applicationInfo.enabled;
                shown.add(p.packageName + "  " + p.versionName + (system ? "" : " [installée]") + (enabled ? "" : " [désactivée]"));
            } else {
                others++;
            }
        }
        Collections.sort(shown);
        for (String s : shown) sb.append(s).append('\n');
        sb.append("Autres applications installées (noms non envoyés) : ").append(others).append('\n');
    }

    // ---------------------------------------------------------------- outils

    private static String mb(long bytes) {
        return bytes / (1024 * 1024) + " Mo";
    }

    private static String firstLine(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(new File(path)))) {
            String l = r.readLine();
            return l != null ? l.trim() : "?";
        } catch (Exception e) {
            return "?";
        }
    }
}
