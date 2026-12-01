# Decisions

Owner decisions for HouseRules, newest first.

| Date | Decision | Why |
| --- | --- | --- |
| 2026-11-08 | `houserules.filter.bypass` lets a group skip the word filter everywhere it applies: chat, private messages, signs, books and item names. Off for everyone by default, ops included. Granted to adult groups only; children stay filtered everywhere. | Adults never share a world with children, so filtering adults protects nobody. Off by default so nobody is unfiltered by accident. |
| 2026-11-07 | Signs, books and item names follow the chat rule: where a player can't chat, they can't write either. A configurable word filter (`filter.yml`) checks chat, private messages, signs, books and item names. Blocked text is never logged or stored. | Covers everything players write, not just chat. Not logging matches the no-spying rule for moderators. |
| 2026-11-07 | `/circles` is on for everyone by default and shows the names of people who can hear you. Both parts are permissions (`houserules.circles`, `houserules.circles.names`), so they can be changed per group. | Different groups of players, such as children and adults, never share a world, so a child only sees other children who are meant to be there. Hidden (vanished) players are never shown. |
| 2026-11-07 | When someone chats and nobody can hear them, they get a funny, never mean, note from a large pool (`quips.yml`), shuffled so repeats are rare, at most once every 3 minutes by default. | Silence is confusing. A light note explains it without nagging. |
| 2026-11-07 | `houserules.bypass` lets a moderator reach, and be reached by, everyone. It shows nobody else's chat and logs nothing. Off for everyone by default, ops included. | Moderation without chat spying. Off by default so nobody can reach children by accident. |
| 2026-11-07 | `/r` and `/reply` check reach again at the moment of the reply. | The other player may have moved to a world out of reach since the conversation started. |
| 2026-11-07 | No `/sort` block in the defaults. | Portmanteau, the planned ChestSort replacement, keeps automatic sorting on by itself, and none of its commands turn it off. |
| 2026-11-07 | `/hud share` from BlueMapHUD follows the same reach as chat, with no narrower rule for kids. | One rule for everything players send each other. |
| 2026-11-10 | A viewer who isn't in game, such as someone on the web map, sees only players who share a HouseRules circle with them (owner, D54). | Chat's world rule needs a world, and an away viewer has none. |
| 2026-11-07 | Every list is in config, including circles, circle-only worlds, world groups, the dimension suffixes, message and reply commands, blocked commands and every message. With no circles, chat is vanilla. | Generic and publishable, with no server's names in the code. |
- **BlueMinimap (2026-11-08, owner rename of BlueMapHUD):** 0.2.0 listens for `com.extantape.blueminimap.api.CoordinateShareEvent` when BlueMinimap is installed, and still for the old `com.extantape.bluemaphud.api` event when only BlueMapHUD 0.1.x is, for one release. Released together with BlueMinimap 0.2.0, which turns sharing off when HouseRules is older than 0.2, so no order of upgrades lets a share skip the circles.

## 2026-11-30: Home worlds and a paused start fail closed (0.11.3)

From the Trust and Safety design for these gaps, its safety review, and the owner's lobby rule. This replaces what the D290 entry of 2026-11-25 says about fallback worlds, including its last sentence about a missing one.

- **The lobby rule** (D368, owner, 2026-11-30, relayed by the Head of Games): "each server names its lobby. Posse sends the player there only if their group is allowed in it. If they aren't, or no lobby is set or loaded, they're disconnected. Players in no group follow the same rule using the no-group list. The main world is used only if it is that named, allowed lobby." It wins over any older per-group fallback. It applies whenever a governed player is outside the worlds their group may be in. Posse sends nobody to any other world and never leaves them where they are. The setting is `lobby-world`, empty by default. The no-group list is `no-circle.worlds`.
- **The old `fallback` key** (how this build applies D368) never chooses a destination. A config that still has it loads with a warning, and that entry's `message` isn't shown while the key is there, because it described the old move. A `no-circle` entry with only a `fallback` keeps that one world allowed, so an upgrade neither opens nor closes a world for those players, and it warns until `worlds` is written.
- **Who it covers.** The rule applies to players home worlds already governs. A player in a circle with no entry, or in no circle on a server with no `no-circle` entry, is still never moved, as in D290.
- **A start with a config that can't be read refuses joins** without `posse.bypass`. The owner has confirmed this. When the config can't be read, Posse can't tell whether home worlds were set, so this applies to every server. There is no switch. A failed reload still keeps the rules that were working.
- **A failed startup fails closed too.** The join check goes in first and no startup error escapes. If the check can't be registered, the server is shut down, because nothing would be left to keep players out.
- **Refuse first, then check** (design from an Opus kids' safety review, relayed by the Head of Games, 2026-11-30). Teleports, portals and rides into a forbidden world are cancelled at HIGHEST. The check after a world change stays as the backstop, and the player is pending from the event itself. Rules are applied again to everyone online after a reload and at start. Anything that can't be decided is a refusal, and unreadable rules or permissions disconnect someone already there. A move that reports success into a forbidden world disconnects.
- **A disconnect must happen.** If another plugin cancels it, Posse keeps trying and holds the player until they've gone.
- **Map dots and the like use a circles-only check.** `inSharedCircle` doesn't count the same world, so players in different circles never pass it. Chat keeps its own rule.

## 2026-11-14

- **Map plugin's new name (owner, D194, D196):** the share hook follows BlueMapMini only. No hooks or stand-ins for its earlier names are kept.
- **Name (owner, D198):** the plugin is renamed Mayor. The owner chose "Mayor (Recommended)". Released as 0.5.0 with no old names kept, installed together with BlueMapMini 0.3.0.

## 2026-11-24

- **Who's online (owner, D283):** before kids are let into the second server, players who share no circle don't see each other in the player list or join messages there. The owner chose "Circles like [the main server] (Recommended)" after a safety review found adults could see and chat with kids at a shared station. Built as `presence: reach`, off by default so other servers keep vanilla behavior. It fails closed when the config can't be read.

## 2026-11-25

- **Home worlds (owner, D290, building on D283 and D288):** everyone rejoins wherever they logged out. On a server with kids' groups, a kid can't end up outside the kids' worlds: they rejoin where they logged out if that's a kids' world, and otherwise in their fallback. Someone in no group waits in the circle-only station. Multiverse checks world access on teleport, not on join, and Essentials' spawn-on-join is all-or-nothing, so Mayor guards it, since it already knows circles. Built as the optional `home-worlds` section, 0.9.0. A player in any circle without an entry is never moved, which exempts the visitor in both circles. A missing fallback falls back to the main world's spawn, never to staying put.
- **Book authors follow circles (owner, D291):** "How about it respects circles? So just like specific adult circles dont cross over to kids, their things like that shouldnt either"; then, to the playback: "Yes, record it (Recommended)" (Head of Games chat, 2026-11-24, on the quest journal showing its owner as author). Anything that carries a player's name follows Mayor's circles the same way chat does. A player sees the name only if they share a circle with that person; otherwise they see no name. Mayor already filters sign text and anvil renames; it gains a book-author filter, 0.10.0. Mechanism: the book item is swapped as it moves, with the true author kept in its own data, since Paper has no per-viewer item API and a packet library would be a new dependency. Choices made in the build: same world doesn't count (circles only, unlike chat); bypass on either side counts; an author Mayor has never seen is hidden; a name that matches no player is left alone; on by default, with nothing hidden when no circles are set up.

## 2026-11-24 (rename)

- **Posse (owner, D292, K736):** Mayor is renamed Posse, after a name check found Posse free on Modrinth, SpigotMC, Hangar and GitHub. Released as 0.11.0 so the version line continues. D196 applies: no old name, command, permission, folder or package is kept, and installs rename the folder and permission nodes before first start. Entries above this one keep saying Mayor, because they record what was decided then.

## 2026-11-25: Rename safety, checklist and no old keys

After the Trust and Safety review of the rename, the owner chose:
- **No folder guard in code** ("No one else uses this yet"). Instead, the live checklist checks `/posse status` and `/posse check` with players kept out.
- **No reading of old `mayor:` book keys** ("Get rid of mayor yes"). No server ran 0.10.0, so no book loses its author.

## 2026-11-25: New kids and the lobby

- **Fix it in Posse (owner, D297, "Fix it in Posse (Recommended)"):** with home worlds on, a first-ever join landed in the kids' fallback world instead of the lobby, because Posse moved the kid before WelcomeWagon or Multiverse placed them. A first-ever join is now checked 20 ticks after joining; a returning player is still checked at once. The kid is never left in a world they aren't allowed in: the check still moves or, if it can't, disconnects. Released as 0.11.1.

## 2026-11-27: Names that reach past circles (K832)

- **Every line or suggestion naming a player follows reach (K832).** A bot run on a copy of the second server found three ways a name crossed between kids and adults who share no circle: death lines went to everyone, Tab after `/msg` and the other message commands offered every online name, and a new player disconnected at join was named to everyone. Posse now treats each like chat: a viewer gets the line or the name only if Posse says they may reach that player. The console and log keep every line. When Posse can't decide (rules paused, or a player it can't read), only the player themself and players with `posse.bypass` get it. Released as 0.11.2; no config key changed.
- Choices made in the build: death and advancement lines follow reach whatever `presence` says, because they can name a kid on any server with circles. A death line that names a killer needs both players in reach. Paper sends one death message to everyone or no one, so Posse takes it off the event and sends it itself, and puts it on the death screen of the player who died. Posse reads the line last (MONITOR), so a line another plugin removed is never brought back. Team death message visibility and the `show_death_messages` game rule still apply.
- Tab is closed in two places. Paper's `AsyncPlayerSendSuggestionsEvent` filters every list the server sends, for any command and plugin. A real game answers vanilla player arguments from its own list of known players, without asking the server, so with `presence: reach` a player out of sight in another world is hidden from the viewer (`hideEntity`), which takes them out of that list. Players in the same world stay visible and only leave the player list, so nobody turns invisible beside you.
- With `presence: reach`, `/list` in any namespaced form answers like `/circles`, and the server list sample is empty with the count kept. A returning player who must be moved by home worlds is held like a new kid until the move is done, so a failed move and the disconnect name them to nobody.
- Not covered by Posse: a plugin that broadcasts its own line about a player. The leak found at join on the second server was EssentialsX's new-player welcome (`newbies.announce-format`), sent by EssentialsX itself. Turning it off there is a server config change, which waits for the owner's go.
