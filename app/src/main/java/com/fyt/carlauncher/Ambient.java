package com.fyt.carlauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

/** Couleurs d'ambiance de l'accueil : dégradé des cartes tiré de la pochette ou du ciel. Aucune animation. */
final class Ambient {

    private static final int BINS = 18, SAMPLE = 24;
    private static final int EDGE = 0x1FFFFFFF;

    private Ambient() {}

    /** Carte arrondie en dégradé, avec un fin contour clair. */
    static GradientDrawable card(Context c, int top, int bottom) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{top, bottom});
        d.setCornerRadius(Keypad.dp(c, 20));
        d.setStroke(Keypad.dp(c, 1), EDGE);
        return d;
    }

    /** Couleurs tirées de la pochette, ou null si on ne peut pas la lire. */
    static float[] of(Bitmap art) {
        try {
            Bitmap small = Bitmap.createScaledBitmap(art, SAMPLE, SAMPLE, true);
            int[] px = new int[SAMPLE * SAMPLE];
            small.getPixels(px, 0, SAMPLE, 0, 0, SAMPLE, SAMPLE);
            if (small != art) small.recycle();
            return pick(px);
        } catch (RuntimeException e) {
            return null;   // image protégée par le matériel ou déjà libérée
        }
    }

    /** Haut de la carte : couleur vive mais assez sombre pour du texte blanc. */
    static int top(float[] hs) {
        return hs[1] == 0 ? 0xFF48484C : hsv(hs[0], clamp(hs[1], 0.45f, 0.8f), 0.5f);
    }

    static int bottom(float[] hs) {
        return hs[1] == 0 ? 0xFF1C1C1E : hsv(hs[0], clamp(hs[1], 0.4f, 0.7f), 0.15f);
    }

    /** Version claire, pour la barre de progression et le nom de l'app. */
    static int light(float[] hs) {
        return hs[1] == 0 ? 0xFFE5E5EA : hsv(hs[0], clamp(hs[1], 0.25f, 0.42f), 1f);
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
