import com.fairycrane.handycode.ImageFit;

/** Checks that every quarter-turn stays centered and fits inside the viewer. */
public final class ImageFitTest {
    public static void main(String[] args) {
        int[][] cases = {
            {1080, 1500, 974, 1902},
            {1500, 1080, 974, 1902},
            {4000, 3000, 480, 800},
            {3000, 4000, 800, 480},
            {17, 17, 1000, 500}
        };
        for (int[] item : cases) {
            int dw = item[0], dh = item[1], cw = item[2], ch = item[3];
            for (int turns = 0; turns < 4; turns++) {
                float[] fit = ImageFit.layout(dw, dh, cw, ch, turns);
                float scale = fit[0];
                float scaledWidth = dw * scale;
                float scaledHeight = dh * scale;
                boolean sideways = (turns & 1) == 1;
                float left = turns == 1 ? -scaledHeight : turns >= 2 ? -scaledWidth : 0f;
                float top = turns == 2 ? -scaledHeight : turns == 3 ? -scaledWidth : 0f;
                float right = left + (sideways ? scaledHeight : scaledWidth);
                float bottom = top + (sideways ? scaledWidth : scaledHeight);
                float drawLeft = left + fit[1];
                float drawTop = top + fit[2];
                float drawRight = right + fit[1];
                float drawBottom = bottom + fit[2];
                check(scale > 0f, "positive scale");
                check(drawLeft >= -0.02f && drawTop >= -0.02f
                    && drawRight <= cw + 0.02f && drawBottom <= ch + 0.02f, "fits within content for turn " + turns);
                check(Math.abs((drawLeft + drawRight) / 2f - cw / 2f) < 0.02f, "horizontally centered");
                check(Math.abs((drawTop + drawBottom) / 2f - ch / 2f) < 0.02f, "vertically centered");
                boolean touchesOneAxis = Math.abs((drawRight - drawLeft) - cw) < 0.02f
                    || Math.abs((drawBottom - drawTop) - ch) < 0.02f;
                check(touchesOneAxis, "fills one axis without cropping");
            }
        }
        float[] empty = ImageFit.layout(0, 10, 10, 10, 1);
        check(empty[0] == 0f, "invalid dimensions rejected");
        check(Math.abs(ImageFit.layout(100, 50, 100, 100, -1)[0]
            - ImageFit.layout(100, 50, 100, 100, 3)[0]) < 0.0001f, "negative turns normalize");
        System.out.println("PASS: ImageFit 4-direction fit and centering checks");
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError("FAILED: " + label);
    }
}
