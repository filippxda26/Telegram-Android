import { createHash, createPrivateKey, sign } from 'node:crypto';
import { createReadStream } from 'node:fs';
import { readFile, stat, writeFile } from 'node:fs/promises';
import { basename, join } from 'node:path';
import { pathToFileURL } from 'node:url';

const architectures = {
  android: new Set(['universal', 'armeabi-v7a', 'arm64-v8a', 'x86', 'x86_64']),
  windows: new Set(['x86', 'x64', 'arm64']),
};

function requireValue(condition, description) {
  if (!condition) throw new Error(description);
}

export async function makeManifest(metadata, assetDirectory, repository) {
  requireValue(/^filippxda26\/(Telegram-Android|Telegram-Desktop)$/.test(repository),
    'Unexpected release repository');
  const platform = repository.endsWith('-Android') ? 'android' : 'windows';
  const { upstreamVersion, modRevision, versionCode, publishedAt, changelog, assets } = metadata;
  requireValue(typeof upstreamVersion === 'string' && /^\d+\.\d+\.\d+$/.test(upstreamVersion),
    'Invalid upstreamVersion');
  requireValue(Number.isSafeInteger(modRevision) && modRevision > 0, 'Invalid modRevision');
  requireValue(Number.isSafeInteger(versionCode) && versionCode > 0 && versionCode <= 2_100_000_000,
    'Invalid versionCode');
  requireValue(typeof publishedAt === 'string' &&
    /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{3})?Z$/.test(publishedAt) &&
    Number.isFinite(Date.parse(publishedAt)), 'Invalid publishedAt');
  requireValue(typeof changelog === 'string' && changelog.length > 0 && changelog.length <= 16000,
    'Invalid changelog');
  requireValue(Array.isArray(assets) && assets.length > 0 && assets.length <= 20, 'Invalid assets');
  const version = `v${upstreamVersion}-mod.${modRevision}`;
  const names = new Set();
  const variants = new Set();
  const builds = [];
  for (const { file, architecture, minSupportedOs, packageType } of assets) {
    requireValue(architectures[platform].has(architecture), 'Invalid architecture');
    const extension = platform === 'android' && packageType === 'apk' ? 'apk'
      : platform === 'windows' && packageType === 'installer' ? 'exe'
      : platform === 'windows' && packageType === 'portable' ? 'zip' : '';
    requireValue(extension && typeof file === 'string' && basename(file) === file &&
      /^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$/.test(file) && file.endsWith(`.${extension}`),
    'Invalid package type or asset filename');
    const variant = `${packageType}:${architecture}`;
    requireValue(!names.has(file) && !variants.has(variant), 'Duplicate asset or build variant');
    names.add(file);
    variants.add(variant);
    requireValue(platform === 'android'
      ? Number.isSafeInteger(minSupportedOs) && minSupportedOs >= 23
      : typeof minSupportedOs === 'string' && /^\d+\.\d+\.\d+$/.test(minSupportedOs),
    'Invalid minimum OS version');

    const path = join(assetDirectory, file);
    const info = await stat(path);
    requireValue(info.isFile() && info.size > 0, 'Invalid asset file');
    const hash = createHash('sha256');
    for await (const chunk of createReadStream(path)) hash.update(chunk);
    builds.push({
      platform, architecture, packageType, minSupportedOs, fileSize: info.size,
      sha256: hash.digest('hex'),
      downloadUrl: `https://github.com/${repository}/releases/download/${version}/${file}`,
    });
  }
  return { version, versionCode, upstreamVersion, modRevision, publishedAt, changelog, builds };
}

export async function signRelease(manifest, directory, privateKey) {
  const key = createPrivateKey(privateKey);
  requireValue(key.asymmetricKeyType === 'rsa' && key.asymmetricKeyDetails.modulusLength >= 3072,
    'The manifest requires an RSA key of at least 3072 bits');
  const json = Buffer.from(JSON.stringify(manifest, null, 2) + '\n');
  const sums = manifest.builds.map(asset =>
    `${asset.sha256}  ${new URL(asset.downloadUrl).pathname.split('/').at(-1)}\n`).join('');
  await writeFile(join(directory, 'update.json'), json);
  await writeFile(join(directory, 'update.json.sig'), sign('sha256', json, key));
  await writeFile(join(directory, 'SHA256SUMS.txt'), sums);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [metadataPath, directory] = process.argv.slice(2);
  requireValue(metadataPath && directory, 'Usage: node manifest.mjs metadata.json asset-directory');
  const privateKey = process.env.UPDATE_MANIFEST_PRIVATE_KEY;
  requireValue(privateKey, 'UPDATE_MANIFEST_PRIVATE_KEY is required');
  const metadata = JSON.parse(await readFile(metadataPath, 'utf8'));
  const manifest = await makeManifest(metadata, directory, process.env.GITHUB_REPOSITORY ?? '');
  await signRelease(manifest, directory, privateKey);
}
