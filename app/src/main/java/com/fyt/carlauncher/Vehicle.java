package com.fyt.carlauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/**
 * Ce qui représente l'auto sur la carte. Les autos 3D sont des planches de 36 images (6 × 6), une tous les 10°
 * dans le sens horaire : la première roule vers le haut de l'écran.
 */
final class Vehicle {

    static final String KEY = "vehicle";
    static final String LANCER = "lancer", AUTO = "auto", ARROW = "arrow", POINT = "point";

    private static final int GRID = 6, STEP_DEG = 360 / (GRID * GRID);

    final Drawable drawable;
    /** Côté de l'image à l'écran (pixels). */
    final int size;
    private final Sheet sheet;

    static String current(SharedPreferences prefs) {
        return prefs.getString(KEY, ARROW);
    }

    Vehicle(Context ctx, SharedPreferences prefs) {
        String kind = current(prefs);
        int image = LANCER.equals(kind) ? R.drawable.vehicle_lancer_sheet : AUTO.equals(kind) ? R.drawable.vehicle_auto_sheet : 0;
        size = Keypad.dp(ctx, image != 0 ? 96 : 56);
        sheet = image != 0 ? new Sheet(BitmapFactory.decodeResource(ctx.getResources(), image), size) : null;
        drawable = sheet != null ? sheet : ctx.getDrawable(POINT.equals(kind) ? R.drawable.ic_car_point : R.drawable.ic_car_3d);
    }

    /**
     * Oriente l'auto.
     * @param degrees direction à l'écran (0 = vers le haut, sens horaire)
     * @return rotation qu'il reste à appliquer à l'image (0 pour une auto 3D, déjà dessinée sous le bon angle)
     */
    float turn(float degrees) {
        if (sheet == null) return degrees;
        int frame = Math.round(degrees / STEP_DEG) % (GRID * GRID);
        sheet.setFrame(frame < 0 ? frame + GRID * GRID : frame);
        return 0;
    }

    private static final class Sheet extends Drawable {
        private final Bitmap bitmap;
        private final int size, cell;
        private final Rect from = new Rect();
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private int frame = -1;

        Sheet(Bitmap bitmap, int size) {
            this.bitmap = bitmap;
            this.size = size;
            cell = bitmap.getWidth() / GRID;
            setFrame(0);
        }

        void setFrame(int f) {
            if (f == frame) return;
            frame = f;
            int x = f % GRID * cell, y = f / GRID * cell;
            from.set(x, y, x + cell, y + cell);
            invalidateSelf();
        }

        @Override public void draw(Canvas c) { c.drawBitmap(bitmap, from, getBounds(), paint); }
        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
