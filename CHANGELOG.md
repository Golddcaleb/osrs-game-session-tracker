# Changelog

All notable changes to the OSRS Game Session Tracker plugin.
Versions match the `version=` line in `runelite-plugin.properties`, which is what the
Plugin Hub displays.

## 1.3.0

Both changes are **additive and backward-compatible**. A user who upgrades and changes no
settings writes to the same path with the same fields as 1.2.0; the companion web tool keeps
working unchanged against the new plugin, and the new plugin keeps working against the
current web tool.

### Added

- **`itemId` on loot events.** Every entry in a loot event's `items[]` now carries the
  RuneLite/OSRS item ID alongside `name`, `qty` and `gp`. The web tool can use it to resolve
  item icons exactly and to key per-item overrides on something that survives a rename,
  instead of matching on the display name.
  - Appended **after** the three existing keys, so the `{name, qty, gp}` prefix is
    byte-identical to what 1.2.0 wrote.
  - Omitted entirely when no positive ID is available, rather than written as a placeholder
    `0`. Firebase drops absent keys, so a consumer must treat a missing `itemId` as
    "fall back to the name" — which is also what manually entered drops will always look
    like.
- **Room code (optional).** A new config field under *Firebase connection*, **blank by
  default**.
  - **Blank** — writes to `gamenight/plugin/…` exactly as before. This is what every
    existing user gets until they type something.
  - **Set** — writes to `rooms/<code>/…` instead: `rooms/<code>/timeline`,
    `rooms/<code>/session/startMarker`, `rooms/<code>/presence`. Nothing is dual-written.
  - **Sanitization**, in order: trim surrounding whitespace; lowercase (via `Locale.ROOT`,
    so codes are case-insensitive and a Turkish locale cannot mangle `I`); strip every
    character outside `[a-z0-9-_]`, which removes all six characters Firebase forbids in a
    key (`.` `#` `$` `[` `]` `/`) as well as interior spaces; truncate to 24 characters.
    A code that sanitizes down to nothing (`"..."`, `"///"`, whitespace) is treated as no
    code at all and falls back to the legacy path, so a broken path can never be built.
  - Because sanitization is lossy — `"My Room"` becomes `myroom` — the plugin prints the
    effective code to the game chat whenever the field changes.
  - **Precedence:** a set room code wins over *Use dev database paths*. Rooms are their own
    namespace with no live data in it, so a throwaway code is the dev sandbox for room
    paths.

### Changed

- Data disclosure text updated in the Hub description, the config panel's notice section,
  and the tracking-toggle consent warning, to name item IDs and the optional room code.

### Known issue, documented rather than fixed

- **Mark Session Start fires on every *other* click.** The checkbox never unticks itself
  visually, so the widget and the stored value desync and every second click is swallowed
  before it reaches the plugin. The confirmation that it actually ran is the
  `[OSGST] Game session start marked.` chat line, not the checkbox state.
  - Not new in 1.3.0 — the code is byte-identical on `e6049c3`. It is not a failing config
    write either: the store is updated and `ConfigChanged` is posted. The break is in the UI
    write-back, because RuneLite's `ConfigPanel` subscribes to `PluginChanged`,
    `ExternalPluginsChanged` and `ProfileChanged` but **not** `ConfigChanged`, so nothing
    re-syncs a widget whose value changed underneath it.
  - 1.3.0 only adds the caveat to the config description, because this release is otherwise
    purely additive. **Redesigning the control — plain toggle versus keeping the store reset
    and accepting the double click — is deliberately deferred to 1.4.0.** It is a decision
    that has been made and postponed, not an oversight to rediscover.
  - Full root cause, with the RuneLite source references, is in
    `plugin-hub-submission/RELEASE-v1.3.0.md` under "Check B findings".

### Unchanged

- `BOSS_NAMES` and `BOSS_ALIASES` are untouched and remain byte-identical to the web tool's
  `BOSSES[]`.
- `handleLoot()` still sends every loot event ungated; chat kill-count parsing is still
  gated on `normalizeBoss()`.
- No new event subscriptions, no new dependencies, still `build=standard`.

## 1.2.0

- **Loot is no longer filtered by the boss list.** Boss-list matching became an enrichment
  field rather than a gate; every loot event the local player receives is now recorded and
  the web tool decides how to group it.
- Added `source` (the raw in-game source name) and `sourceType` (`LootRecordType.name()`)
  to loot events. `bossName` kept its meaning and is still nullable.
- Added the *Use dev database paths* toggle, redirecting writes to `gamenight_dev/plugin/…`.
- Extracted the loot payload into a pure static method and added `OsgsLootPayloadTest`.

## 1.1.0

Never pinned by the Hub on its own — the 1.2.0 submission moved straight from the initial
release commit, so these changes reached users as part of 1.2.0.

- Synced `BOSS_NAMES` with the web tool's full boss/activity list (16 entries to the full
  hiscores table), fixing kills and loot being silently dropped for off-list bosses.
- Removed the duplicate `NpcLootReceived` subscription, which was recording every drop
  twice.
- Fixed `gp` to be the per-unit GE price; it was being multiplied by quantity on both sides.

## Initial release

Shipped with an empty `version=` field; the first version string was 1.1.0.

- Kill-count parsing, loot capture, presence heartbeat, and the session start marker, all
  written to a user-supplied Firebase Realtime Database.
