package org.telegram.messenger.modupdate;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class UpdateVerifier {
    static final String RELEASES = "https://github.com/filippxda26/Telegram-Android/releases/";
    static final int MAX_MANIFEST_BYTES = 64 * 1024;
    private static final long MAX_APK_BYTES = 1024L * 1024 * 1024;

    public record Update(String version, long versionCode, String changelog, String url,
                         long size, String sha256, String architecture, int minSdk) {
    }

    private UpdateVerifier() {
    }

    public static Update verifyManifest(byte[] bytes, byte[] signature, byte[] publicKey,
                                        long installedVersion, String[] supportedAbis, int sdk) throws Exception {
        require(bytes.length <= MAX_MANIFEST_BYTES && bytes.length > 0, "manifest size");
        PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(publicKey));
        require(key instanceof RSAPublicKey && ((RSAPublicKey) key).getModulus().bitLength() >= 3072,
                "key type");
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(key);
        verifier.update(bytes);
        require(verifier.verify(signature), "manifest signature");

        JSONObject root = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        String version = root.getString("version");
        long versionCode = root.getLong("versionCode");
        String upstream = root.getString("upstreamVersion");
        int revision = root.getInt("modRevision");
        String changelog = root.getString("changelog");
        require(upstream.matches("[0-9]+\\.[0-9]+\\.[0-9]+") && revision >= 1
                && version.equals("v" + upstream + "-mod." + revision)
                && versionCode > 0 && versionCode <= 2_100_000_000L && changelog.length() <= 16000,
                "manifest version");
        if (versionCode <= installedVersion) {
            return null;
        }

        JSONArray builds = root.getJSONArray("builds");
        require(builds.length() <= 20, "build count");
        Set<String> seen = new HashSet<>();
        Update best = null;
        int bestPriority = supportedAbis.length + 1;
        for (int i = 0; i < builds.length(); i++) {
            JSONObject build = builds.getJSONObject(i);
            if (!"android".equals(build.getString("platform")) || !"apk".equals(build.getString("packageType"))) {
                continue;
            }
            String abi = build.getString("architecture");
            require(seen.add(abi), "duplicate build");
            int minimum = build.getInt("minSupportedOs");
            int priority = "universal".equals(abi) ? supportedAbis.length : Arrays.asList(supportedAbis).indexOf(abi);
            if (priority < 0 || priority >= bestPriority || minimum > sdk) {
                continue;
            }
            long size = build.getLong("fileSize");
            String hash = build.getString("sha256");
            String url = build.getString("downloadUrl");
            String stem = RELEASES + "download/" + version + "/";
            require(url.startsWith(stem) && url.substring(stem.length())
                    .matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,123}\\.apk")
                    && "github.com".equals(new URI(url).getHost())
                    && hash.matches("[a-f0-9]{64}") && size > 0 && size <= MAX_APK_BYTES && minimum >= 23,
                    "build metadata");
            bestPriority = priority;
            best = new Update(version, versionCode, changelog, url, size, hash, abi, minimum);
        }
        return best;
    }

    public static long installedVersion(Context context) throws PackageManager.NameNotFoundException {
        return versionCode(context.getPackageManager().getPackageInfo(context.getPackageName(), 0));
    }

    public static boolean canInstall(Context context, File apk, Update update) throws Exception {
        if (apk.length() != update.size || Build.VERSION.SDK_INT < update.minSdk) {
            return false;
        }
        MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(apk)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) != -1) {
                sha256.update(buffer, 0, read);
            }
        }
        if (!update.sha256.equals(hex(sha256.digest()))) {
            return false;
        }
        PackageManager manager = context.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo installed = manager.getPackageInfo(context.getPackageName(), flags);
        PackageInfo candidate = manager.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
        if (candidate == null || !context.getPackageName().equals(candidate.packageName)
                || versionCode(candidate) != update.versionCode || versionCode(candidate) <= versionCode(installed)
                || (Build.VERSION.SDK_INT >= 24 && candidate.applicationInfo.minSdkVersion > Build.VERSION.SDK_INT)
                || !sameSigners(installed, candidate)) {
            return false;
        }
        try (ZipFile contents = new ZipFile(apk)) {
            Set<String> deviceAbis = new HashSet<>(Arrays.asList(Build.SUPPORTED_ABIS));
            Enumeration<? extends ZipEntry> entries = contents.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (!name.startsWith("lib/") || !name.endsWith(".so")) {
                    continue;
                }
                String[] parts = name.split("/", 3);
                if (parts.length == 3 && deviceAbis.contains(parts[1])
                        && ("universal".equals(update.architecture) || parts[1].equals(update.architecture))) {
                    return true;
                }
            }
            return false;
        }
    }

    private static boolean sameSigners(PackageInfo installed, PackageInfo candidate) {
        android.content.pm.Signature[] installedSigners;
        android.content.pm.Signature[] newSigners;
        if (Build.VERSION.SDK_INT >= 28) {
            if (installed.signingInfo == null || candidate.signingInfo == null) {
                return false;
            }
            installedSigners = installed.signingInfo.getApkContentsSigners();
            newSigners = candidate.signingInfo.getApkContentsSigners();
        } else {
            installedSigners = installed.signatures;
            newSigners = candidate.signatures;
        }
        return installedSigners != null && newSigners != null && installedSigners.length > 0
                && new HashSet<>(Arrays.asList(installedSigners)).equals(new HashSet<>(Arrays.asList(newSigners)));
    }

    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            text.append(Character.forDigit((value & 0xFF) >>> 4, 16));
            text.append(Character.forDigit(value & 0xF, 16));
        }
        return text.toString();
    }

    private static void require(boolean valid, String field) {
        if (!valid) {
            throw new SecurityException(field);
        }
    }
}
