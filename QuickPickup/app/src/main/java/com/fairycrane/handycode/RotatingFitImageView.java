package com.fairycrane.handycode;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

/**
 * Fits an image by matrix and supports quarter-turn rotation without cropping
 * or requiring a second bitmap. Used only by the full-screen local-code viewer.
 */
final class RotatingFitImageView extends ImageView {
    private int quarterTurns;

    RotatingFitImageView(Context context) {
        super(context);
        setScaleType(ScaleType.MATRIX);
    }

    void setQuarterTurns(int turns) {
        quarterTurns = ((turns % 4) + 4) % 4;
        updateMatrix();
    }

    int quarterTurns() {
        return quarterTurns;
    }

    @Override public void setImageBitmap(android.graphics.Bitmap bitmap) {
        super.setImageBitmap(bitmap);
        updateMatrix();
    }

    @Override protected boolean setFrame(int left, int top, int right, int bottom) {
        boolean changed = super.setFrame(left, top, right, bottom);
        updateMatrix();
        return changed;
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        updateMatrix();
    }

    private void updateMatrix() {
        Drawable drawable = getDrawable();
        int viewWidth = getWidth() - getPaddingLeft() - getPaddingRight();
        int viewHeight = getHeight() - getPaddingTop() - getPaddingBottom();
        if (drawable == null || viewWidth <= 0 || viewHeight <= 0) {
            setImageMatrix(new Matrix());
            return;
        }
        int drawableWidth = drawable.getIntrinsicWidth();
        int drawableHeight = drawable.getIntrinsicHeight();
        if (drawableWidth <= 0 || drawableHeight <= 0) {
            setImageMatrix(new Matrix());
            return;
        }
        float[] fit = ImageFit.layout(drawableWidth, drawableHeight, viewWidth, viewHeight, quarterTurns);
        if (fit[0] <= 0f) {
            setImageMatrix(new Matrix());
            return;
        }
        Matrix matrix = new Matrix();
        matrix.setScale(fit[0], fit[0]);
        matrix.postRotate(quarterTurns * 90f);
        matrix.postTranslate(getPaddingLeft() + fit[1], getPaddingTop() + fit[2]);
        setImageMatrix(matrix);
    }
}
