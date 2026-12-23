package com.fyt.carlauncher;

import android.app.Activity;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;

/**
 * Les trois styles de l'accueil : « Normal » (cartes unies, icônes colorées), « Liquide » (verre) et
 * « Comme avant » (disposition d'origine : petite pochette, cartes téléphone et date).
 */
final class HomeTheme {

    private static final String KEY = "home_theme", NORMAL = "normal", LIQUID = "liquid", CLASSIC = "classic";

    private static final int[] TILES = {R.id.dockNav, R.id.dockMusic, R.id.dockPhone, R.id.dockApps,
            R.id.dockCarSystem, R.id.dockSettings};
    private static final int[] TILE_COLORS = {R.drawable.bg_tile_maps, R.drawable.bg_tile_music,
            R.drawable.bg_tile_phone, R.drawable.bg_tile_gray, R.drawable.bg_tile_gray, R.drawable.bg_tile_settings};

    private HomeTheme() {}

    /** Faux tant que l'utilisateur n'a jamais choisi : l'écran de choix est alors obligatoire. */
    static boolean chosen(SharedPreferences prefs) {
        String v = prefs.getString(KEY, null);
        return NORMAL.equals(v) || LIQUID.equals(v) || CLASSIC.equals(v);
    }

    static boolean isLiquid(SharedPreferences prefs) {
        return LIQUID.equals(prefs.getString(KEY, NORMAL));
    }

    static boolean isClassic(SharedPreferences prefs) {
        return CLASSIC.equals(prefs.getString(KEY, NORMAL));
    }

    static int layout(SharedPreferences prefs) {
        return isClassic(prefs) ? R.layout.activity_main_classic : R.layout.activity_main;
    }

    static int label(SharedPreferences prefs) {
        return isClassic(prefs) ? R.string.theme_classic : isLiquid(prefs) ? R.string.theme_liquid : R.string.theme_normal;
    }

    static void apply(Activity a, SharedPreferences prefs) {
        boolean liquid = isLiquid(prefs);
        View root = a.findViewById(R.id.homeRoot), dock = a.findViewById(R.id.dock),
                music = a.findViewById(R.id.cardMusicPanel), info = a.findViewById(R.id.cardInfo),
                map = a.findViewById(R.id.mapContainer), speed = a.findViewById(R.id.speedBox),
                bar = a.findViewById(R.id.navBottomBar), banner = a.findViewById(R.id.navBanner),
                recenter = a.findViewById(R.id.btnRecenter), search = a.findViewById(R.id.btnSearchPlace);
        ImageButton play = a.findViewById(R.id.btnPlayPause);
        if (liquid) {
            Liquid.card(dock, root);
            Liquid.card(music, root);
            Liquid.card(info, root);
            Liquid.bubble(play, root, 2f);
            map.setBackgroundResource(R.drawable.bg_map);
            map.setForeground(Glass.edge(a, 28));
            speed.setBackground(Glass.overlay(a, 18));
            bar.setBackground(Glass.overlay(a, 18));
            banner.setBackground(Glass.tinted(a, 0xE62A9A5C, 0xF0145A33, 18));
            recenter.setBackground(Glass.button(a, 25));
            search.setBackground(Glass.button(a, 25));
            play.setColorFilter(0xFFFFFFFF);          // les icônes lecture et pause sont noires
        } else {
            root.setBackground(null);                 // le fond noir de la fenêtre suffit
            dock.setBackground(null);
            music.setBackgroundResource(R.drawable.bg_card);
            if (info != null) info.setBackgroundResource(R.drawable.bg_card);
            play.setBackgroundResource(R.drawable.bg_circle_white);
            map.setBackgroundResource(R.drawable.bg_card);
            map.setForeground(null);
            speed.setBackgroundResource(R.drawable.bg_overlay);
            bar.setBackgroundResource(R.drawable.bg_overlay);
            banner.setBackgroundResource(R.drawable.bg_nav_banner);
            recenter.setBackgroundResource(R.drawable.bg_circle_dark);
            if (!isClassic(prefs)) search.setBackgroundResource(R.drawable.bg_circle_dark);
            play.clearColorFilter();
        }
        int pad = Keypad.dp(a, liquid ? 12 : 15);
        for (int i = 0; i < TILES.length; i++) {
            View tile = a.findViewById(TILES[i]);
            tile.setBackgroundResource(liquid ? R.drawable.bg_dock_item : TILE_COLORS[i]);
            tile.setPadding(pad, pad, pad, pad);
        }
        // Point du téléphone : contre l'icône en Liquide, au coin du carré en Normal.
        int shift = liquid ? 0 : Keypad.dp(a, 7);
        View dot = a.findViewById(R.id.dotPhone);
        dot.setTranslationX(shift);
        dot.setTranslationY(-shift);
        ((TextView) a.findViewById(R.id.tvMusicSource)).setTextColor(liquid ? 0x99FFFFFF : 0xFFFA2D48);
    }

    /** Écran de choix par-dessus l'accueil. Il ne se ferme qu'en touchant un des deux styles. */
    static void choose(Activity a, SharedPreferences prefs, ClickSound sound, Runnable changed) {
        ViewGroup content = a.findViewById(android.R.id.content);
        if (content.findViewById(R.id.themeChooser) != null) return;
        View panel = a.getLayoutInflater().inflate(R.layout.view_theme_chooser, content, false);
        View normal = panel.findViewById(R.id.themeNormal), liquid = panel.findViewById(R.id.themeLiquid),
                classic = panel.findViewById(R.id.themeClassic);
        if (chosen(prefs)) (isClassic(prefs) ? classic : isLiquid(prefs) ? liquid : normal).setSelected(true);
        View.OnClickListener pick = v -> {
            sound.play();
            boolean wasClassic = isClassic(prefs);
            prefs.edit().putString(KEY, v == classic ? CLASSIC : v == liquid ? LIQUID : NORMAL).apply();
            content.removeView(panel);
            if (wasClassic != isClassic(prefs)) a.recreate();   // l'autre disposition a ses propres vues
            else changed.run();
        };
        normal.setOnClickListener(pick);
        liquid.setOnClickListener(pick);
        classic.setOnClickListener(pick);
        content.addView(panel);
    }
}
