// D401: if Posse is disabled while the server is running, the server shuts down. See README.md in this folder.
// Usage: node disable-guard.js <dir> <jar> <port>, relative to the work folder.
const fs = require('fs');
const { sleep, check, section, summary, Server, Bot } = require('./lib.js');
const [dir, jar, port] = process.argv.slice(2);

const LINE = /\[Posse\] Posse was disabled while the server was running, so its safety rules no longer apply\. Shutting the server down\./;
const KICK = /The server is stopping for a moment\. Please come back later\./;
const CONFIG = 'circles: [kids, adults]\ncircle-only-worlds: [world]\n';
const BROKEN = 'circles: [red\nnope: : :';

let s;
const exitsWithin = (ms) => Promise.race([s.exited, sleep(ms).then(() => 'timeout')]);
// The server stopped by itself, so keep its console output the way Server.stop() would.
function keepLog() { fs.appendFileSync(s.dir + '-console.log', s.log); s.proc = null; }

async function disableAndCheck(bots) {
  const m = s.mark();
  const t = Date.now();
  s.cmd('mt disable Posse');
  const code = await exitsWithin(60000);
  const after = s.since(m);
  check('the helper disabled Posse', /HRT disable Posse start/.test(after));
  check('Posse logs why it is shutting the server down', LINE.test(after));
  check('the server process exits by itself', code !== 'timeout', `exit ${code} after ${Date.now() - t} ms`);
  check('the server went through its normal stop', /Stopping server|Stopping the server/.test(after));
  for (const b of bots) {
    // Posse's own message proves Posse disconnected them, before the server's stop would have.
    check(`${b.name} is disconnected by Posse with a plain message`, b.kicked !== null && KICK.test(b.kicked), b.kicked || b.ended || 'still connected');
  }
  const lineAt = after.search(LINE), stopAt = after.search(/Stopping server|Stopping the server/);
  check('the shutdown starts after Posse is disabled', lineAt >= 0 && (stopAt < 0 || lineAt < stopAt), `line ${lineAt} stop ${stopAt}`);
  const severe = after.split('\n').filter((l) => /ERROR\]: \[Posse\]|at com\.extantape\.posse/.test(l) && !LINE.test(l));
  check('no other Posse errors', severe.length === 0, severe.slice(0, 3).join(' || '));
  bots.forEach((b) => b.quit());
  keepLog();
}

(async () => {
  s = new Server(dir, jar);
  await s.start();
  s.writeConfig('config.yml', CONFIG);
  check('the test config loads', await s.run('posse reload', /\[Posse\] Reloaded/, 10000) !== null);

  section('A normal stop is left alone');
  let m = s.mark();
  const t0 = Date.now();
  s.cmd('stop');
  const stopped = await exitsWithin(60000);
  check('the server stops normally', stopped !== 'timeout', `exit ${stopped} after ${Date.now() - t0} ms`);
  check('Posse says nothing about being disabled while running', !LINE.test(s.since(m)));
  keepLog();

  section('Posse disabled while running shuts the server down and disconnects everyone');
  await s.start();
  const kid = new Bot('Kd1', +port); await kid.spawned;
  const adult = new Bot('Ad1', +port); await adult.spawned;
  await sleep(1500);
  await disableAndCheck([kid, adult]);

  section('Posse disabled while paused on a broken config shuts the server down too');
  s.writeConfig('config.yml', BROKEN);
  await s.start();
  check('Posse started paused', /\[Posse\] Posse couldn't read its config/.test(s.log));
  await disableAndCheck([]);

  section('It starts again normally');
  s.writeConfig('config.yml', CONFIG);
  await s.start();
  check('Posse is enabled after the restart', /\[Posse\] (Circles|Enabling Posse)/.test(s.log));
  const kid2 = new Bot('Kd1', +port);
  let joined = true;
  try { await kid2.spawned; } catch { joined = false; }
  check('a player can join after the restart', joined, kid2.kicked || '');
  kid2.quit(); await sleep(500);
  m = s.mark();
  await s.stop();
  check('the final normal stop is left alone too', !LINE.test(s.since(m)));
  process.exit(summary() ? 1 : 0);
})().catch(async (e) => {
  console.log('CRASHED', e && e.stack || e);
  try { if (s && s.proc) await s.stop(); } catch { }
  summary();
  process.exit(1);
});
