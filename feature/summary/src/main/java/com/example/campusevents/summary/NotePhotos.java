package com.example.campusevents.summary;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import androidx.core.content.FileProvider;
import androidx.exifinterface.media.ExifInterface;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/** Photo plumbing for note recognition: private capture files and memory-bounded decoding. */
public final class NotePhotos {
    /** Long edge after downsampling; keeps slide text legible while avoiding 40 MB+ bitmaps. */
    public static final int MAX_SIDE = 2048;
    private static final String FOLDER = "summary_photos";

    private NotePhotos() {}

    /** Creates a unique cache file for the camera app. */
    public static File newCaptureFile(Context context) throws IOException {
        File folder = new File(context.getCacheDir(), FOLDER);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("无法创建照片缓存目录");
        return File.createTempFile("note_", ".jpg", folder);
    }

    public static Uri shareableUri(Context context, File file) {
        return FileProvider.getUriForFile(context, context.getPackageName() + ".summary.photos", file);
    }

    public static Bitmap decode(ContentResolver resolver, Uri uri) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream stream = resolver.openInputStream(uri)) {
            if (stream == null) throw new IOException("无法打开图片");
            BitmapFactory.decodeStream(stream, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("无法识别的图片格式");
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        try (InputStream stream = resolver.openInputStream(uri)) {
            if (stream == null) throw new IOException("无法打开图片");
            Bitmap bitmap = BitmapFactory.decodeStream(stream, null, options);
            if (bitmap == null) throw new IOException("无法识别的图片格式");
            return bitmap;
        }
    }

    /** Camera photos are usually stored sideways with an EXIF hint; OCR needs the upright angle. */
    public static int rotationDegrees(ContentResolver resolver, Uri uri) {
        try (InputStream stream = resolver.openInputStream(uri)) {
            if (stream == null) return 0;
            return new ExifInterface(stream).getRotationDegrees();
        } catch (IOException | RuntimeException ignored) {
            return 0;
        }
    }
}
