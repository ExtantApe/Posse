// The Posse acceptance tests, on one throwaway server. See README.md in this folder.
// Usage: node suite.js <dir> <jar> <port>, relative to the work folder.
const fs = require('fs'), path = require('path');
const { sleep, check, skip, section, summary, Server, Bot } = require('./lib.js');
const [dir, jar, port] = process.argv.slice(2);
const REPO = path.resolve(__dirname, '..', '..');

// Made-up circles and worlds. "farm" is an explicit world group; the rest join by suffix.
const CONFIG = `
circles: [red, blue]
circle-only-worlds: [hall]
world-groups:
  farm: [meadow, orchard]
blocked-commands:
  - commands: [sort, other:only]
    message: "<gray>BLOCKTEST sorting stays on"
nobody-heard:
  enabled: true
  cooldown-seconds: 2
`;
const PEOPLE = {
  R1: { world: 'world', circles: ['red'] },
  R2: { world: 'orchard_nether', circles: ['red'] },
  B1: { world: 'world_nether', circles: ['blue'] },
  B2: { world: 'hall', circles: ['blue'] },
  N1: { world: 'world', circles: [] },
  N2: { world: 'hall', circles: [] },
  N3: { world: 'meadow', circles: [] },
  M1: { world: 'world_the_end', circles: [], bypass: true },
};
const NAMES = Object.keys(PEOPLE);
const PM_COMMANDS = ['msg', 'tell', 'w', 'minecraft:msg', 'minecraft:tell', 'minecraft:w'];

// An independent model of the rule in the brief, to compare against.
const group = (w) => { const base = w.replace(/_(nether|the_end)$/, ''); return ['meadow', 'orchard'].includes(base) ? 'farm' : base; };
const circleOnly = (w) => group(w) === 'hall';
const canSpeak = (a) => PEOPLE[a].bypass || !circleOnly(PEOPLE[a].world) || PEOPLE[a].circles.length > 0;
const shares = (a, b) => PEOPLE[a].circles.some((c) => PEOPLE[b].circles.includes(c));
function reaches(a, b) {
  if (a === b) return true;
  if (PEOPLE[a].bypass || PEOPLE[b].bypass) return true;
  if (group(PEOPLE[a].world) === group(PEOPLE[b].world) && !circleOnly(PEOPLE[a].world)) return true;
  return shares(a, b);
}

const NOTES = fs.readFileSync(path.join(REPO, 'src/main/resources/quips.yml'), 'utf8').split('\n')
  .filter((l) => l.startsWith('  - "')).map((l) => l.slice(5, -1).replace(/^<gray>/, '').replace(/\\"/g, '"'));

let s, bots = {};
const all = () => Object.values(bots);

async function join(names) {
  for (const n of names) { bots[n] = new Bot(n, +port); await bots[n].spawned; await sleep(250); }
}
async function place() {
  for (const [n, p] of Object.entries(PEOPLE)) await s.run(`mt tp ${n} ${p.world}`, new RegExp(`HRT tp ${n} ${p.world} true`), 10000);
  await sleep(1500);
}
async function worlds() {
  for (const w of ['meadow', 'orchard', 'orchard_nether', 'hall', 'island']) await s.run(`mt world ${w}`, new RegExp(`HRT world (${w}|FAILED)`), 60000);
  const m = await s.run('mt worlds', /HRT worlds (.*)/);
  return m ? m[1].trim().split(',') : [];
}
async function reload() { return s.run('posse reload', /\[Posse\] (Reloaded|The config has problems, so nothing changed|The config still has problems)[^\n]*/, 10000); }
async function lp(cmd) { await s.run(`lp ${cmd}`, null); await sleep(400); }

/** Each sender says one line; returns who heard it. */
async function chatRound(senders, tag) {
  const marks = Object.fromEntries(all().map((b) => [b.name, b.mark()]));
  for (const a of senders) { bots[a].say(`${tag}-${a}`); await sleep(200); }
  await sleep(1500);
  const heard = {};
  for (const a of senders) heard[a] = all().filter((b) => b.name !== a && b.heard(`${tag}-${a}`, marks[b.name])).map((b) => b.name).sort();
  return { heard, marks };
}

async function vanilla() {
  section('No circles: vanilla chat');
  const { heard } = await chatRound(['N1', 'N3'], 'v');
  check('N1 (world) is heard by N3 (meadow)', heard.N1.includes('N3'), heard.N1);
  check('N3 is heard by everyone', heard.N3.length === NAMES.length - 1, heard.N3);
  const m = bots.N2.mark(); bots.N2.say('/circles');
  check('/circles says everyone can hear you', await bots.N2.waitFor('Everyone on the server can hear you', 3000, m));
}

async function matrixChat() {
  section('Reach matrix: public chat, every pair');
  const { heard, marks } = await chatRound(NAMES, 'c');
  let bad = [];
  for (const a of NAMES) {
    const want = NAMES.filter((b) => b !== a && canSpeak(a) && reaches(a, b)).sort();
    if (JSON.stringify(want) !== JSON.stringify(heard[a])) bad.push(`${a}: want ${want} got ${heard[a]}`);
  }
  check(`chat from each of ${NAMES.length} players reaches exactly the expected players`, bad.length === 0, bad.join('; '));
  check('N2 (hall, no circle) is told chat opens once they join a circle', bots.N2.heard("Chat opens here once you've joined a circle", marks.N2));
}

async function matrixMessages() {
  section('Reach matrix: private messages, every pair, every command');
  let bad = [], count = 0;
  for (const cmd of PM_COMMANDS) {
    const marks = Object.fromEntries(all().map((b) => [b.name, b.mark()]));
    // Round robin, so no sender trips the vanilla spam limit.
    for (const b of NAMES) for (const a of NAMES) {
      if (a === b) continue;
      bots[a].say(`/${cmd} ${b} p-${cmd}-${a}-${b}`); count++;
      await sleep(160);
    }
    await sleep(1500);
    for (const a of NAMES) for (const b of NAMES) {
      if (a === b) continue;
      const want = canSpeak(a) && reaches(a, b);
      const got = bots[b].heard(`p-${cmd}-${a}-${b}`, marks[b]);
      if (want !== got) bad.push(`${cmd} ${a}->${b} want ${want}`);
    }
    // The blocked sender is told who they couldn't reach, and pointed to /circles.
    const blockedPair = NAMES.flatMap((a) => NAMES.map((b) => [a, b])).find(([a, b]) => a !== b && canSpeak(a) && !reaches(a, b));
    if (blockedPair && !bots[blockedPair[0]].heard(`${blockedPair[1]} can't hear you from where you are`, marks[blockedPair[0]])) bad.push(`${cmd}: no explanation to ${blockedPair[0]}`);
  }
  check(`${count} private messages delivered or blocked exactly as expected`, bad.length === 0, bad.slice(0, 12).join('; '));
  const m = bots.N1.mark(); bots.N1.say('/msg @a hello');
  check('/msg with a selector is refused with an example', await bots.N1.waitFor('Private messages go to one person by name', 3000, m));
}

async function circlesCommand() {
  section('/circles');
  const m = bots.R1.mark(); bots.R1.say('/circles');
  await sleep(1200);
  const lines = bots.R1.lines(m).join(' | ');
  const want = NAMES.filter((b) => b !== 'R1' && reaches('R1', b)).sort((x, y) => x.localeCompare(y));
  check('/circles lists your circles', /Your circles: red/.test(lines), lines);
  check('/circles names exactly who can hear you', lines.includes(`(${want.length}): ${want.join(', ')}`), `${want} in ${lines}`);
  const n = bots.N2.mark(); bots.N2.say('/circles');
  await sleep(1000);
  check('/circles in a circle-only world with no circle explains why', bots.N2.heard("You're not in any circles", n) && bots.N2.heard('Chat opens here', n), bots.N2.lines(n));
  await lp('user R1 permission set posse.circles.names false');
  const k = bots.R1.mark(); bots.R1.say('/circles');
  check('without posse.circles.names, only a count', await bots.R1.waitFor(/People online who can hear you: \d+$/, 3000, k), bots.R1.lines(k));
  await lp('user R1 permission unset posse.circles.names');
}

async function blockedCommands() {
  section('Blocked and broadcast commands');
  const forms = ['/sort', '/SORT', '/SoRt chest', '/chestsort:sort', '/Any:Sort', '/other:only'];
  let bad = [];
  for (const f of forms) { const m = bots.N1.mark(); bots.N1.say(f); if (!(await bots.N1.waitFor('BLOCKTEST sorting stays on', 3000, m))) bad.push(f); await sleep(300); }
  check('plain, namespaced and mixed-case forms are blocked with their own message', bad.length === 0, bad);
  bad = [];
  for (const f of ['/only', '/isort', '/help']) { const m = bots.N1.mark(); bots.N1.say(f); await sleep(1200); if (bots.N1.heard('BLOCKTEST', m)) bad.push(f); }
  check('unlisted commands pass', bad.length === 0, bad);
  let m = bots.N1.mark(); bots.N1.say('/me waves');
  check('/me is off while circles are on, with a reason', await bots.N1.waitFor('would reach everyone on the server', 3000, m));
  m = bots.N3.mark(); bots.N1.say('/minecraft:me waves again'); await sleep(1200);
  check('nobody out of reach sees /minecraft:me', !bots.N3.heard('waves again', m));
  m = bots.M1.mark(); const n = bots.N3.mark(); bots.M1.say('/me moderator wave');
  await sleep(1200);
  check('a moderator with bypass can still use /me', bots.N3.heard('moderator wave', n) && !bots.M1.heard('would reach everyone', m));
}

async function replies() {
  section('Replies');
  // Paper has no /r of its own, so "passes" means Posse let it through to the server.
  bots.R1.say('/msg N1 start'); await sleep(800);
  let m = bots.N1.mark(); bots.N1.say('/r still here');
  await sleep(1200);
  check('/r to someone still in reach passes', !bots.N1.heard(/reply wasn't sent/, m), bots.N1.lines(m));
  await s.run('mt tp R1 meadow', /HRT tp R1 meadow true/); await sleep(800);
  m = bots.N1.mark(); bots.N1.say('/reply are you there');
  check('/reply after the other player moves out of reach is blocked and explained', await bots.N1.waitFor("R1 has moved somewhere they can't hear you", 3000, m), bots.N1.lines(m));
  await s.run(`mt tp R1 ${PEOPLE.R1.world}`, /HRT tp R1 world true/); await sleep(800);
}

async function filter() {
  section('Word filter');
  const marks = Object.fromEntries(all().map((b) => [b.name, b.mark()]));
  bots.R1.say('this is sh1t'); await sleep(1200);
  check('filtered chat is not delivered', !bots.R2.heard('sh1t', marks.R2) && !bots.N1.heard('sh1t', marks.N1));
  check('the speaker is told kindly', bots.R1.heard("a word we don't use here", marks.R1));
  bots.R1.say('Scunthorpe has a classic assassin'); await sleep(1200);
  check('ordinary words that contain a blocked one pass (Scunthorpe)', bots.R2.heard('Scunthorpe has a classic assassin', marks.R2));
  const m = bots.R1.mark(); bots.R1.say('/msg R2 you are a b1tch');
  await sleep(1200);
  check('filtered private message is not delivered', !bots.R2.heard('b1tch', marks.R2) && bots.R1.heard("a word we don't use here", m));

  section('Filter bypass for adult groups, granted and removed with LuckPerms, no relog');
  await lp('user R1 permission set posse.filter.bypass true');
  let k = bots.R2.mark(); bots.R1.say('this is sh1t'); await sleep(1200);
  check('with posse.filter.bypass, chat is not filtered', bots.R2.heard('this is sh1t', k), bots.R2.lines(k));
  k = bots.R2.mark(); bots.R1.say('/msg R2 that was sh1t'); await sleep(1200);
  check('with posse.filter.bypass, private messages are not filtered', bots.R2.heard('that was sh1t', k), bots.R2.lines(k));
  k = bots.R1.mark(); const own = bots.R2.mark(); bots.R2.say('this is sh1t too'); await sleep(1200);
  check('players without it are still filtered', !bots.R1.heard('sh1t too', k) && bots.R2.heard("a word we don't use here", own), bots.R2.lines(own));
  await lp('user R1 permission unset posse.filter.bypass');
  k = bots.R2.mark(); const told = bots.R1.mark(); bots.R1.say('this is sh1t again'); await sleep(1200);
  check('removing it filters again straight away', !bots.R2.heard('sh1t again', k) && bots.R1.heard("a word we don't use here", told));
}

async function maskForViewers() {
  section('D230: an adult\'s blocked words reach filtered players as **** (mask-for-viewers)');
  const fpath = s.path('plugins/Posse/filter.yml');
  const before = fs.readFileSync(fpath, 'utf8');
  fs.writeFileSync(fpath, before.replace(/\s*$/, '\n') + 'mask-for-viewers: true\n');
  const r = await reload();
  check('reload with mask-for-viewers on', r && /Reloaded/.test(r[0]), r && r[0]);
  await lp('user R1 permission set posse.filter.bypass true');
  try {
    let k = bots.R2.mark(); bots.R1.say('what the fuk now'); await sleep(1200);
    check('a filtered player (no bypass, as an unknown one) sees the word as ****', bots.R2.heard('what the **** now', k) && !bots.R2.heard('fuk', k), bots.R2.lines(k));
    k = bots.R2.mark(); bots.R1.say('Scunthorpe stays whole'); await sleep(1200);
    check('clean text from an adult is unchanged', bots.R2.heard('Scunthorpe stays whole', k), bots.R2.lines(k));
    k = bots.R2.mark(); bots.R1.say('/msg R2 oh fuk it'); await sleep(1200);
    check('an adult\'s private message reaches a filtered player masked', bots.R2.heard('oh **** it', k) && !bots.R2.heard('fuk', k), bots.R2.lines(k));
    await lp('user R2 permission set posse.filter.bypass true');
    k = bots.R2.mark(); bots.R1.say('fuk again, adults'); await sleep(1200);
    check('another adult sees it as written', bots.R2.heard('fuk again, adults', k), bots.R2.lines(k));
    k = bots.R2.mark(); bots.R1.say('/msg R2 fuk between adults'); await sleep(1200);
    check('an adult\'s private message to an adult is as written', bots.R2.heard('fuk between adults', k), bots.R2.lines(k));
    await lp('user R2 permission unset posse.filter.bypass');
    k = bots.R1.mark(); const own = bots.R2.mark(); bots.R2.say('fuk from a kid'); await sleep(1200);
    check('a filtered player\'s own blocked word is still stopped and explained', !bots.R1.heard('from a kid', k) && bots.R2.heard("a word we don't use here", own), bots.R2.lines(own));
    // Books are stored once for everyone, so an adult's blocked word is saved as ****.
    await s.run('mt give R1 writable_book', /HRT give/);
    for (let i = 0; i < 40 && !bots.R1.bot.inventory.slots[36]; i++) await sleep(100);
    try {
      await Promise.race([bots.R1.bot.writeBook(36, ['a fuk book']).catch(() => {}), sleep(2500)]);
      await sleep(3000);
      // The bot only sees its own copy, so ask the server what it saved.
      const saved = await s.run('data get entity R1 Inventory[{Slot:0b}]', /R1 has the following entity data: [^\n]*/, 10000);
      const text = saved ? saved[0] : '';
      if (!saved) skip('an adult\'s book is saved masked', 'the server did not report the book');
      else check('an adult\'s book is saved masked', text.includes('a **** book') && !text.includes('fuk'), text.slice(0, 200));
    } catch (e) { skip('an adult\'s book is saved masked', 'the bot could not edit a book: ' + e.message); }
  } finally {
    await lp('user R1 permission unset posse.filter.bypass');
    await lp('user R2 permission unset posse.filter.bypass');
    fs.writeFileSync(fpath, before);
    await reload();
  }
}

async function writing() {
  section('Signs, books and item names');
  // Book: give a writable book and edit it, as the client does.
  for (const [who, text, wantBlocked, why, bypass] of [['N1', 'a lovely story', false, 'clean text'], ['R2', 'what the fuck', true, 'filtered word'],
    ['R1', 'what the fuck', false, 'filtered word with posse.filter.bypass', true], ['N2', 'hello from the hall', true, 'circle-only world, no circle']]) {
    if (bypass) await lp(`user ${who} permission set posse.filter.bypass true`);
    await s.run(`mt give ${who} writable_book`, /HRT give/);
    for (let i = 0; i < 40 && !bots[who].bot.inventory.slots[36]; i++) await sleep(100);
    const m = bots[who].mark();
    try {
      // A refused edit sends no slot update, so don't wait for one.
      await Promise.race([bots[who].bot.writeBook(36, [text]).catch(() => {}), sleep(2500)]);
      // Paper kicks a player who edits books too quickly, so leave a gap.
      await sleep(3000);
      const told = bots[who].heard(/book has a word|Writing on signs, books and item names opens/, m);
      check(`book edit, ${why}: ${wantBlocked ? 'refused and explained' : 'allowed'}`, told === wantBlocked, bots[who].lines(m));
    } catch (e) { skip(`book edit, ${why}`, 'the bot could not edit a book: ' + e.message); }
    if (bypass) await lp(`user ${who} permission unset posse.filter.bypass`);
  }
  // Signs and anvils need the client's own block placing and window handling, which the bot can't do reliably
  // through ViaBackwards. The rules for them are the same code path as books.
  skip('sign text', 'needs a real client to place and edit a sign');
  skip('anvil rename', 'needs a real client to use an anvil');
}

async function nobodyHeard() {
  section('Nobody heard you');
  // The moderator's bypass would let them hear N3, which is right, so it's off for this part.
  await lp('user M1 permission unset posse.bypass');
  await s.run('mt tp N3 island', /HRT tp N3 island true/, 10000); await sleep(800);
  const m = bots.N3.mark(); bots.N3.say('anyone out there');
  await sleep(1500);
  const note = bots.N3.lines(m).find((l) => NOTES.includes(l));
  check('a player nobody can hear gets one of the notes', !!note, bots.N3.lines(m));
  await sleep(2200);
  const k = bots.N3.mark(); bots.N3.say('anyone out there now');
  await sleep(1500);
  const second = bots.N3.lines(k).find((l) => NOTES.includes(l));
  check('the next note is a different one', !!second && second !== note, `${note} / ${second}`);
  const r = bots.R1.mark(); bots.R1.say('someone hears this'); await sleep(1200);
  check('no note when someone heard you', !bots.R1.lines(r).some((l) => NOTES.includes(l)));
  await s.run(`mt tp N3 ${PEOPLE.N3.world}`, /HRT tp N3 meadow true/, 10000); await sleep(800);
  await lp('user M1 permission set posse.bypass true');
}

async function share() {
  section('BlueMapMini share (stand-in plugin, mocked)');
  let bad = [];
  for (const a of NAMES) {
    const m = await s.run(`fakeshare ${a}`, new RegExp(`FAKESHARE ${a} cancelled=(\\w+) listeners=(\\w+) to=(.*)`));
    if (!m) { bad.push(`${a}: no reply`); continue; }
    const cancelled = m[1] === 'true', to = m[3].trim() ? m[3].trim().split(',').sort() : [];
    const want = canSpeak(a) ? NAMES.filter((b) => b !== a && reaches(a, b)).sort() : null;
    if (want === null ? !cancelled : cancelled || JSON.stringify(to) !== JSON.stringify(want)) bad.push(`${a}: cancelled=${cancelled} to=${to} want ${want ?? 'cancelled'}`);
  }
  check('share recipients are filtered exactly as chat, and a no-circle sender in a circle-only world is cancelled', bad.length === 0, bad.join('; '));
  check('Posse registered for the share event', /BlueMapMini found/.test(s.log));
}

async function liveCircles() {
  section('Circles granted and removed with LuckPerms, no relog');
  await lp('user N3 permission set posse.circle.red true');
  let { heard } = await chatRound(['N3'], 'lp1');
  check('N3 reaches the red circle as soon as it is granted', heard.N3.includes('R1') && heard.N3.includes('R2'), heard.N3);
  await lp('user N3 permission unset posse.circle.red');
  ({ heard } = await chatRound(['N3'], 'lp2'));
  check('and stops as soon as it is removed', !heard.N3.includes('R1'), heard.N3);
}

// D283: with presence: reach, the player list and join messages follow chat reach.
// The protocol sends listed as a number (1 or 0); an entry with no listed update yet counts as listed.
const listedTo = (viewer, other) => { const p = bots[viewer].bot.players[other]; return !!p && (p.listed === undefined || Boolean(p.listed)); };
function presenceBad(want) {
  const bad = [];
  for (const a of NAMES) for (const b of NAMES) {
    if (a === b || !bots[a] || !bots[b]) continue;
    if (listedTo(a, b) !== want(a, b)) bad.push(`${a} sees ${b}: want ${want(a, b)}`);
  }
  return bad;
}

async function presence() {
  section('D283: presence: reach, the player list and join messages follow chat reach');
  s.writeConfig('config.yml', CONFIG + 'presence: reach\n');
  check('reload applies presence: reach', /Reloaded/.test((await reload() || [''])[0]));
  await sleep(3000);
  let bad = presenceBad(reaches);
  check(`each of ${NAMES.length} players lists exactly the players they can reach`, bad.length === 0, bad.slice(0, 12).join('; '));
  const marks = Object.fromEntries(all().map((b) => [b.name, b.mark()]));
  const wantSee = NAMES.filter((b) => b !== 'N2' && reaches(b, 'N2')).sort();
  bots.N2.quit();
  // A loaded machine can be slow, so wait for those who should be told, then a little longer for anyone who shouldn't.
  for (const n of wantSee) await bots[n].waitFor('N2 left the game', 8000, marks[n]);
  await sleep(1500);
  const sawLeave = all().filter((b) => b.name !== 'N2' && b.heard('N2 left the game', marks[b.name])).map((b) => b.name).sort();
  check('only players who can reach N2 see that N2 left', JSON.stringify(sawLeave) === JSON.stringify(wantSee), `saw ${sawLeave}, want ${wantSee}`);
  const m2 = Object.fromEntries(all().filter((b) => b.name !== 'N2').map((b) => [b.name, b.mark()]));
  bots.N2 = new Bot('N2', +port); await bots.N2.spawned; await sleep(500);
  await s.run('mt tp N2 hall', /HRT tp N2 hall true/, 10000); await sleep(3000);
  const sawJoin = Object.keys(m2).filter((n) => bots[n].heard('N2 joined the game', m2[n])).sort();
  check('only players who can reach N2 see that N2 joined', JSON.stringify(sawJoin) === JSON.stringify(wantSee), `saw ${sawJoin}, want ${wantSee}`);
  bad = presenceBad(reaches);
  check('after the rejoin, the lists still match reach', bad.length === 0, bad.slice(0, 12).join('; '));
  await lp('user N2 permission set posse.circle.blue true'); PEOPLE.N2.circles = ['blue'];
  await sleep(3000);
  check('a circle granted with LuckPerms shows the circle within seconds, no relog', listedTo('N2', 'B1') && listedTo('B1', 'N2'));
  await lp('user N2 permission unset posse.circle.blue'); PEOPLE.N2.circles = [];
  await sleep(3000);
  check('and hides them again when it is removed', !listedTo('N2', 'B1') && !listedTo('B1', 'N2'));
  s.writeConfig('config.yml', CONFIG);
  await reload(); await sleep(3000);
  bad = presenceBad(() => true);
  check('back to presence: everyone, everyone lists everyone', bad.length === 0, bad.slice(0, 12).join('; '));
}

async function adminCheck() {
  section('/posse check');
  let m = await s.run('posse check R1 R2', /\w+ can(?:'t)? reach R2: [^\n]*/);
  check('check explains a shared circle', m && /R1 can reach R2: they share the circle red/.test(m[0]), m && m[0]);
  m = await s.run('posse check N1 N3', /\w+ can(?:'t)? reach N3: [^\n]*/);
  check('check explains different worlds', m && /can't reach N3: they're in different world groups/.test(m[0]), m && m[0]);

  section('/posse --json (Signalbox format 1)');
  const json = (c, id) => s.run(`posse ${c} --json ${id}`, new RegExp(`ea-result ${id} (\\{[^\\n]*\\})`)).then((x) => x && JSON.parse(x[1]));
  const d = await json('describe', 'hr1');
  check('describe lists the four commands, format 1', d && d.ok && d.format === 1 && ['status', 'reload', 'check', 'describe'].every((n) => d.commands.some((c) => c.name === n)), JSON.stringify(d));
  // The test bots' two-letter names aren't valid Minecraft names (3 to 16), so --json gets their offline UUIDs.
  const uuidOf = (name) => { const h = require('crypto').createHash('md5').update('OfflinePlayer:' + name).digest(); h[6] = (h[6] & 0x0f) | 0x30; h[8] = (h[8] & 0x3f) | 0x80; const x = h.toString('hex'); return `${x.slice(0, 8)}-${x.slice(8, 12)}-${x.slice(12, 16)}-${x.slice(16, 20)}-${x.slice(20)}`; };
  const c = await json(`check ${uuidOf('R1')} ${uuidOf('R2')}`, 'hr2');
  check('check answers with both players, uuids and a reason code', c && c.ok && c.reaches === true && c.why === 'shared-circle' && /^[0-9a-f-]{36}$/.test(c.from.uuid), JSON.stringify(c));
  const off = await json(`check ${uuidOf('R1')} Nobody`, 'hr3');
  check('an offline player gets needs-online-player', off && off.ok === false && off.error.code === 'needs-online-player', JSON.stringify(off));
  const st = await json('status', 'hr4');
  check('status lists the circles and no problems', st && st.ok && st.paused === false && st.circles.includes('red'), JSON.stringify(st));
  const bad = await json('frobnicate', 'hr5');
  check('an unknown subcommand still gets one answer', bad && bad.ok === false && bad.error.code === 'unknown-command', JSON.stringify(bad));
  // A player without posse.admin: the command doesn't exist for them, --json or not.
  const k = bots.N2.mark(); bots.N2.say('/posse status --json hr6');
  check('a player without posse.admin gets no answer line', await bots.N2.waitFor(/Unknown or incomplete command/, 3000, k) && !s.log.includes('ea-result hr6'), bots.N2.lines(k));
}

async function brokenReload() {
  section('Config: a broken reload keeps the old rules');
  const good = fs.readFileSync(s.path('plugins/Posse/config.yml'), 'utf8');
  s.writeConfig('config.yml', 'circles: [red\nnope: : :');
  const m = await reload();
  check('a broken reload is reported and nothing changes', m && /The config has problems, so nothing changed/.test(m[0]), m && m[0]);
  const { heard } = await chatRound(['R1', 'N1'], 'br');
  check('old rules still apply after the broken reload', heard.R1.includes('R2') && !heard.N1.includes('R2'), JSON.stringify(heard));
  s.writeConfig('config.yml', good);
  check('a fixed reload applies', /Reloaded/.test((await reload() || [''])[0]));
}

async function load() {
  section('Load: twenty bots chatting at once');
  const extra = [];
  for (let i = 0; i < 20; i++) { const b = new Bot(`L${String(i).padStart(2, '0')}`, +port); extra.push(b); }
  await Promise.all(extra.map((b) => b.spawned));
  for (let i = 0; i < extra.length; i++) await lp(`user ${extra[i].name} permission set posse.circle.${i % 2 ? 'red' : 'blue'} true`);
  await sleep(1000);
  const start = Date.now(), sent = [];
  for (let round = 0; round < 15; round++) {
    for (const b of extra) { const t = `ld-${b.name}-${round}`; b.say(t); sent.push({ t, at: Date.now(), from: b.name }); }
    await sleep(1000);
  }
  await sleep(2000);
  const tps = await s.run('mt tps', /HRT tps ([\d.]+) mspt ([\d.]+)/);
  const latencies = [];
  for (const m of sent) {
    const i = +m.from.slice(1), mate = extra.find((b) => b.name !== m.from && (+b.name.slice(1)) % 2 === i % 2);
    const got = mate.chat.find((c) => c.m.includes(m.t));
    if (got) latencies.push(got.t - m.at);
  }
  latencies.sort((a, b) => a - b);
  const p95 = latencies[Math.floor(latencies.length * 0.95)];
  check(`${sent.length} lines in ${Math.round((Date.now() - start) / 1000)}s all delivered within their circle`, latencies.length === sent.length, `${latencies.length}/${sent.length}`);
  check('TPS stays steady', tps && +tps[1] >= 19.5, tps && `tps ${tps[1]} mspt ${tps[2]}`);
  check('chat stays quick (95th percentile under 500 ms)', p95 < 500, `p95 ${p95} ms, median ${latencies[latencies.length >> 1]} ms`);
  check('no bot was kicked', extra.every((b) => !b.kicked), extra.filter((b) => b.kicked).map((b) => b.name + ' ' + b.kicked));
  check('no blocked-thread warnings', !/Thread .* blocked|Can't keep up/.test(s.log), (s.log.match(/.*(blocked|Can't keep up).*/) || [''])[0]);
  const r = extra[0].mark(); extra[0].say('/r hello');
  check('/r with nobody to reply to says so', await extra[0].waitFor("There's nobody to reply to yet", 3000, r));
  extra.forEach((b) => b.quit());
  await sleep(1500);
}

async function pausedOnBrokenStart() {
  section('Config: broken at startup pauses chat');
  all().forEach((b) => b.quit()); bots = {};
  await s.stop();
  const good = fs.readFileSync(s.path('plugins/Posse/config.yml'), 'utf8');
  s.writeConfig('config.yml', 'circles: [red\nnope: : :');
  await s.start();
  check('the console explains the pause', /chat, private messages and joining are paused until it's fixed/.test(s.log));
  const refused = new Bot('N1', +port); refused.spawned.catch(() => {});
  const until = Date.now() + 10000;
  while (Date.now() < until && !refused.ended) await sleep(100);
  check('while paused, a player without posse.bypass is refused with a kind message', !!refused.ended && /safety rules didn't load, so joining is paused/.test(refused.kicked || ''), refused.kicked);
  check('and the log says why the join was refused, without naming them', /A join was refused because Posse's safety rules aren't loaded/.test(s.log) && !/Posse\][^\n]*\bN1\b/.test(s.log));
  // Only posse.bypass gets in. Chat, private messages and the player list stay paused for them too.
  for (const n of ['R1', 'R2']) await lp(`user ${n} permission set posse.bypass true`);
  s.cmd('op R2'); await sleep(300);
  await join(['R1', 'R2']);
  await sleep(800);
  check('an admin joining is told chat is paused, and how to fix it', bots.R2.lines(0).some((l) => /paused because the config couldn't be read/.test(l)), bots.R2.lines(0).slice(-3).join(' | '));
  check('a player who isn\'t an admin isn\'t', !bots.R1.lines(0).some((l) => /paused because the config couldn't be read/.test(l)));
  const m1 = bots.R1.mark(), m2 = bots.R2.mark();
  bots.R1.say('paused hello'); await sleep(1200);
  check('chat is paused, and the player is told', bots.R1.heard('Chat is paused for a moment', m1) && !bots.R2.heard('paused hello', m2));
  bots.R1.say('/msg R2 paused pm'); await sleep(1200);
  check('private messages are paused too', !bots.R2.heard('paused pm', m2));
  check('D283: while paused, nobody is listed to anyone else (fail closed)', !listedTo('R1', 'R2') && !listedTo('R2', 'R1'));
  s.writeConfig('config.yml', good);
  await reload();
  for (const n of ['R1', 'R2']) await lp(`user ${n} permission unset posse.bypass`);
  await join(['N1']);
  check('after the fix and reload, a player without posse.bypass can join', !bots.N1.kicked && !bots.N1.ended, bots.N1.kicked);
  const k = bots.R2.mark(); bots.R1.say('back again'); await sleep(1200);
  check('fixing the config and reloading brings chat back', bots.R2.heard('back again', k));
  s.cmd('deop R2');
}

// D231: who sees whose grave. An independent model of Posse's mayKnow, to compare against: the owner, either side's
// bypass, a shared circle, or (owner online) both standing in the grave's world group, unless it's circle-only.
function knows(viewer, owner, graveWorld, ownerOnline) {
  if (viewer === owner) return true;
  if (PEOPLE[viewer].bypass || PEOPLE[owner].bypass) return true;
  if (shares(viewer, owner)) return true;
  const g = group(graveWorld);
  return ownerOnline && !circleOnly(graveWorld) && g === group(PEOPLE[viewer].world) && g === group(PEOPLE[owner].world);
}

/** The grave labels a bot can see now, as {x, text}: LanternGraves shows each player either the name or "Grave". */
function graveLabels(b) {
  return Object.values(b.bot.entities).filter((e) => /text_display/.test(e.name || ''))
    .map((e) => ({ x: Math.floor(e.position.x), text: JSON.stringify(e.metadata || []) }))
    .filter((l) => /grave|Grave/.test(l.text));
}

async function moveTo(n, w) {
  PEOPLE[n].world = w;
  await s.run(`mt tp ${n} ${w}`, new RegExp(`HRT tp ${n} ${w} true`), 10000);
}

async function grave(n, offset) {
  const w = PEOPLE[n].world;
  const m = await s.run(`mt grave ${n} ${offset}`, new RegExp(`HRT grave ${n} (\\S+) (-?\\d+) -?\\d+`), 10000);
  await sleep(2500); // respawn
  await moveTo(n, w); // back where they were
  return m ? +m[2] : null;
}

/** Checks what each viewer sees on the grave at x, against the model, after LanternGraves' once-a-second refresh. */
async function seen(owner, graveWorld, x, viewers, ownerOnline, why) {
  await sleep(2500);
  for (const v of viewers) {
    const here = graveLabels(bots[v]).filter((l) => Math.abs(l.x - x) <= 1);
    const named = here.some((l) => l.text.includes(`${owner}'s grave`));
    const anon = here.some((l) => !l.text.includes("'s grave"));
    const want = knows(v, owner, graveWorld, ownerOnline);
    check(`${why}: ${v} sees ${want ? `${owner}'s name` : '"Grave"'}`, here.length === 1 && named === want && anon === !want,
      here.map((l) => l.text.slice(0, 80)).join(' | ') || 'no label');
  }
}

async function graves() {
  section('D231: LanternGraves shows a grave\'s owner only to players Posse\'s groups allow');
  if (!/\[LanternGraves\] Enabling/.test(s.log)) { skip('graves', 'no LanternGraves jar (set POSSE_LG_JAR)'); return; }
  const start = Object.fromEntries(NAMES.map((n) => [n, PEOPLE[n].world]));
  // Everyone who looks gathers in meadow (the farm group).
  for (const n of ['N3', 'N1', 'R1', 'M1', 'R2']) await moveTo(n, 'meadow');
  await sleep(1500);
  const x1 = await grave('N3', 6);
  check('a grave is made for a planned death', x1 !== null && /HRT planned death N3/.test(s.log));
  await seen('N3', 'meadow', x1, ['N3', 'N1', 'R1', 'M1', 'R2'], true, 'owner in the same group (farm)');
  await moveTo('N3', 'world');
  await seen('N3', 'meadow', x1, ['N1', 'R1', 'M1', 'R2'], true, 'owner moved to another group');
  const x2 = await grave('R2', -6);
  await moveTo('R2', 'world');
  await seen('R2', 'meadow', x2, ['N1', 'R1', 'M1'], true, 'shared circle, owner elsewhere');
  bots.R2.quit(); await sleep(2500);
  await seen('R2', 'meadow', x2, ['N1', 'R1', 'M1'], false, 'owner offline');
  bots.R2 = new Bot('R2', +port); await bots.R2.spawned; await moveTo('R2', 'meadow');
  // Circle-only world: being there together isn't enough.
  await moveTo('N2', 'hall'); await moveTo('B2', 'hall'); await moveTo('M1', 'hall');
  const x3 = await grave('N2', 4);
  await seen('N2', 'hall', x3, ['N2', 'B2', 'M1'], true, 'circle-only world');
  for (const n of NAMES) await moveTo(n, start[n]);
}

(async () => {
  s = new Server(dir, jar);
  await s.start();
  const have = await worlds();
  check('test worlds exist', ['world', 'world_nether', 'world_the_end', 'meadow', 'orchard_nether', 'hall'].every((w) => have.includes(w)), have);
  check('Posse starts with no config as vanilla chat', /No circles are set up, so chat reaches everyone/.test(s.log));
  await join(NAMES);
  await place();
  await vanilla();

  s.writeConfig('config.yml', CONFIG);
  check('reload applies the new config', /Reloaded/.test((await reload() || [''])[0]));
  for (const [n, p] of Object.entries(PEOPLE)) {
    for (const c of p.circles) await lp(`user ${n} permission set posse.circle.${c} true`);
    if (p.bypass) await lp(`user ${n} permission set posse.bypass true`);
  }
  await sleep(1000);

  await matrixChat();
  await matrixMessages();
  await circlesCommand();
  await blockedCommands();
  await replies();
  await filter();
  await maskForViewers();
  await writing();
  await nobodyHeard();
  await share();
  await liveCircles();
  await presence();
  await adminCheck();
  await graves();
  await brokenReload();
  await load();
  await pausedOnBrokenStart();

  section('Server log');
  // README: "Blocked text is never logged or stored." The words the filter test used must not be in the server log.
  const leaked = ['sh1t', 'b1tch'].filter((w) => s.log.toLowerCase().includes(w));
  check('filtered words never reach the server log', leaked.length === 0, leaked.join(', '));
  const errors = s.errors().filter((l) => !/config.yml: isn't valid YAML|couldn't read its config|config couldn't be read|The config has problems|A join was refused because Posse's safety rules aren't loaded|SEVERE.*Posse.*(YAML|paused|kept)/.test(l));
  check('no errors or exceptions in the log', errors.length === 0, errors.slice(0, 8).join(' || '));
  check('no test player died and respawned elsewhere', !/HRT death /.test(s.log), (s.log.match(/.*HRT death .*/) || [''])[0]);
  const kicked = all().filter((b) => b.kicked);
  check('no test bot was kicked', kicked.length === 0, kicked.map((b) => b.name + ' ' + b.kicked));
  all().forEach((b) => b.quit());
  await s.stop();
  process.exit(summary() ? 1 : 0);
})().catch(async (e) => {
  console.error('CRASHED', e);
  try { all().forEach((b) => b.quit()); await s.stop(); } catch { }
  summary();
  process.exit(1);
});
