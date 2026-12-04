# Test audit

Kept by this repo's owning session (Minecraft: Plugins Lead), per `~/Code/CLAUDE.md`, "Test self-audits". Newest first.


## 2026-12-04: mayBeIn for other plugins (0.13.0, K907)

One new promise, which fails closed. The 290 unit tests pass.

| Fail-closed promise | Covered by |
| --- | --- |
| `mayBeIn` follows home worlds: a kid's listed worlds only, unlimited is yes, no circle uses `no-circle`, a circle with no entry counts as no circle, no `no-circle` entry means the lobby only | `rules.MayBeInTest` (four tests); BlueMapAuth's bot test, where a kid with the End's permission gets no End map |
| Home worlds off or no circles is yes; `posse.bypass` alone doesn't lift a limit | `rules.MayBeInTest.homeWorldsOffOrNoCirclesMeansNoLimitFromPosse`, `bypassDoesNotLiftHomeWorlds` |
| Paused or disabled is no, and so are missing rules, a missing world or permissions, and an error | `MayBeInTest` (plugin answer, three tests), `rules.MayBeInTest.aMissingWorldOrPermissionCheckOrAFailureIsANo`; BlueMapAuth's bot test with Posse paused on a broken config |

Gaps skipped: no Posse bot test calls the method directly, because BlueMapAuth's bot test calls it through the real plugin (passed on 26.3, 26.2 and 26.1.2). Posse's `suite.js` passed on 26.3 (87/87); the other suites weren't rerun, since chat, presence and home worlds didn't change.

## 2026-12-02: circlesSetUp for other plugins (0.12.0, K998)

One new promise, which fails closed. The 280 unit tests pass.

| Fail-closed promise | Covered by |
| --- | --- |
| `circlesSetUp()` is true only with Posse running and at least one circle | `CirclesSetUpTest.withCirclesAndPosseRunningTheAnswerIsYes` |
| It's false with no circles | `CirclesSetUpTest.withNoCirclesTheAnswerIsNo`; BlueMapMini's live `posse` test, which reloads Posse with `circles: []` and sees no dots and refused shares |
| It's false while paused, even with circles, and when disabled | `whilePausedTheAnswerIsNoEvenWithCircles`, `whenDisabledTheAnswerIsNo`; BlueMapMini's live paused-Posse section |
| A missing rule set or an error while asking is a no | `noRulesOrAFailureWhileAskingIsANo` |

Gaps skipped: no Posse bot test calls the method directly, because BlueMapMini's live test calls it through the real services manager on all three versions. Posse's own `suite.js` passed on 26.1.2, 26.2 and 26.3 (87/87, sign, anvil and graves skipped; 26.3 rerun on 2026-12-03 after the first run was stopped for disk space); the other Posse suites aren't, since chat, presence and home worlds didn't change.

## 2026-11-30: home worlds and a paused start fail closed (0.11.3)

All rows are fail-closed checks. The 268 unit tests pass. The bot suites ran on 26.1.2, 26.2 and 26.3. All pass on 26.1.2 and 26.2. On 26.3 build 272 no leave line is logged, with this version or the released 0.11.2, so one `suite.js` check and three `presence-messages.js` checks fail there, and checks that expect no leave line prove nothing on that build.

| Fail-closed promise | Covered by |
| --- | --- |
| Every circle has its own setting (owner, 2026-11-30): a circle with no entry adds and lifts nothing, so a new circle can't free a kid; only unlisted circles means the no-circle rule, or the lobby, or a disconnect; unlimited beats limited; listed circles add up. This replaces the 0.9.0 row that said a circle with no entry is never moved | unit `HomeWorldsCirclesTest` (9 of its 10 fail on the rules before this change), `HomeWorldsTest`, `PendingTest`; bot `home-worlds.js`, "One entry for each circle" |
| Every invalid entry (both keys, `unlimited` not exactly true, neither key, empty or unreadable `worlds`, a bare name, a circle written twice) adds nothing and is named; a section with only such entries stays on; `no-circle` can't be unlimited | unit `HomeWorldsCirclesTest` (every form); bot checks four of the forms and the only-unusable section. The circle written twice and the unlimited `no-circle` have no bot check |
| Startup and reload name each circle with no entry, and `/posse status` and `--json` show each circle's setting | unit `HomeWorldsCirclesTest`, `HomeWorldsStatusTest`; bot (reload warning, status line, `--json`). No bot check reads the warning at startup |
| D368: outside their worlds, a player goes to the lobby or is disconnected. No other allowed world stands in, loaded or not; with several circles any of their lists may allow the lobby; the same for no circle with the no-circle list | unit `HomeWorldsTest`; bot `home-worlds.js`, rejoin, respawn, safety net and first join |
| Lobby not set, not loaded or not in the group's worlds disconnects, each with its own reason; the main world only as that named, allowed lobby | unit `HomeWorldsTest`, `HomeWorldsListenerTest`; bot `home-worlds.js`, "Lobby" |
| `lobby-world` and `no-circle.worlds`: default empty, wrong types and an empty or missing list are errors; no lobby, or a lobby missing from a list, warns; an old `fallback` loads with a warning, is never a destination and hides that entry's message | unit `SettingsLoaderTest` |
| Join: pending at once, nothing told, no join line, kicked on the next tick | unit `HomeWorldsListenerTest`; bot "(rejoin)" and "already standing in the main world" |
| World change: pending before the event is over, then moved or kicked; unreadable permissions kick | unit `HomeWorldsListenerTest`; bot "The check after a world change" with `/mt force` and `/mt window` (the move and what others see and hear; unreadable permissions are unit only) |
| Teleport, portal and ride into a forbidden world are refused, including stacked riders; refused when it can't be decided or there's no destination world; checked at HIGHEST; paused lets only bypass teleport | unit with stand-in events; bot `home-worlds.js`, "Teleports into a world the player may not be in are refused", first-spawn placement, and a real nether portal with a boat, a minecart, a horse and a thrown pearl. No bot check for stacked riders or a check that can't be decided |
| A pending or held player isn't seen, sees no player, and can't move or act; every way out restores it | unit `HomeWorldsListenerTest`, `EvictionTest`, `PresenceTest`; bot (body, nametag, Tab, commands, chat, private messages, teleport). Walking and damage have no bot check, because bots send no movement and the helper cancels damage |
| A refusal another plugin takes back, or a destination it changes, is refused again | unit; bot "A refusal another plugin takes back" |
| A removed LuckPerms group leaves the no-circle rule from the next teleport, reload or join; Posse doesn't watch for the change itself | bot "Removing a LuckPerms group" |
| Only an account its circles allow gets into a children's world; `posse.bypass` alone opens none | bot "Who gets into a children's world" |
| A reload or start applies to people online: pending and off the list before any move, allowed players left alone, first-join waits kept, one unreadable player doesn't stop the rest | unit `HomeWorldsListenerTest` (the re-check); the calls from `reload()` and `start()` have no unit test; bot "A reload that tightens the rules" and "(reload)" cover `reload`, nothing covers `start` with players online |
| A move that reports success but lands somewhere forbidden disconnects | unit only |
| Respawn: pending, kicked on the next tick; the respawn points back at an allowed death world, and is left alone when there is none | unit; bot "(respawn)" (disconnect only) |
| A lobby that is really unloaded disconnects, and the player is not saved in another world | bot "A lobby that really is unloaded" |
| An old `fallback` line on a running server warns, and the player goes to the lobby | unit `SettingsLoaderTest`; bot "Lobby" |
| A teleport that returns false or ends in an error, or a world gone by teleport time, disconnects | unit; bot "Failed delayed move" (false only) |
| The warning says why, names the lobby at most and no player; `posse status` warns beforehand | unit `HomeWorldsListenerTest`; bot |
| A cancelled kick: tried again until the player has gone, warned once, no second round, an old retry does nothing after a rejoin; the held player's events are cancelled and no leave line goes out | unit `EvictionTest` (every handler's presence and priority; movement and teleport driven) and `HomeWorldsListenerTest`; bot `home-worlds.js`, "A disconnect another plugin cancels" (stays connected, chat and `/msg` reach nobody, teleport refused, gone once allowed) |
| Paused at startup: refused without `posse.bypass` (operators and `posse.admin` too), a permission check that throws refuses, another plugin's refusal is kept, the log is once a minute and names nobody | unit `PausedLoginGateTest`; bot `home-worlds.js` "Paused at startup", `suite.js` "Config: broken at startup", `reach-leaks.js` paused part |
| A login another plugin allowed again is caught at join: held at once, join line dropped, disconnected, retried if cancelled | unit `PausedLoginGateTest`; bot `home-worlds.js`, "Paused at startup" with `/mt allowlogin` |
| The login check runs at HIGHEST, the hold at LOWEST and the silence at HIGHEST | unit `theChecksHaveTheLastWordAndTheHoldComesFirst` |
| The guard goes in before anything that can fail; nothing escapes; a later failure leaves joins paused; a guard failure shuts the server down | unit `StartupTest` |
| Bypass can join while paused; after a fix and reload everyone can | unit; bot |
| `inSharedCircle`: same world doesn't count, shared circle and bypass do, no circles means true, a pending player is false while circles are in use | unit `ReachTest` |

A kick that takes a moment to go through isn't reported as a cancelled one: unit `EvictionTest.aKickThatTakesAMomentIsNotReportedAsCancelled`, which failed before the fix. `reach-leaks.js` found it on a real server.

The server runs showed that Paper calls the login checks on all three versions, that LuckPerms answers `posse.bypass` that early, and that a held player's chat, commands, private messages and teleports are stopped. They showed that these kicks send no join or leave line on 26.1.2 and 26.2. On 26.3 build 272 that is unproven, because the server logged no leave line at all. Still unchecked: walking and damage while held, and where Paper saves a player kicked while respawning. Bots on 26.3 can't use blocks, so block use by a held player rests on the unit test of the handler list.

Gaps skipped: `PossePlugin`'s own wiring (registering the check, the paused flag, the service's null and error answers) has no unit test, because it needs a running server. The bot suite makes startup fail with a stand-in BlueMapMini and checks the closed door. Most of `Eviction`'s cancel handlers are covered by the handler list and priority test and not driven one by one; they share one method.

## 2026-11-27: names that reach past circles (0.11.2, K832)

| Promise | Covered by |
| --- | --- |
| A death line reaches only players who may reach the dead player (refused pair, allowed pair, bypass), and the console keeps it | unit `AnnouncementsTest`; bot `reach-leaks.js`, "Death lines follow reach" (fails on 0.11.1) |
| A death line naming a killer needs both in reach | unit `AnnouncementsTest.aLineThatNamesAKillerNeedsBothToBeInReach` |
| An advancement line follows the same rule | unit; bot, "Advancement lines follow reach" (fails on 0.11.1) |
| Paused or unreadable: only the player and bypass get the line | unit `pausedRulesReachOnlyThePlayerAndBypass`, `aViewerPosseCannotWorkOutGetsNothing`, `aLinePosseCannotWorkOutStillReachesThePlayerAndBypassOnly`; bot, paused part |
| Tab offers only names in reach, for vanilla, namespaced and plugin commands, any letter case or quoting; bypass gets everyone | unit `NameSuggestionsTest`; bot, "Tab offers only names in reach" over seven commands (fails on 0.11.1) |
| Paused or unreadable: Tab offers only the asker, unless bypass | unit; bot, paused part |
| With `presence: reach`, a player's game is told of nobody out of sight in another world; same-world players stay visible and unlisted; circle changes follow within seconds | unit `PresenceTest.aPlayerOutOfSightIsKeptFromTheGame...`; bot, "A player's game is told nothing" (fails on 0.11.1) |
| `/list` in any form answers like `/circles`, bypass gets the full list; the server list sample is empty | unit `CommandRulesTest.thePlayerListCommandIsRecognizedInEveryForm`; bot, "/list follows reach" and "The server list" (fail on 0.11.1) |
| A returning player moved on join is announced after the move; a failed move names them to nobody | bot, "A returning player" and "A player disconnected while joining" (the second fails on 0.11.1) |
| With no circles nothing is filtered | unit `withNoCircles...` in both new tests; bot control part |
| The dead player's own death screen keeps its cause line | bot, "the kid's own death screen still says how they died" |
| A death line another plugin removed stays removed (Posse reads it at MONITOR) | a throwaway copy of the main server, where a plugin removes it in the hubs: same counts on 0.11.1 and 0.11.2 (no bot test here, since it needs that plugin) |

Gaps: a bot has no Tab menu of its own, so what a real game offers by itself is read from the players the bot's game was told about, not from a real client. A pet's death line and lines that plugins broadcast themselves (EssentialsX's new-player welcome) aren't Posse's to filter, and are listed as limits. The death line with a player killer is unit-tested only; no bot kills another. Sleep messages carry counts, never names, so they need no test.

## 2026-11-25: first join and old nodes (0.11.1, D297)

| Promise | Covered by |
| --- | --- |
| A first join is checked after a delay, a returning player at once | unit `HomeWorldsTest.aFirstJoinWaits...` |
| A new kid placed in an allowed world stays and hears nothing; one placed elsewhere is moved | unit; bot `home-worlds.js`, "First join" (fails if the delay is removed) |
| Old `mayor.circle.*` and `mayor.bypass` grant nothing | unit `OldNodesTest`; bot, a player with only old nodes is moved as no-circle and `/posse check` says they can't reach |
| No old plugin name in shipped text | unit `ShippedTextTest` |

| A pending new kid reaches nobody: no chat, no private message either way, no tab entry, no join line; all arrive after the check, for where they are | unit `PendingTest`; bot `home-worlds.js`, "Pending first join" (nine checks fail if pending is removed) |
| A new kid left in the main world with no placement ends in the fallback | bot, G1 |
| A player with no home-worlds entry has no pending state | unit `PendingTest.homeWorldsOnlyWaitsForPlayersItCanMove` |
| A failed delayed move disconnects, and nobody hears H1 join or leave | bot, H1 (the helper cancels the teleport) |

Gaps: the stand-in first-spawn is a helper plugin, not a real WelcomeWagon or Multiverse. Not tested: a player who quits and rejoins inside the 20 ticks (the task looks the player up by ID, but no bot does this), and the pending state across a `/posse reload`.

## 2026-11-25: book authors (0.10.0, D291, after a feature)

| Promise | Covered by |
| --- | --- |
| The author and a same-circle player see the name; a player with no shared circle doesn't, even in the same world | unit `BookAuthorsTest`; bot `book-authors.js` (written, not run) |
| The visitor in both circles sees both sides | unit; bot |
| Bypass on either side counts, as in chat | unit |
| Fails closed: an unseen real player is hidden, paused means author only, nobody holding it means hidden | unit `anAuthorMayerNeverSawIsHidden...`, `whilePausedOnlyTheAuthorSeesTheName`, `nobodyHoldingItMeansHidden` |
| A name that is no player, the setting off and no circles show everything | unit |
| A title holding the name is masked, the rest untouched | unit `aTitleHoldingTheNameShowsStarsInstead` |
| A quest-journal-style book behaves the same | bot (written, not run) |
| Nothing is lost: the true author returns when a circle is granted | bot (written, not run); the swap code keeps it in the item's data |
| Chest view follows the viewer | bot (written, not run) |
| Config: default on, off, custom word, a typo is an error | unit `SettingsLoaderTest` |

Gaps: the bot test could not run because the disk was under 40 GB free, so every item-swap path is untested on a server. Not driven by bots at all: item frames, lecterns, hoppers, death drops and the one-tick view after a click. The item swap itself has no unit test, since it needs a running server. Run `POSSE_SUITE=book-authors.js POSSE_PORT=25733 test/live/run.sh <version>` on 26.1.2, 26.2 and 26.3 before release.

## 2026-11-25: home worlds (0.9.0, after a feature)

| Promise | Covered by |
| --- | --- |
| A kid in a kids' world stays; in the adults' world, the station or the main world, they're moved to the fallback | unit `HomeWorldsTest`; live, rejoin of K1 and K2 |
| The visitor in both circles and an adult are never moved | unit; live, rejoin and a teleport into the kids' world |
| A player with no circle waits in the station and is sent back | unit; live, rejoin, respawn and a teleport |
| Respawn is checked at the respawn point | unit `theRespawnPointIsCheckedNotTheCurrentWorld`; live, four players die and respawn |
| A teleport that slips past is undone after the world change | live, a kid teleported to the adults' world |
| Fails closed: a missing fallback lands the player in the main world and says so | unit `aMissingFallbackFailsClosedToTheMainWorld`; live, status text and `--json`, the log warning |
| Only the moved player is told | live, the other players' chat shows none of the lines |
| Off unless configured | unit `offMovesNobody`, `homeWorldsAreOffByDefault`; live, section removed and nobody moves |
| A bad section is an error, so nothing half-applies | unit `homeWorldsMistakesAreErrorsSoNothingHalfAppliesToKids` (seven mistakes) |

Gaps skipped: the first tick between joining and the move (a teleport inside the join event can't be watched by a bot). Not covered and said so: home worlds while chat is paused for an unreadable config; Multiverse and Essentials were not installed in the live run, so the real interplay with them is untested.

## 2026-11-24: presence (0.8.0, after a feature)

| Promise | Covered by |
| --- | --- |
| With `presence: reach`, players see each other in the player list only if they can chat | unit `PresenceTest` (circle-only station, shared circle, no circle, ordinary world, bypass); live, every pair of 8 bots against the suite's own model of reach |
| Join and leave messages go only to players who could chat with them | live, N2 leaves and rejoins and exactly the expected players see each message |
| Circle changes apply within seconds, no relog | live, a circle granted and removed with LuckPerms |
| The default changes nothing | unit `presenceEveryoneShowsEveryone`, `presenceDefaultsToEveryone`; live, switching back to `everyone` lists everyone again |
| Fails closed: paused rules show nobody | unit `pausedRulesShowNobodyButYourself`; live, nobody listed while paused at startup |
| A typo is an error; `reach` with no circles warns | unit `presenceWithATypoIsAnError`, `presenceReachWithoutCirclesWarns` |

Gaps skipped: death and advancement messages and nametags are out of scope and say so in the README. The two-second refresh timer is a scheduler call, covered by the live circle-change check.

## 2026-11-10: the --json console

What's new: every `/posse` command takes `--json <id>` (Signalbox format 1), and there's `/posse describe`. Since the first audit, only CI changes had landed, so this covers the console alone.

| Promise | Covered by |
| --- | --- |
| One answer line per request, including unknown subcommands, missing or extra arguments and bad player names | unit `ConsoleTest.everyBadRequestStillGetsExactlyOneAnswer`; live "an unknown subcommand still gets one answer" |
| `describe` lists every command, format 1 | unit `describeListsEveryCommandWithFormatOne`; live |
| `check` gives both players with UUIDs, `reaches` and a stable reason code; someone who can't chat where they are reaches nobody | unit `checkGivesBothPlayersWithUuidsAndAStableReasonCode`, `someoneWhoCantSpeakThereReachesNobodyEvenInACircle`; live |
| While chat is paused, `check` refuses rather than guess | unit `whilePausedCheckRefusesInsteadOfGuessing` |
| An offline player is said plainly | unit `anOfflinePlayerIsSaidPlainly`; live |
| `status` and `reload` report circles, filter, problems and whether a reload applied | unit; live `status` |
| A player without `posse.admin` gets nothing, `--json` or not | live "a player without posse.admin gets no answer line" |
| Without `--json`, the commands read as before | the existing live checks (`check explains a shared circle`, the reload checks), unchanged |

Live suite: 67/67 on Paper 26.3 (2 skipped, as before). The test bots' two-letter names aren't valid Minecraft names, so the `--json` checks name them by UUID, which the format allows.

**Skipped:** tab completion for the new single argument. It's convenience; Brigadier draws it.

## 2026-11-09: first full audit (at 0.2.0)

Each promise in the README, and the test that holds it to it. "Live" is `test/live/suite.js` on throwaway Paper 26.2 and 26.3 with bots and LuckPerms; "unit" is `src/test`.

| Promise | Covered by |
| --- | --- |
| No circles: nothing changes | unit `noCirclesMeansVanilla`, `noConfigIsVanillaChat`; live "No circles: vanilla chat", "starts with no config as vanilla chat" |
| Same world group reaches, unless circle-only; shared circle reaches anywhere | unit `sameWorldGroupReaches`, `sharedCircleReachesAcrossWorlds`, `circleOnlyWorld`, `worldGroups`, `reachIsSymmetric`; live reach matrix, every pair |
| No circle in a circle-only world: can't chat, message or write, and is told why | live "N2 (hall, no circle) is told…", book edits, `/circles` explanation; signs need a real client (skipped) |
| Private messages out of reach aren't sent; told who instead; selectors refused | live private-message matrix (every command), "/msg with a selector is refused" |
| `/r` re-checked on reply | unit `replies`; live "Replies" |
| `/me` and `/teammsg` off while circles are in use; bypass keeps them | unit `broadcastCommandsOffWhileCirclesAreOn`; live "Blocked and broadcast commands" |
| BlueMapMini shares follow chat | live share section, with a stand-in BlueMapMini firing the share event; BlueMapMini's own guard keeps sharing off with a Posse older than 0.5.0 |
| Blocked commands in every form, own message | unit `blockedCommandsInEveryForm`; live |
| Filter: whole words, disguises, allow list; Scunthorpe passes | unit `wholeWordsOnly`, `seesThroughDisguises`, `allowListWins`, `phrases`, `defaultList*`; live |
| **Blocked text is never logged or stored** | **new** live "filtered words never reach the server log" (chat and `/msg`) |
| Filter bypass, granted and removed without a relog; others still filtered | unit `filterBypass*`; live |
| `posse.bypass` and `.filter.bypass` off for everyone, ops included | unit `bypassesAreOffForEveryoneOpsIncluded` |
| Nobody-heard notes: all before any repeat, cooldown | unit `everyNoteBeforeAnyRepeatAndNeverTwiceInARow`, `cooldown`, `emptyIsQuiet`; live |
| Permission changes take effect without a relog | live "Circles granted and removed with LuckPerms, no relog" |
| Broken config at startup pauses chat and messages; console says why | unit `pausedBlocksMessagesButNotOtherCommands`; live |
| **Admins are told about a broken config when they join** | **new** live "an admin joining is told…", and "a player who isn't an admin isn't" |
| A broken reload keeps the working rules | unit `brokenYamlIsAnErrorWithNoSettings`; live |
| `/circles`, names only with permission | live `/circles` section |
| `/posse check` explains | live |
| 20 players chatting at once stay quick | live "Load" (TPS, 95th percentile under 500 ms) |

**Gaps added this audit:** the two in bold. Both passed on 26.2 and 26.3 (61/61, 2 real-client skips).

**Skipped, with reasons:**
- Sign text and anvil renames: bots can't place and edit signs or use an anvil. They're on the real-client list.
- `ReachService` "safe from any thread": it reads the rules from one snapshot that a reload swaps in whole (a `volatile` field with `final` contents), plus the two players' own permissions and world, the same reads async chat already makes. A dedicated concurrency test would be overkill; the live load test exercises the same path from the async chat thread with 20 bots.


## 2026-11-16: masking for kids (0.6.0, D233, D235)

- **Covered:** `WordFilter.mask` (only blocked words change, phrases masked whole, the allow list, spacing kept, the mask length gives nothing away, nothing blocked gives the same text), the setting off by default and read from `filter.yml`, private messages adult to kid masked and adult to adult as written, kids still stopped. Live on 26.3: chat masked for a player without the bypass and as written for one with it, private messages both ways, clean text unchanged, a kid's own word still stopped, an adult's book saved masked (read back from the server).
- **Skipped:** signs and anvil renames, for the same reason as before (bots can't). Item names and signs share the masking code with books. Live 26.2 wasn't rerun; the change uses no version-specific API.

## 2026-11-24: join and leave lines under `presence: reach` (K682)

A rehearsal bot run on another server saw no join or leave line at all, controls included, and asked whether Posse drops them or the bots can't see them.

- **Result:** Posse delivers them. On throwaway Paper 26.1.2, 26.2 and 26.3, with vanilla join messages on, every control (same circle, and everyone under `presence: everyone`) received the line, and the cross-circle case didn't. Each check reads mineflayer's text events and the raw chat packets, and the two agree. The console logged every line. So the missing lines in that run were the harness or that server's setup, not Posse. Nothing was changed in Posse's behavior.
- **Covered, added:** `PresenceMessagesTest` (same circle receives; other circle doesn't; the visitor in both circles is seen by everyone and sees everyone; the console always gets the line, even with nobody to send it to; the joiner isn't sent their own line; a null message, as with Essentials' custom join message set to none, sends nothing anywhere; `presence: everyone`; paused rules go to the console only). The listener now calls the same `PresenceMessages.deliver` the test runs. Live `presence-messages.js`: six made-up players (two kids, two adults, one in both circles, one with no circle) join and leave in turn in a circle-only default world, first under `presence: everyone` as a control, then `reach`.
- **Skipped:** a plugin that sets a join message after Posse at MONITOR priority, since Posse can't see it and no setting could help. Bots on the 26.x native protocol, since the suite uses 1.21.11 through ViaVersion and ViaBackwards.
- **Known limit:** the joiner's own join line isn't sent to them, which vanilla would do. It can't leak anything; noted in case a client expects it.

