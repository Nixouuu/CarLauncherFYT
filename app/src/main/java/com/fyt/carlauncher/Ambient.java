package com.fyt.carlauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;

/** Couleurs d'ambiance de l'accueil : fond flou et teintes tirés de la pochette. Aucune animation. */
final class Ambient {

    private static final int BINS = 18, SAMPLE = 24;

    private Ambient() {}

    private static final int BACK_W = 48, BACK_H = 28;
    /** Assez sombre pour du texte blanc, même avec une pochette toute blanche. */
    private static final float BACK_LIGHT = 0.38f, BACK_MAX = 62f;

    /**
     * Fond de l'écran : pochette floue et assombrie. Le flou est fait sur 48 x 28 pixels puis étiré par la puce
     * graphique : presque gratuit, et une seule fois par chanson.
     */
    static Drawable backdrop(Context c, Bitmap art, float[] hs) {
        if (art != null) {
            try {
                Bitmap small = Bitmap.createScaledBitmap(art, BACK_W, BACK_W, true);
                int[] px = new int[BACK_W * BACK_H];
                small.getPixels(px, 0, BACK_W, 0, (BACK_W - BACK_H) / 2, BACK_W, BACK_H);
                if (small != art) small.recycle();
                for (int pass = 0; pass < 3; pass++) px = blur(px, BACK_W, BACK_H, 4);
                float light = lightFor(px);
                for (int k = 0; k < px.length; k++) px[k] = dim(px[k], light);
                BitmapDrawable d = new BitmapDrawable(c.getResources(),
                        Bitmap.createBitmap(px, BACK_W, BACK_H, Bitmap.Config.ARGB_8888));
                d.setFilterBitmap(true);
                d.setGravity(Gravity.FILL);
                return d;
            } catch (RuntimeException ignored) {
            }
        }
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{bottom(hs), 0xFF0B0B10, top(hs)});
    }

    /** Une pochette claire est assombrie davantage : son point le plus clair ne dépasse pas BACK_MAX. */
    static float lightFor(int[] px) {
        float max = 1;
        for (int p : px) {
            max = Math.max(max, 0.3f * (p >> 16 & 255) + 0.59f * (p >> 8 & 255) + 0.11f * (p & 255));
        }
        return Math.min(BACK_LIGHT, BACK_MAX / max);
    }

    private static int dim(int p, float light) {
        return 0xFF000000 | (int) ((p >> 16 & 255) * light) << 16
                | (int) ((p >> 8 & 255) * light) << 8 | (int) ((p & 255) * light);
    }

    /** Moyenne des voisins, en largeur puis en hauteur. */
    static int[] blur(int[] src, int w, int h, int radius) {
        return blurRows(blurRows(src, w, h, radius, 1, w), h, w, radius, w, 1);
    }

    private static int[] blurRows(int[] src, int len, int lines, int radius, int step, int lineStep) {
        int[] out = new int[src.length];
        for (int l = 0; l < lines; l++) {
            for (int i = 0; i < len; i++) {
                int r = 0, g = 0, b = 0;
                for (int k = -radius; k <= radius; k++) {
                    int p = src[l * lineStep + Math.max(0, Math.min(len - 1, i + k)) * step];
                    r += p >> 16 & 255;
                    g += p >> 8 & 255;
                    b += p & 255;
                }
                int n = 2 * radius + 1;
                out[l * lineStep + i * step] = 0xFF000000 | r / n << 16 | g / n << 8 | b / n;
            }
        }
        return out;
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
