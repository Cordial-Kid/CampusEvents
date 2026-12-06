package com.example.campusevents.shared;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.util.Base64;
import androidx.exifinterface.media.ExifInterface;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;

final class SharedPhoto {
    private SharedPhoto() {}

    static File newCapture(Context context) throws IOException {
        File directory = new File(context.getCacheDir(), "shared_attendance");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建照片缓存");
        return File.createTempFile("proof-", ".jpg", directory);
    }

    static File restoredCapture(Context context, String name) {
        if (name == null || !name.matches("proof-[0-9]+\\.jpg")) return null;
        return new File(new File(context.getCacheDir(), "shared_attendance"), name);
    }

    static String encode(File file) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("无法读取拍摄的照片");
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1280) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getPath(), options);
        if (bitmap == null) throw new IOException("无法读取拍摄的照片");
        try {
            ExifInterface exif = new ExifInterface(file);
            if (exif.isFlipped() || exif.getRotationDegrees() != 0) {
                Matrix matrix = new Matrix();
                if (exif.isFlipped()) matrix.setScale(-1, 1);
                matrix.postRotate(exif.getRotationDegrees());
                Bitmap upright = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
                if (upright != bitmap) {
                    bitmap.recycle();
                    bitmap = upright;
                }
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output) || output.size() > 2 * 1024 * 1024) {
                throw new IOException("照片过大，请重拍");
            }
            return Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP);
        } finally {
            bitmap.recycle();
        }
    }

    static Bitmap preview(byte[] photo) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(photo, 0, photo.length, options);
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("无法显示这张签到照片");
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1280) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        Bitmap bitmap = BitmapFactory.decodeByteArray(photo, 0, photo.length, options);
        if (bitmap == null) throw new IOException("无法显示这张签到照片");
        return bitmap;
    }

    static void delete(File file) {
        if (file != null) file.delete();
    }
}
