package com.fyt.carlauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.Gravity;

/** Couleurs d'ambiance de l'accueil : fond flou et teintes tirés de la pochette. Aucune animation. */
final class Ambient {

    private static final int BINS = 18, SAMPLE = 24;

    private Ambient() {}

    /** Fond de l'écran : pochette floue et assombrie, ou taches de couleur s'il n'y en a pas. */
    static int[] backPixels(Bitmap art, float[] hs) {
        if (art != null) {
            try {
                Bitmap small = Bitmap.createScaledBitmap(art, Lens.BACK_W, Lens.BACK_W, true);
                int[] px = new int[Lens.BACK_W * Lens.BACK_H];
                small.getPixels(px, 0, Lens.BACK_W, 0, (Lens.BACK_W - Lens.BACK_H) / 2, Lens.BACK_W, Lens.BACK_H);
                if (small != art) small.recycle();
                return Lens.backdrop(px);
            } catch (RuntimeException ignored) {
            }
        }
        return Lens.blobs(top(hs), bottom(hs));
    }

    /** La petite image est étirée par la puce graphique : presque gratuit. */
    static Drawable backdrop(Context c, int[] px) {
        BitmapDrawable d = new BitmapDrawable(c.getResources(),
                Bitmap.createBitmap(px, Lens.BACK_W, Lens.BACK_H, Bitmap.Config.ARGB_8888));
        d.setFilterBitmap(true);
        d.setGravity(Gravity.FILL);
        return d;
    }

    /** Couleurs tirées de la pochette, ou null si on ne peut pas la lire. */
    static float[] of(Bitmap art) {
        try {
            Bitmap small = Bitmap.createScaledBitmap(art, SAMPLE, SAMPLE, true);
            int[] px = new int[SAMPLE * SAMPLE];
            small.getPixels(px, 0, SAMPLE, 0, 0, SAMPLE, SAMPLE);
            if (small != art) small.recycle();
            float[] hs = pick(px);
            // Troisième valeur : empreinte, pour distinguer deux pochettes de même teinte.
            return new float[]{hs[0], hs[1], java.util.Arrays.hashCode(px)};
        } catch (RuntimeException e) {
            return null;   // image protégée par le matériel ou déjà libérée
        }
    }

    /** Fond sans pochette : couleur vive mais assez sombre pour du texte blanc. */
    static int top(float[] hs) {
        return hs[1] == 0 ? 0xFF48484C : hsv(hs[0], clamp(hs[1], 0.45f, 0.8f), 0.5f);
    }

    static int bottom(float[] hs) {
        return hs[1] == 0 ? 0xFF1C1C1E : hsv(hs[0], clamp(hs[1], 0.4f, 0.7f), 0.15f);
    }

    private static int hsv(float h, float s, float v) {
        return Color.HSVToColor(new float[]{h, s, v});
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    /**
     * Teinte dominante de la pochette : {teinte 0-360, saturation 0-1}. Les pixels vifs comptent plus que les
     * gris, sinon presque toutes les pochettes donneraient du brun. Saturation 0 : pochette en noir et blanc.
     */
    static float[] pick(int[] pixels) {
        float[] weight = new float[BINS], hueSum = new float[BINS], satSum = new float[BINS];
        float total = 0;
        for (int p : pixels) {
            float r = (p >> 16 & 255) / 255f, g = (p >> 8 & 255) / 255f, b = (p & 255) / 255f;
            float max = Math.max(r, Math.max(g, b)), delta = max - Math.min(r, Math.min(g, b));
            if (max < 0.12f || delta < 0.08f) continue;
            float h = max == r ? (g - b) / delta : max == g ? 2 + (b - r) / delta : 4 + (r - g) / delta;
            h = (h * 60 + 360) % 360;
            float s = delta / max, w = s * max;
            int i = Math.min(BINS - 1, (int) (h / 360 * BINS));
            weight[i] += w;
            hueSum[i] += h * w;
            satSum[i] += s * w;
            total += w;
        }
        int best = 0;
        for (int i = 1; i < BINS; i++) if (weight[i] > weight[best]) best = i;
        if (total < pixels.length * 0.02f) return new float[]{0, 0};
        return new float[]{hueSum[best] / weight[best], satSum[best] / weight[best]};
    }
}
