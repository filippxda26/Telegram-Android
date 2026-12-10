package org.telegram.messenger.modupdate;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import java.io.File;

public final class ApkInstaller {
    private ApkInstaller() {
    }

    public static void open(Activity activity, File verifiedApk) {
        String packageName = activity.getPackageName();
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + packageName)));
            return;
        }
        Uri uri = FileProvider.getUriForFile(activity, packageName + ".provider", verifiedApk);
        Intent request = new Intent(Intent.ACTION_VIEW);
        request.setDataAndType(uri, "application/vnd.android.package-archive");
        request.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(request);
    }
}
