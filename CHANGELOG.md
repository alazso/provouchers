# Changelog

All notable changes to ProVouchers are documented here. This project follows
[Semantic Versioning](https://semver.org). Releases before 0.5.0 are listed on the
[GitHub releases](https://github.com/alazso/provouchers/releases) page.

## [Unreleased]

### Changed
- `/voucher import crazyvouchers` imports a voucher or code that ProVouchers cannot match
  exactly with `enabled: false` as the first key of its file, so it loads but refuses every
  redeem and Stash claim until you review it. The import prints one line starting with
  `held for review:` for each reason, naming the voucher or code. Fix what the line names,
  set `enabled: true` and run `/voucher reload <id>`. A definition is held when it has:
  - a `blacklist-permission` that is on;
  - on a voucher, a `whitelist-permission` with two or more permissions, since CrazyVouchers
    accepts any one of them, or both permission lists on. A voucher whitelist with one
    permission, and a code whitelist with one or more, still import enabled, since
    CrazyVouchers requires every permission listed on a code;
  - on a code, a `whitelist-permission` that is on and lists a blank permission, which
    CrazyVouchers requires like the others, so it refused every player who is not an operator
    and has no `crazyvouchers.bypass`;
  - on a code, a `whitelist-worlds` that is on. CrazyVouchers refuses the code inside the
    listed worlds, so the import writes no `world` condition for it;
  - a `whitelist-permission` or `whitelist-worlds` that is on but lists nothing the import
    could read, or that runs `commands` when CrazyVouchers checks it;
  - an `items` map while `root.use-different-items-layout` is off in
    `plugins/CrazyVouchers/config.yml`, since CrazyVouchers then fails to load the voucher or
    code;
  - `has-argument: true`, or `{arg}` or `%arg%` in any converted line of a voucher;
  - on a code, no `code` value, or a blank one;
  - `chance-commands`, which are converted but which CrazyVouchers 6.0.2 never runs;
  - a `random-commands` entry with no commands that is not written, while another entry of
    the same kind, weighted or without a weight, has commands, so the line names its key and
    weight. A weighted entry is not held for this when two or more entries without a weight
    have commands, since it is then paired with each of them, or when the weights add up to
    infinity, since CrazyVouchers then draws only the last weighted entry;
  - a `random-commands` entry with a weight of `.nan`, or, on a code, of 0 or below other
    than -1, which CrazyVouchers never draws, so the entry is not written;
  - `random-commands` with two or more entries without a weight that, with the weighted
    entries, make more than 100 pairs, which would take more than 100 `random-rewards` sets,
    so it is not written;
  - a command whose `{random}:min-max` starts with another one that the same command or an
    earlier command of the redeem draws, such as `{random}:1-100` after `{random}:1-10`,
    since CrazyVouchers can write the shorter one's number over the start of the longer one;
  - a command that holds `{random:min-max}` or `%random:min-max%`, which CrazyVouchers leaves
    as written, while ProVouchers draws a number for it. On a code this includes one that
    `{arg}` forms once it is written as the code, such as `{random:1-{arg}}`;
  - a command that holds `%player%`, or on a code `%arg%`, which CrazyVouchers leaves as
    written, while ProVouchers fills `%player%` with the player's name and `%arg%` with
    nothing;
  - a command that holds a PlaceholderAPI placeholder with parameters, such as
    `%player_name%`, which CrazyVouchers fills through PlaceholderAPI when that is
    installed, while ProVouchers runs a command without PlaceholderAPI;
  - a command that holds `{world}`, `{x}`, `{y}`, `{z}` or `{prefix}`, which CrazyVouchers
    fills in every command it runs, or, on a voucher whose `whitelist-permission` is on and
    lists a permission and whose `blacklist-permission` is off, `{permission}`, which
    CrazyVouchers fills with the permission that let the player through. ProVouchers leaves
    them as written;
  - a `limiter` that is on with the older `limit` key and no `amount`, or with an `amount` of
    0 or below, or none. CrazyVouchers refused a code with a negative `amount` to every
    player, operators included, let a voucher with one be redeemed once on the whole server,
    and with an `amount` of 0 limited only the first player who redeemed it, to one redeem. A
    voucher is not held for this while `settings.dupe-protection.enabled` is on, since
    CrazyVouchers then never applied its limiter;
  - an `item`, an `Item:` of an `items` line, the `material` of a keyed `items` entry or a
    `sound` that CrazyVouchers 6.0.2 fails on: one with a namespace, such as
    `minecraft:diamond`, or with a character other than `a-z`, `0-9`, `/`, `.`, `_` and `-`,
    which for a `material` and a `sound` includes an uppercase letter, such as the
    `BLOCK_AMETHYST_CLUSTER_STEP` of the bundled CrazyVouchers example. It also fails on a
    blank `item`, on `paper#` with nothing after the `#` and on `#5` with nothing before it.
    A voucher or code with any of these does not load in CrazyVouchers, while an `items`
    line gives a red terracotta named ERROR in place of its item;
  - an `items` line that gives that ERROR item for another reason: a `Damage` below -1, a
    `Trim` with no `!`, a trim key or enchantment name with such a character, which includes
    the part of a `Name` or `Lore` after a comma and a space, a level outside 1 to 255 on an
    enchantment of Minecraft, or, on a banner or shield, a pattern key with such a character;
  - a voucher `player` while its `item` is not `player_head`, or one with a space or a
    character outside ASCII, a voucher `components.item-model` that is not a valid key, such
    as `MyPack:wand`, a voucher `display-trim` key or `components.hide-tooltip-advanced` id
    with such a character, which includes a namespace, such as `minecraft:enchantments`, or
    a voucher `display-damage` below -1. The same goes in a keyed `items` entry for
    `settings.player`, for an `item-model` that is not a valid key, an enchantment, trim,
    banner pattern or `hide-tooltip-advanced` key with such a character, a potion effect
    key with one, an uppercase letter included, such as `SPEED`, a level outside 1 to 255
    on an enchantment of Minecraft or of another namespace, `settings.patterns` on an item
    that is not a banner or shield, `settings.potions` on an item that is not a potion or
    tipped arrow, and a `settings.damage` below -1. On a voucher and in a keyed `items`
    entry, the same goes for a `settings.color` or `settings.rgb` of three parts that are
    not whole numbers of 0 to 255 with no space, such as `10, 20, 30`, on a leather item,
    potion or tipped arrow, or on an item read from `data` or from a plugin, which can be
    one. CrazyVouchers fails to load the voucher or code on each of these;
  - an `items` entry of a craftengine or hmcwraps item, such as `craftengine@chair`, which
    ProVouchers cannot give, so the import gives the vanilla item of that id, or a stone, in
    its place, or a keyed `items` entry with `settings.potions`, whose effects ProVouchers
    cannot give, or with a `settings.color` or `settings.rgb` on an item read from `data` or
    from Nexo, Oraxen or ItemsAdder, since CrazyVouchers then drops the potion type, effects
    and custom potion name of a potion or tipped arrow (and its color, for a value it reads
    as no color, such as `1,2`), while ProVouchers keeps them. An `items` entry whose id is
    not a vanilla item is held the same way while CraftEngine or HMCWraps is the first of
    CraftEngine, ItemsAdder, Oraxen, Nexo and HMCWraps that is enabled, since Fusion then
    reads the id as an item of that plugin;
  - an `items` line whose item ends as a vanilla `Item:` that comes after an `Item:` of a
    custom-item plugin, with every `Item:` between them a vanilla item, `stone` included, or
    blank, such as `Item:nexo@ruby_sword, Item:diamond_sword`, since CrazyVouchers then
    gives the vanilla item with the name, model, plugin data and other components of the
    plugin item while that plugin has it, which ProVouchers cannot give;
  - an `items` entry of an `enchanted_book` with enchantments, which CrazyVouchers gives as
    stored enchantments that an anvil applies, while ProVouchers gives them to the book
    itself;
  - an `items` entry that glows with no enchantment and can be damaged, such as a glowing
    `diamond_sword`, since ProVouchers makes the glow from a hidden Unbreaking I, which
    makes it wear more slowly, or on an unbreakable one keeps each enchantment an anvil
    gives it later out of its tooltip, while CrazyVouchers gives only the glint. On any
    other item the import prints a line for that glow;
  - a key that is empty or ends in a dot and has a value, such as `''` or `.`, which the
    import cannot read, so the voucher or code imports without it;
  - no rewards at all.

  A held code that is also disabled in CrazyVouchers gets one more line that says so: leave
  it disabled.
- The import still skips a voucher or code whose id, or whose code, ProVouchers already has,
  so vouchers and codes imported before 1.9.1 keep what that import wrote. To import them
  again with these checks, move their files out of `plugins/ProVouchers/vouchers` and
  `plugins/ProVouchers/codes`, run `/voucher reload` so ProVouchers unloads them, run
  `/voucher import crazyvouchers`, then copy back any edits you had made.
- `/voucher import crazyvouchers` imports only the layout that CrazyVouchers loads, which
  `settings.file-system` in `plugins/CrazyVouchers/config.yml` selects: the `vouchers` and
  `codes` folders for `MULTIPLE`, the default, or `vouchers.yml` and `codes.yml` for
  `SINGLE`. It used to import both, including files CrazyVouchers was not loading. Each
  voucher and code of the other layout, or its whole file when the import cannot read it,
  is listed as skipped. In the folders, only files whose names end in `.yml` in lowercase
  are imported, as CrazyVouchers loads only those, and a file such as `Vip.YML` is listed
  as skipped.
- The import ends with three lines about what no import carries over. CrazyVouchers use
  counts, offline deliveries and the voucher items it gave out stay behind, so a code already
  used up in CrazyVouchers can be redeemed again until you disable it or lower its
  `max-uses`. `crazyvouchers.redeem` is for operators only by default, while
  `provouchers.redeem`, which `/voucher redeem` needs, is given to every player. CrazyVouchers
  let operators skip permission and world checks, while ProVouchers conditions apply to
  operators too, so test imported vouchers and codes as a player who is not an operator.
- The `imports_run` metric counts each `/voucher import crazyvouchers` run that finds the
  `plugins/CrazyVouchers` folder, including a run that imports nothing. The
  `definitions_imported` metric counts the vouchers and codes those runs write, and
  `definitions_held` counts those of them written with `enabled: false` for review, once for
  each voucher or code however many `held for review:` lines name it. A voucher or code the
  import skips counts in neither. The metrics count runs and definitions, never an id.

### Fixed
- `/voucher import crazyvouchers` reads the `toggle` of `whitelist-worlds`,
  `whitelist-permission`, `blacklist-permission`, `limiter`, `cooldown`, `sound` and
  `firework`, and `has-argument`, `two-step-authentication`, `components.hide-tooltip` and a
  code's `case-sensitive`, as CrazyVouchers does. A value such as `1`, `'true'` or `'yes'`
  was read as off, so the gate, limit, argument or effect it turns on was not imported.
- The import writes limits as CrazyVouchers applies them. A code whose `limiter` is off
  imports with `max-uses: 1`, since CrazyVouchers lets it be redeemed once on the whole
  server; it used to import with no limit for the server, so every player could redeem it
  once. A `limiter` that is on, on a voucher or a code, imports its `amount` as
  `uses-per-player` with no `max-uses`, the limit for each player that the setting
  describes, and the import prints a line saying so. CrazyVouchers 6.0.2 counts the redeems
  of only the first player who redeems, so this import is stricter than CrazyVouchers there.
  It used to become `max-uses`, a limit for the whole server, and the older `limit` key was
  read before `amount`; only `amount` is read now. While `settings.dupe-protection.enabled`
  is on, CrazyVouchers records no redeem of a voucher whose `limiter` is on, so neither that
  limiter nor the voucher's `cooldown` applied there. The import still writes both, and
  prints a line saying so.
- An imported code is disabled unless its `options.enabled` is on, as in CrazyVouchers, which
  refuses a code without the key or with `'false'`. Such a code used to import enabled.
- `options.two-factor` imports. While its `toggle` is on, the voucher gets
  `two-step-authentication: true`, and the lines of its `message` become one
  `two-step-authentication-message`, which keeps `{prefix}`. The older
  `options.two-step-authentication` still decides when it is set. The block used to be
  reported as having no equivalent.
- A single text where CrazyVouchers reads a list, such as `permissions: 'vouchers.vip'` or
  `worlds: 'world'`, imports as a list of one in permissions, worlds, commands, lore,
  sounds, `items` and `random-commands` entries. It used to be dropped, which removed a
  permission or world gate.
- A quoted whole number, such as `interval: '30'` in a voucher's `cooldown` or `amount: '3'`
  in a `limiter`, imports as that number, as in CrazyVouchers. The cooldown used to import as
  5 seconds, and the limiter as having no limit. A whole number under a key of its own, such
  as a `display-damage`, the `amount` of a keyed `items` entry or an enchantment level, is
  read as CrazyVouchers reads one: a whole decimal gives its value without the sign, so
  `-2.0` gives 2, and any other decimal, such as `2.5`, a quoted number with a space, such as
  `' 30'`, or a number outside -2147483648 to 2147483647 gives the default of that key. A
  decimal used to lose what follows the point and keep its sign.
- A voucher's `whitelist-worlds` names each world as the server's loaded world is named,
  since CrazyVouchers ignored case and a `world` condition does not. A world that matches no
  loaded world prints a line.
- With `settings.dupe-protection.enabled` on in `plugins/CrazyVouchers/config.yml`, a voucher
  imports with `stackable: false`, unless its `override-anti-dupe` is on.
- The `message` of a `whitelist-permission` is no longer written as the `deny` text of its
  conditions, and the import prints a line instead. On a voucher, CrazyVouchers sends it to a
  player who has the permission, and on a code it never sends it. The `message` of a
  voucher's `whitelist-worlds` is still the `deny` text.
- A code's `required-placeholders` are not imported, and the import prints a line, since
  CrazyVouchers never checks them on a code. They used to become `papi` conditions.
- The import prints a line for a voucher `cooldown` while its `limiter` is off, since
  CrazyVouchers checks the cooldown only while the limiter is on; for the `commands` of a
  `blacklist-permission` that is on; for each file that is empty, cannot be read as YAML or
  has no `voucher:`, `voucher-code:`, `vouchers:` or `voucher-codes:` section; and for two
  files or entries whose names become the same id, naming both. These used to be skipped
  without a line, and a second file with a shared id was reported as an id ProVouchers
  already had.
- `/voucher import crazyvouchers` writes `{random}:min-max` in a command as
  `%random:min-(max-1)%`, such as `{random}:128-256` as `%random:128-255%`, since
  CrazyVouchers never draws `max` itself. A token written twice in one command gets one
  number in both places, as in CrazyVouchers. It used to stay as written, so the command got
  the text instead of a number. A form CrazyVouchers leaves as written, such as
  `{random}:0-5`, or `{random}:` in a message or lore, stays as written and the import prints
  a line naming it. After a token whose min equals its max, such as `{random}:2-2`,
  CrazyVouchers fills a later token of that command only with the number an earlier command
  of the same redeem drew for it, and the import writes the same. `/voucher reload` also
  names each file that still holds `{random}:`, which ProVouchers never fills, outside the
  `permission` of a `permission` condition, which the condition checks as written.
- `random-commands` with entries both with and without a `weight` keep the odds of
  CrazyVouchers, which runs one entry without a weight and one weighted entry on every
  redeem. With two or more entries without a weight, each `random-rewards` set pairs one of
  them, listed first, with one weighted entry, whose weight it takes: weights 75 and 25 with
  two entries without one become four sets weighted 75, 75, 25 and 25. A weighted entry with
  no commands is paired too, so its sets hold only the entry without a weight. With two or
  more entries without a weight, these used to be merged into one draw where each entry
  without a weight had weight 1, so a redeem ran only one entry and the entries without a
  weight almost never ran.
- On a voucher, a `random-commands` weight of 0 or below marks an entry without a weight,
  and on a code a weight of -1 does, as in CrazyVouchers. A quoted weight, such as
  `weight: '50'`, imports as that number, and a weight that is text but not a number, such
  as `weight: heavy`, marks an entry without a weight. Each used to be written as a weight
  ProVouchers refuses, so the file did not load. When the weights add up to infinity, as
  with `weight: .inf`, CrazyVouchers runs the last weighted entry on every redeem, so the
  import writes no other weighted entry and prints a line naming that one, which it imports
  with weight 1 when it has commands.
- A `random-commands` key with a dot, such as `tier.gold`, imports as one entry, as
  CrazyVouchers reads it. The import used to read it as a section inside an entry `tier`,
  so its commands were not imported.
- A `random-commands` command that starts with a number, such as `70 eco give {player} 100`,
  imports as written, since CrazyVouchers 6.0.2 runs the number as part of the command, and
  the import prints a line naming it. The number used to be dropped when the entry had a
  `weight`, so the command gave a reward it never gave in CrazyVouchers.
- An imported command keeps its color codes, such as `&a` in
  `lp user {player} meta setprefix "&a[VIP] "`, as written, since CrazyVouchers runs the
  command as written. They used to become MiniMessage tags such as `<green>`, which the
  command then got as text. Messages, names and lore still convert their color codes.
- A `random-commands` list, the older form that CrazyVouchers 6.0.2 warns about and never
  runs, prints a line. It used to be dropped without one.
- A code's `items` import as item rewards, as a voucher's do. They used to be reported as
  having no equivalent, so the code gave nothing for them.
- In a code's `commands`, `random-commands` and `options.message`, `{arg}` becomes the code
  as written, color codes such as `&d` included, as CrazyVouchers fills it. It used to become
  `%arg%`, which is always empty there. `{arg}` in a code's `whitelist-permission` stays as
  written, as CrazyVouchers checks it.
- A message written as a list, in `options.message`, `whitelist-worlds.message` or
  `options.required-placeholders-message`, imports as its lines joined with `<newline>`, as
  CrazyVouchers shows them. It used to import as the raw text of the list.
- The import prints a line for each written line that holds `{world}`, `{x}`, `{y}`, `{z}`,
  `{prefix}` or `{permission}`, which ProVouchers does not fill, so they stay as written.
  `{prefix}` in a `two-step-authentication-message` is not named, since ProVouchers fills it
  there, and neither is a token a command is held for.
- The import prints a line for an `options.message` that holds `{random:min-max}`,
  `%random:min-max%` or `%player%`, or on a code `%arg%`, which CrazyVouchers shows as
  written, while ProVouchers fills them.
- `/voucher reload` no longer tells you to switch `{player}` or `{arg}` to `%player%` or
  `%arg%` in the `permission` of a `permission` condition. The condition checks the node
  exactly as written, with no placeholder filled, so following the advice changed the node
  it checks.
- `/voucher reload` and the load at startup report two voucher files that define one voucher
  id, through an `id:` key or with ids that differ only in case. Each file not loaded gets
  one error naming the file loaded instead, such as
  `starter.yml: not loaded, as welcome.yml has the same voucher id`, and two bundle files
  whose names differ only in case are reported the same way. The file whose name sorts last,
  with uppercase letters before lowercase ones, is still the one loaded; the other used to
  be dropped without a word. `/voucher reload <id>` still loads the file it names and
  reports the file it replaces.
- A code whose `expiry` is a relative duration loads with a warning from `/voucher reload`,
  since a code has no give time to count the duration from. For a positive duration, such
  as `expiry: 30d`, the warning says the code never expires; for zero or less, such as
  `expiry: 0d`, it says `/voucher redeem` refuses the code as expired every time. Set a date
  such as `2026-12-31` instead.
- A voucher whose rewards or `discord-webhooks` payload templates use `%arg%` loads with a
  note from `/voucher reload` that `%arg%` is always empty when a held voucher is redeemed,
  and that only a Stash card given by `/voucher stashgive <player> <id> <amount> <argument>`
  fills it. `has-argument` has no effect on a voucher.
- `/voucher import` lists the reload errors that follow an import with their count and text.
  Each one used to print as `{error}`.
- While `root.use-different-items-layout` is on, a keyed `items` map imports as CrazyVouchers
  reads it, with each entry as an item reward: its `material`, `amount`, `name`, `lore`,
  `enchantments`, `custom-model-data`, `hide-tool-tip`, `unbreakable-item` and `item-model`,
  and its `settings` for glow, head, skull, damage, color and trim, a trim only on a helmet,
  chestplate, leggings, boots, wolf armor or an item from `data`, Nexo, Oraxen or
  ItemsAdder. An entry with `data` imports as `custom: serialized:<data>`, and it and an
  item of Nexo, Oraxen or ItemsAdder get the damage of `settings.damage`, 0 by default, as
  CrazyVouchers sets it on them. An item that cannot be damaged, such as a `diamond`, gets
  a damage of 0 for a `settings.damage` of 0 or more, as CrazyVouchers gives it, so it does
  not stack with the same item from elsewhere. An enchantment gets level 1, as in
  CrazyVouchers 6.0.2, unless its level is under a key of its own name, such as
  `sharpness: {sharpness: 5}`, and is a whole number as CrazyVouchers reads one. A color
  imports as the one CrazyVouchers gives a leather item, potion or tipped arrow, where a
  color name it does not know, or a `#RRGGBB` value, gives white, also on an item from
  `data`, Nexo, Oraxen or ItemsAdder. On a craftengine or hmcwraps item it imports only if
  the item given in its place is one of those. The import prints a line for each level it
  writes as 1, for a color on a shield or any other item, for a color on an item from
  `data` or a plugin, since CrazyVouchers alone gives a shield a base color, and
  ProVouchers alone colors wolf armor or a filled map read from `data` or from Nexo, Oraxen
  or ItemsAdder, for `settings.skull` on an entry with `data`, for each item from `data` or
  a plugin, which CrazyVouchers makes breakable if it is unbreakable while ProVouchers
  keeps it so, for a `hide-tooltip-advanced` that names a component, and for
  `settings.patterns` and every other key it does not convert. The map used to be skipped
  with a line, so the voucher or code gave none of its items.
- `hide-tool-tip` in a keyed `items` entry and a voucher's `components.hide-tooltip` are not
  imported while `hide-tooltip-advanced` names a component to hide, since CrazyVouchers then
  shows the tooltip again, and the import prints a line. A voucher used to hide its whole
  tooltip there. An id that names no component, such as `enchantment`, changes nothing, as
  in CrazyVouchers. One that names a component of only some of Minecraft 26.1 to 26.3, such
  as `waxed`, keeps the hidden tooltip, and the import prints a line naming those versions.
- A `glowing: remove_glow` or `false` on a voucher, a `Glowing:false` in an `items` line and
  a keyed `settings.glowing: remove_glow` print a line when the item glows by default, such
  as a `nether_star`, or is read from `data` or a plugin, since CrazyVouchers removes that
  glint and ProVouchers keeps it. On a voucher and in an `items` line they used to be
  dropped without a line.
- An `item` or an `Item:` written as `plugin@id` imports as `custom: plugin:id` for Nexo,
  Oraxen and ItemsAdder, such as `nexo@ticket` as `custom: nexo:ticket`, with the vanilla
  item of that id as its material, or a stone. A voucher whose own item is a craftengine or
  hmcwraps item gets the vanilla item of that id, or a stone, and the import prints a line.
  Each used to become a material that ProVouchers could not load.
- An `item`, an `Item:` or a keyed `material` that is not a vanilla item imports as an item
  of ItemsAdder, Oraxen or Nexo while that plugin is the first of CraftEngine, ItemsAdder,
  Oraxen, Nexo and HMCWraps that is enabled on the server, as CrazyVouchers reads it, such
  as `ticket` as `custom: nexo:ticket` while Nexo is the first. While CraftEngine or
  HMCWraps is the first, a voucher's own item gets a stone with a line, and while none of
  them is enabled, the id imports as a stone with a line, as in CrazyVouchers. An `item` or
  `Item:` used to become a material that ProVouchers could not load.
- `item: paper#123` imports as `material: PAPER` with `custom-model-data: 123`. A voucher's
  `custom-model-data` imports for any whole number but -1, as in CrazyVouchers, where it
  used to import only above 0. A second number, a text, and model data on a custom item each
  print a line.
- An `items` line imports as CrazyVouchers reads it. `Unbreakable-Item` and `Hide-Tool-Tip`
  import as `unbreakable` and `hide-tooltip`, and an older enchantment name such as
  `DAMAGE_ALL` as the enchantment it names; they used to become an enchantment or part of the
  name. `Unbreakable-Item` removes an Unbreakable the item already has, whether it is `true`
  or not, as in CrazyVouchers, so a second `Unbreakable-Item:true` gives none. After an
  `Item:` of Nexo, Oraxen or ItemsAdder, the import prints a line for it, since CrazyVouchers
  then makes that item breakable if it is unbreakable, while ProVouchers keeps it so.
  `Custom-Model-Data` prints a line, since CrazyVouchers 6.0.2 never applies it there.
  A line with no `Item:` gives a stone, not paper. A value keeps its spaces and loses every
  copy of its option's name, so `Amount: 3` gives 1, `Glowing: true` gives no glow and
  `Name:Named head` names the item `d head`, as in CrazyVouchers. The import prints a line
  for an `Amount` or `Damage` that it reads as no number.
- An `items` line reads its options in order, as CrazyVouchers does: a blank `Item:`
  changes nothing, any other `Item:` sets the amount back to 1, a `Damage` applies to the
  item as it is at that point, such as the stone a line starts with for a `Damage` before
  any `Item:`, and an `Item:` that is neither blank nor a vanilla item drops every option
  before it but `Name` and `Lore`. The import prints a line for an `Amount` that an `Item:`
  sets back and for options that an `Item:` drops. A vanilla `Item:` keeps what the item
  has, such as its damage.
- An `items` line `Damage` of 0 or more on an item that cannot be damaged, such as a
  `diamond`, imports as `damage: 0`, as CrazyVouchers gives it, so the item does not stack
  with the same item from elsewhere, and the import prints a line for one above 0. On an
  item of Nexo, Oraxen or ItemsAdder, a `Damage` of 0 or more imports as written, as in a
  keyed `items` entry. An `items` line used to import any `Damage` as written, -1 included.
- An enchantment name that Minecraft does not have, such as `Unbreakable:true` or
  `Durability:500` in an `items` line or `tier` in a keyed `items` entry, is skipped with a
  line, as CrazyVouchers skips it, so a glowing item keeps its glow. A name with a number,
  such as `Durability:500`, used to import as an enchantment ProVouchers does not have,
  which took the glow away.
- A player head imports as CrazyVouchers shows it. A `player` of up to 16 characters is a
  player name, `source: name`, and a longer one is a skin address, with
  `https://textures.minecraft.net/texture/` put before it unless it starts with that. A name
  used to become a texture address, which showed no skin. A `player` or `skull` head applies
  only to a `player_head` item, and the import prints a line for one on another item in an
  `items` line, and for a name no player can have. On a voucher, `settings.player`,
  `settings.skull`, `settings.glowing`, `settings.damage` and `settings.trim` print a line
  and are not imported, since CrazyVouchers reads them only in a keyed `items` entry.
- Every `sound` imports: the first as `effects.sound`, and each other one as a
  `sound: <key> <volume> <pitch>` reward line, so a redeem plays them all, as in
  CrazyVouchers. The import used to keep only the first and print a line. A quoted `volume`
  or `pitch`, such as `pitch: '1.5'`, imports as that number.
- A voucher with no `item` imports with a stone, as in CrazyVouchers, where it used to get
  paper, and `glowing: true` gives the voucher item its glow, as `add_glow` does.
- A voucher's own `settings.color`, or its `settings.rgb` while the color is empty, imports
  as the color CrazyVouchers gives its item, as in a keyed `items` entry. On a leather item,
  potion or tipped arrow, a color name CrazyVouchers does not know, such as `pink`, and a
  `#RRGGBB` value give white, and three parts that are not whole numbers of 0 to 255 with
  no space, such as `10, 20, 30`, hold the voucher for review, since CrazyVouchers fails to
  load it. A color on a shield or any other item prints a line and is not imported. A color
  ProVouchers reads used to import as written, and any other was skipped with a line, so a
  voucher CrazyVouchers fails to load stayed enabled, and a `#RRGGBB` value, or a color on a
  `wolf_armor` or `filled_map`, showed a color CrazyVouchers does not give. On an item of
  Nexo, Oraxen or ItemsAdder, such as `nexo@ticket`, the color imports as CrazyVouchers
  reads it, three such parts hold the voucher, since CrazyVouchers fails to load it if that
  item is a leather item, potion or tipped arrow, and the import prints a line, since
  CrazyVouchers drops the potion type, effects and custom potion name of a potion or
  tipped arrow (and its color, for a value it reads as no color, such as `1,2`),
  CrazyVouchers alone gives a shield a base color, and ProVouchers alone colors wolf armor
  or a filled map. On a craftengine or hmcwraps item, three such parts hold the voucher the
  same way, and the color imports only if the item ProVouchers shows in its place is a
  leather item, potion or tipped arrow.
- With the default `MULTIPLE` layout, when the import holds a voucher or code because
  CrazyVouchers fails to load it, it also prints a line that CrazyVouchers 6.0.2 stops at
  the first such file, so the server disables CrazyVouchers at startup and a reload loads
  no file after that one.
- A voucher's `display-damage` below -1, such as `-5`, and a keyed `items` entry's
  `settings.damage` below -1 hold the voucher or code for review, since Paper refuses a
  negative damage, so CrazyVouchers fails to load it. A `Damage` below -1 in an `items` line
  holds it too, since CrazyVouchers gives a red terracotta named ERROR in place of that
  item. Such a `display-damage` used to import enabled with no damage.
- An imported firework bursts as the one CrazyVouchers spawns: a large ball, where it used
  to be a small one, in the colors of `options.firework.colors` split at each comma
  followed by a space. A part that is not a color name CrazyVouchers reads, such as
  `pink`, `#FF0000` or `red,blue` with no space after its comma, gives white, and so does
  a value that is blank, missing or a list, each with a line. A value that leaves no part,
  such as `', '`, makes CrazyVouchers spawn a firework with no color, which Minecraft draws
  in `30,27,27`, and the import gives that color, with a line. The colors used to be split
  at every comma, a list was read as its text, a missing value gave no firework, and a
  part ProVouchers reads gave its own color, while one it does not, such as `pink`, or a
  value that leaves no part kept the voucher or code from loading. `options.fireworks`,
  which CrazyVouchers never reads, prints a line, and its `colors` are no longer read in
  place of a missing `options.firework.colors`.
- A voucher's `display-trim`, a keyed `items` entry's `settings.trim` and an `items` line
  `Trim` on an item ProVouchers does not trim, such as `paper` or a `diamond_sword`, print a
  line and are not imported, since ProVouchers trims only a helmet, a chestplate, leggings,
  boots or wolf armor, while CrazyVouchers gives any item a trim whose material and pattern
  the server has. On an item read from `data` or from Nexo, Oraxen or ItemsAdder, the trim
  imports with a line, and on a craftengine or hmcwraps item it imports only if the item
  given in its place is one ProVouchers trims. A `display-trim` or `Trim` used to import
  without a line, and ProVouchers did not apply it.
- A voucher or code with a key that is empty or ends in a dot and has a value, such as
  `''` under `settings.potions`, imports without that key and is held for review, with a
  line naming the key, since the import cannot read it. In `vouchers.yml` or `codes.yml`,
  an entry whose own name is such a key, such as `.`, is listed as skipped. When a file is
  listed as having no `voucher:`, `voucher-code:`, `vouchers:` or `voucher-codes:`
  section, its line names each such key at its top. In `config.yml`, such a key changes
  none of the settings the import reads there: `settings.file-system`,
  `settings.dupe-protection.enabled` and `root.use-different-items-layout`. A voucher or
  code file with such a key used to stop `/voucher import crazyvouchers` with an error and
  no report, unless the key was made only of dots, such as `.`, which was read as `''`.
- A file that the YAML reader of CrazyVouchers 6.0.2 fails on in one of the ways listed
  here is handled as a file the import cannot read as YAML, since CrazyVouchers cannot load
  it either. That reader fails on an alias to anything but a section with only sections in
  it, as keys and values at any depth, such as an empty section, so `*name` in
  `lore: [ *name ]` after `name: &name '&bKit'` stops it, as does a section or list that
  holds itself, such as `loop: &x {again: *x}`. It also fails on a `<<` merge key, on a
  key that YAML reads as null, such as `~` or `null`, on a list tagged `!!omap` or
  `!!pairs` that is not empty, on more than 50 aliases to sections and lists, on a key or
  value, other than an alias, inside more than 50 sections and lists, counting the file
  itself as one, and on a file that is not valid UTF-8, such as one saved as Windows-1252
  with an accented letter in it. In a voucher or code file, an alias, merge key, null key
  or such list used to be read as Bukkit reads it, and a section that holds itself stopped
  `/voucher import crazyvouchers` with an error and no report. A file that is not valid
  UTF-8 used to be read with a replacement character in place of each part that is not.
- When the import cannot read `config.yml` or a file of the layout it imports as YAML, it
  prints a line that if CrazyVouchers cannot read that file either, the server disables
  CrazyVouchers at startup and none of the imported vouchers and codes work in it. When
  `config.yml` cannot be read, the line names only that file, the import reads the folders,
  as for `MULTIPLE`, and it lists each entry of `vouchers.yml` and `codes.yml`, or the file
  when it cannot be read, as not imported for that reason. It lists them the same way,
  naming the value, when `settings.file-system` is neither `SINGLE` nor `MULTIPLE`, such as
  `BOTH`.

## [1.9.0] - 2026-12-25

### Added
- A reward line can start with a chance: a number, a percent sign and a space, such as
  `- "50% item: diamond 3"` or `- "0.5% broadcast: <gold>%player% got lucky!"`. The line
  then runs on that share of redeems, rolled on its own for each redeem and apart from every
  other line, so two `50%` lines can both run, one of them, or neither. It works in
  `rewards:` and in the sets of `random-rewards:`, where it is rolled after its set is
  picked, for vouchers and codes. The chance is above `0%` and at most `100%`, and a file
  with any other value fails to load. The reward preview, opened by left-clicking a held
  voucher when `redeem.left-click-preview` is on, shows the chance after each reward it
  lists, such as `3x Diamond (50% chance)`, and shows a random set that lists none and may
  give nothing as `a possible reward`.
- A voucher's lore can list its rewards. In `lore:`, a line holding `%rewards%` becomes one
  line for each item, currency given, XP, rank added, potion effect, voucher and bundle in
  `rewards:`, such as `3x Diamond (50% chance)`, and a line holding `%random-rewards%`
  becomes one line for each set of `random-rewards:` with its share of the weight, such as
  `70%: 1-3x Gold Ingot`. A share is a whole percent, except that a share below 1% shows two
  significant digits, such as `0.33%`, and a share above 99% shows 100% minus the share of
  the other sets, which is first rounded to two significant digits, such as `99.67%` beside
  `0.33%`, so a set that may or may not be picked never shows as `0%` or `100%`. A share
  never shows below `0.0001%`, nor the share beside it above `99.9999%`. A line that is only
  the placeholder is styled by the new `reward-preview.line` message; any other line is
  repeated once for each reward or set, with it where the placeholder stands, so
  `"<yellow>» <white>%rewards%"` styles them in the voucher file. Commands, messages and
  other rewards that give no loot are not listed, and a placeholder with nothing to list
  leaves its line out, which `/voucher reload` notes. A line holding both placeholders lists
  only the one written first, which `/voucher reload` also notes, so put them on separate
  lines. Write the line in quotes, since YAML cannot start a value with `%`. The words of
  the list, such as `currency` and `chance`, are the other `reward-preview` messages, shown
  in the receiving player's language when `locale.per-player` is on and `lang/` has a file
  for it, otherwise in `locale.default`; the names of items, effects, vouchers and bundles
  are not translated. The list is written onto the item when it is given: a copy given
  before you change the rewards keeps its old list and still gives the current rewards when
  redeemed. Once its list differs from the current one, it does not stack with copies given
  afterwards, nor with copies worded in another language. Stash cards, shop listings and the
  confirm and preview menus always show the current list.
- The `uses_reward_chance` and `uses_reward_lore` metrics report whether any voucher or code
  has a reward line with a chance, and whether any voucher lists its rewards in its lore.
  The `chance_rolls` metric counts the reward lines with a chance rolled on redeems, won or
  lost, and a line that loses its roll is not counted in `top_reward_granted`.

### Changed
- The left-click reward preview (`redeem.left-click-preview`) takes its heading, lines and
  empty text from the `reward-preview` messages, shows the share of a random set as the lore
  does, and lists only the rewards that the voucher's lore does not already list.
- Language files already in the plugin's `lang` folder do not get the new `reward-preview`
  messages. Until a file has them, its players see them from the next file in the fallback
  chain that has them (with `locale.per-player` on, the same language without its region,
  then the `locale.default` file), or in English when none does.
- Updated the SQLite driver to 3.55.0.0.
- Updated FastStats to 0.33.1.

### Fixed
- The left-click reward preview, the two-step confirm menu (`redeem.confirm-style: gui`) and
  the `/voucher preview` menus show the tooltip of a voucher with `item.hide-tooltip: true`,
  as the shop and the Stash already did, so its lore and reward list stay visible there.
- ProVouchers no longer logs `Cannot update ticket level while unloading chunks or updating
  entity manager` when a player is removed from a world, such as by teleporting to another
  world, with a chest or another block container open.
- When `/voucher reload` changes `redeem.code-guessing` or `redeem.rate-limit`, each player
  keeps the number of unknown codes and redeems they had already used. A longer `per` no
  longer lets a player who is waiting try codes again at once, and no player is held longer
  than the new settings allow.
- The `stash_claims` metric counts every voucher of a Stash claim whose rewards fail
  partway through, since those vouchers have already left the Stash.
- A voucher or code file with a `random-rewards` weight of `.inf`, `.nan` or a number too
  large to hold, such as `1e999`, or with weights that add up to a number too large to hold,
  fails to load with an error saying so. It used to load, and the last set was then picked
  on every redeem.

## [1.8.1] - 2026-12-11

### Changed
- With `redeem.confirm-style: gui`, the menu's Redeem works for as long as the menu is open,
  and the `redeem.confirm-window-seconds` window counts from when the menu opens, not from
  the first right-click.
- Language files already in the plugin's `lang` folder show the new messages of this
  release in English until the keys are added there, and keep the old `stash.not-configured`
  text until it is changed there.

### Fixed
- `/voucher fromhand` refuses an item with a ProVouchers voucher anywhere in its data, such
  as a shulker box, bundle or jukebox that holds vouchers, or an item frame, armor stand or
  spawner picked with its data, with the new `command.fromhand.holds-voucher` message. Every
  item the new voucher gave held copies of those vouchers, and copies of an anti-dupe
  voucher shared one anti-dupe id. Give vouchers with a `voucher:` reward. A voucher file
  captured this way before 1.8.1 still gives the vouchers inside: capture the emptied item
  under a new id and copy its `item.custom` value into the old file, and into any `item:`
  reward that uses the old value.
- Vouchers and reward items that do not fit a player's inventory drop in stacks no larger
  than the item's stack size. An overflow of more than 99, such as `/voucher give` with an
  amount of 200 or an `item: diamond 128` reward redeemed with a full inventory, dropped as
  one item the game cannot save and was deleted when its chunk unloaded or the server
  restarted. One drop spawns at most 2304 stacks; items beyond that are not dropped and the
  console logs how many.
- With `redeem.confirm-style: gui`, one confirmation redeems at most one voucher. A second
  right-click made before the confirm menu showed redeemed the voucher, and the menu's
  Redeem button could then redeem another one. Redeem acts only on the voucher the menu
  shows, still held in the same hand.
- Clicking a Stash card whose voucher is not loaded no longer deletes the card's rewards,
  which happened in a Stash left open across a `/voucher reload` that failed to load the
  voucher's file. The claim is refused and the rewards are kept, hidden until the voucher
  loads again. The `stash.not-configured` message now says so.
- A Stash claim refused, or cut short by the player leaving, just before the server stops
  or the plugin disables no longer loses its rewards. Shutdown waits for them to be written
  back, within the 3 seconds it already waits for running claims.
- A Stash claim no longer closes or replaces an inventory the player opened while it ran,
  no longer reopens a Stash the player closed, and keeps the page the player is on. A card
  whose claim is refused, for example by a condition, stays in the refreshed menu with its
  full amount, and Claim all goes on to the next card.
- `storage.port` is `0` in a new `config.yml`, and `0` or no `port` at all connects to the
  backend's default port: 3306 for MySQL and MariaDB, 5432 for PostgreSQL. The shipped
  `5432` also applied to MySQL and MariaDB, so a new server switched to either of them could
  not connect until the port was changed. An existing `config.yml` keeps its port.
- A `stash.expire-after` that is not blank and not a time above zero, such as `1w`, `30` or
  `"30 days"`, logs a warning at startup saying that new Stash entries will not expire, and
  `/voucher reload` warns that they will not expire after a restart, since the setting needs
  one. Entries already in the Stash keep their expiry. The value used to be ignored without
  a word. It is a number followed by `s`, `m`, `h` or `d`, at most `999999999d`, and a
  number too large to count no longer keeps ProVouchers from enabling.
- A voucher whose icon cannot be built no longer keeps the Stash or `/voucher preview` from
  opening. It shows as paper named after the voucher, its Stash card can still be claimed,
  and the error is logged with the voucher's id.
- A voucher file whose `item.material`, or the `material` of an entry under `items:`, is a
  block that is not an item, such as `carrots`, fails to load with an error saying so,
  unless that item sets `custom` or `skull`. It used to load, but its item could never be
  given or shown.
- A voucher with `item.hide-tooltip: true` shows its tooltip in the shop and in the Stash,
  so a listing shows its price and a Stash card its amount and expiry. The vouchers players
  get still hide their tooltip.
- The Stash page arrows and the two-step confirm menu are translated in every bundled
  language, with the new `stash.previous` and `stash.next` messages and the new
  `redeem.confirm-menu` section (`title`, `redeem`, `redeem-lore`, `cancel` and
  `cancel-lore`). They were always in English.
- The `locale` comment in a new `config.yml` and the header of `lang/en.yml` say that seven
  languages ship in `lang/` and are edited there, and that another language starts as a copy
  of `en.yml`, such as `lang/it.yml`. They suggested copying `en.yml` to `lang/de.yml`,
  which replaced the bundled German translation.
- The `stash_expired` metric counts the vouchers in the Stash entries that expired, the same
  unit `stashed` and `stash_claims` use. It counted entries.
- A click, drag or close in a chest, barrel or other block container no longer makes
  ProVouchers copy the container with all its items to check whether it is a menu.
- A menu that another plugin stops from opening, such as a combat-tag plugin, is no longer
  kept until the player opens another ProVouchers menu, so disabling ProVouchers no longer
  closes an unrelated inventory that player has open.

## [1.8.0] - 2026-12-07

### Added
- A per-player limit on how fast redeems start, `redeem.rate-limit`, on by default.
  Right-clicks on a voucher and the player's own `/voucher redeem` count together: `burst`
  at once (10), then `per-second` more each second (10), each 1 to 100, so the defaults only
  slow auto-clickers. A shift-right-click that opens a whole stack counts once, and the
  Confirm button of a two-step menu does not count again. A refused click shows the new
  `redeem.too-fast` message in the action bar, and a refused `/voucher redeem` shows it in
  chat. The permission `provouchers.bypass.rate-limit` skips the limit.
- A per-player limit on unknown codes sent with `/voucher redeem`, `redeem.code-guessing`,
  on by default: `unknown-codes` at once (5, from 1 to 50), then one more each time `per`
  divided by that number passes (`per` is `10m` by default, at most `1d`). While a player
  waits, every code is refused, even a real one, with the new `code.too-many-unknown`
  message and the time left. Only a code that matches no loaded code counts; a disabled,
  expired or used-up code does not. Counts are kept in memory on each server and cleared by
  a restart. A player reaching the limit is logged, and players with `provouchers.notify`
  (ops by default) get the new `staff.code-guessing` alert, once until that player's whole
  allowance is back. `redeem.code-guessing.notify-staff: false` stops the alert;
  `anti-dupe.notify.enabled` does not. The permission `provouchers.bypass.code-guessing`
  skips the limit.
- Both limits are also on for an existing `config.yml`, which does not get their keys; set
  `redeem.rate-limit.enabled` or `redeem.code-guessing.enabled` to `false` to turn one off.
  `/voucher reload` and the ComfiConf web editor apply a change at once. The limits do not
  count commands run from the console or a command block, another player's `execute as`, or
  `command:` and `player-command:` reward lines. Both bypass permissions default to op, so
  test the limits with a non-op account; `provouchers.bypass.*` grants them too, and so does
  `provouchers.*` in a permissions plugin that expands wildcards, such as LuckPerms.
- A voucher shop, off by default. With `shop.enabled: true`, `/vouchershop` (and the names
  in `shop.command-aliases`, `vshop` by default) opens a menu where players buy vouchers
  with the server economy through Vault. ProVouchers ships no listing and no price: each
  entry under `shop.listings` sets the `voucher` it sells (its key by default), the `price`
  of one purchase, the copies it gives (`amount`, 1 to 64) and an optional `permission`.
  Each purchase is confirmed in a menu and checked again right before charging; a delivery
  that fails after the payment is refunded, and every purchase and refund is logged.
  `provouchers.shop`, which every player has by default, opens the shop. `shop.enabled` and
  `shop.command-aliases` need a restart; the other `shop` keys apply on `/voucher reload`.
  The metrics count listings and purchases, never a price.

### Changed
- An `item:` reward whose item is a ProVouchers voucher, such as a `serialized:` item taken
  from a voucher file, now gives plain items without the voucher data, which do not redeem.
  Copies of an anti-dupe voucher given this way shared one anti-dupe id, so all but one were
  refused as duplicates. Use a `voucher:` reward to give vouchers.
- A Stash menu ignores clicks on its cards and on Claim all while a claim started from it
  runs. A second click on a card used to answer that the reward was no longer available,
  and repeated Claim all clicks ran side by side.
- Clicks and drags in ProVouchers menus stay cancelled when another plugin un-cancels them
  at a lower event priority.
- Language files already in the plugin's `lang` folder are not updated, so the new messages
  show in English there until added.

### Fixed
- `/voucher redeem` and `/stash` work for every player by default, as the documentation
  describes. `provouchers.redeem` and `provouchers.stash` were not declared, so only ops had
  them without a permissions plugin. To keep them from players, deny them to the default
  group and grant them to the groups that should keep them; a denial applies to ops too,
  and in LuckPerms it also overrides `provouchers.*` and `*`. Every permission but
  `provouchers.cooldown.<tier>` is now declared with a description and its default.
  `provouchers.bypass.*` grants the five bypass permissions and `provouchers.*` every other
  one, also where the permissions plugin does not expand wildcards.
- `/voucher fromhand` no longer copies a held voucher's data into the new voucher. From a
  `stackable: false` voucher it copied the anti-dupe id, so every item of the new voucher
  shared it and all but the first one redeemed were refused as duplicates. Those items now
  redeem normally while the voucher keeps `stackable: true`, unless they were already
  removed as duplicates. The held voucher item shares that id too, so it is refused as a
  duplicate if one of those items was redeemed.
- Items of a `stackable: true` voucher are never checked for duplicates, also when they
  carry an anti-dupe id from a time the voucher had `stackable: false`.
- The `dupes_blocked` metric counts each duplicated anti-dupe id once, and staff get one
  duplicate alert per player for it, until the server restarts; each server remembers the
  last 4096 ids and the last 4096 alerts. One voucher duped into many copies used to count
  and alert once per copy and click. An alert that reached no staff member is not
  remembered, so a later try by that player still alerts staff.
- In the Stash menu, Previous goes back a page on the first click after the menu reopens on
  a page that no longer exists, such as after claiming the only card on the last page.

## [1.7.0] - 2026-12-06

### Added
- Voucher bundles. A `bundles/<id>.yml` file lists vouchers given together, such as
  `welcome_crate` or `crate_key 3`, with an optional `display-name` and `enabled: false`.
  `/voucher bundle give <bundle> [amount] [player]`, `/voucher bundle giveall <bundle>
  [amount] [permission]` and `/voucher bundle stash <player> <bundle> [amount]` use the
  permissions of `give`, `giveall` and `stashgive`. A give delivers the whole bundle at once
  in file order, and what does not fit follows `stash.overflow`. A bundle that lists a
  voucher that is not loaded, or would give more than 2304 of one voucher, is refused whole.
  A commented `bundles/example.yml` is saved when missing.
- The `voucher:` and `bundle:` rewards, such as `voucher: crate_key 3` and `bundle: starter
  2`, deliver as `/voucher give` and `/voucher bundle give` do. `auto-give.first-join` takes a
  bundle as `@` and its id, quoted in YAML: `- "@starter"`. A `bundle:` reward or an `@` entry
  gives each voucher the bundle lists that is loaded and comes to at most 2304, and logs the
  others.
- `/voucher gencodes <batch> <amount> [template]` makes up to 10,000 random codes into
  `codes/<batch>.yml`, copying the settings and comments of the template code file, and
  writes every code to `exports/<batch>-<time>.txt`. A code is 10 letters and digits without
  0, O, 1, I and L; a `generate:` block in the template sets a `prefix` and a `length` of 8
  or more. Without a template the file is disabled, with one use per code and a reward to
  replace. Neither file ever replaces one that exists. The permission is
  `provouchers.gencodes`.
- A code file can list many codes under `codes:` instead of one `code:`, each with the
  file's settings and its own use count. A code that more than one file defines is reported
  at `/voucher reload`.
- New rewards:
  - `heal` and `feed`: `heal: full`, `heal: 6` (3 hearts), `heal: 50%`, `feed: full` and
    `feed: 6 4` (food and saturation).
  - `effect` (aliases `potion-effect` and `potion`) gives a potion effect: `effect: speed 2m
    2` is Speed II for two minutes, with the options `hide-particles`, `hide-icon` and
    `ambient`.
  - `repair` (alias `fix`) repairs `held` (both hands, the default), `hand`, `offhand`,
    `armor` or `all` items, fully or by points or a percent: `repair: armor 25%`.
  - `teleport` (alias `tp`) sends the player to coordinates, to a place in the file's new
    `locations:` map (`teleport: @arena`) or to a world's spawn (`teleport: spawn
    world_nether`). A redeem teleports at most once. A teleport that fails, such as to a
    world that is not loaded, is logged and the voucher is used up all the same. A `warp:`
    line fails at load with a hint to run the warp plugin's command instead.
- Placeholders for scoreboards, tab lists, holograms and menus, through PlaceholderAPI
  (`%provouchers_cooldown_daily%`) and MiniPlaceholders (`<provouchers_cooldown:daily>`):
  `cooldown_<id>`, `cooldown_seconds_<id>`, `uses_<id>`, `uses_left_<id>`, `total_<id>`,
  `total_left_<id>` and `stash`. `uses_<id>` and `total_<id>` give a value only for a
  voucher with a use limit. Counts are read again in the background when their last read is
  10 seconds old or more. `placeholders.enabled: false` registers none.
- `storage.ssl-mode` sets how a MySQL, MariaDB or PostgreSQL connection is encrypted:
  `disable`, `prefer` (the default, which keeps what each driver did before), `trust` or
  `verify-full`. On MariaDB, `prefer` connects unencrypted, since its driver has no such
  mode. An existing `config.yml` does not get the key. An unknown mode keeps ProVouchers
  disabled and logs why, and so does a `storage.host` that is not a host name, an IPv4
  address or an IPv6 address in brackets (no port), or a `storage.database` other than up to
  64 letters, digits, `_`, `$` and `-`, such as `provouchers?useSSL=false`.
  `/voucher doctor` shows the mode.
- `/voucher preview <id>` opens one voucher's admin menu directly.
- API: `VoucherService.bundleIds()`, `giveBundle(Player, String, int)` and
  `stashBundle(UUID, String, int)`.

### Changed
- A code's `has-argument` now takes effect: a code with `has-argument: true` needs an
  argument and any other code refuses one, before a use is counted. `/voucher reload` notes
  a code file that uses `%arg%` without `has-argument: true`; add it to keep taking the
  argument.
- A code's argument now shows as typed in `message`, `broadcast`, `title` and `actionbar`
  rewards, with no MiniMessage tags, PlaceholderAPI placeholders or ProVouchers placeholders
  resolved in it. Where it reaches a command, an item, an amount, a key, a Discord post or a
  tag's arguments, `/voucher redeem` accepts only one word of `A-Z`, `a-z`, `0-9` and
  `_ . : -`.
- ProVouchers now stays disabled, and logs why, when `config.yml` cannot be loaded at
  startup or `storage.backend` is not `sqlite`, `mysql`, `mariadb` or `postgres`. An
  unloadable `config.yml` used to start with every setting at its default, which turned
  metrics on even when switched off. In both cases a server meant to use MySQL, MariaDB or
  PostgreSQL used the local SQLite database `data.db` instead, so use counts, cooldowns, the
  Stash and the anti-dupe record came from the wrong database. What it recorded then is in
  `data.db`; `storage.backend: sqlite` keeps using it.
- A line under `rewards:` written without quotes, such as `- heal: full`, now fails the
  voucher or code file at load with the fix to make. It used to be skipped without a word.
  A `rewards:` that is not a list fails the same way.
- Files in `vouchers/`, `codes/` and `lang/` whose name starts with a dot, such as macOS
  `._name.yml` files, are no longer loaded; a file named with a leading dot on purpose needs
  renaming. Files load sorted by name, so when two files define the same voucher id or code,
  the file whose name sorts last wins on every server, with every uppercase letter before
  every lowercase one (`a.yml` wins over `B.yml`).
- A held voucher no longer acts on a mob, armor stand or other entity, where the game could
  use it up with no reward. `redeem.block-entity-use`, on by default, controls this; while a
  voucher is held it also stops trading, mounting and clicking a non-player NPC. Set it to
  `false` if your server relies on those; an existing `config.yml` does not get the key.
- Errors the plugin catches and recovers from, such as a failed anti-dupe check, cooldown
  or use-count write, reward, shutdown step or incompatible integration, are now included
  in the error reports it submits. Reports of one kind from one source merge into one error
  with a count, each source sends at most 32 kinds, and host names, account names and file
  paths in a report are hidden. A reward that fails because a value in it is not valid or
  names nothing loaded, such as a voucher id that names no voucher, is only logged.
  `metrics.enabled: false` still submits nothing.
- Updated FastStats to 0.33.0. With `submitMetrics=false` in
  `plugins/faststats/config.properties`, an error report now also carries the server details
  and chart values; `submitAdditionalMetrics=false` leaves the chart values out and
  `submitErrors=false` sends no error reports.
- Updated the database drivers: SQLite 3.54.1.0, PostgreSQL 42.7.15 and MariaDB 4.0.0. With
  MariaDB, `verify-full` and an IP address as `storage.host`, the certificate must list that
  address among its subject alternative names. With `ssl-mode` `disable` or `prefer`, MySQL
  and MariaDB allow public key retrieval, so a MySQL 8 `caching_sha2_password` login works
  without TLS.
- A step that fails during shutdown is logged as a warning with its stack trace.
- Language files already in the plugin's `lang` folder are not updated, so the new messages
  show in English there until added.

### Fixed
- `/voucher reload <id>` of a code file whose `code:` changed, or that was deleted, left the
  old code redeemable until the next full reload. The id now also matches a file name
  written in another case.
- A voucher or code file that is not valid YAML is reported as one line, with the line and
  column where YAML gives them, and is not loaded. A broken code file used to load as a code
  with no rewards.
- A file in `lang/` that is not valid YAML or cannot be read is reported at startup and by
  `/voucher reload`, with the line and column where YAML gives them, and a reload keeps that
  language's messages. It used to load as empty, so its players got the default language
  while the reload reported success.
- A code longer than 64 characters is reported as a load error. On MySQL, MariaDB and
  PostgreSQL every redeem of it failed; a SQLite server that uses one needs to shorten it.
- Use counts: a change whose rollback failed could be committed in part, and is now dropped
  with its connection. `/voucher resetuses` no longer makes an overlapping redeem fail on
  MySQL, MariaDB or PostgreSQL, and on PostgreSQL no longer drops it from the overall count,
  which let `max-uses` allow extra redemptions. A count that already fell behind is corrected
  by the next `/voucher resetuses <id>`, which resets every count of it to zero.
- A code's argument can no longer set the value of a named `%random%` roll, and a
  `%random:min-max%` range too large to count fails the reward instead of rolling outside
  its bounds.
- A `cooldown` longer than about 292 million years now lasts as long as the server clock can
  count.
- At shutdown, an unfinished give, give-back or Stash claim is still settled after an
  earlier one fails with a Java `Error`. The final metrics send and an in-flight `discord`
  webhook post each wait at most 5 seconds; a post cut off this way is logged as failed.
- Saving `config.yml` from the ComfiConf web editor no longer folds long texts onto several
  lines, and keeps the byte order mark of a file that starts with one.
- On a server whose system language is Turkish or Azerbaijani, the `region` condition
  matches WorldGuard regions with an uppercase I in their name.
- `/voucher help` shows a description for `/voucher stashgive`.
- The `/voucher reload` warning for an unreadable `config.yml` fits on one line and names
  the problem.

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
