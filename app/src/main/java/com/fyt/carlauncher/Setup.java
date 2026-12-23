package com.fyt.carlauncher;

import android.app.Activity;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Questionnaire en trois écrans : style de l'accueil, carte, véhicule. Proposé une fois après une mise à jour qui
 * ajoute des choix, et dans Réglages. Rien n'est enregistré avant la dernière réponse.
 */
final class Setup {

    /** À augmenter quand une version ajoute un choix : le questionnaire est alors proposé de nouveau. */
    private static final int VERSION = 1;
    private static final String KEY_DONE = "setup_done";

    private static final class Option {
        final String value;
        final int image, label;

        Option(String value, int image, int label) {
            this.value = value;
            this.image = image;
            this.label = label;
        }
    }

    private static final int[] TITLES = {R.string.setup_style, R.string.setup_map, R.string.setup_vehicle};
    private static final Option[][] PAGES = {
            {new Option(HomeTheme.NORMAL, R.drawable.theme_normal, R.string.theme_normal),
                    new Option(HomeTheme.LIQUID, R.drawable.theme_liquid, R.string.theme_liquid),
                    new Option(HomeTheme.CLASSIC, R.drawable.theme_classic, R.string.theme_classic)},
            {new Option("true", R.drawable.map_new, R.string.setup_map_new),
                    new Option("false", R.drawable.map_old, R.string.theme_classic)},
            {new Option(Vehicle.LANCER, R.drawable.vehicle_lancer, R.string.vehicle_lancer),
                    new Option(Vehicle.AUTO, R.drawable.vehicle_auto, R.string.vehicle_auto),
                    new Option(Vehicle.ARROW, R.drawable.ic_car_3d, R.string.vehicle_arrow),
                    new Option(Vehicle.POINT, R.drawable.ic_car_point, R.string.vehicle_point)}};

    private final Activity activity;
    private final SharedPreferences prefs;
    private final ClickSound sound;
    private final Runnable done;
    private final View panel;
    private final String[] picks;
    private int page;

    static boolean isDone(SharedPreferences prefs) {
        return prefs.getInt(KEY_DONE, 0) >= VERSION;
    }

    static void show(Activity activity, SharedPreferences prefs, ClickSound sound, Runnable done) {
        if (activity.findViewById(R.id.setupPanel) == null) new Setup(activity, prefs, sound, done);
    }

    /** @return vrai si le questionnaire était ouvert. */
    static boolean close(Activity activity) {
        View panel = activity.findViewById(R.id.setupPanel);
        if (panel == null) return false;
        ((ViewGroup) panel.getParent()).removeView(panel);
        return true;
    }

    private Setup(Activity activity, SharedPreferences prefs, ClickSound sound, Runnable done) {
        this.activity = activity;
        this.prefs = prefs;
        this.sound = sound;
        this.done = done;
        picks = new String[]{HomeTheme.current(prefs), String.valueOf(prefs.getBoolean(GlMap.KEY_ENABLED, false)),
                Vehicle.current(prefs)};
        ViewGroup content = activity.findViewById(android.R.id.content);
        panel = activity.getLayoutInflater().inflate(R.layout.view_setup, content, false);
        panel.findViewById(R.id.btnSetupBack).setOnClickListener(v -> {
            sound.play();
            page--;
            showPage();
        });
        content.addView(panel);
        showPage();
    }

    private void showPage() {
        ((TextView) panel.findViewById(R.id.tvSetupTitle)).setText(TITLES[page]);
        ((TextView) panel.findViewById(R.id.tvSetupStep)).setText(
                activity.getString(R.string.setup_step, page + 1, PAGES.length));
        panel.findViewById(R.id.btnSetupBack).setVisibility(page > 0 ? View.VISIBLE : View.INVISIBLE);
        LinearLayout row = panel.findViewById(R.id.setupOptions);
        row.removeAllViews();
        for (final Option o : PAGES[page]) {
            View card = activity.getLayoutInflater().inflate(R.layout.item_setup_option, row, false);
            ImageView image = card.findViewById(R.id.imgSetupOption);
            image.setImageResource(o.image);
            image.setClipToOutline(true);
            if (page == 0) {          // accueil complet, sans rien couper
                image.setAdjustViewBounds(true);
                image.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
            } else if (page == 1) {
                image.getLayoutParams().height = Keypad.dp(activity, 240);
            } else {                  // véhicules : entiers ; la flèche et le point restent plus petits que les autos
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                boolean car = o.value.equals(Vehicle.LANCER) || o.value.equals(Vehicle.AUTO);
                int pad = Keypad.dp(activity, car ? 8 : 44);
                image.setPadding(pad, pad, pad, pad);
            }
            ((TextView) card.findViewById(R.id.tvSetupOption)).setText(o.label);
            card.setSelected(o.value.equals(picks[page]));
            card.setOnClickListener(v -> {
                sound.play();
                picks[page] = o.value;
                if (++page < PAGES.length) showPage();
                else finish();
            });
            row.addView(card);
        }
    }

    private void finish() {
        prefs.edit()
                .putString(HomeTheme.KEY, picks[0])
                .putBoolean(GlMap.KEY_ENABLED, Boolean.parseBoolean(picks[1]))
                .putString(Vehicle.KEY, picks[2])
                .putInt(KEY_DONE, VERSION)
                .apply();
        GlMap.retry(prefs);
        close(activity);
        done.run();
    }
}
