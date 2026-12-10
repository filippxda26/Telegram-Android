package org.telegram.messenger.modupdate;

import android.content.Context;
import android.os.Build;
import android.util.Base64;

import org.telegram.messenger.BuildConfig;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

final class UpdateChecker {
    private static final String MANIFEST = UpdateVerifier.RELEASES + "latest/download/update.json";

    static UpdateVerifier.Update check(Context context) throws Exception {
        if (BuildConfig.MOD_UPDATE_PUBLIC_KEY.isEmpty()) {
            throw new IllegalStateException("No project update key");
        }
        byte[] manifest = fetch(MANIFEST, UpdateVerifier.MAX_MANIFEST_BYTES);
        if (manifest == null) {
            return null;
        }
        byte[] signature = fetch(MANIFEST + ".sig", 8192);
        if (signature == null) {
            throw new SecurityException("Missing manifest signature");
        }
        return UpdateVerifier.verifyManifest(manifest, signature,
                Base64.decode(BuildConfig.MOD_UPDATE_PUBLIC_KEY, Base64.NO_WRAP),
                UpdateVerifier.installedVersion(context), Build.SUPPORTED_ABIS, Build.VERSION.SDK_INT);
    }

    private static byte[] fetch(String address, int limit) throws IOException {
        URL url = new URL(address);
        for (int attempt = 0; attempt < 5; attempt++) {
            if (!"https".equals(url.getProtocol()) || !allowedHost(url.getHost())
                    || url.getUserInfo() != null || (url.getPort() != -1 && url.getPort() != 443)) {
                throw new IOException("Unexpected update host");
            }
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("Accept-Encoding", "identity");
            try {
                int status = connection.getResponseCode();
                if (status == HttpURLConnection.HTTP_NOT_FOUND) {
                    return null;
                }
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) {
                        throw new IOException("Missing update redirect");
                    }
                    url = new URL(url, location);
                    continue;
                }
                if (status != HttpURLConnection.HTTP_OK) {
                    throw new IOException("Update HTTP response " + status);
                }
                try (InputStream input = connection.getInputStream();
                     ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[4096];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (output.size() + count > limit) {
                            throw new IOException("Update response size");
                        }
                        output.write(buffer, 0, count);
                    }
                    return output.toByteArray();
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Too many update redirects");
    }

    private static boolean allowedHost(String host) {
        return "github.com".equals(host) || "release-assets.githubusercontent.com".equals(host)
                || "objects.githubusercontent.com".equals(host);
    }
}
