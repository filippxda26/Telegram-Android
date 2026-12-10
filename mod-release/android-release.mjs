import { createPrivateKey, createPublicKey } from 'node:crypto';
import { makeManifest, signRelease } from './manifest.mjs';

const key = createPrivateKey(process.env.UPDATE_MANIFEST_PRIVATE_KEY);
const publicKey = createPublicKey(key).export({ type: 'spki', format: 'der' }).toString('base64');
if (publicKey !== process.env.MOD_UPDATE_PUBLIC_KEY) {
  throw new Error('Manifest signing key does not match the key embedded in the Android build');
}
const manifest = await makeManifest({
  upstreamVersion: process.env.UPSTREAM_VERSION,
  modRevision: Number(process.env.MOD_REVISION),
  versionCode: Number(process.env.RELEASE_CODE),
  publishedAt: new Date().toISOString(),
  changelog: process.env.CHANGELOG,
  assets: [{ file: 'sloy.apk', architecture: 'universal', minSupportedOs: 23, packageType: 'apk' }],
}, 'release-assets', process.env.GITHUB_REPOSITORY);
await signRelease(manifest, 'release-assets', key.export({ type: 'pkcs8', format: 'pem' }));
