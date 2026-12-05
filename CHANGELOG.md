# Changelog

All notable changes to ProVouchers are documented here. This project follows
[Semantic Versioning](https://semver.org). Releases before 0.5.0 are listed on the
[GitHub releases](https://github.com/alazso/provouchers/releases) page.

## [Unreleased]

### Changed
- An error the plugin catches and recovers from is now included in the error reports it
  submits, which previously carried only an error that reached the server itself. This
  covers the anti-dupe check, cooldown storage, use and code reservation, a reward that
  failed, a shutdown step that failed, and an integration that is installed but
  incompatible. `metrics.enabled: false` still submits nothing at all.
- Updated the SQLite driver to 3.54.1.0.
- Updated the PostgreSQL driver to 42.7.15.
- Updated the MariaDB driver to 4.0.0. With `storage.ssl-mode: verify-full` and an IP
  address as `storage.host`, the certificate must now list that address among its subject
  alternative names; one that holds it only as its common name is refused.
- Updated FastStats to 0.33.0. With `submitMetrics=false` in
  `plugins/faststats/config.properties`, an error report now also carries the server details
  and ProVouchers' chart values; add `submitAdditionalMetrics=false` to leave the chart values
  out, or `submitErrors=false` to send no error reports.
- A step that fails while ProVouchers shuts down is now logged as `Failed to <step> during
  shutdown` at warning level with its stack trace, instead of a red one-line message.
- ProVouchers now stays disabled, and logs why, when `config.yml` cannot be loaded at
  startup, for example because it is not valid YAML. It used to start with every setting at
  its default, which turned on metrics that were switched off and, on a MySQL, MariaDB or
  PostgreSQL server, used the local SQLite database `data.db` instead, so use counts,
  cooldowns, Stash contents and the anti-dupe record came from a database that was empty
  or out of date, and single-use codes and duplicated vouchers could be redeemed again.
- ProVouchers now also stays disabled, and logs why, when `storage.backend` in `config.yml`
  is not one of `sqlite`, `mysql`, `mariadb` or `postgres`, such as a misspelled `mysql`. It
  used to log a warning and use the local SQLite database `data.db` instead. A server that
  ran this way has what it recorded in that time (use counts, cooldowns, Stash contents and
  the anti-dupe record) in `data.db`, so `storage.backend: sqlite` keeps using it. Anything
  recorded before then stays in the database the server used before.
- With `storage.ssl-mode` set to `disable` or `prefer`, MySQL and MariaDB connections now
  allow public key retrieval, so a MySQL 8 login with `caching_sha2_password` works without
  TLS.
- A code's `has-argument` now takes effect; it was read but ignored, so every code took any
  argument typed after it. A code with `has-argument: true` now needs an argument
  (`code.argument-required`) and any other code refuses one (`code.argument-not-accepted`),
  both before a use is counted. `/voucher reload` notes a code file whose rewards or webhook
  payload templates use `%arg%` without `has-argument: true`; add it to keep taking the
  argument. Language files already in the plugin's `lang` folder are not updated, so they
  show the three new code messages in English.
- A Stash menu now ignores clicks on its cards and on Claim all while a claim started from it
  runs, until the menu refreshes. Every click used to start a claim, so a second click on a
  card answered that the reward was no longer available, and repeated Claim all clicks ran
  side by side.

### Fixed
- `/voucher reload <id>` of a code file whose `code:` changed left the old code redeemable
  until the next full reload. The old code is now dropped, and so is the code of a code file
  that was deleted. The id now also matches a file name written in another case.
- A line under `rewards:` written without quotes, such as `- heal: full`, is read by YAML
  as a mapping and was skipped without a word, so the voucher or code loaded without that
  reward. It now fails the file at `/voucher reload` with the fix to make, as the same
  mistake under `random-rewards:` already did, where the message now names the line too.
  A `rewards:` that is not a list fails the same way.
- When a use-count change failed part way and the database then failed to roll it back,
  the part already written could still be committed, leaving a player's count and the
  overall count out of step. The connection is now closed and dropped from the pool
  instead, so nothing of the change is kept. A database upgrade step that fails at startup
  is handled the same way, though MySQL and MariaDB keep any table change the step already
  made, as they commit those as they run.
- A voucher `cooldown` longer than about 292 million years, such as `9223372036854775807`
  written to mean forever, now lasts as long as the server clock can count, instead of
  ending at once or after an unrelated shorter time.
- At shutdown, a give, redeem give-back or stash claim that had not finished is still
  settled when another one before it fails with a Java `Error`, such as a missing class.
  Each failure is logged on its own and included in the error reports.
- A voucher can no longer be used on a mob, armor stand or other entity, where the game
  could spend it with no reward: a voucher made from a name tag named the target, one made
  from a lead, saddle, dye or breeding food was used up the same way, and an armor stand
  could take any voucher. `redeem.block-entity-use` controls this and is on by default.
  While a voucher is held it also stops trading, mounting and clicking a non-player NPC, so
  turn it off if your server relies on those. Item frames stay blocked either way, and other
  players are never affected.
- Stopping or restarting the server no longer waits on a stalled connection to the metrics
  service: the final metrics send now gets at most 5 seconds.
- Stopping or restarting the server waits at most 5 seconds for a `discord` reward's webhook
  post that is still in flight. A post cut off this way is logged as failed.
- Saving `config.yml` from the ComfiConf web editor no longer folds a long text in the file
  onto several lines, and keeps the byte order mark of a file that starts with one.
- Resetting a voucher's or code's use counts with `/voucher resetuses` while two redeems of
  it are starting no longer makes one of them fail with a database error on MySQL, MariaDB
  or PostgreSQL.
- On PostgreSQL, `/voucher resetuses <id>` no longer lets a redeem that overlaps it drop out
  of the overall use count. A redeem by a player with no recorded uses of that voucher or
  code, such as a first redeem or the first since their count was last reset, could keep its
  use in that player's count only, so `max-uses` allowed more redemptions than configured.
  A count that already fell behind is corrected by the next `/voucher resetuses <id>`, which
  resets every count of it to zero.
- A code longer than 64 characters is now reported as a load error for its file. On
  MySQL, MariaDB and PostgreSQL such a code loaded, but every redeem of it failed with a
  database error; a SQLite server that uses one needs to shorten it.
- A voucher or code file that is not valid YAML is now reported at startup and by
  `/voucher reload` as one line, `<file> is not valid YAML: <problem>`, with the line and
  column where YAML gives them, and is not loaded. A broken code file used to load as a
  working code with no rewards, so a player who redeemed it used up their redemption and
  got nothing, and `/voucher reload <id>` replaced a working code with it while reporting
  success. A broken voucher file was reported as missing its `item` section.
- The warning `/voucher reload` logs for an unreadable `config.yml` now fits on one line
  and names the problem, with its line and column where YAML gives them.
- Files in `vouchers/`, `codes/` and `lang/` whose name starts with a dot, such as the
  `._name.yml` files macOS writes beside copied files, are no longer loaded. Such a file
  used to show up as an extra code with no rewards, or as an error on every reload. Files
  now load sorted by name, with every uppercase letter before every lowercase one, so when
  two files define the same voucher id or code, the file whose name sorts last wins on
  every server (`a.yml` wins over `B.yml`). A file you named with a leading dot on purpose
  needs renaming.
- On servers whose system language is Turkish or Azerbaijani, the `region` condition now
  matches WorldGuard regions with an uppercase I in their name, which it used to deny, and
  reward warnings spell the reward type with a plain i (`item`, not `ıtem`).
- `/voucher help` now shows a description for `/voucher stashgive`, where it used to show
  `missing:command.help.descriptions.stashgive`. Language files already in the plugin's
  `lang` folder are not updated, so they show it in English.
- A code's argument is no longer read as one of ProVouchers' own placeholders: one that
  holds `%random:9-9:k%` stays that text, so a player can no longer choose the value of a
  named random roll used by another reward line, and one that holds `{arg}` is no longer
  expanded again. A whole-number argument can still set a random's bounds, as in
  `%random:1-%arg%%`.
- A `%random:min-max%` whose range holds more whole numbers than a 64-bit number can count,
  such as `%random:-9223372036854775808-100%`, now fails that reward with a message instead
  of rolling a value outside its bounds or failing with a division by zero.
- The argument typed after a code in `/voucher redeem`, and the one given to `/voucher
  stashgive`, now shows as typed in `message`, `broadcast`, `title` and `actionbar` rewards:
  MiniMessage tags such as colours and click links, PlaceholderAPI placeholders and
  MiniPlaceholders tags in it are no longer resolved, and a `|` in it no longer starts a
  title's subtitle. Inside a tag's arguments, such as the command of a `<click>`, it is
  inserted as written, and `/voucher redeem` lets only one word reach there.
- When a reward of a code inserts `%arg%` into a command, an item, an amount, a key, a
  Discord post or the arguments of a MiniMessage tag such as `<click:run_command:...>`,
  `/voucher redeem` now refuses an argument that is not one word of `A-Z`, `a-z`, `0-9` and
  `_ . : -` with the new `code.invalid-argument` message, before a use is counted. A player
  can no longer add words, a selector such as `@a` or a wildcard such as `*` to a command,
  or a mention to a Discord post.

### Added
- `heal` and `feed` rewards. `heal: full` restores all health, `heal: 6` adds 6 health
  points (3 hearts) and `heal: 50%` adds half the player's maximum health, never past the
  maximum; another plugin can cancel it, as it fires a regain-health event. `feed: full`
  fills food and saturation to 20 and clears exhaustion, and `feed: 6 4` adds 6 food and 4
  saturation points, up to 20 food and saturation no higher than food. Either can be
  written as just `heal` or `feed` to mean `full`, and the amounts accept placeholders such
  as `%random:2-8%`.
- An `effect` reward (aliases `potion-effect` and `potion`) that gives the player a potion
  effect: `effect: speed 2m 2` is Speed II for two minutes. The duration takes s, m, h or d,
  or `infinite`, and defaults to 30 seconds; the level counts from 1 and defaults to 1. The
  options `hide-particles`, `hide-icon` and `ambient` change how it shows. An instant effect
  such as `instant_health` is applied once. Giving an effect the player already has follows
  vanilla: the stronger or longer one stays, and durations do not add up. An unknown effect
  fails the file at `/voucher reload`, suggesting the current name for an old Bukkit one such
  as `INCREASE_DAMAGE`. The reward preview lists it as, for example, "Speed II (2m)".
- A `repair` reward (alias `fix`) that repairs damaged items. Targets are `held` (both
  hands, the default), `hand`, `offhand`, `armor` and `all`, combinable, followed by
  `full` (the default), a number of durability points or a percent of each item's maximum
  durability: `repair: armor 25%`. `repair` alone repairs both hands fully, so a player can
  hold the voucher in one hand and the tool in the other. Vouchers, unbreakable items and
  items whose durability ItemsAdder or Oraxen keep are left as they are.
- `/voucher preview <id>` opens one voucher's admin menu directly, with the id tab-completed
  from the loaded vouchers. Going back from that menu opens the full browser.
- Placeholders for scoreboards, tab lists, holograms and menus, registered with
  PlaceholderAPI (`%provouchers_cooldown_daily%`) and MiniPlaceholders
  (`<provouchers_cooldown:daily>`) when either is installed. `cooldown_<id>` shows the time
  left on the player's cooldown, such as `2h 14m`, or `Ready`, and `cooldown_seconds_<id>`
  the whole seconds left. `uses_<id>` and `uses_left_<id>` show the player's uses and what is
  left under `uses-per-player`, `total_<id>` and `total_left_<id>` the uses by all players
  and what is left under `max-uses`, and `stash` the cards waiting in the player's Stash.
  A left count reads `Unlimited` when the voucher has no such limit. A count is read again
  from storage in the background when it is asked for and its last read is 10 seconds old or
  more; until that read finishes, the last value read is shown. So a scoreboard that
  refreshes often lags a redeem by about 10 seconds, while a menu or hologram opened rarely
  can show an older count the first time. `uses` and `total` exist only for a voucher with a
  use limit, since only those uses are recorded.
  `Ready` and `Unlimited` are `placeholder.ready` and `placeholder.unlimited` in the
  language files. `placeholders.enabled: false` in `config.yml` registers none.
  `/voucher doctor` shows whether each one took the placeholders.
- A `teleport` reward (alias `tp`) that sends the player to coordinates,
  `teleport: world 100.5 64 -200.5`, optionally followed by a yaw and pitch, to a place named
  in the file's new `locations:` map, `teleport: @arena`, or to a world's spawn point,
  `teleport: spawn` or `teleport: spawn world_nether`. A world is named as Bukkit names it or
  by its key, such as `minecraft:the_nether`. In the teleport line, the world, the location
  name and each number may hold a placeholder such as `%arg%`, and each is replaced on its own,
  so a value with a space or an empty value fails the teleport; the `locations:` map takes no
  placeholders. The player moves on the tick after the redeem, after every other reward that
  acts at once and after `player-command:` lines; `command:`, `broadcast:`, `item: @name`,
  `group:` and `permission:` lines are not ordered against it. A player on a vehicle or in a
  bed is taken off it first. A redeem teleports at most once: a file whose rewards could
  teleport twice fails at `/voucher reload`, and opening several copies at once moves the
  player once. A world that is not loaded, a height outside the world and a teleport that is
  refused or cancelled are logged, and the voucher is used up all the same. A `warp:` line
  fails at load with a hint to run the warp plugin's command instead, such as
  `command: warp <name> %player%`.
- `storage.ssl-mode` in `config.yml` sets how the connection to a MySQL, MariaDB or
  PostgreSQL server is encrypted: `disable`, `prefer` (the default), `trust` or
  `verify-full`. `prefer` keeps what each driver did before: MySQL and PostgreSQL encrypt
  when the server offers TLS, without checking its certificate, and MariaDB connects
  unencrypted, since its driver has no such mode. `trust` always encrypts without checking
  the certificate, and `verify-full` also checks the certificate and the host name against
  Java's trust store, so `host` must be a name the certificate holds; MariaDB 11.4 and later
  can instead prove a certificate through the password, without a host name check. An
  unknown value keeps ProVouchers disabled and logs why, and so does a `storage.host` that is
  not a host name, an IPv4 address or an IPv6 address in brackets, or a `storage.database`
  other than up to 64 letters, digits, `_`, `$` and `-`, as Taffy requires, so connection
  options such as `provouchers?useSSL=false` cannot override the mode. The web editor refuses
  such values too. An existing `config.yml` does not get the key; add it to choose another
  mode. `/voucher doctor` shows the mode next to the backend.
- `/voucher gencodes <batch> <amount> [template]` makes up to 10,000 random codes into the
  new code file `codes/<batch>.yml` and loads it. The file copies the settings of the
  template, another code file, and the comments on its keys, and lists the codes under
  `codes:`. Each code has its own use count, so `max-uses` and `uses-per-player` apply to
  each code. Without a template the file is disabled, with one use per code and a reward to
  replace. Chat shows the first 10 codes, which copy on click, and
  `exports/<batch>-<time>.txt` holds every code, one per line, for a store or a giveaway.
  Neither file ever replaces one that exists. A code is 10 letters and digits without 0, O,
  1, I and L, none equal to a loaded code ignoring case; a `generate:` block in the template
  sets a `prefix` and a `length` of 8 or more. The permission is `provouchers.gencodes`.
- A code file can list many codes under `codes:` instead of one `code:`, each with the
  file's settings. `codes: []`, or `codes:` with nothing under it, lists none, which keeps
  the file as a template. A code that more than one file defines is reported at
  `/voucher reload`, naming the files and the one whose code is used. When that file stops
  listing it, the code of the file whose name sorts last among the others takes over.
- Voucher bundles: each `bundles/<id>.yml` file lists vouchers given together, one entry per
  line such as `welcome_crate` or `crate_key 3`, with an optional `display-name` and
  `enabled: false` to keep a bundle loaded but not givable. `/voucher bundle give <bundle>
  [amount] [player]`, `/voucher bundle giveall <bundle> [amount] [permission]` and `/voucher
  bundle stash <player> <bundle> [amount]` give or stash that many copies of the whole
  bundle, with the permissions of `give`, `giveall` and `stashgive`. A give puts the
  vouchers into the inventory in file order in one delivery; what does not fit follows
  `stash.overflow`, and a give that cannot reach the player goes to the Stash whole, or is
  logged when the Stash is disabled, as with `/voucher give`. These commands refuse a bundle
  whole when it lists a voucher that is not loaded, or would give more than 2304 of one
  voucher at once. `/voucher reload` names such a voucher, `/voucher list` and `/voucher
  doctor` count bundles, and a commented `bundles/example.yml` is saved when missing.
- The `voucher:` and `bundle:` rewards. `voucher: crate_key 3` gives copies of a voucher and
  `bundle: starter 2` gives copies of a voucher bundle, delivered as `/voucher give` and
  `/voucher bundle give` deliver them, so what does not fit follows `stash.overflow`. The id
  is looked up when the reward runs, and a placeholder such as `%arg%` must stay one word. A
  bundle reward gives each voucher it lists that is loaded and comes to at most 2304 at
  once, and logs the others. Neither is skipped when a stack is mass-opened.
- `auto-give.first-join` takes a bundle as `@` and its id, such as `@starter`, next to
  voucher ids. Like a `bundle:` reward, it gives each voucher the bundle lists that is
  loaded and logs the others.
- API: `VoucherService.bundleIds()`, `giveBundle(Player, String, int)` and
  `stashBundle(UUID, String, int)`. A bundle is given or stashed only when it can be given
  whole.
- A per-player limit on how fast redeems start: right-clicks on a voucher and the player's
  own `/voucher redeem`, counted together. `redeem.rate-limit` in `config.yml` allows `burst`
  redeems at once (10), then `per-second` more each second (10), each 1 to 100. Holding
  right-click sends about 5 a second, or 10 with a voucher in each hand, so the defaults only
  slow auto-clickers. A shift-right-click that opens a whole stack counts once, and the
  Confirm button of a two-step menu does not count again. A refused click does nothing and
  shows the new `redeem.too-fast` message in the action bar; a refused `/voucher redeem`
  shows it in chat. Commands run from the console or a command block, another player's
  `execute as`, and `command:` and `player-command:` reward lines are not limited. The limit
  is also on for an existing `config.yml`, which does not get the new keys; set
  `redeem.rate-limit.enabled` to `false` to turn it off. `/voucher reload` and the web editor
  apply a change at once, and the editor warns about a `per-second` below 5. Players with
  the new `provouchers.bypass.rate-limit` permission are not limited. Like every
  ProVouchers permission it defaults to op, so test the limit with a non-op account, and a
  rank granted `provouchers.bypass.*` or `provouchers.*` skips it too. Language files already
  in the plugin's `lang` folder are not updated, so they show the new message in English.
- A per-player limit on unknown codes sent with `/voucher redeem`. `redeem.code-guessing` in
  `config.yml` lets a player try `unknown-codes` unknown codes in a row (5, from 1 to 50),
  then one more each time `per` divided by that number passes (`per` is 10m and at most 1d,
  so one every 2m). While a player waits, `/voucher redeem` refuses every code, even a real
  one, with the new `code.too-many-unknown` message and the time left, and does not look
  the code up. Only a code that matches no loaded code counts; a disabled, expired, not yet
  active, used-up or otherwise refused code does not. The count is kept in memory on each
  server and cleared by a restart. When a player reaches the limit, the console logs one
  line and, while `redeem.code-guessing.notify-staff` is on, players with
  `provouchers.notify` get the new `staff.code-guessing` alert, at most once per `per` for
  each player. So `provouchers.notify` now receives this alert as well as the duplicate
  alert, and `anti-dupe.notify.enabled` does not silence it. Commands run from the console
  or a command block, another player's `execute as`, and `command:` and `player-command:`
  reward lines are not counted. The limit is also on for an existing `config.yml`; set
  `redeem.code-guessing.enabled` to `false` to turn it off, for example for an event with
  decoy codes. `/voucher reload` and the web editor apply a change at once, and the editor
  warns about fewer than 3 `unknown-codes` and a `per` over 1d. Players with the new
  `provouchers.bypass.code-guessing` permission are not counted. Like every ProVouchers
  permission it defaults to op, so test the limit with a non-op account, and a rank granted
  `provouchers.bypass.*` or `provouchers.*` skips it too. Language files already in the
  plugin's `lang` folder are not updated, so they show the new messages in English.

## [1.6.0] - 2026-10-28

### Changed
- Updated the database drivers: SQLite 3.53.4.0, MySQL 26.10.0, MariaDB 3.5.11 and
  PostgreSQL 42.7.14. Paper downloads these at startup, so an upgrade replaces them.
- Updated FastStats to 0.31.0. Its error tracking attributes an error to this plugin
  more accurately, so fewer reports from other plugins are filed against ProVouchers.

### Fixed
- `/voucher reload` no longer discards the settings in effect when `config.yml` cannot be
  read. A missing or malformed file left every live setting at its shipped default, which
  could turn duplicate removal back on and send Stash overflow back to dropping items, and
  the command still reported success. The reload now keeps the active settings and reports
  the file as an error; the console says which line it is.
- `/voucher doctor` reports what the server is actually running for the settings that need
  a restart. It read `metrics.enabled` and the `locale` settings from the saved file, so
  after a change to either it stated the opposite of what was in use, telling an owner that
  statistics were off while bStats and FastStats kept submitting. A saved change that is
  waiting for a restart is now marked as such.
- Resetting a voucher's or code's use counts while players redeem it no longer fails on
  MySQL, MariaDB or PostgreSQL. The database breaks such a deadlock by rolling one writer
  back, and that write is now restarted instead of reported as an error.
- `/voucher reload` now applies the anti-dupe and redeem settings, and the Stash menu
  title and height. They were read once at startup, so changing them did nothing until
  the server restarted, whatever the reload command reported.

### Added
- Optional ComfiConf support: edit the settings of `config.yml` in the ComfiConf
  web editor (https://docs.comficonf.com). Needs the ComfiConf bridge 0.1.0 or
  newer; without it nothing changes. Each save keeps the comments, the line endings
  and the other keys of `config.yml`, and backs up the previous file in
  `plugins/ProVouchers/backups/`. A `config.yml` that is not UTF-8 text is reported
  rather than saved, so a save cannot rewrite bytes it could not read.
  The anti-dupe and redeem settings, the Stash title, height and overflow apply at
  once; storage, aliases and the other startup settings after a restart.

## [1.5.0] - 2026-10-18

### Added
- `command-aliases` in `config.yml` sets the extra names for `/voucher` (default
  `vouchers`). `[]` registers none; `/voucher` itself always works.

### Changed
- `/voucher` no longer registers `/pv`, which PlayerVaults uses. Add `pv` to
  `command-aliases` to keep it.
- Aliases for `/voucher` and `/stash` are trimmed and lower-cased; blank entries,
  entries containing spaces, and duplicates are ignored.
- Activity metrics (redemptions, blocked duplicates, condition denials, Stash
  activity) report the count since the previous report instead of a running
  session total, so they no longer climb with server uptime.
- `effects.sound` keys are checked at `/voucher reload`: a key that is not a valid
  sound key fails its voucher or code file instead of failing at redeem, and
  upper-case keys now play.
- Storage takes queries only once its schema upgrades have finished. Opening
  storage is retried a few times over about 15 seconds, so servers sharing a
  database that start together both come up. If it still fails, everything that
  needs storage stays unavailable until it is fixed, instead of running against a
  half-upgraded database.
- Published for Minecraft 26.2 and 26.3. The plugin still runs on 26.1 or newer.
- `/voucher doctor` reports what metrics are actually doing: which providers started, the
  FastStats SDK version, whether it submits metrics, and whether error reports are sent.
  It previously showed only the `metrics.enabled` switch, which says nothing about a
  provider that failed to start or a server that opted out of FastStats.
- The API documentation now states that `VoucherPreRedeemEvent` and `VoucherRedeemEvent`
  also fire for a Stash claim, where the item id is `null`, and that cancelling the
  pre-redeem event returns the claimed entries to the Stash.
- Updated FastStats to 0.30.2, which anonymizes Discord webhook URLs in error reports.

### Fixed
- A broken third-party plugin no longer stops ProVouchers from enabling. Checking for an
  integration searches every plugin on the server, so a plugin that failed to enable and had
  its jar closed made that check throw. The integration now counts as absent, with a warning
  naming the class, and a provider that cannot be built is skipped the same way.
- Stash: claiming a card no longer deletes vouchers delivered after the menu was
  opened. Each delivery is stored on its own and the menu combines matching ones
  into one card, so a claim takes exactly the deliveries on that card.
- Stash: concurrent deliveries of the same voucher no longer multiply later
  deliveries.
- Stash: a claim interrupted by a logout restores its rewards, including a logout
  while the claim is still reaching storage, and Claim all no longer restores
  rewards that another claim already took.
- Soulbound and crafting-station protection now also block number-key swaps,
  offhand swaps, and bundle placement into containers and stations.
- Cooldowns can no longer be skipped by redeeming right after joining, or after
  moving between servers that share a database, before the player's stored
  cooldowns have loaded. Until they load, vouchers with a cooldown reply that they
  could not be verified and loading retries; while storage is unavailable, those
  vouchers stay unavailable rather than ignoring stored cooldowns.
- Use limits (`max-uses` and `uses-per-player`) on vouchers and codes are reserved
  in storage before any reward is granted, so players redeeming at the same moment,
  on one server or on several sharing a database, can no longer exceed a limit, and
  simultaneous uses are no longer undercounted.
- Logging out while a voucher or code is being verified no longer uses it up
  without a reward. An item voucher stays in the inventory until its reward is
  delivered, and a redeem that cannot be delivered gives back its use and does not
  mark a stamped voucher as redeemed.
- Redeeming several copies of a voucher in quick succession can no longer grant
  extra rewards before its cooldown or use limit applies: while one redeem of a
  voucher is being verified, further clicks on that voucher are ignored.
- A stamped voucher is no longer removed as a duplicate when storage failed while
  its unfinished redeem was being undone. Undoing it is retried, and until it
  succeeds the voucher replies that it could not be verified.
- A voucher given to a player who logs out before it arrives is queued in their
  Stash, or logged when the Stash is disabled, instead of being lost. Player command
  and `item: @name` rewards that could not be delivered because the player logged
  out are logged.
- A redeem effect that fails, such as a sound that cannot play, no longer stops the
  rest of a batch open or Stash claim from being granted.
- A voucher icon or reward that uses a player head no longer fails with an internal
  error when its skin lookup fails immediately, such as for an unknown player name.
- Redeems, Stash claims, and gives still in progress when the server stops are
  settled before storage closes: uses and anti-dupe claims are given back, Stash
  entries are put back, and undelivered gives are queued in the Stash.

### Migration
- Use limits are counted in a new `provouchers_use_totals` table, created and
  filled from the recorded uses on first start.
- Update every server that shares a database at the same time. An older version
  running alongside this one does not count uses in the new table, so global limits
  could be exceeded, and it can multiply Stash deliveries, because this version
  stores each delivery as its own row.

## [1.4.0] - 2026-06-15

### Added
- The Stash: virtual, itemless vouchers a player claims from a menu with
  `/stash`. A claim runs the voucher through the normal redeem pipeline (its
  conditions and effects), with no cooldown or use limit, and the entry is
  removed atomically so a reward is claimed at most once and never lost.
- `/voucher stashgive <player> <id> [amount] [argument]`: queue a voucher in a
  player's Stash, for an online player or any who has joined before.
- `VoucherService.stash(uuid, id, amount)`: queue a virtual voucher from the
  API, for online or offline players.
- `stash.overflow: stash`: a give that does not fit a player's inventory queues
  the remainder in their Stash instead of dropping the items.
- `stash.expire-after`: Stash entries can lapse after a duration, swept
  automatically, with a live countdown on each card.
- A join notification reports waiting rewards, a Claim all button takes
  everything at once, and `stash.command-aliases` / `stash.title` / `stash.rows`
  tune the menu.
- `discord` reward: posts to a Discord webhook, given as an inline URL or an
  `@name` from the voucher's own `discord-webhooks` map. A named webhook is either
  a URL (the reward supplies the message) or a `{ url, payload }` whose JSON payload
  template (embeds, username, ...) is rendered with placeholders resolved. Put it
  in a `random-rewards` set to announce only rare hits.

### Changed
- `redeem.left-click-preview` now defaults to `false`. The left-click reward
  preview is experimental and unfinished, so it is opt-in until it is complete;
  servers that set the key explicitly are unaffected.
- Updated FastStats to 0.26.1, HikariCP to 7.1.0, and the MariaDB JDBC driver to 3.5.9.

### Fixed
- Shutdown is now best-effort: if one teardown step fails (for example a class that
  cannot load after the plugin jar was replaced under a running server), the
  remaining steps, including storage cleanup, still run.

## [1.3.0] - 2026-06-13

### Added
- Item appearance: voucher icons and defined items can carry `enchantments`,
  `damage` (durability), `unbreakable`, an armor `trim`, an `item-model`
  (1.21.4+), `hide-tooltip`, and a dye `color` (a named color, `#RRGGBB`, or
  `r,g,b`) on leather armor, potions, and maps.
- `enabled` on vouchers and codes: set `false` to keep one loaded but refuse
  redeems. Distinct from a voucher's display-only `unredeemable`.
- `effects` on codes: a sound and/or firework played to the redeemer on a
  successful code redeem, the same block vouchers use.
- `soulbound`: bind a voucher to its holder so it cannot be dropped, stored, or
  traded. `true` enables every restriction, or toggle `block-drop`,
  `block-containers`, and `bind-on-pickup` individually.
- `auto-give.first-join` in config.yml: grant listed vouchers the first time a
  player joins.
- `/voucher import <source>`: import another voucher plugin's configuration into
  ProVouchers files. CrazyVouchers is built in (modern and legacy vouchers and
  codes); every key with no equivalent is reported, never silently dropped.
- `redeem.confirm-style: gui`: two-step confirmation can use a clickable GUI
  instead of the chat prompt.
- `/voucher giveall [permission]`: restrict a mass give to players holding a
  permission.

## [1.2.0] - 2026-06-11

### Added
- `playtime`, `item`, and `advancement` conditions. Playtime takes a duration
  (`"2h"`), item checks the inventory without consuming, advancement checks a
  completed advancement key.
- `active-from`: vouchers and codes can start at a date, date-time, or instant.
  A plain date activates at the start of that day.
- `max-uses` and `uses-per-player` on vouchers: persistent global and per-player
  redemption caps (`-1` = unlimited, the default). Batch open caps at the
  remaining allowance and refunds the rest.
- `/voucher resetuses <id> [player]`: clears the recorded use counters for a
  voucher or code.
- `cooldown.tiers` in config.yml: permission-based cooldown multipliers via
  `provouchers.cooldown.<tier>`. The lowest held tier wins; `0` removes the
  cooldown.
- `xp` reward type: `"xp: 500"` gives points, `"xp: 30 levels"` gives levels.
  The amount accepts `%random%`.
- `effects.firework`: a firework on redeem with named or hex colors, a shape,
  and a flight power. Deals no damage.
- `items:` map: define decorated items (name, lore, glow, custom or skull bases,
  model data) once and grant them with `"item: @<name>"`.
- `/voucher fromhand <id>`: captures the held item as a new voucher behind a
  confirm GUI. The preview is rebuilt from the serialized data, so the item
  shown is exactly what the voucher will give.
- Bundled translations: German, French, Spanish, Polish, Danish, and Dutch ship
  alongside English. Players see their client language automatically.

### Changed
- Updated FastStats to 0.26.0.

## [1.1.0] - 2026-06-11

### Added
- Localization: all plugin messages moved to `lang/<code>.yml`. Players see their
  client language when a matching file exists, otherwise `locale.default`. English
  fills in any missing keys.
- `two-step-authentication`: redeeming requires a second click within
  `redeem.confirm-window-seconds`. Prompt overridable per voucher.
- Reward preview: left-click a held voucher to see its loot and chances before
  redeeming. Controlled by `redeem.left-click-preview`.
- `/voucher doctor`: prints version, server, Java runtime, storage backend and
  pool state, content counts, detected integrations, locale, and metrics.
- `/voucher reload <id>`: reloads a single voucher or code file. A file that fails
  to parse keeps its loaded version.
- Vouchers can no longer be used as crafting ingredients or placed into anvils,
  grindstones, smithing tables, looms, cartography tables, stonecutters, or
  brewing stands.
- `effects.sound`: plays a sound on redeem, written as `"key [volume] [pitch]"`.
  Silent during batch open.
- `%random:min-max:name%`: a named roll resolves once per redeem and repeats the
  same value wherever the name is reused, so a reward can give an amount and
  announce that same amount.
- `%expiry%`: renders the voucher's expiry in its name or lore as `in 30d`,
  `on 2026-12-31`, or `never`.
- `expiry` accepts plain dates (`2026-12-31`, valid through the end of that day in
  server time) and zone-less date-times, alongside durations and ISO-8601 instants.
- `redeem.batch-open-quiet`: batch open skips per-item messages, titles, and
  sounds.
- `anti-dupe.notify.enabled`: toggles staff duplicate alerts. The alert message
  supports `{world}`.

### Changed
- Placeholders are now `%player%`, `%arg%`, and `%random:min-max%`. The curly
  forms still work but are deprecated; `/voucher reload` warns when a file uses
  them.
- Updated FastStats to 0.25.2.

### Fixed
- Stackable vouchers from separate gives now stack with each other. The give time
  is stamped only when a relative expiry needs it.

## [1.0.0] - 2026-06-10

The first standalone release. ProVouchers no longer needs the Strata library:
scheduling, text rendering, storage, the GUI, conditions, metrics, and every
integration (Vault, LuckPerms, ItemsAdder, Oraxen, Nexo, HeadDatabase, WorldGuard)
now ship inside the plugin. It installs as a single jar and runs on Paper, Folia,
and Purpur 26.1+. 0.6.0 was never published; its work is included here.

### Added
- Standalone install: one jar, no Strata. The connection pool and JDBC drivers are
  downloaded by Paper's library loader on first start.
- Database storage on SQLite out of the box, or MySQL, MariaDB, or PostgreSQL for
  shared and networked setups.
- Admin preview GUI (`/voucher preview`): a paginated browser of every loaded
  voucher. Right-click to give yourself one, left-click for a per-voucher info menu.
- Batch open (`batch-open: true`): shift-right-click a stack to redeem all of it at
  once. Needs a stackable voucher with no cooldown.
- Full-fidelity custom items: a voucher or reward item can be a serialized item that
  preserves enchants, name, lore, model data, attributes, and other components exactly.
- Duplicate warning lore (`anti-dupe.warning.enabled` / `anti-dupe.warning.text`):
  mark a returned duplicate with a lore line to deter resale scams.
- Dynamic tokens (`%player%`, `{player}`, `{arg}`, `{random:min-max}`) now resolve in
  a voucher's display name and lore, not just in rewards.

### Changed
- Anti-dupe is now opt-in per voucher through a `stackable` flag (default `true`). A
  stackable voucher stacks freely and is not dupe-tracked. Setting `stackable: false`
  stamps each item with a unique id, recorded once on redeem, so duplicates are caught
  and those items do not stack. This replaces the old always-on batch/nonce scheme and
  fixes the stacking complaints.
- The redeem event exposes a single `uid` in place of `batchId` and `nonce`.
- Custom item references resolve strictly: a `provider:id` reference is served only by
  that provider, and an unknown provider prefix now fails at load instead of silently
  falling through.

### Migration
- The schema upgrades in place on first start: a used-voucher table is added and the
  old stamp table is dropped. A pre-1.0.0 install is detected and its recorded schema
  version carried over, so migrations are not re-run. Vouchers minted before the
  upgrade redeem as ungoverned (they carry the old data, not a `uid`).

## [0.5.0] - 2026-06-07

### Added
- **Command help menu**: `/voucher` and `/voucher help` show a clickable,
  permission-filtered list of every subcommand with its syntax.
- **Comprehensive tab completion** across `/voucher`: voucher ids on
  `give`/`giveall`, predefined amounts (1, 16, 32, 64), and online players. Codes
  are intentionally never suggested, so loaded code values are not leaked.
- **Usage metrics**: configuration-shape charts (reward, condition, and
  item-provider distributions, count buckets, feature adoption, and which
  integrations are installed) and runtime counters (redemptions, voucher vs. code
  split, duplicates blocked, condition denials, and the most-granted reward),
  reported through bStats and FastStats and governed by the existing
  `metrics.enabled` switch.
- **Token amounts for item rewards**: `item: GOLD_INGOT {random:1-3}` is resolved
  at redeem time, the same way `currency` already worked.
- **Optional integration dependencies** declared in the plugin manifest (Vault,
  MiniPlaceholders, Nexo, Head Database) so server load order reflects every
  integration ProVouchers can use.

### Changed
- **Standardized command output**: a consistent `ProVouchers »` prefix, a single
  palette, and uniform error, success, and usage messages across `/voucher`.
- **Requires Strata 0.10.0+** (previously 0.9.0+) for the new command-suggestion
  API.

### Fixed
- Item reward amounts containing a token (such as `{random:1-3}`) no longer fail
  to load; they are now accepted and resolved at redeem time.
- Giving a voucher to a target that matches no online player now reports a clear
  error instead of throwing.
- Removed two no-op trailing argument slots from `/voucher give` and
  `/voucher giveall`.

[1.2.0]: https://github.com/alazso/provouchers/releases/tag/v1.2.0
[1.1.0]: https://github.com/alazso/provouchers/releases/tag/v1.1.0
[1.0.0]: https://github.com/alazso/provouchers/releases/tag/v1.0.0
[0.5.0]: https://github.com/alazso/provouchers/releases/tag/v0.5.0
