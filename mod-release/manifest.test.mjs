import assert from 'node:assert/strict';
import { createHash, generateKeyPairSync, verify } from 'node:crypto';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { makeManifest, signRelease } from './manifest.mjs';

const bytes = Buffer.from('test package');
const android = 'filippxda26/Telegram-Android';
const desktop = 'filippxda26/Telegram-Desktop';
const metadata = {
  upstreamVersion: '13.4.6',
  modRevision: 1,
  versionCode: 74219,
  publishedAt: '2026-12-10T12:00:00Z',
  changelog: 'Release notes',
  assets: [{ file: 'app.apk', architecture: 'universal', minSupportedOs: 23, packageType: 'apk' }],
};

async function fixture(t) {
  const dir = await mkdtemp(join(tmpdir(), 'telegram-mod-manifest-'));
  t.after(() => rm(dir, { recursive: true, force: true }));
  for (const file of ['app.apk', 'setup.exe', 'portable.zip']) {
    await writeFile(join(dir, file), bytes);
  }
  return dir;
}

test('signs the exact JSON, and modifying the version invalidates the signature', async t => {
  const dir = await fixture(t);
  const keys = generateKeyPairSync('rsa', { modulusLength: 3072 });
  const key = keys.privateKey.export({ type: 'pkcs8', format: 'pem' });
  const manifest = await makeManifest(metadata, dir, android);
  const expected = createHash('sha256').update(bytes).digest('hex');
  assert.equal(manifest.builds[0].sha256, expected);
  assert.equal(manifest.builds[0].fileSize, bytes.length);
  assert.equal(manifest.builds[0].downloadUrl,
    'https://github.com/filippxda26/Telegram-Android/releases/download/v13.4.6-mod.1/app.apk');
  await signRelease(manifest, dir, key);
  const json = await readFile(join(dir, 'update.json'));
  const signature = await readFile(join(dir, 'update.json.sig'));
  assert.ok(verify('sha256', json, keys.publicKey, signature));
  assert.equal(verify('sha256', Buffer.concat([json, Buffer.from(' ')]), keys.publicKey, signature), false);
  assert.equal(await readFile(join(dir, 'SHA256SUMS.txt'), 'utf8'), `${expected}  app.apk\n`);
});

test('describes Windows installer and portable variants independently', async t => {
  const dir = await fixture(t);
  const assets = [
    { file: 'setup.exe', architecture: 'x64', minSupportedOs: '10.0.0', packageType: 'installer' },
    { file: 'portable.zip', architecture: 'x64', minSupportedOs: '10.0.0', packageType: 'portable' },
  ];
  const manifest = await makeManifest({ ...metadata, assets }, dir, desktop);
  assert.deepEqual(manifest.builds.map(x => x.packageType), ['installer', 'portable']);
});

test('rejects duplicate variants, path traversal and unexpected repositories', async t => {
  const dir = await fixture(t);
  const apk = metadata.assets[0];
  await assert.rejects(makeManifest(metadata, dir, 'somebody/Telegram-Android'), /repository/);
  await assert.rejects(makeManifest({ ...metadata, assets: [{ ...apk, file: '../app.apk' }] },
    dir, android), /filename/);
  await assert.rejects(makeManifest({ ...metadata, assets: [apk, { ...apk, file: 'other.apk' }] },
    dir, android), /Duplicate/);
});
