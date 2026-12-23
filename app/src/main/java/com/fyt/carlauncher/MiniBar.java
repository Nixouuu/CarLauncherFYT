package com.fyt.carlauncher;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Petite barre par-dessus Waze et les autres apps : accueil, pause, suivant, et notre prochain virage si un
 * guidage est en cours. On la déplace au doigt (place retenue) ; un appui long la cache jusqu'au retour à l'accueil.
 */
final class MiniBar {

    static final String KEY_ENABLED = "mini_bar";
    private static final String KEY_X = "mini_bar_x", KEY_Y = "mini_bar_y";

    private final Context app;
    private final CarWatch watch;
    private final SharedPreferences prefs;
    private final WindowManager wm;
    private WindowManager.LayoutParams params;
    private LinearLayout view;
    private ImageButton btnPlay;
    private View turnGroup;
    private ImageView turnArrow;
    private TextView turnDistance;
    private boolean shown, dismissed;
    private Boolean shownPlaying;
    /** Après un appui, l'icône garde l'état demandé le temps que l'app réagisse. */
    private long holdUntil;
    private String error;

    MiniBar(Context app, CarWatch watch) {
        this.app = app;
        this.watch = watch;
        prefs = app.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE);
        wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
    }

    static boolean isActive(Context c, SharedPreferences prefs) {
        return prefs.getBoolean(KEY_ENABLED, true) && Settings.canDrawOverlays(c);
    }

    /** Écran d'Android où autoriser l'affichage par-dessus les autres apps. */
    static boolean openPermission(Context c) {
        for (Intent i : new Intent[]{
                new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.getPackageName())),
                new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)}) {
            try {
                c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            } catch (RuntimeException ignored) {
            }
        }
        return false;
    }

    boolean isShown() {
        return shown;
    }

    void onHomeShown() {
        dismissed = false;
    }

    void update(boolean wanted) {
        if (wanted && !dismissed && isActive(app, prefs)) {
            show();
            if (shown) refresh();
        } else {
            hide();
        }
    }

    private void show() {
        if (shown) return;
        if (view == null) build();
        try {
            wm.addView(view, params);
            shown = true;
            error = null;
        } catch (RuntimeException e) {
            error = e.getClass().getSimpleName();
        }
    }

    private void hide() {
        if (!shown) return;
        shown = false;
        try {
            wm.removeViewImmediate(view);
        } catch (RuntimeException ignored) {
        }
    }

    private void refresh() {
        if (android.os.SystemClock.elapsedRealtime() > holdUntil) {
            renderPlaying(watch.music.playingSource() != null);
        }
        Navigator nav = watch.navigator();
        turnGroup.setVisibility(nav != null ? View.VISIBLE : View.GONE);
        if (nav != null) nav.copyManeuver(turnArrow, turnDistance);
    }

    private void renderPlaying(boolean playing) {
        if (shownPlaying != null && shownPlaying == playing) return;
        shownPlaying = playing;
        btnPlay.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        btnPlay.setContentDescription(playing ? "Pause" : "Lecture");
    }

    private void build() {
        view = new LinearLayout(app);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setBackgroundResource(R.drawable.bg_mini_bar);
        int p = dp(4);
        view.setPadding(p, p, p, p);

        view.addView(button(R.drawable.ic_home, "Accueil", this::goHome));

        LinearLayout turn = new LinearLayout(app);
        turn.setGravity(Gravity.CENTER_VERTICAL);
        turn.setPadding(dp(6), 0, dp(10), 0);
        turnArrow = new ImageView(app);
        turn.addView(turnArrow, new LinearLayout.LayoutParams(dp(34), dp(34)));
        turnDistance = new TextView(app);
        turnDistance.setTextColor(0xFFFFFFFF);
        turnDistance.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        turnDistance.setPadding(dp(6), 0, 0, 0);
        turnDistance.setSingleLine();
        turn.addView(turnDistance);
        turn.setOnTouchListener(new Dragger(this::goHome));
        turnGroup = turn;
        view.addView(turn);

        btnPlay = button(R.drawable.ic_play, "Lecture", () -> {
            boolean paused = watch.music.toggle();
            if (paused) watch.userPaused();
            renderPlaying(!paused);
            holdUntil = android.os.SystemClock.elapsedRealtime() + 2500;
        });
        btnPlay.setColorFilter(0xFFFFFFFF);   // icônes noires, faites pour le bouton blanc de l'accueil
        view.addView(btnPlay);
        view.addView(button(R.drawable.ic_next, "Suivant", watch.music::next));

        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        Point screen = screen();
        params.x = prefs.getInt(KEY_X, (screen.x - dp(176)) / 2);
        params.y = prefs.getInt(KEY_Y, dp(8));
    }

    private ImageButton button(int icon, String label, Runnable action) {
        ImageButton b = new ImageButton(app);
        b.setImageResource(icon);
        b.setContentDescription(label);
        b.setBackgroundResource(R.drawable.bg_circle_clear);
        b.setScaleType(ImageView.ScaleType.CENTER);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(56), dp(56)));
        b.setOnTouchListener(new Dragger(action));
        return b;
    }

    private void goHome() {
        try {
            app.startActivity(new Intent(app, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        } catch (RuntimeException ignored) {
        }
    }

    /** Toucher = action, glisser = déplacer, appui long = cacher. */
    private final class Dragger implements View.OnTouchListener {
        private final Runnable action;
        private final int slop = ViewConfiguration.get(app).getScaledTouchSlop() * 2;
        private float downX, downY;
        private int startX, startY;
        private boolean dragging, done;

        private final Runnable longPress = () -> {
            done = true;
            dismissed = true;
            hide();
        };

        Dragger(Runnable action) {
            this.action = action;
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = params.x;
                    startY = params.y;
                    dragging = done = false;
                    v.setPressed(true);
                    v.postDelayed(longPress, 800);
                    break;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (!dragging && !done && Math.hypot(dx, dy) > slop) {
                        dragging = true;
                        v.setPressed(false);
                        v.removeCallbacks(longPress);
                    }
                    if (dragging && shown) {
                        Point s = screen();
                        params.x = Math.max(0, Math.min(s.x - view.getWidth(), startX + (int) dx));
                        params.y = Math.max(0, Math.min(s.y - view.getHeight(), startY + (int) dy));
                        wm.updateViewLayout(view, params);
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.removeCallbacks(longPress);
                    v.setPressed(false);
                    if (dragging) {
                        prefs.edit().putInt(KEY_X, params.x).putInt(KEY_Y, params.y).apply();
                    } else if (!done && e.getActionMasked() == MotionEvent.ACTION_UP) {
                        ClickSound.get(app).play();
                        action.run();
                    }
                    break;
            }
            return true;
        }
    }

    private Point screen() {
        Point p = new Point();
        wm.getDefaultDisplay().getSize(p);
        return p;
    }

    private int dp(int v) {
        return Keypad.dp(app, v);
    }

    String status() {
        return (prefs.getBoolean(KEY_ENABLED, true) ? "activée" : "désactivée")
                + ", autorisation " + (Settings.canDrawOverlays(app) ? "oui" : "non")
                + (error != null ? ", erreur " + error : "");
    }
}
