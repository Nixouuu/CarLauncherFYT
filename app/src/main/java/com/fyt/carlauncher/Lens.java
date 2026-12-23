package com.fyt.carlauncher;

/**
 * Calcul du verre liquide, sans rien d'Android : fond flou tiré de la pochette, puis image de ce fond vu à travers
 * une goutte de verre (bords qui plient l'image, reflets). Fait une fois par chanson, jamais en continu.
 */
final class Lens {

    static final int BACK_W = 96, BACK_H = 56;

    /** Assez sombre pour du texte blanc, même avec une pochette toute blanche. */
    private static final float BACK_LIGHT = 0.34f, BACK_MAX = 50f;
    /** Couleurs très atténuées : la pochette donne une ambiance, pas une couleur vive. */
    private static final float BACK_COLOR = 0.45f;

    private Lens() {}

    /** Floute et assombrit sur place une image de BACK_W x BACK_H. */
    static int[] backdrop(int[] px) {
        for (int pass = 0; pass < 2; pass++) px = blur(px, BACK_W, BACK_H, 3);
        float max = 1;
        for (int p : px) {
            max = Math.max(max, 0.3f * (p >> 16 & 255) + 0.59f * (p >> 8 & 255) + 0.11f * (p & 255));
        }
        // Une pochette claire est assombrie davantage : son point le plus clair ne dépasse pas BACK_MAX.
        float light = Math.min(BACK_LIGHT, BACK_MAX / max);
        for (int k = 0; k < px.length; k++) {
            int p = px[k];
            float r = p >> 16 & 255, g = p >> 8 & 255, b = p & 255, grey = 0.3f * r + 0.59f * g + 0.11f * b;
            px[k] = argb((grey + (r - grey) * BACK_COLOR) * light, (grey + (g - grey) * BACK_COLOR) * light,
                    (grey + (b - grey) * BACK_COLOR) * light);
        }
        return px;
    }

    /** Fond sans pochette : taches de couleur sur une base sombre. */
    static int[] blobs(int bright, int dark) {
        int[] px = new int[BACK_W * BACK_H];
        for (int y = 0; y < BACK_H; y++) {
            for (int x = 0; x < BACK_W; x++) {
                float u = x / (float) BACK_W, v = y / (float) BACK_H;
                float k = Math.min(1, spot(u, v, 0.05f, 0.1f) + spot(u, v, 0.95f, 0.75f) + 0.6f * spot(u, v, 0.72f, 0.1f));
                px[y * BACK_W + x] = argb(mix(dark >> 16, bright >> 16, k), mix(dark >> 8, bright >> 8, k), mix(dark, bright, k));
            }
        }
        return px;
    }

    private static float spot(float u, float v, float cx, float cy) {
        float dx = (u - cx) * 1.7f, dy = v - cy;
        float k = Math.max(0, 1 - (float) Math.sqrt(dx * dx + dy * dy) / 0.6f);
        return k * k * (3 - 2 * k);
    }

    private static float mix(int a, int b, float k) {
        return (a & 255) + ((b & 255) - (a & 255)) * k;
    }

    /**
     * Le fond vu à travers une plaque de verre arrondie. Toutes les mesures sont en pixels d'écran.
     *
     * @param sw,sh   taille de l'écran couvert par le fond
     * @param x,y,w,h place de la plaque
     * @param scale   taille de l'image produite par rapport à la plaque
     * @param rim     largeur du bord courbé (au plus le rayon)
     * @param gain    luminosité du verre
     */
    static int[] render(int[] back, float sw, float sh, float x, float y, float w, float h, float scale,
                        float radius, float rim, float gain) {
        int ow = size(w, scale), oh = size(h, scale);
        int[] out = new int[ow * oh];
        radius = Math.min(radius, Math.min(w, h) / 2);
        rim = Math.min(rim, radius);
        float depth = rim * 4.5f, fx = BACK_W / sw, fy = BACK_H / sh;
        for (int oy = 0; oy < oh; oy++) {
            for (int ox = 0; ox < ow; ox++) {
                float cx = (ox + 0.5f) / scale - w / 2, cy = (oy + 0.5f) / scale - h / 2;
                // Distance au bord et direction du bord le plus proche.
                float qx = Math.abs(cx) - (w / 2 - radius), qy = Math.abs(cy) - (h / 2 - radius);
                float nx = 0, ny = 0, inside;
                if (qx > 0 && qy > 0) {
                    float len = (float) Math.sqrt(qx * qx + qy * qy);
                    inside = radius - len;
                    nx = Math.signum(cx) * qx / len;
                    ny = Math.signum(cy) * qy / len;
                } else if (qx > qy) {
                    inside = radius - qx;
                    nx = Math.signum(cx);
                } else {
                    inside = radius - qy;
                    ny = Math.signum(cy);
                }
                float t = Math.max(0, Math.min(1, 1 - inside / rim));
                float bend = 1 - (float) Math.sqrt(1 - t * t);
                float lx = x + w / 2 + cx * 0.94f, ly = y + h / 2 + cy * 0.94f, d = bend * depth;
                // Le rouge et le bleu ne plient pas pareil : fine irisation sur le bord.
                float r = sample(back, (lx - nx * d * 0.88f) * fx, (ly - ny * d * 0.88f) * fy, 16);
                float g = sample(back, (lx - nx * d) * fx, (ly - ny * d) * fy, 8);
                float b = sample(back, (lx - nx * d * 1.12f) * fx, (ly - ny * d * 1.12f) * fy, 0);
                float k = gain * (1 + 0.35f * t * t), lift = 9 + 8 * t * t;
                r = r * k + lift;
                g = g * k + lift;
                b = b * k + lift;
                // Lumière venant du haut à gauche, qui ressort plus faiblement en bas à droite.
                float l = -0.6f * nx - 0.8f * ny;
                float shine = l * l * (l > 0 ? 0.32f : 0.16f) * t * t * t * t * t * t;
                out[oy * ow + ox] = argb(r + (255 - r) * shine, g + (255 - g) * shine, b + (255 - b) * shine);
            }
        }
        return out;
    }

    static int size(float length, float scale) {
        return Math.max(1, Math.round(length * scale));
    }

    /** Une couleur du fond, adoucie entre les pixels voisins. */
    private static float sample(int[] p, float x, float y, int shift) {
        x = Math.max(0, Math.min(BACK_W - 1.001f, x - 0.5f));
        y = Math.max(0, Math.min(BACK_H - 1.001f, y - 0.5f));
        int ix = (int) x, iy = (int) y, i = iy * BACK_W + ix;
        float u = x - ix, v = y - iy;
        float a = (p[i] >> shift & 255) * (1 - u) + (p[i + 1] >> shift & 255) * u;
        float b = (p[i + BACK_W] >> shift & 255) * (1 - u) + (p[i + BACK_W + 1] >> shift & 255) * u;
        return a * (1 - v) + b * v;
    }

    private static int argb(float r, float g, float b) {
        return 0xFF000000 | clip(r) << 16 | clip(g) << 8 | clip(b);
    }

    private static int clip(float v) {
        return v < 0 ? 0 : v > 255 ? 255 : (int) v;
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
}
