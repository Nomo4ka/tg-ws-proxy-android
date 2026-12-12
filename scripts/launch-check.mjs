import { execFileSync } from 'node:child_process';
import { setTimeout as sleep } from 'node:timers/promises';
import { pathToFileURL } from 'node:url';
import assert from 'node:assert/strict';
import { appendFileSync } from 'node:fs';

const pkg = 'com.amurcanov.tgwsproxy.local';
const launcher = pkg + '/com.amurcanov.tgwsproxy.MainActivity';

export function toggleCenter(xml, action) {
  for (const [node] of xml.matchAll(/<node\b[^>]*>/g)) {
    if (!node.includes('package="' + pkg + '"') || !node.includes('clickable="true"')) continue;
    if (!action.some(label => node.includes('content-desc="' + label + '"'))) continue;
    const bounds = node.match(/bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/);
    if (!bounds) continue;
    const [left, top, right, bottom] = bounds.slice(1).map(Number);
    if (right > left && bottom > top) return [String((left + right) >> 1), String((top + bottom) >> 1)];
  }
  return null;
}

export function verifyLaunch(result, pids, activities, events) {
  assert.match(result, /^Status:\s*ok\s*$/m, 'Activity manager did not confirm startup');
  assert.match(pids[0], /^[1-9]\d*$/, 'Missing main process');
  assert.ok(pids.every(pid => pid === pids[0]), 'Main process restarted');
  assert.ok(activities.split('\n').some(line => /resumedActivity/i.test(line) &&
    line.includes(launcher)), 'MainActivity is not in the foreground');
  assert.ok(!events.split('\n').some(line => /am_(crash|anr)\b/.test(line) &&
    line.includes(pkg)), 'App crash or ANR during startup');
}

async function main(serial, current, version, previous) {
  assert.match(serial, /^emulator-\d+$/);
  assert.match(version, /^\d+$/);
  const adb = (...args) => execFileSync('adb', ['-s', serial, ...args],
    { timeout: 60000, encoding: 'utf8' }).trim();
  const shell = (...args) => adb('shell', ...args);
  assert.equal(shell('pm', 'list', 'packages', pkg), '', 'Requires a fresh emulator');

  async function installAndOpen(file, code, replace) {
    const installed = adb('install', ...(replace ? ['-r'] : []), file);
    assert.match(installed, /^Success\s*$/m);
    assert.match(shell('dumpsys', 'package', pkg), new RegExp('versionCode=' + code + '\\b'));
    const result = shell('am', 'start', '-W', '-S', '-n', launcher);
    const pids = [];
    for (let i = 0; i < 4; i++) {
      pids.push(shell('pidof', pkg));
      await sleep(1500);
    }
    const activities = shell('dumpsys', 'activity', 'activities');
    const events = adb('logcat', '-d', '-b', 'events', '-s', 'am_crash:I', 'am_anr:I');
    verifyLaunch(result, pids, activities, events);
    const summary = 'Android startup passed for version code ' + code +
      (replace ? ' after update from 126' : ' on a fresh install');
    console.log(summary);
    if (process.env.GITHUB_STEP_SUMMARY) appendFileSync(process.env.GITHUB_STEP_SUMMARY, summary + '\n');
  }
  if (previous) await installAndOpen(previous, '126', false);
  await installAndOpen(current, version, !!previous);

  // Use visible accessibility labels, exercising exactly the public launcher UI.
  const start = ['Запустить прокси', 'Start proxy'];
  const stop = ['Отключить', 'Disconnect', 'Stop'];
  async function waitForButton(labels, expected = []) {
    for (let i = 0; i < 5; i++) {
      await sleep(900);
      const dump = shell('uiautomator', 'dump', '/sdcard/tgws-screen.xml');
      if (!dump.includes('dumped to')) continue;
      const xml = shell('cat', '/sdcard/tgws-screen.xml');
      const center = toggleCenter(xml, labels);
      if (center && (!expected.length || expected.some(text => xml.includes('text="' + text + '"')))) return center;
    }
    return null;
  }
  const first = await waitForButton(start);
  if (!first) {
    console.log('::warning::Could not locate the accessibility button. Only launch was verified.');
    return;
  }
  const pid = shell('pidof', pkg);
  shell('input', 'tap', ...first);
  const running = await waitForButton(stop, ['Прокси запущен', 'Proxy is running']);
  assert.ok(running, 'Native startup did not reach running state');
  shell('input', 'tap', ...running);
  assert.ok(await waitForButton(start, ['Отключено', 'Disconnected']), 'Proxy did not stop');
  assert.equal(shell('pidof', pkg), pid, 'Process changed during start/stop');
  console.log('Proxy start and stop passed on Android');
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  await main(...process.argv.slice(2));
}
