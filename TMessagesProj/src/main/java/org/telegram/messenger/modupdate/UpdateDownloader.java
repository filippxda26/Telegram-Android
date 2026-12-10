package org.telegram.messenger.modupdate;

import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;

import java.io.File;
import java.io.IOException;

final class UpdateDownloader {
    static final class NoSpace extends IOException {
    }

    record Progress(int status, int reason, long loaded, long total) {
    }

    private final Context context;
    private final DownloadManager manager;
    private final SharedPreferences preferences;

    UpdateDownloader(Context context, SharedPreferences preferences) {
        this.context = context.getApplicationContext();
        this.preferences = preferences;
        manager = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
    }

    long existing(UpdateVerifier.Update update) {
        return update.version().equals(preferences.getString("download_version", ""))
                ? preferences.getLong("download_id", -1) : -1;
    }

    long start(UpdateVerifier.Update update, boolean wifiOnly, CharSequence title) throws IOException {
        long id = existing(update);
        if (id >= 0) {
            return id;
        }
        clear();
        File path = file(update);
        if (path.getParentFile().getUsableSpace() < update.size()) {
            throw new NoSpace();
        }
        if (path.exists() && !path.delete()) {
            throw new IOException("Cannot replace download");
        }
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(update.url()))
                .setTitle(title)
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setAllowedOverMetered(!wifiOnly)
                .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, path.getName());
        if (wifiOnly) {
            request.setAllowedNetworkTypes(DownloadManager.Request.NETWORK_WIFI);
        }
        id = manager.enqueue(request);
        preferences.edit().putString("download_version", update.version()).putLong("download_id", id).apply();
        return id;
    }

    File file(UpdateVerifier.Update update) throws IOException {
        File root = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (root == null) {
            throw new IOException("Download storage is unavailable");
        }
        return new File(root, "update-" + update.version() + ".apk");
    }

    Progress progress(long id) {
        try (Cursor cursor = manager.query(new DownloadManager.Query().setFilterById(id))) {
            if (cursor != null && cursor.moveToFirst()) {
                return new Progress((int) value(cursor, DownloadManager.COLUMN_STATUS),
                        (int) value(cursor, DownloadManager.COLUMN_REASON),
                        value(cursor, DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                        value(cursor, DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
            }
        }
        return new Progress(DownloadManager.STATUS_FAILED, DownloadManager.ERROR_UNKNOWN, 0, 0);
    }

    void clear() {
        long id = preferences.getLong("download_id", -1);
        if (id >= 0) {
            manager.remove(id);
        }
        preferences.edit().remove("download_id").remove("download_version").apply();
    }

    private static long value(Cursor cursor, String name) {
        return cursor.getLong(cursor.getColumnIndexOrThrow(name));
    }
}
