package com.fyt.carlauncher;

import android.app.Activity;
import android.content.Context;
import android.graphics.*;
import android.os.Handler;
import android.view.View;
import android.widget.*;

/** Captures seulement : faux contenu. */
final class Demo {
    static void prepare(Activity a) {
    }

    static Bitmap art(boolean light) {
        Bitmap b = Bitmap.createBitmap(500, 500, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 500, 500, light ? 0xFFF7F3E8 : 0xFF14062E, light ? 0xFFE9C9B0 : 0xFFC4175C, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 500, 500, p);
        p.setShader(null);
        p.setColor(light ? 0xFFE4572E : 0xFFFF9F2E);
        c.drawCircle(330, 170, 110, p);
        p.setColor(light ? 0xFF2E86AB : 0xFF1CB5D8);
        c.drawCircle(90, 370, 120, p);
        return b;
    }

    static void run(MainActivity a, MediaHub hub, LiveMap map) {
        String s = a.getIntent().getStringExtra("state");
        if (s == null) return;
        if (!s.equals("nav")) a.demoStop();
        Bitmap art = art(s.equals("light"));
        Handler h = new Handler();
        h.postDelayed(new Runnable() {
            @Override public void run() {
                if (a.isDestroyed()) return;
                boolean idle = s.equals("idle");
                if (!idle) {
                    text(a, R.id.tvMusicSource, "Apple Music");
                    text(a, R.id.tvTrackTitle, s.equals("long") ? "Everything I Wanted to Tell You Before the Sun Goes Down (Remastered)" : "Blinding Lights");
                    text(a, R.id.tvTrackArtist, s.equals("long") ? "The Really Long Band Name Orchestra feat. Someone Else" : "The Weeknd");
                    ImageView i = a.findViewById(R.id.imgAlbumArt);
                    i.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    i.setImageBitmap(art);
                    hub.demoAmbient(art);
                    ProgressBar pb = a.findViewById(R.id.progressTrack);
                    pb.setVisibility(View.VISIBLE);
                    pb.setProgress(420);
                    ((ImageView) a.findViewById(R.id.btnPlayPause)).setImageResource(R.drawable.ic_pause);
                    a.findViewById(R.id.btnEnableMediaAccess).setVisibility(View.GONE);
                    text(a, R.id.tvSpeed, "54");
                }
                View g = a.findViewById(R.id.weatherGroup);
                if (g != null && !idle) {
                    g.setVisibility(View.VISIBLE);
                    text(a, R.id.tvTemp, "\u22124°");
                    ((ImageView) a.findViewById(R.id.imgWeather)).setImageResource(R.drawable.ic_w_snow);
                }
                if (s.equals("nav")) {
                    View w = a.findViewById(R.id.tvWeatherText), d = a.findViewById(R.id.dateGroup);
                    if (d == null) d = a.findViewById(R.id.tvDate);
                    d.setVisibility(View.GONE);
                    w.setVisibility(View.VISIBLE);
                    text(a, R.id.tvWeatherText, "Neige\nvers 23 h");
                    if (g != null) ((ImageView) a.findViewById(R.id.imgWeather)).setColorFilter(0xFFFFD60A);
                }
                if (!s.equals("idle") && a.findViewById(R.id.tvPhoneSub) != null) text(a, R.id.tvPhoneSub, "iPhone");
                else if (!s.equals("idle")) a.findViewById(R.id.dotPhone).setVisibility(View.VISIBLE);
                h.postDelayed(this, 150);
            }
        }, 1500);
        if (s.equals("settings")) h.postDelayed(a::demoSettings, 2500);
        if (s.equals("search")) h.postDelayed(() -> a.findViewById(R.id.btnSearchPlace).performClick(), 2500);
        if (s.equals("nav")) h.postDelayed(a::demoNav, 5000);
        if (s.equals("type")) {
            h.postDelayed(() -> a.findViewById(R.id.btnSearchPlace).performClick(), 2500);
            h.postDelayed(() -> keys((android.view.ViewGroup) a.findViewById(R.id.searchKeyboard), "MCGILL"), 3500);
        }
        if (s.equals("phone")) h.postDelayed(() -> a.startActivity(new android.content.Intent(a, PhoneActivity.class)), 2500);
    }

    static void keys(android.view.ViewGroup box, String word) {
        for (char c : word.toCharArray())
            for (int r = 0; r < box.getChildCount(); r++) {
                android.view.ViewGroup row = (android.view.ViewGroup) box.getChildAt(r);
                for (int k = 0; k < row.getChildCount(); k++)
                    if (row.getChildAt(k) instanceof TextView && String.valueOf(c).contentEquals(((TextView) row.getChildAt(k)).getText()))
                        row.getChildAt(k).performClick();
            }
    }

    static void text(Activity a, int id, String t) {
        TextView v = a.findViewById(id);
        if (!t.contentEquals(v.getText())) v.setText(t);
    }
}
