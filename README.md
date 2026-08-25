# OSRS Game Session Tracker

A [RuneLite](https://runelite.net) Plugin Hub plugin that acts as a real-time
[Firebase](https://firebase.google.com/products/realtime-database) bridge for the
**OSRS Game Session Tracker** web tool. It runs independently on each player's client,
detects boss kills and loot, and mirrors them into a shared Firebase Realtime Database
so the web tool can show a live session timeline and online presence.

> ⚠ **Third-party data notice.** This plugin submits your OSRS display name, boss kill
> counts and loot data (item name, item ID, quantity and GE value, plus the name and type
> of whatever dropped it) to a **personal Firebase Realtime Database that you configure** —
> a third-party server not controlled by RuneLite or Jagex. If you set the optional room
> code, that code is sent too, as part of the destination path. Nothing is sent until you
> enter a Firebase URL, and nothing is sent while *Enable tracking* is off. The plugin
> never reads other players' data and never modifies the game.

## What it does

- **Kill detection** — parses the game chat line `Your <Boss> kill count is: <N>.` and
  records a kill event when the boss matches the tracked list.
- **Loot detection** — listens to RuneLite's `LootReceived` (the single authoritative loot
  event, covering NPC kills as well as chest/event sources) and records **every** drop with
  its item ID and GE value, scoped to the **local player only**. Nothing is filtered out: slayer trash,
  superior spawns and pickpocketing all get sent, tagged with their raw `source` and
  `sourceType`. Matching the boss list only adds a `bossName` field — it is no longer a gate.
- **Presence heartbeat** — every 60 seconds, writes a timestamp so the web tool can show
  you as online.
- **Mark Session Start** — a config toggle that stamps the session start time in Firebase.

All network calls are **asynchronous** (OkHttp `enqueue`) and never block the game thread.
Failures are logged and never crash the client.

## Configuration

Open the plugin's config panel in RuneLite:

| Setting | Description |
| --- | --- |
| **Firebase RTDB URL** | e.g. `https://your-app-default-rtdb.firebaseio.com`. Leave blank to disable all sending. |
| **Firebase secret** | Optional DB secret / auth token. Leave blank if your rules allow open writes. Sent as `?auth=`. |
| **Player name override** | Override the reported name. Blank = your logged-in display name. |
| **Enable tracking** | Master on/off. When off, nothing is sent anywhere. |
| **Send presence heartbeat** | Toggle the 60s online heartbeat. |
| **Custom bosses / NPCs** | Comma-separated extra names to track beyond the presets. Only affects `bossName` enrichment — loot is sent either way. |
| **Mark Session Start** | Tick to stamp the session start time. The checkbox does not untick itself, so you may need to click it twice; the confirmation is the `[OSGST] Game session start marked.` chat line, not the checkbox state. See [CHANGELOG.md](CHANGELOG.md) — a redesign is deferred to 1.4.0. |
| **Room code (optional)** | Blank by default, which is the normal case. When set, everything is written under `rooms/<code>/` instead of the default path. Sanitized — see [Room codes](#room-codes). |
| **Use dev database paths** | Write under `gamenight_dev/plugin/` instead of `gamenight/plugin/`, so plugin changes can be tested against the same database without touching live session data. **No effect while a room code is set** — use a throwaway code instead. |

## Firebase paths written

With no room code (the default), the plugin only ever writes under `gamenight/plugin/` — or
`gamenight_dev/plugin/` with *Use dev database paths* on. The existing web-tool schema under
`gamenight/` (`meta`, `steps`, `session`, `wom`, `photos`, `bigTickets`) is **never touched**.

```
gamenight/plugin/
  timeline/<pushKey>   # kill and loot events (POST)
  session/startMarker  # unix ms (PUT)
  presence/<player>    # heartbeat unix ms (PUT)
```

With a room code set, the same three paths move under that room, and nothing is written to
`gamenight/plugin/` at all — there is no dual-writing:

```
rooms/<code>/
  timeline/<pushKey>
  session/startMarker
  presence/<player>
```

### Room codes

The field is **blank by default** and blank behaves exactly as v1.2.0 did. A typed code is
normalized before it ever reaches a path, because Firebase keys may not contain
`.` `#` `$` `[` `]` `/`:

1. trim surrounding whitespace;
2. lowercase (`Locale.ROOT`), so codes are case-insensitive — `ABC` and `abc` are one room;
3. strip every character outside `[a-z0-9-_]` — this removes all six forbidden characters and
   interior spaces, so `My Room` becomes `myroom`. Illegal characters are **dropped, never
   escaped**;
4. truncate to **24** characters.

A code that sanitizes down to nothing (`""`, `"   "`, `"..."`, `"///"`) is treated as *no code*
and falls back to the default path — an empty path segment is never produced. Because step 3 is
lossy, the plugin prints the effective code to game chat whenever you change the field, so
`My Room` → `myroom` is visible rather than silent.

A set room code takes precedence over *Use dev database paths*: rooms are a separate namespace,
so a throwaway code is the dev sandbox for room paths.

Event shapes:

```jsonc
// kill — still gated on the boss list
{ "type": "kill", "player": "Golddcaleb", "bossName": "Kree'arra", "ts": 1720000000000, "kc": 47 }

// loot — sent for every source
{ "type": "loot", "player": "Golddcaleb", "source": "General Graardor", "sourceType": "NPC",
  "bossName": "Bandos", "ts": 1720000000000,
  "items": [ { "name": "Bandos chestplate", "qty": 1, "gp": 15000000, "itemId": 11832 } ] }

// loot from an off-list source — bossName is null, the web tool groups it by `source`
{ "type": "loot", "player": "Golddcaleb", "source": "Cave horror", "sourceType": "NPC",
  "bossName": null, "ts": 1720000000000,
  "items": [ { "name": "Big bones", "qty": 1, "gp": 320, "itemId": 532 } ] }
```

- `source` — the raw in-game source name, unmodified, always present. Note it can differ from
  `bossName` ("General Graardor" vs. the web tool's "Bandos").
- `sourceType` — `LootRecordType.name()`: one of `NPC` / `PLAYER` / `PICKPOCKET` / `EVENT` /
  `UNKNOWN`. Always present.
- `bossName` — the web tool's display name when the source matches the tracked list, else JSON
  `null` (Firebase drops null keys, so the stored event simply has no `bossName`).
- `items[].itemId` — **added in 1.3.0.** The RuneLite/OSRS item ID, appended *after* `name`,
  `qty` and `gp` so the original three-key prefix is byte-identical to what 1.2.0 wrote. It is
  omitted rather than written as `0` when no ID is available, so consumers must treat a missing
  `itemId` as key absence and fall back to the name — which is what manually entered drops will
  always look like.

This shape is a contract shared verbatim with the web tool and is locked by
`OsgsLootPayloadTest`; change one side and you must change the other.

## Building

Plugin Hub builds with **Java 11**, so build locally with a JDK that Gradle 8.10 supports
(Java 11–23). Point `JAVA_HOME` at it, then:

```bash
./gradlew build          # compile + test + jar
./gradlew test           # run the parsing unit tests
./gradlew run            # launch RuneLite with this plugin loaded (developer mode)
```

> Note: Gradle 8.10 does not run on JDK 24+. If your default JDK is newer, set `JAVA_HOME`
> to a Java 11/17/21 JDK for the build.

## Testing checklist

- `OsgsParsingTest` covers the kill-count regex and boss normalization (preset + custom,
  case-insensitive, scoped).
- `OsgsLootPayloadTest` locks the `loot` payload to the shared schema contract and checks the
  live/dev path split.
- Turn on *Use dev database paths* first, so in-game validation writes under
  `gamenight_dev/plugin/` and never into live session data.
- In-game: confirm a kill line produces a `timeline` `kill` event, presence updates ~every 60s,
  and *Mark Session Start* writes `startMarker`.
- In-game: kill something on the boss list **and** something off it (slayer trash). Both must
  produce a `loot` event; the off-list one should have `bossName` absent/null with `source` and
  `sourceType` populated. Eyeball the raw JSON in the Firebase console against the shapes above.
- In-game: confirm the kill-count path is unaffected — a kill-count line should still only post
  when the boss is on the tracked list.
- In-game: with the room code **blank**, confirm loot events carry `itemId` and that every other
  field is unchanged, and that writes still land on the legacy path.
- In-game: set a room code and confirm writes land under `rooms/<code>/` and *nowhere else* —
  nothing new should appear under `gamenight/plugin/` or `gamenight_dev/plugin/`.
- Confirm the live web tool still works normally against the new plugin. That is the
  backward-compatibility proof that matters; the tests only lock the shape.

## Plugin Hub compliance

- No automation of game actions; no game-state modification.
- Only the local player's own kills/loot are read (via RuneLite's own events).
- Third-party server disclosure in the plugin description and config panel.
- All network calls are async and non-blocking.
- Firebase URL/secret live only in RuneLite's `ConfigManager`, never hardcoded.

## Out of scope (web tool follow-up)

`Index.html` still needs a separate update to read `gamenight/plugin/timeline` filtered by
`startMarker`, drop the manual kill buttons, show presence dots, and display plugin-sourced
loot. That is intentionally **not** part of this plugin.
