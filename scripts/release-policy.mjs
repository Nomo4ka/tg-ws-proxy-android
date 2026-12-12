// Inspect the compiled manifest, including components added by AndroidX.
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';

const namespace = 'com.amurcanov.tgwsproxy';
const appId = namespace + '.local';
const privatePermission = appId + '.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION';
const tilePermission = 'android.permission.BIND_QUICK_SETTINGS_TILE';
const permissions = new Set([
  'android.permission.INTERNET',
  'android.permission.ACCESS_NETWORK_STATE',
  'android.permission.WAKE_LOCK',
  'android.permission.FOREGROUND_SERVICE',
  'android.permission.FOREGROUND_SERVICE_SPECIAL_USE',
  'android.permission.POST_NOTIFICATIONS',
  'android.permission.RECEIVE_BOOT_COMPLETED',
  privatePermission,
]);

const expectedExports = new Map([
  ['activity ' + namespace + '.MainActivity', null],
  ['activity ' + namespace + '.ProxyTilePreferencesActivity', tilePermission],
  ['service ' + namespace + '.ProxyTileService', tilePermission],
  ['receiver androidx.profileinstaller.ProfileInstallReceiver', 'android.permission.DUMP'],
]);

const no = '(type 0x12)0x0';
const yes = '(type 0x12)0xffffffff';

// aapt dump xmltree prints attributes immediately after their owning element.
// Fail on unrecognized output instead of accidentally skipping a declaration.
function parseElements(tree) {
  const elements = [];
  for (const raw of tree.split(/\r?\n/)) {
    const line = raw.trim();
    if (!line || line.startsWith('N: ')) continue;
    const tag = /^E: ([\w-]+) \(line=\d+\)$/.exec(line);
    if (tag) {
      elements.push({ tag: tag[1], attrs: new Map() });
      continue;
    }
    const attr = /^A: ([\w:.-]+)(?:\(0x[\da-f]+\))?=(.+)$/.exec(line);
    assert.ok(attr && elements.length, 'Unexpected aapt output: ' + line);
    const { attrs } = elements.at(-1);
    assert.ok(!attrs.has(attr[1]), 'Duplicate manifest attribute ' + attr[1]);
    attrs.set(attr[1], attr[2]);
  }
  return elements;
}

function literal(attrs, key) {
  const match = /^"([\w.]+)"(?: \(Raw: "[\w.]+"\))?$/.exec(attrs.get(key));
  assert.ok(match, 'Expected literal for ' + key);
  return match[1];
}

export function checkManifest(tree) {
  const nodes = parseElements(tree);
  const single = name => {
    const found = nodes.filter(node => node.tag === name);
    assert.equal(found.length, 1, 'Expected exactly one ' + name);
    return found[0].attrs;
  };
  assert.equal(literal(single('manifest'), 'package'), appId);
  const app = single('application');
  assert.equal(app.get('android:allowBackup'), no, 'Backups must remain off');
  assert.equal(app.get('android:debuggable') ?? no, no, 'Debug build');
  assert.equal(app.get('android:testOnly') ?? no, no, 'Test-only build');
  const signature = single('permission');
  assert.equal(literal(signature, 'android:name'), privatePermission);
  assert.equal(signature.get('android:protectionLevel'), '(type 0x11)0x2');
  const requested = new Set();
  const exported = new Map();
  const components = new Set();
  for (const { tag, attrs } of nodes) {
    if (tag.startsWith('uses-permission')) {
      assert.equal(tag, 'uses-permission', 'Unexpected SDK-specific permission');
      requested.add(literal(attrs, 'android:name'));
    }
    if (!['activity', 'activity-alias', 'service', 'receiver', 'provider'].includes(tag)) continue;
    const id = tag + ' ' + literal(attrs, 'android:name');
    assert.ok(!components.has(id), 'Duplicate component ' + id);
    components.add(id);
    const flag = attrs.get('android:exported');
    assert.ok(flag === no || flag === yes, 'Need explicit exported flag for ' + id);
    if (flag === yes) {
      exported.set(id, attrs.has('android:permission') ? literal(attrs, 'android:permission') : null);
    }
  }
  assert.deepEqual(requested, permissions, 'Requested permissions changed');
  assert.deepEqual(exported, expectedExports, 'Exported components or their permissions changed');
  for (const id of ['service ' + namespace + '.ProxyService', 'receiver ' + namespace + '.BootReceiver',
                    'receiver ' + namespace + '.ProxyWidget']) {
    assert.ok(components.has(id), 'Missing internal component ' + id);
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [, , aapt, apk] = process.argv;
  assert.ok(aapt && apk, 'Usage: node scripts/release-policy.mjs AAPT APK');
  checkManifest(execFileSync(aapt, ['dump', 'xmltree', apk, 'AndroidManifest.xml'], { encoding: 'utf8' }));
  console.log('Release manifest matches the permission and component policy.');
}
