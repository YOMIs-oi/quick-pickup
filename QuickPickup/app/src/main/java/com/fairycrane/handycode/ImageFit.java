package com.fairycrane.handycode;

/**
 * Pure geometry shared by the rotation viewer (and unit-tested on the JVM).
 * Returns {uniform scale, x translation, y translation}; the matrix applies
 * scale, then a clockwise quarter-turn around the drawable origin, then this
 * translation into the content rectangle.
 */
public final class ImageFit {
    private ImageFit() {}

    public static float[] layout(int drawableWidth, int drawableHeight, int contentWidth,
                                 int contentHeight, int quarterTurns) {
        if (drawableWidth <= 0 || drawableHeight <= 0 || contentWidth <= 0 || contentHeight <= 0) {
            return new float[] {0f, 0f, 0f};
        }
        int turns = ((quarterTurns % 4) + 4) % 4;
        boolean sideways = (turns & 1) == 1;
        float scale = sideways
            ? Math.min(contentWidth / (float) drawableHeight, contentHeight / (float) drawableWidth)
            : Math.min(contentWidth / (float) drawableWidth, contentHeight / (float) drawableHeight);
        float scaledWidth = drawableWidth * scale;
        float scaledHeight = drawableHeight * scale;
        float drawnWidth = sideways ? scaledHeight : scaledWidth;
        float drawnHeight = sideways ? scaledWidth : scaledHeight;
        // Rotation is around the origin: a clockwise quarter turn occupies
        // x=[-scaledHeight, 0], a half turn x=[-scaledWidth, 0] y=[-scaledHeight, 0],
        // and a three-quarter turn y=[-scaledWidth, 0]. Offset that box first.
        float boundsLeft = turns == 1 ? -scaledHeight : turns >= 2 ? -scaledWidth : 0f;
        float boundsTop = turns == 2 ? -scaledHeight : turns == 3 ? -scaledWidth : 0f;
        float translateX = (contentWidth - drawnWidth) / 2f - boundsLeft;
        float translateY = (contentHeight - drawnHeight) / 2f - boundsTop;
        return new float[] {scale, translateX, translateY};
    }
}
