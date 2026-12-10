package org.telegram.messenger.messagefilter;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import com.googlecode.tesseract.android.TessBaseAPI;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class LocalOCR {
    private static final String DATA_VERSION = "tessdata-fast-4.1.0";
    private static final int MAX_SIDE = 2200;
    private static final long MAX_IMAGE_BYTES = 20 * 1024 * 1024;
    private static final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(12));

    static {
        executor.allowCoreThreadTimeOut(true);
    }

    private LocalOCR() {
    }

    public static boolean schedule(Runnable work) {
        try {
            executor.execute(work);
            return true;
        } catch (RejectedExecutionException ex) {
            return false;
        }
    }

    public static String recognize(Context context, File image) {
        if (image == null || !image.isFile() || image.length() == 0 || image.length() > MAX_IMAGE_BYTES) {
            return null;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(image.getAbsolutePath(), options);
        if (options.outWidth <= 0 || options.outHeight <= 0) {
            return null;
        }
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > MAX_SIDE) {
            options.inSampleSize *= 2;
        }
        Bitmap bitmap = BitmapFactory.decodeFile(image.getAbsolutePath(), options);
        if (bitmap == null) {
            return null;
        }
        TessBaseAPI recognizer = null;
        try {
            File root = new File(context.getFilesDir(), DATA_VERSION);
            prepareData(context, root);
            recognizer = new TessBaseAPI();
            if (!recognizer.init(root.getAbsolutePath(), "eng+rus")) {
                return null;
            }
            recognizer.setImage(bitmap);
            return recognizer.getUTF8Text();
        } catch (IOException | RuntimeException | LinkageError ex) {
            return null;
        } finally {
            if (recognizer != null) {
                recognizer.recycle();
            }
            bitmap.recycle();
        }
    }

    private static void prepareData(Context context, File root) throws IOException {
        File directory = new File(root, "tessdata");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("OCR model directory");
        }
        for (String language : new String[] { "eng", "rus" }) {
            String name = language + ".traineddata";
            File target = new File(directory, name);
            if (target.isFile()) {
                continue;
            }
            File temporary = File.createTempFile(language, ".part", directory);
            try {
                try (InputStream input = context.getAssets().open("message_filter/tessdata/" + name);
                     FileOutputStream output = new FileOutputStream(temporary)) {
                    byte[] buffer = new byte[32768];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        output.write(buffer, 0, count);
                    }
                }
                if (!temporary.renameTo(target)) {
                    throw new IOException("OCR model installation");
                }
            } finally {
                if (temporary.exists()) {
                    temporary.delete();
                }
            }
        }
    }
}
