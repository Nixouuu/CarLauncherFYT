package com.fyt.carlauncher;

import android.app.Activity;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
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
        View art = a.findViewById(R.id.imgAlbumArt);
        // Le fond prend le focus de départ : sinon Android surligne un bouton à l'ouverture.
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        if (android.os.Build.VERSION.SDK_INT >= 26) root.setDefaultFocusHighlightEnabled(false);
        root.requestFocus();
        // Coins arrondis : l'attribut XML clipToOutline est ignoré avant Android 12, il faut le faire ici.
        map.setClipToOutline(true);
        art.setClipToOutline(true);
        art.setBackgroundResource(liquid ? R.drawable.bg_glass_fill : R.drawable.bg_art);
        a.findViewById(R.id.btnNavWaze).setBackgroundResource(liquid ? R.drawable.bg_glass_fill : R.drawable.bg_chip);
        // Blanc plein dans tous les styles : en verre, le bouton le plus utilisé se confondait avec la carte.
        a.findViewById(R.id.btnPlayPause).setBackgroundResource(R.drawable.bg_circle_white);
        if (liquid) {
            Liquid.card(dock, root);
            Liquid.card(music, root);
            Liquid.card(info, root);
            map.setBackgroundResource(R.drawable.bg_map);
            map.setForeground(Glass.edge(a, 28));
            speed.setBackground(Glass.overlay(a, 18));
            bar.setBackground(Glass.overlay(a, 18));
            banner.setBackground(Glass.tinted(a, 0xFF1A6E3F, 0xFF0F4A2A, 18));
            recenter.setBackground(Glass.button(a, 25));
            search.setBackground(Glass.button(a, 30));
        } else {
            root.setBackground(null);                 // le fond noir de la fenêtre suffit
            dock.setBackground(null);
            music.setBackgroundResource(R.drawable.bg_card);
            if (info != null) info.setBackgroundResource(R.drawable.bg_card);
            map.setBackgroundResource(R.drawable.bg_card);
            map.setForeground(null);
            speed.setBackgroundResource(R.drawable.bg_overlay);
            bar.setBackgroundResource(R.drawable.bg_overlay);
            banner.setBackgroundResource(R.drawable.bg_nav_banner);
            recenter.setBackgroundResource(R.drawable.bg_circle_dark);
            if (!isClassic(prefs)) search.setBackgroundResource(R.drawable.bg_circle_dark);
        }
        int pad = Keypad.dp(a, isClassic(prefs) ? 15 : 12);
        for (int i = 0; i < TILES.length; i++) {
            View tile = a.findViewById(TILES[i]);
            tile.setBackgroundResource(liquid ? R.drawable.bg_dock_item : TILE_COLORS[i]);
            tile.setPadding(pad, pad, pad, pad);
        }
        // Point « téléphone connecté » : sur le coin de l'icône en Liquide, sur le coin du carré sinon.
        int shift = Keypad.dp(a, liquid ? 16 : 23);
        View dot = a.findViewById(R.id.dotPhone);
        dot.setBackgroundResource(liquid ? R.drawable.bg_dot_liquid : R.drawable.bg_dot);
        dot.setTranslationX(shift);
        dot.setTranslationY(-shift);
        ((TextView) a.findViewById(R.id.tvMusicSource)).setTextColor(liquid ? 0x99FFFFFF : 0xFFFF6B81);
    }

    /** Écran de choix par-dessus l'accueil. Il ne se ferme qu'en touchant un des deux styles. */
    static void closeChooser(Activity a) {
        View panel = a.findViewById(R.id.themeChooser);
        if (panel != null) ((ViewGroup) panel.getParent()).removeView(panel);
    }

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
