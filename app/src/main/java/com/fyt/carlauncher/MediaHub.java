package com.fyt.carlauncher;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * Lecteur de l'écran d'accueil.
 *
 * - Affiche titre / artiste / pochette / progression de l'app qui joue (via les sessions média).
 * - Le bouton lecture montre l'état réel : ▶ quand c'est en pause, ❚❚ quand ça joue.
 * - Si rien ne joue, « lecture » démarre directement l'app musique choisie (Apple Music, Spotify,
 *   musique Bluetooth…) en arrière-plan. L'app n'est jamais ouverte d'ici : c'est le rôle du dock.
 */
final class MediaHub {

    static final String SLOT_MUSIC = "slot_music";
    /** Choix « Musique Bluetooth » dans le sélecteur : aucune app musique, même si Spotify etc. est installé. */
    static final String KEY_MUSIC_BT_ONLY = "slot_music_bt_only";
    private static final String[] MUSIC_CANDIDATES = {
            "com.apple.android.music",
            "com.spotify.music",
            "com.google.android.apps.youtube.music",
            "deezer.android.app",
            "com.amazon.mp3",
    };

    private final Activity activity;
    private final SharedPreferences prefs;
    private final AudioManager audioManager;
    private final MediaSessionManager sessionManager;
    private final ComponentName listenerComponent;
    private final Handler handler = new Handler(Looper.getMainLooper());
    /** Handler séparé : l'attente du démarrage de la musique doit survivre à onPause. */
    private final Handler launchHandler = new Handler(Looper.getMainLooper());

    private final TextView tvSource, tvTitle, tvArtist;
    private final ImageView imgArt;
    private final ImageButton btnPlay;
    private final ProgressBar progress;
    private final View btnAccess;

    private MediaController controller;
    private final FytBt fyt;
    private boolean started;
    private Boolean shownPlaying;
    /** Après un appui, on garde l'état affiché le temps que l'app réagisse (évite le clignotement). */
    private long holdStateUntil;

    MediaHub(Activity activity, SharedPreferences prefs, ComponentName listenerComponent) {
        this.activity = activity;
        this.prefs = prefs;
        this.listenerComponent = listenerComponent;
        this.audioManager = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        this.sessionManager = (MediaSessionManager) activity.getSystemService(Context.MEDIA_SESSION_SERVICE);
        this.fyt = FytBt.get(activity);
        tvSource = activity.findViewById(R.id.tvMusicSource);
        tvTitle = activity.findViewById(R.id.tvTrackTitle);
        tvArtist = activity.findViewById(R.id.tvTrackArtist);
        imgArt = activity.findViewById(R.id.imgAlbumArt);
        btnPlay = activity.findViewById(R.id.btnPlayPause);
        progress = activity.findViewById(R.id.progressTrack);
        btnAccess = activity.findViewById(R.id.btnEnableMediaAccess);
    }

    // ---------------------------------------------------------------- app musique associée

    /** App musique choisie, sinon la première app connue installée, sinon null (Bluetooth / dernière app). */
    String musicPackage() {
        return musicPackage(activity, prefs);
    }

    static String musicPackage(Context context, SharedPreferences prefs) {
        if (prefs.getBoolean(KEY_MUSIC_BT_ONLY, false)) return null;
        String pkg = prefs.getString(SLOT_MUSIC + MainActivity.KEY_PKG_SUFFIX, null);
        if (!TextUtils.isEmpty(pkg) && Apps.isInstalled(context, pkg)) return pkg;
        for (String candidate : MUSIC_CANDIDATES) {
            if (Apps.isInstalled(context, candidate)) return candidate;
        }
        return null;
    }

    // ---------------------------------------------------------------- cycle de vie

    void start() {
        started = true;
        fyt.addListener(fytListener);
        if (!hasNotificationAccess()) {
            btnAccess.setVisibility(View.VISIBLE);
            bind(null);
        } else {
            btnAccess.setVisibility(View.GONE);
            try {
                sessionManager.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent);
                bind(pickController(sessionManager.getActiveSessions(listenerComponent)));
            } catch (SecurityException e) {
                btnAccess.setVisibility(View.VISIBLE);
                bind(null);
            }
        }
        handler.post(ticker);
    }

    void stop() {
        started = false;
        fyt.removeListener(fytListener);
        handler.removeCallbacksAndMessages(null);
        try {
            sessionManager.removeOnActiveSessionsChangedListener(sessionsListener);
        } catch (Exception ignored) {
        }
        if (controller != null) {
            try {
                controller.unregisterCallback(callback);
            } catch (Exception ignored) {
            }
            controller = null;
        }
    }

    void openNotificationAccessSettings() {
        try {
            activity.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            activity.startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    private boolean hasNotificationAccess() {
        String flat = Settings.Secure.getString(activity.getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(activity.getPackageName());
    }

    // ---------------------------------------------------------------- sessions

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener =
            controllers -> bind(pickController(controllers));

    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            readDuration(metadata);
            renderMetadata(metadata);
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            playback = state;
            renderPlaying(isPlaying(state));
            renderProgress();
        }

        @Override
        public void onSessionDestroyed() {
            refreshSessions();
        }
    };

    /**
     * Priorité à la session Android qui joue ; sinon, si la musique Bluetooth de l'iPhone joue, aucune session
     * (le lecteur passe sur le Bluetooth FYT) ; sinon la session la plus récente, même en pause.
     */
    private MediaController pickController(List<MediaController> list) {
        if (list != null) {
            for (MediaController c : list) {
                if (isPlaying(c.getPlaybackState())) return c;
            }
        }
        if (fyt.isReady() && fyt.isPhoneConnected() && fyt.btavPlaying) return null;
        return list == null || list.isEmpty() ? null : list.get(0);
    }

    private void refreshSessions() {
        if (!started) return;
        try {
            bind(pickController(sessionManager.getActiveSessions(listenerComponent)));
        } catch (Exception e) {
            bind(null);
        }
    }

    /** Gardés en mémoire : relire les métadonnées chaque seconde recopiait aussi la pochette. */
    private PlaybackState playback;
    private long durationMs;

    private void readDuration(MediaMetadata md) {
        durationMs = md != null ? md.getLong(MediaMetadata.METADATA_KEY_DURATION) : 0;
    }

    private void bind(MediaController next) {
        if (controller != null && next != null && controller.getSessionToken().equals(next.getSessionToken())) {
            return;
        }
        if (controller != null) {
            try {
                controller.unregisterCallback(callback);
            } catch (Exception ignored) {
            }
        }
        controller = next;
        playback = null;
        durationMs = 0;
        if (controller != null) {
            controller.registerCallback(callback, handler);
            tvSource.setText(Apps.labelOf(activity, controller.getPackageName()));
            MediaMetadata md = controller.getMetadata();
            playback = controller.getPlaybackState();
            readDuration(md);
            renderMetadata(md);
            renderPlaying(isPlaying(playback));
        } else {
            renderIdle();
        }
        renderProgress();
    }

    // ---------------------------------------------------------------- musique Bluetooth FYT (iPhone)

    /** Vrai quand la musique passe par le Bluetooth FYT (pas de session Android, ex. iPhone en A2DP). */
    private boolean useFytBt() {
        return controller == null && fyt.isReady() && fyt.isPhoneConnected()
                && (fyt.btavTitle != null || fyt.btavPlaying || musicPackage() == null);
    }

    private boolean isIdlePlaying() {
        if (fyt.isReady() && fyt.btavPlaying) return true;
        return audioManager != null && audioManager.isMusicActive();
    }

    /** Aucune session Android : titre de la musique Bluetooth FYT si connu, sinon écran d'attente. */
    private void renderIdle() {
        if (useFytBt() && !TextUtils.isEmpty(fyt.btavTitle)) {
            tvSource.setText(fyt.phoneName != null
                    ? activity.getString(R.string.music_bt_source, fyt.phoneName)
                    : activity.getString(R.string.music_bt));
            tvTitle.setText(fyt.btavTitle);
            tvArtist.setText(fyt.btavArtist != null ? fyt.btavArtist : "");
        } else {
            String pkg = musicPackage();
            tvSource.setText(pkg != null ? Apps.labelOf(activity, pkg)
                    : (fyt.isPhoneConnected() ? activity.getString(R.string.music_bt) : activity.getString(R.string.music_title)));
            tvTitle.setText(R.string.media_idle_title);
            tvArtist.setText(R.string.media_idle_artist);
        }
        showPlaceholderArt();
        if (SystemClock.elapsedRealtime() > holdStateUntil) renderPlaying(isIdlePlaying());
    }

    private final FytBt.Listener fytListener = code -> {
        if (!started) return;
        if (controller != null) {
            // Une app Android en pause était affichée : si l'iPhone se met à jouer, le lecteur passe sur lui.
            // MediaHub.this.fyt : champ final affecté dans le constructeur, après ce champ (règle d'affectation Java).
            if (code == FytBt.U_BTAV_PLAY_STATE && MediaHub.this.fyt.btavPlaying
                    && !isPlaying(controller.getPlaybackState())) {
                refreshSessions();
            }
            return;
        }
        if (code == FytBt.U_BTAV_TITLE || code == FytBt.U_BTAV_ARTIST || code == FytBt.U_PHONE_STATE
                || code == FytBt.U_PHONE_NAME || code == -1) {
            renderIdle();
        } else if (code == FytBt.U_BTAV_PLAY_STATE) {
            holdStateUntil = 0;
            renderPlaying(isIdlePlaying());
        }
        if (code == FytBt.U_BTAV_PLAY_TIME || code == FytBt.U_BTAV_TOTAL_TIME) renderProgress();
    };

    private static boolean isPlaying(PlaybackState state) {
        if (state == null) return false;
        int s = state.getState();
        return s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING
                || s == PlaybackState.STATE_CONNECTING;
    }

    // ---------------------------------------------------------------- rendu

    private void renderMetadata(MediaMetadata md) {
        if (md == null) return;
        String title = md.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (TextUtils.isEmpty(artist)) artist = md.getString(MediaMetadata.METADATA_KEY_ALBUM);
        Bitmap art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_ART);

        tvTitle.setText(!TextUtils.isEmpty(title) ? title : activity.getString(R.string.media_idle_title));
        tvArtist.setText(artist != null ? artist : "");
        if (art != null) {
            imgArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
            imgArt.setImageBitmap(art);
            applyAmbient(art);
        } else {
            showPlaceholderArt();
        }
    }

    /** Fond de l'écran tiré de la pochette. Sans pochette : gris foncé. */
    private void applyAmbient(Bitmap art) {
        shownArt = art;
        if (!HomeTheme.isLiquid(prefs)) return;   // style Normal : fond noir, rien à calculer
        float[] hs = art != null ? Ambient.of(art) : null;
        if (hs == null) {
            hs = NO_ART;
            art = null;
        }
        // Les apps renvoient souvent les mêmes infos : on ne refait rien si la pochette est la même.
        if (java.util.Arrays.equals(hs, shownAmbient)) return;
        shownAmbient = hs;
        int[] px = Ambient.backPixels(art, hs);
        Liquid.setBack(px);
        activity.findViewById(R.id.homeRoot).setBackground(Ambient.backdrop(activity, px));
        for (int id : LIQUID) {
            View v = activity.findViewById(id);
            if (v.getBackground() != null) v.getBackground().invalidateSelf();
        }
    }

    /** Vues en verre liquide de l'accueil, à redessiner quand la pochette change. */
    static final int[] LIQUID = {R.id.dock, R.id.cardMusicPanel, R.id.cardInfo, R.id.btnPlayPause};

    private static final float[] NO_ART = {0, 0};
    private float[] shownAmbient;
    private Bitmap shownArt;

    void demoAmbient(Bitmap b) { applyAmbient(b); }

    void themeChanged() {
        shownAmbient = null;
        applyAmbient(shownArt);
    }

    private void showPlaceholderArt() {
        applyAmbient(null);
        imgArt.setScaleType(ImageView.ScaleType.CENTER);
        imgArt.setImageResource(R.drawable.ic_music_placeholder);
    }

    private void renderPlaying(boolean playing) {
        if (shownPlaying != null && shownPlaying == playing) return;
        shownPlaying = playing;
        btnPlay.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        btnPlay.setContentDescription(playing ? "Pause" : "Lecture");
    }

    private void renderProgress() {
        if (controller == null) {
            if (useFytBt() && fyt.btavDurationMs > 0 && fyt.btavPositionMs >= 0) {
                progress.setVisibility(View.VISIBLE);
                progress.setProgress((int) (1000L * Math.min(fyt.btavPositionMs, fyt.btavDurationMs) / fyt.btavDurationMs));
            } else {
                progress.setVisibility(View.INVISIBLE);
            }
            return;
        }
        PlaybackState st = playback;
        long duration = durationMs;
        if (duration <= 0 || st == null || st.getPosition() < 0) {
            progress.setVisibility(View.INVISIBLE);
            return;
        }
        long pos = st.getPosition();
        if (st.getState() == PlaybackState.STATE_PLAYING) {
            pos += (long) ((SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime()) * st.getPlaybackSpeed());
        }
        progress.setVisibility(View.VISIBLE);
        progress.setProgress((int) (1000L * Math.max(0, Math.min(pos, duration)) / duration));
    }

    private int idleTicks;

    /** Toutes les secondes : progression + état réel quand aucune session n'est visible (Bluetooth). */
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!started) return;
            if (controller == null) {
                if (SystemClock.elapsedRealtime() > holdStateUntil) renderPlaying(isIdlePlaying());
            } else if (!isPlaying(playback) && ++idleTicks % 5 == 0) {
                refreshSessions();   // une autre app a peut-être pris le relais
            }
            renderProgress();
            handler.postDelayed(this, 1000);
        }
    };

    // ---------------------------------------------------------------- commandes

    void togglePlayPause() {
        holdStateUntil = SystemClock.elapsedRealtime() + 2500;
        if (controller != null) {
            MediaController.TransportControls tc = controller.getTransportControls();
            if (isPlaying(controller.getPlaybackState())) {
                tc.pause();
                CarWatch.get(activity).userPaused();
                renderPlaying(false);
            } else {
                tc.play();
                renderPlaying(true);
            }
            return;
        }
        if (useFytBt()) {
            if (fyt.btavPlaying) {
                fyt.btavPause();
                CarWatch.get(activity).userPaused();
                renderPlaying(false);
            } else {
                fyt.startBluetoothMusic();   // source BT + lecture : relance Apple Music sur l'iPhone
                renderPlaying(true);
            }
            return;
        }
        if (audioManager != null && audioManager.isMusicActive()) {
            dispatchKey(KeyEvent.KEYCODE_MEDIA_PAUSE);
            CarWatch.get(activity).userPaused();
            renderPlaying(false);
            return;
        }
        startMusic();
    }

    void previous() {
        if (controller != null) controller.getTransportControls().skipToPrevious();
        else if (useFytBt()) fyt.btavPrev();
        else dispatchKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
    }

    void next() {
        if (controller != null) controller.getTransportControls().skipToNext();
        else if (useFytBt()) fyt.btavNext();
        else dispatchKey(KeyEvent.KEYCODE_MEDIA_NEXT);
    }

    /**
     * Démarre la musique sans jamais ouvrir l'app (seul le bouton Musique du dock l'ouvre).
     * Si l'app choisie ne répond pas en 4 s, on essaie la musique Bluetooth du téléphone connecté.
     */
    private void startMusic() {
        final String pkg = musicPackage();
        renderPlaying(true);
        if (pkg != null) {
            sendMediaButton(pkg, KeyEvent.KEYCODE_MEDIA_PLAY);
        } else {
            dispatchKey(KeyEvent.KEYCODE_MEDIA_PLAY);
        }
        holdStateUntil = SystemClock.elapsedRealtime() + 5000;
        final long startedAt = SystemClock.elapsedRealtime();
        launchHandler.removeCallbacksAndMessages(null);
        launchHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (isSomethingPlaying()) return;
                if (SystemClock.elapsedRealtime() - startedAt < 4000) {
                    launchHandler.postDelayed(this, 500);
                    return;
                }
                if (fyt.isReady() && fyt.isPhoneConnected() && !fyt.isInCall()) {
                    holdStateUntil = SystemClock.elapsedRealtime() + 2500;
                    fyt.startBluetoothMusic();
                    return;
                }
                holdStateUntil = 0;
                renderPlaying(false);
                Toast.makeText(activity, pkg != null
                        ? activity.getString(R.string.music_open_app, Apps.labelOf(activity, pkg))
                        : activity.getString(R.string.music_no_app), Toast.LENGTH_LONG).show();
            }
        }, 1000);
    }

    private boolean isSomethingPlaying() {
        if (fyt.btavPlaying || (audioManager != null && audioManager.isMusicActive())) return true;
        try {
            List<MediaController> list = sessionManager.getActiveSessions(listenerComponent);
            for (MediaController c : list) if (isPlaying(c.getPlaybackState())) return true;
        } catch (Exception ignored) {
        }
        return false;
    }

    private void sendMediaButton(String pkg, int keyCode) {
        long t = SystemClock.uptimeMillis();
        for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
            Intent i = new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg);
            i.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(t, t, action, keyCode, 0));
            try {
                activity.sendBroadcast(i);
            } catch (Exception ignored) {
            }
        }
    }

    private void dispatchKey(int keyCode) {
        if (audioManager == null) return;
        long t = SystemClock.uptimeMillis();
        audioManager.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0));
        audioManager.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, keyCode, 0));
    }
}
