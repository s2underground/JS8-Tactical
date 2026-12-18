# JS8-Training and its scenario files

JS8-Training is JS8-Tactical with a simulated receiver. It plays a **scenario**, a script of
radio traffic, into the app as if it came off the air, so every screen (Traffic, Digest, the map,
Reports, the Inbox and store-and-forward) works on it for real. It is meant for teaching, demos,
screenshots and video tutorials.

- It installs beside JS8-Tactical: its own app id (`com.s2underground.js8tactical.training`),
  name and green icon.
- It never transmits. Sends typed in the app are refused with a note, automatic replies,
  heartbeats, relays and ACKs are dropped, and the transmit path itself refuses as a last line.
- It opens no radio: no rig control, no audio, no microphone permission (removed from its
  manifest). PSK Reporter spots and the ATAK output are off, so made-up stations never reach a
  real network.
- All callsigns in a scenario are made up (Q prefix), so screenshots come out clean.

Every release carries it beside the app as `JS8-Training-<version>.apk`, signed with the same key
and with its own `.sha256`, SBOM and provenance. It installs next to JS8-Tactical (its package is
`com.s2underground.js8tactical.training`), so both can be on one phone.

To build it yourself: `cd android && ./gradlew assembleTraining` (signed with the release key when
that is configured, otherwise the debug key). The APK is in `app/build/outputs/apk/training/`.

## Using it

A bar at the top of every screen shows the scenario clock, play state and speed. Tap it for the
controls:

- **Pick a scenario.** A historical one shows what is reconstructed before it starts. Picking a
  scenario sets up the trainee's callsign, grid, band and groups, and clears Traffic.
- **Play / Pause, Skip ahead, Restart**, and speeds from 1× to 60×. Play switches the receiver on;
  switching the receiver off pauses.
- **History and lessons**: the briefing, the notes reached so far (or all of them), the lessons
  learned and the sources.
- **History pop-ups** (on by default) show each note as the scenario reaches it. A note can hold
  playback until it is closed.
- **Hide the training bar** for clean screenshots. The same controls are at the top of Settings
  ("Training scenarios") while it is hidden.
- **Import a scenario file** (JSON). An imported scenario with the same `id` as a bundled one
  replaces it, which is how an author tests a draft. Long-press an imported scenario to remove it.

## The scenario file

One JSON file per scenario, UTF-8, at most 4 MB. Bundled scenarios live in
`android/app/src/main/assets/training/` and are named after their id (`river-flood.json`).
`ScenarioParserTest` checks every bundled file, and the importer reports every problem at once by
where it is (`events[12].from: Q9ZZZ is not in stations`).

```json
{
  "format": 1,
  "id": "ice-storm-ridge",
  "title": "Ice storm on the ridge",
  "kind": "fictional",
  "summary": "Shown in the picker.",
  "disclaimer": "Shown before playback starts. Required for a historical scenario.",
  "start": { "utc": "2025-01-11T12:00:00Z", "timeZone": "America/Chicago" },
  "operator": { "call": "Q0YOU", "grid": "EM29" },
  "dialHz": 7078000,
  "groups": ["@GHOSTNET"],
  "stations": [
    { "call": "Q1ABC", "grid": "EM29", "role": "Net control at the fire hall", "hz": 1450, "snr": -6, "speed": "normal" }
  ],
  "briefing": [ { "title": "What happened", "body": "..." } ],
  "debrief":  [ { "title": "Lessons learned", "body": "..." } ],
  "sources":  [ { "title": "Kyiv Independent liveblog, 24 Feb 2022", "url": "https://...", "note": "optional" } ],
  "events": [ ... ]
}
```

| Field | Required | Meaning |
|---|---|---|
| `format` | yes | Always `1` for this version of the format. |
| `id` | yes | Lowercase letters, digits and dashes. The file name is `<id>.json`. |
| `title`, `summary` | yes | Shown in the picker. |
| `kind` | yes | `"fictional"` or `"historical"`. |
| `disclaimer` | historical: yes | Shown before playback and at the top of History: what is real, what is invented. |
| `start.utc` | no | When the scenario begins (ISO-8601 UTC). With it, the bar shows the scenario's own clock, and events can use `time`. |
| `start.timeZone` | no | IANA zone the clock is shown in (`Europe/Kyiv`). Default UTC. |
| `operator` | no | The trainee's callsign and 4-character grid during playback (set in the training app's Settings). |
| `dialHz` | no | The band the scenario starts on, in Hz. |
| `groups` | no | Groups added to My Groups, so traffic and stored messages (MSG) to them show as the trainee's. |
| `stations` | yes | Every station that transmits. `hz` (audio offset, 200–3000), `snr` (−30 to 30) and `speed` (`normal`, `fast`, `turbo`, `slow`) are the defaults for its transmissions. `role` says who it is in the story. |
| `briefing`, `debrief` | no | Sections (`title`, `body`) shown on the History screen; the briefing also opens when the scenario is picked. |
| `sources` | no | What notes cite, by position (0 is the first). Links must be `https://`. |
| `events` | yes | What happens, below. Up to 20,000. |

### Events

Every event has a time, given one of three ways:

- `"at"`: from the start, as seconds (`90`) or a clock offset (`"1:05:30"`, `"12:00"`).
- `"time"`: a wall-clock time with its UTC offset (`"2022-02-24T05:05:00+02:00"`), for a
  scenario with `start.utc`. Handy when the source material is a timeline.
- `"after"` (notes only): the `id` of a transmission. The note comes up 2 seconds after that
  transmission's last frame is heard.

Events can be listed in any order; they play in time order.

**A transmission** (one station keying up):

```json
{ "time": "2022-02-24T05:05:00+02:00", "id": "m8", "from": "Q1NCS", "to": "@GHOSTNET",
  "text": "EXPLOSIONS HEARD KYIV. DISTANT. SEVERAL. ALL STATIONS STATUS" }
```

| Field | Meaning |
|---|---|
| `from` | The sender; must be in `stations`. |
| `to` | A callsign or `@GROUP`. Leave it out for free text (`FROM: text`). |
| `text` | What is sent, in JS8 style (it is upper-cased). Start it with a JS8 command to use one: `SNR -12`, `ACK`, `SNR?`, `GRID?`, `MSG ...` (a stored message: lands in the Inbox of stations that watch the group), `QUERY MSGS`. |
| `id` | Optional, for notes placed `after` it. Unique. |
| `via` | A relay path: `"via": ["Q1NCS"]` with `"to": "Q6LVV"` sends `Q8SUM: Q1NCS> Q6LVV>text`. |
| `relay` | `true` with no `via`: a one-hop relay to `to` (`FROM: TO>text`), as the relaying station sends when it passes a message on (write `*DE* ORIGINAL` at the end of its text, as JS8Call does). |
| `raw` | One frame exactly as written, instead of `to` and `text`, for heartbeats: `"raw": "Q1ABC: @HB HEARTBEAT EM29"`. |
| `hz`, `snr`, `speed` | Override the station's defaults for this one. A weak long path or a QRP station: lower SNR. |
| `lostFrames` | Frame numbers (1 is the directed first frame) not heard, to show a fade. Send the same text again later and the app merges the two copies. |

The app splits each transmission into JS8 frames itself: a directed first frame, then data frames
cut by JS8's character code lengths, each decoded at the end of its slot (15 s at normal speed).
Real JS8 also compresses with a dictionary, so a real transmission is often a frame or two
shorter; that doesn't matter for training. Stored-message commands and relays get the checksum
JS8Call adds, so the Inbox shows them as intact.

Two stations on the same audio offset at the same time will collide, as on the air: give
stations different `hz`.

**A note** (a pop-up, and an entry on the History screen):

```json
{ "after": "m17", "note": { "kind": "Lesson", "title": "Why the net does not report troops",
  "body": "...", "sources": [3, 7], "pause": false } }
```

`kind` is a short label shown above the title (`History`, `Lesson`, `Training`). `sources` (or one
`source`) are positions in `sources`. `pause: true` holds playback until the trainee closes the
note, even with pop-ups switched off: use it for the opening note and anything that must be read.

**A band change**: `{ "at": "3:00:00", "dialHz": 3578000 }` moves the app's dial, as when the
net QSYs to 80 m at night.

## Writing a historical scenario

The format leaves the judgement to the author; these are the rules the bundled scenarios follow.

- **Real events, invented people.** No real private person, and public officials only through
  their public statements. Every callsign is a made-up Q-prefix one (no country is issued a Q
  prefix), and grids are 4-character, city-level. The repository's privacy check
  (`scripts/privacy-check.py`) fails on anything else.
- **Information arrives when it arrived.** A station hears of an event no earlier than it was
  first reported, in the form it was first reported, rumours and errors included. A note then says
  what turned out to be true.
- **Attribute claims.** Military claims from either side are tagged with who made them and never
  stated as fact. Say in the `disclaimer` what is reconstructed and what is invented.
- **Civilians report what civilians need**: shelter, roads, fuel, cash, power, comms, medical needs
  and family check-ins, not the positions of armed forces.
- **Cite sources** for every note that states history, with links where there is one.
