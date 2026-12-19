package com.fairycrane.handycode;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;

import java.io.File;

/** Offline decoding helpers for imported identity-code images. */
final class CustomCodeImages {
    static final int MAX_DIMENSION = 12000;

    private CustomCodeImages() {}

    static boolean isDecodable(File file) {
        if (file == null || !file.isFile() || file.length() <= 0L
                || file.length() > CustomCodeStore.MAX_IMAGE_BYTES) return false;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            return bounds.outWidth > 0 && bounds.outHeight > 0
                && bounds.outWidth <= MAX_DIMENSION && bounds.outHeight <= MAX_DIMENSION;
        } catch (RuntimeException | OutOfMemoryError error) {
            return false;
        }
    }

    /**
     * Decodes a display-sized copy (never re-saves the file). EXIF orientation is
     * applied so photos of printed codes appear upright. Sampling is kept close
     * to the requested size while leaving enough pixels for reliable scanning.
     */
    static Bitmap decode(File file, int requestedWidth, int requestedHeight) {
        if (!isDecodable(file) || requestedWidth <= 0 || requestedHeight <= 0) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            int longestSource = Math.max(bounds.outWidth, bounds.outHeight);
            int longestTarget = Math.max(requestedWidth, requestedHeight);
            int sample = 1;
            long threshold = Math.max(1, (longestTarget * 3L) / 4L);
            while (sample < 1024 && longestSource / (sample * 2L) >= threshold) sample *= 2;

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), options);
            if (bitmap == null) return null;

            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try {
                ExifInterface exif = new ExifInterface(file.getAbsolutePath());
                orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
            } catch (Exception ignored) {
                // Screenshots normally have no EXIF block. The decoded pixels are still usable.
            }
            Matrix matrix = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                    matrix.setScale(-1f, 1f);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_180:
                    matrix.setRotate(180f);
                    break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                    matrix.setScale(1f, -1f);
                    break;
                case ExifInterface.ORIENTATION_TRANSPOSE:
                    matrix.setRotate(90f);
                    matrix.postScale(-1f, 1f);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_90:
                    matrix.setRotate(90f);
                    break;
                case ExifInterface.ORIENTATION_TRANSVERSE:
                    matrix.setRotate(-90f);
                    matrix.postScale(-1f, 1f);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    matrix.setRotate(-90f);
                    break;
                default:
                    break;
            }
            if (matrix.isIdentity()) return bitmap;
            Bitmap transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(),
                bitmap.getHeight(), matrix, true);
            if (transformed != bitmap) bitmap.recycle();
            return transformed;
        } catch (RuntimeException | OutOfMemoryError error) {
            return null;
        }
    }
}
