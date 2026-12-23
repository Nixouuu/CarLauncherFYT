package com.fyt.carlauncher;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ImageView;

/** Pochette carrée : prend le plus grand carré possible dans la place donnée. */
public class SquareImageView extends ImageView {

    public SquareImageView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int side = Math.min(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec));
        int spec = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY);
        super.onMeasure(spec, spec);
    }
}
