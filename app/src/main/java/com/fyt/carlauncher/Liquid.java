package com.fyt.carlauncher;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;

/**
 * Fond en verre liquide d'une vue de l'accueil. L'image vient de Lens et n'est recalculée que si la pochette,
 * la taille ou la place de la vue change : le reste du temps, c'est une simple image affichée.
 */
final class Liquid extends Drawable {

    /** Fond actuel de l'écran (Lens.BACK_W x BACK_H), partagé par toutes les vues. */
    private static int[] back;

    private final View view, root;
    private final float radius, rim, gain, scale;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG),
            edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final int[] at = new int[2], origin = new int[2];
    private int[] shownBack;
    private int shownX, shownY;

    private Liquid(View view, View root, float radiusDp, float rimDp, float gain, float scale) {
        this.view = view;
        this.root = root;
        this.gain = gain;
        this.scale = scale;
        radius = Keypad.dp(view.getContext(), radiusDp);
        rim = Keypad.dp(view.getContext(), rimDp);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(Math.max(1f, view.getResources().getDisplayMetrics().density * 1.3f));
    }

    static void card(View view, View root) {
        view.setBackground(new Liquid(view, root, 28, 20, 1.25f, 0.5f));
    }

    static void bubble(View view, View root, float gain) {
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x55FFFFFF),
                new Liquid(view, root, 34, 24, gain, 1f), null));
    }

    /** Nouveau fond : à appeler avant de redessiner les vues. */
    static void setBack(int[] pixels) {
        back = pixels;
    }

    @Override
    protected void onBoundsChange(Rect b) {
        float half = edge.getStrokeWidth() / 2;
        box.set(b);
        box.inset(half, half);
        edge.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom,
                new int[]{0x80FFFFFF, 0x24FFFFFF, 0x14FFFFFF, 0x4DFFFFFF},
                new float[]{0f, 0.35f, 0.7f, 1f}, Shader.TileMode.CLAMP));
        shownBack = null;
    }

    private void refresh() {
        view.getLocationInWindow(at);
        root.getLocationInWindow(origin);
        int x = at[0] - origin[0], y = at[1] - origin[1];
        if (shownBack == back && x == shownX && y == shownY) return;
        Rect b = getBounds();
        if (b.isEmpty() || root.getWidth() == 0) return;
        shownBack = back;
        shownX = x;
        shownY = y;
        int[] px = Lens.render(back, root.getWidth(), root.getHeight(), x, y, b.width(), b.height(), scale,
                radius, rim, gain);
        Bitmap image = Bitmap.createBitmap(px, Lens.size(b.width(), scale), Lens.size(b.height(), scale),
                Bitmap.Config.ARGB_8888);
        BitmapShader shader = new BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix m = new Matrix();
        m.setScale(b.width() / (float) image.getWidth(), b.height() / (float) image.getHeight());
        m.postTranslate(b.left, b.top);
        shader.setLocalMatrix(m);
        fill.setShader(shader);
    }

    @Override
    public void draw(Canvas canvas) {
        if (back == null) return;
        refresh();
        if (fill.getShader() == null) return;
        float r = Math.min(radius, Math.min(box.width(), box.height()) / 2);
        canvas.drawRoundRect(box, r, r, fill);
        canvas.drawRoundRect(box, r, r, edge);
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter f) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
