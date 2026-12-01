// Home worlds (D290, D368) on one throwaway server: a rejoin and a respawn, refused teleports, a reload that applies to
// people already online, the lobby missing, unset, closed or unloaded, an old fallback line, a cancelled disconnect,
// and joining while paused. See README.md in this folder. Usage: node home-worlds.js <dir> <jar> <port>, relative to
// the work folder. All names are made up. Run it with POSSE_SUITE=home-worlds.js test/live/run.sh <version>.
// The helper can't carry a player on a vehicle or send one through a portal, and can't make a world change that skips
// the teleport events, so those paths and the tick-later safety net are covered by the unit tests only.
const crypto = require('crypto');
const { sleep, check, section, summary, Server, Bot } = require('./lib.js');
const [dir, jar, port] = process.argv.slice(2);

const CONFIG = `circles: [kids, adults]
lobby-world: lobby
home-worlds:
  kids:
    worlds: [kidland, kidland_nether, lobby]
    message: "<gray>HOMEKID You're in the lobby."
  no-circle:
    worlds: [station, lobby]
`;
// Where each made-up player last was, before the rules were on. K = kids' circle, A = adults', V = both, X = none.
const PEOPLE = {
  K1: { circles: ['kids'], last: 'grownups' },
  K2: { circles: ['kids'], last: 'kidland_nether' },
  A1: { circles: ['adults'], last: 'grownups' },
  V1: { circles: ['kids', 'adults'], last: 'grownups' },
  X1: { circles: [], last: 'grownups' },
};
const NAMES = Object.keys(PEOPLE);
let s; const bots = {};

async function where(n) {
  const m = await s.run(`mt where ${n}`, new RegExp(`HRT where ${n} (\\S+)`), 5000);
  return m ? m[1] : null;
}
async function waitWhere(n, want, ms = 8000) {
  const end = Date.now() + ms; let w = null;
  while (Date.now() < end) { w = await where(n); if (w === want) return w; await sleep(400); }
  return w;
}
async function join(n) { bots[n] = new Bot(n, +port); await bots[n].spawned; await sleep(1500); }
async function reload() { return s.run('posse reload', /\[Posse\] (Reloaded|The config has problems, so nothing changed|The config still has problems)[^\n]*/, 10000); }
// The protocol sends listed as 1 or 0; an entry with no listed update yet counts as listed.
const listedTo = (viewer, other) => { const p = bots[viewer].bot.players[other]; return !!p && (p.listed === undefined || Boolean(p.listed)); };
const text = (n, re, from = 0) => bots[n].heard(re, from);

(async () => {
  s = new Server(dir, jar);
  await s.start();

  section('Setup: made-up worlds, circles, and where everyone last was');
  for (const w of ['kidland', 'kidland_nether', 'grownups', 'station', 'lobby']) await s.run(`mt world ${w}`, new RegExp(`HRT world (${w}|FAILED)`), 60000);
  for (const n of NAMES) await join(n);
  for (const [n, p] of Object.entries(PEOPLE)) for (const c of p.circles) await s.run(`lp user ${n} permission set posse.circle.${c} true`, null);
  await sleep(1000);
  for (const [n, p] of Object.entries(PEOPLE)) await s.run(`mt tp ${n} ${p.last}`, new RegExp(`HRT tp ${n} ${p.last} true`), 10000);
  await sleep(1500);
  for (const n of NAMES) bots[n].quit();
  await sleep(3000);
  s.writeConfig('config.yml', CONFIG);
  check('reload applies home-worlds', /Reloaded/.test((await reload() || [''])[0]));
  const status = await s.run('posse status', /Home worlds: ([^\n]*)/, 5000);
  check('posse status reports home-worlds', status && /kids may be in 3 worlds/.test(status[1]) && /no circle may be in 2 worlds/.test(status[1]) && /goes to the lobby lobby/.test(status[1]), status && status[1]);
  const m0 = s.mark();

  section('Rejoin: everyone comes back where they left, kids kept to kids\' worlds');
  for (const n of NAMES) await join(n);
  const rejoin = { K1: 'lobby', K2: 'kidland_nether', A1: 'grownups', V1: 'grownups', X1: 'lobby' };
  for (const [n, want] of Object.entries(rejoin)) {
    const got = await waitWhere(n, want);
    check(`${n} rejoins in ${want}`, got === want, got);
  }
  check('K1 is told, in the config\'s words', text('K1', /HOMEKID You're in the lobby/));
  check('K2, already in a kids\' world, is told nothing', !text('K2', /HOMEKID|wait here/));
  check('A1 and V1 are told nothing', !text('A1', /HOMEKID|wait here/) && !text('V1', /HOMEKID|wait here/));
  check('X1 is told to wait here', text('X1', /wait here until an admin adds you to a group/));
  check('nobody else hears those lines', ['K2', 'A1', 'V1'].every((n) => !text(n, /wait here until|HOMEKID/)));

  section('Respawn: a kid who dies and would respawn in the main world lands in the lobby');
  // With no bed, vanilla respawns in the main world, which is outside the kids' list.
  const afterDeath = { K1: 'lobby', K2: 'lobby', A1: 'world', X1: 'lobby' };
  for (const [n, want] of Object.entries(afterDeath)) {
    const here = await where(n);
    await s.run(`mt grave ${n} 0`, new RegExp(`HRT planned death ${n}`), 8000);
    await sleep(3000);
    const got = await waitWhere(n, want);
    check(`${n} (died in ${here}) respawns in ${want}`, got === want, got);
  }
  check('K1 is told again after the respawn', text('K1', /HOMEKID You're in the lobby/));

  section('Teleports into a world the player may not be in are refused');
  /** Teleports a player and returns what the server said: 'true' if it happened, 'false' if it was refused. */
  const teleport = async (n, w) => ((await s.run(`mt tp ${n} ${w}`, new RegExp(`HRT tp ${n} ${w} (true|false)`), 8000)) || [])[1];
  const refused = await teleport('K2', 'grownups');
  await sleep(2500);
  check('a kid\'s teleport to the adults\' world is refused', refused === 'false', refused);
  check('and K2 never left the lobby', (await where('K2')) === 'lobby' && !bots.K2.ended, await where('K2'));
  await s.run('mt tp K2 kidland_nether', /HRT tp K2 kidland_nether true/, 8000);
  await sleep(2500);
  check('K2 moving between kids\' worlds is left alone', (await where('K2')) === 'kidland_nether', await where('K2'));
  await s.run('mt tp V1 kidland', /HRT tp V1 kidland true/, 8000);
  await sleep(2500);
  check('the visitor in both circles is left where they went', (await where('V1')) === 'kidland', await where('V1'));
  await s.run('mt tp A1 kidland', /HRT tp A1 kidland true/, 8000);
  await sleep(2500);
  check('an adult is left where they went', (await where('A1')) === 'kidland', await where('A1'));
  const noCircle = await teleport('X1', 'grownups');
  check('a player with no circle is refused the adults\' world and stays put', noCircle === 'false' && (await where('X1')) === 'lobby', `${noCircle} ${await where('X1')}`);

  section('A reload that tightens the rules applies to people already online');
  s.writeConfig('config.yml', 'circles: [kids, adults]\n');
  await reload();
  await s.run('mt tp K2 grownups', /HRT tp K2 grownups true/, 8000);
  await sleep(1000);
  check('with home-worlds off, K2 can stand in the adults\' world', (await where('K2')) === 'grownups', await where('K2'));
  s.writeConfig('config.yml', CONFIG);
  await reload();
  check('turning the rules on moves K2 to the lobby', (await waitWhere('K2', 'lobby')) === 'lobby' && !bots.K2.ended, await where('K2'));
  check('and leaves the adult and the visitor where they are', (await where('A1')) === 'kidland' && (await where('V1')) === 'kidland', `${await where('A1')} ${await where('V1')}`);

  section('First join (D297): placement after the join event is respected, a disallowed placement is refused');
  // F1 is placed in kidland on first join, F2 in the adults' world, F3 has no circle. O1 holds only the old mayor.*
  // nodes, which grant nothing.
  const uuid = (n) => { const h = crypto.createHash('md5').update('OfflinePlayer:' + n).digest(); h[6] = (h[6] & 0x0f) | 0x30; h[8] = (h[8] & 0x3f) | 0x80; const x = h.toString('hex'); return `${x.slice(0, 8)}-${x.slice(8, 12)}-${x.slice(12, 16)}-${x.slice(16, 20)}-${x.slice(20)}`; };
  const fresh = { F1: ['posse.circle.kids'], F2: ['posse.circle.kids'], F3: [], O1: ['mayor.circle.kids', 'mayor.bypass', 'mayor.filter.bypass'] };
  for (const [n, perms] of Object.entries(fresh)) for (const p of perms) await s.run(`lp user ${uuid(n)} permission set ${p} true`, null);
  for (const [n, w] of Object.entries({ F1: 'kidland', F2: 'grownups', F3: 'grownups', O1: 'grownups' })) await s.run(`mt firstspawn ${n} ${w}`, /HRT firstspawn set/, 5000);
  for (const n of Object.keys(fresh)) { bots[n] = new Bot(n, +port); await bots[n].spawned; }
  await sleep(6000);
  check('F1, a new kid placed in an allowed world, stays there', (await where('F1')) === 'kidland', await where('F1'));
  check('F1 is told nothing', !text('F1', /HOMEKID|wait here/));
  check('F2, a new kid whose placement is the adults\' world, ends in the lobby', (await waitWhere('F2', 'lobby')) === 'lobby', await where('F2'));
  check('and the placement itself was refused', /HRT firstspawn F2 grownups false/.test(s.log));
  check('F3, a new player with no circle placed in the adults\' world, ends in the lobby', (await waitWhere('F3', 'lobby')) === 'lobby', await where('F3'));
  check('O1, with only old mayor.circle.kids, is in no circle, so is moved to the lobby', (await waitWhere('O1', 'lobby')) === 'lobby', await where('O1'));
  check('nobody was disconnected', Object.keys(fresh).every((n) => !bots[n].kicked && !bots[n].ended));
  const chk = await s.run('posse check O1 F2', /O1 can('t)? reach F2[^\n]*/, 5000);
  check('an old mayor.bypass grants no bypass: O1 cannot reach F2', chk && chk[1] === "'t" && !/bypass/.test(chk[0]), chk && chk[0]);
  const chk2 = await s.run('posse check F2 O1', /F2 can('t)? reach O1[^\n]*/, 5000);
  check('and F2 cannot reach O1 either', chk2 && chk2[1] === "'t", chk2 && chk2[0]);

  section('Pending first join (D297): a new kid reaches nobody until the delayed check has run');
  // presence: reach is on. A1 (adult) stands in the main world; K1 (kid) stands in the lobby. G1 is a new kid with no
  // first-spawn placement, so they are left in the main world and the check must move them to the lobby. The helper
  // slows the server's next 30 ticks to a quarter second each after G1 joins, so the pending state lasts long enough to look at.
  s.writeConfig('config.yml', CONFIG + 'presence: reach\n');
  await reload();
  await s.run('mt tp A1 world', /HRT tp A1 world true/, 8000);
  await s.run('mt tp K1 lobby', /HRT tp K1 lobby true/, 8000);
  await sleep(1500);
  for (const n of ['G1', 'H1']) await s.run(`lp user ${uuid(n)} permission set posse.circle.kids true`, null);
  const a0 = bots.A1.mark(), k0 = bots.K1.mark(), ra0 = bots.A1.rawMark(), rk0 = bots.K1.rawMark();
  await s.run('mt stall G1 250', /HRT stall set/, 5000);
  bots.G1 = new Bot('G1', +port); await bots.G1.spawned; await sleep(500);
  const g0 = bots.G1.mark();
  bots.G1.say('pendingchat hello');
  bots.G1.say('/msg A1 pendingpm one');
  bots.G1.say('/msg K1 pendingpm two');
  bots.A1.say('/msg G1 pendingpm three');
  await sleep(2500);
  // Looked at while the server is still stalled, so G1's delayed check cannot have run.
  check('A1, in the same world, hears no chat from G1', !text('A1', /pendingchat/, a0) && !bots.A1.rawHeard(/pendingchat/, ra0));
  check('no private message from G1 reaches A1 or K1', !text('A1', /pendingpm one/, a0) && !text('K1', /pendingpm two/, k0));
  check('G1 hears no private message from A1', !text('G1', /pendingpm three/, g0));
  check('A1 sees no join line for G1', !text('A1', /G1 joined the game/, a0) && !bots.A1.rawHeard(/multiplayer\.player\.joined/, ra0));
  check('A1 has no tab entry for G1', !listedTo('A1', 'G1'));
  check('G1 sees nobody in the tab either while pending', !listedTo('G1', 'A1') && !listedTo('G1', 'K1'));
  check('K1 has no tab entry and no join line for G1 yet', !listedTo('K1', 'G1') && !text('K1', /G1 joined the game/, k0));
  check('G1 is still in the main world while pending', (await where('G1')) === 'world', await where('G1'));
  check('after the check, G1 is moved to the lobby', (await waitWhere('G1', 'lobby', 10000)) === 'lobby', await where('G1'));
  await sleep(1500);
  check('K1, now in the same world as G1, gets the join line', text('K1', /G1 joined the game/, k0), bots.K1.lines(k0).slice(-4).join(' | '));
  check('K1 has a tab entry for G1', !!listedTo('K1', 'G1'));
  check('A1, who can no longer reach G1, never gets a join line', !text('A1', /G1 joined the game/, a0));
  check('A1 has no tab entry for G1 after the move', !listedTo('A1', 'G1'));
  check('G1 is told the config\'s lobby line', text('G1', /HOMEKID You're in the lobby/));
  const gm = bots.G1.mark();
  bots.G1.say('afterchat hello');
  await sleep(1500);
  check('K1 hears G1 once the check has run', text('K1', /afterchat/, k0));
  check('A1 still does not', !text('A1', /afterchat/, a0));

  section('Failed delayed move (D297): a move that cannot be made disconnects the new kid');
  await s.run('mt blocktp H1', /HRT blocktp set/, 5000);
  const hm = s.mark(), ah = bots.A1.mark(), ar = bots.A1.rawMark();
  bots.H1 = new Bot('H1', +port); bots.H1.spawned.catch(() => {});
  const end = Date.now() + 10000;
  while (Date.now() < end && !bots.H1.ended) await sleep(200);
  check('H1 is disconnected', !!bots.H1.ended, bots.H1.ended);
  check('H1 is told to join again', /join again/.test(bots.H1.kicked || ''), bots.H1.kicked);
  check('the log says the move did not go through', /didn't go through, so the player was disconnected/.test(s.since(hm)));
  await sleep(1000);
  check('nobody was told H1 joined or left', !text('A1', /H1 (joined|left) the game/, ah) && !bots.A1.rawHeard(/H1/, ar) && !text('K1', /H1 (joined|left) the game/, k0));
  s.writeConfig('config.yml', CONFIG);
  await reload();

  section('Fails closed: a missing lobby disconnects (reload)');
  // The lobby named here, ghostland, was never made. kidland stays an allowed world. OFF has no home-worlds at all.
  const OFF = 'circles: [kids, adults]\npresence: reach\n';
  const GHOST = CONFIG.replace('lobby-world: lobby', 'lobby-world: ghostland').replace(/lobby\]/g, 'ghostland]') + 'presence: reach\n';
  const SORRY = /join again/;
  const WARN = /outside their home worlds was disconnected because the lobby "ghostland" isn't loaded/;
  /** A tp that may disconnect the player at once, so it only waits for the helper to say it ran. */
  const tp = async (n, w) => s.run(`mt tp ${n} ${w}`, new RegExp(`HRT tp ${n} ${w} (true|false)`), 8000);
  const gone = async (n, ms = 10000) => {
    const until = Date.now() + ms;
    while (Date.now() < until && !bots[n].ended) await sleep(100);
    return !!bots[n].ended;
  };
  /** Joins a player who is expected to be sent off again, so a failure to spawn isn't an error. */
  const tryJoin = async (n) => { bots[n] = new Bot(n, +port); bots[n].spawned.catch(() => {}); await gone(n); await sleep(1000); };
  const watch = () => ({ chat: { A1: bots.A1.mark(), K2: bots.K2.mark() }, raw: { A1: bots.A1.rawMark(), K2: bots.K2.rawMark() } });
  const unheard = (n, m) => ['A1', 'K2'].every((v) => !text(v, new RegExp(`${n} (joined|left) the game`), m.chat[v]) && !bots[v].rawHeard(new RegExp(n), m.raw[v]));
  /** With the rules off, rejoins and says which world the player was saved in. */
  const savedWorld = async (n) => { s.writeConfig('config.yml', OFF); await reload(); await join(n); return where(n); };

  // Earlier new players may be standing in a world a later section unloads.
  for (const n of ['F1', 'F2', 'F3', 'O1', 'G1']) bots[n].quit();
  await sleep(2000);
  s.writeConfig('config.yml', OFF);
  await reload();
  // X1 waits in the station, which the no-circle list keeps open, so these reloads leave them alone.
  await tp('A1', 'grownups'); await tp('K2', 'kidland'); await tp('K1', 'grownups'); await tp('X1', 'station');
  await sleep(1500);
  let w = watch();
  const sm = s.mark();
  s.writeConfig('config.yml', GHOST);
  check('a reload naming a missing lobby is accepted', /Reloaded/.test((await reload() || [''])[0]));
  check('a kid already in a world they may not be in is disconnected by the reload, with kidland loaded', await gone('K1'), bots.K1.ended);
  check('and told to join again', SORRY.test(bots.K1.kicked || ''), bots.K1.kicked);
  await sleep(1500);
  check('nobody is told the kid left', unheard('K1', w), bots.A1.rawSample(w.raw.A1));
  check('the log names the missing lobby', WARN.test(s.since(sm)));
  check('and the warning names no player', s.since(sm).split('\n').filter((l) => WARN.test(l)).every((l) => !/K1/.test(l)));
  const kept = await teleport('K2', 'grownups');
  check('a kid in an allowed world is kept there: the teleport out is refused', kept === 'false' && !bots.K2.ended && (await where('K2')) === 'kidland', `${kept} ${await where('K2')}`);
  const st = await s.run('posse status', /the lobby world "ghostland" doesn't exist[^\n]*/, 5000);
  check('posse status warns about the missing world before anyone needs it', st && /is disconnected until it does/.test(st[0]), st && st[0]);
  const json = await s.run('posse status --json hw1', /ea-result[^\n]*hw1[^\n]*/, 5000);
  check('the --json status reports home-worlds on and the problem', json && /"homeWorlds":\{/.test(json[0]) && /"enabled":true/.test(json[0]) && /"circles":\["kids"\]/.test(json[0]) && /"noCircle":true/.test(json[0]) && /ghostland/.test(json[0]), json && json[0].slice(0, 300));

  section('Fails closed: a missing lobby disconnects (rejoin)');
  w = watch();
  await tryJoin('K1');
  check('a kid who rejoins in a world they may not be in is disconnected', !!bots.K1.ended && SORRY.test(bots.K1.kicked || ''), bots.K1.kicked);
  check('nobody is told the kid joined or left', unheard('K1', w), bots.A1.rawSample(w.raw.A1));
  let saved = await savedWorld('K1');
  check('the kid was never moved to another world: still saved where they were', saved === 'grownups', saved);

  section('Fails closed: already standing in the main world');
  await tp('K1', 'world');
  await sleep(1000);
  bots.K1.quit(); await sleep(2000);
  s.writeConfig('config.yml', GHOST);
  await reload();
  w = watch();
  await tryJoin('K1');
  check('a kid rejoining in the main world is disconnected, never left there', !!bots.K1.ended && SORRY.test(bots.K1.kicked || ''), bots.K1.kicked);
  check('nobody is told the kid joined or left', unheard('K1', w), bots.A1.rawSample(w.raw.A1));

  section('Fails closed: a missing lobby disconnects (respawn)');
  await savedWorld('K1');
  await tp('K1', 'kidland');
  await sleep(1000);
  s.writeConfig('config.yml', GHOST);
  await reload();
  await sleep(1000);
  check('a kid in an allowed world is left alone while the lobby is missing', !bots.K1.ended && (await where('K1')) === 'kidland', await where('K1'));
  w = watch();
  // With no bed, vanilla respawns in the main world, which the kid may not be in.
  await s.run('mt grave K1 0', /HRT planned death K1/, 8000);
  check('the respawning kid is disconnected', await gone('K1'), bots.K1.ended);
  check('and told to join again', SORRY.test(bots.K1.kicked || ''), bots.K1.kicked);
  await sleep(1500);
  check('nobody is told the kid left', unheard('K1', w), bots.A1.rawSample(w.raw.A1));

  section('Fails closed: a lobby that really is unloaded');
  // X1, in no circle, waits in the station while the lobby is taken away. Nobody else is standing in the lobby.
  s.writeConfig('config.yml', OFF);
  await reload();
  await tp('X1', 'station');
  await sleep(1500);
  const um = await s.run('mt unload lobby', /HRT unload lobby (true|false)/, 30000);
  check('the lobby is unloaded', um && um[1] === 'true', um && um[0]);
  s.writeConfig('config.yml', CONFIG + 'presence: reach\n');
  await reload();
  const stay = await teleport('X1', 'world');
  check('with the lobby unloaded, a teleport to the main world is refused', stay === 'false' && !bots.X1.ended && (await where('X1')) === 'station', `${stay} ${await where('X1')}`);
  // Put there with the rules off, then the rules are read again.
  s.writeConfig('config.yml', OFF);
  await reload();
  await tp('X1', 'world');
  await sleep(1000);
  const xm = s.mark();
  s.writeConfig('config.yml', CONFIG + 'presence: reach\n');
  await reload();
  check('a player standing in the main world is disconnected by the reload', await gone('X1'), bots.X1.ended);
  check('and told to join again', SORRY.test(bots.X1.kicked || ''), bots.X1.kicked);
  check('the log names the unloaded lobby', /disconnected because the lobby "lobby" isn't loaded/.test(s.since(xm)));
  await tryJoin('X1');
  check('and is disconnected again on rejoin', !!bots.X1.ended && SORRY.test(bots.X1.kicked || ''), bots.X1.kicked);
  saved = await savedWorld('X1');
  check('nobody moved them anywhere: still saved in the main world', saved === 'world', saved);
  bots.X1.quit();
  await s.run('mt world lobby', /HRT world (lobby|FAILED)/, 60000);
  // savedWorld left home-worlds off, so K1 can be put anywhere.
  bots.K1 = null;
  await join('K1');
  await tp('K1', 'grownups');
  await sleep(1000);
  bots.K1.quit();
  await sleep(2000);
  s.writeConfig('config.yml', CONFIG);
  await reload();
  await join('K1');
  check('with the lobby back, the kid can join and is placed in it', (await waitWhere('K1', 'lobby')) === 'lobby', await where('K1'));

  section('Lobby: used only when it is set, loaded and open to the player\'s group');
  // Their own worlds are loaded throughout, and are never somewhere they're sent.
  const lobbyConfig = (kids, extra = '') => `circles: [kids, adults]
lobby-world: lobby
home-worlds:
  kids:
    worlds: [${kids}]
  no-circle:
    worlds: [station${extra}]
presence: reach
`;
  const OPEN = lobbyConfig('kidland, lobby', ', lobby');
  const SHUT = lobbyConfig('kidland');
  const UNSET = OPEN.replace('lobby-world: lobby\n', '');
  const LEGACY = OPEN.replace('worlds: [kidland, lobby]', 'worlds: [kidland, lobby]\n    fallback: kidland');
  /** Puts a player in a world with the rules off, then turns the given config on, which applies to them at once. */
  const standIn = async (n, world, config) => {
    s.writeConfig('config.yml', OFF);
    await reload();
    if (!bots[n] || bots[n].ended) await join(n);
    await tp(n, world);
    await sleep(1000);
    s.writeConfig('config.yml', config);
    await reload();
  };
  // K1 is still connected from the section above.
  const lm = bots.K1.mark();
  await standIn('K1', 'grownups', OPEN);
  check('lobby open to kids: a kid outside their worlds is sent to the lobby, with kidland loaded', (await waitWhere('K1', 'lobby')) === 'lobby', await where('K1'));
  check('and is not disconnected', !bots.K1.ended, bots.K1.kicked);
  check('and is told they are in the lobby', await bots.K1.waitFor(/in lobby now, because/, 4000, lm), bots.K1.lines(lm).slice(-3).join(' | '));
  await standIn('K1', 'grownups', SHUT);
  check('lobby not open to kids: disconnected', (await gone('K1')) && SORRY.test(bots.K1.kicked || ''), bots.K1.kicked);
  await sleep(1500);
  saved = await savedWorld('K1');
  check('and never placed in the lobby or another world', saved === 'grownups', saved);
  // A player in no circle follows the same rule, with the no-circle list.
  await standIn('X1', 'grownups', OPEN);
  check('lobby on the no-circle list: a player with no circle is sent there, with the station loaded', (await waitWhere('X1', 'lobby')) === 'lobby' && !bots.X1.ended, await where('X1'));
  s.writeConfig('config.yml', SHUT);
  await reload();
  check('a reload that closes the lobby to no circle disconnects someone standing in it', (await gone('X1')) && SORRY.test(bots.X1.kicked || ''), bots.X1.kicked);
  const um2 = s.mark();
  await standIn('K1', 'grownups', UNSET);
  check('no lobby set: disconnected', (await gone('K1')) && SORRY.test(bots.K1.kicked || ''), bots.K1.kicked);
  check('and the log says no lobby is set', /disconnected because no lobby-world is set/.test(s.since(um2)));
  const om = s.mark();
  await standIn('K1', 'grownups', LEGACY);
  check('an old fallback line loads with a warning', /home-worlds\.kids\.fallback is no longer used/.test(s.since(om)));
  check('and the kid goes to the lobby, never to the old fallback', (await waitWhere('K1', 'lobby')) === 'lobby' && !bots.K1.ended, await where('K1'));
  // A named lobby that isn't loaded counts as no lobby. K1 is moved out of it first, so nobody is standing in it.
  await standIn('K1', 'kidland', OFF);
  const gl = await s.run('mt unload lobby', /HRT unload lobby (true|false)/, 30000);
  check('the lobby is unloaded', gl && gl[1] === 'true', gl && gl[0]);
  await tp('K1', 'grownups');
  await sleep(1000);
  s.writeConfig('config.yml', OPEN);
  await reload();
  check('lobby named but not loaded: disconnected', (await gone('K1')) && SORRY.test(bots.K1.kicked || ''), bots.K1.kicked);
  await s.run('mt world lobby', /HRT world (lobby|FAILED)/, 60000);

  section('A disconnect another plugin cancels: the player is held until it goes through');
  // K2, in an allowed world, is the one who must not hear K1.
  await standIn('K2', 'kidland', OFF);
  await standIn('K1', 'grownups', OFF);
  await s.run('mt blockkick K1 true', /HRT blockkick set/, 5000);
  const hold = s.mark(), heard = bots.K2.mark();
  s.writeConfig('config.yml', GHOST.replace('presence: reach', 'presence: everyone'));
  await reload();
  await sleep(2500);
  check('the kick was cancelled, so the bot is still connected', !bots.K1.ended, bots.K1.ended);
  check('the log says they are held', /A disconnect didn't go through/.test(s.since(hold)));
  bots.K1.say('heldchat hello');
  bots.K1.say('/msg K2 heldpm hello');
  await sleep(2000);
  check('held: their chat and private message reach nobody', !text('K2', /heldchat|heldpm/, heard), bots.K2.lines(heard).slice(-3).join(' | '));
  const moved = await s.run('mt tp K1 kidland', /HRT tp K1 kidland (true|false)/, 8000);
  check('held: a teleport is refused', moved && moved[1] === 'false', moved && moved[0]);
  await s.run('mt blockkick K1 false', /HRT blockkick set/, 5000);
  check('once the kick can go through, they are disconnected', await gone('K1'), bots.K1.ended);

  section('Off by default: with the section removed nothing moves');
  await standIn('K1', 'kidland', OFF);
  await standIn('X1', 'grownups', OFF);
  s.writeConfig('config.yml', 'circles: [kids, adults]\n');
  await reload();
  await s.run('mt tp K1 grownups', /HRT tp K1 grownups true/, 8000);
  await sleep(3000);
  check('a kid in the adults\' world stays there', (await where('K1')) === 'grownups', await where('K1'));
  await s.run('mt tp X1 grownups', /HRT tp X1 grownups true/, 8000);
  await sleep(3000);
  check('a player with no circle stays where they are', (await where('X1')) === 'grownups', await where('X1'));
  const off = await s.run('posse status', /Home worlds: ([^\n]*)/, 5000);
  check('status says off', off && off[1] === 'off.', off && off[1]);

  const errors = s.errors(m0).filter((l) => !/ghostland|home-worlds|didn't go through|outside their home worlds/.test(l));
  check('no errors or exceptions in the log', errors.length === 0, errors.slice(0, 4).join(' || '));

  section('Paused at startup: only posse.bypass can join');
  Object.values(bots).forEach((b) => b && b.quit());
  await sleep(2000);
  await s.stop();
  s.writeConfig('config.yml', 'circles: [kids\nnope: : :');
  await s.start();
  // The made-up worlds are loaded by the helper, so load them again before anyone rejoins where they left.
  for (const w of ['kidland', 'kidland_nether', 'grownups', 'station', 'lobby']) await s.run(`mt world ${w}`, new RegExp(`HRT world (${w}|FAILED)`), 60000);
  check('the console says joining is paused', /chat, private messages and joining are paused until it's fixed/.test(s.log));
  const refusal = /safety rules didn't load, so joining is paused/;
  for (const n of ['K1', 'P1']) {
    await tryJoin(n);
    check(`${n}, without posse.bypass, is refused with a kind message`, !!bots[n].ended && refusal.test(bots[n].kicked || ''), bots[n].kicked);
  }
  await s.run('op P2', null);
  await tryJoin('P2');
  check('an operator without posse.bypass is refused too', refusal.test(bots.P2.kicked || ''), bots.P2.kicked);
  const logged = (s.log.match(/A join was refused because Posse's safety rules aren't loaded/g) || []).length;
  check('refusals are logged, no more than once a minute', logged >= 1 && logged <= 2, logged);
  await s.run(`lp user ${uuid('B1')} permission set posse.bypass true`, null);
  await sleep(1500);
  await join('B1');
  await sleep(2000);
  check('a player with posse.bypass can join while paused', !bots.B1.ended && !bots.B1.kicked, bots.B1.kicked);
  // Another plugin allowing the login again doesn't get a player in: the join is checked too.
  const seen = bots.B1.mark();
  await s.run('mt allowlogin P1', /HRT allowlogin set/, 5000);
  await tryJoin('P1');
  check('a login another plugin allowed again is disconnected at the join', !!bots.P1.ended && refusal.test(bots.P1.kicked || ''), bots.P1.kicked);
  check('and nobody is shown a join or leave line for them', !text('B1', /P1 (joined|left) the game/, seen), bots.B1.lines(seen).slice(-3).join(' | '));
  s.writeConfig('config.yml', CONFIG);
  check('the fixed config reloads', /Reloaded/.test((await reload() || [''])[0]));
  await join('K1');
  check('after the reload a player without bypass can join, and the rules apply', !bots.K1.kicked && ['kidland', 'kidland_nether', 'lobby'].includes(await where('K1')), await where('K1'));
  Object.values(bots).forEach((b) => b && b.quit());
  await s.stop();
  process.exit(summary() ? 1 : 0);
})().catch(async (e) => {
  console.error('CRASHED', e);
  try { Object.values(bots).forEach((b) => b.quit()); await s.stop(); } catch { }
  summary();
  process.exit(1);
});
