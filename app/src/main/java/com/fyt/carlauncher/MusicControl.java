package com.fyt.carlauncher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.KeyEvent;

import java.util.List;

/**
 * Commandes de musique qui marchent même quand l'accueil est caché (mini-barre, reprise au démarrage).
 * Même ordre de priorité que MediaHub : l'app Android qui joue, sinon le Bluetooth, sinon la dernière app.
 */
final class MusicControl {

    /** Source « musique Bluetooth de l'iPhone », par opposition au nom de paquet d'une app. */
    static final String SOURCE_BT = "bt";

    private final Context app;
    private final AudioManager audio;
    private final MediaSessionManager sessions;
    private final ComponentName listener;
    private final FytBt fyt;

    MusicControl(Context app) {
        this.app = app;
        audio = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        sessions = (MediaSessionManager) app.getSystemService(Context.MEDIA_SESSION_SERVICE);
        listener = new ComponentName(app, CarNotificationListenerService.class);
        fyt = FytBt.get(app);
    }

    /** null si l'accès aux notifications n'est pas accordé. */
    private List<MediaController> list() {
        try {
            return sessions.getActiveSessions(listener);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean playing(MediaController c) {
        PlaybackState s = c.getPlaybackState();
        return s != null && (s.getState() == PlaybackState.STATE_PLAYING
                || s.getState() == PlaybackState.STATE_BUFFERING
                || s.getState() == PlaybackState.STATE_CONNECTING);
    }

    private boolean btPlaying() {
        return fyt.isReady() && fyt.isPhoneConnected() && fyt.btavPlaying;
    }

    /** Ce qui joue en ce moment : paquet de l'app, SOURCE_BT, ou null si rien ne joue. */
    String playingSource() {
        List<MediaController> all = list();
        if (all != null) for (MediaController c : all) if (playing(c)) return c.getPackageName();
        if (btPlaying()) return SOURCE_BT;
        // Sans accès aux sessions : Android dit seulement que du son sort.
        if (all == null && audio.isMusicActive()) return musicPackage();
        return null;
    }

    private String musicPackage() {
        SharedPreferences prefs = app.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE);
        return MediaHub.musicPackage(app, prefs);
    }

    /** Session à commander, ou null (Bluetooth, ou rien d'ouvert). */
    private MediaController target() {
        List<MediaController> all = list();
        if (all != null) for (MediaController c : all) if (playing(c)) return c;
        if (btPlaying() || all == null || all.isEmpty()) return null;
        return all.get(0);
    }

    private boolean useBt() {
        return fyt.isReady() && fyt.isPhoneConnected()
                && (fyt.btavPlaying || fyt.btavTitle != null || musicPackage() == null);
    }

    /** @return vrai si la commande envoyée est une pause. */
    boolean toggle() {
        MediaController c = target();
        if (c != null) {
            boolean pause = playing(c);
            if (pause) c.getTransportControls().pause();
            else c.getTransportControls().play();
            return pause;
        }
        if (useBt()) {
            boolean pause = fyt.btavPlaying;
            if (pause) fyt.btavPause();
            else fyt.startBluetoothMusic();
            return pause;
        }
        boolean pause = audio.isMusicActive();
        if (pause) {
            key(null, KeyEvent.KEYCODE_MEDIA_PAUSE);
        } else {
            play(musicPackage());
        }
        return pause;
    }

    void next() {
        MediaController c = target();
        if (c != null) c.getTransportControls().skipToNext();
        else if (useBt()) fyt.btavNext();
        else key(null, KeyEvent.KEYCODE_MEDIA_NEXT);
    }

    /** Lance une source précise, sans jamais ouvrir l'app à l'écran. */
    void play(String source) {
        if (SOURCE_BT.equals(source)) {
            fyt.startBluetoothMusic();
            return;
        }
        List<MediaController> all = list();
        if (all != null && source != null) {
            for (MediaController c : all) {
                if (source.equals(c.getPackageName())) {
                    c.getTransportControls().play();
                    return;
                }
            }
        }
        key(source, KeyEvent.KEYCODE_MEDIA_PLAY);
    }

    /** Touche média envoyée à une app précise, ou à la dernière app musique si pkg est null. */
    private void key(String pkg, int code) {
        long t = SystemClock.uptimeMillis();
        for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
            KeyEvent e = new KeyEvent(t, t, action, code, 0);
            try {
                if (TextUtils.isEmpty(pkg)) {
                    audio.dispatchMediaKeyEvent(e);
                } else {
                    app.sendBroadcast(new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg)
                            .putExtra(Intent.EXTRA_KEY_EVENT, e));
                }
            } catch (RuntimeException ignored) {
            }
        }
    }
}
