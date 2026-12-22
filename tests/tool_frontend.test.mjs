import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const assetsDir = path.join(root, 'app', 'src', 'main', 'assets');

test('built frontend assets exist and enforce strict CSP', () => {
  const html = fs.readFileSync(path.join(assetsDir, 'tool.html'), 'utf8');
  const css = fs.readFileSync(path.join(assetsDir, 'tool.css'), 'utf8');
  const js = fs.readFileSync(path.join(assetsDir, 'tool.js'), 'utf8');

  assert.match(html, /script-src 'self';/);
  assert.match(html, /connect-src 'none';/);
  assert.doesNotMatch(html, /<script>(?!\s*<\/script>)/i);
  assert.ok(css.includes('--bg: #0d0d0d') && css.includes('body.theme-light'));
  assert.ok(js.length > 5000);
});

test('all six navigation tabs and key modals are wired', () => {
  const html = fs.readFileSync(path.join(assetsDir, 'tool.html'), 'utf8');
  for (const tab of ['exec', 'dash', 'sessions', 'tasks', 'rsv', 'settings']) {
    assert.ok(html.includes(`id="tab-${tab}"`), `missing tab-${tab}`);
    assert.ok(html.includes(`data-tab="${tab}"`), `missing nav button ${tab}`);
  }
  for (const modal of ['modalTargetTime', 'modalExecOpts', 'modalAccount', 'modalWizard', 'modalAllocator', 'modalQuickSlots', 'modalLiveConfirm']) {
    assert.ok(html.includes(`id="${modal}"`), `missing modal ${modal}`);
  }
});

test('frontend never stores passwords in localStorage and has no legacy DBGTA references', () => {
  const js = fs.readFileSync(path.join(assetsDir, 'tool.js'), 'utf8');
  const html = fs.readFileSync(path.join(assetsDir, 'tool.html'), 'utf8');
  assert.doesNotMatch(js, /dbgta\.or\.kr/i);
  assert.doesNotMatch(html, /dbgta\.or\.kr/i);
  assert.doesNotMatch(js, /userPw\s*:/);
  assert.doesNotMatch(js, /phpsessid\s*:/i);
  new Function(js);
});

test('verified Dobong facility IDs are present', () => {
  const js = fs.readFileSync(path.join(assetsDir, 'tool.js'), 'utf8');
  for (const cid of ['05', '01', '02', '07', '11', '12']) {
    assert.ok(js.includes(`cId: '${cid}'`), `missing facility cId ${cid}`);
  }
});
