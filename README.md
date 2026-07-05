# OSRS Game Session Tracker

A [RuneLite](https://runelite.net) Plugin Hub plugin that acts as a real-time
[Firebase](https://firebase.google.com/products/realtime-database) bridge for the
**OSRS Game Session Tracker** web tool. It runs independently on each player's client,
detects boss kills and loot, and mirrors them into a shared Firebase Realtime Database
so the web tool can show a live session timeline and online presence.

> ⚠ **Third-party data notice.** This plugin submits your OSRS display name, boss kill
> counts and loot data to a **personal Firebase Realtime Database that you configure** —
> a third-party server not controlled by RuneLite or Jagex. Nothing is sent until you
> enter a Firebase URL, and nothing is sent while *Enable tracking* is off. The plugin
> never reads other players' data and never modifies the game.

## What it does

- **Kill detection** — parses the game chat line `Your <Boss> kill count is: <N>.` and
  records a kill event when the boss matches the tracked list.
- **Loot detection** — listens to RuneLite's `NpcLootReceived` (NPC/boss kills) and
  `LootReceived` (event/chest sources) and records each drop with GE value, scoped to the
  **local player only**. Loot from untracked sources (skilling, pickpocketing, random NPCs)
  is ignored.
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
| **Custom bosses / NPCs** | Comma-separated extra names to track beyond the 16 presets. |
| **Mark Session Start** | Tick to stamp the session start time; it resets itself like a button. |

## Firebase paths written

The plugin only ever writes under `gamenight/plugin/`. The existing web-tool schema under
`gamenight/` (`meta`, `steps`, `session`, `wom`, `photos`, `bigTickets`) is **never touched**.

```
gamenight/plugin/
  timeline/<pushKey>   # kill and loot events (POST)
  session/startMarker  # unix ms (PUT)
  presence/<player>    # heartbeat unix ms (PUT)
```

Event shapes:

```jsonc
// kill
{ "type": "kill", "player": "Golddcaleb", "bossName": "Kree'arra", "ts": 1720000000000, "kc": 47 }

// loot
{ "type": "loot", "player": "Golddcaleb", "bossName": "Kree'arra", "ts": 1720000000000,
  "items": [ { "name": "Armadyl chestplate", "qty": 1, "gp": 8200000 } ] }
```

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
- In-game: confirm a kill line produces a `timeline` `kill` event, a boss drop produces a
  `loot` event, presence updates ~every 60s, and *Mark Session Start* writes `startMarker`.
- Point the Firebase URL at a `gamenight_dev`-style test database while validating.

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
