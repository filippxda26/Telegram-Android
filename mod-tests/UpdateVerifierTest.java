import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;

import org.telegram.messenger.modupdate.UpdateVerifier;

public final class UpdateVerifierTest {
    private static final String APK_PATH = "https://github.com/filippxda26/Telegram-Android/releases/download/v13.4.6-mod.1/app.apk";
    private static final String JSON = """
            {
                "version": "v13.4.6-mod.1", "versionCode": 74219, "upstreamVersion": "13.4.6",
                "modRevision": 1, "changelog": "Example",
                "builds": [{
                    "platform": "android", "architecture": "universal", "packageType": "apk",
                    "minSupportedOs": 23, "fileSize": 128, "downloadUrl": "%s",
                    "sha256": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
                }]
            }
            """;

    public static void main(String[] args) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(3072);
        KeyPair pair = generator.generateKeyPair();
        byte[] manifest = JSON.formatted(APK_PATH).getBytes(StandardCharsets.UTF_8);
        byte[] signature = sign(pair, manifest);
        byte[] key = pair.getPublic().getEncoded();
        String[] abis = { "arm64-v8a", "armeabi-v7a" };

        UpdateVerifier.Update update = UpdateVerifier.verifyManifest(manifest, signature, key, 74218, abis, 35);
        check(update != null && update.versionCode() == 74219 && update.url().equals(APK_PATH));
        check(UpdateVerifier.verifyManifest(manifest, signature, key, 74219, abis, 35) == null);
        check(UpdateVerifier.verifyManifest(manifest, signature, key, 74218, abis, 22) == null);
        byte[] changed = JSON.formatted(APK_PATH).replace("Example", "Changed").getBytes(StandardCharsets.UTF_8);
        rejected(() -> UpdateVerifier.verifyManifest(changed, signature, key, 74218, abis, 35));
        byte[] badHost = JSON.formatted("https://example.com/app.apk").getBytes(StandardCharsets.UTF_8);
        rejected(() -> UpdateVerifier.verifyManifest(badHost, sign(pair, badHost), key, 74218, abis, 35));
    }

    private static byte[] sign(KeyPair pair, byte[] payload) throws Exception {
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(pair.getPrivate());
        signer.update(payload);
        return signer.sign();
    }

    private static void rejected(Checked operation) throws Exception {
        try {
            operation.run();
        } catch (SecurityException exception) {
            return;
        }
        throw new AssertionError("Rejected manifest was accepted");
    }

    private static void check(boolean passed) {
        if (!passed) {
            throw new AssertionError();
        }
    }

    private interface Checked {
        void run() throws Exception;
    }
}
