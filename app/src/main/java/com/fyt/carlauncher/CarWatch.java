package com.fyt.carlauncher;

import android.app.Activity;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

/**
 * Surveille l'auto même quand l'accueil est caché : réveil de l'autoradio, reprise de la musique, mini-barre.
 *
 * L'autoradio ne redémarre pas quand on coupe le contact, il s'endort : BootReceiver n'est alors pas appelé.
 * Le réveil se voit à l'écart entre deux horloges d'Android : l'une compte la veille, l'autre non.
 * Le processus reste en vie parce qu'Android garde le service de notifications branché.
 */
final class CarWatch implements Application.ActivityLifecycleCallbacks {

    interface WakeListener {
        void onWake(long sleptMs);
    }

    static final String KEY_MUSIC_RESUME = "music_resume";
    private static final String KEY_LAST_SOURCE = "music_last_source";

    private static final long TICK_MS = 5000, TICK_BAR_MS = 1500;
    private static final long MIN_SLEEP_MS = 20_000;
    private static final long BOOT_WINDOW_MS = 3 * 60_000;
    /**
     * La radio coupe la musique un peu avant de s'endormir : on n'oublie qu'elle jouait qu'après ce délai de
     * silence, écran allumé. Une pause faite dans le launcher est retenue tout de suite.
     */
    private static final long FORGET_MS = 30_000;
    private static final long RESUME_DELAY_MS = 5000, RESUME_STEP_MS = 3000, RESUME_LIMIT_MS = 60_000;

    private static CarWatch instance;

    private final Application app;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final PowerManager power;
    private final FytBt fyt;
    final MusicControl music;
    private final MiniBar bar;

    private WakeListener wakeListener;
    private Navigator navigator;
    private int startedActivities;
    private long lastGap, pendingSleep;
    private String lastSource;
    private long silentSince;
    private int wakes, resumes;
    private long lastSleepMs;

    static synchronized CarWatch get(Context context) {
        if (instance == null) instance = new CarWatch((Application) context.getApplicationContext());
        return instance;
    }

    private CarWatch(Application app) {
        this.app = app;
        prefs = app.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE);
        power = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        fyt = FytBt.get(app);
        fyt.connect();
        music = new MusicControl(app);
        bar = new MiniBar(app, this);
        lastGap = gap();
        lastSource = prefs.getString(KEY_LAST_SOURCE, null);
        app.registerActivityLifecycleCallbacks(this);
        app.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                tickNow();
            }
        }, new IntentFilter(Intent.ACTION_SCREEN_ON));
        fyt.addListener(code -> {
            if (code == FytBt.U_PHONE_STATE) updateBar();
        });
        // Vrai démarrage (batterie débranchée, radio éteinte au complet).
        if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) scheduleResume("démarrage");
        main.post(tick);
    }

    void setHome(WakeListener listener, Navigator navigator) {
        this.wakeListener = listener;
        this.navigator = navigator;
    }

    /** Seulement si c'est encore cet écran : une nouvelle Activity a pu prendre la place. */
    void clearHome(Navigator navigator) {
        if (this.navigator == navigator) setHome(null, null);
    }

    /** Guidage à recopier dans la mini-barre, ou null. */
    Navigator navigator() {
        return navigator != null && navigator.isActive() ? navigator : null;
    }

    // ---------------------------------------------------------------- veille

    private static long gap() {
        return SystemClock.elapsedRealtime() - SystemClock.uptimeMillis();
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            long g = gap();
            pendingSleep += g - lastGap;
            lastGap = g;
            // Écran éteint : la radio peut se réveiller quelques secondes la nuit. On attend l'allumage.
            boolean on = CarWatch.this.power.isInteractive();
            if (on && pendingSleep > MIN_SLEEP_MS) {
                long slept = pendingSleep;
                pendingSleep = 0;
                onWake(slept);
            } else {
                if (on) pendingSleep = 0;
                trackMusic(on);
            }
            updateBar();
            main.postDelayed(this, CarWatch.this.bar.isShown() ? TICK_BAR_MS : TICK_MS);
        }
    };

    private void tickNow() {
        main.removeCallbacks(tick);
        main.post(tick);
    }

    private void onWake(long slept) {
        wakes++;
        lastSleepMs = slept;
        silentSince = 0;
        fyt.note("réveil après " + slept / 60_000 + " min de veille, musique avant : "
                + (lastSource == null ? "non" : sourceKind(lastSource)));
        scheduleResume("réveil");
        if (wakeListener != null) wakeListener.onWake(slept);
    }

    private static String sourceKind(String source) {
        return MusicControl.SOURCE_BT.equals(source) ? "Bluetooth" : "app";
    }

    // ---------------------------------------------------------------- reprise de la musique

    private void trackMusic(boolean screenOn) {
        if (resumeUntil != 0) return;   // reprise en cours : le silence ne veut encore rien dire
        String source = music.playingSource();
        if (source != null) {
            silentSince = 0;
            remember(source);
        } else if (lastSource != null && screenOn) {
            long now = SystemClock.uptimeMillis();
            if (silentSince == 0) silentSince = now;
            else if (now - silentSince > FORGET_MS && !fyt.isInCall()) remember(null);
        }
    }

    private void remember(String source) {
        if (source == null ? lastSource == null : source.equals(lastSource)) return;
        lastSource = source;
        prefs.edit().putString(KEY_LAST_SOURCE, source).apply();
    }

    /** Pause demandée par la personne : ne pas relancer la musique au prochain démarrage. */
    void userPaused() {
        cancelResume();
        remember(null);
    }

    private long resumeUntil, resumeSentAt;
    private int resumeSent;
    private String resumeWhy;

    private void scheduleResume(String why) {
        cancelResume();
        if (lastSource == null || !prefs.getBoolean(KEY_MUSIC_RESUME, true)) return;
        resumeWhy = why;
        resumeSent = 0;
        resumeUntil = SystemClock.elapsedRealtime() + RESUME_LIMIT_MS;
        main.postDelayed(resume, RESUME_DELAY_MS);
    }

    private void cancelResume() {
        main.removeCallbacks(resume);
        resumeUntil = 0;
    }

    private final Runnable resume = new Runnable() {
        @Override
        public void run() {
            final MusicControl music = CarWatch.this.music;
            final FytBt fyt = CarWatch.this.fyt;
            long now = SystemClock.elapsedRealtime();
            if (music.playingSource() != null) {
                if (resumeSent > 0) resumes++;
                fyt.note("musique au " + resumeWhy + " : " + (resumeSent > 0 ? "relancée" : "jouait déjà"));
                cancelResume();
                return;
            }
            if (fyt.isInCall() || now > resumeUntil) {
                fyt.note("musique au " + resumeWhy + " : abandon (" + resumeSent + " essais)");
                cancelResume();
                return;
            }
            boolean bt = MusicControl.SOURCE_BT.equals(lastSource);
            // Bluetooth : l'iPhone met quelques secondes à se reconnecter.
            boolean ready = !bt || fyt.isPhoneConnected();
            if (ready && resumeSent < 3 && (resumeSent == 0 || now - resumeSentAt > 10_000)) {
                resumeSent++;
                resumeSentAt = now;
                music.play(lastSource);
            }
            main.postDelayed(this, RESUME_STEP_MS);
        }
    };

    // ---------------------------------------------------------------- mini-barre

    void updateBar() {
        bar.update(startedActivities == 0 && !fyt.isInCall() && power.isInteractive());
    }

    @Override
    public void onActivityStarted(Activity a) {
        startedActivities++;
        bar.onHomeShown();
        updateBar();
    }

    @Override
    public void onActivityStopped(Activity a) {
        startedActivities = Math.max(0, startedActivities - 1);
        updateBar();
        tickNow();
    }

    @Override public void onActivityCreated(Activity a, Bundle b) {}
    @Override public void onActivityResumed(Activity a) {}
    @Override public void onActivityPaused(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    @Override public void onActivityDestroyed(Activity a) {}

    /** Pour le diagnostic. */
    String status() {
        return "Veille : réveils=" + wakes + " dernière=" + lastSleepMs / 60_000 + " min"
                + " musique relancée=" + resumes
                + " (réglage " + (prefs.getBoolean(KEY_MUSIC_RESUME, true) ? "oui" : "non") + ")"
                + "\nMini-barre : " + bar.status();
    }
}
