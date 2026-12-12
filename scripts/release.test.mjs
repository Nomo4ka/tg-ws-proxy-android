import assert from 'node:assert/strict';
import test from 'node:test';
import { verifyLaunch, toggleCenter } from './launch-check.mjs';
import { checkManifest } from './release-policy.mjs';

const base = 'com.amurcanov.tgwsproxy';
const pkg = base + '.local';
test('only tap a labeled control owned by this app', () => {
  const control = '<node package="' + pkg + '" clickable="true" content-desc="Запустить прокси" bounds="[70,20][130,80]"/>';
  assert.deepEqual(toggleCenter(control, ['Запустить прокси']), ['100', '50']);
  assert.equal(toggleCenter(control.replace(pkg, 'foreign.app'), ['Запустить прокси']), null);
  assert.equal(toggleCenter(control, ['Отключить']), null);
});
const tilePermission = 'android.permission.BIND_QUICK_SETTINGS_TILE';
const dynamic = pkg + '.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION';
const element = tag => 'E: ' + tag + ' (line=1)\n';
const name = value => 'A: android:name(0x01010003)="' + value + '"\n';
const component = (tag, id, exported, permission) =>
  element(tag) + name(id) + 'A: android:exported(0x01010010)=(type 0x12)' +
  (exported ? '0xffffffff' : '0x0') + '\n' +
  (permission ? 'A: android:permission="' + permission + '"\n' : '');

const manifest = element('manifest') + 'A: package="' + pkg + '"\n' +
  element('permission') + name(dynamic) + 'A: android:protectionLevel=(type 0x11)0x2\n' +
  element('uses-permission') + name(dynamic) +
  ['INTERNET', 'ACCESS_NETWORK_STATE', 'WAKE_LOCK', 'FOREGROUND_SERVICE',
    'FOREGROUND_SERVICE_SPECIAL_USE', 'POST_NOTIFICATIONS', 'RECEIVE_BOOT_COMPLETED']
    .map(p => element('uses-permission') + name('android.permission.' + p)).join('') +
  element('application') + 'A: android:allowBackup=(type 0x12)0x0\n' +
  component('activity', base + '.MainActivity', true) +
  component('activity', base + '.ProxyTilePreferencesActivity', true, tilePermission) +
  component('service', base + '.ProxyTileService', true, tilePermission) +
  component('receiver', 'androidx.profileinstaller.ProfileInstallReceiver', true, 'android.permission.DUMP') +
  component('receiver', base + '.ProxyWidget', false) +
  component('receiver', base + '.BootReceiver', false) +
  component('service', base + '.ProxyService', false);

test('release policy covers the packaged AndroidX declarations', () => checkManifest(manifest));
test('new permissions, omitted network access and APK backup are rejected', () => {
  assert.throws(() => checkManifest(manifest + element('uses-permission') + name('android.permission.CAMERA')));
  assert.throws(() => checkManifest(manifest.replace('ACCESS_NETWORK_STATE', 'UNKNOWN')));
  assert.throws(() => checkManifest(manifest.replace('allowBackup=(type 0x12)0x0', 'allowBackup=(type 0x12)0xffffffff')));
});
test('component access cannot change silently', () => {
  assert.throws(() => checkManifest(manifest + component('provider', 'unreviewed', true)));
  assert.throws(() => checkManifest(manifest.replace(tilePermission, 'android.permission.INTERNET')));
  assert.throws(() => checkManifest(manifest.replace('0xffffffff', 'unknown')));
  assert.throws(() => checkManifest(manifest.replace(component('receiver', base + '.BootReceiver', false),
    component('receiver', base + '.BootReceiver', true))));
});

const result = 'Status: ok\nTotalTime: 280';
const activity = 'mResumedActivity: ActivityRecord{42 u0 ' + pkg + '/' + base + '.MainActivity t1}';
test('successful launch ignores crashes in unrelated apps', () => {
  verifyLaunch(result, ['21', '21'], activity, 'am_crash: [0,42,other.app]');
});
test('launch fails on process replacement, backgrounding, crash or ANR', () => {
  assert.throws(() => verifyLaunch(result, ['21', '36'], activity, ''));
  assert.throws(() => verifyLaunch(result, ['21'], activity.replace('mResumedActivity', 'lastPaused'), ''));
  for (const event of ['am_crash', 'am_anr']) {
    assert.throws(() => verifyLaunch(result, ['21'], activity, event + ': [0,21,' + pkg + ']'));
  }
});
