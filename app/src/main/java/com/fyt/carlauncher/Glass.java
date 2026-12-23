package com.fyt.carlauncher;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;

/**
 * Effet verre : fond translucide, reflet en haut, bord qui accroche la lumière dans deux coins.
 * Le flou n'est pas calculé en direct (Android 8.1 ne le permet pas, et la radio est trop lente) : le fond de
 * l'écran est déjà flou, voir Ambient.backdrop().
 */
final class Glass extends Drawable {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), sheen = new Paint(Paint.ANTI_ALIAS_FLAG),
            edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final int top, bottom;
    private final float radius, stroke;
    private final boolean edgeOnly;

    private Glass(Context c, int top, int bottom, float radiusDp, boolean edgeOnly) {
        this.top = top;
        this.bottom = bottom;
        this.edgeOnly = edgeOnly;
        radius = Keypad.dp(c, radiusDp);
        stroke = Math.max(1f, c.getResources().getDisplayMetrics().density * 1.3f);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(stroke);
    }

    /** Carte posée sur le fond flou. */
    static Glass card(Context c) {
        return new Glass(c, 0x2EFFFFFF, 0x12FFFFFF, 20, false);
    }

    static Glass tinted(Context c, int top, int bottom, float radiusDp) {
        return new Glass(c, top, bottom, radiusDp, false);
    }

    /** Par-dessus la carte ou une autre app : plus foncé, car rien n'est flou derrière. */
    static Glass overlay(Context c, float radiusDp) {
        return new Glass(c, 0xC22A2D34, 0xD6141619, radiusDp, false);
    }

    /** Bord seul, pour la carte routière. */
    static Glass edge(Context c) {
        return new Glass(c, 0, 0, 20, true);
    }

    static Drawable button(Context c, float radiusDp) {
        return new RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), overlay(c, radiusDp), null);
    }

    @Override
    protected void onBoundsChange(Rect b) {
        box.set(b);
        box.inset(stroke / 2, stroke / 2);
        fill.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom, top, bottom, Shader.TileMode.CLAMP));
        sheen.setShader(new LinearGradient(0, b.top, 0, b.top + Math.min(b.height() * 0.5f, radius * 2.2f),
                0x24FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        edge.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom,
                new int[]{0xB3FFFFFF, 0x2EFFFFFF, 0x1AFFFFFF, 0x73FFFFFF},
                new float[]{0f, 0.35f, 0.7f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override
    public void draw(Canvas canvas) {
        float r = Math.min(radius, box.height() / 2);
        if (!edgeOnly) {
            canvas.drawRoundRect(box, r, r, fill);
            canvas.drawRoundRect(box, r, r, sheen);
        }
        canvas.drawRoundRect(box, r, r, edge);
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter f) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
